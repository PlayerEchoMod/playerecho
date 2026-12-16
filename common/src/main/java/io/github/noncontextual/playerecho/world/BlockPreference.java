package io.github.noncontextual.playerecho.world;

import io.github.noncontextual.playerecho.brain.core.ModLog;
import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

/** 搭路 / 垫高优先用哪种方块（design/block_preference.md）：有就先用它，没有就用身上别的整方块 */
public enum BlockPreference {
    END_STONE("end_stone", "末地石"), NETHERRACK("netherrack", "下界岩"), COBBLESTONE("cobblestone", "圆石"), OBSIDIAN("obsidian", "黑曜石");

    public final String id, label;

    BlockPreference(String id, String label) { this.id = id; this.label = label; }

    public static BlockPreference byId(String id) {
        for (var value : values()) if (value.id.equals(id)) return value;
        return null;
    }

    public static BlockPreference read(JsonElement value) {
        BlockPreference known = value instanceof JsonPrimitive p && p.isString() ? byId(p.getAsString()) : null;
        return known == null ? END_STONE : known;
    }

    public JsonPrimitive json() { return new JsonPrimitive(id); }

    /** 按编队表（design/block_preference.md §2）：编号 0..count−1 → 材料；编号不是整数 / 越界、材料不认识的项丢掉，其余照读；缺键 / 坏结构 = 空表 */
    public static java.util.Map<Integer, BlockPreference> readTable(JsonElement e, int count) {
        java.util.Map<Integer, BlockPreference> out = new java.util.TreeMap<>();
        if (!(e instanceof com.google.gson.JsonObject o)) return out;
        for (var entry : o.entrySet()) {
            int n;
            try {
                n = Integer.parseInt(entry.getKey());
            } catch (NumberFormatException ex) {
                ModLog.dataFailure("squadBlocks", ex);
                continue;
            }
            BlockPreference b = entry.getValue() instanceof JsonPrimitive p && p.isString() ? byId(p.getAsString()) : null;
            if (n >= 0 && n < count && b != null) out.put(n, b);
        }
        return out;
    }

    public static com.google.gson.JsonObject tableJson(java.util.Map<Integer, BlockPreference> m) {
        var o = new com.google.gson.JsonObject();
        for (var e : m.entrySet()) o.add(String.valueOf(e.getKey()), e.getValue().json());
        return o;
    }

    /**
     * 一名兵的偏好（§3）：编队设置 → 军衔默认 → 全军偏好；不在（唯一一支）军队里时只有军衔默认。都没有为 null（旧行为：任何整方块）。
     * 全军偏好在存档里总有值，所以军衔默认必须排在它前面才用得上
     */
    public static BlockPreference resolve(boolean inArmy, BlockPreference squad, BlockPreference rank, BlockPreference army) {
        if (!inArmy) return rank;
        if (squad != null) return squad;
        return rank != null ? rank : army;
    }
}
