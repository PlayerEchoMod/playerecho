package io.github.noncontextual.playerecho.platform.client;

import net.minecraft.client.multiplayer.ClientLevel;

/** entry_routes_1223 */
public final class MistView {
    private static ClientLevel level;
    private static boolean active;
    private static long changed;
    private static float from;

    private MistView() {}

    public static void clear() { level = null; active = false; from = 0; }

    public static void set(ClientLevel world, boolean on) {
        if (world != level) clear();
        if (world == null || active == on) return;
        from = level == null ? 0 : amount(world.getGameTime());
        changed = world.getGameTime();
        level = world;
        active = on;
    }

    private static float amount(long now) {
        float progress = Math.clamp((now - changed) / 20f, 0f, 1f);
        return from + ((active ? 1 : 0) - from) * progress;
    }

    public static float distance(ClientLevel world, float normal) {
        if (level == null) return normal;
        if (world != level || world.getGameTime() - changed > 3000) { clear(); return normal; }
        float weight = amount(world.getGameTime());
        if (!active && weight == 0) clear();
        return normal - Math.max(0, normal - 2 * 16) * weight;
    }
}
