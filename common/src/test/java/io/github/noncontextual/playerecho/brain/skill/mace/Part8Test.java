package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.assign.ChoiceDraw;
import io.github.noncontextual.playerecho.brain.assign.DefenceDraw;
import io.github.noncontextual.playerecho.brain.assign.DescendDraw;
import io.github.noncontextual.playerecho.brain.assign.GaitDraw;
import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import io.github.noncontextual.playerecho.brain.assign.MaceDraw;
import io.github.noncontextual.playerecho.brain.assign.TierChain;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 0.8.0 part 8：AC-FW-1（kit 烟花时长 3）、AC-ELY-6（两段式按状态切换）、AC-MDEF-12（锤兵防锤习惯） */
class Part8Test {
    private static JsonObject kits() throws Exception {
        JsonObject k;
        try (var in = Part8Test.class.getResourceAsStream("/fakesoldiers/kit_null.json")) {
            k = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject().getAsJsonObject("kits");
        }
        // 首领 kit 的内容只在 boss_kits.json（作者 11-25 定格，AG1128 R6.4）
        try (var in = Part8Test.class.getResourceAsStream("/fakesoldiers/boss_kits.json")) {
            k.add("null:SpokeIsHere", JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject()
                    .getAsJsonObject("null:SpokeIsHere").getAsJsonArray("items"));
        }
        return k;
    }

    /** AC-FW-1：指挥官 / 独立重锤手的每组烟花 flight_duration = 3、不带烟火之星；首领 / 将军的烟花不动 */
    @Test void acFw1KitRocketsFlight3() throws Exception {
        JsonObject k = kits();
        for (String id : new String[]{"null:commander", "person:_slicee"}) {
            int n = 0;
            for (JsonElement e : k.getAsJsonArray(id)) {
                if (!e.isJsonObject() || !"minecraft:firework_rocket".equals(e.getAsJsonObject().get("id").getAsString())) continue;
                n++;
                JsonObject fw = e.getAsJsonObject().getAsJsonObject("components").getAsJsonObject("minecraft:fireworks");
                assertEquals(3, fw.get("flight_duration").getAsInt(), id);
                assertTrue(!fw.has("explosions") || fw.getAsJsonArray("explosions").isEmpty(), id + " explosions");
            }
            assertEquals(4, n, id + " rocket stacks");
        }
        // 将军两组时长 1（弩用）：照旧；首领的格位按 boss_kits.json 定格（OR1126 H4），不再按旧快照查
        JsonArray general = k.getAsJsonArray("null:general");
        assertEquals(1, general.get(7).getAsJsonObject().getAsJsonObject("components").getAsJsonObject("minecraft:fireworks").get("flight_duration").getAsInt());
    }

    /**
     * 将军弩弹（作者 11-06 + 11-06 晚「jamato 时期也用」）：快照里每组时长 1 的烟花 = 7 × 大型球状、黑色 1973019、无淡化 / 拖尾 / 闪烁；
     * jamato:general 的弩弹与 null:general 逐组相同；内容改过的三套内置 kit 版本记到 4（没改过的旧存档覆盖自动换新）
     */
    @Test void combatRocketsMatchAcrossEras() throws Exception {
        JsonObject k = kits();
        Map<String, Integer> stacks = Map.of("null:SpokeIsHere", 1, "null:general", 2, "null:general.jamato", 2);
        Map<String, java.util.List<JsonElement>> rockets = new java.util.HashMap<>();
        for (String id : k.keySet()) {
            java.util.List<JsonElement> found = new java.util.ArrayList<>();
            for (JsonElement e : k.getAsJsonArray(id)) {
                if (!e.isJsonObject() || !"minecraft:firework_rocket".equals(e.getAsJsonObject().get("id").getAsString())) continue;
                JsonObject c = e.getAsJsonObject().getAsJsonObject("components");
                JsonObject fw = c == null ? null : c.getAsJsonObject("minecraft:fireworks");
                if (fw == null || fw.get("flight_duration").getAsInt() != 1) continue;
                JsonArray ex = fw.getAsJsonArray("explosions");
                assertEquals(7, ex.size(), id + " stars");
                for (JsonElement star : ex) {
                    JsonObject o = star.getAsJsonObject();
                    assertEquals("large_ball", o.get("shape").getAsString(), id);
                    assertEquals("[1973019]", o.getAsJsonArray("colors").toString(), id);
                    assertTrue(!o.has("fade_colors") || o.getAsJsonArray("fade_colors").isEmpty(), id + " fade");
                    assertFalse(o.has("has_trail") && o.get("has_trail").getAsBoolean(), id + " trail");
                    assertFalse(o.has("has_twinkle") && o.get("has_twinkle").getAsBoolean(), id + " twinkle");
                }
                found.add(e);
            }
            assertEquals(stacks.getOrDefault(id, 0), found.size(), id + " combat rocket stacks");
            rockets.put(id, found);
        }
        assertEquals(rockets.get("null:general"), rockets.get("null:general.jamato"), "jamato era rockets = spoke era rockets");
        try (var in = Part8Test.class.getResourceAsStream("/fakesoldiers/faction_kits.json")) {
            JsonObject ids = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject()
                    .getAsJsonObject("builtinVersions").getAsJsonObject("ids");
            // 将军弩弹改动（v4）之后版本只增不减（11-07 KitFill 再加到 5）
            for (String id : stacks.keySet()) assertTrue(ids.get(id).getAsInt() >= 4, id + " builtin version");
        }
    }

    /** P-83（design/block_preference.md §4）：null:general 的搭路方块整组是黑曜石、没有末地石；作者 11-14：JamatoP 将军也带黑曜石；旧 Spoke 版本至少 5 */
    @Test void generalBuildsWithObsidian() throws Exception {
        JsonObject k = kits();
        Map<String, Integer> general = blocks(k.getAsJsonArray("null:general")), jamato = blocks(k.getAsJsonArray("null:general.jamato")),
                soldier = blocks(k.getAsJsonArray("null:soldier"));
        assertEquals(Map.of("minecraft:obsidian", 12 * 64), general, "null:general blocks");
        assertEquals(Map.of("minecraft:obsidian", 2 * 64), jamato, "owner 11-14: JamatoP general carries obsidian within the current block cap");
        assertEquals(Map.of("minecraft:end_stone", 16 * 64), soldier, "other ranks unchanged");
        assertEquals("minecraft:obsidian", k.getAsJsonArray("null:general").get(4).getAsJsonObject().get("id").getAsString(), "hotbar block slot");
        try (var in = Part8Test.class.getResourceAsStream("/fakesoldiers/faction_kits.json")) {
            JsonObject ids = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject()
                    .getAsJsonObject("builtinVersions").getAsJsonObject("ids");
            assertTrue(ids.get("null:general").getAsInt() >= 5, "old untouched saved general kits upgrade (5 = obsidian, 6 = + kit fill, 11-07)");
        }
    }

    private static Map<String, Integer> blocks(JsonArray kit) {
        Map<String, Integer> out = new java.util.TreeMap<>();
        for (int i = 0; i < Math.min(36, kit.size()); i++) {
            JsonElement e = kit.get(i);
            if (!e.isJsonObject()) continue;
            String id = e.getAsJsonObject().get("id").getAsString();
            if (id.equals("minecraft:end_stone") || id.equals("minecraft:netherrack") || id.equals("minecraft:obsidian") || id.equals("minecraft:cobblestone"))
                out.merge(id, e.getAsJsonObject().has("count") ? e.getAsJsonObject().get("count").getAsInt() : 1, Integer::sum);
        }
        return out;
    }

    /** AC-ELY-6 ①：爬升 → 停滑的状态门 */
    @Test void acEly6StallGate() {
        assertFalse(ElytraTiming.stallDue(0.5, 0.2, true, true, 20, 13), "still below 0.6");
        assertTrue(ElytraTiming.stallDue(1.2, 0.9, true, true, 13.5, 13), "apex high enough");
        assertFalse(ElytraTiming.stallDue(1.2, 0.9, true, true, 12, 13), "climbing, apex short, boost still adding");
        assertTrue(ElytraTiming.stallDue(1.45, 1.42, true, true, 12, 13), "boost plateau");
        assertTrue(ElytraTiming.stallDue(1.0, 1.1, true, false, 8, 13), "boost gone");
        assertFalse(ElytraTiming.stallDue(1.0, 1.0, false, false, 8, 13), "boost not seen yet: no plateau call");
        assertFalse(ElytraTiming.stallDue(1.0, 0.9, true, true, 8, Double.NaN), "need not drawn: only the plateau gate");
    }

    record Run(int stallAt, double stallVy, int redeployAt, double redeployAbove, int leftAtOpen, boolean landed) {}

    /**
     * 原版滑翔（Ballistics.glideStep）+ 烟花推进（fireworkStep）逐 tick：地面起飞展开后（高出目标脚下 1.2、vy +0.35）视线 −85° 放烟花，
     * 推进 life tick；停滑判定后还滑翔 + 推进一 tick（ac_ely_6 实测切回高度对得上这样算），再下一 tick 起不滑翔；之后自由下落，按 redeployDue 切回。剩余推进按时长的平均寿命估
     */
    static Run simulate(int glideTier, int flight, int life, double needApex, double redeployVy) {
        double[] v = {0, 0.35, 0.15};
        double y = 1.2, lastVy = v[1];
        boolean sawBoost = false, gliding = true;
        int stopAt = Integer.MAX_VALUE;
        int stallAt = -1;
        double stallVy = 0, mean = Ballistics.fireworkLifeMean(flight);
        for (int t = 1; t <= 120; t++) {
            if (t > stopAt) gliding = false;
            boolean boosting = gliding && t <= life;
            if (gliding) {
                if (boosting) Ballistics.fireworkStep(v, Ballistics.direction(0, -85));
                Ballistics.glideStep(v, 0, -85);
            } else v[1] = Ballistics.nextFallVy(v[1]);
            y += v[1];
            if (y <= 0) return new Run(stallAt, stallVy, -1, 0, 0, true);
            if (stallAt < 0) {
                if (boosting && v[1] - lastVy >= ElytraTiming.PLATEAU_DVY) sawBoost = true;
                if (ElytraTiming.stallDue(v[1], lastVy, sawBoost, t <= life, ElytraTiming.apexNearest(y, v[1], lastVy, t <= life, -85), needApex)) {
                    stallAt = t;
                    stallVy = v[1];
                    stopAt = t + 1;
                }
                lastVy = v[1];
                continue;
            }
            int left = (int) Math.max(0, mean - t - ElytraTiming.OPEN_TICKS);
            if (t > life) left = 0;
            if (ElytraTiming.redeployDue(glideTier, v[1], left, redeployVy)) return new Run(stallAt, stallVy, t, y, left, false);
        }
        return new Run(stallAt, stallVy, -1, y, 0, false);
    }

    /** AC-ELY-6：时长 1 / 2 / 3 × 最短 / 平均 / 最长寿命，档 3 与档 2 都完成停滑与切回；时长 3 平均寿命切回 ≥ 11.8 格 */
    @Test void acEly6DurationsComplete() {
        double need2 = 13.2, re2 = ElytraTiming.OWNER_STALL_VY;
        for (int n = 9; n > 0; n--) re2 = Ballistics.nextFallVy(re2);
        for (int tier = 2; tier <= 3; tier++) {
            for (int d = 1; d <= 3; d++) {
                int[] lives = {Ballistics.fireworkLifeMin(d), (int) Math.round(Ballistics.fireworkLifeMean(d)), Ballistics.fireworkLifeMax(d)};
                for (int life : lives) {
                    Run r = simulate(tier, d, life, tier >= 3 ? 13.2 : need2, re2);
                    System.out.printf("AC-ELY-6 tier=%d flight=%d life=%d stall@%d vy=%.2f redeploy@%d above=%.2f leftAtOpen=%d%n",
                            tier, d, life, r.stallAt, r.stallVy, r.redeployAt, r.redeployAbove, r.leftAtOpen);
                    assertTrue(r.stallAt > 0 && r.stallVy >= 0.6, "stalled while rising: " + r);
                    assertTrue(r.redeployAt > r.stallAt && !r.landed, "re-deployed before landing: " + r);
                    if (d == 3 && life == lives[1]) assertTrue(r.redeployAbove >= 11.8, "duration 3 re-deploy height " + r);
                }
            }
        }
    }

    /** AC-ELY-6 ②：档 2 切回 vy 门 = 作者停滑 vy 中位按停留换算，只取五个值、中位 +0.21 */
    @Test void acEly6Tier2RedeployVy() {
        Rng rng = Rng.seeded(8);
        int n = 10_000;
        double[] v = new double[n];
        for (int i = 0; i < n; i++) v[i] = ElytraTiming.redeployVyOwner(rng);
        Arrays.sort(v);
        double[] allowed = new double[5];
        double x = ElytraTiming.OWNER_STALL_VY;
        for (int k = 1; k <= 12; k++) {
            x = Ballistics.nextFallVy(x);
            if (k >= 8) allowed[k - 8] = x;
        }
        for (double a : v) assertTrue(Arrays.stream(allowed).anyMatch(b -> Math.abs(a - b) < 1e-12), "value " + a);
        assertEquals(allowed[1], v[n / 2], 1e-12);
        assertEquals(0.21, v[n / 2], 0.01);
    }

    /**
     * AC-MDEF-12（AI 助手 10-31 改判据，不是放宽；原判据"加 DefenceDraw 前后其余抽值逐项相同、tier.maceDefence 写成 3"）：
     * tier.maceDefence 由继承链得出，指挥官、重锤手 add +2（param_layers §5.1、I14）：档 3 份额与设计值 1 − P(底子 1) × P(偏科 −1) 差 ≤ z 个二项标准误；有 maceDef 节点
     */
    @Test void acMdef12MaceHabits() {
        ContentRegistry reg = ContentRegistry.get();
        for (String rank : new String[]{"wraith", "slicee"}) {
            int n = 2000, three = 0;
            for (long seed = 0; seed < n; seed++) {
                var p = io.github.noncontextual.playerecho.brain.assign.UnitDraw.unit(reg, rank, Rng.seeded(seed), seed).profile();
                assertTrue(p.habitTree().has("maceDef"), rank + " seed " + seed + " maceDef node");
                double t = p.num("tier.maceDefence", -1);
                assertTrue(t >= 2, rank + " seed " + seed + " tier.maceDefence " + t);
                if (t >= 3) three++;
            }
            double p0 = 1 - 0.55 * 0.15, se = Math.sqrt(p0 * (1 - p0) / n), z = (three / (double) n - p0) / se;
            System.out.printf("AC-MDEF-12 %s: P(maceDefence = 3) = %d / %d = %.4f, design %.4f, z = %.2f%n", rank, three, n, three / (double) n, p0, z);
            assertTrue(Math.abs(z) <= 4.89, rank + " z = " + z);
        }
    }
}
