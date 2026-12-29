package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.ui.PanelClick;
import io.github.noncontextual.playerecho.ui.PanelSpec;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.boss.BossBlockRule;
import io.github.noncontextual.playerecho.army.StrikeCommands;
import io.github.noncontextual.playerecho.weapons.ExplosionRules;

import org.junit.jupiter.api.Test;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import static org.junit.jupiter.api.Assertions.*;

class DevSwitchOnlyTest {
    @Test void tntParametersSelectAGateBatchButCannotOverrideDevTerrain() {
        assertFalse(StrikeCommands.TNT_KEYS.contains("blocks"));
        assertTrue(StrikeCommands.TNT_KEYS.contains("batch"));
        var layout = PanelFixtures.layout(StrikePanel.View.TNT);
        assertEquals(1, Arrays.stream(layout).filter(c -> c == StrikePanel.Control.TNT_BATCH).count());
        assertNotNull(PanelSpec.LEADER.get(StrikePanel.Control.TNT_BATCH));
        assertTrue(Arrays.stream(StrikePanel.Control.values()).noneMatch(c -> c.name().equals("TNT_BLOCKS")));
    }
    @Test void compactDevLayoutContainsTheAuthorizedControls() {
        var layout=PanelFixtures.layout(StrikePanel.View.DEV);
        assertEquals(54,layout.length);assertEquals(6,StrikePanel.View.DEV.rows);
        var expected=Set.of(StrikePanel.Control.DIFFICULTY,StrikePanel.Control.MSPT,StrikePanel.Control.CARPETFALL,
                StrikePanel.Control.CONFIG_SCOPE,StrikePanel.Control.ITEM_DESCRIPTIONS,StrikePanel.Control.DEBUG,
                StrikePanel.Control.FRIENDLY_FIRE,
                // 作者 11-07：开发者工具加「鸣谢」（只读名单，不是开关）
                StrikePanel.Control.CREDITS,
                // 作者 11-14 夜：「打法」原剧 / 全技巧（「基本同意」）
                StrikePanel.Control.REPERTOIRE,
                // 作者 11-15：光效、死亡音效、Spoke 滞留图腾、计分板队伍搬进开发者面板（第 2 行）
                StrikePanel.Control.SPOKE, StrikePanel.Control.SOUND, StrikePanel.Control.DEV_RECALL, StrikePanel.Control.LEADER,
                // 作者 11-15：「凋零轨道炮，tnt 矿车是否掉落物品从面板转移到 dev 面板」「还有是否摧毁地形也放 dev 面板」；
                // 作者 11-17「爆炸破坏点进去分为 破坏掉落物开关，tnt 矿车破坏开关，tnt 轨道炮破坏开关，凋零轨道炮破坏开关」：一格入口（panel_rules 守则 14）
                StrikePanel.Control.EXPLOSION, StrikePanel.Control.BOSS_BLOCKS, StrikePanel.Control.DEV_TOTEM,
                // 作者 11-17：进入世界提示开 / 关（join_notice_1117）
                StrikePanel.Control.JOIN_NOTICE,
                // QUIETJOIN1213；阵亡退出行另一个开关
                StrikePanel.Control.QUIET_JOIN, StrikePanel.Control.QUIET_DEATH,
                // 作者 12-16：开发者面板手动迁移旧版配置按钮
                StrikePanel.Control.MIGRATE_LEGACY,
                // 作者 12-24：召唤编制、内置 Kit 等分别恢复默认
                StrikePanel.Control.DEFAULTS,
                // panel_rules §6：设置页只有返回，在最后一行第一格
                StrikePanel.Control.BACK);
        assertEquals(expected,Arrays.stream(layout).filter(java.util.Objects::nonNull).collect(Collectors.toSet()));
        // 作者 11-17「我看二元开关不应该设置成两个呀，重新整理一下 dev 面板！」：一行一类、类别第一项在行首、同类往左收（panel_rules 守则 14 布局表）；
        // 作者 11-17「敌对队伍不应该是首领面板的吗」：敌对队伍一行删掉（首领面板 交战设置 → 地图队伍 是同一张表），下面的行往上收
        StrikePanel.Control[][] rows={
                {StrikePanel.Control.DIFFICULTY,StrikePanel.Control.REPERTOIRE,StrikePanel.Control.DEV_RECALL,StrikePanel.Control.CARPETFALL,StrikePanel.Control.BOSS_BLOCKS,StrikePanel.Control.DEV_TOTEM,null,null,StrikePanel.Control.CREDITS},
                {StrikePanel.Control.SPOKE,StrikePanel.Control.SOUND,StrikePanel.Control.EXPLOSION,null,null,null,null,null,null},
                {StrikePanel.Control.LEADER,StrikePanel.Control.FRIENDLY_FIRE,null,null,null,null,null,null,null},
                {StrikePanel.Control.ITEM_DESCRIPTIONS,StrikePanel.Control.JOIN_NOTICE,StrikePanel.Control.QUIET_JOIN,StrikePanel.Control.QUIET_DEATH,null,null,null,null,null},
                {StrikePanel.Control.MSPT,StrikePanel.Control.DEBUG,StrikePanel.Control.CONFIG_SCOPE,StrikePanel.Control.MIGRATE_LEGACY,StrikePanel.Control.DEFAULTS,null,null,null,null},
                {StrikePanel.Control.BACK,null,null,null,null,null,null,null,null}};
        for(int r=0;r<6;r++)assertArrayEquals(rows[r],Arrays.copyOfRange(layout,r*9,r*9+9),"dev row "+(r+1));
        assertEquals(StrikePanel.Control.CREDITS,layout[StrikePanel.CREDITS_CELL]);
        for(var control:expected)assertEquals(1,Arrays.stream(layout).filter(c->c==control).count(),control+" occupies one cell");
        for(var control:expected)assertNotNull(PanelSpec.DEV.get(control));
        // 爆炸破坏子面板：四个开关各一格（照作者 11-17 原话的顺序：掉落物、TNT 矿车、TNT 轨道炮、凋零轨道炮），返回在最后一行第一格（守则 7）
        var blast=PanelFixtures.layout(StrikePanel.View.EXPLOSION);
        assertTrue(StrikePanel.View.EXPLOSION.dev());assertEquals(StrikePanel.View.DEV,StrikePanel.View.EXPLOSION.parent());
        assertArrayEquals(new StrikePanel.Control[]{StrikePanel.Control.EXPLOSION_DROPS,StrikePanel.Control.EXPLOSION_TNT,StrikePanel.Control.EXPLOSION_ORBITAL,StrikePanel.Control.EXPLOSION_CANNON},Arrays.copyOfRange(blast,0,4));
        assertEquals(StrikePanel.Control.BACK,blast[45]);
        assertEquals(5,Arrays.stream(blast).filter(java.util.Objects::nonNull).count());
        for(var c:new StrikePanel.Control[]{StrikePanel.Control.EXPLOSION_DROPS,StrikePanel.Control.EXPLOSION_TNT,StrikePanel.Control.EXPLOSION_ORBITAL,StrikePanel.Control.EXPLOSION_CANNON}) {
            assertEquals(PanelClick.Kind.STATE,StrikePanel.kind(c));assertNotNull(PanelSpec.DEV.get(c));
        }
        assertEquals(PanelClick.Kind.ENTRY,StrikePanel.kind(StrikePanel.Control.EXPLOSION));
    }

    @Test void bossBlockPageHasTwoIndependentSwitches() {
        var view = StrikePanel.View.BOSS_BLOCKS;
        var layout = PanelFixtures.layout(view);
        assertTrue(view.dev());
        assertEquals(StrikePanel.View.DEV, view.parent());
        assertEquals(StrikePanel.Control.BOSS_PLACE, layout[0]);
        assertEquals(StrikePanel.Control.BOSS_DIG, layout[1]);
        assertEquals(StrikePanel.Control.BACK, layout[45]);
        assertEquals(3, Arrays.stream(layout).filter(java.util.Objects::nonNull).count());
        for (var c : java.util.List.of(layout[0], layout[1])) {
            assertEquals(PanelClick.Kind.STATE, StrikePanel.kind(c));
            assertNotNull(PanelSpec.DEV.get(c));
        }
    }

    @Test void bossBlockSettingsRoundTripAndDefaultToOpenIndependently() {
        try {
            var dev = new com.google.gson.JsonObject();
            dev.addProperty("bossPlaceBlocks", false);
            dev.addProperty("bossDigBlocks", "invalid");
            BossBlockRule.load(dev);
            assertFalse(BossBlockRule.PLACE.enabled);
            assertTrue(BossBlockRule.DIG.enabled);
            var stored = new com.google.gson.JsonObject();
            BossBlockRule.store(stored);
            BossBlockRule.load(null);
            assertTrue(BossBlockRule.PLACE.enabled && BossBlockRule.DIG.enabled);
            BossBlockRule.load(stored);
            assertFalse(BossBlockRule.PLACE.enabled);
            assertTrue(BossBlockRule.DIG.enabled);
            var digOnly = new com.google.gson.JsonObject();
            digOnly.addProperty("bossDigBlocks", false);
            BossBlockRule.load(digOnly);
            assertTrue(BossBlockRule.PLACE.enabled);
            assertFalse(BossBlockRule.DIG.enabled);
        } finally {
            BossBlockRule.load(null);
        }
    }

    /** 迁移（panel_rules 守则 14）：旧存档只有 explosionTerrain 时破坏开关都取它，掉落物照旧值；新键在时以新键为准；没有 devSettings = 默认（作者 12-12：三个破坏地形开、掉落物关） */
    @Test void explosionSwitchesMigrateFromTheOldTerrainFlag() {
        var old=new com.google.gson.JsonObject();old.addProperty("explosionTerrain",false);old.addProperty("explosionDrops",true);
        ExplosionRules.load(old);
        assertFalse(ExplosionRules.tntTerrain);assertFalse(ExplosionRules.orbitalTerrain);assertFalse(ExplosionRules.cannonTerrain);assertTrue(ExplosionRules.drops);
        var stored=new com.google.gson.JsonObject();ExplosionRules.store(stored);
        assertFalse(stored.get("explosionTntTerrain").getAsBoolean());assertFalse(stored.get("explosionOrbitalTerrain").getAsBoolean());assertFalse(stored.get("explosionCannonTerrain").getAsBoolean());assertTrue(stored.get("explosionDrops").getAsBoolean());
        var legacyOn=new com.google.gson.JsonObject();legacyOn.addProperty("explosionTerrain",true);
        ExplosionRules.load(legacyOn);
        assertTrue(ExplosionRules.tntTerrain&&ExplosionRules.orbitalTerrain&&ExplosionRules.cannonTerrain,"legacy terrain on carries to every source");
        var mixed=new com.google.gson.JsonObject();mixed.addProperty("explosionTerrain",false);mixed.addProperty("explosionTntTerrain",true);
        ExplosionRules.load(mixed);
        assertTrue(ExplosionRules.tntTerrain);assertFalse(ExplosionRules.orbitalTerrain);assertFalse(ExplosionRules.cannonTerrain);assertFalse(ExplosionRules.drops);
        ExplosionRules.load(null);
        assertTrue(ExplosionRules.tntTerrain&&ExplosionRules.orbitalTerrain&&ExplosionRules.cannonTerrain&&!ExplosionRules.drops);
        ExplosionRules.load(new com.google.gson.JsonObject());
        assertTrue(ExplosionRules.tntTerrain&&ExplosionRules.orbitalTerrain&&ExplosionRules.cannonTerrain&&!ExplosionRules.drops,"world without the keys gets the default: terrain on, drops off");
        var saved=new com.google.gson.JsonObject();saved.addProperty("explosionTntTerrain",true);saved.addProperty("explosionCannonTerrain",true);saved.addProperty("explosionDrops",false);
        ExplosionRules.load(saved);
        assertTrue(ExplosionRules.tntTerrain&&ExplosionRules.cannonTerrain&&!ExplosionRules.drops,"old world that stored on keeps on");
        assertTrue(ExplosionRules.orbitalTerrain,"a world saved before the orbital switch existed gets the default (on)");
        ExplosionRules.load(null);
    }

    /** TNT 轨道炮破坏地形（OrbitalCannon 的 TNT，TntEntityMixin）：默认开，explosionOrbitalTerrain 往返，关 = NONE、开 = 原版类型 */
    @Test void orbitalTerrainSwitchRoundTripsAndMapsTheSourceType() {
        ExplosionRules.load(null);
        assertTrue(ExplosionRules.orbitalTerrain,"on by default (12-12: terrain switches default on, drops off)");
        var off=new com.google.gson.JsonObject();off.addProperty("explosionOrbitalTerrain",false);
        ExplosionRules.load(off);
        assertEquals(net.minecraft.world.level.Level.ExplosionInteraction.NONE,ExplosionRules.orbitalType(net.minecraft.world.level.Level.ExplosionInteraction.TNT));
        var on=new com.google.gson.JsonObject();on.addProperty("explosionOrbitalTerrain",true);on.addProperty("explosionTerrain",false);
        ExplosionRules.load(on);
        assertTrue(ExplosionRules.orbitalTerrain,"the new key wins over the legacy one");
        assertFalse(ExplosionRules.tntTerrain||ExplosionRules.cannonTerrain,"the other sources keep the legacy value");
        assertEquals(net.minecraft.world.level.Level.ExplosionInteraction.TNT,ExplosionRules.orbitalType(net.minecraft.world.level.Level.ExplosionInteraction.TNT));
        var stored=new com.google.gson.JsonObject();ExplosionRules.store(stored);
        assertTrue(stored.get("explosionOrbitalTerrain").getAsBoolean());assertFalse(stored.has("explosionTerrain"));
        ExplosionRules.load(stored);
        assertTrue(ExplosionRules.orbitalTerrain&&!ExplosionRules.tntTerrain&&!ExplosionRules.cannonTerrain);
        ExplosionRules.load(null);
    }

    /** 难度页五个预设（panel_rules 守则 8：原来点了没反应）现在左键 = 设成这一档；进不去的「设置存档」页删掉（存档槽命令照旧） */
    @Test void presetsWorkAndTheUnreachableSlotPageIsGone() {
        var option = PanelSpec.DEV.get(StrikePanel.Control.DIFF_PICK);
        assertEquals(java.util.List.of("▶ 左键点击 - 设为这个难度"), PanelFixtures.hints(PanelClick.Kind.OPTION, option.left(), option.right()));
        assertEquals(PanelClick.Kind.OPTION,StrikePanel.kind(StrikePanel.Control.DIFF_PICK));
        assertTrue(Arrays.stream(StrikePanel.View.values()).noneMatch(v->v.name().equals("SLOTS")));
        for(var removed: new StrikePanel.Control[]{StrikePanel.Control.SLOTS,StrikePanel.Control.DEMO,StrikePanel.Control.UNIT_CAP,
                StrikePanel.Control.SPAWN,StrikePanel.Control.TEAM_NEW,StrikePanel.Control.ASSIGN_SELF}) {
            assertFalse(Arrays.asList(PanelFixtures.layout(StrikePanel.View.DEV)).contains(removed));
            assertFalse(PanelSpec.DEV.containsKey(removed));
        }
    }

    /** CONSTRAINTS C26：开发者面板每格的「默认值为」= 没存过设置的世界里代码给的值（12-16 发现爆炸破坏三格还写着 11-18 的「关」，代码 12-12 起默认开）。
     * 名单写死：新增有值的开关要进名单，删掉默认值说明也会红 */
    @Test void devPanelDefaultsMatchAFreshWorld() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        var C = StrikePanel.Control.class;
        var compared = java.util.EnumSet.of(StrikePanel.Control.MSPT, StrikePanel.Control.CARPETFALL, StrikePanel.Control.ITEM_DESCRIPTIONS, StrikePanel.Control.DEBUG,
                StrikePanel.Control.SOUND, StrikePanel.Control.DEV_RECALL, StrikePanel.Control.BOSS_PLACE, StrikePanel.Control.BOSS_DIG,
                StrikePanel.Control.EXPLOSION_DROPS, StrikePanel.Control.EXPLOSION_TNT, StrikePanel.Control.EXPLOSION_ORBITAL, StrikePanel.Control.EXPLOSION_CANNON,
                StrikePanel.Control.JOIN_NOTICE, StrikePanel.Control.QUIET_JOIN, StrikePanel.Control.QUIET_DEATH, StrikePanel.Control.REPERTOIRE, StrikePanel.Control.DIFFICULTY);
        // 这三格的当前值要服务器或加载器（计分板 / 配置文件 / 内置数据包），默认值直接对源头常量
        var fromSource = java.util.Map.of(
                StrikePanel.Control.SPOKE, io.github.noncontextual.playerecho.world.SpokeNight.DEFAULT_ACTIVE ? "开" : "关",
                StrikePanel.Control.FRIENDLY_FIRE, (io.github.noncontextual.playerecho.army.TeamFriendlyFire.DEFAULT_OPEN ? io.github.noncontextual.playerecho.army.TeamFriendlyFire.State.OPEN : io.github.noncontextual.playerecho.army.TeamFriendlyFire.State.CLOSED).label,
                StrikePanel.Control.CONFIG_SCOPE, io.github.noncontextual.playerecho.world.ConfigurationScope.DEFAULT_SHARED ? "存档共享" : "存档隔离");
        var withDefault = java.util.EnumSet.noneOf(C);
        for (var e : PanelSpec.DEV.entrySet()) if (e.getValue().def() != null) withDefault.add(e.getKey());
        var expected = java.util.EnumSet.copyOf(compared);
        expected.addAll(fromSource.keySet());
        assertEquals(expected, withDefault, "every dev control that shows 默认值为 is checked here, and none lost its default");
        var empty = new com.google.gson.JsonObject();
        try {
            io.github.noncontextual.playerecho.ui.DevTools.load(empty);
            io.github.noncontextual.playerecho.ui.UxSettings.load(empty);
            io.github.noncontextual.playerecho.world.CarpetFall.load(empty);
            io.github.noncontextual.playerecho.world.DeathSound.load(empty);
            io.github.noncontextual.playerecho.input.InputSession.debug = io.github.noncontextual.playerecho.input.InputSession.DEBUG_DEFAULT;
            for (var c : compared) {
                var spec = PanelSpec.DEV.get(c);
                var at = new PanelSpec.Ctx(null, 0, null);
                assertEquals(spec.def().apply(at), spec.current().apply(at), c + " default shown in the panel = fresh-world value");
            }
            for (var e : fromSource.entrySet()) assertEquals(e.getValue(), PanelSpec.DEV.get(e.getKey()).def().apply(new PanelSpec.Ctx(null, 0, null)), e.getKey().toString());
        } finally {
            ExplosionRules.load(null);
            BossBlockRule.load(null);
        }
    }

    /** 难度页：每个难度一句话，弱 / 中等 / 强的份额与 Preset.p 一致，占 0 的不写 */
    @Test void difficultyIsToldInPlainShares() {
        var diff = PanelSpec.DEV.get(StrikePanel.Control.DIFFICULTY);
        try {
            for (var p : io.github.noncontextual.playerecho.brain.data.Difficulty.Preset.values()) {
                io.github.noncontextual.playerecho.brain.data.Difficulty.set(p);
                assertEquals(p.label, diff.current().apply(new PanelSpec.Ctx(null, 0, null)));
                String told = io.github.noncontextual.playerecho.ui.StrikeDifficultyPage.levels(p);
                assertFalse(told.contains("等级") || told.startsWith("0%") || told.contains("，0%"), told);
            }
        } finally {
            io.github.noncontextual.playerecho.brain.data.Difficulty.set(null);
        }
        assertEquals("10% T1（强），35% T3（中等），55% T5（弱）", io.github.noncontextual.playerecho.ui.StrikeDifficultyPage.levels(io.github.noncontextual.playerecho.brain.data.Difficulty.Preset.VETERAN));
        assertEquals("70% T1（强），30% T3（中等）", io.github.noncontextual.playerecho.ui.StrikeDifficultyPage.levels(io.github.noncontextual.playerecho.brain.data.Difficulty.Preset.ACE));
        assertEquals("全部 T1（强）", io.github.noncontextual.playerecho.ui.StrikeDifficultyPage.levels(io.github.noncontextual.playerecho.brain.data.Difficulty.Preset.PERFECT));
    }

    /** CONSTRAINTS C26：docs/COMMANDS.md 里抄写的代码事实，按所在那一行查（不在全文里碰运气） */
    @Test void commandsDocMirrorsCode() throws java.io.IOException {
        var lines = java.nio.file.Files.readAllLines(java.nio.file.Path.of("docs/COMMANDS.md"), java.nio.charset.StandardCharsets.UTF_8);
        java.util.function.Function<String, String> row = head -> lines.stream().filter(l -> l.startsWith(head)).findFirst().orElseThrow(() -> new AssertionError("no line starting " + head));
        String spawn = row.apply("| dev | `dev spawn <");
        String archetypes = String.join("\\|", io.github.noncontextual.playerecho.ui.DevTools.ARCHETYPES.stream().map(io.github.noncontextual.playerecho.ui.DevTools.Archetype::id).toList());
        assertTrue(spawn.startsWith("| dev | `dev spawn <" + archetypes + ">`"), "dev spawn archetypes: " + archetypes);
        assertTrue(spawn.contains("<数量 1–" + io.github.noncontextual.playerecho.ui.DevTools.MAX_COUNT + ">"), "dev spawn count range");
        assertTrue(spawn.contains("<" + String.join("\\|", io.github.noncontextual.playerecho.ui.DevTools.TIER_IDS) + ">"), "dev spawn difficulty options");
        String spar = row.apply("| dev | `dev spar player");
        var lv = io.github.noncontextual.playerecho.army.SoloBots.TEST_TIER + "–" + io.github.noncontextual.playerecho.army.Proficiencies.MAX_LEVEL;
        assertTrue(spar.contains("[tier " + lv + "]"), "spar tier range " + lv);
        assertTrue(spar.contains(String.join("\\|", io.github.noncontextual.playerecho.kits.McTiers.KITS)), "spar kit short names");
        assertTrue(spar.contains("背包") && spar.contains("不恢复"), "spar row warns about the inventory");
        String cap = row.apply("| config | `config unitcap");
        assertTrue(cap.contains("1–" + io.github.noncontextual.playerecho.unit.UnitCap.MAX + "，默认 " + io.github.noncontextual.playerecho.unit.UnitCap.MAX), "unitcap range and default");
        String presets = row.apply("- **难度预设**");
        for (var p : io.github.noncontextual.playerecho.brain.data.Difficulty.Preset.values()) {
            String shares = p == io.github.noncontextual.playerecho.brain.data.Difficulty.Preset.HACKER ? "全员 T0" : Math.round(p.p[2] * 100) + " / " + Math.round(p.p[1] * 100) + " / " + Math.round(p.p[0] * 100);
            assertTrue(java.util.regex.Pattern.compile(java.util.regex.Pattern.quote(p.label + " " + p.id) + "（(等级 1 / 3 / 5 = )?" + java.util.regex.Pattern.quote(shares)).matcher(presets).find(),
                    "COMMANDS.md difficulty shares for " + p.id + " = " + shares);
        }
        String dev = row.apply("- **开发者工具**（管理员；");
        assertTrue(dev.contains("破坏地形默认" + (ExplosionRules.DEFAULT_TERRAIN ? "开" : "关") + "、掉落物默认" + (ExplosionRules.DEFAULT_DROPS ? "开" : "关")), "explosion defaults");
        assertTrue(dev.contains("默认" + (io.github.noncontextual.playerecho.world.ConfigurationScope.DEFAULT_SHARED ? "共享" : "隔离")), "config scope default");
    }
}
