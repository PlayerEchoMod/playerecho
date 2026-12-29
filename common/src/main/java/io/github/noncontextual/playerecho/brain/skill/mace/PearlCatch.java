package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.core.ShotReceipt;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Thrown;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.skill.Proficiency;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.style.ActionEffect;
import io.github.noncontextual.playerecho.brain.skill.style.Composition;
import io.github.noncontextual.playerecho.brain.skill.style.FightStyle;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;

import java.util.Set;

/** CATCH1227 */
public final class PearlCatch implements FightStyle.Hand {
    /** 连同现在，最多往后看几 tick */
    private static final int AHEAD = 4;
    private static final Set<Resource> AIMED = Set.of(Resource.HANDS, Resource.LOOK);

    private final ShotReceipt.Release wind = ShotReceipt.WIND.track();
    private final Thrown.Intercept[] shots = new Thrown.Intercept[AHEAD + 1];
    private long pickedAt = Long.MIN_VALUE;
    private int picked;

    @Override public String id() { return "pearlCatch"; }
    @Override public Set<Resource> requested(Set<Resource> declared, Snapshot s) { return AIMED; }
    @Override public int tier(HabitView h) { return Proficiency.tier(h, "windThrow"); }

    @Override public SkillRun start(SkillContext c) {
        return new SkillRun(this, Purpose.ATTACK, Band.MAIN, c.regOrder, c.snap.tick, c.snap.situation);
    }

    @Override public boolean ready(SkillContext c) {
        Snapshot s = c.snap;
        return s.self.ownPearl != null && s.target() != null && s.target().visible
                && s.mace.probed && s.mace.mace >= 0 && s.mace.wind >= 0
                && s.self.cooldownTicks(ItemIds.WIND) == 0 && s.handsFree() && !s.mainHeld() && !s.self.usingItem
                && !s.ceasefire && !s.combatDefendOnly && !s.self.vehicle && !s.self.slowFalling && s.lift.crossing == null;
    }

    // CATCH1228
    @Override public void registerActions(SkillContext c) {
        Composition.add(c, this, Composition.HANDS, s -> s.self.ownPearl != null, this::offer, later -> {
            pickedAt = c.snap.tick;
            picked = later;
        });
    }

    @Override public boolean maintains(SkillContext c) { return wind.pending(); }

    @Override public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        if (wind.observe(s)) {
            wind.reset();
            return Status.SUCCESS;
        }
        if (wind.pending()) return Status.RUNNING;
        if (pickedAt != s.tick || !chosen(c) || !ready(c)) return Status.FAILURE;
        if (picked == 0) {
            MaceKit.look(r, out, MaceKit.flick(s, s.self.yaw, s.self.pitch, 0.2));
            wind.submit(s, MaceKit.use(r, out, s.mace.wind));
        } else {
            var meet = shots[picked];
            MaceKit.look(r, out, MaceKit.flick(s, meet.yaw(), meet.pitch(), 0.2));
            MaceKit.select(r, out, s.mace.wind);
        }
        return Status.RUNNING;
    }

    private void offer(SkillContext c, Composition.Window w) {
        if (wind.pending() || !ready(c)) return;
        Snapshot s = c.snap;
        var p = s.self.ownPearl;
        int flown = p.flown(s.tick);
        var t = s.target();
        var moved = t.afterPearl(s.tick, 0);
        double ground = s.self.pos.y() - s.mace.height(s.self.pos.y());
        var landing = Double.isNaN(ground) ? null : Ballistics.pearlLanding(p.from(), p.speed(), ground);
        double original = landing == null ? 0 : NeedValue.travel(s, landing.at(), Math.max(1, landing.ticks() - flown), null);
        double cost = NeedValue.cost(s, ItemIds.WIND);
        var path = new PearlWindAim.WindRelease(s, s.self.yaw, s.self.pitch);
        for (int later = 0; later <= AHEAD; later++) {
            int gap = flown + 1 + later;
            path.until(later);
            var at = PearlWindAim.meet(p.from(), p.speed(), gap, path.eye, path.inherited);
            if (at != null && at.tick() - flown <= NeedValue.H) {
                double off = Angles.between(s.self.yaw, s.self.pitch, at.yaw(), at.pitch());
                off = Ballistics.turnLeft(s.lift.turnLeft, off, later);
                int arrives = at.tick() - flown;
                var goal = moved != null && t.pearlFlight.arrival() <= s.tick + arrives ? moved : t;
                double worth = worth(s, goal, at, arrives, PearlWindAim.hit(at, gap, off), path);
                if (worth > 0) {
                    // 错过原落点是路线的净损失，不是身体再挨一次伤害。
                    double loss = landing == null ? 0 : Math.min(0, NeedValue.travel(s, at.beforeImpact(), arrives, null) - original);
                    shots[later] = at;
                    w.option(later);
                    w.apply(null, new ActionEffect(later + 1, arrives, 0, -worth, 0, cost), loss, 0);
                }
            }
        }
    }

    private static double worth(Snapshot s, Snapshot.EnemyView t, Thrown.Intercept at, int flight, double chance,
                                PearlWindAim.WindRelease path) {
        if (chance <= 0) return 0;
        var drop = LiftReach.drop(s, t, at.beforeImpact(), path.arrivalMotion(at, flight, false), flight);
        return chance * drop.sure() * s.mace.smash(s.target(), Math.max(0, drop.descent())) * NeedValue.H / (flight + drop.fall());
    }
}
