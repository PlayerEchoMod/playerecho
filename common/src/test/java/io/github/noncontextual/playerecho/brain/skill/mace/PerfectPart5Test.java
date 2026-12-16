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

    /** 从目标脚上方 h0 格、vy0 竖直俯冲，档 3 决定切甲的 tick：返回 {决定时高度, 换上胸甲那一 tick 的脚高 a1, 出锤那一 tick 的脚高 a2}（输入在下一 tick 开头执行） */
    static double[] tier3Swap(double h0, double vy0) {
        double h = h0, vy = vy0;
        for (int k = 0; k < 40 && h > 0; k++) {
            if (ElytraTiming.terminalSwap(3, h, 0.5, vy, 1.5, -1.5, 2.1)) {
                double v1 = Ballistics.nextFallVy(vy);
                return new double[]{h, h + vy, h + vy + v1};
            }
            h += vy;
            vy = Math.max(vy - 0.1, -1.76);
        }
        return null;
    }

    /**
     * AC-ELY-2 ①：档 3 在头顶、vy −1.6 ~ −1.76 的竖直俯冲里：出锤那一 tick 脚高 a2 ∈ [0.5, 2.4]（下限 = 还没着地来得及出手；一步跨过 [0.5, 1.5] 时取上面那一 tick，上限 = 0.5 + 一步）；
     * 换上胸甲那一 tick 脚高 a1 ∈ [1.35, 4.2]（作者好区间 1.35–3.6 命中 0.83、3.6 以上 6 / 9；作者切锤 tick 0.00 / 0.65 / 1.83）
     */
    @Test void acEly2Tier3SwapInOwnerWindow() {
        Rng rng = Rng.seeded(7);
        for (int i = 0; i < 500; i++) {
            double h0 = 8 + 8 * rng.nextDouble(), vy = -1.6 - 0.16 * rng.nextDouble();
            double[] r = tier3Swap(h0, vy);
            assertNotNull(r, "never swapped from " + h0);
            assertTrue(r[2] >= 0.5 && r[2] <= 2.4, "mace-click height " + r[2] + " (decided at " + r[0] + ")");
            assertTrue(r[1] >= 1.35 && r[1] <= 4.2, "chest-on height " + r[1]);
        }
    }

    /** AC-ELY-2 ②：不在头顶（水平 > terminalR）或下落太慢（vy > terminalVy）不切；档 2 按抽到的切甲高度 */
    @Test void acEly2GatesAndTier2Height() {
        assertFalse(ElytraTiming.terminalSwap(3, 2.0, 1.6, -1.7, 1.5, -1.5, 2.1), "too far horizontally");
        assertFalse(ElytraTiming.terminalSwap(3, 2.0, 0.5, -1.2, 1.5, -1.5, 2.1), "falling too slowly");
        assertTrue(ElytraTiming.terminalSwap(2, 2.9, 0.5, -1.7, 2.0, -1.34, 3.0), "tier 2 at its drawn height");
        assertFalse(ElytraTiming.terminalSwap(2, 5.0, 0.5, -1.7, 2.0, -1.34, 3.0), "tier 2 above its drawn height");
    }

    /** AC-ELY-2 ③：档表 = 作者（档 2 漏切 0.19 = 六录像合并 30 / 157、窗口 vy ≤ −1.34、水平 ≤ 2.0）、档 3 漏切 0、档 1 0.35 */
    @Test void acEly2TierTable() {
        assertEquals(0.19, tiers.at(2).num("armorSwap.missChest", -1), 1e-9);
        assertEquals(0.0, tiers.at(3).num("armorSwap.missChest", -1), 1e-9);
        assertEquals(0.35, tiers.at(1).num("armorSwap.missChest", -1), 1e-9);
        assertEquals(-1.34, tiers.at(2).num("armorSwap.terminalVy", 0), 1e-9);
        assertEquals(1.5, tiers.at(3).num("armorSwap.terminalR", 0), 1e-9);
        assertEquals(2.0, tiers.at(2).num("armorSwap.terminalR", 0), 1e-9);
    }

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
