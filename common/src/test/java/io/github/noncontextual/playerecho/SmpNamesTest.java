package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.SmpNames;
import io.github.noncontextual.playerecho.brain.core.Rng;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** 别的阵营的随机昵称（names_smp.json）：合法玩家名、长度 3–16、多样；环境变量 NAMES_DUMP=<文件> 时写出 60 个样例给作者看 */
class SmpNamesTest {
    /** 只控制公开随机源，期望值由三段固定词拼成，不读取生产内部的段数。 */
    private static final class WordsRandom extends Random {
        private final int[] words;
        private final double[] doubles;
        private int doubleAt, wordAt;

        WordsRandom(int[] words, double... doubles) {
            this.words = words;
            this.doubles = doubles;
        }

        @Override public double nextDouble() {
            return doubleAt < doubles.length ? doubles[doubleAt++] : 0;
        }

        @Override public int nextInt(int bound) {
            if (bound == SmpNames.data().getAsJsonArray("words").size()) return words[wordAt++ % words.length];
            return 0;
        }
    }

    private static int word(String word) {
        var words = SmpNames.data().getAsJsonArray("words");
        for (int i = 0; i < words.size(); i++) if (word.equals(words.get(i).getAsString())) return i;
        throw new AssertionError("fixture word missing: " + word);
    }

    @Test void threeWholeCoreWordsWithoutDecoration() {
        var rng = new WordsRandom(new int[]{word("Rift"), word("Moss"), word("Mist")}, 0, 0, 0, 0, 0.99, 0.99);
        assertEquals("RiftMossMist", SmpNames.next(Rng.of(rng), 3));
    }

    @Test void threeWholeSyllableNamesWithoutCountingTheirInnerSyllables() {
        var rng = new WordsRandom(new int[]{word("Rift")}, 0, 0.99, 0, 0.99, 0.99, 0, 0.99, 0.99, 0, 0.99, 0.99, 0.99);
        assertEquals("ZarenZarenZaren", SmpNames.next(Rng.of(rng), 3));
    }

    @Test void anOverlongPrefixIsDroppedInsteadOfTruncatingAnyCoreWord() {
        var rng = new WordsRandom(new int[]{word("Rift"), word("Moss"), word("Mist")}, 0, 0, 0, 0, 0, 0.25, 0, 0, 0);
        assertEquals("RiftMossMist10", SmpNames.next(Rng.of(rng), 3));
    }

    @Test void xxDecorationIsKeptAsAPairOrDroppedAsAPair() {
        var rng = new WordsRandom(new int[]{word("Copper"), word("Moss"), word("Rift")}, 0, 0, 0, 0, 0, 0.94);
        assertEquals("CopperMossRift", SmpNames.next(Rng.of(rng), 3));
        var fits = new WordsRandom(new int[]{word("Rift"), word("Moss"), word("Mist")}, 0, 0, 0, 0, 0, 0.94);
        assertEquals("xXRiftMossMistXx", SmpNames.next(Rng.of(fits), 3));
    }

    @Test void fiftyOverlongCandidatesStillFallBackToThreeWholeWords() {
        var rng = new WordsRandom(new int[]{word("Sparrow")});
        assertEquals("RiftRiftRift", SmpNames.next(Rng.of(rng), 3));
        assertEquals(150, rng.wordAt, "50 rejected attempts each need all three core words");
    }
    @Test void twoWholeCoreWords() {
        var rng = new WordsRandom(new int[]{word("Rift"), word("Moss")}, 0, 0, 0, 0.99, 0.99);
        assertEquals("RiftMoss", SmpNames.next(Rng.of(rng), 2));
    }

    @Test void defaultNamesHaveTwoCoreParts() {
        Rng rng = Rng.of(new Random(1120));
        for (int i = 0; i < 400; i++) {
            String n = SmpNames.next(rng);
            assertTrue(n.replaceAll("[^A-Za-z]", "").length() >= 4, n);
        }
    }

    @Test void namesAreValidAndVaried() throws Exception {
        Rng rng = Rng.of(new Random(1115));
        List<String> names = new ArrayList<>();
        for (int i = 0; i < 2000; i++) names.add(SmpNames.next(rng));
        for (String n : names) assertTrue(n.matches("[A-Za-z0-9_]{3,16}"), n);
        assertTrue(new HashSet<>(names).size() > 1900, "names repeat too often");
        assertTrue(names.stream().anyMatch(n -> n.matches(".*[0-9]{3,4}")) && names.stream().anyMatch(n -> n.startsWith("not") || n.startsWith("its"))
                && names.stream().anyMatch(n -> n.equals(n.toLowerCase())) && names.stream().anyMatch(n -> n.matches(".*_[a-z0-9]{2,3}")), "all the pattern pieces appear");
        String out = System.getenv("NAMES_DUMP");
        if (out != null) Files.writeString(Path.of(out), String.join("\n", names.subList(0, 60)));
    }
}
