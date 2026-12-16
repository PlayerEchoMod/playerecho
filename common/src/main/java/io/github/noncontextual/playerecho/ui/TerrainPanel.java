package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.SquadOps;
import io.github.noncontextual.playerecho.world.WorldState;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/** One editor per open flow. KEEP deliberately reads no squad value into the draft. */
public final class TerrainPanel {
    private enum Value {
        KEEP("保持", PanelCell.Tone.MUTED), ON("允许", PanelCell.Tone.of(true)), OFF("不允许", PanelCell.Tone.of(false));
        final String label;
        final PanelCell.Tone tone;
        Value(String label, PanelCell.Tone tone) { this.label = label; this.tone = tone; }
        Value next(boolean reverse) { return values()[Math.floorMod(ordinal() + (reverse ? -1 : 1), 3)]; }
    }

    private final ServerPlayer viewer;
    private final LeaderArmy army;
    private Value dig = Value.KEEP, place = Value.KEEP;

    private TerrainPanel(ServerPlayer viewer) {
        this.viewer = viewer;
        this.army = StrikePanel.army(viewer);
    }

    public static void open(ServerPlayer viewer) {
        new TerrainPanel(viewer).edit();
    }

    private boolean current() {
        if (StrikePanel.army(viewer) == army && LeaderDispatcher.armies(LeaderDispatcher.Issuer.of(viewer)).contains(army.faction)) return true;
        LeaderNotify.result(viewer, false, "军队已变化，请重新选择");
        viewer.closeContainer();
        return false;
    }

    private void edit() {
        if (!current()) return;
        var choices = List.of(
                choice(Items.IRON_PICKAXE, "挖掘", "控制 Bot 挖掘或破坏方块的权限", dig, right -> dig = dig.next(right)),
                choice(Items.COBBLESTONE, "放置", "控制 Bot 搭路或放置方块的权限", place, right -> place = place.next(right)));
        var next = new LeaderChoices.Choice(StrikePanel.cell(Items.ARROW, PanelFlow.NEXT_SQUADS, ChatFormatting.AQUA)
                .intro("选择要应用地形破坏权限的现有编队")
                .kv("挖掘", dig.label, dig.tone).kv("放置", place.label, place.tone).kv("范围", "选中的现有编队", PanelCell.Tone.VALUE).left("选择编队").build(), this::pick);
        LeaderChoices.open(viewer, PanelTitle.TERRAIN, choices, () -> StrikePanel.openView(viewer, StrikePanel.View.MAIN), next, 0, PanelClick.rowsFor(choices.size()));
    }

    private LeaderChoices.Choice choice(Item icon, String label, String desc, Value value, java.util.function.Consumer<Boolean> cycle) {
        return LeaderChoices.Choice.state(StrikePanel.stateCell(icon, label, value.label, value.tone, value == Value.ON)
                .intro(desc).kv("选项", "保持 ｜ 允许 ｜ 不允许", PanelCell.Tone.PLAIN).left("下一个").right("上一个").build(), (right, shift) -> { cycle.accept(right); edit(); });
    }

    private void pick() {
        if (!current()) return;
        if (dig == Value.KEEP && place == Value.KEEP) {
            LeaderNotify.result(viewer, false, "先选择要应用的挖掘或放置权限");
            return;
        }
        // Capture the exact squads shown before confirmation, including each army in the combined-panel mode.
        var scope = new LinkedHashMap<LeaderArmy, Map<Integer, String>>();
        for (var a : StrikePanel.armies(viewer)) {
            var identities = new LinkedHashMap<Integer, String>();
            for (int n : SquadPanel.list(a, SquadOps.roster(a))) identities.put(n, a.squads[n].identity);
            scope.put(a, identities);
        }
        var details = List.of(PanelCell.Line.kv("挖掘", dig.label, dig.tone), PanelCell.Line.kv("放置", place.label, place.tone), PanelCell.Line.kv("范围", "选中的现有编队", PanelCell.Tone.VALUE));
        SquadPanel.openPick(viewer, new SquadPanel.Pending("terrain", "", "地形破坏", picked -> apply(scope, picked),
                this::edit, PanelFlow.APPLY, details));
    }

    private void apply(Map<LeaderArmy, Map<Integer, String>> scope, SquadPanel.Picked picked) {
        if (!current()) return;
        var selected = new LinkedHashMap<LeaderArmy, Set<Integer>>();
        var held = LeaderDispatcher.armies(LeaderDispatcher.Issuer.of(viewer));
        for (var entry : scope.entrySet()) {
            var a = entry.getKey();
            if (!picked.all() && a != army) continue;
            var ids = entry.getValue();
            var squads = picked.all() ? ids.keySet() : picked.squads();
            if (!held.contains(a.faction) || squads.stream().anyMatch(n -> !ids.containsKey(n) || !ids.get(n).equals(a.squads[n].identity))) {
                LeaderNotify.result(viewer, false, "编队已变化，请重新选择");
                edit();
                return;
            }
            selected.put(a, squads);
        }
        var undo = new ArrayList<Runnable>();
        for (var entry : selected.entrySet()) {
            var a = entry.getKey();
            var wasDig = new HashMap<>(a.squadDig);
            var wasPlace = new HashMap<>(a.squadPlace);
            undo.add(() -> {
                restore(a.squadDig, wasDig);
                restore(a.squadPlace, wasPlace);
            });
        }
        boolean saved = WorldState.saveEdit(LeaderArmy.KEY, () -> selected.forEach((army, squads) -> {
            for (int n : squads) {
                if (dig != Value.KEEP) army.squadDig.put(n, dig == Value.ON);
                if (place != Value.KEEP) army.squadPlace.put(n, place == Value.ON);
            }
        }), () -> undo.forEach(Runnable::run));
        if (!saved) {
            LeaderNotify.result(viewer, false, "地形权限保存失败，已恢复原设置");
            return;
        }
        LeaderNotify.actionBar(viewer, net.minecraft.network.chat.Component.literal("已应用：挖掘 ")
                .append(LeaderNotify.resultText(true, dig.label)).append("，放置 ")
                .append(LeaderNotify.resultText(true, place.label)));
        StrikePanel.openView(viewer, StrikePanel.View.MAIN);
        ArmyPanels.refreshAfterCommand(viewer.level().getServer());
    }

    private static void restore(Map<Integer, Boolean> table, Map<Integer, Boolean> before) {
        table.clear();
        table.putAll(before);
    }
}
