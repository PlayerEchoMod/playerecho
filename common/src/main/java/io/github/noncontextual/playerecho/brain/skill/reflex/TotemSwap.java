package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;

/** TOTEMWINDOW1228 */
public final class TotemSwap extends Reflex {
    /** 往下掉、着地会摔死时先把图腾换上 */
    public static boolean ON_FALL = true;

    private final OffhandSwap swap;
    private boolean swapping;
    private long lastTick = Long.MIN_VALUE / 2;

    public TotemSwap(OffhandSwap swap) {
        this.swap = swap;
    }

    @Override
    public String id() {
        return "totemSwap";
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        swap.watch(c);
        // 仪态管着副手（stance_v3 §4，打起来也照设定）：不垫图腾（作者 11-07「不留」）
        if (s.offHeld()) {
            swap.claimed = swapping = false;
            swap.reset();
            lastTick = s.tick;
            return Status.RUNNING;
        }
        boolean off = ItemIds.TOTEM.equals(s.inv.offhand);
        // 坠落（TotemDemand.fallHit）：带锤的兵不算——它们的俯冲砸击本来就是从高处往下掉，落地由风弹 / 砸中免摔
        // 先用失足下落的落地伤害预测（已摔距离 + 离地高度，落点是水为 0；DescendView）：一开始掉就知道会摔多重，不用等摔够了才换；
        // 这一 tick 没算预测时退回「现在着地会掉多少」
        float fall = !ON_FALL || s.mace.mace >= 0 ? 0
                : s.descend.probed ? (s.descend.falling ? (float) s.descend.fallDamage : 0)
                : TotemDemand.fallHit(s.self.onGround, s.self.gliding, s.self.inWater, s.self.climbing, s.self.vehicle, s.self.fallDistance);
        int slot = DefenceHands.slot(s);
        boolean want = swap.claimed && swap.fetching() != null && !swap.fetching().finished()
                || TotemDemand.wants(s, fall, swap.protectionIn(s, slot), c.habit);
        swap.claimed = want && (off || slot >= 0 || s.inv.where(ItemIds.TOTEM).pack() && !swap.refilling(s.tick) || swap.fetching() != null);
        lastTick = s.tick;
        if (want && off) swap.reset();
        else if (swap.claimed) swap.step(c, ItemIds.TOTEM, slot, r, r.band(), true, out);
        swapping = swap.claimed && !off && !swap.cooling(s.tick);
        return Status.RUNNING;
    }

    /** 这一 tick（或上一 tick）在把图腾换到副手（要图腾、副手还不是、快捷栏或背包主区有）；打断表用（X1 第 5 步） */
    public boolean swapping(long tick) {
        return swapping && tick - lastTick <= 1;
    }

    /** 图腾占着副手（要图腾，且身上还有）：别的事不来换副手 */
    public boolean claims(long tick) {
        return swap.claimed && tick - lastTick <= 1;
    }

    @Override
    void onDenied(Intent i) {
        swap.denied(i);
    }
}
