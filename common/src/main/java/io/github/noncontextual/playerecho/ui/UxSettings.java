package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import io.github.noncontextual.playerecho.unit.Formation;
import io.github.noncontextual.playerecho.world.TargetKind;
import io.github.noncontextual.playerecho.world.MsptGuard;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.brain.assign.Repertoire;
import io.github.noncontextual.playerecho.brain.data.Difficulty;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.UUID;

/**
 * 易用性包的按存档设置（design/ux_package_design.md，0.8.0 part 9）。都在 playerecho.json：
 * 顶层 ux = {difficulty, mspt: {enabled, high, low, seconds}}（缺键 = 老兵、保护关 45 / 35 / 5；作者 11-18「MSPT 保护默认关」）；
 * strikeSlots.{玩家 uuid}.{1|2|3} = {name, savedAt, settings, formation, difficulty}（打击设置存档槽）；
 * demoBackup.{玩家 uuid} = 同槽的内容 + terrain + squadTerrain + squadDig + squadPlace（演示前的自动备份）。上限沿用 unitCap（UnitCap），不在这里重复。
 * JSON 的读写是纯函数（单元测试），load / store / save 接 WorldState。
 */
public final class UxSettings {
    public static final String KEY = "ux", SLOTS = "strikeSlots", DEMO = "demoBackup";
    private static final String PATROL_PARTICLES = "patrolParticles";
    static final int SLOT_COUNT = 3;

    private UxSettings() {}

    public static void load(JsonObject root) {
        JsonObject ux = obj(root, KEY);
        Repertoire.set(ux != null && ux.get("repertoire") instanceof com.google.gson.JsonPrimitive option
                ? Repertoire.of(option.getAsString()) : null);
        Difficulty.Preset p = ux != null && ux.get("difficulty") instanceof com.google.gson.JsonPrimitive level
                ? Difficulty.Preset.of(level.getAsString()) : null;
        Difficulty.set(p == null ? Difficulty.DEFAULT : p);
        loadMspt(MsptGuard.STATE, ux);
    }

    /** ux.mspt：存过的键照读，缺的键用默认（保护关、45 / 35 / 5） */
    public static void loadMspt(MsptGuard.Machine m, JsonObject ux) {
        m.reset();
        m.enabled = false;
        m.high = 45;
        m.low = 35;
        m.seconds = 5;
        JsonObject ms = ux == null ? null : obj(ux, "mspt");
        if (ms != null) {
            if (ms.has("enabled")) m.enabled = ms.get("enabled").getAsBoolean();
            if (ms.has("high")) m.high = ms.get("high").getAsDouble();
            if (ms.has("low")) m.low = ms.get("low").getAsDouble();
            if (ms.has("seconds")) m.seconds = Math.max(1, ms.get("seconds").getAsInt());
        }
    }

    public static String setRepertoire(Repertoire.Option option) {
        var before = Repertoire.stored();
        if (!WorldState.saveEdit(KEY, () -> Repertoire.set(option), () -> Repertoire.set(before))) {
            return "保存失败，打法未切换";
        }
        if (Repertoire.current() != Repertoire.stored())
            return "已保存打法：" + Repertoire.stored().label() + "，启动参数指定了" + Repertoire.current().label();
        return "打法：" + Repertoire.current().label() + "（只影响之后生成的 Bot）";
    }

    public static void store(JsonObject root) {
        JsonObject previous = obj(root, KEY);
        JsonObject ux = new JsonObject();
        JsonObject patrol = obj(previous, PATROL_PARTICLES);
        if (patrol != null && !patrol.isEmpty()) ux.add(PATROL_PARTICLES, patrol.deepCopy());
        ux.addProperty("difficulty", Difficulty.current().id);
        ux.addProperty("repertoire", Repertoire.stored().id());
        JsonObject ms = new JsonObject();
        MsptGuard.Machine m = MsptGuard.STATE;
        ms.addProperty("enabled", m.enabled);
        ms.addProperty("high", m.high);
        ms.addProperty("low", m.low);
        ms.addProperty("seconds", m.seconds);
        ux.add("mspt", ms);
        root.add(KEY, ux);
    }

    /** Route markers are already recipient-specific; absence or an invalid value keeps the old visible default. */
    public static boolean patrolParticles(UUID viewer) {
        return patrolParticles(WorldState.root(), viewer);
    }

    /** 切本人的巡逻粒子并同步写盘；写失败把 ux 段改回、返回 null（AG1128 R9 S-T6：UxOps 不再直接碰 root） */
    static Boolean togglePatrolParticles(UUID viewer) {
        boolean shown = !patrolParticles(viewer);
        return WorldState.edit(KEY, root -> patrolParticles(root, viewer, shown)) ? shown : null;
    }

    public static boolean patrolParticles(JsonObject root, UUID viewer) {
        JsonObject preferences = obj(obj(root, KEY), PATROL_PARTICLES);
        JsonElement value = preferences == null ? null : preferences.get(viewer.toString());
        return !(value instanceof com.google.gson.JsonPrimitive p && p.isBoolean()) || value.getAsBoolean();
    }

    public static void patrolParticles(JsonObject root, UUID viewer, boolean shown) {
        JsonObject ux = objOrNew(root, KEY);
        JsonObject preferences = objOrNew(ux, PATROL_PARTICLES);
        if (shown) preferences.remove(viewer.toString()); else preferences.addProperty(viewer.toString(), false);
        if (preferences.isEmpty()) ux.remove(PATROL_PARTICLES);
    }

    static String setMsptEnabled(boolean on) {
        MsptGuard.Machine m = MsptGuard.STATE;
        return configureMspt(on, m.high, m.low, m.seconds);
    }

    static String configureMspt(boolean on, double high, double low, int seconds) {
        MsptGuard.Machine m = MsptGuard.STATE;
        boolean wasEnabled = m.enabled;
        double wasHigh = m.high, wasLow = m.low;
        int wasSeconds = m.seconds;
        boolean saved = WorldState.saveEdit(KEY, () -> {
            m.enabled = on;
            m.high = high;
            m.low = low;
            m.seconds = seconds;
        }, () -> {
            m.enabled = wasEnabled;
            m.high = wasHigh;
            m.low = wasLow;
            m.seconds = wasSeconds;
        });
        if (!saved) return "保存失败，MSPT 保护未更改";
        if (!on) m.reset();
        return "MSPT 保护：" + MsptGuard.describe();
    }

    public static String setDifficulty(Difficulty.Preset p) {
        Difficulty.Preset before = Difficulty.current();
        if (!WorldState.saveEdit(KEY, () -> Difficulty.set(p), () -> Difficulty.set(before))) return "保存失败，难度未切换";
        return "难度：" + p.label + "（" + StrikeDifficultyPage.levels(p) + "）。之后生成的 Bot 才会变";
    }

    static String pct(double x) {
        return Math.round(x * 100) + "%";
    }

    // ---------------- 存档槽（纯 JSON） ----------------

    /** 一个槽 / 备份的内容：打击设置 + 阵型 + 难度（备份另加改地形） */
    static JsonObject snapshot(StrikeSettings s, Formation formation, Difficulty.Preset difficulty) {
        JsonObject o = new JsonObject();
        o.add("settings", StrikeStore.toJson(s));
        o.addProperty("formation", io.github.noncontextual.playerecho.unit.Formation.FREE.name());
        o.addProperty("difficulty", difficulty.id);
        return o;
    }

    static boolean saveSlot(UUID player, int slot, String name, long savedAt, JsonObject snap) {
        return WorldState.edit(SLOTS, root -> putSlot(root, player, slot, name, savedAt, snap));
    }

    public static JsonObject slot(UUID player, int slot) {
        return slot(WorldState.root(), player, slot);
    }

    static void putBackup(UUID player, JsonObject snap) {
        putBackup(WorldState.root(), player, snap);
    }

    static JsonObject backup(UUID player) {
        return backup(WorldState.root(), player);
    }

    static void clearBackup(UUID player) {
        clearBackup(WorldState.root(), player);
    }

    public static void putSlot(JsonObject root, UUID player, int slot, String name, long savedAt, JsonObject snap) {
        JsonObject all = objOrNew(root, SLOTS);
        JsonObject mine = objOrNew(all, player.toString());
        JsonObject o = snap.deepCopy();
        o.addProperty("name", name == null || name.isBlank() ? "槽 " + slot : name);
        o.addProperty("savedAt", savedAt);
        mine.add(String.valueOf(slot), o);
    }

    /** 槽的内容；空槽为 null */
    public static JsonObject slot(JsonObject root, UUID player, int slot) {
        JsonObject all = obj(root, SLOTS), mine = all == null ? null : obj(all, player.toString());
        return mine == null ? null : obj(mine, String.valueOf(slot));
    }

    static void putBackup(JsonObject root, UUID player, JsonObject snap) {
        objOrNew(root, DEMO).add(player.toString(), snap.deepCopy());
    }

    static JsonObject backup(JsonObject root, UUID player) {
        JsonObject all = obj(root, DEMO);
        return all == null ? null : obj(all, player.toString());
    }

    static void clearBackup(JsonObject root, UUID player) {
        JsonObject all = obj(root, DEMO);
        if (all != null) all.remove(player.toString());
    }

    /** 槽里的打击设置；锁定的玩家不在线（online 为 false）时目标改为自己 */
    public static StrikeSettings settingsOf(JsonObject snap, java.util.function.Predicate<UUID> online) {
        StrikeSettings s = StrikeStore.fromJson(snap.get("settings"));
        if (s.kind == TargetKind.PLAYER && (s.targetPlayer == null || !online.test(s.targetPlayer))) s.kind = TargetKind.SELF;
        return s;
    }

    public static Formation formationOf(JsonObject snap, Formation def) {
        return Formation.FREE;
    }

    public static Difficulty.Preset difficultyOf(JsonObject snap) {
        Difficulty.Preset p = snap.has("difficulty") ? Difficulty.Preset.of(snap.get("difficulty").getAsString()) : null;
        return p == null ? Difficulty.DEFAULT : p;
    }

    /** 槽 lore 用的摘要 */
    public static String summary(JsonObject snap) {
        StrikeSettings s = StrikeStore.fromJson(snap.get("settings"));
        Difficulty.Preset d = difficultyOf(snap);
        return NullStrike.shapeLabel(s.shape) + " " + s.gates + " 门 " + s.layers + " 层 / 士兵 " + s.count(StagedBots.troopBot(io.github.noncontextual.playerecho.army.LeaderArmy.ROOT_KEYED, "soldier")) + " 将军 " + s.count(StagedBots.troopBot(io.github.noncontextual.playerecho.army.LeaderArmy.ROOT_KEYED, "general"))
                + " 指挥官 " + s.count(StagedBots.troopBot(io.github.noncontextual.playerecho.army.LeaderArmy.ROOT_KEYED, "commander"))
                + " / " + d.label;
    }

    static JsonObject obj(JsonObject o, String key) {
        JsonElement e = o == null ? null : o.get(key);
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : null;
    }

    private static JsonObject objOrNew(JsonObject o, String key) {
        JsonObject r = obj(o, key);
        if (r == null) {
            r = new JsonObject();
            o.add(key, r);
        }
        return r;
    }
}
