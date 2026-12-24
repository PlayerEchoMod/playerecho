package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.ArmyKits;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.kits.KitFamilies;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitIssue;
import io.github.noncontextual.playerecho.access.Perm;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Items;

import java.util.List;

/** 一个家族的时期页。领取与模板、外援的单选流程共用分页和拒绝原因。 */
public final class KitEraPage extends PanelMenu {

    private final SimpleContainer display;
    private final String family;
    private final Kits.Kit custom;
    private final List<String> ids;
    private final Runnable back;
    private final Kits.Kit[] shown = new Kits.Kit[PanelClick.GRID];
    List<String> visible;
    private int page, pages;

    private KitEraPage(int id, Inventory inventory, ServerPlayer viewer, SimpleContainer display, String family,
                       Kits.Kit custom, List<String> ids, Runnable back, int page) {
        super(MenuType.GENERIC_9x6, id, inventory, display, PanelClick.ROWS, viewer);
        this.display = display;
        this.family = family;
        this.custom = custom;
        this.ids = ids;
        this.back = back;
        this.page = page;
        render();
    }

    static void open(ServerPlayer player, String family, Kits.Kit custom, List<String> ids, Runnable back) {
        open(player, family, custom, ids, back, 0);
    }

    private static void open(ServerPlayer player, String family, Kits.Kit custom, List<String> ids, Runnable back,
                             int page) {
        PanelMenu.show(player, Component.literal(PanelTitle.KIT_ERA),
                (id, inv) -> new KitEraPage(id, inv, player, new SimpleContainer(PanelClick.SIZE), family, custom, ids, back, page));
    }

    public static int pages(int size) {
        return Math.max(1, (size + PanelClick.GRID - 1) / PanelClick.GRID);
    }

    public static <T> List<T> slice(List<T> all, int page) {
        int start = Math.clamp(page, 0, pages(all.size()) - 1) * PanelClick.GRID;
        return all.subList(start, Math.min(start + PanelClick.GRID, all.size()));
    }

    public int page() { return page; }

    @Override public PanelClick.Kind kindAt(int slot) {
        if (at(slot) >= 0) return PanelClick.Kind.EDITABLE;
        if (slot == PanelClick.BACK || slot == PanelClick.PREV || slot == PanelClick.NEXT) return PanelClick.Kind.ENTRY;
        if (slot == PanelClick.CONFIRM) return PanelClick.Kind.INFO;
        return null;
    }

    /** 这一格是本页第几套；空格、外圈和底行为 −1 */
    int at(int slot) {
        int i = PanelClick.index(slot);
        return i < visible.size() ? i : -1;
    }

    private boolean editable(Kits.Kit kit) {
        return kit != null && Perm.op(viewer) && !kit.isPack() && !KitIssue.isTokenOnlyKit(kit.builtin());
    }

    /** 仅发信物的首领 kit 在这里能领（只发信物，kit_token_oneclick_1216）；是否发得出写在格子的「信物」一行 */
    static String claimProblem(ServerPlayer player, Kits.Kit kit) {
        return Perm.kitClaim(player) ? null : Perm.KIT_DENIED;
    }

    String problem(int i) {
        String key = visible.get(i);
        String invalid = Kits.eraProblem(viewer.level().getServer(), key);
        if (invalid != null) return invalid;
        Kits.Kit kit = shown[i];
        if (kit == null) return custom == null ? "这套装备不可用" : "这套自建 Kit 已删除";
        return claimProblem(viewer, kit);
    }

    @Override protected boolean onClick(int slot, PanelClick.Click click) {
        if (slot == PanelClick.BACK) {
            back.run();
            return true;
        }
        if (slot == PanelClick.CONFIRM) {
            LeaderNotify.actionBar(viewer, "只能查看：" + (custom == null ? Kits.builtinName(family, io.github.noncontextual.playerecho.kits.Header.language(viewer.getUUID())) : custom.name()) + "（共 " + ids.size() + " 套时期）");
            return false;
        }
        if (slot == PanelClick.PREV || slot == PanelClick.NEXT) {
            if (pages == 1) LeaderNotify.actionBar(viewer, StrikePanel.unavailable("只有一页"));
            else page = PanelClick.turnPage(page, pages, slot);
            return false;
        }
        int i = at(slot);
        String key = visible.get(i);
        Kits.Kit kit = load(key);
        String problem = problem(i);
        if (click.right() && editable(kit) && Kits.eraProblem(viewer.level().getServer(), kit.builtin()) == null) problem = null;
        if (!getCarried().isEmpty()) problem = "鼠标上有物品，请先放回背包";
        if (problem == null && (kit == null || shown[i] == null || !Kits.sameListing(shown[i], kit))) problem = "这套装备已更新，请重新选择";
        if (problem != null) {
            LeaderNotify.actionBar(viewer, StrikePanel.unavailable(problem));
            return false;
        }
        if (click.right()) {
            if (!editable(kit)) return false;
            int returnPage = page;
            KitEditor.open(viewer, kit, click.shift(), () -> {
                if (custom != null && load(key) == null) back.run();
                else open(viewer, family, custom, ids, back, returnPage);
            });
            return true;
        }
        var claimed = ArmyKits.claimWithToken(viewer, kit);
        if (claimed.refused() != null) {
            LeaderNotify.actionBar(viewer, claimed.refused());
            return false;
        }
        String receipt = claimed.receipt();
        String claimFamily = KitFamilies.family(kit.builtin());
        if (KitFamilies.personFamily(claimFamily)) {
            if (Kits.rememberEra(viewer.getUUID(), claimFamily, key)) page = 0;
            else receipt += "。没有记住这次选择的时期，下次仍用原来的时期";
        }
        LeaderNotify.actionBar(viewer, receipt);
        return false;
    }

    private Kits.Kit load(String key) {
        MinecraftServer server = viewer.level().getServer();
        if (custom == null) return Kits.spawnKit(server, key, viewer.getUUID());
        List<Kits.Kit> kits = Kits.listing(server, viewer.getUUID(), id -> false).kits();
        int index = Kits.indexOf(kits, custom);
        return index < 0 ? null : kits.get(index);
    }

    @Override protected void settle() {
        render();
        sendAllDataToRemote();
    }

    private void render() {
        var server = viewer.level().getServer();
        for (int slot = 0; slot < PanelClick.SIZE; slot++) display.setItem(slot, StrikePanel.filler());
        String current = "";
        if (custom == null) {
            var armyEra = ArmyKits.armyPreset(viewer);
        current = KitFamilies.claimCurrent(family, ids, armyEra, viewer.getUUID());
        }
        pages = pages(ids.size());
        page = Math.clamp(page, 0, pages - 1);
        visible = slice(KitFamilies.ordered(ids, current), page);
        for (int i = 0; i < visible.size(); i++) {
            String key = visible.get(i);
            Kits.Kit kit = shown[i] = load(key);
            String period = custom == null ? KitFamilies.period(key) : "默认";
            String problem = problem(i);
            boolean edit = editable(kit) && Kits.eraProblem(server, key) == null;
            boolean blocked = problem != null && !edit;
            String name = family != null && family.startsWith("troop:null_wraith") ? Kits.builtinName(KitFamilies.defaultKit(family), io.github.noncontextual.playerecho.kits.Header.language(viewer.getUUID())) + "：" + period : period;
            PanelCell cell = (blocked ? PanelCell.of(Items.GRAY_STAINED_GLASS_PANE) : PanelCell.of(Kits.eraIcon(server, kit)).display())
                    .name(name, blocked ? ChatFormatting.GRAY : ChatFormatting.AQUA)
                    .glint(!blocked && key.equals(current))
                    .unavailable(blocked ? problem : null);
            if (blocked) cell.intro(PanelLore.desc(Kits.PERIOD_LINE + period, ChatFormatting.AQUA));
            else cell.period(Kits.PERIOD_LINE + period);
            cell.kv("来源", custom == null ? KitFamilies.source(key) : "自建", PanelCell.Tone.PLAIN)
                    .kv("当前", key.equals(current) ? "是" : "否", PanelCell.Tone.of(key.equals(current)));
            if (kit != null) cell.kv("物品", kit.items().stream().filter(stack -> !stack.isEmpty()).count() + " 件", PanelCell.Tone.PLAIN);
            KitPanel.tokenLine(cell, viewer, problem == null ? kit : null);
            if (problem == null) cell.left("领取");
            if (edit) cell.right("编辑背包（管理员）").shiftRight("编辑末影箱（管理员）");
            display.setItem(PanelClick.cell(i), cell.build());
        }
        PanelClick.renderPages(display, PanelClick.ROWS, page, pages);
        display.setItem(PanelClick.BACK, PanelClick.backCell("回到上一层").build());
        display.setItem(PanelClick.CONFIRM, PanelClick.infoCell(Component.literal(custom == null ? Kits.builtinName(family, io.github.noncontextual.playerecho.kits.Header.language(viewer.getUUID())) : custom.name()))
                .kv("时期", ids.size() + " 套", PanelCell.Tone.PLAIN).build());
    }
}
