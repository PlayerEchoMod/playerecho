package io.github.noncontextual.playerecho.brain.mech;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.mt.MtWorld;
import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.DescendView;
import io.github.noncontextual.playerecho.brain.core.FallModel;
import io.github.noncontextual.playerecho.brain.core.Footholds;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Descend 的感知适配器（docs/DESCEND.md §4、§6）：把人看得见的地形读进 DescendView。只在"想下去"或 Descend 运行时算；
 * 出口与珍珠落点每 RECOMPUTE tick（或换了站的格）重算一次，脚下地面、前方是否被挡每 tick 算。
 * 寻路分类用 McBlockGrid（同一套 Cell），只读不写。
 */
public final class DescendProbe {
    // replay_fix_1121 A3
    static final double TAKEOFF_HEADROOM = 6;
    private static final int RECOMPUTE = 10, FLOOD_CELLS = 256, FLOOD_RADIUS = 12, DROP_SCAN = 64, MAX_FALL = 3;
    /**
     * 出口往下 DROP_SCAN 格还是空的：最近的 EXIT_DEEP 个出口格再往下看到世界底（作者 11-15 录像：兵站在离树冠 71 格、离地 150 格的台面上，64 格内看不到落点，
     * 判成没有下高处的做法，只能在边上蹲着；真人会走到边上跳下去、半空扔珍珠）。每次探测至多多读 EXIT_DEEP × 世界高度格
     */
    private static final int EXIT_DEEP = 6;
    /**
     * 各挑各的边（作者 11-15 录像回放：50 名兵都挑离首领最近的同一格出口，挤在那一格前面互相挡着，推进契约判卡死 77 次）：
     * 每格出口的分数加 0–EXIT_SPREAD 格的偏好，按兵与格子定（同一名兵每次挑得一样，不同的兵散开在边上），真人一群人往下跳也是各找各的位置
     */
    static final double EXIT_SPREAD = 4;
    private static final double PEARL_MAX_RANGE = 32;
    /** 已摔多少格才算失足下落（AC-FALL-7） */
    static final double FALL_MIN = 1.3;
    private static final int PEARL_CANDIDATES = 12;

    private long computedAt = Long.MIN_VALUE;
    private long voidAt = Long.MIN_VALUE;
    /** 找最近可站地面与解虚空珍珠的间隔（tick）、搜索半径（格）、试几个落点 */
    private static final int VOID_RECOMPUTE = 1, VOID_RADIUS = 24, VOID_PEARL_TRIES = 16;
    /**
     * 还没接手的失足解珍珠的间隔（tick）：这时的解只回答"珍珠用不用得上"（选做法），不拿来瞄；天路逐 tick 每兵每 tick 2.5–3.9 ms（往下的解出来之前 16 个落点全试一遍），
     * 4 tick 与档 3 的反应（void.react U{3,4}）同量级
     */
    private static final int PICK_RECOMPUTE = 4;
    /**
     * 瞄的解按几 tick 后的自己算：AimModel 主运动后按 trackGain g 追（skills/aim.json 各档 base 0.6），解以每 tick r 移动时，
     * 下一 tick 出手用的视角稳态落后 = r·(1/g − A)，A = 1/g ≈ 1.67 时为 0。原写法 3（1/g 再加"出手那一 tick"）多算了一 tick：
     * 出手 tick 视角 steady、用的就是上一 tick 转完的朝向。flake 专项 10-31 逐 tick：A = 3 时视角俯仰稳定领先落点窗口 8–12°（窗口俯仰宽 3–6°）
     */
    private static final double VOID_AIM_AHEAD = 1 / 0.6;
    /** 地形列缓存的有效期（tick）与"没扫过"标记 */
    private static final int VOID_COLUMN_TTL = 5, COL_UNKNOWN = Integer.MIN_VALUE + 1;
    /** GameTest 计时：非 null 时每次 voidTargets 的地形列扫描耗时（ns）记进来 */
    public static volatile java.util.List<Long> VOID_TIMING;
    private ServerLevel colWorld;
    private double colBottom;
    private long colTick;
    private int colRef, colX0, colZ0;
    private int[] colStand, colLow, colHm;
    private long cellAt = Long.MIN_VALUE;
    /**
     * 记得的落脚点（design/end_campaign.md §2.3）：站过的格每换一格或每 20 tick 记一次；身边 8 格有虚空列时每 SEEN_EVERY tick 扫一次
     * 半径 SEEN_RADIUS 内看得见的可站面（步长 SEEN_STEP 抽列）。24 格扫描没有落点时，按离自己远近核最近 MEMORY_TRIES 个
     */
    public final Footholds footholds = new Footholds();
    private static final int MEMORY_TRIES = 8, INNER_R = 3, SEEN_EVERY = 100, SEEN_RADIUS = 48, SEEN_STEP = 3, GLIDE_CHECK = 5;
    /** 背离落脚点的水平速度在反应 + 穿上 + 展开鞘翅这段（约 8 tick）里还会多走的路，算进够不够得着 */
    private static final int EQUIP_DRIFT = 8;
    /** 鞘翅回程：多久没有烟花在推、且在往下掉才算"不是在飞而是在掉"（tick） */
    private static final int GLIDE_UNBOOSTED = 20;
    private long lastTick, seenAt = Long.MIN_VALUE / 2, glideAt = Long.MIN_VALUE / 2, boostAt = Long.MIN_VALUE / 2, footAt = Long.MIN_VALUE / 2;
    private int footX = Integer.MIN_VALUE, footY, footZ;
    private final BowlProbe bowl = new BowlProbe();
    /** 空中身体的落点推演（与 MaceProbe 共用，宿主把同一份交给它） */
    public final LandingProbe landing = new LandingProbe();
    /** 本兵转头要几 tick（AimModel.turnTicks，参数 = 角度°）；宿主每 tick 给，没有时按不用转算 */
    public java.util.function.IntUnaryOperator turn;
    /** 宿主每 tick 给（Descend.solverWanted）：落点解法（safeAt / 珍珠解）有没有人读；为假时只有虚空坠落才解 */
    public boolean solve = true;
    /** 宿主每 tick 给（Descend.pearlMisses）：这次下落扔过、没救上的落点，解珍珠时跳过 */
    public List<Vec3> misses = List.of();

    /**
     * @param wanted 寻路器的"想下去"；active：Descend 正在运行（不想下去也要每 tick 看地面）
     */
    public void fill(DescendView d, ServerPlayer p, boolean wanted, net.minecraft.world.phys.Vec3 goal, boolean active, long tick) {
        long dt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        d.fireworkSlot = -1;
        d.glideAlternative = null;
        lastTick = tick;
        remember(p, tick);
        dt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("dp:remember", dt);
        bowl.fill(d, p, tick);
        dt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("dp:bowl", dt);
        d.wanted = wanted;
        if (goal != null) d.goal = new Vec3(goal.x, goal.y, goal.z);
        // 已摔 ≥ 1.3 格才算失足：跳起来的下落段最多 1.25 格（搭路 / 垫高跳上去时脚下是深沟，不能当成要掉下去，0.7.3 ac_bridge_stair 回归）
        d.falling = !p.onGround() && p.getDeltaMovement().y < 0 && p.fallDistance >= FALL_MIN && !p.isFallFlying() && !p.isInWater() && !p.isPassenger() && !p.onClimbable();
        d.fallDamage = 0;
        d.waterNear = null;
        d.explosionLift = p.currentImpulseImpactPos != null;
        // 落点（design/fall_rescue.md §1）：空中就按推演判，不等下落，一直推到落地或世界底部（虚空，AC-END-1）；滑翔中归飞行技能
        boolean airborne = !p.onGround() && !p.isInWater() && !p.isPassenger() && !p.onClimbable();
        io.github.noncontextual.playerecho.brain.core.VoidPredict.Fall land = airborne && !p.isFallFlying() ? landing.of(p) : null;
        d.voidTicks = land != null && land.isVoid() ? land.ticks() : -1;
        d.voidFall = d.voidTicks > 0;
        d.voidDeadline = d.voidFall ? voidTicks(p, true) : -1;
        d.landTicks = land != null && !land.isVoid() ? land.ticks() : -1;
        d.predictedLanding = d.landTicks > 0 ? land.at() : null;
        d.takeoffY = footX == Integer.MIN_VALUE ? Double.NaN : footY;
        dt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("dp:void", dt);
        // 鞘翅回程（§2.3）：自己在滑翔（不是 Descend 在飞）时每 GLIDE_CHECK tick 看一次脚下与最近的落脚点
        boolean glideCheck = airborne && p.isFallFlying() && !active;
        if (!glideCheck) d.glideVoid = false;
        if (!wanted && !active && !d.falling && !d.voidFall && !glideCheck) {
            // 只在滑翔时成立的两项也要清：早返回时不清，降落那一刻的"前方被挡"会一直挂着——下划线落地后永远不穿鞘翅散步
            //（GroundElytraPreference 要它为假），锤兵的下降转俯冲（MacePack）和空中恢复也读它（作者 11-05 录像 + 存档实测）
            d.aheadBlocked = false;
            d.rocketBoost = false;
            d.probed = false;
            d.safeAt = null;
            d.safeMemory = false;
            d.voidPearl = false;
            return;
        }
        if (io.github.noncontextual.playerecho.brain.core.Prof.profile) io.github.noncontextual.playerecho.brain.core.Prof.count("dp:deep", 1);
        d.probed = true;
        ServerLevel w = p.level();
        McBlockGrid g = new McBlockGrid(p, pos -> false, false);
        d.protection = EnchantmentHelper.getDamageProtection(w, p, w.damageSources().fall());
        d.waterAllowed = !Boolean.TRUE.equals(w.environmentAttributes().getValue(EnvironmentAttributes.WATER_EVAPORATES, p.blockPosition()));
        d.inPortal = inPortal(g, p);
        ground(d, p, land);
        d.aheadBlocked = p.isFallFlying() && ahead(p);
        d.waterSource = waterSource(p);
        items(d, p);
        d.rocketBoost = p.isFallFlying() && MaceProbe.fireworkBoost(p) > 0;
        if (d.rocketBoost) boostAt = tick;
        // 落地伤害在解珍珠之前算：要不要自救、珍珠的时间预算都按它
        if (d.falling) fall(d, p);
        // 失足、预测摔伤到了自救线（Descend.rescueNeeded 同一条）、快捷栏有珍珠：Descend 还没接手就要解出珍珠，选做法时才知道珍珠用不用得上。
        // 没珍珠的不扫（24 格的列扫描只给珍珠和虚空用）。Descend 不读解的时候（已选定水桶 / 风弹 / 方块、关了失足自救的锤兵滑翔俯冲）也不扫
        boolean costly = d.falling && !d.explosionLift && d.fallDamage >= io.github.noncontextual.playerecho.brain.skill.mobility.Descend.RESCUE_FRAC * p.getHealth() && hasPearl(p);
        long ts = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        if (d.voidFall || solve && (active && airborne || costly)) {
            // 还没接手的失足（只为选做法：珍珠用不用得上）每 PICK_RECOMPUTE tick 解一次，接手 / 虚空每 tick（瞄准跟着解走）
            int every = active || d.voidFall ? VOID_RECOMPUTE : PICK_RECOMPUTE;
            if (voidAt == Long.MIN_VALUE || tick < voidAt || tick - voidAt >= every || d.safeAt == null) {
                voidAt = tick;
                if (io.github.noncontextual.playerecho.brain.core.Prof.profile) io.github.noncontextual.playerecho.brain.core.Prof.count(active ? "dp:solve:active" : "dp:solve:pick", 1);
                voidTargets(d, g, p, true, costly && !d.voidFall);
            }
        } else if (glideCheck) {
            if (tick - glideAt >= GLIDE_CHECK) {
                glideAt = tick;
                if (Double.isNaN(d.groundY)) {
                    voidTargets(d, g, p, false, false);
                    d.glideVoid = tick - boostAt >= GLIDE_UNBOOSTED && glideVoid(d, p);
                } else {
                    d.glideVoid = false;
                    d.safeAt = null;
                    d.safeMemory = false;
                }
            }
        } else {
            d.safeAt = null;
            d.safeMemory = false;
            d.voidPearl = false;
        }
        io.github.noncontextual.playerecho.brain.core.Prof.lap("dp:solve", ts);
        int x = p.getBlockX(), y = Mth.floor(p.getY() + 0.01), z = p.getBlockZ();
        long cell = Moves.pack(x, y, z);
        if (tick - computedAt >= RECOMPUTE || cell != cellAt) {
            computedAt = tick;
            cellAt = cell;
            exits(d, g, w, p, x, y, z);
            // replay_fix_1121 A3
            d.takeoffClear = w.noCollision(p, p.getBoundingBox().expandTowards(0, TAKEOFF_HEADROOM, 0));
            pearl(d, g, p, x, y, z);
        }
    }

    /**
     * 失足下落（AC-FALL-7）：预测落地伤害（已摔距离 + 离地高度，FallModel 同寻路器的跳下规则；落点是水为 0），
     * 和按剩余下落 tick 空中横移够得着的水面（空中加速度 0.02 × 0.98、阻力 0.91，余量取八五成）
     */
    private static void fall(DescendView d, ServerPlayer p) {
        if (Double.isNaN(d.groundY)) return;
        double h = p.getY() - d.groundY;
        var res = p.getEffect(net.minecraft.world.effect.MobEffects.RESISTANCE);
        FallModel fm = new FallModel(p.getAttributeValue(Attributes.SAFE_FALL_DISTANCE), p.getAttributeValue(Attributes.FALL_DAMAGE_MULTIPLIER),
                d.protection, res == null ? 0 : res.getAmplifier() + 1);
        d.fallDamage = d.groundWater ? 0 : fm.damage(p.fallDistance + Math.max(0, h));
        int k = Ballistics.ticksToLand(h, p.getDeltaMovement().y);
        if (k == Integer.MAX_VALUE || k <= 0) return;
        double drift = io.github.noncontextual.playerecho.brain.core.Ballistics.airDrift(k);
        double reach = io.github.noncontextual.playerecho.brain.core.Ballistics.airReach(k);
        double lx = p.getX() + p.getDeltaMovement().x * drift, lz = p.getZ() + p.getDeltaMovement().z * drift;
        int r = (int) Math.min(8, Math.ceil(reach));
        ServerLevel w = p.level();
        int gy = Mth.floor(d.groundY);
        double best = Double.POSITIVE_INFINITY;
        for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) {
            int bx = Mth.floor(lx) + dx, bz = Mth.floor(lz) + dz;
            // 预测落点可能落在没加载的区块：不读（读了就当场同步加载，一兵复现 387 ms），当没有水
            if (!w.hasChunk(bx >> 4, bz >> 4)) continue;
            // 落进水只要身体碰到水格：瞄格里离预测落点最近、离格边 0.35 的点
            double cx = Math.max(bx + 0.35, Math.min(bx + 0.65, lx)), cz = Math.max(bz + 0.35, Math.min(bz + 0.65, lz)), dist = Math.hypot(cx - lx, cz - lz);
            if (dist > reach || dist >= best) continue;
            for (int y = gy + 1; y >= gy - 2; y--) {
                BlockPos q = new BlockPos(bx, y, bz);
                if (!w.getFluidState(q).is(FluidTags.WATER)) continue;
                // 水面以上那一格要空着（不是被盖住的水）
                if (!w.getBlockState(q.above()).getCollisionShape(w, q.above()).isEmpty()) break;
                // 池沿：同层四邻有实心碰撞时，原版先算竖直碰撞、落地前一 tick 碰撞箱（半宽 0.3）压着池沿就被沿顶托住（FALL-5 11-05：
                // 瞄池边格中心离石沿 0.5 格，6 次 4 次站在水面上方掉血）。排序按实心邻格加罚、优先池中间；瞄准点从实心一侧往里推
                boolean west = solid(w, q.west()), east = solid(w, q.east()), north = solid(w, q.north()), south = solid(w, q.south());
                int edges = (west ? 1 : 0) + (east ? 1 : 0) + (north ? 1 : 0) + (south ? 1 : 0);
                double score = dist + EDGE_PENALTY * edges;
                if (score >= best) break;
                best = score;
                d.waterNear = new Vec3(bx + 0.5 + EDGE_PUSH * ((west ? 1 : 0) - (east ? 1 : 0)), y + 1,
                        bz + 0.5 + EDGE_PUSH * ((north ? 1 : 0) - (south ? 1 : 0)));
                break;
            }
        }
    }

    /** 选落水格（FALL-5 11-05）：每个实心同层邻格的排序罚分（格）与瞄准点往池里推的距离 */
    static final double EDGE_PENALTY = 0.6, EDGE_PUSH = 0.3;

    private static boolean solid(ServerLevel w, BlockPos at) {
        // 邻格在没加载的区块：不读（同步加载），当实心（多罚分、不往那边推）
        return !w.hasChunk(at.getX() >> 4, at.getZ() >> 4) || !w.getBlockState(at).getCollisionShape(w, at).isEmpty();
    }

    private static String dim(ServerLevel w) {
        return WorldScope.id(w);
    }

    /** 站在地上：脚下那格有碰撞、不是屏障、在底部以上就记进落脚点；身边有虚空列时顺带扫一遍看得见的可站面 */
    private void remember(ServerPlayer p, long tick) {
        if (!p.onGround() || p.isInWater() || p.isPassenger()) return;
        int x = p.getBlockX(), y = Mth.floor(p.getY() + 0.01), z = p.getBlockZ();
        if (x == footX && y == footY && z == footZ && tick - footAt < 20) return;
        ServerLevel w = p.level();
        double bottom = VoidZones.bottom(w, p.getX(), p.getZ());
        BlockPos below = new BlockPos(x, y - 1, z);
        var st = w.getBlockState(below);
        var shape = st.getCollisionShape(w, below);
        if (y - 1 < bottom || shape.isEmpty() || st.is(net.minecraft.world.level.block.Blocks.BARRIER)) return;
        footX = x;
        footY = y;
        footZ = z;
        footAt = tick;
        String dim = dim(w);
        footholds.record(dim, x, y, z, tick, true, LandingSupport.observed(dim, x, y - 1, z, shape.toAabbs()));
        if (tick - seenAt >= SEEN_EVERY && nearVoid(w, x, z, bottom)) {
            seenAt = tick;
            seen(w, p, x, y, z, bottom, dim, tick);
        }
    }

    /** 前后左右 8 格的列里有虚空（高度图顶在底部以下）；没加载的不算 */
    private static boolean nearVoid(ServerLevel w, int x, int z, double bottom) {
        int[][] off = {{8, 0}, {-8, 0}, {0, 8}, {0, -8}};
        for (int[] o : off) {
            int hm = top(w, x + o[0], z + o[1]);
            if (hm != Integer.MIN_VALUE && hm - 1 < bottom) return true;
        }
        return false;
    }

    /**
     * 看见过的落脚点：半径 SEEN_RADIUS 内每 SEEN_STEP 格抽一列的可站面（standY），只记最近的 2 × SEEN_CAP 列里眼睛到那一格顶面上方视线不被挡的，
     * 从远到近记（近的留得住）；自己所在粗格周围不记（站着的那片已经按站过记了）
     */
    private void seen(ServerLevel w, ServerPlayer p, int x0, int y0, int z0, double bottom, String dim, long tick) {
        McBlockGrid g = new McBlockGrid(p, pos -> false, false);
        List<int[]> found = new ArrayList<>();
        for (int dx = -SEEN_RADIUS; dx <= SEEN_RADIUS; dx += SEEN_STEP) for (int dz = -SEEN_RADIUS; dz <= SEEN_RADIUS; dz += SEEN_STEP) {
            int r2 = dx * dx + dz * dz;
            if (r2 > SEEN_RADIUS * SEEN_RADIUS || Math.max(Math.abs(dx), Math.abs(dz)) < Footholds.CELL) continue;
            int y = standY(w, g, x0 + dx, z0 + dz, y0, bottom);
            if (y != Integer.MIN_VALUE) found.add(new int[]{x0 + dx, y, z0 + dz, r2});
        }
        found.sort((a, b) -> Integer.compare(a[3], b[3]));
        List<int[]> near = found.subList(0, Math.min(found.size(), 2 * Footholds.SEEN_CAP));
        for (int i = near.size() - 1; i >= 0; i--) {
            int[] c = near.get(i);
            if (visible(w, p, new net.minecraft.world.phys.Vec3(c[0] + 0.5, c[1], c[2] + 0.5))) footholds.record(dim, c[0], c[1], c[2], tick, false);
        }
    }

    /**
     * 记得的落脚点当落点（24 格扫描没找到时）：最近的 MEMORY_TRIES 个（区块加载着的）逐个核这一格还能站（不能站就忘掉），往里挑内侧格（inner），
     * 分数同扫描（水平距离 + 0.6 × 高出格数 + 1.5 × (3 − 离边格数)）；身上有能用的鞘翅时，按此刻高度、背离速度（EQUIP_DRIFT）、烟花数飞不回去的加 1000，
     * 排在够得着的后面（珍珠照样按分数试）。返回有没有加进去
     */
    private boolean memoryLands(DescendView d, McBlockGrid g, ServerPlayer p, ServerLevel w, double bottom, List<Land> out) {
        List<Footholds.Spot> spots = new ArrayList<>(footholds.recent(dim(w), lastTick, Footholds.AGE));
        spots.sort(Comparator.comparingDouble(s -> Math.hypot(s.x() + 0.5 - p.getX(), s.z() + 0.5 - p.getZ())));
        net.minecraft.world.phys.Vec3 v = p.getDeltaMovement();
        int tried = 0;
        for (Footholds.Spot s : spots) {
            if (tried >= MEMORY_TRIES) break;
            if (!w.getChunkSource().hasChunk(s.x() >> 4, s.z() >> 4)) continue;
            tried++;
            if (s.y() - 1 < bottom || !Moves.standable(g, s.x(), s.y(), s.z())) {
                footholds.forget(s);
                continue;
            }
            int[] in = inner(g, s.x(), s.y(), s.z(), p);
            double hx = in[0] + 0.5 - p.getX(), hz = in[1] + 0.5 - p.getZ(), dist = Math.hypot(hx, hz);
            double away = dist > 1e-6 ? -(v.x * hx + v.z * hz) / dist : 0, climb = s.y() + 1 - p.getY();
            boolean reach = Ballistics.glideReach(dist + Ballistics.driftAway(away, EQUIP_DRIFT), climb, d.fireworks, d.fireworkFlight);
            out.add(new Land(in[0], s.y(), in[1], dist + 0.6 * Math.max(0, s.y() - p.getY()) + 1.5 * (3 - in[2]) + (d.elytraUsable && !reach ? 1000 : 0)));
        }
        return !out.isEmpty();
    }

    /**
     * 记得的那一格附近（±INNER_R）同一高度的可站格里离边最远的（离边 = 2 格内最近一个不可站格的切比雪夫距离，都可站为 3），一样远取离自己近的：
     * {x, z, 离边}。落地点要在落脚区域内侧，不落在边沿（§2.3）
     */
    private static int[] inner(McBlockGrid g, int x0, int y, int z0, ServerPlayer p) {
        int r = INNER_R + 2, n = 2 * r + 1;
        boolean[] ok = new boolean[n * n];
        for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) ok[(dx + r) * n + dz + r] = Moves.standable(g, x0 + dx, y, z0 + dz);
        int[] best = {x0, z0, 0};
        double bestD = Double.POSITIVE_INFINITY;
        for (int dx = -INNER_R; dx <= INNER_R; dx++) for (int dz = -INNER_R; dz <= INNER_R; dz++) {
            if (!ok[(dx + r) * n + dz + r]) continue;
            int depth = 3;
            for (int ax = -2; ax <= 2 && depth > 0; ax++) for (int az = -2; az <= 2; az++) {
                int dd = Math.max(Math.abs(ax), Math.abs(az));
                if (dd == 0 || dd >= depth) continue;
                if (!ok[(dx + ax + r) * n + dz + az + r]) depth = dd;
            }
            double dist = Math.hypot(x0 + dx + 0.5 - p.getX(), z0 + dz + 0.5 - p.getZ());
            if (depth > best[2] || depth == best[2] && dist < bestD) {
                best = new int[]{x0 + dx, z0 + dz, depth};
                bestD = dist;
            }
        }
        return best;
    }

    /**
     * 鞘翅回程的判定（§2.3，探针已确认脚下 64 格内没有地面）：有落脚点、不放烟花滑不过去，且剩下的烟花只够飞回去（≤ 要的发数 + 1）
     * 或已经掉到不比落脚点高 4 格、还在往下掉（GLIDE_UNBOOSTED tick 没有烟花在推由调用处判）
     */
    private static boolean glideVoid(DescendView d, ServerPlayer p) {
        if (d.safeAt == null || d.rocketBoost) return false;
        double dist = Math.hypot(d.safeAt.x() - p.getX(), d.safeAt.z() - p.getZ()), climb = d.safeAt.y() + 1 - p.getY();
        if (Ballistics.glideReach(dist, climb, 0, 1)) return false;
        return d.fireworks <= Ballistics.rocketsNeeded(dist, climb, d.fireworkFlight) + 1 || p.getY() < d.safeAt.y() + 4 && p.getDeltaMovement().y < -0.2;
    }

    /** 虚空坠落推演（VoidPredict）：每一步用身体碰撞箱沿位移扫过的体积查方块碰撞 */
    private static int voidTicks(ServerPlayer p, boolean death) {
        ServerLevel w = p.level();
        net.minecraft.world.phys.Vec3 pos0 = p.position();
        var box0 = p.getBoundingBox();
        double bottom = death ? VoidZones.death(w, pos0.x, pos0.z) : VoidZones.bottom(w, pos0.x, pos0.z);
        return io.github.noncontextual.playerecho.brain.core.VoidPredict.ticks(new Vec3(pos0.x, pos0.y, pos0.z), vec(p.getDeltaMovement()), bottom, (from, step) -> {
            var b = box0.move(from.x() - pos0.x, from.y() - pos0.y, from.z() - pos0.z).expandTowards(step.x(), step.y(), step.z());
            return !w.noCollision(p, b);
        });
    }

    private static Vec3 vec(net.minecraft.world.phys.Vec3 v) {
        return new Vec3(v.x, v.y, v.z);
    }

    private record Land(int x, int y, int z, double score) {}

    /** Optional read-only native diagnostic. Reach excludes residual attached boost, which is reported separately. */
    public record VoidLandCandidate(Vec3 at, double existingScore, double distance, double climb, double away, boolean inventoryReach) {}
    public record VoidLandScan(java.util.UUID player, long tick, Vec3 pos, Vec3 velocity, double bottom,
                              int fireworks, boolean attachedBoost, boolean memory, int count, int lowerCount, int reachableCount,
                              VoidLandCandidate geometricBest, VoidLandCandidate lowerBest, VoidLandCandidate reachableBest) {}
    public static volatile java.util.function.Consumer<VoidLandScan> VOID_LAND_SCAN;
    private long voidTraceAt = Long.MIN_VALUE / 2;

    private static VoidLandCandidate candidate(Land land, ServerPlayer p, DescendView d) {
        net.minecraft.world.phys.Vec3 velocity=p.getDeltaMovement();
        double dx=land.x+.5-p.getX(),dz=land.z+.5-p.getZ(),distance=Math.hypot(dx,dz);
        double away=distance>1e-6?-(velocity.x*dx+velocity.z*dz)/distance:0,climb=land.y+1-p.getY();
        boolean reach=Ballistics.glideReach(distance+Ballistics.driftAway(away,EQUIP_DRIFT),climb,d.fireworks,d.fireworkFlight);
        return new VoidLandCandidate(new Vec3(land.x+.5,land.y,land.z+.5),land.score,distance,climb,away,reach);
    }

    private void traceVoidLands(List<Land> lands, ServerPlayer p, DescendView d, double bottom, long tick) {
        var trace=VOID_LAND_SCAN;
        if(trace==null||tick>=voidTraceAt&&tick-voidTraceAt<5)return;
        voidTraceAt=tick;
        VoidLandCandidate first=null,lower=null,reachable=null;int lows=0,reaches=0;
        for(Land land:lands){
            var candidate=candidate(land,p,d);
            if(first==null)first=candidate;
            if(land.y<p.getY()-2){lows++;if(lower==null)lower=candidate;}
            if(candidate.inventoryReach){reaches++;if(reachable==null)reachable=candidate;}
        }
        trace.accept(new VoidLandScan(p.getUUID(),tick,vec(p.position()),vec(p.getDeltaMovement()),bottom,d.fireworks,d.rocketBoost,d.safeMemory,
                lands.size(),lows,reaches,first,lower,reachable));
    }

    /**
     * 最近的可站地面与虚空珍珠（AC-END-2）：半径 24 格内每一列的最高可站面（MOTION_BLOCKING_NO_LEAVES 高度图，没加载的区块不看、底部以下不算），
     * 分数 = 水平距离 + 0.6 × 比自己高出的格数 + 2（四邻有一格不在同一高度 = 边上，珍珠 / 落地容易擦边）。safeAt = 分数最低的；
     * 珍珠按分数从低往高试 8 个：带着自己的 getMovement 解出手角、逐 tick 查弹道，第一次撞到的是落点那一格的顶面、飞行 tick 比掉到底部少 1 以上
     */
    private BlockPos pearlTarget;

    /**
     * @param back 失足摔伤够重、落点不是虚空（design/fall_rescue.md §2）：落点按"回到起跳的那一层（高度 ≥ 起跳脚高 − 1）在前、其余照分数"排，
     *             回得去就扔回去（保住高度），回不去才往下扔；珍珠的飞行时间要比身体着地早 1 tick 以上
     */
    private void voidTargets(DescendView d, McBlockGrid g, ServerPlayer p, boolean pearls, boolean back) {
        ServerLevel w = p.level();
        d.safeAt = null;
        d.safeMemory = false;
        d.voidPearl = d.voidPearlNow = false;
        int x0 = p.getBlockX(), z0 = p.getBlockZ();
        double bottom = VoidZones.bottom(w, p.getX(), p.getZ());
        List<Land> lands = new ArrayList<>();
        int n = 2 * VOID_RADIUS + 1;
        int[] stand = new int[n * n];
        java.util.Arrays.fill(stand, Integer.MIN_VALUE);
        int y0 = Mth.floor(p.getY());
        long t0 = System.nanoTime(), now = w.getServer().getTickCount(), tc = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        // 地形列缓存（VOID_COLUMN_TTL tick 内、同一世界与底部）：按绝对坐标存每列的可站高度 c、扫过的窗口下沿 low 与高度图的顶 hm。
        // standY 取窗口 [y0 − 79, min(hm, y0 + 24)] 里最高的可站格；y0 只降不升时 c 落在新窗口里就仍是新窗口的最高（更高的会先在旧窗口里被找到）；
        // 旧值为空时只补扫窗口新露出来的下面那一段 [y0 − 79, low − 1]（高度图低于它就不用碰区块）；c 高出了窗口顶才整列重扫。每列的结果都写回缓存。
        // 原来只有整扫时写缓存、空列一往下掉就整列重扫：下落中每 tick 1800 列全重扫（天路逐 tick 一次 1.6 ms）。地形这几 tick 不变时结果与每 tick 全扫逐列相同
        boolean reuse = colStand != null && colWorld == w && colBottom == bottom && now - colTick <= VOID_COLUMN_TTL && y0 <= colRef;
        if (!reuse) {
            colWorld = w;
            colBottom = bottom;
            colTick = now;
            colRef = y0;
            colX0 = x0;
            colZ0 = z0;
            if (colStand == null) {
                colStand = new int[n * n];
                colLow = new int[n * n];
                colHm = new int[n * n];
            }
            java.util.Arrays.fill(colStand, COL_UNKNOWN);
        }
        colRef = Math.min(colRef, y0);
        for (int dx = -VOID_RADIUS; dx <= VOID_RADIUS; dx++) for (int dz = -VOID_RADIUS; dz <= VOID_RADIUS; dz++) {
            if (dx * dx + dz * dz > VOID_RADIUS * VOID_RADIUS) continue;
            int x = x0 + dx, z = z0 + dz, cx = x - colX0 + VOID_RADIUS, cz = z - colZ0 + VOID_RADIUS, v;
            int k = cx >= 0 && cx < n && cz >= 0 && cz < n ? cx * n + cz : -1;
            int c = k >= 0 ? colStand[k] : COL_UNKNOWN, lo = y0 - 79;
            if (c != COL_UNKNOWN && c != Integer.MIN_VALUE && c <= y0 + 24 && c >= lo) v = c;
            else if (c == Integer.MIN_VALUE && colHm[k] != Integer.MIN_VALUE && lo >= colLow[k]) v = c;
            else if (c == Integer.MIN_VALUE && colHm[k] != Integer.MIN_VALUE) {
                int hm = colHm[k], top = Math.min(Math.min(hm, y0 + 24), colLow[k] - 1);
                v = top < lo || hm - 1 < bottom ? Integer.MIN_VALUE : standIn(w, g, x, z, top, lo, bottom);
            } else {
                var chunk = w.getChunkSource().getChunkNow(x >> 4, z >> 4);
                int hm = chunk == null ? Integer.MIN_VALUE : chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x & 15, z & 15) + 1;
                v = hm == Integer.MIN_VALUE || hm - 1 < bottom ? Integer.MIN_VALUE : standIn(w, g, x, z, Math.min(hm, y0 + 24), lo, bottom);
                if (k >= 0) colHm[k] = hm;
            }
            if (k >= 0) {
                colStand[k] = v;
                colLow[k] = lo;
            }
            stand[(dx + VOID_RADIUS) * n + dz + VOID_RADIUS] = v;
        }
        if (VOID_TIMING != null) VOID_TIMING.add(System.nanoTime() - t0);
        io.github.noncontextual.playerecho.brain.core.Prof.lap("dp:solve:cols", tc);
        for (int dx = -VOID_RADIUS; dx <= VOID_RADIUS; dx++) for (int dz = -VOID_RADIUS; dz <= VOID_RADIUS; dz++) {
            int top = stand[(dx + VOID_RADIUS) * n + dz + VOID_RADIUS];
            if (top == Integer.MIN_VALUE) continue;
            // 离边多远（3 格内最近一列不在同一高度的切比雪夫距离）：落点误差（瞄准、原版散布）约 1 格，往里挑
            int depth = 3;
            for (int ax = dx - 2; ax <= dx + 2 && depth > 0; ax++) for (int az = dz - 2; az <= dz + 2; az++) {
                int dd = Math.max(Math.abs(ax - dx), Math.abs(az - dz));
                if (dd == 0 || dd >= depth) continue;
                if (Math.abs(ax) > VOID_RADIUS || Math.abs(az) > VOID_RADIUS || stand[(ax + VOID_RADIUS) * n + az + VOID_RADIUS] != top) depth = dd;
            }
            double edge = 1.5 * (3 - depth);
            int x = x0 + dx, z = z0 + dz;
            double hx = x + 0.5 - p.getX(), hz = z + 0.5 - p.getZ();
            lands.add(new Land(x, top, z, Math.hypot(hx, hz) + 0.6 * Math.max(0, top - p.getY()) + edge));
        }
        // 24 格内没有可站面：用记得的落脚点（§2.3），珍珠也照样试这几个
        if (lands.isEmpty()) d.safeMemory = memoryLands(d, g, p, w, bottom, lands);
        if (lands.isEmpty()) { traceVoidLands(lands,p,d,bottom,now); return; }
        if (back && !Double.isNaN(d.takeoffY)) {
            double rise = d.takeoffY - 1;
            lands.sort(Comparator.comparing((Land l) -> l.y < rise).thenComparingDouble(Land::score));
        } else lands.sort(Comparator.comparingDouble(Land::score));
        traceVoidLands(lands,p,d,bottom,now);
        Land best = lands.get(0);
        d.safeAt = new Vec3(best.x + 0.5, best.y, best.z + 0.5);
        // Keep the original safeAt/pearl ordering. This capability is only for the spent glide body's retry.
        if(!d.safeMemory&&p.isFallFlying()&&d.elytraUsable&&!d.rocketBoost&&d.fireworks==0&&p.getY()<best.y&&!hasFlightRocket(p)){
            for(Land land:lands){
                if(land.y>=p.getY())continue;
                var alternative=candidate(land,p,d);
                if(alternative.inventoryReach()){d.glideAlternative=alternative.at();break;}
            }
            if(d.glideAlternative==null)d.glideAlternative=farGlideAlternative(d,g,p,bottom);
        }
        if (!pearls || !hasPearl(p)) return;
        net.minecraft.world.phys.Vec3 eye0 = p.getEyePosition().subtract(0, Ballistics.PEARL_EYE_DROP, 0);
        net.minecraft.world.phys.Vec3 mv0 = p.getKnownMovement().lengthSqr() > 1e-8 ? p.getKnownMovement() : p.getDeltaMovement();
        int limit0 = d.voidFall ? Math.max(d.voidTicks, d.voidDeadline) - 1 : d.landTicks > 0 ? d.landTicks - 1 : Integer.MAX_VALUE;
        d.voidPearlNow = arcLands(w, g, p, eye0, p.getYRot(), p.getXRot(), mv0, bottom, limit0);
        // 瞄的解按 VOID_AIM_AHEAD tick 后的自己算（无输入下落推演，非整数 tick 在前后两 tick 的状态间线性插值）；出手与否仍只看此刻视角（voidPearlNow）
        int lo = (int) Math.floor(VOID_AIM_AHEAD);
        double f = VOID_AIM_AHEAD - lo;
        Vec3 here = new Vec3(p.getX(), p.getY(), p.getZ()), v0 = new Vec3(mv0.x, mv0.y, mv0.z);
        Vec3[] a0 = io.github.noncontextual.playerecho.brain.core.VoidPredict.after(here, v0, lo), a1 = io.github.noncontextual.playerecho.brain.core.VoidPredict.after(here, v0, lo + 1);
        Vec3 aheadPos = a0[0].add(a1[0].sub(a0[0]).scale(f)), aheadVel = a0[1].add(a1[1].sub(a0[1]).scale(f));
        net.minecraft.world.phys.Vec3 start = eye0.add(aheadPos.x() - p.getX(), aheadPos.y() - p.getY(), aheadPos.z() - p.getZ());
        net.minecraft.world.phys.Vec3 mv = new net.minecraft.world.phys.Vec3(aheadVel.x(), aheadVel.y(), aheadVel.z());
        int limit = limit0 - (int) Math.ceil(VOID_AIM_AHEAD);
        // 上一 tick 瞄的那个落点还解得出就先试它：落点每 tick 换来换去，转头一直在追（GameTest 首版误差停在 20° 上下）
        if (pearlTarget != null) for (int i = 0; i < lands.size(); i++) {
            Land l = lands.get(i);
            if (l.x == pearlTarget.getX() && l.y == pearlTarget.getY() && l.z == pearlTarget.getZ()) {
                lands.remove(i);
                lands.add(0, l);
                break;
            }
        }
        // 扔回去的落点排在前面时两类各试一半：天路这种整片都是"回去"的落点，16 个名额全给它们，往下的落点一个都轮不到（GameTest ac_fall_sky_road 首版逐 tick）
        double up = back && !Double.isNaN(d.takeoffY) ? d.takeoffY - 1 : Double.NaN;
        int backTries = 0, downTries = 0, cap = Double.isNaN(up) ? VOID_PEARL_TRIES : VOID_PEARL_TRIES / 2;
        // 转得过去才算解得出（design/fall_rescue.md §2）：从此刻视角转到这条弹道要 AimModel 估计的 need tick；比瞄准提前量长时，need tick 后的自己也要还打得到这一格
        //（飞行时间预算扣掉这几 tick）。逐条弹道判、在算落点窗口之前判（窗口一条要再走最多 32 条弹道，判不过的白算）。只在有落点的失足里判（回去 / 往下二选一靠它）；
        // 虚空照旧（截止高度远、AC-END 各组按原来的提前量调过，加这道门 ac_end_1 珍珠组 29 / 30 → 27 / 30）。瞄的仍是提前量那一 tick 的解（转的途中解一直在收拢；
        // 改瞄 need tick 后的解时目标随 need 跳，ac_end_1 珍珠组 29 / 30 → 21 / 30）。只按此刻视角判"来不来得及"会把朝上看着首领时的慢珍珠判成来不及、
        // 不等转头就扔（录像 15_22_21 的 12 次摔死）
        boolean gate = turn != null && !Double.isNaN(up);
        int[] needAt = {Integer.MIN_VALUE};
        net.minecraft.world.phys.Vec3[] after = new net.minecraft.world.phys.Vec3[2];
        for (int i = 0; i < lands.size() && backTries + downTries < VOID_PEARL_TRIES; i++) {
            Land l = lands.get(i);
            if (missed(l)) continue;
            if (!Double.isNaN(up) && l.y >= up ? backTries++ >= cap : downTries++ >= cap) continue;
            // 瞄点按落点误差往落脚区域内侧挪（end_campaign §2.6）：窄桥 / 环外沿的格，挪向周围同高可站格的重心
            Vec3 c0 = new Vec3(l.x + 0.5, l.y, l.z + 0.5);
            Vec3 in = io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan.inset(c0, centroid(g, l.x, l.y, l.z),
                    io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan.landingError(Math.hypot(c0.x() - start.x, c0.z() - start.z)));
            net.minecraft.world.phys.Vec3 t = new net.minecraft.world.phys.Vec3(in.x(), in.y(), in.z());
            java.util.function.Predicate<double[]> turnable = !gate ? null : a -> {
                int need = turn.applyAsInt((int) Math.ceil(viewAngle(p.getYRot(), p.getXRot(), a[0], a[1])));
                if (need <= Math.ceil(VOID_AIM_AHEAD)) return true;
                if (needAt[0] != need) {
                    // need tick 后的自己（同一 need 的各落点共用一次推演）
                    needAt[0] = need;
                    Vec3[] an = io.github.noncontextual.playerecho.brain.core.VoidPredict.after(here, v0, need);
                    after[0] = eye0.add(an[0].x() - p.getX(), an[0].y() - p.getY(), an[0].z() - p.getZ());
                    after[1] = new net.minecraft.world.phys.Vec3(an[1].x(), an[1].y(), an[1].z());
                }
                return reachable(w, g, p, t, after[0], after[1], bottom, limit0 - need);
            };
            double[][] sol = solve(w, g, p, t, start, mv, bottom, limit, turnable);
            if (sol != null) {
                double[] pick = sol[0], ext = sol[1];
                double hd = Math.hypot(t.x - start.x, t.z - start.z);
                d.voidPearl = true;
                d.voidPearlYaw = pick[0];
                d.voidPearlPitch = pick[1] + (ext[0] - ext[1]) / 2;
                d.voidPearlAt = new Vec3(l.x + 0.5, l.y, l.z + 0.5);
                d.voidPearlTol = Math.max(0.5, Math.min((ext[0] + ext[1]) / 2, Aim.angularRadius(1.5, hd)));
                pearlTarget = new BlockPos(l.x, l.y, l.z);
                return;
            }
        }
        pearlTarget = null;
    }

    /**
     * 打 t 的几条弹道（从 start 带着自己的速度 mv 扔）里，飞行 tick < limit、整条落得上去的，取落点窗口最宽的：{解 {yaw, pitch, 飞行 tick}, 窗口 {往 +, 往 −}}；没有为 null。
     * 从陡往平排（窗口一样宽时取陡的）：平的那条随自己下落变得很快，高抛的那条俯仰几乎不变。几条解里取落点窗口（俯仰上弹道仍落得上去、传送后站得住的那一段）最宽的，
     * 瞄窗口正中：解对着格中心，常在窗口一边（flake 专项逐 tick：高抛那条在最后两 tick 的窗口宽 15°，按格中心解出的角落在其中只宽 4.75° 的上半段边上）
     */
    private static double[][] solve(ServerLevel w, McBlockGrid g, ServerPlayer p, net.minecraft.world.phys.Vec3 t, net.minecraft.world.phys.Vec3 start, net.minecraft.world.phys.Vec3 mv, double bottom, int limit,
                                    java.util.function.Predicate<double[]> turnable) {
        if (limit <= 0) return null;
        List<double[]> sols = new ArrayList<>(Ballistics.pearlAims(t.x - start.x, t.y - start.y, t.z - start.z, mv.x, mv.y, mv.z, 3));
        java.util.Collections.reverse(sols);
        double[] pick = null, ext = null;
        for (double[] a : sols) {
            // 弹道只推到飞行时间预算（limit）：之后才落到哪儿都晚了（人先落地 / 掉出世界），原来推满 200 tick
            if (a[2] >= limit || !arcLands(w, g, p, start, a[0], a[1], mv, bottom, limit)) continue;
            if (turnable != null && !turnable.test(a)) continue;
            double[] e = pitchWindow(w, g, p, start, a[0], a[1], mv, bottom, limit);
            if (ext == null || e[0] + e[1] > ext[0] + ext[1]) {
                pick = a;
                ext = e;
            }
        }
        return pick == null ? null : new double[][]{pick, ext};
    }

    /** 这次下落扔过、没救上的落点（Descend.pearlMisses：落到了却还在往致命处掉 / 撞在别处没传送）：同一格不再瞄 */
    private boolean missed(Land l) {
        for (var m : misses)
            if (Mth.floor(m.x()) == l.x && Mth.floor(m.z()) == l.z && Math.abs(m.y() - l.y) < 1.5) return true;
        return false;
    }

    /** 从 start 带着 mv 扔，有一条飞行 tick < limit、整条落得上去的弹道打 t（不算落点窗口，只判有没有） */
    private static boolean reachable(ServerLevel w, McBlockGrid g, ServerPlayer p, net.minecraft.world.phys.Vec3 t, net.minecraft.world.phys.Vec3 start, net.minecraft.world.phys.Vec3 mv, double bottom, int limit) {
        if (limit <= 0) return false;
        for (double[] a : Ballistics.pearlAims(t.x - start.x, t.y - start.y, t.z - start.z, mv.x, mv.y, mv.z, 3))
            if (a[2] < limit && arcLands(w, g, p, start, a[0], a[1], mv, bottom, limit)) return true;
        return false;
    }

    /** 视角 (yaw, pitch) 到 (toYaw, toPitch) 要转的角度（度；偏航按最短方向） */
    static double viewAngle(double yaw, double pitch, double toYaw, double toPitch) {
        double dy = Angles.wrapWithOffset(toYaw - yaw);
        return Math.hypot(dy, Math.max(-90, Math.min(90, toPitch)) - pitch);
    }

    /** Only an exhausted glide uses these 40 extra columns; never broaden the ordinary dense scan or request chunks. */
    private static Vec3 farGlideAlternative(DescendView d,McBlockGrid g,ServerPlayer p,double bottom){
        var world=p.level();Vec3 best=null;double score=Double.POSITIVE_INFINITY;
        for(int radius:new int[]{25,32,40,48,64})for(int octant=0;octant<8;octant++){
            double angle=octant*Math.PI/4;
            int x=p.getBlockX()+(int)Math.round(radius*Math.cos(angle));
            int z=p.getBlockZ()+(int)Math.round(radius*Math.sin(angle));
            if(world.getChunkSource().getChunkNow(x>>4,z>>4)==null)continue;
            int y=standY(world,g,x,z,p.getBlockY(),bottom);
            if(y==Integer.MIN_VALUE||y>=p.getY())continue;
            var site=candidate(new Land(x,y,z,0),p,d);
            if(!site.inventoryReach())continue;
            double cost=site.distance()+Ballistics.driftAway(site.away(),EQUIP_DRIFT);
            if(cost<score){score=cost;best=site.at();}
        }
        return best;
    }

    /**
     * 落点窗口在俯仰上的两端：从解出的角往低头（+）、抬头（−）各按 0.5° 走到弹道不再落得上去、传送后站不住为止（不二分：两段窗口之间可能隔着 0.5° 的缝），各封顶 8°，返回 {往 + 的余量, 往 − 的余量}。
     * 俯仰窗口比偏航窄得多（flake 专项逐 tick：俯仰 3–6°、偏航约 12°），瞄准按它当目标大小（AimModel 的 Fitts 跟踪误差与视觉修正）
     */
    private static double[] pitchWindow(ServerLevel w, McBlockGrid g, ServerPlayer p, net.minecraft.world.phys.Vec3 start, double yaw, double pitch, net.minecraft.world.phys.Vec3 mv, double bottom, int limit) {
        double[] out = new double[2];
        for (int i = 0; i < 2; i++) {
            double side = i == 0 ? 1 : -1, e = 0;
            while (e < 8 && arcLands(w, g, p, start, yaw, pitch + side * (e + 0.5), mv, bottom, limit)) e += 0.5;
            out[i] = e;
        }
        return out;
    }

    /** 落脚区域的重心：(x, y, z) 水平 INSET_R 格（圆）内与它同高、能站的格的格中心平均（含它自己） */
    private static Vec3 centroid(McBlockGrid g, int x, int y, int z) {
        double sx = 0, sz = 0;
        int n = 0;
        for (int dx = -INSET_R; dx <= INSET_R; dx++) for (int dz = -INSET_R; dz <= INSET_R; dz++) {
            if (dx * dx + dz * dz > INSET_R * INSET_R || !Moves.standable(g, x + dx, y, z + dz)) continue;
            sx += x + dx + 0.5;
            sz += z + dz + 0.5;
            n++;
        }
        return n == 0 ? new Vec3(x + 0.5, y, z + 0.5) : new Vec3(sx / n, y, sz / n);
    }

    private static final int INSET_R = 2;

    private static boolean hasPearl(ServerPlayer p) {
        for (int i = 0; i < 9; i++) if (ItemCaps.pearl(p.getInventory().getItem(i))) return true;
        return false;
    }

    private static boolean hasFlightRocket(ServerPlayer p) {
        for(int slot=0;slot<36;slot++)if(ItemCaps.flightFirework(p.getInventory().getItem(slot)))return true;
        return ItemCaps.flightFirework(p.getOffhandItem());
    }

    /**
     * 这一列看得见的可站面（脚会站的 y）：从高度图顶与"自己脚下 + 24"里较低的那个往下找第一个可站格，屏障（看不见，人不会把它当地面）跳过；
     * 区块没加载、底部以上没有为 MIN_VALUE。高度图顶在底部以下（虚空列）直接跳过，不逐格找
     */
    private static int standY(ServerLevel w, McBlockGrid g, int x, int z, int y0, double bottom) {
        var chunk=w.getChunkSource().getChunkNow(x>>4,z>>4);
        if(chunk==null)return Integer.MIN_VALUE;
        int hm=chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x&15,z&15)+1;
        if (hm == Integer.MIN_VALUE || hm - 1 < bottom) return Integer.MIN_VALUE;
        return standIn(w, g, x, z, Math.min(hm, y0 + 24), y0 - 79, bottom);
    }

    /** 这一列 [lo, top] 里最高的可站格（脚下不是屏障、不低于底部）；没有为 MIN_VALUE */
    private static int standIn(ServerLevel w, McBlockGrid g, int x, int z, int top, int lo, double bottom) {
        var chunk = w.getChunkSource().getChunkNow(x >> 4, z >> 4);
        if (chunk == null) return Integer.MIN_VALUE;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int y = top; y - 1 >= bottom && y >= lo; y--) {
            if (!Moves.standable(g, x, y, z)) continue;
            if (chunk.getBlockState(m.set(x, y - 1, z)).is(net.minecraft.world.level.block.Blocks.BARRIER)) continue;
            return y;
        }
        return Integer.MIN_VALUE;
    }

    /** 这一列高度图的顶（第一个空格的 y）；区块没加载为 MIN_VALUE */
    private static int top(ServerLevel w, int x, int z) {
        var chunk=w.getChunkSource().getChunkNow(x>>4,z>>4);
        return chunk==null?Integer.MIN_VALUE:chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x&15,z&15)+1;
    }

    /** 到达点碰撞箱半宽（玩家 0.3）加的余量 */
    private static final double ARRIVE_HALF = 0.3 + 0.15;

    /**
     * 珍珠传送到的点站得住：原版 EnderPearlEntity.onCollision 把人传到珍珠这一 tick 开始时的位置（getLastRenderPos，javap 1.21.11），不是撞到的点，
     * 速度保留（PositionFlag.DELTA）。按到达点 (ax, az) 的碰撞箱（半宽 ARRIVE_HALF）加上保留的水平速度落地后还会滑的一段（约 3 × v：落下那一两 tick
     * 的空中位移 + 地面摩擦 0.546 的滑行），盖到的每一格都是顶面高 topY 的可站格。
     * 原来按撞到的那一格判"四周 3 × 3 都可站"：远侧要求过严、近侧（扔的人那一边）不够——到达点在撞点往回一段（每 tick 珍珠位移约 1–1.5 格），
     * flake 专项 10-31：两次按视角判过能落上去的出手，人被传到平台 +x 边外 0.3 / 0.7 格掉下去；成功的到达点 x 分布 3.5–7.9（平台 3–8）
     */
    private static boolean arrives(McBlockGrid g, double ax, double az, int topY, double vx, double vz) {
        double ex = ax + 3 * vx, ez = az + 3 * vz;
        int x0 = Mth.floor(Math.min(ax, ex) - ARRIVE_HALF), x1 = Mth.floor(Math.max(ax, ex) + ARRIVE_HALF);
        int z0 = Mth.floor(Math.min(az, ez) - ARRIVE_HALF), z1 = Mth.floor(Math.max(az, ez) + ARRIVE_HALF);
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) if (!Moves.standable(g, x, topY, z)) return false;
        return true;
    }

    /**
     * 带着扔的人速度逐 tick 走珍珠弹道：第一次撞到的是某个可站面的顶（朝上的面、在底部以上），且传送到的点（这一 tick 开始时珍珠的位置）
     * 在这块顶面上方、站得住（arrives；人的水平速度按无输入每 tick × 0.91 衰减到传送那一 tick）
     */
    private static boolean arcLands(ServerLevel w, McBlockGrid g, ServerPlayer p, net.minecraft.world.phys.Vec3 start, double yaw, double pitch, net.minecraft.world.phys.Vec3 mv, double bottom, int maxTicks) {
        Vec3 dir = Ballistics.direction(yaw, pitch);
        net.minecraft.world.phys.Vec3 v = new net.minecraft.world.phys.Vec3(dir.x(), dir.y(), dir.z()).scale(Ballistics.PEARL_SPEED).add(mv);
        net.minecraft.world.phys.Vec3 pos = start;
        for (int i = 0; i < Math.min(200, maxTicks); i++) {
            v = new net.minecraft.world.phys.Vec3(v.x * Ballistics.PEARL_DRAG, Ballistics.nextPearlVy(v.y), v.z * Ballistics.PEARL_DRAG);
            net.minecraft.world.phys.Vec3 next = pos.add(v);
            if (crossesPortal(w, pos, next)) return false;
            BlockHitResult hit = MtWorld.raycast(w, new ClipContext(pos, next, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
            if (hit.getType() != HitResult.Type.MISS) {
                BlockPos b = hit.getBlockPos();
                int top = b.getY() + 1;
                double decay = io.github.noncontextual.playerecho.brain.core.Ballistics.airDecay(i + 1);
                return hit.getDirection() == net.minecraft.core.Direction.UP && b.getY() >= bottom && pos.y >= top - 1e-3
                        && arrives(g, pos.x, pos.z, top, mv.x * decay, mv.z * decay);
            }
            if (next.y < bottom) return false;
            pos = next;
        }
        return false;
    }

    /** 碰撞箱碰到的格（脚、头两层）里有传送门 */
    private static boolean inPortal(McBlockGrid g, ServerPlayer p) {
        var b = p.getBoundingBox();
        int y = Mth.floor(p.getY() + 0.01);
        for (int bx = Mth.floor(b.minX); bx <= Mth.floor(b.maxX); bx++) {
            for (int bz = Mth.floor(b.minZ); bz <= Mth.floor(b.maxZ); bz++) {
                if (Cell.has(g.cell(bx, y, bz) | g.cell(bx, y + 1, bz), Cell.PORTAL)) return true;
            }
        }
        return false;
    }

    /**
     * 脚下的落点：空中（不在滑翔）按落点推演（LandingProbe，一直推到落地或世界底部；虚空为 NaN），从脚到推出的着地点再打一条带液体的射线，
     * 先碰到水 / 岩浆面就落在液面上（推演只查碰撞箱，水没有碰撞）；站着 / 滑翔中照旧往下 64 格第一个有碰撞的面或水面
     */
    private static void ground(DescendView d, ServerPlayer p, io.github.noncontextual.playerecho.brain.core.VoidPredict.Fall land) {
        ServerLevel w = p.level();
        net.minecraft.world.phys.Vec3 from = p.position();
        if (land != null && land.isVoid()) {
            d.groundY = Double.NaN;
            d.groundWater = false;
            return;
        }
        net.minecraft.world.phys.Vec3 to = land != null ? new net.minecraft.world.phys.Vec3(land.at().x(), land.at().y() - 0.01, land.at().z()) : from.add(0, -DROP_SCAN, 0);
        if (land != null && !w.hasChunk(Mth.floor(to.x) >> 4, Mth.floor(to.z) >> 4)) {
            // 预测落点在没加载的区块：射线读到那里就同步加载，按预测的落点高度、当不是水
            d.groundY = land.at().y();
            d.groundWater = false;
            return;
        }
        BlockHitResult hit = MtWorld.raycast(w, new ClipContext(from.add(0, 0.01, 0), to, ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, p));
        if (land != null) {
            boolean fluid = hit.getType() != HitResult.Type.MISS && !w.getFluidState(hit.getBlockPos()).isEmpty() && hit.getLocation().y > land.at().y();
            d.groundY = fluid ? hit.getLocation().y : land.at().y();
            d.groundWater = fluid && w.getFluidState(hit.getBlockPos()).is(FluidTags.WATER);
        } else if (hit.getType() == HitResult.Type.MISS || hit.getLocation().y < VoidZones.bottom(w, from.x, from.z)) {
            d.groundY = Double.NaN;
            d.groundWater = false;
        } else {
            d.groundY = hit.getLocation().y;
            d.groundWater = w.getFluidState(hit.getBlockPos()).is(FluidTags.WATER);
        }
    }

    /** 脚边（脚、脚下一层，水平 2 格内）最近的水源方块，返回水面中心 */
    private static Vec3 waterSource(ServerPlayer p) {
        ServerLevel w = p.level();
        BlockPos at = p.blockPosition();
        Vec3 best = null;
        double bestD = Double.POSITIVE_INFINITY;
        for (BlockPos q : BlockPos.betweenClosed(at.offset(-2, -1, -2), at.offset(2, 0, 2))) {
            var f = w.getFluidState(q);
            if (!f.is(FluidTags.WATER) || !f.isSource()) continue;
            double d = q.getCenter().distanceToSqr(p.position());
            if (d < bestD) {
                bestD = d;
                best = new Vec3(q.getX() + 0.5, q.getY() + f.getHeight(w, q) - 0.05, q.getZ() + 0.5);
            }
        }
        return best;
    }

    /** 滑翔中沿速度方向 4 格内有方块 */
    private static boolean ahead(ServerPlayer p) {
        net.minecraft.world.phys.Vec3 v = p.getDeltaMovement();
        if (v.lengthSqr() < 1e-4) return false;
        net.minecraft.world.phys.Vec3 from = p.getEyePosition();
        BlockHitResult hit = MtWorld.raycast(p.level(), new ClipContext(from, from.add(v.normalize().scale(4)), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, p));
        return hit.getType() != HitResult.Type.MISS;
    }

    private static void items(DescendView d, ServerPlayer p) {
        var inv = p.getInventory();
        ItemStack chest = p.getItemBySlot(EquipmentSlot.CHEST);
        d.wearingElytra = ItemCaps.glider(chest);
        ItemStack elytra = d.wearingElytra ? chest : ItemStack.EMPTY;
        boolean hotbar = false;
        d.elytraSlot = -1;
        for (int i = 0; i < 36 && elytra.isEmpty(); i++) {
            ItemStack s = inv.getItem(i);
            if (!ItemCaps.glider(s)) continue;
            elytra = s;
            hotbar = i < 9;
            if (!hotbar) d.elytraSlot = i;
        }
        d.elytraUsable = !elytra.isEmpty() && LivingEntity.canGlideUsing(elytra, EquipmentSlot.CHEST);
        d.fireworks = 0;
        d.fireworkFlight = 1;
        for (int i = 0; i < 9; i++) {
            ItemStack s = inv.getItem(i);
            if (!ItemCaps.flightFirework(s)) continue;
            if (d.fireworks == 0) {
                d.fireworkSlot = i;
                var fw = s.get(net.minecraft.core.component.DataComponents.FIREWORKS);
                d.fireworkFlight = fw == null ? 1 : fw.flightDuration();
            }
            d.fireworks += s.getCount();
        }
        d.chestplateHotbar = d.chestplateSlot = -1;
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            var eq = s.get(net.minecraft.core.component.DataComponents.EQUIPPABLE);
            if (s.isEmpty() || ItemCaps.glider(s) || eq == null || eq.slot() != EquipmentSlot.CHEST) continue;
            if (i < 9) d.chestplateHotbar = i;
            else d.chestplateSlot = i;
            break;
        }
    }

    private record Node(int x, int z, int prev, int steps) {}

    /** 同高度 4 邻接洪泛找出口（DESCEND.md §4 共同步骤）；起点在门里时也从起点出发 */
    private static boolean edgeVisible(ServerLevel w, ServerPlayer p, int x, int y, int z) {
        net.minecraft.world.phys.Vec3 to = new net.minecraft.world.phys.Vec3(x + 0.5, y + 1.0, z + 0.5);
        BlockHitResult hit = MtWorld.raycast(w, new ClipContext(p.getEyePosition(), to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        return hit.getType() == HitResult.Type.MISS;
    }

    private static void exits(DescendView d, McBlockGrid g, ServerLevel w, ServerPlayer p, int x0, int y, int z0) {
        d.clearExit();
        List<Node> nodes = new ArrayList<>();
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        java.util.HashSet<Long> seen = new java.util.HashSet<>();
        nodes.add(new Node(x0, z0, -1, 0));
        queue.add(0);
        seen.add(Moves.pack(x0, y, z0));
        double best = Double.POSITIVE_INFINITY;
        int deep = 0, bottom = w.getMinY();
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!queue.isEmpty()) {
            int i = queue.poll();
            Node n = nodes.get(i);
            for (int[] dir : dirs) {
                int x = n.x + dir[0], z = n.z + dir[1];
                long key = Moves.pack(x, y, z);
                if (seen.contains(key)) continue;
                seen.add(key);
                if (Math.abs(x - x0) > FLOOD_RADIUS || Math.abs(z - z0) > FLOOD_RADIUS) continue;
                // 门：Descend 走路不会开门，路线上不要门（审计 #6）
                if (Cell.has(g.cell(x, y, z) | g.cell(x, y + 1, z), Cell.DOOR)) continue;
                if (Moves.standable(g, x, y, z)) {
                    if (nodes.size() < FLOOD_CELLS) {
                        nodes.add(new Node(x, z, i, n.steps + 1));
                        queue.add(nodes.size() - 1);
                    }
                    continue;
                }
                if (!Cell.feet(g.cell(x, y, z)) || !Cell.head(g.cell(x, y + 1, z))) continue;
                // 出口格：往下找落点
                int landY = Integer.MIN_VALUE;
                boolean water = false, solid = false;
                int scan = y - DROP_SCAN;
                if (deep < EXIT_DEEP && open(g, x, y, z)) {
                    deep++;
                    scan = bottom;
                }
                for (int j = y - 1; j >= scan; j--) {
                    int c = g.cell(x, j, z);
                    if (Cell.has(c, Cell.WATER)) {
                        landY = j;
                        water = true;
                        break;
                    }
                    if (Cell.hazard(c) || Cell.has(c, Cell.UNLOADED)) break;
                    if (Cell.has(c, Cell.LOW)) {
                        landY = j;
                        break;
                    }
                    if (Cell.feet(c)) continue;
                    landY = j + 1;
                    solid = Cell.floor(c);
                    break;
                }
                if (landY == Integer.MIN_VALUE || y - landY <= MAX_FALL) continue;
                // 只选看得见的边：眼睛到出口格的视线不被挡（拐角后面的悬崖走过去之前看不见，审计 #8）；落点在走到边上低头时才看
                if (!edgeVisible(w, p, x, y, z)) continue;
                double score = Math.hypot(x + 0.5 - d.goal.x(), z + 0.5 - d.goal.z()) + 0.3 * n.steps + EXIT_SPREAD * spread(p.getUUID(), x, z);
                if (score >= best) continue;
                best = score;
                d.hasExit = true;
                d.exit = new Vec3(x + 0.5, y, z + 0.5);
                d.exitLandY = landY;
                d.exitSolid = solid;
                d.exitWater = water;
                d.path.clear();
                for (int k = i; k > 0; k = nodes.get(k).prev) d.path.add(0, new Vec3(nodes.get(k).x + 0.5, y, nodes.get(k).z + 0.5));
            }
        }
    }

    /** [0, 1) 的偏好，只由兵和格子决定 */
    static double spread(java.util.UUID id, int x, int z) {
        long h = id.getMostSignificantBits() ^ id.getLeastSignificantBits() ^ (x * 0x9E3779B97F4A7C15L) ^ (z * 0xC2B2AE3D27D4EB4FL);
        h ^= h >>> 33; h *= 0xff51afd7ed558ccdL; h ^= h >>> 33;
        return (h >>> 11) * 0x1.0p-53;
    }

    /** 出口格下面 DROP_SCAN 格都是能穿过的空格（只有这样的列才值得往深处看） */
    private static boolean open(McBlockGrid g, int x, int y, int z) {
        for (int j = y - 1; j >= y - DROP_SCAN; j--) {
            int c = g.cell(x, j, z);
            if (!Cell.feet(c) || Cell.has(c, Cell.WATER) || Cell.has(c, Cell.LOW) || Cell.has(c, Cell.UNLOADED) || Cell.hazard(c)) return false;
        }
        return true;
    }

    private record Spot(int x, int y, int z, double toGoal) {}

    /** 站着扔珍珠的落点：比脚低 > 3 格的可站面，离目标近的优先，弹道整条不被挡、眼睛看得见（DESCEND.md §4.1） */
    private static void pearl(DescendView d, McBlockGrid g, ServerPlayer p, int x0, int y0, int z0) {
        d.hasPearl = false;
        d.pearlFar = false;
        d.pearlTicks = 0;
        if (!p.onGround() || d.inPortal) return;
        List<Spot> spots = new ArrayList<>();
        addSpot(spots, g, d, Mth.floor(d.goal.x()), y0, Mth.floor(d.goal.z()), x0, z0);
        for (int r = 2; r <= PEARL_MAX_RANGE; r += 2) {
            for (int a = 0; a < 16; a++) {
                double ang = a * Math.PI / 8;
                addSpot(spots, g, d, Mth.floor(x0 + 0.5 + r * Math.cos(ang)), y0, Mth.floor(z0 + 0.5 + r * Math.sin(ang)), x0, z0);
            }
        }
        spots.sort(Comparator.comparingDouble(Spot::toGoal));
        net.minecraft.world.phys.Vec3 start = p.getEyePosition().subtract(0, Ballistics.PEARL_EYE_DROP, 0);
        ServerLevel w = p.level();
        int tried = 0;
        for (Spot s : spots) {
            if (tried++ >= PEARL_CANDIDATES) break;
            // 落点格旁边有柱子 / 墙：瞄准点往空侧偏（AC-STUCK-4，录像 4 / 28 颗珍珠传送进柱子侧面）
            double[] off = io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.landingOffset(g, s.x, s.y, s.z);
            net.minecraft.world.phys.Vec3 t = new net.minecraft.world.phys.Vec3(s.x + 0.5 + off[0], s.y, s.z + 0.5 + off[1]);
            double dx = t.x - start.x, dz = t.z - start.z, dist = Math.hypot(dx, dz);
            double pitch = Ballistics.pearlPitch(dist, t.y - start.y, 0, 0);
            if (Double.isNaN(pitch)) continue;
            double yaw = Ballistics.yawTo(dx, dz);
            if (!visible(w, p, t) || !arcClear(w, p, start, yaw, pitch, t)) continue;
            d.hasPearl = true;
            d.pearlAt = new Vec3(t.x, t.y, t.z);
            d.pearlYaw = yaw;
            d.pearlPitch = pitch;
            return;
        }
        if (d.goal.y() < y0 - FAR_BELOW) far(d, g, p, y0);
    }

    /**
     * 远投（作者 11-15「距离远的时候射线直接看末影珍珠能扔到哪里不就好了」）：目标在脚下 FAR_BELOW 格以外、近处没有站扔的落点时，
     * 朝目标方向试几组角度，按原版珍珠弹道（PEARL_SPEED / GRAVITY / DRAG）在寻路的方块网格里逐格推演，落在比脚低、能站或是水面的顶上就是候选，
     * 挑离目标最近的。站在原地扔，不走到边上跳——一群兵挤在同一段边上走不出去（录像回放：推进契约判卡死上百次）。
     * 飞行上限 FAR_TICKS（推进契约 80 tick 内要落地）。每兵至多每 FAR_EVERY tick 推演一次：7 × 7 条弧 × ≤ 70 tick × 每 tick 2–4 格查询
     */
    private static void far(DescendView d, McBlockGrid g, ServerPlayer p, int y0) {
        long now = p.level().getServer().getTickCount();
        Object[] memo = FAR_MEMO.get(p.getUUID());
        if (memo != null && now - (long) memo[0] < FAR_EVERY && now >= (long) memo[0]) {
            double[] r = (double[]) memo[1];
            if (r != null) setFar(d, r);
            return;
        }
        net.minecraft.world.phys.Vec3 start = p.getEyePosition().subtract(0, Ballistics.PEARL_EYE_DROP, 0);
        double yaw0 = Ballistics.yawTo(d.goal.x() - start.x, d.goal.z() - start.z);
        int bottom = p.level().getMinY();
        double[] best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        for (double dyaw : new double[]{0, -12, 12, -25, 25, -40, 40})
            for (double pitch : new double[]{70, 55, 40, 25, 10, -5, -20}) {
                double[] l = farArc(g, start, yaw0 + dyaw, pitch, bottom);
                if (l == null || l[1] >= y0 - MAX_FALL) continue;
                double score = Math.hypot(l[0] - d.goal.x(), l[2] - d.goal.z()) + 0.3 * Math.max(0, l[1] - d.goal.y());
                if (score < bestScore) {
                    bestScore = score;
                    best = new double[]{l[0], l[1], l[2], yaw0 + dyaw, pitch, l[3]};
                }
            }
        FAR_MEMO.put(p.getUUID(), new Object[]{now, best});
        if (best != null) setFar(d, best);
    }

    private static void setFar(DescendView d, double[] r) {
        d.hasPearl = true;
        d.pearlFar = true;
        d.pearlAt = new Vec3(r[0], r[1], r[2]);
        d.pearlYaw = r[3];
        d.pearlPitch = r[4];
        d.pearlTicks = (int) r[5];
    }

    /** 一条弧：落在哪个顶面上（x, 顶面 y, z, 飞了几 tick）；撞墙侧面、掉出世界、碰到没加载的格、落在危险格上都算没有 */
    private static double[] farArc(McBlockGrid g, net.minecraft.world.phys.Vec3 start, double yaw, double pitch, int bottom) {
        Vec3 dir = Ballistics.direction(yaw, pitch);
        double x = start.x, y = start.y, z = start.z, vx = dir.x() * Ballistics.PEARL_SPEED, vy = dir.y() * Ballistics.PEARL_SPEED, vz = dir.z() * Ballistics.PEARL_SPEED;
        for (int t = 1; t <= FAR_TICKS; t++) {
            vx *= Ballistics.PEARL_DRAG; vy = Ballistics.nextPearlVy(vy); vz *= Ballistics.PEARL_DRAG;
            int n = Math.max(1, (int) Math.ceil(Math.sqrt(vx * vx + vy * vy + vz * vz) / 0.5));
            for (int k = 1; k <= n; k++) {
                double px = x + vx * k / n, py = y + vy * k / n, pz = z + vz * k / n;
                if (py < bottom) return null;
                int bx = Mth.floor(px), by = Mth.floor(py), bz = Mth.floor(pz);
                int c = g.cell(bx, by, bz);
                if (Cell.has(c, Cell.UNLOADED)) return null;
                if (Cell.has(c, Cell.WATER)) return new double[]{px, by, pz, t};
                if (Cell.feet(c)) continue;
                // 碰到方块：上一个采样点在这一格顶面之上才是落在顶上，否则是撞在侧面
                double prevY = y + vy * (k - 1) / n;
                if (prevY < by + 1 - 1e-3 || Cell.hazard(c) || Cell.hazard(g.cell(bx, by + 1, bz)) || !Moves.standable(g, bx, by + 1, bz)) return null;
                return new double[]{px, by + 1, pz, t};
            }
            x += vx; y += vy; z += vz;
        }
        return null;
    }

    static final double FAR_BELOW = 24;
    static final int FAR_TICKS = 70, FAR_EVERY = 40;
    public static void clear() { FAR_MEMO.clear(); }

    private static final java.util.Map<java.util.UUID, Object[]> FAR_MEMO = new java.util.concurrent.ConcurrentHashMap<>();

    private static void addSpot(List<Spot> out, McBlockGrid g, DescendView d, int x, int y0, int z, int x0, int z0) {
        if (Math.hypot(x - x0, z - z0) > PEARL_MAX_RANGE) return;
        for (int y = y0 - 1; y >= y0 - DROP_SCAN; y--) {
            int c = g.cell(x, y, z);
            if (Cell.has(c, Cell.UNLOADED)) return;
            if (Moves.standable(g, x, y, z)) {
                if (y0 - y > MAX_FALL && !Cell.has(c, Cell.WATER)) out.add(new Spot(x, y, z, Math.hypot(x + 0.5 - d.goal.x(), z + 0.5 - d.goal.z())));
                return;
            }
            if (!Cell.feet(c)) return;
        }
    }

    /** 眼睛到落点上方 0.2 格的视线没被方块挡（打到的就是落点那一格也算看得见） */
    private static boolean visible(ServerLevel w, ServerPlayer p, net.minecraft.world.phys.Vec3 t) {
        net.minecraft.world.phys.Vec3 to = t.add(0, 0.2, 0);
        if (!w.hasChunk(Mth.floor(to.x) >> 4, Mth.floor(to.z) >> 4)) return false;
        BlockHitResult hit = MtWorld.raycast(w, new ClipContext(p.getEyePosition(), to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        return hit.getType() == HitResult.Type.MISS || hit.getLocation().distanceToSqr(t) < 1.0;
    }

    private static boolean crossesPortal(ServerLevel w, net.minecraft.world.phys.Vec3 a, net.minecraft.world.phys.Vec3 b) {
        int n = Math.max(1, (int) Math.ceil(a.distanceTo(b) / 0.25));
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int i = 0; i <= n; i++) {
            net.minecraft.world.phys.Vec3 q = a.lerp(b, i / (double) n);
            if (!w.hasChunk(Mth.floor(q.x) >> 4, Mth.floor(q.z) >> 4)) continue;
            var st = w.getBlockState(m.set(q.x, q.y, q.z));
            if (McBlockGrid.portal(st.getBlock())) return true;
        }
        return false;
    }

    /** 按原版递推逐 tick 做方块射线：第一次撞到的点离落点 ≤ 1 格才算通 */
    private static boolean arcClear(ServerLevel w, ServerPlayer p, net.minecraft.world.phys.Vec3 start, double yaw, double pitch, net.minecraft.world.phys.Vec3 t) {
        Vec3 dir = Ballistics.direction(yaw, pitch);
        net.minecraft.world.phys.Vec3 v = new net.minecraft.world.phys.Vec3(dir.x(), dir.y(), dir.z()).scale(Ballistics.PEARL_SPEED);
        net.minecraft.world.phys.Vec3 pos = start;
        for (int i = 0; i < 200; i++) {
            v = new net.minecraft.world.phys.Vec3(v.x * Ballistics.PEARL_DRAG, Ballistics.nextPearlVy(v.y), v.z * Ballistics.PEARL_DRAG);
            net.minecraft.world.phys.Vec3 next = pos.add(v);
            // 传送门没有碰撞形状，射线穿过去；珍珠穿过门内会被送去下界（再把人传过去，审计 #2）：按 0.25 格逐点查
            if (crossesPortal(w, pos, next)) return false;
            BlockHitResult hit = MtWorld.raycast(w, new ClipContext(pos, next, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
            if (hit.getType() != HitResult.Type.MISS) return hit.getLocation().distanceToSqr(t) <= 1.0;
            if (next.y < t.y - 2) return false;
            pos = next;
        }
        return false;
    }
}
