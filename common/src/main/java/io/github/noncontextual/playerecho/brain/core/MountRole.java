package io.github.noncontextual.playerecho.brain.core;

import java.util.EnumSet;
import java.util.Set;

/**
 * 挂载的角色（brain_model §9 N1、§10 N2 实施细则）：NEED 类服务一个或几个需要（11-05 晚：N3 §2.1 的「只服务一个」过严，与 brain_model §5「回血：无空档拉开」冲突，AC-PE-2 实测 [need-u]；改为候选可跨需要、每次运行只为一个；门控开时不服务当前需要就不跑）；
 * REFLEX / CARRIER / BACKGROUND / POSTURE（姿态 / 维持，与当前需要并行）/ CONSTRAINT（约束，只做过滤、不占需要）常驻
 */
public record MountRole(Kind kind, Set<Need> needs) {
    public enum Kind { NEED, REFLEX, CARRIER, BACKGROUND, POSTURE, CONSTRAINT }

    public static final MountRole REFLEX = new MountRole(Kind.REFLEX, Set.of());
    public static final MountRole CARRIER = new MountRole(Kind.CARRIER, Set.of());
    public static final MountRole BACKGROUND = new MountRole(Kind.BACKGROUND, Set.of());
    public static final MountRole POSTURE = new MountRole(Kind.POSTURE, Set.of());
    public static final MountRole CONSTRAINT = new MountRole(Kind.CONSTRAINT, Set.of());

    public MountRole {
        needs = needs.isEmpty() ? Set.of() : java.util.Collections.unmodifiableSet(EnumSet.copyOf(needs));
        if (kind == Kind.NEED && needs.isEmpty()) throw new IllegalArgumentException("NEED role must serve at least one need");
        if (kind != Kind.NEED && !needs.isEmpty()) throw new IllegalArgumentException(kind + " role with needs");
    }

    /** 一个做法可以进几个需要的候选集（v3.1 I3：每次运行开始时只为一个需要）；例：珍珠逃生 = 避险 + 回血里的「拉开再吃」（brain_model §5） */
    public static MountRole need(Need first, Need... rest) {
        return new MountRole(Kind.NEED, EnumSet.of(first, rest));
    }

    public boolean serves(Need n) {
        return needs.contains(n);
    }

    @Override
    public String toString() {
        return kind == Kind.NEED ? "NEED" + needs : kind.name();
    }
}
