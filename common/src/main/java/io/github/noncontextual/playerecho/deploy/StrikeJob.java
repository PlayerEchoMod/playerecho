package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.brain.mech.StandingSite;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.weapons.TntBombard;
import io.github.noncontextual.playerecho.weapons.TntPlan;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.Rng;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.NetherPortalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 一次 NULL Strike：加载区块 → 逐座开门 → 等出兵命令 → 按出兵方式出兵（DeployPlan）→ 关门。
 * 节拍、校验、找点、门体结构照数据包 NULL-Strike 4.2，差异见 docs/NULL_STRIKE.md。
 */
public final class StrikeJob implements TntBombard.Gates {
    private static final int GAP = 6;
    /** 各层门位逐门错开的幅度（格） */
    private static final int JITTER = 3;
    /** 贴地表层中心离地表 > 2 格（屋里、洞里）时，在中心 y 往下 / 往上这么多格内找可站的地板（4n②） */
    private static final int FLOOR_DOWN = 4, FLOOR_UP = 2;
    /** 悬空门平台离地至少这么多格空气，否则看起来像贴地门（2026-10-26 作者：选了悬空却有门生成在地上） */
    private static final int AIR_CLEARANCE = 4;
    private static final int LOAD_TIMEOUT = 200;
    private static final int SET_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    public static final String DEPLOY_TAG = "ns.deploy";
    public static final String SLICEE = "_slicee";
    static final TagKey<Block> SAFE_FLOOR = TagKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath("playerecho", "safe_floor"));

    public enum Mode { NONE, ARMY }

    /** 一格被改动的方块：关门时若仍是 placed 就换回 original */
    record Placed(BlockPos pos, BlockState original, BlockState placed) {}

    /** stand：找点用的落脚点；spawn：出兵 / 传送落点（悬空门在门前平台上）；portal：传送门内框底部中心（待命兵从这里走出） */
    record Gate(BlockPos stand, int face, BlockPos spawn, Vec3 portal, List<Placed> blocks, int layer) {}

    public final ServerLevel world;
    public final int x;
    public final int y;
    public final int z;
    final String shape;
    final String targetName;
    private final StrikeSettings.Placement placement;
    private final int interval;
    private final int layers;
    private final int gateCount;
    /** random 形状（4n①）：每层重抽变体并旋转 / 镜像，各层（含底层）逐门错开，门向四向随机 */
    private final boolean randomShape;
    private final List<StrikeLayouts.Site> base;
    /** 密度（design/tnt_minecart.md §1）：标准档不做任何换算、不多抽随机数，门位与改前逐位相同 */
    private final StrikeSettings.Density density;
    /** 贴紧档：由内向外的候选偏移（一层用一遍，cursor 只往前走：跳过的格之后只会更挤） */
    private final List<int[]> packed;
    private int packedCursor, packedLayer = -1;
    /** 浮空高度（design/tnt_minecart.md §4.2）：悬空的门出射点到推算落点至少这么多格；推算用开门人这时的轰炸设置 */
    private final int hoverMinDrop;
    private final TntPlan.Settings probeSettings;
    /** 第一层悬空门里抬得最多的格数：上层整体先抬这么多，层距只会变大 */
    private int hoverLift;
    private final ArrayDeque<StrikeLayouts.Site> pending;
    private final UUID owner;
    private final UUID hunt;
    /** 开门时的设置；出兵方式在每轮开始时从开门人当前的设置取，开门人的设置不在内存时退回这一份 */
    private final StrikeSettings startSettings;
    /** 门位随机（作者 10-27：方向随机、各层位置随机）；同一局的布局表也从这里取 */
    private final Rng rng;
    private final List<ChunkPos> chunks = new ArrayList<>();
    private final List<ChunkPos> owned = new ArrayList<>();
    final List<Gate> gates = new ArrayList<>();

    /** 各门的落脚点（悬空门 = 平台那一层） */
    public List<BlockPos> stands() {
        return gates.stream().map(Gate::stand).toList();
    }

    /** 开门中心是玩家时那名玩家（TNT 矿车轰炸瞄他现在的位置，design/tnt_minecart.md §2.1）；别的中心为 null */
    UUID targetPlayer;

    /** 被破坏的门（design/tnt_minecart.md §4.3）：查到一次就记住，这一圈门剩下的时间里不再用 */
    private final java.util.BitSet destroyed = new java.util.BitSet();
    /** 这一圈门的门方块、框、悬空平台位置（design/tnt_minecart.md §4.4 B）：本圈轰炸的矿车爆炸不破坏这些格 */
    private final it.unimi.dsi.fastutil.longs.LongOpenHashSet shielded = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();

    /** 本圈轰炸的矿车爆炸是否不破坏 p（门还开着、p 是本圈门的方块） */
    @Override
    public boolean shields(BlockPos p) {
        return !finished && shielded.contains(p.asLong());
    }

    /**
     * 第 i 座门完好 = 它的 6 格门方块都还是下界传送门方块。原版里重要框（两侧各 3 格、顶底各 2 格）缺一格门方块就熄
     * （NetherPortalBlock.getStateForNeighborUpdate、NetherPortal.getWidth / getPotentialHeight / isHorizontalFrameValid，四角不查），
     * 所以只查门方块；不完好就记成被破坏，不会自己恢复
     */
    @Override
    public boolean intact(int i) {
        if (i < 0 || i >= gates.size() || destroyed.get(i)) return false;
        for (Placed b : gates.get(i).blocks()) {
            if (!b.placed().is(Blocks.NETHER_PORTAL)) continue;
            if (world.getBlockState(b.pos()).is(Blocks.NETHER_PORTAL)) continue;
            destroyed.set(i);
            ModLog.LOG.info("[strike] gate {} destroyed at {} ({} of {} left)", i, b.pos().toShortString(), gates.size() - destroyed.cardinality(), gates.size());
            return false;
        }
        return true;
    }

    /** 完好的门数（顺带把刚坏的记上） */
    @Override
    public int intactCount() {
        int n = 0;
        for (int i = 0; i < gates.size(); i++) if (intact(i)) n++;
        return n;
    }

    /** 已开的门数（TNT 矿车轰炸按序号取门） */
    @Override
    public int gateCount() {
        return gates.size();
    }

    /** TNT 矿车出射点在第 i 座门的出兵点上方这么多格：贴着门前 1 格宽的平台 / 地面出射，原版地面摩擦每 tick × 0.5 会把水平速度吃掉 */
    static final double NOZZLE_LIFT = 1.5;

    /**
     * 第 i 座门朝 target 喷 TNT 矿车的出射点（launchPoint）；门被破坏或出射点被挡返回 null
     */
    @Override
    public Vec3 nozzle(int i, Vec3 target) {
        if (i < 0 || i >= gates.size() || !intact(i)) return null;
        Gate g = gates.get(i);
        return launchPoint(world, g.stand(), g.face(), g.spawn(), target);
    }

    /** 出射点离门框外侧那一格再往目标方向挪的距离：矿车一出来就离开门自己的平台（design/tnt_minecart.md §4.1） */
    static final double NOZZLE_SHIFT = 1.0;

    /**
     * 出射点（design/tnt_minecart.md §2.1、§4.1）：目标在门框哪一侧就从哪一侧出——门前那格（= 出兵点）或门后对称那格——格中心上方 NOZZLE_LIFT 格，
     * 再往目标方向挪 NOZZLE_SHIFT 格，免得矿车穿过自己的门框、落在自己的平台上成哑弹。挪过去那里被挡就不挪；格子本身被挡返回 null
     */
    static Vec3 launchPoint(ServerLevel world, BlockPos stand, int face, BlockPos spawn, Vec3 target) {
        Direction d = toStand(face);
        BlockPos o = frameOrigin(stand, face);
        int along = (spawn.getX() - o.getX()) * d.getStepX() + (spawn.getZ() - o.getZ()) * d.getStepZ();
        double side = (target.x - (o.getX() + 0.5)) * d.getStepX() + (target.z - (o.getZ() + 0.5)) * d.getStepZ();
        BlockPos cell = side >= 0 ? spawn : spawn.relative(d, -2 * along);
        Vec3 base = Vec3.atBottomCenterOf(cell).add(0, NOZZLE_LIFT, 0);
        double dx = target.x - base.x, dz = target.z - base.z, len = Math.hypot(dx, dz);
        if (len < 1e-3) { dx = side >= 0 ? d.getStepX() : -d.getStepX(); dz = side >= 0 ? d.getStepZ() : -d.getStepZ(); len = 1; }
        Vec3 shifted = base.add(dx / len * NOZZLE_SHIFT, 0, dz / len * NOZZLE_SHIFT);
        if (clearForCart(world, shifted)) return shifted;
        return clearForCart(world, base) ? base : null;
    }

    /** 矿车（高 0.7）放在 at 处碰不到方块 */
    private static boolean clearForCart(ServerLevel world, Vec3 at) {
        BlockPos a = BlockPos.containing(at), b = BlockPos.containing(at.add(0, 0.7, 0));
        return world.getBlockState(a).getCollisionShape(world, a).isEmpty() && world.getBlockState(b).getCollisionShape(world, b).isEmpty();
    }

    /** 门框底中间那一格（站格朝 face 方向 2 格，同 createGate） */
    static BlockPos frameOrigin(BlockPos stand, int face) {
        return switch (face) {
            case 1 -> stand.north(2);
            case 3 -> stand.south(2);
            case 2 -> stand.east(2);
            default -> stand.west(2);
        };
    }

    /** 这圈门的目标点：开门中心是玩家且他在线、在这一维度 = 他现在的脚下，否则 = 开门中心（格的底面中心） */
    @Override
    public Vec3 target(MinecraftServer server) {
        ServerPlayer p = targetPlayer == null ? null : server.getPlayerList().getPlayer(targetPlayer);
        if (p != null && WorldScope.same(p, world)) return p.position();
        return new Vec3(x + 0.5, y, z + 0.5);
    }

    /** 门框放下的方块位置（不含清出来的空气），士兵不挖 */
    private final Set<BlockPos> gateBlocks = new HashSet<>();
    /** 门方块格 → 第几座门（gate_network_1210：进门那一刻查是哪座门） */
    private final it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap portalCells = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();
    {
        portalCells.defaultReturnValue(-1);
    }
    /** 这一批门开着网络功能（gate_network_1210 §12.1 #1，含出兵门与 TNT 矿车轰炸门，缺省开）：关 = 普通地狱门，走原版去下界并退出全服门网 */
    public boolean network = true;

    private boolean loading = true;
    private int wait;
    private int delay;
    private int layer;
    private int curY;
    public int opened;
    public boolean all;
    public boolean send;
    public int battle = -1;
    /** 本轮出兵 / 传送已走完（过了指挥官波）；门不自动关，可以再出一轮 */
    public boolean roundDone;
    public Mode mode = Mode.NONE;
    public boolean finished;
    public int requested;
    public int spawned;
    /** 本轮的出兵方式，每轮开始时定下，暂停 / 继续不重取 */
    public DeployPlan plan;
    /** 本轮只送这些编队的待命兵（地狱门出兵按编队，design/panel_rules.md 守则 5）；null = 全部带标签的（含队友、生物，原行为） */
    public java.util.Set<Integer> squads;
    /** 这一批门属于哪支军队（开门的人下令的那支）：节奏、门的参数、出兵范围（squads）都按它 */
    public GateArmy army = NullStrike.gateRoster.root();
    /**
     * 同一批门一起出兵的别的军队（panel_tidy_1115「同一技能占同一格」：身上几件信物都有地狱门时，门出的是所有这些阵营的兵）。
     * 它们不按 squads 筛（出兵范围是 army 那一支的），待命的全送
     */
    List<GateArmy> also = List.of();

    /** 这一轮出兵 / 传送暂停在半路（还没走完） */
    @Override public ServerLevel world() { return world; }

    @Override public String targetName() { return targetName; }

    @Override public boolean finished() { return finished; }

    @Override public boolean closing() { return closing; }

    @Override public String eraRefusal() { return army.tntRefusal(); }

    @Override
    public boolean paused() {
        return !send && !roundDone && mode != Mode.NONE;
    }

    public boolean has(GateArmy a) {
        return a == army || also.contains(a);
    }

    public List<GateArmy> armies() {
        if (also.isEmpty()) return List.of(army);
        List<GateArmy> out = new ArrayList<>(List.of(army));
        out.addAll(also);
        return out;
    }

    /** 按军队记录的编队筛选（CMDR2 ①：附属军队 deploy @1 也按所选编队筛） */
    private final java.util.Map<GateArmy, java.util.Set<Integer>> squadMap = new java.util.IdentityHashMap<>();

    /** 这批门里 a 这支军队按哪些编队送：优先按军队记录的编队筛，否则主军队 = squads，一起出兵的 = 全部 */
    java.util.Set<Integer> squadsOf(GateArmy a) {
        return squadMap.containsKey(a) ? squadMap.get(a) : (a == army ? squads : null);
    }

    /** 开门的玩家（自动批次为 null 或 boss 的 UUID） */
    UUID owner() {
        return owner;
    }
    /** 成对节拍：每座门上一对送出的两名（实体 UUID，没有为 null）和送出时的 battle；每轮开始时清空，出兵时按门数补齐（下令时门可能还没开完） */
    private UUID[][] pairOut = new UUID[0][];
    private int[] pairAt = new int[0];
    /** 这支军队的门的成对参数（阵营文件 deploy.gate），每轮开始时取 */
    private GateRules gateDef = GateRules.DEFAULT;

    private StrikeJob(ServerLevel world, BlockPos center, StrikeSettings s, StrikeLayouts.Layout layout, UUID owner, UUID hunt,
                      String targetName, Rng rng, StrikeSettings.Density density) {
        this.world = world;
        this.x = center.getX();
        this.y = center.getY();
        this.z = center.getZ();
        this.shape = s.shapeName();
        this.placement = s.placement;
        this.interval = s.interval;
        this.layers = s.layers;
        this.gateCount = s.gates;
        this.randomShape = "random".equals(shape);
        this.rng = rng;
        this.base = layout.sites();
        this.density = density;
        this.hoverMinDrop = s.hoverHeight.drop;
        this.probeSettings = s.tnt.copy();
        this.probeSettings.clamp();
        this.packed = density == StrikeSettings.Density.PACKED
                ? GateDensity.outward(GateDensity.packedRadius(s.gates, s.placement == StrikeSettings.Placement.SURFACE ? GateDensity.SPACING : GateDensity.HOVER_SPACING)) : List.of();
        this.pending = new ArrayDeque<>(randomShape ? StrikeLayouts.randomLayer(gateCount, rng) : base);
        this.curY = y;
        this.owner = owner;
        this.hunt = hunt;
        this.targetName = targetName;
        this.startSettings = s;
        this.plan = DeployPlan.of(s);
        acquireChunks(GateDensity.bound(layout.bound(), density, s.gates) + (randomShape ? JITTER + 2 : 0));
    }

    /** 作者 11-05：指针开门时门朝开门人；> 0 时所有门（含挡住后挪到的备用位置）都用这个朝向，0 = 按布局 */
    private int fixedFace;

    public static StrikeJob create(ServerLevel world, BlockPos center, StrikeSettings s, UUID owner, UUID hunt, String targetName, Rng rng) {
        return create(world, center, s, owner, hunt, targetName, rng, null, Float.NaN);
    }

    /**
     * 自定门位的批次只等门位所在的区块（不等整个方框）：boss 的随机门散在 20 格的环上，方框角上的区块可能没生成、没人在旁边，
     * 等它会卡到区块超时（11-15 全量：三项 boss 测试都卡在出兵门）。为 null = 照旧等整个方框
     */
    private java.util.Set<Long> need;

    /** 开门间隔上再随机多 0–jitter tick（boss 出场的门「随机的短间隔」，作者 11-15）；0 = 固定间隔 */
    int jitter;

    /**
     * 门落脚点的高度窗口（boss / 自动化的门，GateWave 设；玩家手动开的门不设）：窗口外的门位当放不下、接着找别处。
     * 起因：作者 11-15 的高山地图里出场门开在玩家头顶 80 格的山顶上，兵出门就摔（[ledge] fall 289 次）
     */
    int yMin = Integer.MIN_VALUE, yMax = Integer.MAX_VALUE;

    /** 按调用方给的门位开（boss 出场的随机散布门，JamatoBoss）：校验同 create，密度不适用 */
    public static StrikeJob create(ServerLevel world, BlockPos center, StrikeSettings s, StrikeLayouts.Layout layout, String targetName, Rng rng) {
        if (WorldScope.is(world, Level.END)) throw new IllegalArgumentException("末地不能开门");
        if (layout.sites().isEmpty() || s.layers != 1) throw new IllegalArgumentException("自定门位：至少一座、只开一层");
        StrikeJob job = new StrikeJob(world, center, s, layout, null, null, targetName, rng, StrikeSettings.Density.NORMAL);
        job.need = new java.util.HashSet<>();
        for (StrikeLayouts.Site site : layout.sites()) job.need.add(ChunkPos.asLong((center.getX() + site.dx()) >> 4, (center.getZ() + site.dz()) >> 4));
        return job;
    }

    /** 锁定玩家开方形单门时，门开在他面前这么多格、朝向他（作者 11-05「锁某个玩家的时候朝他」） */
    static final int FRONT = 5;

    /**
     * viewer：指针开门时的开门人位置（门开在指的位置，出口朝开门人）；targetYaw：锁定玩家时他的朝向（门挪到他面前 FRONT 格，出口朝他）。
     * 都只对方形单门生效，其余开门方式传 null / NaN
     */
    public static StrikeJob create(ServerLevel world, BlockPos center, StrikeSettings s, UUID owner, UUID hunt, String targetName, Rng rng,
                            BlockPos viewer, float targetYaw) {
        var dim = world.dimension();
        // 兵由 StrikeJob 直接传送到门口（门框里的地狱门方块只是外观），所以自定义维度（如 babel:library）也能开门（作者 11-05）；
        // 末地照旧不开：末地战役有自己的入场逻辑（end_campaign）
        if (dim == Level.END) throw new IllegalArgumentException("末地不能开门");
        // 上下限按世界实际高度（作者 11-01 装了 2032 世界高度模组「应该允许我在更高的地方生成地狱门」）：原版下等于原来写死的 -60 / 1 与门顶 ≤ 世界顶
        int minY = minGateY(world), maxY = maxGateY(world);
        if (s.placement == StrikeSettings.Placement.AIR && (center.getY() < minY || center.getY() + (s.layers - 1) * GAP > maxY)) {
            throw new IllegalArgumentException("高度超出范围：门须在 y " + minY + "-" + maxY + " 之间");
        }
        if (s.gates < 1 || s.gates > 128 || s.layers < 1 || s.layers > 8 || s.gates * s.layers > 128
                || s.interval < 0 || s.interval > 100) {
            throw new IllegalArgumentException("参数超出范围：门数 1-128，层数 1-8，门数 × 层数 ≤ 128，间隔 1-100 tick");
        }
        StrikeLayouts.Layout layout = StrikeLayouts.get(s.shapeName(), s.gates, rng);
        boolean single = "square".equals(s.shapeName()) && s.gates == 1;
        int face = 0;
        if (single && !Float.isNaN(targetYaw)) {
            int[] f = GateFacing.front(targetYaw);
            face = GateFacing.inward(f[0], f[1], 1);
            layout = new StrikeLayouts.Layout(Math.max(layout.bound(), FRONT + 4), List.of(new StrikeLayouts.Site(f[0] * FRONT, f[1] * FRONT, face)));
        } else if (single && viewer != null) face = GateFacing.inward(center.getX() - viewer.getX(), center.getZ() - viewer.getZ(), 1);
        // 单门（方形 1 座朝开门人 / 锁定玩家面前）的位置是专门定的，密度不适用
        StrikeJob job = new StrikeJob(world, center, s, layout, owner, hunt, targetName, rng, single ? StrikeSettings.Density.NORMAL : s.density);
        job.fixedFace = face;
        return job;
    }

    private void acquireChunks(int bound) {
        Set<ChunkPos> cells = new LinkedHashSet<>();
        for (int bx = x - bound; bx <= x + bound; bx += 16) {
            for (int bz = z - bound; bz <= z + bound; bz += 16) {
                cells.add(new ChunkPos(bx >> 4, bz >> 4));
            }
        }
        if (!GateJournal.prepareChunks(world, cells)) throw new IllegalArgumentException("无法保存开门恢复记录，未开启地狱门");
        for (ChunkPos c : cells) {
            chunks.add(c);
            // 只挂强制票、不当场加载（同 Staging.ready）：ServerWorld.setChunkForced 强制时同步 getChunk，没生成的区块当场生成，装了 C2ME 时服务端线程会一直等（Cerise 卡死）。
            // tick 里 loading 阶段等这些区块自己加载好
            if (!world.getForceLoadedChunks().contains(c.toLong()) && world.getChunkSource().updateChunkForced(c, true)) owned.add(c);
        }
    }

    // ---------------- 每 tick ----------------

    /** 推进过的 tick 数（AC-UX-3.1：MSPT 保护暂停期间不变） */
    public int ticked;

    public void tick(MinecraftServer server) {
        ticked++;
        if (!closing && !loading) wreckTick();
        if (closing) {
            closeTick();
            return;
        }
        if (loading) {
            wait++;
            if (need != null ? need.stream().allMatch(world::areEntitiesLoaded) : chunks.stream().allMatch(c -> world.areEntitiesLoaded(c.toLong()))) {
                loading = false;
                say(server, interval == 0 ? "传送门同时开启" : "传送门依次开启", ChatFormatting.DARK_PURPLE);
            } else if (wait >= LOAD_TIMEOUT) {
                say(server, "区块加载超时，已取消开门", ChatFormatting.RED);
                abort();
            }
            return;
        }
        if (interval == 0) {
            while (!pending.isEmpty() || layer < layers - 1) {
                if (!pending.isEmpty()) nextGate();
                else {
                    layer++;
                    curY = y + layer * GAP;
                    pending.addAll(randomShape ? StrikeLayouts.randomLayer(gateCount, rng) : base);
                }
            }
        } else {
            delay--;
            if (delay <= 0 && !pending.isEmpty()) {
                nextGate();
            } else if (delay <= 0 && pending.isEmpty() && layer < layers - 1) {
                layer++;
                curY = y + layer * GAP;
                pending.addAll(randomShape ? StrikeLayouts.randomLayer(gateCount, rng) : base);
            }
        }
        boolean laidOut = pending.isEmpty() && layer >= layers - 1;
        if (laidOut && opened == 0) {
            say(server, "没有可开门的位置：检查放置方式、门框和落脚空间，或换个位置", ChatFormatting.RED);
            abort();
            return;
        }
        if (laidOut && !all) {
            all = true;
            say(server, "门已全开：" + opened + " 座。先点「生成」，再点「出兵」", ChatFormatting.LIGHT_PURPLE);
        }
        if (all && send) {
            battle++;
            if (deployTick(server)) {
                send = false;
                roundDone = true;
                int broken = gates.size() - intactCount();
                ModLog.LOG.info("[strike] round done: sent {}/{}, gates intact {}/{}", spawned, requested, gates.size() - broken, gates.size());
                say(server, "本轮出兵完毕：" + spawned + "/" + requested + " 名" + (broken > 0 ? "（被破坏的门 " + broken + " 座）" : "") + "。门仍开着，可再「生成」出兵，或关门", ChatFormatting.GRAY);
            }
        }
    }

    // ---------------- 开门 ----------------

    private void nextGate() {
        StrikeLayouts.Site s = pending.poll();
        if (density == StrikeSettings.Density.PACKED) {
            packedGate();
            delay = interval == 0 ? 0 : interval + (jitter > 0 ? rng.nextInt(jitter + 1) : 0);
            return;
        }
        int dx = GateDensity.scale(s.dx(), density), dz = GateDensity.scale(s.dz(), density);
        // 作者 10-27：各层的位置也随机——上层不再严格照底层的位置叠，错开 ±3 格；random 形状底层也错开（其他形状的底层照布局保形）
        if (layer > 0 || randomShape) {
            dx += rng.nextInt(2 * JITTER + 1) - JITTER;
            dz += rng.nextInt(2 * JITTER + 1) - JITTER;
        }
        siteSearch(new BlockPos(x + dx, curY, z + dz), s.face());
        delay = interval == 0 ? 0 : interval + (jitter > 0 ? rng.nextInt(jitter + 1) : 0);
    }

    private void siteSearch(BlockPos p0, int face) {
        int before = opened;
        // 非标准密度：缩放后的原位可能挨着已开的门，原位也按「±3 格内跳过」查（标准档不查，同改前）
        boolean scaled = density != StrikeSettings.Density.NORMAL;
        if (!scaled || !nearGate(p0)) for (int f : faceOrder(p0, face)) {
            site(p0, f);
            if (opened > before) return;   // 一个门位只开一座门
        }
        for (int[] n : StrikeLayouts.near()) {
            if (n[3] == 1 && groundLayer()) continue;
            BlockPos c = p0.offset(n[0], n[1], n[2]);
            if (nearGate(c)) continue;
            int b = opened;
            // 方形按此备用位置重算朝中心方向；其他形状沿用原先尝试顺序。
            for (int f : faceOrder(c, face)) {
                site(c, f);
                if (opened > b) return;
            }
        }
        if (!scaled) return;
        // 稀疏 / 密集：邻近候选也放不下时，从原位由内向外再找（同样跳过已开门 ±3 格内），排满为止
        for (int[] o : GateDensity.outward(GateDensity.FALLBACK_RADIUS)) {
            BlockPos c = p0.offset(o[0], 0, o[1]);
            if (nearGate(c)) continue;
            int b = opened;
            for (int f : faceOrder(c, face)) {
                site(c, f);
                if (opened > b) return;
            }
        }
    }

    /** 贴紧档（design/tnt_minecart.md §1）：不看形状，从中心（奇数层错开 2 格）由内向外取第一个放得下的位置，跳过已开门 ±3 格内 */
    private void packedGate() {
        if (packedLayer != layer) {
            packedLayer = layer;
            packedCursor = 0;
        }
        int[] shift = GateDensity.layerShift(layer);
        while (packedCursor < packed.size()) {
            int[] o = packed.get(packedCursor++);
            int dx = o[0] + shift[0], dz = o[1] + shift[1];
            BlockPos c = new BlockPos(x + dx, curY, z + dz);
            if (groundLayer() ? nearGate(c) : nearHoverGate(c)) continue;
            // 悬空层把目标那一柱（中心 ±2 格）空出来：矿车都朝目标落，中心站着一座门时它的框和平台接住旁边门的矿车（11-12 GameTest，design §4.1）
            if (!groundLayer() && Math.max(Math.abs(dx), Math.abs(dz)) < GateDensity.HOVER_CLEAR) continue;
            int before = opened;
            for (int f : fixedFace > 0 ? new int[]{fixedFace} : GateDensity.packedFaces(dx, dz)) {
                site(c, f);
                if (opened > before) return;
            }
        }
    }

    /** Square gates always emerge inward, including relocated candidates; other layouts retain their direction order. */
    private int[] faceOrder(BlockPos stand, int face) {
        if (fixedFace > 0) return new int[]{fixedFace};
        if ("square".equals(shape)) return new int[]{GateFacing.inward(stand.getX() - x, stand.getZ() - z, face)};
        int[] rest = {1, 2, 3, 4};
        for (int i = rest.length - 1; i > 0; i--) {
            int j = rng.nextInt(i + 1);
            int t = rest[i]; rest[i] = rest[j]; rest[j] = t;
        }
        if (!randomShape && rng.nextBoolean()) {
            int k = 0;
            while (rest[k] != face) k++;
            rest[k] = rest[0];
            rest[0] = face;
        }
        return rest;
    }

    /** 贴紧档悬空层：同一层已开的门 ±(HOVER_SPACING − 1) 格内跳过（按门开在哪一层比，不按高度：各门补抬后高度不齐） */
    private boolean nearHoverGate(BlockPos c) {
        int r = GateDensity.HOVER_SPACING - 1;
        for (Gate g : gates) {
            BlockPos s = g.stand();
            if (g.layer() == layer && Math.abs(s.getX() - c.getX()) <= r && Math.abs(s.getZ() - c.getZ()) <= r) return true;
        }
        return false;
    }

    private boolean nearGate(BlockPos c) {
        for (Gate g : gates) {
            BlockPos s = g.stand();
            if (Math.abs(s.getX() - c.getX()) <= 3 && Math.abs(s.getZ() - c.getZ()) <= 3
                    && (groundLayer() || Math.abs(s.getY() - c.getY()) <= 4)) {
                return true;
            }
        }
        return false;
    }

    /** 当前层是否贴地表：贴地表模式，或混合模式的最底层 */
    private boolean groundLayer() {
        return placement == StrikeSettings.Placement.SURFACE || placement == StrikeSettings.Placement.MIXED && layer == 0;
    }

    private int ground(int bx, int bz) {
        return world.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz);
    }

    /**
     * 贴地表的层取地面高度、原版门无平台；混合模式的上层在该位置地面上方每 6 格叠一座悬空门（保留邻近候选的 dy）；
     * 悬空模式按目标高度逐层上叠。悬空门都带原版式平台。
     */
    private void site(BlockPos p, int face) {
        boolean onGround = groundLayer();
        if (onGround) {
            // 作者 10-27：指针 / 指定实体开门要认 y——指着屋里、洞里（离地表两层以上）时不要抬到屋顶上开，
            // 就按指的高度找落脚点；地表附近仍吸到地面高度（摊平地形用高度图）
            // 中心在半空（准星指墙给的是墙边半空、实体跳起来）时脚下不是地板：在中心 y 附近找最近的可站格，先往下（4n②）
            int g = ground(p.getX(), p.getZ());
            p = new BlockPos(p.getX(), Math.abs(p.getY() - g) <= 2 ? g : standNear(p.getX(), p.getY(), p.getZ()), p.getZ());
        } else if (placement == StrikeSettings.Placement.MIXED) {
            p = new BlockPos(p.getX(), ground(p.getX(), p.getZ()) + layer * GAP + (p.getY() - curY), p.getZ());
        } else {
            // 悬空：目标站在地上时按目标高度开门会落在地面，往上抬到离正下方地面 AIR_CLEARANCE 格，层间距不变。
            // 地面从这一层的高度往下找（不用高度图：目标在屋檐、洞里时高度图给的是顶上的方块）
            int base = p.getY() - layer * GAP;
            p = new BlockPos(p.getX(), Math.max(base, floorBelow(p.getX(), base, p.getZ()) + AIR_CLEARANCE) + layer * GAP, p.getZ());
        }
        if (p.getY() > maxGateY(world)) return;
        if (onGround) {
            createGate(p, face, false);
            return;
        }
        hoverGate(p, face);
    }

    private int hoverBase = Integer.MIN_VALUE;

    /** 目标正下方第一块非空气方块的顶面 + hoverMinDrop − 2（第一次用到时量一次，开门时的地形） */
    private int hoverBase() {
        if (hoverBase == Integer.MIN_VALUE) hoverBase = floorBelow(x, y, z) + hoverMinDrop - 2;
        return hoverBase;
    }

    /** 第一层悬空门所在的层：悬空 = 0，混合 = 1 */
    private int firstHoverLayer() {
        return placement == StrikeSettings.Placement.MIXED ? 1 : 0;
    }

    /**
     * 悬空的门（design/tnt_minecart.md §4.2）：上层先整体抬第一层抬过的格数；再按轰炸的同一个推算量落差，不到 hoverMinDrop 就差多少抬多少（抬完重量，最多 3 次）；
     * 抬过的位置被挡就再往上试 3 格；再不行按齐高后的高度、最后按改前的高度开（这座门轰炸时算不够高）
     */
    private void hoverGate(BlockPos p, int face) {
        BlockPos asToday = p;
        // 一层悬空门先齐到同一高度：第一层悬空门的落脚点 ≥ 目标正下方地面 + hoverMinDrop − 2（出射点在落脚点上方约 2.5 格），
        // 免得门各抬各的、高低错开后上面门的矿车落在下面门的框顶 / 平台上（11-12 GameTest：贴紧一圈门各自抬高时 8 座里只有 1–2 座够高）
        int base = hoverBase() + (layer - firstHoverLayer()) * GAP;
        if (p.getY() < base) p = new BlockPos(p.getX(), base, p.getZ());
        if (layer > firstHoverLayer()) p = p.above(hoverLift);
        int lift = 0;
        for (int k = 0; k < 3; k++) {
            int need = hoverNeed(p.above(lift), face);
            if (need <= 0) break;
            lift += need;
        }
        int before = opened;
        if (lift > 0) {
            for (int extra = 0; extra <= 3 && opened == before; extra++) {
                BlockPos q = p.above(lift + extra);
                if (q.getY() > maxGateY(world)) break;
                createGate(q, face, true);
                if (opened > before && layer == firstHoverLayer()) hoverLift = Math.max(hoverLift, lift + extra);
            }
            if (opened > before) return;
        }
        if (p.getY() <= maxGateY(world)) createGate(p, face, true);
        // 齐高 / 补抬后的位置都放不下（低矮的顶、上方有东西）：按改前的高度开，这座门轰炸时算不够高
        if (opened == before && !asToday.equals(p)) createGate(asToday, face, true);
    }

    /** 落脚点 stand、门向 face 的悬空门：出射点到推算落点的落差差 hoverMinDrop 多少格（向上取整；够或量不出为 0） */
    private int hoverNeed(BlockPos stand, int face) {
        Vec3 target = new Vec3(x + 0.5, y, z + 0.5);
        Vec3 nozzle = launchPoint(world, stand, face, airSpawn(stand, face), target);
        if (nozzle == null) return 0;
        double drop = TntBombard.probe(world, -1, nozzle, target, probeSettings).drop();
        if (Double.isNaN(drop) || drop >= hoverMinDrop) return 0;
        return (int) Math.ceil(hoverMinDrop - drop);
    }

    /** 悬空门的出兵点：门框底中间往落脚点那边 1 格、平台上方一格（同 createGate） */
    private static BlockPos airSpawn(BlockPos stand, int face) {
        return frameOrigin(stand, face).relative(toStand(face), 1).above();
    }

    /** 门（站格）最低 y：主世界离世界底 4 格、下界 1 格（原版 -60 / 1） */
    static int minGateY(ServerLevel world) {
        return world.getMinY() + (WorldScope.is(world, Level.NETHER) ? 1 : 4);
    }

    /** 门（站格）最高 y：门框顶（站格 + 4）不超过世界顶 */
    static int maxGateY(ServerLevel world) {
        return world.getMaxY() - 4;
    }

    /** y 往下 FLOOR_DOWN、往上 FLOOR_UP 格内离 y 最近的可站格（同距先下）；都不行原样返回 y（createGate 会判失败） */
    private int standNear(int x, int y, int z) {
        for (int d = 0; d <= FLOOR_DOWN; d++) {
            if (safe(new BlockPos(x, y - d, z))) return y - d;
            if (d > 0 && d <= FLOOR_UP && safe(new BlockPos(x, y + d, z))) return y + d;
        }
        return y;
    }

    /** (x, y, z) 及以下第一个非空气方块的上方一格；一直是空气则返回世界底 */
    private int floorBelow(int x, int y, int z) {
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos(x, y, z);
        for (; m.getY() >= world.getMinY(); m.move(Direction.DOWN)) {
            if (!clear(world.getBlockState(m))) return m.getY() + 1;
        }
        return world.getMinY();
    }

    private boolean safe(BlockPos stand) {
        // 门脚下按原版 PortalForcer.isValidPortalPos：任何实心方块（isSolid），不用白名单；另外不站在岩浆块这类会伤人的方块上（作者 11-17「看看原版逻辑」）
        BlockState floor = world.getBlockState(stand.below());
        return floor.isSolid() && !StandingSite.danger(floor) && airColumn(stand);
    }

    /**
     * 开门时当空气看的格，同原版 PortalForcer.isBlockStateValid：能直接被替换、又不是液体（空气、矮草、高草、花、枯灌木……）。作者 11-17：草地上召唤 JamatoP 只开出他那扇门，
     * 出兵门全部「没有可开门的位置」——矮草不是空气，站格与门框都判不过）。被门占掉的格关门时按原样放回（Placed.original）
     */
    static boolean clear(BlockState state) {
        return state.isAir() || state.canBeReplaced() && state.getFluidState().isEmpty();
    }

    private boolean airColumn(BlockPos stand) {
        return clear(world.getBlockState(stand)) && clear(world.getBlockState(stand.above())) && clear(world.getBlockState(stand.above(2)));
    }

    private void createGate(BlockPos stand, int face, boolean air) {
        if (stand.getY() < yMin || stand.getY() > yMax) return;
        if (air ? !airColumn(stand) : !safe(stand)) return;
        boolean alongX = face == 1 || face == 3;
        BlockPos o = frameOrigin(stand, face);
        List<BlockPos> platform = air ? platform(o, face, alongX) : List.of();
        List<Placed> placed = placeFrame(world, o, alongX, platform);
        if (placed == null) return;
        BlockPos spawn = air ? airSpawn(stand, face) : stand;
        Vec3 portalPos = alongX ? new Vec3(o.getX(), o.getY() + 1, o.getZ() + 0.5) : new Vec3(o.getX() + 0.5, o.getY() + 1, o.getZ());
        gates.add(new Gate(stand, face, spawn, portalPos, placed, layer));
        if (InputSession.debug) ModLog.LOG.info("[dbg] gate frame {} face {} spawn {}", o.toShortString(), face, spawn.toShortString());
        for (Placed b : placed) {
            shielded.add(b.pos().asLong());
            gateBlocks.add(b.pos());
            if (b.placed().is(Blocks.NETHER_PORTAL)) portalCells.put(b.pos().asLong(), gates.size() - 1);
        }
        for (BlockPos f : platform) shielded.add(f.asLong());
        opened++;
    }

    private static List<Placed> placeFrame(ServerLevel world, BlockPos o, boolean alongX, List<BlockPos> platform) {
        java.util.Map<BlockPos, BlockState> changes = new java.util.LinkedHashMap<>();
        List<BlockPos> inner = new ArrayList<>();
        BlockState obsidian = Blocks.OBSIDIAN.defaultBlockState();
        BlockState portal = Blocks.NETHER_PORTAL.defaultBlockState().setValue(NetherPortalBlock.AXIS, alongX ? Direction.Axis.X : Direction.Axis.Z);
        for (int i = -2; i <= 1; i++) {
            for (int j = 0; j <= 4; j++) {
                BlockPos c = alongX ? o.offset(i, j, 0) : o.offset(0, j, i);
                if (!clear(world.getBlockState(c))) return null;
                if (i >= -1 && i <= 0 && j >= 1 && j <= 3) inner.add(c);
                else changes.put(c, obsidian);
            }
        }
        AABB box = alongX
                ? new AABB(o.getX() - 2, o.getY(), o.getZ(), o.getX() + 2, o.getY() + 5, o.getZ() + 1)
                : new AABB(o.getX(), o.getY(), o.getZ() - 2, o.getX() + 1, o.getY() + 5, o.getZ() + 2);
        if (!world.getEntities(null, box).isEmpty()) return null;
        for (BlockPos c : inner) changes.put(c, portal);
        for (BlockPos f : platform) {
            BlockState original = world.getBlockState(f);
            if (!clear(original) && !original.is(Blocks.OBSIDIAN)) return null;
            for (int j = 1; j <= 3; j++) if (!clear(world.getBlockState(f.above(j)))) return null;
            for (int j = 1; j <= AIR_CLEARANCE; j++) if (!clear(world.getBlockState(f.below(j)))) return null;
            if (!original.is(Blocks.OBSIDIAN)) changes.put(f, obsidian);
        }
        if (!GateJournal.prepare(world, changes)) return null;
        List<Placed> placed = new ArrayList<>();
        for (var change : changes.entrySet()) {
            placed.add(new Placed(change.getKey(), world.getBlockState(change.getKey()), change.getValue()));
            world.setBlock(change.getKey(), change.getValue(), SET_FLAGS);
        }
        world.playSound(null, o.above(), SoundEvents.FLINTANDSTEEL_USE, SoundSource.BLOCKS, 1f, 1f);
        return placed;
    }

    private static Direction toStand(int face) {
        return switch (face) {
            case 1 -> Direction.SOUTH;
            case 3 -> Direction.NORTH;
            case 2 -> Direction.WEST;
            default -> Direction.EAST;
        };
    }

    /** 悬空门平台：门内框两列 × 门前、门后各 1 格 */
    private static List<BlockPos> platform(BlockPos o, int face, boolean alongX) {
        Direction along = alongX ? Direction.EAST : Direction.SOUTH;
        List<BlockPos> out = new ArrayList<>();
        for (int i = -1; i <= 0; i++) {
            for (int d : new int[]{-1, 1}) out.add(o.relative(along, i).relative(toStand(face), d));
        }
        return out;
    }

    private static void restoreBlocks(ServerLevel world, List<Placed> blocks) {
        for (int i = blocks.size() - 1; i >= 0; i--) {
            Placed p = blocks.get(i);
            if (world.getBlockState(p.pos()) == p.placed()) world.setBlock(p.pos(), p.original(), SET_FLAGS);
        }
    }

    // ---------------- 出兵 ----------------

    /** squads = 本轮送哪些编队（null = 全部）；只在开新一轮时定下，暂停后继续沿用 */
    public String deploy(MinecraftServer server, java.util.Set<Integer> squads) {
        return deploy(server, squads, army);
    }

    public String deploy(MinecraftServer server, java.util.Set<Integer> squads, GateArmy forArmy) {
        if (closing) return "这一批正在关门";
        if (all && !gates.isEmpty() && intactCount() == 0) return TntBombard.ALL_DESTROYED;
        if (roundDone || battle < 0) {
            java.util.Set<Integer> copy = squads == null ? null : java.util.Set.copyOf(squads);
            if (forArmy == null || forArmy == army) {
                this.squads = copy;
                squadMap.clear();
            } else {
                squadMap.put(forArmy, copy);
            }
            int n = deployableCount(server, this);
            if (n == 0 && copy != null) return "所选编队没有待命 Bot";
            if (n == 0) return "没有待命单位：先点「生成」，或给队友加 ns.deploy 标签";
            if (roundDone) {
                // 同一圈门再来一轮
                roundDone = false;
                battle = -1;
            }
            requested = n;
            spawned = 0;
            StrikeSettings s = owner == null ? null : NullStrike.peekSettings(owner, army.faction());
            if (s == null) s = startSettings;
            // 节拍按这支军队的门能用的取（下界王国固定成对，design/army_model.md S6.1）
            plan = DeployPlan.of(s, n, gates.size()).with(s.cadence(army.gateRules()));
            gateDef = army.gateRules();
            pairOut = new UUID[0][];
            pairAt = new int[0];
        } else if (squads != null && !java.util.Set.copyOf(squads).equals(this.squads)) {
            return "这一轮还没送完，编队不能改；继续出兵不写编队，或等这一轮送完";
        }
        mode = Mode.ARMY;
        send = true;
        say(server, "出兵：" + requested + " 名" + (all ? "" : "（门全开后开始）"),
                ChatFormatting.LIGHT_PURPLE);
        return null;
    }

    public void hold(MinecraftServer server) {
        send = false;
        say(server, "已暂停出兵，门仍开着", ChatFormatting.GRAY);
    }

    /**
     * 按本轮出兵方式送这一 tick 的兵，返回本轮是否结束。落脚点不安全的门这一 tick 跳过。
     * 分批式：普通波每座门送 plan.wave 名（指挥官和重锤手留到指挥官波），波数按本轮人数定（DeployPlan.waves）；指挥官波先送指挥官和重锤手，
     * 再把剩下的全部送完（只剩本轮开始后上线的和被跳过的门少送的），顺延到安全的门。
     * 单波：每座门送 1 名，指挥官和重锤手排最前；没有可送的、也没有等上线的待命兵就结束（等上线的不算送完）。
     * 成对（作者 11-15）：每座门一次送 2 名、门的两列各一名，顺序同单波；上一对都走开了（DeployPlan.pairDue）才送下一对；结束条件同单波。
     * 第二列的落脚点不安全的门这一次只送 1 名（不因为半边门口不能站就整座门不出兵）
     */
    private boolean deployTick(MinecraftServer server) {
        int g = gates.size();
        // 门全被破坏：这一轮到此为止（design/tnt_minecart.md §4.3）
        if (intactCount() == 0) {
            say(server, TntBombard.ALL_DESTROYED, ChatFormatting.RED);
            return true;
        }
        if (plan.pairs()) {
            if (pairAt.length < g) {
                int had = pairAt.length;
                pairOut = java.util.Arrays.copyOf(pairOut, g);
                pairAt = java.util.Arrays.copyOf(pairAt, g);
                java.util.Arrays.fill(pairAt, had, g, Integer.MIN_VALUE / 2);
            }
            boolean empty = false;
            for (int gi = 0; gi < g && !empty; gi++) {
                Gate gate = gates.get(gi);
                if (!intact(gi) || !safe(gate.spawn()) || !pairDue(server, gi)) continue;
                UUID[] out = new UUID[2];
                int n = safe(column(gate.spawn(), gate.face(), 1)) ? 2 : 1;
                for (int col = 0; col < n; col++) {
                    Entity e = sendAt(server, gate, true, column(gate, col), column(gate.spawn(), gate.face(), col), col);
                    if (e == null) {
                        empty = true;
                        break;
                    }
                    out[col] = e.getUUID();
                }
                if (out[0] != null) {
                    pairOut[gi] = out;
                    pairAt[gi] = battle;
                }
            }
            return empty && stagedPending() == 0;
        }
        if (plan.surge()) {
            boolean empty = false;
            for (int gi = 0; gi < g; gi++) {
                Gate gate = gates.get(gi);
                if (intact(gi) && safe(gate.spawn()) && !sendOne(server, gate, true)) {
                    empty = true;
                    break;
                }
            }
            return empty && stagedPending() == 0;
        }
        int per = plan.perGate(battle);
        if (per > 0) {
            for (int gi = 0; gi < g; gi++) {
                Gate gate = gates.get(gi);
                if (!intact(gi) || !safe(gate.spawn())) continue;
                for (int i = 0; i < per; i++) if (!sendOne(server, gate, false)) break;
            }
        } else if (battle == plan.commandTick()) {
            int unsafe = 0;
            for (int gi = 0; unsafe < g; gi++) {
                Gate gate = gates.get(gi % g);
                if (!intact(gi % g) || !safe(gate.spawn())) {
                    unsafe++;
                    continue;
                }
                unsafe = 0;
                if (!sendOne(server, gate, true)) break;
            }
        }
        return plan.batchOver(battle);
    }

    /** 门框的走向（内框两列沿这个方向排）：face 1 / 3 的门沿 X，其余沿 Z；出兵点在序号 0 的那一列，另一列在它的反方向一格 */
    private static Direction axis(int face) {
        return face == 1 || face == 3 ? Direction.EAST : Direction.SOUTH;
    }

    /** 成对时第 col 列的落脚点（col 0 = 现有的出兵点） */
    static BlockPos column(BlockPos spawn, int face, int col) {
        return col == 0 ? spawn : spawn.relative(axis(face), -1);
    }

    /** 成对时兵落在内框的哪一点：自己那一列的正中，往出口那边偏 PAIR_LEAN 格——出门走最近的门外格，不偏的话前后两格一样近，有的朝向会从背面出 */
    static final double PAIR_LEAN = 0.2;

    private static Vec3 column(Gate gate, int col) {
        Direction a = axis(gate.face()), d = toStand(gate.face());
        double side = col == 0 ? 0.5 : -0.5;
        return gate.portal().add(a.getStepX() * side + d.getStepX() * PAIR_LEAN, 0, a.getStepZ() * side + d.getStepZ() * PAIR_LEAN);
    }

    /** 这座门的上一对都走开了、隔够了（DeployPlan.pairDue）。按记下的 UUID 查人，不扫实体：出兵中每 tick 每座门至多 2 次查表 */
    private boolean pairDue(MinecraftServer server, int gi) {
        int since = battle - pairAt[gi];
        boolean cleared = true;
        if (pairOut[gi] != null && since < gateDef.pairWait()) {
            Vec3 at = gates.get(gi).portal();
            for (UUID id : pairOut[gi]) {
                ServerPlayer q = id == null ? null : server.getPlayerList().getPlayer(id);
                if (q == null || !WorldScope.same(q, world) || !q.isAlive()) continue;
                double dx = q.getX() - at.x, dz = q.getZ() - at.z;
                if (dx * dx + dz * dz < DeployPlan.PAIR_CLEAR * DeployPlan.PAIR_CLEAR) cleared = false;
            }
        }
        return DeployPlan.pairDue(since, cleared, gateDef.pairGap(), gateDef.pairWait());
    }

    /**
     * 成对出门后先走到哪（作者 11-15「如果是安全地形就往前走两格」）：这一列门前第 1 … step 格都安全才有，否则 null（留在门口照旧）。
     * 安全 = 脚下那格顶面完整且不是岩浆块、两格高的身位没有碰撞也没有流体和火、与出兵点同一高度（低一格就算台边）。
     * 每名兵出门那一刻查一次，3 × step 次方块读取
     */
    Vec3 stepPoint(Gate gate, int col, int step) {
        if (step <= 0) return null;
        Direction d = toStand(gate.face());
        BlockPos base = frameOrigin(gate.stand(), gate.face()).relative(axis(gate.face()), col == 0 ? 0 : -1);
        base = new BlockPos(base.getX(), gate.spawn().getY(), base.getZ());
        for (int k = 1; k <= step; k++) if (!walkable(base.relative(d, k))) return null;
        return Vec3.atBottomCenterOf(base.relative(d, step));
    }

    private boolean walkable(BlockPos feet) {
        BlockState floor = world.getBlockState(feet.below());
        if (!floor.isFaceSturdy(world, feet.below(), Direction.UP) || floor.is(Blocks.MAGMA_BLOCK)) return false;
        for (BlockPos b : new BlockPos[]{feet, feet.above()}) {
            BlockState s = world.getBlockState(b);
            if (!s.getCollisionShape(world, b).isEmpty() || !s.getFluidState().isEmpty() || s.is(net.minecraft.tags.BlockTags.FIRE)) return false;
        }
        return true;
    }

    /** 背对传送门、面朝圈内 */
    private static float yawFor(int face) {
        return switch (face) {
            case 1 -> 0f;
            case 2 -> 90f;
            case 3 -> 180f;
            default -> -90f;
        };
    }

    private int stagedPending() {
        int n = 0;
        for (GateArmy a : armies()) n += a.stagedPending(squadsOf(a));
        return n;
    }

    /** 这一批门能送的：各军队按各自的范围算，带标签的玩家 / 生物只算一次 */
    public static int deployableCount(MinecraftServer server, StrikeJob job) {
        if (job.also.isEmpty()) return deployableCount(server, job.army, job.squads);
        int n = 0;
        for (GateArmy a : job.armies()) n += NullStrike.gateRoster.pending(a, job.squadsOf(a));
        for (ServerPlayer p : server.getPlayerList().getPlayers()) if (job.eligible(p)) n++;
        if (job.squads != null) return n;
        for (ServerLevel w : server.getAllLevels())
            for (Entity c : w.getAllEntities()) if (!(c instanceof ServerPlayer) && c.getTags().contains(DEPLOY_TAG)) n++;
        return n;
    }

    private boolean eligible(ServerPlayer p) {
        for (GateArmy a : armies()) if (eligible(p, a, squadsOf(a))) return true;
        return false;
    }

    /** 带标签、等着出的单位数（含刚生成还没上线的待命兵） */
    public static int deployableCount(MinecraftServer server) {
        return deployableCount(server, NullStrike.job == null ? null : NullStrike.job.army, null);
    }

    /**
     * army 不为 null：别的军队的兵不算（带标签的玩家是全服的，不筛的话一支军队的门会把另一支的待命兵也送出去）；
     * squads 不为 null：只算这些编队的待命兵（队友、生物不算）
     */
    public static int deployableCount(MinecraftServer server, GateArmy army, java.util.Set<Integer> squads) {
        int n = NullStrike.gateRoster.pending(army, squads);
        for (ServerPlayer p : server.getPlayerList().getPlayers()) if (eligible(p, army, squads)) n++;
        if (squads != null) return n;
        for (ServerLevel w : server.getAllLevels()) {
            for (Entity c : w.getAllEntities()) {
                if (!(c instanceof ServerPlayer) && c.getTags().contains(DEPLOY_TAG)) n++;
            }
        }
        return n;
    }

    private static boolean commanderClass(ServerPlayer p) {
        String name = p.getName().getString();
        return NullStrike.gateRoster.vanguard(name);
    }

    private static boolean isSoldier(ServerPlayer p) {
        return NullStrike.gateRoster.soldier(p.getName().getString());
    }

    /** 带标签、没被别的投送占用的玩家；squads 不为 null 时还要是这些编队的 NULL 兵 */
    public static boolean eligible(ServerPlayer p, GateArmy army, java.util.Set<Integer> squads) {
        String name = p.getName().getString();
        var unit = NullStrike.gateRoster.unit(p);
        if (unit != null && !NullStrike.gateRoster.canDeploy(unit, army)) return false;
        if (!p.getTags().contains(DEPLOY_TAG) || DeploymentReservations.reserved(name.toLowerCase(java.util.Locale.ROOT))
                || io.github.noncontextual.playerecho.kits.EquipmentEscrow.held(p)) return false;
        return squads == null || unit != null && NullStrike.gateRoster.inSquads(unit, name, squads);
    }

    private Entity next(MinecraftServer server, boolean commanderWave) {
        List<ServerPlayer> players = new ArrayList<>();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) if (eligible(p)) players.add(p);
        if (commanderWave) {
            for (ServerPlayer p : players) if (commanderClass(p)) return p;
        }
        for (ServerPlayer p : players) if (!isSoldier(p)) return p;
        for (ServerPlayer p : players) if (isSoldier(p) && !commanderClass(p)) return p;
        if (squads != null) return null;
        for (ServerLevel w : server.getAllLevels()) {
            for (Entity c : w.getAllEntities()) {
                if (!(c instanceof ServerPlayer) && c.getTags().contains(DEPLOY_TAG)) return c;
            }
        }
        return null;
    }

    /**
     * 送出一个：NULL 和重锤手传送进传送门内框，恢复行动后自己走出来；玩家和生物落在门前
     * （生物进了传送门内框会被立刻传去下界）。先摘标签，失败挂回。返回是否还有东西可送。
     */
    private boolean sendOne(MinecraftServer server, Gate gate, boolean commanderWave) {
        return sendAt(server, gate, commanderWave, gate.portal(), gate.spawn(), -1) != null;
    }

    /**
     * 送出一个到这座门的 portal（兵）/ spawn（玩家和生物）；返回送出的对象（传送失败、标签挂回的也返回它），没有可送的为 null。
     * col ≥ 0 = 成对节拍的第几列：兵出门后前方安全就先走到 stepPoint（LeaderArmy.stepOut），再听编队命令
     */
    private Entity sendAt(MinecraftServer server, Gate gate, boolean commanderWave, Vec3 portal, BlockPos spawn, int col) {
        Entity e = next(server, commanderWave);
        if (e == null) return null;
        e.removeTag(DEPLOY_TAG);
        float yaw = yawFor(gate.face());
        boolean ok;
        if (e instanceof ServerPlayer p && isSoldier(p)) {
            String name = p.getName().getString();
            ok = NullStrike.gateRoster.release(server, name, world, portal, yaw, hunt);
            BotUnit u = ok && col >= 0 ? NullStrike.gateRoster.unit(p) : null;
            Vec3 to = u == null || u.standalone() ? null : stepPoint(gate, col, gateDef.pairStep());
            if (to != null) u.gateStep = new UnitOrders.GateStep(new UnitOrders.Pt(WorldScope.id(world), to.x, to.y, to.z, yaw),
                    server.getTickCount() + UnitOrders.GateStep.TICKS);
        } else {
            Vec3 pos = Vec3.atBottomCenterOf(spawn);
            ok = e.teleportTo(world, pos.x, pos.y, pos.z, Set.of(), e instanceof ServerPlayer ? yaw : e.getYRot(), e.getXRot(), false);
        }
        if (ok) spawned++;
        else e.addTag(DEPLOY_TAG);
        return e;
    }

    // ---------------- 收尾 ----------------

    // ---------------- 按顺序关门（作者 11-15「关门可以带粒子效果」「关门也可以选择顺序 / 间隔时间」「还有随机关」） ----------------

    /** 正在一座座关：不再出兵，关完 finished */
    public boolean closing;
    private final ArrayDeque<Integer> closeQueue = new ArrayDeque<>();
    private int closeDelay;
    /** 军队解散 / 清军拆门（gate_network_1210 §1.6）：每座门各自随机延迟，不按这一批的关门设置 */
    boolean demolish;
    static final int DEMOLISH_MIN = 5, DEMOLISH_MAX = 60, WRECK_CHECK = 20;
    /** 坏门（门方块缺了）→ 到这一 tick 拆掉剩下的门框 */
    private final it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap wrecks = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();
    private final java.util.BitSet wreckDone = new java.util.BitSet();

    /** 被炸坏或不完整的门（§1.6）：发现后随机延迟拆掉残框，还原原方块 */
    private void wreckTick() {
        if (ticked % WRECK_CHECK == 0)
            for (int i = 0; i < gates.size(); i++)
                if (!wreckDone.get(i) && !wrecks.containsKey(i) && loaded(i) && !intact(i)) wrecks.put(i, ticked + DEMOLISH_MIN + rng.nextInt(DEMOLISH_MAX - DEMOLISH_MIN));
        if (wrecks.isEmpty()) return;
        var it = wrecks.int2IntEntrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            int i = e.getIntKey();
            if (ticked < e.getIntValue() || !loaded(i)) continue;
            it.remove();
            retire(i);
            breakSounds(gates.get(i));
        }
    }

    /**
     * 一座门的方块就地还原、当场了结：门方块不再算入口、预写日志关掉、记成已还原（wreckDone）。之后 abort / 存档都跳过它，
     * 同一位置后来重搭的门不会被这一批再还原一遍（12-10 审阅 #3）
     */
    private void retire(int i) {
        if (wreckDone.get(i)) return;
        wreckDone.set(i);
        destroyed.set(i);
        Gate gate = gates.get(i);
        restoreBlocks(world, gate.blocks());
        for (Placed p : gate.blocks()) {
            gateBlocks.remove(p.pos());
            portalCells.remove(p.pos().asLong());
            GateJournal.close(world, p.pos());
        }
    }

    /** -Dplayerecho.gateCloseParticles=false：关门不放粒子 */
    static boolean closeParticles() {
        return !"false".equals(SwitchRegistry.property("playerecho.gateCloseParticles"));
    }

    /** 每座门关的那一刻放一团反向传送门粒子（原版粒子，附近的人看得见）：一座门一次，只在关门时 */
    static final int CLOSE_PARTICLES = 40;
    static final int BREAK_PARTICLES = 12;

    /**
     * 按这一批开门时的设置关：一齐 = 当场全关（同 abort）；其余每隔 closeInterval tick 关一座，随机的间隔在 1–closeInterval 之间抽。
     * 离首领近的先 = 按开始关的那一刻首领（不在线时开门人）的位置排；都不在 = 按开门顺序
     */
    void beginClose(MinecraftServer server) {
        if (closing || finished) return;
        StrikeSettings.CloseOrder order = demolish ? StrikeSettings.CloseOrder.RANDOM
                : startSettings.closeOrder == null ? StrikeSettings.CloseOrder.ALL : startSettings.closeOrder;
        if (order == StrikeSettings.CloseOrder.ALL || gates.size() <= 1) {
            abort();
            return;
        }
        closing = true;
        send = false;
        List<Integer> idx = new ArrayList<>();
        for (int i = 0; i < gates.size(); i++) idx.add(i);
        switch (order) {
            case REVERSE -> java.util.Collections.reverse(idx);
            case RANDOM -> {
                for (int i = idx.size() - 1; i > 0; i--) java.util.Collections.swap(idx, i, rng.nextInt(i + 1));
            }
            case NEAREST -> {
                UUID who = army.leader() != null ? army.leader() : owner;
                ServerPlayer p = who == null ? null : server.getPlayerList().getPlayer(who);
                if (p != null && WorldScope.same(p, world)) {
                    Vec3 at = p.position();
                    idx.sort(java.util.Comparator.comparingDouble(i -> gates.get(i).portal().distanceToSqr(at)));
                }
            }
            default -> {
            }
        }
        closeQueue.addAll(idx);
        closeDelay = 0;
    }

    /** 关的那一 tick：到点了关下一座，关完收尾 */
    private void closeTick() {
        if (--closeDelay > 0) return;
        Integer gi = closeQueue.poll();
        if (gi != null) {
            shut(gi);
            int gap = Math.max(1, startSettings.closeInterval);
            closeDelay = demolish ? demolishGap()
                    : startSettings.closeOrder == StrikeSettings.CloseOrder.RANDOM ? 1 + rng.nextInt(gap) : gap;
        }
        if (closeQueue.isEmpty()) abort();
    }

    /** 拆门的间隔：门少（≤ 4）每座随机 5–59 tick；门多时压短，整批大约 12 秒内拆完（12-10 审阅 #11：128 座逐座累加要 6 分多钟） */
    private int demolishGap() {
        if (gates.size() <= 4) return DEMOLISH_MIN + rng.nextInt(DEMOLISH_MAX - DEMOLISH_MIN);
        return 1 + rng.nextInt(Math.max(2, DEMOLISH_MAX * 4 / gates.size()));
    }

    /** 拆一座门：仍是我们放的方块就换回原方块，门方块不再算这一批的门；放粒子 */
    private void shut(int gi) {
        Gate gate = gates.get(gi);
        retire(gi);
        breakSounds(gate);
        if (closeParticles()) world.sendParticles(net.minecraft.core.particles.ParticleTypes.REVERSE_PORTAL, gate.portal().x, gate.portal().y + 0.5, gate.portal().z,
                CLOSE_PARTICLES, 0.4, 1.0, 0.4, 0.05);
    }

    /**
     * 关门的声音（作者 11-15 晚「关掉用原版方块破坏的音效（传送门和黑曜石）」）：门里放过的每种方块（黑曜石、传送门）在门中心各放一次
     * 原版破坏音（同原版挖掉方块：方块音组的破坏音，音量 (v + 1) / 2、音调 × 0.8），不放破坏粒子
     */
    private void breakSounds(Gate gate) {
        Set<net.minecraft.world.level.block.Block> played = new java.util.HashSet<>();
        for (Placed p : gate.blocks()) {
            // 原版碎块粒子（作者 11-15 夜「粒子还是要的吧」）：每块 BREAK_PARTICLES 粒（原版挖一块是 64 粒，一座门约 20 块，十座一齐关太多），关门粒子开关管
            if (closeParticles() && !p.placed().isAir())
                world.sendParticles(new net.minecraft.core.particles.BlockParticleOption(net.minecraft.core.particles.ParticleTypes.BLOCK, p.placed()),
                        p.pos().getX() + 0.5, p.pos().getY() + 0.5, p.pos().getZ() + 0.5, BREAK_PARTICLES, 0.25, 0.25, 0.25, 0.05);
            if (!played.add(p.placed().getBlock())) continue;
            var group = p.placed().getSoundType();
            world.playSound(null, gate.portal().x, gate.portal().y + 0.5, gate.portal().z, group.getBreakSound(), SoundSource.BLOCKS,
                    (group.getVolume() + 1f) / 2f, group.getPitch() * 0.8f);
        }
    }

    /** 关门：仍是我们放的方块就换回原方块，再释放本次加载的区块。已出的兵不收回。 */
    public void abort() {
        boolean puff = !closing && closeParticles();
        for (int gi = gates.size() - 1; gi >= 0; gi--) {
            Gate gate = gates.get(gi);
            if (wreckDone.get(gi)) continue;
            restoreBlocks(world, gate.blocks());
            if (!destroyed.get(gi)) breakSounds(gate);
            // 一齐关：每座门一团粒子（按顺序关的已在各自那一刻放过）
            if (puff && !destroyed.get(gi)) world.sendParticles(net.minecraft.core.particles.ParticleTypes.REVERSE_PORTAL, gate.portal().x, gate.portal().y + 0.5, gate.portal().z,
                    CLOSE_PARTICLES, 0.4, 1.0, 0.4, 0.05);
        }
        closeQueue.clear();
        for (ChunkPos c : owned) world.setChunkForced(c.x, c.z, false);
        // No synchronous world flush here (it stalled the tick): records are only marked closed and retired after a later save.
        for (int gi = 0; gi < gates.size(); gi++) if (!wreckDone.get(gi)) for (Placed block : gates.get(gi).blocks()) GateJournal.close(world, block.pos());
        for (ChunkPos chunk : owned) GateJournal.closeChunk(world, chunk);
        gates.clear();
        portalCells.clear();
        GateNetwork.forget(this);
        WorldState.save();
        gateBlocks.clear();
        owned.clear();
        finished = true;
    }

    // ---------------- 门网络（gate_network_1210） ----------------

    /** pos 是这一批第几座门的门方块；不是返回 −1 */
    public int gateAt(ServerLevel w, BlockPos pos) {
        return w == world && !finished && !closing ? portalCells.get(pos.asLong()) : -1;
    }

    /** 第 i 座门能当出口：门完好、落点能站 */
    public boolean exitUsable(int i) {
        if (closing || i < 0 || i >= gates.size() || destroyed.get(i)) return false;
        // 没加载的门按上次知道的算（不为查门同步加载区块），传送过去时原版会加载
        return !loaded(i) || intact(i) && safe(gates.get(i).spawn());
    }

    private boolean loaded(int i) {
        return world.hasChunkAt(gates.get(i).spawn());
    }

    /** gate_network_1210 §1.1 存档：没坏的门的形状与放下的方块（原方块在 GateJournal 里） */
    public com.google.gson.JsonArray saveGates() {
        com.google.gson.JsonArray out = new com.google.gson.JsonArray();
        for (int i = 0; i < gates.size(); i++) {
            if (destroyed.get(i)) continue;
            Gate g = gates.get(i);
            com.google.gson.JsonObject row = new com.google.gson.JsonObject();
            row.addProperty("stand", g.stand().asLong());
            row.addProperty("face", g.face());
            row.addProperty("spawn", g.spawn().asLong());
            com.google.gson.JsonArray portal = new com.google.gson.JsonArray();
            portal.add(g.portal().x); portal.add(g.portal().y); portal.add(g.portal().z);
            row.add("portal", portal);
            row.addProperty("layer", g.layer());
            com.google.gson.JsonArray blocks = new com.google.gson.JsonArray();
            for (Placed b : g.blocks()) {
                com.google.gson.JsonObject cell = new com.google.gson.JsonObject();
                cell.addProperty("pos", b.pos().asLong());
                cell.add("before", BlockState.CODEC.encodeStart(com.mojang.serialization.JsonOps.INSTANCE, b.original()).getOrThrow());
                cell.add("after", BlockState.CODEC.encodeStart(com.mojang.serialization.JsonOps.INSTANCE, b.placed()).getOrThrow());
                blocks.add(cell);
            }
            row.add("blocks", blocks);
            out.add(row);
        }
        return out;
    }

    /** 存进存档的门（没坏的）放下的方块位置：只有它们的 GateJournal 记录标成网络门，坏门残框照旧由开服回滚还原 */
    public List<BlockPos> heldPositions() {
        List<BlockPos> out = new ArrayList<>();
        for (int i = 0; i < gates.size(); i++) if (!destroyed.get(i)) for (Placed b : gates.get(i).blocks()) out.add(b.pos());
        return out;
    }

    /** 停服存档后从内存放下这一批：不还原方块（方块留在世界里，下次开服 GateSave 重建） */
    public void detach() {
        releaseChunks();
        gates.clear();
        portalCells.clear();
        gateBlocks.clear();
        GateNetwork.forget(this);
        finished = true;
    }

    /** 开服时按存档重建一批留着的门（全开、这一轮已出完、不挂强制加载票）；一座门都读不出来返回 null */
    public static StrikeJob restore(ServerLevel world, StrikeSettings s, UUID owner, String targetName, com.google.gson.JsonArray rows) {
        List<Gate> read = new ArrayList<>();
        for (var e : rows) {
            com.google.gson.JsonObject row = e.getAsJsonObject();
            List<Placed> blocks = new ArrayList<>();
            for (var c : row.getAsJsonArray("blocks")) {
                com.google.gson.JsonObject cell = c.getAsJsonObject();
                var before = BlockState.CODEC.parse(com.mojang.serialization.JsonOps.INSTANCE, cell.get("before")).result();
                var after = BlockState.CODEC.parse(com.mojang.serialization.JsonOps.INSTANCE, cell.get("after")).result();
                if (before.isEmpty() || after.isEmpty()) throw new IllegalArgumentException("bad block state");
                blocks.add(new Placed(BlockPos.of(cell.get("pos").getAsLong()), before.get(), after.get()));
            }
            var portal = row.getAsJsonArray("portal");
            read.add(new Gate(BlockPos.of(row.get("stand").getAsLong()), row.get("face").getAsInt(), BlockPos.of(row.get("spawn").getAsLong()),
                    new Vec3(portal.get(0).getAsDouble(), portal.get(1).getAsDouble(), portal.get(2).getAsDouble()), blocks, row.get("layer").getAsInt()));
        }
        if (read.isEmpty()) return null;
        StrikeSettings use = StrikeSettings.copy(s);
        use.gates = Math.clamp(read.size(), 1, 128);
        use.layers = 1;
        StrikeJob job = new StrikeJob(world, read.getFirst().stand(), use,
                new StrikeLayouts.Layout(1, List.of(new StrikeLayouts.Site(0, 0, 0))), owner, null, targetName,
                io.github.noncontextual.playerecho.brain.core.GlobalRng.INSTANCE, StrikeSettings.Density.NORMAL);
        job.pending.clear();
        job.loading = false;
        job.all = true;
        job.roundDone = true;
        for (Gate g : read) {
            job.gates.add(g);
            for (Placed b : g.blocks()) {
                job.shielded.add(b.pos().asLong());
                job.gateBlocks.add(b.pos());
                if (b.placed().is(Blocks.NETHER_PORTAL)) job.portalCells.put(b.pos().asLong(), job.gates.size() - 1);
            }
            job.opened++;
        }
        job.releaseChunks();
        return job;
    }

    /** 留门（gate_network_1210 §1.1）：放掉开门时挂的强制加载票，门所在区块按原版规则加载 / 卸载 */
    public void releaseChunks() {
        for (ChunkPos c : owned) world.setChunkForced(c.x, c.z, false);
        for (ChunkPos chunk : owned) GateJournal.closeChunk(world, chunk);
        owned.clear();
    }

    public Vec3 exitPos(int i) {
        return Vec3.atBottomCenterOf(gates.get(i).spawn());
    }

    public LongSet portalCellsOf(int i) {
        LongOpenHashSet out = new LongOpenHashSet();
        for (Placed b : gates.get(i).blocks()) if (b.placed().is(Blocks.NETHER_PORTAL)) out.add(b.pos().asLong());
        return out;
    }

    /** 从第 i 座门出来：站在出兵点、背对门 */
    public TeleportTransition exitTransition(int i, Entity e, TeleportTransition.PostTeleportTransition after) {
        Gate g = gates.get(i);
        return new TeleportTransition(world, exitPos(i), Vec3.ZERO, yawFor(g.face()), e.getXRot(), TeleportTransition.PLAY_PORTAL_SOUND.then(after));
    }

    boolean isGateBlock(ServerLevel w, BlockPos pos) {
        return w == world && gateBlocks.contains(pos);
    }

    public String status() {
        if (closing) return "关门中，还有 " + closeQueue.size() + " 座";
        if (loading) return "加载区块中";
        if (!all) return "开门中 " + opened + " 座（层 " + (layer + 1) + "/" + layers + "）";
        if (!send) {
            if (mode == Mode.NONE) return "门已开 " + opened + " 座，等待出兵";
            if (roundDone) return "本轮出兵完毕 " + spawned + "/" + requested;
            return "已暂停";
        }
        return "出兵中 " + spawned + "/" + requested;
    }

    /**
     * 出兵 / 暂停 / 开门进度（阵营行动回执）：发给开门的人与当前 NULL 领袖的动作栏（leader_commands §9.1：阵营行动回执进动作栏，不进聊天栏；
     * 审计 #11）。color 只留作调用处的语义，动作栏是纯文本
     */
    private void say(MinecraftServer server, String msg, ChatFormatting color) {
        // 自动批次（boss / 自动化）没有开门人看动作栏：写日志，卡住时有迹可查
        if (owner == null) ModLog.LOG.info("[strike] auto {} @ {} {} {}: {}", army == null ? "?" : army.faction(), x, y, z, msg);
        ServerPlayer o = owner == null ? null : server.getPlayerList().getPlayer(owner);
        NullStrike.gateRoster.notify(o, msg);
        UUID lead = army.leader();
        if (lead != null && !lead.equals(owner)) NullStrike.gateRoster.notify(server.getPlayerList().getPlayer(lead), msg);
    }
}
