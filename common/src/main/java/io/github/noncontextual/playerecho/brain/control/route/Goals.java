package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.DiveCut;
import io.github.noncontextual.playerecho.brain.core.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * M8 目标分配（movement_fit_o11 §2.7）：「每个兵该去哪」的唯一出口。每兵一块板（BotUnit.goals），每个决定终点的地方先把终点登记成 {@link Goal}，
 * 寻路器（Navigator.moveTo）只从 {@link #goalOf} 读终点；别处要知道「这名兵在往哪去」也读它。
 *
 * <p>本轮只收口、不改行为：各终点的计算还留在原处（下表），它们只把结果交到这里。生产者（BotUnit 的宿主零件里登记）：
 * <ul>
 *   <li>FOLLOW / REGROUP / STAND_CELL / CEREMONY / STATION / PATROL / HOLD_CELL / LEASH_RETURN / HUNT / GATE_STEP / BED：命令层 CommandLayer.update 的 order.dest
 *       （跟随阵位、LeaderStands 站格、仪式阵型、驻扎 / 巡逻 / 守格锚点 LeaderArmy.view、牵引区回区心、成对出门迈出点 LeaderArmy.stepOut、首领睡觉 LeaderBeds），
 *       经 CommandSkill.walk → NavService.travel → BotUnit.travel</li>
 *   <li>RELAY：RelayFollow.dest 换掉的跟随终点</li>
 *   <li>PORTAL：PortalFollow.target；RING_ENTRY / RING_BUILD / DECK：EndRing.entry / EndRing.job / LeaderDeck.job；END_STANCE：EndRing.stance 收进站立面</li>
 *   <li>CALLOUT：应呼救跑去的点；ATTACK：接近点 approachPoint / 包抄切点 / 估计位置 / DragonStance.spot（§2.8 攻击起点由需要层给，现由打法给）；DRAGON_WAIT</li>
 *   <li>ERRAND：补给 / 捡东西回程（NavService.walk、SoldierHost 旧命令段）</li>
 * </ul>
 * 分配出去的站格（LeaderStands）写入 M7 预约表的 STAND（{@link #holdStand}）。
 */
public final class Goals {
    /**
     * Boss 军小兵的跟随视距圈（作者 11-20，movement_fit_o11 §9 第 8 条）：开着时取消 Boss 锁定对小兵的视距圈豁免（BotUnit.scopeExempt），
     * 小兵追敌上限为以 Boss 为中心的跟随视距圈，Boss 本人不限。
     */
    public static boolean BOSS_SCOPE = true;

    public enum Source {
        FOLLOW, REGROUP, STAND_CELL, CEREMONY, STATION, PATROL, HOLD_CELL, LEASH_RETURN, HUNT, GATE_STEP, BED, RELAY,
        PORTAL, RING_ENTRY, RING_BUILD, DECK, END_STANCE, CALLOUT, ATTACK, DRAGON_WAIT, ERRAND,
        // replay_fix_1121 A4
        TAKEOFF
    }

    /**
     * 一个终点：radius &gt; 0 = 区域（到了半径内就算到），0 = 精确格；yaw = 到了以后朝哪（NaN = 不管）；replaceable = 别的分配者（包围方位、
     * 需要层的攻击起点）可以换掉它（独占的站格、迈出点、要搭的格不可换）；exact = 寻路按精确目标走（格子下面可以空着，放块后站上去）
     */
    public record Goal(Source source, String world, Vec3 at, double radius, float yaw, boolean replaceable, boolean exact) {
        public Goal {
            Objects.requireNonNull(source);
            Objects.requireNonNull(at);
            radius = Math.max(0, radius);
        }

        public boolean area() {
            return radius > 0;
        }

        public boolean facing() {
            return !Float.isNaN(yaw);
        }

        /** 水平距离在 radius 内（精确格：同一列格） */
        public boolean reached(Vec3 self) {
            if (!area()) return Math.floor(self.x()) == Math.floor(at.x()) && Math.floor(self.z()) == Math.floor(at.z());
            double dx = self.x() - at.x(), dz = self.z() - at.z();
            return dx * dx + dz * dz <= radius * radius;
        }
    }

    /** 有一块目标板的兵 */
    public interface Holder {
        Goals goals();
    }

    /**
     * 分配出去的站格写入 M7 预约表的 STAND（每兵一格、一格一人：后写的覆盖先写的，被覆盖的那名兵的格作废），别人选路时绕开（McBlockGrid.occupied、NetLandingSites）。
     * 只在分配变化时写（事件驱动，不每兵每 tick），所以不靠续期：持有到 {@link #freeStand} / 兵离场 / 停服与 GameTest reset 清 STAND
     */
    public static final int STAND_TTL = Integer.MAX_VALUE;

    public static void holdStand(UUID who, String world, int x, int y, int z, long now) {
        Reservations.get().claim(Reservations.Resource.of(Reservations.Kind.STAND, world, x, y, z), who, Reservations.NO_CELL, now, STAND_TTL);
    }

    public static void freeStand(UUID who) {
        Reservations.get().release(who, Reservations.Kind.STAND);
    }

    /** 这一格分给了谁；没有为 null */
    public static UUID standOf(String world, int x, int y, int z, long now) {
        Reservations.Hold h = Reservations.get().holder(Reservations.Resource.of(Reservations.Kind.STAND, world, x, y, z), now);
        return h == null ? null : h.owner;
    }

    // ---------------- B3-1 首领身边落脚格（o11_batch3_interfaces §B3-1） ----------------

    /** B3-1：floor 格 (x, y, z) 上站得住时的脚位与支撑顶面（宿主读世界，顶面已按本世界滤）；站不住为 null */
    public interface Footing {
        Foot at(int x, int y, int z);
    }

    public record Foot(Vec3 feet, List<DiveCut.Top> tops) {}

    /** B3-1：选中的落脚格（goal）、扫过的支撑面、落脚格下面那一格（M7 LANDING 登记的格） */
    public record Landing(Goal goal, DiveCut.Support support, long floor) {}

    /** B3-1 */
    public static final int LANDING_TTL = 400;

    /** B3-1：赶路落点；别兵已登记 LANDING 的格跳过取下一格。航线定下时 {@link #holdLanding} */
    public static Landing landingNear(UUID who, String world, Vec3 center, Vec3 from, Footing footing, long now) {
        return ringLanding(world, center, from, footing, Reservations.get().heldByOthers(Reservations.Kind.LANDING, world, who, now));
    }

    /** B3-1：写 M7 LANDING（每兵一格，换格放掉旧的） */
    public static void holdLanding(UUID who, Landing landing, long now) {
        Reservations.get().claim(new Reservations.Resource(Reservations.Kind.LANDING, landing.goal().world(), landing.floor()), who, Reservations.NO_CELL, now, LANDING_TTL);
    }

    /** B3-1：center 周围 2–5 格环的落脚格评分；taken 里的 floor 格不选。FlightRoutes.safety 不登记、taken 为空 */
    public static Landing ringLanding(String world, Vec3 center, Vec3 from, Footing footing, Set<Long> taken) {
        Vec3 best = null;
        long bestFloor = Reservations.NO_CELL;
        List<DiveCut.Top> tops = new ArrayList<>();
        double score = Double.POSITIVE_INFINITY;
        int ox = (int) Math.floor(center.x()), oy = (int) Math.floor(center.y()), oz = (int) Math.floor(center.z());
        for (int x = -5; x <= 5; x++) for (int z = -5; z <= 5; z++) {
            double radius = Math.hypot(x, z);
            if (radius < 2 || radius > 5) continue;
            for (int dy : new int[]{0, 1, -1}) {
                int fx = ox + x, fy = oy + dy - 1, fz = oz + z;
                Foot foot = footing.at(fx, fy, fz);
                Vec3 site = foot == null ? null : foot.feet();
                if (site == null || Math.abs(site.y() - center.y()) > 1.1) continue;
                tops.addAll(foot.tops());
                // B3-1 背面格（o11_batch3_interfaces §B3-1）
                if (from != null) {
                    double bx = from.x() - site.x(), bz = from.z() - site.z(), bl = Math.hypot(bx, bz);
                    if (bl > 1e-6) {
                        Foot backFoot = footing.at((int) Math.floor(site.x() + bx / bl * 1.5), (int) Math.floor(site.y() - 1), (int) Math.floor(site.z() + bz / bl * 1.5));
                        Vec3 back = backFoot == null ? null : backFoot.feet();
                        if (back == null || Math.abs(back.y() - site.y()) > 0.6) continue;
                        tops.addAll(backFoot.tops());
                    }
                }
                double candidate = Math.abs(radius - 3) + Math.abs(site.y() - center.y()) * 3
                        + (from == null ? 0 : 0.2 * Math.hypot(site.x() - from.x(), site.z() - from.z()));
                long floor = Reservations.pack(fx, fy, fz);
                if (candidate < score && !taken.contains(floor)) { score = candidate; best = site; bestFloor = floor; }
            }
        }
        return best == null ? null : new Landing(new Goal(Source.FOLLOW, world, best, 0, Float.NaN, false, true), new DiveCut.Support(world, tops), bestFloor);
    }

    // ---------------- B3-2b 起飞格（o11_batch3_interfaces §B3-2「11-21 二次落地」） ----------------

    /** floor 之上 (x, y, z) 那一格能站、头顶那一柱起飞得开时的脚位（宿主读世界）；不行为 null */
    public interface Takeoff {
        Vec3 at(int x, int y, int z);
    }

    /** B3-2b */
    public static final int TAKEOFF_REACH = 3;

    /** B3-2b：from 附近（水平 ≤ TAKEOFF_REACH、同层 ±1）离 from 最近的起飞格；由内往外按环找，找到的那一环就停。没有为 null */
    public static Vec3 takeoffNear(Vec3 from, Takeoff probe) {
        return takeoffNear(from, TAKEOFF_REACH, probe);
    }

    /** wemmbu_1207 §6：同上，水平找到 reach 格 */
    public static Vec3 takeoffNear(Vec3 from, int reach, Takeoff probe) {
        int ox = (int) Math.floor(from.x()), oy = (int) Math.floor(from.y() + 1e-3), oz = (int) Math.floor(from.z());
        for (int r = 0; r <= reach; r++) {
            Vec3 best = null;
            double score = Double.POSITIVE_INFINITY;
            for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) {
                if (Math.max(Math.abs(x), Math.abs(z)) != r) continue;
                for (int dy : new int[]{0, 1, -1}) {
                    Vec3 feet = probe.at(ox + x, oy + dy, oz + z);
                    if (feet == null) continue;
                    double d = Math.hypot(feet.x() - from.x(), feet.z() - from.z()) + Math.abs(dy);
                    if (d < score) { score = d; best = feet; }
                }
            }
            if (best != null) return best;
        }
        return null;
    }

    private Goal goal;
    private long setAt = Long.MIN_VALUE;
    // replay_fix_1121 A4
    private Goal via;

    // replay_fix_1121 A4
    public void via(Goal g) {
        via = g;
    }

    /** 登记本 tick 的终点（后登记的覆盖先登记的：同一 tick 里最后交给寻路器的那一个），返回它 */
    public Goal set(Goal g, long tick) {
        goal = Objects.requireNonNull(g);
        setAt = tick;
        return g;
    }

    public void clear() {
        goal = null;
        setAt = Long.MIN_VALUE;
        via = null;
    }

    public Goal current() {
        return goal;
    }

    /** 最近一次登记的 tick */
    public long setAt() {
        return setAt;
    }

    /** 这一 tick 登记过终点（没登记 = 这一 tick 没往哪走） */
    public boolean fresh(long tick) {
        return goal != null && setAt == tick;
    }

    /** 唯一出口：这名兵该去哪；还没登记过为 null */
    public static Goal goalOf(Holder soldier) {
        Goals b = soldier.goals();
        // replay_fix_1121 A4
        if (b.via != null && b.goal != null && b.goal.replaceable() && b.via.world().equals(b.goal.world())) return b.via;
        return b.goal;
    }
}
