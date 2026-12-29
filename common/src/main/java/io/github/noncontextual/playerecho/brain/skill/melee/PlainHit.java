package io.github.noncontextual.playerecho.brain.skill.melee;


import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;

/** 普通出手（docs/SKILLS.md §7.2 无阶梯基线；ENGAGE 的回落）：到出手时刻、准星在目标上就出手，不跳不续疾跑 */
public final class PlainHit extends MeleeSkill implements ChaseUtility.Action, MainSlot.Defence {
    @Override
    public double bid(ChaseUtility.Prepared projection) { return projection.ground(); }

    public PlainHit(ProfParams aim) {
        super(aim);
    }

    @Override
    public String id() {
        return "plainHit";
    }

    @Override
    public boolean ready(SkillContext c) {
        return c.target() != null;
    }

    /** Until the planned click the plain strike only keeps its selected weapon in hand. */
    public static boolean holdingOnly(SkillRun run, io.github.noncontextual.playerecho.brain.core.Snapshot snap,
                                      io.github.noncontextual.playerecho.brain.data.HabitView habit) {
        if (!(run.skill instanceof PlainHit) || run.plannedAttack <= snap.tick || snap.self.usingItem) return false;
        var main = Arms.main(snap, habit);
        return main != null && main.equals(Arms.held(snap));
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        observeAttack(c);
        if (c.target() == null) return Status.FAILURE;
        Object weapon = weapon(c);
        int due = ticksToClick(r, c);
        if (due <= 1 && c.self().sprinting) out.submit(Intent.of(r).put(Channel.SPRINT, false));
        if (due > 0) {
            hold(r, weapon, out);
            r.plannedAttack = c.snap.tick + due;
            return Status.RUNNING;
        }
        r.plannedAttack = c.snap.tick;
        trackTarget(r, c, out);
        if (c.self().usingItem) {
            hold(r, weapon, out);
            releaseUse(r, out);
            return Status.RUNNING;
        }
        if (tooFar(r, c)) {
            hold(r, weapon, out);
            closeIn(r, c, out, false);
            return Status.RUNNING;
        }
        if (!aimed(r, c)) {
            hold(r, weapon, out);
            return Status.RUNNING;
        }
        strike(r, c, weapon, out);
        return Status.SUCCESS;
    }
}
