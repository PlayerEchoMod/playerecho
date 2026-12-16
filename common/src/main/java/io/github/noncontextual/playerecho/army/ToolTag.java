package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.kits.ArmyToolItem;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/**
 * 首领工具（号角、珍珠竿、生物轨道炮竿）上的军队标记（design/army_model.md §4.3、S4.5；作者 11-15 定的模型第 6 条：
 * 手势工具带军队标记，只对自己那支军队起作用）。custom_data 里的 army = 军队 id；没有这个键的工具（这一版之前发的全部）= NULL 军，
 * 所以发给 NULL 军的工具不写这个键，物品与以前逐字相同。
 * 工具只对标记的那支军队起作用；使用不查信物，打开设置 / 绑定才查（generation_1206 G3.3）
 */
public final class ToolTag {
    private ToolTag() {}

    /** 这件工具的军队，前提是 p 带着它的有效信物；不带着（或那支军队已不存在）为 null，不提示 */
    public static LeaderArmy led(ServerPlayer p, ItemStack tool) {
        String id = ArmyToolItem.army(tool);
        LeaderArmy a = LeaderArmy.byId(id);
        return a != null && Tokens.carries(p, id) ? a : null;
    }

    /** 同 led，不是首领时在动作栏提示一行「需要 <阵营> 的有效信物」 */
    public static LeaderArmy leader(ServerPlayer p, ItemStack tool) {
        LeaderArmy a = led(p, tool);
        if (a == null) LeaderNotify.actionBar(p, refusal(tool));
        return a;
    }

    public static String refusal(ItemStack tool) {
        return "需要 " + LeaderArmy.labelOf(ArmyToolItem.army(tool)) + " 的有效信物";
    }

    /** 工具使用：只看工具标记的军队，不看拿的人带没带信物（generation_1206 G3.3；打开设置 / 绑定仍走 led / leader）。军队已不存在为 null */
    public static LeaderArmy army(ItemStack tool) {
        return LeaderArmy.byId(ArmyToolItem.army(tool));
    }

    /** 同 army，军队不存在时在动作栏提示一行 */
    public static LeaderArmy armyOrSay(ServerPlayer p, ItemStack tool) {
        LeaderArmy a = army(tool);
        if (a == null) LeaderNotify.actionBar(p, "这件工具的军队已不存在");
        return a;
    }
}
