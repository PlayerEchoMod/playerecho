package io.github.noncontextual.playerecho.brain.skill.command;

import io.github.noncontextual.playerecho.brain.SkillClaims.Fact;
import io.github.noncontextual.playerecho.brain.skill.Skill.Resource;
import io.github.noncontextual.playerecho.brain.SkillGates;
import io.github.noncontextual.playerecho.brain.core.CommandMode;
import io.github.noncontextual.playerecho.brain.core.CommandParams;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.TargetFacts;
import io.github.noncontextual.playerecho.brain.core.TargetSource;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.Continuation;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.sustain.Sustain;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 边走边吃（作者 11-06 晚，legacy_migration「边走边吃 实现」）：跟随中、没有交战目标时进食只占手，跟随不被打断表挂起、照走；有目标时照旧挂起。
 * 事实按宿主 SoldierHost.gateFact 的读法从真的 Follow 与 Sustain.walkEat 取，进食在不在吃由测试给；一次 open() = 宿主每 tick 问一次挂载门（进食挂在跟随前面）
 */
class EatWalkTest {
    private static final Vec3 DEST = new Vec3(40, 64, 4);

    private final CommandSkillsTest.ScriptNav nav = new CommandSkillsTest.ScriptNav();
    private final Follow follow = new Follow(new CommandCommon(nav));
    private final Snapshot s = new Snapshot();
    private boolean eating;
    private final SkillGates gates = new SkillGates(this::fact)
            .skills(java.util.Map.of("sustain", new Sustain(Sustain.SILENT, null, this::walk))).check();
    private final List<Long> walked = new ArrayList<>();

    EatWalkTest() {
        s.tick = 100;
        s.need = Need.COMMAND;
        s.command = new CommandParams(CommandMode.FOLLOW, DEST, 2.5, "encircle", false, false);
    }

    private boolean walk() {
        return Sustain.walkEat(follow.moving(s.tick), s);
    }

    private boolean fact(Fact f) {
        return switch (f) {
            case FOLLOWING -> follow.moving(s.tick);
            case SUSTAIN -> eating;
            default -> false;
        };
    }

    private SkillContext ctx() {
        return new SkillContext(s, null, null, null, Purpose.TRAVEL, GlobalRng.INSTANCE);
    }

    /** 宿主一 tick：进食挂载先问门，再问跟随的门；跟随门开且（是主技能或续做）就 tick 一次 */
    private boolean step() {
        gates.open("sustain");
        boolean open = gates.open("follow");
        boolean runs = open && (s.need == Need.COMMAND || follow.continues(ctx()) != Continuation.NONE);
        if (runs) {
            int before = nav.calls.size();
            SkillContext c = ctx();
            follow.tick(follow.start(c), c, i -> {});
            if (nav.calls.subList(before, nav.calls.size()).stream().anyMatch(x -> x.startsWith("travel"))) walked.add(s.tick);
        }
        s.tick++;
        return runs;
    }

    @Test
    void travellingWithoutATargetEatsWithHandsOnlyAndKeepsFollowing() {
        assertTrue(step(), "跟随在走");
        assertTrue(gates.open("sustain"), "进食开始不看跟随的腿（打断表 follow <- sustain 的 ignoreHolder）");
        eating = true;
        for (int t = 0; t < 32; t++) {
            assertTrue(fact(Fact.SUSTAIN) && walk(), "边走边吃：进食只占手");
            assertEquals("follow", gates.holder(Resource.LEGS), "腿归跟随");
            assertEquals("follow", gates.holder(Resource.LOOK), "视角归跟随");
            assertEquals("sustain", gates.holder(Resource.HANDS));
            assertTrue(step(), "tick " + t + "：跟随没被挂起");
            assertFalse(gates.suspended("follow"));
        }
        assertEquals(33, walked.size(), "每一 tick 都在赶路");
        s.targetFacts = new TargetFacts(7, TargetSource.ATTACKER, true, false, "follow");
        assertFalse(step());
        assertTrue(gates.suspended("follow"));
        assertEquals("sustain", gates.holder(Resource.LEGS));
    }

    @Test
    void withAFightTargetEatingStillSuspendsFollowing() {
        for (TargetFacts t : List.of(new TargetFacts(7, TargetSource.ATTACKER, true, false, "follow"),
                new TargetFacts(7, TargetSource.ATTACKER, true, true, "follow"))) {
            s.targetFacts = t;
            eating = false;
            assertTrue(step());
            eating = true;
            assertTrue(fact(Fact.SUSTAIN) && !walk(), (t.defendOnly() ? "只自卫的目标" : "交战目标") + "：照旧占身体");
            assertFalse(step(), "进食开始：跟随挂起");
            assertTrue(gates.suspended("follow"));
            assertEquals("sustain", gates.holder(Resource.LEGS));
            assertFalse(step(), "吃着：跟随一直挂起，站住");
            eating = false;
            s.tick += 2;
        }
    }

    @Test
    void notTravellingEatingTakesTheLegsAsBefore() {
        eating = true;
        assertFalse(walk(), "这一 tick 与上一 tick 都没走：不是赶路中");
        assertTrue(fact(Fact.SUSTAIN) && !walk());
        assertFalse(gates.open("follow"), "腿被进食占着：跟随开始不了（同改前）");
    }

    /** 主风险：残血需要换到回血、过渡续做（裁决 2，MAINTAIN）在走时开吃，续做不被吃的开始截断，吃完、再吃也一直走 */
    @Test
    void healNeedWhileTravellingKeepsTheFollowContinuationThroughTheEat() {
        assertTrue(step());
        s.need = Need.HEAL;
        assertEquals(Continuation.MAINTAIN, follow.continues(ctx()));
        eating = true;
        for (int t = 0; t < 32; t++) {
            assertTrue(step(), "tick " + t);
            assertEquals(Continuation.MAINTAIN, follow.continues(ctx()), "tick " + t + "：吃的开始不截断续做");
        }
        eating = false;
        assertTrue(step(), "吃完那一 tick 照走");
        eating = true;
        assertTrue(step(), "回血还要吃：再开吃也照走");
        assertEquals(Continuation.MAINTAIN, follow.continues(ctx()));
        // 对照：有交战目标时同样的过渡，吃的开始挂起跟随，两 tick 后续做断了
        s.targetFacts = new TargetFacts(7, TargetSource.ATTACKER, true, false, "follow");
        eating = false;
        assertTrue(step());
        eating = true;
        assertFalse(step());
        assertFalse(step());
        assertEquals(Continuation.NONE, follow.continues(ctx()), "改前行为：站住吃");
    }
}
