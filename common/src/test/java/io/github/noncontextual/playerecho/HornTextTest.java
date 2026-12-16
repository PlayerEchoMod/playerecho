package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.ui.SpecialItemText;
import org.junit.jupiter.api.Test;
import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.*;

class HornTextTest {
    @Test void bindingAndDeploymentReplaceThePreviousActionAndCount() {
        var bound = SpecialItemText.hornLines(12, true, false, "我的位置");
        assertEquals(3, bound.length);
        assertTrue(bound[0].contains("隐身投送（12 名）"));
        assertEquals("目标：我的位置｜左键 穿甲", bound[1]);
        var active = SpecialItemText.hornLines(0, false, true, "我的位置");
        assertTrue(active[0].contains("召来"));
        assertEquals("左键 穿甲", active[1]);
        assertTrue(Arrays.stream(active).noneMatch(line -> line.contains("12 名")));
        assertEquals(2, active.length);
        assertTrue(Arrays.stream(active).anyMatch(line -> line.contains("左键 穿甲")));
        var idle = SpecialItemText.hornLines(0, false, false, "我的位置");
        assertTrue(Arrays.stream(idle).anyMatch(line -> line.contains("未分配")));
        assertFalse(idle[0].contains("隐身投送"), "no valid soldiers means recall, never a zero-soldier deployment");
    }

    @Test void attemptedBatchShowsRecallWithoutHidingTheRemainingBinding() {
        var attempted = SpecialItemText.hornLines(2, false, false, "准星方块");
        assertTrue(attempted[0].contains("召来"));
        assertTrue(attempted[1].contains("2 名"));
        assertTrue(attempted[2].contains("重新分配"));
    }
}
