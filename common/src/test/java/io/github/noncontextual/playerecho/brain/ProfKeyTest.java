package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.Need;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import io.github.noncontextual.playerecho.brain.core.Prof;

/** P3a #8：剖析键逐段查表——内容同原来的字符串拼接，同一组段每次返回同一个实例（不再每次拼） */
class ProfKeyTest {
    @Test
    void sameTextAsConcatenationAndCachedInstance() {
        String id = "eat";
        assertEquals("gateOff:" + id, Prof.key("gateOff:", id));
        assertSame(Prof.key("gateOff:", id), Prof.key("gateOff:", new String("eat")));
        assertEquals("gateSkip:" + Need.FIGHT + ":" + id, Prof.key("gateSkip:", Need.FIGHT, ":", id));
        assertEquals("gateSkip:null:" + id, Prof.key("gateSkip:", null, ":", id));
        assertNotEquals(Prof.key("gateSkip:", Need.FIGHT, ":", id), Prof.key("gateSkip:", Need.IDLE, ":", id));
        assertEquals("a1b2c3", Prof.key("a", 1, "b", 2, "c", 3));
        assertEquals("ab", Prof.key("a", "b"));
    }
}
