package io.github.noncontextual.playerecho.brain.data;

import io.github.noncontextual.playerecho.army.PresetCatalog;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** REACH1218：完全体读不到偏好，别的等级照旧；调试覆盖写了的照覆盖值 */
class PerfectPreferenceTest {
    @Test
    void perfectReadsNoPreferences() {
        var base = PresetCatalog.profile("preset:person:SpokeIsHere");
        var tree = base.habitTree();
        tree.add("tier", new com.google.gson.JsonObject());
        var p = base.withHabits(tree);
        p.set("firework.mace", 0);
        p.set("tier.perfect", 1);
        for (var e : Perfect.NEUTRAL.entrySet())
            if (e.getValue() instanceof Number n) assertEquals(n.doubleValue(), p.required(e.getKey()), e.getKey());
            else assertEquals(e.getValue(), p.str(e.getKey(), ""), e.getKey());
        p.override("firework.mace", 0);
        assertEquals(0, p.required("firework.mace"));
        p.set("tier.perfect", 0);
        assertEquals(0, p.required("firework.mace"));
    }

    /** LAW 鞘翅锤手爱用烟花，完全体也照兵种的来 */
    @Test
    void perfectKeepsTheRocketPreference() {
        var base = PresetCatalog.profile("preset:troop:law_elytramacer");
        var tree = base.habitTree();
        tree.add("tier", new com.google.gson.JsonObject());
        var p = base.withHabits(tree);
        p.set("tier.perfect", 1);
        assertEquals(1.6, p.required("mace.rocketBias"));
    }

    /** 激流偏好是角色的特点，完全体也照角色的来 */
    @Test
    void perfectKeepsTheRiptidePreference() {
        var base = PresetCatalog.profile("preset:person:SpokeIsHere");
        var tree = base.habitTree();
        tree.add("tier", new com.google.gson.JsonObject());
        var p = base.withHabits(tree);
        p.set("mace.riptideBias", 1.6);
        p.set("tier.perfect", 1);
        assertEquals(1.6, p.required("mace.riptideBias"));
    }
}
