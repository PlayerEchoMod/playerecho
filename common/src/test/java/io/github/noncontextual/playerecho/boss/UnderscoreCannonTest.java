package io.github.noncontextual.playerecho.boss;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 打法动作 underscoreCannon 安排的成员凋零炮 / 生物轨道炮：模板选择与资格（ontology §5.1） */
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
        assertEquals(3600, UnderscoreCannon.WITHER.cooldown(), "释放完后全军共享 CD 应为 3 分钟 (3600 tick)");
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

    /** 资格 = 信物开着 + 军队授权这名成员；不在场不放（special_role_autoskills_1210 §1.3、ontology §5.1） */
    @Test
    void firesOnlyWhenPresentTokenOpenAndMemberGranted() {
        String bot = "preset:person:underscore.null", other = "preset:person:slicee.null";
        String w = io.github.noncontextual.playerecho.kits.Abilities.WITHER_CANNON, m = io.github.noncontextual.playerecho.kits.Abilities.MOB_ORBITAL;
        String gw = io.github.noncontextual.playerecho.kits.Abilities.grantKey(w, bot), gm = io.github.noncontextual.playerecho.kits.Abilities.grantKey(m, bot);
        var both = new io.github.noncontextual.playerecho.kits.Abilities.Token("null", "t", java.util.Set.of(w, m));
        var witherOnly = new io.github.noncontextual.playerecho.kits.Abilities.Token("null", "t", java.util.Set.of(w));
        assertFalse(UnderscoreCannon.fires(true, both, java.util.Set.of(), bot, w), "缺省全关：在场也不放");
        assertTrue(UnderscoreCannon.fires(true, both, java.util.Set.of(gw), bot, w), "在场且授权");
        assertFalse(UnderscoreCannon.fires(true, both, java.util.Set.of(gw), bot, m), "只授权凋零炮时生物轨道炮不放");
        assertTrue(UnderscoreCannon.fires(true, both, java.util.Set.of(gm), bot, m));
        assertFalse(UnderscoreCannon.fires(true, witherOnly, java.util.Set.of(gm), bot, m), "信物没开生物轨道炮：授权了也不放");
        assertFalse(UnderscoreCannon.fires(true, both, java.util.Set.of(gw), other, w), "授权只给那名成员");
        assertFalse(UnderscoreCannon.fires(false, both, java.util.Set.of(gw, gm), bot, w), "不在场 / 阵亡 / 不属本军：不放");
        assertEquals(3000, UnderscoreCannon.QUIET_TICKS, "首发静默 2.5 分钟（作者 12-11）");
    }

    @Test
    void summonTemplatesGrantTheWitherCannonOnly() {
        for (String id : java.util.List.of("spokeishere", "jamatop"))
            assertEquals(java.util.List.of("witherCannon:preset:person:underscore.null"), FactionTemplateLoader.builtins().stream()
                    .filter(t -> t.id().equals(id)).findFirst().orElseThrow().memberGrants(), id + "：召出的 Boss 军照旧只放凋零炮");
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
