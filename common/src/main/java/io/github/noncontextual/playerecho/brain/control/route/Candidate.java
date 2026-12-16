package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.Vec3;

/**
 * 一条候选：手段、落点 / 终点（via）、说明、几何量（各手段自己解释：跨度、高差、格数）、特征（解析估计）、状态。
 * 状态：NOT_EVALUATED = 只有解析估计；FEASIBLE / INFEASIBLE = 精确可行性（Means.verify）跑过，只对排序胜出者跑（§2.7 修订 M2）。
 */
public record Candidate(MeansKind kind, Vec3 via, String detail, double span, Features features, Status status) {
    public enum Status { NOT_EVALUATED, FEASIBLE, INFEASIBLE }

    public static Candidate of(MeansKind kind, Vec3 via, String detail, double span) {
        return new Candidate(kind, via, detail, span, null, Status.NOT_EVALUATED);
    }

    public Candidate with(Features f) {
        return new Candidate(kind, via, detail, span, f, f != null && !f.feasible() ? Status.INFEASIBLE : status);
    }

    public Candidate with(Status s) {
        return new Candidate(kind, via, detail, span, features, s);
    }

    public MeansFamily family() {
        return kind.family;
    }
}
