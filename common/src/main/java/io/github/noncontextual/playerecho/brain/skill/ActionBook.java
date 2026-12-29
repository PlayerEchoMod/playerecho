package io.github.noncontextual.playerecho.brain.skill;

import java.util.IdentityHashMap;
import java.util.function.Supplier;

/** COMPOSE1227 */
public final class ActionBook {
    public static final class Key<T> {
        private final Supplier<T> create;

        public Key(Supplier<T> create) { this.create = create; }

        public T register(SkillContext c) {
            if (c.actions.closed) throw new IllegalStateException("actions already mounted");
            T value = get(c);
            if (value == null) {
                value = create.get();
                c.actions.groups.put(this, value);
            }
            return value;
        }

        @SuppressWarnings("unchecked")
        public T get(SkillContext c) {
            return c.actions == null ? null : (T) c.actions.groups.get(this);
        }
    }

    private final IdentityHashMap<Key<?>, Object> groups = new IdentityHashMap<>();
    private final java.util.function.BiPredicate<Skill, String> access;
    private boolean closed;

    public ActionBook() { this(null); }

    public ActionBook(java.util.function.BiPredicate<Skill, String> access) {
        this.access = access;
    }

    public boolean available(Skill owner, String selector) {
        return access == null || access.test(owner, selector);
    }

    public void seal() { closed = true; }
}
