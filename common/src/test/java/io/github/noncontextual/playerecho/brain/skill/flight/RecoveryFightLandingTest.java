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
            assertEquals(Recovery.Method.ELYTRA, rec.begin(f.ctx));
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
        // 6 格、保护 20 点：摔 3 × 0.2 = 0.6，穿一次鞘翅少打的比这多
        var f = fixture(6, false, 20, 20, 2);
        f.s.inv.bestMeleeDmg = 10;
        assertNotEquals(Recovery.Method.ELYTRA, new Recovery(f.tiers).begin(f.ctx));
    }

    /** 直接落、风弹、鞘翅一起比：摔得疼、有风弹用风弹；只剩鞘翅就滑；剩下的血越少越不肯摔 */
    @Test void theLandingIsPickedByWhatIsLeftAfterIt() {
        var g = fixture(12, false, 0, 20, 2);
        g.s.inv.counts.put(io.github.noncontextual.playerecho.brain.core.ItemIds.WIND, 16);
        assertEquals(Recovery.Method.WIND, new Recovery(g.tiers).begin(g.ctx));
        g.s.mace.wind = -1;
        assertEquals(Recovery.Method.ELYTRA, new Recovery(g.tiers).begin(g.ctx));
        var low = fixture(12, false, 0, 6, 2);
        low.s.mace.wind = -1;
        assertEquals(Recovery.Method.ELYTRA, new Recovery(low.tiers).begin(low.ctx), "a deadly drop is never taken");
    }

    /** 砸中就不摔：砸得中的时候直接落最好，手不去拿别的 */
    @Test void aSmashOnTheWayDownIsWorthMoreThanASoftLanding() {
        var f = fixture(12, false, 0, 20, 1);
        var plain = new Landing(f.s, 12, 9, null, Landing.Swing.NONE);
        var smash = new Landing(f.s, 12, 9, null, new Landing.Swing(0.9, 18));
        var wind = new Landing.Way(1, 0, plain.down, null, 0.5);
        assertTrue(plain.value(wind) > plain.drop);
        assertTrue(smash.value(wind) < smash.drop);
    }

    /** 去的方向有堵墙：换个方向滑，不拿头撞；墙在落点后面就照样直飞 */
    @Test void aGlideTurnsAwayFromAWallItWouldHit() {
        double open = glide(null), far = glide(new double[]{40, 40, 40, 40, 40, 40, 40, 40}), near = glide(new double[]{6, 9, 60, 60, 60, 60, 60, 9});
        assertEquals(0, open, 1e-6);
        assertEquals(open, far, 1e-6);
        assertTrue(Math.abs(near) >= 45, "still heading into the wall: " + near);
    }

    private static double glide(double[] walls) {
        var f = fixture(12, true, 1.2, 20, 2);
        f.s.self.vel = new Vec3(0, -.4, 1.2);
        f.s.self.yaw = 0;
        f.s.need = Need.FIGHT;
        f.s.targets.getFirst().pos = f.s.self.pos.add(new Vec3(0, -12, 24));
        f.s.descend.walls = walls;
        return io.github.noncontextual.playerecho.brain.core.Angles.wrap(new Landing(f.s, 12, 10, null, Landing.Swing.NONE).glide(0, null).yaw());
    }

    /** 锤空之后：黑客当场换软着陆，普通兵没反应过来就一路砸到地面 */
    @Test void onlyAFastHandSavesItselfAfterAMissedSmash() {
        for (int react : new int[]{0, 4}) {
            var f = fixture(5, false, 0, 20, 2);
            f.s.self.vel = new Vec3(0, -1.6, 0);
            var hands = new Hands(1, Recovery.Method.WIND);
            hands.react = react;
            var rec = new Recovery(f.tiers).chooser(hands);
            assertFalse(rec.afterMiss(f.ctx, false), "still a smash");
            boolean saved = false;
            for (int t = 0; t < 3 && !saved; t++, f.s.tick++) saved = rec.afterMiss(f.ctx, true);
            assertEquals(react == 0, saved, "react " + react);
        }
    }

    /** 失足自救说水桶、方块、珍珠更好：这边立刻放手 */
    @Test void aBetterWayElsewhereEndsTheRecovery() {
        var f = fixture(12, false, 0, 20, 2);
        var rec = new Recovery(f.tiers).chooser(new Hands(0, Recovery.Method.OTHER));
        assertEquals(Recovery.Method.OTHER, rec.begin(f.ctx));
        assertTrue(rec.tick(f.owner(), f.ctx, f.out::add));
        assertTrue(f.out.isEmpty());
    }

    /** 失足自救那一侧：接得住的把握固定，记下交过去的物品 */
    private static final class Hands implements Recovery.Chooser {
        final double odds;
        final Recovery.Method best;
        String taken;
        int react;

        Hands(double odds, Recovery.Method best) {
            this.odds = odds;
            this.best = best;
        }

        @Override public Recovery.Method best(io.github.noncontextual.playerecho.brain.skill.SkillContext c) { return best; }
        @Override public double odds(io.github.noncontextual.playerecho.brain.skill.SkillContext c, String item, FallModel.Cushion cushion, double vy) { return odds; }
        @Override public int react(io.github.noncontextual.playerecho.brain.skill.SkillContext c) { return react; }
        @Override public Landing.Swing swing(io.github.noncontextual.playerecho.brain.skill.SkillContext c) { return Landing.Swing.NONE; }
        @Override public void take(io.github.noncontextual.playerecho.brain.skill.SkillContext c, String item) { taken = item; }
    }

    /** 俯冲到底再用手上的东西接住：没人写过这个组合，接得准就比拉起划算；接不准照样拉起。没见过的物品也一样 */
    @Test void aDiveMayEndOnAnythingThatBreaksTheFall() {
        var f = fixture(40, true, 0, 20, 6);
        f.s.inv.bestMeleeDmg = 10;
        f.s.descend.cushions.put("othermod:foam", new FallModel.Cushion(FallModel.Landing.NONE, false, false, true, false));
        var land = new Landing(f.s, 40, 20, null, Landing.Swing.NONE);
        var pull = land.glide(0, null);
        var dive = land.glide(0, (item, c, vy) -> 1);
        assertEquals("othermod:foam", dive.item());
        assertTrue(dive.worth() > pull.worth(), dive + " over " + pull);
        assertNull(land.glide(0, (item, c, vy) -> 0).item(), "no chance, no plan");
        assertTrue(hurt(f, land.glide(0, (item, c, vy) -> 0.3)) < hurt(f, dive), "an unsure hand only tries it where a miss is cheap");

        assertNull(new Landing(f.s, 40, 20, null, new Landing.Swing(0.9, 18)).glide(0, (item, c, vy) -> 1).item(), "hands stay free for a smash");

        var hands = new Hands(1, Recovery.Method.NONE);
        var rec = new Recovery(f.tiers).chooser(hands);
        rec.begin(f.ctx);
        assertFalse(rec.tick(f.owner(), f.ctx, f.out::add));
        assertNull(hands.taken, "still high");
        f.s.tick += 10;
        f.s.self.pos = new Vec3(0, 72, 0);
        f.s.self.vel = new Vec3(.4, -1.8, 0);
        f.s.self.fallDistance = 28;
        assertTrue(rec.tick(f.owner(), f.ctx, f.out::add));
        assertEquals("othermod:foam", hands.taken);
        assertTrue(rec.handsOver());
    }

    @Test void aGlideNeverHandsOffUsingAStaleCushion() {
        for (boolean stillThere : new boolean[]{true, false}) {
            var f = fixture(40, true, 0, 20, 6);
            f.s.inv.bestMeleeDmg = 10;
            f.s.descend.cushions.put("othermod:foam", new FallModel.Cushion(FallModel.Landing.NONE, false, false, true, false));
            var hands = new Hands(1, Recovery.Method.NONE);
            var rec = new Recovery(f.tiers).chooser(hands);
            rec.begin(f.ctx);
            assertFalse(rec.tick(f.owner(), f.ctx, f.out::add));
            f.s.tick++;
            f.s.self.pos = new Vec3(0, 60.89, 0);
            f.s.self.vel = new Vec3(.4, -.9, 0);
            f.s.self.fallDistance = 0;
            if (!stillThere) f.s.descend.cushions.clear();
            f.out.clear();
            assertEquals(stillThere, rec.tick(f.owner(), f.ctx, f.out::add));
            assertEquals(stillThere, rec.handsOver());
            assertEquals(stillThere ? "othermod:foam" : null, hands.taken);
            if (!stillThere) assertTrue(f.out.stream().anyMatch(i -> i.has(Channel.LOOK)));
        }
    }

    private static double hurt(MaceSkillsTest f, Landing.Line line) {
        var s = f.s;
        return Ballistics.protect(Ballistics.glide(s.self.pos.y() - 60, s.self.vel.horizontalLength(), s.self.vel.y(), s.self.fallDistance, s.self.pitch,
                line.dive(), line.flareAt(), Ballistics.FLARE_PITCH, Ballistics.SETTLE_PITCH).damage(), s.mace.protection);
    }

    private static Landing.Line line(MaceSkillsTest f) {
        return new Landing(f.s, f.s.self.pos.y() - 60, 10, null, Landing.Swing.NONE).glide(0, null);
    }

    /** 在打：低头快点下去，不在 15° 飘着；但摔伤也算进去，低血时一滴不摔 */
    @Test void aFightGlideTradesTimeForHealth() {
        var f = fixture(20, true, 20, 20, 6);
        var rec = new Recovery(f.tiers);assertEquals(Recovery.Method.ELYTRA, rec.begin(f.ctx));
        rec.tick(f.owner(), f.ctx, f.out::add);
        assertTrue(lookPitch(f) > Ballistics.SETTLE_PITCH + 20, "dives instead of hovering: " + lookPitch(f));
        var low = fixture(20, true, 0, 4, 6);
        assertEquals(0, hurt(low, line(low)), 1e-9, "at 4 HP the line has no landing damage");
        var bare = fixture(20, true, 0, 20, 6);
        assertTrue(hurt(bare, line(bare)) <= 3, "a bare landing is not a crash: " + hurt(bare, line(bare)));
    }

    @Test void clearingAnObstacleMidGlideResumesTheDescentAboveTheFlarePoint() {
        var f = fixture(20, true, 20, 20, 6);
        var rec = new Recovery(f.tiers);
        var run = f.owner();
        assertEquals(Recovery.Method.ELYTRA, rec.begin(f.ctx));
        double dive = line(f).dive();
        double flare = Ballistics.flarePitch(f.s.self.vel.y());
        assertTrue(dive > flare);
        for (boolean blocked : new boolean[]{true, true, false, true, false}) {
            f.s.descend.aheadBlocked = blocked;
            f.out.clear();
            assertFalse(rec.tick(run, f.ctx, f.out::add));
            assertEquals(blocked ? flare : dive, lookPitch(f), 1e-5);
            f.s.tick++;
        }
    }

    @Test void aFarTargetIsFlownTowardNotDroppedShortOf() {
        var f = fixture(20, true, 20, 20, 120);
        var rec = new Recovery(f.tiers);rec.begin(f.ctx);rec.tick(f.owner(), f.ctx, f.out::add);
        var aim = (Aim) f.out.stream().filter(i -> i.has(Channel.LOOK)).reduce((a, b) -> b).orElseThrow().get(Channel.LOOK);
        assertTrue(aim.at().x() > f.s.self.eye.x(), "heading +x toward the target");
        assertTrue(line(f).dive() < line(fixture(20, true, 20, 20, 6)).dive(), "a far target is worth a shallower glide");
    }

    @Test void airToAirDescendsInsteadOfHoveringAtFifteenDegrees() {
        var f = fixture(12, true, 20, 20, 16);
        var t = f.s.target();t.pos = new Vec3(16, 75, 0);t.eye = new Vec3(16, 76.62, 0);t.onGround = false;
        var rec = new Recovery(f.tiers);rec.begin(f.ctx);rec.tick(f.owner(), f.ctx, f.out::add);
        assertTrue(lookPitch(f) > Ballistics.SETTLE_PITCH, "" + lookPitch(f));
    }

    /** 要回血时往离敌人远的那边滑 */
    @Test void aHealingGlideHeadsAwayFromTheEnemy() {
        var f = fixture(20, true, 0, 8, 6);f.s.need = Need.HEAL;
        var rec = new Recovery(f.tiers);rec.begin(f.ctx);rec.tick(f.owner(), f.ctx, f.out::add);
        var aim = (Aim) f.out.stream().filter(i -> i.has(Channel.LOOK)).reduce((a, b) -> b).orElseThrow().get(Channel.LOOK);
        assertTrue(aim.at().x() < f.s.self.eye.x(), "the enemy is at +x: " + aim.at());
    }

    @Test void lostSightDuringFightGlidesBackTowardLastTargetInsteadOfDriftingAway() {
        var f = fixture(18, true, 20, 20, 10);
        f.s.self.yaw = 90; // 背对 +x 方向
        var rec = new Recovery(f.tiers);
        assertEquals(Recovery.Method.ELYTRA, rec.begin(f.ctx));
        // 突然失视且目标从快照消失（敌对重锤手无首领/锚点）
        f.s.targets.clear();
        f.out.clear();
        rec.tick(f.owner(), f.ctx, f.out::add);
        var aim = (Aim) f.out.stream().filter(i -> i.has(Channel.LOOK)).reduce((a, b) -> b).orElseThrow().get(Channel.LOOK);
        assertTrue(aim.at().x() > f.s.self.eye.x(), "失视后应朝最后目标方向 (+x) 折返，而非沿当前朝向直线飞走");
        assertTrue(lookPitch(f) >= 0, "" + lookPitch(f));
    }
}
