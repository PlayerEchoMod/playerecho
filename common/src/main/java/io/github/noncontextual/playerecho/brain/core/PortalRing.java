package io.github.noncontextual.playerecho.brain.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.IntPredicate;

/**
 * 门边作战平台（design/end_campaign.md §2.6）：返回门基岩碗外沿一圈的站立面。格 (dx, dz) 相对中心柱那一列，离中心 r = hypot(dx, dz)；
 * 原版 EndPortalFeature 的碗底是 r &lt; 2.5、碗沿基岩是 2.5 ≤ r &lt; 3.5（与碗沿同一层），环 = 3.5 ≤ r ≤ OUTER（离中心 4–7 格，宽 4 层），
 * 按方位分 SEGMENTS 段弧。纯计算：格表、分段、每段宽度、打龙站位半径；共享分段表 {@link Table} 按到达先后发段。
 * "层"指同一层方块（碗沿那一层），solid = 那一格有方块、上面两格空着能站
 */
public final class PortalRing {
    public static final double RIM_IN = 2.5, INNER = 3.5, OUTER = 7.5;
    /** 段数（每段 45°）、验收的最小宽度（层）、环的层数 */
    public static final int SEGMENTS = 8, MIN_WIDTH = 3, WIDTH = 4;
    /** 打龙站位离站立面外沿至少这么远（格）；外沿还没搭出来时站位半径的下限（碗沿上）；龙冲撞那一侧收到的半径与半角（度） */
    public static final double EDGE_KEEP = 1, FLOOR_R = 3, PULL_R = 4.5, PULL_HALF = 60;

    /** 环上的格 {dx, dz}：按 r 从内往外，同 r 按方位 */
    public static final List<int[]> CELLS;
    /** 原版碗沿格，按 x、z 排序，入口距离相同时保持同一个选择。 */
    public static final List<int[]> RIM_CELLS;

    static {
        List<int[]> l = new ArrayList<>();
        int m = (int) Math.ceil(OUTER);
        for (int dx = -m; dx <= m; dx++) for (int dz = -m; dz <= m; dz++) if (inRing(dx, dz)) l.add(new int[]{dx, dz});
        l.sort((a, b) -> {
            int c = Double.compare(r(a[0], a[1]), r(b[0], b[1]));
            return c != 0 ? c : Double.compare(angle(a[0], a[1]), angle(b[0], b[1]));
        });
        CELLS = Collections.unmodifiableList(l);
        List<int[]> rim = new ArrayList<>();
        int n = (int) Math.ceil(INNER);
        for (int dx = -n; dx <= n; dx++) for (int dz = -n; dz <= n; dz++) if (rim(dx, dz)) rim.add(new int[]{dx, dz});
        RIM_CELLS = Collections.unmodifiableList(rim);
    }

    /** 这一层上某格能不能站（有方块、头上空着），坐标相对中心柱 */
    @FunctionalInterface
    public interface Solid {
        boolean at(int dx, int dz);
    }

    private PortalRing() {}

    public static double r(double dx, double dz) {
        return Math.hypot(dx, dz);
    }

    /** 方位角（度，[0, 360)，从 +x 往 +z 转） */
    public static double angle(double dx, double dz) {
        double a = Math.toDegrees(Math.atan2(dz, dx));
        return a < 0 ? a + 360 : a;
    }

    public static boolean inRing(int dx, int dz) {
        int r2 = dx * dx + dz * dz;
        return r2 >= INNER * INNER && r2 <= OUTER * OUTER;
    }

    /** 原版碗沿那一圈（与环同一层的基岩） */
    public static boolean rim(int dx, int dz) {
        int r2 = dx * dx + dz * dz;
        return r2 >= RIM_IN * RIM_IN && r2 < INNER * INNER;
    }

    private static boolean inPit(boolean onGround, Vec3 self, int floorY) {
        return onGround && Math.abs(self.y() - floorY) <= 0.1 && r(self.x(), self.z()) < RIM_IN;
    }

    /** 坑底走上已有碗沿；x/z 相对中心格，y 是世界脚高。只选可站格，实际可达性仍交给禁止挖放的寻路器。 */
    public static Vec3 rimEntry(boolean onGround, Vec3 self, int floorY, Solid solid) {
        if (!inPit(onGround, self, floorY)) return null;
        Vec3 best = null;
        double distance = Double.POSITIVE_INFINITY;
        for (int[] cell : RIM_CELLS) {
            if (!solid.at(cell[0], cell[1])) continue;
            double dx = cell[0] - self.x(), dz = cell[1] - self.z(), d = dx * dx + dz * dz;
            if (d < distance) {
                distance = d;
                best = new Vec3(cell[0], floorY + 1, cell[1]);
            }
        }
        return best;
    }

    /** 一次从坑底启动的步行过渡；离地不重选目标，真实上沿接地才交还建造。 */
    public static final class RimEntry<K> {
        private K identity;
        private Vec3 dest;
        private long last = Long.MIN_VALUE;

        public Vec3 step(long tick, K key, boolean walking, boolean onGround, Vec3 self, int floorY, Solid solid) {
            if (!walking || r(self.x(), self.z()) >= INNER || self.y() < floorY - 0.1 || self.y() > floorY + 1.6
                    || onGround && Math.abs(self.y() - (floorY + 1)) <= 0.6) {
                clear();
                return null;
            }
            if (dest != null && (!Objects.equals(identity, key) || tick < last || tick - last > 1)) clear();
            if (dest == null) {
                dest = rimEntry(onGround, self, floorY, solid);
                identity = key;
            } else if (!solid.at((int) dest.x(), (int) dest.z())) {
                clear();
                return null;
            }
            last = tick;
            return dest;
        }

        private void clear() {
            identity = null;
            dest = null;
        }
    }

    /** 每世界一份；同 tick 换 site 不续扫描额度，也不沿用另一处地形。 */
    public static final class RimCache<K> {
        private long at = Long.MIN_VALUE;
        private K site;
        private int floor;
        private final boolean[] solid = new boolean[49];

        public Vec3 entry(long tick, K key, boolean onGround, Vec3 self, int floorY, Solid probe) {
            if (!inPit(onGround, self, floorY)) return null;
            if (!refresh(tick, key, floorY, probe)) return null;
            return rimEntry(onGround, self, floorY, (x, z) -> solid[index(x, z)]);
        }

        public boolean supported(long tick, K key, int floorY, int x, int z, Solid probe) {
            return rim(x, z) && refresh(tick, key, floorY, probe) && solid[index(x, z)];
        }

        private boolean refresh(long tick, K key, int floorY, Solid probe) {
            if (at != tick) {
                at = tick;
                site = key;
                floor = floorY;
                for (int[] cell : RIM_CELLS) solid[index(cell[0], cell[1])] = probe.at(cell[0], cell[1]);
            } else if (!Objects.equals(site, key) || floor != floorY) return false;
            return true;
        }

        private static int index(int x, int z) {
            return (x + 3) * 7 + z + 3;
        }
    }

    public static int segment(double dx, double dz) {
        return Math.min(SEGMENTS - 1, (int) (angle(dx, dz) / (360.0 / SEGMENTS)));
    }

    /** 段 s 的中心方位（度） */
    public static double segmentAngle(int s) {
        return (s + 0.5) * 360.0 / SEGMENTS;
    }

    /** 段 s 搭出来的宽度（层）：r ≤ INNER + k 的这一段的环格全都能站的最大 k（0–WIDTH） */
    public static int segmentWidth(int s, Solid solid) {
        int k = WIDTH;
        for (int[] c : CELLS) {
            if (segment(c[0], c[1]) != s || solid.at(c[0], c[1])) continue;
            k = Math.min(k, (int) Math.floor(r(c[0], c[1]) - INNER));
        }
        return k;
    }

    /** 各段宽度里最大的 */
    public static int maxWidth(Solid solid) {
        int k = 0;
        for (int s = 0; s < SEGMENTS; s++) k = Math.max(k, segmentWidth(s, solid));
        return k;
    }

    /** 段 s 里还没搭上的环格数 */
    public static int missing(int s, Solid solid) {
        int n = 0;
        for (int[] c : CELLS) if (segment(c[0], c[1]) == s && !solid.at(c[0], c[1])) n++;
        return n;
    }

    /** 打龙站位的最大半径：离外沿 ≥ EDGE_KEEP，下限 FLOOR_R；pull = 龙从这一侧冲过来，再收到 PULL_R */
    public static double stanceRadius(double outer, boolean pull) {
        double r = Math.max(FLOOR_R, Math.min(outer, OUTER) - EDGE_KEEP);
        return pull ? Math.min(r, PULL_R) : r;
    }

    /** 想去的点 (dx, dz) 收进半径 maxR 内（同方位往里挪）；本来就在里面不动 */
    public static double[] clamp(double dx, double dz, double maxR) {
        double r = r(dx, dz);
        if (r <= maxR || r < 1e-9) return new double[]{dx, dz};
        return new double[]{dx / r * maxR, dz / r * maxR};
    }

    /**
     * 共享分段表（一个返回门一份）：兵到了门边按到达先后登记，第一名的方位当"进门方向"；段按离进门方向的方位差从近到远排，
     * 要活干的兵按这个顺序领第一个还有活、没人领着（或领的人 TTL tick 没续上）的段，一段同一时刻只给一名兵。
     * 自己领着的段还有活就一直是它的
     */
    public static final class Table {
        public static final int TTL = 40;
        private final Map<UUID, Integer> arrivals = new HashMap<>();
        private final UUID[] owner = new UUID[SEGMENTS];
        private final long[] beat = new long[SEGMENTS];
        private double entrance = Double.NaN;
        private int[] order;

        /** 登记到达（第一次才记），返回到达名次（0 起） */
        public int arrive(UUID id, double deg) {
            Integer k = arrivals.get(id);
            if (k != null) return k;
            if (arrivals.isEmpty()) {
                entrance = deg;
                order = null;
            }
            arrivals.put(id, arrivals.size());
            return arrivals.size() - 1;
        }

        /** 段的领取顺序：离进门方向近的先 */
        public int[] order() {
            if (order != null) return order;
            Integer[] s = new Integer[SEGMENTS];
            for (int i = 0; i < SEGMENTS; i++) s[i] = i;
            double e = Double.isNaN(entrance) ? 0 : entrance;
            Arrays.sort(s, (a, b) -> Double.compare(Angles.absDiffWithOffset(segmentAngle(a), e), Angles.absDiffWithOffset(segmentAngle(b), e)));
            order = new int[SEGMENTS];
            for (int i = 0; i < SEGMENTS; i++) order[i] = s[i];
            return order;
        }

        /** 这名兵此刻领着的段（没领或已过期为 −1） */
        public int held(UUID id, long now) {
            for (int s = 0; s < SEGMENTS; s++) if (id.equals(owner[s]) && now - beat[s] <= TTL) return s;
            return -1;
        }

        public UUID owner(int s, long now) {
            return owner[s] != null && now - beat[s] <= TTL ? owner[s] : null;
        }

        /** 领段：还领着、还有活就续上；否则放掉，按顺序领第一个有活、没人领的段。没有返回 −1 */
        public int claim(UUID id, long now, IntPredicate work) {
            int h = held(id, now);
            if (h >= 0 && work.test(h)) {
                beat[h] = now;
                return h;
            }
            release(id);
            for (int s : order()) {
                if (owner(s, now) != null || !work.test(s)) continue;
                owner[s] = id;
                beat[s] = now;
                return s;
            }
            return -1;
        }

        public void release(UUID id) {
            for (int s = 0; s < SEGMENTS; s++) if (id.equals(owner[s])) owner[s] = null;
        }
    }
}
