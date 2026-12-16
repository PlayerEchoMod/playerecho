package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.CommandMode;
import io.github.noncontextual.playerecho.brain.core.CommandParams;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.TargetFacts;
import io.github.noncontextual.playerecho.brain.core.TargetSource;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 载体目的地按当前需要（brain_v3_target §2.6）：执行命令 → 指令锚点 / 首领；打 → 目标层的目标；避险 → 背离敌人、朝首领的安全点 */
class NeedDestinationTest {
    private static final NeedDestination D = NeedDestination.INSTANCE;

    private static Snapshot.EnemyView enemy(Snapshot s, int id, Vec3 at, boolean visible) {
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.id = id;
        e.pos = at;
        e.visible = visible;
        s.targets.add(e);
        return e;
    }

    @Test
    void commandGoesToTheOrderAnchorElseTheLeader() {
        Snapshot s = new Snapshot();
        s.need = Need.COMMAND;
        assertNull(D.destination(s), "no anchor, no leader: land where you are");
        s.lift.leader = new Vec3(5, 70, 5);
        assertEquals(s.lift.leader, D.destination(s));
        s.command = new CommandParams(CommandMode.FOLLOW, new Vec3(3, 70, 4), 0, "free", false, false);
        assertEquals(new Vec3(3, 70, 4), D.destination(s));
        s.need = Need.HEAL;
        assertEquals(new Vec3(3, 70, 4), D.destination(s), "healing in the air circles back to the squad");
    }

    @Test
    void fightGoesToTheTargetLayersTargetOnly() {
        Snapshot s = new Snapshot();
        s.need = Need.FIGHT;
        enemy(s, 1, new Vec3(10, 64, 0), true);
        enemy(s, 2, new Vec3(-10, 64, 0), true);
        assertNull(D.destination(s), "the target layer has no target");
        s.targetFacts = new TargetFacts(2, TargetSource.SEEN, true, false, "none");
        assertEquals(new Vec3(-10, 64, 0), D.destination(s), "by the target layer's id, not the first enemy listed");
        s.targetFacts = new TargetFacts(9, TargetSource.HEARD, true, false, "none");
        assertNull(D.destination(s), "the target is not in view");
    }

    @Test
    void avoidHeadsAwayFromVisibleEnemiesAndTowardTheLeader() {
        Snapshot s = new Snapshot();
        s.need = Need.AVOID;
        s.self.pos = new Vec3(0, 64, 0);
        assertNull(D.destination(s));
        s.lift.leader = new Vec3(0, 70, 20);
        assertEquals(s.lift.leader, D.destination(s), "no enemy in sight: the leader");
        enemy(s, 1, new Vec3(3, 64, 0), true);
        Vec3 p = D.destination(s);
        assertTrue(p.x() < 0, "away from the enemy at +x");
        assertTrue(p.z() > 0, "toward the leader at +z");
        assertEquals(NeedDestination.SAFE_DIST, p.sub(s.self.pos).horizontalLength(), 1e-9);
        assertEquals(70, p.y(), 1e-9, "the leader's height");
        enemy(s, 2, new Vec3(-3, 64, 0), false);
        assertEquals(p, D.destination(s), "unseen enemies do not count");
        s.lift.leader = new Vec3(-20, 64, 0);
        Vec3 q = D.destination(s);
        assertTrue(q.x() < 0 && Math.abs(q.z()) < 1e-9, "leader on the far side from the enemy: straight there");
        s.lift.leader = new Vec3(20, 64, 0);
        Vec3 r = D.destination(s);
        assertTrue(r.x() < 0, "leader right behind the enemy: only away, never into it");
    }
}
