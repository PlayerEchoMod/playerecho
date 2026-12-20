package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.deploy.DeploymentFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.ui.PanelClick;
import io.github.noncontextual.playerecho.ui.PanelFlow;
import io.github.noncontextual.playerecho.ui.SquadPanel;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.ui.StrikeDrafts;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.deploy.DeployPlan;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.platform.CommandResult;
import io.github.noncontextual.playerecho.brain.core.Rng;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 出兵方式（TODO 4z2j，NULL_STRIKE.md「出兵方式」）：AC-STRIKE-1 分批式默认参数回归、AC-STRIKE-2 单波挤压式、AC-STRIKE-3 暂停。
 * 普通出兵对象用带 ns.deploy 的盔甲架（落在门前、不动，出门 = 标签被摘）；指挥官排序要真 NULL 兵，只在 AC-STRIKE-2 用
 */
public class DeployModeGameTests {
    private static final int GATES = 2;

    private static List<ArmorStand> stands(GameTestHelper ctx, int n, int row) {
        ServerLevel w = ctx.getLevel();
        List<ArmorStand> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Vec3 at = ctx.absoluteVec(new Vec3(4.5 + i, 1, 4.5 + 2 * row));
            ArmorStand a = new ArmorStand(w, at.x, at.y, at.z);
            a.addTag(StrikeJob.DEPLOY_TAG);
            w.addFreshEntity(a);
            out.add(a);
        }
        return out;
    }

    /** 这一 tick 新出门（标签被摘）的个数，记进 exits[battle] */
    private static void record(List<? extends Entity> es, java.util.Set<Entity> out, Map<Integer, Integer> exits, int battle) {
        for (Entity e : es) {
            if (out.contains(e) || e.getTags().contains(StrikeJob.DEPLOY_TAG)) continue;
            out.add(e);
            exits.merge(battle, 1, Integer::sum);
        }
    }

    /** 改动前的固定波次（1724652 的 WAVES / COMMAND_WAVE）算出的每个 battle 出门数：每座安全门每波 1 个，160 把剩下的送完 */
    private static Map<Integer, Integer> oldSchedule(int n, int gates) {
        Map<Integer, Integer> m = new TreeMap<>();
        int left = n;
        for (int b : new int[]{40, 60, 80, 100, 120, 140}) {
            int k = Math.min(gates, left);
            if (k > 0) m.put(b, k);
            left -= k;
        }
        if (left > 0) m.put(160, left);
        return m;
    }

    private static StrikeSettings gateSettings() {
        StrikeSettings s = new StrikeSettings();
        s.gates = GATES;
        s.layers = 1;
        s.interval = 1;
        s.placement = StrikeSettings.Placement.SURFACE;
        return s;
    }

    private static void discard(List<? extends Entity> es) {
        for (Entity e : es) if (!e.isRemoved()) e.discard();
    }

    /**
     * AC-STRIKE-1：①默认参数（分批式 1 名 / 20 tick），12 个盔甲架、2 座门：每个 battle 的出门数 = 改动前的固定波次，161 结束
     * （11-07 由 16 改 12：波数随人数后，≤ 6 × 每波每门 × 门数 才与改前逐 tick 相同）；
     * ②同一圈门再一轮、每波每门 3、波间隔 10：40 / 50 各 6、60 剩 4，101 结束；
     * ③AC-SCALE-WAVES-1：再一轮 30 个、每波每门 1、波间隔 5 → 15 波：40…110 每 5 tick 各 2 个，任何 battle ≤ 2，116 结束
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_strike_1", structure = "fakesoldiers-gametest:arena_open", maxTicks = 800)
    public void ac_strike_1_batch_default(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 4301);
        SoldierGameTests.arena(ctx, 12);
        ServerLevel w = ctx.getLevel();
        MinecraftServer server = w.getServer();
        StrikeSettings s = gateSettings();
        StrikeJob job = StrikeJob.create(w, ctx.absolutePos(new BlockPos(40, 1, 44)), s, null, null, "gametest", Rng.seeded(4301));
        List<ArmorStand> all = new ArrayList<>();
        java.util.Set<Entity> out = new java.util.HashSet<>();
        Map<Integer, Integer> exits = new TreeMap<>();
        int[] round = {0}, endBattle = {-1};
        List<ArmorStand>[] cur = new List[]{null};
        ctx.failIfEver(() -> {
            if (round[0] == 9) return;
            try {
                job.tick(server);
                if (!job.all) return;
                if (round[0] == 0) {
                    ctx.assertTrue(job.opened == GATES, "AC-STRIKE-1: expected " + GATES + " gates, opened " + job.opened);
                    cur[0] = stands(ctx, 12, 0);
                    all.addAll(cur[0]);
                    ctx.assertTrue(job.deploying.deploy(server, null) == null, "AC-STRIKE-1: deploy refused");
                    ctx.assertTrue(job.plan.equals(new DeployPlan(StrikeSettings.Deploy.BATCH, 1, 20)), "AC-STRIKE-1: plan " + job.plan);
                    round[0] = 1;
                    return;
                }
                record(cur[0], out, exits, job.battle);
                if (!job.roundDone) return;
                endBattle[0] = job.battle;
                if (round[0] == 1) {
                    Map<Integer, Integer> want = oldSchedule(12, GATES);
                    SoldierGameTests.log("AC-STRIKE-1 ① exits %s (old schedule %s), round done at %d", exits, want, endBattle[0]);
                    ctx.assertTrue(exits.equals(want), "AC-STRIKE-1 ①: exits " + exits + " vs old schedule " + want);
                    ctx.assertTrue(endBattle[0] == 161, "AC-STRIKE-1 ①: round done at battle " + endBattle[0] + " (old: 161)");
                    // ② 同一圈门再一轮，换参数
                    s.deployWave = 3;
                    s.deployGap = 10;
                    exits.clear();
                    cur[0] = stands(ctx, 16, 1);
                    all.addAll(cur[0]);
                    ctx.assertTrue(job.deploying.deploy(server, null) == null, "AC-STRIKE-1 ②: deploy refused");
                    ctx.assertTrue(job.plan.equals(new DeployPlan(StrikeSettings.Deploy.BATCH, 3, 10)), "AC-STRIKE-1 ②: plan " + job.plan);
                    round[0] = 2;
                    return;
                }
                if (round[0] == 2) {
                    Map<Integer, Integer> want = new TreeMap<>(Map.of(40, 6, 50, 6, 60, 4));
                    SoldierGameTests.log("AC-STRIKE-1 ② exits %s (want %s), round done at %d", exits, want, endBattle[0]);
                    ctx.assertTrue(exits.equals(want), "AC-STRIKE-1 ②: exits " + exits + " vs " + want);
                    ctx.assertTrue(endBattle[0] == 101, "AC-STRIKE-1 ②: round done at battle " + endBattle[0] + " (want 101)");
                    // ③ AC-SCALE-WAVES-1：人多时波数变多，不在指挥官波倒出剩余
                    s.deployWave = 1;
                    s.deployGap = 5;
                    exits.clear();
                    cur[0] = stands(ctx, 30, 2);
                    all.addAll(cur[0]);
                    ctx.assertTrue(job.deploying.deploy(server, null) == null, "AC-SCALE-WAVES-1: deploy refused");
                    ctx.assertTrue(job.plan.equals(new DeployPlan(StrikeSettings.Deploy.BATCH, 1, 5, 15)), "AC-SCALE-WAVES-1: plan " + job.plan);
                    round[0] = 3;
                    return;
                }
                Map<Integer, Integer> want = new TreeMap<>();
                for (int b = 40; b <= 110; b += 5) want.put(b, 2);
                SoldierGameTests.log("AC-SCALE-WAVES-1 ③ exits %s (want %s), round done at %d", exits, want, endBattle[0]);
                ctx.assertTrue(exits.values().stream().allMatch(k -> k <= GATES), "AC-SCALE-WAVES-1: a battle sent more than one per gate: " + exits);
                ctx.assertTrue(exits.equals(want), "AC-SCALE-WAVES-1: exits " + exits + " vs " + want);
                ctx.assertTrue(endBattle[0] == 116, "AC-SCALE-WAVES-1: round done at battle " + endBattle[0] + " (want 116)");
                round[0] = 9;
                job.abort();
                discard(all);
                SoldierGameTests.finish(ctx);
            } catch (RuntimeException | AssertionError e) {
                round[0] = 9;
                if (!job.finished) job.abort();
                discard(all);
                throw e;
            }
        });
    }

    /**
     * AC-STRIKE-2：兵设置格 4 左键 → 单波挤压式（名字、说明、回执进动作栏）；同一首领开 2 座门，1 指挥官 + 5 士兵挂 ns.deploy 出兵：
     * 最后出门的 battle ≤ ceil(6/2)，指挥官在 battle 0 出门，送完即结束
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_strike_2", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_strike_2_surge(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        TroopFixture[] ranks = {TroopFixture.COMMANDER, TroopFixture.SOLDIER, TroopFixture.SOLDIER, TroopFixture.SOLDIER, TroopFixture.SOLDIER, TroopFixture.SOLDIER};
        int[] stage = {0};
        StrikeJob[] job = {null};
        Map<String, Integer> exitAt = new HashMap<>();
        List<ServerPlayer> units = new ArrayList<>();
        LeaderOrderGameTests.army(ctx, 4302, "gt_strike2_lead", ranks, (p, t) -> {
            try {
                switch (stage[0]) {
                    case 0 -> {
                        GtEvents.notifications.clear();
                        StrikePanel.openFeature(p, StrikePanel.View.DEPLOYMENT);
                        int cell = PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.DEPLOY_MODE);
                        ctx.assertTrue(cell == 1, "AC-STRIKE-2: deploy-mode cell " + cell + " (03 出兵：row 1 col 2; 11-08 晚 rule C moved page content up a row)");
                        StrikePanel h = (StrikePanel) p.containerMenu;
                        String before = h.getSlot(cell).getItem().getHoverName().getString();
                        h.clicked(cell, 0, ClickType.PICKUP, p);
                        ItemStack st = h.getSlot(cell).getItem();
                        String name = st.getHoverName().getString(), lo = LoreAsserts.text(st);
                        SoldierGameTests.log("AC-STRIKE-2 panel: '%s' -> '%s' lore %s actionbar %s", before, name, lo.replace('\n', '|'), GtEvents.notifications);
                        // 守则 16 的 2B
                        ctx.assertTrue(before.equals("出兵节奏") && name.equals("出兵节奏"), "AC-STRIKE-2: names " + before + " / " + name);
                        // 出兵页是设置 + 确认页（panel_rules 守则 3）：点击只改草稿，确认才写进设置
                        ctx.assertTrue(StrikeDrafts.draftSettings(p).deploy == StrikeSettings.Deploy.SURGE, "AC-STRIKE-2: click did not switch the draft to surge");
                        ctx.assertTrue(NullStrike.settings(p).deploy == StrikeSettings.Deploy.BATCH, "AC-STRIKE-2: the real setting changes only on 下一步");
                        // 节奏有三个值之后这一格是「下一个 / 上一个」，不是两值的「切换」（design/army_model.md S6.2）
                        ctx.assertTrue("单波".equals(LoreAsserts.current(st)) && LoreAsserts.left(st) != null && LoreAsserts.left(st).contains("下一个"), "AC-STRIKE-2: button " + LoreAsserts.dump(st));
                        // 门没开，确认格灰掉；按这一格登记的命令写进设置（同确认时的写法）
                        ctx.assertTrue(LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(p), LeaderDispatcher.Action.of("null", "faction", "army", "set", "deploy", "surge")).ok()
                                && NullStrike.settings(p).deploy == StrikeSettings.Deploy.SURGE, "AC-STRIKE-2: the deploy command writes surge");
                        // UI 文字统一（4z9q）后面板回执是按钮的中文名，不再是指令回显 "deploy = surge"
                        ctx.assertTrue(GtEvents.notifications.stream().anyMatch(m -> m.contains("出兵节奏：单波") || m.contains("deploy = surge")), "AC-STRIKE-2: no action-bar receipt " + GtEvents.notifications);
                        p.closeContainer();
                        job[0] = StrikeJob.create(ctx.getLevel(), ctx.absolutePos(new BlockPos(40, 1, 58)), gateSettings(), p.getUUID(), null, "gametest", Rng.seeded(4302));
                        stage[0] = 1;
                    }
                    case 1 -> {
                        job[0].tick(server);
                        if (!job[0].all) return false;
                        ctx.assertTrue(job[0].opened == GATES, "AC-STRIKE-2: expected " + GATES + " gates, opened " + job[0].opened);
                        units.addAll(LeaderOrderGameTests.units(server));
                        ctx.assertTrue(units.size() == ranks.length, "AC-STRIKE-2: units " + units.size());
                        for (ServerPlayer u : units) u.addTag(StrikeJob.DEPLOY_TAG);
                        ctx.assertTrue(job[0].deploying.deploy(server, null) == null, "AC-STRIKE-2: deploy refused");
                        ctx.assertTrue(job[0].plan.surge(), "AC-STRIKE-2: plan " + job[0].plan + " (owner's setting not used)");
                        stage[0] = 2;
                    }
                    case 2 -> {
                        job[0].tick(server);
                        for (ServerPlayer u : units)
                            if (!exitAt.containsKey(u.getName().getString()) && !u.getTags().contains(StrikeJob.DEPLOY_TAG)) exitAt.put(u.getName().getString(), job[0].battle);
                        if (!job[0].roundDone) {
                            ctx.assertTrue(job[0].battle < 40, "AC-STRIKE-2: surge still running at battle " + job[0].battle + ", exits " + exitAt);
                            return false;
                        }
                        String cmdr = null;
                        for (ServerPlayer u : units) if (ArmyFixtures.isCommander(u.getName().getString())) cmdr = u.getName().getString();
                        int last = exitAt.values().stream().mapToInt(Integer::intValue).max().orElse(-1);
                        int bound = (ranks.length + GATES - 1) / GATES;
                        SoldierGameTests.log("AC-STRIKE-2 surge: exits %s commander %s, last battle %d (bound %d), round done at %d", exitAt, cmdr, last, bound, job[0].battle);
                        ctx.assertTrue(exitAt.size() == ranks.length, "AC-STRIKE-2: only " + exitAt.size() + " of " + ranks.length + " left the gates");
                        ctx.assertTrue(last <= bound, "AC-STRIKE-2 ①: last exit at battle " + last + " > ceil(N/2) = " + bound);
                        ctx.assertTrue(cmdr != null && exitAt.get(cmdr) == 0, "AC-STRIKE-2 ②: commander " + cmdr + " left at battle " + exitAt.get(cmdr));
                        ctx.assertTrue(job[0].battle < 40, "AC-STRIKE-2 ③: round ended at battle " + job[0].battle);
                        job[0].abort();
                        return true;
                    }
                    default -> {
                    }
                }
                return false;
            } catch (RuntimeException | AssertionError e) {
                if (job[0] != null && !job[0].finished) job[0].abort();
                throw e;
            }
        });
    }

    /** 以管理员代理发阵营行动（同 /pecho dev as null … 那条路） */
    private static CommandResult faction(MinecraftServer server, String... args) {
        return LeaderDispatcher.dispatch(new LeaderDispatcher.Issuer(server.createCommandSourceStack(), null, true),
                new LeaderDispatcher.Action("null", "faction", List.of(args), null));
    }

    /**
     * AC-STRIKE-3：任务挂在 NullStrike.job（由 NullStrike.tick 推进，与 MSPT 保护同一入口）。①单波 10 个：battle 0 后暂停 40 tick 不动，继续后 1–4 各 2、5 结束；
     * ②分批式默认 6 个：battle 50 暂停 60 tick 不动，继续后 60、80 各 2
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_strike_3", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void ac_strike_3_pause(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 4303);
        SoldierGameTests.arena(ctx, 12);
        ServerLevel w = ctx.getLevel();
        MinecraftServer server = w.getServer();
        if (NullStrike.job != null) DeploymentFixtures.abort();
        StrikeSettings s = gateSettings();
        s.deploy = StrikeSettings.Deploy.SURGE;
        StrikeJob job = StrikeJob.create(w, ctx.absolutePos(new BlockPos(40, 1, 44)), s, null, null, "gametest", Rng.seeded(4303));
        io.github.noncontextual.playerecho.deploy.GtGates.current(job);
        List<ArmorStand> all = new ArrayList<>();
        java.util.Set<Entity> out = new java.util.HashSet<>();
        Map<Integer, Integer> exits = new TreeMap<>();
        int[] stage = {0}, mark = {0}, pausedAt = {0}, outAtPause = {0};
        List<ArmorStand>[] cur = new List[]{null};
        ctx.failIfEver(() -> {
            if (stage[0] == 9) return;
            try {
                int now = server.getTickCount();
                if (cur[0] != null) record(cur[0], out, exits, job.battle);
                switch (stage[0]) {
                    case 0 -> {
                        if (!job.all) return;
                        ctx.assertTrue(job.opened == GATES, "AC-STRIKE-3: expected " + GATES + " gates, opened " + job.opened);
                        cur[0] = stands(ctx, 10, 0);
                        all.addAll(cur[0]);
                        ctx.assertTrue(NullStrike.deploy(server) == null, "AC-STRIKE-3: deploy refused");
                        stage[0] = 1;
                    }
                    // ① 单波
                    case 1, 4 -> {
                        boolean surge = stage[0] == 1;
                        if (surge ? job.battle < 0 : job.battle < 50) return;
                        ctx.assertTrue(faction(server, "pause", "on").ok(), "AC-STRIKE-3: pause on refused");
                        ctx.assertTrue(DeploymentFixtures.paused(), "AC-STRIKE-3: not paused");
                        pausedAt[0] = job.battle;
                        outAtPause[0] = out.size();
                        mark[0] = now;
                        stage[0]++;
                    }
                    case 2, 5 -> {
                        boolean surge = stage[0] == 2;
                        ctx.assertTrue(job.battle == pausedAt[0] && out.size() == outAtPause[0],
                                "AC-STRIKE-3: moved while paused: battle " + pausedAt[0] + " -> " + job.battle + ", out " + outAtPause[0] + " -> " + out.size());
                        if (now - mark[0] < (surge ? 40 : 60)) return;
                        SoldierGameTests.log("AC-STRIKE-3 %s: paused at battle %d with %d out for %d ticks", surge ? "surge" : "batch", pausedAt[0], outAtPause[0], now - mark[0]);
                        ctx.assertTrue(faction(server, "pause", "off").ok(), "AC-STRIKE-3: pause off refused");
                        ctx.assertTrue(job.send && !DeploymentFixtures.paused(), "AC-STRIKE-3: did not resume");
                        mark[0] = now;
                        stage[0]++;
                    }
                    case 3 -> {
                        if (!job.roundDone) {
                            ctx.assertTrue(now - mark[0] < 40, "AC-STRIKE-3 ①: surge did not finish after resume, exits " + exits);
                            return;
                        }
                        Map<Integer, Integer> want = new TreeMap<>(Map.of(0, 2, 1, 2, 2, 2, 3, 2, 4, 2));
                        SoldierGameTests.log("AC-STRIKE-3 ① surge exits %s, round done at %d", exits, job.battle);
                        ctx.assertTrue(pausedAt[0] == 0 && exits.equals(want) && job.battle == 5, "AC-STRIKE-3 ①: paused at " + pausedAt[0] + ", exits " + exits + ", done at " + job.battle);
                        // ② 分批式默认参数（开门人为空 → 用开门时那份设置）
                        s.deploy = StrikeSettings.Deploy.BATCH;
                        exits.clear();
                        cur[0] = stands(ctx, 6, 1);
                        all.addAll(cur[0]);
                        ctx.assertTrue(NullStrike.deploy(server) == null, "AC-STRIKE-3 ②: deploy refused");
                        ctx.assertTrue(!job.plan.surge(), "AC-STRIKE-3 ②: plan " + job.plan);
                        stage[0] = 4;
                    }
                    case 6 -> {
                        if (!job.roundDone) {
                            ctx.assertTrue(now - mark[0] < 200, "AC-STRIKE-3 ②: batch did not finish after resume, exits " + exits);
                            return;
                        }
                        Map<Integer, Integer> want = new TreeMap<>(Map.of(40, 2, 60, 2, 80, 2));
                        SoldierGameTests.log("AC-STRIKE-3 ② batch exits %s, paused at %d, round done at %d", exits, pausedAt[0], job.battle);
                        ctx.assertTrue(pausedAt[0] == 50 && exits.equals(want) && job.battle == 161, "AC-STRIKE-3 ②: paused at " + pausedAt[0] + ", exits " + exits + ", done at " + job.battle);
                        stage[0] = 9;
                        DeploymentFixtures.abort();
                        discard(all);
                        SoldierGameTests.finish(ctx);
                    }
                    default -> {
                    }
                }
            } catch (RuntimeException | AssertionError e) {
                stage[0] = 9;
                if (NullStrike.job != null) DeploymentFixtures.abort();
                discard(all);
                throw e;
            }
        });
    }

    /**
     * AC-STRIKE-SQUADS-1（作者 11-07「这有什么难的，做」，design/panel_rules.md 守则 5）：地狱门出兵只送所选编队。第 1–4 队各 2 名待命兵，
     * 出兵页「出兵范围」→ 选编队页选第 1、3 队 →「保存出兵范围」（不出兵，回出兵页）→ 主面板左键出兵：本轮只送这 4 名（job.requested = 4）；第 2、4 队继续待命
     * （AC-DEPLOY-SAVED-1 起出兵页确认格只「保存」，选队移到出兵范围）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_strike_squads_1", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_strike_squads_gate(GameTestHelper ctx) {
        int[] phase = {0};
        // 门址 (40, 1, 44) 在 run 只铺的 20 × 24 地板外：同其余开门测试先清场铺地，不然两座门都放不下、开门首轮就关（StrikeJob「没有可开门的位置」）
        SoldierGameTests.arena(ctx, 12);
        LeaderPanelGameTests.run(ctx, "gt_gate_squads", (leader, tick) -> {
            ServerLevel w = ctx.getLevel();
            MinecraftServer server = w.getServer();
            LeaderArmy army = LeaderArmy.nul();
            switch (phase[0]) {
                case 0 -> {
                    if (tick < 3) return false;
                    if (NullStrike.job != null) DeploymentFixtures.abort();
                    String no = Staging.platform(leader);
                    ctx.assertTrue(no == null, "prepare standby: " + no);
                    for (int squad = 1; squad <= 4; squad++)
                        for (int k = 0; k < 2; k++)
                            ctx.assertTrue(GtFixtures.troop(Staging.world(leader.level()), Staging.nextCell(leader), 0,
                                    TroopFixture.SOLDIER, leader.getUUID(), true, squad), "spawn a staged soldier in squad " + squad);
                    phase[0] = 1;
                }
                case 1 -> {
                    if (StagedBots.stagedIn(LeaderArmy.nul(), java.util.Set.of(1, 2, 3, 4)).size() != 8 || NullArmy.units().values().stream().filter(u -> leader.getUUID().equals(u.owner)).count() != 8) return false;
                    io.github.noncontextual.playerecho.deploy.GtGates.current(StrikeJob.create(w, ctx.absolutePos(new BlockPos(40, 1, 44)), gateSettings(), null, null, "gametest", Rng.seeded(4311)));
                    phase[0] = 2;
                }
                case 2 -> {
                    ctx.assertTrue(NullStrike.job != null, "fixture: the gate job closed before all gates opened (no valid gate site)");
                    if (!NullStrike.job.all) return false;
                    StrikePanel.openFeature(leader, StrikePanel.View.DEPLOYMENT);
                    var panel = (StrikePanel) leader.containerMenu;
                    ctx.assertTrue(panel.getSlot(PanelClick.CONFIRM).getItem().getHoverName().getString().equals(PanelFlow.SAVE), "gate deploy: the page confirm only saves (保存)");
                    panel.clicked(PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.DEPLOY_SCOPE), 0, ClickType.PICKUP, leader);
                    ctx.assertTrue(leader.containerMenu instanceof SquadPanel, "gate deploy: 出兵范围 opens the squad picker, nothing leaves yet");
                    ctx.assertTrue(NullStrike.job.battle < 0 && !NullStrike.job.send, "gate deploy must not start before the squads are confirmed");
                    var picker = (SquadPanel) leader.containerMenu;
                    picker.clicked(SquadPanel.CLEAR, 0, ClickType.PICKUP, leader);
                    picker.clicked(PanelFixtures.squadCellIndex(picker, 1), 0, ClickType.PICKUP, leader);
                    picker.clicked(PanelFixtures.squadCellIndex(picker, 3), 0, ClickType.PICKUP, leader);
                    ctx.assertTrue(picker.getSlot(SquadPanel.CONFIRM).getItem().getHoverName().getString().equals("保存出兵范围"), "gate deploy: the picker step only saves the scope: "
                            + picker.getSlot(SquadPanel.CONFIRM).getItem().getHoverName().getString());
                    picker.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, leader);
                    ctx.assertTrue(leader.containerMenu instanceof StrikePanel sp && sp.view() == StrikePanel.View.DEPLOYMENT
                            && NullStrike.job.battle < 0 && !NullStrike.job.send, "saving the scope returns to the deployment page and sends nobody");
                    StrikePanel.open(leader);
                    var main = (StrikePanel) leader.containerMenu;
                    main.clicked(PanelFixtures.slot(StrikePanel.View.MAIN, StrikePanel.Control.DEPLOY), 0, ClickType.PICKUP, leader);
                    ctx.assertTrue(leader.containerMenu instanceof StrikePanel sp && sp.view() == StrikePanel.View.MAIN, "gate deploy stays on the main panel (rule 7)");
                    ctx.assertTrue(NullStrike.job.requested == 4 && java.util.Set.of(1, 3).equals(NullStrike.job.squads),
                            "only squads 1 + 3 are deployed: requested " + NullStrike.job.requested + " squads " + NullStrike.job.squads);
                    phase[0] = 3;
                }
                case 3 -> {
                    if (!NullStrike.job.roundDone) return false;
                    int left = 0, stayed = 0;
                    for (var e : NullArmy.units().entrySet()) {
                        if (!leader.getUUID().equals(e.getValue().owner)) continue;
                        int squad = army.squadOf(e.getKey());
                        boolean held = e.getValue().command.held();
                        if (squad == 1 || squad == 3) { ctx.assertTrue(!held, e.getKey() + " (squad " + squad + ") should have left through the gate"); left++; }
                        else { ctx.assertTrue(held, e.getKey() + " (squad " + squad + ") must stay staged"); stayed++; }
                    }
                    ctx.assertTrue(left == 4 && stayed == 4 && StagedBots.stagedIn(LeaderArmy.nul(), java.util.Set.of(2, 4)).size() == 4, "left " + left + ", stayed " + stayed);
                    ctx.assertTrue(DeploymentFixtures.deployableCount(server, java.util.Set.of(2, 4)) == 4, "the unpicked squads still count as deployable");
                    DeploymentFixtures.abort();
                    Dismissal.dismissAll(server);
                    return true;
                }
                default -> { }
            }
            return false;
        });
    }
}
