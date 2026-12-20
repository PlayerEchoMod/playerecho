package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonObject;

/**
 * NULL 在场上限（`/playerecho config unitcap`，docs/COMMANDS.md §4，AC-NAME-6）：按存档存进 playerecho.json 的 unitCap，
 * 范围 [1, BotSpawning.MAX_UNITS]，只能往下调；缺键 = MAX_UNITS。硬上限 11-01 由 50 改 100（作者「顺手把 null 总上限改为 100，远期目标是 700 不卡」），
 * 11-06 夜改 700（作者：压测场景 100 对 100 超上限，选 700）
 */
public final class UnitCap {
    public static final String KEY = "unitCap";
    public static final int MAX = 700;
    /** 以前的硬上限（0.8.3 及以前 50，11-06 前 100）：每次存盘都写当前值，存档里的这两个数多半是"拉满"而不是手调，读到它们按新上限算 */
    static final int OLD_MAX = 50, PREV_MAX = 100;
    private static int cap = MAX;

    private UnitCap() {}

    public static int get() {
        return cap;
    }

    /** 设新值（钳到 [1, MAX]）并写盘，返回生效值 */
    public static int set(int n) {
        cap = clamp(n);
        WorldState.save();
        return cap;
    }

    public static void load(JsonObject root) {
        int stored = root.has(KEY) && root.get(KEY).isJsonPrimitive() ? root.get(KEY).getAsInt() : MAX;
        cap = stored == OLD_MAX || stored == PREV_MAX ? MAX : clamp(stored);
    }

    public static void store(JsonObject root) {
        root.addProperty(KEY, cap);
    }

    public static void clearRuntime() { cap = MAX; }

    static int clamp(int n) {
        return Math.clamp(n, 1, MAX);
    }
}
