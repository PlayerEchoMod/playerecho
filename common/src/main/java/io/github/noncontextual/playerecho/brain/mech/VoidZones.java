package io.github.noncontextual.playerecho.brain.mech;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import net.minecraft.world.level.Level;

/**
 * 虚空的"世界底部"（AC-END-1）：脚低于它就算掉进虚空。正式服恒为 world.getBottomY()；测试世界做不出真虚空，
 * GameTest 在自己的水平范围里登记一个更高的底部（坑底以上），那片范围里底部以下的地面也一律当没有（与真虚空上方 groundY = NaN 一致）。
 */
public final class VoidZones {
    /** expires = 世界时间（World.getTime）过了它就作废：测试超时没走到 remove 时不留给后面放在同一位置的测试 */
    public record Zone(Level world, double minX, double minZ, double maxX, double maxZ, double bottom, long expires) {}

    private static final List<Zone> ZONES = new CopyOnWriteArrayList<>();

    private VoidZones() {}

    public static Zone add(Level w, double minX, double minZ, double maxX, double maxZ, double bottom, long lifeTicks) {
        Zone z = new Zone(w, minX, minZ, maxX, maxZ, bottom, w.getGameTime() + lifeTicks);
        ZONES.add(z);
        return z;
    }

    public static void remove(Zone z) {
        ZONES.remove(z);
    }

    /** 掉到这个高度就死（原版 Entity.attemptTickInVoid：底部 − 64）；测试范围里就是登记的底部（测试在那儿判失败） */
    public static double death(Level w, double x, double z) {
        double b = bottom(w, x, z);
        return b > w.getMinY() ? b : w.getMinY() - 64;
    }

    public static double bottom(Level w, double x, double z) {
        double b = w.getMinY();
        if (ZONES.isEmpty()) return b;
        ZONES.removeIf(q -> q.world.getGameTime() > q.expires);
        for (Zone q : ZONES)
            if (q.world == w && x >= q.minX && x <= q.maxX && z >= q.minZ && z <= q.maxZ) b = Math.max(b, q.bottom);
        return b;
    }

    /** 停服清（RuntimeState，AG1128 R6 S-T1） */
    public static void clear() {
        ZONES.clear();
    }
}
