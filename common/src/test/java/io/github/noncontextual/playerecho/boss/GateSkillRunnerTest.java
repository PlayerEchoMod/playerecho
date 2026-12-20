package io.github.noncontextual.playerecho.boss;

import io.github.noncontextual.playerecho.deploy.GateSkills;
import io.github.noncontextual.playerecho.unit.Position;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 审计 12-17 对 GateSkillRunner / BossSummons 执行端的回归：只测不碰世界的部分 */
class GateSkillRunnerTest {
    @AfterEach void clear() { GateSkillRunner.clear(); }

    /** P0：待命目标先按剩余名额、再按一行 700 裁，构造 Position.Value 不抛 */
    @Test void stagedTargetIsClampedBeforeTheRowIsBuilt() {
        int want = GateSkillRunner.stagedTarget(0, 701, Integer.MAX_VALUE);
        assertEquals(Position.MAX_COUNT, want);
        assertDoesNotThrow(() -> new Position.Value("preset:troop:null_soldier.spoke", want, 0, null, null));
        assertEquals(5 + 3, GateSkillRunner.stagedTarget(5, 701, 3), "remaining room 3");
        assertEquals(5, GateSkillRunner.stagedTarget(5, 10, 0));
    }

    /** 下落时间：h = down·t + 0.04·t²；向下越快落得越早 */
    @Test void fallTimeShrinksWithDownwardSpeed() {
        double still = GateSkillRunner.fallTicks(0, 10), fast = GateSkillRunner.fallTicks(1, 10);
        assertEquals(Math.sqrt(10 / 0.04), still, 1e-9);
        assertTrue(fast < still, fast + " vs " + still);
        assertEquals(10, 1 * fast + 0.04 * fast * fast, 1e-9);
    }

    /** 阵亡按死亡事件记，没被扫描采样过的生命也减剩余；同一条生命只记一次 */
    @Test void deathsCountPerLifeEvent() {
        var army = GateSkills.Army.bot(GateSkills.Config.NONE, List.of(new GateSkills.RowDef("p", 1, 1, null)), 0);
        var dead = new HashSet<String>();
        assertTrue(GateSkillRunner.memberDied(army, dead, "p", "FerreMC", "life-1"));
        assertEquals(0, army.remaining("p"));
        assertFalse(GateSkillRunner.memberDied(army, dead, "p", "ferremc", "life-1"));
    }

    /** 真人关掉再开自动化：同一份（名册与模型）留着，换人才重建 */
    @Test void humanAutomationOffOnKeepsTheLedger() {
        UUID leader = UUID.randomUUID();
        var model = GateSkills.Army.human(GateSkills.Config.of(List.of("refill"), "surge", 6), Map.of("m1", 10), 0);
        var state = new GateSkillRunner.State(model, null, leader);
        GateSkillRunner.put("law", state);
        GateSkillRunner.humanOff("law");
        assertTrue(state.paused);
        assertNull(GateSkillRunner.resume("law", UUID.randomUUID()), "another human starts afresh");
        assertSame(state, GateSkillRunner.resume("law", leader));
        assertFalse(state.paused);
    }

    /** 多队军队的行号：首领那队原样，其余加队序 */
    @Test void memberKeys() {
        assertEquals("m1", GateSkillRunner.key(0, "m1"));
        assertEquals("2#m1", GateSkillRunner.key(2, "m1"));
        assertEquals(2, GateSkillRunner.member("2#m1"));
        assertEquals("m1", GateSkillRunner.row("2#m1"));
        assertEquals(0, GateSkillRunner.member("m1"));
    }

    /** 召唤名额按 §9 首批：count 32 field 16 → 在场 16 + 待命 8 = 24，不是 32；没有补兵门技能的军队同一个公式 */
    @Test void summonAllocationUsesTheStagedFirstWave() {
        var rows = BossSummons.summonRows(List.of(new Position("m1", new Position.Value("preset:troop:nether_soldier.clown", 32, 16, null, null))));
        assertEquals(24, rows.stream().mapToInt(Position::count).sum());
        var slots = SummonLedger.allocate(rows, null, Map.of(), 700, 700);
        assertEquals(24, slots.size());
    }

    /** C21：TNT 矿车要地狱门门批次 */
    @Test void tntMinecartNeedsTheGate() {
        assertFalse(HandRecipes.tntFires(id -> id.equals(io.github.noncontextual.playerecho.kits.Abilities.TNT_MINECART)));
        assertTrue(HandRecipes.tntFires(id -> true));
    }

    /** 套用选中的领袖卡：JamatoP 的士兵维持 22，不是当前领袖 Spoke 的 14 */
    @Test void applyUsesTheChosenLeadersSquad() {
        assertEquals(22, HumanMaintain.table(FactionTemplateLoader.builtin("jamatop")).get("m1"));
        assertEquals(14, HumanMaintain.table(FactionTemplateLoader.builtin("spokeishere")).get("m1"));
    }

    /** Bot 首领死时信物按军队文件：nether drop（掉在地上仍有效），null vanish */
    @Test void leaderDeathTokenFollowsTheArmyFile() {
        assertTrue(io.github.noncontextual.playerecho.army.Tokens.dropsOnLeaderDeath("nether"));
        assertFalse(io.github.noncontextual.playerecho.army.Tokens.dropsOnLeaderDeath("null"));
        assertFalse(io.github.noncontextual.playerecho.army.Tokens.dropsOnLeaderDeath((String) null));
    }
}
