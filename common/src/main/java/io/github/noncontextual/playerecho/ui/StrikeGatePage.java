package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.GateArmy;
import io.github.noncontextual.playerecho.deploy.GateBatches;
import io.github.noncontextual.playerecho.deploy.GatePresets;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.deploy.StrikeLayouts;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.world.TargetKind;
import io.github.noncontextual.playerecho.world.SettingKey;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.ui.PanelCell.Tone;
import net.minecraft.ChatFormatting;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import java.util.ArrayList;
import java.util.List;

final class StrikeGatePage extends StrikePanel {
    static final String PRESET_GUIDE = "在第四行保存/加载你的预设，在第五行使用开关门技能";

    StrikeGatePage(int id, Inventory inv, ServerPlayer viewer, int page) {
        super(id, inv, viewer, View.PORTAL, page);
    }

    @Override
    boolean clickPage(int slot, Control c, PanelClick.Click click) {
        switch (c) {
            case GATE_PRESET -> {
                clickGatePreset(groupIndex(c, slot)+1, click.right());
                return false;
            }
            case GATE_BATCH -> {
                int n = groupIndex(c, slot) + 1;
                if (click.right() && GateBatches.manual(viewer.getUUID(), army, n) != null) { openNet(); return true; }
                return clickBatch(n);
            }
            case GATE_NET -> { openNet(); return true; }
            case SHAPE -> { openShapes(); return true; }
            case PLACEMENT -> { openPlacement(); return true; }
            case CENTRE -> { openCentre(new Centre(StrikeDrafts.draftSettings(viewer).kind, StrikeDrafts.draftSettings(viewer).targetPlayer, null, StrikeDrafts.draftSettings(viewer).targetName)); return true; }
            case GATE_RUN -> { return applyGate(StrikeDrafts.draftSettings(viewer)) && showSaved("在地狱门页点批次格开关门"); }
            default -> { return false; }
        }
    }

    @Override
    boolean editDraft(Control c, PanelClick.Click click, int slot) {
        StrikeSettings d = StrikeDrafts.draftSettings(viewer);
        int step = click.step(), dir = click.dir();
        switch (c) {
            case GATES -> d.gates += step;
            case LAYERS -> d.layers += step;
            case INTERVAL -> d.interval += step;
            case CLOSE_INTERVAL -> d.closeInterval += step;
            case CLOSE_ORDER -> {
                var all = StrikeSettings.CloseOrder.values();
                d.closeOrder = all[Math.floorMod(d.closeOrder.ordinal() + dir, all.length)];
            }
            case HOVER -> {
                var all = StrikeSettings.HoverHeight.values();
                d.hoverHeight = all[Math.floorMod(d.hoverHeight.ordinal() + dir, all.length)];
            }
            case DENSITY -> {
                var all = StrikeSettings.Density.values();
                d.density = all[Math.floorMod(d.density.ordinal() + dir, all.length)];
            }
            default -> {
                return false;
            }
        }
        d.clamp();
        return true;
    }

    /** 把地狱门页草稿写进设置：只发改了的项，每项一条 gate set（同命令）；有一条失败就停 */
    private boolean applyGate(StrikeSettings d) {
        StrikeSettings s = NullStrike.settings(viewer, army);
        List<LeaderDispatcher.Action> acts = new ArrayList<>();
        if (d.placement != s.placement) acts.add(LeaderDispatcher.Action.set(army.faction, SettingKey.PLACEMENT, d.placement.name().toLowerCase(java.util.Locale.ROOT)));
        if (d.density != s.density) acts.add(LeaderDispatcher.Action.set(army.faction, SettingKey.DENSITY, d.density.id()));
        if (d.hoverHeight != s.hoverHeight) acts.add(LeaderDispatcher.Action.set(army.faction, SettingKey.HOVER_HEIGHT, d.hoverHeight.id()));
        if (d.layers != s.layers) acts.add(LeaderDispatcher.Action.set(army.faction, SettingKey.LAYERS, String.valueOf(d.layers)));
        if (d.gates != s.gates) acts.add(LeaderDispatcher.Action.set(army.faction, SettingKey.GATES, String.valueOf(d.gates)));
        if (d.shape != s.shape) acts.add(LeaderDispatcher.Action.set(army.faction, SettingKey.SHAPE, StrikeLayouts.SHAPES[d.shape]));
        if (d.interval != s.interval) acts.add(LeaderDispatcher.Action.set(army.faction, SettingKey.INTERVAL, String.valueOf(d.interval)));
        if (d.closeOrder != s.closeOrder) acts.add(LeaderDispatcher.Action.set(army.faction, SettingKey.CLOSE_ORDER, d.closeOrder.id()));
        if (d.closeInterval != s.closeInterval) acts.add(LeaderDispatcher.Action.set(army.faction, SettingKey.CLOSE_INTERVAL, String.valueOf(d.closeInterval)));
        if (d.kind != s.kind || !java.util.Objects.equals(d.targetPlayer, s.targetPlayer))
            acts.add(d.kind == TargetKind.PLAYER && d.targetPlayer != null
                    ? LeaderDispatcher.Action.of(army.faction, "faction", "gate", "centre", "player", d.targetPlayer.toString())
                    : LeaderDispatcher.Action.of(army.faction, "faction", "gate", "centre", d.kind == TargetKind.SELF ? "self" : "crosshair"));
        // 地狱门占同一格：有地狱门的几支军队一起改（它们共用一批门）
        return dispatchAll(acts) && fanSettings(acts, holders(armies, Control.GATE), (o, a) -> true);
    }

    /**
     * 地狱门页的批次格：开着 = 关这一批（没出的兵回待命）；关着 = 先把本页的设置存下，再按它开这一批（有地狱门的别的军队 +阵营 一起出兵）。
     * 关掉后在别处重开同一批 = 接着出没出完的兵（GateBatches.addManual）
     */
    private boolean clickBatch(int n) {
        GateBatches.Batch b = GateBatches.manual(viewer.getUUID(), army, n);
        if (b != null) return mainAction(LeaderArmy.forGate(b.job.army), "gate", "close", String.valueOf(n));
        if (!applyGate(StrikeDrafts.draftSettings(viewer))) return false;
        List<String> words = new ArrayList<>(List.of("gate", "open", String.valueOf(n)));
        for (LeaderArmy a : holders(armies, Control.GATE)) if (a != army) words.add("+" + a.faction);
        return mainAction(army, words.toArray(String[]::new));
    }

    private void clickGatePreset(int n, boolean save) {
        if (!Tokens.carries(viewer, army.faction)) {
            LeaderNotify.result(viewer,false,"需要这支军队的领袖信物");
            return;
        }
        var draft = StrikeDrafts.draftSettings(viewer);
        if (save) {
            if (!GatePresets.validCentre(draft)) {
                LeaderNotify.result(viewer,false,"请先选择有效的开门中心");
                return;
            }
            boolean saved = GatePresets.save(viewer.getUUID(),army.faction,n,draft);
            LeaderNotify.result(viewer,saved,saved ? "已保存门预设 " + n : "门预设保存失败");
        } else {
            var preset = GatePresets.get(viewer.getUUID(),army.faction,n);
            if (preset == null) {
                LeaderNotify.result(viewer,false,"门预设 " + n + " 为空，右键保存本页参数");
                return;
            }
            GatePresets.load(preset,draft);
            draft.selectedGatePreset=n;
            LeaderNotify.result(viewer,true,"已载入门预设 " + n + PanelClick.UNCONFIRMED);
        }
        render();
    }

    @Override
    void renderPage() {
        StrikeSettings s = StrikeDrafts.draftSettings(viewer);
        MinecraftServer server = viewer.level().getServer();
        put(slot(PORTAL, Control.SHAPE), cell(shapeItem(s.shape), "形状", ChatFormatting.AQUA));
        put(slot(PORTAL, Control.GATES), cell(Items.OBSIDIAN, "门数", ChatFormatting.AQUA).count(s.gates).intro("门数 × 层数 ≤ 128"));
        put(slot(PORTAL, Control.LAYERS), cell(Items.LADDER, "层数", ChatFormatting.AQUA).count(s.layers)
                .intro("1-8 层，层距 6 格").intro("贴地表只有 1 层，混合至少 2 层"));
        put(slot(PORTAL, Control.INTERVAL), cell(Items.CLOCK, "开门间隔", ChatFormatting.AQUA).count(Math.max(1, s.interval)).intro("0 tick = 同时开启；20 tick = 1 秒"));
        put(slot(PORTAL, Control.PLACEMENT), cell(placementItem(s.placement), "放置", ChatFormatting.AQUA).intro(placementNote(s.placement)));
        put(slot(PORTAL, Control.CENTRE), cell(Items.COMPASS, "开门中心", ChatFormatting.AQUA));
        put(slot(PORTAL, Control.DENSITY), cell(Items.PISTON, "密度", ChatFormatting.AQUA).intro(densityNote(s.density)));
        put(slot(PORTAL, Control.HOVER), cell(Items.FEATHER, "浮空高度", ChatFormatting.AQUA)
                .intro("悬空的门离 TNT 矿车落点至少 " + s.hoverHeight.drop + " 格").intro("贴地表的门不变")
                .kv(PanelLore.row(countStat("低", 6), countStat("标准", 10), countStat("高", 16), countStat("很高", 24))));
        put(slot(PORTAL, Control.CLOSE_ORDER), cell(Items.HOPPER, "关门顺序", ChatFormatting.AQUA).intro("开门时随这一批记下"));
        put(slot(PORTAL, Control.CLOSE_INTERVAL), cell(Items.REPEATER, "关门间隔", ChatFormatting.AQUA).count(s.closeInterval)
                .intro(s.closeOrder == StrikeSettings.CloseOrder.ALL ? "一齐关时不用" : "每座门之间，20 tick = 1 秒"));
        // 设置只管下一批（开着的各批用各自开门时的设置），不灰
        for (int n=1; n<=GatePresets.SLOTS; n++) {
            var preset = GatePresets.get(viewer.getUUID(),army.faction,n);
            boolean selected = preset != null && s.selectedGatePreset==n;
            String name=(selected ? "✔ " : "")+"预设 "+n;
            if (preset == null) {
                put(GATE_PRESET_ROW+n-1,cell(Items.GRAY_DYE,name,ChatFormatting.GRAY).count(n));
            } else {
                put(GATE_PRESET_ROW+n-1,presetCell(cell(Items.FILLED_MAP,name,selected ? ChatFormatting.GREEN : ChatFormatting.AQUA).count(n).glint(selected),
                        PresetDetails.gate(preset),selected && !preset.equals(GatePresets.capture(s))));
            }
        }
        renderBatches(server);
        renderNet();
        // 参数都在本页格上看得见，确认格只写看不见的（R12）
        put(PanelClick.CONFIRM, cell(Items.LIME_DYE, PanelFlow.SAVE, ChatFormatting.GREEN)
                .intro(PRESET_GUIDE));
    }

    /** 预设格：PresetDetails 的行；载入后又改过的写「草稿：已修改」 */
    private void renderBatches(MinecraftServer server) {
        for (int n = 1; n <= GateBatches.MANUAL; n++) {
            int at = BATCH_ROW + n - 1;
            GateBatches.Batch b = GateBatches.manual(viewer.getUUID(), army, n);
            if (b == null) {
                GateBatches.Resume r = GateBatches.resume(viewer.getUUID(), army, n);
                put(at, r == null ? cell(Items.OBSIDIAN, "第 " + n + " 批", ChatFormatting.GRAY).count(n).kv("当前", "关", Tone.OFF)
                        : cell(Items.CRYING_OBSIDIAN, "第 " + n + " 批", ChatFormatting.YELLOW).count(n).kv("当前", "关（没出完）", Tone.OFF).intro("重新开门，接着出剩下的 Bot"));
                continue;
            }
            StrikeJob j = b.job;
            int left = 0;
            for (GateArmy a : j.armies()) left += StagedBots.stagedCount(LeaderArmy.forGate(a));
            String armiesLabel = String.join(" + ", j.armies().stream().map(GateArmy::label).toList());
            put(at, cell(Items.RESPAWN_ANCHOR, "✔ 第 " + n + " 批", ChatFormatting.LIGHT_PURPLE).count(n).glint(true).kv("当前", "开", Tone.ON)
                    .kv("军队", armiesLabel, Tone.VALUE).kv("位置", SquadPanel.worldLabel(WorldScope.id(j.world)) + " " + j.x + " " + j.y + " " + j.z, Tone.VALUE)
                    .kv("状态", j.status(), Tone.VALUE).kv("待命", left + " 名", Tone.count(left)).kv("网络", j.network ? "接入全服门网" : "普通地狱门", Tone.of(j.network))
                    .kv("我的进门目的地", army.gateDest == null ? io.github.noncontextual.playerecho.deploy.GateRoute.RANDOM.label() : army.gateDest.label(), Tone.VALUE));

        }
    }

    private void openShapes() {
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        StrikeSettings d = StrikeDrafts.draftSettings(viewer);
        for (int i = 0; i < StrikeLayouts.SHAPES.length; i++) {
            int index = i;
            choices.add(tick(shapeItem(i), NullStrike.shapeLabel(i), () -> d.shape == index, () -> {
                StrikeDrafts.draftSettings(viewer).shape = index;
                draftChosen("形状：" + NullStrike.shapeLabel(index), View.PORTAL);
            }));
        }
        LeaderChoices.single(viewer, PanelTitle.GATE_SHAPE, choices, () -> openView(viewer, View.PORTAL), false);
    }

    /**
     * gate_network_1210 §12.1 #2、§12.3：门网格（或开着的批次格右键）= 首领管的两件事——本军各批门开 / 关网络功能（同命令 gate net），
     * 和自己个人的进门目的地（随机 / 自己的某批门 / 跟踪某人，同命令 gate dest）；自己一批门都没开时也能设目的地
     */
    private void openNet() {
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        for (int m = 1; m <= GateBatches.MANUAL; m++) {
            GateBatches.Batch b = GateBatches.manual(viewer.getUUID(), army, m);
            if (b == null || b.job.army != army) continue;
            int k = m;
            choices.add(tick(b.job.network ? Items.RESPAWN_ANCHOR : Items.OBSIDIAN, "第 " + k + " 批：" + (b.job.network ? "接入全服门网" : "普通地狱门"),
                    () -> b.job.network, () -> gateWords("net", String.valueOf(k), b.job.network ? "off" : "on"),
                    b.job.network ? "点一下改成普通地狱门：按原版规则通行，退出全服门网" : "点一下接入全服门网：全服开着网络的门互通，出口按进门的人定"));
        }
        var dest = army.gateDest == null ? io.github.noncontextual.playerecho.deploy.GateRoute.RANDOM : army.gateDest;
        choices.add(tick(Items.ENDER_PEARL, "我的进门目的地：随机", () -> dest.kind() == io.github.noncontextual.playerecho.deploy.GateRoute.Kind.RANDOM,
                () -> gateWords("dest", "random"), "走进任意网络门，随机从另一扇出来"));
        for (int m = 1; m <= GateBatches.MANUAL; m++) {
            if (GateBatches.manual(viewer.getUUID(), army, m) == null) continue;
            int to = m;
            choices.add(tick(Items.CRYING_OBSIDIAN, "我的进门目的地：第 " + m + " 批门",
                    () -> dest.kind() == io.github.noncontextual.playerecho.deploy.GateRoute.Kind.GROUP && dest.slots().contains(to), () -> gateWords("dest", String.valueOf(to))));
        }
        Centre who = new Centre(dest.kind() == io.github.noncontextual.playerecho.deploy.GateRoute.Kind.TRACK ? TargetKind.PLAYER : TargetKind.SELF, null, null, dest.track());
        choices.add(tick(Items.ENDER_EYE, "我的进门目的地：跟踪玩家" + (dest.track() == null ? "" : "（" + dest.track() + "）"),
                () -> dest.kind() == io.github.noncontextual.playerecho.deploy.GateRoute.Kind.TRACK,
                () -> openPlayers(PanelTitle.GATE_TRACK, who, this::openNet, c -> {
                    ServerPlayer t = c.player == null ? null : viewer.level().getServer().getPlayerList().getPlayer(c.player);
                    if (t != null) gateWords("dest", "track", t.getScoreboardName());
                }), "优先从这名玩家附近的可达网络门出来"));
        LeaderChoices.single(viewer, PanelTitle.GATE_ROUTE, choices, () -> openView(viewer, View.PORTAL), false);
    }

    /** 门网格：全服网络门与我的门网状态一眼看清；自己没开门时也能设进门目的地 */
    private void renderNet() {
        int batches = 0, gates = 0, mine = 0, mineOn = 0;
        for (GateBatches.Batch b : GateBatches.all()) {
            if (b.job.finished || b.job.closingDown.closing) continue;
            if (b.job.army == army) { mine++; if (b.job.network) mineOn++; }
            if (!b.job.network) continue;
            batches++;
            gates += b.job.gateCount();
        }
        var dest = army.gateDest == null ? io.github.noncontextual.playerecho.deploy.GateRoute.RANDOM : army.gateDest;
        put(slot(PORTAL, Control.GATE_NET), cell(Items.RESPAWN_ANCHOR, "门网", ChatFormatting.LIGHT_PURPLE).glint(gates > 0)
                .kv("全服网络门", batches + " 批 " + gates + " 扇", Tone.count(gates))
                .kv("本军开着的门", mine + " 批，接入门网 " + mineOn + " 批", Tone.count(mine))
                .kv("我的进门目的地", dest.label(), Tone.VALUE)
                .intro("设置进门目的地、切换本军各批门的网络"));
    }

    private void gateWords(String... words) {
        List<String> all = new ArrayList<>(List.of("gate"));
        all.addAll(List.of(words));
        mainAction(army, all.toArray(String[]::new));
        openView(viewer, View.PORTAL);
    }

    private void openPlacement() {
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        StrikeSettings.Placement now = StrikeDrafts.draftSettings(viewer).placement;
        for (StrikeSettings.Placement placement : StrikeSettings.Placement.values())
            choices.add(tick(placementItem(placement), placement.label, () -> now == placement, () -> {
                StrikeDrafts.draftSettings(viewer).placement = placement;
                draftChosen("放置：" + placement.label, View.PORTAL);
            }, placementNote(placement)));
        LeaderChoices.single(viewer, PanelTitle.GATE_PLACEMENT, choices, () -> openView(viewer, View.PORTAL), false);
    }

    /** 中心子属性页的选择（地狱门开门中心 / 凋零轨道炮打击中心；玩家页选了也直接记进设置页草稿） */
    private void openCentre(Centre now) {
        java.util.function.Consumer<Centre> store = c -> {
            StrikeSettings d = StrikeDrafts.draftSettings(viewer);
            d.kind = c.kind;
            d.targetPlayer = c.player;
            d.targetEntity = null;
            d.targetName = c.name;
            draftChosen("开门中心：" + NullStrike.targetLabel(viewer.level().getServer(), d), View.PORTAL);
        };
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        choices.add(tick(Items.COMPASS, "我的位置", () -> now.kind == TargetKind.SELF, () -> store.accept(new Centre(TargetKind.SELF, null, null, null))));
        choices.add(tick(Items.SPYGLASS, "准星方块", () -> now.kind == TargetKind.CROSSHAIR,
                () -> store.accept(new Centre(TargetKind.CROSSHAIR, null, null, null))));
        choices.add(LeaderChoices.Choice.tick(namedPlayer(now), () -> now.kind == TargetKind.PLAYER,
                () -> openPlayers(PanelTitle.GATE_PLAYER, now, () -> openCentre(now), store)));
        LeaderChoices.single(viewer, PanelTitle.GATE_CENTRE, choices, () -> openView(viewer, View.PORTAL), false);
    }

    /** 密度格的说明（design/tnt_minecart.md §1） */
    static String densityNote(StrikeSettings.Density d) {
        return switch (d) {
            case SPARSE -> "门与门的水平间距 × 1.5";
            case NORMAL -> "门位照形状的布局";
            case DENSE -> "门与门的水平间距 × 0.6";
            case PACKED -> "不看形状，从中心往外一座挨一座";
        };
    }

    private static Item placementItem(StrikeSettings.Placement p) {
        return switch (p) {
            case SURFACE -> Items.GRASS_BLOCK;
            case MIXED -> Items.SCAFFOLDING;
            case AIR -> Items.FEATHER;
        };
    }

    private static Item shapeItem(int shape) {
        return switch (StrikeLayouts.SHAPES[shape]) {
            case "square" -> Items.STONE_BRICKS;
            case "circle" -> Items.SNOWBALL;
            case "square2" -> Items.CHISELED_STONE_BRICKS;
            case "circle2" -> Items.HEART_OF_THE_SEA;
            case "spiral" -> Items.NAUTILUS_SHELL;
            default -> Items.ENDER_EYE;
        };
    }

    private static String placementNote(StrikeSettings.Placement p) {
        return switch (p) {
            case SURFACE -> "1 层，门在地面上";
            case MIXED -> "底层贴地，上层每 6 格悬空";
            case AIR -> "从目标高度往上，门下铺平台";
        };
    }
}
