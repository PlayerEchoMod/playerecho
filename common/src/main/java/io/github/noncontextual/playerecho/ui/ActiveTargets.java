package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.Hostility;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.kits.KitIcons;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.scores.PlayerTeam;

import static io.github.noncontextual.playerecho.army.Hostility.*;

public final class ActiveTargets {
    private ActiveTargets() {}

    /**
     * 生物蛋之前的按钮数：敌人表的地图队伍、别的军队、指定玩家三格（army_model_addendum_1115 §8.3；全选 / 全不选是整页操作，在最后一行，R15：46 / 47）。
     * 地图队伍留在第一格（原来「敌对队伍」的位置）
     */
    public static final int HEAD = 3;

    public static void open(ServerPlayer player, int page) {
        var types = listedTypes();
        var choices = new ArrayList<LeaderChoices.Choice>();
        // 打谁只在这一页（§8.2）：自己人永远不打 → 表里的按 敌对 / 中立 → 交战姿态决定见了打不打。僵尸等敌对怪物写死为敌对
        var mine = Hostility.armiesOf(player);
        LeaderArmy first = mine.get(0);
        String scope = "你名下 " + mine.size() + " 支军队会一起改变";
        choices.add(new LeaderChoices.Choice(StrikePanel.cell(Items.RED_WOOL, "地图队伍", ChatFormatting.YELLOW).intro("敌对 / 中立 两选一").intro(scope)
                .kv("当前", first.enemyTeams.size() + " 个", PanelCell.Tone.count(first.enemyTeams.size())).left("编辑").build(), () -> openHostility(player, Hostility.Kind.TEAM)));
        choices.add(new LeaderChoices.Choice(StrikePanel.cell(Items.SHIELD, "别的军队", ChatFormatting.YELLOW).intro("设为敌对就是开战。首领左键点击别的军队，效果相同").intro(scope)
                .kv("当前", first.hostile.size() + " 支", PanelCell.Tone.count(first.hostile.size())).left("编辑").build(), () -> openHostility(player, Hostility.Kind.ARMY)));
        choices.add(new LeaderChoices.Choice(StrikePanel.cell(Items.PLAYER_HEAD, "指定玩家", ChatFormatting.YELLOW).intro("僵尸等敌对怪物永远是敌对")
                .intro("没有列出的玩家是中立：对方先动手，Bot 才会还手").intro(scope)
                .kv("当前", first.enemyPlayers.size() + " 名", PanelCell.Tone.count(first.enemyPlayers.size())).left("编辑").build(), () -> openHostility(player, Hostility.Kind.PLAYER)));
        var footer = new ArrayList<LeaderChoices.Choice>();
        for (boolean on : new boolean[]{true, false})
            footer.add(new LeaderChoices.Choice(StrikePanel.cell(on ? Items.LIME_DYE : Items.GRAY_DYE, on ? "全选" : "全不选", ChatFormatting.YELLOW)
                    .left(on ? "列出的 " + types.size() + " 种全部设为敌对" : "列出的种类全部设为中立").build(), () -> {
                var result = StrikePanel.dispatchEach(player, "faction", "targets", "all", on ? "on" : "off");
                LeaderNotify.actionBar(player, result.text());
                open(player, 0);
            }));
        for (int i = 0; i < types.size(); i++) {
            var type = types.get(i);
            String id = BuiltInRegistries.ENTITY_TYPE.getKey(type).toString();
            Hostility.Level now = Hostility.level(first, Hostility.Kind.MOB, id);
            boolean selected = now != Hostility.Level.NEUTRAL;
            var egg = SpawnEggItem.byId(type);
            ItemStack icon = StrikePanel.cell(egg == null ? Items.PAPER : egg, "", ChatFormatting.AQUA).glint(selected)
                    .kv("当前", now.label, PanelCell.Tone.VALUE).left("在中立和敌对之间切换").right("在中立和敌对之间切换").build();
            icon.set(DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal(selected ? "✔ " : "").append(type.getDescription().copy())
                    .withStyle(style -> style.withItalic(false).withColor(now == Hostility.Level.NEUTRAL ? ChatFormatting.AQUA : now.color)));
            int selectedPage = (i + HEAD) / PanelClick.GRID;
            // 状态格（守则 2）：三个值（§8.5），左键往下、右键往回
            choices.add(LeaderChoices.Choice.state(icon, (right, shift) -> {
                Hostility.Level to = now.next(right);
                var result = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(player),
                        LeaderDispatcher.Action.of(StrikePanel.faction(player), "faction", "enemy", "set", "mob", id, to.key()));
                LeaderNotify.actionBar(player, result.ok() ? type.getDescription().getString() + "：" + to.label : result.text());
                open(player, selectedPage);
            }));

        }
        LeaderChoices.open(player, PanelTitle.ENGAGE, choices, () -> StrikePanel.openView(player, StrikePanel.View.MAIN), null, footer, page, PanelClick.ROWS);
    }

    /** 敌人表一页：别的军队、地图队伍、指定玩家（已登记的 UUID 与当前可登记的在线玩家、Bot），每行「名字：敌对 / 中立」，左键往下切、右键往回切 */
    public static void openHostility(ServerPlayer viewer, Kind kind) {
        var server = viewer.level().getServer();
        List<LeaderArmy> mine = armiesOf(viewer);
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        switch (kind) {
            case ARMY -> {
                for (LeaderArmy o : LeaderArmy.all()) {
                    if (mine.contains(o) || mine.get(0).sameHolder(o) || Tokens.unowned(o.faction) && NullArmy.strength(o) == 0) continue;
                    String holder = Tokens.holderName(o.faction);
                    row(viewer, choices, kind, o.faction, o.label() + " 军（首领 " + (holder == null ? "无" : holder) + "）", new ItemStack(Items.SHIELD), null);
                }
            }
            case TEAM -> {
                for (PlayerTeam t : server.getScoreboard().getPlayerTeams().stream().sorted(Comparator.comparing(PlayerTeam::getName)).toList()) {
                    if (!listable(t)) continue;
                    if (t == viewer.getTeam()) {
                        choices.add(LeaderChoices.Choice.info(StrikePanel.cell(Items.GRAY_STAINED_GLASS_PANE, t.getName() + "：本队", ChatFormatting.DARK_GRAY).intro("自己人：表里设成什么都不打").build()));
                        continue;
                    }
                    row(viewer, choices, kind, t.getName(), t.getName(), new ItemStack(Items.WHITE_WOOL), PanelCell.Line.intro(t.getPlayers().size() + " 名成员"));
                }
            }
            case PLAYER -> {
                java.util.Map<UUID, String> rows = new java.util.LinkedHashMap<>();
                for (LeaderArmy army : mine) for (UUID id : army.enemyPlayers.keySet())
                    rows.putIfAbsent(id, army.enemyPlayerNames.getOrDefault(id, id.toString().substring(0, 8)));
                for (ServerPlayer q : server.getPlayerList().getPlayers())
                    if (mine.stream().allMatch(army -> army.primaryPick.canNameEnemy(server, viewer, q))) rows.put(q.getUUID(), PanelHeads.name(q));
                for (var r : rows.entrySet()) {
                    var q = server.getPlayerList().getPlayer(r.getKey());
                    row(viewer, choices, kind, r.getKey().toString(), q == null ? r.getValue() : PanelHeads.name(q),
                            q == null ? new ItemStack(Items.PLAYER_HEAD) : KitIcons.playerHead(q),
                            q == null ? PanelCell.Line.kv("在线状态", "离线", PanelCell.Tone.VALUE) : StrikeOrderPage.targetAffiliation(q));
                }
            }
            case MOB -> {}
        }
        if (choices.isEmpty()) choices.add(LeaderChoices.Choice.info(StrikePanel.cell(Items.BARRIER, "没有可设的项", ChatFormatting.GRAY).build()));
        LeaderChoices.open(viewer, PanelTitle.HOSTILITY, choices, () -> open(viewer, 0));
    }

    /** extra：TEAM 的「N 名成员」（简介），PLAYER 的「在线状态：离线」/「所属军队：…」（键值） */
    private static void row(ServerPlayer viewer, List<LeaderChoices.Choice> choices, Kind kind, String key, String name, ItemStack icon, PanelCell.Line extra) {
        Level now = levelFor(viewer, kind, key);
        PanelCell cell = StrikePanel.cell(icon, name, now.color).glint(now != Level.NEUTRAL)
                .kv(kind == Kind.PLAYER ? "关系" : "当前", now.label, PanelCell.Tone.VALUE);
        if (extra != null) cell.rows(List.of(extra));
        ItemStack card = cell.intro("你名下 " + armiesOf(viewer).size() + " 支军队会一起改变").left("在中立和敌对之间切换").right("在中立和敌对之间切换").build();
        choices.add(LeaderChoices.Choice.state(card, (right, shift) -> {
            Level to = now.next(right);
            var r = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(viewer), LeaderDispatcher.Action.of(StrikePanel.faction(viewer), "faction", "enemy", "set",
                    kind.name().toLowerCase(java.util.Locale.ROOT), key, to.key()));
            LeaderNotify.actionBar(viewer, r.ok() ? name + "：" + to.label : r.text());
            openHostility(viewer, kind);
        }));
    }

}
