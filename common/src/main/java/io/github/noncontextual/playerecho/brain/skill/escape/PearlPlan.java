package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;

/**
 * 逃生珍珠的落点（docs/MACE.md §4.9，10-27 录像 Z 2192–2311：扔完 60 tick 还在敌人 2.4 格内）：按原版弹道逐 tick 推珍珠
 * （出手点眼睛下 0.1、速度 1.5 × 视线 + 扔的人自己的速度，阻力 0.99、重力 0.03），撞到看得见的敌人碰撞箱就落在那人身边，
 * 落到脚下地面高度为落点；视线被方块挡住（宿主的射线，看得见的地形）的方向不扔（宿主给 {@link Terrain} 时改为 S3-2 D3：每 tick 线段对方块求交、
 * 命中点沿法线退 0.3 格为落点，落点脚、头两格要能容身且脚下有支撑，否则丢弃）。在一圈朝向 × 几个落点距离里挑离看得见的敌人
 * 最远的那个，最近的敌人也要 ≥ minAway 格才扔，否则不扔（不扔比扔进人堆强）。纯计算，可复用（士兵 TODO 4g）。
 */
public final class PearlPlan {
    public record Pick(double yaw, double pitch, Vec3 landing, double away, double score) {}

    private PearlPlan() {}

    static final double MIN_AWAY = 8;
    static final double RELEASE_AWAY = MIN_AWAY + 1;
    static final double PREFERRED_AWAY = MIN_AWAY + 2;

    /** 计入吸收与保护，落地后须有剩余生命。 */
    public static boolean survivable(Snapshot s) {
        double hurt = Ballistics.protect(Ballistics.PEARL_DAMAGE, s.mace.column ? s.mace.protection : 0);
        return s.self.hp + s.self.absorption - hurt > 0;
    }

    /** 偏向扔向的扣分（分 / 度，AC-PE-1） */
    static final double SIDE_PENALTY = 0.02;

    private static double sidePenalty(double yaw, double a, double b) {
        if (Double.isNaN(a)) return 0;
        double da = Math.abs(Angles.wrapWithOffset(yaw - a)), db = Math.abs(Angles.wrapWithOffset(yaw - b));
        return SIDE_PENALTY * Math.min(da, db);
    }

    public static List<Snapshot.EnemyView> visibleEnemies(Snapshot s) {
        return s.visibleEnemies();
    }

    /** 弹道上会挡珍珠的身体：看得见的敌人 + BODY_ALLY 格内看得见的自己人 + 贴身的所有人（原版珍珠撞上谁都传送到那里；PT1210：壕沟里贴身的人挡住出手方向，珍珠出手 0–1 tick 就撞上；
     *  bm_v13_ptdiag：挡路的 0.1–0.7 格贴身者不论敌友都不在"看得见"的名单里） */
    static List<Snapshot.EnemyView> bodies(Snapshot s) {
        List<Snapshot.EnemyView> out = new ArrayList<>(s.visibleEnemies());
        List<Vec3> extra = new ArrayList<>(s.mace.touching());
        for (Vec3 a : s.mace.allies()) if (a.sub(s.self.pos).length() <= BODY_ALLY) extra.add(a);
        for (Vec3 a : extra) {
            Snapshot.EnemyView v = new Snapshot.EnemyView();
            v.pos = a;
            v.eye = a.add(new Vec3(0, Ballistics.EYE, 0));
            out.add(v);
        }
        return out;
    }

    static final double BODY_ALLY = 8;
    /** PT1210 近身扫掠：判定半径（格）、起跳最高点（格）、外推上限（格）；LAG = 感知延迟 SnapshotBuilder.OBSERVE（2）+ 按键到珍珠生成（2） */
    static final double NEAR = 4, JUMP = 1.25, SWEEP = 2;
    static final int LAG = 4;

    /**
     * 宿主的地形（first_principles_1104 S3-2 D3）：珍珠每 tick 的线段对方块碰撞形状求交（原版投掷物同样按 COLLIDER 形状判），
     * 以及落点能不能站人。宿主把它当作 clear 传进来时（它本身也是"两点之间没有方块"的谓词），落点按逐段求交算，不再只对一个水平面求交、只查一条直线视线
     */
    public interface Terrain extends BiPredicate<Vec3, Vec3> {
        /** 线段 a → b 第一次碰到方块的位置与该面的外法线（单位轴向量）；没碰到为 null */
        Hit raycast(Vec3 a, Vec3 b);

        /** 脚站在 feet：脚、头两格没有碰撞形状，脚下那一格有（有支撑） */
        boolean standable(Vec3 feet);

        /** 有碰撞箱的宿主在传送位置检查整个身位。 */
        default boolean fits(Vec3 feet, double margin) {
            return true;
        }

        /** 落点格或其下方一格是岩浆（vexbot_reference §6，VexBot EnderPearlController.java:202-203）：所有用途的落点都丢弃；宿主没给时 false */
        default boolean lava(Vec3 feet) {
            return false;
        }

        /** 脚格或头格是蛛网（网里逃生的落点要避开，§2.4）；宿主没给时 false */
        default boolean web(Vec3 feet) {
            return false;
        }

        @Override
        default boolean test(Vec3 a, Vec3 b) {
            return raycast(a, b) == null;
        }
    }

    /** portal = 碰到的是传送门方块（珍珠进门换维度，落点不在本世界；BF1128 #1） */
    public record Hit(Vec3 at, Vec3 normal, boolean portal) {
        public Hit(Vec3 at, Vec3 normal) {
            this(at, normal, false);
        }
    }

    /** 宿主之后才给的 clear（MaceAir 先建 Kit、后接宿主的射线）：PearlPlan 拆到里面那个看是不是 {@link Terrain} */
    public interface Deferred extends BiPredicate<Vec3, Vec3> {
        BiPredicate<Vec3, Vec3> current();

        @Override
        default boolean test(Vec3 a, Vec3 b) {
            BiPredicate<Vec3, Vec3> c = current();
            return c == null || c.test(a, b);
        }
    }

    /** 命中方块后沿法线退回的距离（格，S3-2 D3） */
    public static final double BACKOFF = 0.3;

    /** support 是接触面内侧的落脚点，teleport 是原版接收玩家的上一刻珍珠位置。 */
    public record Impact(Vec3 support, Vec3 teleport, Vec3 step, boolean top, boolean entity, int ticks) {
        /** 原版每轴三角散布随飞行时间累积的位移上界。 */
        public double spread() {
            return .0172275 * Ballistics.PEARL_SPEED * (1 - Math.pow(Ballistics.PEARL_DRAG, ticks)) / (1 - Ballistics.PEARL_DRAG);
        }
    }

    public static Impact travelImpact(Vec3 eye, Vec3 movement, boolean grounded, double yaw, double pitch,
                                      List<Snapshot.EnemyView> enemies, Terrain terrain) {
        return land(eye, movement, grounded, yaw, pitch, Double.NaN, enemies, terrain);
    }

    /** 珍珠落点；撞到敌人返回那人的位置；飞 100 tick 还没落为 null */
    public static Vec3 landing(Vec3 eye, Vec3 selfVel, boolean onGround, double yaw, double pitch, double groundY, List<Snapshot.EnemyView> enemies) {
        return landing(eye, selfVel, onGround, yaw, pitch, groundY, enemies, null);
    }

    /** 同上，按地形逐 tick 求交（命中点沿法线退 BACKOFF）；terrain 为 null 时退回旧的水平面求交 */
    public static Vec3 landing(Vec3 eye, Vec3 selfVel, boolean onGround, double yaw, double pitch, double groundY, List<Snapshot.EnemyView> enemies,
                               Terrain terrain) {
        Impact l = land(eye, selfVel, onGround, yaw, pitch, groundY, enemies, terrain);
        return l == null ? null : l.support();
    }

    static Impact land(Vec3 eye, Vec3 selfVel, boolean onGround, double yaw, double pitch, double groundY, List<Snapshot.EnemyView> enemies, Terrain terrain) {
        return fly(release(eye), launch(selfVel, onGround, yaw, pitch), groundY, enemies, terrain).impact();
    }

    /** 出手点：眼睛下 PEARL_EYE_DROP */
    public static Vec3 release(Vec3 eye) {
        return eye.add(new Vec3(0, -Ballistics.PEARL_EYE_DROP, 0));
    }

    /** 出手速度：朝向 × PEARL_SPEED 加扔的人的速度（着地时不加竖直分量） */
    public static Vec3 launch(Vec3 selfVel, boolean onGround, double yaw, double pitch) {
        return Ballistics.direction(yaw, pitch).scale(Ballistics.PEARL_SPEED).add(new Vec3(selfVel.x(), onGround ? 0 : selfVel.y(), selfVel.z()));
    }

    /** 一次飞行的结果：impact 为 null 时 portal 说明是进门（否则 100 tick 没落）；last = 最后一段的终点、ticks = 飞了几 tick（BF1129 #1 诊断也读） */
    public record Flight(Impact impact, boolean portal, Vec3 last, int ticks) {
        /** 诊断用：终点种类 entity / land / portal / none */
        public String kind() {
            return impact == null ? (portal ? "portal" : "none") : impact.entity() ? "entity" : "land";
        }

        /** 终点：落点，没有落点时是最后一段的终点 */
        public Vec3 end() {
            return impact == null ? last : impact.support();
        }
    }

    /** 从出手点 p、速度 v 按原版顺序先减速再移动 */
    public static Flight fly(Vec3 p, Vec3 v, double groundY, List<Snapshot.EnemyView> enemies, Terrain terrain) {
        Vec3 start = p;
        for (int k = 0; k < 100; k++) {
            v = new Vec3(v.x() * Ballistics.PEARL_DRAG, Ballistics.nextPearlVy(v.y()), v.z() * Ballistics.PEARL_DRAG);
            Vec3 n = p.add(v);
            Hit hit = terrain == null ? null : terrain.raycast(p, n);
            // 原版先找方块命中，再在"起点 → 方块命中点"这一段里找实体
            Vec3 end = hit == null ? n : hit.at();
            for (Snapshot.EnemyView e : enemies) {
                // PT1210：近处的人（出手点 NEAR 格内）看到的是 LAG tick 前的样子：
                // 水平按速度外推（扫过的一段都算，最多 SWEEP 格），头顶按起跳最高点抬 JUMP（跳劈、冲刺的人撞上弧线，bm_v11_pt）
                boolean near = Math.hypot(e.pos.x() - start.x(), e.pos.z() - start.z()) < NEAR;
                double top = e.pos.y() + Math.max(0.5, e.eye.y() - e.pos.y()) / 0.9 + (near ? JUMP : 0);
                Vec3 lead = near ? e.lead() : Vec3.ZERO;
                double speed = Math.hypot(lead.x(), lead.z()), len = Math.min(speed * (LAG + k + 1), SWEEP);
                Vec3 sweep = speed < 1e-6 ? Vec3.ZERO : new Vec3(lead.x(), 0, lead.z()).scale(len / speed);
                // 碰撞箱半宽 0.3 加珍珠半宽 0.125；线段按 ≤ 0.25 格采样，第一 tick 连出手点一起查（贴身的人可能已经罩住出手点）
                int steps = Math.max(2, (int) Math.ceil(end.sub(p).length() / 0.25));
                for (int j = k == 0 ? 0 : 1; j <= steps; j++) {
                    Vec3 q = p.add(end.sub(p).scale(j / (double) steps));
                    if (q.y() < e.pos.y() - 0.13 || q.y() > top + 0.13) continue;
                    double dx = q.x() - e.pos.x(), dz = q.z() - e.pos.z(), ss = sweep.x() * sweep.x() + sweep.z() * sweep.z();
                    double t = ss < 1e-9 ? 0 : Math.max(0, Math.min(1, (dx * sweep.x() + dz * sweep.z()) / ss));
                    if (Math.abs(dx - sweep.x() * t) <= 0.43 && Math.abs(dz - sweep.z() * t) <= 0.43)
                        return new Flight(new Impact(e.pos, p, v, false, true, k + 1), false, q, k + 1);
                }
            }
            if (hit != null && hit.portal()) return new Flight(null, true, end, k + 1); // BF1128 #1
            if (hit != null) return new Flight(new Impact(hit.at().add(hit.normal().scale(BACKOFF)), p, v, hit.normal().y() > .5, false, k + 1), false, end, k + 1);
            if (terrain == null && !Double.isNaN(groundY) && n.y() <= groundY) return new Flight(new Impact(new Vec3(n.x(), groundY, n.z()), p, v, true, false, k + 1), false, n, k + 1);
            p = n;
        }
        return new Flight(null, false, p, 100);
    }

    /** 诊断（BF1129 #1，DebugCat.PEARL）：按此刻朝向扔出去的模拟——终点种类、落点、tick 数 */
    public static String explainNow(Snapshot s, double groundY, BiPredicate<Vec3, Vec3> clear) {
        List<Snapshot.EnemyView> enemies = visibleEnemies(s);
        List<Snapshot.EnemyView> bodies = bodies(s);
        Flight f = fly(release(s.self.eye), launch(s.self.projectileMotion, s.self.onGround, s.self.yaw, s.self.pitch),
                Double.isNaN(groundY) ? s.self.pos.y() : groundY, bodies, terrain(clear));
        StringBuilder close = new StringBuilder(); // PT1210 诊断：3 格内进了碰撞名单的身体（敌 / 友、水平距离、相对出手方向的角度）
        for (Snapshot.EnemyView e : bodies) {
            double d = Math.hypot(e.pos.x() - s.self.pos.x(), e.pos.z() - s.self.pos.z());
            if (d < 3) close.append(String.format(java.util.Locale.ROOT, " %s%.1f@%.0f", e.id == 0 && !enemies.contains(e) ? "a" : "e", d,
                    Angles.wrap(Math.toDegrees(Math.atan2(-(e.pos.x() - s.self.pos.x()), e.pos.z() - s.self.pos.z())) - s.self.yaw)));
        }
        double near = Double.POSITIVE_INFINITY;
        Vec3 at = f.end();
        for (Snapshot.EnemyView e : enemies) near = Math.min(near, Math.hypot(at.x() - e.pos.x(), at.z() - e.pos.z()));
        return String.format(java.util.Locale.ROOT, "sim=%s at=%.2f,%.2f,%.2f ticks=%d nearEnemy=%.1f enemies=%d bodies=%d close=[%s]", f.kind(), at.x(), at.y(), at.z(), f.ticks(), near, enemies.size(), bodies.size(), close.toString().trim());
    }

    /** 候选落点能不能用：撞到敌人照旧；有地形时落在方块上要能站人、落点格与其下一格不是岩浆；没有地形时按旧的"眼睛到落点上方 1 格没有方块挡着" */
    private static boolean usable(Impact l, Vec3 eye, BiPredicate<Vec3, Vec3> clear) {
        clear = unwrap(clear);
        if (clear instanceof Terrain t) return l.entity() || t.standable(l.support()) && !t.lava(l.support()) && t.fits(l.teleport(), l.spread());
        return clear == null || clear.test(eye, l.support().add(new Vec3(0, 1, 0)));
    }

    private static Terrain terrain(BiPredicate<Vec3, Vec3> clear) {
        return unwrap(clear) instanceof Terrain t ? t : null;
    }

    private static BiPredicate<Vec3, Vec3> unwrap(BiPredicate<Vec3, Vec3> clear) {
        for (int i = 0; i < 4 && clear instanceof Deferred d; i++) clear = d.current();
        return clear;
    }

    /** 按此刻的朝向扔出去，落点离看得见的敌人是否都 ≥ minAway 格（转头没完全到位也可以扔：看的是真落点） */
    public static boolean safeNow(Snapshot s, double groundY, double minAway, BiPredicate<Vec3, Vec3> clear) {
        List<Snapshot.EnemyView> enemies = visibleEnemies(s);
        Impact l = land(s.self.eye, s.self.projectileMotion, s.self.onGround, s.self.yaw, s.self.pitch, Double.isNaN(groundY) ? s.self.pos.y() : groundY, bodies(s), terrain(clear));
        return l != null && nearest(l.support(), enemies) >= minAway && usable(l, s.self.eye, clear);
    }

    /** 落点误差（格）= 水平距离 × INSET_PER（约 3° 的出手偏差），夹在 [INSET_MIN, INSET_MAX]（AI 助手 11-01 晚代定） */
    public static final double INSET_PER = 0.05, INSET_MIN = 0.3, INSET_MAX = 1.5;

    public static double landingError(double horiz) {
        return Math.max(INSET_MIN, Math.min(INSET_MAX, horiz * INSET_PER));
    }

    /**
     * 珍珠瞄点往落脚区域内侧挪（design/end_campaign.md §2.6）：落点格中心 at 朝这片落脚区域（周围同高可站格）的重心 centroid 水平挪
     * min(err, |centroid − at|) 格；重心与格中心重合（四周都能站）不挪。挪过的点仍要经弹道核过才扔
     */
    public static Vec3 inset(Vec3 at, Vec3 centroid, double err) {
        double dx = centroid.x() - at.x(), dz = centroid.z() - at.z(), d = Math.hypot(dx, dz);
        if (d < 1e-6 || err <= 0) return at;
        double k = Math.min(err, d) / d;
        return new Vec3(at.x() + dx * k, at.y(), at.z() + dz * k);
    }

    /** 逃生珍珠想要的落点距离（格）的兜底；每兵由 <code>escape.pearlDist</code> 习惯给（styles.json 现为 U[24, 34]，AC-PE-5），没有这条习惯时用 16 */
    public static final double DEFAULT_DIST = 16;
    /**
     * 落点比想要的距离近，每近一格扣的分（11-13）：原来远近一样每格 0.05，「离敌够远」封顶之后 target − 8 那一档只少 0.4 分、常被挑中
     *（AC-P2-34 落点中位 17.4 格；作者 10-29 录像里逃生珍珠 ≥ 20 格）
     */
    static final double SHORT_PENALTY = 0.2;

    public static Pick choose(Snapshot s, double groundY, double minAway, BiPredicate<Vec3, Vec3> clear) {
        return choose(s, groundY, minAway, Math.max(DEFAULT_DIST, minAway + 6), clear);
    }

    /**
     * 挑扔法：朝向每 20° 一个，落点距离按 target 附近几档解俯仰；clear(眼睛, 落点上方 1 格) 为假（方块挡着）的跳过。
     * 返回离看得见的敌人最近距离最大的那个；都 &lt; minAway 时 null。target = 想要的落点距离（4s①：逃生场景整体拉远）
     */
    public static Pick choose(Snapshot s, double groundY, double minAway, double target, BiPredicate<Vec3, Vec3> clear) {
        return choose(s, groundY, minAway, target, clear, Double.NaN);
    }

    /**
     * 同上；side 不是 NaN 时偏向"对最近敌人方位 ± side 度"的两个扔向（士兵逃生，地图做法偏航 + 110°，AC-PE-1）：
     * 与较近的那个差每度扣 SIDE_PENALTY 分，所以够远的落点里挑侧后方的
     */
    public static Pick choose(Snapshot s, double groundY, double minAway, double target, BiPredicate<Vec3, Vec3> clear, double side) {
        List<Snapshot.EnemyView> enemies = visibleEnemies(s);
        if (enemies.isEmpty()) return null;
        double prefA = Double.NaN, prefB = Double.NaN;
        if (!Double.isNaN(side)) {
            Snapshot.EnemyView near = null;
            for (Snapshot.EnemyView e : enemies) if (near == null || e.dist < near.dist) near = e;
            double toward = Ballistics.yawTo(near.pos.x() - s.self.pos.x(), near.pos.z() - s.self.pos.z());
            prefA = toward + side;
            prefB = toward - side;
        }
        return best(s, enemies, groundY, minAway, target, clear, prefA, prefB, null);
    }

    /**
     * 每个扔向（每 20° 一个，下标 a 对应偏航 a × 20 − 180）各自得分最高、落点离敌 ≥ minAway 的扔法；挑不到的为 null（WindPearlEscape 按敌人密度挑扔向，AC-PE-4）
     */
    public static Pick[] bestPerYaw(Snapshot s, double groundY, double minAway, double target, BiPredicate<Vec3, Vec3> clear) {
        List<Snapshot.EnemyView> enemies = visibleEnemies(s);
        Pick[] out = new Pick[18];
        if (!enemies.isEmpty()) best(s, enemies, groundY, minAway, target, clear, Double.NaN, Double.NaN, out);
        return out;
    }

    private static Pick best(Snapshot s, List<Snapshot.EnemyView> enemies, double groundY, double minAway, double target, BiPredicate<Vec3, Vec3> clear,
                             double prefA, double prefB, Pick[] perYaw) {
        Vec3 eye = s.self.eye, motion = s.self.projectileMotion;
        Terrain terrain = terrain(clear);
        List<Snapshot.EnemyView> bodies = bodies(s);
        double floor = Double.isNaN(groundY) ? s.self.pos.y() : groundY;
        double dy = floor - (s.self.pos.y() + Ballistics.EYE - Ballistics.PEARL_EYE_DROP);
        double vy = s.self.onGround ? 0 : motion.y();
        // 同一快照的距离解与朝向无关；风弹上升时可能无解，仍试固定俯仰。
        double[] pitches = {target - 8, target - 4, target - 2, target, target + 3, target + 6, -30, -15, 0, 15, 30};
        for (int i = 0; i < 6; i++) pitches[i] = Ballistics.pearlPitch(pitches[i], dy, 0, vy);
        Pick best = null;
        for (int a = 0; a < 18; a++) {
            double yaw = a * 20 - 180;
            if (perYaw != null) best = null;
            for (double pitch : pitches) {
                if (Double.isNaN(pitch)) continue;
                Impact l = land(eye, motion, s.self.onGround, yaw, pitch, floor, bodies, terrain);
                if (l == null) continue;
                Vec3 land = l.support();
                double away = nearest(land, enemies);
                if (away < minAway) continue;
                // 最近敌人距离封顶 minAway + 6 后比；离 target 太近或太远都扣分，平手取落点近的
                double dist = land.sub(s.self.pos).length();
                double score = Math.min(away, minAway + 6) - (dist < target ? SHORT_PENALTY : 0.05) * Math.abs(dist - target) - 0.01 * dist - sidePenalty(yaw, prefA, prefB);
                if (best != null && score <= best.score()) continue;
                if (usable(l, eye, clear)) best = new Pick(yaw, pitch, land, away, score);
            }
            if (perYaw != null) perYaw[a] = best;
        }
        return best;
    }

    // ---------------- 网里逃生（用途 WEB_ESCAPE，vexbot_reference §2.4 PEARL） ----------------

    /**
     * 网里逃生珍珠的落点参数（skills/webEscape.json 的 pearl 段）：半径 radius 格、高差 ±dy 格内的可站格；离 prefer 格越近越好，
     * 每格高差扣 dyPenalty，朝背离墙的方向加 wallBonus × 一致度，落点离看得见的敌人不到 6 格时每格扣 enemyPenalty；只对先验分最高的 candidates 个推弹道
     */
    public record WebParams(double radius, int dy, double prefer, double dyPenalty, double wallBonus, double enemyPenalty, int candidates) {}

    /** 离开网至少要落到这么远（水平，格）：落点还在身边那两格网里就白扔 */
    public static final double WEB_MIN_MOVE = 1.5;

    /**
     * 网里逃生的扔法（VexBot CobwebEscapeController.java:387-422 的落点约束，评分换成 WebParams）：枚举身边的可站格（脚、头两格不是网、落点与其下一格不是岩浆），
     * 按先验分排序后逐个解俯仰、按地形逐 tick 推弹道核真落点（真落点同样要能站、不是网、不是岩浆、离开原地 ≥ WEB_MIN_MOVE），返回得分最高的。
     * 不要求有敌人（没敌人时也会被网住）；地形为 null 时不扔（看不见地形就不往网外扔）。
     * [推] 珍珠从网里出手：原版投掷物按 COLLIDER 形状求交，蛛网没有碰撞形状，弹道按不挡算；实际是否被网减速由 GameTest 核
     */
    public static Pick webEscape(Snapshot s, Terrain t, WebParams w) {
        if (t == null) return null;
        Vec3 pos = s.self.pos, eye = s.self.eye;
        int bx = (int) Math.floor(pos.x()), by = (int) Math.floor(pos.y() + 0.01), bz = (int) Math.floor(pos.z());
        List<Snapshot.EnemyView> enemies = visibleEnemies(s);
        Vec3 away = wallAway(pos, eye, t);
        int r = (int) Math.ceil(w.radius());
        List<double[]> cands = new ArrayList<>();
        for (int dx = -r; dx <= r; dx++)
            for (int dz = -r; dz <= r; dz++) {
                double hd = Math.hypot(dx, dz);
                if (hd < 2 || hd > w.radius()) continue;
                for (int dy = -w.dy(); dy <= w.dy(); dy++) {
                    Vec3 feet = new Vec3(bx + dx + 0.5, by + dy, bz + dz + 0.5);
                    if (!t.standable(feet) || t.web(feet) || t.lava(feet)) continue;
                    cands.add(new double[]{feet.x(), feet.y(), feet.z(), webScore(pos, feet, away, enemies, w)});
                }
            }
        cands.sort((a, b) -> Double.compare(b[3], a[3]));
        double vy = s.self.onGround ? 0 : s.self.projectileMotion.y();
        Pick best = null;
        for (int i = 0; i < Math.min(w.candidates(), cands.size()); i++) {
            double[] c = cands.get(i);
            double dxw = c[0] - eye.x(), dzw = c[2] - eye.z(), hd = Math.hypot(dxw, dzw);
            double yaw = Ballistics.yawTo(dxw, dzw);
            double pitch = Ballistics.pearlPitch(hd, c[1] - (eye.y() - Ballistics.PEARL_EYE_DROP), 0, vy);
            if (Double.isNaN(pitch)) continue;
            Impact l = land(eye, s.self.projectileMotion, s.self.onGround, yaw, pitch, pos.y(), enemies, t);
            if (l == null || l.entity()) continue;
            Vec3 at = l.support();
            if (Math.hypot(at.x() - pos.x(), at.z() - pos.z()) < WEB_MIN_MOVE || !t.standable(at) || t.web(at) || t.lava(at)) continue;
            double score = webScore(pos, at, away, enemies, w);
            if (best != null && score <= best.score()) continue;
            best = new Pick(yaw, pitch, at, nearest(at, enemies), score);
        }
        return best;
    }

    /** 按此刻的朝向扔，真落点能不能当网里逃生的落点（转头没完全到位时出手用：看的是真落点） */
    public static boolean webLandingNow(Snapshot s, Terrain t) {
        if (t == null) return false;
        Impact l = land(s.self.eye, s.self.projectileMotion, s.self.onGround, s.self.yaw, s.self.pitch, s.self.pos.y(), visibleEnemies(s), t);
        if (l == null || l.entity()) return false;
        Vec3 at = l.support();
        return Math.hypot(at.x() - s.self.pos.x(), at.z() - s.self.pos.z()) >= WEB_MIN_MOVE && t.standable(at) && !t.web(at) && !t.lava(at);
    }

    private static double webScore(Vec3 pos, Vec3 at, Vec3 away, List<Snapshot.EnemyView> enemies, WebParams w) {
        double dx = at.x() - pos.x(), dz = at.z() - pos.z(), hd = Math.hypot(dx, dz);
        double align = hd < 1e-6 ? 0 : (dx * away.x() + dz * away.z()) / hd;
        double near = nearest(at, enemies);
        return -Math.abs(hd - w.prefer()) - w.dyPenalty() * Math.abs(Math.floor(at.y() + 0.01) - Math.floor(pos.y() + 0.01)) + w.wallBonus() * align
                - w.enemyPenalty() * Math.max(0, 6 - near);
    }

    private static double nearest(Vec3 at, List<Snapshot.EnemyView> enemies) {
        double d = Double.POSITIVE_INFINITY;
        for (Snapshot.EnemyView e : enemies) d = Math.min(d, Math.hypot(at.x() - e.pos.x(), at.z() - e.pos.z()));
        return d;
    }

    /** 背离墙的方向（水平单位向量；四周一样空或一样挡为零）：8 个方向在腰、眼两层各探 3 格，挡得越近这个方向越"是墙" */
    static Vec3 wallAway(Vec3 pos, Vec3 eye, Terrain t) {
        double ax = 0, az = 0;
        for (int k = 0; k < 8; k++) {
            double a = Math.toRadians(k * 45), ux = -Math.sin(a), uz = Math.cos(a);
            double blocked = 0;
            for (Vec3 from : new Vec3[]{new Vec3(pos.x(), pos.y() + 0.5, pos.z()), eye}) {
                Hit h = t.raycast(from, from.add(new Vec3(ux * 3, 0, uz * 3)));
                if (h != null) blocked = Math.max(blocked, 1 - h.at().sub(from).horizontalLength() / 3);
            }
            ax -= ux * blocked;
            az -= uz * blocked;
        }
        double n = Math.hypot(ax, az);
        return n < 1e-6 ? Vec3.ZERO : new Vec3(ax / n, 0, az / n);
    }

    // ---------------- 顶点出手（vexbot_reference §6、§9 第 7 条） ----------------

    /** 起跳后竖直速度降到这以下算到了顶点（VexBot EnderPearlController.java:372-380 用 0.05） */
    public static final double APEX_VY = 0.05;
    /** 原版平地起跳到顶点时脚比起跳点高多少（格）：初速 0.42，每 tick 先走再减重力 0.08、乘阻力 0.98，到 vy &lt; APEX_VY 为止，约 1.25 */
    public static final double APEX_RISE = apexRise();

    private static double apexRise() {
        double y = 0, v = 0.42;
        while (v >= APEX_VY) {
            y += v;
            v = io.github.noncontextual.playerecho.brain.core.Ballistics.nextFallVy(v);
        }
        return y;
    }

    /** 此刻是不是顶点（不在地面、vy &lt; APEX_VY）：顶点出手的扔法等到这一刻才单击 */
    public static boolean atApex(boolean onGround, double vy) {
        return !onGround && vy < APEX_VY;
    }

    /**
     * 这一扔要不要先起跳、到顶点再扔：逃命珍珠一律不等（多耗约 6 tick）；进攻 / 追击珍珠按 chance 抽（≥ 1 / ≤ 0 不抽签，不动随机流）。
     * chance 由 {@link #apexChance} 给
     */
    public static boolean apexThrow(boolean escape, double chance, io.github.noncontextual.playerecho.brain.core.Rng rng) {
        if (escape || chance <= 0) return false;
        return chance >= 1 || rng.nextDouble() < chance;
    }

    /** 顶点出手的概率：习惯 pearl.apexThrow 有就用它，否则按 tier.pearlThrow 的整数档查 skills/pearlApex.json 的 apexThrow（档 3 = 1） */
    public static double apexChance(io.github.noncontextual.playerecho.brain.data.HabitView h) {
        double v = h.num("pearl.apexThrow", Double.NaN);
        if (!Double.isNaN(v)) return v;
        int tier = io.github.noncontextual.playerecho.brain.skill.Proficiency.tier(h, "pearlThrow");
        com.google.gson.JsonObject tiers = io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().skill("pearlApex").json.getAsJsonObject("tiers");
        com.google.gson.JsonElement row = tiers.get(String.valueOf(tier));
        return row != null && row.isJsonObject() && row.getAsJsonObject().has("apexThrow") ? row.getAsJsonObject().get("apexThrow").getAsDouble() : 1;
    }

    /** 平地上以 pitch 扔出、落回脚下那一层时的水平射程（格）；apex = 在起跳顶点出手（出手点高 APEX_RISE，顶点竖直速度按 0 计） */
    public static double flatRange(double pitch, boolean apex) {
        double[] c = Ballistics.pearlCross(pitch, -(Ballistics.EYE - Ballistics.PEARL_EYE_DROP) - (apex ? APEX_RISE : 0), 0, 0);
        return c == null ? 0 : c[0];
    }

    /** 平地最远射程（俯仰每 0.5° 扫一次） */
    public static double maxFlatRange(boolean apex) {
        double best = 0;
        for (double p = -60; p <= 60; p += 0.5) best = Math.max(best, flatRange(p, apex));
        return best;
    }
}
