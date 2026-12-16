package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** 地狱门出兵按编队（作者 11-07「这有什么难的，做」，design/panel_rules.md 守则 5）：`faction deploy <编队>` 的编队写法与出兵筛选 */
class GateDeploySquadsTest {
    @AfterEach
    void clean() { LeaderArmy.clearAll(); }

    @Test void squadTokenBecomesTheDeploySet() {
        assertEquals(Set.of(1, 3), LeaderDispatcher.squadSet(LeaderArmy.ROOT_KEYED, LeaderDispatcher.parseSquads(LeaderArmy.ROOT_KEYED, "1,3")));
        assertEquals(Squad.NUMBERED + Squad.POOLS.length, LeaderDispatcher.squadSet(LeaderArmy.ROOT_KEYED, LeaderDispatcher.ALL_SQUADS).size(), "all covers this army's active slots");
        assertEquals(java.util.Arrays.stream(Squad.POOLS).boxed().collect(java.util.stream.Collectors.toSet()), LeaderDispatcher.squadSet(LeaderArmy.ROOT_KEYED, LeaderDispatcher.parseSquads(LeaderArmy.ROOT_KEYED, "0")), "0 = all NULL unassigned pools");
        assertEquals(Set.of(36, 37), LeaderDispatcher.squadSet(LeaderArmy.ROOT_KEYED, LeaderDispatcher.parseSquads(LeaderArmy.ROOT_KEYED, "0p")), "0p = all NULL person squads");
        assertEquals(Set.of(36), LeaderDispatcher.squadSet(LeaderArmy.ROOT_KEYED, LeaderDispatcher.parseSquads(LeaderArmy.ROOT_KEYED, "0slicee")), "a person selector narrows deployment to that squad");
        assertEquals("1,3", LeaderDispatcher.squadsToken(SquadScope.of(Set.of(1, 3))), "the panel sends the same token back");
    }

    @Test void onlyMembersOfThePickedSquadsPass() {
        LeaderArmy a = LeaderArmy.nul();
        a.members.put("gt_a1", 1);
        a.members.put("gt_b2", 2);
        a.members.put("gt_c3", 3);
        a.members.put("gt_d4", 4);
        Set<Integer> picked = Set.of(1, 3);
        // NullArmy.inSquads = 这个判定 + 等待上线的待命兵按预定编队（NullArmy 类初始化要原版注册表，单元测试只测军队成员这一半）
        assertEquals(Boolean.TRUE, a.memberIn("gt_a1", picked));
        assertEquals(Boolean.TRUE, a.memberIn("GT_C3", picked), "names are matched case-insensitively");
        assertEquals(Boolean.FALSE, a.memberIn("gt_b2", picked));
        assertEquals(Boolean.FALSE, a.memberIn("gt_d4", picked));
        assertNull(a.memberIn("nobody", picked), "a tagged teammate is not a member: StrikeJob.eligible sends only NULL units of the picked squads");
    }
}
