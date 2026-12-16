package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AC-B1-20（b1fix，docs/SKILLS.md §3.7.3 出手时机）：该出手时服务端准星不在碰撞箱上也按兵自己看到的偏差出手——
 * 偏差 ≤ 对手角半径立即出手；≤ 40° 等完本次耐心（1–3 tick）出手；&gt; 40° 一直等。0.4.0 的出手技能只认 crosshair，准星漂在目标外时一直等。
 * 另：出手视角带视觉修正容差（Aim.tolDeg &gt; 0）。
 */
class AimedClickTest {
    /** 走 AimModel 的兵：AimModel 的白噪声宽度为 0 */
    static final ProfParams AIM = ContentRegistry.get().skill("aim").tier("1");

    private static Fix fix(float yaw) {
        Fix f = new Fix();
        f.snap.self.eye = new Vec3(0, 1.62, 0);
        f.snap.self.yaw = yaw;
        f.target().crosshair = false;
        return f;
    }

    /** 冷却满的 PlainHit：返回第几 tick 出手（从 1 起），maxTicks 内没出手为 −1 */
    private static int clickTick(Fix f, int maxTicks) {
        PlainHit h = new PlainHit(AIM);
        SkillRun r = h.start(f.ctx(Fix.NONE));
        for (int t = 1; t <= maxTicks; t++) {
            Status st = h.tick(r, f.ctx(Fix.NONE), f);
            if (st == Status.SUCCESS) {
                assertEquals(Button.CLICK, f.get(Channel.MOUSE_L));
                return t;
            }
            f.next();
        }
        return -1;
    }

    @Test
    void clicksWhenItLooksOnTargetEvenIfServerCrosshairIsOff() {
        assertEquals(1, clickTick(fix(0), 10), "偏差约 0°：立即出手");
    }

    @Test
    void clicksAfterPatienceWhenRoughlyOnTarget() {
        for (long seed = 0; seed < 40; seed++) {
            Fix f = fix(15);
            f.rng = Rng.seeded(seed);
            int t = clickTick(f, 20);
            assertTrue(t >= MeleeSkill.PATIENCE_LO + 1 && t <= MeleeSkill.PATIENCE_HI + 1, "偏差 15°：等完耐心才出手，第 " + t + " tick");
        }
    }

    @Test
    void waitsWhenFarOff() {
        assertEquals(-1, clickTick(fix(60), 30), "偏差 60° > 40°：不出手");
    }

    @Test
    void clickLookCarriesVisualCorrectionTolerance() {
        Fix f = fix(0);
        PlainHit h = new PlainHit(AIM);
        SkillRun r = h.start(f.ctx(Fix.NONE));
        h.tick(r, f.ctx(Fix.NONE), f);
        Aim a = (Aim) f.get(Channel.LOOK);
        assertEquals(Math.toDegrees(Math.atan2(0.3, 2.5)), a.tolDeg(), 0.05, "容差 = 2.5 格处碰撞箱半宽的角半径");
        assertFalse(a.steady());
    }

    /**
     * F6c（AC-AIM-TRACK-1 ⑤）：容差路按兵看到的碰撞箱判。对手偏在右前（脚下 x 0.6、z 2.5），瞄点在箱子靠近自己的角上（0.4, 2.3，偏航约 −9.9°，
     * 箱子相对瞄点的偏航范围约 [−12.4°, +3.8°]，角半径约 6.7°）：准星在瞄点外侧 5.5°（圆内、箱子外）不再立即出手，按耐心等；在瞄点内侧 9°（圆外、箱子上）立即出手
     */
    @Test
    void tolerancePathUsesTheBoxNotACircleAroundTheEdgePoint() {
        double aimYaw = Math.toDegrees(Math.atan2(-0.4, 2.3));
        Fix outside = sideFix((float) (aimYaw + 5.5));
        assertTrue(clickTick(outside, 10) > 1, "圆内、箱子外：不立即出手");
        Fix inside = sideFix((float) (aimYaw - 9));
        assertEquals(1, clickTick(inside, 10), "圆外、箱子上：立即出手");
    }

    /**
     * design/sword_edge.md §2（aim 档表 blindClick）：tier.aim 档 3 只认准星——看着在箱子上（容差路）、等完耐心都不点，准星标志一到就点；
     * 档 2 与小数档 2.9（门控取整数档）照旧
     */
    @Test
    void tierThreeClicksOnlyWithTheCrosshair() {
        Fix on = fix(0);
        on.habits.nums.put("tier.aim", 3.0);
        assertEquals(-1, clickTick(on, 10), "档 3、偏差约 0° 但准星标志不在：不点");
        Fix rough = fix(15);
        rough.habits.nums.put("tier.aim", 3.0);
        assertEquals(-1, clickTick(rough, 10), "档 3、偏差 15°：耐心路也不点");
        Fix xh = fix(0);
        xh.habits.nums.put("tier.aim", 3.0);
        xh.target().crosshair = true;
        assertEquals(1, clickTick(xh, 10), "档 3、准星在：立即出手");
        for (double tier : new double[]{2.0, 2.9}) {
            Fix two = fix(0);
            two.habits.nums.put("tier.aim", tier);
            assertEquals(1, clickTick(two, 10), "档 " + tier + "：容差路照旧");
        }
    }

    private static Fix sideFix(float yaw) {
        Fix f = fix(yaw);
        f.target().pos = new Vec3(0.6, 0, 2.5);
        f.target().eye = new Vec3(0.6, 1.62, 2.5);
        f.target().dist = Math.hypot(0.6, 2.5);
        return f;
    }
}
