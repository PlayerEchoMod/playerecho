package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.boss.CustomFactions;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundContainerSetDataPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * pecho_ui_1214 §1.2 铁砧输入：0 命名牌只编辑文本，1 空且锁定，2「新值 / 确认并返回」仅普通左键提交；无效、未变无输出，不扣经验、不取物。
 * 铁砧会顶掉父菜单：没提交就关掉时，下一 tick 仍在线、仍有权限、没开别的菜单才跑 cancel（回父页原草稿）。
 * 提交前再问 authorized；对象复验由 submit 自己做。
 */
class NameInputPanel extends AnvilMenu {
    /** §1.2 目录名：去空白、1–50 字、禁格式符与控制字符 */
    static final Function<String, String> CATALOG_NAME = CustomFactions::validName;

    private static final int LEVEL_COST_PROPERTY = 0;
    protected final ServerPlayer viewer;
    private final String initialText;
    private final Function<String, String> validate;
    private final Predicate<Player> authorized;
    private final Consumer<String> submit;
    private final Runnable cancel;
    private String draft;
    private boolean submitted;

    NameInputPanel(int id, Inventory inventory, ServerPlayer viewer, String initialText, Function<String, String> validate,
                   Predicate<Player> authorized, Consumer<String> submit, Runnable cancel) {
        super(id, inventory);
        this.viewer = viewer;
        this.initialText = initialText;
        this.validate = validate;
        this.authorized = authorized;
        this.submit = submit;
        this.cancel = cancel;
        inputSlots.setItem(INPUT_SLOT, tag(initialText));
    }

    static void open(ServerPlayer player, Component title, String initialText, Function<String, String> validate,
                     Predicate<Player> authorized, Consumer<String> submit, Runnable cancel) {
        player.openMenu(new SimpleMenuProvider((id, inventory, p) ->
                new NameInputPanel(id, inventory, player, initialText, validate, authorized, submit, cancel), title));
    }

    @Override public boolean stillValid(Player player) {
        return player == viewer && authorized.test(player);
    }

    @Override public boolean setItemName(String text) {
        if (!stillValid(viewer)) return false;
        String candidate = validate.apply(text);
        boolean changed = !Objects.equals(candidate, draft);
        draft = candidate;
        createResult();
        if (resultSlots.getItem(0).isEmpty())
            viewer.connection.send(new ClientboundContainerSetSlotPacket(containerId, incrementStateId(), RESULT_SLOT, ItemStack.EMPTY));
        viewer.connection.send(new ClientboundContainerSetDataPacket(containerId, LEVEL_COST_PROPERTY, 0));
        return changed;
    }

    @Override public void createResult() {
        resultSlots.setItem(0, draft == null || draft.equals(initialText) ? ItemStack.EMPTY
                : PanelCell.of(Items.NAME_TAG).name(draft, ChatFormatting.WHITE).about(PanelLore.tr("nav.ok")).build());
        broadcastChanges();
    }

    @Override public void clicked(int slot, int button, ClickType action, Player player) {
        if (slot == RESULT_SLOT && button == 0 && action == ClickType.PICKUP && !resultSlots.getItem(0).isEmpty() && stillValid(player)) {
            submitted = true;
            submit.accept(draft);
            submitted = viewer.containerMenu != this;
        }
    }

    @Override public ItemStack quickMoveStack(Player player, int slot) { return ItemStack.EMPTY; }

    @Override public void removed(Player player) {
        draft = null;
        inputSlots.clearContent();
        resultSlots.clearContent();
        super.removed(player);
        if (submitted) return;
        MinecraftServer server = viewer.level().getServer();
        server.schedule(new TickTask(server.getTickCount() + 1, () -> {
            if (!viewer.hasDisconnected() && viewer.containerMenu == viewer.inventoryMenu && authorized.test(viewer)) cancel.run();
        }));
    }

    private static ItemStack tag(String label) {
        ItemStack tag = new ItemStack(Items.NAME_TAG);
        tag.set(DataComponents.CUSTOM_NAME, Component.literal(label));
        return tag;
    }
}
