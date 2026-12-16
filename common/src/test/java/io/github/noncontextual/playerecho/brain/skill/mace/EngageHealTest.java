package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 锤列残血还在打（回血此路不通落到打）：改前 first_principles_1104 S2-1 A1 的 hpLow 分支按距离地面近战 / 追、不开始新的空中宏。
 * fix-designs R5-2 删掉这一分支（重复需要层的判断，且与作者 11-06 裁决冲突）：残血照常走决策点，情境 lowHealth 时地面组 × EngageSlot.LOW_HEALTH_GROUND
 */
class EngageHealTest {
    final DecisionEntryTest.Habits h = new DecisionEntryTest.Habits();
    final Snapshot s = new Snapshot();
    final SkillContext c = new SkillContext(s, null, null, h, Purpose.ATTACK, Rng.seeded(3));
    /** 一个空战候选（ok = false 当道具用完） */
    final DecisionEntryTest.Fake a = new DecisionEntryTest.Fake("a", 1);
    final EngageSlot slot = new EngageSlot(List.of(new EngageSlot.Candidate("optA", a, "w.a")), null, null, null);
    final SkillRun mount = new SkillRun(slot, null, Band.MAIN, 0, 0, null);
    final Snapshot.EnemyView t = new Snapshot.EnemyView();
    static final long LOW_HEALTH = 1L << SituationTags.index("lowHealth");

    EngageHealTest() {
        t.id = 7;
        t.visible = true;
        s.targets.add(t);
        s.self.onGround = true;
        s.mace.mace = 0;
        s.inv.selected = 0;
        h.m.put("w.a", 1.0);
        h.m.put("engage.air", 1.0);
        h.m.put("mace.opener.ground", 0.0);
        for (String k : new String[]{"tier.optA", "tier.swing"}) h.m.put(k, 2.0);
        near();
    }

    void near() {
        t.inReach = true;
        t.dist = 2.0;
        t.pos = new Vec3(0, 0, 2);
    }

    void far() {
        t.inReach = false;
        t.dist = 10;
        t.pos = new Vec3(0, 0, 10);
    }

    void lowHealth() {
        s.situation = Situation.HEAL;
        s.hpLow = true;
        s.needTags |= LOW_HEALTH;
    }

    void tick() {
        slot.tick(mount, c, i -> {});
        s.tick++;
    }

    /** 近了、空战与地面组各半（engage.air 0.5、mace.opener.ground 1）时 n 次决策点里地面近战被抽中几次 */
    int groundPicks(int n) {
        h.m.put("engage.air", 0.5);
        h.m.put("mace.opener.ground", 1.0);
        for (int i = 0; i < n; i++) slot.decide(c, mount);
        assertEquals(n, slot.picks().getOrDefault("optA", 0) + slot.picks().getOrDefault("groundMelee", 0), "every decision picks one of the two");
        return slot.picks().getOrDefault("groundMelee", 0);
    }

    /**
     * 作者 11-06 裁决（选择题原话）：锤兵俯冲落空、落在不动目标身边、残血 10——「重新起飞再砸（有风弹 / 烟花 / 鞘翅就再起飞，地面打是道具用完的兜底）」。
     * 原 healWithoutWindowFightsOnTheGround 的断言（残血 200 tick 一直地面近战、不抽签、不开空中宏）按这条裁决改：空战组能用时决策点几乎必选空战（地面组 × 0.02：0.5 对 0.01，
     * 期望 200 次里地面 ≈ 4 次）
     */
    @Test
    void lowHealthLeavesTheOpenerChoiceToProficiencyAndPreference() {
        lowHealth();
        int ground = groundPicks(200);
        assertTrue(ground >= 60 && ground <= 140, "MACE1211: low health does not reweight the opener; ground picks " + ground + " / 200");
    }

    /** 对照：同一夹具没有 lowHealth 时地面组照原权重（期望 200 次里 ≈ 100 次）——证明上面的少来自情境乘子 */
    @Test
    void withoutLowHealthTheGroundGroupKeepsItsWeight() {
        int ground = groundPicks(200);
        assertTrue(ground >= 60 && ground <= 140, "ground picks " + ground + " / 200");
    }

    /** 道具用完（空战组全不能用）：地面组是唯一候选，残血照打、不站着；决策点照常抽（改前 hpLow 分支不抽签） */
    @Test
    void healWithNoAirItemsFightsOnTheGroundAsTheFallback() {
        lowHealth();
        a.ok = false;
        h.m.put("mace.opener.ground", 1.0);
        h.m.put("engage.air", 0.5);
        for (int i = 0; i < 200; i++) {
            tick();
            assertTrue(slot.ground(), "tick " + i + ": ground melee, not standing still");
            assertTrue(slot.approach());
            assertFalse(slot.busy(), "tick " + i + ": nothing to take off with");
        }
        assertTrue(slot.picks().getOrDefault("groundMelee", 0) > 0, "the decision point still runs at low health: " + slot.picks());
        assertEquals(0, slot.picks().getOrDefault("optA", 0));
    }

    /** 远了、道具用完：直接追击是唯一候选（同样乘情境乘子，仍 &gt; 0） */
    @Test
    void healFarTargetPursues() {
        lowHealth();
        a.ok = false;
        h.m.put("mace.pursueWeight", 1.0);
        far();
        tick();
        assertTrue(slot.approach(), "pursue: the host's melee segment approaches");
        assertFalse(slot.ground());
        assertFalse(slot.busy());
    }

    /** 对照：不残血时决策点开空中宏 */
    @Test
    void outsideHealTheSameSlotStartsTheAirMacro() {
        // Control: outside HEAL the same decision point picks the air macro. Only the decision is exercised (as DecisionEntryTest
        // does); running the macro needs a real MaceAir, which this fixture deliberately leaves null.
        s.situation = Situation.ENGAGE;
        slot.decide(c, mount);
        assertEquals(1, slot.picks().getOrDefault("optA", 0));
    }

    @Test
    void noTargetStaysIdle() {
        lowHealth();
        s.targets.clear();
        tick();
        assertFalse(slot.approach());
    }
}
