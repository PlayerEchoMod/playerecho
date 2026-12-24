package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;

/**
 * 主手举盾（design/shield_axe_093.md F7 的做法，抽出来给防爆用，design/blast_defence.md §6）：同一 tick 选盾格 + 按右键（输入层先选格后右键），
 * 记下举盾前选着的格；威胁结束（{@link #release}）后再多举 AFTER tick，然后切回原格（切到为止，最多 3 tick）；举盾时选着的就是盾格的只松右键。
 */
final class MainHandShield {
    /** 默认收尾时长。 */
    static final int AFTER = 4;

    private boolean up;
    private int home = -1;
    private long offAt = Long.MAX_VALUE;

    /** 这一 tick 主手举盾（slot = 快捷栏的盾格）：带选格与右键的一捆（REFLEX、subPriority 1、minHold）；调用方再往里放视角 */
    Intent hold(Snapshot s, SkillRun run, int slot) {
        if (!up) {
            up = true;
            home = s.inv.selected == slot ? -1 : s.inv.selected;
        }
        offAt = Long.MAX_VALUE;
        Intent it = Intent.of(run).band(Band.REFLEX).subPriority(1).put(Channel.HOTBAR, new HotbarSlot(slot)).put(Channel.MOUSE_R, Button.HOLD);
        it.minHold = true;
        return it;
    }

    /** 威胁结束（或改主意不举了）：从这一 tick 起算收尾 */
    boolean up() { return up; }

    void release(long now) {
        release(now, AFTER);
    }

    void release(long now, int after) {
        if (up && offAt == Long.MAX_VALUE) offAt = now + after;
    }

    /** 立刻收尾（不再多举）：盾没了 / 进了冷却 */
    void drop(long now) {
        if (up) offAt = now;
    }

    private void clear() {
        up = false;
        home = -1;
        offAt = Long.MAX_VALUE;
    }

    /** 收尾：没举过什么都不做；举着时（没 release）也不做 */
    void tail(Snapshot s, SkillRun run, IntentSink out, long now) {
        if (!up || offAt == Long.MAX_VALUE) return;
        int slot = s.inv.slotOf(ItemIds.SHIELD);
        // MC1223
        if (slot != s.inv.selected) {
            clear();
            return;
        }
        if (now < offAt && slot >= 0 && slot <= 8 && !s.self.itemCooldowns.containsKey(ItemIds.SHIELD)) {
            Intent it = Intent.of(run).band(Band.REFLEX).subPriority(1).put(Channel.HOTBAR, new HotbarSlot(slot)).put(Channel.MOUSE_R, Button.HOLD);
            it.minHold = true;
            out.submit(it);
            return;
        }
        long since = now - offAt;
        if (home < 0 || s.inv.selected == home || since > 3) {
            if (home < 0) out.submit(Intent.of(run).band(Band.REFLEX).subPriority(-1).put(Channel.MOUSE_R, Button.RELEASE));
            clear();
            return;
        }
        out.submit(Intent.of(run).band(Band.REFLEX).subPriority(-1).put(Channel.HOTBAR, new HotbarSlot(home)).put(Channel.MOUSE_R, Button.RELEASE));
    }
}
