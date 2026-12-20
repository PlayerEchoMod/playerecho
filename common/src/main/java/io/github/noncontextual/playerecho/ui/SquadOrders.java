package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.SettingCommands;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.LeaderOrderSpec;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadScope;
import io.github.noncontextual.playerecho.army.TotemRecall;
import io.github.noncontextual.playerecho.world.WorldState;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** 从成员页发给单支编队的命令。范围取入口的队号，不读选编队页的记忆。 */
public final class SquadOrders {
    private SquadOrders() {}

    public static void open(ServerPlayer p, int squad) {
        open(p, squad, StrikePanel.army(p).squads[squad].identity);
    }

    private static void open(ServerPlayer p, int squad, String identity) {
        if (!current(p, squad, identity)) return;
        var army = StrikePanel.army(p);
        var team = army.squads[squad];
        var stance = LeaderOrderSpec.get().label(team.state.stance());
        var scope = team.displayName();
        boolean recall = team.totemRecall;
        boolean wraith = Squad.wraithPool(army.faction, squad);
        String toggle = recallLabel(!recall);
        LeaderChoices.single(p, PanelTitle.SQUAD_ORDERS, List.of(
                new LeaderChoices.Choice(StrikePanel.stateCell(Items.TARGET, "交战姿态", stance, PanelCell.Tone.VALUE, false)
                        .kv("范围", scope, PanelCell.Tone.VALUE).left("打开").build(), () -> openStance(p, squad, identity)),
                terrainEntry(army, squad, scope, () -> openTerrain(p, squad, identity)),
                entry(Items.ENDER_EYE, "预设", scope, () -> openPresets(p, squad, identity)),
                wraith || !TotemRecall.available(army) ? LeaderChoices.Choice.info(totemUnavailable(wraith))
                        : LeaderChoices.Choice.state(StrikePanel.stateCell(Items.TOTEM_OF_UNDYING, "滞留图腾", recallLabel(recall), PanelCell.Tone.of(recall), recall)
                        .kv("范围", scope, PanelCell.Tone.VALUE).kv("适用", "NULL（不含 Wraith、_slicee）", PanelCell.Tone.VALUE)
                        .kv("触发", "身上最后一枚图腾用掉后", PanelCell.Tone.VALUE).kv("计数", "双手、背包散装（不含盒内）", PanelCell.Tone.VALUE)
                        .kv("效果", "回末地待命并补满补给", PanelCell.Tone.VALUE).left(toggle).right(toggle).build(),
                        (right, shift) -> setTotemRecall(p, squad, identity, !recall))), () -> {
                    if (current(p, squad, identity)) SquadPanel.openMembers(p, squad);
                }, true);
    }

    public static String recallLabel(boolean on) { return on ? "开启" : "关闭"; }

    private static ItemStack totemUnavailable(boolean wraith) {
        var c = StrikePanel.cell(Items.TOTEM_OF_UNDYING, "滞留图腾", ChatFormatting.GRAY).kv("当前", "不适用", PanelCell.Tone.VALUE);
        return c.unavailable(wraith ? "Wraith、_slicee 不触发" : "这个时期没有滞留图腾").build();
    }

    private static boolean current(ServerPlayer p, int squad, String identity) {
        if (!identity.equals(StrikePanel.army(p).squads[squad].identity)
                || !LeaderDispatcher.armies(LeaderDispatcher.Issuer.of(p)).contains(StrikePanel.faction(p))) {
            LeaderNotify.actionBar(p, "编队已变化，请重新打开本队命令");
            p.closeContainer();
            return false;
        }
        return true;
    }

    private static void setTotemRecall(ServerPlayer p, int squad, String identity, boolean enabled) {
        if (!current(p, squad, identity)) return;
        if (!applyTotemRecall(p, Map.of(squad, identity), enabled)) return;
        LeaderNotify.actionBar(p, StrikePanel.army(p).squads[squad].displayName() + " 滞留图腾：" + recallLabel(enabled));
        open(p, squad);
    }

    static boolean applyTotemRecall(ServerPlayer p, Map<Integer, String> scope, boolean enabled) {
        if (!LeaderDispatcher.armies(LeaderDispatcher.Issuer.of(p)).contains(StrikePanel.faction(p))) {
            p.closeContainer();
            return false;
        }
        var army = StrikePanel.army(p);
        for (var entry : scope.entrySet()) {
            int n = entry.getKey();
            if (n < 0 || n >= Squad.COUNT || !army.squads[n].identity.equals(entry.getValue())) {
                LeaderNotify.actionBar(p, "编队已变化，请重新选择滞留图腾范围");
                p.closeContainer();
                return false;
            }
        }
        Map<Integer, Boolean> previous = new LinkedHashMap<>();
        for (int n : scope.keySet()) if (!Squad.wraithPool(army.faction, n)) previous.put(n, army.squads[n].totemRecall);
        if (previous.isEmpty()) {
            LeaderNotify.actionBar(p, "所选编队不适用滞留图腾（仅 NULL 可用）");
            return false;
        }
        if (!WorldState.saveEdit(LeaderArmy.KEY,
                () -> previous.keySet().forEach(n -> army.squads[n].totemRecall = enabled),
                () -> previous.forEach((n, value) -> army.squads[n].totemRecall = value))) {
            LeaderNotify.actionBar(p, "滞留图腾保存失败，已保留原设置");
            return false;
        }
        return true;
    }

    private static void openStance(ServerPlayer p, int squad, String identity) {
        if (!current(p, squad, identity)) return;
        var choices = new ArrayList<LeaderChoices.Choice>();
        String current = StrikePanel.army(p).squads[squad].state.stance();
        for (var stance : LeaderOrderSpec.get().stances) {
            var action = new LeaderDispatcher.Action(StrikePanel.faction(p), "stance", List.of(stance.id()), Squad.token(StrikePanel.faction(p), squad));
            var item = StrikePanel.cell(StrikePanel.icon(stance.icon()), stance.label(), ChatFormatting.AQUA).intro(stance.note()).left("查看确认");
            choices.add(LeaderChoices.Choice.tick(item.build(), () -> current.equals(stance.id()),
                    () -> confirm(p, squad, identity, List.of(PanelLore.stat("交战姿态", stance.label(), PanelCell.Tone.VALUE.color)), action, () -> openStance(p, squad, identity))));
        }
        LeaderChoices.single(p, PanelTitle.STANCE, choices, () -> open(p, squad, identity), true);
    }

    private static void openTerrain(ServerPlayer p, int squad, String identity) {
        if (!current(p, squad, identity)) return;
        var choices = new ArrayList<LeaderChoices.Choice>();
        var army = StrikePanel.army(p);
        for (boolean dig : new boolean[]{true, false}) {
            boolean allowed = dig ? army.digAllowed(squad) : army.placeAllowed(squad);
            String op = dig ? "挖掘" : "放置";
            var item = StrikePanel.stateCell(dig ? Items.IRON_PICKAXE : Items.COBBLESTONE, op, SettingCommands.terrainLabel(allowed),
                    PanelCell.Tone.of(allowed), allowed).leftOrRight("切换").shiftClick("恢复继承").build();
            choices.add(LeaderChoices.Choice.state(item, (right, shift) -> {
                if (!current(p, squad, identity)) return;
                String value = shift ? "clear" : allowed ? "off" : "on";
                var action = LeaderDispatcher.Action.of(army.faction, "faction", "army", "set", dig ? "squaddig" : "squadplace", Squad.token(army.faction, squad), value);
                confirm(p, squad, identity, List.of(shift ? PanelLore.stat(op, "恢复继承", PanelCell.Tone.VALUE.color) : terrainStat(op, !allowed)), action, () -> openTerrain(p, squad, identity));
            }));
        }
        LeaderChoices.single(p, PanelTitle.TERRAIN, choices, () -> open(p, squad, identity), true);
    }

    private static void openPresets(ServerPlayer p, int squad, String identity) {
        if (!current(p, squad, identity)) return;
        var choices = new ArrayList<LeaderChoices.Choice>();
        for (var preset : StanceFlow.Preset.values()) {
            var details = presetRows(preset);
            var summary = new ArrayList<Component>(List.of(PanelLore.stat("预设", preset.label, PanelCell.Tone.VALUE.color)));
            summary.addAll(details);
            var item = StrikePanel.cell(StrikeOrderPage.presetIcon(preset), preset.label, ChatFormatting.AQUA).left("查看确认");
            details.forEach(item::kv);
            choices.add(new LeaderChoices.Choice(item.build(),
                    () -> confirm(p, squad, identity, summary, preset.action(StrikePanel.faction(p), SquadScope.of(squad)), () -> openPresets(p, squad, identity))));
        }
        LeaderChoices.single(p, PanelTitle.PRESET, choices, () -> open(p, squad, identity), true);
    }

    /** 预设的各项（「盔甲：脱」）：一项一行键值 */
    private static List<Component> presetRows(StanceFlow.Preset preset) {
        var out = new ArrayList<Component>();
        for (PanelCell.Line d : preset.details) out.add(PanelLore.stat(d.label(), d.value(), d.tone().color));
        return out;
    }

    private static LeaderChoices.Choice entry(Item icon, String name, String scope, Runnable open) {
        return new LeaderChoices.Choice(StrikePanel.cell(icon, name, ChatFormatting.AQUA).kv("范围", scope, PanelCell.Tone.VALUE).left("打开").build(), open);
    }

    private static LeaderChoices.Choice terrainEntry(LeaderArmy army, int squad, String scope, Runnable open) {
        boolean dig = army.digAllowed(squad), place = army.placeAllowed(squad);
        boolean own = army.squadTerrain.containsKey(squad) || army.squadDig.containsKey(squad) || army.squadPlace.containsKey(squad);
        var stack = StrikePanel.cell(Items.IRON_PICKAXE, "地形破坏", ChatFormatting.AQUA).intro("控制该编队的挖掘与放置方块权限")
                .kv(PanelLore.row(terrainStat("挖掘", dig), terrainStat("放置", place)))
                .kv("来源", own ? "单独设置" : "跟随全军", PanelCell.Tone.VALUE).kv("范围", scope, PanelCell.Tone.VALUE).left("打开").build();
        return new LeaderChoices.Choice(stack, open);
    }

    // 守则 10
    private static Component terrainStat(String op, boolean allowed) {
        return PanelLore.stat(op, SettingCommands.terrainLabel(allowed), PanelLore.switchColor(allowed));
    }

    private static void confirm(ServerPlayer p, int squad, String identity, List<Component> details, LeaderDispatcher.Action action, Runnable back) {
        if (!current(p, squad, identity)) return;
        var cell = StrikePanel.cell(Items.EMERALD, PanelFlow.APPLY, ChatFormatting.GREEN).left("应用并回到队伍成员")
                .kv("范围", StrikePanel.army(p).squads[squad].displayName(), PanelCell.Tone.VALUE);
        details.forEach(cell::kv);
        var button = cell.build();
        var apply = new LeaderChoices.Choice(button, () -> {
            if (!current(p, squad, identity)) return;
            var result = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(p), action);
            LeaderDispatcher.notify(p, result);
            if (result.ok()) SquadPanel.openMembers(p, squad);
        });
        LeaderChoices.open(p, PanelTitle.SQUAD_ORDERS, List.of(), back, apply, 0, 1);
    }
}
