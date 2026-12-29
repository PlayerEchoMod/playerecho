package io.github.noncontextual.playerecho.brain.skill.core2;

import io.github.noncontextual.playerecho.brain.control.ShotLaunch;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.melee.AimTrack;
import io.github.noncontextual.playerecho.brain.skill.melee.Exchange;
import io.github.noncontextual.playerecho.brain.skill.ranged.ShotLead;

/** Only a strictly profitable use borrows the hands. The normal fight owns ties. */
public final class Planner implements IntentOwner {
    public static final boolean ENABLED = !"old".equals(SwitchRegistry.property("playerecho.core"));
    static final int WINDOW = 40;
    // HOLD turns this tick. STOP_USE sends the incoming look next tick.
    private static final int AIM_TO_LAUNCH = 2;

    private static boolean observed(Snapshot.EnemyView t) {
        return t != null && t.visible && t.frameSeen && t.viewDelay >= 2;
    }

    enum Action { SELECT, PRESS, HOLD, RELEASE, FIRE }
    record Line(int slot, int item, Action action, double gain, int event) {}

    private Line line;
    private int target, seenDisable;
    private long tick = Long.MIN_VALUE;
    private Intent hand;
    private boolean denied;
    private long event;
    private Snapshot.Use heldUse;
    private boolean inReach, raising, defending, closing;
    private String weapon;
    private int swingAgo, targets, threats, ammo;
    private int plans;
    private Snapshot.Flight predicted;
    private Riptide.Plan spin;
    private double completion;
    private final Pace pace = new Pace();
    private final Tridents casts = new Tridents();

    private boolean diving;

    public void observe(Snapshot s, String name) {
        casts.observe(s, name);
        if (s.self.onGround || s.self.inWater || s.self.gliding || s.mace.mace < 0) diving = false;
        else if (s.self.spinning && tick == s.tick - 1 && !denied && spin != null && spin.smash() > 0
                && line.action == Action.RELEASE) diving = true;
        s.mace.spinDive = diving;
    }

    // A contact alone may have been blocked. Match the report to the delayed
    // damage flash, once. Measure elapsed weapon periods only under reflex control.
    static final class Pace {
        private int foe = -1;
        private long last = Long.MIN_VALUE, flash = Long.MIN_VALUE;
        private final long[] contacts = new long[Primitives.HURT_TICKS];
        private double periods;
        private int hits;
        private boolean reflex;

        void observe(Snapshot s) {
            var t = s.target();
            if (foe != t.id || last != s.tick - 1) {
                foe = t.id;
                periods = hits = 0;
                flash = Long.MIN_VALUE;
                reflex = false;
                java.util.Arrays.fill(contacts, Long.MIN_VALUE);
            }
            last = s.tick;
            if (reflex && s.report.hitEntity && s.report.hitId == foe)
                contacts[Math.floorMod(s.tick, contacts.length)] = s.tick;
            reflex = false;
            long hit = s.tick - t.viewDelay + t.hurtTime - Primitives.HURT_TICKS;
            if (t.hurtTime > 0 && hit > flash) {
                flash = hit;
                if (contacts[Math.floorMod(hit, contacts.length)] == hit) hits++;
            }
        }

        void count(Snapshot s) {
            if (last != s.tick || !s.fight.melee() || s.self.usingItem) return;
            var w = s.inv.weapons[s.inv.selected];
            if (w == null) return;
            reflex = true;
            // During an exchange count the approach back from knockback too.
            if (hits > 0 || s.target().inReach)
                periods += 1 / Math.max(Primitives.HURT_TICKS, w.cooldown());
        }

        double share() { return Math.min(1, (1 + hits) / (1 + periods)); }
    }

    public void reflex(Snapshot s) { pace.count(s); }

    int plans() { return plans; }

    private String change(Snapshot s, Snapshot.EnemyView t) {
        if (s.tick >= event) return "event";
        if (s.self.freshHit) return "freshHit";
        if (inReach != t.inReach) return "inReach";
        if (raising != t.raising) return "raising";
        if (defending != s.combatDefendOnly) return "defending";
        if (closing != closing(s, t)) return "closing";
        if (!java.util.Objects.equals(weapon, t.weaponClass())) return "weapon";
        if (t.swingAgo < swingAgo) return "swing";
        if (targets != s.targets.size()) return "targets";
        if (threats != s.threats.size() + s.groundThreats.size()) return "threats";
        if (ammo != s.inv.arrows) return "ammo";
        return heldUse.equals(s.inv.uses[line.item]) ? null : "item";
    }

    private static boolean closing(Snapshot s, Snapshot.EnemyView t) {
        return WeaponProfile.forward(t.lead(), t.pos.sub(s.self.pos)) < 0;
    }

    @Override public String inputName() { return "core2"; }
    @Override public Band band() { return Band.MAIN; }
    @Override public int regOrder() { return 0; }
    @Override public boolean combatMovement() { return true; }
    @Override public void denied(Intent intent) { if (intent == hand) denied = true; }

    public boolean decide(Snapshot s, String name) {
        long start = Prof.t0(DebugCat.CHASE);
        var t = s.target();
        if (diving || s.self.spinning || s.self.hp <= 0 || s.mainHeld() || s.self.vehicle) return false;
        if (!observed(t)) {
            // Turning away for a launch can hide the opponent. Only the
            // committed direction, our live hand and the use timer remain.
            if (spin == null || denied || s.tick != tick + 1 || !s.self.usingItem
                    || line.action != Action.HOLD && line.action != Action.PRESS
                    || line.slot != s.inv.selected || s.self.usingOff != (line.item == off(s))
                    || !heldUse.equals(s.inv.uses[line.item])) return false;
            tick = s.tick;
            var action = s.self.useTicks >= Ballistics.TRIDENT_MIN_USE ? Action.RELEASE : Action.HOLD;
            line = new Line(line.slot, line.item, action, line.gain, line.event);
            traceSpin(s, name);
            return true;
        }
        pace.observe(s);
        if (target != t.id) seenDisable = 0;
        if (t.breaks > 0) seenDisable = t.breaks;
        boolean mine = line != null && !denied && s.tick == tick + 1 && target == t.id
                && (line.action == Action.HOLD || line.action == Action.PRESS)
                && s.inv.selected == line.slot && s.self.usingOff == (line.item == off(s));
        if (s.self.usingItem && !mine) return false;
        String reason = mine && s.self.usingItem ? change(s, t) : "start";
        boolean hold = reason == null;
        target = t.id;
        tick = s.tick;
        denied = false;
        if (hold) {
            if (line.action != Action.HOLD) line = new Line(line.slot, line.item, Action.HOLD, line.gain, line.event);
        } else {
            plans++;
            line = choose(s);
            if (line != null) {
                heldUse = s.inv.uses[line.item];
                // A draw ends at full charge. A shield covers the predicted contact tick.
                event = tick + (heldUse.arrow() == null ? line.event
                        : Math.max(0, heldUse.arrow().charge() - (s.self.usingItem ? s.self.useTicks : 0)));
                inReach = t.inReach;
                raising = t.raising;
                defending = s.combatDefendOnly;
                closing = closing(s, t);
                weapon = t.weaponClass();
                targets = s.targets.size();
                threats = s.threats.size() + s.groundThreats.size();
                ammo = s.inv.arrows;
            }
        }
        swingAgo = t.swingAgo;
        if (DebugCat.CHASE.on)
            ModLog.LOG.info("[core2] {} {} {} {} {} - false {} {} line={} gain={} replan={} share={} flight={} finish={} reason={}", name, tick,
                    Prof.t0(DebugCat.CHASE) - start, line == null ? "-" : line.action,
                    line == null ? s.inv.selected : line.slot, t.viewDelay, s.report.hitEntity,
                    line == null ? "reflex" : heldUse.spin() > 0 ? "spin" : heldUse.block() >= 0 ? "guard" : heldUse.arrow() != null && heldUse.arrow().trident() ? "throw" : "shot",
                    line == null ? 0 : line.gain, !hold, pace.share(),
                    predicted == null ? "-" : predicted.chance() + "/" + predicted.ticks(), completion, reason);
        traceSpin(s, name);
        return line != null;
    }

    private void traceSpin(Snapshot s, String name) {
        if (DebugCat.CHASE.on && spin != null && line.action == Action.RELEASE)
            ModLog.LOG.info("[spin] {} {} contact={} smash={} fall={} taken={} gain={} wet={} rain={}", name, tick,
                    spin.contact(), spin.smash(), spin.fall(), spin.taken(), spin.gain(), s.self.inWater, s.self.rain);
    }

    private static int off(Snapshot s) { return s.inv.uses.length - 1; }

    // Mouse tries the selected stack first. A non-passing main use cannot expose the other hand.
    static int resolve(Snapshot s, int slot) {
        var main = s.inv.uses[slot];
        if (main != null && main.accepts()) return slot;
        var other = s.inv.uses[off(s)];
        return !s.offHeld() && other != null && other.accepts() ? off(s) : -1;
    }

    Line choose(Snapshot s) {
        int held = s.inv.selected;
        boolean using = s.self.usingItem;
        int active = s.self.usingOff ? off(s) : held;
        int count = s.inv.hotbarItems.length;
        var clock = new Clock(s);
        var incomingCast = casts.next(s);
        var base = clock.baseline(s, held, using ? s.inv.uses[active] : null, incomingCast);
        double earned = pace.share();
        double baseNet = clock.net(base, earned);
        double castNet = Double.NaN;
        Line best = null;
        predicted = null;
        spin = null;
        completion = 0;
        for (int k = 0; k < count; k++) {
            int slot = (held + k) % count;
            if (k > 0 && (using || s.inv.slotLock > 0)) break;
            int item = using ? active : resolve(s, slot);
            if (item < 0) continue;
            var u = s.inv.uses[item];
            if (u == null || u.cooldown() > 0) continue;
            int swap = k == 0 ? 0 : 1;
            int used = using ? s.self.useTicks : 0;
            int end;
            double benefit;
            Snapshot.Flight flight = null;
            Action action;
            if (u.spin() > 0) {
                end = swap + Math.max(0, Ballistics.TRIDENT_MIN_USE - used);
                var plan = Riptide.best(s, clock, slot, item, end, base, earned);
                if (plan != null && plan.gain() > (best == null ? 0 : best.gain)) {
                    action = swap > 0 ? Action.SELECT : !using ? Action.PRESS : end > 0 ? Action.HOLD : Action.RELEASE;
                    best = new Line(slot, item, action, plan.gain(), end);
                    spin = plan;
                    predicted = null;
                    completion = clock.survive(s, end);
                }
                continue;
            }
            if (u.block() >= 0) {
                int incoming = clock.impact(WINDOW);
                if (incoming < swap + Math.max(0, u.block() - used) || incoming >= WINDOW) continue;
                end = incoming + 1;
                benefit = clock.stopped(incoming, end, swap - used, seenDisable);
                if (benefit <= 0) continue;
                action = using ? Action.HOLD : Action.PRESS;
            } else if (u.arrow() != null && !s.combatDefendOnly && s.host.shots != null) {
                var arrow = u.arrow();
                int left = Math.max(0, arrow.charge() - used);
                end = swap + (arrow.loaded() ? 1 : left + (arrow.crossbow() ? 2 : 1));
                flight = clock.flight(s, end, arrow);
                if (flight == null || flight.chance() <= 0 || end + flight.ticks() > WINDOW
                        || ShieldFront.opening(s, s.target(), arrow) > end + flight.ticks()) continue;
                benefit = flight.chance() * arrow.hit(s.target(), flight, ShotLaunch.of(s, arrow, false).launch());
                action = arrow.loaded() ? Action.FIRE : !using ? Action.PRESS : left > 0 ? Action.HOLD : Action.RELEASE;
                if (action == Action.RELEASE && !arrow.crossbow() && !aligned(s, arrow, flight))
                    action = Action.HOLD;
            } else continue;
            int spent = u.arrow() != null && u.arrow().trident() ? item : -1;
            var back = clock.recover(s, clock.exchange(s, slot, end, spent), slot, spent, incomingCast);
            double finish = flight == null ? 1 : spent >= 0 ? clock.survive(s, end)
                    : clock.finish(s, end, benefit, earned);
            benefit *= finish;
            double melee;
            if (spent >= 0) {
                double hit = clock.after(s, back, slot, spent, flight, true, earned);
                melee = flight.chance() * hit;
                if (flight.chance() < 1)
                    melee += (1 - flight.chance()) * clock.after(s, back, slot, spent, flight, false, earned);
                if (Double.isNaN(castNet)) castNet = clock.castNet(s, base, earned);
                melee = Math.max(melee, furtherUses(s, clock, spent, end, flight));
            } else melee = clock.net(back, earned);
            double gain = benefit + melee - (spent < 0 ? baseNet : castNet);
            if (using && spent >= 0 && DebugCat.CHASE.on)
                ModLog.LOG.info("[draw] {} {} used={} p={} benefit={} finish={} back={} taken={} continuation={} base={} baseTaken={} gain={}",
                        s.tick, s.target().id, used, flight.chance(), benefit, finish, back.dealt * earned,
                        clock.taken(back), melee, base.dealt * earned, clock.taken(base), gain);
            if (gain > (best == null ? 0 : best.gain)) {
                best = new Line(slot, item, swap > 0 ? Action.SELECT : action, gain, end);
                predicted = flight;
                spin = null;
                completion = finish;
            }
        }
        // Never orphan a use we started. STOP_USE owns this tick, the reflex gets the next.
        return best == null && using ? new Line(held, active, Action.RELEASE, 0, 1) : best;
    }

    // A throw can still track the target throughout the draw. Estimate the
    // shot from the last aim update, not a direction frozen on first press.
    // The full commitment still elapses for exposure, guard and recovery.
    static Snapshot.Flight forecast(Snapshot s, int end, ArrowProfile arrow) {
        int wait = arrow.trident() ? Math.min(end, AIM_TO_LAUNCH) : end;
        var f = s.host.shots.predict(s, s.target(), wait, arrow, false);
        if (f == null || !arrow.trident() || end + f.ticks() > WINDOW || !(s.host.shots instanceof ShotLead lead)) return f;
        double p = lead.trackingChance(s.target(), f, s.self.eye, arrow.speed(), wait, end > wait);
        if (p == f.chance()) return f;
        return new Snapshot.Flight(f.yaw(), f.pitch(), f.ticks(), p, f.centre());
    }

    // A spare can provide another use before it would provide a charged
    // swing. Value that alternative instead of counting both. Only spend
    // stacks actually present. No early return, no melee credit in this line.
    private double furtherUses(Snapshot s, Clock clock, int spent, int end, Snapshot.Flight previous) {
        double sum = 0, best = Double.NEGATIVE_INFINITY;
        double last = end + previous.ticks();
        for (int i = 0; i < s.inv.hotbarItems.length; i++) {
            if (i == spent) continue;
            var u = s.inv.uses[i];
            if (u == null || !u.accepts() || u.arrow() == null || !u.arrow().trident()) continue;
            var arrow = u.arrow();
            int fire = Math.max(end, s.inv.slotLock) + 1 + arrow.charge() + 1;
            if (fire >= WINDOW) break;
            var f = clock.flight(s, fire, arrow);
            if (f == null || f.chance() <= 0 || fire + f.ticks() > WINDOW) continue;
            double at = fire + f.ticks();
            if (ShieldFront.opening(s, s.target(), arrow) > at) continue;
            // Wait out the previous damage window before crediting another impact.
            int wait = (int) Math.ceil(last + Primitives.HURT_TICKS - at);
            if (wait > 0) {
                fire += wait;
                f = clock.flight(s, fire, arrow);
                if (f == null || fire + f.ticks() < last + Primitives.HURT_TICKS || fire + f.ticks() > WINDOW) continue;
            }
            double damage = f.chance() * arrow.hit(s.target(), f, ShotLaunch.of(s, arrow, false).launch());
            sum += clock.survive(s, fire) * damage;
            end = fire;
            last = end + f.ticks();
            best = Math.max(best, sum - clock.taken(new Return(WINDOW, 0, end, 0)));
        }
        return best;
    }

    // STOP_USE precedes the head turn. Test the incoming look against the same
    // forecast centre used by ShotLead, including inherited player movement.
    static boolean aligned(Snapshot s, ArrowProfile arrow, Snapshot.Flight f) {
        var shot = ShotLaunch.of(s, arrow, false);
        var pos = shot.muzzle();
        var step = Ballistics.direction(s.self.yaw, s.self.pitch).scale(shot.speed()).add(shot.launch());
        double height = s.target().height();
        var feet = f.centre().sub(new Vec3(0, height / 2, 0));
        for (int i = 1; i <= Math.ceil(f.ticks()); i++) {
            if (Thrown.enter(pos, step, feet, height, i) <= 1) return true;
            pos = pos.add(step);
            step = step.scale(Ballistics.ARROW_DRAG).sub(new Vec3(0, Ballistics.ARROW_GRAVITY, 0));
        }
        return false;
    }

    record Return(double ready, double dealt, int busy, int spacing) {}

    // Both choices face the same opponent. Before we can answer, count his
    // open swings. Once exchanging again, use his observed rate in exchanges.
    static final class Clock {
        private final Snapshot.EnemyView foe;
        private final double gap, closing, run, period, blow, share;
        private final int recovered;
        private final double reactionGap;
        private ArrowProfile later;
        private Snapshot.Flight tracked, returning;
        private int loyalty, onHit, onMiss;
        private int reflexSlot;

        // Each Clock lives for one decision. Equal profiles with aim time
        // remaining use the same final look. Still check each launch deadline.
        Snapshot.Flight flight(Snapshot s, int end, ArrowProfile arrow) {
            if (!arrow.trident() || end <= AIM_TO_LAUNCH) return forecast(s, end, arrow);
            if (arrow.equals(later)) return tracked;
            var f = forecast(s, end, arrow);
            if (f != null && end + f.ticks() <= WINDOW) {
                later = arrow;
                tracked = f;
            }
            return f;
        }

        Clock(Snapshot s) {
            foe = s.target();
            var path = Exchange.approachPath(s, foe);
            gap = (Double.isFinite(foe.reachDist) ? foe.reachDist : foe.dist) + path.x;
            // A knockback is displacement, not a retreat sustained for 40 ticks.
            closing = Math.clamp(-path.drift(WINDOW) / WINDOW, -Primitives.RUN, Primitives.RUN);
            reactionGap = gap + path.drift(foe.viewDelay);
            run = s.self.canSprint ? Primitives.RUN : 1 / Primitives.WALK;
            recovered = Math.max(s.self.immunity, (int) Math.ceil(foe.cooldown() - foe.swingAgo - foe.viewDelay - 0.5));
            period = foe.blowTicks();
            blow = foe.blowAgainst(s.self);
            share = Double.isFinite(foe.share) ? foe.share : 1;
        }

        private double arrival(double reach, int busy) {
            double left = gap - reach;
            if (left <= 0) return 0;
            double slow = 1 / Primitives.USING_ITEM + closing;
            if (left <= slow * busy) return left / slow;
            return run + closing <= 0 ? WINDOW : busy + (left - slow * busy) / (run + closing);
        }

        // Until he sees the use, carry his observed motion. Then he can run
        // straight in. How long can we keep outside his reach while facing him?
        int contact(int busy) {
            if (gap <= foe.maxReach()) return 0;
            double walk = 1 / Primitives.WALK, slow = 1 / Primitives.USING_ITEM;
            double left = reactionGap - foe.maxReach() + slow * Math.min(busy, foe.viewDelay)
                    + walk * Math.max(0, foe.viewDelay - busy);
            int using = Math.max(0, busy - foe.viewDelay);
            if (left <= 0) return foe.viewDelay;
            if (left <= using * (Primitives.RUN - slow))
                return foe.viewDelay + (int) Math.ceil(left / (Primitives.RUN - slow));
            return foe.viewDelay + using + (int) Math.ceil((left - using * (Primitives.RUN - slow)) / (Primitives.RUN - walk));
        }

        int impact(int busy) {
            int at = Math.max(recovered, contact(busy));
            if (!Double.isFinite(foe.arrowAt)) return at;
            int arrow = (int) Math.ceil(foe.arrowAt);
            return foe.drawTicks > 0 || foe.loadTicks > 0 || foe.chargedCrossbow ? arrow : Math.min(at, arrow);
        }

        // A visible guard is an offer, not a guaranteed blocked swing. He
        // can delay, cross the front plane or use a disabler we actually saw.
        double stopped(int incoming, int down, int raised, int seenDisable) {
            double blocked = share * blow;
            int notice = Math.max(0, raised + foe.viewDelay);
            boolean arrow = Double.isFinite(foe.arrowAt) && incoming == Math.ceil(foe.arrowAt);
            double flight = arrow ? foe.dist / (foe.chargedCrossbow
                    ? Ballistics.CROSSBOW_ARROW_SPEED : Ballistics.ARROW_SPEED) : 0;
            if (incoming - flight < notice) return blocked;
            double wait = down - incoming;
            if (!arrow) {
                double around = notice + Math.ceil((Math.max(0, reactionGap) + Ballistics.BODY_HALF_WIDTH) / Primitives.RUN);
                wait = Math.min(wait, Math.max(0, around - incoming));
            }
            double saved = blocked * Math.min(1, wait / period);
            // A same-tick switch can disable even when the charge came
            // from his previous item. Only lost contacts inside this window count.
            int disable = Math.max(foe.breaks, seenDisable);
            if (!arrow && disable > 0) {
                double unavailable = Math.min(disable, WINDOW - down);
                double later = unavailable / period * blocked;
                saved = Math.min(saved, blocked - later);
            }
            return saved;
        }

        // Both lines already pay incoming damage. Only death prevents a
        // throw. Count the chance of fewer than the lethal number of hits.
        double survive(Snapshot s, int end) {
            return alive(s, (int) Math.ceil((end - 1 - impact(end)) / period));
        }

        private double alive(Snapshot s, int chances) {
            if (chances <= 0 || blow <= 0) return 1;
            int lethal = (int) Math.ceil((s.self.hp + s.self.absorption) / blow);
            if (lethal > chances) return 1;
            if (share >= 1) return 0;
            double term = Math.pow(1 - share, chances), alive = term;
            for (int hits = 1; hits < lethal; hits++) {
                term *= (chances - hits + 1) * share / (hits * (1 - share));
                alive += term;
            }
            return Math.min(1, alive);
        }

        // Damage does not cancel vanilla draw. On contact the reflex can take
        // the hands back. Reprice the remaining commitment at melee distance,
        // with the switch already spent, before treating a blow as disruptive.
        double finish(Snapshot s, int end, double benefit, double earned) {
            int first = impact(end);
            int fire = end - 1;
            if (first >= fire) return 1;
            double left = fire - first;
            double rate = 0;
            for (int i = 0; i < s.inv.hotbarItems.length; i++) {
                var w = s.inv.weapons[i];
                if (w == null) continue;
                double hits = left / Math.max(Primitives.HURT_TICKS, w.cooldown());
                rate = Math.max(rate, hits * damage(w));
            }
            if (benefit > earned * rate && blow < s.self.hp + s.self.absorption) return 1;
            return Math.pow(1 - share, Math.ceil(left / period));
        }

        // A managed main draw is dropped by selecting another slot. On
        // the first hold InputTick has not registered it yet. Offhand swaps
        // back. In every case the reflex can click only on the next tick.
        Return baseline(Snapshot s, int held, Snapshot.Use use, Tridents.Arrival incoming) {
            boolean draw = use != null && (use.spin() > 0 || use.arrow() != null && use.arrow().trident());
            int busy = draw ? 1 : 0;
            int slot = held;
            if (draw && s.self.useTicks > 1 && !s.self.usingOff
                    && (use.spin() == 0 || s.self.useTicks >= Ballistics.TRIDENT_MIN_USE)) {
                var ids = s.inv.hotbarItems;
                busy += s.inv.slotLock;
                slot = Mechanics.cancelSlot(held, ids.length, i -> s.inv.mainCounts[i] > 0
                        && !java.util.Objects.equals(ids[i], ids[held]));
                if (java.util.Objects.equals(ids[slot], ids[held])) slot = held;
            }
            reflexSlot = slot;
            return recover(s, exchange(s, slot, busy), slot, -1, incoming);
        }

        private static WeaponProfile emptyHand(Snapshot s) {
            for (int i = 0; i < s.inv.weapons.length; i++)
                if (s.inv.mainCounts[i] == 0 && s.inv.weapons[i] != null)
                    return s.inv.weapons[i];
            return new WeaponProfile(-1, 0, 0, 3, 0, Mechanics.baseDamage(null),
                    Mechanics.attackCooldownTicks(null), 0, 0, false, false, null);
        }

        private double damage(WeaponProfile w) {
            return foe.meleeTaken(w.damage(), (int) Math.round(w.traits().pierce() / 0.15));
        }

        double taken(Return line) {
            return taken(line, WINDOW);
        }

        private double taken(Return line, int window) {
            int at = impact(line.busy);
            // Common exchange after the gap closes. Slowing our own approach
            // cannot by itself earn a shot credit for avoiding the same hit.
            double trade = Math.max(recovered, arrival(foe.maxReach(), 0));
            double start = Math.min(at, trade);
            double open = Math.max(0, line.ready - at);
            return blow * (share * Math.max(0, window - start) + (1 - share) * open) / period;
        }

        double net(Return line, double earned) {
            return earned * line.dealt - taken(line);
        }

        private static int spacing(WeaponProfile w) {
            return Math.max(Primitives.HURT_TICKS, (int) Math.ceil(w.cooldown() - 0.5));
        }

        // The ready tick buys a whole swing. The next cooldown starts there.
        private double swings(double first, int spacing, double window) {
            double left = window - Math.ceil(first);
            if (left <= 0) return 0;
            // Future contact is known only to the resolution of the delayed
            // view. Average the last swing over offsets 0..viewDelay.
            double prior = Math.ceil(left / spacing) - 1;
            return prior + Math.min(1, (left - prior * spacing) / (1 + foe.viewDelay));
        }

        double castNet(Snapshot s, Return line, double earned) {
            if (line.dealt == 0) return -taken(line);
            double count = swings(line.ready, line.spacing, WINDOW);
            double aliveCount = 0;
            int incoming = impact(line.busy);
            for (int i = 0; i < count; i++) {
                double at = Math.ceil(line.ready) + i * line.spacing;
                int blows = (int) Math.ceil((at - incoming) / period);
                aliveCount += Math.min(1, count - i) * alive(s, blows);
            }
            return earned * line.dealt * (aliveCount / count) - taken(line);
        }

        double after(Snapshot s, Return back, int slot, int spent, Snapshot.Flight flight, boolean hit, double earned) {
            var cast = new Tridents.Cast(s, spent, flight, hit, false);
            if (cast.weapon == null) return castNet(s, back, earned);
            if (cast.loyalty > 0) {
                // Travel is shared. The vacant slot and the returned weapon
                // still depend on which stack was actually selected.
                if (flight != returning || loyalty != cast.loyalty) {
                    returning = flight;
                    loyalty = cast.loyalty;
                    onHit = onMiss = 0;
                }
                if (hit && onHit == 0) onHit = cast.arrival(s);
                if (!hit && onMiss == 0) onMiss = cast.arrival(s);
                int at = back.busy + (hit ? onHit : onMiss);
                return castNet(s, returned(s, back, slot, spent, cast, back.busy, at), earned);
            }
            int pickup = cast.pickup(s, run);
            int dest = Tridents.firstFree(s, spent);
            if (pickup < WINDOW && dest >= 0 && dest < s.inv.hotbarItems.length)
                return castNet(s, returned(s, back, slot, spent, cast, back.busy, back.busy + pickup), earned);

            // Beyond this window the next swing still belongs to the best
            // remaining item. Do not credit a detour the reflex cannot make.
            double until = back.busy + cast.earliest(s, run);
            double lost = Math.max(0, until - Math.max(WINDOW, arrival(cast.weapon.maxReach(), 0)));
            // When the route misses the pickup even that lower bound does
            // not restore the next swing. Bound exposure by remaining life.
            double time = Math.max(spacing(cast.weapon), lost);
            if (blow * share > 0) time = Math.min(time, (s.self.hp + s.self.absorption) * period / (blow * share));
            double replacement = 0;
            for (int i = 0; i < s.inv.hotbarItems.length; i++) {
                var w = i == spent ? emptyHand(s) : s.inv.weapons[i];
                if (w != null) replacement = Math.max(replacement, damage(w) * swings(0, spacing(w), time));
            }
            double missing = damage(cast.weapon) * swings(0, spacing(cast.weapon), time);
            return castNet(s, back, earned) - earned * Math.max(0, missing - replacement);
        }

        Return recover(Snapshot s, Return back, int slot, int spent, Tridents.Arrival incoming) {
            if (incoming == null || incoming.cast().weapon == null) return back;
            return returned(s, back, slot, spent, incoming.cast(), 0, incoming.ticks());
        }

        private Return returned(Snapshot s, Return back, int slot, int spent, Tridents.Cast cast, int launch, int at) {
            int dest = Tridents.firstFree(s, at <= back.busy && launch == 0 ? -1 : spent);
            if (at >= WINDOW || dest < 0 || dest >= s.inv.hotbarItems.length) return back;
            var w = cast.weapon;
            double start = dest == slot ? at : Math.max(Math.max(at, back.busy), s.inv.slotLock) + 1;
            double first = Math.max(Math.max(back.busy, start + Math.ceil(w.cooldown() - 0.5)),
                    Math.max(arrival(w.maxReach() + w.margin(), back.busy), foe.hurtTime - foe.viewDelay));
            int spacing = spacing(w);
            double dealt = damage(w) * swings(first, spacing, WINDOW);
            return dealt > back.dealt ? new Return(first, dealt, back.busy, spacing) : back;
        }

        Return exchange(Snapshot s, int slot, int busy) {
            return exchange(s, slot, busy, -1);
        }

        // Removing the selected stack resets charge even without a slot change.
        // A throw from the other hand leaves the main hand charging throughout.
        Return exchange(Snapshot s, int slot, int busy, int spent) {
            return exchange(s, slot, busy, spent, WINDOW, Double.NaN, -1, null);
        }

        private double approach(double distance, double reach) {
            if (distance <= reach) return 0;
            return run + closing <= 0 ? Double.POSITIVE_INFINITY : (distance - reach) / (run + closing);
        }

        double groundNet(Snapshot s, Return base, int window, double earned, Primitives.Jump jump) {
            var line = exchange(s, reflexSlot, base.busy, -1, window, Double.NaN, -1, jump);
            return earned * line.dealt - taken(line, window);
        }

        // An open swing lands at contact. Carry its cooldown across the
        // flight, including a brief pass through reach and a later re-entry.
        final class Exposure {
            private double next = recovered;
            private double hurt;

            Exposure(int hold) {
                // The use is visible. After the same reaction delay as
                // contact(), he can close at a run even if we stand still.
                double closingAt = foe.viewDelay + Math.max(0, reactionGap - foe.maxReach()) / Primitives.RUN;
                next = Math.max(next, Math.min(closingAt, Math.min(impact(hold), arrival(foe.maxReach(), 0))));
                while (next < hold) strike(next);
                if (hurt == 0) next = recovered;
            }

            Exposure(Exposure other) {
                next = other.next;
                hurt = other.hurt;
            }

            private void strike(double at) {
                hurt += blow;
                next = at + period;
            }

            void pass(int at, double distance) {
                if (at >= next && distance <= foe.maxReach()) strike(at);
            }

            double through(int at, double distance, int window) {
                double first = Math.max(next, at + approach(distance, foe.maxReach()));
                return hurt + share * blow * Math.max(0, window - first) / period;
            }
        }

        Return exchange(Snapshot s, int slot, int busy, int spent, int window, double separation, int lastHit,
                        Primitives.Jump jump) {
            double best = 0, when = window;
            int interval = 0;
            for (int i = 0; i < s.inv.hotbarItems.length; i++) {
                var w = s.inv.weapons[i];
                if (w == null) continue;
                if (i == spent) w = emptyHand(s);
                double ready = i == spent ? busy + Math.ceil(w.cooldown() - 0.5)
                        : i != slot ? Math.max(s.inv.slotLock, busy) + 1 + Math.ceil(w.cooldown() - 0.5)
                        : i != s.inv.selected ? Math.max(busy, 1 + Math.ceil(w.cooldown() - 0.5))
                        : Math.max(busy, Mechanics.ticksToReady(s.self.attackProgress, s.self.attackPerTick, 1));
                double reach = w.maxReach() + w.margin();
                double arrive = Double.isNaN(separation) ? arrival(reach, busy) : busy + approach(separation, reach);
                if (lastHit >= 0) ready = Math.max(ready, lastHit + spacing(w));
                double first = Math.max(ready, Math.max(arrive, foe.hurtTime - foe.viewDelay));
                int spacing = spacing(w);
                double count = swings(first, spacing, window);
                double dealt = damage(w) * count;
                // Compare like opportunities. On either side of a launch the
                // reflex can fit a descending hit inside the recharge. A hit
                // received during ascent can spoil that timing.
                if (jump != null && count > 0 && jump.critTicks() > 0) {
                    double falls = spacing >= jump.airTicks() ? Math.max(0, count - 1) : 0;
                    boolean ground = !Double.isNaN(separation) || s.self.onGround;
                    boolean available = ground ? first - busy >= jump.critFrom()
                            : s.self.fallDistance > 0 && s.self.vel.y() < 0 && !s.self.sprinting
                            && first < Ballistics.ticksToLand(s.self.pos.y() - DiveForecast.support(s), s.self.vel.y());
                    if (available) falls += Math.min(1, count);
                    double raw = w.damage() + 0.5 * (w.damage() - w.traits().enchant());
                    double crit = foe.meleeTaken(raw, (int) Math.round(w.traits().pierce() / 0.15));
                    double risk = Math.min(1, jump.critFrom() / period * share);
                    dealt += (crit - damage(w)) * falls * (1 - risk);
                }
                if (dealt > best || dealt == best && first < when) {
                    best = dealt;
                    when = first;
                    interval = spacing;
                }
            }
            return new Return(when, best, busy, interval);
        }
    }

    static double melee(Snapshot s, int slot, int busy) {
        return new Clock(s).exchange(s, slot, busy).dealt;
    }

    public void play(Snapshot s, IntentSink out, AimTrack.Frame frame) {
        var t = s.target();
        var arrow = s.inv.uses[line.item].arrow();
        Snapshot.Flight shot = null;
        if (line.action == Action.FIRE) shot = s.host.shots.predict(s, t, 1, arrow, false);
        if (line.action == Action.HOLD && arrow != null && !arrow.crossbow() && s.host.shots instanceof ShotLead lead) {
            double speed = arrow.trident() ? arrow.speed() : Ballistics.bowSpeed(s.self.useTicks + 1);
            if (speed >= Ballistics.ARROW_SPEED * 0.1) {
                var from = ShotLaunch.of(s, arrow, false);
                shot = lead.solve(from.muzzle(), t.viewDelay + AIM_TO_LAUNCH, 0.5, t.height(), from.launch(), speed, false);
            }
        }
        boolean turn = spin != null && (!observed(t) || event - tick <= spin.turn(s));
        Aim aim = turn ? new Aim(s.self.eye.add(spin.look().scale(Ballistics.REACH)))
                : shot != null ? new Aim(s.self.eye.add(Ballistics.direction(shot.yaw(), shot.pitch()).scale(Ballistics.REACH)))
                : frame != null ? frame.compute() : new Aim(t.nearestPoint(s.self.eye, 0));
        hand = Intent.of(this).select(line.slot).put(Channel.LOOK, aim);
        switch (line.action) {
            case SELECT -> {}
            case PRESS, FIRE -> hand.put(Channel.MOUSE_R, Button.CLICK);
            case HOLD -> hand.put(Channel.MOUSE_R, Button.HOLD);
            case RELEASE -> hand.put(Channel.MOUSE_R, Button.RELEASE);
        }
        if ((heldUse.spin() > 0 && s.self.useTicks + 1 >= Ballistics.TRIDENT_MIN_USE
                || arrow != null && arrow.trident()) && s.self.usingItem) {
            // A bare STOP_USE fires a charged trident. Register the draw with
            // InputTick so dropping it cancels by slot change or hand swap.
            hand.chargedOffhand = s.self.usingOff;
            if (line.action == Action.HOLD || line.gain > 0)
                ItemUse.releaseWhen(hand, s.self.usingOff ? s.inv.offhand : s.inv.hotbarItems[line.slot],
                        line.action == Action.RELEASE);
            if (arrow != null && s.self.useTicks + 1 >= arrow.charge()) casts.draw(s, line.item, predicted);
        }
        out.submit(hand);
    }
}
