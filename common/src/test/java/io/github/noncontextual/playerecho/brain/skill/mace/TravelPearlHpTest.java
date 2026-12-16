package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.control.route.Features;
import io.github.noncontextual.playerecho.brain.control.route.RouteContext;
import io.github.noncontextual.playerecho.brain.control.route.Stock;
import io.github.noncontextual.playerecho.brain.control.route.Tuning;
import io.github.noncontextual.playerecho.brain.control.route.Candidate;
import io.github.noncontextual.playerecho.brain.control.route.MeansKind;
import io.github.noncontextual.playerecho.brain.control.route.Pearl;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 赶路珍珠的血量（作者 11-20「能不能扔取决于扔了会不会死」）：硬可行性只有 RouteParams.pearlSurvives 一处（执行层 TravelPearl.hasPearl 与选路 Pearl.available 都调它）；
 * 旧的「扔完剩 ≥ 2 HP」（descend.json pearl.minHpAfter）不再管赶路珍珠，留多少血归选路的风险项（落地伤害随血量变贵）
 */
class TravelPearlHpTest {
    static final io.github.noncontextual.playerecho.brain.data.HabitView NONE = new io.github.noncontextual.playerecho.brain.data.HabitView() {
        @Override public double num(String path, double fallback) { return fallback; }
        @Override public String str(String path, String fallback) { return fallback; }
    };

    static Snapshot withPearl(double hpAfterThrow) {
        Snapshot s = new Snapshot();
        s.inv.slots.put("minecraft:ender_pearl", 5);
        s.inv.counts.put("minecraft:ender_pearl", 4);
        s.self.hp = (float) (hpAfterThrow + Ballistics.PEARL_DAMAGE);
        return s;
    }

    @Test
    void onlyDeathForbidsTheThrow() {
        assertTrue(TravelPearl.hasPearl(withPearl(1)), "1 HP left after the throw: allowed (the old 2-HP margin is gone)");
        assertFalse(TravelPearl.hasPearl(withPearl(0)), "the throw would kill");
        assertTrue(io.github.noncontextual.playerecho.brain.control.route.RouteParams.pearlSurvives(5.5, 5));
        assertFalse(io.github.noncontextual.playerecho.brain.control.route.RouteParams.pearlSurvives(5, 5));
    }

    static Features pearl(double hp) {
        RouteContext c = new RouteContext();
        c.from = new Vec3(0.5, 64, 0.5);
        c.goal = new Vec3(20.5, 64, 0.5);
        c.stock = Stock.of(Map.of(Stock.Item.PEARL, 4), false);
        c.hp = hp;
        Pearl m = new Pearl();
        return m.available(c) ? m.estimate(Candidate.of(MeansKind.PEARL, new Vec3(18.5, 64, 0.5), "land0", 18), c) : Features.NONE;
    }

    @Test
    void riskRisesAsHealthDrops() {
        double full = pearl(20).R(), half = pearl(10).R(), low = pearl(6).R();
        double base = Tuning.get().m("pearlHp") * Tuning.get().m("hpTicks");
        assertTrue(full >= base && full < base + 5, "full health keeps the routeScore initial value: " + full);
        assertTrue(half > full && low > half, "costlier with less health: " + full + " < " + half + " < " + low);
        assertFalse(pearl(5).feasible(), "5 HP: the throw kills, not a candidate");
    }
}
