package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.boss.SummonRequests;
import io.github.noncontextual.playerecho.boss.CustomFactions;
import io.github.noncontextual.playerecho.boss.FactionTemplate;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** 生成页的编成卡：「添加卡」、编成计数与描述 */
public final class StrikeCards {
    private StrikeCards() {}

    /** generation_1206 G5d：「添加卡」——Bot 目录（选中 = 加 1 名），47 切到阵营预设（选中 = 加一行「编成 × 1」） */
    static void addCard(ServerPlayer player, StrikeSettings draft, Runnable back) {
        BotPanel.pick(player, PanelPick.army(null, bot -> {
            draft.setBot(bot, draft.quantity(bot) + 1);
            LeaderNotify.actionBar(player, "已加入 " + FactionTemplateCards.botName(player, bot) + PanelClick.UNCONFIRMED);
            back.run();
        }), back, new BotPanel.Extra(Items.BOOK, PanelLore.tr("bot.template"), PanelLore.tr("bot.choose"), () -> addTemplate(player, draft, back)));
    }

    /** 「阵营预设」页签：阵营目录的选择模式（选中 = 加一行「编成 × 1」），47 切回单个 Bot */
    private static void addTemplate(ServerPlayer player, StrikeSettings draft, Runnable back) {
        FactionPanel.pick(player, PanelPick.army(null, id -> {
            var template = CustomFactions.find(player.getUUID(), id);
            if (template == null) LeaderNotify.actionBar(player, PanelLore.tr("edit.stale"));
            else if (draft.templates().contains(id)) LeaderNotify.actionBar(player, StrikePanel.unavailable("本页已有这个阵营预设"));
            else {
                draft.selectTemplate(id, true);
                LeaderNotify.actionBar(player, "已加入阵营预设 " + template.name() + PanelClick.UNCONFIRMED);
            }
            back.run();
        }), back, new BotPanel.Extra(Items.CHEST, PanelLore.tr("bot.one"), null, () -> addCard(player, draft, back)));
    }

    public static io.github.noncontextual.playerecho.army.GenerationDraft.Submission deployDevTemplate(ServerPlayer player, LeaderArmy army, String id) {
        var template = devTemplate(player, id);
        return template == null ? new io.github.noncontextual.playerecho.army.GenerationDraft.Submission(0, "阵营预设已不存在：" + id)
                : SummonRequests.submitDevTemplate(player, army, template);
    }

    static int requested(ServerPlayer viewer, LeaderArmy army, StrikeSettings draft) {
        return io.github.noncontextual.playerecho.army.GenerationDraft.requested(draft, id -> {
            var template = devTemplate(viewer, id);
            return template == null ? 0 : template.effective(viewer.getUUID()).size();
        });
    }

    static FactionTemplate devTemplate(ServerPlayer player, String id) {
        return CustomFactions.find(player.getUUID(), id);
    }

    /** 主面板生成格与生成预设格：草稿里每张卡一行 */
    static void describeCards(ServerPlayer player, PanelCell cell, StrikeSettings s) {
        for (var row : s.positions) cell.kv(FactionTemplateCards.botName(player, row.value().bot()), row.count() + " 名", PanelCell.Tone.count(row.count()));
        for (String id : s.templates()) {
            var template = devTemplate(player, id);
            cell.kv("阵营预设", template == null ? "已删除的阵营预设" : template.name(), PanelCell.Tone.VALUE);
        }
    }

    static ItemStack squadIcon(ServerPlayer player, FactionTemplate.Squad squad) {
        var bot = Players.bot(player.getUUID(), commanderRef(squad));
        return bot == null ? new ItemStack(Items.FILLED_MAP) : PanelHeads.bot(player, bot);
    }

    private static String commanderRef(FactionTemplate.Squad squad) {
        return squad.commander() == null ? null : squad.commander().value().bot();
    }

}
