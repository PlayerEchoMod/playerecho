package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.assign.GaitDraw;
import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

/** 0.8.0 part 5：AC-ELY-2（鞘翅第二段切甲）、AC-PRED-1（预判）、AC-AIREAT-1（滑翔吃的习惯） */
class PerfectPart5Test {
    final TierTable tiers = t -> ContentRegistry.get().skill("mace").tier(String.valueOf(t));

    /** AC-PRED-1：档 3 对腾空目标按原版空中阻力 / 重力推（落回平地不穿地），档 2 与原写法（匀速外推）逐位相同 */
    @Test void acPred1Ahead() {
        Snapshot s = new Snapshot();
        s.mace.groundY = 0;
        var e = new Snapshot.EnemyView();
        e.pos = new Vec3(0, 1, 0);
        e.estVel = new Vec3(0.3, 0.42, 0);
        e.onGround = false;
        s.predictTier = 2;
        Vec3 legacy = e.pos.add(e.lead().scale(8));
        assertEquals(legacy, MaceKit.ahead(s, e, 8));
        s.predictTier = 3;
        double x = 0, y = 1, vx = 0.3, vy = 0.42;
        for (int i = 0; i < 8; i++) {
            x += vx;
            y = Math.max(0, y + vy);
            vx *= 0.91;
            vy = y <= 0 ? 0 : (vy - 0.08) * 0.98;
        }
        Vec3 p = MaceKit.ahead(s, e, 8);
        assertEquals(x, p.x(), 1e-9);
        assertEquals(y, p.y(), 1e-9);
        assertTrue(p.y() >= 0);
        Vec3 far = MaceKit.ahead(s, e, 40);
        assertEquals(0, far.y(), 1e-9, "a jump lands back on the floor");
        assertTrue(far.x() < 0.3 / 0.09 + 1e-9, "air drag bounds the horizontal travel");
        e.onGround = true;
        assertEquals(e.pos.add(new Vec3(0.3, 0, 0).scale(15)), MaceKit.ahead(s, e, 40), "ground: constant velocity, 15-tick cap");
        assertEquals(10.0, MaceKit.horizon(new Snapshot(), 25), 1e-9);
    }

    /** AC-AIREAT-1：airEat.glide 在 GaitDraw 末尾按 Beta(8, 2) 抽（均值 0.8 ± 0.02，≥ 0.5 的兵 ≥ 95%），此前的习惯逐项不变 */
    @Test void acAirEat1HabitDistribution() {
        var legacy = ContentRegistry.get().unit("null", null);
        JsonObject without = legacy.habitTree().deepCopy();
        without.getAsJsonObject("airEat").remove("draw");
        int n = 2000, high = 0;
        double sum = 0;
        for (int seed = 0; seed < n; seed++) {
            var with = GaitDraw.draw(new HabitDraw.Result(legacy.withHabits(legacy.habitTree()), Map.of(), Map.of()), Rng.seeded(seed));
            var base = GaitDraw.draw(new HabitDraw.Result(legacy.withHabits(without), Map.of(), Map.of()), Rng.seeded(seed));
            Map<String, Double> rest = new TreeMap<>(with.drawn());
            double g = rest.remove("airEat.glide");
            // chainDive（同批）排在 airEat 后面，去掉 airEat 的抽签时它挪位，不比较
            Map<String, Double> baseRest = new TreeMap<>(base.drawn());
            rest.remove("chainDive.directH");
            baseRest.remove("chainDive.directH");
            // 0.8.0 part 7 的 maceDef / drift 也排在后面，同理
            rest.keySet().removeIf(k -> k.startsWith("maceDef.") || k.startsWith("drift.") || k.startsWith("bridgeLadder.") || k.startsWith("compose.") || k.startsWith("shield.rhythm.") || k.startsWith("buildYield.") || k.startsWith("portalFollow.") || k.startsWith("free.") || k.startsWith("realism.") || k.startsWith("idle.shield"));
            baseRest.keySet().removeIf(k -> k.startsWith("maceDef.") || k.startsWith("drift.") || k.startsWith("bridgeLadder.") || k.startsWith("compose.") || k.startsWith("shield.rhythm.") || k.startsWith("buildYield.") || k.startsWith("portalFollow.") || k.startsWith("free.") || k.startsWith("realism.") || k.startsWith("idle.shield"));
            assertEquals(baseRest, rest, "seed " + seed);
            assertTrue(g > 0 && g < 1);
            sum += g;
            if (g >= 0.5) high++;
        }
        assertEquals(0.8, sum / n, 0.02);
        assertTrue(high >= 0.95 * n, "share >= 0.5: " + high);
    }
}
