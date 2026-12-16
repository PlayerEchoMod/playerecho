package io.github.noncontextual.playerecho.boss;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 特殊角色「_________」战略凋零轨道炮模板选择验证 */
class UnderscoreCannonTest {
    @Test
    void tacticalTemplateSelectionMatchesBattleSituation() {
        var tpl = AutoSkills.pickTacticalTemplate(16, 0, false);
        assertEquals("salvo_sky_barrage", tpl.id());
        assertEquals(6, tpl.waves().size(), "应为 6 波");
        for (int i = 0; i < 6; i++) {
            var w = tpl.waves().get(i);
            assertEquals(io.github.noncontextual.playerecho.weapons.WitherCannonPattern.Pattern.HEMISPHERE, w.pattern());
            assertEquals(2400, w.count(), "自动释放每波 = 内置 4800 × AUTO_SHOTS 0.5");
            assertEquals(48, w.heightOffset());
            assertEquals(i == 0 ? 0 : 200, w.delayTicks());
        }
        assertEquals(3600, UnderscoreCannon.COOLDOWN_TICKS, "释放完后全军共享 CD 应为 3 分钟 (3600 tick)");
    }

    @Test
    void factionCooldownIsSharedAndCleared() {
        io.github.noncontextual.playerecho.weapons.WitherCannon.clear();
        assertFalse(io.github.noncontextual.playerecho.weapons.WitherCannon.factionCooling("null", 100));
        io.github.noncontextual.playerecho.weapons.WitherCannon.markFactionCooldown("null", 580);
        assertTrue(io.github.noncontextual.playerecho.weapons.WitherCannon.factionCooling("null", 300), "同阵营冷却期间共享拦截");
        assertFalse(io.github.noncontextual.playerecho.weapons.WitherCannon.factionCooling("law", 300), "不同阵营互不影响");
        assertFalse(io.github.noncontextual.playerecho.weapons.WitherCannon.factionCooling("null", 580), "到期后放行");
        io.github.noncontextual.playerecho.weapons.WitherCannon.clear();
    }

    /** special_role_autoskills_1210 §1.3：_________ 不在场不放；在场且开关开才放；/pecho summon 的 Boss 军照旧只放凋零炮 */
    @Test
    void playerArmyFiresOnlyWhenPresentAndSwitchedOn() {

        String wither = io.github.noncontextual.playerecho.army.RoleSkills.WITHER, mobs = io.github.noncontextual.playerecho.army.RoleSkills.MOBS;
        assertFalse(UnderscoreCannon.fires(true, false, java.util.Set.of(), wither), "缺省全关：在场也不放");
        assertFalse(UnderscoreCannon.fires(true, false, java.util.Set.of(), mobs));
        assertTrue(UnderscoreCannon.fires(true, false, java.util.Set.of(wither), wither), "在场且开关开");
        assertFalse(UnderscoreCannon.fires(true, false, java.util.Set.of(wither), mobs), "只开凋零炮时怪物轨道炮不放");
        assertTrue(UnderscoreCannon.fires(true, false, java.util.Set.of(mobs), mobs));
        assertFalse(UnderscoreCannon.fires(false, false, java.util.Set.of(wither, mobs), wither), "_________ 不在场 / 阵亡 / 不属本军：不放");
        assertFalse(UnderscoreCannon.fires(false, false, java.util.Set.of(wither, mobs), mobs));

    }

    @Test
    void summonedBossArmyKeepsItsCannonRegardlessOfSwitches() {
        String wither = io.github.noncontextual.playerecho.army.RoleSkills.WITHER, mobs = io.github.noncontextual.playerecho.army.RoleSkills.MOBS;
        assertTrue(UnderscoreCannon.fires(true, true, java.util.Set.of(), wither), "/pecho summon 的 Boss 军：凋零炮照旧，不看开关");
        assertFalse(UnderscoreCannon.fires(true, true, java.util.Set.of(mobs), mobs), "Boss 军不加怪物轨道炮");
        assertEquals(3000, UnderscoreCannon.QUIET_TICKS, "Boss 军首发静默 2.5 分钟（作者 12-11）");
        assertEquals(3000, UnderscoreCannon.PLAYER_QUIET_TICKS, "玩家军首波凋零炮 2.5 分钟静默");
    }

    /** 真人首领不再由 AutoSkills 替整支军队放技能；Bot 伪领袖开着自动化照旧；Boss 军由 BossSummons 推进 */
    @Test
    void humanLeadersNoLongerDriveWholeArmyAutomation() {
        assertFalse(AutoSkills.drives(true, false, true), "真人首领开着旧自动化也不跑");
        assertTrue(AutoSkills.drives(true, false, false), "Bot 伪领袖照旧");
        assertFalse(AutoSkills.drives(false, false, false));
        assertFalse(AutoSkills.drives(true, true, false), "/pecho summon 的 Boss 军不走这里");
    }
}
