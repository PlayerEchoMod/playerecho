package io.github.noncontextual.playerecho.brain.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 喷隐身合用一瓶（design/stance_v3.md §5，AI 助手代定）：下令时按位置把这一批兵分团（团内两两 ≤ RADIUS 格、同一维度），每团只由一名有药的兵扔
 * （离团心最近的，扔脚下），团里其他兵这一单算完成、不扔；单独一名的兵按自己的习惯 splash.aim 扔。纯函数，按名字排序后贪心成团，同一批输入结果固定
 */
public final class SplashClusters {
    private SplashClusters() {}

    /** 团内两两最远（格）：喷溅药水满效半径 4 格内都中，留 1 格余量 */
    public static final double RADIUS = 3;

    /** 这一单里兵的角色：单独（按习惯上 / 下）、团里扔的那名（脚下）、团里不扔的 */
    public enum Role { SOLO, FEET, SKIP }

    /** 一名兵此刻的事实：名字、维度、位置、背包里有没有隐身喷溅药 */
    public record Member(String name, String world, double x, double y, double z, boolean potion) {
        double dist(Member o) {
            double dx = x - o.x, dy = y - o.y, dz = z - o.z;
            return Math.sqrt(dx * dx + dy * dy + dz * dz);
        }
    }

    /** 分团并定角色；返回名字 → 角色（顺序 = 按名字） */
    public static Map<String, Role> assign(List<Member> members, double radius) {
        List<Member> rest = new ArrayList<>(members);
        rest.sort(Comparator.comparing(Member::name));
        Map<String, Role> out = new LinkedHashMap<>();
        while (!rest.isEmpty()) {
            List<Member> group = new ArrayList<>();
            group.add(rest.removeFirst());
            for (var it = rest.iterator(); it.hasNext(); ) {
                Member m = it.next();
                if (!m.world().equals(group.getFirst().world())) continue;
                boolean close = true;
                for (Member g : group) if (m.dist(g) > radius) { close = false; break; }
                if (close) {
                    group.add(m);
                    it.remove();
                }
            }
            if (group.size() == 1) {
                out.put(group.getFirst().name(), Role.SOLO);
                continue;
            }
            double cx = 0, cy = 0, cz = 0;
            for (Member g : group) { cx += g.x(); cy += g.y(); cz += g.z(); }
            cx /= group.size(); cy /= group.size(); cz /= group.size();
            Member thrower = null;
            double best = Double.MAX_VALUE;
            for (Member g : group) {
                if (!g.potion()) continue;
                double d = Math.hypot(Math.hypot(g.x() - cx, g.y() - cy), g.z() - cz);
                if (d < best) { best = d; thrower = g; }
            }
            for (Member g : group) out.put(g.name(), g == thrower ? Role.FEET : Role.SKIP);
        }
        return out;
    }
}
