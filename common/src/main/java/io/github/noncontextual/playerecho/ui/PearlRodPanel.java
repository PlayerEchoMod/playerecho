package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.ArmyWeapons;
import io.github.noncontextual.playerecho.army.HornControl;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderClick;
import io.github.noncontextual.playerecho.army.SquadSelectors;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadScope;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.army.ToolTag;
import io.github.noncontextual.playerecho.deploy.DeploymentClaims;
import io.github.noncontextual.playerecho.deploy.PearlRecord;
import io.github.noncontextual.playerecho.deploy.PearlDeployment;
import io.github.noncontextual.playerecho.deploy.PearlRodStorage;
import io.github.noncontextual.playerecho.kits.ArmyToolItem;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.SpokeSupplies;
import io.github.noncontextual.playerecho.world.DeploymentRod;
import io.github.noncontextual.playerecho.world.SupplyMarks;
import io.github.noncontextual.playerecho.weapons.MobOrbital;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class PearlRodPanel {
    private static final Map<UUID, PearlRodStorage.Selection> PICKED = new HashMap<>();

    private PearlRodPanel() {}

    static String describe(JsonObject binding) {
        var squads = PearlRecord.squads(binding);
        if (squads.contains(Squad.AUXILIARIES)) return "原外援编队（请重新绑定）";
        int crew = PearlRecord.crew(binding).size();
        List<String> labels = new ArrayList<>();
        for (int n : Squad.ordered(new HashSet<>(squads))) labels.add(Squad.isPool(n) ? Squad.poolName(n) : String.valueOf(n));
        String head = SquadSelectors.allSquadsSelected(SquadScope.of(squads)) ? "旗下全部编队" : squads.isEmpty() ? "" : "编队 " + String.join("、", labels);
        if (crew == 0) return head;
        return head.isEmpty() ? "队员 " + crew + " 人" : head + "（+队员 " + crew + " 人）";
    }

    // ---------------- 钓竿左键 = 打开选编队界面（pearl_crew §1） ----------------

    /** 左键类输入（挥手 / 攻击方块 / 攻击实体）：主手是珍珠炮钓竿就吃掉这一下；新手势才开界面，返回是否吃掉 */
    static boolean leftClick(ServerPlayer player, boolean swing) {
        if (!DeploymentRod.marked(player.getMainHandItem())) return false;
        // 带别的军队标记的竿只对那支军队起作用，用的人要是它的首领（design/army_model.md §4.3）；没有标记 = NULL 军，走下面原来的判断
        if (!LeaderArmy.ROOT_KEYED.equals(ArmyToolItem.army(player.getMainHandItem())) && ToolTag.leader(player, player.getMainHandItem()) == null) return true;
        if (HornControl.freshLeft(player, swing, LeaderClick.GESTURE_GAP)) openFromHand(player);
        return true;
    }

    public static void openFromHand(ServerPlayer player) {
        int slot = player.getInventory().getSelectedSlot();
        ItemStack stack = player.getInventory().getItem(slot);
        if (!selectable(stack)) return;
        if (LeaderArmy.ROOT_KEYED.equals(ArmyToolItem.army(stack)) && !Tokens.carries(player, LeaderArmy.ROOT_KEYED)) {
            LeaderNotify.actionBar(player, "需要首领信物");
            return;
        }
        LeaderArmy army = ToolTag.leader(player, stack);
        if (army == null || ArmyWeapons.refuse(player, army, io.github.noncontextual.playerecho.kits.Abilities.PEARL_ORBITAL)) return;
        StrikePanel.select(player, army);
        // page = -1：从手上打开的，返回键直接关界面
        PICKED.put(player.getUUID(), new PearlRodStorage.Selection(false, slot, -1, stack.copy(), stack.copy(), -1, 0));
        SquadPanel.openPick(player, new SquadPanel.Pending("pearl", "", "绑定珍珠投送竿"));
    }

    public static boolean fromHand(ServerPlayer player) {
        var selected = PICKED.get(player.getUUID());
        return selected != null && selected.page() < 0;
    }

    public static void openRods(ServerPlayer player) { openRods(player, 0); }

    private static boolean selectable(ItemStack stack) { return stack.is(Items.FISHING_ROD) && !MobOrbital.isRod(stack); }

    private static void openRods(ServerPlayer player, int page) {
        if (ArmyWeapons.refuse(player, StrikePanel.army(player), io.github.noncontextual.playerecho.kits.Abilities.PEARL_ORBITAL)) return;
        HornControl.refresh(player);
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        for (boolean ender : new boolean[]{false, true}) {
            var inventory = PearlRodStorage.inventory(player, ender);
            for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
                ItemStack stack = inventory.getItem(slot);
                int source = slot;
                if (selectable(stack)) addRodChoices(player, choices, new PearlRodStorage.Selection(ender, slot, -1, stack.copy(), stack.copy(), page, 0));
                else if (SupplyMarks.box(stack) && SupplyMarks.boxContentsCopy(stack).stream().limit(27).anyMatch(PearlRodPanel::selectable)) {
                    choices.add(new LeaderChoices.Choice(StrikePanel.cell(stack.getItem(), stack.getHoverName().getString(), ChatFormatting.AQUA)
                            .kv("位置", (ender ? "末影箱" : "物品栏") + "第" + (slot + 1) + "格", PanelCell.Tone.VALUE).left("打开选竿").build(), () -> {
                        int backPage = player.containerMenu instanceof LeaderChoices menu ? menu.page() : 0;
                        openBox(player, ender, source, backPage);
                    }));
                }
            }
        }
        if (choices.isEmpty()) LeaderNotify.actionBar(player, "物品栏、末影箱及潜影盒里没有可绑定的钓竿");
        LeaderChoices.paged(player, PanelTitle.PEARL_RODS, choices, () -> StrikePanel.openView(player, StrikePanel.View.DEPLOYMENT), null, List.of(), page, PanelClick.ROWS);
    }

    private static void openBox(ServerPlayer player, boolean ender, int slot, int backPage) {
        openBox(player, ender, slot, backPage, 0);
    }

    private static void openBox(ServerPlayer player, boolean ender, int slot, int backPage, int page) {
        ItemStack box = PearlRodStorage.inventory(player, ender).getItem(slot);
        if (!SupplyMarks.box(box) || box.getCount() != 1) {
            LeaderNotify.actionBar(player, "潜影盒已移动，或需要先拆成单个"); openRods(player, backPage); return;
        }
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        var items = SupplyMarks.boxContentsCopy(box);
        for (int inside = 0; inside < Math.min(27, items.size()); inside++) if (selectable(items.get(inside)))
            addRodChoices(player, choices, new PearlRodStorage.Selection(ender, slot, inside, box.copy(), items.get(inside).copy(), backPage, page));
        if (choices.isEmpty()) LeaderNotify.actionBar(player, "盒内没有可绑定的钓竿");
        LeaderChoices.paged(player, PanelTitle.PEARL_RODS, choices, () -> openRods(player, backPage), null, List.of(), page, PanelClick.ROWS);
    }

    private static void addRodChoices(ServerPlayer player, List<LeaderChoices.Choice> choices, PearlRodStorage.Selection selected) {
        ItemStack stack = selected.original();
        String tagged = ArmyToolItem.army(stack);
        if (DeploymentRod.marked(stack) && !tagged.equals(StrikePanel.faction(player))) return;
        if (!DeploymentRod.binding(stack).isEmpty()) choices.add(new LeaderChoices.Choice(StrikePanel.cell(Items.SHEARS, "解绑", ChatFormatting.YELLOW)
                .kv("位置", selected.location(), PanelCell.Tone.VALUE)
                .intro("恢复绑定前的钓竿").left("解绑并回到首领面板").build(), () -> unbind(player, atPage(player, selected))));
        choices.add(new LeaderChoices.Choice(StrikePanel.cell(stack.copy(), stack.getHoverName().getString(), ChatFormatting.AQUA).intro("绑定后只能投送一次，用完就会损坏")
                .kv("位置", selected.location(), PanelCell.Tone.VALUE).left("选择待命编队").build(), () -> {
            PICKED.put(player.getUUID(), atPage(player, selected));
            SquadPanel.openPick(player, new SquadPanel.Pending("pearl", "", "绑定珍珠投送竿"));
        }));
    }

    private static PearlRodStorage.Selection atPage(ServerPlayer player, PearlRodStorage.Selection selected) {
        int page = player.containerMenu instanceof LeaderChoices menu ? menu.page() : 0;
        return new PearlRodStorage.Selection(selected.ender(), selected.slot(), selected.inside(), selected.parent(), selected.original(),
                selected.inside() < 0 ? page : selected.page(), selected.inside() < 0 ? 0 : page);
    }

    static void returnToRods(ServerPlayer player) {
        var selected = PICKED.get(player.getUUID());
        if (selected != null && selected.page() < 0) { PICKED.remove(player.getUUID()); player.closeContainer(); }
        else if (selected != null && selected.inside() >= 0) openBox(player, selected.ender(), selected.slot(), selected.page(), selected.boxPage());
        else openRods(player, selected == null ? 0 : selected.page());
    }

    private static void unbind(ServerPlayer player, PearlRodStorage.Selection selected) {
        ItemStack current = PearlRodStorage.read(player, selected);
        if (current == null || !ItemStack.matches(current, selected.original())) { LeaderNotify.actionBar(player, "钓竿或潜影盒已改变，请重新选择"); return; }
        if (ToolTag.leader(player, current) == null) return;
        if (!(DeploymentClaims.pearls().get(DeploymentRod.binding(current)) instanceof JsonObject binding)) { LeaderNotify.actionBar(player, "这根钓竿的绑定记录不存在"); return; }
        String state = PearlRecord.text(binding, "state");
        if (!state.equals("bound") && !state.equals("invalid")) { LeaderNotify.actionBar(player, "已提交投送的钓竿不能恢复或重复使用"); return; }
        if (!binding.has("original")) { LeaderNotify.actionBar(player, "原钓竿记录缺失，已保留现有物品"); return; }
        var restored = ItemStack.CODEC.parse(Kits.ops(player.level().getServer()), binding.get("original")).result();
        if (restored.isEmpty()) { LeaderNotify.actionBar(player, "原钓竿记录无法读取，已保留现有物品"); return; }
        binding.addProperty("state", "unbound");
        var result = PearlRodStorage.replaceAndSave(player, selected, restored.get(), () -> binding.addProperty("state", state));
        if (result != PearlRodStorage.Commit.SAVED) {
            LeaderNotify.actionBar(player, result == PearlRodStorage.Commit.ITEM_CHANGED ? "来源物品已改变，请重新选择" : "保存失败，未解除绑定");
            return;
        }
        PICKED.remove(player.getUUID());
        LeaderNotify.actionBar(player, "已解绑，钓竿已恢复");
        // design/panel_rules.md 守则 7：做完动作回主面板
        StrikePanel.openView(player, StrikePanel.View.MAIN);
    }

    static void bindSelected(ServerPlayer player, Set<Integer> squads) { bindSelected(player, squads, Set.of()); }

    /** 绑定 v2（pearl_crew §2）：只记编队号与队员，发射时才取兵；绑定时不占兵 */
    static void bindSelected(ServerPlayer player, Set<Integer> squads, Set<UUID> crew) {
        LeaderArmy army = StrikePanel.army(player);
        if (!Tokens.carries(player, army.faction)) { LeaderNotify.actionBar(player, "需要 " + army.label() + " 的有效信物"); return; }
        if (ArmyWeapons.refuse(player, army, io.github.noncontextual.playerecho.kits.Abilities.PEARL_ORBITAL)) return;
        PearlRodStorage.Selection selected = PICKED.get(player.getUUID());
        if (selected == null) { LeaderNotify.actionBar(player, "请重新选择钓竿"); return; }
        ItemStack stack = PearlRodStorage.read(player, selected);
        if (stack == null || !ItemStack.matches(stack, selected.original())) { LeaderNotify.actionBar(player, "钓竿或潜影盒已移动或改变，请重新选择"); return; }
        var activeSquads = SquadSelectors.squadSet(army.faction, SquadScope.of(squads));
        if (activeSquads.isEmpty() && crew.isEmpty()) { LeaderNotify.actionBar(player, "请先选择编队或队员"); return; }
        JsonObject all = DeploymentClaims.pearls();
        String previous = DeploymentRod.binding(stack);
        JsonObject previousRecord = all.get(previous) instanceof JsonObject old ? old.deepCopy() : null;
        if (previousRecord != null && !PearlDeployment.army(previousRecord).equals(army.faction)) {
            LeaderNotify.actionBar(player, "这根珍珠投送竿属于另一支军队");
            return;
        }
        if (previousRecord != null && !PearlRecord.text(previousRecord, "state").equals("bound")) { LeaderNotify.actionBar(player, "这根投送竿已经使用过"); return; }
        JsonObject binding = new JsonObject();
        String id = UUID.randomUUID().toString();
        binding.addProperty("v", 2);
        binding.addProperty("owner", player.getStringUUID());
        binding.addProperty("state", "bound");
        if (army != LeaderArmy.nul()) binding.addProperty(ArmyToolItem.KEY, army.faction);
        binding.add("original", previousRecord != null && previousRecord.has("original") ? previousRecord.get("original").deepCopy() : ItemStack.CODEC.encodeStart(Kits.ops(player.level().getServer()), selected.original()).getOrThrow());
        JsonArray squadRows = new JsonArray();
        for (int n : Squad.ordered(activeSquads)) squadRows.add(n);
        binding.add("squads", squadRows);
        JsonArray crewRows = new JsonArray();
        for (UUID member : crew) crewRows.add(member.toString());
        binding.add("crew", crewRows);
        if (previousRecord != null) all.getAsJsonObject(previous).addProperty("state", "rebound");
        all.add(id, binding);
        CompoundTag data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        data.putString(DeploymentRod.BINDING, id);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
        SpokeSupplies.orbitalRod(stack);
        ArmyToolItem.tag(stack, army.faction);
        SpecialItemText.boundRod(stack, describe(binding));
        var result = PearlRodStorage.replaceAndSave(player, selected, stack, () -> {
            all.remove(id);
            if (previousRecord != null) all.add(previous, previousRecord);
        });
        if (result != PearlRodStorage.Commit.SAVED) {
            LeaderNotify.actionBar(player, "保存失败，钓竿未绑定");
            return;
        }
        PICKED.remove(player.getUUID());
        DeployRepeat.remember(player, army, io.github.noncontextual.playerecho.deploy.StrikeSettings.Transport.PEARL, activeSquads);
        LeaderNotify.actionBar(player, "已绑定 " + describe(binding) + "；主手持竿右键方块投送");
        // 从面板绑的回主面板（守则 7）；从手上左键竿进来的关界面
        if (selected.page() < 0) player.closeContainer(); else StrikePanel.openView(player, StrikePanel.View.MAIN);
    }

    /** 出兵格左键（DEP1206 B3）：背包这一格的竿当作选中的竿，走面板自己的绑定；绑上为 true */
    static boolean bindSlot(ServerPlayer player, LeaderArmy army, int slot, Set<Integer> squads) {
        ItemStack stack = player.getInventory().getItem(slot);
        StrikePanel.select(player, army);
        PICKED.put(player.getUUID(), new PearlRodStorage.Selection(false, slot, -1, stack.copy(), stack.copy(), 0, 0));
        bindSelected(player, squads);
        return PICKED.remove(player.getUUID()) == null;
    }

    /** dev pearlbind: the main-hand rod as the panel's selection, then the panel's own bind; null = bound, else why not */
    public static String bindMainHand(ServerPlayer player, Set<Integer> squads) {
        String eraNo = LeaderArmy.nul().token().refusal(io.github.noncontextual.playerecho.kits.Abilities.PEARL_ORBITAL);
        if (eraNo != null) return eraNo;
        int slot = player.getInventory().getSelectedSlot();
        ItemStack stack = player.getInventory().getItem(slot);
        if (!selectable(stack)) return "主手不是可绑定的普通钓竿";
        StrikePanel.select(player, LeaderArmy.nul());
        PICKED.put(player.getUUID(), new PearlRodStorage.Selection(false, slot, -1, stack.copy(), stack.copy(), 0, 0));
        bindSelected(player, squads);
        if (PICKED.remove(player.getUUID()) != null) return "绑定失败（原因见动作栏）";
        return null;
    }

    public static void runtimeStopped(MinecraftServer server) {
        PICKED.clear();
    }
}
