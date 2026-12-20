package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import io.github.noncontextual.playerecho.brain.data.DistJson;
import java.util.UUID;
import java.util.Map;

public record UnitSpec(String profile, String kit, String name, Placement placement, Map<String, ?> habits,
                       Map<String, Double> prefs, String proficiency, java.util.List<String> actions,
                       String skin, Modifiers modifiers) {
    /** profile = 根打法 ref（Styles.Resolved.root）：档案只取这名内置打法自带的层，出兵抽签见 Players.resolveHabits */
    public static long seed(UUID id, long epoch) {
        return (id.getMostSignificantBits() * 31 + id.getLeastSignificantBits()) ^ epoch * 0x9E3779B97F4A7C15L;
    }

    public record Modifiers(int all, Map<String, Integer> skills) {
        public Modifiers { skills = Map.copyOf(skills); }
    }

    public String bot() { return placement.bot(); }
    public com.google.gson.JsonObject addItems() {
        var items = placement.seat().addItems();
        return items == null ? null : items.deepCopy();
    }

    public UnitSpec at(Placement seat) {
        return new UnitSpec(profile, kit, name, seat, habits, prefs, proficiency, actions, skin, modifiers);
    }

    public UnitSpec {
        habits = java.util.Map.copyOf(habits);
        actions = java.util.List.copyOf(actions);
        java.util.Objects.requireNonNull(placement);
        prefs = prefs == null ? java.util.Map.of() : java.util.Map.copyOf(prefs);
    }

    /** 抽好的习惯叠上规格的 prefs 倍率（ResolvedProfile.withMul）；出兵抽签之后、applyHabits 之前，一名兵一次。spec = null 原样 */
    public static io.github.noncontextual.playerecho.brain.assign.HabitDraw.Result withPrefs(UnitSpec spec, io.github.noncontextual.playerecho.brain.assign.HabitDraw.Result drawn) {
        return spec == null || spec.prefs.isEmpty() ? drawn
                : new io.github.noncontextual.playerecho.brain.assign.HabitDraw.Result(drawn.profile().withMul(spec.prefs), drawn.drawn(), drawn.labels());
    }

    public void applyHabits(ResolvedProfile profile) {
        // MaceDraw 在 withPrefs 之前已抽完开场。EngageSlot 直接读这些权重，选招时才按可用项归一。
        prefs.forEach((key, multiplier) -> {
            if (!key.startsWith("maceOpener.")) return;
            String path = "mace.opener." + key.substring("maceOpener.".length());
            if (profile.habit(path) != null) profile.override(path, profile.need(path) * multiplier);
        });
        habits.forEach((key, value) -> override(profile, key, value));
    }

    private static void override(ResolvedProfile profile, String key, Object value) {
        if (value instanceof String text) profile.override(key, text);
        else {
            var leaf = profile.habit(key);
            double number = ((Number) value).doubleValue();
            if (leaf == null || DistJson.isDist(leaf)) profile.set(key, number);
            else profile.override(key, number);
        }
    }

    public static final String AUXILIARY_PREFIX = "aux:";

    /** 穿 NULL 皮的个体卡（皮肤表，G1.1） */
    public boolean nullSkin() { return "null".equals(skin); }
}
