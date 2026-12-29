package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.HealingFood;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.WeaponProfile;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.ActionBook;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.Predicate;

/** COMPOSE1227 */
public final class Composition {
    public static final int CONTACT = 1, SURFACE = 2, SEPARATION = 4, HANDS = 8, HEALTH = 16, EQUIPMENT = 32;
    private static final int LIMIT = 32;
    private static final ActionBook.Key<Composition> BOOK = new ActionBook.Key<>(Composition::new);

    @FunctionalInterface
    public interface Preview {
        void project(SkillContext c, Window window);
    }

    public interface AirContact extends Skill.HandOffer {
        boolean present(Snapshot s);
        double approach(SkillContext c, FlightPass pass);
        default double intercept(SkillContext c, Snapshot.ThreatView foe, Vec3 look) { return 0; }
    }

    public abstract static class WeaponAction implements FightStyle.Hand, AirContact {
        protected WeaponProfile weapon;
        final WeaponTrace trace = new WeaponTrace();
        protected double intercept(SkillContext c, Snapshot.ThreatView foe, Vec3 look, WeaponProfile p) { return 0; }
        protected abstract boolean accepts(WeaponProfile p);
        @Override public final boolean present(Snapshot s) {
            var slots = s.mace.weapons;
            for (int i = 0; i < slots.size(); i++) if (accepts(slots.get(i))) return true;
            return false;
        }
        @Override public final double intercept(SkillContext c, Snapshot.ThreatView foe, Vec3 look) {
            double best = 0;
            var slots = c.snap.mace.weapons;
            for (int i = 0; i < slots.size(); i++) {
                var p = slots.get(i);
                if (accepts(p) && p.selectable(c.snap)) best = Math.max(best, intercept(c, foe, look, p));
            }
            return best;
        }
        protected abstract void project(SkillContext c, Window window, WeaponProfile profile);
        protected abstract double followUp(SkillContext c, WeaponProfile p, Footing.Scene scene);
        protected abstract double approach(SkillContext c, WeaponProfile p, FlightPass pass);

        @Override public final double approach(SkillContext c, FlightPass pass) {
            double best = 0;
            var slots = c.snap.mace.weapons;
            for (int i = 0; i < slots.size(); i++) {
                var p = slots.get(i);
                if (accepts(p) && p.selectable(c.snap)) best = Math.max(best, approach(c, p, pass));
            }
            return best;
        }

        protected static boolean available(Snapshot s, WeaponProfile p) {
            return p != null && p.equals(s.mace.weapon(p.slot())) && p.selectable(s);
        }

        @Override public final void registerActions(SkillContext c) {
            add(c, this, HANDS, this::present, (ctx, w) -> {
                if (!ready(ctx)) return;
                var weapons = ctx.snap.mace.weapons;
                for (int i = 0; i < weapons.size(); i++) {
                    var p = weapons.get(i);
                    if (!accepts(p) || !p.selectable(ctx.snap)) continue;
                    w.option(p.slot());
                    project(ctx, w, p);
                }
            }, slot -> weapon = c.snap.mace.weapon(slot));
            add(c, this, CONTACT | SURFACE, (ctx, w) -> {
                var s = ctx.snap;
                if (s.mace.weapons.isEmpty() || s.target() == null || !s.target().visible || s.ceasefire
                        || s.combatDefendOnly || s.self.gliding) return;
                var weapons = s.mace.weapons;
                for (int i = 0; i < weapons.size(); i++) {
                    var p = weapons.get(i);
                    if (accepts(p) && p.selectable(s)) w.finish(followUp(ctx, p, w.terrain()));
                }
            });
        }
    }

    private record Entry(Skill skill, SkillContext c, int reads, Predicate<Snapshot> liveOnly,
                         Preview preview, IntConsumer select) {}

    public static void add(SkillContext c, Skill skill, int reads, Preview preview) {
        add(c, skill, reads, null, preview);
    }

    public static void add(SkillContext c, Skill skill, int reads, Predicate<Snapshot> liveOnly, Preview preview) {
        add(c, skill, reads, liveOnly, preview, null);
    }

    public static void add(SkillContext c, Skill skill, int reads, Predicate<Snapshot> liveOnly, Preview preview, IntConsumer select) {
        var book = BOOK.register(c);
        var entry = new Entry(skill, c, reads, liveOnly, preview, select);
        if (liveOnly == null) book.entries.add(entry);
        if ((reads & HANDS) != 0) {
            book.hands.add(entry);
            if (skill instanceof AirContact contact) book.contacts.add(new ContactOffer(contact, c));
        }
    }

    // CROSSING1228：后继借用本轮已知的航向和准入，不能选择槽位或提交输入。
    public static void addTimed(SkillContext c, Skill skill, int after, Predicate<Snapshot> present, Preview preview, IntConsumer select) {
        add(c, skill, HANDS, present, preview, select);
        var book = BOOK.get(c);
        book.entries.add(new Entry(skill, c, after, s -> book.live != null && present.test(s) && book.live.test(skill), preview, null));
    }

    private record ContactOffer(AirContact action, SkillContext context) {
        boolean enabled(Snapshot s) {
            return action.present(s) && action.tier(context.habit) > 0;
        }
        boolean wanted(Snapshot s) {
            return enabled(s) && action.tagWeight(s.needTags) > 0;
        }
    }
    private final List<ContactOffer> contacts = new ArrayList<>();
    private final List<Entry> entries = new ArrayList<>(), hands = new ArrayList<>();
    private final Window root = new Window();
    private final Window[] futures = new Window[LIMIT];
    private int remaining, count;
    private Snapshot s;
    private List<Snapshot.EnemyView> enemies;
    private Predicate<Skill> live;
    private NeedValue.Output output;
    private double initialRisk;

    private Composition() {}

    private Window start(Snapshot snapshot) {
        s = snapshot;
        remaining = LIMIT;
        count = 0;
        enemies = null;
        output = null;
        live = null;
        return root;
    }

    private double compare(int changed) {
        root.search(changed);
        while (count > 0 && remaining > 0) {
            int top = 0;
            for (int i = 1; i < count; i++) if (futures[i].ahead(futures[top])) top = i;
            var next = futures[top];
            futures[top] = futures[--count];
            futures[count] = next;
            for (int i = 0; i < count; i++) if (futures[i].from == next.from) futures[i].extra = true;
            next.search(next.changed);
            if (next.best > root.best) {
                root.best = next.best;
                root.first = next.from;
                root.picked = next.source;
            }
        }
        return root.best;
    }

    public final class Window {
        private Footing.Scene terrain;
        private double start, observed, clearUntil, gap, taken, restored, healed, net, risk, best;
        private boolean extra;
        private Opening.Bid route;
        private int option, picked, source, changed, offset;
        private Entry active, first, from;
        private String consumed;
        private HealingFood.Kind eaten;

        private Window() {}

        private boolean ahead(Window other) {
            if (extra != other.extra) return !extra;
            return best > other.best || best == other.best && start < other.start;
        }
        public Footing.Scene terrain() { return terrain; }
        public double gap() { return gap; }
        public double time() { return start; }
        public void option(int index) { option = index; }
        public boolean live() { return this == root && live != null; }
        public double missing() { return Math.max(0, s.self.maxHp - s.self.hp - healed); }

        private double recovery(double after) {
            if (eaten == null || healed <= 0) return restored;
            return restored - healed + Math.min(healed, HealingFood.restored(s, eaten, after));
        }

        private void reset(Footing.Scene scene, double at, double distance, double loss, Opening.Bid route) {
            terrain = scene;
            start = observed = at;
            gap = distance;
            clearUntil = at + distance / NeedValue.CLOSE_SPEED;
            this.route = route;
            taken = route == null ? loss : route.lossAt(s, at);
            active = first = null;
            restored = healed = net = 0;
            double hp = s.self.hp + s.self.absorption;
            initialRisk = NeedValue.death(0, hp);
            risk = taken == 0 ? initialRisk : NeedValue.death(taken, hp);
            best = route == null ? -loss - NeedValue.DEATH * risk : -NeedValue.loss(s, loss);
        }

        private void search(int changed) {
            if (start >= NeedValue.H) return;
            var choices = live() ? hands : entries;
            Skill previous = null;
            boolean enabled = false;
            for (int i = 0; i < choices.size() && remaining > 0; i++) {
                Entry e = choices.get(i);
                if ((e.reads & changed) == 0 || from == e) continue;
                if (e.liveOnly != null && !e.liveOnly.test(s)) continue;
                Skill k = e.skill;
                if (previous != k) {
                    previous = k;
                    enabled = (!s.self.firingFromSeat() || k.supportsMountedFire())
                            && k.tier(e.c.habit) > 0 && k.tagWeight(s.needTags) > 0 && (!live() || live.test(k));
                }
                if (!enabled) continue;
                remaining--;
                active = e;
                option = -1;
                offset = count;
                e.preview.project(e.c, this);
            }
        }

        public void finish(double value) {
            if (value > best) {
                best = value;
                first = active;
                picked = option;
            }
        }

        public void apply(String selector, ActionEffect effect, double later, int changes) {
            apply(selector, effect, later, changes, null, 0, null, 0, false);
        }

        public void apply(String selector, ActionEffect effect, double later, int changes,
                          Snapshot.EnemyView predicted, double incoming) {
            apply(selector, effect, later, changes, predicted, incoming, null, 0, false);
        }

        // BOLT1228：命中收益只进整窗净值，弹着前不改变敌人状态或威胁。
        public void projectile(ActionEffect effect, boolean freeOnRelease) {
            apply(null, after(effect, Math.ceil(start) - start), 0, HANDS, null, 0, null, 0, freeOnRelease);
        }

        // HAND1227
        void strike(ActionEffect effect, double later, Snapshot.EnemyView predicted, double incoming) {
            apply(null, effect, later, HANDS, predicted, incoming, null, SwitchCost.rearm(s), false);
        }

        private void apply(String selector, ActionEffect effect, double later, int changes,
                           Snapshot.EnemyView predicted, double incoming, HealingFood.Kind food, double rearm, boolean freeOnRelease) {
            if (effect == null || effect.arrives() <= 0 || start + effect.arrives() > NeedValue.H) return;
            if (selector != null) {
                int stock = s.inv.count(selector);
                if (stock <= 0) {
                    if (!s.inv.has(selector)) return;
                    stock = 1;
                }
                if (stock == 1 && selector.equals(consumed)) return;
            }
            double arrival = start + effect.arrives();
            // 飞行途中手上的动作不改身体往哪走：只算手被占住时挨的打，东西出手以后挨的，扔不扔都一样
            double tied = live == null ? arrival : Math.min(arrival, start + effect.handsFree());
            double before = route == null ? taken : route.lossAt(s, tied);
            if (route == null) {
                if (enemies == null) enemies = s.locatedEnemies();
                for (int i = 0; i < enemies.size(); i++) {
                    var foe = enemies.get(i);
                    if (foe == predicted) {
                        before += Math.max(0, incoming);
                        continue;
                    }
                    if (live != null && NeedValue.crossing(s, foe)) {
                        before += Math.max(0, NeedValue.from(s, foe, tied) - NeedValue.from(s, foe, observed));
                        continue;
                    }
                    double from = Math.max(observed, NeedValue.arrival(foe));
                    if (!NeedValue.ranged(foe)) from = Math.max(from, clearUntil);
                    before += NeedValue.contactRate(s, foe) * Math.max(0, tied - from);
                }
            }
            if (live != null) before = Math.max(before, NeedValue.smashDuring(s, tied));
            double hp = s.self.hp + s.self.absorption + recovery(arrival - observed);
            // ARRIVAL1228: the preceding effect was already valued at its own release time.
            double injury = Math.min(0, effect.self());
            double death = Math.max(risk, NeedValue.death(before - injury, hp));
            double alive = NeedValue.survival(death, initialRisk);
            double pending = (effect.self() - injury + later) * NeedValue.H / (NeedValue.H + start)
                    - effect.target() - effect.others();
            double gain = net + alive * pending + injury - effect.cost();
            double resume = Math.max(clearUntil, start + effect.handsFree() + rearm);
            if (route != null) {
                resume = Math.max(resume, route.after().hitAt());
                if (food != null) resume = Math.max(resume, arrival + SwitchCost.rearm(s));
            }
            if (output == null) output = live != null && io.github.noncontextual.playerecho.brain.skill.melee.MeleeSkill.mainWeapon(active.c) == null
                    ? NeedValue.Output.NONE : NeedValue.output(s);
            double total = route == null ? before : route.after().loss();
            double finalRisk = route == null ? death : Math.max(death,
                    NeedValue.death(total, s.self.hp + s.self.absorption + restored + effect.self()));
            double value = gain - total - NeedValue.DEATH * finalRisk + alive * output.value(resume);
            if (live != null) value -= output.value(0);
            double elapsed = freeOnRelease ? effect.handsFree() : Math.max(effect.arrives(), effect.handsFree());
            finish(value);
            if (this != root || changes == 0 || start + elapsed >= NeedValue.H || remaining == 0) return;
            double recover = food == null ? effect.self() : Math.max(0, effect.self() - HealingFood.absorptionGain(s, food));
            for (int i = offset; i < count; i++) {
                var other = futures[i];
                if (other.eaten != food || other.changed != changes || other.start != start + elapsed
                        || other.observed != tied || other.taken != before
                        || other.risk != death || other.restored != effect.self() || other.healed != recover
                        || !java.util.Objects.equals(selector, other.consumed)) continue;
                if (value > other.best) {
                    other.source = option;
                    other.best = value;
                    other.net = gain;
                }
                return;
            }
            if (count >= futures.length) return;
            var next = futures[count];
            if (next == null) futures[count] = next = new Window();
            count++;
            next.terrain = terrain;
            next.start = start + elapsed;
            next.observed = tied;
            next.clearUntil = clearUntil;
            next.gap = Math.max(0, gap - elapsed * NeedValue.CLOSE_SPEED);
            next.taken = before;
            next.route = route;
            next.from = active;
            next.consumed = selector;
            next.eaten = food;
            next.changed = changes;
            next.source = option;
            next.extra = false;
            next.best = value;
            next.restored = effect.self();
            next.healed = recover;
            next.net = gain;
            next.risk = death;
        }
    }

    public static boolean hasAirContact(SkillContext c) {
        var book = BOOK.get(c);
        if (book != null) {
            for (int i = 0; i < book.contacts.size(); i++)
                if (book.contacts.get(i).enabled(c.snap)) return true;
        }
        return false;
    }

    public static double flightFit(SkillContext c, int id, Vec3 point, Vec3 velocity, Displacement.Launch launch) {
        var pass = pass(c, id, point, velocity, launch);
        return pass == null ? 0 : pass.fit(c.snap, BOOK.get(c).contact(c.snap, pass));
    }

    /** 飞过去戳一下净赚多少生命点；戳不到为 NaN */
    public static double flightNet(SkillContext c, int id, Vec3 point, Vec3 velocity, Displacement.Launch launch) {
        var pass = pass(c, id, point, velocity, launch);
        return pass == null ? Double.NaN : pass.net(c.snap, BOOK.get(c).contact(c.snap, pass));
    }

    private static FlightPass pass(SkillContext c, int id, Vec3 point, Vec3 velocity, Displacement.Launch launch) {
        var book = BOOK.get(c);
        var s = c.snap;
        if (book == null || launch == null || !s.handsFree() || s.mainHeld() || s.self.usingItem || s.ceasefire || s.combatDefendOnly) return null;
        var t = s.target();
        Snapshot.ThreatView other = null;
        if (t == null || t.id != id || !t.visible) {
            t = null;
            for (int i = 0; i < s.threats.size(); i++) {
                var v = s.threats.get(i);
                if (v.id == id && v.visible) { other = v; break; }
            }
            if (other == null) return null;
        }
        return FlightPass.predict(s, t, other, point, velocity, null, launch);
    }

    public static double chaseBalance(SkillContext c, Vec3 goal, Displacement.Launch launch) {
        var book = BOOK.get(c);
        var s = c.snap;
        var t = s.target();
        if (book == null || launch == null || goal == null || t == null || !t.visible || s.ceasefire || s.combatDefendOnly) return 0;
        double middle = t.gliding ? io.github.noncontextual.playerecho.brain.core.Ballistics.BODY_HALF_WIDTH : .5 * t.height();
        var centre = new Vec3(t.pos.x(), t.pos.y() + middle, t.pos.z());
        var aim = new Vec3(goal.x(), goal.y() + middle, goal.z());
        var pass = FlightPass.predict(s, t, null, centre, t.lead(), aim, launch);
        if (pass == null) return 0;
        boolean canHit = s.handsFree() && !s.mainHeld() && !s.self.usingItem;
        return (canHit ? book.contact(s, pass) : 0) - pass.loss();
    }

    private double contact(Snapshot s, FlightPass pass) {
        double best = 0;
        for (int i = 0; i < contacts.size(); i++) {
            var e = contacts.get(i);
            if (e.wanted(s)) best = Math.max(best, e.action.approach(e.context, pass));
        }
        return best;
    }

    public static double intercept(SkillContext c, Snapshot.ThreatView foe, Vec3 look) {
        var book = BOOK.get(c);
        if (book == null || !foe.visible || !c.snap.handsFree() || c.snap.mainHeld() || c.snap.self.usingItem) return 0;
        double best = 0;
        for (int i = 0; i < book.contacts.size(); i++) {
            var e = book.contacts.get(i);
            if (e.wanted(c.snap) && e.action.ready(e.context))
                best = Math.max(best, e.action.intercept(e.context, foe, look));
        }
        return best;
    }

    public static Skill partner(SkillContext c, Predicate<Skill> allowed) {
        var book = BOOK.get(c);
        if (book == null) return null;
        var w = book.start(c.snap);
        book.live = allowed;
        w.reset(Footing.Scene.NOW, 0, 0, 0, null);
        book.compare(HANDS);
        if (w.first == null) return null;
        if (w.first.select != null) w.first.select.accept(w.picked);
        return w.first.skill;
    }

    public static double after(SkillContext c, Footing.Scene scene) {
        var book = BOOK.get(c);
        if (book == null) return 0;
        var w = book.start(c.snap);
        w.reset(scene, scene.busy(), 0, 0, null);
        w.best = 0;
        return book.compare(CONTACT | SURFACE);
    }

    static double afterGap(SkillContext c, double at, double gap, double taken, Opening.Bid route) {
        var book = BOOK.get(c);
        if (book == null) return -NeedValue.loss(c.snap, taken);
        var w = book.start(c.snap);
        w.reset(Footing.Scene.NOW, at, gap, taken, route);
        return book.compare(SEPARATION | HANDS);
    }

    /** 晚 wait tick 才动手的同一件事 */
    private static ActionEffect after(ActionEffect e, double wait) {
        return wait <= 0 || e.arrives() <= 0 ? e
                : new ActionEffect(wait + e.handsFree(), wait + e.arrives(), e.self(), e.target(), e.others(), e.cost());
    }

    /** wait = 走到这一步以后还要等几 tick 才开得了口（Sustain 给） */
    public static void meal(SkillContext c, Window w, double wait) {
        double horizon = NeedValue.H - w.time() - wait;
        if (horizon <= 0 || !HealingFood.healPays(c.snap)) return;
        var s = c.snap;
        double cap = w.missing() + HealingFood.absorptionGain(s);
        var bite = NeedValue.meal(s, horizon).limited(cap);
        w.apply(HealingFood.selector(s), after(bite, wait), Math.min(cap, HealingFood.mealValue(s, horizon)) - bite.self(), HEALTH | HANDS,
                null, 0, HealingFood.apple(s), 0, false);
    }

    public static void consume(SkillContext c, Window w, String selector, HealingFood.Kind kind) {
        var s = c.snap;
        int delay = HealingFood.remaining(s, selector);
        if (delay > NeedValue.H - w.time()) return;
        double utility = HealingFood.nourishment(s, kind, 0);
        double heal = Math.min(w.missing(), HealingFood.restored(s, kind, NeedValue.H - w.time() - delay));
        if (utility + heal <= 0) return;
        double shield = HealingFood.absorptionGain(s, kind);
        var meal = new ActionEffect(delay, delay, shield + heal, 0, 0, 0);
        w.apply(selector, meal, utility - shield, HEALTH | HANDS, null, 0, kind, 0, false);
    }

    public static void splash(SkillContext c, Window w, double wait) {
        var s = c.snap;
        if (s.buff.healInFlight || !s.buff.hasHealing(s.inv) || w.missing() <= 0) return;
        int fetch = s.inv.slotOf(Snapshot.BuffView.HEALING) >= 0 ? 0
                : io.github.noncontextual.playerecho.brain.control.Fetch.ticks(c.habit);
        var fx = NeedValue.splashGain(s, w.gap(), fetch);
        if (fx.self() <= 0) return;
        w.apply(s.inv.has(Snapshot.BuffView.HEALING) ? Snapshot.BuffView.HEALING : null,
                after(fx.limited(w.missing()), wait), 0, HEALTH | HANDS);
    }
}
