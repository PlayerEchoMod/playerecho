package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.Snapshot.LiftView.Dash;
import io.github.noncontextual.playerecho.brain.core.Vec3;

/**
 * 一名兵这一次选路的输入（调用方填，手段只读）。没填的量保持缺省：walkTicks / digTicks 为 NaN = 不知道（按直线估或不出候选）。
 */
public final class RouteContext {
    public Vec3 from, goal;
    public Dash stride, leap;
    // LUNGEDRAW1228 同一方向可快切时，保留不带冲量的失手位移。
    public record QuickDash(Dash step, Vec3 missed, int missTicks, double early) {}
    public QuickDash quickStride, quickLeap;
    public Stock stock = Stock.EMPTY;
    public Situation situation = Situation.TRAVEL;
    /** COMPOSE1227 */
    public double chaseBalance;
    /** hp 含吸收 */
    public double hp = 20, maxHp = 20;
    /** 珍珠落地伤害（HP，宿主按护甲算）；NaN = 按 routeScore means.pearlHp */
    public double pearlDamage = Double.NaN;
    public boolean onGround = true;
    // BUILDGLIDE1228
    public boolean buildGlide, sprintLaunch;
    /** 移动速度属性 / 原版基值（Primitives.BASE_SPEED，含药水效果、不含疾跑加成）；宿主每次决策读一次（B3-2b） */
    public double speed = 1;
    /** 地面上现有路线的纯用时（不含罚分，Navigator.remainingWalk 口径）；NaN = 没有 */
    public double walkTicks = Double.NaN;
    /** 地面候选全不可行（Navigator.noRoad） */
    public boolean noRoad;
    /** 现有改地形路（搜索结果）；null = 没有 */
    public EditPlan edit;
    /** 挖直线的估价（PathSearch.digLine，tick；含 breakPenalty，盘点 §3.4）；NaN = 不可挖或没算 */
    public double digTicks = Double.NaN;
    public Tiers tiers = Tiers.TOP;
    /** 航线排不排得出（FlightRoutes 现成的结果）；null = 没算 */
    public Boolean flightRoute;
    // DIRECTROUTE1228
    public record Launch(int ready, int flight, boolean chest, java.util.function.IntUnaryOperator turn) {}
    public Launch launch;
    // WINDGLIDE1228
    public double cutHp = Double.NaN;
    /** W3-4：脚下这一格的洞口（Affordances.mouths，按格共享）；没有鞘翅或没查为空 */
    public java.util.List<Mouth> mouths = java.util.List.of();
    /** W3-4：这名兵挖一块（Mouth.dig 里的宿主方块对象）的原版 tick（按身上工具，不读世界）；null = 按 Prim.BREAK 均值；挖不动为 Integer.MAX_VALUE */
    public java.util.function.ToIntFunction<Object> breakTicks;
    /** 每兵 build.digVsDetour（RouteParams.breakPenalty 的倍率） */
    public double digVsDetour = 1;
    /** 每兵 route.keepFollow / route.keepChase（Tuning.weight 的用途系数）；NaN = 群体值 */
    public double keepFollow = Double.NaN, keepChase = Double.NaN;
    // LANDING1228
    public interface ArrivalExchange {
        double exchange(Vec3 feet, double arrival, double walk);
    }

    public ArrivalExchange arrivalExchange;

    /** BILI1207 B2-a：快照里别的实体（对手、自己人）的脚位置，落点格有没有被占按它判（不读世界） */
    public java.util.List<Vec3> bodies = java.util.List.of();
    /** gate_network_1210 §3：够得着的自家门（宿主填，最近几扇）；空 = 没有 */
    public java.util.List<GateOffer> gates = java.util.List.of();

    /** BILI1207 B2-a：脚站在 cell（站立高度 stand）那一格会不会和 bodies 里的碰撞箱（半宽 0.3、高 1.8）重叠 */
    public boolean occupied(Vec3 cell, double stand) {
        double cx = Math.floor(cell.x()) + 0.5, cz = Math.floor(cell.z()) + 0.5;
        for (Vec3 b : bodies)
            if (Math.abs(b.x() - cx) < 0.8 && Math.abs(b.z() - cz) < 0.8 && b.y() < stand + 1.8 && b.y() + 1.8 > stand) return true;
        return false;
    }

    /** W3-4：洞口 exit（脚、头两格空、下面落差 drop）、它前一格 lip、从起点走过去要挖的方块（宿主的方块对象） */
    public record Mouth(Vec3 lip, Vec3 exit, java.util.List<Object> dig, double drop) {}

    /** 改地形路的组成：走路部分的纯 tick、横搭 / 阶梯块数、垫高块数、挖的格数、脚下悬空放的块数 */
    public record EditPlan(double walkTicks, int bridged, int pillared, int mined, double exposed) {}

    /** 各手段关键原子的档（tier.*，0–3） */
    public record Tiers(double place, double dig, double pearl, double glide, double firework, double wind) {
        public static final Tiers TOP = new Tiers(3, 3, 3, 3, 3, 3);
    }

    public double horiz() {
        return goal.sub(from).horizontalLength();
    }

    public double dy() {
        return goal.y() - from.y();
    }
}
