package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Drop;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Situation;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Steer;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.reflex.ComboBreak;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** pvp_skills_0806.md §4 撞墙松键：近战中着地、前方脚格与头格实心时不按前进，侧移 / 后退照常；逃生以上与走下边缘不管 */
class WallGuardTest {
    private static final SkillRun MAIN = new SkillRun(new ComboBreak(null), null, Band.MAIN, 0, 0, null);
    private static final SkillRun ESCAPE = new SkillRun(new ComboBreak(null), null, Band.ESCAPE, 1, 0, null);

    private final Snapshot snap = new Snapshot();

    {
        snap.self.onGround = true;
        snap.self.wallAhead = true;
        snap.self.yaw = 0;
        snap.situation = Situation.ENGAGE;
        snap.targets.add(new Snapshot.EnemyView());
    }

    private Object filtered(SkillRun owner, Object move) {
        List<Intent> g = new ArrayList<>(List.of(Intent.of(owner).put(Channel.MOVE_PLANAR, move).put(Channel.SPRINT, true)));
        WallGuard.apply(snap, g);
        return g.get(0).get(Channel.MOVE_PLANAR);
    }

    @Test
    void probeDistanceComesFromTheSkillFile() {
        assertEquals(0.55, ContentRegistry.get().skill("wallGuard").json.get("probe").getAsDouble(), 1e-9);
    }

    @Test
    void forwardKeyIsReleasedStrafeKept() {
        assertEquals(new Move(0, 0), filtered(MAIN, new Move(1, 0)));
        assertEquals(new Move(0, 1), filtered(MAIN, new Move(1, 1)));
        assertEquals(new Move(0, -1), filtered(MAIN, new Move(1, -1)));
        Move back = new Move(-1, 1), side = new Move(0, -1);
        assertSame(back, filtered(MAIN, back), "后退照常");
        assertSame(side, filtered(MAIN, side), "侧移照常");
    }

    /** Steer（世界方向）：去掉沿朝向向前的分量；正对墙走整个松开；朝向 yaw 0 = +z，yaw 90 = −x */
    @Test
    void steerLosesItsForwardComponent() {
        assertEquals(Move.NONE, filtered(MAIN, new Steer(0, 1)));
        Object s = filtered(MAIN, new Steer(1, 0.5));
        assertTrue(s instanceof Steer, String.valueOf(s));
        assertEquals(1, ((Steer) s).dx(), 1e-9);
        assertEquals(0, ((Steer) s).dz(), 1e-9);
        Steer away = new Steer(0.3, -1);
        assertSame(away, filtered(MAIN, away));
        assertEquals(Move.NONE, filtered(MAIN, new Steer(0.1, 1)), "剩的横向不到原长 1/4：不量化成整格侧移");
        snap.self.yaw = 90;
        assertEquals(Move.NONE, filtered(MAIN, new Steer(-1, 0)));
        Steer lateral = new Steer(0, 1);
        assertSame(lateral, filtered(MAIN, lateral), "朝 −x 时 +z 是侧向");
    }

    @Test
    void onlyGroundedMeleeAgainstAWall() {
        Move w = new Move(1, 0);
        snap.self.onGround = false;
        assertSame(w, filtered(MAIN, w), "空中");
        snap.self.onGround = true;
        snap.self.wallAhead = false;
        assertSame(w, filtered(MAIN, w), "前面没墙");
        snap.self.wallAhead = true;
        snap.situation = Situation.APPROACH;
        assertSame(w, filtered(MAIN, w), "不在近战");
        snap.situation = Situation.ENGAGE;
        snap.targets.clear();
        assertSame(w, filtered(MAIN, w), "没目标");
    }

    @Test
    void escapeBandAndDropsAreLeftAlone() {
        Move w = new Move(1, 0);
        assertSame(w, filtered(ESCAPE, w), "逃生 / 下高处的移动");
        Drop d = new Drop(1);
        assertSame(d, filtered(MAIN, d), "走下边缘");
    }

    @Test
    void countsChangedBundles() {
        List<Intent> g = new ArrayList<>(List.of(Intent.of(MAIN).put(Channel.MOVE_PLANAR, new Move(1, 0)),
                Intent.of(MAIN).put(Channel.JUMP, true), Intent.of(ESCAPE).put(Channel.MOVE_PLANAR, new Move(1, 0))));
        assertEquals(1, WallGuard.apply(snap, g));
        assertEquals(true, g.get(1).get(Channel.JUMP), "别的通道不动");
    }

    /** melee_edge_1207 §2.3：等高的敌人隔着 2 格沟、水平 6 格 = 追击段，不守高度；同一个敌人在触及内、近战族申请时守；非近战族申请不守 */
    @Test
    void holdYOnlyWhileAlreadyFightingTheTarget() {
        SkillRun melee = new SkillRun(new KeepRange(null, null), null, Band.MAIN, 2, 0, null);
        Snapshot s = new Snapshot();
        s.fight.set("knock", Snapshot.FightView.Phase.APPROACH);
        s.self.pos = new io.github.noncontextual.playerecho.brain.core.Vec3(0.5, 0, 0.5);
        Snapshot.EnemyView t = new Snapshot.EnemyView();
        t.pos = new io.github.noncontextual.playerecho.brain.core.Vec3(0.5, 0, 6.5);
        s.targets.add(t);
        List<Intent> g = List.of(Intent.of(melee).put(Channel.MOVE_PLANAR, new Move(1, 0)));
        assertTrue(Double.isNaN(WallGuard.holdY(s, g)), "6 blocks across the trench: chasing");
        t.pos = new io.github.noncontextual.playerecho.brain.core.Vec3(0.5, 0, 2.5);
        assertEquals(0, WallGuard.holdY(s, g), 1e-9, "in reach: hold the target's height");
        assertTrue(Double.isNaN(WallGuard.holdY(s, List.of(Intent.of(MAIN).put(Channel.MOVE_PLANAR, new Move(1, 0))))), "not a melee skill");
        s.fight.set(MAIN.skill.id(), Snapshot.FightView.Phase.ENGAGE);
        assertEquals(0, WallGuard.holdY(s, List.of(Intent.of(MAIN).put(Channel.MOVE_PLANAR, new Move(1, 0)))), 1e-9, "the melee-family style that writes fight moves the legs itself");
        s.fight.set(null, null);
        assertTrue(Double.isNaN(WallGuard.holdY(s, g)), "fight not in its melee phase");
    }

    /**
     * melee_edge_1207 §6：挂载时近战技能被包了一层（MacePack.freeze，包装类不在本包）也算近战族；近战段、触及内、没有任何移动申请（只剩冲势）时守；
     * 有非近战族的移动申请时不守
     */
    @Test
    void holdYSeesThroughMountWrappersAndCoversCoasting() {
        io.github.noncontextual.playerecho.brain.skill.Skill inner = new KeepRange(null, null);
        io.github.noncontextual.playerecho.brain.skill.Skill wrapped = (io.github.noncontextual.playerecho.brain.skill.Skill) java.lang.reflect.Proxy.newProxyInstance(
                WallGuardTest.class.getClassLoader(), new Class<?>[]{io.github.noncontextual.playerecho.brain.skill.Skill.class},
                (proxy, m, a) -> m.getName().equals("underlying") ? inner : m.getName().equals("id") ? inner.id() : null);
        assertNotEquals(WallGuard.class.getPackageName(), wrapped.getClass().getPackageName());
        SkillRun melee = new SkillRun(wrapped, null, Band.PARALLEL, 2, 0, null);
        Snapshot s = new Snapshot();
        s.fight.set("knock", Snapshot.FightView.Phase.ENGAGE);
        s.self.pos = new io.github.noncontextual.playerecho.brain.core.Vec3(0.5, 5, 0.5);
        Snapshot.EnemyView t = new Snapshot.EnemyView();
        t.pos = new io.github.noncontextual.playerecho.brain.core.Vec3(1.5, 5, 1.5);
        s.targets.add(t);
        assertEquals(5, WallGuard.holdY(s, List.of(Intent.of(melee).put(Channel.MOVE_PLANAR, new Move(-1, 1)))), 1e-9, "wrapped melee skill");
        assertEquals(5, WallGuard.holdY(s, List.of(Intent.of(MAIN).put(Channel.JUMP, true))), 1e-9, "no move granted: coasting in reach");
        assertTrue(Double.isNaN(WallGuard.holdY(s, List.of(Intent.of(MAIN).put(Channel.MOVE_PLANAR, new Move(1, 0))))), "a non-melee skill owns the legs");
        t.pos = new io.github.noncontextual.playerecho.brain.core.Vec3(0.5, 5, 6.5);
        assertTrue(Double.isNaN(WallGuard.holdY(s, List.of())), "out of reach: chasing");
    }
}
