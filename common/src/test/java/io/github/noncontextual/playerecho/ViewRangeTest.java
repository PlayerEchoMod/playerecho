package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.BotUnit;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** AC-PARAM-15①（I7，作者 10-26「视距 ×4」）：NULL 士兵读到的 MOB_RANGE = 144；NEAR_SIGHT 改为脚步听觉半径 16（ATTN1211） */
class ViewRangeTest {
    @Test
    void viewRangesTimesFour() {
        assertEquals(144, BotUnit.MOB_RANGE);
        assertEquals(16, BotUnit.NEAR_SIGHT);
    }
}
