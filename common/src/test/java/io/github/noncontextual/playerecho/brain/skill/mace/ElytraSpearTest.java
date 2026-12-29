package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.Proficiency;
import io.github.noncontextual.playerecho.brain.skill.style.KineticUse;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 烟花矛（docs/design/elytra_spear_1115.md）的纯逻辑：接触 ETA、越过、提前点、按住时机、拦截猎物、缓降过滤 */
class ElytraSpearTest {
    private static HabitView habits(Map<String, Double> m) {
        return new HabitView() {
            public double num(String path, double fallback) { return m.getOrDefault(path, fallback); }
            public String str(String path, String fallback) { return fallback; }
        };
    }

    @Test
    void etaIsDistanceMinusReachOverClosingSpeed() {
        Vec3 eye = new Vec3(0, 3, 0), at = new Vec3(0, 3, 21.5);
        assertEquals(12, ElytraSpear.eta(eye, new Vec3(0, 0, 1.5), at, Vec3.ZERO), 1e-9);
        // 对头飞来的猎物：接近速度相加
        assertEquals(6, ElytraSpear.eta(eye, new Vec3(0, 0, 1.5), at, new Vec3(0, 0, -1.5)), 1e-9);
        assertEquals(999, ElytraSpear.eta(eye, new Vec3(0, 0, -1), at, Vec3.ZERO), "flying away");
        assertEquals(0, ElytraSpear.eta(eye, new Vec3(0, 0, 1.5), new Vec3(0, 3, 2), Vec3.ZERO), "inside reach");
    }

    @Test
    void passedWhenTheQuarryIsBehindTheRelativeVelocity() {
        Vec3 eye = new Vec3(0, 3, 10);
        assertFalse(ElytraSpear.passed(eye, new Vec3(0, 0, 1.5), new Vec3(0, 1, 12), Vec3.ZERO));
        assertTrue(ElytraSpear.passed(eye, new Vec3(0, 0, 1.5), new Vec3(0, 1, 9), Vec3.ZERO));
    }

    @Test
    void holdStartsAtLeastTheSpearDelayBeforeContactFromTier2() {
        var h = habits(Map.of("elytraSpear.holdEta", 3.0));
        for (int t = 2; t <= 3; t++) assertTrue(KineticUse.leadTicks(h, t, 8, 0) >= 8 + 2, "tier " + t);
        assertEquals(16, KineticUse.leadTicks(habits(Map.of()), 3, 8, 2.5), "tier 3 ignores the per-pass jitter");
        assertEquals(22, KineticUse.leadTicks(habits(Map.of()), 1, 8, 2), "tier 1 jitters by 3 sd");
        assertTrue(KineticUse.leadTicks(habits(Map.of()), 1, 8, -10) < 8, "tier 1 can hold too late (no damage that pass)");
    }

    @Test
    void halfWidthWidensWithLowerTiers() {
        assertTrue(ElytraSpear.halfWidth(3) < ElytraSpear.halfWidth(2));
        assertTrue(ElytraSpear.halfWidth(2) < ElytraSpear.halfWidth(1));
    }

    private static Snapshot flying(Vec3 pos, Vec3 vel) {
        Snapshot s = new Snapshot();
        s.self.pos = pos;
        s.self.eye = pos.add(new Vec3(0, 1.62, 0));
        s.self.vel = vel;
        return s;
    }

    @Test
    void aimLeadsAStrafingTargetFromTier2AndNotAtTier1() {
        Snapshot s = flying(new Vec3(0, 3, 0), new Vec3(0, 0, 1.5));
        var q = new ElytraSpear.Quarry(7, new Vec3(0, 0, 30), new Vec3(0.2, 0, 0), 1.74, true, 0, true);
        Vec3 lead = ElytraSpear.aimPoint(s, q, 2, 0), none = ElytraSpear.aimPoint(s, q, 1, 0);
        assertEquals(0, none.x(), 1e-9);
        // k = 接触 ETA ≈ (30.5 − 3.5) / 1.475 + 3.5 / 1.5 ≈ 20.6 tick，× 0.2 格/tick
        assertEquals(4.1, lead.x(), 0.4);
        assertEquals(1.74 * 0.55, lead.y(), 1e-9);
        assertTrue(ElytraSpear.aimPoint(s, q, 2, 0.3).x() > lead.x(), "positive lead error overshoots");
    }

    private static Snapshot.ThreatView threat(int id, Vec3 pos, boolean gliding, String hand) {
        var v = new Snapshot.ThreatView();
        v.id = id;
        v.pos = pos;
        v.visible = true;
        v.gliding = gliding;
        v.mainHandClass = hand;
        return v;
    }

    @Test
    void interceptPicksTheNearestVisibleAirborneMaceDiver() {
        Snapshot s = flying(new Vec3(0, 0, 0), Vec3.ZERO);
        s.threats.add(threat(1, new Vec3(0, 20, 40), true, null));
        s.threats.add(threat(2, new Vec3(0, 15, 20), false, "mace"));
        var hidden = threat(3, new Vec3(0, 10, 12), true, "mace");
        hidden.visible = false;
        s.threats.add(hidden);
        assertNull(ElytraSpear.quarry(s, hidden.id));
        var grounded = threat(4, new Vec3(0, 3, 11), false, "mace");
        grounded.onGround = true;
        s.threats.add(grounded);
        s.threats.add(threat(5, new Vec3(0, 3, 11), false, "sword"));
        assertEquals(2, ElytraSpear.diver(s).id);
        var q = ElytraSpear.quarry(s, -1);
        assertTrue(q.threat());
        assertEquals(2, q.id());
        assertEquals(1, ElytraSpear.quarry(s, 1).id(), "keeps the chosen quarry for the run");
    }

    @Test
    void threatRangeIs3dTargetRangeIsHorizontal() {
        Snapshot s = flying(Vec3.ZERO, Vec3.ZERO);
        var high = new ElytraSpear.Quarry(1, new Vec3(0, 30, 5), Vec3.ZERO, 1.62, true, 0, true);
        var near = new ElytraSpear.Quarry(2, new Vec3(0, 30, 5), Vec3.ZERO, 1.62, true, 0, false);
        assertTrue(ElytraSpear.inRange(s, high));
        assertFalse(ElytraSpear.inRange(s, near));
    }

    @Test
    void slowFallingSkipsHeightSmashesAndLungesButKeepsElytraSpear() {
        var table = new MaceSkillsTest().tiers;
        var air = new MaceAir(table);
        for (var lift : MaceAir.Lift.values())
            assertTrue(new EngageSlot.Candidate(lift.key, air.entry(lift), lift.weightKey).needsFall(), lift.key);
        assertTrue(new LungeChase(table).needsFall());
        assertTrue(new WindLunge(table, WindLunge.Kind.ENTRY).needsFall());
        assertFalse(new ElytraSpear(table).needsFall());
        assertFalse(new EngageSlot.Candidate("groundMelee", null, "ground").needsFall());
    }

    @Test
    void optionTierIsTheWeakestKeyAtom() {
        assertEquals(List.of("glide", "firework", "armorSwap"), Proficiency.atoms(ElytraSpear.ID));
        var h = habits(Map.of("tier.glide", 3.0, "tier.firework", 3.0, "tier.armorSwap", 2.0, "tier.spearStab", 0.0));
        assertEquals(2, Proficiency.optionTier(h, ElytraSpear.ID));
    }

    /** BF1129 #5：起跳那 tick 猎物丢了、身体已展开滑翔，不进爬升（原先 climb 里 q 为空 NPE，大脑重建） */
    @Test
    void takeoffWithTheQuarryGoneRecoversInsteadOfClimbing() {
        var f = new MaceSkillsTest();
        f.s.mace.spear = 1;
        f.s.mace.fireworks = 8;
        f.s.mace.wearingElytra = true;
        f.s.targets.get(0).pos = new Vec3(0, 0, 20);
        f.s.targets.get(0).eye = new Vec3(0, 1.62, 20);
        var e = new ElytraSpear(f.tiers);
        var r = e.start(f.ctx);
        f.s.tick = 1;
        e.tick(r, f.ctx, f.out::add);
        assertEquals("launch", e.phase());
        assertTrue(f.out.stream().anyMatch(i -> Boolean.TRUE.equals(i.get(Channel.JUMP))));
        f.s.tick = 2;
        f.s.targets.clear();
        f.s.self.onGround = false;
        f.s.self.gliding = true;
        assertDoesNotThrow(() -> e.tick(r, f.ctx, f.out::add));
        assertNotEquals("climb", e.phase());
    }
}
