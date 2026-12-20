package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;

/**
 * 残血换图腾（docs/SKILLS.md §5.2 REFLEX，§3.7.4）：血量（含吸收）≤ max(totemAt, 最近单下最大掉血) 要图腾，两项都是兵自己感知得到的
 * （HUD 血条、刚挨那一下掉了多少），不读"这一下会不会致命"；totemAt 是每兵习惯 offhand.totemAt（没有时用 共用段 lethalFloor 6）。
 * 图腾已在副手时保持到血量回到 max(safeFloor, 那个值 + safeMargin)。快捷栏的数字键选中再按 F；只在背包主区的反应数完后取物直接进副手
 * （hotbar_v2 §2，作者 11-06「图腾在背包里也能放副手」）。反应倒计时在 OffhandSwap（B1a 起抽本兵的 r_judge）。
 */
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
        // 仪态管着副手（stance_v3 §4，打起来也照设定）：不垫图腾（作者 11-07「不留」）
        if (s.offHeld()) {
            swap.claimed = swapping = false;
            swap.reset();
            lastTick = s.tick;
            return Status.RUNNING;
        }
        // 与旧代码同为 float 运算，阈值边界逐位相同
        float hp = s.self.hp + s.self.absorption;
        boolean off = ItemIds.TOTEM.equals(s.inv.offhand);
        // 坠落（TotemDemand.fallHit）：带锤的兵不算——它们的俯冲砸击本来就是从高处往下掉，落地由风弹 / 砸中免摔
        // 先用失足下落的落地伤害预测（已摔距离 + 离地高度，落点是水为 0；DescendView）：一开始掉就知道会摔多重，不用等摔够了才换；
        // 这一 tick 没算预测时退回「现在着地会掉多少」
        float fall = !ON_FALL || s.mace.mace >= 0 ? 0
                : s.descend.probed ? (s.descend.falling && !s.descend.explosionLift ? (float) s.descend.fallDamage : 0)
                : TotemDemand.fallHit(s.self.onGround, s.self.gliding, s.self.inWater, s.self.climbing, s.self.vehicle, s.self.fallDistance);
        boolean want = TotemDemand.wants(hp, Math.max(s.self.maxHit, fall), off, c.prof, c.habit);
        int slot = s.inv.slotOf(ItemIds.TOTEM);
        swap.claimed = want && (off || slot >= 0 || s.inv.where(ItemIds.TOTEM).pack() || swap.fetching() != null);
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

    @Override
    void onDenied(Intent i) {
        swap.denied(i);
    }
}
