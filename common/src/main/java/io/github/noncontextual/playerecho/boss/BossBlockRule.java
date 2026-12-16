package io.github.noncontextual.playerecho.boss;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

public enum BossBlockRule {
    PLACE("bossPlaceBlocks", "放置"), DIG("bossDigBlocks", "挖掘");

    private final String key;
    public final String label;
    public boolean enabled = true;

    BossBlockRule(String key, String label) {
        this.key = key;
        this.label = label;
    }

    public static boolean editAllowed(LeaderArmy army, boolean dig) {
        return (dig ? DIG : PLACE).enabled || !BossSummons.leads(army);
    }

    public static void load(JsonObject dev) {
        for (var rule : values()) {
            var value = dev == null ? null : dev.get(rule.key);
            rule.enabled = !(value instanceof JsonPrimitive p && p.isBoolean()) || p.getAsBoolean();
        }
    }

    public static void store(JsonObject dev) {
        for (var rule : values()) dev.addProperty(rule.key, rule.enabled);
    }

    public String toggle(Runnable refreshAfterFailure) {
        enabled = !enabled;
        if (!WorldState.save()) {
            enabled = !enabled;
            refreshAfterFailure.run();
            return "保存失败，" + label + "未切换";
        }
        return "Boss 战 Bot " + label + "：" + (enabled ? "开" : "关");
    }
}
