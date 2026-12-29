package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.core.Ceremony;
import io.github.noncontextual.playerecho.brain.core.InvOp;
import io.github.noncontextual.playerecho.brain.core.InvTxn;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.ItemValue;
import io.github.noncontextual.playerecho.brain.core.Snapshot;

/**
 * 旋风棒在玩家 2×2 背包合成格合成风弹（1 根旋风棒 → 4 颗风弹，纯原版点击序列，遵循 C21）：
 * <ul>
 * <li>风弹耗尽（0 颗）时，安全窗口内立刻合成 1 组；低余量（≤ {@link #WIND_LOW} 颗）且无需移动时顺手补满 1 组。</li>
 * <li>通过原版右键对半分（最多 2 次）精确送入 8–16 根旋风棒至 2×2 合成格（格 1），再 Shift+左键点产出格（格 0），
 *     单次产出严格 ≤ 64 颗（1 组），不占满背包、不留残料。</li>
 * </ul>
 */
public final class WindCraft {
    /** 战斗空档主动补合成的风弹阈值 */
    public static final int WIND_COMBAT_LOW = 8;
    /** 空闲时主动补合成的风弹阈值 */
    public static final int WIND_LOW = 16;
    /** 单次送入合成格的旋风棒上限（16 × 4 = 64 颗风弹 = 1 组） */
    static final int ROD_BATCH = 16;

    public record Plan(int invSlot, int rodCount, InvTxn txn) {
        int consumed() {
            if (rodCount <= ROD_BATCH) return rodCount;
            int half = (rodCount + 1) / 2;
            return half <= ROD_BATCH ? half : half / 2;
        }

        double gain(Snapshot s) {
            int used = consumed();
            return ItemValue.pickupGain(ItemIds.WIND, windCount(s), used * 4, s.inv)
                    - ItemValue.dropLoss(ItemIds.BREEZE_ROD, s.inv.kindCount("BREEZE_ROD"), used, s.inv);
        }
    }

    private WindCraft() {}

    /**
     * 规划一次旋风棒合成风弹事务；无需合成、无旋风棒或背包无空格承接时返回 null。
     *
     * @param s    当前快照
     * @param idle 当前无需移动（Loadout.moving(s) == null）
     */
    public static Plan plan(Snapshot s, boolean idle) {
        if (s == null) return null;
        int wind = windCount(s);
        int limit = idle ? WIND_LOW : WIND_COMBAT_LOW;
        if (wind > limit) return null;
        int slot = findRodSlot(s, s.inv.freeMain() > 0);
        if (slot < 0) return null;
        int count = s.inv.mainCounts[slot];
        if (count <= 0) return null;
        // count <= 16 时整组拿走后原格立即腾空，必有 1 个空格接新风弹；否则要求主背包至少有 1 空格，确保 Shift 合成后格 1 清空无残留
        if (count > ROD_BATCH && s.inv.freeMain() <= 0) return null;
        int screen = slot < 9 ? 36 + slot : slot;
        InvTxn txn = buildTxn(screen, count);
        txn.expect(screen, "BREEZE_ROD");
        return new Plan(slot, count, txn);
    }

    static InvTxn buildTxn(int screenSlot, int count) {
        if (count <= ROD_BATCH) {
            return InvTxn.player(
                    InvOp.pickup(screenSlot),
                    InvOp.pickup(InvOp.CRAFT_IN_0),
                    InvOp.quickMove(InvOp.CRAFT_OUT));
        }
        if (count <= ROD_BATCH * 2) {
            return InvTxn.player(
                    InvOp.pickupHalf(screenSlot),
                    InvOp.pickup(InvOp.CRAFT_IN_0),
                    InvOp.quickMove(InvOp.CRAFT_OUT));
        }
        return InvTxn.player(
                InvOp.pickupHalf(screenSlot),
                InvOp.pickup(InvOp.CRAFT_IN_0),
                InvOp.pickupHalf(InvOp.CRAFT_IN_0),
                InvOp.pickup(screenSlot),
                InvOp.quickMove(InvOp.CRAFT_OUT));
    }

    private static int windCount(Snapshot s) {
        Integer byId = s.inv.counts.get(ItemIds.WIND);
        if (byId != null && byId > 0) return byId;
        return s.inv.kindCount("WIND");
    }

    private static int findRodSlot(Snapshot s, boolean room) {
        boolean guardHand = s.handMain() != Ceremony.Hold.DEFAULT;
        // 优先取背包主区（9–35），不打扰快捷栏；若只有快捷栏有再取快捷栏
        for (int i = 9; i < 36; i++) {
            if ("BREEZE_ROD".equals(s.inv.mainKinds[i]) && s.inv.mainCounts[i] > 0 && (room || s.inv.mainCounts[i] <= ROD_BATCH)) return i;
        }
        for (int i = 0; i < 9; i++) {
            if (guardHand && i == s.inv.selected) continue;
            if ("BREEZE_ROD".equals(s.inv.mainKinds[i]) && s.inv.mainCounts[i] > 0 && (room || s.inv.mainCounts[i] <= ROD_BATCH)) return i;
        }
        return -1;
    }
}
