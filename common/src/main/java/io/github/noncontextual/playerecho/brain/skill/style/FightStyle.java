package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.Skill;

import io.github.noncontextual.playerecho.brain.core.Purpose;

import java.util.List;
import java.util.Set;

/** 打法（v3_contracts §1.6）：FIGHT 需要下的主技能，内部组合接近 / 出手 / 绕位 / 后撤 / 瞄准原子 */
public interface FightStyle extends Skill {
    int ATTACK = 0, DRAGON = 1;

    enum Motion { DEFAULT, MELEE, MACE }

    interface Hand extends FightStyle, Skill.HandOffer {
        Set<Resource> HAND = Set.of(Resource.HANDS);
        Set<Purpose> PURPOSE = Set.of(Purpose.ATTACK);
        @Override default Set<Resource> requested(Set<Resource> declared, Snapshot s) { return HAND; }
        @Override default Set<Purpose> purposes() { return PURPOSE; }
        @Override default Need serves() { return null; }
    }

    interface Shooting extends Impact {}
    interface Walking extends Impact {}

    interface Impact extends FightStyle {
        double followUp(SkillContext c, Footing.Scene scene);

        @Override default void registerActions(SkillContext c) {
            Composition.add(c, this, Composition.CONTACT | Composition.SURFACE, (ctx, w) -> {
                if (preference(ctx.habit) > 0) w.finish(followUp(ctx, w.terrain()));
            });
        }
    }

    default Motion motion() { return Motion.DEFAULT; }
    default boolean controlsUse() { return false; }
    default boolean opensCompetition(Snapshot s) { return false; }
    default boolean yieldsHold(Snapshot s) { return false; }

    default boolean usesRocketCrossbow() { return false; }
    default List<String> reservedItems() { return List.of(); }

    @Override
    default Need serves() { return Need.FIGHT; }
}
