package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.boss.HumanMaintain;
import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;

/**
 * ontology §9.4 真人首领自动化的维持在场数：信息格右键子页的入口进来，每行一格（左键 +1、右键 −1、Shift ±10），
 * 维持待命数按公式算、只读；底行「套用」把各行写回编制的维持在场数（§9.5）
 */
final class MaintainPage {
    private MaintainPage() {}

    static void open(ServerPlayer viewer, LeaderArmy army, Runnable back) {
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        var rows = HumanMaintain.rows(army);
        choices.add(LeaderChoices.Choice.info(StrikePanel.cell(Items.WRITABLE_BOOK, PanelTitle.MAINTAIN, ChatFormatting.AQUA)
                .intro(army.automation ? "自动化已开启：在场 Bot 少于设定的数量时，开地狱门补兵" : "自动化已关闭：这里的设置暂时不起作用，开启自动化后才会补兵")
                .intro(rows.isEmpty() ? "这支军队没有可以设置的 Bot" : "待命的数量自动计算，约为在场数量的一半").build()));
        for (var row : rows) {
            int now = row.field() == null ? 0 : row.field();
            var cell = StrikePanel.cell(Items.PLAYER_HEAD, row.id(), ChatFormatting.AQUA)
                    .kv("Bot", FactionTemplateCards.botName(viewer, row.bot()), PanelCell.Tone.PLAIN)
                    .kv("维持在场", row.field() == null ? "不参与" : Integer.toString(now), PanelCell.Tone.VALUE)
                    .kv("编制里的数量", Integer.toString(row.preset()), PanelCell.Tone.PLAIN)
                    .kv("待命数量（自动计算）", Integer.toString(row.staged()), PanelCell.Tone.PLAIN)
                    .left("+1（Shift +10）").right("−1（Shift −10）");
            choices.add(new LeaderChoices.Choice(cell.build(), () -> {}, (right, shift) -> {
                HumanMaintain.set(army, row.id(), now + (shift ? 10 : 1) * (right ? -1 : 1));
                open(viewer, army, back);
            }));
        }
        var apply = new LeaderChoices.Choice(StrikePanel.cell(Items.WHITE_BANNER, "恢复为编制里的数量", ChatFormatting.AQUA)
                .intro("把每一行的在场数量改回编制里的数量").left("套用").build(), () -> {
            LeaderNotify.actionBar(viewer, "已套用 " + HumanMaintain.apply(army) + " 行");
            open(viewer, army, back);
        }, null, PanelClick.Kind.ACTION, null);
        LeaderChoices.open(viewer, PanelTitle.MAINTAIN, choices, back, null, List.of(apply), 0, PanelClick.ROWS);
    }
}
