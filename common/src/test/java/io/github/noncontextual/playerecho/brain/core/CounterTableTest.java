package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** AC-CMD-22 ③（单元）：反击记录只有一种来源，最后一次事件后 600 tick 到期 */
class CounterTableTest {
    @Test
    void oneSourceExpires() {
        CounterTable t = new CounterTable();
        UUID p = UUID.randomUUID();
        t.hit(p, 100);
        assertTrue(t.has(p, 699));
        assertFalse(t.has(p, 700));
        t.hit(p, 590);
        assertTrue(t.has(p, 1189));
        assertFalse(t.has(p, 1190));
        assertEquals(1, t.size(1000));
        assertEquals(0, t.size(1190));
        t.hit(p, 0);
        t.reset();
        assertFalse(t.has(p, 1));
        // 只有一种记入方法（hit）
        int writers = 0;
        for (Method m : CounterTable.class.getDeclaredMethods())
            if (Modifier.isPublic(m.getModifiers()) && m.getReturnType() == void.class && m.getParameterCount() == 2) writers++;
        assertEquals(1, writers);
    }
}
