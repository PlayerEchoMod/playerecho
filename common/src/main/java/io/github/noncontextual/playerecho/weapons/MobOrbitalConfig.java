package io.github.noncontextual.playerecho.weapons;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Mob Orbital 的投放内容（design/mob_orbital.md §1、§3）：每根竿一份（存在竿的 custom_data 里）。
 * 载荷 = 物种 → 数量（可混装，合计 ≤ MAX_TOTAL），新竿为空（作者 11-07「不用默认，防止误触」）；
 * 药水 = 原版喷溅药水的 ID 列表（作者 11-15「按照原版真实喷溅药水能实现的属性」）：每只生物得到的就是被这些喷溅药水直接命中时的效果。
 * 纯数据：药水表（ID → 效果）由调用方从原版注册表读好传进来（MobOrbital.catalog），单元测试用假表；钳制、boss 排除、混装顺序、旧档迁移与 JSON 读写都在这里
 */
public final class MobOrbitalConfig {
    public static final int MAX_TOTAL = 100;
    public static final int MAX_POTIONS = 8;
    static final Set<String> BOSSES = Set.of("minecraft:ender_dragon", "minecraft:wither");
    /** 挤压式爆开的初速（格/tick）：方向同珍珠炮下半球分布，速度 0.8（空中水平阻力下最远约飘 8 格） */
    public static final double BURST_SPEED = 0.8;

    /** 一瓶药水里的一项效果：amplifier 0 = I 级；ticks = 直接命中时的时长；instant = 瞬间治疗 / 伤害这类即时效果 */
    public record Effect(String id, int amplifier, int ticks, boolean instant) {}

    private final Map<String, Integer> payload = new LinkedHashMap<>();
    private final List<String> potions = new ArrayList<>();

    static boolean boss(String id) { return BOSSES.contains(id); }

    public int count(String species) { return payload.getOrDefault(species, 0); }
    public int total() { return payload.values().stream().mapToInt(Integer::intValue).sum(); }
    public boolean empty() { return payload.isEmpty(); }
    /** 物种按第一次加入的先后 */
    public Map<String, Integer> payload() { return java.util.Collections.unmodifiableMap(payload); }
    /** 药水按加入的先后（也是施加顺序） */
    public List<String> potions() { return List.copyOf(potions); }
    public boolean has(String potion) { return potions.contains(potion); }

    /**
     * 改一种的数量：boss / 空 ID 不收；不低于 0（0 = 不选，移出载荷），合计不超过 MAX_TOTAL（超出的部分不加）。
     * 返回实际改动量
     */
    public int adjust(String species, int delta) {
        if (species == null || species.isBlank() || boss(species)) return 0;
        int now = count(species);
        int next = Math.max(0, now + delta);
        if (delta > 0) next = Math.min(next, now + MAX_TOTAL - total());
        if (next == 0) payload.remove(species); else payload.put(species, next);
        return next - now;
    }

    /** 不在药水表里（不是原版喷溅药水）、已有、已满 MAX_POTIONS 返回 false */
    public boolean addPotion(String potion, Map<String, List<Effect>> catalog) {
        if (potion == null || !catalog.containsKey(potion) || has(potion) || potions.size() >= MAX_POTIONS) return false;
        potions.add(potion);
        return true;
    }

    public void removePotion(String potion) { potions.remove(potion); }

    /** 清空：载荷与药水都清掉（没有默认物种） */
    public void clear() {
        payload.clear();
        potions.clear();
    }

    /** 按药水顺序逐瓶展开的效果（施加时逐项 addStatusEffect，同种效果的取舍交给原版） */
    public List<Effect> effects(Map<String, List<Effect>> catalog) {
        List<Effect> out = new ArrayList<>();
        for (String p : potions) out.addAll(catalog.getOrDefault(p, List.of()));
        return out;
    }

    /** 生物身上最后看得见的效果：同种按原版 StatusEffectInstance.upgrade 取等级高的，同级取时长长的；按第一次出现的先后 */
    public List<Effect> merged(Map<String, List<Effect>> catalog) {
        Map<String, Effect> out = new LinkedHashMap<>();
        for (Effect e : effects(catalog)) out.merge(e.id(), e, (a, b) ->
                b.amplifier() > a.amplifier() || b.amplifier() == a.amplifier() && b.ticks() > a.ticks() ? b : a);
        return List.copyOf(out.values());
    }

    /** 投放顺序：各物种轮流取一只直到取完，混装时爆开方向不按物种扎堆 */
    public List<String> sequence() {
        Map<String, Integer> left = new LinkedHashMap<>(payload);
        List<String> out = new ArrayList<>();
        while (!left.isEmpty()) {
            for (var it = left.entrySet().iterator(); it.hasNext(); ) {
                var e = it.next();
                out.add(e.getKey());
                if (e.getValue() == 1) it.remove(); else e.setValue(e.getValue() - 1);
            }
        }
        return out;
    }

    /**
     * 旧档（11-15 前：任意效果 × 等级 I–X × 时长档）的一行换成最接近的原版喷溅药水：含这种效果、等级不超过旧等级里最高的；
     * 同级取那项时长最接近旧时长的（旧「无限」当最长，于是选长效版）；再同取效果少的（不多带别的效果），最后按表的顺序。没有原版药水含这种效果返回 null（丢掉）
     */
    static String migrate(String effect, int level, int seconds, Map<String, List<Effect>> catalog) {
        int amplifier = Math.max(0, level - 1);
        long ticks = seconds < 0 ? Long.MAX_VALUE : seconds * 20L;
        String best = null;
        Effect bestHit = null;
        int bestSize = 0;
        for (var p : catalog.entrySet()) for (Effect e : p.getValue()) {
            if (!e.id().equals(effect) || e.amplifier() > amplifier) continue;
            boolean better = bestHit == null || e.amplifier() > bestHit.amplifier()
                    || e.amplifier() == bestHit.amplifier() && (Math.abs(e.ticks() - ticks) < Math.abs(bestHit.ticks() - ticks)
                    || Math.abs(e.ticks() - ticks) == Math.abs(bestHit.ticks() - ticks) && p.getValue().size() < bestSize);
            if (better) { best = p.getKey(); bestHit = e; bestSize = p.getValue().size(); }
        }
        return best;
    }

    /**
     * 生物炮自己的散射（作者 11-07「生物炮不变」：珍珠炮改用 Elenisil 的随机三档后，这里保留原来的分布）：
     * 向下 120° 锥内等立体角分层（cos 均匀）、黄金角方位，单只正下方，速度 BURST_SPEED
     */
    static io.github.noncontextual.playerecho.brain.core.Vec3 burst(int index, int count) {
        double down = count == 1 ? 1 : .5 + .5 * (index + .5) / count;
        double horizontal = Math.sqrt(1 - down * down), angle = index * 2.399963229728653;
        return new io.github.noncontextual.playerecho.brain.core.Vec3(horizontal * Math.cos(angle), -down, horizontal * Math.sin(angle)).scale(BURST_SPEED);
    }

    /** 同原版药水说明的时长写法 m:ss */
    static String clock(int ticks) {
        int seconds = ticks / 20;
        return seconds / 60 + ":" + String.format("%02d", seconds % 60);
    }

    static String roman(int level) {
        String[] r = {"I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};
        return r[Math.clamp(level, 1, r.length) - 1];
    }

    public JsonObject toJson() {
        JsonObject o = new JsonObject();
        JsonObject mobs = new JsonObject();
        payload.forEach(mobs::addProperty);
        o.add("payload", mobs);
        JsonArray rows = new JsonArray();
        potions.forEach(rows::add);
        o.add("potions", rows);
        return o;
    }

    /**
     * 坏行逐项丢掉，不整份作废；载荷按同一套钳制重新加（boss、非正数、超出合计的不收）；药水只收表里有的。
     * 旧档的 effects 行逐行 migrate 成药水（换不成的丢掉，与已有的重复不再加）
     */
    public static MobOrbitalConfig fromJson(JsonElement element, Map<String, List<Effect>> catalog) {
        MobOrbitalConfig c = new MobOrbitalConfig();
        if (!(element instanceof JsonObject o)) return c;
        if (o.get("payload") instanceof JsonObject mobs) for (var e : mobs.entrySet())
            if (e.getValue() instanceof JsonPrimitive n && n.isNumber() && n.getAsInt() > 0) c.adjust(e.getKey(), n.getAsInt());
        if (o.get("potions") instanceof JsonArray rows) for (JsonElement row : rows)
            if (row instanceof JsonPrimitive id && id.isString()) c.addPotion(id.getAsString(), catalog);
        if (o.get("effects") instanceof JsonArray rows) for (JsonElement row : rows) if (row instanceof JsonObject e
                && e.get("level") instanceof JsonPrimitive l && l.isNumber() && e.get("seconds") instanceof JsonPrimitive d && d.isNumber()
                && e.get("id") instanceof JsonPrimitive id && id.isString())
            c.addPotion(migrate(id.getAsString(), l.getAsInt(), d.getAsInt(), catalog), catalog);
        return c;
    }
}
