package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.Roster;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadOps;
import io.github.noncontextual.playerecho.army.SquadScope;
import io.github.noncontextual.playerecho.world.BlockPreference;
import io.github.noncontextual.playerecho.world.SettingKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 放方块偏好页 */
public final class BlockPreferencePage {
    private BlockPreferencePage() {}

    static Item blockItem(BlockPreference preference) {
        return net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(net.minecraft.resources.Identifier.withDefaultNamespace(preference.id));
    }

    static List<String> alsoAll(ServerPlayer player, SquadScope scope) {
        if (!scope.all()) return List.of();
        LeaderArmy selected = StrikePanel.army(player);
        return StrikePanel.armies(player).stream().filter(a -> a != selected).map(a -> a.faction).toList();
    }

    /**
     * 编队实际用的搭路方块（编队卡片）：单独设置 / 将军池默认黑曜石 / 没单独设的默认（11-08 起原来的全军偏好迁成这个默认，存档键不变）
     */
    public static String squadBlockLabel(LeaderArmy army, int n) {
        BlockPreference set = army.squadBlocks.get(n);
        if (set != null) return set.label + "（单独设置）";
        var pool = poolBlock(army, n);
        if (pool != null) return pool.label + "（" + Squad.poolName(army.faction, n) + "默认）";
        return army.blockPreference.label + "（默认）";
    }

    /** 选方块页的草稿（单选打勾）；回主面板（离开流程）时丢掉 */
    static final Map<UUID, BlockPreference> BLOCK_DRAFT = new HashMap<>();
    /** 选编队页的任务：键固定（不随方块变），记住上次应用到的编队 */
    static SquadPanel.Pending blockPending(BlockPreference b, java.util.function.Consumer<SquadPanel.Picked> done, Runnable back) {
        return new SquadPanel.Pending("block", "", "搭路方块", done, back, PanelFlow.APPLY,
                List.of(PanelCell.Line.kv("搭路方块", b.label), PanelCell.Line.intro("全选同时设置全军默认")));
    }

    /** 预选：上次应用到的编队里第一个（编号小的先，未编队池在后）现在用的方块；没应用过 = 没单独设的默认 */
    static BlockPreference rememberedBlock(ServerPlayer viewer) {
        LeaderArmy army = StrikePanel.army(viewer);
        SquadPanel.Ui u = SquadPanel.ui(viewer);
        String k = SquadPanel.key(blockPending(army.blockPreference, x -> {}, null));
        List<Integer> ordered = u.rememberedAll.contains(k) ? SquadPanel.list(army, SquadOps.roster(army))
                : Squad.ordered(u.remembered.getOrDefault(k, java.util.Set.of()));
        if (ordered.isEmpty()) return army.blockPreference;
        int n = ordered.getFirst();
        BlockPreference set = army.squadBlocks.get(n);
        return set != null ? set : poolBlock(army, n) != null ? poolBlock(army, n) : army.blockPreference;
    }

    static BlockPreference poolBlock(LeaderArmy army, int n) { return BlockPreference.byId(Roster.pathBlock(army, n)); }

    /** 主面板「搭路方块」：开一次新流程（草稿 = 上次应用的方块） */
    public static void openBlockPreference(ServerPlayer viewer) {
        if (!LeaderDispatcher.armies(LeaderDispatcher.Issuer.of(viewer)).contains(StrikePanel.faction(viewer))) { viewer.closeContainer(); return; }
        BLOCK_DRAFT.put(viewer.getUUID(), rememberedBlock(viewer));
        openBlockPage(viewer);
    }

    /** 选方块页（按内容定行数）：四种方块单选，「✔」= 上次应用的，点一种直接进选编队页；返回回主面板 */
    static void openBlockPage(ServerPlayer viewer) {
        UUID id = viewer.getUUID();
        var choices = new ArrayList<LeaderChoices.Choice>();
        for (BlockPreference preference : BlockPreference.values())
            choices.add(StrikePanel.tick(blockItem(preference), preference.label, () -> BLOCK_DRAFT.get(id) == preference, () -> {
                BLOCK_DRAFT.put(id, preference);
                pickBlockSquads(viewer, preference, () -> openBlockPage(viewer));
            }, "优先使用已有方块；缺少时使用其他可用方块", "选中后选编队"));
        LeaderChoices.single(viewer, PanelTitle.BLOCK, choices, () -> StrikePanel.openView(viewer, StrikePanel.View.MAIN), true);
    }

    /** 选编队页 →「应用到编队」：全选 = 全军（没单独设的默认 + 列出的全部编队与未编队池）；做完回主面板，失败留在选编队页 */
    static void pickBlockSquads(ServerPlayer viewer, BlockPreference b, Runnable back) {
        SquadPanel.openPick(viewer, blockPending(b, picked -> {
            LeaderArmy army = StrikePanel.army(viewer);
            List<Integer> squads = new ArrayList<>(picked.all() ? SquadPanel.list(army, SquadOps.roster(army)) : Squad.ordered(picked.squads()));
            List<LeaderDispatcher.Action> acts = new ArrayList<>();
            if (picked.all()) acts.add(LeaderDispatcher.Action.set(StrikePanel.faction(viewer), SettingKey.BLOCK, b.id));
            // 「全部」= 身上每支军队的全军（panel_tidy_1115）
            for (String o : alsoAll(viewer, picked.scope())) acts.add(LeaderDispatcher.Action.set(o, SettingKey.BLOCK, b.id));
            for (int n : squads) acts.add(LeaderDispatcher.Action.set(StrikePanel.faction(viewer), SettingKey.SQUAD_BLOCK, Squad.token(StrikePanel.faction(viewer), n), b.id));
            if (!StrikePanel.dispatchAll(viewer, acts)) return;
            LeaderNotify.actionBar(viewer, (picked.all() ? "全军" : squads.size() + " 个编队") + " 搭路方块：" + b.label);
            StrikePanel.openView(viewer, StrikePanel.View.MAIN);
        }, back));
    }
}
