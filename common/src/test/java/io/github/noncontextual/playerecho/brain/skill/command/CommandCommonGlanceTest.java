package io.github.noncontextual.playerecho.brain.skill.command;

import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.TargetFacts;
import io.github.noncontextual.playerecho.brain.core.TargetSource;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AC-FIX-R3-7（取代 AC-FIX-L1 的 6 tick 一瞥）：只自卫目标看得见、在触及内时，还手的看向一律压过赶路看路（不等冷却、没有 tick 上限），
 * 持续到打中；打中后让回看路，冷却再到了再压过
 */
class CommandCommonGlanceTest {
    private static final int ENEMY = 7;

    @Test
    void inReachOutranksFromTheFirstTickUntilAHitLandsWithNoTickCap() {
        CommandCommon.Glance g = new CommandCommon.Glance();
        for (int k = 0; k < 40; k++) assertTrue(g.outranks(k % 15 == 14, false), "转身约 13 tick：冷却没到也先转向它，没有 6 tick 上限，第 " + k + " tick");
        assertFalse(g.outranks(false, true), "打中当 tick 让回");
    }

    @Test
    void aMissKeepsTheGazeOnTheTarget() {
        CommandCommon.Glance g = new CommandCommon.Glance();
        assertTrue(g.outranks(true, false), "冷却到了：点");
        for (int k = 0; k < 12; k++) assertTrue(g.outranks(false, false), "点出去没打中（冷却掉下来）：继续看它，第 " + k + " tick");
        assertTrue(g.outranks(true, false), "冷却又到了：照旧看它");
    }

    @Test
    void afterAHitItYieldsUntilTheNextCooldown() {
        CommandCommon.Glance g = new CommandCommon.Glance();
        assertTrue(g.outranks(true, false));
        assertFalse(g.outranks(false, true), "打中让回");
        for (int k = 0; k < 12; k++) assertFalse(g.outranks(false, false), "冷却没到：看路，第 " + k + " tick");
        assertTrue(g.outranks(true, false), "下一次冷却到了：再压过");
        assertTrue(g.outranks(false, false), "点出去了、冷却掉下来：照旧看它直到打中");
        assertFalse(g.outranks(false, true), "又打中：让回");
    }

    /** 接线：CommandCommon.defend 的 LOOK 档位随还手的看向走：冷却没到也先压过，攻击原子回 DONE 那一 tick 让回，冷却再到了再压过 */
    @Test
    void defendLookOutranksUntilTheAtomConfirmsTheHit() {
        CommandCommon common = new CommandCommon(new CommandSkillsTest.ScriptNav());
        List<Intent> out = new ArrayList<>();
        common.defend(CommandSkillsTest.OWNER, defending(99, 0.3f), out::add);
        assertEquals(CommandCommon.DEFEND_GLANCE_SUB, look(out).subPriority(), "冷却没到：先转向它");
        assertFalse(out.stream().anyMatch(i -> i.has(Channel.MOUSE_L)), "冷却没到不点");
        out.clear();
        common.defend(CommandSkillsTest.OWNER, defending(100, 1f), out::add);
        assertEquals(CommandCommon.DEFEND_GLANCE_SUB, look(out).subPriority(), "冷却到了：照旧压过看路");
        assertTrue(out.stream().anyMatch(i -> i.has(Channel.MOUSE_L)), "准星在它身上：出手");
        out.clear();
        Snapshot hit = defending(101, 0.1f);
        hit.report.attack = Snapshot.Outcome.EXECUTED;
        hit.report.hitEntity = true;
        hit.report.hitId = ENEMY;
        common.defend(CommandSkillsTest.OWNER, hit, out::add);
        assertEquals(CommandCommon.DEFEND_LOOK_SUB, look(out).subPriority(), "打中了：让回赶路看路");
        assertFalse(out.stream().anyMatch(i -> i.has(Channel.MOUSE_L)), "冷却没到不点");
        out.clear();
        common.defend(CommandSkillsTest.OWNER, defending(105, 0.5f), out::add);
        assertEquals(CommandCommon.DEFEND_LOOK_SUB, look(out).subPriority(), "打中后冷却没到：看路");
        out.clear();
        common.defend(CommandSkillsTest.OWNER, defending(112, 1f), out::add);
        assertEquals(CommandCommon.DEFEND_GLANCE_SUB, look(out).subPriority(), "冷却再到了：再压过");
    }

    private static Intent look(List<Intent> out) {
        return out.stream().filter(i -> i.has(Channel.LOOK)).findFirst().orElseThrow();
    }

    private static Snapshot defending(long tick, float cooldown) {
        Snapshot s = new Snapshot();
        s.tick = tick;
        s.targetFacts = new TargetFacts(ENEMY, TargetSource.ATTACKER, true, true, "follow");
        Snapshot.EnemyView t = new Snapshot.EnemyView();
        t.id = ENEMY;
        t.visible = true;
        t.inReach = true;
        t.crosshair = true;
        t.eye = new Vec3(11, 65.6, 4);
        s.targets.add(t);
        s.self.attackProgress = cooldown;
        return s;
    }
}
