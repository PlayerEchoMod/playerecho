package io.github.noncontextual.playerecho.brain.skill.idle;

import io.github.noncontextual.playerecho.brain.control.AimModel;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AC-COMP-1 ③b（AI 助手 10-31 从 GameTest 搬到单元，按事件计）：行军环顾按 glanceFit 收过的上限甩过去，
 * 每次环顾（看路 → 偏角、站住 20 tick）实际朝向偏离看路的最大值 ≤ MAX_OFFSET + 5 的事件占比 ≥ 99.9%。
 * 偏角按 ComposeDrive 的抽法：N(0, yawSd) 截到 glanceMax，yawSd 按 styles.json compose.march.yawSd 的每兵分布 U[15, 35]。
 * 走 AimModel.step（steady，看固定方向）原样的计划、终点误差与量化；aim.speed 1、灵敏度 0.45（习惯中位）。每档 10,000 次。
 * 另照报每次都甩到上限本身的最坏情形（glanceFit 按 z 3.09 = 单次 99.9% 收，最坏情形落在线附近是设计如此，不判）
 */
class ComposeGlanceCalibrationTest {
    @Test
    void glanceEventsStayWithinMaxOffsetPlusFive() throws Exception {
        ContentRegistry reg = ContentRegistry.load(ContentRegistry.classpath());
        var aim = reg.skill("aim");
        JsonObject b = aim.json.getAsJsonObject("base");
        StringBuilder report = new StringBuilder();
        for (int tier = 1; tier <= 3; tier++) {
            ProfParams t = aim.tier(String.valueOf(tier));
            double over = b.get("over").getAsDouble(), sdAlong = t.num("sdAlong", 0.15), floor = t.num("floor", 2.5);
            double max = ComposeDrive.MAX_OFFSET[tier], target = ComposeDrive.glanceFit(max, over, sdAlong, floor);
            int ok = 0, okWorst = 0, n = 10_000;
            Rng draw = Rng.seeded(77L + tier);
            for (int e = 0; e < 2 * n; e++) {
                boolean worstCase = e >= n;
                double sd = 15 + 20 * draw.nextDouble();
                double off = worstCase ? (e % 2 == 0 ? target : -target) : Math.max(-target, Math.min(target, draw.nextGaussian() * sd));
                AimModel m = new AimModel(new AimModel.Params(t.num("a", 1), t.num("b", 1.6), b.get("w").getAsDouble(), over,
                        sdAlong, t.num("sdCross", .06), floor, t.num("tau", 4), t.num("ouDeg", 3), b.get("ouTheta").getAsDouble(),
                        b.get("trackGain").getAsDouble(), b.get("throwDeg").getAsDouble(), 1, AimModel.quantum(0.45)), Rng.seeded(1000L * tier + e));
                float yaw = 0, pitch = 0, worst = 0;
                for (int k = 0; k < 20; k++) {
                    float[] r = m.step(yaw, pitch, (float) off, 0, 0, true);
                    yaw = r[0];
                    pitch = r[1];
                    worst = Math.max(worst, Math.abs(yaw));
                }
                if (worst <= max + 5) {
                    if (worstCase) okWorst++;
                    else ok++;
                }
            }
            report.append(String.format(java.util.Locale.ROOT, " tier %d max %.0f glanceMax %.1f: %d/%d (always at glanceMax: %d/%d)", tier, max, target, ok, n, okWorst, n));
            assertTrue(ok >= 0.999 * n, "AC-COMP-1 3b:" + report);
        }
        System.out.println("AC-COMP-1 3b:" + report);
    }
}
