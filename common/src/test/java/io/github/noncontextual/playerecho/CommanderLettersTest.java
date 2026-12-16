package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.CommanderLetters;
import io.github.noncontextual.playerecho.brain.core.Rng;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

/** TODO 23：指挥官名 ____X____ 只用 A–Z，满 26 拒绝 */
class CommanderLettersTest {
    private static Predicate<String> in(Set<String> lower) {
        return n -> lower.contains(n.toLowerCase(Locale.ROOT));
    }

    @Test void twentySixSucceedThenRefusedAndAFreedLetterIsReused() {
        Set<String> taken = new HashSet<>();
        Rng rng = Rng.of(new Random(23));
        for (int i = 0; i < CommanderLetters.MAX; i++) {
            String n = CommanderLetters.pick(in(taken), rng);
            assertNotNull(n, "pick " + (i + 1));
            assertTrue(n.matches("____[A-Z]____"), n);
            assertTrue(taken.add(n.toLowerCase(Locale.ROOT)), "duplicate " + n);
        }
        assertNull(CommanderLetters.pick(in(taken), rng), "27th must be refused");
        assertTrue(CommanderLetters.free(in(taken)).isEmpty());
        taken.remove("____q____");
        assertEquals("____Q____", CommanderLetters.pick(in(taken), rng));
    }

    @Test void lowerCaseHoldersTakeTheLetterAndDigitNamesTakeNone() {
        Set<String> taken = new HashSet<>();
        for (char c = 'a'; c <= 'z'; c++) taken.add("____" + c + "____");
        taken.add("____0____");
        taken.add("____a____3");
        assertNull(CommanderLetters.pick(in(taken), Rng.of(new Random(1))));
        taken.remove("____m____");
        assertEquals(java.util.List.of("____M____"), CommanderLetters.free(in(taken)));
        Set<String> digitsOnly = Set.of("____0____", "____9____", "____a____3");
        assertEquals(CommanderLetters.MAX, CommanderLetters.free(in(digitsOnly)).size());
    }
}
