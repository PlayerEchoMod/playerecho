package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.MountRole;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.SituationLayer;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.mace.AirSmash;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * fix-designs R5-1（m3_air_escape_pearl）：出锤反射挂 REFLEX（SkillLayout 的 smash 条目），切到避险后空中段到触及照样出锤；
 * 对照：挂成 R_FIGHT（改前）时避险下被门控挂起，左键申请 0（int3g [slot-sit]：AVOID 下 strike tick 2418 个、airSmash 左键 0）
 */
class AirSmashReflexMountTest {
    /** 避险的声明候选（拉开做法）：让需要层选得出避险，自己不出任何意图 */
    private static final class Gap implements Skill {
        public String id() { return "gap"; }
        public Set<Purpose> purposes() { return Set.of(); }
        public boolean ready(SkillContext c) { return true; }
        public double suitability(SkillContext c) { return 1; }
        public Range effectiveRange(SkillContext c) { return new Range(0, 0); }
        public SkillRun start(SkillContext c) { throw new UnsupportedOperationException(); }
        public Interruptibility interruptibility(SkillRun r) { return Interruptibility.ANY; }
        public Status tick(SkillRun r, SkillContext c, IntentSink out) { return Status.RUNNING; }
        public Need serves() { return Need.AVOID; }
    }

    private static final SituationLayer.Thresholds TH = new SituationLayer.Thresholds(6, 14, 8, 14, 4, 3.0,
            new SituationLayer.Geometry(20, 22, 0.5, 1.5, 1.5));

    /** 残血（lowHp + lowHealth）、看得见的敌人贴身 → 避险；人在空中下落、锤在手、准星压着敌人（同 MaceSkillsTest 的出锤夹具） */
    private static final class Host implements BrainHost {
        final List<Mount> mounts = new ArrayList<>();
        List<Intent> granted = List.of();

        public String name() { return "smash-reflex"; }
        public Prep prepare() { return Prep.DECIDE; }
        public void fail(RuntimeException ex) { throw ex; }
        public List<Mount> skills() { return mounts; }

        public void snapshot(Snapshot s, long tick) {
            s.tick = tick;
            s.targets.clear();
            s.self.hp = 5;
            s.self.absorption = 0;
            s.self.attackProgress = 1f;
            s.self.onGround = false;
            s.self.gliding = s.self.inWater = false;
            s.self.usingItem = s.self.activeConsumable = false;
            s.self.vel = new Vec3(0, -.8, 0);
            s.self.fallDistance = 5;
            s.descend.falling = false;
            s.descend.fallDamage = 0;
            s.mace.probed = s.mace.column = true;
            s.mace.mace = 0;
            s.mace.wind = 6;
            s.mace.firework = 7;
            s.mace.elytraInv = 9;
            s.mace.emptySlot = 3;
            s.mace.elytraUsable = true;
            s.mace.headroom = 30;
            s.inv.selected = 0;
            Snapshot.EnemyView t = new Snapshot.EnemyView();
            t.id = 1;
            t.visible = t.crosshair = t.inReach = true;
            t.pos = new Vec3(0, 0, 2);
            t.eye = new Vec3(0, 1.62, 2);
            // UTIL1211 第 3 步：拿剑朝着我的近身敌人（需要层按期望血量差排战斗需要）
            t.dist = 2;
            t.mainHandClass = "sword";
            t.facingDot = 1;
            s.targets.add(t);
        }

        public SituationLayer.Thresholds thresholds() { return TH; }
        public void flush(IntentSink out) {}
        public void write(List<Intent> g) { granted = List.copyOf(g); }
        public boolean far() { return false; }
        public void backfill() {}
    }

    private static ResolvedProfile habits() {
        ResolvedProfile h = io.github.noncontextual.playerecho.brain.assign.MaceDraw.draw(
                io.github.noncontextual.playerecho.brain.assign.HabitDraw.draw(io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().unit("null", "commander"), Rng.seeded(7),
                        io.github.noncontextual.playerecho.brain.data.TierDistribution.skillSpec(io.github.noncontextual.playerecho.brain.data.ContentRegistry.get()), 7), Rng.seeded(8)).profile();
        h.override("tier.maceSmash", 3);
        h.override("tier.quickSwap", 3);
        h.override("mace.minFall", 1.51);
        h.override("mace.swapLead", "alwaysHeld");
        h.override("strike.style", "timed");
        h.override("strike.retryGap", 4);
        h.override("strike.patience", 2);
        h.override("strike.giveUpCone", 25);
        for (String k : new String[]{"tier.glide", "tier.armorSwap", "tier.firework"}) h.override(k, 3);
        h.override("tier.axeBreak", 1);
        return h;
    }

    /** 跑 60 tick：返回 {需要 = 避险的 tick 数, 其中 airSmash 的左键点击被授予的 tick 数} */
    private static int[] run(MountRole smashRole) {
        Host host = new Host();
        host.mounts.add(new BrainHost.Mount(new Gap(), Band.ESCAPE, null, null, Rng.seeded(1)).as(MountRole.need(Need.AVOID)));
        host.mounts.add(new BrainHost.Mount(new AirSmash(q -> q.mace.mace, () -> false), Band.STRIKE, null, habits(), Rng.seeded(2)).as(smashRole));
        Brain b = new Brain(host);
        int avoid = 0, clicks = 0;
        for (long t = 1; t <= 60; t++) {
            b.tick(t, new long[6], false);
            if (b.snap.need != Need.AVOID) continue;
            avoid++;
            for (Intent it : host.granted)
                if (it.owner() instanceof SkillRun r && "airSmash".equals(r.skill.id()) && it.get(Channel.MOUSE_L) == Button.CLICK) {
                    clicks++;
                    break;
                }
        }
        return new int[]{avoid, clicks};
    }

    @Test
    void reflexSmashStillStrikesUnderAvoid() {
        int[] r = run(MountRole.REFLEX);
        assertTrue(r[0] > 0, "the fixture reaches AVOID");
        assertTrue(r[1] > 0, "AVOID: the strike reflex still clicks the mace (" + r[0] + " AVOID ticks)");
    }

    /** 对照（改前的挂法）：同一夹具挂 R_FIGHT，避险下被门控挂起、一下都不出——证明上面的出锤来自角色，不是夹具 */
    @Test
    void fightRoleWasSuspendedUnderAvoid() {
        int[] r = run(SkillLayout.R_FIGHT);
        assertTrue(r[0] > 0, "the fixture reaches AVOID");
        assertEquals(0, r[1], "R_FIGHT under AVOID: suspended, no mace click");
    }
}
