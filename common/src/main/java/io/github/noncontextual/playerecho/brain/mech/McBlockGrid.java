package io.github.noncontextual.playerecho.brain.mech;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import io.github.noncontextual.playerecho.brain.core.FallModel;
import io.github.noncontextual.playerecho.brain.core.MtGuard;
import io.github.noncontextual.playerecho.brain.mt.ChunkView;
import io.github.noncontextual.playerecho.brain.mt.MtAbort;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.NetherPortalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * 寻路网格的 Minecraft 适配器（docs/NAVIGATION.md §4.1、§7、§8）。分类参照原版 PathNodeType 的划分（危险 / 受伤类、门、栅栏、
 * 细雪、蜂蜜块、水），但按玩家的运动能力判可走：按碰撞形状落在格中心柱（站在格中心的玩家碰撞箱）里的部分算。
 * 两级粗分类缓存：方块状态 → 分类，坐标 → 分类（每世界共享，按 16³ 区块段分桶）。支撑高与身体扫掠另查真实形状，
 * 结果进每世界共享的几何缓存。两份共享缓存都不按时间过期：服务端每次方块状态改变（WorldChunkBlockChangeMixin，
 * 覆盖玩家放挖、爆炸、流体、活塞、命令）只丢该格所在段（几何为能读到该格的锚点段），区块卸载丢整列（11-04 P4）。
 */
public final class McBlockGrid implements BlockGrid {
    /** 跨 tick 共享的几何缓存（每个世界一份，按段失效）；条目总数上限，超了整张清 */
    private static final java.util.Map<ServerLevel, SliceGeometry> GEOMETRY = new java.util.WeakHashMap<>();
    private static final int GEOMETRY_LIMIT = 3 << 17;
    /** 分类缓存的段数上限（每段 8 KB），超了整张清 */
    private static final int CELL_SECTION_LIMIT = 2048;
    private static final double LO = 0.2, HI = 0.8;
    private static final Map<BlockState, Integer> STATES = new IdentityHashMap<>();
    private static final Map<ServerLevel, SectionCells> CELLS = new java.util.WeakHashMap<>();
    /**
     * 每列记一段已知的纯空气（airBelow）：列 → 高 32 位段顶 y，低 32 位（段底 y << 1）| 段底下面那格已知不是纯空气。
     * 只从共享分类读出来，失效跟着它：这一列任何一格变了丢这一列，整张清、区块卸载时整张清；条目超上限整张清
     */
    private static final Map<ServerLevel, it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap> AIR = new java.util.WeakHashMap<>();
    /** 每个 16³ 区段的方块变化计数（backoff_audit_1207 §6.3 H1 / H4 的前提签名），只在方块变化通知里加 */
    private static final Map<ServerLevel, it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap> VERSIONS = new java.util.WeakHashMap<>();

    public static io.github.noncontextual.playerecho.brain.core.Thrown.Terrain knownTerrain(ServerLevel world) {
        return CELLS.get(world);
    }

    /** (x, y, z) 所在的那一个区段的方块变化计数：只查表，不读方块 */
    public static int sectionVersion(ServerLevel w, int x, int y, int z) {
        var m = VERSIONS.get(w);
        return m == null ? 0 : m.get(SectionCells.section(x >> 4, y >> 4, z >> 4));
    }

    /** (x, y, z) 所在区段及其 26 邻区段的方块变化计数之和：只查表，不读方块 */
    public static int nearVersion(ServerLevel w, int x, int y, int z) {
        var m = VERSIONS.get(w);
        if (m == null || m.isEmpty()) return 0;
        int sx = x >> 4, sy = y >> 4, sz = z >> 4, sum = 0;
        for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++)
            sum += m.get(SectionCells.section(sx + dx, sy + dy, sz + dz));
        return sum;
    }
    private static final int AIR_LIMIT = 1 << 18;
    private static final long NO_RUN = Long.MIN_VALUE;
    /** 非服务端线程改了活区块（原版不应发生）：下次在服务端线程建网格时整张清 */
    private static volatile boolean offThreadChange;

    private final ServerLevel w;
    private final ChunkView draftChunks;
    private final SectionCells.DraftReader draftReader;
    private final Long2IntOpenHashMap draftCells;
    private final it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap airRuns;
    private final Inventory inv;
    private final ServerPlayer player;
    /** 本兵取物时长（inv.fetchTicks，hotbar_v2 §3）：breakTicks 在寻路里逐格调，第一次用到时读一次 */
    private int fetchTicks = -1;
    private final Predicate<BlockPos> protectedBlock;
    private final int blocks;
    public static Predicate<ServerPlayer> digAllowed = p -> true, placeAllowed = p -> true;
    /** 一下就能砍掉的植物（草、花、树苗……）：按方块状态判；视线也按它放行（镂空贴图，真人隔着草丛看得见人：Visibility.raycast） */
    public static boolean cuttable(BlockState s) {
        return s.getBlock() instanceof net.minecraft.world.level.block.VegetationBlock && s.getBlock().defaultDestroyTime() == 0 && !s.blocksMotion() && s.getFluidState().isEmpty();
    }

    /** 每兵取物时长（宿主装 HostFetch.fetchTicks：按兵的习惯；没装 = 不是本 mod 的兵的值） */
    public static java.util.function.ToIntFunction<ServerPlayer> fetchTicksOf = p -> io.github.noncontextual.playerecho.brain.control.Fetch.ticks(null);
    private LongOpenHashSet unavailableChunks;
    /** 跳下规则（docs/NAVIGATION.md §3.4）：只在困住时的跳下搜索里设，其余搜索为 null（默认：≤ maxFall 或无伤落点） */
    private FallModel fallModel;
    private FallModel.JumpRule rule;
    private double health;
    private boolean emergency, totem;
    private final SectionCells cells;
    private Long2IntOpenHashMap localCells;
    /** 读到未加载区块（或当墙的格）的次数：一次计算中途变了，结果不进共享缓存，等区块加载后重算 */
    private int unloadedReads;
    @Override
    public Object worldKey() {
        return (openPortal == null || openPortal.isEmpty()) && wall == Long.MIN_VALUE && localCells == null && plannedBreaks == null ? w : null;
    }

    @Override
    public long gameTime() {
        return w.getGameTime();
    }

    /** BF1127 G2：cell() 没命中分类缓存、去读区块的次数 */
    private long worldReads;

    @Override
    public long worldReads() {
        return worldReads;
    }
    private final BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
    private SliceGeometry geometry;
    private long[] plannedBreaks;
    /**
     * 跟首领过门（AC-PORTAL-1）：这名兵这一 tick 正在走去首领进的那扇门时，那扇门的方块当空气（寻路、hazardAhead 都用这个网格），但只能作这一步的终点（terminal）；平时 null。
     * 钩子由 PortalFollow.register 装上（根包的类，这里只看结果）
     */
    public static java.util.function.Function<ServerPlayer, it.unimi.dsi.fastutil.longs.LongSet> portalOk = p -> null;
    private final it.unimi.dsi.fastutil.longs.LongSet openPortal;

    /** protectedBlock：不论多快都不挖的额外方块（本次 NULL Strike 的门框）；blocks：快捷栏有能放的方块 */
    public McBlockGrid(ServerPlayer p, Predicate<BlockPos> protectedBlock, boolean blocks) {
        this(p, protectedBlock, blocks ? Integer.MAX_VALUE : 0);
    }

    /** blocks：背包里能放的方块一共几块（寻路的块数预算） */
    public McBlockGrid(ServerPlayer p, Predicate<BlockPos> protectedBlock, int blocks) {
        if (!live) live = true;
        player = p;
        w = p.level();
        draftChunks = null;
        draftReader = null;
        draftCells = null;
        inv = p.getInventory();
        this.protectedBlock = protectedBlock;
        this.blocks = blocks;
        if (offThreadChange) {
            offThreadChange = false;
            clearShared();
        }
        cells = CELLS.computeIfAbsent(w, k -> new SectionCells(CELL_SECTION_LIMIT));
        airRuns = AIR.computeIfAbsent(w, k -> {
            var m = new it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap();
            m.defaultReturnValue(NO_RUN);
            return m;
        });
        openPortal = portalOk.apply(p);
    }

    public static McBlockGrid prepareDraft(ServerPlayer p, io.github.noncontextual.playerecho.brain.control.nav.Swim.Caps swim) {
        MtGuard.check("McBlockGrid.prepareDraft");
        var portal = portalOk.apply(p);
        if (portal != null && !portal.isEmpty() || offThreadChange) return null;
        var chunks = ChunkView.of(p.level());
        return new McBlockGrid(p.level(), chunks, swim);
    }

    private McBlockGrid(ServerLevel world, ChunkView chunks, io.github.noncontextual.playerecho.brain.control.nav.Swim.Caps swim) {
        w = world;
        draftChunks = chunks;
        draftCells = new Long2IntOpenHashMap();
        this.swim = swim;
        player = null;
        inv = null;
        protectedBlock = null;
        blocks = 0;
        cells = CELLS.get(w);
        draftReader = cells == null ? null : cells.new DraftReader();
        airRuns = null;
        openPortal = null;
    }

    private boolean draftSprinting = true, draftWeb;

    public McBlockGrid freezeExpansion(McBlockGrid live, ServerPlayer p) {
        if (!live.canDraftExpansion()) return null;
        var draft = new McBlockGrid(w, draftChunks, live.swim);
        draft.jumpRule(live.fallModel, live.rule, live.health, live.emergency, live.totem);
        draft.heightRef = live.heightRef;
        draft.draftSprinting = sprinting(p);
        draft.draftWeb = live.cutWebs();
        return draft;
    }

    private boolean canDraftExpansion() {
        return player != null && acceptsDraft(w, swim) && unavailableChunks == null
                && !failAny && reserved == null && fallModel != null;
    }

    public boolean acceptsExpansion(McBlockGrid frozen) {
        return canDraftExpansion() && acceptsDraft(frozen.w, frozen.swim)
                && fallModel.equals(frozen.fallModel) && java.util.Objects.equals(rule, frozen.rule)
                && health == frozen.health && emergency == frozen.emergency && totem == frozen.totem
                && heightRef == frozen.heightRef && canSprint() == frozen.draftSprinting && cutWebs() == frozen.draftWeb;
    }

    public void publishDraftChunks(int x, int z, int margin) {
        int minX = (x - margin) >> 4, maxX = (x + margin) >> 4;
        int minZ = (z - margin) >> 4, maxZ = (z + margin) >> 4;
        for (int cx = minX; cx <= maxX; cx++)
            for (int cz = minZ; cz <= maxZ; cz++) draftChunks.prefetch(cx, cz);
    }

    public boolean acceptsDraft(ServerLevel world, io.github.noncontextual.playerecho.brain.control.nav.Swim.Caps caps) {
        return w == world && wall == Long.MIN_VALUE && plannedBreaks == null && localCells == null
                && (openPortal == null || openPortal.isEmpty()) && java.util.Objects.equals(swim, caps)
                && !offThreadChange;
    }

    /** 这次搜索按跳下规则判每一步下落（这名兵此刻的伤害模型、血量、是否紧急、副手是否图腾） */
    /** 高度代价的基准（返回门站立高度，end_campaign §2.7）；没有为 Integer.MIN_VALUE */
    private int heightRef = Integer.MIN_VALUE;
    /** 比基准高 HEIGHT_FREE 格以内不加；再往上每格加 HEIGHT_K（最多算 HEIGHT_CAP 格：高 44 格时一格路约贵一倍） */
    static final int HEIGHT_FREE = 4, HEIGHT_CAP = 40;
    static final double HEIGHT_K = io.github.noncontextual.playerecho.brain.control.nav.Moves.SPRINT / HEIGHT_CAP;

    /** 末地龙战时宿主设：脚高超过 ref + HEIGHT_FREE 的格按高度加代价 */
    public McBlockGrid heightRef(int ref) {
        heightRef = ref;
        return this;
    }

    @Override
    public double heightCost(int y) {
        if (heightRef == Integer.MIN_VALUE) return 0;
        return HEIGHT_K * Math.min(HEIGHT_CAP, Math.max(0, y - heightRef - HEIGHT_FREE));
    }

    public McBlockGrid jumpRule(FallModel m, FallModel.JumpRule r, double health, boolean emergency, boolean totem) {
        this.fallModel = m;
        this.rule = r;
        this.health = health;
        this.emergency = emergency;
        this.totem = totem;
        return this;
    }

    /** R1 风险项：设了跳下规则时用这名兵此刻的伤害模型与血量，否则没穿甲 + 实际血量 */
    @Override
    public FallModel fallModel() {
        return fallModel != null ? fallModel : FallModel.BARE;
    }

    @Override
    public double health() {
        return fallModel != null ? health : player.getHealth();
    }

    /** 落到 (x, y, z)（脚的格）时的落点修正：水、蛛网清零；干草块、蜂蜜块 × 0.2；黏液块清零（不潜行）；床下落距离减半 */
    @Override
    public FallModel.Landing landing(int x, int y, int z) {
        // 同 cell()：没加载的区块不读（同步加载）；调用方先问过 cell / standable，这里只是兜底
        if (draftChunks == null && w.getChunkSource().getChunkNow(x >> 4, z >> 4) == null) return FallModel.Landing.NORMAL;
        BlockState feet = landingState(x, y, z);
        if (feet.getFluidState().is(FluidTags.WATER)) return FallModel.Landing.NONE;
        // 蛛网、细雪站在里面，床是半高方块：落点就在脚这一格
        var in = cushion(feet.getBlock());
        if (in != null && (in.sticks() || feet.getBlock() instanceof BedBlock)) return in.landing();
        var on = cushion(landingState(x, y - 1, z).getBlock());
        return on != null && !on.sticks() ? on.landing() : FallModel.Landing.NORMAL;
    }

    /** 这种方块接得住人吗：不减摔伤的为 null（倍率照原版各方块的 fallOn；粘住人的那几种在 makeStuckInBlock 里把下落距离清零） */
    public static FallModel.Cushion cushion(net.minecraft.world.level.block.Block b) {
        if (b instanceof net.minecraft.world.level.block.HayBlock || b instanceof net.minecraft.world.level.block.HoneyBlock)
            return new FallModel.Cushion(FallModel.Landing.HAY, false, false);
        if (b instanceof net.minecraft.world.level.block.SlimeBlock) return new FallModel.Cushion(FallModel.Landing.NONE, false, true);
        if (b instanceof net.minecraft.world.level.block.WebBlock || b instanceof net.minecraft.world.level.block.PowderSnowBlock
                || b instanceof net.minecraft.world.level.block.SweetBerryBushBlock) return new FallModel.Cushion(FallModel.Landing.NONE, true, false);
        if (b instanceof BedBlock) return new FallModel.Cushion(new FallModel.Landing(0.5, 1), false, true);
        return null;
    }

    private BlockState landingState(int x, int y, int z) {
        var pos = m.set(x, y, z);
        return draftChunks == null ? w.getBlockState(pos) : draftChunks.getBlockState(pos);
    }

    @Override
    public boolean fallOk(int x, int y, int z, int k, int maxFall) {
        FallModel.Landing l = landing(x, y, z);
        if (l.multiplier() == 0) return true;
        if (rule == null) return k <= maxFall;
        // 设了规则时：普通落点还要 ≤ maxFall（普通搜索 3、跳下搜索 = 规则放行的上限），再按这名兵此刻的伤害模型判（safe_fall_distance 被改小时 3 格也可能掉血）
        boolean within = k <= maxFall || l != FallModel.Landing.NORMAL;
        return within && rule.allowed(fallModel.damage(k, l), health, emergency, totem);
    }

    /**
     * 建过网格（三张共享表可能有条目）：WorldChunkBlockChangeMixin 没有任何寻路缓存时第一行就返回（mixin_audit_1120 (4)：原来没出兵也每次改方块
     * 多读一次方块、查 4 次表）。只在建网格时置位、停服时复位；没建过网格时表是空的，漏掉的变化无可失效
     */
    public static volatile boolean live;

    /** 服务器停止：清掉缓存，免得持有旧世界 */
    public static void clear() {
        live = false;
        clearShared();
        STATES.clear();
        VERSIONS.clear();
    }

    /** 就地清空：活着的网格持有的是同一实例，换新实例会让它们收不到之后的失效 */
    private static void clearShared() {
        for (SectionCells c : CELLS.values()) c.clear();
        for (SliceGeometry g : GEOMETRY.values()) g.clear();
        for (var a : AIR.values()) a.clear();
        io.github.noncontextual.playerecho.brain.control.nav.ReachCache.clear();   // BF1127 G3
    }

    /** Synchronous validation reads the live world without consulting or refreshing the shared classification cache. */
    public <T> T freshCells(Supplier<T> action) {
        Long2IntOpenHashMap previous = localCells;
        localCells = new Long2IntOpenHashMap();
        try {
            return action.get();
        } finally {
            localCells = previous;
        }
    }

    @Override
    public <T> T afterBreaking(long[] removed, Supplier<T> action) {
        if (removed == null || removed.length == 0) return action.get();
        long[] previousBreaks = plannedBreaks;
        SliceGeometry previousGeometry = geometry;
        plannedBreaks = removed;
        // A live-world geometry memo cannot answer a virtual node, or retain its result afterwards.
        geometry = null;
        try {
            return action.get();
        } finally {
            plannedBreaks = previousBreaks;
            geometry = previousGeometry;
        }
    }

    private boolean plannedAir(int x, int y, int z) {
        if (plannedBreaks == null) return false;
        long key = BlockPos.asLong(x, y, z);
        for (long removed : plannedBreaks) if (removed == key) return true;
        return false;
    }

    @Override
    public <T> T readOnly(Supplier<T> action) {
        return memoGeometry().readOnly(action);
    }

    private SliceGeometry memoGeometry() {
        // 有私有的门格放开（openPortal）或当墙的列（wall）时 cell() 因兵而异，几何结果不能共享
        if (geometry == null) geometry = draftChunks != null || openPortal != null && !openPortal.isEmpty() || wall != Long.MIN_VALUE ? new SliceGeometry()
                : GEOMETRY.computeIfAbsent(w, k -> new SliceGeometry(GEOMETRY_LIMIT, true));
        return geometry;
    }

    /**
     * readOnly 的无 lambda 版（tick_profile.md §15 B：输入层每 tick 的地形探针）：memoOpen() 到 memoClose() 之间同 readOnly(action) 里，
     * standable / standY / 碰撞查询读写共享几何记忆（方块变化即失效，寻路用的同一份）。必须成对、在 finally 里关
     */
    public McBlockGrid memoOpen() {
        memoGeometry().enter();
        return this;
    }

    public void memoClose() {
        geometry.exit();
    }

    @Override
    public boolean danger(int x, int y, int z) {
        // Fresh classifications and virtual dig nodes must not borrow the ordinary cell-view result.
        if (geometry == null || localCells != null || plannedBreaks != null) return BlockGrid.super.danger(x, y, z);
        long key=BlockPos.asLong(x,y,z);
        int cached=geometry.danger(key);
        if(cached!=0)return cached==1;
        int before=unloadedReads;
        boolean result=BlockGrid.super.danger(x,y,z);
        if(unloadedReads==before)geometry.rememberDanger(key,result);
        return result;
    }

    /** 这次搜索的游泳能力（docs/design/swimming.md §B；Navigator 按这名兵此刻的档、饱食度、气设）；null = 开关关 */
    private io.github.noncontextual.playerecho.brain.control.nav.Swim.Caps swim;

    public McBlockGrid swim(io.github.noncontextual.playerecho.brain.control.nav.Swim.Caps c) {
        swim = c;
        return this;
    }

    @Override
    public io.github.noncontextual.playerecho.brain.control.nav.Swim.Caps swim() {
        return swim;
    }

    @Override
    public boolean standable(int x,int y,int z) {
        if(geometry==null||localCells!=null||plannedBreaks!=null)return BlockGrid.super.standable(x,y,z);
        // 潜水者的水格按自己的节点规则（因兵而异），不读也不写共享几何缓存
        if(swim!=null&&swim.dive()&&Cell.has(cell(x,y,z),Cell.WATER))return BlockGrid.super.standable(x,y,z);
        long key=BlockPos.asLong(x,y,z);
        int cached=geometry.standable(key);
        if(cached!=0)return cached==1;
        int before=unloadedReads;
        boolean result=BlockGrid.super.standable(x,y,z);
        if(unloadedReads==before)geometry.rememberStandable(key,result);
        return result;
    }

    /** 自己刚改了这一格（开门、挖、放）：与方块变化通知同一失效（通知漏掉的虚拟放块场景也照样失效） */
    public static void forget(ServerLevel w, BlockPos pos) {
        blockChanged(w, pos);
    }

    /** 服务端这一格的方块状态变了（WorldChunkBlockChangeMixin）：丢它所在段的分类、能读到它的几何段 */
    public static void blockChanged(ServerLevel w, BlockPos pos) {
        if (!w.getServer().isSameThread()) {
            offThreadChange = true;
            return;
        }
        SectionCells c = CELLS.get(w);
        if (c != null) c.invalidate(pos.getX(), pos.getY(), pos.getZ());
        VERSIONS.computeIfAbsent(w, k -> new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap()).addTo(SectionCells.section(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4), 1);
        var air = AIR.get(w);
        if (air != null) air.remove(column(pos.getX(), pos.getZ()));
        SliceGeometry g = GEOMETRY.get(w);
        if (g != null) g.invalidate(pos.getX(), pos.getY(), pos.getZ());
        io.github.noncontextual.playerecho.brain.control.nav.ReachCache.blockChanged(w, pos.getX(), pos.getY(), pos.getZ());   // BF1127 G3
        var l = changeListener;
        if (l != null) l.accept(w, pos);
    }

    /** 宿主挂的方块变化转发（S-T2：路线机会表 Affordances 按列块失效）；只在服务端主线程调 */
    public static volatile java.util.function.BiConsumer<ServerLevel, BlockPos> changeListener;

    /** 区块卸载：丢这一列的分类和锚点能读到这一列的几何段（只为回收内存；未加载期间不会有新条目） */
    public static void chunkUnloaded(ServerLevel w, int chunkX, int chunkZ) {
        if (!w.getServer().isSameThread()) {
            offThreadChange = true;
            return;
        }
        SectionCells c = CELLS.get(w);
        SliceGeometry g = GEOMETRY.get(w);
        var air = AIR.get(w);
        if (air != null) air.clear();
        if (c == null && g == null) return;
        int bottom = (w.getMinY() - SliceGeometry.REACH) >> 4, top = w.getMaxY() >> 4;
        for (int sy = bottom; sy <= top; sy++) {
            if (c != null) c.dropSection(SectionCells.section(chunkX, sy, chunkZ));
            if (g != null) for (int dx = -1; dx <= 0; dx++) for (int dz = -1; dz <= 0; dz++)
                g.dropSection(SectionCells.section(chunkX + dx, sy, chunkZ + dz));
        }
    }

    /** 这名兵的寻路失败记忆（S3-1 B0）与查询用的 tick；null = 不查 */
    private io.github.noncontextual.playerecho.brain.control.nav.FailMemory fails;
    private int failNow;
    private boolean failAny, cutWebs;

    public McBlockGrid failedEdges(io.github.noncontextual.playerecho.brain.control.nav.FailMemory m, int now) {
        fails = m;
        failNow = now;
        failAny = m != null && m.any(now);
        return this;
    }

    @Override
    public boolean anyFailedEdge() {
        return failAny;
    }

    @Override
    public boolean failedEdge(int x, int y, int z, int nx, int ny, int nz, io.github.noncontextual.playerecho.brain.control.nav.Moves.Kind kind) {
        return failAny && fails.failed(io.github.noncontextual.playerecho.brain.control.nav.Moves.pack(x, y, z),
                io.github.noncontextual.playerecho.brain.control.nav.Moves.pack(nx, ny, nz), kind, failNow);
    }

    @Override
    public double failPenalty(int x, int y, int z, int nx, int ny, int nz, io.github.noncontextual.playerecho.brain.control.nav.Moves.Kind kind) {
        return failAny ? fails.penalty(io.github.noncontextual.playerecho.brain.control.nav.Moves.pack(x, y, z),
                io.github.noncontextual.playerecho.brain.control.nav.Moves.pack(nx, ny, nz), kind, failNow, io.github.noncontextual.playerecho.brain.control.nav.Moves.FAILED) : 0;
    }

    @Override
    public boolean failedEdit(long[] edits) {
        return failAny && fails.failedEdit(edits, failNow);
    }

    @Override
    public boolean avoidedWeb(int x, int y, int z) {
        if (!failAny) return false;
        for (int dy = 0; dy <= 1; dy++) {
            if (fails.avoided(io.github.noncontextual.playerecho.brain.control.nav.Moves.pack(x, y + dy, z), failNow)
                    && io.github.noncontextual.playerecho.brain.control.nav.Cell.has(cell(x, y + dy, z), io.github.noncontextual.playerecho.brain.control.nav.Cell.WEB)) return true;
        }
        return false;
    }

    /** 本 tick 允许改地形时规划砍网（S3-1 D2） */
    public McBlockGrid cutWebs(boolean on) {
        cutWebs = on;
        return this;
    }

    private double laneSpread;

    public McBlockGrid laneSpread(double blocks) {
        laneSpread = blocks;
        return this;
    }

    @Override
    public double laneSpread() {
        return laneSpread;
    }

    private boolean straightOverVoid = true;
    private java.util.function.BooleanSupplier straightOverVoidAsk;

    /**
     * 用到时才问（一张网格至多问一次）：这个判断要扫身边的实体，而每名兵每次寻路调用都建一张网格，绝大多数用不到它
     *（只有带搭路的搜索开头看「朝目标的直线是不是大半悬空」时才读）。作者 11-14 三百多名兵的一局落后 14–28 秒，这是当时每次调用都扫的一处
     */
    public McBlockGrid straightOverVoid(java.util.function.BooleanSupplier ask) {
        straightOverVoidAsk = ask;
        return this;
    }

    @Override
    public boolean straightOverVoid() {
        if (straightOverVoidAsk != null) {
            straightOverVoid = straightOverVoidAsk.getAsBoolean();
            straightOverVoidAsk = null;
        }
        return straightOverVoid;
    }

    @Override
    public boolean cutWebs() {
        return draftChunks == null ? cutWebs && digAllowed.test(player) : draftWeb;
    }

    /** 当墙的那一列（脚、头两格）：首领站的格，搭上首领旁边那格时不从首领身上走过去（AC-BRIDGE-4）；Long.MIN_VALUE = 没有 */
    private long wall = Long.MIN_VALUE;

    /** 这次搜索不在这一格垫高（Long.MIN_VALUE = 没有） */
    private long noPillar = Long.MIN_VALUE;

    private java.util.function.LongPredicate reserved;

    public McBlockGrid reservedColumns(java.util.function.LongPredicate predicate) {
        reserved = predicate;
        return this;
    }

    @Override
    public boolean reserved(int x, int z) {
        return reserved != null && reserved.test(io.github.noncontextual.playerecho.brain.core.CellKey.column(x, z));
    }

    public McBlockGrid noPillar(long cell) {
        noPillar = cell;
        return this;
    }

    /** 只在与 (parityX, parityZ) 曼哈顿距离为奇数的列垫高（搭上首领旁边时，AC-BRIDGE-4） */
    private boolean parity;
    private int parityX, parityZ;

    /**
     * 首领脚格 (x, z) 周围垫高只用棋盘的一种颜色（与首领列曼哈顿距离为奇数的列）：同时垫高的柱子两两不共边，碰撞箱不会互相推挤（AC-EDGE-1）；
     * 另一种颜色的格由柱顶搭一块过去（AC-BRIDGE-4 的搭路块就来自这里）
     */
    public McBlockGrid pillarParity(int x, int z) {
        parity = true;
        parityX = x;
        parityZ = z;
        return this;
    }

    /** 只在 (onlyX, onlyZ) 这一列垫高（搭上首领旁边时各兵自己的柱子列，AC-BRIDGE-4） */
    private boolean only;
    private int onlyX, onlyZ;

    public McBlockGrid onlyPillar(int x, int z) {
        only = true;
        onlyX = x;
        onlyZ = z;
        return this;
    }

    /** 别人认领了的垫柱列（列键 = x 高 32 位、z 低 32 位，AC-BRIDGE-14 垫柱点认领）；null = 不查 */
    private java.util.function.LongPredicate claimed;

    public McBlockGrid claimedColumns(java.util.function.LongPredicate p) {
        claimed = p;
        return this;
    }

    /** 别的兵认领的垫柱列（TR1208 F2：只加代价，见 BlockGrid.claimedPillar）；null = 不查 */
    private java.util.function.LongPredicate othersPillars;

    public McBlockGrid othersPillars(java.util.function.LongPredicate p) {
        othersPillars = p;
        return this;
    }

    @Override
    public boolean claimedPillar(int x, int z) {
        return othersPillars != null && othersPillars.test(io.github.noncontextual.playerecho.brain.core.CellKey.column(x, z));
    }

    @Override
    public boolean noPillar(int x, int y, int z) {
        if (only && (x != onlyX || z != onlyZ)) return true;
        if (claimed != null && claimed.test(io.github.noncontextual.playerecho.brain.core.CellKey.column(x, z))) return true;
        if (parity && ((x - parityX + z - parityZ) & 1) == 0) return true;
        return noPillar != Long.MIN_VALUE && noPillar == BlockPos.asLong(x, y, z);
    }

    /** 把 (x, y, z) 与它上面一格当墙（不可走、不可站、不可放） */
    public McBlockGrid wall(int x, int y, int z) {
        wall = BlockPos.asLong(x, y, z);
        return this;
    }

    @Override
    public int cell(int x, int y, int z) {
        if (wall != Long.MIN_VALUE && BlockPos.getX(wall) == x && BlockPos.getZ(wall) == z
                && (y == BlockPos.getY(wall) || y == BlockPos.getY(wall) + 1)) {
            unloadedReads++;
            return Cell.UNLOADED;
        }
        if (y < w.getMinY()) return Cell.UNLOADED;
        if (y > w.getMaxY()) return Cell.OPEN;
        if (plannedAir(x, y, z)) return Cell.OPEN;
        long key = BlockPos.asLong(x, y, z);
        if (draftChunks != null) {
            int found = draftReader == null ? 0 : draftReader.peek(x, y, z);
            if (found != 0) return found;
            int local = draftCells.get(key);
            if (local != 0) return local;
            int result = classify(draftChunks.getBlockState(m.set(x, y, z)));
            draftCells.put(key, result);
            return result;
        }
        int c = localCells == null ? cells.get(x, y, z) : localCells.getOrDefault(key, -1);
        if (c <= 0 || c == Cell.UNLOADED) {
            worldReads++;
            LevelChunk chunk = w.getChunkSource().getChunkNow(x >> 4, z >> 4);
            if(chunk==null){
                if(unavailableChunks==null)unavailableChunks=new LongOpenHashSet();
                unavailableChunks.add(io.github.noncontextual.playerecho.brain.core.CellKey.column(x >> 4, z >> 4));
                unloadedReads++;
            }
            c = chunk == null ? Cell.UNLOADED : classify(chunk.getBlockState(m.set(x, y, z)));
            // 共享分类不收 UNLOADED（SectionCells.put），区块加载后下一次查询就读到真方块
            if (localCells == null) cells.put(x, y, z, c);
            else localCells.put(key, c);
        }
        // 分类缓存全服共享，放开的门格只对这名兵、这个网格改
        return openPortal != null && (c & Cell.PORTAL) != 0 && openPortal.contains(key) ? Cell.OPEN : c;
    }

    @Override
    public boolean readinessChanged(){
        if(unavailableChunks==null)return false;
        boolean changed=false;var chunks=unavailableChunks.iterator();
        while(chunks.hasNext()){
            long key=chunks.nextLong();
            if(w.getChunkSource().getChunkNow((int)(key>>32),(int)key)!=null){chunks.remove();changed=true;}
        }
        if(unavailableChunks.isEmpty())unavailableChunks=null;
        return changed;
    }

    private int classify(BlockState s) {
        Integer c = STATES.get(s);
        if (c == null) {
            c = shape(s);
            // W5-0b：分类缓存全服共享，只按方块状态判（城门这类按位置保护的格不进来）
            if ((c & (Cell.SOLID | Cell.TALL | Cell.LOW)) != 0 && (!breakable(s) || s.getBlock().defaultDestroyTime() < 0)) c |= Cell.UNBREAKABLE;
            if (draftChunks == null) STATES.put(s, c);
        }
        return c;
    }

    @Override
    public boolean terminal(int x, int y, int z) {
        return openPortal(x, y, z) || openPortal(x, y + 1, z);
    }

    /** 这一格是这名兵此刻放开的门格 */
    public boolean openPortal(int x, int y, int z) {
        return openPortal != null && openPortal.contains(BlockPos.asLong(x, y, z));
    }

    /** 传送门方块（下界门、末地门、末地折跃门）：碰到就换维度。全模组只此一处 */
    public static boolean portal(Block b) {
        return b instanceof NetherPortalBlock || b == Blocks.END_PORTAL || b == Blocks.END_GATEWAY;
    }

    private int shape(BlockState s) {
        FluidState f = s.getFluidState();
        if (f.is(FluidTags.LAVA)) return Cell.AVOID;
        Block b = s.getBlock();
        if (portal(b)) return Cell.PORTAL;
        // 岩浆块是整块碰撞：带 SOLID（落下去站在它上面，EdgeSupport 不当悬崖，N26）；AVOID 在 BLOCKED 里，floor() 仍为假，寻路照旧不站上去
        if (b == Blocks.MAGMA_BLOCK) return Cell.AVOID | Cell.SOLID;
        if (b instanceof BaseFireBlock || b == Blocks.CACTUS || b == Blocks.SWEET_BERRY_BUSH || b == Blocks.WITHER_ROSE
                || b == Blocks.POWDER_SNOW || b instanceof CampfireBlock && s.getValue(CampfireBlock.LIT)) {
            return Cell.AVOID;
        }
        int water = f.is(FluidTags.WATER) ? Cell.WATER : 0;
        // 下沉气泡柱（swimming.md §1.7）：规划不从这里往上游；开关关时不置，分类与改前一样
        if (water != 0 && b == Blocks.BUBBLE_COLUMN && s.getValue(net.minecraft.world.level.block.BubbleColumnBlock.DRAG_DOWN)) water |= Cell.DOWNDRAFT;
        // 不可替换（S3-1 B1）：身体可占的格里方块放不进去（火把、花、按钮、铁轨、梯子、开着的门……；原版 BlockItem 只往可替换格放）
        int fixed = s.isAir() || s.canBeReplaced() ? 0 : Cell.FIXED;
        if (b instanceof net.minecraft.world.level.block.LadderBlock) return water | fixed | Cell.OPEN | Cell.CLIMB;
        // 门的碰撞是贴着一条边的薄板，中心柱判不出"挡路"，单独按开关状态分
        if (b instanceof DoorBlock) return water | (s.getValue(DoorBlock.OPEN) ? Cell.OPEN | fixed : DoorBlock.isWoodenDoor(s) ? Cell.DOOR : Cell.SOLID);
        if (b instanceof FenceGateBlock && !s.getValue(FenceGateBlock.OPEN)) return water | Cell.DOOR;
        // 蛛网：可破坏的慢格（S3-1 D2），不可替换
        if (b == Blocks.COBWEB) return Cell.OPEN | Cell.SLOW | Cell.WEB | Cell.FIXED;
        int slow = b == Blocks.SOUL_SAND || b == Blocks.HONEY_BLOCK ? Cell.SLOW : 0;
        VoxelShape shape = collisionShape(s);
        double top = 0;
        boolean center = false;
        if (!shape.isEmpty()) {
            for (AABB box : shape.toAabbs()) {
                if (box.maxX <= LO || box.minX >= HI || box.maxZ <= LO || box.minZ >= HI) continue;
                center = true;
                top = Math.max(top, box.maxY);
            }
        }
        if (!center || top <= 1e-6) return water | slow | fixed | Cell.OPEN;
        if (top < 1.0 - 1e-6) return water | slow | Cell.LOW | (top > 0.25 + 1e-6 ? Cell.HIGH_LOW : 0);
        return water | slow | (top <= 1.0 ? Cell.SOLID : Cell.TALL);
    }

    @Override
    public double standY(int x, int y, int z) {
        long key = BlockPos.asLong(x, y, z);
        if (geometry != null) {
            double cached = geometry.stand(key);
            if (!Double.isNaN(cached)) return cached;
        }
        int before = unloadedReads;
        double result = liveStandY(x, y, z);
        if (geometry != null && unloadedReads == before) geometry.rememberStand(key, result);
        return result;
    }

    private double liveStandY(int x, int y, int z) {
        double top = y;
        LevelChunk chunk = draftChunks == null ? w.getChunkSource().getChunkNow(x >> 4, z >> 4) : null;
        if (chunk == null && draftChunks == null) {
            unloadedReads++;
            return y;
        }
        for (int dy = -1; dy <= 0; dy++) {
            if (plannedAir(x, y + dy, z)) continue;
            BlockPos pos = m.set(x, y + dy, z);
            VoxelShape shape = collisionShape(draftChunks == null ? chunk.getBlockState(pos) : draftChunks.getBlockState(pos));
            if (shape.isEmpty()) continue;
            if (shape == Shapes.block()) {
                top = CollisionGeometry.supportTop(top, y, y + dy, 1);
                continue;
            }
            for (AABB box : shape.toAabbs()) {
                if (box.maxX <= LO || box.minX >= HI || box.maxZ <= LO || box.minZ >= HI) continue;
                top = CollisionGeometry.supportTop(top, y, y + dy, box.maxY);
            }
        }
        return top;
    }

    private static long column(int x, int z) {
        return io.github.noncontextual.playerecho.brain.core.CellKey.column(x, z);
    }

    @Override
    public int airBelow(int x, int y, int z, int max) {
        // 这名兵自己的视图（现读、计划挖开、放开的门格）与共享分类不一致时不记也不用
        if (draftChunks != null || localCells != null || plannedBreaks != null || openPortal != null) return BlockGrid.super.airBelow(x, y, z, max);
        long col = column(x, z), e = airRuns.get(col);
        int top = y - 1, hi = top, n = 0, yy = top;
        if (e != NO_RUN) {
            int eh = (int) (e >> 32), el = (int) e >> 1;
            if (top <= eh && top >= el) {
                n = top - el + 1;
                if (n >= max) return max;
                if ((e & 1) != 0) return n;
                hi = eh;
                yy = el - 1;
            }
        }
        boolean closed = false;
        while (n < max) {
            if (cell(x, yy, z) != Cell.OPEN) {
                closed = true;
                break;
            }
            n++;
            yy--;
        }
        if (yy + 1 <= hi) {
            if (airRuns.size() >= AIR_LIMIT) airRuns.clear();
            airRuns.put(col, (long) hi << 32 | ((long) ((yy + 1) << 1 | (closed ? 1 : 0)) & 0xffffffffL));
        }
        return n;
    }

    @Override
    public boolean bodyClear(int x, int y, int z) {
        double h = standY(x, y, z);
        return collisionClear(x + LO, h + 1e-5, z + LO, x + HI, h + 1.8, z + HI);
    }

    @Override
    public boolean walkClear(int x, int y, int z, int nx, int nz) {
        int direction=-1;long key=0;
        if(geometry!=null&&localCells==null&&plannedBreaks==null
                &&Math.abs((long)nx-x)<=1&&Math.abs((long)nz-z)<=1&&(nx!=x||nz!=z)) {
            int dx=nx-x,dz=nz-z,sx=x,sz=z;
            // The swept body is symmetric, but the two crossed diagonals can have different support heights.
            if(dx<0||dx==0&&dz<0){sx=nx;sz=nz;dx=-dx;dz=-dz;}
            direction=dx==0?3:dz+1;key=BlockPos.asLong(sx,y,sz);
            int cached=geometry.walk(key,direction);
            if(cached!=0)return cached==1;
        }
        int before=unloadedReads;
        double a = standY(x, y, z), b = standY(nx, y, nz);
        boolean result=Math.abs(a-b)>0.6+1e-6?false:transitionClear(x,y,z,nx,y,nz);
        if(direction>=0&&unloadedReads==before)geometry.rememberWalk(key,direction,result);
        return result;
    }

    @Override
    public boolean transitionClear(int x, int y, int z, int nx, int ny, int nz) {
        double h = Math.max(standY(x, y, z), standY(nx, ny, nz));
        return collisionClear(Math.min(x, nx) + LO, h + 1e-5, Math.min(z, nz) + LO,
                Math.max(x, nx) + HI, h + 1.8, Math.max(z, nz) + HI);
    }

    @Override
    public boolean climbClear(int x, int y, int z, int ny) {
        return collisionClear(x + LO, Math.min(y, ny) + 1e-5, z + LO, x + HI, Math.max(y, ny) + 1.8, z + HI);
    }

    /** 只查已加载的邻格；门的计划动作是右键打开，扫掠按动作后的形状判。 */
    private boolean collisionClear(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        if (geometry != null) {
            int cached = geometry.collision(minX, minY, minZ, maxX, maxY, maxZ);
            if (cached != 0) return cached == 1;
        }
        AABB body = new AABB(minX, minY, minZ, maxX, maxY, maxZ);
        int before = unloadedReads;
        boolean result = liveCollisionClear(body);
        if (geometry != null && unloadedReads == before) geometry.rememberCollision(body, result);
        return result;
    }

    @Override
    public long[] sweepBlockers(int x, int y, int z, int nx, int nz) {
        double h = Math.max(standY(x, y, z), standY(nx, y, nz));
        AABB body = new AABB(Math.min(x, nx) + LO, h + 1e-5, Math.min(z, nz) + LO, Math.max(x, nx) + HI, h + 1.8, Math.max(z, nz) + HI);
        it.unimi.dsi.fastutil.longs.LongArrayList out = new it.unimi.dsi.fastutil.longs.LongArrayList(4);
        int minX = (int) Math.floor(body.minX) - 1, maxX = (int) Math.floor(body.maxX) + 1;
        int minZ = (int) Math.floor(body.minZ) - 1, maxZ = (int) Math.floor(body.maxZ) + 1;
        int minY = (int) Math.floor(body.minY), maxY = (int) Math.floor(body.maxY);
        for (int bx = minX; bx <= maxX; bx++)
            for (int bz = minZ; bz <= maxZ; bz++) {
                LevelChunk chunk = w.getChunkSource().getChunkNow(bx >> 4, bz >> 4);
                if (chunk == null) return null;
                for (int by = minY; by <= maxY; by++) {
                    if (plannedAir(bx, by, bz)) continue;
                    BlockPos pos = m.set(bx, by, bz);
                    BlockState s = chunk.getBlockState(pos);
                    if (s.isAir()) continue;
                    // 徒手能开的门、栅栏门：寻路按开着算（同 liveCollisionClear），开着还挡路的门板不挖、不关
                    s = asOpen(s);
                    VoxelShape shape = s.getCollisionShape(w, pos);
                    if (shape.isEmpty()) continue;
                    boolean hit = false;
                    for (AABB box : shape.toAabbs()) if (CollisionGeometry.translatedIntersects(box, bx, by, bz, body)) { hit = true; break; }
                    if (!hit) continue;
                    if (breakTicks(bx, by, bz) == NO_BREAK) return null;
                    out.add(io.github.noncontextual.playerecho.brain.control.nav.Moves.pack(bx, by, bz));
                    if (out.size() > 4) return null;
                }
            }
        return out.isEmpty() ? null : out.toLongArray();
    }

    /** 徒手能开的门、栅栏门 */
    private static boolean handOpens(BlockState s) {
        return s.getBlock() instanceof DoorBlock && DoorBlock.isWoodenDoor(s) || s.getBlock() instanceof FenceGateBlock;
    }

    private static BlockState asOpen(BlockState s) {
        return !handOpens(s) ? s : s.setValue(s.getBlock() instanceof DoorBlock ? DoorBlock.OPEN : FenceGateBlock.OPEN, true);
    }

    private boolean liveCollisionClear(AABB body) {
        int minX = (int) Math.floor(body.minX) - 1, maxX = (int) Math.floor(body.maxX) + 1;
        int minZ = (int) Math.floor(body.minZ) - 1, maxZ = (int) Math.floor(body.maxZ) + 1;
        int minY = (int) Math.floor(body.minY) - 1, maxY = (int) Math.floor(body.maxY);
        // DRAFTCOLUMN1228
        boolean reuse = draftChunks != null && plannedBreaks == null && localCells == null
                && geometry != null && geometry.draftFloorBand(minY, maxY);
        LevelChunk chunk = null;
        int chunkX = Integer.MIN_VALUE, chunkZ = Integer.MIN_VALUE;
        for (int x = minX; x <= maxX; x++)
            for (int z = minZ; z <= maxZ; z++) {
                if (chunkX != (x >> 4) || chunkZ != (z >> 4)) {
                    chunkX = x >> 4; chunkZ = z >> 4;
                    chunk = draftChunks != null ? draftChunks.chunkAt(chunkX, chunkZ) : w.getChunkSource().getChunkNow(chunkX, chunkZ);
                    if (chunk == null) {
                        unloadedReads++;
                        return false;
                    }
                }
                long floorKey = reuse ? BlockPos.asLong(x, minY + 1, z) : 0;
                if (reuse && geometry.draftFloor(floorKey)) continue;
                boolean flat = false;
                for (int y = minY; y <= maxY; y++) {
                    if (plannedAir(x, y, z)) continue;
                    BlockPos pos = m.set(x, y, z);
                    BlockState s = chunk.getBlockState(pos);
                    if (s.isAir()) continue;
                    s = asOpen(s);
                    VoxelShape shape = collisionShape(s);
                    flat = reuse && y == minY && shape == Shapes.block() && s.getFluidState().isEmpty();
                    if (shape.isEmpty()) continue;
                    if (shape == Shapes.block()) {
                        if (CollisionGeometry.fullCubeIntersects(x, y, z, body)) return false;
                        continue;
                    }
                    for (AABB box : shape.toAabbs()) if (CollisionGeometry.translatedIntersects(box, x, y, z, body)) return false;
                }
                if (flat) geometry.rememberDraftFloor(floorKey);
            }
        return true;
    }

    private VoxelShape collisionShape(BlockState state) {
        if (draftChunks == null) return state.getCollisionShape(w, m);
        if (state.getBlock().hasDynamicShape()) throw new MtAbort("navigation shape");
        return state.getCollisionShape(draftChunks, m);
    }

    @Override
    public int breakTicks(int x, int y, int z) {
        return breakTicks(x, y, z, false, player.isEyeInFluid(FluidTags.WATER));
    }

    /**
     * 站在挖的位置上按原版速度挖完这一格的 tick（A，11-08 作者「挖的代价 = 实际会用的那件工具的真实破坏时间」）：工具取整个背包里最快的（快捷栏外的多算每兵取物时长），
     * 效率 / 急迫 / 挖掘疲劳 / 破坏速度属性照此刻身上的；afloat = 挖的时候脚不着地（游着、挂在梯子上，原版 ÷ 5），submerged = 眼睛在水里（× 水下挖掘速度属性）
     */
    @Override
    public int breakTicks(int x, int y, int z, boolean afloat, boolean submerged) {
        if (draftChunks != null) throw new MtAbort("navigation mining cost");
        if (!digAllowed.test(player)) return NO_BREAK;
        BlockPos pos = new BlockPos(x, y, z);
        if (!w.isInValidBounds(pos)) return NO_BREAK;
        int chunkX = x >> 4, chunkZ = z >> 4;
        LevelChunk chunk = w.getChunkSource().getChunkNow(chunkX,chunkZ);
        if (chunk == null) return NO_BREAK;
        BlockState s = chunk.getBlockState(pos);
        if (s.isAir() || Cell.hazard(cell(x, y, z)) || !breakable(s) || protectedBlock.test(pos)) return NO_BREAK;
        float hardness = s.getDestroySpeed(w, pos);
        if (hardness < 0) return NO_BREAK;
        BlockPos above = pos.above();
        if (w.isInValidBounds(above) && chunk.getBlockState(above).getBlock() instanceof FallingBlock) return NO_BREAK;
        for (Direction d : Direction.values()) {
            BlockPos next = pos.relative(d);
            if (!w.isInValidBounds(next)) continue;
            int nextX = next.getX() >> 4, nextZ = next.getZ() >> 4;
            LevelChunk adjacent = nextX == chunkX && nextZ == chunkZ ? chunk
                    : w.getChunkSource().getChunkNow(nextX,nextZ);
            // Unknown fluid cannot authorize excavation or request a chunk while planning.
            if (adjacent == null || adjacent.getFluidState(next).is(FluidTags.LAVA)) return NO_BREAK;
        }
        if (hardness == 0) return 1;
        // 整个背包里最快的那件（快捷栏没有的由取物原子取上来，多算每兵 inv.fetchTicks，hotbar_v2 §3；原来写死 4）；按原版破坏速度（效率、急迫、挖掘疲劳、水下、站没站在地上）
        if (fetchTicks < 0) fetchTicks = fetchTicksOf.applyAsInt(player);
        long now = w.getGameTime();
        if (mine == null || mineTick != now) {
            mine = MineMemo.of(player, inv, fetchTicks);
            mineTick = now;
        }
        MineKey key = new MineKey(s, hardness, afloat, submerged);
        Integer known = mine.ticks.get(key);
        if (known != null) return known;
        int ticks = io.github.noncontextual.playerecho.brain.control.nav.MiningChoice.best(inv.getSelectedSlot(), 36, fetchTicks,
                i -> breakDelta(player, inv.getItem(i), s, hardness, !afloat, submerged)).ticks();
        mine.ticks.put(key, ticks);
        return ticks;
    }

    /**
     * breakTicks 的工具时长表，每兵一份、跨 tick 留着（12-02 Player EchoPromo：目标掉进深坑时几十名兵逐 tick 搜到 NO_PATH，挖边逐格重算 36 格 breakDelta
     * 占服务端线程约一半）。值只取决于方块状态、硬度、姿态（键）与背包 36 格的物品 + 组件、急迫 / 挖掘疲劳等级、两项挖掘属性、取物时长（快照）：
     * 取最小值与选中格无关。每个网格每 tick 第一次用时对一次快照，不同就整张清（背包由输入层在玩家 tick 里改，同一网格同一 tick 内不变）
     */
    private record MineKey(BlockState state, float hardness, boolean afloat, boolean submerged) {}
    private static final Map<ServerPlayer, MineMemo> MINE = new java.util.WeakHashMap<>();
    private MineMemo mine;
    private long mineTick = Long.MIN_VALUE;

    private static final class MineMemo {
        final Map<MineKey, Integer> ticks = new java.util.HashMap<>();
        final ItemStack[] slots = new ItemStack[36];
        int haste = Integer.MIN_VALUE, fatigue, fetch;
        double speed, submergedSpeed;

        static MineMemo of(ServerPlayer p, Inventory inv, int fetch) {
            MineMemo m = MINE.computeIfAbsent(p, k -> new MineMemo());
            int haste = net.minecraft.world.effect.MobEffectUtil.hasDigSpeed(p) ? net.minecraft.world.effect.MobEffectUtil.getDigSpeedAmplification(p) : -1;
            var f = p.getEffect(net.minecraft.world.effect.MobEffects.MINING_FATIGUE);
            int fatigue = f == null ? -1 : f.getAmplifier();
            double speed = p.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.BLOCK_BREAK_SPEED);
            double submergedSpeed = p.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.SUBMERGED_MINING_SPEED);
            boolean same = haste == m.haste && fatigue == m.fatigue && fetch == m.fetch && speed == m.speed && submergedSpeed == m.submergedSpeed;
            for (int i = 0; i < 36 && same; i++) {
                ItemStack was = m.slots[i], now = inv.getItem(i);
                same = was != null && (was.isEmpty() ? now.isEmpty() : !now.isEmpty() && ItemStack.isSameItemSameComponents(was, now));
            }
            if (same) return m;
            m.ticks.clear();
            for (int i = 0; i < 36; i++) m.slots[i] = inv.getItem(i).copy();
            m.haste = haste;
            m.fatigue = fatigue;
            m.fetch = fetch;
            m.speed = speed;
            m.submergedSpeed = submergedSpeed;
            return m;
        }
    }

    /** 这名兵最近挖失败过的格（E3，AtomFailMemory 的 DIG）；null = 不查 */
    private java.util.function.LongPredicate failedDigs;

    public McBlockGrid failedDigs(java.util.function.LongPredicate failed) {
        failedDigs = failed;
        return this;
    }

    @Override
    public boolean digFailed(long cell) {
        return failedDigs != null && failedDigs.test(cell);
    }

    /** 按"站在地上挖"、眼睛在不在水里按此刻（寻路规划时人在路上，不按此刻腾空算） */
    public static float breakDelta(ServerPlayer p, ItemStack stack, BlockState state, float hardness, boolean grounded) {
        return breakDelta(p, stack, state, hardness, grounded || p.onGround(), p.isEyeInFluid(FluidTags.WATER));
    }

    /** 原版每 tick 破坏进度（算术见 BreakSpeed）；onGround / submerged = 挖的时候的姿态 */
    public static float breakDelta(ServerPlayer p, ItemStack stack, BlockState state, float hardness, boolean onGround, boolean submerged) {
        if (hardness < 0) return 0;
        if (hardness == 0) return 1;
        float speed = stack.getDestroySpeed(state);
        int eff = speed > 1 ? net.minecraft.world.item.enchantment.EnchantmentHelper.getItemEnchantmentLevel(p.level().registryAccess()
                .lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT).getOrThrow(net.minecraft.world.item.enchantment.Enchantments.EFFICIENCY), stack) : 0;
        int haste = net.minecraft.world.effect.MobEffectUtil.hasDigSpeed(p) ? net.minecraft.world.effect.MobEffectUtil.getDigSpeedAmplification(p) : -1;
        var fatigue = p.getEffect(net.minecraft.world.effect.MobEffects.MINING_FATIGUE);
        boolean harvest = !state.requiresCorrectToolForDrops() || stack.isCorrectToolForDrops(state);
        return (float) io.github.noncontextual.playerecho.brain.control.nav.BreakSpeed.delta(speed, eff, haste, fatigue == null ? -1 : fatigue.getAmplifier(),
                p.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.BLOCK_BREAK_SPEED), submerged,
                p.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.SUBMERGED_MINING_SPEED), onGround, hardness, harvest);
    }

    /** 这件工具挖这个方块的原版进度（按此刻站没站在地上）；挖掘时选工具用 */
    public static float breakDelta(ServerPlayer p, ItemStack stack, BlockState state) {
        return breakDelta(p, stack, state, state.getDestroySpeed(p.level(), p.blockPosition()), false);
    }

    /**
     * §8 硬名单之外；徒手打不开的门（铁门）0.7.9 移出硬名单、只受 60 tick 上限约束（AC-DIG-3）。活板门（木、铁）11-08 移出硬名单（作者「注意挖门还有石栅栏」）：
     * 寻路不会开活板门，竖着挡路时只能挖——木的用斧、铁的用镐，按真实破坏时间；徒手能开的门、栅栏门照旧不挖（右键打开）
     */
    private static boolean breakable(BlockState s) {
        Block b = s.getBlock();
        return !s.hasBlockEntity() && !handOpens(s)
                && !(b instanceof BedBlock) && b != Blocks.OBSIDIAN && b != Blocks.CRYING_OBSIDIAN && b != Blocks.BEDROCK;
    }

    @Override
    public boolean hasBlocks() {
        return blocks() > 0;
    }

    /**
     * 占位罚分的来源 = M7 预约表（movement_fit_o11 §2.7）：此刻各玩家的脚格快照（Reservations.Bodies，主线程每 tick 至多建一次、按列索引）
     * 加别人的站位（STAND，M8 写入）。只看 16 格内别的玩家；快照与中心点在这张网格第一次问 occupied / crowded 时取
     */
    private io.github.noncontextual.playerecho.brain.control.route.Reservations.Bodies others;
    private double ox, oy, oz;
    private static final double OTHERS_R2 = 64 * 4;

    @Override
    public boolean occupied(int x, int y, int z) {
        others();
        if (others != null && others.at(x, y, z, 1, player == null ? null : player.getUUID(), ox, oy, oz, OTHERS_R2) != null) return true;
        return stand(x, y, z);
    }

    /** 别人的站位（M8 写入 M7）：搜索时绕开；没人写时恒 false */
    private boolean stand(int x, int y, int z) {
        if (io.github.noncontextual.playerecho.brain.core.MtGuard.onWorker()) return false;
        return io.github.noncontextual.playerecho.brain.control.route.Reservations.get().occupiedBy(WorldScope.id(w), x, y, z,
                player == null ? null : player.getUUID(), w.getServer().getTickCount(), io.github.noncontextual.playerecho.brain.control.route.Reservations.Kind.STAND) != null;
    }

    @Override
    public double digFaceWait(long[] edits) {
        if (io.github.noncontextual.playerecho.brain.core.MtGuard.onWorker()) return 0;
        var r = io.github.noncontextual.playerecho.brain.control.route.Reservations.get();
        java.util.UUID self = player == null ? null : player.getUUID();
        long now = w.getServer().getTickCount();
        double wait = 0;
        for (long e : edits)
            wait = Math.max(wait, r.expectedWait(io.github.noncontextual.playerecho.brain.control.route.Reservations.Resource.of(io.github.noncontextual.playerecho.brain.control.route.Reservations.Kind.DIG_FACE,
                    WorldScope.id(w), io.github.noncontextual.playerecho.brain.control.nav.Moves.unpackX(e), 0, io.github.noncontextual.playerecho.brain.control.nav.Moves.unpackZ(e)), self, now));
        return wait;
    }

    private void others() {
        if (others != null) return;
        others = bodies(w);
        if (player != null) {
            ox = player.getX();
            oy = player.getY();
            oz = player.getZ();
        }
    }

    /** 这个世界此刻的玩家脚格快照（旁观者不算）：这一 tick 还没建就在主线程建一次（O(玩家数)），工作线程上只读最近一次发布的 */
    public static io.github.noncontextual.playerecho.brain.control.route.Reservations.Bodies bodies(ServerLevel w) {
        var r = io.github.noncontextual.playerecho.brain.control.route.Reservations.get();
        String k = WorldScope.id(w);
        long t = w.getServer().getTickCount();
        var b = r.bodies(k);
        if (b != null && b.tick == t || io.github.noncontextual.playerecho.brain.core.MtGuard.onWorker()) return b;
        java.util.List<io.github.noncontextual.playerecho.brain.control.route.Reservations.Body> l = new java.util.ArrayList<>();
        for (ServerPlayer o : w.players())
            if (!o.isSpectator()) l.add(new io.github.noncontextual.playerecho.brain.control.route.Reservations.Body(o.getUUID(), o.getX(), o.getY(), o.getZ()));
        return r.publishBodies(k, t, l);
    }

    @Override
    public boolean crowded(int x, int y, int z) {
        others();
        if (others == null) return false;
        java.util.UUID self = player == null ? null : player.getUUID();
        for (int[] d : CROWD_COLS) if (others.at(x + d[0], y, z + d[1], 2, self, ox, oy, oz, OTHERS_R2) != null) return true;
        return false;
    }

    private static final int[][] CROWD_COLS = {{0, 0}, {1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    @Override
    public int blocks() {
        return placeAllowed.test(player) ? blocks : 0;
    }

    /** 同 InputTick.sprintRules 的 canSprint 开始条件（不含载具 / 水：路径不在这两种情形下跳坑） */
    @Override
    public boolean canSprint() {
        return draftChunks == null ? sprinting(player) : draftSprinting;
    }

    private static boolean sprinting(ServerPlayer player) {
        return !player.hasEffect(net.minecraft.world.effect.MobEffects.BLINDNESS)
                && (player.getFoodData().hasEnoughFood() || player.getAbilities().mayfly);
    }
}
