package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.BotSelection;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.army.Proficiencies;
import io.github.noncontextual.playerecho.army.SoloBots;
import io.github.noncontextual.playerecho.kits.KitPacks;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;

/**
 * pecho_ui_1214 §3 主面板 7「Duel（Spar）」：选择对手、Kit、等级和目标胜场，
 * 确认后照 /playerecho dev spar 开打。
 * 陪练在 dev 包里，界面只发命令（onlyBootDependsOnDeveloperTools）
 */
final class SparPage {
    private SparPage() {}

    /** bot = 对手 Bot 引用；kit = null 用对手自己的；tier 1 最强，0 = T0（测试中） */
    record Draft(String bot, String kit, int tier, int wins) {
        static final Draft FIRST = new Draft(Players.DEFAULT_BOT, null, 3, 1);

        Draft(String kit, int tier) { this(Players.DEFAULT_BOT, kit, tier, 1); }

        Draft(String kit, int tier, int wins) { this(Players.DEFAULT_BOT, kit, tier, wins); }

        Draft tier(int t) { return new Draft(bot, kit, Math.clamp(t, SoloBots.TEST_TIER, SoloBots.MAX_TIER), wins); }

        Draft wins(int n) { return new Draft(bot, kit, tier, Math.clamp(n, 1, SoloBots.MAX_WINS)); }

        /** 发给命令树的文字（不带斜杠）：kit 引用换成 kit 写法（preset:&lt;id&gt; → id，与数据包 kit 重名时留 preset:；custom:N → custom N） */
        String command() {
            String out = "playerecho dev spar player " + bot + " tier " + tier + (wins > 1 ? " wins " + wins : "");
            if (kit == null) return out;
            int no = PresetCatalog.customNo(kit);
            String written = no > 0 ? "custom " + no : kit.startsWith(PresetCatalog.PRESET) && !KitPacks.packShadows(KitPacks.kitId(kit))
                    ? KitPacks.kitId(kit) : kit;
            return out + " kit " + written;
        }
    }

    static void open(ServerPlayer p, Runnable back) {
        var last = BotSelection.Spar.last(p.getUUID());
        Draft draft = Draft.FIRST;
        if (last != null) {
            String bot = Players.bot(p.getUUID(), last.bot()) == null ? Players.DEFAULT_BOT : last.bot();
            var kit = last.kit() == null ? null : Kits.spawnKit(p.level().getServer(), last.kit(), p.getUUID());
            draft = new Draft(bot, kit == null ? null : KitPanel.refOf(kit), last.tier(), last.wins());
        }
        open(p, draft, back);
    }

    private static void open(ServerPlayer p, Draft d, Runnable back) {
        Runnable here = () -> open(p, d, back);
        var bot = new LeaderChoices.Choice(PanelCell.of(FactionTemplateCards.botIcon(p, d.bot())).display().hideTooltipParts()
                .name(PanelLore.tr("home.bot.name"), ChatFormatting.AQUA)
                .kv(PanelLore.tr("home.bot.name"), net.minecraft.network.chat.Component.literal(FactionTemplateCards.botName(p, d.bot())), PanelCell.Tone.VALUE)
                .left(PanelLore.tr("hint.select", PanelLore.tr("home.bot.name"))).build(),
                () -> BotPanel.pick(p, PanelPick.admin(d.bot(), ref -> open(p, new Draft(ref, d.kit(), d.tier(), d.wins()), back)), here));
        var kit = LeaderChoices.Choice.state(PanelCell.of(Items.DIAMOND_CHESTPLATE).name(PanelLore.tr("home.kit.name"), ChatFormatting.AQUA)
                .kv(PanelLore.tr("home.kit.name"), d.kit() == null ? PanelLore.tr("spar.bot_kit") : net.minecraft.network.chat.Component.literal(BotFields.kitName(p.level().getServer(), p.getUUID(), d.kit())), PanelCell.Tone.VALUE)
                .left(PanelLore.tr("hint.select", PanelLore.tr("home.kit.name"))).right(PanelLore.tr("edit.reset")).build(),
                (right, shift) -> {
                    if (right) open(p, new Draft(d.bot(), null, d.tier(), d.wins()), back);
                    else KitPanel.pick(p, PanelPick.admin(d.kit(), ref -> open(p, new Draft(d.bot(), ref, d.tier(), d.wins()), back)), here);
                });
        var tier = LeaderChoices.Choice.state(PanelCell.of(Items.EXPERIENCE_BOTTLE).name(PanelLore.tr("spar.tier"), ChatFormatting.AQUA).count(Math.max(1, d.tier()))
                .kv(PanelLore.tr("spar.tier"), net.minecraft.network.chat.Component.literal(Proficiencies.label(d.tier()) + (d.tier() == SoloBots.MIN_TIER ? "（最强）" : d.tier() == SoloBots.MAX_TIER ? "（最弱）" : "")), PanelCell.Tone.VALUE)
                .left(PanelLore.tr("spar.tier.up")).right(PanelLore.tr("spar.tier.down")).build(),
                (right, shift) -> open(p, d.tier(right ? d.tier() + 1 : d.tier() - 1), back));
        var wins = LeaderChoices.Choice.state(PanelCell.of(Items.GOLD_INGOT).name(PanelLore.tr("spar.wins"), ChatFormatting.AQUA).count(d.wins())
                .kv(PanelLore.tr("spar.wins.value", d.wins()))
                .left(PanelLore.tr("spar.wins.up")).right(PanelLore.tr("spar.wins.down")).build(),
                (right, shift) -> open(p, d.wins(d.wins() + (right ? -1 : 1)), back));
        var start = new LeaderChoices.Choice(PanelCell.of(Items.EMERALD).name(PanelLore.tr("spar.start"), ChatFormatting.GREEN)
                .about(PanelLore.tr("home.spar.source")).left(PanelLore.tr("spar.start")).build(), () -> {
            p.closeContainer();
            p.level().getServer().getCommands().performPrefixedCommand(p.createCommandSourceStack(), d.command());
        }, null, PanelClick.Kind.ACTION, null);
        // 四个设置在第 2 行
        var gap = LeaderChoices.Choice.info(StrikePanel.filler());
        LeaderChoices.admin(p, PanelTitle.SPAR, List.of(gap, gap, gap, gap, gap, gap, gap, bot, gap, kit, gap, tier, gap, wins), back, start, List.of(), 0, false);
    }
}
