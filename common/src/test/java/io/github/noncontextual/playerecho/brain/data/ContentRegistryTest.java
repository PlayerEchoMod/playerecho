package io.github.noncontextual.playerecho.brain.data;

import io.github.noncontextual.playerecho.brain.core.Selector;
import io.github.noncontextual.playerecho.brain.core.SituationLayer;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry.ContentException;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class ContentRegistryTest {
    private static final Map<String, Double> BLOCKING_WEIGHTS = Map.of("axeBreak", 1.0, "backstab", 0.3, "plainHit", 0.05);

    @Test void eraPrefsSitBetweenFactionAndRankForAnyTable() throws Exception {
        var reg = PatchedRegistry.load("layers/null.json", o -> {
            at(o, "prefs").add("heal", JsonParser.parseString("{\"w\":{\"eat:heal\":2}}"));
            at(o, "eras.jamato.prefs").add("heal", JsonParser.parseString("{\"w\":{\"eat:heal\":3}}"));
            at(o, "ranks.soldier").add("prefs", JsonParser.parseString("{\"heal\":{\"w\":{\"eat:heal\":5}}}"));
            at(o, "eras.jamato.prefs").add("phase", JsonParser.parseString("{\"ascend\":{\"mul\":{}}}"));
            at(o, "eras.jamato.prefs").add("maceOpener", JsonParser.parseString("{\"mul\":{\"windJump\":0.25}}"));
        });
        var soldier = reg.unit("null", "soldier", "jamato");
        assertEquals(List.of("null/soldier", "null/eras/jamato", "null", "defaults"), soldier.chain);
        assertEquals(5, soldier.prefs("heal", Map.of()).get("eat:heal"));
        assertEquals(3, reg.unit("null", "general", "jamato").prefs("heal", Map.of()).get("eat:heal"));
        assertEquals(2, reg.unit("null", "general", "spoke").prefs("heal", Map.of()).get("eat:heal"));
        assertEquals(reg.unit("null", "commander", "spoke").prefs("maceOpener", Map.of()).get("windJump") * 0.25,
                reg.unit("null", "commander", "jamato").prefs("maceOpener", Map.of()).get("windJump"));
        var mul = PatchedRegistry.load("layers/null.json", o -> {
            at(o, "prefs").add("idleFidget", JsonParser.parseString("{\"mul\":{\"frequency\":2}}"));
            at(o, "ranks.soldier").add("prefs", JsonParser.parseString("{\"idleFidget\":{\"mul\":{\"frequency\":3}}}"));
        });
        assertEquals(0.6, mul.unit("null", "soldier", "jamato").prefs("idleFidget", Map.of()).get("frequency"), 1e-12);
    }

    @Test void eraPrefsUseTheSameValidationAsOtherLayers() {
        assertRejected("layers/null.json", o -> at(o, "eras.jamato.prefs").add("unknown", new JsonObject()), "eras.jamato.prefs.unknown: unknown situation");
        assertRejected("layers/null.json", o -> at(o, "eras.jamato.prefs.idleFidget.mul").addProperty("frequency", -1), "eras.jamato.prefs.idleFidget.mul.frequency: weight must");
        assertRejected("layers/null.json", o -> at(o, "eras.jamato.prefs").add("heal", JsonParser.parseString("{\"set\":{\"eat:heal\":2}}")), "eras.jamato.prefs.heal.set: preferences only take mul");
    }

    private static ContentRegistry real() throws Exception {
        return ContentRegistry.load(ContentRegistry.classpath());
    }

    private static String read(ContentRegistry.Source src, String path) throws IOException {
        try (Reader r = src.open(path)) {
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[4096];
            for (int n; (n = r.read(buf)) > 0; ) sb.append(buf, 0, n);
            return sb.toString();
        }
    }

    /** 路径上缺的对象补成空的（阵营文件 12-16 起没有顶层 prefs） */
    private static JsonObject at(JsonObject o, String path) {
        for (String seg : path.split("\\.")) {
            if (!o.has(seg)) o.add(seg, new JsonObject());
            o = o.getAsJsonObject(seg);
        }
        return o;
    }

    private static void assertRejected(String path, Consumer<JsonObject> edit, String expect) {
        ContentException e = assertThrows(ContentException.class, () -> PatchedRegistry.load(path, edit));
        assertTrue(e.errors.stream().anyMatch(m -> m.contains(expect)), () -> "expected '" + expect + "' in " + e.errors);
    }

    @Test
    void shippedContentLoads() throws Exception {
        ContentRegistry reg = real();
        assertTrue(reg.skills.keySet().containsAll(List.of("critTiming", "sprintHit", "plainHit", "axeBreak", "stunSlam", "eat", "totemSwap", "reaction")));
        assertEquals(java.util.Set.of(ContentRegistry.NULL, "law", "nether", "cinder", "mafia", "cave", "soul", "mist", "pirates", "zam"), reg.factionIds());
        for (String rank : List.of("soldier", "general", "commander", "slicee")) assertNotNull(reg.unit("null", rank));
        assertEquals(List.of("null/commander", "null", "defaults"), reg.unit("null", "commander").chain);
        assertEquals(List.of("null", "defaults"), reg.unit("null", null).chain);
        assertThrows(IllegalArgumentException.class, () -> reg.unit("null", "ghost"));
    }

    @Test
    void candidateDiagnosticsKeepEveryLocationWithoutCountingAnActionTwice() throws Exception {
        var reg = PatchedRegistry.load("situations.json", o -> {
            at(o, "situations.ESCAPE").getAsJsonArray("candidates").add("typo:escape");
            at(o, "situations.CHASE").getAsJsonArray("candidates").add("typo:chase");
            o.getAsJsonArray("reflexes").add("typo");
            at(o, "phaseGraphs.maceCombo.phases.ascend").getAsJsonArray("candidates").add("typo:ascend");
        });
        var found = reg.warnings.stream().filter(w -> w.contains("typo")).toList();
        assertEquals(1, found.size(), found.toString());
        for (String path : List.of("situations.ESCAPE", "situations.CHASE", "reflexes", "phaseGraphs.maceCombo.phases.ascend"))
            assertTrue(found.getFirst().contains(path), found.toString());
        assertTrue(reg.prefCandidates.get("escape").contains("typo:escape"));
        assertTrue(reg.prefCandidates.get("chase").contains("typo:chase"));
    }

    @Test
    void shippedBowShotRequiresYawTolerance() throws Exception {
        var builtIn = real().skill("bowShot");
        for (String tier : List.of("1", "2", "3")) builtIn.tier(tier).need("yawTol");
        var missing = PatchedRegistry.load("skills/bowShot.json", o -> at(o, "tiers.2").remove("yawTol"));
        var error = assertThrows(IllegalArgumentException.class, () -> missing.skill("bowShot").tier("2").need("yawTol"));
        assertEquals("no numeric param 'yawTol'", error.getMessage());
    }

    /** AC-PARAM-12④（开发目录一半）：资源根靠 defaults.json 定位，类路径上已经没有 styles.json / factions.json */
    @Test
    void classpathAnchoredOnDefaults() throws Exception {
        assertNotNull(ContentRegistry.class.getResource("/fakesoldiers/defaults.json"));
        assertNull(ContentRegistry.class.getResource("/fakesoldiers/styles.json"));
        assertNull(ContentRegistry.class.getResource("/fakesoldiers/factions.json"));
        assertEquals(java.util.Set.of("null.json", "law.json", "nether.json", "cinder.json", "mafia.json", "cave.json", "soul.json", "mist.json", "pirates.json", "zam.json"), new java.util.HashSet<>(ContentRegistry.classpath().list("factions")));
    }

    /**
     * b1fix：换目标表按"原目标还活着且在 6 格内"的真人对拟合（fit_2026-10-25 §4 条件口径，Δ ≥ 2 为 19 / 31 = 0.61）。
     * 0.4.0 用的是含原目标已死 / 跑远的全量表（0.68 / 0.78），选择器掷签时再把这些强制换目标算一遍
     */
    @Test
    void switchTableIsConditionalOnLiveNearTarget() throws Exception {
        var h = real().unit("null", null);
        double[] expect = {0.036, 0.10, 0.26, 0.61, 0.61};
        for (int i = 0; i < expect.length; i++) assertEquals(expect[i], h.num("target.switchByDelta.p." + i, -1), 1e-9, "p." + i);
    }

    /** 迁移前 SituationLayer 的代码常数 MID 20/22、melee pad 0.5/1.5、near pad 1.5 */
    @Test
    void geometryComesFromSituations() throws Exception {
        assertEquals(new SituationLayer.Geometry(20, 22, 0.5, 1.5, 1.5), real().geometry);
        assertRejected("situations.json", o -> o.getAsJsonArray("distance").get(0).getAsJsonObject().addProperty("enter", "reach+0.5"),
                "distance.melee.enter");
        assertRejected("situations.json", o -> o.getAsJsonObject("hp").getAsJsonObject("escape").addProperty("metric", "health+absorption"),
                "hp.escape.metric");
    }

    @Test
    void renormDefaultsToNested() throws Exception {
        ContentRegistry reg = real();
        assertEquals(Selector.Renorm.NESTED, reg.unit("null", null).renorm("engage"));
        ContentRegistry flat = PatchedRegistry.load("defaults.json", o -> at(o, "prefs.engage").addProperty("renorm", "flat"));
        assertEquals(Selector.Renorm.FLAT, flat.unit("null", "soldier").renorm("engage"));
        assertEquals(Selector.Renorm.NESTED, flat.unit("null", null).renorm("chase"));
        // 只写了 mul 的表不算"第一张表"：renorm 与权重都落到下一层，mul 照乘
        ContentRegistry mulOnly = PatchedRegistry.load("layers/null.json", o -> {
            at(o, "prefs").add("engage", JsonParser.parseString("{\"w\":{\"critTiming\":0.6,\"sprintHit\":0.4},\"renorm\":\"flat\"}"));
            at(o, "ranks.soldier").add("prefs", JsonParser.parseString("{\"engage\":{\"mul\":{\"critTiming\":2}}}"));
        });
        assertEquals(Selector.Renorm.FLAT, mulOnly.unit("null", "soldier").renorm("engage"));
        assertEquals(1.2, mulOnly.unit("null", "soldier").prefs("engage", Map.of()).get("critTiming"), 1e-12);
    }

    /**
     * mul（param_layers §1.2）：乘在命中的表上；只乘已有候选，零倍数不把没写的候选变出来。
     * I17（0.8.3 第 6 步，协调者 10-31）：NULL 不再整张覆盖 engage，用全局中心；普通、包围外和举盾三种情境都保留 plainHit 兜底
     */
    @Test
    void mulScalesPickedTable() throws Exception {
        ResolvedProfile p = real().unit("null", null);
        assertEquals(0.05, p.prefs("engage", Map.of()).get("plainHit"));
        assertEquals(0.05, p.prefs("engage", Map.of("encircleOut", true)).get("plainHit"));
        assertEquals(0.05, p.prefs("engage", Map.of("targetBlocking", true)).get("plainHit"));
        assertTrue(p.prefCandidates("engage").contains("plainHit"), "全局并集里有 plainHit（每兵倍数照抽）");
        ResolvedProfile z = PatchedRegistry.load("layers/null.json", o -> at(o, "prefs").add("engage", JsonParser.parseString("{\"mul\":{\"critTiming\":0,\"plainHit\":0}}"))).unit("null", null);
        assertEquals(0.0, z.prefs("engage", Map.of()).get("critTiming"));
        assertEquals(0.0, z.prefs("engage", Map.of()).get("plainHit"));
        assertEquals(0.4, z.prefs("engage", Map.of()).get("sprintHit"));
        assertEquals(0.0, z.prefs("engage", Map.of("targetBlocking", true)).get("plainHit"));
        assertFalse(z.prefs("engage", Map.of("targetBlocking", true)).containsKey("critTiming"), "零倍数不变出候选");
        assertRejected("layers/null.json", o -> at(o, "prefs").add("engage", JsonParser.parseString("{\"mul\":{\"axeHit\":0}}")), "mul.axeHit: not a candidate");
    }

    /** sword_092 D6：手上是剑时 engage 份额 sprintHit 0.7 : critTiming 0.3，其余项不变；斧照 w；前面的 when 行（包围外等）照旧优先 */
    @Test
    void swordEngageSharesFollowTheRecordings() throws Exception {
        ResolvedProfile p = real().unit("null", null);
        Map<String, Double> sword = p.prefs("engage", Map.of("targetBlocking", false, "weapon", "sword", "offhandShield", false));
        assertEquals(Map.of("critTiming", 0.3, "sprintHit", 0.7, "plainHit", 0.05, "hitSelect", 0.1, "tradeHit", 2.0, "pCrit", 0.5, "kbDisplacement", 0.05, "hitBait", 0.03), sword);
        assertEquals(0.6, p.prefs("engage", Map.of("targetBlocking", false, "weapon", "axe", "offhandShield", false)).get("critTiming"), "斧不动");
        assertEquals(0.6, p.prefs("engage", Map.of("targetBlocking", false, "weapon", "sword", "offhandShield", true)).get("critTiming"), "带盾的剑不套用（依据只有不带盾的剑斗）");
        assertFalse(p.prefs("engage", Map.of("weapon", "sword", "offhandShield", false, "encircleOut", true)).containsKey("sprintHit"), "包围外那一行在前");
        assertEquals(BLOCKING_WEIGHTS, p.prefs("engage", Map.of("weapon", "sword", "offhandShield", false, "targetBlocking", true)), "举盾桶在前");
    }

    /** NULL 档案与各技能共用段（shared）解析出的常数 */
    @Test
    void sharedResolvesToConstants() throws Exception {
        ContentRegistry reg = real();
        NullTuning t = new NullTuning(reg);
        ResolvedProfile p = reg.unit("null", null);
        // BotUnit（C5 起触及内由技能直接读这些格子）
        assertEquals(0.9f, t.cooldownTarget);
        // critTiming : sprintHit = RNG.nextInt(10) < 6；1b 技巧只对档够的兵生效（档 0 门控为假）
        // I17：plainHit 0.05 并进来（0.8.3 第 6 步）；sword_092 D2 加挨打还手 tradeHit 2.0（机会候选），其余与 legacy 表相同
        assertEquals(Map.of("critTiming", 0.6, "sprintHit", 0.4, "plainHit", 0.05, "hitSelect", 0.1, "tradeHit", 2.0, "pCrit", 0.5, "kbDisplacement", 0.05, "hitBait", 0.03),
                p.prefs("engage", Map.of("targetBlocking", false)), "RNG.nextInt(10) < 6");
        assertEquals(7, sharedNum(reg, "critTiming", "riseTicks"));
        assertEquals(12, sharedNum(reg, "critTiming", "abortAfter"));
        assertEquals(3, sharedNum(reg, "sprintHit", "wtapTicks"));
        assertEquals(4.5, p.num("shield.preRaiseDistance", -1));
        assertEquals(0.5, p.num("shield.faceDot", -1));
        assertEquals(4.0, sharedNum(reg, "shieldUse", "axeThreat"), "guard() d < 4");
        assertEquals(8, p.num("strafe.reversalTicks.0", -1), "8 + RNG.nextInt(13)");
        assertEquals(20, p.num("strafe.reversalTicks.1", -1));
        assertEquals(2.4, p.num("strafe.keepDistance.0", -1));
        assertEquals(3.0, p.num("strafe.keepDistance.1", -1));
        assertEquals(1.5, t.aimLeadTicks);
        assertEquals(30, t.volleyCooldown);
        assertEquals(5.0, t.closeEnter);
        assertEquals(8.0, t.closeExit);
        assertEquals(16.0, t.rangedApproachBeyond);
        assertEquals(8.0, t.rangedBackOffWithin);
        assertEquals(24.0, t.rangedShootWithin);
    }

    private static double sharedNum(ContentRegistry reg, String skill, String key) {
        return reg.skill(skill).shared().num(key, Double.NaN);
    }

    @Test
    void legacyProfileMatchesCurrentBehaviour() throws Exception {
        ResolvedProfile p = real().unit("null", null);
        assertEquals(List.of("null", "defaults"), p.chain);
        assertEquals(8, p.num("retreatHp.enter", -1));
        assertEquals(14, p.num("retreatHp.exit", -1));
        assertEquals(0, p.num("heal.gapDistance", -1), "§6.3：legacy 不先拉开");
        assertNull(p.str("heal.moveWhileEating", null), "C6 起每兵抽（perUnit 类别型），档案里不是一个值");
        assertEquals(-1, p.num("healAt.enter", -1), "C6 起回血线每兵抽");
        assertEquals(16, p.num("eatInterrupt.k.food", -1));
        assertEquals(32, p.num("eatInterrupt.k.golden_apple", -1), "剩余 tick 口径：legacy 与 _base 同值");
        assertEquals(-1, p.num("jumpReset.use", -1), "C5 起每兵抽（perUnit），档案里不是一个数");
        assertEquals(0, p.num("select.cutFrac", -1));
        assertEquals(0, p.num("select.commitment", -1));
        assertEquals(BLOCKING_WEIGHTS, p.prefs("engage", Map.of("targetBlocking", true, "airborne", true)));
        assertEquals(Map.of(), p.prefs("escape", Map.of()), "legacy 没有逃逸候选");
    }

    /** 偏好逐层取第一张命中的表（本层命中即停，否则到上一层）；兵种层写了 byWeapon 的剑手不看阵营层的 when */
    @Test
    void whenReplacesWholeTableAndChainFallsThrough() throws Exception {
        ContentRegistry reg = PatchedRegistry.load("layers/null.json", o -> at(o, "ranks.soldier").add("prefs",
                JsonParser.parseString("{\"engage\":{\"byWeapon\":{\"sword\":{\"critTiming\":0.64,\"sprintHit\":0.36}}}}")));
        ResolvedProfile p = reg.unit("null", "soldier");
        assertEquals(Map.of("critTiming", 0.64, "sprintHit", 0.36), p.prefs("engage", Map.of("weapon", "sword", "targetBlocking", false)));
        assertEquals(Map.of("critTiming", 0.64, "sprintHit", 0.36), p.prefs("engage", Map.of("weapon", "sword", "targetBlocking", true)));
        // 斧手兵种层没写 → 阵营层：when 第一条全部成立的整张替换
        assertEquals(BLOCKING_WEIGHTS, p.prefs("engage", Map.of("weapon", "axe", "targetBlocking", true)));
        assertEquals(0.6, p.prefs("engage", Map.of("weapon", "axe")).get("critTiming"));
    }

    @Test
    void prefsKeyOutsideCandidatesRejected() {
        assertRejected("defaults.json", o -> at(o, "prefs.engage.w").addProperty("axeHit", 1.0), "axeHit: not a candidate");
        assertRejected("layers/null.json", o -> at(o, "habits.heal").addProperty("shieldInterleave", true), "shieldInterleave: not implemented");
        assertRejected("defaults.json", o -> at(o, "prefs").add("phase",
                JsonParser.parseString("{\"ascend\":{\"w\":{\"maceSmash\":1}}}")), "maceSmash: not a candidate");
        assertRejected("layers/null.json", o -> at(o, "ranks.commander").add("prefs",
                JsonParser.parseString("{\"engage\":{\"w\":{\"axeHit\":1}}}")), "ranks.commander.prefs.engage.w.axeHit");
        assertRejected("layers/null.json", o -> at(o, "prefs").add("engage", JsonParser.parseString("{\"w\":{\"axeHit\":1}}")), "axeHit: not a candidate");
        assertRejected("layers/null.json", o -> at(o, "ranks.commander").add("prefs",
                JsonParser.parseString("{\"maceOpener\":{\"mul\":{\"lunge\":2}}}")), "maceOpener.mul.lunge: not a candidate");
    }

    @Test
    void whenIfMustUseBucketVariables() {
        assertRejected("defaults.json", o -> at(o, "prefs.engage").getAsJsonArray("when").get(0).getAsJsonObject()
                .getAsJsonObject("if").addProperty("enemyName", "x"), "enemyName: not a bucket variable");
    }

    @Test
    void critRatioAndEngagePrefsBothSetRejected() {
        assertRejected("defaults.json", o -> at(o, "habits").addProperty("critRatio", 0.6), "critRatio and prefs.engage");
    }

    @Test
    void layeredFilesChecked() {
        // 时期的 roster 随兵种表删去（ontology §8 第 4 步）：编制里的 Bot 由 FactionTemplateLoader 校验
        assertRejected("layers/null.json", o -> at(o, "pyramid").addProperty("0", 0.1), "pyramid.0: tier must be ≥ 1");
        assertRejected("defaults.json", o -> o.addProperty("schema", 2), "defaults.json: schema must be 1");
        assertRejected("layers/null.json", o -> o.remove("ranks"), "missing ranks");
    }

    @Test
    void skillSchemaChecked() {
        assertRejected("skills/critTiming.json", o -> o.getAsJsonObject("tiers").remove("2"), "missing tier 2");
        assertRejected("skills/critTiming.json", o -> o.addProperty("tier0Fallback", "nope"), "tier0Fallback 'nope'");
        assertRejected("skills/eat.json", o -> o.getAsJsonArray("channels").add("MOUSE_M"), "unknown channel");
        assertRejected("skills/totemSwap.json", o -> at(o, "tiers.1").add("reactTicks", JsonParser.parseString("{\"dist\":\"cauchy\"}")), "unknown dist");
        assertRejected("skills/eat.json", o -> o.addProperty("id", "food"), "does not match file name");
        // AC-PARAM-1⑥（10-31 审计 #3）：执行器会读的档表键用了未实现 / 写错的分布写法 → 加载失败，不再按 DEFERRED 放行
        assertRejected("skills/critTiming.json", o -> at(o, "tiers.2").add("cooldownDelay", JsonParser.parseString("{\"dist\":\"weibull\",\"k\":2}")), "unknown dist 'weibull'");
        assertRejected("skills/critTiming.json", o -> at(o, "tiers.2.cooldownDelay").remove("hi"), "quantiles: needs lo (p0) and hi (p100)");
        assertRejected("skills/critTiming.json", o -> at(o, "tiers.1.cooldownDelay").addProperty("from", "3"), "empiricalScaled 'from' tier must have a quantiles");
        // 第 6 步审计 #6：共用段同样过分布校验；#7：keyAtoms 必须是 tierKeys 里的基本功
        assertRejected("skills/critTiming.json", o -> at(o, "shared").add("abortAfter", JsonParser.parseString("{\"dist\":\"weibull\",\"k\":2}")), "shared.abortAfter: unknown dist 'weibull'");
        assertRejected("skills/critTiming.json", o -> o.add("keyAtoms", JsonParser.parseString("[\"nope\"]")), "keyAtoms: 'nope' is not in defaults.json tierKeys");
        assertRejected("skills/critTiming.json", o -> o.add("keyAtoms", new JsonArray()), "keyAtoms must be a non-empty array");
        assertRejected("skills/critTiming.json", o -> o.add("keyAtoms", JsonParser.parseString("[{}]")), "keyAtoms");
    }

    /** 10-31 审计 #1 #2 #4：零质量按每个难度预设查、全 0 权重拒、未知习惯键 / 错的合并方式报文件与 JSON 路径（AC-PARAM-1①②⑤） */
    @Test
    void lowerLayerOpsAndKeysChecked() {
        assertRejected("layers/null.json", o -> o.add("tier", JsonParser.parseString("{\"keepRange\":{\"add\":-3}}")), "under difficulty recruit");
        assertRejected("layers/null.json", o -> o.add("pyramid", JsonParser.parseString("{\"1\":0,\"2\":0,\"3\":0}")), "pyramid: weights sum to 0");
        assertRejected("defaults.json", o -> o.add("jitter", JsonParser.parseString("{\"-1\":0,\"0\":0,\"1\":0}")), "jitter: weights sum to 0");
        assertRejected("layers/null.json", o -> at(o, "habits").add("gapGate", JsonParser.parseString("{\"typo\":123}")), "habits.gapGate.typo: not defined in defaults.json");
        assertRejected("layers/null.json", o -> at(o, "ranks.soldier").add("tier", JsonParser.parseString("{\"keepRange\":{\"set\":3}}")), "ranks.soldier.tier.keepRange: proficiency only takes");
        assertRejected("layers/null.json", o -> at(o, "ranks.soldier").add("tier", JsonParser.parseString("{\"nope\":{\"add\":1}}")), "ranks.soldier.tier.nope: not a tier key");
        assertRejected("layers/null.json", o -> at(o, "prefs").add("engage", JsonParser.parseString("{\"add\":{\"critTiming\":1}}")), "prefs.engage.add: preferences only take mul");
    }

    /** 10-31 审计 #3：兵种层写一条 perUnit 分布 = 整条替换上层分布，不逐键合并 */
    @Test
    void perUnitDistributionReplacedWhole() throws Exception {
        ContentRegistry reg = PatchedRegistry.load("layers/null.json", o -> at(o, "ranks.soldier").add("habits",
                JsonParser.parseString("{\"offhand\":{\"default\":{\"perUnit\":{\"dist\":\"categorical\",\"p\":{\"shield\":1}}}}}")));
        var t = reg.unit("null", "soldier").habitTree().getAsJsonObject("offhand").getAsJsonObject("default").getAsJsonObject("perUnit").getAsJsonObject("p");
        assertEquals(java.util.Set.of("shield"), t.keySet());
    }

    @Test
    void referencesChecked() {
        assertRejected("situations.json", o -> at(o, "situations.HEAL").getAsJsonArray("candidates").add("eat:snack"), "unknown purpose 'snack'");
        assertRejected("situations.json", o -> {
            JsonArray fb = new JsonArray();
            fb.add("PANIC");
            at(o, "situations.CHASE").add("fallback", fb);
        }, "neither a situation nor a candidate");
    }

    @Test
    void reloadKeepsOldRegistryOnError() throws Exception {
        ContentRegistry before = ContentRegistry.get();
        List<String> errors = ContentRegistry.reload(new ContentRegistry.Source() {
            @Override
            public Reader open(String path) {
                return new StringReader("{\"schema\": 2}");
            }

            @Override
            public List<String> list(String dir) {
                return List.of();
            }
        });
        assertFalse(errors.isEmpty());
        assertSame(before, ContentRegistry.get());
    }

    @Test
    void numericOverrideGapsUseBuiltInValuesOncePerKey(@TempDir Path dir) throws Exception {
        var base = ContentRegistry.classpath();
        var defaults = JsonParser.parseString(read(base, "defaults.json")).getAsJsonObject();
        JsonObject memory = at(defaults, "habits.memory");
        var extrap = memory.remove("extrapTicks");
        memory.addProperty("searchHazard", 7);
        Files.writeString(dir.resolve("defaults.json"), defaults.toString());

        var gait = JsonParser.parseString(read(base, "skills/gait.json")).getAsJsonObject();
        var faceoff = at(gait, "scenario").remove("faceoff");
        Files.createDirectories(dir.resolve("skills"));
        Files.writeString(dir.resolve("skills/gait.json"), gait.toString());

        var crossbow = JsonParser.parseString(read(base, "skills/crossbowVolley.json")).getAsJsonObject();
        var tierOneAim = at(crossbow, "tiers.1").remove("aimDot");
        at(crossbow, "tiers.2").add("aimDot", com.google.gson.JsonNull.INSTANCE);
        Files.writeString(dir.resolve("skills/crossbowVolley.json"), crossbow.toString());

        var loaded = ContentRegistry.load(ContentRegistry.overlay(dir, base));
        var loadedMemory = loaded.defaultsBlock("habits").getAsJsonObject("memory");
        assertEquals(extrap, loadedMemory.get("extrapTicks"));
        assertEquals(7, loadedMemory.get("searchHazard").getAsInt());
        assertEquals(faceoff, at(loaded.skill("gait").json, "scenario").get("faceoff"));
        var volley = loaded.skill("crossbowVolley");
        assertEquals(tierOneAim.getAsDouble(), volley.tier("1").need("aimDot"));
        double formerFallback = JsonReq.num(crossbow, "tiers.3.aimDot");
        assertEquals(formerFallback, volley.tier("2").need("aimDot", () -> formerFallback));
        assertEquals(1, loaded.warnings.stream().filter(w -> w.startsWith("skills/crossbowVolley.json:") && w.contains("'aimDot'")).count());
        for (String key : List.of("habits.memory.extrapTicks", "scenario.faceoff")) {
            assertEquals(1, loaded.warnings.stream().filter(w -> w.contains("'" + key + "'")).count());
        }
    }

    @Test
    void skillOverrideFillsGapsFromTheSameBuiltInTier(@TempDir Path dir) throws Exception {
        var base = ContentRegistry.classpath();
        var bow = JsonParser.parseString(read(base, "skills/bowShot.json")).getAsJsonObject();
        at(bow, "tiers.1").remove("yawTol");
        at(bow, "tiers.2").remove("yawTol");
        at(bow, "tiers.3").addProperty("yawTol", 1.25);
        at(bow, "shared").remove("maxRange");
        Files.createDirectories(dir.resolve("skills"));
        Files.writeString(dir.resolve("skills/bowShot.json"), bow.toString());

        var loaded = ContentRegistry.load(ContentRegistry.overlay(dir, base));
        var builtIn = real().skill("bowShot");
        var skill = loaded.skill("bowShot");
        assertNotEquals(builtIn.tier("1").need("yawTol"), builtIn.tier("2").need("yawTol"));
        for (String tier : List.of("1", "2")) assertEquals(builtIn.tier(tier).need("yawTol"), skill.tier(tier).need("yawTol"));
        for (String tier : List.of("1", "2", "3")) assertEquals(builtIn.tier(tier).need("maxRange"), skill.tier(tier).need("maxRange"));
        assertEquals(1.25, skill.tier("3").need("yawTol"));
        assertEquals(1.25, loaded.skill("crossbowVolley").tier("3").need("yawTol"));
        assertNull(skill.tier("0"));
        assertEquals(List.of(
                "skills/bowShot.json: missing tier parameter 'maxRange'; using built-in tier value",
                "skills/bowShot.json: missing tier parameter 'yawTol'; using built-in tier value"),
                loaded.warnings.stream().filter(w -> w.startsWith("skills/bowShot.json:")).toList());
    }

    @Test
    void skillPartOverrideFillsGapsFromTheBuiltInPart(@TempDir Path dir) throws Exception {
        var base = ContentRegistry.classpath();
        String path = "skills/mace/quickSwap.json";
        var part = JsonParser.parseString(read(base, path)).getAsJsonObject();
        at(part, "tiers.3").remove("maceSameTick");
        Files.createDirectories(dir.resolve(path).getParent());
        Files.writeString(dir.resolve(path), part.toString());

        var loaded = ContentRegistry.load(ContentRegistry.overlay(dir, base));
        String key = "quickSwap.maceSameTick";
        assertEquals(real().skill("mace").tier("3").need(key), loaded.skill("mace").tier("3").need(key));
        assertTrue(loaded.warnings.contains("skills/mace.json: missing tier parameter 'quickSwap.maceSameTick'; using built-in tier value"));
    }

    /** AC-NAME-7：覆盖目录里有的文件读覆盖版本，缺的回落到基础来源；坏文件时 reload 报错并保留旧注册表 */
    @Test
    void acName7OverlayFallsBack(@TempDir Path dir) throws Exception {
        ContentRegistry.Source base = ContentRegistry.classpath();
        try {
            JsonObject eat = JsonParser.parseString(read(base, "skills/eat.json")).getAsJsonObject();
            assertEquals(1, eat.get("assignMin").getAsInt());
            eat.addProperty("assignMin", 2);
            java.nio.file.Files.createDirectories(dir.resolve("skills"));
            java.nio.file.Files.writeString(dir.resolve("skills/eat.json"), eat.toString());
            ContentRegistry.Source overlay = ContentRegistry.overlay(dir, base);
            assertEquals(base.list("skills"), overlay.list("skills"));
            assertTrue(ContentRegistry.reload(overlay).isEmpty());
            ContentRegistry r = ContentRegistry.get(), plain = real();
            assertEquals(2, r.skill("eat").json.get("assignMin").getAsInt());
            for (String id : plain.skills.keySet()) if (!id.equals("eat")) assertEquals(plain.skill(id).json, r.skill(id).json, id);
            java.nio.file.Files.writeString(dir.resolve("skills/eat.json"), "{ broken");
            ContentRegistry before = ContentRegistry.get();
            assertFalse(ContentRegistry.reload(ContentRegistry.overlay(dir, base)).isEmpty());
            assertSame(before, ContentRegistry.get());
        } finally {
            assertTrue(ContentRegistry.reload(base).isEmpty());
        }
    }
}
