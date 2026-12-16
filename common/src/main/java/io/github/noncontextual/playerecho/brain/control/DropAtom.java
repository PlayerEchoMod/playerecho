package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.AtomResult;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.DropKey;
import io.github.noncontextual.playerecho.brain.core.InvOp;
import io.github.noncontextual.playerecho.brain.core.InvTxn;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;

import java.util.HashSet;
import java.util.Set;

/**
 * 原子 drop（first_principles_1104 S3-2 D6，atoms_framework §2 / §3）：把背包某一格整组丢出去。
 * <ul>
 * <li>执行：快捷栏格（0–8）= 数字键选格 + 同一 tick Ctrl-Q（{@link DropKey}）；背包格（9–35）= 打开背包、鼠标停在格上 Ctrl-Q（InvTxn + InvOp.THROW）。只按一次。</li>
 * <li>前提（按之前查）：那一格还是要丢的那种东西、光标空、没开着别的界面；不成立 → PREMISE_LOST。</li>
 * <li>效果：那一格少了，且身边 EFFECT_RADIUS 格内出现了一个按之前没见过的同种类掉落物 → DONE。</li>
 * <li>失败：背包事务失败照转；patience tick 内没看到效果 → FAILED。</li>
 * </ul>
 * 提交方每 tick 调 {@link #tick} 一次，把返回值（非 null 时）放进 HOTBAR 通道。
 */
public final class DropAtom {
    /** 掉落物出现在身边多远内算是我丢的（格；原版丢出的东西初速约 0.3 格 / tick） */
    static final double EFFECT_RADIUS = 4;
    /** 转到 prefer 瞄点的 tick 数（视线跟上再按） */
    static final int PREFER_TURN = 3;

    private final int slot;
    private final String kind;
    private final int patience;
    private final AtomResult.Listener listener;
    private final Set<Integer> before = new HashSet<>();
    private long pressedAt = Long.MIN_VALUE;
    private int countBefore, turnTicks;
    private Aim turnAim;
    /** SA1210 §1：身前没有队友时也先转到这个瞄点再丢（补给腾格背离箱子）；null = 照旧 */
    private Aim prefer;
    private InvTxn txn;
    private AtomResult result;

    public DropAtom(int slot, String kind, int patience, AtomResult.Listener listener) {
        this.slot = slot;
        this.kind = kind;
        this.patience = patience;
        this.listener = listener == null ? AtomResult.Listener.NONE : listener;
    }

    public DropAtom prefer(Aim aim) {
        prefer = aim;
        return this;
    }

    /** null = 还没结束 */
    public AtomResult result() {
        return result;
    }

    /** 丢物前避开前方队友的转向目标；null = 前方无队友或已开丢 */
    public Aim aim() {
        return turnAim;
    }

    /** 前方 4.5 格 ±70° 扇形内有队友时，算出背离队友群的外侧低头瞄点（防止丢物直接塞进队友背包；0 世界读写，C2/C4） */
    public static Aim safeAim(Snapshot s) {
        if (s == null || s.mace == null || s.mace.allies().isEmpty()) return null;
        var allies = s.mace.allies();
        Vec3 fwd = Ballistics.direction(s.self.yaw, 0);
        boolean blocked = false;
        double ax = 0, az = 0;
        for (int i = 0, n = allies.size(); i < n; i++) {
            Vec3 a = allies.get(i);
            double dx = a.x() - s.self.pos.x(), dz = a.z() - s.self.pos.z();
            double d = Math.hypot(dx, dz);
            if (d > 4.5 || d < 1e-4) continue;
            double cos = (dx * fwd.x() + dz * fwd.z()) / d;
            if (cos > 0.35) blocked = true;
            double w = 1.0 / Math.max(0.5, d);
            ax -= (dx / d) * w;
            az -= (dz / d) * w;
        }
        if (!blocked) return null;
        double len = Math.hypot(ax, az);
        if (len < 1e-3) {
            // 四周被队友包围时默认向右侧偏转 90° 低头丢到脚边空地
            ax = -fwd.z();
            az = fwd.x();
            len = Math.max(1e-3, Math.hypot(ax, az));
        }
        Vec3 spot = s.self.eye.add(new Vec3((ax / len) * 2.5, -1.0, (az / len) * 2.5));
        return Aim.steady(spot);
    }

    /** 本 tick 要放进 HOTBAR 的值；null = 本 tick 不按（在转向避让队友、已按过在等效果，或已结束） */
    public Object tick(Snapshot s) {
        if (result != null) { turnAim = null; return null; }
        if (pressedAt == Long.MIN_VALUE) {
            if (slot < 0 || slot >= 36 || kind == null || !kind.equals(s.inv.mainKinds[slot]) || s.inv.mainCounts[slot] <= 0) return end(AtomResult.premiseLost("slot"));
            if (!s.inv.cursorEmpty) return end(AtomResult.premiseLost("cursor"));
            if (s.descend.screenOpen) return end(AtomResult.premiseLost("menu"));
            if (turnTicks < 6) {
                turnAim = safeAim(s);
                if (turnAim == null && prefer != null && turnTicks < PREFER_TURN) turnAim = prefer;
                if (turnAim != null) {
                    turnTicks++;
                    return null;
                }
            }
            turnAim = null;
            for (Snapshot.ItemView v : s.items) before.add(v.id);
            countBefore = s.inv.mainCounts[slot];
            pressedAt = s.tick;
            if (slot < 9) return new DropKey(slot);
            txn = InvTxn.player(InvOp.throwStack(slot));
            return txn;
        }
        if (txn != null && txn.finished() && !txn.result().done()) return end(txn.result());
        boolean less = s.inv.mainCounts[slot] < countBefore || !kind.equals(s.inv.mainKinds[slot]);
        if (less && appeared(s)) return end(AtomResult.DONE);
        if (s.tick - pressedAt > patience) return end(AtomResult.failed(less ? "noItemSeen" : "noEffect"));
        // 背包事务跨 tick（低档 stepGap > 0）时每 tick 重交占住通道
        return txn != null && !txn.finished() ? txn : null;
    }

    private boolean appeared(Snapshot s) {
        for (Snapshot.ItemView v : s.items)
            if (!before.contains(v.id) && kind.equals(v.kind) && v.pos.sub(s.self.pos).length() <= EFFECT_RADIUS) return true;
        return false;
    }

    private Object end(AtomResult r) {
        result = r;
        listener.finished(r);
        return null;
    }
}
