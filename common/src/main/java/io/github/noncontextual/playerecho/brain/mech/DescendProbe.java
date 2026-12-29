package io.github.noncontextual.playerecho.brain.mech;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.mt.MtWorld;
import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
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
    static final int RECOMPUTE = 10, FLOOD_CELLS = 256, FLOOD_RADIUS = 12, DROP_SCAN = 64, MAX_FALL = 3;
    /**
     * 出口往下 DROP_SCAN 格还是空的：最近的 EXIT_DEEP 个出口格再往下看到世界底（作者 11-15 录像：兵站在离树冠 71 格、离地 150 格的台面上，64 格内看不到落点，
     * 判成没有下高处的做法，只能在边上蹲着；真人会走到边上跳下去、半空扔珍珠）。每次探测至多多读 EXIT_DEEP × 世界高度格
     */
    static final int EXIT_DEEP = 6;
    /**
     * 各挑各的边（作者 11-15 录像回放：50 名兵都挑离首领最近的同一格出口，挤在那一格前面互相挡着，推进契约判卡死 77 次）：
     * 每格出口的分数加 0–EXIT_SPREAD 格的偏好，按兵与格子定（同一名兵每次挑得一样，不同的兵散开在边上），真人一群人往下跳也是各找各的位置
     */
    static final double EXIT_SPREAD = 4;
    static final double PEARL_MAX_RANGE = 32;
    /** 已摔多少格才算失足下落（AC-FALL-7） */
    static final double FALL_MIN = 1.3;
    static final int PEARL_CANDIDATES = 12;

    private long computedAt = Long.MIN_VALUE;
    private long voidAt = Long.MIN_VALUE, wallsAt;
    /** 找最近可站地面与解虚空珍珠的间隔（tick）、搜索半径（格）、试几个落点 */
    static final int VOID_RECOMPUTE = 1, VOID_RADIUS = 24, VOID_PEARL_TRIES = 16;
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
    static final double VOID_AIM_AHEAD = 1 / 0.6;
    /** 地形列缓存的有效期（tick）与"没扫过"标记 */
    static final int VOID_COLUMN_TTL = 5, COL_UNKNOWN = Integer.MIN_VALUE + 1;
    /** GameTest 计时：非 null 时每次 voidTargets 的地形列扫描耗时（ns）记进来 */
    public static volatile java.util.List<Long> VOID_TIMING;
    ServerLevel colWorld;
    double colBottom;
    long colTick;
    int colRef, colX0, colZ0;
    int[] colStand, colLow, colHm;
    private long cellAt = Long.MIN_VALUE;
    /**
     * 记得的落脚点（design/end_campaign.md §2.3）：站过的格每换一格或每 20 tick 记一次；身边 8 格有虚空列时每 SEEN_EVERY tick 扫一次
     * 半径 SEEN_RADIUS 内看得见的可站面（步长 SEEN_STEP 抽列）。24 格扫描没有落点时，按离自己远近核最近 MEMORY_TRIES 个
     */
    public final Footholds footholds = new Footholds();
    private static final int MEMORY_TRIES = 8, INNER_R = 3, SEEN_EVERY = 100, SEEN_RADIUS = 48, SEEN_STEP = 3, GLIDE_CHECK = 5;
    /** 背离落脚点的水平速度在反应 + 穿上 + 展开鞘翅这段（约 8 tick）里还会多走的路，算进够不够得着 */
    static final int EQUIP_DRIFT = 8;
    /** 鞘翅回程：多久没有烟花在推、且在往下掉才算"不是在飞而是在掉"（tick） */
    private static final int GLIDE_UNBOOSTED = 20;
    private long lastTick, seenAt = Long.MIN_VALUE / 2, glideAt = Long.MIN_VALUE / 2, boostAt = Long.MIN_VALUE / 2, footAt = Long.MIN_VALUE / 2;
    private int footX = Integer.MIN_VALUE, footY, footZ;
    private final BowlProbe bowl = new BowlProbe();
    /** 空中身体的落点推演（与 MaceProbe 共用，宿主把同一份交给它） */
    public final LandingProbe landing = new LandingProbe();
    /** 本兵转头要几 tick（AimModel.turnTicks，参数 = 角度°）；宿主每 tick 给，没有时按不用转算 */
    public java.util.function.IntUnaryOperator turn;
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
        d.fallDamage = d.fallDistance = 0;
        d.softNear = null;
        d.soft = null;
        d.explosionLift = p.currentImpulseImpactPos != null;
        d.blastY = d.explosionLift && p.isIgnoringFallDamageFromCurrentImpulse() ? p.currentImpulseImpactPos.y : Double.NaN;
        d.cushions.clear();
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
            d.walls = null;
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
        if (!d.falling && !p.isFallFlying()) d.walls = null;
        else if (d.walls == null || tick < wallsAt || tick - wallsAt >= PICK_RECOMPUTE) {
            wallsAt = tick;
            d.walls = walls(p);
        }
        d.waterSource = waterSource(p);
        items(d, p);
        d.rocketBoost = p.isFallFlying() && MaceProbe.fireworkBoost(p) > 0;
        if (d.rocketBoost) boostAt = tick;
        // 落地伤害在解珍珠之前算：要不要自救、珍珠的时间预算都按它
        if (d.falling || p.isFallFlying()) fall(d, p);
        // 会摔伤、快捷栏有珍珠：Descend 还没接手就要解出珍珠，选做法时才知道珍珠用不用得上。
        // 没珍珠的不扫（24 格的列扫描只给珍珠和虚空用）。Descend 不读解的时候（已选定水桶 / 风弹 / 方块、关了失足自救的锤兵滑翔俯冲）也不扫
        boolean costly = d.falling && d.fallDamage > 0 && hasPearl(p);
        long ts = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        if (d.voidFall || voidLanding.solve && (active && airborne || costly)) {
            // 还没接手的失足（只为选做法：珍珠用不用得上）每 PICK_RECOMPUTE tick 解一次，接手 / 虚空每 tick（瞄准跟着解走）
            int every = active || d.voidFall ? VOID_RECOMPUTE : PICK_RECOMPUTE;
            if (voidAt == Long.MIN_VALUE || tick < voidAt || tick - voidAt >= every || d.safeAt == null) {
                voidAt = tick;
                if (io.github.noncontextual.playerecho.brain.core.Prof.profile) io.github.noncontextual.playerecho.brain.core.Prof.count(active ? "dp:solve:active" : "dp:solve:pick", 1);
                voidLanding.voidTargets(d, g, p, true, costly && !d.voidFall);
            }
        } else if (glideCheck) {
            if (tick - glideAt >= GLIDE_CHECK) {
                glideAt = tick;
                if (Double.isNaN(d.groundY)) {
                    voidLanding.voidTargets(d, g, p, false, false);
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
            FallExits.exits(d, g, w, p, x, y, z);
            // replay_fix_1121 A3
            d.takeoffClear = w.noCollision(p, p.getBoundingBox().expandTowards(0, TAKEOFF_HEADROOM, 0));
            PearlLanding.pearl(d, g, p, x, y, z);
        }
    }

    /**
     * 失足下落（AC-FALL-7）：预测落地伤害（已摔距离 + 离地高度，FallModel 同寻路器的跳下规则；落点接得住人的照减），
     * 和按剩余下落 tick 空中横移够得着、摔得最轻的一处（空中加速度 0.02 × 0.98、阻力 0.91，余量取八五成）
     */
    private static void fall(DescendView d, ServerPlayer p) {
        if (Double.isNaN(d.groundY)) return;
        double h = p.getY() - d.groundY;
        var res = p.getEffect(net.minecraft.world.effect.MobEffects.RESISTANCE);
        FallModel fm = new FallModel(p.getAttributeValue(Attributes.SAFE_FALL_DISTANCE), p.getAttributeValue(Attributes.FALL_DAMAGE_MULTIPLIER),
                d.protection, res == null ? 0 : res.getAmplifier() + 1);
        d.fallModel = fm;
        d.fallDistance = io.github.noncontextual.playerecho.brain.core.FallRescue.distance(d, p.fallDistance, h);
        ServerLevel w = p.level();
        BlockPos feet = BlockPos.containing(d.predictedLanding == null ? p.getX() : d.predictedLanding.x(), d.groundY + 0.01,
                d.predictedLanding == null ? p.getZ() : d.predictedLanding.z());
        var under = d.groundWater || !w.hasChunk(feet.getX() >> 4, feet.getZ() >> 4) ? null : soft(w, feet);
        d.fallDamage = d.groundWater ? 0 : under == null ? fm.damage(d.fallDistance) : fm.damage(d.fallDistance, under.landing());
        if (d.fallDamage <= 0) return;
        cushions(d, p);
        // 滑翔的落点由航线定，不横移
        if (p.isFallFlying()) return;
        int k = Ballistics.ticksToLand(h, p.getDeltaMovement().y);
        if (k == Integer.MAX_VALUE || k <= 0) return;
        double drift = io.github.noncontextual.playerecho.brain.core.Ballistics.airDrift(k);
        double reach = io.github.noncontextual.playerecho.brain.core.Ballistics.airReach(k);
        double lx = p.getX() + p.getDeltaMovement().x * drift, lz = p.getZ() + p.getDeltaMovement().z * drift;
        int r = (int) Math.min(8, Math.ceil(reach));
        int gy = Mth.floor(d.groundY);
        double best = Double.POSITIVE_INFINITY;
        for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) {
            int bx = Mth.floor(lx) + dx, bz = Mth.floor(lz) + dz;
            // 预测落点可能落在没加载的区块：不读（读了就当场同步加载，一兵复现 387 ms），当没有
            if (!w.hasChunk(bx >> 4, bz >> 4)) continue;
            // 身体碰到那一格就算：瞄格里离预测落点最近、离格边 0.35 的点
            double cx = Math.max(bx + 0.35, Math.min(bx + 0.65, lx)), cz = Math.max(bz + 0.35, Math.min(bz + 0.65, lz)), dist = Math.hypot(cx - lx, cz - lz);
            if (dist > reach) continue;
            for (int y = gy + 1; y >= gy - 2; y--) {
                BlockPos q = new BlockPos(bx, y, bz);
                var state = w.getBlockState(q);
                var c = state.getFluidState().is(FluidTags.WATER) ? FallModel.Cushion.WATER : McBlockGrid.cushion(state.getBlock());
                if (c == null) continue;
                // 上面那一格要空着
                if (!w.getBlockState(q.above()).getCollisionShape(w, q.above()).isEmpty()) break;
                double hurt = fm.damage(d.fallDistance, c.landing());
                if (hurt >= d.fallDamage) break;
                // 池沿：身体要进到格里的（水、蛛网、细雪），同层四邻有实心碰撞时，原版先算竖直碰撞、落地前一 tick 碰撞箱（半宽 0.3）
                // 压着沿就被沿顶托住。排序按实心邻格加罚、优先中间；瞄准点从实心一侧往里推
                boolean inside = c.sticks() || c.back();
                boolean west = inside && solid(w, q.west()), east = inside && solid(w, q.east()), north = inside && solid(w, q.north()), south = inside && solid(w, q.south());
                int edges = (west ? 1 : 0) + (east ? 1 : 0) + (north ? 1 : 0) + (south ? 1 : 0);
                double score = hurt * HURT_FIRST + dist + EDGE_PENALTY * edges;
                if (score >= best) break;
                best = score;
                d.soft = c;
                d.softNear = new Vec3(bx + 0.5 + EDGE_PUSH * ((west ? 1 : 0) - (east ? 1 : 0)), y + 1,
                        bz + 0.5 + EDGE_PUSH * ((north ? 1 : 0) - (south ? 1 : 0)));
                break;
            }
        }
    }

    /** 选落水格（FALL-5 11-05）：每个实心同层邻格的排序罚分（格）与瞄准点往池里推的距离 */
    static final double EDGE_PENALTY = 0.6, EDGE_PUSH = 0.3;
    /** 先比摔多少，再比远近 */
    private static final double HURT_FIRST = 100;

    static boolean solid(ServerLevel w, BlockPos at) {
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
    void seen(ServerLevel w, ServerPlayer p, int x0, int y0, int z0, double bottom, String dim, long tick) {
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
            if (PearlLanding.visible(w, p, new net.minecraft.world.phys.Vec3(c[0] + 0.5, c[1], c[2] + 0.5))) footholds.record(dim, c[0], c[1], c[2], tick, false);
        }
    }

    /**
     * 记得的落脚点当落点（24 格扫描没找到时）：最近的 MEMORY_TRIES 个（区块加载着的）逐个核这一格还能站（不能站就忘掉），往里挑内侧格（inner），
     * 分数同扫描（水平距离 + 0.6 × 高出格数 + 1.5 × (3 − 离边格数)）；身上有能用的鞘翅时，按此刻高度、背离速度（EQUIP_DRIFT）、烟花数飞不回去的加 1000，
     * 排在够得着的后面（珍珠照样按分数试）。返回有没有加进去
     */
    boolean memoryLands(DescendView d, McBlockGrid g, ServerPlayer p, ServerLevel w, double bottom, List<Land> out) {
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

    static Vec3 vec(net.minecraft.world.phys.Vec3 v) {
        return new Vec3(v.x, v.y, v.z);
    }

    record Land(int x, int y, int z, double score) {}

    /** Optional read-only native diagnostic. Reach excludes residual attached boost, which is reported separately. */
    public record VoidLandCandidate(Vec3 at, double existingScore, double distance, double climb, double away, boolean inventoryReach) {}
    public record VoidLandScan(java.util.UUID player, long tick, Vec3 pos, Vec3 velocity, double bottom,
                              int fireworks, boolean attachedBoost, boolean memory, int count, int lowerCount, int reachableCount,
                              VoidLandCandidate geometricBest, VoidLandCandidate lowerBest, VoidLandCandidate reachableBest) {}

    /** 虚空里的落点：珍珠够得着的、滑翔够得着的 */
    public final VoidLanding voidLanding = new VoidLanding(this);

    /** 这次下落扔过、没救上的落点（Descend.pearlMisses：落到了却还在往致命处掉 / 撞在别处没传送）：同一格不再瞄 */
    boolean missed(Land l) {
        for (var m : misses)
            if (Mth.floor(m.x()) == l.x && Mth.floor(m.z()) == l.z && Math.abs(m.y() - l.y) < 1.5) return true;
        return false;
    }

    /** 从 start 带着 mv 扔，有一条飞行 tick < limit、整条落得上去的弹道打 t（不算落点窗口，只判有没有） */
    static boolean reachable(ServerLevel w, McBlockGrid g, ServerPlayer p, net.minecraft.world.phys.Vec3 t, net.minecraft.world.phys.Vec3 start, net.minecraft.world.phys.Vec3 mv, double bottom, int limit) {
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
    static Vec3 farGlideAlternative(DescendView d,McBlockGrid g,ServerPlayer p,double bottom){
        var world=p.level();Vec3 best=null;double score=Double.POSITIVE_INFINITY;
        for(int radius:new int[]{25,32,40,48,64})for(int octant=0;octant<8;octant++){
            double angle=octant*Math.PI/4;
            int x=p.getBlockX()+(int)Math.round(radius*Math.cos(angle));
            int z=p.getBlockZ()+(int)Math.round(radius*Math.sin(angle));
            if(world.getChunkSource().getChunkNow(x>>4,z>>4)==null)continue;
            int y=standY(world,g,x,z,p.getBlockY(),bottom);
            if(y==Integer.MIN_VALUE||y>=p.getY())continue;
            var site=VoidLanding.candidate(new Land(x,y,z,0),p,d);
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
    static double[] pitchWindow(ServerLevel w, McBlockGrid g, ServerPlayer p, net.minecraft.world.phys.Vec3 start, double yaw, double pitch, net.minecraft.world.phys.Vec3 mv, double bottom, int limit) {
        double[] out = new double[2];
        for (int i = 0; i < 2; i++) {
            double side = i == 0 ? 1 : -1, e = 0;
            while (e < 8 && arcLands(w, g, p, start, yaw, pitch + side * (e + 0.5), mv, bottom, limit)) e += 0.5;
            out[i] = e;
        }
        return out;
    }

    /** 落脚区域的重心：(x, y, z) 水平 INSET_R 格（圆）内与它同高、能站的格的格中心平均（含它自己） */
    static Vec3 centroid(McBlockGrid g, int x, int y, int z) {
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

    static boolean hasPearl(ServerPlayer p) {
        for (int i = 0; i < 9; i++) if (ItemCaps.pearl(p.getInventory().getItem(i))) return true;
        return false;
    }

    static boolean hasFlightRocket(ServerPlayer p) {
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
    static int standIn(ServerLevel w, McBlockGrid g, int x, int z, int top, int lo, double bottom) {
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
    static boolean arcLands(ServerLevel w, McBlockGrid g, ServerPlayer p, net.minecraft.world.phys.Vec3 start, double yaw, double pitch, net.minecraft.world.phys.Vec3 mv, double bottom, int maxTicks) {
        Vec3 dir = Ballistics.direction(yaw, pitch);
        net.minecraft.world.phys.Vec3 v = new net.minecraft.world.phys.Vec3(dir.x(), dir.y(), dir.z()).scale(Ballistics.PEARL_SPEED).add(mv);
        net.minecraft.world.phys.Vec3 pos = start;
        for (int i = 0; i < Math.min(200, maxTicks); i++) {
            v = new net.minecraft.world.phys.Vec3(v.x * Ballistics.PEARL_DRAG, Ballistics.nextPearlVy(v.y), v.z * Ballistics.PEARL_DRAG);
            net.minecraft.world.phys.Vec3 next = pos.add(v);
            if (PearlLanding.crossesPortal(w, pos, next)) return false;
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
    public static boolean inPortal(McBlockGrid g, ServerPlayer p) {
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

    private static double[] walls(ServerPlayer p) {
        double[] out = new double[DescendView.WALLS];
        net.minecraft.world.phys.Vec3 from = p.position().add(0, io.github.noncontextual.playerecho.brain.core.DiveForecast.GLIDE_HEIGHT / 2, 0);
        for (int i = 0; i < out.length; i++) {
            Vec3 way = Ballistics.direction(i * 360.0 / out.length, 0).scale(DescendView.WALL_SIGHT);
            BlockHitResult hit = MtWorld.raycast(p.level(), new ClipContext(from, from.add(way.x(), 0, way.z()), ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE, p));
            out[i] = hit.getType() == HitResult.Type.MISS ? Double.POSITIVE_INFINITY : Math.max(0.01, hit.getLocation().distanceTo(from) - p.getBbWidth() / 2);
        }
        return out;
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

    private static void cushions(DescendView d, ServerPlayer p) {
        BlockPos at = null;
        for (int i = 0; i < 9; i++) {
            ItemStack s = p.getInventory().getItem(i);
            FallModel.Cushion c = null;
            if (s.getItem() instanceof net.minecraft.world.item.WindChargeItem) c = FallModel.Cushion.BLAST;
            else if (s.getItem() instanceof net.minecraft.world.item.BucketItem b) c = b.getContent().is(FluidTags.WATER) && d.waterAllowed ? FallModel.Cushion.WATER : null;
            // 床占两格、睡觉键同一个右键：不拿来垫
            else if (s.getItem() instanceof net.minecraft.world.item.BlockItem b && !(b.getBlock() instanceof net.minecraft.world.level.block.BedBlock)) {
                c = McBlockGrid.cushion(b.getBlock());
                if (c != null) {
                    if (at == null) at = BlockPos.containing(d.predictedLanding == null ? p.getX() : d.predictedLanding.x(), d.groundY + 0.01,
                            d.predictedLanding == null ? p.getZ() : d.predictedLanding.z());
                    if (!p.level().hasChunk(at.getX() >> 4, at.getZ() >> 4) || !b.getBlock().defaultBlockState().canSurvive(p.level(), at)) c = null;
                }
            }
            if (c != null) d.cushions.put(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(s.getItem()).toString(), c);
        }
    }

    /** 站在 (x, y, z) 这一格时脚下接不接得住人；普通地面为 null */
    private static FallModel.Cushion soft(ServerLevel w, BlockPos feet) {
        if (w.getFluidState(feet).is(FluidTags.WATER)) return FallModel.Cushion.WATER;
        var in = McBlockGrid.cushion(w.getBlockState(feet).getBlock());
        if (in != null && in.sticks()) return in;
        var on = McBlockGrid.cushion(w.getBlockState(feet.below()).getBlock());
        return on != null && !on.sticks() ? on : null;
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

    /** [0, 1) 的偏好，只由兵和格子决定 */
    static double spread(java.util.UUID id, int x, int z) {
        long h = id.getMostSignificantBits() ^ id.getLeastSignificantBits() ^ (x * 0x9E3779B97F4A7C15L) ^ (z * 0xC2B2AE3D27D4EB4FL);
        h ^= h >>> 33; h *= 0xff51afd7ed558ccdL; h ^= h >>> 33;
        return (h >>> 11) * 0x1.0p-53;
    }

    /** 出口格下面 DROP_SCAN 格都是能穿过的空格（只有这样的列才值得往深处看） */
    static boolean open(McBlockGrid g, int x, int y, int z) {
        for (int j = y - 1; j >= y - DROP_SCAN; j--) {
            int c = g.cell(x, j, z);
            if (!Cell.feet(c) || Cell.has(c, Cell.WATER) || Cell.has(c, Cell.LOW) || Cell.has(c, Cell.UNLOADED) || Cell.hazard(c)) return false;
        }
        return true;
    }

}
