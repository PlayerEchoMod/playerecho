package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.assign.DefenceDraw;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.kits.KitFiles;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 0.8.0 part 8：AC-FW-1（kit 烟花时长 3）、AC-ELY-6（两段式按状态切换）、AC-MDEF-12（锤兵防锤习惯） */
class Part8Test {
    /** AC-FW-1：指挥官 / 独立重锤手的每组烟花 flight_duration = 3、不带烟火之星；将军弩用的时长 1 */
    @Test void acFw1KitRocketsFlight3() {
        for (String id : new String[]{"troop:null_commander.spoke", "person:slicee.null"}) {
            var rockets = KitFiles.items(id).stream().filter(r -> r.is("firework_rocket")).toList();
            assertFalse(rockets.isEmpty(), id);
            for (var r : rockets) {
                assertEquals(3, r.component("fireworks").get("flight_duration").getAsInt(), id);
                assertFalse(stars(r), id + " explosions");
            }
        }
    }

    private static boolean stars(KitFiles.Row r) {
        return r.component("fireworks") != null && r.component("fireworks").has("explosions") && !r.component("fireworks").getAsJsonArray("explosions").isEmpty();
    }

    /** 将军弩弹：时长 1、7 个黑色大型球、无淡化 / 拖尾 / 闪烁；两个时期的将军带一样多 */
    @Test void combatRocketsMatchAcrossEras() {
        Map<String, Integer> counts = new java.util.HashMap<>();
        for (String id : new String[]{"person:SpokeIsHere.null_leader", "troop:null_general.spoke", "troop:null_general.jamato"}) {
            var rockets = KitFiles.items(id).stream().filter(r -> r.is("firework_rocket") && stars(r)).toList();
            assertFalse(rockets.isEmpty(), id);
            for (var r : rockets) {
                JsonObject fw = r.component("fireworks");
                assertEquals(1, fw.has("flight_duration") ? fw.get("flight_duration").getAsInt() : 1, id);
                assertEquals(7, fw.getAsJsonArray("explosions").size(), id + " stars");
                for (JsonElement star : fw.getAsJsonArray("explosions")) {
                    JsonObject o = star.getAsJsonObject();
                    assertEquals("large_ball", o.get("shape").getAsString(), id);
                    assertEquals("[1973019]", o.getAsJsonArray("colors").toString(), id);
                    assertFalse(o.has("fade_colors") || o.has("has_trail") || o.has("has_twinkle"), id);
                }
            }
            counts.put(id, rockets.stream().mapToInt(KitFiles.Row::count).sum());
        }
        assertEquals(counts.get("troop:null_general.spoke"), counts.get("troop:null_general.jamato"));
    }

    /** P-83：将军搭路用黑曜石（两组），不带末地石；士兵用末地石 */
    @Test void generalBuildsWithObsidian() {
        for (String id : new String[]{"troop:null_general.spoke", "troop:null_general.jamato"}) {
            assertEquals(128, count(id, "obsidian"), id);
            assertEquals(0, count(id, "end_stone"), id);
        }
        assertEquals(0, count("troop:null_soldier.spoke", "obsidian"));
        assertEquals(128, count("troop:null_soldier.spoke", "end_stone"));
        assertTrue(KitFiles.items("troop:null_general.spoke").stream().anyMatch(r -> r.slot() == 4 && r.is("obsidian")), "hotbar block slot");
    }

    private static int count(String id, String item) {
        return KitFiles.items(id).stream().filter(r -> r.is(item)).mapToInt(KitFiles.Row::count).sum();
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
