package io.github.noncontextual.playerecho.brain.perception;

import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 听觉总开关（docs/design/hearing_off.md §2）：defaults.json 默认关（作者 11-12）；测试覆盖优先；JVM 值只认 true / false */
class HearingSwitchTest {
    @Test
    void defaultsJsonTurnsHearingOff() {
        assertFalse(HearingSwitch.enabled(ContentRegistry.get()), "defaults.json hearing.enabled must default to false (owner 11-12)");
        Boolean saved = HearingSwitch.override;
        try {
            HearingSwitch.override = null;
            // 单元测试的 JVM 不传 -Dplayerecho.hearing（build.gradle test 块）：按配置
            if (HearingSwitch.JVM == null) assertFalse(HearingSwitch.on());
        } finally {
            HearingSwitch.override = saved;
        }
    }

    @Test
    void testOverrideWinsAndRestores() {
        Boolean saved = HearingSwitch.override;
        try {
            HearingSwitch.override = true;
            assertTrue(HearingSwitch.on());
            HearingSwitch.override = false;
            assertFalse(HearingSwitch.on());
        } finally {
            HearingSwitch.override = saved;
        }
        assertEquals(saved, HearingSwitch.override);
    }

    @Test
    void jvmValueParsesOnlyTrueOrFalse() {
        assertEquals(Boolean.TRUE, HearingSwitch.parse("true"));
        assertEquals(Boolean.TRUE, HearingSwitch.parse("TRUE"));
        assertEquals(Boolean.FALSE, HearingSwitch.parse("false"));
        assertNull(HearingSwitch.parse(null));
        assertNull(HearingSwitch.parse("on"));
    }
}
