package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.boss.BuiltinDefaults;
import io.github.noncontextual.playerecho.boss.BuiltinDefaults.Item;
import io.github.noncontextual.playerecho.boss.BuiltinDefaults.Kind;
import io.github.noncontextual.playerecho.boss.FactionTemplateLoader;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.Kits;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** 开发者面板「恢复默认」：只列本人改过的内置内容，一项一格；同一格连点两次才恢复，52 恢复当前筛选里的全部 */
public final class DefaultsPage extends PanelList<Item> {
    private static final List<String> FILTERS = List.of("全部", "召唤编制", "兵种替换", "Kit", "出兵");
    private static final String ALL = "*";
    /** 点过一次、等第二次确认的那一格；点别处就取消 */
    private String armed;

    private DefaultsPage(int id, Inventory inv, ServerPlayer viewer, State state, Runnable back) {
        super(id, inv, viewer, state, null, back);
    }

    static void open(ServerPlayer p, Runnable back) {
        open(p, State.FIRST, back);
    }

    private static void open(ServerPlayer p, State state, Runnable back) {
        show(p, Component.literal(PanelTitle.DEFAULTS), (id, inv) -> new DefaultsPage(id, inv, p, state, back));
    }

    @Override protected List<Item> rows() {
        return BuiltinDefaults.changed(viewer.getUUID()).stream()
                .filter(i -> state.filter() == 0 || i.kind().ordinal() == state.filter() - 1).toList();
    }

    @Override protected String ref(Item i) {
        return i.kind() + ":" + i.id();
    }

    private String title(Item i) {
        return switch (i.kind()) {
            case SQUADS -> SummonPanel.cardTitle(FactionTemplateLoader.builtin(i.id()));
            case TROOPS, STRIKE -> FactionDefs.name(i.id());
            case KIT -> Kits.builtinName(i.id());
        };
    }

    private ItemStack icon(Item i) {
        if (i.kind() == Kind.SQUADS) return FactionTemplateCards.icon(viewer, FactionTemplateLoader.builtin(i.id()), Items.WHITE_BANNER);
        if (i.kind() == Kind.STRIKE) return new ItemStack(Items.OBSIDIAN);
        if (i.kind() == Kind.TROOPS) return new ItemStack(Items.WHITE_BANNER);
        var kit = Kits.spawnKit(viewer.level().getServer(), i.id(), viewer.getUUID());
        return kit == null ? new ItemStack(Items.CHEST) : Kits.eraIcon(viewer.level().getServer(), kit);
    }

    @Override protected PanelCell card(Item i) {
        boolean sure = ref(i).equals(armed);
        return PanelCell.of(icon(i)).display().hideTooltipParts().name(title(i), sure ? ChatFormatting.GOLD : ChatFormatting.AQUA).glint(sure)
                .kv("类别", FILTERS.get(i.kind().ordinal() + 1), PanelCell.Tone.VALUE)
                .intro(switch (i.kind()) {
                    case SQUADS -> "每一行的 Bot 和人数改回默认，下次召唤生效";
                    case TROOPS -> "这支军队的兵种替换全部取消，下次召唤生效";
                    case KIT -> "背包、末影箱、单格设置和随机方案改回默认";
                    case STRIKE -> "开门、出兵、凋零轨道炮和 TNT 矿车的设置改回默认，存好的预设保留";
                });
    }

    @Override protected Component noun() {
        return Component.literal(PanelTitle.DEFAULTS);
    }

    @Override protected PanelClick.Kind manageKind(Item i) {
        return PanelClick.Kind.ACTION;
    }

    @Override protected Component manageLeft(Item i) {
        return Component.literal(ref(i).equals(armed) ? "确认恢复" : "恢复默认，要再点一次确认");
    }

    @Override protected void reopen(State state) {
        open(viewer, state, back);
    }

    @Override protected boolean manage(Item i, PanelClick.Click c) {
        confirm(ref(i), title(i), List.of(i));
        return false;
    }

    private void confirm(String key, String name, List<Item> items) {
        if (!key.equals(armed)) {
            armed = key;
            LeaderNotify.actionBar(viewer, name + "：再点一次恢复默认");
            return;
        }
        armed = null;
        boolean ok = BuiltinDefaults.reset(viewer.getUUID(), items);
        StrikeDrafts.drop(viewer.getUUID());
        LeaderNotify.result(viewer, ok, ok ? "已恢复默认：" + name : "保存失败，没恢复的还列在这里");
    }

    @Override protected boolean onClick(int slot, PanelClick.Click c) {
        if (slot != TAIL && shownAt(slot) == null) armed = null;
        return super.onClick(slot, c);
    }

    @Override protected void view(Item i, Runnable back) {}

    @Override protected List<Component> filters() {
        return FILTERS.stream().map(f -> (Component) Component.literal(f)).toList();
    }

    @Override protected Component backTo() {
        return Component.literal(PanelTitle.DEV);
    }

    @Override protected List<Component> help() {
        return List.of(Component.literal("只列你改过的内置内容，自建的不列也不动"), Component.literal("恢复前把旧设置备份在 config/playerecho/players"));
    }

    @Override protected PanelCell own(int slot) {
        int n = rows().size();
        if (slot != TAIL || n == 0) return null;
        boolean sure = ALL.equals(armed);
        return PanelCell.of(Items.WATER_BUCKET).name("全部恢复", ChatFormatting.GOLD).glint(sure)
                .kv("范围", FILTERS.get(state.filter()) + "，" + n + " 项", PanelCell.Tone.VALUE)
                .left(sure ? "确认恢复" : "恢复默认，要再点一次确认");
    }

    @Override protected boolean onOwn(int slot, PanelClick.Click c) {
        var items = rows();
        confirm(ALL, FILTERS.get(state.filter()) + "，" + items.size() + " 项", items);
        return false;
    }
}
