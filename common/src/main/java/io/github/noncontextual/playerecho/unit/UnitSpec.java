package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.DistJson;
import java.util.UUID;
import java.util.Map;

public record UnitSpec(String profile, String kit, String name, Placement placement, Map<String, ?> habits,
                       Map<String, Double> prefs, String proficiency, java.util.List<String> actions,
                       String skin, Modifiers modifiers) {
    public record Profile(String faction, String era, String rank) {
        public static Profile parse(String key) {
            String[] parts = key.split("/", -1);
            return parts.length == 3 ? new Profile(parts[0], optional(parts[1]), optional(parts[2]))
                    : new Profile(ContentRegistry.NULL, null, key);
        }

        private static String optional(String key) { return key.isEmpty() ? null : key; }

        public ResolvedProfile resolve() { return ContentRegistry.get().unit(faction, rank, era); }

        public String address() {
            return faction + "/" + (era == null ? "" : era) + "/" + (rank == null ? "" : rank);
        }
    }

    public static HabitDraw.Result resolveHabits(UnitSpec spec, UUID id, long epoch, com.google.gson.JsonObject saved) {
        var address = Profile.parse(spec.profile());
        if (saved != null) {
            var base = address.resolve().withHabits(saved.deepCopy());
            return UnitSpec.withPrefs(spec, new HabitDraw.Result(base, java.util.Map.of(), java.util.Map.of()));
        }
        long seed = seed(id, epoch);
        var habits = UnitSpec.withPrefs(spec, io.github.noncontextual.playerecho.brain.assign.UnitDraw.draw(ContentRegistry.get(),
                address.faction(), address.rank(), address.era(), io.github.noncontextual.playerecho.brain.core.DecisionRng.seeded(seed), seed, spec.habits()));
        spec.applyHabits(habits.profile());
        double view = habits.profile().dist("view.fov").sample(Rng.seeded(seed ^ 0xF0F0L));
        habits.profile().set("view.fov", view);
        return habits;
    }

    static long seed(UUID id, long epoch) {
        return (id.getMostSignificantBits() * 31 + id.getLeastSignificantBits()) ^ epoch * 0x9E3779B97F4A7C15L;
    }

    public record Modifiers(int all, Map<String, Integer> skills) {
        public Modifiers { skills = Map.copyOf(skills); }
    }

    public String bot() { return placement.bot(); }
    public com.google.gson.JsonObject addItems() {
        var items = placement.treatment() == null ? null : placement.treatment().addItems();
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

    public static final String SLICEE_ID = "slicee", UNDERSCORE_ID = "underscore";
    public static final String AUXILIARY_PREFIX = "aux:";

    /** 穿 NULL 皮的个体卡（皮肤表，G1.1） */
    public boolean nullSkin() { return "null".equals(skin); }
}
