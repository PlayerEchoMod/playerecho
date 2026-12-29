package io.github.noncontextual.playerecho.brain.core;

/**
 * 一组动作的失败冷却，每兵一份：刚失败过的按失败记忆的重试把握（backoff_audit_1207 §6.7 a8），把握低于代价 = 冷却中，
 * 过了冷却仍按把握打折（{@link #odds}）。
 */
public final class Selector {
    /**
     * fails = 兵的统一失败记忆（null = 用本实例自带的一份，单测）；premise = 按技能键给这一刻的前提签名；
     * cost = 按技能键给尝试代价 ÷ 成功价值（AtomFailMemory.cost）
     */
    public record Retry(AtomFailMemory fails, java.util.function.ToLongFunction<String> premise, java.util.function.ToDoubleFunction<String> cost) {}

    private final AtomFailMemory own = new AtomFailMemory();
    private Retry retry = new Retry(null, k -> 0, k -> AtomFailMemory.RETRY_COST);

    /** 这一 tick 的失败记忆接入；之后的 failed / cooling / odds 都按它 */
    public Selector bind(Retry r) {
        retry = r;
        return this;
    }

    private AtomFailMemory mem() {
        return retry.fails() == null ? own : retry.fails();
    }

    /** 技能 FAILURE（§6.7 a8，原 [X5] 门控 cooldown tick）：按这一刻的前提记一次失败，half = 半衰期；half ≤ 0 = 不记（同 tick 可重开，AC-C6-9） */
    public void failed(String key, long tick, int half) {
        if (half <= 0) return;
        mem().record(AtomFailMemory.Kind.SKILL, AtomFailMemory.key(key), retry.premise().applyAsLong(key), (int) tick, half);
    }

    /** 前提没变、重试把握还低于 cost */
    public boolean cooling(String key, long tick) {
        return odds(key, tick) < retry.cost().applyAsDouble(key);
    }

    /** 重试把握（§6.1）：没失败过 / 前提变了 = 1 */
    public double odds(String key, long tick) {
        return mem().odds(AtomFailMemory.Kind.SKILL, AtomFailMemory.key(key), retry.premise().applyAsLong(key), (int) tick);
    }
}
