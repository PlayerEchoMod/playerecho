package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.HornControl;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.PearlRecord;
import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import io.github.noncontextual.playerecho.bot.Bots;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import com.google.gson.JsonObject;
import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.Set;

final class StealthPanel {
    private StealthPanel() {}

    /** 选编队页的入口：分配的是面板对着的那支军队的待命兵 */
    static void prepare(ServerPlayer player, Set<Integer> squads) {
        LeaderArmy army = StrikePanel.army(player);
        String before = StealthDeployment.binding(player, army.faction);
        String message = StealthDeployment.prepareBatch(player, army.faction, squads);
        LeaderNotify.actionBar(player, message);
        // Only a committed revision change leaves the picker (panel_rules 守则 7: back to the main panel); failed writes retain the selection.
        if (StealthDeployment.binding(player, army.faction).equals(before)) return;
        DeployRepeat.remember(player, army, io.github.noncontextual.playerecho.deploy.StrikeSettings.Transport.STEALTH, squads);
        StrikePanel.openView(player, StrikePanel.View.MAIN);
    }

    /**
     * 出兵页「隐身投送目标」（单选子属性页，docs/design/horn_deployment.md）：我的位置 / 准星方块 / 指定玩家（→ 头像页）；点一项 = 交给 chosen（记进出兵页草稿、回出兵页），
     * 返回 = back（不记）；头像页点一名玩家也直接交给 chosen，返回回本页
     */
    static void openTarget(ServerPlayer player, String currentKind, String currentPlayer, java.util.function.BiConsumer<String, String> chosen, Runnable back) {
        String[] now = {currentKind, "player".equals(currentKind) && currentPlayer != null ? currentPlayer : ""};
        var choices = new ArrayList<LeaderChoices.Choice>();
        String[][] kinds = {{"self", "我的位置"}, {"crosshair", "准星方块"}};
        for (String[] k : kinds)
            choices.add(StrikePanel.tick(k[0].equals("self") ? Items.COMPASS : Items.SPYGLASS, k[1], () -> k[0].equals(now[0]), () -> chosen.accept(k[0], "")));
        String who = "player".equals(now[0]) ? playerName(player, now[1]) : null;
        choices.add(LeaderChoices.Choice.tick(StrikePanel.cell(Items.PLAYER_HEAD, "指定玩家" + (who == null ? "" : "：" + who), ChatFormatting.AQUA).left("选玩家").build(),
                () -> "player".equals(now[0]), () -> {
                    var players = new ArrayList<LeaderChoices.Choice>();
                    for (var candidate : player.level().getServer().getPlayerList().getPlayers())
                        if (candidate != player && NullArmy.unitOf(candidate) == null && !Bots.serverSide(candidate)) {
                            String id = candidate.getStringUUID();
                            players.add(PanelHeads.pick(candidate, () -> "player".equals(now[0]) && id.equals(now[1]),
                                    () -> chosen.accept("player", id), "选为投送目标"));
                        }
                    LeaderChoices.single(player, PanelTitle.STEALTH_PLAYER, players, () -> openTarget(player, now[0], now[1], chosen, back), false);
                }));
        LeaderChoices.single(player, PanelTitle.STEALTH_TARGET, choices, back, false);
    }

    private static String playerName(ServerPlayer player, String uuid) {
        try {
            var t = player.level().getServer().getPlayerList().getPlayer(java.util.UUID.fromString(uuid));
            return t == null ? null : t.getName().getString();
        } catch (IllegalArgumentException bad) {
            if (!uuid.isEmpty()) ModLog.dataFailure("hornSettings.targetPlayer", bad);
            return null;
        }
    }

    /** 出兵页确认时把草稿里的目标写进偏好；写盘失败还原并返回 false */
    static boolean applyTarget(ServerPlayer player, String kind, String target) {
        if (!Tokens.carries(player, StrikePanel.faction(player))) return false;
        JsonObject preferences = HornControl.preferences(player), before = preferences.deepCopy();
        if (kind.equals(targetKind(player)) && target.equals(PearlRecord.text(preferences, "targetPlayer"))) return true;
        preferences.addProperty("targetKind", kind); preferences.addProperty("targetPlayer", target);
        return HornControl.savePreferences(player, before);
    }

    /** 偏好里的目标种类：self / crosshair / player */
    static String targetKind(ServerPlayer player) {
        String k = PearlRecord.text(HornControl.preferences(player), "targetKind");
        return k.equals("crosshair") || k.equals("player") ? k : "self";
    }

    static String targetPlayer(ServerPlayer player) {
        return PearlRecord.text(HornControl.preferences(player), "targetPlayer");
    }

    static String kindLabel(String kind) {
        return switch (kind) {
            case "crosshair" -> "准星方块";
            case "player" -> "指定玩家";
            default -> "我的位置";
        };
    }

    static String targetLabel(ServerPlayer player) {
        return kindLabel(targetKind(player));
    }

}
