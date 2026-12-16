package io.github.noncontextual.playerecho.brain.skill.ranged;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ProfParams;

/**
 * 对着举起的盾不射（0.9.3 F1，design/shield_axe_093.md F1，11-11 修订）：盾不禁止开拉，只禁止对着它放。弓、弩各持一份，
 * 盾挡不挡由 {@link io.github.noncontextual.playerecho.brain.core.ShieldFront#raisedAt} 判。
 * <ul>
 * <li>开不开拉（{@link #blocksStart}）：盾正对自己举着时，近（到目标 ≤ shieldDrawRange）或在这名目标的退避期里不开拉 / 不上弦；远处照常预拉。</li>
 * <li>放不放（{@link #ready}，拉满对准 / 弩已上弦且在射击窗口时）：盾正对着举着就拿住，第一次拿住时抽本发的 shieldHold，拿满盾还举着 → AWAY
 *   （弓收起不射、弩改近战保持上弦），同时对这名目标退避 shieldHold 那么多 tick；盾放下（或本发从没被挡过）后等本发抽到的 shieldReact 放。</li>
 * </ul>
 * 只在真的被盾挡住时才抽数（平时不动本兵的随机流）；分布在档表（skills/bowShot.json 的 shieldHold / shieldReact / shieldDrawRange，弩经 crossbowVolley.json 的 inherit 读同一档）
 */
public final class ShieldHold {
    public enum Verdict { FIRE, HOLD, AWAY }

    private static final long NONE = Long.MIN_VALUE;
    private long heldAt = NONE, droppedAt = NONE, backoffUntil = NONE;
    private int limit, react, target = Integer.MIN_VALUE, backoffTarget = Integer.MIN_VALUE;
    private boolean away;

    /** 盾正对自己举着（shielded）时这一发不开始：到目标 dist ≤ shieldDrawRange，或上一发对这名目标拿满收起后的退避期里 */
    public boolean blocksStart(long tick, int targetId, boolean shielded, double dist, ProfParams p) {
        if (!shielded) return false;
        if (p == null) p = ContentRegistry.get().skill("bowShot").tier("3");
        if (dist <= p.need("shieldDrawRange")) return true;
        return targetId == backoffTarget && tick < backoffUntil;
    }

    /** 这一发此刻可以放了：盾正对自己举着（shielded）时拿住，拿满本发的 shieldHold 收起并退避；放下后等 shieldReact 再放 */
    public Verdict ready(long tick, int targetId, boolean shielded, ProfParams p, Rng rng) {
        if (targetId != target) {
            reset();
            target = targetId;
        }
        if (shielded) {
            droppedAt = NONE;
            if (heldAt == NONE) {
                heldAt = tick;
                limit = draw(p, "shieldHold", rng);
            }
            if (tick - heldAt < limit) return Verdict.HOLD;
            if (!away) {
                away = true;
                backoffTarget = targetId;
                backoffUntil = tick + limit;
            }
            return Verdict.AWAY;
        }
        if (heldAt == NONE) return Verdict.FIRE;
        if (droppedAt == NONE) {
            droppedAt = tick;
            react = draw(p, "shieldReact", rng);
        }
        return tick - droppedAt >= react ? Verdict.FIRE : Verdict.HOLD;
    }

    /** 这一发结束（射出 / 收弓 / 弩空了）；退避不清 */
    public void reset() {
        heldAt = droppedAt = NONE;
        target = Integer.MIN_VALUE;
        away = false;
    }

    /** 本档的整数 tick；档表没写（共用段、测试桩）为 0：不拿住、看见放下当 tick 就放 */
    private static int draw(ProfParams p, String key, Rng rng) {
        if (p == null) return 0;
        try {
            return (int) Math.max(0, Math.round(p.dist(key).sample(rng)));
        } catch (IllegalArgumentException missing) {
            return 0;
        }
    }
}
