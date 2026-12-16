package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.move.Navigator;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

import net.minecraft.world.phys.Vec3;

/** fix-designs R5-6 / AC-COMP-1：看路不需要精确朝向的判据，直走分支按它给许可（原先只在路径步骤里给，直走从不给） */
class MarchLookFreeTest {
    /** 直走分支的传法：平走、直路长 = min(离目的地, 8) */
    private static boolean direct(double d, boolean narrow, boolean grounded, boolean airOk) {
        return Navigator.marchLookFree(true, narrow, Math.min(d, 8), grounded, airOk, 0, 0, new Vec3(d, 64, 0), 0);
    }

    @Test void directWalkGrantsWhenConditionsHold() {
        assertTrue(direct(6, false, true, false), "直走、离目的地 6 格、在地上");
        assertTrue(direct(20, false, true, false), "远处目的地：直路按 8 格算");
        assertTrue(direct(6, false, false, true), "档 3 连跳腾空段也算");
    }

    @Test void directWalkWithholdsOtherwise() {
        assertFalse(direct(2.5, false, true, false), "离目的地 ≤ 3 格");
        assertFalse(direct(3, false, true, false), "正好 3 格不算（> 3）");
        assertFalse(direct(6, true, true, false), "单列 / 窄处");
        assertFalse(direct(6, false, false, false), "腾空且不是档 3");
    }

    @Test void pathStepsKeepTheirRule() {
        Vec3 far = new Vec3(10, 64, 0);
        assertTrue(Navigator.marchLookFree(true, false, 3, true, false, 0, 0, far, 0), "直路正好 3 格");
        assertFalse(Navigator.marchLookFree(true, false, 2, true, false, 0, 0, far, 0), "直路 < 3 格");
        assertFalse(Navigator.marchLookFree(false, false, 8, true, false, 0, 0, far, 0), "跳 / 潜行 / 往下走");
        assertFalse(Navigator.marchLookFree(true, false, 8, true, false, 0, 0, null, 0), "没有目的地");
    }

    /** R6-8：当前朝向偏离路向 ≤ 67.5° 才给（与 AC-COMP-1 ③a 同阈值） */
    @Test void deviationFromPathWithholds() {
        Vec3 far = new Vec3(10, 64, 0);
        assertTrue(Navigator.marchLookFree(true, false, 8, true, false, 0, 0, far, 67.5), "偏 67.5° 正好给");
        assertFalse(Navigator.marchLookFree(true, false, 8, true, false, 0, 0, far, 68), "偏 68° 收回，身体先转向行进方向");
        assertFalse(Navigator.marchLookFree(true, false, 8, true, false, 0, 0, far, 180), "弩兵松手掉头：路在身后");
    }

    /** R6-8 × R6-4：许可连着给、路向自对齐以来没转过 20° 时偏离不收回（行军倒走是身体自己转开）；路一转就按偏离收回 */
    @Test void holdOnlyWhileThePathStaysPut() {
        assertTrue(Navigator.holdLookFree(true, 90, 90), "路向没动");
        assertTrue(Navigator.holdLookFree(true, 100, 90), "路向转 10°");
        assertTrue(Navigator.holdLookFree(true, -170, 170), "跨 ±180 转 20°");
        assertFalse(Navigator.holdLookFree(true, 115, 90), "路向转 25°（首领折返）");
        assertFalse(Navigator.holdLookFree(true, -90, 90), "路向翻 180°（弩兵松手后回首领身边）");
        assertFalse(Navigator.holdLookFree(false, 90, 90), "上一 tick 没给许可：要按偏离重新判");
    }
}
