package io.github.noncontextual.playerecho.ui;

import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.army.ArmyKits;
import io.github.noncontextual.playerecho.army.EntryStore;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.kits.KitFamilies;
import io.github.noncontextual.playerecho.kits.KitRandom;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitIssue;
import io.github.noncontextual.playerecho.kits.KitDrafts;
import io.github.noncontextual.playerecho.kits.KitPacks;
import io.github.noncontextual.playerecho.world.WorldState;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * pecho_ui_1214 §4.1 Kit 目录（/pecho 主面板 11、/playerecho kit）。管理模式按家族（XXX）折叠：L 领当前时期、R 开时期页；筛选同打法目录
 * （PanelCatalog.FILTER_KEYS）；「全部」一档的首行是
 * Totem of Dev（§4.2，L 领整套、R 编辑背包、Shift 右键编辑末影箱）；损坏的自建行右键连点两次删（过 §2.3）。底行 L0 另加 45 特殊物品、
 * 47 新建（L 复制一套预设、R 从空白开始，都先命名）、53 垃圾桶（只收鼠标上的物品，为此下半的玩家背包照原版拿放）。领 Kit 会清空背包，
 * 鼠标上有东西时面板格一律不执行。选择模式（Bot 的 Kit 格、复制源）按具体套装列出，回传 preset:&lt;id&gt; / custom:N，不领、不写默认时期。
 */
public final class KitPanel extends PanelList<KitPanel.Row> {
    public static final int SPECIAL = EXTRA, TRASH = TAIL, PREV = PanelClick.PREV, PAGE = PanelClick.PAGE, NEXT = PanelClick.NEXT;
    static final String DEV_REF = PresetCatalog.PRESET + KitPacks.DEV_LEADER;
    private static final Component NOUN = Component.literal("Kit");

    /**
     * 目录一行。kit = 此刻点了会领 / 编辑的那套（家族为当前时期，取不到为 null），current = 那套的内置 id；entry 为 null 的是损坏的自建行。
     * archive 只给自建
     */
    record Row(String ref, Kits.Kit kit, String current, KitPanelCatalog.Entry entry, KitDrafts.Archive archive, Kits.CorruptCustom corrupt) {
        String group() {
            return entry == null ? PresetCatalog.Entry.CUSTOM_GROUP : entry.group();
        }

        boolean dev() {
            return DEV_REF.equals(ref);
        }
    }

    private Kits.CorruptCustom confirmDelete;
    private JsonObject root = new JsonObject();

    private KitPanel(int id, Inventory inv, ServerPlayer viewer, State state, PanelPick pick, Runnable back) {
        super(id, inv, viewer, state, pick, back);
    }

    public static void open(ServerPlayer p) {
        open(p, (Runnable) null);
    }

    /** back = 51 返回去处（主面板）；null = 顶层，不画返回 */
    public static void open(ServerPlayer p, Runnable back) {
        open(p, State.FIRST, null, back);
    }

    /** 选择模式（Bot 的 Kit 格、复制源）：L 回传 preset:&lt;id&gt; / custom:N / 数据包 ns:path，R 只读详情，返回不改原值 */
    public static void pick(ServerPlayer p, PanelPick pick, Runnable back) {
        open(p, State.FIRST, pick, back);
    }

    private static void open(ServerPlayer p, State state, PanelPick pick, Runnable back) {
        show(p, pick == null ? Component.literal(PanelTitle.KITS) : PanelTitle.page("hint.select", NOUN), (id, inv) -> new KitPanel(id, inv, p, state, pick, back));
    }

    static String refOf(Kits.Kit kit) {
        return kit.isPack() ? KitPacks.packRef(kit.builtin()) : kit.isBuiltin() ? PresetCatalog.PRESET + kit.builtin() : PresetCatalog.CUSTOM + kit.no();
    }

    // ---------------- 条目 ----------------

    @Override
    protected List<Row> rows() {
        MinecraftServer server = viewer.level().getServer();
        int f = state.filter();
        root = WorldState.players().read(viewer.getUUID());
        List<Row> out = new ArrayList<>();
        if (pick != null) {
            for (var e : KitPanelCatalog.concrete(server, viewer.getUUID(), pick.presetsOnly())) {
                Row row = new Row(refOf(e.card()), e.card(), e.card().builtin(), e, archive(e.card()), null);
                if (shows(row, f)) out.add(row);
            }
            return out;
        }
        if (f == 0) {
            Kits.Kit dev = Kits.spawnKit(server, KitPacks.DEV_LEADER, viewer.getUUID());
            out.add(new Row(DEV_REF, dev, KitPacks.DEV_LEADER, new KitPanelCatalog.Entry(dev, null, List.of(), null), null, null));
        }
        var listing = KitPanelCatalog.list(server, viewer.getUUID());
        var era = ArmyKits.armyPreset(viewer);
        for (var e : listing.entries()) {
            String current = e.family() == null ? null : KitFamilies.claimCurrent(e.family(), e.eras(), era, viewer.getUUID());
            Kits.Kit kit = current == null ? e.card() : Kits.spawnKit(server, current, viewer.getUUID());
            Row row = new Row(refOf(e.card()), kit, current, e, archive(e.card()), null);
            if (shows(row, f)) out.add(row);
        }
        if (f == 0 || f == PanelCatalog.FILTER_KEYS.indexOf("custom"))
            for (var bad : listing.corrupt()) out.add(new Row("corrupt:" + bad.key(), null, null, null, null, bad));
        return out;
    }

    private KitDrafts.Archive archive(Kits.Kit kit) {
        return kit.isBuiltin() ? null : KitDrafts.archive(root, kit.no());
    }

    /** 「在用中」只看自建 kit 有没有被引用 */
    private boolean shows(Row r, int f) {
        if (f == PanelCatalog.USED) return r.kit() != null && !r.kit().isBuiltin() && !r.kit().isPack() && EntryStore.kitInUse(viewer.getUUID(), root, r.kit().no());
        return f <= 0 || f > PresetCatalog.Entry.GROUPS.size() || PresetCatalog.Entry.GROUPS.get(f - 1).equals(r.group());
    }

    @Override
    protected String ref(Row r) {
        return r.ref();
    }

    @Override
    protected String fold(Row r) {
        return r.entry() == null ? null : r.entry().fold();
    }

    /** 过期：当前时期换了、内容改了、损坏行变了 */
    @Override
    protected boolean same(Row shown, Row now) {
        if (shown.corrupt() != null) return shown.corrupt().sameRow(now.corrupt());
        if (shown.kit() == null || now.kit() == null) return shown.kit() == now.kit() && Objects.equals(shown.current(), now.current());
        return Objects.equals(shown.current(), now.current()) && Kits.sameListing(shown.kit(), now.kit());
    }

    @Override
    protected PanelCell card(Row r) {
        MinecraftServer server = viewer.level().getServer();
        if (r.corrupt() != null) {
            PanelCell cell = PanelCell.of(Items.BARRIER).name("无法读取 Kit", ChatFormatting.GRAY).unavailable("无法读取")
                    .kv("编号", r.corrupt().key(), PanelCell.Tone.PLAIN);
            return pick == null ? cell.right(PanelLore.tr(r.corrupt().sameRow(confirmDelete) ? "edit.again" : "edit.delete")) : cell;
        }
        String problem = pick == null ? claimProblem(r) : null;
        if (r.dev()) {
            PanelCell cell = PanelCell.of(Items.TOTEM_OF_UNDYING).name(PanelLore.tr("kit.dev"), nameColor(null))
                    .unavailable(problem).about(PanelLore.tr("kit.dev_hint"));
            if (r.kit() != null && r.kit().edited()) cell.mark(PanelLore.tr("edit.changed"));
            if (r.kit() != null) cell.kv("末影箱", r.kit().ender() == null ? "没有设置" : "已设置", PanelCell.Tone.unset(r.kit().ender() == null));
            if (problem == null) cell.left("领取");
            return cell.right(PanelLore.tr("kit.gear")).shiftRight(PanelLore.tr("kit.ender"));
        }
        Kits.Kit kit = r.kit();
        var entry = r.entry();
        Kits.Kit card = entry.card();
        String name = (card.isBuiltin() || card.isPack() ? "" : Kits.Category.CUSTOM.label + " #" + card.no() + " ") + entry.name() + (kit != null && kit.edited() ? "（已修改）" : "");
        boolean blocked = kit == null || problem != null && Perm.kitClaim(viewer);
        PanelCell cell = (blocked ? PanelCell.of(Items.GRAY_STAINED_GLASS_PANE) : PanelCell.of(kit.icon(server)).display())
                .name(name, nameColor(entry.group())).unavailable(blocked ? problem : null);
        if (r.current() != null) cell.period(Kits.periodLine(r.current()));
        cell.intro(groupDesc(entry.group()));
        if (card.isPack()) {
            cell.kv("来源", KitPacks.packRef(card.builtin()), PanelCell.Tone.PLAIN);
        } else if (card.isBuiltin()) {
            String faction = Kits.label(card).faction();
            cell.kv("阵营", faction, PanelCell.Tone.unset("无".equals(faction)));
        } else if (r.archive() != null && r.archive().category() != null) cell.kv(PanelLore.tr("kit.archive"), KitEditor.archiveName(r.archive().category()), PanelCell.Tone.VALUE);
        if (entry.eras().size() > 1) cell.kv("时期", entry.eras().size() + " 套", PanelCell.Tone.PLAIN);
        tokenLine(cell, viewer, pick == null && problem == null ? kit : null);
        if (kit != null) {
            cell.kv("末影箱", kit.ender() == null ? "没有设置" : "已设置", PanelCell.Tone.unset(kit.ender() == null));
            String plan = KitRandom.binding(root, Kits.spawnRef(kit));
            if (plan != null) cell.kv(PanelLore.tr("plan.title"), Component.literal(KitRandomPage.planName(root, plan)), PanelCell.Tone.VALUE);
        }
        List<String> warnings = pick == null && kit != null ? KitIssue.botWarnings(kit.builtin(), kit.items()) : List.of();
        if (!warnings.isEmpty()) {
            List<Component> block = new ArrayList<>(List.of(PanelLore.desc("装备提示（不包括末影箱里的补给）", ChatFormatting.YELLOW)));
            for (String w : warnings) block.add(PanelLore.desc(w));
            cell.block(block);
        }
        if (pick != null) return cell;
        if (problem == null) cell.left(PanelLore.tr("kit.claim"));
        return cell.right("查看时期");
    }

    /** 首领 kit 格写出这一下对信物做什么（kit_token_oneclick_1216），时期页同用 */
    static void tokenLine(PanelCell cell, ServerPlayer viewer, Kits.Kit kit) {
        var step = kit == null ? null : ArmyKits.tokenStep(viewer, kit);
        if (step != null) cell.kv("信物", step.cell(), step.issue() ? PanelCell.Tone.VALUE : PanelCell.Tone.WARN);
    }

    private String claimProblem(Row r) {
        String problem = r.current() == null ? null : Kits.eraProblem(viewer.level().getServer(), r.current());
        if (problem == null && r.kit() == null) problem = "当前时期不可用";
        return problem == null ? KitEraPage.claimProblem(viewer, r.kit()) : problem;
    }

    @Override
    protected Component noun() {
        return NOUN;
    }

    @Override
    protected void reopen(State state) {
        open(viewer, state, pick, back);
    }

    @Override
    protected boolean manage(Row r, PanelClick.Click c) {
        if (r.corrupt() != null) {
            if (!c.right()) return false;
            if (r.corrupt().sameRow(confirmDelete)) {
                confirmDelete = null;
                LeaderNotify.actionBar(viewer, KitDrafts.deleteCorrupt(viewer.getUUID(), r.corrupt()) ? "已删除 " + r.corrupt().key() : "删除失败：仍在使用或存档未更新");
            } else confirmDelete = r.corrupt();
            return false;
        }
        confirmDelete = null;
        if (c.right() && r.dev()) {
            KitEditor.open(viewer, r.kit(), c.shift(), here());
            return true;
        }
        if (c.right()) {
            var e = r.entry();
            KitEraPage.open(viewer, e.family(), e.family() == null ? r.kit() : null, e.family() == null ? List.of("") : e.eras(), here());
            return true;
        }
        String problem = claimProblem(r);
        var claimed = problem == null ? ArmyKits.claimWithToken(viewer, r.kit()) : null;
        if (problem == null) problem = claimed.refused();
        LeaderNotify.actionBar(viewer, problem != null ? StrikePanel.unavailable(problem)
                : r.dev() ? "已领取 " + Tokens.devName(viewer.getScoreboardName()) : claimed.receipt());
        return false;
    }

    @Override
    protected void view(Row r, Runnable back) {
        KitEditor.view(viewer, r.kit(), back);
    }

    @Override
    protected void beforeClick(int slot, PanelClick.Click click) {
        if (click == null || !click.right() || shownAt(slot) == null) confirmDelete = null;
    }

    @Override
    protected List<Component> filters() {
        return PanelCatalog.filterNames(pick != null && pick.presetsOnly());
    }

    @Override
    protected List<Component> help() {
        if (pick != null) return List.of(PanelLore.desc("点击一套 Kit 来选择它，不会领取到背包"));
        return List.of(PanelLore.desc("领取 Kit 会清空背包，首领信物会保留"), PanelLore.desc("领取首领的 Kit 会同时领到信物，格子上写着这次发不发"), PanelLore.tr("kit.replace"), PanelLore.desc("给自建的 Kit 设置归类标签后，它也会出现在对应的筛选里"));
    }

    // ---------------- 底行：特殊物品、新建、垃圾桶 ----------------

    @Override
    protected PanelCell own(int slot) {
        return switch (slot) {
            case SPECIAL -> Perm.op(viewer)
                    ? PanelCell.of(Items.ENDER_PEARL).name("特殊物品", ChatFormatting.AQUA).intro("首领信物、特殊道具，以及有名字的武器、盾牌和盔甲").left("打开特殊物品（仅管理员可领）")
                    : PanelCell.of(Items.GRAY_STAINED_GLASS_PANE).name("特殊物品", ChatFormatting.GRAY).unavailable(Perm.OPS_ONLY);
            case CREATE -> createCell().intro("复制一套预设或从空白开始").left("复制预设").right(PanelLore.tr("kit.blank"));
            case TRASH -> PanelCell.of(Items.LAVA_BUCKET).name("垃圾桶", ChatFormatting.AQUA).intro("先用鼠标拿起物品，再点击这里。整组物品会被销毁，不能找回")
                    .kv("销毁信物", "你会失去首领身份（Bot 留在原地）", PanelCell.Tone.WARN).left("销毁手持物品").right("同左键");
            default -> null;
        };
    }

    @Override
    protected PanelClick.Kind ownKind(int slot) {
        return slot == CREATE ? PanelClick.Kind.EDITABLE : PanelClick.Kind.ACTION;
    }

    @Override
    protected boolean onOwn(int slot, PanelClick.Click c) {
        switch (slot) {
            case SPECIAL -> SpecialItemsPanel.open(viewer, here());
            case CREATE -> {
                if (c.right()) named(viewer, null, here());
                else pick(viewer, PanelPick.copySource(this::copy), here());
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private void copy(String ref) {
        MinecraftServer server = viewer.level().getServer();
        Kits.Kit source = ref.startsWith(PresetCatalog.PRESET) ? Kits.spawnKit(server, ref.substring(PresetCatalog.PRESET.length()), viewer.getUUID()) : null;
        if (source == null) {
            LeaderNotify.actionBar(viewer, PanelLore.tr("edit.stale"));
            reopen(state);
        } else named(viewer, source, here());
    }

    /** /playerecho kit new：同 47 右键，命名后进空白背包编辑页，取消或保存后回 Kit 目录 */
    public static void create(ServerPlayer p) {
        named(p, null, () -> open(p));
    }

    /** 47：命名后进背包编辑页；source = 复制的那套（物品、箱内容与单格设置快照，方案只复制引用，不含信物），null = 空白 */
    private static void named(ServerPlayer viewer, Kits.Kit source, Runnable back) {
        NameInputPanel.open(viewer, PanelLore.tr("nav.create", NOUN), source == null ? "" : source.name(), Squad::validName,
                p -> p == viewer && Perm.op(viewer), name -> KitEditor.create(viewer, source == null
                        ? new KitDrafts.Draft(name, Kits.empty(), null, null, null, null)
                        : new KitDrafts.Draft(name, withoutTokens(source.items()), source.ender() == null ? null : withoutTokens(source.ender()), null, null,
                                KitRandom.binding(WorldState.players().read(viewer.getUUID()), Kits.spawnRef(source)),
                                KitRandom.cells(WorldState.players().read(viewer.getUUID()), Kits.spawnRef(source))), back), back);
    }

    private static List<ItemStack> withoutTokens(List<ItemStack> items) {
        List<ItemStack> out = new ArrayList<>(items.size());
        for (ItemStack s : items) out.add(Tokens.isToken(s) ? ItemStack.EMPTY : s.copy());
        return out;
    }

    @Override
    protected boolean pocket() {
        return pick == null;
    }

    @Override
    protected boolean raw(int slot, int button, ClickType action) {
        if (pick != null) return false;
        if (slot == TRASH) {
            trash(button, action);
            return true;
        }
        if (slot < 0 || slot >= PanelClick.SIZE || getCarried().isEmpty() || inv.getItem(slot).is(Items.BLACK_STAINED_GLASS_PANE)) return false;
        // 领 kit 会清空背包，鼠标上的东西不在背包里：只在鼠标空着时执行面板格
        LeaderNotify.actionBar(viewer, "鼠标上有物品：先放回背包或扔进垃圾桶");
        return true;
    }

    private void trash(int button, ClickType action) {
        ItemStack held = getCarried();
        if (held.isEmpty() || !PanelClick.cursorDrop(action, button)) {
            LeaderNotify.actionBar(viewer, held.isEmpty() ? "垃圾桶：先用鼠标拿起要销毁的物品，再点这里" : "垃圾桶：用左键或右键点");
            return;
        }
        String armyId = Tokens.validArmy(held);
        LeaderArmy army = armyId == null ? null : LeaderArmy.byId(armyId);
        String msg;
        if (army == null) msg = "已销毁 " + held.getHoverName().getString() + " ×" + held.getCount();
        else if (viewer.getUUID().equals(army.leader)) msg = "已销毁 " + army.label() + " 信物：你不再是 " + army.label() + " 的首领，Bot 留在原地";
        else msg = "已销毁 " + army.label() + " 信物";
        setCarried(ItemStack.EMPTY);
        LeaderNotify.actionBar(viewer, msg);
    }

    private static String groupDesc(String group) {
        return switch (group == null ? "" : group) {
            case "person" -> "具名角色专属装备与道具";
            case "troop" -> "阵营兵种标准制式装备";
            case "mctiers" -> "标准 PvP 练习套装";
            case PresetCatalog.Entry.PACK -> "数据包提供的装备";
            case PresetCatalog.Entry.CUSTOM_GROUP -> "玩家自定义保存的装备";
            default -> "首领装备";
        };
    }

    /** kit 名字按分组上色（AC-KIT-4）：不用红 / 绿区分；Dev 等保留键为紫 */
    static ChatFormatting nameColor(String group) {
        return switch (group == null ? "" : group) {
            case "person" -> ChatFormatting.GOLD;
            case "troop" -> ChatFormatting.AQUA;
            case "mctiers" -> ChatFormatting.BLUE;
            case PresetCatalog.Entry.PACK, PresetCatalog.Entry.CUSTOM_GROUP -> ChatFormatting.WHITE;
            default -> ChatFormatting.DARK_PURPLE;
        };
    }
}
