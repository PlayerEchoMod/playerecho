package io.github.noncontextual.playerecho.kits;

import io.github.noncontextual.playerecho.world.DeploymentRod;
import io.github.noncontextual.playerecho.world.SupplyMarks;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/** 发 Kit：清旧装备、穿戴、查能不能给 Bot 用 */
public final class KitIssue {
    private KitIssue() {}

    /**
     * 保存 kit 时提示假人会缺什么：查 kits/index.json 的 needs，没写的返回空表。武器按整个背包（36 格）查：出生整理与运行中的背包整理会自己把武器拿上快捷栏
     * （v3_contracts §9）；散装补给连副手、盔甲格一起查。
     */
    public static List<String> botWarnings(String id, List<ItemStack> items) {
        List<String> out = new ArrayList<>();
        var row = BuiltinKits.row(id);
        if (row == null || row.needs().isEmpty()) return out;
        boolean melee = false, crossbow = false, mace = false, rockets = false, apple = false, food = false, block = false;
        for (int i = 0; i < Math.min(Kits.SIZE, items.size()); i++) {
            ItemStack item = items.get(i);
            if (i < 36) {
                melee |= ItemCaps.sword(item) || ItemCaps.axe(item) || ItemCaps.spear(item) || ItemCaps.vanillaMace(item);
                crossbow |= item.is(Items.CROSSBOW);
                mace |= ItemCaps.vanillaMace(item);
            }
            // Pack supplies are fetched when used (Fetch, hotbar_v2 §2); absence from the hotbar does not mean absence of the ability.
            rockets |= item.is(Items.FIREWORK_ROCKET);
            apple |= ItemCaps.apple(item) || ItemCaps.enchantedApple(item);
            food |= ItemCaps.food(item);
            block |= ItemCaps.block(item);
        }
        for (String need : row.needs()) switch (need) {
            case "crossbow" -> { if (!crossbow || !rockets) out.add(crossbow ? "缺少烟花" : "缺少弩"); }
            case "melee" -> { if (!melee) out.add("缺少近战武器"); }
            case "mace" -> { if (!mace) out.add("缺少重锤"); }
            default -> throw new IllegalStateException("needs: " + need);
        }
        if (!apple) out.add("缺少金苹果");
        if (!food) out.add("缺少食物");
        if (!block) out.add("缺少方块");
        return out;
    }

    /**
     * 按快捷栏推断 kitClass：有锤 → mace，有末地水晶 → crystal，有重生锚 → anchor，有矛 → spear，有剑 → sword，有斧 → axe；
     * 都没有按 sword。锤套、水晶套通常也带剑，所以按这个优先级而不是格子顺序。
     */
    public static String kitClass(List<ItemStack> items) {
        boolean spear = false, sword = false, axe = false, crystal = false, anchor = false;
        for (int i = 0; i < 9 && i < items.size(); i++) {
            ItemStack s = items.get(i);
            if (ItemCaps.vanillaMace(s)) return "mace";
            crystal |= s.is(Items.END_CRYSTAL);
            anchor |= s.is(Items.RESPAWN_ANCHOR);
            spear |= ItemCaps.spear(s);
            sword |= ItemCaps.sword(s);
            axe |= ItemCaps.axe(s);
        }
        return crystal ? "crystal" : anchor ? "anchor" : spear ? "spear" : sword ? "sword" : axe ? "axe" : "sword";
    }

    /** 存进 kit 的物品：信物与已绑定批次的钓竿不存 */
    static ItemStack keep(ItemStack s) {
        return sanitized(s, true);
    }

    /** 发给玩家的 kit 物品：不发绑定批次的钓竿 */
    static ItemStack issued(ItemStack s) {
        return sanitized(s, false);
    }

    static ItemStack sanitized(ItemStack stack, boolean saving) {
        if (saving && ItemCaps.token.test(stack) || !DeploymentRod.binding(stack).isEmpty()) return ItemStack.EMPTY;
        // 发给玩家的 kit 不再按 NULL 军此刻的时期滤掉号角 / 珍珠竿 / 轨道炮竿：召出 JamatoP 后 NULL 军是 JamatoP 时期，玩家的 kit 里这些工具被扣下（作者 11-17）；用的时候照旧按工具那支军队的时期判
        ItemStack copy = SupplyMarks.clean(stack);
        if (SupplyMarks.box(stack)) {
            var items = SupplyMarks.boxContentsCopy(stack);
            boolean changed = false;
            for (int i = 0; i < items.size(); i++) {
                ItemStack item = items.get(i);
                if (!saving) {
                    ItemStack allowed = sanitized(item, false);
                    if (!ItemStack.matches(item, allowed)) { items.set(i, allowed); changed = true; }
                }
                if (SupplyMarks.marked(item)) {items.set(i,SupplyMarks.clean(item));changed=true;}
                if (saving && ItemCaps.token.test(item) || !DeploymentRod.binding(item).isEmpty()) {
                    items.set(i, ItemStack.EMPTY); changed = true;
                }
            }
            if (changed) copy.set(DataComponents.CONTAINER, net.minecraft.world.item.component.ItemContainerContents.fromItems(items));
        }
        return copy;
    }

    public static void apply(ServerPlayer p, List<ItemStack> items, List<ItemStack> ender) {
        apply(p, items, ender, ItemStack.EMPTY, null);
    }

    /**
     * 领袖信物（design/faction_kits.md §7.9，作者 10-31「领袖特殊物品依旧默认放副手换kit不替换」）：任何一支军队的有效信物；
     * 领 kit 时身上带着的每一件都留下（design/army_model.md S2.10：原来只认 NULL 的、只留一枚，领一套 kit 会把另外两支军队的信物清掉）
     */
    public static boolean isLeaderToken(ItemStack s) {
        return Kits.host.tokenArmy(s) != null;
    }

    public static boolean isTokenOnlyKit(String id) {
        return id != null && isTokenOnlyKit(FactionDefs.leaderKitOwner(id));
    }

    static boolean isTokenOnlyKit(FactionDefs.Leader era) {
        return era != null && FactionDefs.token(era.faction()).tokenOnlyKit();
    }

    /**
     * 清空背包后按 kit 填满（作者 11-13「只保留领袖物品如图腾」）。身上的每件领袖信物（isLeaderToken）都留下：副手里的那件不动——挪走副手的
     * NULL 图腾，下一次致命伤就从「图腾保命」变成直接死亡；副手不是信物时，背包里靠前的那一件进副手（作者 10-31「领袖特殊物品依旧默认放副手」，
     * 只带一件时与改前相同），其余的留在原来的格子。freshTotem（领首领 kit 时现发的那枚）副手不是信物就进副手，否则进第一个空格。
     * 被信物占住的格子里的 kit 物品改放空格，没有空格才丢在脚下——丢的只会是 kit 物品，永不丢出信物。这是「领到的要和编辑界面逐格一致」
     *（作者 11-13）的一处例外：信物占着的格除外。
     * ender 不为 null 时整箱替换末影箱（空箱也替换 = 清空）；为 null 不动末影箱。
     */
    public static void apply(ServerPlayer p, List<ItemStack> items, List<ItemStack> ender, ItemStack freshTotem, String claimedArmy) {
        Kits.host.retireSupplies(p);
        var inv = p.getInventory();
        // generation_1206 G3.2：只留领袖信物，工具（含绑定了投送的钓竿）一律清掉
        ItemStack[] tokens = new ItemStack[inv.getContainerSize()];
        for (int i = 0; i < inv.getContainerSize(); i++) if (isLeaderToken(inv.getItem(i))) tokens[i] = inv.getItem(i).copy();
        ItemStack toOffhand = ItemStack.EMPTY;
        // 兵拿着的信物留在原格、不进副手（army_model_addendum_1115：NULL 图腾在兵手上不能弹）
        if (freshTotem.isEmpty() && !Kits.host.isRegisteredUnit(p) && !isLeaderToken(p.getOffhandItem())) for (int i = 0; i < tokens.length && toOffhand.isEmpty(); i++) if (tokens[i] != null) {
            toOffhand = tokens[i];
            tokens[i] = null;
        }
        // 首领 kit 副手上与这支军队信物同种的那件由信物顶替、不再发（作者 11-17：LettuceK 的盾 + LAW 信物盾 = 两面）。信物是新发的还是身上原有的都算；
        // 信物照下面的规则去副手或背包。不同种的（NULL 的图腾对 kit 的副手）照旧
        ItemStack own = freshTotem;
        if (claimedArmy != null) {
            for (int i = 0; i < tokens.length && own.isEmpty(); i++) if (tokens[i] != null && claimedArmy.equals(Kits.host.tokenArmy(tokens[i]))) own = tokens[i];
            if (own.isEmpty() && claimedArmy.equals(Kits.host.tokenArmy(toOffhand))) own = toOffhand;
        }
        ItemStack kitOffhand = issued(items.get(40));
        inv.clearContent();
        for (int i = 0; i < 36; i++) inv.setItem(i, issued(items.get(i)));
        for (int i = 0; i < 4; i++) p.setItemSlot(Kits.ARMOR[i], issued(items.get(36 + i)));
        p.setItemSlot(EquipmentSlot.OFFHAND, !own.isEmpty() && kitOffhand.is(own.getItem()) ? ItemStack.EMPTY : kitOffhand);
        List<ItemStack> displaced = new ArrayList<>();
        for (int i = 0; i < tokens.length; i++) if (tokens[i] != null) {
            if (!inv.getItem(i).isEmpty()) displaced.add(inv.getItem(i).copy());
            inv.setItem(i, tokens[i]);
        }
        if (!toOffhand.isEmpty()) {
            if (!p.getOffhandItem().isEmpty()) displaced.add(p.getOffhandItem().copy());
            p.setItemSlot(EquipmentSlot.OFFHAND, toOffhand);
        }
        if (!freshTotem.isEmpty()) {
            if (!isLeaderToken(p.getOffhandItem())) {
                if (!p.getOffhandItem().isEmpty()) displaced.add(p.getOffhandItem().copy());
                p.setItemSlot(EquipmentSlot.OFFHAND, freshTotem);
            } else {
                // 副手已经是另一支军队的信物：新发的进主背包第一个空格；没有空格就腾出最后一个不是信物的格
                int at = -1;
                for (int i = 0; i < 36 && at < 0; i++) if (inv.getItem(i).isEmpty()) at = i;
                for (int i = 35; i >= 0 && at < 0; i--) if (!isLeaderToken(inv.getItem(i))) {
                    displaced.add(inv.getItem(i).copy());
                    at = i;
                }
                inv.setItem(at, freshTotem);
            }
        }
        // 只放进主背包的空格（不并进同类的堆：那会改掉别的格子里 kit 给的数量）；没有空格才丢在脚下
        for (ItemStack moved : displaced) {
            int at = -1;
            for (int i = 0; i < 36 && at < 0; i++) if (inv.getItem(i).isEmpty()) at = i;
            if (at >= 0) inv.setItem(at, moved);
            else p.drop(moved, false);
        }
        var chest = p.getEnderChestInventory();
        List<ItemStack> current = new ArrayList<>(chest.getContainerSize());
        for (int i = 0; i < chest.getContainerSize(); i++) current.add(chest.getItem(i));
        List<ItemStack> next = KitStore.enderAfterClaim(current, ender, ItemStack.EMPTY);
        if (next != current) for (int i = 0; i < chest.getContainerSize(); i++) chest.setItem(i, issued(next.get(i)));
        p.inventoryMenu.broadcastChanges();
    }

    /** 停服后（STOPPED），RuntimeState 按登记顺序调（AG1128 R6 S-T1） */
    public static void runtimeStopped(net.minecraft.server.MinecraftServer server) {
        synchronized (Kits.class) {
            KitPacks.packs = Map.of();
        }
        BuiltinKits.stopped();
    }
}
