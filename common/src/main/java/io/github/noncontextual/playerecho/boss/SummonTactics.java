package io.github.noncontextual.playerecho.boss;

import io.github.noncontextual.playerecho.brain.core.Ceremony;
import io.github.noncontextual.playerecho.weapons.WitherCannonPattern;

public record SummonTactics(Ceremony formation, WitherCannonPattern.Template cannon) {
    public static final SummonTactics DEFAULT = new SummonTactics(Ceremony.DEFAULT, null);

    public static boolean canForm(FactionTemplate.Squad squad) {
        return squad.commander() != null && squad.size() > 1 && squad.order() == null;
    }

    public static boolean canCannon(FactionTemplate template, FactionTemplate.Squad squad) {
        return template.permissions(squad).allows(io.github.noncontextual.playerecho.kits.Abilities.WITHER_CANNON);
    }

    public boolean marching() {
        return formation.formation() != Ceremony.Formation.KEEP;
    }
}
