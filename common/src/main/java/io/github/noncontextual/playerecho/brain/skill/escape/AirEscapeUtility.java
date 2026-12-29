package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.HealingFood;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.NeedLayer;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.style.Displacement;
import io.github.noncontextual.playerecho.brain.skill.style.FlightCourse;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;

import java.util.function.Supplier;

/** 滑翔逃生路上隔几 tick 重看一次：接着飞、换方向、俯仰、再放一枚烟花、扔珍珠，同一个分数比；差不到一档平手就不改 */
public final class AirEscapeUtility {
    /** 没有推力时的俯仰：再抬就掉速 */
    static final double SOAR = 10;
    private static final double[] PITCHES = {-55, -35, AirEscape.CRUISE, SOAR, 32};

    /** pearl 非空 = 扔它；rocket = 朝这个方向再放一枚 */
    public record Directive(double yaw, double pitch, boolean rocket, PearlPlan.Pick pearl, double utility) {}

    private AirEscapeUtility() {}

    /**
     * leg = 现在这一段（COAST，或者正要放的那枚烟花）；rocket = 还能再放的一枚，没有为 null；
     * pearl 只在飞哪条线都还要挨打时才问（要查落点）
     */
    static Directive evaluate(Snapshot s, double yaw, double pitch, Displacement.Launch leg, Displacement.Launch rocket,
                              Supplier<PearlPlan.Pick> pearl) {
        var courses = new FlightCourse(s);
        double band = NeedLayer.Table.get().tieBand();
        var pick = courses.line(leg, yaw, pitch);
        var turn = courses.best(leg, yaw, pitch);
        if (turn.value() > pick.value() + band) pick = turn;
        var level = pick;
        for (double p : PITCHES) {
            if (p > SOAR && s.buff.lavaBelow) continue;
            var line = courses.line(leg, level.yaw(), p);
            if (line.value() > Math.max(pick.value(), level.value() + band)) pick = line;
        }
        // 再放烟花、扔珍珠都要用手：正吃着的那一口就丢了
        double meal = s.self.usingItem && s.self.activeConsumable ? HealingFood.mealValue(s, NeedValue.H) : 0;
        var best = new Directive(pick.yaw(), pick.pitch(), false, null, pick.value());
        if (rocket != null) {
            var again = courses.best(rocket, pick.yaw(), AirEscape.CRUISE);
            if (again.value() - meal > best.utility) best = new Directive(again.yaw(), again.pitch(), true, null, again.value() - meal);
        }
        if (best.utility < -band) {
            var landing = pearl.get();
            if (landing != null) {
                double value = courses.thrown(landing.landing(), landing.ticks(), ItemIds.PEARL) - meal;
                if (value > best.utility) return new Directive(landing.yaw(), landing.pitch(), false, landing, value);
            }
        }
        return best;
    }
}
