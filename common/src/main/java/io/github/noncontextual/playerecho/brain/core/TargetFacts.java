package io.github.noncontextual.playerecho.brain.core;

/**
 * 目标层本 tick 的结论（v3_contracts §1.1）：id = -1 无目标；scope = 生效约束名（none / follow / hold / defendOnly / air …）。
 * air = 当前目标对这名步兵是受限空中目标（GroundFirst，design/ground_first.md）：这时 defendOnly 也为真（不切到打、不追，进触及才还手）
 */
public record TargetFacts(int id, TargetSource source, boolean inScope, boolean defendOnly, String scope, boolean air) {
    public static final TargetFacts NONE = new TargetFacts(-1, TargetSource.NONE, true, false, "none");

    public TargetFacts(int id, TargetSource source, boolean inScope, boolean defendOnly, String scope) {
        this(id, source, inScope, defendOnly, scope, false);
    }
}
