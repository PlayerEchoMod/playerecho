package io.github.noncontextual.playerecho.army;

import com.google.gson.JsonElement;
import io.github.noncontextual.playerecho.brain.assign.TierPins;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.Difficulty;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.data.TierDistribution;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/**
 * 熟练度（design/player_layer_1213.md §2c、§4a）：解析成 技能键 → 档，与 TierPins.playerHabits 同形（tier.base、tier.&lt;键&gt;，档 3 另带 bestBot 习惯）。
 * 对外是等级 1–5（1 最强，同 PvP 圈 Tier 1），内部档 = {@link #tierOf}：1 → 3.0、2 → 2.5、3 → 2.0、4 → 1.5、5 → 1.0（技能表按小数档插值）
 */
public final class Proficiencies {
    private Proficiencies() {}

    public static final int MIN_ADD = -4, MAX_ADD = 4, MIN_LEVEL = 1, MAX_LEVEL = 5;

    /** 等级 → 内部档；修正（all / skills）也按等级算，+1 = 弱一级 = 档 −0.5 */
    public static double tierOf(double level) {
        return 3 - (level - 1) / 2;
    }

    /** base = 固定等级 1–5 或 empirical（键 "1"…"5"，权重非负、和为正）；all 与 skills 各在 −4..+4 级（+ = 弱；2 级 = 1 档），skills 键须在 tierKeys，只存非零 */
    public record Proficiency(String name, String icon, JsonElement base, int all, Map<String, Integer> skills) {
        public Proficiency {
            EntryStore.checkName(name);
            EntryStore.checkIcon(icon);
            base = checkedBase(base);
            checkAdd("all", all);
            var keys = tierKeys();
            Map<String, Integer> kept = new TreeMap<>();
            for (var e : (skills == null ? Map.<String, Integer>of() : skills).entrySet()) {
                if (!keys.contains(e.getKey())) throw new IllegalArgumentException("skills." + e.getKey() + ": unknown skill");
                checkAdd("skills." + e.getKey(), e.getValue());
                if (e.getValue() != 0) kept.put(e.getKey(), e.getValue());
            }
            skills = Collections.unmodifiableMap(kept);
        }

        @Override public JsonElement base() {
            return base.deepCopy();
        }
    }

    static JsonElement checkedBase(JsonElement base) {
        if (base == null) return defaultBase();
        if (base.isJsonPrimitive()) {
            if (!base.getAsJsonPrimitive().isNumber() || base.getAsDouble() != Math.rint(base.getAsDouble())
                    || base.getAsDouble() < MIN_LEVEL || base.getAsDouble() > MAX_LEVEL) throw new IllegalArgumentException("base must be 1..5: " + base);
            return base.deepCopy();
        }
        if (!(base instanceof com.google.gson.JsonObject dist) || dist.size() != 2 || !"empirical".equals(EntryStore.str(dist, "dist"))
                || !(dist.get("values") instanceof com.google.gson.JsonObject values) || values.isEmpty())
            throw new IllegalArgumentException("base: a level 1..5 or an empirical over levels");
        double sum = 0;
        for (var e : values.entrySet()) {
            if (!e.getKey().matches("[1-5]")) throw new IllegalArgumentException("base.values." + e.getKey() + ": level must be 1..5");
            if (!(e.getValue() instanceof com.google.gson.JsonPrimitive w) || !w.isNumber() || !(w.getAsDouble() >= 0) || Double.isInfinite(w.getAsDouble()))
                throw new IllegalArgumentException("base.values." + e.getKey() + ": weight must be a finite number >= 0");
            sum += w.getAsDouble();
        }
        if (!(sum > 0) || Double.isInfinite(sum)) throw new IllegalArgumentException("base.values: needs a positive weight");
        return base.deepCopy();
    }

    /** 技能键与上下限统一按 soldier 档案 */
    public static java.util.List<String> tierKeys() {
        return Roster.resolved("soldier").top("tierKeys").getAsJsonArray().asList().stream().map(JsonElement::getAsString).toList();
    }

    private static void checkAdd(String what, Integer v) {
        if (v == null || v < MIN_ADD || v > MAX_ADD) throw new IllegalArgumentException(what + " must be -4..4: " + v);
    }

    /** pin 为命令指定的等级，0 沿用熟练度中的固定等级或分布。 */
    public record Seat(int pin, Difficulty.Preset difficulty) {
        public Seat(int pin) { this(pin, Difficulty.current()); }
    }

    static Proficiency preset(String name, String profile, com.google.gson.JsonObject row) {
        ResolvedProfile rp = Roster.resolved(profile);
        Map<String, Integer> skills = new TreeMap<>();
        for (JsonElement key : rp.top("tierKeys").getAsJsonArray()) {
            String k = key.getAsString();
            // 档案的偏科按档写（+ = 强）；换成等级修正（+ = 弱，2 级 = 1 档），档本身只有 1–3，超出 ±2 档无意义
            skills.put(k, Math.max(MIN_ADD, Math.min(MAX_ADD, -2 * TierDistribution.add(rp, k))));
        }
        if (row.has("skills")) row.getAsJsonObject("skills").entrySet().forEach(e -> skills.put(e.getKey(), e.getValue().getAsInt()));
        int all = 0;
        if (row.has("all")) all = io.github.noncontextual.playerecho.brain.data.JsonReq.exactInteger(row, "all");
        return new Proficiency(name, null, row.get("base"), all, skills);
    }

    public static JsonElement defaultBase() {
        return new com.google.gson.JsonPrimitive(MIN_LEVEL);
    }

    /** 自建基础档切到分布、还没有上一次分布时的起点：soldier 档案的金字塔 */
    public static JsonElement defaultDistribution() {
        var rp = Roster.resolved("soldier");
        var dist = new com.google.gson.JsonObject();
        dist.addProperty("dist", "empirical");
        var levels = new com.google.gson.JsonObject();
        // 档案金字塔按内部档写（"1".."3"），熟练度对外按等级：档 t → 等级 1 + (3 − t) × 2
        rp.top("pyramid").getAsJsonObject().entrySet().forEach(e -> levels.add(String.valueOf(1 + (3 - Integer.parseInt(e.getKey())) * 2), e.getValue()));
        dist.add("values", levels);
        return dist;
    }

    /** 内部档 → 等级（{@link #tierOf} 的反函数；技能被限到档 1 以下时大于 5） */
    public static double levelOf(double tier) {
        return 1 + (3 - tier) * 2;
    }

    /** 预览（pecho_ui_1214 §6）：基础等级的概率，下标 = 等级 1–5（0 不用）；difficulty 为 null 给原始份额，否则同出生时的平移 */
    public static double[] levelOdds(JsonElement base, Difficulty.Preset difficulty) {
        double[] w = new double[MAX_LEVEL + 1];
        if (base.isJsonPrimitive()) w[base.getAsInt()] = 1;
        else {
            var values = base.getAsJsonObject().getAsJsonObject("values");
            if (difficulty != null) w = weights(values, difficulty);
            else for (var e : values.entrySet()) w[Integer.parseInt(e.getKey())] = e.getValue().getAsDouble();
        }
        double sum = 0;
        for (double x : w) sum += x;
        for (int i = 0; i < w.length; i++) w[i] /= sum;
        return w;
    }

    /** 基础等级 level 时各项的内部档（tier.base、tier.&lt;技能&gt;），同出生时的上下限与修正 */
    public static Map<String, Double> pinsAt(double level, Proficiency c) {
        return pins(tierOf(level), new io.github.noncontextual.playerecho.unit.UnitSpec.Modifiers(c.all(), c.skills()));
    }

    private static double[] weights(com.google.gson.JsonObject values, Difficulty.Preset difficulty) {
        double[] w = new double[MAX_LEVEL + 1];
        double sum = 0;
        for (var e : values.entrySet()) {
            int level = Integer.parseInt(e.getKey());
            if (level < MIN_LEVEL || level > MAX_LEVEL) throw new IllegalArgumentException("empirical level must be 1..5: " + level);
            double t = tierOf(level);
            double k = t == Math.rint(t) ? Difficulty.weight(difficulty, (int) t) : Math.sqrt(Difficulty.weight(difficulty, (int) Math.floor(t)) * Difficulty.weight(difficulty, (int) Math.ceil(t)));
            sum += w[level] = e.getValue().getAsDouble() * k;
        }
        if (sum <= 0) for (var e : values.entrySet()) w[Integer.parseInt(e.getKey())] = e.getValue().getAsDouble();
        return w;
    }

    /** 基础档 = pin，否则固定等级或 empirical 经难度平移后抽；每项 = 基础档 + all + skills，上下限同 TierPins */
    public static Map<String, Double> custom(Proficiency c, Seat seat, Rng rng) {
        return pins(base(c, seat, rng), new io.github.noncontextual.playerecho.unit.UnitSpec.Modifiers(c.all(), c.skills()));
    }

    static Map<String, Double> pins(double tier, io.github.noncontextual.playerecho.unit.UnitSpec.Modifiers mods) {
        return TierPins.playerHabits(Roster.resolved("soldier"), tier, k -> -(mods.all() + mods.skills().getOrDefault(k, 0)) / 2.0);
    }

    private static double base(Proficiency c, Seat seat, Rng rng) {
        if (seat.pin() > 0) return tierOf(seat.pin());
        if (c.base() instanceof com.google.gson.JsonObject dist) return tierOf(drawLevel(dist.getAsJsonObject("values"), seat.difficulty(), rng));
        return tierOf(c.base().getAsInt());
    }

    /** empirical 的键是等级 1–5；难度按等级对应的档平移（2、4 级取相邻两档权重的几何平均） */
    static int drawLevel(com.google.gson.JsonObject values, Difficulty.Preset difficulty, Rng rng) {
        double[] w = weights(values, difficulty);
        double sum = 0;
        for (double x : w) sum += x;
        double r = rng.nextDouble() * sum;
        int last = MAX_LEVEL;
        for (int level = MIN_LEVEL; level <= MAX_LEVEL; level++) {
            if (w[level] <= 0) continue;
            last = level;
            if ((r -= w[level]) < 0) return level;
        }
        return last;
    }
}
