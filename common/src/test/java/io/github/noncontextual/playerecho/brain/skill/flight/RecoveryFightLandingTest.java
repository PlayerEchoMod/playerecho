package io.github.noncontextual.playerecho.brain.skill.flight;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.mace.MaceSkillsTest;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * AC-MACE-MIRROR-1 F-A（docs/design/mace_mirror.md §5）：打斗中的落地保护按「快落到它旁边」做。
 * 改前（评测台磁带 base1）：零摔伤滑翔要在 10 格高拉起再以 −0.19 格 / tick 沉 50–100 tick，落点在 25 格外，僵持 tick 的 41–45% 是这一段。
 */
class RecoveryFightLandingTest {

    /** 离地 h、穿没穿鞘翅、保护点数、血量；目标在脚下水平 hd 格处的地面上、看得见；需要 = 打 */
    private static MaceSkillsTest fixture(double h, boolean wearing, double protection, float hp, double hd) {
        var f = new MaceSkillsTest();
        f.s.need = Need.FIGHT;
        f.s.self.onGround = false;f.s.self.hp = hp;
        f.s.self.pos = new Vec3(0, 60 + h, 0);f.s.self.eye = new Vec3(0, 60 + h + 1.62, 0);
        f.s.self.gliding = wearing;f.s.self.vel = wearing ? new Vec3(.6, -.19, 0) : new Vec3(0, -.3, 0);f.s.self.fallDistance = wearing ? 1 : 0;
        f.s.mace.wearingElytra = wearing;f.s.mace.elytraHotbar = wearing ? -1 : 5;f.s.mace.chestHotbar = wearing ? 5 : -1;
        f.s.mace.groundY = 60;f.s.mace.protection = protection;f.s.descend.aheadBlocked = false;
        var t = f.s.target();t.pos = new Vec3(hd, 60, 0);t.eye = new Vec3(hd, 61.62, 0);t.visible = true;t.inReach = false;t.crosshair = false;
        t.dist = Math.hypot(hd, h);
        return f;
    }

    private static double lookPitch(MaceSkillsTest f) {
        var aim = (Aim) f.out.stream().filter(i -> i.has(Channel.LOOK)).reduce((a, b) -> b).orElseThrow().get(Channel.LOOK);
        var d = aim.at().sub(f.s.self.eye);
        return Ballistics.pitchTo(d.x(), d.y(), d.z());
    }

    @Test void chestSwapAtAnEdgeRechecksTheDropBeforeReopeningWings() {
        for (double h : new double[]{1, 3, 20, Double.NaN}) {
            var f = fixture(0, true, 0, 20, 5);
            var s = f.s;
            var rec = new Recovery(f.tiers);
            s.self.onGround = true;
            s.self.gliding = false;
            s.self.fallDistance = 0;
            s.mace.wind = -1;
            s.inv.cursorEmpty = true;
            assertEquals(Recovery.Method.ELYTRA, rec.begin(f.ctx, 1));
            assertFalse(rec.tick(f.owner(), f.ctx, f.out::add));
            // 第一次见到换甲结果时，脚下已换成较低的一格。
            s.mace.wearingElytra = false;
            s.mace.elytraHotbar = 5;
            s.mace.chestHotbar = -1;
            s.self.onGround = false;
            s.self.vel = new Vec3(0, -.08, 0);
            s.mace.groundY = 60 - h;
            f.out.clear();
            for (int i = 0; i < 3; i++) {
                s.tick++;
                assertFalse(rec.tick(f.owner(), f.ctx, f.out::add), "still airborne");
            }
            assertEquals(h > 3 || Double.isNaN(h),
                    f.out.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.CLICK), "drop=" + h);
            s.self.onGround = true;
            assertTrue(rec.tick(f.owner(), f.ctx, f.out::add));
        }
    }

    @Test void aSmallDropInAFightDoesNotPutOnTheElytra() {
        // 12 格、保护 20 点（Prot IV ×4 + FF IV 封顶）：摔伤 floor(12 − 3) × 0.2 = 1.8 ≤ 0.25 × 20
        var f = fixture(12, false, 20, 20, 2);
        assertNotEquals(Recovery.Method.ELYTRA, new Recovery(f.tiers).begin(f.ctx, 1));
    }

    @Test void outsideAFightTheElytraLandingIsUnchanged() {
        var f = fixture(12, false, 20, 20, 2);f.s.need = Need.HEAL;
        assertEquals(Recovery.Method.ELYTRA, new Recovery(f.tiers).begin(f.ctx, 1), "escaping keeps the zero-damage glide");
        var g = fixture(12, false, 20, 20, 2);g.s.target().visible = false;
        assertEquals(Recovery.Method.ELYTRA, new Recovery(g.tiers).begin(g.ctx, 1), "no visible target keeps the zero-damage glide");
    }

    /** SPAR9（mace_chain_1223）：打斗中摔不死、摔伤比一颗风弹贵时用风弹落地；摔伤更便宜或没有风弹就滑 */
    @Test void aLargeDropInAFightWeighsTheWindChargeAgainstTheDamage() {
        // 残血 6：摔伤 1.8 > 0.25 × 6
        var f = fixture(12, false, 20, 6, 2);
        assertEquals(Recovery.Method.ELYTRA, new Recovery(f.tiers).begin(f.ctx, 1));
        // 没保护：12 格摔 9 > 5
        var g = fixture(12, false, 0, 20, 2);
        assertEquals(Recovery.Method.WIND, new Recovery(g.tiers).begin(g.ctx, 1));
        g.s.mace.wind = -1;
        assertEquals(Recovery.Method.ELYTRA, new Recovery(g.tiers).begin(g.ctx, 1));
    }

    @Test void gliding20HighInAFightDivesAtTheTarget() {
        // 改前这一状态（vy −0.19、俯仰 15°）就是沉 100 tick 的悬停：现在顺着视线朝它滑下去
        var f = fixture(20, true, 20, 20, 6);
        var rec = new Recovery(f.tiers);assertEquals(Recovery.Method.ELYTRA, rec.begin(f.ctx, 1));
        rec.tick(f.owner(), f.ctx, f.out::add);
        double line = Math.toDegrees(Math.atan2(20 + 1.62 - 1, 6));
        assertEquals(line, lookPitch(f), 3, "looks down the line to the target");
        assertTrue(lookPitch(f) > Ballistics.SETTLE_PITCH + 20);
    }

    @Test void gliding20HighFarAwayStillHeadsAtTheTargetNotAFixedTwelveBlocks() {
        // 120 格外：视线俯角 atan(20.62 / 120) ≈ 9.8°，夹到 15°
        var f = fixture(20, true, 20, 20, 120);
        var rec = new Recovery(f.tiers);rec.begin(f.ctx, 1);rec.tick(f.owner(), f.ctx, f.out::add);
        assertEquals(Recovery.FIGHT_PITCH_MIN, lookPitch(f), 1, "shallow line clamps to the minimum dive");
        var aim = (Aim) f.out.stream().filter(i -> i.has(Channel.LOOK)).reduce((a, b) -> b).orElseThrow().get(Channel.LOOK);
        assertTrue(aim.at().x() > f.s.self.eye.x(), "heading +x toward the target");
    }

    @Test void airToAirDescendsInsteadOfHoveringAtFifteenDegrees() {
        // fix1 磁带：两名对飞、它比我高 1–6 格，按视线夹到 15° 就是 −0.19 格 / tick 的悬停
        var f = fixture(12, true, 20, 20, 16);
        var t = f.s.target();t.pos = new Vec3(16, 75, 0);t.eye = new Vec3(16, 76.62, 0);t.onGround = false;
        var rec = new Recovery(f.tiers);rec.begin(f.ctx, 1);rec.tick(f.owner(), f.ctx, f.out::add);
        assertEquals(Recovery.FIGHT_PITCH_DESCEND, lookPitch(f), 1);
    }

    @Test void lowHealthGlidingUsesTheZeroDamagePlanner() {
        var f = fixture(20, true, 20, 4, 6);
        var rec = new Recovery(f.tiers);rec.begin(f.ctx, 1);rec.tick(f.owner(), f.ctx, f.out::add);
        double line = Math.toDegrees(Math.atan2(20 + 1.62 - 1, 6));
        assertTrue(Math.abs(lookPitch(f) - line) > 3, "no fight dive at 4 HP: " + lookPitch(f));
    }

    @Test void lostSightDuringFightGlidesBackTowardLastTargetInsteadOfDriftingAway() {
        var f = fixture(18, true, 20, 20, 10);
        f.s.self.yaw = 90; // 背对 +x 方向
        var rec = new Recovery(f.tiers);
        assertEquals(Recovery.Method.ELYTRA, rec.begin(f.ctx, 1));
        // 突然失视且目标从快照消失（敌对重锤手无首领/锚点）
        f.s.targets.clear();
        f.out.clear();
        rec.tick(f.owner(), f.ctx, f.out::add);
        var aim = (Aim) f.out.stream().filter(i -> i.has(Channel.LOOK)).reduce((a, b) -> b).orElseThrow().get(Channel.LOOK);
        assertTrue(aim.at().x() > f.s.self.eye.x(), "失视后应朝最后目标方向 (+x) 折返，而非沿当前朝向直线飞走");
        assertEquals(Recovery.FIGHT_PITCH_DESCEND, lookPitch(f), 1.5, "战斗失视且血量允许时应陡降尽快落地寻人");
    }
}
