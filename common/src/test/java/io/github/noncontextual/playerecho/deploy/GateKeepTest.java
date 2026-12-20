package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.brain.control.route.GateAccess;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 审计：门技能的突袭门不受军队共用的 128 座留门规则拆；使用次数只算 Bot 通行 */
class GateKeepTest {
    @Test void raidBatchesAreNotPreEmptedByTheKeepRule() {
        List<GateBatches.Kept> army = new ArrayList<>();
        for (int i = 0; i < 9; i++) army.add(new GateBatches.Kept(false, true, i, 16)); // 9 批突袭门，144 座
        army.add(new GateBatches.Kept(false, true, 100, 16));
        assertEquals(List.of(), GateBatches.overKept(army, army.size() - 1), "a new raid batch never demolishes anything");
        army.add(new GateBatches.Kept(true, true, 50, 16));
        assertEquals(List.of(), GateBatches.overKept(army, army.size() - 1), "raid gates do not count toward the 128");
        List<GateBatches.Kept> pooled = new ArrayList<>();
        for (int i = 0; i < 9; i++) pooled.add(new GateBatches.Kept(true, true, 10 - i, 16));
        assertEquals(List.of(8), GateBatches.overKept(pooled, 0), "ordinary kept gates still obey the 128 rule, stalest first");
    }

    @Test void onlyBotPassagesCountAsUses() {
        assertTrue(GateBatches.countsUse(GateAccess.Entrant.GATE_BOT));
        assertTrue(GateBatches.countsUse(GateAccess.Entrant.BOT));
        assertFalse(GateBatches.countsUse(GateAccess.Entrant.LEADER));
        assertFalse(GateBatches.countsUse(GateAccess.Entrant.OTHER));
    }
}
