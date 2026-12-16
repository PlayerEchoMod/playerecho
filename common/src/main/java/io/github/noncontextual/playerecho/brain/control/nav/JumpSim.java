package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.core.MoveGuard;
import io.github.noncontextual.playerecho.brain.core.Vec3;

/**
 * 路径上的跳起跳前先模拟（O11 M6；照 Baritone 1.21.4 `m/pathing/path/SprintJump.java:50,180-188,266-290`，docs/research/baritone_study_1120.md §3.4）：
 * 从此刻的身体按这一 tick 的键（含跳）用原版运动逐 tick 推演（MoveGuard.simulate，带方块碰撞），水平速度按 0.85 / 1 / 1.15 三档各推一遍；
 * 三档都落在要去的格上（不摔伤、不挂在边上、不偏出这一步的走向）才跳，否则这一 tick 不跳（照旧转头 / 走）；往上一级的跳 1 / 1.15 两档另按空中放键推演一遍，也不许掉下路（11-21）。
 * 取代 KeyArbiter 原来的朝向 / 横向速度角度条件（FACE 15°、SIDE 0.05）。纯计算，世界只经 MoveGuard.World 读
 */
public final class JumpSim {
    /** 速度不确定性三档（Baritone MARGINS：「我们对原版是精确的，对服务器怎么处理我们的朝向不是」） */
    static final double[] BANDS = {0.85, 1, 1.15};
    /** 不摔伤：原版 3 格以内不掉血（Baritone SAFE_FALL 3，apex − 落地高 ≥ 3 判不安全） */
    public static final double SAFE_FALL = 3;
    /** 落点离这一步走向线的横向距离上限（格）：一格宽的路，碰撞箱中心偏出一格就不在路格上了 */
    public static final double LANE = 1.0;
    /** 落点比起点与目标里低的那个再低这么多 = 掉下了路（侧摔；1 格台阶的侧面也算） */
    public static final double DROP = 0.5;
    /** 空中放键推演只在起跳时横向速度（格 / tick）不小于这个值时做（AI 助手 11-21 初值；ac_d1_stair3 侧摔的起跳横向 0.13–0.26） */
    static final double LOOSE_SIDE = 0.08;

    /** 计数（性能 GameTest 读）：推演次数、跳的考虑次数、耗时 */
    public static long sims, checks, nanos;

    private JumpSim() {}

    public enum Why { OK, UNSAFE, EDGE, FALL, OFF_LANE, BEHIND, LOW }

    /** 一次检查的结果：最差那一档的原因与推演落点 */
    public record Verdict(Why why, double band, MoveGuard.Outcome outcome) {
        public boolean ok() {
            return why == Why.OK;
        }
    }

    /**
     * b = 此刻的身体（着地）；k = 这一 tick 的键（必须含跳）；(rx, ry, rz) = 从脚到这一步要去的点（ry 为 NaN = 不知道高差，只核不低于起点）。
     * 三档都 OK 返回 OK，否则第一个不 OK 的那档
     */
    public static Verdict check(MoveGuard.World w, MoveGuard.Body b, MoveGuard.Keys k, double rx, double ry, double rz) {
        long t0 = System.nanoTime();
        checks++;
        try {
            double len = Math.hypot(rx, rz);
            double ux = len > 1e-6 ? rx / len : 0, uz = len > 1e-6 ? rz / len : 0;
            double floor = Math.min(b.y(), Double.isNaN(ry) ? b.y() : b.y() + ry) - DROP;
            Verdict first = null;
            for (double m : BANDS) {
                MoveGuard.Body bm = new MoveGuard.Body(b.x(), b.y(), b.z(), b.vx() * m, b.vy(), b.vz() * m, b.onGround(), b.fall(), b.yaw(),
                        b.sprinting(), b.speed(), b.inputK(), b.sneakK());
                MoveGuard.Outcome o = MoveGuard.simulate(w, bm, k, true, (int) SAFE_FALL);
                sims++;
                Why why = judge(o, b, ux, uz, len > 1e-6, floor);
                if (why != Why.OK) return new Verdict(why, m, o);
                if (first == null) first = new Verdict(Why.OK, m, o);
                // 空中放键（只按起跳那一 tick 的键）：按住键的推演里这一帧的横移 / 刹车键一路按着，实际空中朝向还在转、键跟着变，
                // 起跳时带着朝外的横向速度就漂出台阶侧面（11-21 o11/reds ac_d1_stair3 b / c：沿台阶一级往边列走、到边列起跳，落到台阶外 2 格下）。
                // 放键也要落在不低于起点 / 目标的地方；只核掉下去，不核偏离走向（放键本来就不朝目标修正）。只核往上一级的跳（目标在邻格、惯性够得着；
                // 跨沟的跳要靠空中按键才够远，放键推演必然落进沟），且起跳时横向（垂直于这一步走向）速度 ≥ LOOSE_SIDE：顺着 1 格宽台阶往上跑的跳
                // 横向速度小，放键推演的落点偏一点就判掉下（11-21 ac_bridge_4 首版不限横向速度：20 名里只 6 名上到首领那层）
                if (m < 1 || !(ry >= 0.5) || len < 1e-6 || Math.abs(b.vx() * uz - b.vz() * ux) < LOOSE_SIDE) continue;
                MoveGuard.Outcome loose = MoveGuard.simulate(w, bm, k, false, (int) SAFE_FALL);
                sims++;
                Why lw = judge(loose, b, ux, uz, false, floor);
                if (lw != Why.OK) return new Verdict(lw, m, loose);
            }
            return first;
        } finally {
            nanos += System.nanoTime() - t0;
        }
    }

    static Why judge(MoveGuard.Outcome o, MoveGuard.Body b, double ux, double uz, boolean directed, double floor) {
        if (o.kind() == MoveGuard.Kind.VOID || o.kind() == MoveGuard.Kind.DANGER) return Why.UNSAFE;
        if (o.kind() == MoveGuard.Kind.FALL || o.fall() > SAFE_FALL + 1e-6) return Why.FALL;
        if (o.kind() == MoveGuard.Kind.EDGE) return Why.EDGE;
        Vec3 e = o.end();
        if (e.y() < floor) return Why.LOW;
        if (!directed) return Why.OK;
        double ex = e.x() - b.x(), ez = e.z() - b.z();
        if (Math.abs(ex * uz - ez * ux) > LANE) return Why.OFF_LANE;
        if (ex * ux + ez * uz < -MoveGuard.HALF) return Why.BEHIND;
        return Why.OK;
    }
}
