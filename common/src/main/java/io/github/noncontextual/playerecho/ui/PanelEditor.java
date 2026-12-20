package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import java.util.List;
import java.util.function.Function;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * pecho_ui_1214 §1.2 编辑页与底行 E0：42 图标、43 改名、45 返回（不保存）、48–50 翻页（有分页才画）、51 删除（连点两次）、52 说明、53 保存 / 确定。
 * 画哪些按草稿种类（{@link PanelDraft.Kind}）：NEW 无 51；NESTED 只回填父页，42、43、51 不画；VIEW 只有返回、翻页、说明，可复制时 53 是铁砧「复制为自建」。
 * 子页先画内容格（{@link #content}），E0 没画的底格子页可以自用。42 只读光标物品的注册 id、不转移，下方背包照原版拿放；空手 R 恢复默认。
 * 51 的确认遇别格、翻页、权限被拒立即失效，第二下由草稿复验存档。
 */
public abstract class PanelEditor<D> extends PanelMenu {
    public static final int ICON = 42, RENAME = 43, BACK = 45, DELETE = 51, HELP = 52, SAVE = 53;

    protected final SimpleContainer inv;
    protected final PanelDraft<D> draft;
    protected int page;
    private final boolean[] footer = new boolean[PanelClick.SIZE];
    private boolean armed;

    protected PanelEditor(int id, Inventory playerInv, ServerPlayer viewer, PanelDraft<D> draft, int page) {
        this(id, playerInv, viewer, new SimpleContainer(PanelClick.SIZE), draft, page);
    }

    private PanelEditor(int id, Inventory playerInv, ServerPlayer viewer, SimpleContainer inv, PanelDraft<D> draft, int page) {
        super(MenuType.GENERIC_9x6, id, playerInv, inv, PanelClick.ROWS, viewer);
        this.inv = inv;
        this.draft = draft;
        this.page = page;
    }

    // ---------------- 子类给 ----------------

    /** 画内容格（底行 E0 之后由这里盖上） */
    protected abstract void content();

    protected abstract PanelClick.Kind contentKind(int slot);

    /** 点内容格；true = 已换页 */
    protected abstract boolean onContent(int slot, PanelClick.Click c);

    /** 用同一份草稿重开本页（铁砧、子页回来） */
    protected abstract void reopen(int page);

    // ---------------- 可选 ----------------

    protected int pages() {
        return 1;
    }

    /** 52：本页生效时机、校验错误 */
    protected List<Component> help() {
        return List.of();
    }

    /** 53 前的本页校验；null = 通过（存档层的校验在草稿的写入函数里） */
    protected Component problem() {
        return null;
    }

    /** 42：有图标格时给当前显示物，iconId 写回草稿（null = 恢复默认） */
    protected boolean hasIcon() {
        return false;
    }

    protected ItemStack shownIcon() {
        return new ItemStack(Items.BARRIER);
    }

    protected void icon(String iconId) {
    }

    /** 43：目录名（复制为自建时也是默认名） */
    protected boolean hasName() {
        return false;
    }

    /** 改名格；第 4 行被内容占满的页换到底行 */
    protected int renameSlot() {
        return RENAME;
    }

    protected String name() {
        return "";
    }

    protected void name(String next) {
    }

    protected Function<String, String> nameRule() {
        return NameInputPanel.CATALOG_NAME;
    }

    /** 51 的说明：条目名、引用摘要（在用中计数） */
    protected List<Component> deleteLore() {
        return List.of();
    }

    // ---------------- 渲染与分发 ----------------

    private boolean icons() {
        return hasIcon() && (draft.kind == PanelDraft.Kind.EDIT || draft.kind == PanelDraft.Kind.NEW);
    }

    private boolean names() {
        return hasName() && (draft.kind == PanelDraft.Kind.EDIT || draft.kind == PanelDraft.Kind.NEW);
    }

    @Override
    protected boolean pocket() {
        return icons();
    }

    @Override
    protected void draw() {
        for (int i = 0; i < PanelClick.SIZE; i++) inv.setItem(i, StrikePanel.filler());
        java.util.Arrays.fill(footer, false);
        page = Math.clamp(page, 0, pages() - 1);
        content();
        if (icons()) put(ICON, PanelCell.of(shownIcon()).display().name(PanelLore.tr("edit.icon"), ChatFormatting.AQUA)
                .left(PanelLore.tr("edit.sample")).right(PanelLore.tr("edit.empty_hand")));
        if (names()) put(renameSlot(), PanelCell.of(Items.NAME_TAG).name(PanelLore.tr("edit.rename"), ChatFormatting.AQUA)
                .intro(PanelLore.desc(name(), ChatFormatting.WHITE)).left(PanelLore.tr("edit.rename")));
        PanelCell back = PanelClick.backButton(PanelLore.tr(draft.readOnly() ? "nav.back" : "nav.cancel"));
        put(BACK, (draft.readOnly() ? back : back.about(PanelLore.tr("edit.discard"))).left(PanelLore.tr("nav.back")));
        if (pages() > 1) {
            PanelClick.renderPages(inv, PanelClick.ROWS, page, pages());
            footer[PanelClick.PREV] = footer[PanelClick.PAGE] = footer[PanelClick.NEXT] = true;
        }
        if (draft.deletable()) {
            PanelCell delete = PanelCell.of(Items.LAVA_BUCKET).name(PanelLore.tr("edit.delete"), ChatFormatting.GOLD);
            if (armed) delete.mark(PanelLore.tr("edit.again"));
            for (Component line : deleteLore()) delete.about(line);
            put(DELETE, delete.left(PanelLore.tr(armed ? "edit.again" : "edit.delete")));
        }
        PanelCell help = PanelCell.of(Items.KNOWLEDGE_BOOK).name(PanelLore.tr("nav.help"), ChatFormatting.AQUA);
        if (hasName() && !names()) help.intro(PanelLore.desc(name(), ChatFormatting.WHITE));
        if (draft.readOnly()) help.about(PanelLore.tr("edit.readonly"));
        for (Component line : help()) help.about(line);
        put(HELP, help);
        if (draft.copyable()) put(SAVE, PanelCell.of(Items.ANVIL).name(PanelLore.tr("nav.copy"), ChatFormatting.AQUA).left(PanelLore.tr("nav.copy")));
        else if (!draft.readOnly()) {
            Component what = PanelLore.tr(draft.kind == PanelDraft.Kind.NESTED ? "nav.ok" : "nav.save");
            PanelCell save = PanelCell.of(Items.EMERALD).name(what, ChatFormatting.AQUA);
            if (draft.dirty()) save.mark(PanelLore.tr("edit.changed"));
            put(SAVE, save.left(what));
        }
    }

    private void put(int slot, PanelCell cell) {
        inv.setItem(slot, cell.build());
        footer[slot] = true;
    }

    @Override
    protected void settle() {
        draw();
        sendAllDataToRemote();
    }

    /** 只读详情也给信物面板的选择器用：只有能写的页要管理员 */
    @Override
    protected boolean opOnly(int slot, PanelClick.Click click) {
        return !draft.readOnly() || draft.copyable();
    }

    @Override
    protected void beforeClick(int slot, PanelClick.Click click) {
        if (slot != DELETE || click == null) armed = false;
    }

    @Override
    protected void refused() {
        armed = false;
    }

    @Override
    protected PanelClick.Kind kindAt(int slot) {
        if (!footer[slot]) return contentKind(slot);
        return switch (slot) {
            case ICON -> PanelClick.Kind.EDITABLE;
            case HELP, PanelClick.PAGE -> null;
            default -> PanelClick.Kind.ACTION;
        };
    }

    @Override
    protected boolean onClick(int slot, PanelClick.Click c) {
        if (!footer[slot]) return onContent(slot, c);
        if (slot == renameSlot()) slot = RENAME;
        switch (slot) {
            case ICON -> sample(c.right());
            case RENAME -> {
                NameInputPanel.open(viewer, PanelLore.tr("edit.rename"), name(), nameRule(), p -> p == viewer && Perm.op(viewer), next -> {
                    name(next);
                    reopen(page);
                }, () -> reopen(page));
                return true;
            }
            case BACK -> {
                draft.back.run();
                return true;
            }
            case PanelClick.PREV, PanelClick.NEXT -> page = PanelClick.turnPage(page, pages(), slot);
            case DELETE -> {
                if (!armed) {
                    armed = true;
                    return false;
                }
                armed = false;
                return done(draft.delete());
            }
            case SAVE -> {
                if (draft.copyable()) {
                    NameInputPanel.open(viewer, PanelLore.tr("nav.copy"), name(), nameRule(), p -> p == viewer && Perm.op(viewer), next -> {
                        Component no = draft.copy(next);
                        if (no == null) return;
                        LeaderNotify.actionBar(viewer, no);
                        reopen(page);
                    }, () -> reopen(page));
                    return true;
                }
                Component no = problem();
                if (no != null) {
                    LeaderNotify.actionBar(viewer, no);
                    return false;
                }
                boolean top = draft.kind != PanelDraft.Kind.NESTED;
                // 过期时 done 也换页（回上一层），不能再报已保存
                Component failed = draft.save();
                if (failed != null) return done(failed);
                if (top) LeaderNotify.actionBar(viewer, PanelLore.tr("edit.saved", name()));
                return true;
            }
            default -> { }
        }
        return false;
    }

    /** 草稿写入的结果：过期回上一层重选，其他失败留在本页；true = 已换页 */
    private boolean done(Component no) {
        if (no == null) return true;
        LeaderNotify.actionBar(viewer, no);
        if (!draft.stale()) return false;
        draft.back.run();
        return true;
    }

    /** 42：拿着物品 L 取它的注册 id（不消耗、不带组件），空手 R 恢复默认 */
    private void sample(boolean reset) {
        ItemStack held = getCarried();
        if (reset != held.isEmpty()) {
            LeaderNotify.actionBar(viewer, PanelLore.tr(reset ? "edit.empty_hand" : "edit.sample"));
            return;
        }
        icon(reset ? null : BuiltInRegistries.ITEM.getKey(held.getItem()).toString());
    }
}
