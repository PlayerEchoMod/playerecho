package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** AG1128 R8.6：一个通用 debug 开关带类别；单元测试的 JVM 不带 -Dplayerecho.debug，全关 */
class DebugCatTest {
    @Test
    void idsAreUniqueLowerCaseAndOffByDefault() {
        Set<String> seen = new HashSet<>();
        for (DebugCat c : DebugCat.values()) {
            assertTrue(seen.add(c.id), c.id);
            assertEquals(c.id.toLowerCase(java.util.Locale.ROOT), c.id);
            assertFalse(c.on, c.id);
        }
        assertFalse(DebugCat.GENERAL);
        assertTrue(DebugCat.unknown().isEmpty());
        assertTrue(seen.contains("m0"), "C16 names the m0 category");
    }
}
