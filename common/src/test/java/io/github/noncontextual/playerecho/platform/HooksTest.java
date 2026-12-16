package io.github.noncontextual.playerecho.platform;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Hooks 分发顺序（neoforge_port_p3_multiloader §3.1）：同一 Phase 内按登记顺序，Phase 按 FIRST → DEFAULT → LAST；PlayerEcho.init 的顺序靠它 */
class HooksTest {
    @Test
    void samePhaseCallsInRegistrationOrder() {
        Hooks.Hook<Consumer<List<String>>> h = new Hooks.Hook<>(null);
        for (String s : List.of("a", "b", "c", "d", "e")) h.register(out -> out.add(s));
        List<String> out = new ArrayList<>();
        h.forEach(Hooks.Phase.DEFAULT, l -> l.accept(out));
        assertEquals(List.of("a", "b", "c", "d", "e"), out);
    }

    @Test
    void phasesRunFirstDefaultLastWhateverTheRegistrationOrder() {
        Hooks.Hook<Consumer<List<String>>> h = new Hooks.Hook<>(null);
        h.register(Hooks.Phase.LAST, out -> out.add("last1"));
        h.register(out -> out.add("d1"));
        h.register(Hooks.Phase.FIRST, out -> out.add("first1"));
        h.register(out -> out.add("d2"));
        h.register(Hooks.Phase.LAST, out -> out.add("last2"));
        h.register(Hooks.Phase.FIRST, out -> out.add("first2"));
        List<String> out = new ArrayList<>();
        h.forEach(l -> l.accept(out));
        assertEquals(List.of("first1", "first2", "d1", "d2", "last1", "last2"), out);
        List<String> one = new ArrayList<>();
        h.forEach(Hooks.Phase.FIRST, l -> l.accept(one));
        assertEquals(List.of("first1", "first2"), one);
    }

    @Test
    void registeringWhileIteratingDoesNotDisturbTheRunningCall() {
        Hooks.Hook<Consumer<List<String>>> h = new Hooks.Hook<>(null);
        h.register(out -> {
            out.add("a");
            h.register(o -> o.add("late"));
        });
        h.register(out -> out.add("b"));
        List<String> out = new ArrayList<>();
        h.forEach(l -> l.accept(out));
        assertEquals(List.of("a", "b"), out);
        out.clear();
        h.forEach(Hooks.Phase.DEFAULT, l -> l.accept(out));
        assertEquals(List.of("a", "b", "late"), out);
    }

    @Test
    void firstNonPassWinsAndStopsTheRest() {
        Hooks.Hook<Function<List<String>, String>> h = new Hooks.Hook<>(null);
        h.register(out -> {
            out.add("a");
            return "pass";
        });
        h.register(Hooks.Phase.LAST, out -> {
            out.add("last");
            return "late";
        });
        h.register(out -> {
            out.add("b");
            return "hit";
        });
        h.register(out -> {
            out.add("c");
            return "other";
        });
        List<String> out = new ArrayList<>();
        assertEquals("hit", h.first(l -> l.apply(out), "pass"));
        assertEquals(List.of("a", "b"), out);
    }

    @Test
    void allStopsAtTheFirstFalse() {
        Hooks.Hook<Predicate<List<String>>> h = new Hooks.Hook<>(null);
        h.register(out -> out.add("a"));
        h.register(out -> !out.add("b"));
        h.register(out -> out.add("c"));
        List<String> out = new ArrayList<>();
        assertFalse(h.all(l -> l.test(out)));
        assertEquals(List.of("a", "b"), out);
        Hooks.Hook<Predicate<List<String>>> yes = new Hooks.Hook<>(null);
        yes.register(o -> true);
        assertTrue(yes.all(l -> l.test(out)));
    }
}
