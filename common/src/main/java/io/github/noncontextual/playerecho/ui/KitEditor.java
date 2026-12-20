package io.github.noncontextual.playerecho.ui;

import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.army.ArmyKits;
import io.github.noncontextual.playerecho.army.EntryStore;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.KitRandom;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitIssue;
import io.github.noncontextual.playerecho.kits.KitDrafts;
import io.github.noncontextual.playerecho.kits.KitPacks;
import io.github.noncontextual.playerecho.world.WorldState;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

/**
 * pecho_ui_1214 §4.1 / §4.2 Kit 的背包页与末影箱页，两区各自保存。0–40（背包：快捷栏、主包、头胸腿脚、副手）/ 0–26（末影箱）照原版拿放，
 * 放进来的东西归草稿；其余是面板格：E0 之外 41 / 31 说明、44 随机方案（L 选方案、R 编辑当前方案）、46 用我的装备、47 清空、48 归档标签（仅自建）。
 * 图标、改名、归档都回填同一份草稿，53 一次写入本区；45 / Esc 不保存，按原版转移记账退还放进来的、收回拿走的。去铁砧、方案页、选项表前背包区不能有未保存的改动。
 * 内置与 Dev 存个人覆盖，42、43 锁定，51 撤销本区覆盖；自建背包页 51 删条目（§2.3），末影箱页 51 取消箱定义。末影箱没设时原样保存仍是没设，点过「清空」才存空箱。
 * Dev（KitPacks.DEV_LEADER）的 40 格是锁定的信物展示，禁放禁取，存档里永远为空；44、48 不开。信物放进别的格不存，保存后退还。
 * 背包页 Shift + 右键一格进单格设置（§4.4 第 2 层，{@link KitCellPage}）；设过的格画出来多一行金色「已单独设置」，拿放和回填草稿前先换回原物。
 */
public final class KitEditor extends PanelEditor<KitDrafts.Draft> {
    private static final int OFFHAND = 40, LABEL = 41, ENDER_LABEL = 31, RANDOM = 44, MINE = 46, CLEAR = 47, ARCHIVE = 48;
    private static final String[] ROW5 = {"头盔", "胸甲", "护腿", "靴子", "副手"};
    private static final String FAILED = "未保存：无法写入存档，请稍后重试";

    /** 一次编辑（跨铁砧、子页的重开）共用：写入成功后关界面不再还原背包 */
    private static final class Session {
        boolean committed;
    }

    private static final class Moved {
        final ItemStack kind;
        int net;

        Moved(ItemStack item) {
            this.kind = item.copyWithCount(1);
        }
    }

    /** 编辑哪一套：内置 id / custom:N（Kits.spawnRef）；新建为 null */
    private final String ref;
    private final boolean ender, dev, custom;
    private final int size;
    private final Session session;
    /** 物品区与玩家（背包 + 光标）之间按种类与组件记的净转移，正 = 玩家从物品区拿走；没保存就关时多退少补，打开后另得、扔掉的东西不碰 */
    private final List<Moved> moved = new ArrayList<>();
    /** 打开时玩家身上的物品：退还时原位空着就放回原位 */
    private final List<ItemStack> opened;
    /** 画出来带金色说明的格：shown 是箱子里那件，plain 是原物 */
    private final ItemStack[] shown = new ItemStack[Kits.SIZE], plain = new ItemStack[Kits.SIZE];
    private boolean armed, closed;

    private KitEditor(int id, Inventory inv, ServerPlayer viewer, PanelDraft<KitDrafts.Draft> draft, String ref, boolean ender, Session session) {
        super(id, inv, viewer, draft, 0);
        this.ref = ref;
        this.ender = ender;
        this.dev = KitPacks.DEV_LEADER.equals(ref);
        this.custom = ref == null || ref.startsWith(PresetCatalog.CUSTOM);
        this.size = ender ? Kits.ENDER_SIZE : Kits.SIZE;
        this.session = session;
        this.opened = Kits.snapshotAll(viewer);
        // 可编辑区以外的格（含 Dev 的 40）锁死：拖拽、双击收集、快速移动都放不进也拿不走
        for (int i = 0; i < PanelClick.SIZE; i++) {
            if (i < size && !(dev && !ender && i == OFFHAND)) continue;
            Slot old = slots.get(i);
            Slot locked = new Slot(this.inv, i, old.x, old.y) {
                @Override
                public boolean mayPlace(ItemStack stack) {
                    return false;
                }

                @Override
                public boolean mayPickup(Player player) {
                    return false;
                }
            };
            locked.index = i;
            slots.set(i, locked);
        }
    }

    /** 目录 / 时期页的 R、Shift 右键：编辑一套已存在的（ender = 末影箱页）；back = 返回去处 */
    public static void open(ServerPlayer p, Kits.Kit kit, boolean ender, Runnable back) {
        if (KitIssue.isTokenOnlyKit(kit.builtin())) {
            LeaderNotify.actionBar(p, ArmyKits.TOKEN_ONLY);
            return;
        }
        MinecraftServer server = p.level().getServer();
        UUID owner = p.getUUID();
        String ref = Kits.spawnRef(kit);
        KitDrafts.Draft saved = KitDrafts.draft(server, owner, kit);
        if (saved == null) {
            back.run();
            return;
        }
        Session session = new Session();
        Function<KitDrafts.Draft, String> remove = kit.isBuiltin() || ender ? d -> KitDrafts.reset(server, owner, ref, ender) ? null : FAILED
                : d -> EntryStore.delete(owner, EntryStore.KITS, kit.no());
        display(p, ref, ender, PanelDraft.edit(saved, () -> KitDrafts.draft(server, owner, kit), d -> {
            if (!KitDrafts.save(server, owner, ref, ender, d)) return FAILED;
            session.committed = true;
            return null;
        }, remove, back), session);
    }

    /** 目录 47：start 是命名后的空白或复制来的草稿，首次保存才分配编号；取消不留任何东西 */
    static void create(ServerPlayer p, KitDrafts.Draft start, Runnable back) {
        Session session = new Session();
        MinecraftServer server = p.level().getServer();
        display(p, null, false, PanelDraft.create(start, d -> {
            if (KitDrafts.create(server, p.getUUID(), d) == 0) return FAILED;
            session.committed = true;
            return null;
        }, back), session);
    }

    /** 选择模式 R：只读详情 */
    static void view(ServerPlayer p, Kits.Kit kit, Runnable back) {
        KitDrafts.Draft value = kit == null ? null : KitDrafts.draft(p.level().getServer(), p.getUUID(), kit);
        if (value == null) back.run();
        else display(p, Kits.spawnRef(kit), false, PanelDraft.view(value, null, back), new Session());
    }

    /** 分享码导入前的只读预览 */
    static void view(ServerPlayer p, KitDrafts.Draft draft, Runnable back) {
        display(p, null, false, PanelDraft.view(draft, null, back), new Session());
    }

    /** 指令（/playerecho kit edit / ender）：按 Kits.list 的下标，返回 Kit 目录 */
    public static void open(ServerPlayer p, int index) {
        open(p, index, false);
    }

    public static void open(ServerPlayer p, int index, boolean ender) {
        List<Kits.Kit> kits = Kits.list(p.level().getServer(), p.getUUID());
        if (index < 0 || index >= kits.size()) {
            if (p.containerMenu != p.inventoryMenu) p.closeContainer();
            return;
        }
        open(p, kits.get(index), ender, () -> KitPanel.open(p));
    }

    private static void display(ServerPlayer p, String ref, boolean ender, PanelDraft<KitDrafts.Draft> draft, Session session) {
        show(p, Component.literal(ender ? PanelTitle.KIT_ENDER : PanelTitle.KIT_ITEMS), (id, inv) -> new KitEditor(id, inv, p, draft, ref, ender, session));
    }

    @Override
    protected void reopen(int page) {
        display(viewer, ref, ender, draft, session);
    }

    // ---------------- 物品区：原版拿放，点完回填草稿 ----------------

    private boolean area(int slot) {
        return slot >= 0 && slot < size && !(dev && !ender && slot == OFFHAND);
    }

    @Override
    protected boolean pocket() {
        return true;
    }

    /** 拿出来的 Kit 区物品扔进世界后关页收不回，等于凭空复制 */
    @Override
    protected boolean throwsToWorld() {
        return false;
    }

    @Override
    protected boolean raw(int slot, int button, ClickType action) {
        if (slot >= 0 && slot < PanelClick.SIZE && !area(slot)) return false;
        // 拖拽的头尾包也是 -999，要放行；丢进世界的一律不做（见 throwsToWorld）
        if (slot == SLOT_CLICKED_OUTSIDE && !PanelClick.drag(action) || PanelClick.throwKey(action)) return true;
        undecorate();
        if (draft.readOnly() || PanelClick.clone(action)) return true;
        if (!Perm.op(viewer)) {
            LeaderNotify.actionBar(viewer, Perm.OPS_ONLY);
            return true;
        }
        if (PanelClick.quickMove(action) && button == 1 && slot >= 0 && slot < size && !ender && !dev) return cell(slot);
        List<ItemStack> before = playerSide();
        if (PanelClick.quickMove(action)) quickMove(slot);
        else vanillaClick(slot, button, action);
        List<ItemStack> after = playerSide();
        for (ItemStack s : before) record(s, -s.getCount());
        for (ItemStack s : after) record(s, s.getCount());
        return true;
    }

    /** 下半背包的原版拿放、丢弃不经这里：它们不跨物品区，光标算玩家这边 */
    private List<ItemStack> playerSide() {
        List<ItemStack> items = Kits.snapshotAll(viewer);
        items.add(getCarried().copy());
        return items;
    }

    private void record(ItemStack item, int count) {
        if (item.isEmpty() || count == 0) return;
        Moved found = null;
        for (Moved m : moved) if (ItemStack.isSameItemSameComponents(m.kind, item)) found = m;
        if (found == null) moved.add(found = new Moved(item));
        found.net += count;
    }

    /** 46 / 47 整区重写前，把放进来的信物还给玩家（信物不进 kit，保存时也只在物品区里找它退） */
    private void returnTokens() {
        for (int i = 0; i < size; i++) {
            ItemStack s = inv.getItem(i);
            if (!Tokens.isToken(s)) continue;
            inv.setItem(i, ItemStack.EMPTY);
            record(s, s.getCount());
            if (!viewer.getInventory().add(s.copy())) viewer.drop(s.copy(), false);
        }
    }

    /** 没保存：拿走的从玩家身上收回，放进来的退还（打开时的原位空着放原位，背包满了原版掉落） */
    private void undo() {
        Inventory own = viewer.getInventory();
        for (Moved m : moved) {
            for (int i = 0; m.net > 0 && i < own.getContainerSize(); i++)
                if (ItemStack.isSameItemSameComponents(own.getItem(i), m.kind)) m.net -= own.removeItem(i, m.net).getCount();
            while (m.net < 0) {
                ItemStack back = m.kind.copyWithCount(Math.min(-m.net, m.kind.getMaxStackSize()));
                m.net += back.getCount();
                int home = -1;
                for (int i = 0; i < Inventory.INVENTORY_SIZE && home < 0; i++)
                    if (own.getItem(i).isEmpty() && ItemStack.isSameItemSameComponents(opened.get(i), m.kind)) home = i;
                if (home >= 0) own.setItem(home, back);
                else if (!own.add(back)) viewer.drop(back, false);
            }
        }
        moved.clear();
        viewer.inventoryMenu.broadcastChanges();
    }

    /** Shift 点击：物品区 → 玩家背包，玩家背包 → 物品区 */
    private void quickMove(int slot) {
        if (slot < 0 || slot >= slots.size()) return;
        Slot from = slots.get(slot);
        if (!from.hasItem() || !from.mayPickup(viewer)) return;
        ItemStack stack = from.getItem();
        boolean moved = slot < PanelClick.SIZE ? moveItemStackTo(stack, PanelClick.SIZE, slots.size(), true) : moveItemStackTo(stack, 0, size, false);
        if (!moved) return;
        if (stack.isEmpty()) from.setByPlayer(ItemStack.EMPTY);
        else from.setChanged();
    }

    private List<ItemStack> section(KitDrafts.Draft d) {
        return ender ? d.ender() : d.items();
    }

    /** 背包页 Shift + 右键：这一格的单独设置；空格不开，背包有未保存的改动先保存 */
    private boolean cell(int slot) {
        if (!Perm.op(viewer)) return true;
        if (inv.getItem(slot).isEmpty()) LeaderNotify.actionBar(viewer, PanelLore.tr("kitb.cell.empty"));
        else if (dirtyGear()) LeaderNotify.actionBar(viewer, PanelLore.tr("edit.dirty"));
        else KitCellPage.open(viewer, draft, slot, () -> reopen(page));
        return true;
    }

    private void undecorate() {
        for (int i = 0; i < shown.length; i++) {
            if (shown[i] != null && inv.getItem(i) == shown[i]) inv.setItem(i, plain[i]);
            shown[i] = plain[i] = null;
        }
    }

    /** 物品区现状写回草稿；末影箱没设且仍全空时保持没设 */
    private void sync() {
        if (draft.readOnly() || closed) return;
        undecorate();
        List<ItemStack> now = new ArrayList<>(size);
        for (int i = 0; i < size; i++) now.add(area(i) ? inv.getItem(i).copy() : ItemStack.EMPTY);
        KitDrafts.Draft d = draft.value();
        if (!ender) draft.set(d.withItems(now));
        else if (d.ender() != null || now.stream().anyMatch(s -> !s.isEmpty())) draft.set(d.withEnder(now));
    }

    /** 本区物品与打开时不同（换页前须先保存，免得放进来的物品跟着还原的背包复制一份） */
    private boolean dirtyGear() {
        return !Kits.sameItems(section(draft.origin()), section(draft.value()));
    }

    @Override
    protected void beforeClick(int slot, PanelClick.Click click) {
        super.beforeClick(slot, click);
        if (slot != DELETE || click == null) armed = false;
        sync();
    }

    @Override
    protected void refused() {
        super.refused();
        armed = false;
    }

    @Override
    protected String refusal(int slot, PanelClick.Click click) {
        if (slot != RENAME || !hasName() || !dirtyGear()) return null;
        LeaderNotify.actionBar(viewer, PanelLore.tr("edit.dirty"));
        return "";
    }

    @Override
    protected boolean onClick(int slot, PanelClick.Click c) {
        if (slot == DELETE && draft.deletable()) armed = !armed;
        return super.onClick(slot, c);
    }

    @Override
    public void removed(Player player) {
        if (closed) return;
        closed = true;
        boolean undo = !session.committed && !draft.readOnly();
        ItemStack held = getCarried();
        if (undo && !held.isEmpty()) {
            // 光标上的东西原版会塞回背包或掉地上；没保存时按记账处理，免得掉出去的物品区物品收不回来
            record(held, -held.getCount());
            setCarried(ItemStack.EMPTY);
        }
        super.removed(player);
        if (undo) undo();
        else if (session.committed) for (int i = 0; i < size; i++) {
            ItemStack s = inv.getItem(i);
            if (Tokens.isToken(s) && !viewer.getInventory().add(s.copy())) viewer.drop(s.copy(), false);
        }
        inv.clearContent();
    }

    @Override
    protected void settle() {
        if (!closed) super.settle();
    }

    // ---------------- 面板格 ----------------

    @Override
    protected void content() {
        KitDrafts.Draft d = draft.value();
        List<ItemStack> items = section(d);
        java.util.Arrays.fill(shown, null);
        for (int i = 0; i < size; i++) {
            ItemStack s = items == null || i >= items.size() ? ItemStack.EMPTY : items.get(i).copy();
            if (!ender && !s.isEmpty() && d.cells().has(Integer.toString(i))) {
                plain[i] = s;
                s = s.copy();
                s.set(DataComponents.LORE, s.getOrDefault(DataComponents.LORE, ItemLore.EMPTY)
                        .withLineAdded(PanelLore.tr("kitb.cell.set").withStyle(st -> st.withItalic(false).withColor(ChatFormatting.GOLD))));
                shown[i] = s;
            }
            inv.setItem(i, s);
        }
        boolean edit = !draft.readOnly();
        if (ender) {
            inv.setItem(ENDER_LABEL, StrikePanel.cell(Items.ENDER_CHEST, "↑ 末影箱 27 格", ChatFormatting.GRAY)
                    .intro(d.ender() == null ? "没有设置。放入物品或点击「清空」，再保存，就会设置末影箱" : "领取 Kit 时，替换玩家的整个末影箱").build());
        } else {
            if (dev) inv.setItem(OFFHAND, PanelCell.of(Items.TOTEM_OF_UNDYING).name(PanelLore.tr("kit.dev"), ChatFormatting.AQUA).about(PanelLore.tr("kit.locked")).build());
            List<ItemStack> main = items.subList(0, 36);
            inv.setItem(LABEL, StrikePanel.cell(Items.OAK_SIGN, "← 第 5 行", ChatFormatting.GRAY)
                    .intro(String.join(" / ", ROW5)).intro("第 1 行 = 快捷栏，第 2-4 行 = 背包").intro(reserveHint(main)).build());
            if (edit && !custom) {
                inv.setItem(ICON, locked(PanelCell.of(Kits.spawnKit(viewer.level().getServer(), ref, viewer.getUUID()) instanceof Kits.Kit k
                        ? k.icon(viewer.level().getServer()) : new ItemStack(Items.CHEST)).display(), "edit.icon"));
                inv.setItem(RENAME, locked(PanelCell.of(Items.NAME_TAG).kv(PanelLore.tr("edit.rename"), Component.literal(d.name()), PanelCell.Tone.VALUE), "edit.rename"));
            }
            if (edit) inv.setItem(RANDOM, dev ? locked(PanelCell.of(Items.ENCHANTING_TABLE), "plan.title") : randomCell());
            if (edit && custom) inv.setItem(ARCHIVE, archiveCell(d.archive()));
        }
        if (!edit) return;
        inv.setItem(MINE, ender
                ? note(Items.ENDER_EYE, "用我的末影箱", "复制你的末影箱，替换全部 27 格", "你的末影箱不动")
                : note(Items.ARMOR_STAND, "用我身上的装备", "复制身上的装备，替换全部格子", "你身上的物品不动"));
        inv.setItem(CLEAR, note(Items.BUCKET, "清空", "清空全部格子", ender ? "保存后领取会清空末影箱" : "清空 Kit 全部格子"));
    }

    private static ItemStack locked(PanelCell cell, String nameKey) {
        return cell.name(PanelLore.tr(nameKey), ChatFormatting.GRAY).unavailable(PanelLore.tr("edit.locked")).build();
    }

    private static ItemStack note(net.minecraft.world.item.Item icon, String name, String left, String... intro) {
        PanelCell cell = StrikePanel.cell(icon, name, ChatFormatting.AQUA);
        for (String line : intro) cell.intro(line);
        return cell.left(left).build();
    }

    private ItemStack randomCell() {
        JsonObject root = WorldState.players().read(viewer.getUUID());
        String plan = ref == null ? draft.value().plan() : KitRandom.binding(root, ref);
        if (plan == null) plan = KitRandom.NONE;
        int steps = KitRandom.enabled(KitRandom.effective(root, plan)).size();
        PanelCell cell = PanelCell.of(Items.ENCHANTING_TABLE).name(PanelLore.tr("plan.title"), ChatFormatting.AQUA)
                .about(PanelLore.tr("plan.summary", KitRandomPage.planName(root, plan), steps)).glint(steps > 0);
        if (ref == null) cell.about(PanelLore.tr("edit.dirty"));
        return cell.left(PanelLore.tr("plan.choose")).right(PanelLore.tr("plan.edit")).build();
    }

    /** 自建 kit 的归档类别名（只显示，不再参与目录筛选：ontology §2.1 筛选按内置键分组） */
    static Component archiveName(Kits.Category c) {
        return PanelLore.tr("filter." + switch (c) {
            case LEADER -> "leader";
            case TROOP -> "troop";
            case FREAK -> "freak";
            case PERSON -> "person";
            case TIER -> "tier";
            case CUSTOM -> "custom";
        });
    }

    private ItemStack archiveCell(KitDrafts.Archive a) {
        List<String> factions = a == null ? List.of() : a.factions().stream().map(KitEditor::factionName).toList();
        return PanelCell.of(Items.WRITABLE_BOOK).name(PanelLore.tr("kit.archive"), ChatFormatting.AQUA)
                .kv(PanelLore.tr("nav.filter"), a == null || a.category() == null ? PanelLore.tr("filter.none") : archiveName(a.category()), PanelCell.Tone.VALUE)
                .kv(PanelLore.tr("nav.faction"), factions.isEmpty() ? PanelLore.tr("filter.none") : Component.literal(String.join("、", factions)), PanelCell.Tone.VALUE)
                .left(PanelLore.tr("hint.select", PanelLore.tr("nav.filter"))).right(PanelLore.tr("hint.select", PanelLore.tr("nav.faction"))).build();
    }

    private static String factionName(String id) {
        return FactionDefs.name(id);
    }

    @Override
    protected PanelClick.Kind contentKind(int slot) {
        if (draft.readOnly()) return null;
        return switch (slot) {
            case MINE, CLEAR -> PanelClick.Kind.ACTION;
            case RANDOM -> ender ? null : dev ? PanelClick.Kind.INFO : PanelClick.Kind.EDITABLE;
            case ARCHIVE -> !ender && custom ? PanelClick.Kind.EDITABLE : null;
            case ICON, RENAME -> !ender && !custom ? PanelClick.Kind.INFO : null;
            default -> null;
        };
    }

    @Override
    protected boolean onContent(int slot, PanelClick.Click c) {
        KitDrafts.Draft d = draft.value();
        switch (slot) {
            case MINE -> {
                returnTokens();
                List<ItemStack> mine = ender ? Kits.snapshotEnder(viewer) : Kits.snapshot(viewer);
                if (dev && !ender) mine.set(OFFHAND, ItemStack.EMPTY);
                draft.set(ender ? d.withEnder(mine) : d.withItems(mine));
            }
            case CLEAR -> {
                returnTokens();
                draft.set(ender ? d.withEnder(new ArrayList<>(Collections.nCopies(Kits.ENDER_SIZE, ItemStack.EMPTY))) : d.withItems(Kits.empty()));
            }
            case RANDOM -> {
                if (!dev) return plan(c.right());
                LeaderNotify.actionBar(viewer, PanelLore.tr("edit.locked"));
            }
            case ARCHIVE -> {
                return archive(c.right());
            }
            default -> LeaderNotify.actionBar(viewer, PanelLore.tr("edit.locked"));
        }
        return false;
    }

    /** 44：L 选方案（目录 L 绑定并回到这里），R 编辑当前方案；新建未落盘或背包有改动时先保存 */
    private boolean plan(boolean edit) {
        if (ref == null || dirtyGear()) {
            LeaderNotify.actionBar(viewer, PanelLore.tr("edit.dirty"));
            return false;
        }
        Runnable back = () -> reopen(page);
        String bound = KitRandom.binding(WorldState.players().read(viewer.getUUID()), ref);
        if (edit) KitRandomPage.Detail.open(viewer, bound == null ? KitRandom.NONE : bound, ref, back);
        else KitRandomPage.open(viewer, ref, back);
        return true;
    }

    /** 48：L 类别选项表，R 阵营选项表（可属多个阵营，点一下切换）；只改草稿 */
    private boolean archive(boolean factions) {
        if (dirtyGear()) {
            LeaderNotify.actionBar(viewer, PanelLore.tr("edit.dirty"));
            return false;
        }
        Runnable back = () -> reopen(page);
        if (factions) PanelOptions.open(viewer, PanelLore.tr("nav.faction"), () -> factionOptions(back), List.of(), false, back);
        else PanelOptions.open(viewer, PanelLore.tr("kit.archive"), () -> categoryOptions(back), List.of(), false, back);
        return true;
    }

    private void archive(Kits.Category category, List<String> factions) {
        draft.set(draft.value().withArchive(category == null && factions.isEmpty() ? null : new KitDrafts.Archive(category, factions)));
    }

    private List<PanelOptions.Option> categoryOptions(Runnable back) {
        KitDrafts.Archive a = draft.value().archive();
        Kits.Category now = a == null ? null : a.category();
        List<String> factions = a == null ? List.of() : a.factions();
        List<PanelOptions.Option> out = new ArrayList<>();
        out.add(new PanelOptions.Option("none", PanelCell.of(Items.PAPER).name(PanelLore.tr("filter.none"), ChatFormatting.WHITE), now == null, () -> {
            archive(null, factions);
            back.run();
        }));
        for (Kits.Category c : Kits.Category.values()) {
            if (c == Kits.Category.CUSTOM) continue;
            out.add(new PanelOptions.Option(c.name(), PanelCell.of(Items.PAPER).name(archiveName(c), ChatFormatting.WHITE), c == now, () -> {
                archive(c, factions);
                back.run();
            }));
        }
        return out;
    }

    private List<PanelOptions.Option> factionOptions(Runnable back) {
        KitDrafts.Archive a = draft.value().archive();
        List<String> now = a == null ? List.of() : a.factions();
        List<PanelOptions.Option> out = new ArrayList<>();
        for (String f : LeaderDispatcher.factions()) {
            out.add(new PanelOptions.Option(f, PanelCell.of(Items.WHITE_BANNER).name(factionName(f), ChatFormatting.WHITE), now.contains(f), () -> {
                List<String> next = new ArrayList<>(now);
                if (!next.remove(f)) next.add(f);
                archive(a == null ? null : a.category(), next);
                back.run();
            }));
        }
        return out;
    }

    // ---------------- E0 ----------------

    @Override
    protected boolean hasIcon() {
        return custom && !ender;
    }

    @Override
    protected ItemStack shownIcon() {
        KitDrafts.Draft d = draft.value();
        return new Kits.Kit(d.name(), d.items(), d.ender(), null, null, false, 0, d.icon()).icon(viewer.level().getServer());
    }

    @Override
    protected void icon(String iconId) {
        draft.set(draft.value().withIcon(iconId));
    }

    @Override
    protected boolean hasName() {
        return custom && !ender;
    }

    @Override
    protected String name() {
        return draft.value().name();
    }

    @Override
    protected void name(String next) {
        draft.set(draft.value().withName(next));
    }

    @Override
    protected Function<String, String> nameRule() {
        return Squad::validName;
    }

    private boolean drops() {
        return custom && !ender;
    }

    @Override
    protected List<Component> deleteLore() {
        if (!drops()) return List.of(PanelLore.desc(ender ? "撤销你对末影箱的修改，或者让这套 Kit 不再设置末影箱" : "撤销你对背包的修改，恢复默认装备"));
        EntryStore.Usage u = EntryStore.usage(viewer.getUUID(), EntryStore.KITS, PresetCatalog.customNo(ref));
        List<Component> out = new ArrayList<>(List.of(PanelLore.desc(draft.value().name() + "（" + ref + "）")));
        if (u.bots() > 0) out.add(PanelLore.tr("used.bot", u.bots()));
        if (u.positions() > 0) out.add(PanelLore.tr("used.row", u.positions()));
        if (u.configs() > 0) out.add(PanelLore.tr("used.config", u.configs()));
        if (u.any()) out.add(PanelLore.tr("used.first", u.first()));
        return out;
    }

    /** 51 按本页的实际动作换图标和名字：自建背包页删条目（岩浆桶），其余撤销覆盖或不设末影箱（水桶） */
    @Override
    protected void draw() {
        super.draw();
        if (!draft.deletable()) return;
        boolean unset = ender && (custom || Kits.builtinEnder(viewer.level().getServer(), ref) == null);
        Component what = drops() ? PanelLore.tr("edit.delete") : unset ? Component.literal("不设末影箱") : PanelLore.tr("edit.reset");
        PanelCell cell = PanelCell.of(drops() ? Items.LAVA_BUCKET : Items.WATER_BUCKET).name(what, ChatFormatting.GOLD);
        if (armed) cell.mark(PanelLore.tr("edit.again"));
        for (Component line : deleteLore()) cell.about(line);
        inv.setItem(DELETE, cell.left(armed ? PanelLore.tr("edit.again") : what).build());
    }

    @Override
    protected List<Component> help() {
        List<Component> out = new ArrayList<>(List.of(PanelLore.desc("拖入或拖出物品来修改。点「保存」后返回"), PanelLore.desc("背包和末影箱需要分别保存"),
                PanelLore.desc("首领信物不会存进 Kit，保存后还给你")));
        if (dev) out.add(PanelLore.tr("kit.locked"));
        else if (!ender && !draft.readOnly()) out.add(PanelLore.tr("kitb.cell.help"));
        if (ref == null) out.add(PanelLore.desc("新建的 Kit 在第一次保存后才会出现在列表里"));
        return out;
    }

    /** 主区空格（0–35）少于 Snapshot.InventoryView.RESERVE 时的提示；够为 null */
    static String reserveHint(List<ItemStack> items) {
        int free = 0;
        for (int i = 0; i < Math.min(36, items.size()); i++) if (items.get(i).isEmpty()) free++;
        int need = io.github.noncontextual.playerecho.brain.core.Snapshot.InventoryView.RESERVE;
        return free >= need ? null : "背包空格不足：隐身出兵时要脱下盔甲，需要 " + need + " 个空格，现在有 " + free + " 个";
    }
}
