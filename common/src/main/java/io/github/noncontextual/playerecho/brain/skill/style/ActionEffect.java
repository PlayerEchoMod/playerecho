package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Ballistics;

/** EFFECT1227 */
public record ActionEffect(double handsFree, double arrives, double self, double target, double others,
                           double cost) {
    public static final ActionEffect NONE = new ActionEffect(0, 0, 0, 0, 0, 0);

    public static ActionEffect item(Snapshot s, double free, double at, String selector) {
        double hurt = ItemIds.PEARL.equals(selector) ? Ballistics.pearlDamage(s) : 0;
        return new ActionEffect(free, at, -hurt, 0, 0, NeedValue.cost(s, selector));
    }

    public ActionEffect limited(double ceiling) {
        return self <= ceiling ? this : new ActionEffect(handsFree, arrives, ceiling, target, others, cost);
    }

    public ActionEffect together(ActionEffect other) {
        return new ActionEffect(Math.max(handsFree, other.handsFree), Math.max(arrives, other.arrives),
                self + other.self, target + other.target, others + other.others, cost + other.cost);
    }

    public static double loss(double damage, double hp) {
        return damage + NeedValue.DEATH * NeedValue.death(damage, hp);
    }

    public double net() {
        return self - target - others - cost;
    }

    public double risk(Snapshot s, double before) {
        double hp = s.self.hp + s.self.absorption;
        double exposed = NeedValue.death(before, hp);
        return self < 0 ? Math.max(exposed, NeedValue.death(before - self, hp)) : exposed;
    }

    public double value(Snapshot s, double before, double follow) {
        return net() - before - NeedValue.DEATH * risk(s, before) + follow;
    }

    public double attackValue(Snapshot s) {
        double hp = s.self.hp + s.self.absorption;
        if (hp + self <= 0) return 0;
        double fate = NeedValue.death(-target, s.foeEhp) - NeedValue.death(0, s.foeEhp)
                - NeedValue.death(-self, hp) + NeedValue.death(0, hp);
        double net = Math.max(-hp, self) - Math.max(-s.foeEhp, target) - others;
        return (net + NeedValue.DEATH * fate) * Math.exp(-arrives / AttackUtility.HORIZON) - cost;
    }
}
