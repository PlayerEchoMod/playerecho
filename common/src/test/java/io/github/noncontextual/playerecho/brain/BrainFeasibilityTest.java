package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.MountRole;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 可行性（brain_v3_target §2.4，M1-c）：需要类挂载要 ready 且开始门开得了才算可行；换过去会被挂起的技能（服务当前需要、不续做）的占用不算挡；
 * 不可行时取候选报的「何时再可行」
 */
class BrainFeasibilityTest {
    private static final class Fake implements Skill {
        final String id;
        boolean ready = true, maintains;
        long againAt = -1;
        /** 声明服务的需要（null = 没声明，照 N2 按挂载门算） */
        Need serves;

        Fake(String id) {
            this.id = id;
        }

        Fake(String id, Need serves) {
            this.id = id;
            this.serves = serves;
        }

        public Need serves() { return serves; }

        public String id() { return id; }
        public Set<Purpose> purposes() { return Set.of(); }
        public boolean ready(SkillContext c) { return ready; }
        public double suitability(SkillContext c) { return 1; }
        public Range effectiveRange(SkillContext c) { return new Range(0, 0); }
        public SkillRun start(SkillContext c) { throw new UnsupportedOperationException(); }
        public Interruptibility interruptibility(SkillRun r) { return Interruptibility.ANY; }
        public Status tick(SkillRun r, SkillContext c, IntentSink out) { return Status.RUNNING; }
        public boolean maintains(SkillContext c) { return maintains; }
        public long feasibleAgainAt(SkillContext c) { return againAt; }
    }

    private static final class Host implements BrainHost {
        final List<Mount> mounts;

        Host(List<Mount> mounts) {
            this.mounts = mounts;
        }

        public String name() { return "feasibility"; }
        public Prep prepare() { return Prep.DECIDE; }
        public void fail(RuntimeException ex) { throw ex; }
        public List<Mount> skills() { return mounts; }
        public void snapshot(Snapshot s, long tick) { s.tick = tick; }
        public void flush(IntentSink out) {}
        public void write(List<Intent> granted) {}
        public boolean far() { return false; }
        public void backfill() {}
    }

    private final Fake eat = new Fake("eat"), escape = new Fake("escape"), fight = new Fake("fight");
    /** 进食此刻占着手（逃生的开始门因此关着，除非进食会被放下） */
    private boolean eatHolds = true;

    private Brain brain() {
        Rng rng = Rng.seeded(1);
        return new Brain(new Host(List.of(
                new BrainHost.Mount(eat, Band.MAIN, null, null, rng).as(MountRole.need(Need.HEAL)).start(released -> true),
                new BrainHost.Mount(escape, Band.ESCAPE, null, null, rng).as(MountRole.need(Need.AVOID))
                        .start(released -> !eatHolds || released.contains(eat)),
                // ready 但门恒关（改前算可行）
                new BrainHost.Mount(fight, Band.MAIN, null, null, rng).as(MountRole.need(Need.FIGHT)).start(released -> false))));
    }

    @Test
    void escapeIsFeasibleWhileEatingOnlyBecauseTheSwitchWouldDropTheBite() {
        Brain b = brain();
        b.snap.need = Need.HEAL;
        assertNull(b.infeasible(Need.AVOID), "eating serves the current need and is released by the switch");
        b.snap.need = Need.FIGHT;
        assertEquals("noFeasibleMount", b.infeasible(Need.AVOID), "eating does not serve FIGHT: it is not what the switch releases");
        b.snap.need = Need.HEAL;
        eat.maintains = true;
        assertEquals("noFeasibleMount", b.infeasible(Need.AVOID), "maintenance eating continues across the switch and keeps its hands");
        eat.maintains = false;
        eatHolds = false;
        b.snap.need = Need.FIGHT;
        assertNull(b.infeasible(Need.AVOID));
    }

    /**
     * R5-7（11-06 AI 助手定 B，通用规则）：声明了需要的技能只为它声明的需要算可行——EngageSlot 声明打、挂 R_AVOID（engageSlotEscape，ready 恒真）
     * 不再让避险可行（改前走「未声明」分支判可行，候选里却没有它，避险 primary = null 空转）
     */
    @Test
    void aSkillDeclaredForAnotherNeedDoesNotMakeThisNeedFeasible() {
        Fake slot = new Fake("engageSlot", Need.FIGHT), gap = new Fake("gap", Need.AVOID);
        gap.ready = false;
        Rng rng = Rng.seeded(1);
        Brain b = new Brain(new Host(List.of(
                new BrainHost.Mount(gap, Band.ESCAPE, null, null, rng).as(MountRole.need(Need.AVOID)),
                new BrainHost.Mount(slot, Band.MAIN, null, null, rng).as(MountRole.need(Need.AVOID, Need.HEAL)),
                new BrainHost.Mount(slot, Band.MAIN, null, null, rng).as(MountRole.need(Need.FIGHT)))));
        b.snap.need = Need.IDLE;
        assertEquals("noFeasibleMount", b.infeasible(Need.AVOID), "only the FIGHT-declared skill is ready: AVOID is infeasible");
        assertEquals("noFeasibleMount", b.infeasible(Need.HEAL), "same for HEAL (R_AVOID also serves HEAL)");
        assertNull(b.infeasible(Need.FIGHT), "it still makes the need it declares feasible");
        gap.ready = true;
        assertNull(b.infeasible(Need.AVOID), "a feasible declared AVOID candidate does");
    }

    /**
     * R6-2：锤兵飞行跟随（起飞的接续在飞）中看到敌人，打可行——锤打法的开始门（真 SkillGates，有锤视图）把可让位的起飞当作放下；
     * 不是可让位载体的飞行（直飞逃生的接续）照旧挡
     */
    @Test
    void fightIsFeasibleDuringAFollowFlightBecauseTheLiftYieldsToTheMaceStyle() {
        java.util.EnumSet<SkillClaims.Fact> on = java.util.EnumSet.of(SkillClaims.Fact.LIFT, SkillClaims.Fact.CONT_ACTIVE, SkillClaims.Fact.CONT_FOLLOW);
        SkillGates gates = new SkillGates(on::contains);
        Fake slot = new Fake("engageSlot", Need.FIGHT), lift = new Fake("lift");
        Rng rng = Rng.seeded(1);
        Brain b = new Brain(new Host(List.of(
                new BrainHost.Mount(lift, Band.COMMAND, null, null, rng).as(MountRole.need(Need.COMMAND)),
                new BrainHost.Mount(slot, Band.MAIN, null, null, rng).as(MountRole.need(Need.FIGHT)).start(gates.start("engageSlot")))));
        b.snap.need = Need.COMMAND;
        assertNull(b.infeasible(Need.FIGHT), "the follow flight yields to a confirmed mace dive: FIGHT is feasible");
        on.clear();
        java.util.Collections.addAll(on, SkillClaims.Fact.ESCAPE, SkillClaims.Fact.CONT_ACTIVE, SkillClaims.Fact.CONT_DIRECT);
        assertEquals("noFeasibleMount", b.infeasible(Need.FIGHT), "a direct escape flight does not yield: the gate is unchanged");
    }

    /**
     * neon_review_1207 C2：生产接线（SkillLayout：进食、后撤、逃生都是 gated(真 SkillGates.gate) + start(SkillGates.start)）下，正在吃（SUSTAIN 持手 / 腿 / 视角）
     * 的兵判避险可行。挂载门先于 start(released) 判，所以要看的是门本身会不会被进食关掉
     */
    @Test
    void escapeIsFeasibleWhileEatingWithTheProductionGates() {
        java.util.EnumSet<SkillClaims.Fact> on = java.util.EnumSet.of(SkillClaims.Fact.SUSTAIN);
        SkillGates gates = new SkillGates(on::contains);
        Fake sustain = new Fake("sustain", Need.HEAL), retreat = new Fake("retreat", Need.HEAL), esc = new Fake("escape", Need.AVOID);
        gates.skills(java.util.Map.of("sustain", sustain, "retreat", retreat, "escape", esc));
        Rng rng = Rng.seeded(1);
        Brain b = new Brain(new Host(List.of(
                new BrainHost.Mount(sustain, Band.MAIN, null, null, rng).gated(gates.gate("sustain")).as(SkillLayout.R_HEAL).start(gates.start("sustain")),
                new BrainHost.Mount(retreat, Band.MAIN, null, null, rng).gated(gates.gate("retreat")).as(SkillLayout.R_AVOID).start(gates.start("retreat")),
                new BrainHost.Mount(esc, Band.ESCAPE, null, null, rng).gated(gates.gate("escape")).as(SkillLayout.R_AVOID).start(gates.start("escape")))));
        b.snap.need = Need.HEAL;
        assertNull(b.infeasible(Need.AVOID), "the escape gate claims no resource the bite holds: AVOID stays feasible mid-bite");
        esc.ready = false;
        assertEquals("noFeasibleMount", b.infeasible(Need.AVOID), "control: retreat is declared for HEAL only and does not stand in (R5-7)");
    }

    /** 对照：没声明需要的技能（lift、idle、近战零件、MainSlot 等）照 N2，挂载可行即需要可行 */
    @Test
    void anUndeclaredMountStillMakesItsNeedFeasible() {
        Fake lift = new Fake("lift");
        Rng rng = Rng.seeded(1);
        Brain b = new Brain(new Host(List.of(new BrainHost.Mount(lift, Band.COMMAND, null, null, rng).as(MountRole.need(Need.COMMAND)))));
        b.snap.need = Need.IDLE;
        assertNull(b.infeasible(Need.COMMAND));
        lift.ready = false;
        assertEquals("noFeasibleMount", b.infeasible(Need.COMMAND));
    }

    @Test
    void readyButBlockedIsInfeasible() {
        Brain b = brain();
        b.snap.need = Need.HEAL;
        assertEquals("noFeasibleMount", b.infeasible(Need.FIGHT), "ready() alone no longer makes FIGHT feasible");
        assertEquals("noMount", b.infeasible(Need.SUPPLY));
    }

    @Test
    void infeasibleReportsTheEarliestAgainAtCappedByTheFixedCooldownWhenAnyCandidateIsSilent() {
        Brain b = brain();
        b.snap.tick = 100;
        b.snap.need = Need.FIGHT;
        escape.againAt = 112;
        assertEquals("noFeasibleMount", b.infeasible(Need.AVOID));
        assertEquals(112, b.againAt, "the only candidate reports the pearl-ready tick");
        escape.againAt = 160;
        b.infeasible(Need.AVOID);
        assertEquals(160, b.againAt, "reported past the fixed cooldown is kept");
        escape.againAt = -1;
        b.infeasible(Need.AVOID);
        assertEquals(-1, b.againAt, "nobody reported: fixed cooldown");
        eatHolds = false;
        assertNull(b.infeasible(Need.AVOID));
        assertEquals(-1, b.againAt);
    }
}
