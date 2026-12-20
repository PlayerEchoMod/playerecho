package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.ArmyWeapons;
import io.github.noncontextual.playerecho.army.HornControl;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.ToolTag;
import io.github.noncontextual.playerecho.deploy.PearlRodStorage;
import io.github.noncontextual.playerecho.kits.ArmyToolItem;
import io.github.noncontextual.playerecho.weapons.MobOrbital;
import io.github.noncontextual.playerecho.weapons.MobOrbitalConfig;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.item.alchemy.PotionContents;

/** 选竿、草稿与设置页（design/mob_orbital.md）。 */
public final class MobOrbitalPanel {
    /** 正在编辑的竿：物品栏 / 末影箱的哪一格，是否从面板选竿进来（返回键回到选竿页） */
    private record Editing(boolean ender, int slot, boolean panel) {}
    private static final Map<UUID, Editing> EDITING = new HashMap<>();

    private MobOrbitalPanel() {}

    public static void beginHeld(ServerPlayer player) {
        LeaderArmy army = ToolTag.led(player, player.getMainHandItem());
        if (army == null) return;
        StrikePanel.select(player, army);
        begin(player, new Editing(false, player.getInventory().getSelectedSlot(), false));
    }

    /** 面板「生物轨道炮」（design/mob_orbital.md）：列出物品栏与末影箱里的 Mob Orbital，选一根进它的设置页 */
    public static void openRods(ServerPlayer player) {
        HornControl.refresh(player);
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        for (boolean ender : new boolean[]{false, true}) {
            Container inventory = PearlRodStorage.inventory(player, ender);
            for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
                ItemStack stack = inventory.getItem(slot);
                if (!MobOrbital.isRod(stack) || !ArmyToolItem.army(stack).equals(StrikePanel.faction(player))) continue;
                var where = new Editing(ender, slot, true);
                choices.add(new LeaderChoices.Choice(StrikePanel.cell(stack.copy(), stack.getHoverName().getString(), ChatFormatting.AQUA)
                        .kv("位置", (ender ? "末影箱" : "物品栏") + "第" + (slot + 1) + "格", PanelCell.Tone.VALUE).kv("生物", MobOrbital.payloadLine(MobOrbital.config(stack)), PanelCell.Tone.VALUE)
                        .left("设置这根竿").build(), () -> begin(player, where)));
            }
        }
        if (choices.isEmpty()) LeaderNotify.actionBar(player, "物品栏和末影箱里没有 Mob Orbital");
        LeaderChoices.open(player, PanelTitle.MOB_RODS, choices, () -> StrikePanel.openView(player, StrikePanel.View.MAIN));
    }

    // ---------------- 设置页（design/panel_rules.md 守则 3：设置 + 确认页，改的是草稿，确认才写回竿） ----------------

    /**
     * 每名玩家正在编辑的那根竿的草稿：栈底 = 竿设置页的草稿，进一层子属性页（物种与数量 / 喷溅药水）压一份副本；
     * 子属性页「确定（返回）」= 副本换掉上一级（commit），返回 = 丢掉副本（stance_v3 §10）
     */
    private static final Map<UUID, Deque<MobOrbitalConfig>> DRAFT = new HashMap<>();

    private static MobOrbitalConfig copy(MobOrbitalConfig c) {
        return MobOrbitalConfig.fromJson(c.toJson(), MobOrbital.catalog());
    }

    /** 进一层子属性页：草稿压一份副本 */
    private static void push(ServerPlayer player) {
        var stack = DRAFT.get(player.getUUID());
        if (stack != null && !stack.isEmpty()) stack.push(copy(stack.peek()));
    }

    /** 「确定（返回）」：这一层的副本换掉上一级 */
    private static void commit(ServerPlayer player) {
        var stack = DRAFT.get(player.getUUID());
        if (stack == null || stack.size() < 2) return;
        MobOrbitalConfig top = stack.pop();
        stack.pop();
        stack.push(top);
    }

    /** 子属性页返回：这一层的改动不记 */
    private static void discard(ServerPlayer player) {
        var stack = DRAFT.get(player.getUUID());
        if (stack != null && stack.size() > 1) stack.pop();
    }

    private static void begin(ServerPlayer player, Editing where) {
        EDITING.put(player.getUUID(), where);
        ItemStack stack = editing(player);
        if (stack == null) return;
        DRAFT.put(player.getUUID(), new ArrayDeque<>(List.of(copy(MobOrbital.config(stack)))));
        openMain(player);
    }

    /** 所编辑的那根竿；不在原格或已不是 Mob Orbital、没有有效图腾：关界面并返回 null */
    private static ItemStack editing(ServerPlayer player) {
        Editing at = EDITING.get(player.getUUID());
        ItemStack stack = at == null ? ItemStack.EMPTY : PearlRodStorage.inventory(player, at.ender()).getItem(at.slot());
        LeaderArmy army = MobOrbital.isRod(stack) ? ToolTag.led(player, stack) : null;
        if (army != null && !ArmyWeapons.refuse(player, army, io.github.noncontextual.playerecho.kits.Abilities.MOB_ORBITAL)) return stack;
        EDITING.remove(player.getUUID());
        DRAFT.remove(player.getUUID());
        player.closeContainer();
        if (army == null) LeaderNotify.actionBar(player, MobOrbital.isRod(stack) ? ToolTag.refusal(stack) : "Mob Orbital 已移动，请重新选择");
        return null;
    }

    /** 草稿（竿还在原格时）；没有为 null */
    private static MobOrbitalConfig draft(ServerPlayer player) {
        ItemStack stack = editing(player);
        if (stack == null) return null;
        return DRAFT.computeIfAbsent(player.getUUID(), k -> new ArrayDeque<>(List.of(copy(MobOrbital.config(stack))))).peek();
    }

    private interface Edit { void apply(MobOrbitalConfig c); }

    private static boolean edit(ServerPlayer player, Edit change) {
        MobOrbitalConfig c = draft(player);
        if (c == null) return false;
        change.apply(c);
        return true;
    }

    /** 返回：草稿丢掉；从面板进的回选竿页，从手上进的关界面 */
    private static void back(ServerPlayer player) {
        Editing at = EDITING.remove(player.getUUID());
        DRAFT.remove(player.getUUID());
        if (at != null && at.panel()) openRods(player);
        else player.closeContainer();
    }

    /** 确认：草稿写回竿；从面板进的回主面板（守则 7），从手上进的关界面 */
    private static void confirm(ServerPlayer player) {
        ItemStack stack = editing(player);
        var drafts = DRAFT.get(player.getUUID());
        MobOrbitalConfig c = drafts == null ? null : drafts.peekLast();
        if (stack == null || c == null) return;
        Editing at = EDITING.remove(player.getUUID());
        DRAFT.remove(player.getUUID());
        MobOrbital.write(stack, c);
        PearlRodStorage.inventory(player, at.ender()).setChanged();
        LeaderNotify.actionBar(player, "已写入 Mob Orbital：" + MobOrbital.payloadLine(c));
        if (at.panel()) StrikePanel.openView(player, StrikePanel.View.MAIN); else player.closeContainer();
    }

    /** 设置页格位：内容从第一行起（design/mob_orbital.md）：物种与数量、喷溅药水在第一行，已选药水从第二行起；清空是整页操作，在最后一行（R15，LeaderChoices 底行第 1 格 = 46） */
    public static final int SLOT_SPECIES = PanelClick.cell(0), SLOT_POTIONS = PanelClick.cell(1), FIRST_POTION = PanelClick.COLS, SLOT_FIRST_POTION = PanelClick.cell(FIRST_POTION), SLOT_CLEAR = PanelClick.BACK + 1;

    public static void openMain(ServerPlayer player) {
        ItemStack stack = editing(player);
        MobOrbitalConfig c = draft(player);
        if (stack == null || c == null) return;
        MobOrbitalConfig now = MobOrbital.config(stack);
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        String first = c.payload().keySet().stream().findFirst().orElse(null);
        var egg = first == null ? null : MobOrbital.type(first).map(SpawnEggItem::byId).orElse(null);
        // 摘要写进「写入」的说明（R12）：各物种多少只本页看不见；药水本页逐格列着，不再写
        Editing at = EDITING.get(player.getUUID());
        boolean changed = now.total() != c.total() || !now.toJson().equals(c.toJson());
        PanelCell write = StrikePanel.cell(Items.EMERALD, PanelFlow.WRITE, ChatFormatting.GREEN).kv("装载",
                changed ? now.total() + " 只 → " + c.total() + " 只" : c.total() + " 只", changed ? PanelCell.Tone.VALUE : PanelCell.Tone.count(c.total()));
        c.payload().forEach((id, n) -> write.intro(MobOrbital.speciesName(id) + " ×" + n));
        if (c.empty()) write.intro("还没有设置。投放前，请先选择生物和数量");
        write.left(at != null && at.panel() ? "写入并回到首领面板" : "写入并关闭");
        choices.add(new LeaderChoices.Choice(StrikePanel.cell(egg == null ? Items.EGG : egg, "物种与数量", ChatFormatting.AQUA).count(Math.max(1, Math.min(c.total(), 99)))
                .kv("当前", c.total() + " 只", PanelCell.Tone.count(c.total())).left("选物种并设数量（合计 ≤ " + MobOrbitalConfig.MAX_TOTAL + "）").build(), () -> { push(player); openSpecies(player, 0); }));
        choices.add(new LeaderChoices.Choice(StrikePanel.cell(Items.BREWING_STAND, "喷溅药水", ChatFormatting.YELLOW).intro("每只生物生成时，都会获得这些药水的效果")
                .kv("当前", c.potions().size() + " / " + MobOrbitalConfig.MAX_POTIONS + " 瓶", PanelCell.Tone.count(c.potions().size())).left("选原版喷溅药水").build(), () -> { push(player); openPotions(player, 0); }));
        while (choices.size() < FIRST_POTION) choices.add(LeaderChoices.Choice.info(StrikePanel.filler()));
        for (String id : c.potions())
            choices.add(new LeaderChoices.Choice(potionButton(id, MobOrbital.potionName(id), "移出"), () -> {
                if (edit(player, c2 -> c2.removePotion(id))) { LeaderNotify.actionBar(player, MobOrbital.potionName(id) + "：已移出" + PanelClick.UNCONFIRMED); openMain(player); }
            }));
        var ok = new LeaderChoices.Choice(write.build(), () -> confirm(player));
        var clear = new LeaderChoices.Choice(StrikePanel.cell(Items.BARRIER, "清空", ChatFormatting.YELLOW).left("清掉本页全部生物与药水").build(), () -> { if (edit(player, MobOrbitalConfig::clear)) { LeaderNotify.actionBar(player, "已清空（未确认）"); openMain(player); } });
        LeaderChoices.open(player, PanelTitle.MOB_ORBITAL, choices, () -> back(player), ok, List.of(clear), 0, PanelClick.ROWS);
    }

    /** 每格一种（数量格）：左键 +1、右键 −1、Shift ±10；0 = 不选 */
    public static void openSpecies(ServerPlayer player, int page) {
        MobOrbitalConfig c = draft(player);
        if (c == null) return;
        var features = player.level().enabledFeatures();
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        int i = 0;
        for (var type : MobOrbital.species()) {
            if (!type.isEnabled(features)) continue;
            String id = BuiltInRegistries.ENTITY_TYPE.getKey(type).toString();
            int n = c.count(id), cell = i++;
            choices.add(new LeaderChoices.Choice(StrikePanel.cell(SpawnEggItem.byId(type), type.getDescription().getString(), n > 0 ? ChatFormatting.GREEN : ChatFormatting.AQUA)
                    .count(Math.max(1, Math.min(n, 99))).glint(n > 0).kv("当前", String.valueOf(n), PanelCell.Tone.count(n)).left("+1").right("−1").shift("±10").build(), () -> {}, (right, shift) -> {
                int delta = (shift ? 10 : 1) * (right ? -1 : 1);
                if (edit(player, c2 -> {
                    if (c2.adjust(id, delta) == 0 && delta > 0) LeaderNotify.actionBar(player, "合计已到 " + MobOrbitalConfig.MAX_TOTAL + " 只");
                    else LeaderNotify.actionBar(player, type.getDescription().getString() + "：" + c2.count(id) + PanelClick.UNCONFIRMED);
                })) openSpecies(player, cell / PanelClick.GRID);
            }));
        }
        LeaderChoices.open(player, PanelTitle.MOB_SPECIES, choices,
                () -> { discard(player); openMain(player); }, LeaderChoices.ok(() -> { commit(player); openMain(player); }), page);
    }

    /** 喷溅药水列表（多选子属性页）：原版药水表每瓶一格，左键加入 / 移出（打勾）；说明列直接命中时的效果，同名的普通 / 长效版靠时长分 */
    public static void openPotions(ServerPlayer player, int page) {
        MobOrbitalConfig c = draft(player);
        if (c == null) return;
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        int i = 0;
        for (String id : MobOrbital.potions(player.level().enabledFeatures())) {
            int cell = i++;
            String name = MobOrbital.potionName(id);
            choices.add(LeaderChoices.Choice.tick(potionButton(id, name, "加入 / 移出"), () -> c.has(id), () -> {
                if (edit(player, c2 -> {
                    if (c2.has(id)) { c2.removePotion(id); LeaderNotify.actionBar(player, name + "：已移出" + PanelClick.UNCONFIRMED); }
                    else if (c2.addPotion(id, MobOrbital.catalog())) LeaderNotify.actionBar(player, name + "：已加入" + PanelClick.UNCONFIRMED);
                    else LeaderNotify.actionBar(player, "最多 " + MobOrbitalConfig.MAX_POTIONS + " 瓶喷溅药水");
                })) openPotions(player, cell / PanelClick.GRID);
            }));
        }
        LeaderChoices.open(player, PanelTitle.MOB_EFFECTS, choices, () -> { discard(player); openMain(player); },
                LeaderChoices.ok(() -> { commit(player); openMain(player); }), page);
    }

    /** 药水格：原版喷溅药水本身当图标（颜色同原版），说明 = 点法 + 直接命中时的每项效果 */
    private static ItemStack potionButton(String id, String name, String left) {
        ItemStack icon = MobOrbital.potion(id).map(p -> PotionContents.createItemStack(Items.SPLASH_POTION, p)).orElseGet(() -> new ItemStack(Items.SPLASH_POTION));
        // 原版药水说明藏掉：效果只按上面的说明列一遍
        icon.set(DataComponents.TOOLTIP_DISPLAY, net.minecraft.world.item.component.TooltipDisplay.DEFAULT.withHidden(DataComponents.POTION_CONTENTS, true));
        PanelCell cell = StrikePanel.cell(icon, name, ChatFormatting.LIGHT_PURPLE);
        for (var e : MobOrbital.catalog().getOrDefault(id, List.of())) cell.intro(MobOrbital.effectLabel(e));
        return cell.left(left).build();
    }

    /** 停服后（STOPPED），RuntimeState 按登记顺序调（AG1128 R6 S-T1） */
    public static void runtimeStopped(net.minecraft.server.MinecraftServer server) {
        EDITING.clear(); DRAFT.clear();
    }
}
