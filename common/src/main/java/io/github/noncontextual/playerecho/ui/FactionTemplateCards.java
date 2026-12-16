package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.Positions;
import io.github.noncontextual.playerecho.boss.FactionTemplate;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.unit.Position;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

final class FactionTemplateCards {
    private FactionTemplateCards() {}

    static void describe(ServerPlayer viewer, PanelCell card, FactionTemplate template, int capacity) {
        card.kv("编队", template.squads().size() + " 个", PanelCell.Tone.VALUE);
        for (int i = 0; i < template.squads().size(); i++) {
            var squad = template.squads().get(i);
            if (template.squads().size() > 1) card.kv("编队", "第 " + (i + 1) + " 队", PanelCell.Tone.VALUE);
            for (var row : squad.positions()) {
                String ref = Positions.ref(row, FactionDefs.era(template.army(), squad.era()));
                String label = row.leads() ? "首领" : row.value().reserve() ? "预备队" : "成员";
                card.kv(label, botName(viewer, ref) + " × " + row.count(), PanelCell.Tone.VALUE);
                if (row.leads()) card.kv("首领出场", label(squad.arrival(row).mode()), PanelCell.Tone.VALUE);
            }
            card.kv("成员出场", label(squad.entrance().mode()), PanelCell.Tone.VALUE);
        }
        card.kv("本次可生成", capacity + " / " + template.size() + " 名 Bot", PanelCell.Tone.count(capacity));
    }

    /** 主队、预备人数（首领算主队） */
    static void counts(PanelCell card, FactionTemplate template) {
        int reserve = template.squads().stream().flatMap(s -> s.positions().stream()).filter(p -> p.value().reserve()).mapToInt(Position::count).sum();
        card.kv(PanelLore.tr("position.main"), PanelLore.tr("summon.people", template.size() - reserve), PanelCell.Tone.count(template.size() - reserve))
                .kv(PanelLore.tr("position.reserve"), PanelLore.tr("summon.people", reserve), PanelCell.Tone.count(reserve));
    }

    /** 首队首领的皮肤头；没有首领用地图 */
    static ItemStack icon(ServerPlayer viewer, FactionTemplate template) {
        var squad = template.squads().isEmpty() ? null : template.squads().getFirst();
        var leader = squad == null ? null : squad.commander();
        return leader == null ? new ItemStack(Items.FILLED_MAP) : botIcon(viewer, Positions.ref(leader, FactionDefs.era(template.army(), squad.era())), Items.FILLED_MAP);
    }

    static ItemStack botIcon(ServerPlayer viewer, String ref) {
        return botIcon(viewer, ref, Items.GRAY_STAINED_GLASS_PANE);
    }

    static ItemStack botIcon(ServerPlayer viewer, String ref, net.minecraft.world.item.Item fallback) {
        var bot = ref == null ? null : Players.bot(viewer.getUUID(), ref);
        return bot == null ? new ItemStack(fallback) : PanelHeads.bot(viewer, bot);
    }

    static String botName(ServerPlayer viewer, String ref) {
        var bot = ref == null ? null : Players.bot(viewer.getUUID(), ref);
        return bot == null ? ref == null ? "无" : ref : bot.name();
    }

    static String label(FactionTemplate.Mode mode) {
        return switch (mode) {
            case PORTAL -> "地狱门";
            case STEALTH -> "隐身";
            case AIRDROP -> "空降";
            case HORN -> "号角";
            case INSTANT -> "直接登场";
            case WITH_LEADER -> "随首领";
        };
    }

    static String label(FactionTemplate.After after) {
        return after == FactionTemplate.After.ATTACK ? "进攻" : "跟随";
    }
}
