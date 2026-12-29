package io.github.noncontextual.playerecho.brain.skill;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.ItemUse;
import io.github.noncontextual.playerecho.brain.core.UseAtom;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Snapshot;

/**
 * 主手举盾（design/shield_axe_093.md F7 的做法，抽出来给防爆用，design/blast_defence.md §6）：同一 tick 选盾格 + 按右键（输入层先选格后右键），
 * 记下举盾前选着的格；威胁结束（{@link #release}）后再多举 AFTER tick，然后切回原格（切到为止，最多 3 tick）；举盾时选着的就是盾格的只松右键。
 */
public final class MainHandShield {
    /** 默认收尾时长。 */
    public static final int AFTER = 4;

    private boolean up;
    private int home = -1;
    private long offAt = Long.MAX_VALUE;

    /** 这一 tick 主手举盾（slot = 快捷栏的盾格）：带选格与右键的一捆（REFLEX、subPriority 1、minHold）；调用方再往里放视角 */
    public Intent hold(Snapshot s, SkillRun run, int slot) {
        if (!up) {
            up = true;
            home = s.inv.selected == slot ? -1 : s.inv.selected;
        }
        offAt = Long.MAX_VALUE;
        return raise(run, slot);
    }

    /** SHIELD1226 */
    public static Intent offhand(Snapshot s, SkillRun run, boolean keepHand) {
        if (keepHand) {
            // LATEGUARD1228
            Intent it = raise(run, -1);
            int slot = s.inv.selected;
            if (slot >= 0 && slot < s.inv.hotbarItems.length && ItemIds.TOTEM.equals(s.inv.hotbarItems[slot])) it.keepSelection();
            return it;
        }
        Intent it = ItemUse.offhandShield(s, run).band(Band.REFLEX).subPriority(1);
        it.minHold = true;
        return it;
    }

    private static Intent raise(SkillRun run, int slot) {
        Intent it = UseAtom.hold(run).band(Band.REFLEX).subPriority(1);
        it.minHold = true;
        if (slot >= 0) it.select(slot);
        return it;
    }

    /** 威胁结束（或改主意不举了）：从这一 tick 起算收尾 */
    public boolean up() { return up; }

    public void release(long now) {
        release(now, AFTER);
    }

    public void release(long now, int after) {
        if (up && offAt == Long.MAX_VALUE) offAt = now + after;
    }

    /** 立刻收尾（不再多举）：盾没了 / 进了冷却 */
    public void drop(long now) {
        if (up && now < offAt) offAt = now;
    }

    private void clear() {
        up = false;
        home = -1;
        offAt = Long.MAX_VALUE;
    }

    /** 收尾：没举过什么都不做；举着时（没 release）也不做 */
    public void tail(Snapshot s, SkillRun run, IntentSink out, long now) {
        if (!up || offAt == Long.MAX_VALUE) return;
        int slot = s.inv.slotOf(ItemIds.SHIELD);
        // MC1223
        if (slot != s.inv.selected || (s.parallel != null || s.self.usingItem) && !ItemUse.raising(s.self)) {
            clear();
            return;
        }
        if (now < offAt && slot >= 0 && ItemUse.shieldSlot(s) == slot) {
            out.submit(raise(run, slot));
            return;
        }
        long since = now - offAt;
        if (home < 0 || s.inv.selected == home || since > 3) {
            if (home < 0) out.submit(UseAtom.release(run).band(Band.REFLEX).subPriority(-1));
            clear();
            return;
        }
        out.submit(UseAtom.release(run).band(Band.REFLEX).subPriority(-1).select(home));
    }
}
