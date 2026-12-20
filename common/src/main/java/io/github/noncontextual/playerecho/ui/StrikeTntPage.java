package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.deploy.GateBatches;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.TntDeployment;
import io.github.noncontextual.playerecho.weapons.TntBombard;
import io.github.noncontextual.playerecho.weapons.TntPlan;

import io.github.noncontextual.playerecho.world.SettingKey;
import io.github.noncontextual.playerecho.ui.PanelCell.Tone;
import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Items;
import java.util.ArrayList;
import java.util.List;

public final class StrikeTntPage extends StrikeOrdnancePage {
    StrikeTntPage(int id, Inventory inv, ServerPlayer viewer, int page) {
        super(id, inv, viewer, View.TNT, page);
    }

    public static final String TNT_FRIENDLY_FIRE = "爆炸不分敌我，我方 Bot 在落点附近也会被炸";

    /** 页上推荐的开门方式（design §2.0 第 9 条） */
    static final String TNT_HEIGHT_HINT = "门在目标上方越高，炸得越重", TNT_LAYOUT_HINT = "推荐：放置悬空、层数 ≥ 2、密度密集 / 贴紧，开在目标上方";

    @Override
    boolean clickPage(int slot, Control c, PanelClick.Click click) {
        switch (c) {
            case ORDNANCE_PRESET -> { clickOrdnancePreset(groupIndex(c,slot)+1,click.right()); return false; }
            case TNT_STOP -> { return mainAction("tnt","stop"); }
            case TNT_BATCH -> { openTntBatches(); return true; }
            case TNT_FIRE -> { return fireDraft(); }
            default -> { return false; }
        }
    }

    @Override
    boolean editDraft(Control c, PanelClick.Click click, int slot) {
        StrikeSettings d = StrikeDrafts.draftSettings(viewer);
        int step = click.step(), dir = click.dir();
        switch (c) {
            case TNT_WAVES -> d.tnt.waves += step;
            case TNT_GAP -> d.tnt.gap += step;
            case TNT_GATES -> d.tnt.gates = Math.clamp(d.tnt.gates + step, TntPlan.GATES_HALF, TntPlan.GATES_MAX);
            case TNT_CARTS -> d.tnt.carts += step;
            // 状态格：自动 → 0.00 → 0.05 → … → 0.40 → 自动（右键反向）
            case TNT_SPEED -> d.tnt.speed = TntPlan.cycleSpeed(d.tnt.speed, dir);
            case TNT_SPREAD -> d.tnt.spread += step;
            default -> {
                return false;
            }
        }
        d.clamp();
        return true;
    }

    /** TNT 矿车轰炸页草稿写进设置：只发改了的项，每项一条 tnt set（同命令） */
    @Override
    boolean applyOrdnance(StrikeSettings d) {
        TntPlan.Settings s = NullStrike.settings(viewer, army).tnt, t = d.tnt;
        List<LeaderDispatcher.Action> acts = new ArrayList<>();
        if (t.waves != s.waves) acts.add(LeaderDispatcher.Action.set(army.faction, SettingKey.TNT_WAVES, String.valueOf(t.waves)));
        if (t.gap != s.gap) acts.add(LeaderDispatcher.Action.set(army.faction, SettingKey.TNT_GAP, String.valueOf(t.gap)));
        if (t.gates != s.gates) acts.add(LeaderDispatcher.Action.set(army.faction, SettingKey.TNT_GATES, t.gates == TntPlan.GATES_HALF ? "half" : String.valueOf(t.gates)));
        if (t.carts != s.carts) acts.add(LeaderDispatcher.Action.set(army.faction, SettingKey.TNT_CARTS, String.valueOf(t.carts)));
        if (t.speed != s.speed) acts.add(LeaderDispatcher.Action.set(army.faction, SettingKey.TNT_SPEED, TntPlan.speedArg(t.speed)));
        if (t.spread != s.spread) acts.add(LeaderDispatcher.Action.set(army.faction, SettingKey.TNT_SPREAD, String.valueOf(t.spread)));
        if (t.batch != s.batch) acts.add(LeaderDispatcher.Action.set(army.faction, SettingKey.TNT_BATCH, TntPlan.batchArg(t.batch)));
        return dispatchAll(acts);
    }

    @Override
    void renderPage() {
        renderOrdnancePresets();
        if (TntBombard.running(viewer)) {
            var run = TntBombard.last(viewer.getUUID());
            var job = (StrikeJob) run.job;
            var batch = GateBatches.of(job);
            String used = batch == null || batch.slot == 0 ? "自动门" : "第 "+batch.slot+" 批";
            int waves = run.schedule.remainingWaves();
            put(36,cell(Items.BARRIER,"停止轰炸",ChatFormatting.GOLD)
                    .kv("使用门批次",job.army.label()+"："+used,Tone.VALUE).kv("剩余",waves+" 波",Tone.count(waves)));
        } else {
            block(36,"当前没有轰炸","没有进行中的任务");
        }
        TntPlan.Settings t = StrikeDrafts.draftSettings(viewer).tnt;
        StrikeJob job = TntDeployment.selectedJob(viewer, army, t);
        int open = job == null ? 0 : job.gateCount();
        var survey = job == null ? null : TntBombard.survey(job, t, viewer.level().getServer());
        int high = survey == null ? 0 : survey.capable().size();
        put(slot(TNT_L, Control.TNT_WAVES), cell(Items.TNT, "波数", ChatFormatting.AQUA).count(t.waves).intro("1–16 波"));
        put(slot(TNT_L, Control.TNT_GAP), cell(Items.CLOCK, "波间隔", ChatFormatting.AQUA).count(t.gap).intro("5–100 tick，20 tick = 1 秒"));
        put(slot(TNT_L, Control.TNT_GATES), cell(Items.OBSIDIAN, "每波门数", ChatFormatting.AQUA).count(Math.max(1, TntPlan.gatesPerWave(t.gates, high)))
                .intro("每波从够高的门里重新随机抽").intro("减到 0 = 一半（向上取整）").kv("够高的门", high + " / " + open + " 座", Tone.count(high)));
        put(slot(TNT_L, Control.TNT_CARTS), cell(Items.TNT_MINECART, "每门辆数", ChatFormatting.AQUA).count(t.carts).intro("每座被抽中的门每波 1–4 辆"));
        put(slot(TNT_L, Control.TNT_SPEED), cell(Items.FEATHER, "水平初速度", ChatFormatting.AQUA)
                .intro("0–0.4 格/tick；自动 = 朝目标、够得着就打中").intro("只靠摔落引爆（≥ 3 格）：" + TNT_HEIGHT_HINT).intro(TNT_LAYOUT_HINT));
        put(slot(TNT_L, Control.TNT_SPREAD), cell(Items.ARROW, "散布", ChatFormatting.AQUA).count(Math.max(1, t.spread)).intro("方向上的随机偏角 0–30°"));
        put(slot(TNT_L, Control.TNT_BATCH), cell(Items.OBSIDIAN, "使用门批次", ChatFormatting.AQUA)
                .intro("指定本军队、由我开启的手动批次").intro("指定批次不可用时不会改用其他批次"));
        PanelCell bombard = cell(Items.TNT_MINECART, PanelFlow.BOMBARD, ChatFormatting.GREEN)
                .intro("按当前草稿开始轰炸").intro(TntPlan.plan(t, high).summary()).kv("够高的门", high + " / " + open + " 座", Tone.count(high));
        String drop = survey == null ? null : survey.dropValue();
        if (drop != null) bombard.kv("落差", drop, Tone.VALUE);
        if (survey != null && survey.mostlyFluid()) bombard.intro(TntBombard.FLUID_HINT);
        String why = TntDeployment.blockedReason(viewer, job, t);
        if (why != null) bombard.intro("现在轰炸会被拒：" + why);
        put(PanelClick.CONFIRM, bombard.intro(TNT_FRIENDLY_FIRE).intro("地形破坏由开发者面板统一控制").kv("冷却", "轰炸时长 + 10 秒", Tone.VALUE).intro("不消耗物资"));
    }

    private void openTntBatches() {
        List<LeaderChoices.Choice> choices = new ArrayList<>();
        TntPlan.Settings draft = StrikeDrafts.draftSettings(viewer).tnt;
        for (int n = TntPlan.BATCH_AUTO; n <= TntPlan.BATCH_MAX; n++) {
            int batch = n;
            GateBatches.Batch open = batch == TntPlan.BATCH_AUTO ? null : GateBatches.manual(viewer.getUUID(), army, batch);
            boolean available = open != null && !open.job.finished && !open.job.closingDown.closing;
            choices.add(tick(batch == TntPlan.BATCH_AUTO ? Items.COMPASS : available ? Items.OBSIDIAN : Items.GRAY_STAINED_GLASS_PANE,
                    TntPlan.batchLabel(batch), () -> draft.batch == batch, () -> {
                        draft.batch = batch;
                        draftChosen("使用门批次：" + TntPlan.batchLabel(batch), View.TNT);
                    }, batch == TntPlan.BATCH_AUTO ? "沿用当前可用的手动门批次" : available ? "这一批已开" : "这一批未开或正在关闭；发射前须先开好",
                    "保存参数后保留选择，不开关地狱门"));
        }
        LeaderChoices.single(viewer, PanelTitle.TNT_GATE, choices, () -> openView(viewer, View.TNT), false);
    }
}
