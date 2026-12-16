package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.boss.FactionTemplate;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Items;

/**
 * pecho_ui_1214 §9 逐行预览（6 行）：0–44 每格一行位置（主队先于预备，预备标「待调用」），只读；底行同简单选项表（45 返回、48–50 翻页、52 说明）。
 * 明细取 {@link BossSummons#outlook}，与操作页、目录汇总同一份；不占名、不发装备。
 */
final class SummonRows extends PanelList<BossSummons.Line> {
    private final FactionTemplate raw;
    private final boolean join;

    private SummonRows(int id, Inventory inv, ServerPlayer viewer, State state, FactionTemplate raw, boolean join, Runnable back) {
        super(id, inv, viewer, state, null, back);
        this.raw = raw;
        this.join = join;
    }

    static void open(ServerPlayer p, FactionTemplate raw, boolean join, Runnable back) {
        open(p, raw, join, back, State.FIRST);
    }

    private static void open(ServerPlayer p, FactionTemplate raw, boolean join, Runnable back, State state) {
        show(p, PanelTitle.page("summon.preview"), (id, inv) -> new SummonRows(id, inv, p, state, raw, join, back));
    }

    @Override protected List<BossSummons.Line> rows() {
        return BossSummons.outlook(raw, viewer, join).lines();
    }

    @Override protected String ref(BossSummons.Line l) {
        return l.squad() + "/" + l.row().id();
    }

    @Override protected PanelCell card(BossSummons.Line l) {
        String name = FactionTemplateCards.botName(viewer, l.bot());
        boolean reserve = l.row().value().reserve();
        var cell = PanelCell.of(FactionTemplateCards.botIcon(viewer, l.bot(), Items.PAPER)).display().hideTooltipParts()
                .name(PanelLore.tr("faction.squad", l.squad()).append(" · " + name), l.gap() == 0 ? ChatFormatting.AQUA : ChatFormatting.GOLD);
        if (reserve) cell.mark(PanelLore.tr("position.waiting"));
        return cell.about(PanelLore.tr(l.row().leads() ? "faction.leader" : reserve ? "position.reserve" : "position.main"))
                .kv(PanelLore.tr("summon.row_id"), Component.literal(l.row().id()), PanelCell.Tone.VALUE)
                .kv(PanelLore.tr("summon.pick"), Component.literal(name + " · " + l.bot()), PanelCell.Tone.VALUE)
                .kv(PanelLore.tr("summon.row", l.squad(), name, l.need(), l.credit(), l.added(), l.gap()))
                .kv(PanelLore.tr("summon.cap"), PanelLore.tr(switch (l.cap()) {
                    case LEADER -> "summon.cap_leader";
                    case REGULAR -> "summon.cap_regular";
                    case PERSONAL -> "summon.cap_personal";
                }, l.room()), PanelCell.Tone.count(l.room()));
    }

    @Override protected Component noun() {
        return PanelLore.tr("summon.preview");
    }

    @Override protected void reopen(State state) {
        open(viewer, raw, join, back, state);
    }

    @Override protected PanelClick.Kind manageKind(BossSummons.Line l) {
        return PanelClick.Kind.INFO;
    }

    @Override protected boolean manage(BossSummons.Line l, PanelClick.Click c) {
        return false;
    }

    @Override protected void view(BossSummons.Line l, Runnable back) {
    }

    @Override protected Corner corner() {
        return Corner.BACK;
    }

    @Override protected List<Component> help() {
        return List.of(PanelLore.tr("summon.help.rows"));
    }
}
