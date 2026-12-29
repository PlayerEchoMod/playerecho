package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.ItemUse;
import io.github.noncontextual.playerecho.brain.core.ItemValue;
import io.github.noncontextual.playerecho.brain.core.Mechanics;
import io.github.noncontextual.playerecho.brain.core.ShieldFront;
import io.github.noncontextual.playerecho.brain.core.Snapshot;

import io.github.noncontextual.playerecho.brain.skill.melee.Exchange;

import static io.github.noncontextual.playerecho.brain.skill.style.NeedValue.H;

/** BOWUSE1228 */
record ShotValue(double dealt, double value) {
    static boolean comparing(Snapshot s) {
        return s.host.shots != null && (s.host.bow != null || s.host.crossbow != null)
                && s.target() != null && s.target().visible && !s.self.gliding;
    }

    static double bowRelease(Snapshot s) {
        return 1 + (s.inv.bowSlot < 0 ? s.inv.fetchTicks : 0)
                + ItemUse.remaining(s, s.inv.bowSlot, ItemIds.BOW, NeedValue.DRAW);
    }

    private static int stock(Snapshot s, AttackUtility.Shot shot) {
        int loose = shot.projectile() == WeaponTrace.Projectile.ROCKET ? s.inv.count(ItemIds.STAR_ROCKET) : s.inv.arrows;
        return loose + (shot.weapon() != null && shot.weapon().loaded() ? 1 : 0);
    }

    static double cost(Snapshot s, AttackUtility.Shot shot) {
        if (shot.projectile() == WeaponTrace.Projectile.ARROW && s.inv.freeArrow) return 0;
        boolean rocket = shot.projectile() == WeaponTrace.Projectile.ROCKET;
        return ItemValue.consumeCost(rocket ? ItemIds.ROCKET : "ARROW", stock(s, shot));
    }

    static double walk(Snapshot s) {
        return melee(s, 0, 0, 0, 0, 0).value;
    }

    static double hits(double first, double period, double end) {
        return Math.max(0, Math.ceil((end - Math.ceil(first)) / Math.max(period, Primitives.HURT_TICKS)));
    }

    static double interval(Snapshot s, Snapshot.EnemyView foe) {
        return s.inv.bestMeleeDmg > 0 || SwitchCost.arm(s) != null
                ? Math.max(Primitives.HURT_TICKS, Math.ceil(1 / AttackUtility.meleeRate(s, foe))) : Primitives.HURT_TICKS;
    }

    private static double contact(Snapshot s, double walk, double impact, double push) {
        var t = s.target();
        if (NeedValue.ranged(t)) return 0;
        double arrival = NeedValue.arrival(t);
        double first = Math.min(walk, arrival + push / NeedValue.CLOSE_SPEED);
        double next = Exchange.answer(t), period = Math.max(t.swingPeriod(), Primitives.HURT_TICKS);
        double before = hits(Math.max(next, arrival), period, H);
        double after = hits(Math.max(next, first), period, H);
        if (push > 0 && impact > arrival) {
            double interrupted = Math.max(next, arrival);
            double landed = hits(interrupted, period, impact);
            double resume = Math.max(interrupted + landed * period, impact + push / NeedValue.CLOSE_SPEED);
            after = landed + hits(Math.min(Math.max(walk, interrupted + landed * period), resume), period, H);
        }
        double extra = (after - before) * period * NeedValue.contactRate(s, t);
        if (extra == 0) return 0;
        double incoming = NeedValue.during(s, H);
        return NeedValue.loss(s, Math.max(0, incoming + extra)) - NeedValue.loss(s, incoming);
    }

    private static ShotValue melee(Snapshot s, double release, double impact, double hit, double chance, double push) {
        var foe = s.target();
        double walk = SwitchCost.walkIn(s, foe, foe.dist, release, push);
        double ready = s.inv.bestMeleeDmg > 0 || SwitchCost.arm(s) != null ? SwitchCost.rearm(s) : Mechanics.attackCooldownTicks(null);
        double eta = Math.max(walk, release == 0 ? SwitchCost.charge(s) : release + ready);
        double period = interval(s, foe);
        double strike = NeedValue.strike(s, foe);
        if (ShieldFront.raisedAt(foe, s.self.pos)) strike *= 1 - ShieldFront.COVER;
        double afterHit = Math.max(eta, impact + Primitives.HURT_TICKS);
        double dealt = hit + strike * ((1 - chance) * hits(eta, period, H) + chance * hits(afterHit, period, H));
        return new ShotValue(dealt, NeedValue.beaten(s, dealt) - contact(s, walk, impact, push));
    }

    static ShotValue plans(Snapshot s, AttackUtility.Shot shot, double at, double chance, double cost) {
        double hit = shot.damage() * chance;
        double push = chance * shot.weapon().punch() * .6 / (1 - Primitives.RUN_FRICTION);
        var mix = melee(s, shot.release(), at, hit, chance, push);
        int available = cost == 0 ? Integer.MAX_VALUE : Math.max(1, stock(s, shot));
        double fired = Math.min(available, Math.ceil((H - at) / shot.period()));
        double dealt = hit * hits(at, shot.period(), Math.min(H, at + fired * shot.period()));
        double volley = NeedValue.beaten(s, dealt) - cost * fired - contact(s, H, at, push);
        return volley > mix.value - cost ? new ShotValue(dealt, volley) : new ShotValue(mix.dealt, mix.value - cost);
    }
}
