package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Contact;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Mechanics;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Snapshot.BuffView.Bottle;
import io.github.noncontextual.playerecho.brain.core.Snapshot.BuffView.Dose;
import io.github.noncontextual.playerecho.brain.core.SplashPath;
import io.github.noncontextual.playerecho.brain.core.StyleDrift;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.WaterFlow;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;

/** 往自己身上扔一瓶喷溅药值多少生命点。只看瓶子的属性（{@link Dose}），不认药名 */
public final class SplashValue {
    private SplashValue() {}

    private record Estimate(ActionEffect bottle, double benefit, double strength) {}

    /** follow = {@link #follow}，扔完以后多出来的打法值多少 */
    public static double score(Snapshot s, Bottle b, SplashPath.Hit hit, double follow) {
        var e = estimate(s, b, hit, s.inv.fetchTicks);
        return NeedValue.worth(s, e.benefit + follow + e.bottle.net(), e.bottle.handsFree());
    }

    /**
     * 药效上身那一刻去做已有的动作，比不扔（现在做，或者同样等到那一刻做）多值多少；不扔有更好的办法时为负。
     * 只看到药效上身那一刻两个人在哪，再往后他怎么走不管。
     * 只有改变接触伤害的药要问；一次要把倒水、倒岩浆整套比三遍，调用方隔几 tick 问一次
     */
    public static double follow(SkillContext c, Bottle b, SplashPath.Hit hit) {
        var s = c.snap;
        Dose d = b.dose();
        if (!d.fire() && d.cover() <= 0) return 0;
        var e = estimate(s, b, hit, s.inv.fetchTicks);
        var mine = Contact.Body.self(s);
        var drunk = new Contact.Body(mine.pos(), mine.velocity(), mine.contact().with(d, d.duration(e.strength)));
        if (drunk.equals(mine)) return 0;
        var t = s.target();
        double at = e.bottle.arrives(), later = NeedValue.H / (NeedValue.H + at);
        Contact.Body his = null, met = null, wet = null;
        if (t != null) {
            his = Contact.Body.seen(t);
            met = new Contact.Body(Footing.after(s.self.pos, t, at), his.velocity(), his.contact());
            wet = new Contact.Body(met.pos(), met.velocity(), his.contact().with(d, d.duration(received(s, hit, t, at))));
        }
        return BodyPlay.best(c, drunk, wet) * later - Math.max(BodyPlay.best(c, mine, his), BodyPlay.best(c, mine, met) * later);
    }

    public static void offer(SkillContext c, Composition.Window w, Bottle b) {
        var hit = SplashPath.offer(c.snap);
        if (hit == null || !hit.aligned()) return;
        var estimate = estimate(c.snap, b, hit, Fetch.ticks(c.habit));
        if (estimate.benefit > 0) w.apply(b.selector(), estimate.bottle, estimate.benefit, 0);
    }

    /** 第 at tick 爆开时他溅到几成 */
    private static double received(Snapshot s, SplashPath.Hit hit, Snapshot.EnemyView e, double at) {
        if (hit != null) return hit.on(e, 0);
        Vec3 next = e.pos.add(e.lead().scale(at));
        return Mechanics.splashStrength(s.self.pos.add(Mechanics.splashDrift(s, 90)), next, next.add(e.eye.sub(e.pos)), 0);
    }

    private static Estimate estimate(Snapshot s, Bottle b, SplashPath.Hit hit, int fetchTicks) {
        Dose d = b.dose();
        int fetch = s.inv.slotOf(b.selector()) >= 0 ? 0 : fetchTicks;
        double at = fetch + (hit == null ? NeedValue.SPLASH_TICKS : NeedValue.THROW_TICKS + hit.ticks());
        double strength = hit != null ? hit.strength()
                : Mechanics.splashStrength(s.self.pos.add(Mechanics.splashDrift(s, 90)), s.self.pos, s.self.eye, 0);
        double fight = s.target() == null ? NeedValue.H : NeedValue.fight(s, contact(s, d.run(), at));
        double gain = benefit(s, d, at, at + d.duration(strength), fight, strength);
        double target = 0, others = 0;
        for (var e : s.locatedEnemies()) {
            double got = received(s, hit, e, at);
            double share = shared(s, d, e, at, at + d.duration(got), fight, got);
            if (e == s.target()) target = share;
            else others += share;
        }
        return new Estimate(NeedValue.bottle(s, hit, 0, fetch, b.selector(), 0, target, others), gain, strength);
    }

    public static void renew(SkillContext c, Composition.Window w) {
        var s = c.snap;
        var dose = s.buff.invisibility;
        var hit = SplashPath.offer(s);
        if (dose == null || hit == null || !hit.aligned() || dose.ticks() <= 0) return;
        int duration = dose.duration(hit.strength());
        if (duration < c.habit.required("invisibility.refreshBelow")) return;
        int fetch = s.inv.slotOf(ItemIds.SPLASH_INVIS) >= 0 ? 0 : Fetch.ticks(c.habit);
        var bottle = NeedValue.bottle(s, hit, 0, fetch, ItemIds.SPLASH_INVIS, 0, 0, 0);
        double left = Math.max(0, s.self.invisibilityTicks - bottle.arrives());
        double gained = s.inv.invisValue * Math.max(0, duration - left) / dose.ticks();
        w.apply(ItemIds.SPLASH_INVIS, bottle, gained, Composition.HANDS);
    }

    /** 从 at 到 end 身上有药：多打的、少挨的、多回的，加上因此少死的可能；打斗算到 fight，火算到它自己灭 */
    private static double benefit(Snapshot s, Dose d, double at, double end, double fight, double strength) {
        var me = s.self;
        double healed = Math.min(Math.max(0, me.maxHp - me.hp), Math.round(d.healing() * strength));
        double sure = healed + (d.fire() ? unburnt(s, at, end) : 0);
        double until = Math.min(fight, end), window = Math.min(NeedValue.H, until);
        double saved = sure + spared(s, d, at, until, healed), soon = until == window ? saved : sure + spared(s, d, at, window, healed);
        double more = extra(s, d, at, until, end) + saved;
        if (soon <= 0) return more;
        double lost = NeedValue.during(s, NeedValue.H) + Contact.trapped(s, Contact.burning(s), Contact.out(s), Double.MAX_VALUE);
        double hp = me.hp + me.absorption;
        return more + NeedValue.DEATH * (NeedValue.death(lost, hp) - NeedValue.death(Math.max(0, lost - soon), hp));
    }

    /** 从 at 到 end 不怕火少掉多少：身上正烧着的，加上够得着我的人手里那桶泼过来的 */
    private static double unburnt(Snapshot s, double at, double end) {
        int out = Contact.out(s), burning = Contact.burning(s);
        double until = Math.min(burning, end), from = Math.min(burning, at);
        double saved = until <= from ? 0 : Contact.trapped(s, until, out, until) - Contact.trapped(s, from, out, from);
        if (out > 0) return saved;
        for (var e : s.locatedEnemies()) {
            var f = e.heldFluid;
            if (f == null || f.damage <= 0 || e.eye.sub(s.self.pos).length() > Ballistics.REACH) continue;
            var body = Contact.self(s);
            int enter = (int) Math.ceil(at), leave = enter + f.crossing(WaterFlow.cell(s.self.pos), s.self.pos, s.self.vel);
            int span = (int) Math.min(end, leave + f.ignite);
            return saved + Math.max(0, body.loss(span, f, enter, leave, span) - body.loss(span, null, 0, 0, span));
        }
        return saved;
    }

    /** 从 at 到 end 再生多回的、抗性少挨的 */
    private static double spared(Snapshot s, Dose d, double at, double end, double healed) {
        if (end <= at) return 0;
        var b = s.buff;
        double value = 0;
        if (d.regen() > 0) {
            double running = b.regenRate * Math.min(end, b.regenTicks);
            double overlap = b.regenRate * Math.max(0, Math.min(end, b.regenTicks) - at);
            value += Math.max(0, Math.min(s.self.maxHp - s.self.hp - healed + NeedValue.during(s, end) - running, (end - at) * d.regen() - overlap));
        }
        if (d.cover() > 0) {
            double from = Math.max(at, b.resistanceTicks);
            double met = s.target() == null || s.ceasefire ? end : Math.max(from, contact(s, d.run(), at));
            for (var e : s.locatedEnemies()) value += d.cover() * hurt(s, e, e == s.target() ? met : from, end);
        }
        return value;
    }

    /** 从 at 到 end 多打出去的；没人可打、在赶路时是早到首领身边的 */
    private static double extra(Snapshot s, Dose d, double at, double end, double lasts) {
        var b = s.buff;
        var t = s.target();
        double had = d.run() > 0 ? b.speedTicks : 0;
        if (t == null) {
            double pace = Math.max(1e-6, 1 + d.run()), from = Math.max(at, had);
            double left = s.commandMove && b.leaderDist > 0 ? b.leaderDist - from * SwitchCost.RUN : 0;
            return left <= 0 ? 0 : d.run() * Math.clamp(left / (SwitchCost.RUN * pace), 0, Math.max(0, lasts - from)) * NeedValue.IDLE;
        }
        if (s.ceasefire || end <= at) return 0;
        double plain = contact(s, 0, at), changed = contact(s, d.run(), at), rate = AttackUtility.meleeRate(s), value = 0;
        if (d.damage() != 0) {
            double base = AttackUtility.meleePower(s) - s.inv.might;
            value += struck(s, Math.max(at, d.damage() > 0 ? b.strengthTicks : 0), end, changed) * rate
                    * (t.meleeTaken(Math.max(0, base + d.damage()), 0) - t.meleeTaken(base, 0));
        }
        // 头一次够到他早多久就早打多久，也早挨多久；每两刀之间追他的那段按跑速变
        if (d.run() != 0 && !s.self.gliding) {
            double sooner = Math.min(end, plain) - Math.min(end, changed);
            if (plain > at && !Double.isInfinite(plain)) sooner *= 1 - Math.clamp(had - at, 0, plain - at) / (plain - at);
            value += sooner * Math.max(0, NeedValue.pace(s, t) - (NeedValue.ranged(t) ? 0 : NeedValue.contactRate(s, t)))
                    + struck(s, Math.max(at, had), end, changed) * (AttackUtility.meleeRate(s, d.run()) / rate - 1) * NeedValue.pace(s, t);
        }
        return value;
    }

    /** 我的刀第一次够到他是第几 tick：从 at 起跑速乘上 1 + run。这一窗在退或在回血，最早下一窗才打 */
    private static double contact(Snapshot s, double run, double at) {
        double closing = AttackUtility.closingSpeed(s), start = SwitchCost.meleeEta(s, closing);
        if (run != 0 && start > at) {
            double walk = SwitchCost.meleeEta(s, closing + SwitchCost.RUN * run);
            start = at + (Double.isInfinite(start) ? walk : walk * (1 - at / start));
        }
        return s.need == Need.AVOID || s.need == Need.HEAL ? Math.max(NeedValue.H, start) : start;
    }

    /** from 到 end 之间够得到他的 tick 数 */
    private static double struck(Snapshot s, double from, double end, double start) {
        if (NeedValue.crossing(s, s.target())) {
            var out = NeedValue.output(s);
            return Math.max(0, out.ticks(from) - out.ticks(end));
        }
        return Math.max(0, end - Math.max(from, start));
    }

    private static double hurt(Snapshot s, Snapshot.EnemyView e, double from, double end) {
        return from >= end ? 0 : Math.max(0, NeedValue.from(s, e, end) - NeedValue.from(s, e, from));
    }

    /** 他也溅到 got 成：他多回的、少烧的、多打我的 */
    private static double shared(Snapshot s, Dose d, Snapshot.EnemyView e, double at, double lasts, double fight, double got) {
        double missing = Math.max(0, StyleDrift.FULL_HP - (e == s.target() ? s.foeEhp : e.foeEhp));
        double value = Math.min(missing, Math.round(d.healing() * got)), end = Math.min(fight, lasts);
        if (d.fire() && Math.min(NeedValue.H, lasts) > at) {
            var body = Contact.seen(e);
            int from = (int) at, until = (int) Math.min(NeedValue.H, lasts);
            value += body.loss(until, e.fluid, 0, until, until) - body.loss(from, e.fluid, 0, from, from);
        }
        if (end <= at) return value;
        value += Math.min(missing - Math.min(missing, value), (end - at) * d.regen());
        if (d.damage() > 0 && !NeedValue.ranged(e)) {
            double blow = e.blowAgainst(s.self);
            double damage = NeedValue.from(s, e, end) - NeedValue.from(s, e, at);
            if (blow > 0) value += damage * e.extraDamage(s.self, d.damage()) / blow;
        }
        if (e == s.target() && d.cover() > 0) {
            value += struck(s, at, end, contact(s, 0, at)) * NeedValue.pace(s, e) * d.cover();
        }
        if (d.run() != 0 && !e.gliding && !NeedValue.ranged(e)) {
            double walk = Math.max(0, Math.min(end, NeedValue.arrival(e)) - at);
            value += walk * d.run() * NeedValue.contactRate(s, e);
        }
        return Math.max(0, value);
    }
}
