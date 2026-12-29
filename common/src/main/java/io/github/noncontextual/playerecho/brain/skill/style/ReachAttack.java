package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.AttackAtom;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.ItemAttack;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.core.WeaponProfile;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.Proficiency;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.melee.Exchange;
import io.github.noncontextual.playerecho.brain.skill.melee.MeleeSkill;

/** COMPOSE1227 */
public final class ReachAttack extends Composition.WeaponAction {
    private final ItemAttack attack = new ItemAttack(null);
    private long retryAt, selectUntil, finishBy;
    private int selecting = -1;

    @Override public String id() { return "reachAttack"; }
    @Override public int tier(HabitView h) { return Proficiency.tier(h, "spearStab"); }

    @Override public boolean ready(SkillContext c) {
        var s = c.snap;
        var m = s.mace;
        var t = s.target();
        return !m.weapons.isEmpty() && t != null && t.visible
                && !s.ceasefire && !s.combatDefendOnly && !s.mainHeld() && s.handsFree() && !s.self.usingItem
                && t.clearTicks <= 0 && s.tick >= retryAt;
    }

    @Override protected boolean accepts(WeaponProfile p) { return p.piercing(); }

    @Override protected double approach(SkillContext c, WeaponProfile p, FlightPass pass) {
        if (pass.target() == null || c.snap.tick < retryAt) return 0;
        double ready = pass.swapsHand() || c.snap.inv.selected != p.slot() ? Math.ceil(p.cooldown()) : Exchange.due(c, p);
        return pass.worth(c.snap, p.damage(), pass.contact(p, ready));
    }

    @Override protected double followUp(SkillContext c, WeaponProfile p, Footing.Scene scene) {
        int ready = Exchange.due(c, p);
        if (scene.busy() > 0) ready = Math.max(ready, scene.busy() + (int) Math.ceil(p.cooldown()));
        return AttackUtility.strikeAfter(c.snap, scene, ready, p.minReach() - p.margin(), p.maxReach() + p.margin(),
                c.target().meleeTaken(p.damage(), 0), p.cooldown(), null);
    }

    @Override protected void project(SkillContext c, Composition.Window window, WeaponProfile profile) {
        var s = c.snap;
        var t = s.target();
        boolean moving = s.self.gliding || t.gliding || !s.self.onGround && !t.onGround;
        var hit = moving ? crossing(c, profile) : Exchange.impact(c, profile, (int) NeedValue.H);
        if (hit == null) return;
        boolean alternative = MeleeSkill.mainWeapon(c) != null;
        double wear = NeedValue.durabilityWear(t, profile.damage());
        double cost = alternative && s.inv.selected != profile.slot() ? NeedValue.readyHit(s) : 0;
        if (hit.damage() + wear + hit.control() <= cost) return;
        var effect = new ActionEffect(hit.at(), hit.at(), 0, -hit.damage(), 0, cost);
        window.strike(effect, wear + hit.control(), moving || NeedValue.ranged(t) ? null : t, hit.incoming());
    }

    private Exchange.Impact crossing(SkillContext c, WeaponProfile p) {
        var s = c.snap;
        var t = s.target();
        int ready = Exchange.due(c, p);
        if (ready >= NeedValue.H || !trace.begin(s, Ballistics.direction(s.self.yaw, s.self.pitch), t, null)) return null;
        for (int i = 0; i < NeedValue.H; i++) {
            if (i >= ready && (i == 0 ? s.mace.spearCrosshair : Double.isFinite(trace.contactDistance(p, i)))) {
                boolean guarded = trace.guarded(s, t, i);
                return new Exchange.Impact(i + 1, 0, guarded ? 0 : t.meleeTaken(p.damage(), 0), 0);
            }
            if (!trace.advance(i)) break;
        }
        return null;
    }

    @Override public SkillRun start(SkillContext c) {
        return new SkillRun(this, Purpose.ATTACK, Band.MAIN, c.regOrder, c.snap.tick, c.snap.situation);
    }

    @Override public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        var s = c.snap;
        r.plannedAttack = IntentOwner.NO_PLAN;
        attack.observe(s);
        if (!chosen(c) || !ready(c) || !available(s, weapon)) {
            selecting = -1;
            finishBy = 0;
            return Status.RUNNING;
        }
        if (finishBy == 0) finishBy = s.tick + (long) NeedValue.H;
        if (s.tick > finishBy) {
            selecting = -1;
            finishBy = 0;
            retryAt = s.tick + ItemAttack.PATIENCE;
            return Status.RUNNING;
        }
        int slot = weapon.slot();
        if (s.inv.selected == slot) selecting = -1;
        else if (selecting != slot) {
            selecting = slot;
            selectUntil = s.tick + ItemAttack.PATIENCE;
        } else if (s.tick > selectUntil) {
            retryAt = s.tick + ItemAttack.PATIENCE;
            selecting = -1;
            return Status.RUNNING;
        }
        Intent hand = null;
        if (selecting < 0 && s.mace.spearCrosshair && Exchange.due(c, weapon) == 0 && !attack.pending()) {
            hand = attack.click(s, r, c.target(), Button.CLICK, ItemAttack.Basis.SPEAR);
            if (hand != null) {
                r.plannedAttack = s.tick;
                finishBy = 0;
                retryAt = s.tick + ItemAttack.PATIENCE;
            }
        }
        if (hand == null) hand = AttackAtom.release(r);
        out.submit(hand.select(slot).put(Channel.MOUSE_R, Button.RELEASE).subPriority(1));
        return Status.RUNNING;
    }
}
