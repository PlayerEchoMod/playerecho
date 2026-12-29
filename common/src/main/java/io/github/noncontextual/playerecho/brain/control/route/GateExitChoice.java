package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.Vec3;

import java.util.List;

/**
 * 地狱门网络选出口（gate_network_1210 §2、§12.1 #4）：U(x) = −wd·d(x, 目标点) − wy·max(0, |dy| − FREE_DY) − wq·queue(x) − wr·risk(x) + ε。
 * 竖直高差另算一项：地面目标不该被送到高空的 TNT 浮空门；目标本身在高处时浮空门的 dy 小，照常可用。
 * queue 把同一批进门的人分到多扇门；ε 是每人每次的小扰动。纯函数，不读世界
 */
public final class GateExitChoice {
    private GateExitChoice() {}

    /** 高差在这么多格以内不额外罚（门底框、台阶的起伏） */
    public static final double FREE_DY = 4;
    /** 出口比目标高出这么多格以上 = 无飞行能力的兵下不来的浮空门，候选里先剔掉（全被剔掉时照旧全给） */
    public static final double MAX_RISE = 16;

    /** 一扇候选出口：id 由门网络给；queue = 最近从它出去的人数 + 已预约的人数；risk = 出口附近的已知威胁（tick 量纲） */
    public record Exit(long id, Vec3 at, double queue, double risk) {}

    /** 权重（每人从习惯分布抽，真人用阵营缺省）：wd 每格的代价，wy 超出 FREE_DY 的每格高差代价，wq 每个排队者的代价，wr 风险系数，noise ε 的幅度 */
    public record Weights(double wd, double wy, double wq, double wr, double noise) {
        public static final Weights DEFAULT = new Weights(1.0, 4.0, 6.0, 1.0, 2.0);
    }

    /** 出口到目标点的距离代价（含高差惩罚），选出口与排近门共用 */
    public static double reach(Vec3 at, Vec3 target, Weights w) {
        double dx = at.x() - target.x(), dy = at.y() - target.y(), dz = at.z() - target.z();
        return w.wd() * Math.sqrt(dx * dx + dy * dy + dz * dz) + w.wy() * Math.max(0, Math.abs(dy) - FREE_DY);
    }

    public static double utility(Exit x, Vec3 target, Weights w, double eps) {
        return -reach(x.at(), target, w) - w.wq() * x.queue() - w.wr() * x.risk() + w.noise() * eps;
    }

    /**
     * 效用最高的出口；候选为空返回 null（= 没有可达的门）。eps 由调用方按候选顺序给（每个 ∈ [−1, 1]，长度不足按 0），这样测试可复现
     */
    public static Exit choose(List<Exit> exits, Vec3 target, Weights w, double[] eps) {
        Exit best = null;
        double bu = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < exits.size(); i++) {
            Exit x = exits.get(i);
            double u = utility(x, target, w, eps != null && i < eps.length ? eps[i] : 0);
            if (u > bu) { bu = u; best = x; }
        }
        return best;
    }

    public static List<Exit> shortlist(List<Exit> exits, Vec3 target, int k) {
        return nearest(grounded(exits, target), target, k);
    }

    // GATEQUOTE1228
    public static Exit forecast(List<Exit> exits, List<Exit> near, Vec3 target, int k, long entrance) {
        for (Exit e : near) if (e.id() == entrance) {
            var others = new java.util.ArrayList<>(exits);
            others.remove(e);
            near = shortlist(others, target, k);
            break;
        }
        return choose(near, target, Weights.DEFAULT, null);
    }

    /** 候选：离目标最近（按 reach）的 k 扇（调用方再用 choose 选）。O(n log n)，n = 全服完好网络门数（≤ 上限 M） */
    public static List<Exit> nearest(List<Exit> all, Vec3 target, int k) {
        if (all.size() <= k) return all;
        java.util.ArrayList<Exit> out = new java.util.ArrayList<>(all);
        out.sort((a, b) -> Double.compare(reach(a.at(), target, Weights.DEFAULT), reach(b.at(), target, Weights.DEFAULT)));
        return List.copyOf(out.subList(0, k));
    }

    /** §12.1 #4：剔掉比目标高出 MAX_RISE 格以上的出口；剔完一扇不剩时原样返回（总比不传好，由 reach 的高差项排后） */
    public static List<Exit> grounded(List<Exit> all, Vec3 target) {
        java.util.ArrayList<Exit> out = new java.util.ArrayList<>(all.size());
        for (Exit x : all) if (x.at().y() - target.y() <= MAX_RISE) out.add(x);
        return out.isEmpty() ? all : out;
    }
}
