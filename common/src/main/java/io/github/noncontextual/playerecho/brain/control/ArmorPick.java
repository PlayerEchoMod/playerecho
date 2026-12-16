package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.core.InvOp;
import io.github.noncontextual.playerecho.brain.core.InvTxn;
import io.github.noncontextual.playerecho.brain.core.Snapshot;

/**
 * 护甲补位挑哪件（SKILLS.md §5.6 护甲一条，11-07）：只补空着的格（WearView.open），不拿背包里更好的换下身上的；一次一件，胸 → 腿 → 头 → 脚（护甲值大的格先）。
 * 同一格的候选按 护甲值 → 盔甲韧性（两者合起来 = 材质档：下界合金 > 钻石 > 铁 / 锁链 / 金 > 皮革）→ 保护附魔等级 → 剩余耐久 比，全相同取格号小的。
 * 穿的动作 = 仪式「全穿」同一个背包事务：拿起来源 → 点护甲格 → 点回来源（格原来空着，最后一下光标空、格空，执行器不点）
 */
public final class ArmorPick {
    private ArmorPick() {}

    /** 补的先后（WearView 下标：0 头、1 胸、2 腿、3 脚） */
    static final int[] ORDER = {1, 2, 0, 3};
    public static final String[] NAMES = {"head", "chest", "legs", "feet"};

    /** from = 背包格（PlayerInventory 下标 0–35），equip = 护甲格（0–3） */
    public record Pick(int from, int equip) {}

    /** 下一件要穿的；没有空格要补或背包里没有能补的为 null */
    public static Pick next(Snapshot.WearView v) {
        for (int a : ORDER) {
            if (!v.open[a]) continue;
            int best = -1;
            for (int i = 0; i < 36; i++) if (v.fits[i] == a && (best < 0 || compare(v, i, best) > 0)) best = i;
            if (best >= 0) return new Pick(best, a);
        }
        return null;
    }

    /** i 比 j 好为正 */
    static int compare(Snapshot.WearView v, int i, int j) {
        int c = Double.compare(v.points[i], v.points[j]);
        if (c == 0) c = Double.compare(v.toughness[i], v.toughness[j]);
        if (c == 0) c = Integer.compare(v.protection[i], v.protection[j]);
        if (c == 0) c = Integer.compare(v.durability[i], v.durability[j]);
        return c;
    }

    /** 护甲格 equip（0–3）的界面格号（PlayerScreenHandler 5–8） */
    public static int screenSlot(int equip) {
        return 5 + equip;
    }

    /** 穿上一件：from = 来源的界面格号（背包 9–35，快捷栏 36–44），equip = 护甲格（0–3） */
    public static InvTxn wear(int from, int equip) {
        return InvTxn.player(InvOp.pickup(from), InvOp.pickup(screenSlot(equip)), InvOp.pickup(from));
    }
}
