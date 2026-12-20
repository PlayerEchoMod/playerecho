package io.github.noncontextual.playerecho.boss;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** /pecho summon 的补全：每个对象一个完整 ID，不混简称和军队名；简称照样认 */
class SummonNamesTest {
    @BeforeAll
    static void boot() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @Test void completionListsFullIdsOnly() {
        var names = JamatoBoss.summonNames();
        assertTrue(names.containsAll(List.of("SpokeIsHere", "JamatoP", "ClownPierce", "LettuceK", "Ashswagg", "Saparata")), names.toString());
        for (String other : List.of("Spoke", "Clown", "Law", "Mafia", "Saps")) {
            assertFalse(names.contains(other), other);
            assertNotNull(JamatoBoss.resolve(other), other);
        }
    }
}
