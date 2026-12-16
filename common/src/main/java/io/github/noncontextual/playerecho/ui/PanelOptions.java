package io.github.noncontextual.playerecho.ui;

import java.util.List;
import java.util.function.Supplier;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;

/**
 * pecho_ui_1214 §1.1 简单选项表（6 行）：0–44 每格一个选项（实物或纸、选项名、值、「✓ 已选」），L 回填并回发起格、R 无效；
 * 45 返回不改原值，48–50 翻页，52 说明。options 每次调用都给新格（重画、复验都会再取）。
 */
public final class PanelOptions extends PanelList<PanelOptions.Option> {
    /** key = 选项身份（复验用），cell 不写点法，pick = 回填草稿并重开发起页 */
    public record Option(String key, PanelCell cell, boolean selected, Runnable pick) {}

    private final Component title;
    private final Supplier<List<Option>> options;
    private final List<Component> help;

    private PanelOptions(int id, Inventory inv, ServerPlayer viewer, State state, Component title, Supplier<List<Option>> options,
                         List<Component> help, boolean army, Runnable back) {
        super(id, inv, viewer, state, new PanelPick(ref -> { }, null, false, army), back);
        this.title = title;
        this.options = options;
        this.help = help;
    }

    /** army = 从信物面板进来（不要管理员，先查信物） */
    public static void open(ServerPlayer p, Component title, Supplier<List<Option>> options, List<Component> help, boolean army, Runnable back) {
        open(p, title, options, help, army, back, State.FIRST);
    }

    private static void open(ServerPlayer p, Component title, Supplier<List<Option>> options, List<Component> help, boolean army, Runnable back, State state) {
        show(p, title, (id, inv) -> new PanelOptions(id, inv, p, state, title, options, help, army, back));
    }

    @Override protected List<Option> rows() { return options.get(); }

    @Override protected String ref(Option o) { return o.key(); }

    @Override protected PanelCell card(Option o) {
        return o.selected() ? o.cell().mark(PanelLore.tr("edit.selected")).glint(true) : o.cell();
    }

    @Override protected Component noun() { return title; }

    @Override protected void reopen(State state) { open(viewer, title, options, help, pick.army(), back, state); }

    @Override protected boolean manage(Option o, PanelClick.Click c) { return false; }

    @Override protected void view(Option o, Runnable back) { }

    @Override protected boolean same(Option shown, Option now) { return true; }

    @Override protected void choose(Option o) { o.pick().run(); }

    @Override protected boolean viewable() { return false; }

    @Override protected Corner corner() { return Corner.BACK; }

    @Override protected List<Component> help() { return help; }
}
