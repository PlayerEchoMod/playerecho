package io.github.noncontextual.playerecho.brain.skill.command;

import io.github.noncontextual.playerecho.brain.CandidateSets;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 执行命令 / 闲置的候选集（legacy_migration S1）：兜底层复现原路由顺序——执行命令：门边平台 0 &lt; 过门 1 &lt; 跟随起飞 2 &lt; 跟随 / 移动到 / 归队 3；
 * 闲置：门边平台 0 &lt; 站住 1 &lt; 漫步 2。可行性由调度方给（这里按名字开关），抽签只在最低的有可行候选的一层里
 */
class CommandCandidatesTest {
    private final CommandCommon common = new CommandCommon(new CommandSkillsTest.ScriptNav());
    /** 跟随起飞的桩：声明同 FollowLift（服务执行命令、兜底层 2） */
    private final Skill lift = new Skill() {
        public String id() { return "followLift"; }
        public Set<Purpose> purposes() { return Set.of(); }
        public boolean ready(SkillContext c) { return true; }
        public double suitability(SkillContext c) { return 1; }
        public Range effectiveRange(SkillContext c) { return new Range(0, 0); }
        public SkillRun start(SkillContext c) { throw new UnsupportedOperationException(); }
        public Status tick(SkillRun r, SkillContext c, IntentSink out) { return Status.RUNNING; }
        public Interruptibility interruptibility(SkillRun r) { return Interruptibility.ANY; }
        public Need serves() { return Need.COMMAND; }
        public int fallback(Need n) { return 2; }
    };
    private final List<Skill> skills = List.of(new EndRing(common), new PortalFollow(common), lift, new Follow(common), new MoveTo(common), new Regroup(common),
            new Stand(common), new Wander(common));
    private final Set<String> on = new HashSet<>();
    private final CandidateSets sets;
    private final Rng rng = CandidateSets.stream(7);

    CommandCandidatesTest() {
        List<CandidateSets.Entry> entries = new ArrayList<>();
        for (Skill k : skills) entries.add(new CandidateSets.Entry(k, null, () -> on.contains(k.id()), () -> 0));
        sets = new CandidateSets(entries);
    }

    private String pick(Need n, String... feasible) {
        on.clear();
        on.addAll(List.of(feasible));
        Skill k = sets.choose(n, new Snapshot(), null, rng, null);
        return k == null ? null : k.id();
    }

    @Test
    void commandFollowsTheOldRouteOrder() {
        assertTrue(sets.has(Need.COMMAND) && sets.has(Need.IDLE));
        assertEquals("endRing", pick(Need.COMMAND, "endRing", "portalFollow", "followLift", "follow"));
        assertEquals("portalFollow", pick(Need.COMMAND, "portalFollow", "followLift", "follow"));
        assertEquals("followLift", pick(Need.COMMAND, "followLift", "follow"), "抽到飞：起飞接手地面赶路（不和走路二次抽签）");
        for (String k : List.of("follow", "moveTo", "regroup")) assertEquals(k, pick(Need.COMMAND, k), "三者按命令模式互斥，各自可行时独占");
        // 站位 / 听令也是执行命令的内容（S0 旧命令段在这个需要下照跑漫步 / 原地看，AC-M2-6、AC-BRAIN-3b）：排在赶路之后，站住先于漫步
        assertEquals("follow", pick(Need.COMMAND, "follow", "stand", "wander"), "赶路可行时站住 / 漫步不进抽签");
        assertEquals("stand", pick(Need.COMMAND, "stand", "wander"));
        assertEquals("wander", pick(Need.COMMAND, "wander"));
    }

    @Test
    void idleStandsBeforeWanderingAndTheRingComesFirst() {
        assertEquals("endRing", pick(Need.IDLE, "endRing", "stand", "wander"));
        assertEquals("stand", pick(Need.IDLE, "stand", "wander"));
        assertEquals("wander", pick(Need.IDLE, "wander"));
        assertNull(pick(Need.IDLE, "follow", "portalFollow", "followLift"), "执行命令的候选不进闲置");
    }
}
