package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.brain.data.JsonReq;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.weapons.TntPlan;
import io.github.noncontextual.playerecho.weapons.WitherCannonPattern;
import io.github.noncontextual.playerecho.world.TargetKind;
import io.github.noncontextual.playerecho.world.SettingKey;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.Arrays;
import java.util.UUID;

/**
 * StrikeSettings 的存档格式，不碰 Minecraft 类型（便于单测）。存在 playerecho.json 的 strikeSettings：
 * kind / placement / density / deploy 存枚举名，shape 存形状英文名。缺的、类型不对或不认识的字段用默认值，读完一律过 clamp()。
 */
public final class StrikeStore {
    public static final String KEY = "strikeSettings";

    private StrikeStore() {}

    public static JsonObject toJson(StrikeSettings s) {
        JsonObject o = new JsonObject();
        o.addProperty("kind", s.kind.name());
        if (s.targetPlayer != null) o.addProperty("targetPlayer", s.targetPlayer.toString());
        if (s.targetEntity != null) o.addProperty("targetEntity", s.targetEntity.toString());
        if (s.targetName != null) o.addProperty("targetName", s.targetName);
        o.addProperty(SettingKey.SHAPE.save, StrikeLayouts.SHAPES[s.shape]);
        o.addProperty(SettingKey.GATES.save, s.gates);
        o.addProperty(SettingKey.LAYERS.save, s.layers);
        o.addProperty(SettingKey.INTERVAL.save, s.interval);
        o.addProperty(SettingKey.PLACEMENT.save, s.placement.name());
        o.addProperty(SettingKey.DENSITY.save, s.density.name());
        o.addProperty(SettingKey.HOVER_HEIGHT.save, s.hoverHeight.name());
        o.addProperty(SettingKey.CLOSE_ORDER.save, s.closeOrder.name());
        o.addProperty(SettingKey.CLOSE_INTERVAL.save, s.closeInterval);
        generationJson(s).entrySet().forEach(e -> o.add(e.getKey(), e.getValue()));
        o.addProperty(SettingKey.DEPLOY.save, s.deploy.name());
        o.addProperty(SettingKey.DEPLOY_WAVE.save, s.deployWave);
        o.addProperty(SettingKey.DEPLOY_GAP.save, s.deployGap);
        o.addProperty(SettingKey.TRANSPORT.save, s.transport.name());
        s.rememberDelivery();
        o.add("gateDelivery", deliveryJson(s.gateDelivery));
        o.add("pearlDelivery", deliveryJson(s.pearlDelivery));
        o.addProperty("fillScope", s.fillScope);
        if (s.ceremonySquads != null) o.addProperty("ceremonySquads", s.ceremonySquads);
        if (s.actionSquads != null) o.addProperty("actionSquads", s.actionSquads);
        JsonObject targets = new JsonObject();
        s.fillTargets.forEach((n, id) -> targets.addProperty(String.valueOf(n), id));
        o.add("fillTargets", targets);
        o.add("cannon", cannonJson(s.cannon));
        o.add("tnt", tntJson(s.tnt));
        return o;
    }

    /** 可复用的编制，排除补缺范围与编队身份。外援具体 Kit 由其人物 ID 记录。 */
    public static JsonObject generationJson(StrikeSettings s) {
        JsonObject o = new JsonObject();
        o.add("positions", Position.json(s.positions));
        var templates = new com.google.gson.JsonArray();
        s.botTemplates.forEach(templates::add);
        o.add("botTemplates", templates);
        return o;
    }

    /** TNT 矿车轰炸设置（design/tnt_minecart.md §2.2、§2.6）：launch = 水平初速度（格/tick）或 "auto"；gates 0 = 一半 */
    public static JsonObject tntJson(TntPlan.Settings t) {
        JsonObject o = new JsonObject();
        o.addProperty(SettingKey.TNT_WAVES.save, t.waves);
        o.addProperty(SettingKey.TNT_GAP.save, t.gap);
        o.addProperty(SettingKey.TNT_GATES.save, t.gates);
        o.addProperty(SettingKey.TNT_CARTS.save, t.carts);
        if (t.auto()) o.addProperty(SettingKey.TNT_SPEED.save, "auto");
        else o.addProperty(SettingKey.TNT_SPEED.save, t.speedValue());
        o.addProperty(SettingKey.TNT_SPREAD.save, t.spread);
        o.addProperty(SettingKey.TNT_BATCH.save, t.batch);
        return o;
    }

    /** 缺的、坏的字段用默认值；读完过 clamp() */
    public static void readTnt(JsonElement e, TntPlan.Settings t) {
        if (!(e instanceof JsonObject o)) return;
        t.waves = JsonReq.clampedIntOr(o, SettingKey.TNT_WAVES.save, t.waves);
        t.gap = JsonReq.clampedIntOr(o, SettingKey.TNT_GAP.save, t.gap);
        t.gates = JsonReq.clampedIntOr(o, SettingKey.TNT_GATES.save, t.gates);
        t.carts = JsonReq.clampedIntOr(o, SettingKey.TNT_CARTS.save, t.carts);
        if (o.get(SettingKey.TNT_SPEED.save) instanceof JsonPrimitive l && l.isString()) {
            if (l.getAsString().equals("auto")) t.speed = TntPlan.SPEED_AUTO;
        } else if (o.get(SettingKey.TNT_SPEED.save) instanceof JsonPrimitive n && n.isNumber()) {
            double v = n.getAsDouble();
            if (!Double.isNaN(v)) t.speed = (int) Math.round(Math.clamp(v, 0, 1) * 100);
        }
        t.spread = JsonReq.clampedIntOr(o, SettingKey.TNT_SPREAD.save, t.spread);
        t.batch = JsonReq.clampedIntOr(o, SettingKey.TNT_BATCH.save, t.batch);
        t.clamp();
    }

    public static JsonObject cannonJson(WitherCannonPattern.Settings c) {
        JsonObject o = new JsonObject();
        o.addProperty(SettingKey.CANNON_PATTERN.save, c.pattern.id);
        JsonObject counts = new JsonObject();
        JsonObject heights = new JsonObject();
        JsonObject diameters = new JsonObject();
        for (WitherCannonPattern.Pattern p : WitherCannonPattern.Pattern.values()) {
            counts.addProperty(p.id, c.count(p));
            heights.addProperty(p.id, c.heightOffset(p));
            if (p.hasDiameter()) diameters.addProperty(p.id, c.diameter(p));
        }
        o.add(SettingKey.CANNON_COUNT.save, counts);
        o.add(SettingKey.CANNON_HEIGHT.save, heights);
        o.add(SettingKey.CANNON_DIAMETER.save, diameters);
        if (c.tracking != WitherCannonPattern.Tracking.LOCK_FIRST) o.addProperty(SettingKey.CANNON_TRACKING.save, c.tracking.id);
        if (!c.extraWaves.isEmpty()) {
            JsonArray arr = new JsonArray();
            for (WitherCannonPattern.Wave w : c.extraWaves) {
                JsonObject wo = new JsonObject();
                wo.addProperty(SettingKey.CANNON_PATTERN.save, w.pattern().id);
                wo.addProperty(SettingKey.CANNON_COUNT.command, w.count());
                wo.addProperty(SettingKey.CANNON_HEIGHT.command, w.heightOffset());
                if (w.pattern().hasDiameter()) wo.addProperty(SettingKey.CANNON_DIAMETER.command, w.diameter());
                wo.addProperty("delay", w.delayTicks());
                arr.add(wo);
            }
            o.add("extraWaves", arr);
        }
        o.addProperty("kind", c.kind.name());
        if (c.targetPlayer != null) o.addProperty("targetPlayer", c.targetPlayer.toString());
        if (c.targetEntity != null) o.addProperty("targetEntity", c.targetEntity.toString());
        if (c.targetName != null) o.addProperty("targetName", c.targetName);
        return o;
    }

    /** 缺的、坏的字段用默认值；读完过 clamp() */
    public static void readCannon(JsonElement e, WitherCannonPattern.Settings c) {
        if (!(e instanceof JsonObject o)) return;
        WitherCannonPattern.Pattern p = WitherCannonPattern.Pattern.byId(JsonReq.stringOr(o, SettingKey.CANNON_PATTERN.save, ""));
        if (p != null) c.pattern = p;
        if (o.get(SettingKey.CANNON_COUNT.save) instanceof JsonObject counts)
            for (WitherCannonPattern.Pattern q : WitherCannonPattern.Pattern.values()) c.counts.put(q, JsonReq.clampedIntOr(counts, q.id, q.defaultCount));
        // 载入预设或写盘失败回滚时，先将高度与直径重置为默认值，防止残留上一次草稿的数值
        for (WitherCannonPattern.Pattern q : WitherCannonPattern.Pattern.values()) {
            c.heightOffsets.put(q, 0);
            if (q.hasDiameter()) c.diameters.put(q, q.defaultDiameter);
        }
        if (o.get(SettingKey.CANNON_HEIGHT.save) instanceof JsonObject heights)
            for (WitherCannonPattern.Pattern q : WitherCannonPattern.Pattern.values()) c.heightOffsets.put(q, JsonReq.clampedIntOr(heights, q.id, 0));
        if (o.get(SettingKey.CANNON_DIAMETER.save) instanceof JsonObject diams)
            for (WitherCannonPattern.Pattern q : WitherCannonPattern.Pattern.values()) if (q.hasDiameter()) c.diameters.put(q, JsonReq.clampedIntOr(diams, q.id, q.defaultDiameter));
        c.tracking = WitherCannonPattern.Tracking.byId(JsonReq.stringOr(o, SettingKey.CANNON_TRACKING.save, WitherCannonPattern.Tracking.LOCK_FIRST.id));
        c.extraWaves.clear();
        if (o.get("extraWaves") instanceof JsonArray arr) {
            for (JsonElement el : arr) {
                if (!(el instanceof JsonObject wo) || c.extraWaves.size() >= WitherCannonPattern.MAX_WAVES - 1) continue;
                WitherCannonPattern.Pattern wp = WitherCannonPattern.Pattern.byId(JsonReq.stringOr(wo, SettingKey.CANNON_PATTERN.save, "disc"));
                if (wp == null) wp = WitherCannonPattern.Pattern.DISC;
                c.extraWaves.add(new WitherCannonPattern.Wave(wp,
                        JsonReq.clampedIntOr(wo, SettingKey.CANNON_COUNT.command, wp.defaultCount),
                        JsonReq.clampedIntOr(wo, SettingKey.CANNON_HEIGHT.command, 0),
                        wp.hasDiameter() ? JsonReq.clampedIntOr(wo, SettingKey.CANNON_DIAMETER.command, wp.defaultDiameter) : 0,
                        JsonReq.clampedIntOr(wo, "delay", 20)));
            }
        }
        c.kind = JsonReq.enumOr(o, "kind", TargetKind.class, c.kind, err -> ModLog.dataFailure(KEY + ".kind", err));
        c.targetPlayer = JsonReq.uuidOr(o, "targetPlayer", err -> ModLog.dataFailure(KEY + ".cannon.targetPlayer", err));
        c.targetEntity = JsonReq.uuidOr(o, "targetEntity", err -> ModLog.dataFailure(KEY + ".cannon.targetEntity", err));
        c.targetName = JsonReq.stringOr(o, "targetName", null);
        c.clamp();
    }

    public static StrikeSettings fromJson(JsonElement e) {
        StrikeSettings s = new StrikeSettings();
        if (e == null || !e.isJsonObject()) return s;
        JsonObject o = e.getAsJsonObject();
        s.kind = JsonReq.enumOr(o, "kind", TargetKind.class, s.kind, err -> ModLog.dataFailure(KEY + ".kind", err));
        s.targetName = JsonReq.stringOr(o, "targetName", null);
        String target = JsonReq.stringOr(o, "targetPlayer", null);
        if (target != null) {
            try {
                s.targetPlayer = UUID.fromString(target);
            } catch (IllegalArgumentException malformed) {
                ModLog.dataFailure(KEY + ".targetPlayer", malformed);
            }
        }
        String ent = JsonReq.stringOr(o, "targetEntity", null);
        if (ent != null) {
            try {
                s.targetEntity = UUID.fromString(ent);
            } catch (IllegalArgumentException malformed) {
                ModLog.dataFailure(KEY + ".targetEntity", malformed);
            }
        }
        if (s.kind == TargetKind.ENTITY && s.targetEntity == null) s.kind = TargetKind.SELF;
        int shape = Arrays.asList(StrikeLayouts.SHAPES).indexOf(JsonReq.stringOr(o, SettingKey.SHAPE.save, ""));
        if (shape >= 0) s.shape = shape;
        s.gates = JsonReq.clampedIntOr(o, SettingKey.GATES.save, s.gates);
        s.layers = JsonReq.clampedIntOr(o, SettingKey.LAYERS.save, s.layers);
        s.interval = JsonReq.clampedIntOr(o, SettingKey.INTERVAL.save, s.interval);
        s.placement = JsonReq.enumOr(o, SettingKey.PLACEMENT.save, StrikeSettings.Placement.class, s.placement, err -> ModLog.dataFailure(KEY + "." + SettingKey.PLACEMENT.save, err));
        s.density = JsonReq.enumOr(o, SettingKey.DENSITY.save, StrikeSettings.Density.class, s.density, err -> ModLog.dataFailure(KEY + "." + SettingKey.DENSITY.save, err));
        s.hoverHeight = JsonReq.enumOr(o, SettingKey.HOVER_HEIGHT.save, StrikeSettings.HoverHeight.class, s.hoverHeight, err -> ModLog.dataFailure(KEY + "." + SettingKey.HOVER_HEIGHT.save, err));
        s.closeOrder = JsonReq.enumOr(o, SettingKey.CLOSE_ORDER.save, StrikeSettings.CloseOrder.class, s.closeOrder, err -> ModLog.dataFailure(KEY + "." + SettingKey.CLOSE_ORDER.save, err));
        s.closeInterval = JsonReq.clampedIntOr(o, SettingKey.CLOSE_INTERVAL.save, s.closeInterval);
        if (o.get("positions") instanceof JsonArray rows) s.positions.addAll(Position.read(rows, false));
        if (o.get("botTemplates") instanceof JsonArray templates)
            for (var item : templates) if (item instanceof JsonPrimitive id && id.isString()) s.botTemplates.add(id.getAsString());
        s.deploy = JsonReq.enumOr(o, SettingKey.DEPLOY.save, StrikeSettings.Deploy.class, s.deploy, err -> ModLog.dataFailure(KEY + "." + SettingKey.DEPLOY.save, err));
        s.deployWave = JsonReq.clampedIntOr(o, SettingKey.DEPLOY_WAVE.save, s.deployWave);
        s.deployGap = JsonReq.clampedIntOr(o, SettingKey.DEPLOY_GAP.save, s.deployGap);
        s.transport = JsonReq.enumOr(o, SettingKey.TRANSPORT.save, StrikeSettings.Transport.class, s.transport, err -> ModLog.dataFailure(KEY + "." + SettingKey.TRANSPORT.save, err));
        s.fillScope = JsonReq.clampedIntOr(o, "fillScope", -1);
        s.ceremonySquads = o.get("ceremonySquads") instanceof JsonPrimitive cs && cs.isString() ? cs.getAsString() : null;
        s.actionSquads = o.get("actionSquads") instanceof JsonPrimitive as && as.isString() ? as.getAsString() : null;
        if (o.get("fillTargets") instanceof JsonObject targets) for (var entry : targets.entrySet()) {
            try {
                int no = Integer.parseInt(entry.getKey());
                if (no >= 1 && no <= StrikeSettings.FILL_SCOPE_MAX && entry.getValue() instanceof JsonPrimitive v && v.isString())
                    s.fillTargets.put(no, v.getAsString());
            } catch (NumberFormatException malformed) {
                ModLog.dataFailure(KEY + ".fillTargets", malformed);
            }
        }
        readCannon(o.get("cannon"), s.cannon);
        readTnt(o.get("tnt"), s.tnt);
        s.gateDelivery = delivery(JsonReq.object(o, "gateDelivery"), s.gateDelivery);
        s.pearlDelivery = delivery(JsonReq.object(o, "pearlDelivery"), s.pearlDelivery);
        s.clamp();
        return s;
    }

    /** 别的军队的设置在这名玩家那一格的下一层（design/army_model.md §4.5）；NULL 军的在那一格本身，存档格式不改 */
    public static final String ARMIES = "armies";

    /** 一名玩家对一支军队的设置：NULL 军 = strikeSettings.<玩家>，别的军队 = strikeSettings.<玩家>.armies.<军队 id>，同一格式 */
    public static StrikeSettings read(JsonObject root, UUID player, String army) {
        if (!root.has(KEY) || !root.get(KEY).isJsonObject()) return new StrikeSettings();
        JsonElement mine = root.getAsJsonObject(KEY).get(player.toString());
        if (ContentRegistry.NULL.equals(army)) return fromJson(mine);
        return fromJson(mine instanceof JsonObject o && o.get(ARMIES) instanceof JsonObject a ? a.get(army) : null);
    }

    /** 这名玩家对这支军队的设置存过没有 */
    static boolean stored(JsonObject root, UUID player, String army) {
        if (!root.has(KEY) || !root.get(KEY).isJsonObject()) return false;
        JsonElement mine = root.getAsJsonObject(KEY).get(player.toString());
        if (ContentRegistry.NULL.equals(army)) return mine instanceof JsonObject;
        return mine instanceof JsonObject o && o.get(ARMIES) instanceof JsonObject a && a.get(army) instanceof JsonObject;
    }

    public static boolean write(JsonObject root, UUID player, String army, StrikeSettings s) {
        if (!root.has(KEY) || !root.get(KEY).isJsonObject()) root.add(KEY, new JsonObject());
        JsonObject all = root.getAsJsonObject(KEY);
        boolean nested = !ContentRegistry.NULL.equals(army);
        JsonObject mine = all.get(player.toString()) instanceof JsonObject old ? old : null;
        JsonElement before = !nested ? mine : mine != null && mine.get(ARMIES) instanceof JsonObject a ? a.get(army) : null;
        JsonObject o = before instanceof JsonObject old ? old.deepCopy() : new JsonObject();
        for (String key : new String[]{"targetPlayer", "targetEntity", "targetName"}) o.remove(key);
        toJson(s).entrySet().forEach(entry -> o.add(entry.getKey(), entry.getValue()));
        if (o.equals(before)) return false;
        if (!nested) { all.add(player.toString(), o); return true; }
        if (mine == null) all.add(player.toString(), mine = new JsonObject());
        if (!(mine.get(ARMIES) instanceof JsonObject)) mine.add(ARMIES, new JsonObject());
        mine.getAsJsonObject(ARMIES).add(army, o);
        return true;
    }

    private static JsonObject deliveryJson(StrikeSettings.Delivery delivery) {
        JsonObject out = new JsonObject();
        out.addProperty("deploy", delivery.deploy().name()); out.addProperty("wave", delivery.wave()); out.addProperty("gap", delivery.gap());
        return out;
    }

    private static StrikeSettings.Delivery delivery(JsonObject obj, StrikeSettings.Delivery fallback) {
        if (obj == null) return fallback;
        return new StrikeSettings.Delivery(JsonReq.enumOr(obj, "deploy", StrikeSettings.Deploy.class, fallback.deploy(), err -> ModLog.dataFailure(KEY + "." + SettingKey.DEPLOY.save, err)), JsonReq.clampedIntOr(obj, "wave", fallback.wave()), JsonReq.clampedIntOr(obj, "gap", fallback.gap()));
    }

}
