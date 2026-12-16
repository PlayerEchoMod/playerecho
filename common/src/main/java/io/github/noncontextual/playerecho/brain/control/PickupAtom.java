package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.core.AtomResult;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;

/**
 * 原子 pickup（first_principles_1104 S3-2 D6，atoms_framework §2 / §3）：走到一个掉落物的实际位置，让原版把它收进背包。
 * <ul>
 * <li>执行：每 tick 给出要去的位置（物品此刻的位置；暂时看不见时用最后看到的位置，最多 lostGrace tick），怎么走由提交方定。</li>
 * <li>前提：物品还看得见（或在 lostGrace 内）、背包还塞得下（ItemView.room &gt; 0）；不成立 → PREMISE_LOST（"gone" / "full"）。背包满由提交方先 drop。</li>
 * <li>效果：背包里这一种类的总数比开始时多 → DONE。</li>
 * <li>失败：patience tick 内没捡到 → FAILED("timeout")；提交方据此把这个物品记进失败记忆，到期前不再原样重试。</li>
 * </ul>
 */
public final class PickupAtom {
    private final int itemId;
    private final String kind;
    private final int patience, lostGrace;
    private final AtomResult.Listener listener;
    private long started = Long.MIN_VALUE, seenAt;
    private int before;
    private Vec3 at;
    private AtomResult result;

    public PickupAtom(int itemId, String kind, int patience, int lostGrace, AtomResult.Listener listener) {
        this.itemId = itemId;
        this.kind = kind;
        this.patience = patience;
        this.lostGrace = lostGrace;
        this.listener = listener == null ? AtomResult.Listener.NONE : listener;
    }

    public int itemId() {
        return itemId;
    }

    /** null = 还没结束 */
    public AtomResult result() {
        return result;
    }

    /** 本 tick 要走去的位置；null = 已结束 */
    public Vec3 tick(Snapshot s) {
        if (result != null) return null;
        if (started == Long.MIN_VALUE) {
            started = seenAt = s.tick;
            before = s.inv.kindCount(kind);
        }
        if (s.inv.kindCount(kind) > before) return end(AtomResult.DONE);
        Snapshot.ItemView v = null;
        for (Snapshot.ItemView it : s.items) if (it.id == itemId) v = it;
        if (v != null) {
            if (v.room <= 0) return end(AtomResult.premiseLost("full"));
            at = v.pos;
            seenAt = s.tick;
        } else if (at == null || s.tick - seenAt > lostGrace) {
            return end(AtomResult.premiseLost("gone"));
        }
        if (s.tick - started > patience) return end(AtomResult.failed("timeout"));
        return at;
    }

    private Vec3 end(AtomResult r) {
        result = r;
        listener.finished(r);
        return null;
    }
}
