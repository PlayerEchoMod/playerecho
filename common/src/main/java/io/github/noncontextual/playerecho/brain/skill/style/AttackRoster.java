package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.Rng;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** ROSTER1226 */
public final class AttackRoster {
    public record Attack(FightStyle style, Rng rng) {}

    private final Set<String> ids = new HashSet<>();
    private final List<StyleBase> shared = new ArrayList<>();
    private final List<Attack> independent = new ArrayList<>();

    private void register(FightStyle style) {
        String id = Objects.requireNonNull(style.id());
        if (id.isBlank() || id.equals("fight") || !ids.add(id)) throw new IllegalArgumentException("attack id: " + id);
    }

    public AttackRoster add(StyleBase style) {
        register(style);
        shared.add(style);
        return this;
    }

    public AttackRoster add(FightStyle style, Rng rng) {
        register(style);
        independent.add(new Attack(style, Objects.requireNonNull(rng)));
        return this;
    }

    public record Mounts(FightSlot fight, List<Attack> independent) {}

    public Mounts mount(Approach approach) {
        return new Mounts(new FightSlot(approach, shared), List.copyOf(independent));
    }
}
