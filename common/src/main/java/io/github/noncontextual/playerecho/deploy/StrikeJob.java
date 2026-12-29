package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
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
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.NetherPortalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.portal.TeleportTransition;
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
    static final int GAP = 6;
    /** 各层门位逐门错开的幅度（格） */
    static final int JITTER = 3;
    /** 贴地表层中心离地表 > 2 格（屋里、洞里）时，在中心 y 往下 / 往上这么多格内找可站的地板（4n②） */
    static final int FLOOR_DOWN = 4, FLOOR_UP = 2;
    /** 悬空门平台离地至少这么多格空气，否则看起来像贴地门（2026-10-26 作者：选了悬空却有门生成在地上） */
    static final int AIR_CLEARANCE = 4;
    private static final int LOAD_TIMEOUT = 200;
    private static final int SET_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    public static final String DEPLOY_TAG = "ns.deploy";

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
    final StrikeSettings.Placement placement;
    final int interval;
    private final int layers;
    private final int gateCount;
    /** random 形状（4n①）：每层重抽变体并旋转 / 镜像，各层（含底层）逐门错开，门向四向随机 */
    final boolean randomShape;
    private final List<StrikeLayouts.Site> base;
    /** 密度（design/tnt_minecart.md §1）：标准档不做任何换算、不多抽随机数，门位与改前逐位相同 */
    final StrikeSettings.Density density;
    /** 贴紧档：由内向外的候选偏移（一层用一遍，cursor 只往前走：跳过的格之后只会更挤） */
    final List<int[]> packed;
    int packedCursor, packedLayer = -1;
    /** 浮空高度（design/tnt_minecart.md §4.2）：悬空的门出射点到推算落点至少这么多格；推算用开门人这时的轰炸设置 */
    final int hoverMinDrop;
    final TntPlan.Settings probeSettings;
    /** 第一层悬空门里抬得最多的格数：上层整体先抬这么多，层距只会变大 */
    int hoverLift;
    final ArrayDeque<StrikeLayouts.Site> pending;
    final UUID owner;
    final UUID hunt;
    /** 开门时的设置；出兵方式在每轮开始时从开门人当前的设置取，开门人的设置不在内存时退回这一份 */
    final StrikeSettings startSettings;
    /** 门位随机（作者 10-27：方向随机、各层位置随机）；同一局的布局表也从这里取 */
    final Rng rng;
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
    final java.util.BitSet destroyed = new java.util.BitSet();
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
    final Set<BlockPos> gateBlocks = new HashSet<>();
    /** 门方块格 → 第几座门（gate_network_1210：进门那一刻查是哪座门） */
    final it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap portalCells = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();
    {
        portalCells.defaultReturnValue(-1);
    }
    /** 这一批门开着网络功能（gate_network_1210 §12.1 #1，含出兵门与 TNT 矿车轰炸门，缺省开）：关 = 普通地狱门，走原版去下界并退出全服门网 */
    public boolean network = true;

    private boolean loading = true;
    private int wait;
    int delay;
    int layer;
    int curY;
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
    final java.util.Map<GateArmy, java.util.Set<Integer>> squadMap = new java.util.IdentityHashMap<>();

    /** 这批门里 a 这支军队按哪些编队送：优先按军队记录的编队筛，否则主军队 = squads，一起出兵的 = 全部 */
    java.util.Set<Integer> squadsOf(GateArmy a) {
        return squadMap.containsKey(a) ? squadMap.get(a) : (a == army ? squads : null);
    }

    /** 开门的玩家（自动批次为 null 或 boss 的 UUID） */
    UUID owner() {
        return owner;
    }
    /** 成对节拍：每座门上一对送出的两名（实体 UUID，没有为 null）和送出时的 battle；每轮开始时清空，出兵时按门数补齐（下令时门可能还没开完） */
    UUID[][] pairOut = new UUID[0][];
    int[] pairAt = new int[0];
    /** 这支军队的门的成对参数（阵营文件 deploy.gate），每轮开始时取 */
    GateRules gateDef = GateRules.DEFAULT;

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
    int fixedFace;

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
    /** 贴地的一批里每座门改开在半空的概率（GROUP1226）；hovering = 正在选位的这一座 */
    double airShare;
    boolean hovering;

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
        int minY = GateSiting.minGateY(world), maxY = GateSiting.maxGateY(world);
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
        if (!closingDown.closing && !loading) closingDown.wreckTick();
        if (closingDown.closing) {
            closingDown.closeTick();
            return;
        }
        if (loading) {
            wait++;
            if (need != null ? need.stream().allMatch(world::areEntitiesLoaded) : chunks.stream().allMatch(c -> world.areEntitiesLoaded(c.toLong()))) {
                loading = false;
                say(server, interval == 0 ? "地狱门同时开启" : "地狱门依次开启", ChatFormatting.DARK_PURPLE);
            } else if (wait >= LOAD_TIMEOUT) {
                say(server, "区块加载超时，已取消开门", ChatFormatting.RED);
                abort();
            }
            return;
        }
        if (interval == 0) {
            while (!pending.isEmpty() || layer < layers - 1) {
                if (!pending.isEmpty()) siting.nextGate();
                else {
                    layer++;
                    curY = y + layer * GAP;
                    pending.addAll(randomShape ? StrikeLayouts.randomLayer(gateCount, rng) : base);
                }
            }
        } else {
            delay--;
            if (delay <= 0 && !pending.isEmpty()) {
                siting.nextGate();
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
            if (deploying.deployTick(server)) {
                send = false;
                roundDone = true;
                int broken = gates.size() - intactCount();
                ModLog.LOG.info("[strike] round done: sent {}/{}, gates intact {}/{}", spawned, requested, gates.size() - broken, gates.size());
                say(server, "本轮出兵完毕：" + spawned + "/" + requested + " 名" + (broken > 0 ? "（被破坏的门 " + broken + " 座）" : "") + "。门仍开着，可再「生成」出兵，或关门", ChatFormatting.GRAY);
            }
        }
    }

    // ---------------- 开门 ----------------

    /** 门开在哪：找位置、朝向、层高、安全 */
    final GateSiting siting = new GateSiting(this);

    boolean safe(BlockPos stand) {
        // 门脚下按原版 PortalForcer.isValidPortalPos：任何实心方块（isSolid），不用白名单；另外不站在岩浆块这类会伤人的方块上（作者 11-17「看看原版逻辑」）
        BlockState floor = world.getBlockState(stand.below());
        return floor.isSolid() && !StandingSite.danger(floor) && siting.airColumn(stand);
    }

    /**
     * 开门时当空气看的格，同原版 PortalForcer.isBlockStateValid：能直接被替换、又不是液体（空气、矮草、高草、花、枯灌木……）。作者 11-17：草地上召唤 JamatoP 只开出他那扇门，
     * 出兵门全部「没有可开门的位置」——矮草不是空气，站格与门框都判不过）。被门占掉的格关门时按原样放回（Placed.original）
     */
    static boolean clear(BlockState state) {
        return state.isAir() || state.canBeReplaced() && state.getFluidState().isEmpty();
    }

    void createGate(BlockPos stand, int face, boolean air) {
        if (stand.getY() < yMin || stand.getY() > yMax + (hovering ? AIR_CLEARANCE + GAP : 0)) return;
        if (air ? !siting.airColumn(stand) : !safe(stand)) return;
        boolean alongX = face == 1 || face == 3;
        BlockPos o = frameOrigin(stand, face);
        List<BlockPos> platform = air ? platform(o, face, alongX) : List.of();
        List<Placed> placed = placeFrame(world, o, alongX, platform);
        if (placed == null) return;
        BlockPos spawn = air ? GateSiting.airSpawn(stand, face) : stand;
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

    static Direction toStand(int face) {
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

    static void restoreBlocks(ServerLevel world, List<Placed> blocks) {
        for (int i = blocks.size() - 1; i >= 0; i--) {
            Placed p = blocks.get(i);
            if (world.getBlockState(p.pos()) == p.placed()) world.setBlock(p.pos(), p.original(), SET_FLAGS);
        }
    }

    // ---------------- 出兵 ----------------

    /** 门框的走向（内框两列沿这个方向排）：face 1 / 3 的门沿 X，其余沿 Z；出兵点在序号 0 的那一列，另一列在它的反方向一格 */
    static Direction axis(int face) {
        return face == 1 || face == 3 ? Direction.EAST : Direction.SOUTH;
    }

    /** 成对时第 col 列的落脚点（col 0 = 现有的出兵点） */
    static BlockPos column(BlockPos spawn, int face, int col) {
        return col == 0 ? spawn : spawn.relative(axis(face), -1);
    }

    /** 成对时兵落在内框的哪一点：自己那一列的正中，往出口那边偏 PAIR_LEAN 格——出门走最近的门外格，不偏的话前后两格一样近，有的朝向会从背面出 */
    static final double PAIR_LEAN = 0.2;

    static Vec3 column(Gate gate, int col) {
        Direction a = axis(gate.face()), d = toStand(gate.face());
        double side = col == 0 ? 0.5 : -0.5;
        return gate.portal().add(a.getStepX() * side + d.getStepX() * PAIR_LEAN, 0, a.getStepZ() * side + d.getStepZ() * PAIR_LEAN);
    }

    /** 背对传送门、面朝圈内 */
    static float yawFor(int face) {
        return switch (face) {
            case 1 -> 0f;
            case 2 -> 90f;
            case 3 -> 180f;
            default -> -90f;
        };
    }

    /** 这一批门能送的：各军队按各自的范围算，带标签的玩家 / 生物只算一次 */
    public static int deployableCount(MinecraftServer server, StrikeJob job) {
        if (job.also.isEmpty()) return deployableCount(server, job.army, job.squads);
        int n = 0;
        for (GateArmy a : job.armies()) n += NullStrike.gateRoster.pending(a, job.squadsOf(a));
        for (ServerPlayer p : server.getPlayerList().getPlayers()) if (job.deploying.eligible(p)) n++;
        if (job.squads != null) return n;
        for (ServerLevel w : server.getAllLevels())
            for (Entity c : w.getAllEntities()) if (!(c instanceof ServerPlayer) && c.getTags().contains(DEPLOY_TAG)) n++;
        return n;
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
        for (ServerPlayer p : server.getPlayerList().getPlayers()) if (GateDeploy.eligible(p, army, squads)) n++;
        if (squads != null) return n;
        for (ServerLevel w : server.getAllLevels()) {
            for (Entity c : w.getAllEntities()) {
                if (!(c instanceof ServerPlayer) && c.getTags().contains(DEPLOY_TAG)) n++;
            }
        }
        return n;
    }

    static boolean commanderClass(ServerPlayer p) {
        String name = p.getName().getString();
        return NullStrike.gateRoster.vanguard(name);
    }

    static boolean isSoldier(ServerPlayer p) {
        return NullStrike.gateRoster.soldier(p.getName().getString());
    }

    /** 从门里送 Bot 出来：挑谁、间隔、走开 */
    public final GateDeploy deploying = new GateDeploy(this);

    // ---------------- 收尾 ----------------

    // ---------------- 按顺序关门（作者 11-15「关门可以带粒子效果」「关门也可以选择顺序 / 间隔时间」「还有随机关」） ----------------

    /** 关门：排队拆、间隔、声音、残骸 */
    public final GateClosing closingDown = new GateClosing(this);

    @Override public boolean closing() { return closingDown.closing(); }

    /** -Dplayerecho.gateCloseParticles=false：关门不放粒子 */
    static boolean closeParticles() {
        return !"false".equals(SwitchRegistry.property("playerecho.gateCloseParticles"));
    }

    /** 每座门关的那一刻放一团反向传送门粒子（原版粒子，附近的人看得见）：一座门一次，只在关门时 */
    static final int CLOSE_PARTICLES = 40;
    static final int BREAK_PARTICLES = 12;

    /** 关门：仍是我们放的方块就换回原方块，再释放本次加载的区块。已出的兵不收回。 */
    public void abort() {
        boolean puff = !closingDown.closing && closeParticles();
        for (int gi = gates.size() - 1; gi >= 0; gi--) {
            Gate gate = gates.get(gi);
            if (closingDown.wreckDone.get(gi)) continue;
            restoreBlocks(world, gate.blocks());
            if (!destroyed.get(gi)) closingDown.breakSounds(gate);
            // 一齐关：每座门一团粒子（按顺序关的已在各自那一刻放过）
            if (puff && !destroyed.get(gi)) world.sendParticles(net.minecraft.core.particles.ParticleTypes.REVERSE_PORTAL, gate.portal().x, gate.portal().y + 0.5, gate.portal().z,
                    CLOSE_PARTICLES, 0.4, 1.0, 0.4, 0.05);
        }
        closingDown.closeQueue.clear();
        for (ChunkPos c : owned) world.setChunkForced(c.x, c.z, false);
        // No synchronous world flush here (it stalled the tick): records are only marked closed and retired after a later save.
        for (int gi = 0; gi < gates.size(); gi++) if (!closingDown.wreckDone.get(gi)) for (Placed block : gates.get(gi).blocks()) GateJournal.close(world, block.pos());
        for (ChunkPos chunk : owned) GateJournal.closeChunk(world, chunk);
        gates.clear();
        portalCells.clear();
        GateNetwork.forget(this);
        WorldState.saveSoon();
        gateBlocks.clear();
        owned.clear();
        finished = true;
    }

    // ---------------- 门网络（gate_network_1210） ----------------

    /** pos 是这一批第几座门的门方块；不是返回 −1 */
    public int gateAt(ServerLevel w, BlockPos pos) {
        return w == world && !finished && !closingDown.closing ? portalCells.get(pos.asLong()) : -1;
    }

    /** 第 i 座门能当出口：门完好、落点能站 */
    public boolean exitUsable(int i) {
        if (closingDown.closing || i < 0 || i >= gates.size() || destroyed.get(i)) return false;
        // 没加载的门按上次知道的算（不为查门同步加载区块），传送过去时原版会加载
        return !loaded(i) || intact(i) && safe(gates.get(i).spawn());
    }

    boolean loaded(int i) {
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
        if (closingDown.closing) return "关门中，还有 " + closingDown.closeQueue.size() + " 座";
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
    void say(MinecraftServer server, String msg, ChatFormatting color) {
        // 自动批次（boss / 自动化）没有开门人看动作栏：写日志，卡住时有迹可查
        if (owner == null) ModLog.LOG.info("[strike] auto {} @ {} {} {}: {}", army == null ? "?" : army.faction(), x, y, z, msg);
        ServerPlayer o = owner == null ? null : server.getPlayerList().getPlayer(owner);
        NullStrike.gateRoster.notify(o, msg);
        UUID lead = army.leader();
        if (lead != null && !lead.equals(owner)) NullStrike.gateRoster.notify(server.getPlayerList().getPlayer(lead), msg);
    }
}
