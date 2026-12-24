package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.deploy.DeploymentFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.army.GtArmies;
import io.github.noncontextual.playerecho.deploy.GtGates;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.ui.StrikeTemplatePage;
import io.github.noncontextual.playerecho.ui.ActiveTargets;
import io.github.noncontextual.playerecho.ui.LeaderChoices;
import io.github.noncontextual.playerecho.ui.PanelClick;
import io.github.noncontextual.playerecho.ui.PanelFlow;
import io.github.noncontextual.playerecho.ui.PanelPresets;
import io.github.noncontextual.playerecho.ui.PearlRodPanel;
import io.github.noncontextual.playerecho.ui.SpecialItemText;
import io.github.noncontextual.playerecho.ui.SquadCards;
import io.github.noncontextual.playerecho.ui.SquadOrders;
import io.github.noncontextual.playerecho.ui.SquadPanel;
import io.github.noncontextual.playerecho.ui.SquadRenamePanel;
import io.github.noncontextual.playerecho.ui.StrikeInteractions;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.ui.StrikeDrafts;
import io.github.noncontextual.playerecho.army.ArmyGates;
import io.github.noncontextual.playerecho.army.GenerationDraft;
import io.github.noncontextual.playerecho.army.Hostility;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderClick;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.LeaderOrderSpec;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadOps;
import io.github.noncontextual.playerecho.army.SquadTemplates;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.GateBatches;
import io.github.noncontextual.playerecho.deploy.GateFacing;
import io.github.noncontextual.playerecho.deploy.GateJournal;
import io.github.noncontextual.playerecho.deploy.GenerationCommit;
import io.github.noncontextual.playerecho.deploy.GlideCall;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.PearlDeployment;
import io.github.noncontextual.playerecho.deploy.PearlRecord;
import io.github.noncontextual.playerecho.deploy.PearlRodStorage;
import io.github.noncontextual.playerecho.deploy.PearlScatter;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import io.github.noncontextual.playerecho.unit.ElytraNet;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.PortalFollow;
import io.github.noncontextual.playerecho.unit.Stance;
import io.github.noncontextual.playerecho.unit.UnitCap;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.move.Survival;
import io.github.noncontextual.playerecho.kits.KitStore;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitIssue;
import io.github.noncontextual.playerecho.kits.SpokeSupplies;
import io.github.noncontextual.playerecho.world.DeploymentRod;
import io.github.noncontextual.playerecho.world.SupplyMarks;
import io.github.noncontextual.playerecho.world.SkyDrop;
import io.github.noncontextual.playerecho.world.WorldState;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.TextColor;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public class LeaderPanelGameTests {
    interface Scenario { boolean tick(ServerPlayer player, int tick); }

    /**
     * 只看一支阵营自己的格（阵营数据定格子）的测试：夹具的人还带着 NULL 信物，面板会把两支合在一起（panel_tidy_1115，作者 11-15）。
     * 这一 tick 里把开关关掉、结束时设回（测试都在服务端线程上一个接一个跑，别的测试看不到）
     */
    static Scenario singleArmy(Scenario s) {
        return withPanelSwitch("false", s);
    }

    /** 合在一起的那一版（-Dplayerecho.multiArmyPanel=true；作者 11-15 改定「分开，信息格切换」后默认关）的测试：这一 tick 里打开 */
    static Scenario mergedArmies(Scenario s) {
        return withPanelSwitch("true", s);
    }

    private static Scenario withPanelSwitch(String value, Scenario s) {
        return (player, tick) -> {
            System.setProperty("playerecho.multiArmyPanel", value);
            try {
                return s.tick(player, tick);
            } finally {
                System.clearProperty("playerecho.multiArmyPanel");
            }
        };
    }

    /** R3-1：本夹具开过的场次（首领名、场地、最后一次每 tick 回调时的服务器 tick、是否已收尾），供后来的场次认出遗留 */
    private static final class Lease {
        final String name; final GameTestHelper ctx; final net.minecraft.server.level.ServerLevel world; final net.minecraft.world.phys.AABB box;
        int beat; boolean done;
        Lease(String name, GameTestHelper ctx, int beat) {
            this.name = name; this.ctx = ctx; this.world = ctx.getLevel(); this.box = ctx.getBounds(); this.beat = beat;
        }
        /** 同一 environment 的场次并发跑、每 tick 都回调；超时的场次不再回调（也不走收尾），tick 到了上限 */
        boolean live(int now) { return !done && now - beat <= 1; }
    }
    private static final List<Lease> LEASES = new ArrayList<>();

    /**
     * R3-1：收尾只在完成 / 抛异常时做，超时的测试（续飞 2400 tick 超时）首领 gt_* 一直在线、靶子留在场地上，后面的测试的兵跟着它走、打它。
     * 开场先清：不在活场次里的 gt_* 假人（连同它带的兵）；本场地与已结束场次的场地里的非玩家活物（同 SoldierGameTests.clearTargetsHere）。
     * 只清 age &gt; 0 的：同一批并发开场的测试这一 tick 才放出来的人和靶子 age 为 0，不误清；keep = 本测试自己的首领名
     */
    static void sweepLeftovers(GameTestHelper ctx, String keep) {
        var server = ctx.getLevel().getServer();
        int now = server.getTickCount();
        Set<String> liveNames = new java.util.HashSet<>();
        List<Lease> areas = new ArrayList<>();
        for (var it = LEASES.iterator(); it.hasNext(); ) {
            Lease lease = it.next();
            if (lease.live(now)) { liveNames.add(lease.name); continue; }
            areas.add(lease);
            it.remove();
        }
        for (ServerPlayer p : new ArrayList<>(server.getPlayerList().getPlayers())) {
            String n = p.getName().getString();
            if (!n.startsWith("gt_") || n.equals(keep) || liveNames.contains(n) || p.tickCount == 0 || NullArmy.unitOf(p) != null) continue;
            java.util.UUID leader = p.getUUID();
            // 从属军（模板首领带的兵）的 owner 是那名 Bot 首领，按根军队的持有人一起清
            int dismissed = Dismissal.dismissWhere(server, q -> {
                var u = NullArmy.unitOf(q);
                if (u == null) return false;
                var army = LeaderArmy.ofUnit(u);
                return leader.equals(u.owner) || army != null && leader.equals(army.root().leader);
            });
            SoldierGameTests.log("R3-1 sweep leftover leader %s (age %d) and %d of its units", n, p.tickCount, dismissed);
            CritFixGameTests.kill(ctx, n);
        }
        // 失败的测试留下的从属军：根是某名已下线测试玩家的个人军队（模板首领带的兵占着固定名，后面的测试召不出同名人物）
        int orphans = Dismissal.dismissWhere(server, q -> {
            var u = NullArmy.unitOf(q);
            var army = u == null ? null : LeaderArmy.ofUnit(u);
            var root = army == null ? null : army.root();
            return root != null && root != army && root.leader != null && server.getPlayerList().getPlayer(root.leader) == null
                    && root.faction.equals(io.github.noncontextual.playerecho.kits.FactionDefs.personalArmy(root.leader));
        });
        if (orphans > 0) SoldierGameTests.log("R3-1 sweep %d units of subordinate armies whose holder left", orphans);
        int targets = discardLiving(ctx, ctx.getLevel(), ctx.getBounds().inflate(96));
        for (Lease lease : areas) targets += discardLiving(ctx, lease.world, lease.box.inflate(8));
        if (targets > 0) SoldierGameTests.log("R3-1 sweep %d leftover non-player entities", targets);
    }

    private static int discardLiving(GameTestHelper ctx, net.minecraft.server.level.ServerLevel world, net.minecraft.world.phys.AABB box) {
        int n = 0;
        for (var e : world.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, box,
                e -> !(e instanceof net.minecraft.world.entity.player.Player) && e.tickCount > 0 && !LiveTests.ownedByOther(ctx, e))) { e.discard(); n++; }
        return n;
    }

    static void run(GameTestHelper ctx, String scenarioName, Scenario scenario) {
        // P1 相位计数器：本夹具不走 SoldierGameTests.reset，同样清零，免得相位随此前跑过哪些测试而变
        io.github.noncontextual.playerecho.brain.core.Stagger.reset();
        if (LiveTests.others(ctx).isEmpty()) LeaderArmy.nul().resetOrders();
        // R7-3：兵的种子与全局随机源（兵名、UUID 从它抽）同样按本测试复位，原来沿用前一个测试留下的，单跑与整套同一测试抽到不同的兵名与习惯。
        // 本测试已经钉过的（先调了 SoldierGameTests.reset，或测试自己钉了再登记 seeded）不动
        if (SoldierGameTests.seeded != ctx) {
            long seed = SoldierGameTests.salted(scenarioName.hashCode());
            BotUnit.testSeed = seed;
            io.github.noncontextual.playerecho.brain.core.GlobalRng.set(io.github.noncontextual.playerecho.brain.core.Rng.of(new java.util.Random(seed)));
            SoldierGameTests.seeded = ctx;
        }
        var players=ctx.getLevel().getServer().getPlayerList();
        // TestServer starts at zero; explicit low-view scenarios keep their configured value.
        if(players.getViewDistance()<2)players.setViewDistance(10);
        String name = io.github.noncontextual.playerecho.kits.KitFamilies.playerName(scenarioName);
        sweepLeftovers(ctx, name);
        Lease lease = new Lease(name, ctx, ctx.getLevel().getServer().getTickCount());
        LEASES.add(lease);
        CritFixGameTests.floor(ctx);
        CritFixGameTests.spawn(ctx, name, new Vec3(10.5, 1, 10.5), 0);
        int[] tick = {0};
        boolean[] finished = {false};
        ctx.failIfEver(() -> {
            lease.beat = ctx.getLevel().getServer().getTickCount();
            if (finished[0]) return;
            ServerPlayer player = ctx.getLevel().getServer().getPlayerList().getPlayerByName(name);
            if (player == null || player.tickCount < 2) return;
            try {
                if (tick[0] == 0) {
                    player.getInventory().clearContent();
                    var claim = Tokens.claim(player, LeaderArmy.nul(), true, false);
                    ctx.assertTrue(claim.done(), "claim the test leader's NULL token: " + claim.line());
                    player.setItemInHand(InteractionHand.MAIN_HAND, claim.token());
                    NullStrike.settings(player).clearGeneration();
                    LeaderArmy.nul().idlefill = false;
                }
                if (scenario.tick(player, tick[0]++)) {
                    finished[0] = lease.done = true;
                    cleanup(ctx, player, name);
                    ctx.succeed();
                }
            } catch (RuntimeException ex) {
                finished[0] = lease.done = true;
                cleanup(ctx, player, name);
                throw ex;
            }
        });
    }

    private static void cleanup(GameTestHelper ctx, ServerPlayer player, String name) {
        SoldierGameTests.releaseSeed(ctx);
        player.closeContainer();
        if (NullStrike.job != null) DeploymentFixtures.abort();
        // 地狱门分批以后：这名测试首领开的、还开着的那几批也关掉（只关他的，别的环境同时在跑的测试的门不碰）
        for (GateBatches.Batch b : GateBatches.all()) if (player.getUUID().equals(b.owner)) b.job.abort();
        Dismissal.withdraw(ctx.getLevel().getServer(), LeaderArmy.nul(), java.util.stream.IntStream.range(0, Squad.COUNT).boxed().collect(java.util.stream.Collectors.toSet()));
        if (LiveTests.others(ctx).isEmpty()) LeaderArmy.nul().resetOrders();
        // 这名测试首领绑的模板也解掉：留着的话 NULL 军那一队有缺额，后面测试新生成的兵按 SquadOps.fill 补进去、不落未编队池（珍珠两条整套跑时的红灯）
        for (Squad sq : LeaderArmy.nul().squads) if (sq.template != null && player.getUUID().equals(sq.template.owner())) sq.template = null;
        player.getInventory().clearContent();
        player.getEnderChestInventory().clearContent();
        CritFixGameTests.kill(ctx, name);
        // 归属人落盘、不随首领下线清掉：同一批里排在后面的「直接生成、认召唤者」的测试不该等这名测试首领回来
        io.github.noncontextual.playerecho.army.GtArmies.releaseHolder(player.getUUID());
    }

    private static final class WriteBlock implements AutoCloseable {
        private final java.nio.file.Path file, parked;
        WriteBlock(GameTestHelper ctx) {
            this(ctx.getLevel().getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve(WorldState.FILE));
        }
        WriteBlock(java.nio.file.Path target) {
            file = target;
            parked = file.resolveSibling("write-failure-original-" + java.util.UUID.randomUUID() + ".json");
            try {
                java.nio.file.Files.move(file, parked);
                try {
                    java.nio.file.Files.createDirectory(file);
                    java.nio.file.Files.writeString(file.resolve("blocker"), "isolated GameTest write rejection");
                } catch (java.io.IOException failure) {
                    java.nio.file.Files.deleteIfExists(file.resolve("blocker"));
                    java.nio.file.Files.deleteIfExists(file);
                    java.nio.file.Files.move(parked, file);
                    throw failure;
                }
            } catch (java.io.IOException failure) { throw new java.io.UncheckedIOException(failure); }
        }
        @Override public void close() {
            try {
                java.nio.file.Files.delete(file.resolve("blocker"));
                java.nio.file.Files.delete(file);
                java.nio.file.Files.move(parked, file);
            } catch (java.io.IOException failure) { throw new java.io.UncheckedIOException(failure); }
        }
    }

    /** Keep the real write target blocked across native server ticks; caller must restore it in cleanup. */
    static Runnable blockWorldWrites(GameTestHelper ctx) {
        var blocked = new WriteBlock(ctx);
        return blocked::close;
    }

    static void rejectPlayerWrites(ServerPlayer player, Runnable action) {
        var file = io.github.noncontextual.playerecho.platform.Platform.I.configDir().resolve("playerecho/players")
                .resolve(player.getStringUUID()).resolve("presets.json");
        try (var blocked = new WriteBlock(file)) { action.run(); }
    }

    static void rejectWorldWrites(GameTestHelper ctx, Runnable action) {
        try (var blocked = new WriteBlock(ctx)) { action.run(); }
    }

    /** 各编队状态页：信息格 Shift + 左键（作者 11-15「分开，信息格切换」后左键换军队） */
    private static void statusPage(ServerPlayer player) {
        StrikePanel panel = (StrikePanel) player.containerMenu;
        panel.clicked(PanelFixtures.slot(panel.view(), StrikePanel.Control.STATUS), 0, ClickType.QUICK_MOVE, player);
    }

    private static void tap(ServerPlayer player, StrikePanel.Control control) {
        StrikePanel panel = (StrikePanel) player.containerMenu;
        panel.clicked(PanelFixtures.slot(panel.view(), control), 0, ClickType.PICKUP, player);
    }

    private static void edit(ServerPlayer player, StrikePanel.Control control) {
        StrikePanel panel = (StrikePanel) player.containerMenu;
        panel.clicked(PanelFixtures.slot(panel.view(), control), 1, ClickType.PICKUP, player);
    }

    private static SquadPanel ceasefirePicker(ServerPlayer player) {
        tap(player, StrikePanel.Control.STANCE);
        player.containerMenu.clicked(GtFixtures.choice(player, 2), 0, ClickType.PICKUP, player);
        return (SquadPanel) player.containerMenu;
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_squad_rename", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void acSquadRename(GameTestHelper ctx) {
        run(ctx, "gt_squad_rename", (player, tick) -> {
            if (tick < 3) return false;
            LeaderArmy army = LeaderArmy.nul();
            Squad squad = army.squads[1];
            var saved = squad.json();
            try {
                squad.name = null;
                squad.template = new Squad.Binding(player.getUUID(), new SquadTemplates.Template("模板不改", java.util.List.of(Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 1))));
                var template = squad.template;
                var state = squad.state;
                int level = player.experienceLevel;
                int names = player.getInventory().countItem(Items.NAME_TAG);
                SquadPanel.openMembers(player, 1);
                player.containerMenu.clicked(SquadPanel.RENAME_BTN, 0, ClickType.PICKUP, player);
                ctx.assertTrue(player.containerMenu instanceof SquadRenamePanel, "the member action must open an anvil");
                var anvil = (SquadRenamePanel) player.containerMenu;
                int result = AnvilMenu.RESULT_SLOT;
                ctx.assertTrue(anvil.getSlot(0).getItem().is(Items.NAME_TAG) && anvil.getSlot(result).getItem().isEmpty(),
                        "the anvil must open with a draft name tag and no result");
                anvil.setItemName("取消草稿");
                for (var click : List.of(ClickType.QUICK_MOVE, ClickType.SWAP, ClickType.QUICK_CRAFT, ClickType.THROW, ClickType.PICKUP_ALL)) {
                    anvil.clicked(0, 0, click, player);
                    anvil.clicked(result, 0, click, player);
                }
                anvil.clicked(0, 0, ClickType.PICKUP, player);
                ctx.assertTrue(squad.name == null && anvil.getCarried().isEmpty() && anvil.getSlot(0).getItem().is(Items.NAME_TAG),
                        "inventory actions must not take a tag or submit the draft");
                player.closeContainer();
                ctx.assertTrue(player.getInventory().countItem(Items.NAME_TAG) == names && squad.name == null, "closing must discard the draft without transferring a tag");

                SquadRenamePanel.open(player, 1);
                var retry = (SquadRenamePanel) player.containerMenu;
                retry.setItemName(" ");
                ctx.assertTrue(retry.getSlot(result).getItem().isEmpty(), "blank names cannot be submitted");
                retry.setItemName("北门巡防");
                rejectWorldWrites(ctx, () -> retry.clicked(result, 0, ClickType.PICKUP, player));
                ctx.assertTrue(squad.name == null && player.containerMenu == retry, "a failed save must keep the old name and the draft window");
                retry.clicked(result, 0, ClickType.PICKUP, player);
                ctx.assertTrue("北门巡防".equals(squad.name) && squad.state == state && squad.template == template,
                        "saving a name must not change orders, stance or the template");
                ctx.assertTrue(player.containerMenu instanceof SquadPanel panel && PanelFixtures.view(panel) == SquadPanel.View.MEMBERS
                        && player.experienceLevel == level && player.getInventory().countItem(Items.NAME_TAG) == names, "confirmation must return to the member list without transferring items or XP");
                var stored = WorldState.root().getAsJsonObject(LeaderArmy.KEY).getAsJsonObject(StrikePanel.FACTION).getAsJsonArray("squads").get(1).getAsJsonObject();
                Squad readBack = new Squad(1);
                readBack.read(stored);
                ctx.assertTrue(readBack.displayName().equals("第 1 队 · 北门巡防") && readBack.identity.equals(squad.identity), "the display name and fixed squad identity must survive reload");

                SquadRenamePanel.open(player, 1);
                var stale = (SquadRenamePanel) player.containerMenu;
                stale.setItemName("旧窗口");
                squad.reset();
                stale.clicked(result, 0, ClickType.PICKUP, player);
                ctx.assertTrue(!stale.stillValid(player) && squad.name == null, "a new squad in the same numbered slot cannot be renamed by an old anvil");
                return true;
            } finally {
                squad.read(saved);
                WorldState.save();
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_generation_commit_free", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void generationWriteFailure(GameTestHelper ctx) {
        run(ctx, "gt_gen_write", (player, tick) -> {
            if (tick < 3) return false;
            var settings = NullStrike.settings(player);
            settings.setCount(TroopFixture.SOLDIER.bot, 1);
            NullStrike.saveSettings(player);
            WorldState.root().getAsJsonObject(StrikeStore.KEY).getAsJsonObject(player.getStringUUID()).addProperty("futureInputFlag", true);
            WorldState.root().addProperty("futureGenerationFixture", "keep");
            ctx.assertTrue(WorldState.save(), "persist unknown-field fixture");
            int before = NullArmy.count();
            String[] result = {null};
            rejectWorldWrites(ctx, () -> result[0] = GenerationDraft.stage(player));
            ctx.assertTrue(NullArmy.count() == before && settings.count(TroopFixture.SOLDIER.bot) == 1,
                    "failed initial save must not reserve/spawn or consume generation: " + result[0] + " count=" + NullArmy.count() + " input=" + settings.count(TroopFixture.SOLDIER.bot));
            ctx.assertTrue(StrikeStore.read(WorldState.root(), player.getUUID(), ContentRegistry.NULL).count(TroopFixture.SOLDIER.bot) == 1, "failed write must roll back persisted input in memory");
            if (!(WorldState.root().get(GenerationCommit.KEY) instanceof com.google.gson.JsonObject)) WorldState.root().add(GenerationCommit.KEY, new com.google.gson.JsonObject());
            WorldState.root().getAsJsonObject(GenerationCommit.KEY).addProperty("badForeignRow", 42);
            GenerationCommit.recover();
            result[0] = GenerationDraft.stage(player);
            ctx.assertTrue(NullArmy.count() == before + 1 && settings.count(TroopFixture.SOLDIER.bot) == 1, "retry must accept exactly one and keep the setup for the next generation: " + result[0]);
            var record = WorldState.root().getAsJsonObject(GenerationCommit.KEY).getAsJsonObject(player.getStringUUID());
            ctx.assertTrue(record.get("state").getAsString().equals("complete") && record.getAsJsonArray("members").size() == 1, "completed commit must record its exact accepted life");
            var member = record.getAsJsonArray("members").get(0).getAsJsonObject();
            ctx.assertTrue(member.get("life").getAsString().equals(StagedBots.life(member.get("name").getAsString())), "record must identify the accepted incarnation");
            String again = GenerationDraft.stage(player);
            var next = WorldState.root().getAsJsonObject(GenerationCommit.KEY).getAsJsonObject(player.getStringUUID());
            ctx.assertTrue(again.startsWith("已生成 1 名") && NullArmy.count() == before + 2 && settings.count(TroopFixture.SOLDIER.bot) == 1
                    && !next.get("id").getAsString().equals(record.get("id").getAsString()) && next.get("state").getAsString().equals("complete"),
                    "confirming the kept setup again must run once more as its own submission: " + again);
            ctx.assertTrue(WorldState.root().get("futureGenerationFixture").getAsString().equals("keep")
                    && WorldState.root().getAsJsonObject(StrikeStore.KEY).getAsJsonObject(player.getStringUUID()).get("futureInputFlag").getAsBoolean()
                    && WorldState.root().getAsJsonObject(GenerationCommit.KEY).get("badForeignRow").getAsInt() == 42, "unknown data and malformed unrelated records must be retained");
            var commits = WorldState.root().getAsJsonObject(GenerationCommit.KEY);
            commits.addProperty(player.getStringUUID(), 42);
            settings.setCount(TroopFixture.SOLDIER.bot, 1);
            ctx.assertTrue(GenerationDraft.stage(player).contains("无法核对") && settings.count(TroopFixture.SOLDIER.bot) == 1 && NullArmy.count() == before + 2
                    && commits.get(player.getStringUUID()).getAsInt() == 42, "malformed own commit must refuse without overwriting raw data");
            commits.add(player.getStringUUID(), record);
            settings.setCount(TroopFixture.SOLDIER.bot, 2);
            NullStrike.saveSettings(player);
            var previous = record.deepCopy();
            rejectWorldWrites(ctx, () -> result[0] = GenerationDraft.stage(player));
            ctx.assertTrue(settings.count(TroopFixture.SOLDIER.bot) == 2 && NullArmy.count() == before + 2 && commits.get(player.getStringUUID()).equals(previous),
                    "failed later submission must preserve the prior completed record and new input");
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_generation_commit_fill", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void fillWriteFailure(GameTestHelper ctx) {
        run(ctx, "gt_fill_write", (player, tick) -> {
            if (tick < 3) return false;
            var server = player.level().getServer();
            ctx.assertTrue(Staging.platform(player) == null, "fixture platform");
            ctx.assertTrue(GtFixtures.troop(GtStaging.world(player), GtStaging.cell(player), 0,
                    TroopFixture.SOLDIER, player.getUUID(), true, Squad.POOL_SOLDIER), "fixture pending soldier");
            var army = LeaderArmy.nul();
            army.squads[1].template = new Squad.Binding(player.getUUID(), new SquadTemplates.Template("写盘", java.util.List.of(Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 2))));
            GenerationDraft.prepare(player, LeaderArmy.nul(), NullStrike.settings(player), 1);
            NullStrike.saveSettings(player);
            var settings = NullStrike.settings(player);
            List<String> pending = List.copyOf(StagedBots.pendingIdle(army, TroopFixture.SOLDIER.bot));
            String life = StagedBots.pendingLife(BotSpawning.lastSpawned);
            int before = NullArmy.count();
            String[] result = {null};
            rejectWorldWrites(ctx, () -> result[0] = GenerationDraft.execute(player, LeaderArmy.nul(), settings, settings).text());
            ctx.assertTrue(NullArmy.count() == before && pending.equals(StagedBots.pendingIdle(army, TroopFixture.SOLDIER.bot))
                            && settings.count(TroopFixture.SOLDIER.bot) == 1 && settings.fillScope == 1,
                    "failed fill save must not transfer/reserve or consume draft: " + result[0]);
            result[0] = GenerationDraft.execute(player, LeaderArmy.nul(), settings, settings).text();
            ctx.assertTrue(result[0].startsWith("已调入 1 名，新增 1 名") && NullArmy.count() == before + 1 && settings.fillScope == -1 && settings.count(TroopFixture.SOLDIER.bot) == 0,
                    "retry fill must transfer one, accept one and consume input: " + result[0]);
            var record = WorldState.root().getAsJsonObject(GenerationCommit.KEY).getAsJsonObject(player.getStringUUID());
            ctx.assertTrue(record.getAsJsonArray("members").size() == 2 && record.get("generated").getAsInt() == 1 && record.get("transferred").getAsInt() == 1,
                    "commit must record pending transfer and generation identities");
            var committed = new java.util.HashSet<String>();
            for (var entry : record.getAsJsonArray("members")) {
                var member = entry.getAsJsonObject();
                var current = StagedBots.life(member.get("name").getAsString());
                ctx.assertTrue(member.get("life").getAsString().equals(current) && committed.add(current),
                        "each transferred or generated life must be recorded once");
            }
            ctx.assertTrue(committed.contains(life), "retry adopts the original pending life");
            GenerationDraft.prepare(player, LeaderArmy.nul(), NullStrike.settings(player), 1);
            NullStrike.saveSettings(player);
            settings.setCount(TroopFixture.SOLDIER.bot, 3);
            result[0] = GenerationDraft.execute(player, LeaderArmy.nul(), settings, settings).text();
            ctx.assertTrue(result[0].contains("没有可执行") && settings.count(TroopFixture.SOLDIER.bot) == 3 && settings.fillScope == 1 && NullArmy.count() == before + 1,
                    "zero-effect fill must retain input without creating extra soldiers: " + result[0]);
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_generation_commit_finish", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void generationCompletionWriteFailure(GameTestHelper ctx) {
        run(ctx, "gt_gen_finish", (player, tick) -> {
            if (tick < 3) return false;
            var settings = NullStrike.settings(player);
            settings.setCount(TroopFixture.SOLDIER.bot, 1);
            NullStrike.saveSettings(player);
            int before = NullArmy.count();
            WriteBlock[] blocked = {null};
            String result;
            try {
                result = GenerationCommit.run(player, LeaderArmy.ROOT_KEYED, settings, settings, StagedBots::generationMembers, draft -> {
                    blocked[0] = new WriteBlock(ctx);
                    return GenerationDraft.generate(player, draft, LeaderArmy.forOwner(player.getUUID()));
                }).text();
            } finally { if (blocked[0] != null) blocked[0].close(); }
            ctx.assertTrue(result.contains("结果保存未完成") && settings.count(TroopFixture.SOLDIER.bot) == 0 && NullArmy.count() == before + 1,
                    "late save failure must keep consumed input and warn after one accepted spawn: " + result);
            try {
                var file = ctx.getLevel().getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve(WorldState.FILE);
                var disk = com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(file)).getAsJsonObject();
                ctx.assertTrue(StrikeStore.read(disk, player.getUUID(), ContentRegistry.NULL).count(TroopFixture.SOLDIER.bot) == 0
                        && disk.getAsJsonObject(GenerationCommit.KEY).getAsJsonObject(player.getStringUUID()).get("state").getAsString().equals("submitted"),
                        "disk must contain consumed input and the write-ahead submission even when completion could not be saved");
            } catch (java.io.IOException failure) { throw new java.io.UncheckedIOException(failure); }
            ctx.assertTrue(GenerationDraft.stage(player).contains("先设置") && NullArmy.count() == before + 1, "late failure must not make old input reusable");
            ctx.assertTrue(WorldState.save(), "save completion once filesystem is available");
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_leader_v2_panels", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void ac_leader_v2_panels(GameTestHelper ctx) {
        run(ctx, "gt_leader_v2_ui", (player, tick) -> {
            if (tick < 3) return false;
            StrikePanel.open(player);
            var layout = PanelFixtures.layout(StrikePanel.View.MAIN);
            // 主面板布局（panel_tidy_1115，作者 11-15）：第 1 行 生成 · 出兵 · 遣散 …… 编队 · 信息，第 2 行地狱门起，第 6 行军队设置 + 巡逻粒子；领袖信息整格删
            ctx.assertTrue(layout[0] == StrikePanel.Control.STAGE && layout[1] == StrikePanel.Control.DEPLOY
                    && layout[2] == StrikePanel.Control.RETURN_STAGE && layout[3] == StrikePanel.Control.WITHDRAW,
                    "staging return is immediately left of withdrawal");
            ctx.assertTrue(layout[7] == StrikePanel.Control.SQUADS && layout[8] == StrikePanel.Control.STATUS && layout[9] == StrikePanel.Control.GATE
                    && layout[StrikePanel.PATROL_CELL] == StrikePanel.Control.PATROL_PARTICLES && !java.util.Arrays.asList(layout).contains(StrikePanel.Control.LEADER), "squads and info end row 1; skills from row 2; no leader-info cell");
            for (var control : List.of(StrikePanel.Control.BLOCKS, StrikePanel.Control.ARMY_TERRAIN)) {
                var stack = player.containerMenu.getSlot(PanelFixtures.slot(StrikePanel.View.MAIN, control)).getItem();
                var lore = LoreAsserts.raw(stack).lines().stream().map(net.minecraft.network.chat.Component::getString).toList();
                // 守则 16（OR1126 H1）
                ctx.assertTrue(LoreAsserts.actionsLast(lore) && LoreAsserts.actions(lore).size() == 1 && LoreAsserts.actions(lore).getFirst().startsWith("▶ 左键点击 - ")
                        && lore.stream().noneMatch(line -> line.contains("→ 选编队"))
                        && LoreAsserts.hasKv(lore, "单独设置"), "squad setting must show one action and retain its live state: " + lore);
            }
            int before = NullArmy.count();
            edit(player, StrikePanel.Control.STAGE);
            StrikePanel panel = (StrikePanel) player.containerMenu;
            ctx.assertTrue(panel.view() == StrikePanel.View.ARMY && NullArmy.count() == before, "open generation must not spawn");
            int soldiers = PanelFixtures.slot(StrikePanel.View.ARMY, StrikePanel.Control.SOLDIERS);
            tap(player, StrikePanel.Control.SOLDIERS);
            ItemStack count = panel.getSlot(soldiers).getItem();
            // 守则 3 / 6：设置 + 确认页只改草稿；守则 4：改过的格写「当前：原值 → 新值」（PANELTEXT1212）（原来靠发光区分 0 / 1，发光现在只表示开 / 选中）
            // 守则 16 的 2B（OR1126 H1）
            ctx.assertTrue(count.getHoverName().getString().equals(io.github.noncontextual.playerecho.army.Players.bot(player.getUUID(), TroopFixture.SOLDIER.bot).name()) && LoreAsserts.hasKv(LoreAsserts.lines(count), "当前", "0 名 → 1 名") && NullStrike.settings(player).count(TroopFixture.SOLDIER.bot) == 0, "one soldier must be visible in the draft only: "
                    + count.getHoverName().getString() + " " + LoreAsserts.lines(count) + " real=" + NullStrike.settings(player).count(TroopFixture.SOLDIER.bot));
            ctx.assertTrue(LoreAsserts.raw(count).lines().stream().anyMatch(line -> line.getString().equals("当前：0 名 → 1 名")), "changed draft cell must show 当前：原值 → 新值");
            ctx.assertTrue(LoreAsserts.raw(count).lines().stream().noneMatch(line -> line.getString().startsWith("默认：")), "generation input must not show a default-zero reference");
            ctx.assertTrue(LoreAsserts.actionsLast(LoreAsserts.lines(count)) && LoreAsserts.hasLeft(LoreAsserts.lines(count), "+1"), "rule 16: the left-click hint is in the last section: " + LoreAsserts.lines(count));
            ctx.assertTrue(StrikePanel.filler().get(DataComponents.TOOLTIP_DISPLAY).hideTooltip(), "decorative fillers must not show empty tooltips");
            tap(player, StrikePanel.Control.CLEAR_GENERATION);
            ctx.assertTrue(StrikeDrafts.draftSettings(player).count(TroopFixture.SOLDIER.bot) == 0 && panel.getSlot(soldiers).getItem().getHoverName().getString().equals(io.github.noncontextual.playerecho.army.Players.bot(player.getUUID(), TroopFixture.SOLDIER.bot).name())
                    && LoreAsserts.hasKv(LoreAsserts.lines(panel.getSlot(soldiers).getItem()), "当前", "0 名"), "clear must reset the draft count: " + LoreAsserts.lines(panel.getSlot(soldiers).getItem()));
            edit(player, StrikePanel.Control.SOLDIERS);
            GtFixtures.chooseBotRef(ctx, player, GtFixtures.SLICEE.bot());
            var chosen = Position.bot(TroopFixture.SOLDIER.bot, 1).choose(GtFixtures.SLICEE.bot());
            var card = player.containerMenu.getSlot(soldiers).getItem();
            ctx.assertTrue(StrikeDrafts.draftSettings(player).positions.contains(chosen)
                            && card.getHoverName().getString().equals(io.github.noncontextual.playerecho.army.Players.bot(player.getUUID(), TroopFixture.SOLDIER.bot).name())
                            && LoreAsserts.hasKv(LoreAsserts.lines(card), "人选", GtFixtures.SLICEE.nick())
                            && NullStrike.settings(player).count(TroopFixture.SOLDIER.bot) == 0,
                    "choosing a named Bot changes only the draft's soldier row: " + LoreAsserts.dump(card) + " draft " + StrikeDrafts.draftSettings(player).positions + " screen " + player.containerMenu);
            tap(player, StrikePanel.Control.BACK);
            edit(player, StrikePanel.Control.DEPLOY);
            ctx.assertTrue(((StrikePanel) player.containerMenu).view() == StrikePanel.View.DEPLOYMENT && NullArmy.count() == before, "deployment must open settings, not spawn/dismiss");
            tap(player, StrikePanel.Control.TRANSPORT);
            ctx.assertTrue(LeaderNotify.pending(player).stream().anyMatch(m -> m.contains("投送方式：珍珠投送")), "transport feedback must show readable state, not an internal enum: " + LeaderNotify.pending(player));
            ctx.assertTrue(NullStrike.settings(player).transport == StrikeSettings.Transport.GATE, "rule 3: the draft does not change the real transport before 下一步");

            ctx.assertTrue(java.util.Arrays.stream(PanelFixtures.layout(StrikePanel.View.DEPLOYMENT)).filter(java.util.Objects::nonNull).noneMatch(c -> c.name().contains("RADIUS")), "deployment must not expose radius settings");
            // 珍珠只有单波（作者 11-15），没有每批人数格：草稿换回地狱门（地狱门 → 珍珠 → 隐身 → 地狱门）再试每批人数
            tap(player, StrikePanel.Control.TRANSPORT);
            tap(player, StrikePanel.Control.TRANSPORT);
            ctx.assertTrue(StrikeDrafts.draftSettings(player).transport == StrikeSettings.Transport.GATE, "the draft is back on the gate: " + StrikeDrafts.draftSettings(player).transport);
            // 每批人数是普通数量格（守则 2：左键 +1、右键 −1），不再开数字选择箱
            int wave = PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.DEPLOY_WAVE);
            player.containerMenu.clicked(wave, 0, ClickType.PICKUP, player);
            ctx.assertTrue(player.containerMenu instanceof StrikePanel && StrikeDrafts.draftSettings(player).deployWave == 2, "left +1 on the draft");
            player.containerMenu.clicked(wave, 1, ClickType.PICKUP, player);
            ctx.assertTrue(StrikeDrafts.draftSettings(player).deployWave == 1, "right −1 must allow decreasing values");
            ctx.assertTrue(LeaderNotify.pending(player).stream().anyMatch(m -> m.contains("每批人数：1 名")), "count feedback must show the current readable value");
            tap(player, StrikePanel.Control.BACK);
            edit(player, StrikePanel.Control.DEPLOY);
            ctx.assertTrue(StrikeDrafts.draftSettings(player).transport == StrikeSettings.Transport.GATE, "rule 7: back discards the unconfirmed draft");
            tap(player, StrikePanel.Control.TRANSPORT);
            tap(player, StrikePanel.Control.DEPLOY_RUN);
            ctx.assertTrue(NullStrike.settings(player).transport == StrikeSettings.Transport.PEARL && player.containerMenu instanceof StrikePanel p && p.view() == StrikePanel.View.MAIN,
                    "save writes transport without binding or deploying");
            StrikePanel.open(player);
            edit(player, StrikePanel.Control.DEPLOY);
            ctx.assertTrue(StrikeDrafts.draftSettings(player).transport == StrikeSettings.Transport.PEARL, "confirmed mode must survive return/reopen");
            NullStrike.settings(player).transport = StrikeSettings.Transport.GATE;
            SoldierGameTests.log("AC-LEADER-V2-UI: layout, draft + confirm, 当前 原值 → 新值, remembered deployment mode passed");
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_command_centre_shortcuts", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void ac_command_centre_shortcuts(GameTestHelper ctx) {
        run(ctx, "gt_cmd_center", (player, tick) -> {
            if (tick < 3) return false;
            var army = LeaderArmy.nul();
            var first = army.squads[1];
            var second = army.squads[2];
            var oldFirst = first.state;
            var oldSecond = second.state;
            var oldFirstTemplate = first.template;
            var oldSecondTemplate = second.template;
            int oldFirstSeq = first.seq, oldSecondSeq = second.seq;
            var template = new Squad.Binding(player.getUUID(), new SquadTemplates.Template("指挥测试", java.util.List.of(Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 1))));
            String member = player.getName().getString().toLowerCase(java.util.Locale.ROOT);
            Integer previousMembership = army.members.get(member);
            try {
                first.template = second.template = template;
                var initial = new UnitOrders.State("active", new UnitOrders.Order("stand", null, null, 0), null);
                first.state = second.state = initial;
                StrikePanel.open(player);
                var picker = shortcutPicker(ctx, player, StrikePanel.Control.MOVE_FOLLOW);
                picker.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, player);
                ctx.assertTrue(first.state.equals(initial) && player.containerMenu == picker, "empty confirmation must not issue a command");
                selectShortcutSquad(ctx, player, picker, 1, "跟随首领");
                picker.clicked(SquadPanel.BACK6, 0, ClickType.PICKUP, player);
                player.containerMenu.clicked(PanelClick.back(2), 0, ClickType.PICKUP, player);
                ctx.assertTrue(player.containerMenu instanceof StrikePanel p && p.view() == StrikePanel.View.MAIN
                        && first.state.equals(initial), "back must go to the main panel without applying");

                picker = shortcutPicker(ctx, player, StrikePanel.Control.MOVE_FOLLOW);
                selectShortcutSquad(ctx, player, picker, 1, "跟随首领");
                picker.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, player);
                ctx.assertTrue(first.state.standing().type().equals("follow") && second.state.equals(initial), "three clicks apply follow only to the chosen squad");

                picker = ceasefirePicker(player);
                selectShortcutSquad(ctx, player, picker, 2, "停火");
                player.closeContainer();
                ctx.assertTrue(second.state.equals(initial), "closing the picker must discard the unconfirmed command");
                StrikePanel.open(player);
                picker = ceasefirePicker(player);
                selectShortcutSquad(ctx, player, picker, 2, "停火");
                picker.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, player);
                ctx.assertTrue(first.state.stance().equals("active") && second.state.stance().equals("ceasefire")
                        && second.state.standing().same(initial.standing()), "ceasefire must only change the stance of the chosen squad");

                picker = shortcutPicker(ctx, player, StrikePanel.Control.MOVE_AREA);
                selectShortcutSquad(ctx, player, picker, 2, "区域");
                picker.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, player);
                ctx.assertTrue(OrderFixtures.pick(player) != null && second.state.standing().same(initial.standing())
                        && LeaderNotify.pending(player).stream().anyMatch(text -> text.contains("待选点")), "stationing must wait for a world click");
                StrikePanel.open(player);
                ctx.assertTrue(OrderFixtures.pick(player) == null && second.state.standing().same(initial.standing()), "reopening the main panel cancels the uncommitted world pick");

                picker = shortcutPicker(ctx, player, StrikePanel.Control.MOVE_AREA);
                picker.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, player);
                var destination = ctx.absolutePos(new net.minecraft.core.BlockPos(10, 0, 12));
                LeaderClick.attackBlock(player, destination);
                ctx.assertTrue(first.state.standing().type().equals("follow") && second.state.standing().type().equals("hold")
                        && second.state.stance().equals("ceasefire") && OrderFixtures.pick(player) == null, "a world click applies the destination only to the chosen squad");
                var dest = second.state.standing().dest();
                ctx.assertTrue(dest != null && dest.x() == destination.getX() + 0.5 && dest.y() == destination.getY() + 1
                        && dest.z() == destination.getZ() + 0.5, "stationing must use the selected block's top centre");
                StrikePanel.open(player);
                statusPage(player);
                ctx.assertTrue(player.containerMenu instanceof LeaderChoices, "army status must open the read-only cards");
                var followCard = player.containerMenu.getSlot(GtFixtures.choice(player, 0)).getItem();
                var holdCard = player.containerMenu.getSlot(GtFixtures.choice(player, 1)).getItem();
                ctx.assertTrue(followCard.getHoverName().getString().equals("第 1 队") && "指挥测试".equals(LoreAsserts.kv(followCard, "模板"))
                        && "跟随首领".equals(LoreAsserts.kv(followCard, "移动命令"))
                        && holdCard.getHoverName().getString().equals("第 2 队") && "指挥测试".equals(LoreAsserts.kv(holdCard, "模板"))
                        && "区域，半径 4 格".equals(LoreAsserts.kv(holdCard, "移动命令")) && dest.coords().equals(LoreAsserts.kv(holdCard, "目的地")),
                        "army status must show each squad's order and destination on its own card");

                StrikePanel.open(player);
                var main = player.containerMenu;
                int follow = PanelFixtures.slot(StrikePanel.View.MAIN, StrikePanel.Control.MOVE_FOLLOW);
                var button = main.getSlot(follow).getItem();
                var followLines = LoreAsserts.lines(button);
                ctx.assertTrue(button.getHoverName().getString().startsWith("移动命令：跟随")
                        && LoreAsserts.hasLeft(followLines, "选择跟随目标，再选编队") && LoreAsserts.actions(followLines).size() == 1 && LoreAsserts.actionsLast(followLines),
                        "movement has one left-click parameter-first path: " + button.getHoverName().getString() + " " + followLines);
                for (var action : List.of(ClickType.SWAP, ClickType.QUICK_CRAFT, ClickType.PICKUP_ALL, ClickType.THROW))
                    main.clicked(follow, 0, action, player);
                ctx.assertTrue(player.containerMenu == main && main.getCarried().isEmpty()
                        && main.getSlot(follow).getItem().is(Items.LEAD), "inventory operations cannot activate or take the button");

                army.members.put(member, 2);
                var held = second.state;
                main.clicked(follow, 1, ClickType.PICKUP, player);
                ctx.assertTrue(player.containerMenu == main, "right click must not enter movement parameters");
                main.clicked(follow, 0, ClickType.PICKUP, player);
                ctx.assertTrue(player.containerMenu instanceof LeaderChoices, "left click must open follow parameters");
                player.containerMenu.clicked(GtFixtures.choice(player, 1), 0, ClickType.PICKUP, player);
                player.containerMenu.clicked(GtFixtures.choice(player, 0), 0, ClickType.PICKUP, player);
                ctx.assertTrue(player.containerMenu instanceof SquadPanel edit && PanelFixtures.mode(edit) == SquadPanel.Mode.PICK
                        && first.state.standing().squad() == 0, "editing the target opens the picker without applying");
                var edited = (SquadPanel) player.containerMenu;
                var summary = LoreAsserts.lines(edited.getSlot(SquadPanel.CONFIRM).getItem());
                ctx.assertTrue(LoreAsserts.hasKv(summary, "移动命令", "跟随第 2 队") && LoreAsserts.hasKv(summary, "对谁", "第1队"),
                        "the edited command and remembered scope must both appear before confirmation: " + summary);
                edited.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, player);
                ctx.assertTrue(first.state.standing().squad() == 2 && second.state.equals(held), "only the confirmed squad should follow the edited target");

                picker = shortcutPicker(ctx, player, StrikePanel.Control.MOVE_FOLLOW);
                ctx.assertTrue(LoreAsserts.hasKv(LoreAsserts.lines(picker.getSlot(SquadPanel.CONFIRM).getItem()), "移动命令", "跟随首领"),
                        "a later left click still uses the target printed on the button: " + LoreAsserts.lines(picker.getSlot(SquadPanel.CONFIRM).getItem()));
                return true;
            } finally {
                first.state = oldFirst;
                second.state = oldSecond;
                first.template = oldFirstTemplate;
                second.template = oldSecondTemplate;
                first.seq = oldFirstSeq;
                second.seq = oldSecondSeq;
                if (previousMembership == null) army.members.remove(member); else army.members.put(member, previousMembership);
                LeaderClick.cancelPick(player, "已取消下令");
                WorldState.save();
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_command_centre_status", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void ac_command_centre_status(GameTestHelper ctx) {
        run(ctx, "gt_cmd_status", (player, tick) -> {
            if (tick < 3) return false;
            var army = LeaderArmy.nul();
            var last = army.squads[Squad.NUMBERED];
            var oldState = last.state;
            int oldSeq = last.seq;
            var oldTemplates = new Squad.Binding[Squad.NUMBERED + 1];
            for (int n = 1; n <= Squad.NUMBERED; n++) {
                oldTemplates[n] = army.squads[n].template;
                army.squads[n].template = null;
            }
            try {
                StrikePanel.open(player);
                statusPage(player);
                ctx.assertTrue(player.containerMenu instanceof LeaderChoices
                        && player.containerMenu.getSlot(GtFixtures.choice(player, 0)).getItem().getHoverName().getString().equals("还没有编队或成员"), "empty army status must explain the empty page");

                var template = new Squad.Binding(player.getUUID(), new SquadTemplates.Template("状态测试", java.util.List.of(Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 1))));
                for (int n = 1; n <= Squad.NUMBERED; n++) army.squads[n].template = template;
                last.state = new UnitOrders.State("active", new UnitOrders.Order("stand", null, null, 0), null);
                StrikePanel.open(player);
                var summary = player.containerMenu.getSlot(PanelFixtures.slot(StrikePanel.View.MAIN, StrikePanel.Control.STATUS)).getItem();
                var lines = LoreAsserts.raw(summary).lines().stream().map(net.minecraft.network.chat.Component::getString).toList();
                // 编队数只写在编队格上（panel_tidy_1115：每个值只写一处）
                var squads = player.containerMenu.getSlot(PanelFixtures.slot(StrikePanel.View.MAIN, StrikePanel.Control.SQUADS)).getItem();
                var squadLines = LoreAsserts.raw(squads).lines().stream().map(net.minecraft.network.chat.Component::getString).toList();
                // 守则 16（OR1126 H1）
                ctx.assertTrue(squadLines.contains("编队：27 个") && lines.stream().filter(l -> !l.isEmpty()).count() <= 5 && lines.stream().noneMatch(l -> l.startsWith("编队：")), "the squad count is on the squads cell only, the info cell stays compact: " + squadLines + " / " + lines);

                statusPage(player);
                var page = (LeaderChoices) player.containerMenu;
                int lastSlot = page.slot(Squad.NUMBERED - 1);
                var card = page.getSlot(lastSlot).getItem();
                ctx.assertTrue(card.getHoverName().getString().equals("第 27 队") && "状态测试".equals(LoreAsserts.kv(card, "模板"))
                        && "区域，半径 0 格".equals(LoreAsserts.kv(card, "移动命令")), "all numbered squads must have their own card");
                var row = LoreAsserts.raw(card).lines().stream().filter(line -> line.getString().equals("移动命令：区域，半径 0 格")).findFirst().orElseThrow();
                // 守则 16
                ctx.assertTrue(TextColor.fromLegacyFormat(ChatFormatting.GRAY).equals(row.getStyle().getColor())
                        && row.getSiblings().size() == 1 && row.getSiblings().getFirst().getStyle().getColor() != null
                        && !TextColor.fromLegacyFormat(ChatFormatting.GRAY).equals(row.getSiblings().getFirst().getStyle().getColor()),
                        "the status page highlights only the order value: " + row.getStyle().getColor() + " / " + row.getSiblings());
                page.clicked(lastSlot, 0, ClickType.PICKUP, player);
                ctx.assertTrue(player.containerMenu == page && last.state.standing().type().equals("stand") && last.seq == oldSeq,
                        "clicking a status card must not issue an order");

                var order = new LeaderDispatcher.Action(StrikePanel.FACTION, "order", List.of("follow"), "27");
                ctx.assertTrue(LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(player), order).ok(), "fixture could not update the last squad");
                page.clicked(page.footerSlot(0), 0, ClickType.PICKUP, player);
                var fresh = (LeaderChoices) player.containerMenu;
                ctx.assertTrue(fresh != page && "跟随首领".equals(LoreAsserts.kv(fresh.getSlot(lastSlot).getItem(), "移动命令")),
                        "refresh must read the latest command");
                fresh.clicked(fresh.backSlot(), 0, ClickType.PICKUP, player);
                ctx.assertTrue(player.containerMenu instanceof StrikePanel p && p.view() == StrikePanel.View.MAIN, "back must reopen the main panel");
                return true;
            } finally {
                for (int n = 1; n <= Squad.NUMBERED; n++) army.squads[n].template = oldTemplates[n];
                last.state = oldState;
                last.seq = oldSeq;
                WorldState.save();
            }
        });
    }

    private static SquadPanel shortcutPicker(GameTestHelper ctx, ServerPlayer player, StrikePanel.Control control) {
        tap(player, control);
        if (control == StrikePanel.Control.MOVE_AREA) player.containerMenu.clicked(GtFixtures.choice(player, PanelFixtures.areaChoice("hold")), 0, ClickType.PICKUP, player);
        if (control == StrikePanel.Control.MOVE_FOLLOW || control == StrikePanel.Control.MOVE_PATROL) player.containerMenu.clicked(GtFixtures.choice(player, 0), 0, ClickType.PICKUP, player);
        ctx.assertTrue(player.containerMenu instanceof SquadPanel p && PanelFixtures.mode(p) == SquadPanel.Mode.PICK, "movement selects parameters when needed, then squads");
        return (SquadPanel) player.containerMenu;
    }

    private static void selectShortcutSquad(GameTestHelper ctx, ServerPlayer player, SquadPanel picker, int squad, String command) {
        int slot = PanelFixtures.squadCellIndex(picker, squad);
        ctx.assertTrue(slot >= 0, "the test squad must be visible");
        picker.clicked(slot, 0, ClickType.PICKUP, player);
        var lore = LoreAsserts.raw(picker.getSlot(SquadPanel.CONFIRM).getItem()).lines().stream().map(net.minecraft.network.chat.Component::getString).toList();
        ctx.assertTrue(lore.stream().anyMatch(line -> line.contains(command))
                && LoreAsserts.hasKv(lore, "对谁", "第" + squad + "队") && LoreAsserts.hasKv(lore, "已选", "1 队"), "confirmation must show the command and exact scope: " + lore);
    }

    /** AC-SCALE-STAGING-1 ②：712 个待命站位两两不同、都在玻璃上且四周有玻璃；没有待命兵时平台拆掉 */
    @GameTest(environment = "fakesoldiers-gametest:ac_scale_staging_cells", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void stagingPlatformGrowsWithTheCount(GameTestHelper ctx) {
        String name = "gt_scale_stage";
        CritFixGameTests.floor(ctx);
        CritFixGameTests.spawn(ctx, name, new Vec3(10.5, 1, 12.5), 0);
        var server = ctx.getLevel().getServer();
        int[] phase = {0}, start = {0};
        BlockPos[] centre = {null};
        ctx.failIfEver(() -> {
            ServerPlayer leader = server.getPlayerList().getPlayerByName(name);
            if (leader == null || leader.tickCount < 2) return;
            switch (phase[0]) {
                case 0 -> {
                    // another test's platform would continue its own cell numbering
                    if (!GtGates.built()) phase[0] = 1;
                    else if (leader.tickCount > 200) { CritFixGameTests.kill(ctx, name); ctx.assertTrue(false, "a staging platform from another test never went away"); }
                }
                case 1 -> {
                    ctx.assertTrue(Staging.platform(leader) == null, "platform refused");
                    var standby = Staging.world();
                    ctx.assertTrue(standby.dimension() == net.minecraft.world.level.Level.END, "standby world must be the End: " + standby.dimension().identifier());
                    var seen = new java.util.HashSet<BlockPos>();
                    for (int i = 0; i < 712; i++) {
                        if (i == 356) ctx.assertTrue(Staging.platform(leader) == null, "reuse of a live platform must succeed");
                        Vec3 c = Staging.nextCell();
                        BlockPos at = BlockPos.containing(c);
                        if (i == 0) {
                            centre[0] = at.below();
                            ctx.assertTrue(centre[0].equals(new BlockPos(2_000_000, 200, 2_000_000)), "new platform must be remote: " + centre[0]);
                        }
                        ctx.assertTrue(Math.abs(c.y - 201) < 1e-6 && Math.abs(c.x - at.getX() - .5) < 1e-6 && Math.abs(c.z - at.getZ() - .5) < 1e-6, "cell " + i + " not a block centre at y 201: " + c);
                        ctx.assertTrue(seen.add(at), "cell " + i + " overlaps an earlier one: " + at);
                        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
                            ctx.assertTrue(standby.getBlockState(at.offset(dx, -1, dz)).is(Blocks.BLACK_STAINED_GLASS), "cell " + i + " lacks glass at " + at.offset(dx, -1, dz));
                        ctx.assertTrue(standby.getBlockState(at).isAir() && standby.getBlockState(at.above()).isAir(), "cell " + i + " has no head room");
                    }
                    SoldierGameTests.log("AC-SCALE-STAGING-1: 712 distinct cells on glass, centre %s", centre[0]);
                    start[0] = server.getTickCount();
                    phase[0] = 2;
                }
                case 2 -> {
                    if (StagedBots.stagedCount() > 0) return;
                    if (!GtGates.built() && !Staging.world().getBlockState(centre[0]).is(Blocks.BLACK_STAINED_GLASS)) {
                        CritFixGameTests.kill(ctx, name);
                        ctx.succeed();
                        phase[0] = 3;
                    } else if (server.getTickCount() - start[0] > 100) {
                        CritFixGameTests.kill(ctx, name);
                        ctx.assertTrue(false, "platform not restored within 100 ticks with nobody staged");
                    }
                }
                default -> {}
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_leader_v2_staged", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void ac_leader_v2_staged(GameTestHelper ctx) {
        List<String> names = new ArrayList<>();
        Vec3[] waiting = {null};
        int[] since = {0};
        run(ctx, "gt_leader_v2_hold", (player, tick) -> {
            var server = ctx.getLevel().getServer();
            if (tick == 3) ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(13.5, 1, 12.5)), 0,
                    TroopFixture.SOLDIER, player.getUUID(), true, 1), "create staged soldier");
            if (tick < 4) return false;
            if (names.isEmpty()) {
                for (var e : NullArmy.units().entrySet()) if (e.getValue().owner != null && e.getValue().owner.equals(player.getUUID())) names.add(e.getKey());
                if (names.isEmpty()) return false;
                var assigned = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(player), LeaderDispatcher.Action.of("null", "assign", names.get(0), "2"));
                ctx.assertTrue(assigned.ok(), "staged soldier assign failed: " + assigned.text());
                Vec3 target = ctx.absoluteVec(new Vec3(17.5, 1, 17.5));
                var command = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(player), LeaderDispatcher.Action.of("null", "order", "area", String.format(java.util.Locale.ROOT, "%.6f", target.x), String.format(java.util.Locale.ROOT, "%.6f", target.y), String.format(java.util.Locale.ROOT, "%.6f", target.z)).at("2"));
                ctx.assertTrue(command.ok(), "pre-deployment order rejected: " + command.text());
                var soldier = server.getPlayerList().getPlayer(NullArmy.units().get(names.get(0)).id);
                waiting[0] = soldier.position();
                since[0] = tick;
            }
            var unit = NullArmy.units().get(names.get(0));
            var soldier = server.getPlayerList().getPlayer(unit.id);
            if (tick - since[0] < 25) {
                ctx.assertTrue(BrainProbe.of(unit).legacy("command.held()",Boolean.class) && soldier.position().distanceToSqr(waiting[0]) < .02, "queued command must not release/move staged soldier");
                return false;
            }
            if (tick - since[0] == 25) {
                ctx.assertTrue(BotSpawning.release(server, names.get(0), ctx.getLevel(), ctx.absoluteVec(new Vec3(14.5, 1, 14.5)), 0, null), "release staged unit");
                return false;
            }
            if (tick - since[0] < 35) return false;
            ctx.assertTrue(!BrainProbe.of(unit).legacy("command.held()",Boolean.class) && unit.heardSquad == 2 && unit.orderHeard.order().type().equals("hold"), "deployed soldier must read its current squad order");
            SoldierGameTests.log("AC-STAGED-SQUAD-1: staged assignment + queued hold stays frozen, release reads squad 2 order");
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_staging_totem_null_only", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void wraithAndSliceeStayInTheFieldWhenTheirEnabledSquadRecallsNull(GameTestHelper ctx) {
        // 滞留图腾在 Spoke 时期要开发者面板打开（作者 11-15「原版只有 jamato 有」）
        io.github.noncontextual.playerecho.ui.GtDev.restoreDevAbilities(java.util.Set.of("totemRecall"));
        var army = LeaderArmy.nul();
        var previous = army.squads[1].json();
        var era = WorldState.root().get(LeaderArmy.PRESET_KEY);
        int[] popped = {-1};
        var actors = new java.util.HashMap<String, ServerPlayer>();
        Runnable restore = () -> {
            army.squads[1].read(previous);
            if (era == null) WorldState.root().remove(LeaderArmy.PRESET_KEY); else WorldState.root().add(LeaderArmy.PRESET_KEY, era);
        };
        run(ctx, "gt_recall_types", (leader, tick) -> {
            var world = ctx.getLevel(); var server = world.getServer();
            try {
                if (tick < 3) return false;
                if (tick == 3) {
                    WraithGameTests.preset("spokeishere"); army.squads[1].totemRecall = true;
                    ctx.assertTrue(GtFixtures.troop(world, leader.position().add(2, 0, 0), 0,
                            TroopFixture.WRAITH, leader.getUUID(), false, 1), "spawn the excluded Wraith in the enabled squad");
                    ctx.assertTrue(GtFixtures.spawn(world, leader.position().add(4, 0, 0), 0,
                            GtFixtures.SLICEE, leader.getUUID(), false, 1), "spawn excluded _slicee in the same squad");
                    ctx.assertTrue(GtFixtures.troop(world, leader.position().add(6, 0, 0), 0,
                            TroopFixture.SOLDIER, leader.getUUID(), false, 1), "spawn the eligible NULL control");
                    SquadOrders.open(leader, Squad.POOL_WRAITH);
                    var menu = leader.containerMenu;
                    ctx.assertTrue(menu.getSlot(3).getItem().getHoverName().getString().equals("滞留图腾") && "不适用".equals(LoreAsserts.current(menu.getSlot(3).getItem())),
                            "Wraith pool must not advertise a usable toggle: " + LoreAsserts.dump(menu.getSlot(3).getItem()));
                    menu.clicked(3, 0, ClickType.PICKUP, leader); menu.clicked(3, 1, ClickType.PICKUP, leader);
                    ctx.assertTrue(!army.squads[Squad.POOL_WRAITH].totemRecall, "neither click may enable recall for the Wraith pool");
                    leader.closeContainer();
                }
                if (popped[0] < 0) {
                    for (var unit : NullArmy.units().values()) if (leader.getUUID().equals(unit.owner)) {
                        var actor = server.getPlayerList().getPlayer(unit.id);
                        if (actor == null) continue;
                        if (GtFixtures.defaultTroop(unit, TroopFixture.WRAITH)) actors.put("wraith", actor);
                        if (GtFixtures.defaultTroop(unit, TroopFixture.SOLDIER)) actors.put("null", actor);
                        if (unit.spec.placement().matches(GtFixtures.SLICEE.row(), GtFixtures.SLICEE.bot(), leader.getUUID(), false)
                                && TroopFixture.of(unit) == TroopFixture.COMMANDER) actors.put("slicee", actor);
                    }
                    if (actors.size() < 3 || actors.values().stream().anyMatch(actor -> actor.tickCount < 70)) return false;
                    ctx.assertTrue(Staging.platform(leader) == null, "the recall destination must be available to the NULL control");
                    for (var actor : actors.values()) popTotem(ctx, actor, false);
                    popped[0] = tick;
                    return false;
                }
                if (tick - popped[0] < 5) return false;
                for (String type : List.of("wraith", "slicee")) {
                    var actor = actors.get(type); var unit = NullArmy.unitOf(actor);
                    ctx.assertTrue(actor.isAlive() && actor.level() == world && !unit.command.held()
                            && actor.getInventory().getNonEquipmentItems().stream().allMatch(ItemStack::isEmpty)
                            && army.squadOf(actor.getScoreboardName().toLowerCase(java.util.Locale.ROOT)) == 1,
                            type + " must keep vanilla totem survival in the field without recall or resupply");
                }
                var control = actors.get("null");
                ctx.assertTrue(control.level() == Staging.world() && NullArmy.unitOf(control).command.held()
                        && control.getHealth() == control.getMaxHealth(), "the same enabled squad must still recall eligible NULL soldiers");
                restore.run(); return true;
            } catch (RuntimeException | Error failure) { restore.run(); throw failure; }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_staging_totem", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void acStagingTotem(GameTestHelper ctx) {
        // 滞留图腾在 Spoke 时期要开发者面板打开（作者 11-15「原版只有 jamato 有」）
        io.github.noncontextual.playerecho.ui.GtDev.restoreDevAbilities(java.util.Set.of("totemRecall"));
        var world = ctx.getLevel();
        var server = world.getServer();
        var border = server.getLevel(Staging.standby()).getWorldBorder();
        var soldiers = new java.util.HashMap<Integer, ServerPlayer>();
        int[] started = {-1}, delay = {0};
        double[] originalBorder = {0};
        ItemStack[] chestplate = {ItemStack.EMPTY};
        var originalStock = new java.util.HashMap<net.minecraft.world.item.Item, Integer>();
        BlockPos[] sourcePortal = {null};
        net.minecraft.world.level.block.state.BlockState[] originalBlock = {null};
        UnitOrders.State[] order = {null};
        BotUnit[] unit = {null};
        run(ctx, "gt_staging_totem", (leader, tick) -> {
            var army = LeaderArmy.nul();
            var team = army.squads[1];
            if (tick == 3) for (int i = 1; i <= 2; i++) {
                Vec3 pos = ctx.absoluteVec(new Vec3(12.5 + i * 2, 1, 12.5));
                ctx.assertTrue(GtFixtures.troop(world, pos, 0, TroopFixture.SOLDIER,
                        leader.getUUID(), false, i), "spawn a deployed soldier for squad " + i);
            }
            if (tick < 4) return false;
            if (started[0] < 0) {
                for (var entry : NullArmy.units().entrySet()) if (leader.getUUID().equals(entry.getValue().owner)) {
                    var soldier = server.getPlayerList().getPlayer(entry.getValue().id);
                    if (soldier != null) soldiers.put(army.squadOf(entry.getKey()), soldier);
                }
                if (soldiers.size() < 2) return false;
                started[0] = tick;
            }
            ServerPlayer soldier = soldiers.get(1), control = soldiers.get(2);
            String name = soldier.getScoreboardName().toLowerCase(java.util.Locale.ROOT);
            switch (tick - started[0] - delay[0]) {
                case 0 -> {
                    SquadPanel.openMembers(leader, 1);
                    leader.containerMenu.clicked(SquadPanel.ORDERS_BTN, 0, ClickType.PICKUP, leader);
                    var panel = leader.containerMenu;
                    int recall = 3;
                    var button = panel.getSlot(recall).getItem();
                    var totemLines = LoreAsserts.lines(button);
                    ctx.assertTrue(button.getHoverName().getString().equals("滞留图腾") && LoreAsserts.hasKv(totemLines, "当前", "关闭")
                            && LoreAsserts.hasKv(totemLines, "范围", "第 1 队"), "the button shows current state and scope: " + button.getHoverName().getString() + " " + totemLines);
                    rejectWorldWrites(ctx, () -> panel.clicked(recall, 0, ClickType.PICKUP, leader));
                    ctx.assertTrue(!team.totemRecall, "save failure must preserve the old setting");
                    panel.clicked(recall, 0, ClickType.PICKUP, leader);
                    ctx.assertTrue(team.totemRecall && !army.squads[2].totemRecall, "only the selected squad opts in");
                    ctx.assertTrue(SquadCards.stateLines(army, team).stream().map(PanelFixtures::text).toList().contains("滞留图腾：开启"), "the squad card reports the persisted setting");
                    var saved = WorldState.root().getAsJsonObject(LeaderArmy.KEY).getAsJsonObject("null").getAsJsonArray("squads");
                    var copy = new Squad(1);
                    copy.read(saved.get(1).getAsJsonObject());
                    ctx.assertTrue(copy.totemRecall, "the saved setting survives load");
                    var issued = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "order", "follow").at("1"));
                    ctx.assertTrue(issued.ok(), "set a real squad command before recall");
                    order[0] = team.state;
                    unit[0] = NullArmy.unitOf(soldier);
                    chestplate[0] = soldier.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).copy();
                    originalStock.putAll(inventoryStock(soldier));
                    ctx.assertTrue(!chestplate[0].isEmpty(), "the reference kit has chest armor");
                    soldier.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                    soldier.invulnerableTime = 0;
                    soldier.hurtServer(world, soldier.damageSources().generic(), 1);
                }
                case 1 -> {
                    ctx.assertTrue(soldier.level() == world && !unit[0].command.held()
                            && soldier.getOffhandItem().is(Items.TOTEM_OF_UNDYING), "nonlethal damage must not use or recall a totem");
                    popTotem(ctx, control, false);
                    popTotem(ctx, soldier, true);
                }
                case 2 -> {
                    ctx.assertTrue(soldier.level() == world && !unit[0].command.held()
                            && control.level() == world && !NullArmy.unitOf(control).command.held(),
                            "spare totem and disabled squad both keep vanilla survival in the field");
                    // 同批前面测试留下的待命平台，在没人待命后的某个 tick % 20 拆掉；拆的那一 tick 边界若正缩着，Staging.release 的 prewarm 放不下远处平台、
                    // 不再给它挂票，区块随即卸载，case 4 的召回只拿到「正在加载」（11-17 整批 1 次红，tmp 实验把缩边界撑 20 tick 必现）。先等它拆完再缩
                    if (GtGates.built()) {
                        ctx.assertTrue(++delay[0] < 60, "a staging platform left by an earlier test must come down once nobody is staged (staged " + StagedBots.stagedCount() + ")");
                        return false;
                    }
                    originalBorder[0] = border.getSize();
                    border.setSize(32);
                    try { popTotem(ctx, soldier, false); }
                    catch (RuntimeException | Error failure) { border.setSize(originalBorder[0]); throw failure; }
                }
                case 3 -> {
                    border.setSize(originalBorder[0]);
                    if (Staging.localSpectator()) {
                        ctx.assertTrue(soldier.level() == world && soldier.isSpectator() && unit[0].command.held()
                                        && soldier.getHealth() == soldier.getMaxHealth() && originalStock.equals(inventoryStock(soldier)),
                                "local recall must not depend on the End border");
                        ctx.assertTrue(BotSpawning.release(server, name, world, ctx.absoluteVec(new Vec3(14.5, 1, 12.5)), 0, null),
                                "redeploy after local recall");
                    } else ctx.assertTrue(soldier.level() == world && !unit[0].command.held() && soldier.getHealth() < soldier.getMaxHealth()
                            && soldier.getInventory().getNonEquipmentItems().stream().allMatch(ItemStack::isEmpty),
                            "unavailable platform must preserve vanilla resurrection with no kit refill");
                    soldier.getFoodData().setFoodLevel(3);
                    sourcePortal[0] = soldier.blockPosition().immutable();
                    originalBlock[0] = world.getBlockState(sourcePortal[0]);
                    world.setBlock(sourcePortal[0], Blocks.NETHER_PORTAL.defaultBlockState(), net.minecraft.world.level.block.Block.UPDATE_KNOWN_SHAPE | net.minecraft.world.level.block.Block.UPDATE_CLIENTS);
                    soldier.snapTo(Vec3.atBottomCenterOf(sourcePortal[0]));
                }
                case 4 -> {
                    popTotem(ctx, soldier, false, true);
                }
                case 5 -> {
                    ctx.assertTrue(server.getPlayerList().getPlayer(soldier.getUUID()) == soldier
                            && NullArmy.unitOf(soldier) == unit[0] && leader.getUUID().equals(unit[0].owner),
                            "the same body, life and owner must survive recall");
                    ctx.assertTrue(army.squadOf(name) == 1 && team.state.equals(order[0]), "squad membership and stored order must survive recall");
                    boolean atStandby = Staging.localSpectator()
                            ? soldier.isSpectator() && soldier.getY() == Staging.nextCell(leader).y
                            : soldier.getX() >= 2_000_000 && soldier.getZ() >= 2_000_000;
                    ctx.assertTrue(soldier.level() == Staging.world(world) && atStandby
                            && unit[0].command.held() && soldier.isInvulnerable() && soldier.getTags().contains(StrikeJob.DEPLOY_TAG),
                            "recall must register a frozen, invulnerable soldier at the configured standby location");
                    ctx.assertTrue(PortalFollow.exit(soldier.getUUID()) == null, "totem recall beside a portal must not be recorded as walking through that portal");
                    world.setBlockAndUpdate(sourcePortal[0], originalBlock[0]);
                    ctx.assertTrue(ItemStack.matches(soldier.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST), chestplate[0])
                            && originalStock.equals(inventoryStock(soldier))
                            && soldier.getHealth() == soldier.getMaxHealth() && soldier.getFoodData().getFoodLevel() == 20
                            && soldier.getActiveEffects().isEmpty(), "recall must restore kit, health and food and clear totem effects");
                    ctx.assertTrue(StagedBots.stagedIn(LeaderArmy.nul(), Set.of(1)).contains(name) && BotSpawning.release(server, name, world,
                            ctx.absoluteVec(new Vec3(14.5, 1, 12.5)), 0, null), "recalled soldier must redeploy by the ordinary path");
                }
                case 9 -> {
                    ctx.assertTrue(soldier.level() == world && !unit[0].command.held() && !soldier.isInvulnerable() && !soldier.isSpectator()
                            && unit[0].orderHeard != null && unit[0].orderHeard.standing().type().equals("follow"),
                            "the same soldier must read the original squad command on redeploy");
                    soldier.getInventory().clearContent();
                    soldier.setHealth(3);
                    soldier.getFoodData().setFoodLevel(4);
                    StrikePanel.open(leader);
                    tap(leader, StrikePanel.Control.RETURN_STAGE);
                    var picker = (SquadPanel) leader.containerMenu;
                    picker.clicked(SquadPanel.CLEAR, 0, ClickType.PICKUP, leader);
                    picker.clicked(PanelFixtures.squadCellIndex(picker, 1), 0, ClickType.PICKUP, leader);
                    ctx.assertTrue(picker.getSlot(SquadPanel.CONFIRM).getItem().getHoverName().getString().equals("送回待命区：1 名"),
                            "the staging return preview counts only deployed members of the selected squad");
                    picker.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, leader);
                    ctx.assertTrue(soldier.level() == Staging.world(world) && NullArmy.unitOf(soldier) == unit[0]
                            && unit[0].command.held() && army.squadOf(name) == 1 && team.state.equals(order[0]),
                            "the manual staging return preserves the unit, squad and standing order");
                    ctx.assertTrue(originalStock.equals(inventoryStock(soldier)) && soldier.getHealth() == soldier.getMaxHealth()
                            && soldier.getFoodData().getFoodLevel() == 20 && control.level() == world,
                            "only the selected squad returns with fully restored kit and vitals");
                    return true;
                }
                default -> { }
            }
            return false;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_staging_totem_nether_flight", structure = "fakesoldiers-gametest:arena", maxTicks = 650)
    public void totemRecallEndsAnActualFlightWithinTheStandbyWorld(GameTestHelper ctx) {
        // 滞留图腾在 Spoke 时期要开发者面板打开（作者 11-15「原版只有 jamato 有」）
        io.github.noncontextual.playerecho.ui.GtDev.restoreDevAbilities(java.util.Set.of("totemRecall"));
        var server = ctx.getLevel().getServer();
        // 与待命平台同一维度（0.9.7 起是末地）的空中战斗；环境 id 沿用旧名
        var standby = server.getLevel(Staging.standby());
        var original = new java.util.LinkedHashMap<BlockPos, net.minecraft.world.level.block.state.BlockState>();
        var forced = new java.util.HashSet<net.minecraft.world.level.ChunkPos>();
        Runnable cleanup = () -> {
            for (var entry : original.entrySet()) standby.setBlockAndUpdate(entry.getKey(), entry.getValue());
            for (var chunk : forced) standby.setChunkForced(chunk.x, chunk.z, false);
        };
        int[] phase = {0}, began = {0}, rockets = {0};
        var issuedKit = new io.github.noncontextual.playerecho.unit.SoldierEquipment.Loadout[1];
        Vec3[] destination = {null};
        BotUnit[] observed = {null};
        String[] life = {null};
        UnitOrders.State[] order = {null};
        run(ctx, "gt_totem_nether", (leader, tick) -> {
            try {
                ctx.assertTrue(tick < 600, "same-world recall must finish within its bounded flight window");
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    ctx.assertTrue(Staging.platform(leader) == null, "prepare the ordinary remote staging platform");
                    destination[0] = Staging.nextCell();
                    var source = destination[0].add(64, 0, 0);
                    int firstX = Math.floorDiv((int) destination[0].x - 16, 16), lastX = Math.floorDiv((int) source.x + 16, 16);
                    int firstZ = Math.floorDiv((int) source.z - 16, 16), lastZ = Math.floorDiv((int) source.z + 16, 16);
                    for (int x = firstX; x <= lastX; x++) for (int z = firstZ; z <= lastZ; z++) {
                        var chunk = new net.minecraft.world.level.ChunkPos(x, z);
                        if (!standby.getForceLoadedChunks().contains(chunk.toLong())) {
                            standby.setChunkForced(x, z, true);
                            forced.add(chunk);
                        }
                        standby.getChunk(x, z);
                    }
                    for (int x = -8; x <= 2; x++) for (int z = -3; z <= 3; z++) {
                        BlockPos at = BlockPos.containing(source).offset(x, -1, z);
                        original.put(at, standby.getBlockState(at));
                        standby.setBlockAndUpdate(at, Blocks.STONE.defaultBlockState());
                    }
                    ctx.assertTrue(leader.teleportTo(standby, destination[0].x, destination[0].y, destination[0].z, Set.of(), 90, 0, false), "place leader at the actual staging area");
                    ctx.assertTrue(GtFixtures.troop(standby, Staging.nextCell(), 0,
                            TroopFixture.SOLDIER, leader.getUUID(), true, 2), "one queued soldier keeps the live platform available");
                    ctx.assertTrue(GtFixtures.troop(standby, source, 90,
                            TroopFixture.COMMANDER, leader.getUUID(), false, 1), "spawn an existing commander in a standby-world battle position");
                    phase[0] = 1;
                    return false;
                }
                var unit = NullArmy.units().values().stream().filter(u -> leader.getUUID().equals(u.owner) && GtFixtures.defaultTroop(u, TroopFixture.COMMANDER)).findFirst().orElse(null);
                var actor = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
                if (unit == null || actor == null || actor.tickCount < 3) return false;
                if (phase[0] == 1) {
                    var inv = actor.getInventory();
                    inv.clearContent();
                    actor.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
                    inv.setItem(0, new ItemStack(Items.MACE));
                    inv.setItem(1, new ItemStack(Items.NETHERITE_SWORD));
                    inv.setItem(2, new ItemStack(Items.ELYTRA));
                    inv.setItem(3, new ItemStack(Items.FIREWORK_ROCKET, 64));
                    actor.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                    for (String atom : new String[]{"glide", "firework", "quickSwap", "armorSwap"}) unit.habits.profile().override("tier." + atom, 3);
                    unit.habits.profile().override("travel.preferFlight", 1000);unit.habits.profile().override("route.ELYTRA", 1000);
                    unit.habits.profile().override("travel.windLaunch", 0);
                    LeaderArmy.nul().squads[1].totemRecall = true;
                    var issued = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "order", "follow").at("1"));
                    ctx.assertTrue(issued.ok(), "issue an actual follow command for native flight");
                    observed[0] = unit;
                    life[0] = unit.incarnation;
                    issuedKit[0] = unit.equipment.loadout();
                    order[0] = LeaderArmy.nul().squads[1].state;
                    rockets[0] = actor.getStats().getValue(net.minecraft.stats.Stats.ITEM_USED.get(Items.FIREWORK_ROCKET));
                    phase[0] = 2;
                    began[0] = tick;
                    return false;
                }
                ctx.assertTrue(unit == observed[0] && life[0].equals(unit.incarnation) && actor.isAlive(), "flight and recall retain the same living commander");
                if (phase[0] == 2) {
                    ctx.assertTrue(tick - began[0] < 400, "the commander must enter a real native route flight before recall");
                    var lift = unit.shadow.mace.lift;
                    if (!actor.isFallFlying() || !lift.routing() || actor.getStats().getValue(net.minecraft.stats.Stats.ITEM_USED.get(Items.FIREWORK_ROCKET)) <= rockets[0]) return false;
                    ctx.assertTrue(actor.level() == standby && GlideCall.caller(unit, actor) == null, "ordinary follow flight is in the standby dimension");
                    actor.removeAllEffects();
                    actor.setAbsorptionAmount(0);
                    actor.setHealth(actor.getMaxHealth());
                    actor.invulnerableTime = 0;
                    actor.hurtServer(standby, actor.damageSources().generic(), 1000);
                    ctx.assertTrue(actor.isAlive() && actor.getHealth() == 1 && actor.getOffhandItem().isEmpty(), "a real totem must resolve the lethal damage");
                    phase[0] = 3;
                    began[0] = tick;
                    return false;
                }
                if (phase[0] == 3) {
                    ctx.assertTrue(actor.level() == standby && unit.command.held() && actor.isInvulnerable()
                            && actor.position().distanceTo(destination[0]) < 5 && !actor.isFallFlying(), "native same-world recall must arrive fully stopped at staging");
                    if (tick - began[0] < 5) return false;
                    ctx.assertTrue(issuedKit[0] != null && unit.equipment.loadout() == issuedKit[0],
                            "the same life must return with its original rolled loadout");
                    ctx.assertTrue(!unit.shadow.mace.lift.active() && !ElytraNet.active(actor), "the battle flight controller must end before redeployment");
                    ctx.assertTrue(LeaderArmy.nul().squads[1].state.equals(order[0]) && actor.getHealth() == actor.getMaxHealth(), "same-world recall retains the squad command and refills health");
                    ctx.assertTrue(BotSpawning.release(server, actor.getScoreboardName(), standby, Staging.nextCell(), 90, null), "redeploy the same commander by the ordinary path");
                    phase[0] = 4;
                    began[0] = tick;
                    return false;
                }
                ctx.assertTrue(!unit.command.held() && !actor.isInvulnerable() && actor.position().distanceTo(destination[0]) < 12,
                        "redeployment near the leader must not resume the old distant flight");
                if (tick - began[0] < 10) return false;
                ctx.assertTrue(!unit.shadow.mace.lift.active() && !actor.isFallFlying() && !ElytraNet.active(actor), "the old route must stay ended after redeployment");
                cleanup.run();
                return true;
            } catch (RuntimeException | Error failure) {
                cleanup.run();
                throw failure;
            }
        });
    }

    private static java.util.Map<net.minecraft.world.item.Item, Integer> inventoryStock(ServerPlayer soldier) {
        var stock = new java.util.HashMap<net.minecraft.world.item.Item, Integer>();
        var inv = soldier.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (!stack.isEmpty()) stock.merge(stack.getItem(), stack.getCount(), Integer::sum);
        }
        return stock;
    }

    private static void popTotem(GameTestHelper ctx, ServerPlayer soldier, boolean spare) {
        popTotem(ctx, soldier, spare, false);
    }

    private static void popTotem(GameTestHelper ctx, ServerPlayer soldier, boolean spare, boolean boxed) {
        soldier.removeAllEffects();
        soldier.setAbsorptionAmount(0);
        soldier.setHealth(soldier.getMaxHealth());
        soldier.getInventory().clearContent();
        soldier.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));
        if (spare) soldier.getInventory().setItem(17, new ItemStack(Items.TOTEM_OF_UNDYING));
        if (boxed) {
            var box = new ItemStack(Items.BLUE_SHULKER_BOX);
            box.set(DataComponents.CONTAINER, net.minecraft.world.item.component.ItemContainerContents.fromItems(List.of(new ItemStack(Items.TOTEM_OF_UNDYING))));
            soldier.getInventory().setItem(18, box);
        }
        soldier.invulnerableTime = 0;
        soldier.hurtServer(ctx.getLevel(), soldier.damageSources().generic(), 100);
        ctx.assertTrue(soldier.isAlive() && soldier.getHealth() == 1 && soldier.getOffhandItem().isEmpty(),
                "damage must consume a real totem and complete vanilla resurrection before recall");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_leader_v2_pearl", structure = "fakesoldiers-gametest:arena", maxTicks = 650)
    public void ac_leader_v2_pearl(GameTestHelper ctx) {
        int[] launched = {-1};
        double[] origin = {0, 0, 0};
        run(ctx, "gt_leader_v2_pearl", (player, tick) -> {
            var server = ctx.getLevel().getServer();
            if (tick == 3) {
                ctx.assertTrue(Staging.platform(player) == null, "prepare the configured standby site");
                for (int i = 0; i < 2; i++) ctx.assertTrue(GtFixtures.troop(GtStaging.world(player), GtStaging.cell(player), 0,
                        TroopFixture.SOLDIER, player.getUUID(), true, 3), "create pearl unit at the standby site");
            }
            if (tick < 4) return false;
            if (launched[0] < 0) {
                if (StagedBots.stagedIn(LeaderArmy.nul(), Set.of(3)).size() != 2 || NullArmy.units().values().stream().filter(u -> player.getUUID().equals(u.owner) && BrainProbe.of(u).legacy("command.held()",Boolean.class)).count() != 2) return false;
                player.getEnderChestInventory().setItem(0, new ItemStack(Items.FISHING_ROD));
                PearlRodPanel.openRods(player);
                player.containerMenu.clicked(GtFixtures.choice(player, 0), 0, ClickType.PICKUP, player);
                SquadPanel squads = (SquadPanel) player.containerMenu;
                int cell = PanelFixtures.squadCellIndex(squads, 3);
                ctx.assertTrue(cell >= 0, "staged squad must be selectable");
                squads.clicked(cell, 0, ClickType.PICKUP, player);
                var bindingPicker = squads;
                rejectWorldWrites(ctx, () -> {
                    bindingPicker.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, player);
                    ctx.assertTrue(player.containerMenu == bindingPicker && !DeploymentRod.marked(player.getEnderChestInventory().getItem(0)),
                            "failed rod binding must keep the same selection open without marking the rod");
                });
                squads.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, player);
                // 守则 7：做完动作回主面板（原来绑定成功关界面）
                ctx.assertTrue(player.containerMenu instanceof StrikePanel sp && sp.view() == StrikePanel.View.MAIN, "successful rod binding must return to the main panel");
                ItemStack rod = player.getEnderChestInventory().getItem(0);
                ctx.assertTrue(DeploymentRod.marked(rod) && rod.getMaxDamage() == 64 && rod.getDamageValue() == 60, "bound rod must have 4/64 remaining durability");
                ctx.assertTrue(rod.getHoverName().getString().equals("Ender Pearl Orbital") && LoreAsserts.raw(rod).lines().stream().anyMatch(line -> line.getString().contains("绑定 编队 3")), "bound item must name its squad (v2 binds squad numbers, pearl_crew §2)");
                ctx.assertTrue(rod.get(DataComponents.CUSTOM_NAME).getStyle().applyTo(net.minecraft.network.chat.Style.EMPTY.withItalic(true)).isItalic(), "bound orbital name keeps vanilla custom-name italics (story rod, owner 11-05)");
                PearlRodPanel.openRods(player);
                player.containerMenu.clicked(GtFixtures.choice(player, 0), 0, ClickType.PICKUP, player);
                ctx.assertTrue(DeploymentRod.binding(player.getEnderChestInventory().getItem(0)).isEmpty() && player.getEnderChestInventory().getItem(0).getDamageValue() == 0, "unbind must restore original rod durability and release reservation");
                // 解绑也是做完一件事 → 主面板（守则 7）；重新进选竿页再绑
                ctx.assertTrue(player.containerMenu instanceof StrikePanel, "unbind returns to the main panel");
                PearlRodPanel.openRods(player);
                player.containerMenu.clicked(GtFixtures.choice(player, 0), 0, ClickType.PICKUP, player);
                squads = (SquadPanel) player.containerMenu;
                // 守则 5（panel_rules.md §5）：选编队页预选这种任务上次确认的选择，再点编队 3 就是取消，这里直接确认
                ctx.assertTrue(SquadPanel.ui(player).squads.equals(Set.of(3)), "the pearl picker preselects the last confirmed squads (panel_rules §5)");
                squads.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, player);
                rod = player.getEnderChestInventory().getItem(0);
                // v2 绑定只记编队号、绑定时不占兵（pearl_crew §2，作者 11-06 裁决 2），发射时才取兵
                ctx.assertTrue(StrikeJob.deployableCount(server) == 2, "a v2 binding must not reserve its squad before launch");
                String id = DeploymentRod.binding(rod);
                var bound = WorldState.root().getAsJsonObject("pearlDeployment").getAsJsonObject(id);
                ctx.assertTrue(PearlRecord.v2(bound) && !bound.has("members") && PearlRecord.squads(bound).equals(java.util.List.of(3)), "binding stores the squad number, not a roster");
                ItemStack encoded = ItemStack.CODEC.parse(Kits.ops(server), ItemStack.CODEC.encodeStart(Kits.ops(server), rod).getOrThrow()).getOrThrow();
                ctx.assertTrue(DeploymentRod.binding(encoded).equals(id), "4/64 binding must survive item save codec");
                ItemStack saved = rod.copy();
                KitIssue.apply(player, Kits.builtinDefault(server, "person:SpokeIsHere.null_leader"), Kits.builtinEnder(server, "person:SpokeIsHere.null_leader"));
                // generation_1206 G3.2：领 kit 只留信物，绑定了投送的竿也清掉；后面用领 kit 前那根的副本接着验投送
                boolean left = false;
                for (net.minecraft.world.Container holder : java.util.List.<net.minecraft.world.Container>of(player.getEnderChestInventory(), player.getInventory()))
                    for (int k = 0; k < holder.getContainerSize(); k++) left |= id.equals(DeploymentRod.binding(holder.getItem(k)));
                ctx.assertTrue(!left, "claiming another kit clears the bound rod too");
                rod = saved;
                player.closeContainer();
                player.getInventory().setItem(9, player.getOffhandItem().copy());
                player.setItemInHand(InteractionHand.MAIN_HAND, rod);
                player.setXRot(-90);
                PearlDeployment.use(player, rod);
                ctx.assertTrue(!rod.isEmpty(), "air target must not consume rod");
                NullStrike.settings(player).deploy = StrikeSettings.Deploy.SURGE;

                player.setYRot(0); player.setXRot(55);
                ItemStack attempted = rod;
                rejectWorldWrites(ctx, () -> {
                    PearlDeployment.use(player, attempted);
                    ctx.assertTrue(!attempted.isEmpty() && PearlDeployment.inFlight() == 0, "failed durable commit must not consume rod or emit pearls");
                    ctx.assertTrue(NullArmy.units().values().stream().filter(u -> player.getUUID().equals(u.owner)).allMatch(u -> server.getPlayerList().getPlayer(u.id).getEnderPearls().isEmpty()), "failed save must not register unspawned pearls with fake-player owners");
                });
                ctx.assertTrue(WorldState.save(), "restore writable isolated test document");
                PearlDeployment.use(player, rod);
                ctx.assertTrue(rod.isEmpty(), "successful commit must consume the one-use rod");
                var record = WorldState.root().getAsJsonObject("pearlDeployment").getAsJsonObject(id);
                for (var member : PearlRecord.members(record)) {
                    var pearl = ctx.getLevel().getEntity(java.util.UUID.fromString(PearlRecord.text(member, "pearl")));
                    var expected = new Vec3(member.get("vx").getAsDouble(), PearlRecord.vertical(member), member.get("vz").getAsDouble());
                    // 作者 11-07「全部用他的」：Elenisil pearl_orbital 的随机偏航 + 200:50:25 三档俯角，TNT 推力 0.9375 格/tick（PearlScatter）
                    ctx.assertTrue(pearl != null && pearl.getDeltaMovement().subtract(expected).length() < 1e-8 && expected.y < 0
                            && Math.abs(expected.length() - PearlScatter.SPEED) < 1e-8, "actual pearl must use the persisted Null-Technology burst velocity");
                }
                origin[0] = record.get("x").getAsDouble(); origin[1] = record.get("y").getAsDouble(); origin[2] = record.get("z").getAsDouble();
                ctx.assertTrue(Math.abs(origin[1] - (player.pick(128, 1, false) instanceof net.minecraft.world.phys.BlockHitResult hit ? hit.getBlockPos().getY() + 1 + SkyDrop.HEIGHT : 0)) < 1e-6,
                        "launch point stays 32 blocks above the target (owner: 32 格不变)");
                int[] bands = new int[3];
                var rng = new java.util.Random(5);
                for (int i = 0; i < 100; i++) {
                    var v = PearlDeployment.velocity(i, 100, rng::nextInt);
                    ctx.assertTrue(v.y < 0 && Math.abs(v.length() - PearlScatter.SPEED) < 1e-8, "every pearl leaves downward at the TNT push speed");
                    bands[PearlScatter.band(i, 100)]++;
                }
                ctx.assertTrue(bands[0] == 73 && bands[1] == 18 && bands[2] == 9, "100 pearls split 200:50:25 = 73/18/9: " + java.util.Arrays.toString(bands));
                player.setItemInHand(InteractionHand.MAIN_HAND, encoded);
                PearlDeployment.use(player, encoded);
                ctx.assertTrue(!encoded.isEmpty(), "copied spent rod must not consume or replay");
                launched[0] = tick;
                return false;
            }
            if (tick - launched[0] < 100) return false;
            long held = NullArmy.units().values().stream().filter(u -> player.getUUID().equals(u.owner) && BrainProbe.of(u).legacy("command.held()",Boolean.class)).count();
            ctx.assertTrue(NullArmy.units().values().stream().filter(u -> player.getUUID().equals(u.owner)).allMatch(u -> server.getPlayerList().getPlayer(u.id).level() == ctx.getLevel()), "real pearl must put both staged owners in the target dimension");
            ctx.assertTrue(held == 0 && PearlDeployment.inFlight() == 0, "real pearls must land and release both staged soldiers; held=" + held + " flights=" + PearlDeployment.inFlight());
            // 32 格高、推力 0.9375、珍珠阻力 0.99 / 重力 0.03：最浅的 50° 档落点约 26 格（design/pearl_crew.md §7）
            for (var u : NullArmy.units().values()) if (player.getUUID().equals(u.owner)) {
                var p = server.getPlayerList().getPlayer(u.id);
                double r = Math.hypot(p.getX() - origin[0], p.getZ() - origin[2]);
                ctx.assertTrue(r <= 30 && p.getY() < origin[1] - 20, "pearl lands scattered within the expected radius below the launch point, r=" + r + " y=" + p.getY());
            }
            SoldierGameTests.log("AC-PEARL-DEPLOY: 4/64 orbital rod, Null-Technology burst velocities, air rejection, one-use replay guard, two real pearl landings passed");
            return true;
        });
    }
    private static net.minecraft.world.entity.animal.fish.Salmon releaseSalmon(GameTestHelper ctx, ServerPlayer player, ItemStack bucket, net.minecraft.core.BlockPos relative) {
        var at = ctx.absolutePos(relative);
        var area = new net.minecraft.world.phys.AABB(at).inflate(2);
        var before = ctx.getLevel().getEntitiesOfClass(net.minecraft.world.entity.animal.fish.Salmon.class, area, f -> true).stream().map(f -> f.getUUID()).collect(java.util.stream.Collectors.toSet());
        ((net.minecraft.world.item.MobBucketItem) bucket.getItem()).checkExtraContent(player, ctx.getLevel(), bucket, at);
        var spawned = ctx.getLevel().getEntitiesOfClass(net.minecraft.world.entity.animal.fish.Salmon.class, area, f -> !before.contains(f.getUUID()));
        ctx.assertTrue(spawned.size() == 1, "vanilla bucket must spawn exactly one salmon");
        return spawned.get(0);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_leader_v2_fish", structure = "fakesoldiers-gametest:arena", maxTicks = 650)
    public void ac_leader_v2_fish(GameTestHelper ctx) {
        net.minecraft.world.entity.animal.fish.AbstractFish[] fish = new net.minecraft.world.entity.animal.fish.AbstractFish[3];
        run(ctx, "gt_leader_v2_fish", (player, tick) -> {
            if (tick == 3) {
                var kit = Kits.builtinDefault(ctx.getLevel().getServer(), "person:SpokeIsHere.null_leader");
                var ender = Kits.builtinEnder(ctx.getLevel().getServer(), "person:SpokeIsHere.null_leader");
                // OR1126 H4
                ItemStack orbital = KitFind.first(kit, s -> DeploymentRod.marked(s) && s.get(DataComponents.CUSTOM_NAME) != null);
                ItemStack horn = KitFind.first(kit, SpokeSupplies::markedHorn);
                ItemStack box = KitFind.first(kit, s -> s.is(Items.BLACK_SHULKER_BOX));
                ctx.assertTrue(orbital.is(Items.FISHING_ROD) && horn.get(DataComponents.INSTRUMENT) != null, "new Spoke items missing: " + kit);
                ctx.assertTrue(orbital.getMaxDamage() == 64 && orbital.getDamageValue() == 60
                        && orbital.getHoverName().getString().equals("Ender Pearl Orbital")
                        && orbital.get(DataComponents.CUSTOM_NAME).getStyle().applyTo(net.minecraft.network.chat.Style.EMPTY.withItalic(true)).isItalic(), "default orbital must show 4/64 and an italic story name (owner 11-05)");
                ctx.assertTrue(ender != null && !box.isEmpty(), "inventory supplies missing");
                var supplies = box.get(DataComponents.CONTAINER).stream().toList();
                ctx.assertTrue(supplies.get(0).is(Items.ENDER_CHEST) && supplies.get(0).getCount() == 16, "ender chest supply must move inside inventory box");
                for (int i = 1; i <= 8; i++) ctx.assertTrue(supplies.get(i).is(Items.FISHING_ROD)
                        && supplies.get(i).getMaxDamage() == 64 && supplies.get(i).getDamageValue() == 60
                        && DeploymentRod.binding(supplies.get(i)).isEmpty()
                        && !supplies.get(i).get(DataComponents.CUSTOM_NAME).getStyle().isItalic(), "each spare rod must be fresh, 4/64 durability and unbound without italic names");
                ctx.assertTrue(supplies.stream().filter(i -> !i.isEmpty()).count() == 25 && ender.get(4).isEmpty(), "boxed supplies must not duplicate or overflow");
                ctx.assertTrue(horn.get(DataComponents.INSTRUMENT).unwrap(ctx.getLevel().registryAccess()).orElseThrow()
                        .is(net.minecraft.world.item.Instruments.DREAM_GOAT_HORN), "Spoke horn must explicitly use Dream rather than inherited default instrument");
                ItemStack bucket = SpokeSupplies.fish();
                for (ItemStack special : new ItemStack[]{orbital.copy(), horn.copy(), bucket.copy()}) {
                    // OR1126 H4
                    SpecialItemText.refresh(player, special);
                    var lore = LoreAsserts.raw(special);
                    ctx.assertTrue(lore != null && !lore.lines().isEmpty(), "special item must explain actual operation: " + special);
                    ctx.assertTrue(lore.lines().stream().map(net.minecraft.network.chat.Component::getString).distinct().count() == lore.lines().size(), "special item lore must not duplicate lines");
                }
                ctx.assertTrue(bucket.get(DataComponents.CUSTOM_NAME) == null, "fish bucket must keep vanilla name");
                fish[0] = releaseSalmon(ctx, player, bucket, new net.minecraft.core.BlockPos(5, 1, 5));
                fish[1] = ctx.spawn(net.minecraft.world.entity.EntityType.SALMON, new Vec3(7.5, 1, 5.5));
                ctx.assertTrue(((net.minecraft.world.entity.animal.fish.Salmon) fish[0]).getVariant() == net.minecraft.world.entity.animal.fish.Salmon.Variant.MEDIUM, "real bucket release must produce normal medium salmon");
                fish[0].setNoAi(true); fish[1].setNoAi(true);
                fish[0].setAirSupply(1); fish[1].setAirSupply(1);
                ItemStack collected = new ItemStack(Items.SALMON_BUCKET);
                fish[0].saveToBucketTag(collected);
                ctx.assertTrue(collected.get(DataComponents.SALMON_SIZE) == net.minecraft.world.entity.animal.fish.Salmon.Variant.MEDIUM, "re-bucketing must preserve size component");
                fish[2] = releaseSalmon(ctx, player, collected, new net.minecraft.core.BlockPos(9, 1, 5));
                fish[2].setNoAi(true); fish[2].setAirSupply(1);
                var savedFish = net.minecraft.world.level.storage.TagValueOutput.createWithContext(net.minecraft.util.ProblemReporter.DISCARDING, ctx.getLevel().registryAccess());
                fish[2].saveWithoutId(savedFish);
                fish[2].removeTag(SpokeSupplies.DRY_FISH);
                fish[2].load(net.minecraft.world.level.storage.TagValueInput.create(net.minecraft.util.ProblemReporter.DISCARDING, ctx.getLevel().registryAccess(), savedFish.buildResult()));
                ctx.assertTrue(fish[2].getTags().contains(SpokeSupplies.DRY_FISH), "entity save/read must restore fish protection");
                ctx.assertTrue(((net.minecraft.world.entity.animal.fish.Salmon) fish[2]).getVariant() == net.minecraft.world.entity.animal.fish.Salmon.Variant.MEDIUM, "re-release and entity save/read must preserve medium size");
                ctx.assertTrue(LoreAsserts.raw(collected) != null && collected.get(DataComponents.CUSTOM_NAME) == null && fish[2].getTags().contains(SpokeSupplies.DRY_FISH), "bucket roundtrip must preserve protection without renaming");
            }
            if (tick == 100) {
                ctx.assertTrue(fish[0].isAlive() && fish[2].isAlive() && !fish[1].isAlive(), "only marked fish may survive dry land");
                fish[0].hurtServer(ctx.getLevel(), player.damageSources().playerAttack(player), 1);
                ctx.assertTrue(fish[0].getHealth() == fish[0].getMaxHealth(), "marked special fish must reject normal weapon damage");
            }
            if (tick < 140) return false;
            fish[0].hurtServer(ctx.getLevel(), player.damageSources().playerAttack(player), 20);
            ctx.assertTrue(fish[0].isAlive() && fish[2].isAlive() && fish[0].getHealth() == fish[0].getMaxHealth(), "normal lethal weapon damage must not kill either marked fish");
            var ordinary = ctx.spawn(net.minecraft.world.entity.EntityType.SALMON, new Vec3(7.5, 1, 5.5));
            ordinary.hurtServer(ctx.getLevel(), player.damageSources().playerAttack(player), 20);
            ctx.assertTrue(!ordinary.isAlive(), "ordinary unmarked fish must remain killable by the same weapon source");
            ordinary.discard();
            for (var f : fish) f.discard();
            SoldierGameTests.log("AC-SPOKE-FISH: unnamed medium salmon, marked-only dry/weapon immunity, native bucket/entity roundtrip and ordinary lethal weapon control passed");
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_leader_v2_fill", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void ac_leader_v2_fill(GameTestHelper ctx) {
        var pending = new java.util.HashSet<String>();
        var target = Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 2);
        run(ctx, "gt_leader_v2_fill", (player, tick) -> {
            var server = ctx.getLevel().getServer();
            var army = LeaderArmy.nul();
            if (tick == 3) {
                army.squads[1].template = new Squad.Binding(player.getUUID(), new SquadTemplates.Template("补齐", List.of(target)));
                for (int i = 0; i < 3; i++) ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(12.5 + i, 1, 12.5)), 0,
                        TroopFixture.SOLDIER, player.getUUID(), true, Squad.POOL_SOLDIER), "create pending pool");
                for (var member : NullArmy.summonMembers(army, null).values())
                    if (member.squad() == Squad.POOL_SOLDIER && member.staged()) pending.add(member.life());
                ctx.assertTrue(pending.size() == 3, "three distinct pool lives before preview");
                GenerationDraft.prepare(player, LeaderArmy.nul(), NullStrike.settings(player), 1);
            NullStrike.saveSettings(player);
                var settings = NullStrike.settings(player);
                ctx.assertTrue(settings.count(TroopFixture.SOLDIER.bot) == 0 && GenerationDraft.availableTransfers(player, LeaderArmy.nul(), settings) == 2, "pending idle soldiers cover shortage without new generation");
                GenerationDraft.prepare(player, LeaderArmy.nul(), NullStrike.settings(player), 1);
            NullStrike.saveSettings(player);
                ctx.assertTrue(settings.count(TroopFixture.SOLDIER.bot) == 0 && army.members.values().stream().noneMatch(n -> n == 1), "repeated fill must neither accumulate nor assign");
                String result = GenerationDraft.execute(player, LeaderArmy.nul(), settings, settings).text();
                ctx.assertTrue(result.startsWith("已调入 2 名") && settings.fillScope == -1, "commit must retarget two pending soldiers and consume draft: " + result);
            }
            if (tick < 4 || NullArmy.units().values().stream().filter(u -> player.getUUID().equals(u.owner)).count() != 3) return false;
            var assigned = NullArmy.summonMembers(army, null).values().stream().filter(m -> m.squad() == 1).toList();
            var transferred = assigned.stream().map(m -> m.life()).collect(java.util.stream.Collectors.toSet());
            ctx.assertTrue(assigned.size() == 2 && transferred.size() == 2 && pending.containsAll(transferred)
                    && assigned.stream().allMatch(m -> m.placement().matches(target, target.bot(), player.getUUID(), false)),
                    "the target row receives two different original pool lives");
            GenerationDraft.prepare(player, LeaderArmy.nul(), NullStrike.settings(player), 1);
            NullStrike.saveSettings(player);
            army.squads[1].template = new Squad.Binding(player.getUUID(), new SquadTemplates.Template("变化", java.util.List.of(Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 3))));
            ctx.assertTrue(GenerationDraft.execute(player, LeaderArmy.nul(), NullStrike.settings(player), NullStrike.settings(player)).text().contains("范围已变化"), "changed template must reject old fill plan");
            Dismissal.withdraw(server, LeaderArmy.nul(), Set.of(1));
            ctx.assertTrue(NullArmy.summonMembers(army, null).values().stream().anyMatch(m -> pending.contains(m.life()) && !transferred.contains(m.life()) && m.squad() == Squad.POOL_SOLDIER),
                    "the unselected life remains in the pool");
            ctx.assertTrue(NullArmy.units().values().stream().filter(u -> player.getUUID().equals(u.owner)).count() == 1 && army.squads[1].template != null, "withdraw only selected squad and preserve template");
            SoldierGameTests.log("AC-UI-FILL-1: repeat fill, pending transfers, explicit commit, template mutation rejection and subset withdrawal passed");
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_leader_v2_gestures", structure = "fakesoldiers-gametest:arena", maxTicks = 350)
    public void ac_leader_v2_gestures(GameTestHelper ctx) {
        net.minecraft.world.entity.npc.villager.Villager[] target = {null};
        run(ctx, "gt_leader_v2_hand", (player, tick) -> {
            if (tick == 3) {
                target[0] = ctx.spawn(net.minecraft.world.entity.EntityType.VILLAGER, new Vec3(14.5, 1, 14.5));
                target[0].setNoAi(true);
                GtEvents.logging = true; GtEvents.LOG.clear();
                LeaderClick.attackEntity(player, target[0]);
                ctx.assertTrue(GtEvents.LOG.isEmpty() && !LeaderArmy.nul().attacking(target[0].getUUID()), "ordinary left click must not attack");
                // 面板不再有「攻击」格（stance_v3 §2：交战姿态 · 首要目标取代）；只有显式进入的选目标状态才把左键当攻击，这里直接进入、只给士兵池
                LeaderClick.beginPick(player, "entity", "attack", StrikePanel.FACTION, Squad.token(LeaderArmy.ROOT_KEYED, Squad.POOL_SOLDIER), Squad.poolName(Squad.POOL_SOLDIER), java.util.List.of());
                ctx.assertTrue(OrderFixtures.pick(player) != null, "explicit target selection must be armed");
            }
            if (tick == 10) {
                GtEvents.LOG.clear();
                LeaderClick.attackEntity(player, target[0]);
                LeaderClick.attackEntity(player, target[0]);
                ctx.assertTrue(OrderFixtures.pick(player) == null && GtEvents.LOG.size() == 1, "one gesture must issue once and end attack selection");
            }
            if (tick < 17) return false;
            LeaderClick.attackEntity(player, target[0]);
            ctx.assertTrue(GtEvents.LOG.size() == 1, "next ordinary left click must not reuse previous attack group");
            player.setShiftKeyDown(true);
            StrikeInteractions.onUseItem(player, ctx.getLevel(), InteractionHand.MAIN_HAND);
            ctx.assertTrue(player.containerMenu instanceof StrikePanel, "sneak right click must open leader panel");
            player.setShiftKeyDown(false);
            GtEvents.logging = false;
            target[0].discard();
            SoldierGameTests.log("AC-LEADER-TOTEM-1: no implicit attack, explicit squad pick, one-shot multi-packet target and sneak right menu passed");
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_leader_v2_cancel", structure = "fakesoldiers-gametest:arena", maxTicks = 350)
    public void ac_leader_v2_cancel(GameTestHelper ctx) {
        String[] cancelled = {null};
        run(ctx, "gt_leader_v2_cancel", (player, tick) -> {
            var server = ctx.getLevel().getServer();
            if (tick == 3) {
                ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(13.5, 1, 12.5)), 0,
                        TroopFixture.SOLDIER, player.getUUID(), true, 2), "create pending cancellation fixture");
                cancelled[0] = BotSpawning.lastSpawned;
                SquadPanel.openPick(player, new SquadPanel.Pending("withdraw", "", "遣散"));
                var picker = (SquadPanel) player.containerMenu;
                picker.clicked(PanelFixtures.squadCellIndex(picker, 2), 0, ClickType.PICKUP, player);
                ctx.assertTrue(picker.getSlot(SquadPanel.CONFIRM).getItem().getHoverName().getString().equals(PanelFlow.withdraw(1)), "confirmation count must include pending joins: "
                        + picker.getSlot(SquadPanel.CONFIRM).getItem().getHoverName().getString());
                player.closeContainer();
                Dismissal.withdraw(server, LeaderArmy.nul(), Set.of(2));
            }
            if (tick < 35) return false;
            ctx.assertTrue(!NullArmy.present(cancelled[0]) && server.getPlayerList().getPlayerByName(cancelled[0]) == null, "cancelled pre-join must not appear later as unmanaged fake player");
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_leader_v2_centre", structure = "fakesoldiers-gametest:arena", maxTicks = 350)
    public void ac_leader_v2_centre(GameTestHelper ctx) {
        String targetName = "gt_gate_player";
        int[] phase = {0};
        run(ctx, "gt_leader_v2_ctr", (player, tick) -> {
            var server = ctx.getLevel().getServer();
            if (tick == 3) CritFixGameTests.spawn(ctx, targetName, new Vec3(25.5, 1, 25.5), 0);
            if (tick < 8) return false;
            var target = server.getPlayerList().getPlayerByName(targetName);
            if (phase[0] == 0) {
                if (target == null) return false;
                var result = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(player), LeaderDispatcher.Action.of("null", "faction", "gate", "centre", "player", target.getStringUUID()));
                ctx.assertTrue(result.ok(), "player centre selection failed: " + result.text());
                ctx.assertTrue(!LeaderArmy.nul().attacking(target.getUUID()), "centre selection must not issue an attack");
                var dummy = ctx.spawn(net.minecraft.world.entity.EntityType.VILLAGER, new Vec3(5.5, 1, 5.5));
                LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(player), LeaderDispatcher.Action.of("null", "order", "attack", dummy.getStringUUID()).at("0s"));
                ArmyGates.start(player);
                var job = NullStrike.job;
                ctx.assertTrue(job != null && job.world == target.level() && job.x == target.getBlockX() && job.z == target.getBlockZ(), "attack must not override explicit player centre");
                int x = job.x;
                target.teleportTo(target.getX() + 8, target.getY(), target.getZ());
                ctx.assertTrue(job.x == x, "active gate must retain initial centre snapshot");
                DeploymentFixtures.abort(); dummy.discard();
                CritFixGameTests.kill(ctx, targetName);
                phase[0] = 1;
                return false;
            }
            if (target != null) return false;
            ctx.assertTrue(NullStrike.targetLabel(server, NullStrike.settings(player)).contains("离线") && ArmyGates.start(player).contains("不在线") && NullStrike.job == null, "offline centre must refuse without falling back to self");
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_leader_v2_cap", structure = "fakesoldiers-gametest:arena", maxTicks = 350)
    public void ac_leader_v2_cap(GameTestHelper ctx) {
        run(ctx, "gt_leader_v2_cap", (player, tick) -> {
            if (tick < 3) return false;
            int cap = UnitCap.get();
            try {
                UnitCap.set(1);
                var settings = NullStrike.settings(player);
                settings.setCount(TroopFixture.SOLDIER.bot, 2);
                String result = GenerationDraft.stage(player);
                // 服务端不加载语言文件：按产品代码的回退文本比（translatable 不带回退时 getString 是键名，永远对不上）
                String shortage = io.github.noncontextual.playerecho.army.Players.bot(player.getUUID(), TroopFixture.SOLDIER.bot).name() + " 未新增 1 名（NULL 上限 1 已满）";
                ctx.assertTrue(!result.contains("preset:"), "the shortage note names the Bot, not its reference: " + result);
                ctx.assertTrue(NullArmy.count() == 1 && settings.count(TroopFixture.SOLDIER.bot) == 2 && result.contains(shortage), "partial generation must keep the setup and report shortage: " + result);
                settings.setCount(TroopFixture.SOLDIER.bot, 2);
                NullStrike.saveSettings(player);
                GenerationDraft.stage(player);
                ctx.assertTrue(settings.count(TroopFixture.SOLDIER.bot) == 2 && NullArmy.count() == 1, "zero effect must retain draft without over-spawning");
                ctx.assertTrue(StrikeStore.read(WorldState.root(), player.getUUID(), ContentRegistry.NULL).count(TroopFixture.SOLDIER.bot) == 2, "a new edited draft with zero effect must remain persisted for retry");
            } finally { UnitCap.set(cap); }
            return true;
        });
    }

    /** Owner 11-07: a confirmed generation keeps its counts for the next one and returns to the main panel; one that adds nobody stays put. */
    @GameTest(environment = "fakesoldiers-gametest:ac_generation_keep", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void generationKeepsSetupAndReturnsToMain(GameTestHelper ctx) {
        run(ctx, "gt_gen_keep", (player, tick) -> {
            if (tick < 3) return false;
            int cap = UnitCap.get();
            try {
                var settings = NullStrike.settings(player);
                StrikePanel.open(player);
                edit(player, StrikePanel.Control.STAGE);
                tap(player, StrikePanel.Control.SOLDIERS);
                tap(player, StrikePanel.Control.SOLDIERS);
                tap(player, StrikePanel.Control.GENERALS);
                // 守则 3：生成页只改草稿，确认生成时才写成本次数量
                var draft = StrikeDrafts.draftSettings(player);
                ctx.assertTrue(draft.count(TroopFixture.SOLDIER.bot) == 2 && draft.count(TroopFixture.GENERAL.bot) == 1 && GenerationDraft.requested(draft) == 3 && GenerationDraft.requested(settings) == 0, "real clicks must set the draft counts only");
                int before = NullArmy.count();
                int preset = StrikePanel.GEN_PRESET_ROW;
                var generation = (StrikePanel) player.containerMenu;
                generation.clicked(preset, 1, ClickType.PICKUP, player);
                var savedPreset = PanelPresets.read(player.getUUID(), "null", "generation", 1);
                ctx.assertTrue(savedPreset != null && StrikeStore.fromJson(savedPreset).count(TroopFixture.SOLDIER.bot) == 2 && !savedPreset.has("fillTargets")
                        && !savedPreset.has("fillScope") && GenerationDraft.requested(settings) == 0 && NullArmy.count() == before,
                        "right click stores only the generation preset and does not act or overwrite the shortcut");
                tap(player, StrikePanel.Control.CLEAR_GENERATION);
                var presetLore = LoreAsserts.raw(generation.getSlot(preset).getItem()).lines().stream().map(net.minecraft.network.chat.Component::getString).toList();
                // 守则 16（OR1126 H1）
                ctx.assertTrue(LoreAsserts.hasKv(presetLore, "已保存数量", "3 名") && LoreAsserts.hasKv(presetLore, io.github.noncontextual.playerecho.army.Players.bot(player.getUUID(), TroopFixture.SOLDIER.bot).name(), "2 名") && LoreAsserts.hasKv(presetLore, io.github.noncontextual.playerecho.army.Players.bot(player.getUUID(), TroopFixture.GENERAL.bot).name(), "1 名")
                        && LoreAsserts.hasLeft(presetLore, "载入，自由新增") && LoreAsserts.hasRight(presetLore, "保存本页数量和人物") && LoreAsserts.actionsLast(presetLore)
                        && LoreAsserts.actions(presetLore).size() == 2,
                        "preset hover must describe the saved roster after clearing the live draft: " + presetLore);
                generation.clicked(preset, 0, ClickType.PICKUP, player);
                var title = generation.getSlot(preset).getItem().getHoverName();
                ctx.assertTrue(title.getString().equals("✔ 预设 1") && TextColor.fromLegacyFormat(ChatFormatting.GREEN).equals(title.getStyle().getColor())
                        && GenerationDraft.requested(draft) == 3 && GenerationDraft.requested(settings) == 0 && NullArmy.count() == before
                        && generation.getSlot(PanelClick.CONFIRM).getItem().getHoverName().getString().equals("生成 3 名"),
                        "left click reloads the draft and updates the real generation confirmation");
                tap(player, StrikePanel.Control.STAGE_RUN);
                ctx.assertTrue(NullArmy.count() == before + 3 && ((StrikePanel) player.containerMenu).view() == StrikePanel.View.MAIN,
                        "successful generation must return to the main panel: count=" + NullArmy.count() + " view=" + ((StrikePanel) player.containerMenu).view());
                var saved = StrikeStore.read(WorldState.root(), player.getUUID(), ContentRegistry.NULL);
                ctx.assertTrue(settings.count(TroopFixture.SOLDIER.bot) == 2 && settings.count(TroopFixture.GENERAL.bot) == 1 && saved.count(TroopFixture.SOLDIER.bot) == 2 && saved.count(TroopFixture.GENERAL.bot) == 1, "the setup must stay, in memory and saved");
                edit(player, StrikePanel.Control.STAGE);
                StrikePanel page = (StrikePanel) player.containerMenu;
                ctx.assertTrue(page.view() == StrikePanel.View.ARMY
                        && LoreAsserts.hasKv(LoreAsserts.lines(page.getSlot(PanelFixtures.slot(StrikePanel.View.ARMY, StrikePanel.Control.SOLDIERS)).getItem()), "当前", "2 名"),
                        "reopened generation page must show the kept counts: " + LoreAsserts.lines(page.getSlot(PanelFixtures.slot(StrikePanel.View.ARMY, StrikePanel.Control.SOLDIERS)).getItem()));
                UnitCap.set(NullArmy.count());
                tap(player, StrikePanel.Control.STAGE_RUN);
                ctx.assertTrue(((StrikePanel) player.containerMenu).view() == StrikePanel.View.ARMY && NullArmy.count() == before + 3
                        && settings.count(TroopFixture.SOLDIER.bot) == 2 && settings.count(TroopFixture.GENERAL.bot) == 1, "a generation that adds nobody must stay on the page with its input");
            } finally { UnitCap.set(cap); }
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_leader_v2_gate_recovery", structure = "fakesoldiers-gametest:arena_open", maxTicks = 600)
    public void ac_leader_v2_gate_recovery(GameTestHelper ctx) {
        SoldierGameTests.arena(ctx, 12);
        var ownedChunk = new net.minecraft.world.level.ChunkPos(ctx.absolutePos(new net.minecraft.core.BlockPos(1024, 1, 1024)));
        var userChunk = new net.minecraft.world.level.ChunkPos(ctx.absolutePos(new net.minecraft.core.BlockPos(1056, 1, 1024)));
        run(ctx, "gt_gate_recovery", (player, tick) -> {
            if (tick == 3) {
                // Earlier gate tests leave closed records that only a later world save retires (GateJournal.register); a short run may have had no save yet.
                // Retire them the way a flushing save would, so this test counts only its own gate blocks.
                GateJournal.retireClosed(true);
                ctx.assertTrue(WorldState.root().getAsJsonObject(GateJournal.KEY) == null || WorldState.root().getAsJsonObject(GateJournal.KEY).size() == 0,
                        "no live gate may own journal records before this test: " + WorldState.root().get(GateJournal.KEY));
                ctx.assertTrue(!ctx.getLevel().getForceLoadedChunks().contains(ownedChunk.toLong()) && !ctx.getLevel().getForceLoadedChunks().contains(userChunk.toLong()), "far chunks must be outside GameTest force-load region");
                ctx.getLevel().setChunkForced(userChunk.x, userChunk.z, true);
                ctx.assertTrue(GateJournal.prepareChunks(ctx.getLevel(), List.of(ownedChunk, userChunk)), "record new ticket ownership");
                ctx.getLevel().setChunkForced(ownedChunk.x, ownedChunk.z, true);
                StrikeSettings settings = new StrikeSettings(); settings.gates = 2; settings.interval = 1;
                io.github.noncontextual.playerecho.deploy.GtGates.current(StrikeJob.create(ctx.getLevel(), ctx.absolutePos(new net.minecraft.core.BlockPos(40, 1, 44)), settings, player.getUUID(), null, "recovery", io.github.noncontextual.playerecho.brain.core.Rng.seeded(5412)));
            }
            if (tick < 4 || NullStrike.job == null || !NullStrike.job.all) return false;
            StrikeJob active = NullStrike.job;
            ctx.assertTrue(active.opened == 2, "actual gates must open before recovery");
            com.google.gson.JsonObject records;
            try {
                records = WorldState.read(ctx.getLevel().getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)).getAsJsonObject(GateJournal.KEY);
            } catch (java.io.IOException failure) { throw new java.io.UncheckedIOException(failure); }
            // 存档在后台写：给它几 tick 落盘
            if (tick < 40 && !WorldState.root().getAsJsonObject(GateJournal.KEY).equals(records)) return false;
            ctx.assertTrue(records.equals(WorldState.root().getAsJsonObject(GateJournal.KEY)), "actual disk journal must contain every placed gate block");
            int total = records.size();
            ctx.assertTrue(WorldState.root().getAsJsonObject(GateJournal.CHUNKS).size() > 0, "owned forced chunks must be journaled before acquisition");
            ctx.assertTrue(total >= 40, "every actual placed block must have a durable record");
            var first = records.entrySet().iterator().next().getValue().getAsJsonObject();
            var changed = net.minecraft.core.BlockPos.of(first.get("position").getAsLong());
            ctx.getLevel().setBlock(changed, net.minecraft.world.level.block.Blocks.DIAMOND_BLOCK.defaultBlockState(), net.minecraft.world.level.block.Block.UPDATE_CLIENTS | net.minecraft.world.level.block.Block.UPDATE_KNOWN_SHAPE);
            WorldState.root().add(GateJournal.KEY, records);
            io.github.noncontextual.playerecho.deploy.GtGates.current(null); // A reload has no live runtime skill to resume.
            try {
                var result = GateJournal.recover(ctx.getLevel().getServer());
                ctx.assertTrue(result.restored() == total - 1 && result.preserved() == 1 && result.invalid() == 0, "recovery must restore only unmodified gate blocks: " + result);
                ctx.assertTrue(ctx.getLevel().getBlockState(changed).is(net.minecraft.world.level.block.Blocks.DIAMOND_BLOCK), "player modification must survive recovery");
                ctx.assertTrue(WorldState.root().getAsJsonObject(GateJournal.KEY).size() == 0, "reconciled records must be removed");
                ctx.assertTrue(WorldState.root().getAsJsonObject(GateJournal.CHUNKS).size() == 0, "owned force-load records must be retired after release");
                ctx.assertTrue(!ctx.getLevel().getForceLoadedChunks().contains(ownedChunk.toLong()) && ctx.getLevel().getForceLoadedChunks().contains(userChunk.toLong()), "recovery must release its own ticket and preserve pre-existing user ticket");
                ctx.assertTrue(GateJournal.recover(ctx.getLevel().getServer()).equals(new GateJournal.Recovery(0, 0, 0)), "second recovery must be idempotent");
                ctx.assertTrue(NullStrike.job == null, "recovery must not reopen skill");
            } finally {
                active.abort();
                ctx.getLevel().setChunkForced(userChunk.x, userChunk.z, false);
            }
            SoldierGameTests.log("AC-GATE-JOURNAL-1: %d real gate blocks survive JSON roundtrip; restore=%d, player edit retained=1, second recovery=0", total, total - 1);
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_pearl_boundaries", structure = "fakesoldiers-gametest:arena", maxTicks = 650)
    public void pearlBoundaryChecks(GameTestHelper ctx) {
        int[] phase = {0}, launchedAt = {0};
        String[] unitName = {null};
        float[] vitality = {0};
        int[] roofY = {0};
        var roof = new java.util.LinkedHashMap<net.minecraft.core.BlockPos, net.minecraft.world.level.block.state.BlockState>();
        run(ctx, "gt_pearl_edge", (player, tick) -> {
            var server = player.level().getServer();
            var world = player.level();
            try {
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    var settings = NullStrike.settings(player); settings.setCount(TroopFixture.SOLDIER.bot, 1);
                    ctx.assertTrue(GenerationDraft.stage(player).startsWith("已生成 1 名"), "boundary fixture generation");
                    phase[0] = 1; return false;
                }
                if (phase[0] == 1) {
                    var entry = NullArmy.units().entrySet().stream().filter(e -> player.getUUID().equals(e.getValue().owner)).findFirst().orElse(null);
                    if (entry == null) return false;
                    unitName[0] = entry.getKey();
                    player.getInventory().setItem(9, new ItemStack(Items.FISHING_ROD));
                    PearlRodPanel.openRods(player);
                    player.containerMenu.clicked(GtFixtures.choice(player, 0), 0, ClickType.PICKUP, player);
                    var pick = (SquadPanel) player.containerMenu;
                    pick.clicked(PanelFixtures.squadCellIndex(pick, Squad.POOL_SOLDIER), 0, ClickType.PICKUP, player);
                    pick.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, player);
                    player.closeContainer();
                    ItemStack rod = player.getInventory().getItem(9);
                    ctx.assertTrue(!DeploymentRod.binding(rod).isEmpty(), "real binding must succeed");
                    player.getInventory().setItem(10, player.getMainHandItem().copy());
                    player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                    player.getInventory().setItem(9, ItemStack.EMPTY);
                    player.setItemInHand(InteractionHand.OFF_HAND, rod);
                    PearlDeployment.use(player, rod);
                    ctx.assertTrue(!rod.isEmpty() && PearlDeployment.inFlight() == 0, "offhand must not trigger deployment");
                    player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
                    player.getInventory().setItem(11, rod);
                    PearlDeployment.use(player, rod);
                    ctx.assertTrue(!rod.isEmpty(), "inventory-only rod cannot be used remotely");
                    player.getInventory().setItem(11, ItemStack.EMPTY);
                    rod.set(DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal("改名后的投送竿"));
                    player.setItemInHand(InteractionHand.MAIN_HAND, rod);
                    player.getEnderChestInventory().setItem(2, player.getInventory().getItem(10).copy());
                    player.getInventory().setItem(10, ItemStack.EMPTY);
                    PearlDeployment.use(player, rod);
                    ctx.assertTrue(!rod.isEmpty() && PearlDeployment.inFlight() == 0, "missing leader token must refuse without consuming renamed/moved rod");
                    player.getInventory().setItem(10, player.getEnderChestInventory().getItem(2).copy());
                    player.getEnderChestInventory().setItem(2, ItemStack.EMPTY);
                    player.setYRot(0); player.setXRot(55);
                    var hit = (net.minecraft.world.phys.BlockHitResult) player.pick(128, 1, false);
                    ctx.assertTrue(hit.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK, "fixture must aim at a solid floor");
                    var ground = hit.getBlockPos();
                    var origin = ground.above(33);
                    var oldOrigin = world.getBlockState(origin);
                    world.setBlock(origin, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 3);
                    PearlDeployment.use(player, rod);
                    ctx.assertTrue(!rod.isEmpty() && PearlDeployment.inFlight() == 0, "solid launch origin must refuse");
                    world.setBlock(origin, oldOrigin, 3);
                    Vec3 original = player.position();
                    var high = new net.minecraft.core.BlockPos(player.getBlockX(), world.getMaxY() - 6, player.getBlockZ());
                    var oldHigh = world.getBlockState(high);
                    try {
                        world.setBlock(high, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 3);
                        player.teleportTo(world, high.getX() + .5, high.getY() + 1, high.getZ() + .5, Set.of(), 0, 90, false);
                        PearlDeployment.use(player, rod);
                        ctx.assertTrue(!rod.isEmpty() && PearlDeployment.inFlight() == 0, "+32 beyond legal world height must refuse without lowering the launch point");
                    } finally {
                        player.teleportTo(world, original.x, original.y, original.z, Set.of(), 0, 55, false);
                        world.setBlock(high, oldHigh, 3);
                    }
                    player.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
                    CritFixGameTests.command(ctx, "enchant " + player.getName().getString() + " minecraft:unbreaking 3");
                    ctx.assertTrue(!rod.getOrDefault(DataComponents.ENCHANTMENTS, net.minecraft.world.item.enchantment.ItemEnchantments.EMPTY).isEmpty(), "fixture must really have Unbreaking");
                    var settings = NullStrike.settings(player); settings.deploy = StrikeSettings.Deploy.SURGE;
                    roofY[0] = ground.getY() + 5;
                    var unit = server.getPlayerList().getPlayer(entry.getValue().id);
                    // 入场自动吃金苹果会掩盖珍珠落地伤害。
                    GtFixtures.disableArrivalBuffs(entry.getValue());
                    vitality[0] = unit.getHealth() + unit.getAbsorptionAmount();
                    String id = DeploymentRod.binding(rod);
                    PearlDeployment.use(player, rod);
                    ctx.assertTrue(rod.isEmpty() && PearlDeployment.inFlight() == 1, "creative and Unbreaking must not prevent one-use consumption after movement/rename" + " " + LeaderNotify.pending(player));
                    // 爆开方向是随机偏航 + 50–70° 俯角（PearlScatter，作者 11-07），穿过屋顶高度时离正下方约 12–25 格：
                    // 按持久化的初速、原版 ThrownEntity 每 tick 先重力 0.03 再阻力 0.99 再位移，推出穿过屋顶高度的那一列，屋顶 5 × 5 盖在那里（珍珠还在 32 格高处）
                    var record = WorldState.root().getAsJsonObject("pearlDeployment").getAsJsonObject(id);
                    var member = PearlRecord.members(record).get(0);
                    Vec3 at = new Vec3(record.get("x").getAsDouble(), record.get("y").getAsDouble(), record.get("z").getAsDouble());
                    Vec3 v = new Vec3(member.get("vx").getAsDouble(), PearlRecord.vertical(member), member.get("vz").getAsDouble());
                    for (int step = 0; step < 200 && at.y > roofY[0]; step++) { v = v.add(0, -0.03, 0).scale(0.99); at = at.add(v); }
                    var column = net.minecraft.core.BlockPos.containing(at.x, ground.getY() + 4, at.z);
                    for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) {
                        var cell = column.offset(x, 0, z); roof.put(cell, world.getBlockState(cell));
                        world.setBlock(cell, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 3);
                    }
                    launchedAt[0] = tick; phase[0] = 2; return false;
                }
                if (PearlDeployment.inFlight() != 0 && tick - launchedAt[0] < 180) return false;
                var unit = NullArmy.units().get(unitName[0]);
                var entity = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
                ctx.assertTrue(entity != null && !BrainProbe.of(unit).legacy("command.held()",Boolean.class) && entity.level() == world && PearlDeployment.inFlight() == 0, "real pearl must land and release its owner");
                ctx.assertTrue(entity.getY() >= roofY[0] - .1, "physical pearl must land on the intervening roof, not teleport through it");
                ctx.assertTrue(entity.getHealth() + entity.getAbsorptionAmount() < vitality[0], "landing must apply vanilla pearl damage after removing staged invulnerability");
                roof.forEach((at, state) -> world.setBlock(at, state, 3));
                return true;
            } catch (RuntimeException | Error failure) {
                roof.forEach((at, state) -> world.setBlock(at, state, 3));
                throw failure;
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_pearl_lava", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void pearlLavaAllowed(GameTestHelper ctx) {
        int[] phase = {0}, launchedAt = {0};
        String[] binding = {null};
        var lava = new java.util.LinkedHashMap<net.minecraft.core.BlockPos, net.minecraft.world.level.block.state.BlockState>();
        run(ctx, "gt_pearl_lava", (player, tick) -> {
            var world = player.level();
            try {
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    NullStrike.settings(player).setCount(TroopFixture.SOLDIER.bot, 1);
                    ctx.assertTrue(GenerationDraft.stage(player).startsWith("已生成 1 名"), "lava fixture generation");
                    phase[0] = 1; return false;
                }
                if (phase[0] == 1) {
                    if (NullArmy.units().values().stream().noneMatch(unit -> player.getUUID().equals(unit.owner))) return false;
                    player.getInventory().setItem(9, new ItemStack(Items.FISHING_ROD));
                    PearlRodPanel.openRods(player);
                    player.containerMenu.clicked(GtFixtures.choice(player, 0), 0, ClickType.PICKUP, player);
                    var pick = (SquadPanel) player.containerMenu;
                    pick.clicked(PanelFixtures.squadCellIndex(pick, Squad.POOL_SOLDIER), 0, ClickType.PICKUP, player);
                    pick.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, player);
                    player.closeContainer();
                    ItemStack rod = player.getInventory().getItem(9);
                    binding[0] = DeploymentRod.binding(rod);
                    player.getInventory().setItem(10, player.getMainHandItem().copy());
                    player.getInventory().setItem(9, ItemStack.EMPTY); player.setItemInHand(InteractionHand.MAIN_HAND, rod);
                    player.setYRot(0); player.setXRot(55);
                    player.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
                    var target = ((net.minecraft.world.phys.BlockHitResult) player.pick(128, 1, false)).getBlockPos();
                    for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
                        var at = target.offset(x, 1, z); lava.put(at, world.getBlockState(at));
                        world.setBlock(at, net.minecraft.world.level.block.Blocks.LAVA.defaultBlockState(), 3);
                    }
                    var settings = NullStrike.settings(player); settings.deploy = StrikeSettings.Deploy.SURGE;
                    PearlDeployment.use(player, rod);
                    ctx.assertTrue(rod.isEmpty() && PearlDeployment.inFlight() == 1, "lava-covered landing area must allow a real pearl launch and one-use consumption" + " " + LeaderNotify.pending(player));
                    var record = WorldState.root().getAsJsonObject("pearlDeployment").getAsJsonObject(binding[0]);
                    ctx.assertTrue(record.get("y").getAsDouble() == target.getY() + 33, "hazard must not move the +32 launch origin above the target block top");
                    phase[0] = 2; launchedAt[0] = tick; return false;
                }
                if (PearlDeployment.inFlight() != 0 && tick - launchedAt[0] < 180) return false;
                ctx.assertTrue(PearlDeployment.inFlight() == 0, "native collision or removal must finish the tracked pearl");
                var member = WorldState.root().getAsJsonObject("pearlDeployment").getAsJsonObject(binding[0]).getAsJsonArray("members").get(0).getAsJsonObject();
                ctx.assertTrue(PearlRecord.done(member), "native lava outcome must finish the original flight without replacement pearls");
                lava.forEach((at, state) -> world.setBlock(at, state, 3));
                return true;
            } catch (RuntimeException | Error failure) {
                lava.forEach((at, state) -> world.setBlock(at, state, 3));
                throw failure;
            }
        });
    }

    private static void chooseBox(GameTestHelper ctx, ServerPlayer player, boolean ender, int slot) {
        PearlRodPanel.openRods(player);
        String location = "位置：" + (ender ? "末影箱" : "物品栏") + "第" + (slot + 1) + "格";
        for (int page = 0; page < 4; page++) {
            var menu = (LeaderChoices) player.containerMenu;
            for (int cell = 0; cell < 45; cell++) {
                ItemStack icon = menu.getSlot(cell).getItem();
                var lore = LoreAsserts.raw(icon);
                if (SupplyMarks.box(icon) && lore != null && lore.lines().stream().anyMatch(line -> line.getString().equals(location))) {
                    menu.clicked(cell, 0, ClickType.PICKUP, player); return;
                }
            }
            int previous = menu.page();
            menu.clicked(PanelClick.NEXT, 0, ClickType.PICKUP, player);
            if (menu.page() == previous) break;
        }
        ctx.assertTrue(false, "missing source shulker choice: " + location);
    }

    private static void chooseBoxRod(GameTestHelper ctx, ServerPlayer player) {
        for (int cell = 0; cell < 45; cell++) if (player.containerMenu.getSlot(cell).getItem().is(Items.FISHING_ROD)) {
            player.containerMenu.clicked(cell, 0, ClickType.PICKUP, player); return;
        }
        ctx.assertTrue(false, "missing boxed rod choice");
    }

    /** 选编队页预选上次确认的选择（panel_rules.md §5）：先全不选，再只选士兵池 */
    private static void pickSoldierPool(ServerPlayer player) {
        var pick = (SquadPanel) player.containerMenu;
        pick.clicked(SquadPanel.CLEAR, 0, ClickType.PICKUP, player);
        pick.clicked(PanelFixtures.squadCellIndex(pick, Squad.POOL_SOLDIER), 0, ClickType.PICKUP, player);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_pearl_shulker", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void pearlShulkerSelection(GameTestHelper ctx) {
        int[] phase = {0};
        run(ctx, "gt_pearl_box", (player, tick) -> {
            var server = player.level().getServer();
            if (phase[0] == 0) {
                if (tick < 3) return false;
                NullStrike.settings(player).setCount(TroopFixture.SOLDIER.bot, 1);
                ctx.assertTrue(GenerationDraft.stage(player).startsWith("已生成 1 名"), "shulker fixture generation");
                phase[0] = 1; return false;
            }
            if (NullArmy.units().values().stream().noneMatch(unit -> player.getUUID().equals(unit.owner))) return false;
            for (boolean ender : new boolean[]{false, true}) {
                int slot = ender ? 5 : 12;
                var inventory = PearlRodStorage.inventory(player, ender);
                ItemStack box = new ItemStack(ender ? Items.BLUE_SHULKER_BOX : Items.SHULKER_BOX);
                box.set(DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal(ender ? "末影工具" : "随身工具"));
                var marker = new net.minecraft.nbt.CompoundTag(); marker.putString("fixture", "preserve");
                box.set(DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.of(marker));
                var contents = new ArrayList<ItemStack>(java.util.Collections.nCopies(27, ItemStack.EMPTY));
                contents.set(0, new ItemStack(Items.DIAMOND, 8)); contents.set(26, new ItemStack(Items.STONE, 64));
                ItemStack originalRod = new ItemStack(Items.FISHING_ROD); originalRod.setDamageValue(7);
                originalRod.set(DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal("原来的竿"));
                contents.set(6, originalRod);
                box.set(DataComponents.CONTAINER, net.minecraft.world.item.component.ItemContainerContents.fromItems(contents));
                inventory.setItem(slot, box);
                chooseBox(ctx, player, ender, slot); chooseBoxRod(ctx, player);
                player.containerMenu.clicked(SquadPanel.BACK6, 0, ClickType.PICKUP, player);
                ctx.assertTrue(player.containerMenu instanceof LeaderChoices && player.containerMenu.getSlot(GtFixtures.choice(player, 0)).getItem().is(Items.FISHING_ROD), "picker back must return to this box's rods");
                chooseBoxRod(ctx, player); pickSoldierPool(player);
                var changed = box.copy(); var changedContents = SupplyMarks.boxContentsCopy(changed);
                changedContents.set(0, new ItemStack(Items.EMERALD, 3));
                changed.set(DataComponents.CONTAINER, net.minecraft.world.item.component.ItemContainerContents.fromItems(changedContents));
                inventory.setItem(slot, changed);
                var changedSnapshot = changed.copy();
                player.containerMenu.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, player);
                ctx.assertTrue(ItemStack.matches(inventory.getItem(slot), changedSnapshot)
                        && DeploymentRod.binding(SupplyMarks.boxContentsCopy(inventory.getItem(slot)).get(6)).isEmpty(), "changed contents must refuse without overwriting the new box");
                chooseBox(ctx, player, ender, slot); chooseBoxRod(ctx, player); pickSoldierPool(player);
                var displaced = inventory.getItem(slot + 1).copy();
                inventory.setItem(slot, ItemStack.EMPTY); inventory.setItem(slot + 1, changedSnapshot.copy());
                player.containerMenu.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, player);
                ctx.assertTrue(inventory.getItem(slot).isEmpty() && ItemStack.matches(inventory.getItem(slot + 1), changedSnapshot), "moving the source box must refuse without editing its new slot");
                inventory.setItem(slot + 1, displaced); inventory.setItem(slot, changedSnapshot.copy());
                chooseBox(ctx, player, ender, slot); chooseBoxRod(ctx, player); pickSoldierPool(player);
                var replacement = new ItemStack(Items.YELLOW_SHULKER_BOX);
                replacement.set(DataComponents.CONTAINER, changedSnapshot.get(DataComponents.CONTAINER));
                inventory.setItem(slot, replacement);
                player.containerMenu.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, player);
                ctx.assertTrue(ItemStack.matches(inventory.getItem(slot), replacement), "a replacement box with the same rod contents must not be overwritten");
                inventory.setItem(slot, changedSnapshot.copy());
                chooseBox(ctx, player, ender, slot); chooseBoxRod(ctx, player); pickSoldierPool(player);
                rejectWorldWrites(ctx, () -> player.containerMenu.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, player));
                ctx.assertTrue(ItemStack.matches(inventory.getItem(slot), changedSnapshot), "failed binding save must restore the complete source box");
                player.containerMenu.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, player);
                var boundBox = inventory.getItem(slot).copy();
                var boundRod = SupplyMarks.boxContentsCopy(boundBox).get(6);
                String id = DeploymentRod.binding(boundRod);
                ctx.assertTrue(!id.isEmpty() && boundRod.getMaxDamage() == 64 && boundRod.getDamageValue() == 60, "bind must write a 4/64 rod into the same box slot");
                var left = changedSnapshot.copy(); left.remove(DataComponents.CONTAINER);
                var right = boundBox.copy(); right.remove(DataComponents.CONTAINER);
                ctx.assertTrue(ItemStack.matches(left, right), "box name/color/custom components must remain identical");
                var boundContents = SupplyMarks.boxContentsCopy(boundBox);
                ctx.assertTrue(ItemStack.matches(boundContents.get(0), changedContents.get(0)) && ItemStack.matches(boundContents.get(26), changedContents.get(26)), "other boxed items must be preserved");
                PearlDeployment.use(player, boundRod);
                ctx.assertTrue(PearlDeployment.inFlight() == 0 && !boundRod.isEmpty(), "boxed rod cannot deploy remotely");
                var saved = (ender ? Kits.snapshotEnder(player) : Kits.snapshot(player)).get(slot);
                ctx.assertTrue(SupplyMarks.boxContentsCopy(saved).get(6).isEmpty() && ItemStack.matches(SupplyMarks.boxContentsCopy(saved).get(0), changedContents.get(0)), "saving kit must strip boxed binding while retaining ordinary contents");
                var incoming = new ArrayList<>(Kits.builtinDefault(server, "person:SpokeIsHere.null_leader"));
                var incomingEnder = new ArrayList<>(Kits.builtinEnder(server, "person:SpokeIsHere.null_leader"));
                incoming.set(15, boundBox.copy()); incomingEnder.set(16, boundBox.copy());
                KitIssue.apply(player, incoming, incomingEnder);
                // generation_1206 G3.2：领 kit 不再留绑定的盒；后面的解绑步骤用领 kit 前存下的那只盒接着走
                ItemStack keptBox = ItemStack.EMPTY;
                for (net.minecraft.world.Container holder : java.util.List.<net.minecraft.world.Container>of(player.getEnderChestInventory(), player.getInventory()))
                    for (int k = 0; k < holder.getContainerSize() && keptBox.isEmpty(); k++) if (ItemStack.matches(holder.getItem(k), boundBox)) {
                        keptBox = holder.getItem(k).copy();
                        holder.setItem(k, ItemStack.EMPTY);
                    }
                ctx.assertTrue(keptBox.isEmpty(), "claiming a kit does not keep the bound box (G3.2)");
                inventory.setItem(slot, boundBox.copy());
                ctx.assertTrue(SupplyMarks.boxContentsCopy(player.getInventory().getItem(15)).get(6).isEmpty()
                        && SupplyMarks.boxContentsCopy(player.getEnderChestInventory().getItem(16)).get(6).isEmpty(), "issuing kit must not clone boxed binding identities");
                chooseBox(ctx, player, ender, slot);
                ctx.assertTrue(player.containerMenu.getSlot(GtFixtures.choice(player, 0)).getItem().is(Items.SHEARS), "boxed binding must offer unbind");
                rejectWorldWrites(ctx, () -> player.containerMenu.clicked(GtFixtures.choice(player, 0), 0, ClickType.PICKUP, player));
                ctx.assertTrue(ItemStack.matches(inventory.getItem(slot), boundBox)
                        && WorldState.root().getAsJsonObject("pearlDeployment").getAsJsonObject(id).get("state").getAsString().equals("bound"), "failed unbind save must restore box and original binding state");
                player.containerMenu.clicked(GtFixtures.choice(player, 0), 0, ClickType.PICKUP, player);
                ctx.assertTrue(ItemStack.matches(inventory.getItem(slot), changedSnapshot), "unbind must restore original rod exactly without changing any box contents");
            }
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_pearl_shulker_pages", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void pearlShulkerPages(GameTestHelper ctx) {
        run(ctx, "gt_box_pages", (player, tick) -> {
            if (tick < 3) return false;
            player.setItemInHand(InteractionHand.OFF_HAND, player.getMainHandItem().copy());
            for (int slot = 0; slot < 36; slot++) player.getInventory().setItem(slot, new ItemStack(Items.FISHING_ROD));
            for (int slot = 0; slot < 26; slot++) player.getEnderChestInventory().setItem(slot, new ItemStack(Items.FISHING_ROD));
            var rods = new ArrayList<ItemStack>();
            for (int slot = 0; slot < 27; slot++) {
                ItemStack rod = new ItemStack(Items.FISHING_ROD);
                var data = new net.minecraft.nbt.CompoundTag(); data.putString("playerecho_pearl_rod", java.util.UUID.randomUUID().toString());
                rod.set(DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.of(data)); rods.add(rod);
            }
            ItemStack box = new ItemStack(Items.BLUE_SHULKER_BOX);
            box.set(DataComponents.CONTAINER, net.minecraft.world.item.component.ItemContainerContents.fromItems(rods));
            player.getEnderChestInventory().setItem(26, box);
            chooseBox(ctx, player, true, 26);
            var menu = (LeaderChoices) player.containerMenu;
            // 守则 7：翻页在最后一行中间两格（48 / 50），返回 45
            menu.clicked(PanelClick.NEXT, 0, ClickType.PICKUP, player);
            ctx.assertTrue(menu.page() == 1, "box fixture must have a second choice page");
            chooseBoxRod(ctx, player);
            player.containerMenu.clicked(SquadPanel.BACK6, 0, ClickType.PICKUP, player);
            ctx.assertTrue(player.containerMenu instanceof LeaderChoices && ((LeaderChoices) player.containerMenu).page() == 1, "back from squad picker must retain box page");
            player.containerMenu.clicked(PanelClick.BACK, 0, ClickType.PICKUP, player);
            ctx.assertTrue(((LeaderChoices) player.containerMenu).page() == (36 + 26) / PanelClick.GRID, "back from box must retain the original root page");
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_gate_square_inward", structure = "fakesoldiers-gametest:arena", maxTicks = 700)
    public void squareGatesFaceCenter(GameTestHelper ctx) {
        int[] round = {0};
        run(ctx, "gt_square_face", (player, tick) -> {
            if (tick < 3) return false;
            if (NullStrike.job == null) {
                var settings = new StrikeSettings(); settings.shape = 0; settings.gates = 8; settings.layers = 2;
                settings.interval = 1; settings.placement = StrikeSettings.Placement.AIR;
                io.github.noncontextual.playerecho.deploy.GtGates.current(StrikeJob.create(ctx.getLevel(), ctx.absolutePos(new net.minecraft.core.BlockPos(50 + 80 * round[0], 10, 50)),
                        settings, player.getUUID(), null, "inward", io.github.noncontextual.playerecho.brain.core.Rng.seeded(90344 + round[0])));
                return false;
            }
            var job = NullStrike.job;
            if (!job.all) return false;
            var stands = job.stands(); var faces = GtGates.faces(job);
            ctx.assertTrue(job.opened == 16 && stands.size() == faces.size(), "open-air square fixture must create both full layers");
            for (int i = 0; i < stands.size(); i++) {
                var stand = stands.get(i); int face = faces.get(i);
                int frontX = face == 2 ? -1 : face == 4 ? 1 : 0;
                int frontZ = face == 1 ? 1 : face == 3 ? -1 : 0;
                ctx.assertTrue((job.x - stand.getX() + 2 * frontX) * frontX + (job.z - stand.getZ() + 2 * frontZ) * frontZ > 0,
                        "actual gate must face center after upper-layer jitter/fallback");
                var inner = stand.offset(-2 * frontX, 1, -2 * frontZ);
                var state = ctx.getLevel().getBlockState(inner);
                ctx.assertTrue(state.is(net.minecraft.world.level.block.Blocks.NETHER_PORTAL)
                        && state.getValue(net.minecraft.world.level.block.NetherPortalBlock.AXIS) == (frontX == 0 ? net.minecraft.core.Direction.Axis.X : net.minecraft.core.Direction.Axis.Z),
                        "actual portal blocks must match the recorded inward orientation");
            }
            DeploymentFixtures.abort();
            return ++round[0] == 2;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_gate_square_fallback", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void squareGateFallbackStillFacesCenter(GameTestHelper ctx) {
        var center = ctx.absolutePos(new net.minecraft.core.BlockPos(50, 10, 50));
        var nominal = center.offset(-12, 0, -12);
        var obstacle = nominal.west(2);
        var previous = new java.util.LinkedHashMap<net.minecraft.core.BlockPos, net.minecraft.world.level.block.state.BlockState>();
        boolean[] started = {false};
        run(ctx, "gt_square_block", (player, tick) -> {
            if (tick < 3) return false;
            try {
                if (!started[0]) {
                    // Block the frame, not the stand column, so AIR's floor search cannot raise the same site above it.
                    for (int dy = -8; dy <= 30; dy++) {
                        var at = obstacle.above(dy);
                        previous.put(at, ctx.getLevel().getBlockState(at));
                        ctx.getLevel().setBlockAndUpdate(at, net.minecraft.world.level.block.Blocks.BEDROCK.defaultBlockState());
                    }
                    var settings = new StrikeSettings(); settings.shape = 0; settings.gates = 8; settings.layers = 1;
                    settings.interval = 1; settings.placement = StrikeSettings.Placement.AIR;
                    io.github.noncontextual.playerecho.deploy.GtGates.current(StrikeJob.create(ctx.getLevel(), center, settings, player.getUUID(), null,
                            "blocked inward", io.github.noncontextual.playerecho.brain.core.Rng.seeded(90346)));
                    started[0] = true;
                    return false;
                }
                var job = NullStrike.job;
                ctx.assertTrue(job != null, "blocked default site must not abort the full layout");
                if (!job.all) return false;
                ctx.assertTrue(job.opened == 8, "fallback must retain all eight square gates");
                var relocated = job.stands().getFirst();
                ctx.assertTrue(relocated.getX() != nominal.getX() || relocated.getZ() != nominal.getZ(),
                        "obstruction must force an actual horizontal relocation");
                for (int i = 0; i < job.stands().size(); i++) {
                    var stand = job.stands().get(i); int face = GtGates.faces(job).get(i);
                    ctx.assertTrue(face == GateFacing.inward(stand.getX()-center.getX(), stand.getZ()-center.getZ(), 1),
                            "fallback orientation must follow final coordinates");
                    int frontX = face == 2 ? -1 : face == 4 ? 1 : 0;
                    int frontZ = face == 1 ? 1 : face == 3 ? -1 : 0;
                    var portal = ctx.getLevel().getBlockState(stand.offset(-2*frontX,1,-2*frontZ));
                    ctx.assertTrue(portal.is(net.minecraft.world.level.block.Blocks.NETHER_PORTAL)
                            && portal.getValue(net.minecraft.world.level.block.NetherPortalBlock.AXIS) == (frontX == 0
                            ? net.minecraft.core.Direction.Axis.X : net.minecraft.core.Direction.Axis.Z),
                            "relocated gate must use the inward portal axis");
                }
                for (var at : previous.keySet()) ctx.assertTrue(ctx.getLevel().getBlockState(at).is(net.minecraft.world.level.block.Blocks.BEDROCK),
                        "gate search must not remove the blocking terrain");
                SoldierGameTests.log("AC-GATE-SQUARE-FALLBACK nominal=%s actual=%s face=%d; all 8 gates inward; obstruction preserved",
                        ctx.relativeVec(Vec3.atBottomCenterOf(nominal)), ctx.relativeVec(Vec3.atBottomCenterOf(relocated)), GtGates.faces(job).getFirst());
                DeploymentFixtures.abort();
                previous.forEach((at,state) -> ctx.getLevel().setBlockAndUpdate(at,state));
                return true;
            } catch (RuntimeException failure) {
                if (NullStrike.job != null) DeploymentFixtures.abort();
                previous.forEach((at,state) -> ctx.getLevel().setBlockAndUpdate(at,state));
                throw failure;
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_tpl_list", structure = "fakesoldiers-gametest:arena", maxTicks = 120)
    public void templateSlotsAndDrafts(GameTestHelper ctx) {
        run(ctx, "gt_tpl_list", (player, tick) -> {
            if (tick < 3) return false;
            var templates = SquadTemplates.of(player.getUUID(), "null");
            templates.clear();
            SquadTemplates.put(player.getUUID(), "null", new SquadTemplates.Template("existing", java.util.List.of(Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 3), Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "general").bot, 2), Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "commander").bot, 1), GtFixtures.SLICEE.row())));
            StrikeTemplatePage.openTemplateList(player);
            ctx.assertTrue(player.containerMenu instanceof LeaderChoices, "list must open before editor");
            var list = player.containerMenu;
            ctx.assertTrue(list.getSlot(GtFixtures.choice(player, 0)).getItem().is(Items.FILLED_MAP), "existing template must be visible");
            // 守则 16
            ctx.assertTrue(LoreAsserts.title(list.getSlot(GtFixtures.choice(player, 0)).getItem()).equals("existing") && LoreAsserts.hasKv(LoreAsserts.lines(list.getSlot(GtFixtures.choice(player, 0)).getItem()), "合计", templates.getFirst().total() + " 名"),
                    "the list cell is titled by the template name and carries its total: " + LoreAsserts.dump(list.getSlot(GtFixtures.choice(player, 0)).getItem()));
            for (int i = 1; i < 9; i++) ctx.assertTrue(list.getSlot(GtFixtures.choice(player, i)).getItem().is(Items.PAPER), "unused slots must be paper");
            list.clicked(GtFixtures.choice(player, 1), 0, ClickType.PICKUP, player);
            var editor = (StrikeTemplatePage) player.containerMenu;
            ctx.assertTrue(editor.selected().total() == 0 && templates.size() == 1, "empty draft must not persist");
            tap(player, StrikePanel.Control.BACK);
            ctx.assertTrue(player.containerMenu instanceof LeaderChoices && templates.size() == 1, "back must discard untouched draft");
            player.containerMenu.clicked(GtFixtures.choice(player, 1), 0, ClickType.PICKUP, player);
            tap(player, StrikePanel.Control.TPL_GENERALS);
            editor = (StrikeTemplatePage) player.containerMenu;
            String created = editor.selected().name();
            ctx.assertTrue(templates.size() == 2 && editor.selected().count(io.github.noncontextual.playerecho.army.TroopFixture.GENERAL.bot) == 1 && editor.selected().count(io.github.noncontextual.playerecho.army.TroopFixture.SOLDIER.bot) == 0, "first edit must save chosen rank only");
            tap(player, StrikePanel.Control.BACK);
            player.containerMenu.clicked(GtFixtures.choice(player, 0), 0, ClickType.PICKUP, player);
            tap(player, StrikePanel.Control.TPL_SOLDIERS);
            var existing = SquadTemplates.find(player.getUUID(), "null", "existing");
            ctx.assertTrue(existing.count(io.github.noncontextual.playerecho.army.TroopFixture.SOLDIER.bot) == 4 && existing.count(io.github.noncontextual.playerecho.army.TroopFixture.GENERAL.bot) == 2 && existing.count(io.github.noncontextual.playerecho.army.TroopFixture.COMMANDER.bot) == 1 && existing.account(GtFixtures.SLICEE.slot()).equals(GtFixtures.SLICEE.row()), "editing must preserve other fields");
            int slot = GtFixtures.menuSlot(player, GtFixtures.SLICEE.nick());
            ctx.assertTrue(slot >= 0, "the saved account displays its Bot");
            GtFixtures.click(player, slot, 1);
            GtFixtures.chooseBot(ctx, player, "Marlowww");
            var edited = SquadTemplates.find(player.getUUID(), "null", "existing");
            ctx.assertTrue(existing.update(GtFixtures.SLICEE.row().choose("preset:person:Marlowww.mafia")).equals(edited),
                    "changing the Bot preserves the account treatment and all other rows");
            SquadTemplates.remove(player.getUUID(), "null", "existing");
            tap(player, StrikePanel.Control.TPL_SOLDIERS);
            ctx.assertTrue(SquadTemplates.find(player.getUUID(), "null", "existing") == null && templates.size() == 1, "stale editor must not recreate or edit another template");
            tap(player, StrikePanel.Control.BACK);
            player.containerMenu.clicked(GtFixtures.choice(player, 1), 0, ClickType.PICKUP, player);
            editor = (StrikeTemplatePage) player.containerMenu;
            String draft = editor.selected().name();
            SquadTemplates.put(player.getUUID(), "null", new SquadTemplates.Template(draft, java.util.List.of(Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 7))));
            tap(player, StrikePanel.Control.TPL_SOLDIERS);
            ctx.assertTrue(SquadTemplates.find(player.getUUID(), "null", draft).count(io.github.noncontextual.playerecho.army.TroopFixture.SOLDIER.bot) == 7, "conflicting draft must not overwrite existing template");
            tap(player, StrikePanel.Control.BACK);
            player.containerMenu.clicked(GtFixtures.choice(player, 0), 0, ClickType.PICKUP, player);
            editor = (StrikeTemplatePage) player.containerMenu;
            int delete = PanelFixtures.slot(StrikePanel.View.TEMPLATES, StrikePanel.Control.TPL_EDIT);
            // 守则 2：动作格右键什么都不做；删除改成左键点两次
            editor.clicked(delete, 1, ClickType.PICKUP, player);
            ctx.assertTrue(!editor.deleteArmed() && SquadTemplates.find(player.getUUID(), "null", created) != null, "right click on the delete cell does nothing");
            editor.clicked(delete, 0, ClickType.PICKUP, player);
            ctx.assertTrue(SquadTemplates.find(player.getUUID(), "null", created) != null, "first left click only arms deletion");
            editor.clicked(delete, 0, ClickType.PICKUP, player);
            ctx.assertTrue(player.containerMenu instanceof LeaderChoices && SquadTemplates.find(player.getUUID(), "null", created) == null, "second left click deletes and returns to list");
            player.containerMenu.clicked(PanelClick.BACK, 0, ClickType.PICKUP, player);
            ctx.assertTrue(player.containerMenu instanceof SquadPanel, "list back must return to squads");
            return true;
        });
    }

    /**
     * 地形破坏按编队（11-08 起，同搭路方块）：主面板格进「选择地形破坏」页，什么都不改；返回回主面板；只给兵所在的编队设「不允许」→ 这名兵不放方块、不垫高，
     * 别的编队跟随全军；「全选」= 全军（也改没单独设的默认）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_army_terrain", structure = "fakesoldiers-gametest:arena", maxTicks = 150)
    public void armyTerrainSwitchScope(GameTestHelper ctx) {
        // 滞留图腾在 Spoke 时期要开发者面板打开（作者 11-15「原版只有 jamato 有」）
        io.github.noncontextual.playerecho.ui.GtDev.restoreDevAbilities(java.util.Set.of("totemRecall"));
        run(ctx, "gt_army_terrain", (player, tick) -> {
            if (tick < 3) return false;
            var originalFormation = NullArmy.formation;
            var army = LeaderArmy.nul();
            String key = player.getName().getString().toLowerCase(java.util.Locale.ROOT);
            var numbered = army.squads[1];
            var oldSquad = numbered.json();
            var oldDig = new java.util.TreeMap<>(army.squadDig);
            var oldPlace = new java.util.TreeMap<>(army.squadPlace);
            var oldState = numbered.state;
            int oldSeq = numbered.seq;
            var oldEquip = army.equip(1);
            try {
                army.terrain = true;
                army.squadTerrain.clear();
                army.squadDig.clear();
                army.squadPlace.clear();
                StrikePanel.open(player);
                tap(player, StrikePanel.Control.ARMY_TERRAIN);
                ctx.assertTrue(player.containerMenu instanceof LeaderChoices && army.terrain && army.squadTerrain.isEmpty(),
                        "the 地形破坏 cell opens its choice page and changes nothing yet");
                player.containerMenu.clicked(((LeaderChoices) player.containerMenu).backSlot(), 0, ClickType.PICKUP, player);
                ctx.assertTrue(player.containerMenu instanceof StrikePanel sp && sp.view() == StrikePanel.View.MAIN && army.terrain && army.squadTerrain.isEmpty(),
                        "back returns to main without changing anything");
                player.containerMenu.clicked(StrikePanel.BLOCKS_CELL, 0, ClickType.PICKUP, player);
                ctx.assertTrue(army.terrain && army.squadTerrain.isEmpty() && player.containerMenu instanceof LeaderChoices, "the 搭路方块 cell opens block preference without touching terrain");
                player.containerMenu.clicked(((LeaderChoices) player.containerMenu).backSlot(), 0, ClickType.PICKUP, player);
                ctx.assertTrue(OrderFixtures.terrainAllowed(player), "unassigned map fake is unaffected by the army setting");
                army.members.put(key, Squad.POOL_SOLDIER);
                ctx.assertTrue(OrderFixtures.terrainAllowed(player), "a squad without its own setting follows the default (允许)");
                terrainFlow(ctx, player, false, Squad.POOL_SOLDIER);
                var disabled = java.util.Map.of(Squad.POOL_SOLDIER, false);
                ctx.assertTrue(army.squadDig.equals(disabled) && army.squadPlace.equals(disabled) && army.terrain && army.squadTerrain.isEmpty(),
                        "only the picked squad gets its own digging and placement settings");
                ctx.assertTrue(player.containerMenu instanceof StrikePanel sp && sp.view() == StrikePanel.View.MAIN, "应用到编队 returns to the main panel");
                ctx.assertTrue(!OrderFixtures.terrainAllowed(player), "a member obeys its squad's setting");
                var savedArmy = WorldState.root().getAsJsonObject(LeaderArmy.KEY).getAsJsonObject("null");
                var pool = String.valueOf(Squad.POOL_SOLDIER);
                ctx.assertTrue(!savedArmy.getAsJsonObject(LeaderArmy.SQUAD_DIG).get(pool).getAsBoolean()
                        && !savedArmy.getAsJsonObject(LeaderArmy.SQUAD_PLACE).get(pool).getAsBoolean(), "both settings are saved in the army document");
                ctx.assertTrue(SquadCards.stateLines(army, army.squads[Squad.POOL_SOLDIER]).stream().map(PanelFixtures::text).toList().contains("地形破坏：不允许（单独设置）")
                        && SquadCards.stateLines(army, army.squads[Squad.POOL_GENERAL]).stream().map(PanelFixtures::text).toList().contains("地形破坏：允许（跟随全军）"), "squad cards show the setting and where it comes from");
                army.members.put(key, Squad.POOL_GENERAL);
                ctx.assertTrue(OrderFixtures.terrainAllowed(player), "moved to another squad = that squad's setting (default)");
                army.members.put(key, Squad.POOL_SOLDIER);
                var at = ctx.absolutePos(new net.minecraft.core.BlockPos(15, 1, 15));
                var before = ctx.getLevel().getBlockState(at);
                ctx.assertTrue(!Survival.place(player, at) && !Survival.placeIfAimed(player, at)
                        && !Survival.pillarAt(player, new Survival.State(), at) && ctx.getLevel().getBlockState(at).equals(before), "a disabled squad must not place or pillar");
                StrikePanel.open(player);
                tap(player, StrikePanel.Control.ARMY_TERRAIN);
                ctx.assertTrue(LoreAsserts.hasKv(LoreAsserts.lines(player.containerMenu.getSlot(GtFixtures.choice(player, 0)).getItem()), "当前", "保持")
                        && LoreAsserts.hasKv(LoreAsserts.lines(player.containerMenu.getSlot(GtFixtures.choice(player, 1)).getItem()), "当前", "保持"), "a new draft must not prefill another squad's values: "
                        + LoreAsserts.lines(player.containerMenu.getSlot(GtFixtures.choice(player, 0)).getItem()) + " / " + LoreAsserts.lines(player.containerMenu.getSlot(GtFixtures.choice(player, 1)).getItem()));
                player.containerMenu.clicked(((LeaderChoices) player.containerMenu).backSlot(), 0, ClickType.PICKUP, player);
                terrainFlow(ctx, player, false, -1);
                ctx.assertTrue(army.terrain && army.squadTerrain.isEmpty(), "全选 preserves the army default and inherited settings");
                for (int n : SquadPanel.list(army, SquadOps.roster(army)))
                    ctx.assertTrue(!army.digAllowed(n) && !army.placeAllowed(n), "全选 sets both permissions for every listed squad and pool: " + n);
                terrainFlow(ctx, player, true, -1);
                ctx.assertTrue(army.terrain && OrderFixtures.terrainAllowed(player), "全选 允许 re-enables the whole army");
                checkMixedTerrainEdit(ctx, player, army);
                // 主面板空格（守则 8：没用的格不出现，是黑玻璃）两种点法都不动
                StrikePanel.open(player);
                var main = player.containerMenu;
                ctx.assertTrue(PanelFixtures.layout(StrikePanel.View.MAIN)[4]==null,"FREE-only mode leaves row 1 col 5 empty");
                var formation=NullArmy.formation;
                main.clicked(4,0,ClickType.PICKUP,player);
                main.clicked(4,1,ClickType.PICKUP,player);
                ctx.assertTrue(player.containerMenu==main&&NullArmy.formation==formation,"empty slot is inert on both buttons");

                var otherState = army.squads[Squad.POOL_SOLDIER].state;
                var beforeRange = SquadPanel.ui(player).rememberedAll.size();
                SquadPanel.openMembers(player, 1);
                player.containerMenu.clicked(SquadPanel.ORDERS_BTN, 0, ClickType.PICKUP, player);
                var orders = (LeaderChoices) player.containerMenu;
                // 守则 16 的 2B（OR1126 H1）
                ctx.assertTrue(orders.getSlot(0).getItem().getHoverName().getString().equals("交战姿态")
                        && LeaderOrderSpec.get().label(numbered.state.stance()).equals(LoreAsserts.current(orders.getSlot(0).getItem())), "the stance entry shows the squad's stance: " + LoreAsserts.dump(orders.getSlot(0).getItem()));
                var terrainLines = LoreAsserts.lines(orders.getSlot(1).getItem());
                ctx.assertTrue(orders.getSlot(1).getItem().getHoverName().getString().equals("地形破坏")
                        && terrainLines.stream().anyMatch(l -> l.contains("挖掘：允许") && l.contains("放置：允许")), "the menu shows the actual permission: " + terrainLines);
                ctx.assertTrue(orders.getSlot(1).getItem().get(DataComponents.ATTRIBUTE_MODIFIERS) == null,
                        "a terrain control must not show a pickaxe's combat attributes");
                orders.clicked(0, 0, ClickType.PICKUP, player);
                player.containerMenu.clicked(GtFixtures.choice(player, 1), 0, ClickType.PICKUP, player);
                var confirm = (LeaderChoices) player.containerMenu;
                var review = LoreAsserts.lines(confirm.getSlot(confirm.confirmSlot()).getItem());
                ctx.assertTrue(LoreAsserts.hasKv(review, "范围", "第 1 队") && LoreAsserts.hasKv(review, "交战姿态", "被动交战") && numbered.state.equals(oldState),
                        "preview shows the fixed squad and the proposed stance without applying it: " + review);
                confirm.clicked(confirm.backSlot(), 0, ClickType.PICKUP, player);
                ctx.assertTrue(numbered.state.equals(oldState), "back must discard the proposed stance");
                player.containerMenu.clicked(GtFixtures.choice(player, 1), 0, ClickType.PICKUP, player);
                confirm = (LeaderChoices) player.containerMenu;
                confirm.clicked(confirm.confirmSlot(), 0, ClickType.PICKUP, player);
                ctx.assertTrue(numbered.state.stance().equals("passive") && army.squads[Squad.POOL_SOLDIER].state.equals(otherState)
                        && player.containerMenu instanceof SquadPanel sp && PanelFixtures.view(sp) == SquadPanel.View.MEMBERS,
                        "the confirmed stance affects only the team and returns to its members");

                player.containerMenu.clicked(SquadPanel.ORDERS_BTN, 0, ClickType.PICKUP, player);
                player.containerMenu.clicked(GtFixtures.choice(player, 1), 0, ClickType.PICKUP, player);
                player.containerMenu.clicked(GtFixtures.choice(player, 0), 0, ClickType.PICKUP, player);
                confirm = (LeaderChoices) player.containerMenu;
                confirm.clicked(confirm.confirmSlot(), 0, ClickType.PICKUP, player);
                ctx.assertTrue(!army.digAllowed(1) && army.placeAllowed(1) && army.terrain && OrderFixtures.terrainAllowed(army, Squad.POOL_SOLDIER),
                        "dig permission changes only the current squad and preserves placement");
                player.containerMenu.clicked(SquadPanel.ORDERS_BTN, 0, ClickType.PICKUP, player);
                // 守则 10、16
                var permission = LoreAsserts.raw(player.containerMenu.getSlot(GtFixtures.choice(player, 1)).getItem()).lines().stream()
                        .filter(l -> l.getString().contains("挖掘：")).findFirst().orElse(net.minecraft.network.chat.Component.empty());
                java.util.List<net.minecraft.network.chat.Component> parts = new java.util.ArrayList<>();
                permission.visit((style, text) -> { parts.add(net.minecraft.network.chat.Component.literal(text).withStyle(style)); return java.util.Optional.empty(); }, net.minecraft.network.chat.Style.EMPTY);
                ctx.assertTrue(permission.getString().contains("挖掘：不允许") && permission.getString().contains("放置：允许")
                        && parts.stream().anyMatch(t -> t.getString().equals("不允许") && TextColor.fromLegacyFormat(ChatFormatting.GOLD).equals(t.getStyle().getColor()))
                        && parts.stream().anyMatch(t -> t.getString().equals("允许") && TextColor.fromLegacyFormat(ChatFormatting.WHITE).equals(t.getStyle().getColor())),
                        "the command button shows both effective permissions in their own colours: " + parts.stream().map(t -> t.getString() + "=" + t.getStyle().getColor()).toList());
                player.containerMenu.clicked(GtFixtures.choice(player, 1), 0, ClickType.PICKUP, player);
                player.containerMenu.clicked(GtFixtures.choice(player, 1), 0, ClickType.PICKUP, player);
                confirm = (LeaderChoices) player.containerMenu;
                var blocked = confirm;
                rejectWorldWrites(ctx, () -> blocked.clicked(blocked.confirmSlot(), 0, ClickType.PICKUP, player));
                ctx.assertTrue(!army.digAllowed(1) && army.placeAllowed(1) && player.containerMenu == blocked,
                        "failed single-operation saves keep both prior permissions and the confirmation window");
                confirm.clicked(confirm.confirmSlot(), 0, ClickType.PICKUP, player);
                ctx.assertTrue(!army.digAllowed(1) && !army.placeAllowed(1), "disabling placement must leave digging disabled");
                var changed = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(player), LeaderDispatcher.Action.of(StrikePanel.FACTION,
                        "faction", "army", "set", "squaddig", "1", "on"));
                ctx.assertTrue(changed.ok() && army.digAllowed(1) && !army.placeAllowed(1), "single-operation command can enable only digging");
                changed = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(player), LeaderDispatcher.Action.of(StrikePanel.FACTION,
                        "faction", "army", "set", "squadterrain", "1", "on"));
                ctx.assertTrue(changed.ok() && army.digAllowed(1) && army.placeAllowed(1)
                        && !army.squadDig.containsKey(1) && !army.squadPlace.containsKey(1), "legacy combined command replaces both individual overrides");
                SquadPanel.openMembers(player, 1);

                army.equips[1] = io.github.noncontextual.playerecho.brain.core.Ceremony.Equip.STRIPPED;
                player.containerMenu.clicked(SquadPanel.ORDERS_BTN, 0, ClickType.PICKUP, player);
                player.containerMenu.clicked(GtFixtures.choice(player, 2), 0, ClickType.PICKUP, player);
                player.containerMenu.clicked(GtFixtures.choice(player, 1), 0, ClickType.PICKUP, player);
                confirm = (LeaderChoices) player.containerMenu;
                confirm.clicked(confirm.confirmSlot(), 0, ClickType.PICKUP, player);
                ctx.assertTrue(army.equip(1).equals(io.github.noncontextual.playerecho.brain.core.Ceremony.Equip.DEFAULT) && numbered.state.stance().equals("passive")
                        && SquadPanel.ui(player).rememberedAll.size() == beforeRange, "scoped preset leaves the stance and main picker memory unchanged");

                // A reused number denotes a new squad; every page must retain the entry's identity.
                army.members.put(key, 1);
                for (int entry = 0; entry < 4; entry++) {
                    for (int depth = 0; depth < (entry == 3 ? 1 : 3); depth++) {
                        numbered.reset();
                        army.squadTerrain.remove(1);
                        army.squadDig.remove(1); army.squadPlace.remove(1);
                        army.equips[1] = io.github.noncontextual.playerecho.brain.core.Ceremony.Equip.STRIPPED;
                        SquadOrders.open(player, 1);
                        if (depth > 0) player.containerMenu.clicked(entry, 0, ClickType.PICKUP, player);
                        if (depth > 1) player.containerMenu.clicked(GtFixtures.choice(player, 1), 0, ClickType.PICKUP, player);
                        var stale = (LeaderChoices) player.containerMenu;
                        numbered.reset();
                        var replacement = numbered.state;
                        int seq = numbered.seq;
                        int slot = depth == 0 ? entry : depth == 1 ? 1 : stale.confirmSlot();
                        stale.clicked(slot, 0, ClickType.PICKUP, player);
                        ctx.assertTrue(player.containerMenu == player.inventoryMenu,
                                "stale squad commands must close at entry " + entry + " depth " + depth);
                        ctx.assertTrue(numbered.state == replacement && numbered.seq == seq && !numbered.totemRecall
                                && army.digAllowed(1) && army.placeAllowed(1) && army.equip(1).equals(io.github.noncontextual.playerecho.brain.core.Ceremony.Equip.STRIPPED)
                                && army.squads[Squad.POOL_SOLDIER].state.equals(otherState),
                                "stale pages must not change the replacement squad or another team");
                    }
                }
                return true;
            } finally {
                army.members.remove(key);
                army.terrain = true;
                army.squadTerrain.clear();
                numbered.read(oldSquad);
                army.squadDig.clear(); army.squadDig.putAll(oldDig);
                army.squadPlace.clear(); army.squadPlace.putAll(oldPlace);
                numbered.seq = oldSeq;
                army.equips[1] = oldEquip;
                NullArmy.formation = originalFormation;
                WorldState.save();
            }
        });
    }

    private static void checkMixedTerrainEdit(GameTestHelper ctx, ServerPlayer player, LeaderArmy army) {
        var listed = SquadPanel.list(army, SquadOps.roster(army));
        var digs = new java.util.HashMap<>(army.squadDig);
        var places = new java.util.HashMap<>(army.squadPlace);
        try {
            army.squadDig.put(Squad.POOL_SOLDIER, false);
            army.squadDig.put(Squad.POOL_GENERAL, true);
            StrikePanel.open(player);
            tap(player, StrikePanel.Control.ARMY_TERRAIN);
            player.containerMenu.clicked(GtFixtures.choice(player, 0), 1, ClickType.PICKUP, player);
            var draft = (LeaderChoices) player.containerMenu;
            draft.clicked(draft.confirmSlot(), 0, ClickType.PICKUP, player);
            var picker = (SquadPanel) player.containerMenu;
            picker.clicked(SquadPanel.OWNED_ALL, 0, ClickType.PICKUP, player);
            // Another writer changes an untouched operation after this player's draft opened.
            army.squadPlace.put(Squad.POOL_GENERAL, false);
            rejectWorldWrites(ctx, () -> picker.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, player));
            ctx.assertTrue(!army.digAllowed(Squad.POOL_SOLDIER) && army.digAllowed(Squad.POOL_GENERAL)
                    && !army.placeAllowed(Squad.POOL_GENERAL), "failed batch restores the exact mixed state");
            picker.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, player);
            ctx.assertTrue(army.terrain && listed.stream().noneMatch(n -> army.digAllowed(n)) && !army.placeAllowed(Squad.POOL_GENERAL),
                    "batch explicitly sets every selected digging value without overwriting placement or the new-squad default");
        } finally {
            army.squadDig.clear(); army.squadDig.putAll(digs);
            army.squadPlace.clear(); army.squadPlace.putAll(places);
        }
    }

    /** 批设两项为同一值，进入选编队页，再确认所选范围。 */
    static void terrainFlow(GameTestHelper ctx, ServerPlayer player, boolean on, int squad) {
        StrikePanel.openView(player, StrikePanel.View.MAIN);
        player.containerMenu.clicked(PanelFixtures.slot(StrikePanel.View.MAIN, StrikePanel.Control.ARMY_TERRAIN), 0, ClickType.PICKUP, player);
        ctx.assertTrue(player.containerMenu instanceof LeaderChoices, "the 地形破坏 cell opens the 选择地形破坏 page");
        var editor = player.containerMenu;
        ctx.assertTrue(editor.getSlot(0).getItem().is(Items.IRON_PICKAXE) && editor.getSlot(1).getItem().is(Items.COBBLESTONE)
                && !editor.getSlot(2).getItem().is(Items.GRASS_BLOCK), "the terrain editor has separate dig and place controls");
        editor.clicked(0, on ? 0 : 1, ClickType.PICKUP, player);
        player.containerMenu.clicked(GtFixtures.choice(player, 1), on ? 0 : 1, ClickType.PICKUP, player);
        var draft = (LeaderChoices) player.containerMenu;
        draft.clicked(draft.confirmSlot(), 0, ClickType.PICKUP, player);
        ctx.assertTrue(player.containerMenu instanceof SquadPanel sp && PanelFixtures.mode(sp) == SquadPanel.Mode.PICK, "clicking 允许 / 不允许 goes straight to the squad picker");
        var picker = (SquadPanel) player.containerMenu;
        if (squad < 0) picker.clicked(SquadPanel.OWNED_ALL, 0, ClickType.PICKUP, player);
        else {
            picker.clicked(SquadPanel.CLEAR, 0, ClickType.PICKUP, player);
            int at = PanelFixtures.squadCellIndex(picker, squad);
            ctx.assertTrue(at >= 0, "squad " + squad + " is listed in the picker");
            picker.clicked(at, 0, ClickType.PICKUP, player);
        }
        ctx.assertTrue(picker.getSlot(SquadPanel.CONFIRM).getItem().getHoverName().getString().equals(PanelFlow.APPLY), "the last step is 应用到编队");
        picker.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, player);
    }

    private static List<ItemStack> unpackRoleKit(List<ItemStack> kit) {
        var all = new ArrayList<ItemStack>(kit);
        for (ItemStack stack : kit) {
            var container = stack.get(DataComponents.CONTAINER);
            if (container != null) all.addAll(container.stream().toList());
        }
        return all;
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_role_supplies", structure = "fakesoldiers-gametest:arena", maxTicks = 120)
    public void wraithAndUnderscoreEquipment(GameTestHelper ctx) {
        run(ctx, "gt_role_supplies", (player, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            for (String id : List.of("troop:null_wraith.spoke", GtFixtures.UNDERSCORE.kit())) {
                var kit = Kits.builtinDefault(server, id);
                var all = unpackRoleKit(kit);
                var totals = new java.util.HashMap<net.minecraft.world.item.Item, Integer>();
                for (ItemStack stack : all) if (!stack.isEmpty()) {
                    ctx.assertTrue(stack.getCount() <= stack.getMaxStackSize(), "role supplies must obey vanilla stack limits: " + stack);
                    totals.merge(stack.getItem(), stack.getCount(), Integer::sum);
                }
                ctx.assertTrue(totals.getOrDefault(Items.WIND_CHARGE, 0) == 64 && totals.getOrDefault(Items.FIREWORK_ROCKET, 0) == 192
                        && totals.getOrDefault(Items.ENDER_PEARL, 0) == 96 && totals.getOrDefault(Items.TOTEM_OF_UNDYING, 0) == 10
                        && totals.getOrDefault(Items.ENCHANTED_GOLDEN_APPLE, 0) == (id.equals("troop:null_wraith.spoke") ? 64 : 16) /* 作者 11-17「补一下吧」：Wraith 16 → 64 */ && totals.getOrDefault(Items.GOLDEN_APPLE, 0) == 128
                        && totals.getOrDefault(Items.EXPERIENCE_BOTTLE, 0) == 320, "role combat supplies must meet designed budget: " + id);
                ctx.assertTrue(totals.getOrDefault(Items.END_STONE, 0) == 128 && totals.getOrDefault(Items.ELYTRA, 0) == 1, "end stone capped at 128, one elytra");
                int boxes = 0;
                for (ItemStack stack : kit) if (SupplyMarks.box(stack)) {
                    boxes++;
                    ctx.assertTrue(stack.get(DataComponents.CONTAINER).stream().noneMatch(SupplyMarks::box), "supply boxes must not nest");
                }
                ctx.assertTrue(boxes == 2 && totals.getOrDefault(Items.ENDER_CHEST, 0) == 16, "two reserve boxes and ender chests must fit");
                ctx.assertTrue(kit.subList(0, 36).stream().anyMatch(st -> st.is(Items.WIND_CHARGE)), "wind charges must be immediately accessible");
                if (id.equals("troop:null_wraith.spoke")) {
                    // c1f1e19e2（12-09）起 Wraith 的普通箭换成缓降药箭（faction_kits.json fill「普通箭换缓降箭」）
                    int slowFall = all.stream().filter(st -> st.is(Items.TIPPED_ARROW) && st.getOrDefault(DataComponents.POTION_CONTENTS,
                            net.minecraft.world.item.alchemy.PotionContents.EMPTY).is(net.minecraft.world.item.alchemy.Potions.SLOW_FALLING)).mapToInt(ItemStack::getCount).sum();
                    ctx.assertTrue(totals.getOrDefault(Items.TNT_MINECART, 0) == 8 && totals.getOrDefault(Items.RAIL, 0) == 64
                            && totals.getOrDefault(Items.ARROW, 0) == 0 && slowFall == 64 && totals.getOrDefault(Items.FLINT_AND_STEEL, 0) == 1 && totals.getOrDefault(Items.BOW, 0) == 1,
                            "cart and ranged equipment must be complete");
                    long splash = all.stream().filter(st -> st.is(Items.SPLASH_POTION) && st.getOrDefault(DataComponents.POTION_CONTENTS,
                            net.minecraft.world.item.alchemy.PotionContents.EMPTY).is(net.minecraft.world.item.alchemy.Potions.LONG_INVISIBILITY)).count();
                    ctx.assertTrue(splash == 12 && totals.getOrDefault(Items.POTION, 0) == 0, "all Wraith invisibility stock must be long splash potions");
                    ctx.assertTrue(kit.subList(0, 36).stream().filter(st -> st.is(Items.SPLASH_POTION)).count() >= 3, "self-splash stock must remain outside boxes");
                } else ctx.assertTrue(totals.getOrDefault(Items.POTION, 0) == 0 && all.stream().filter(st -> st.is(Items.SPLASH_POTION) && st.getOrDefault(DataComponents.POTION_CONTENTS,
                        net.minecraft.world.item.alchemy.PotionContents.EMPTY).is(net.minecraft.world.item.alchemy.Potions.INVISIBILITY)).count() == 5,
                        "Underscore keeps his original five invisibility potions, now splash (owner 11-08)");
                var encoded = ItemStack.CODEC.encodeStart(Kits.ops(server), kit.stream().filter(SupplyMarks::box).findFirst().orElseThrow()).getOrThrow();
                var decoded = ItemStack.CODEC.parse(Kits.ops(server), encoded).getOrThrow();
                ctx.assertTrue(ItemStack.matches(decoded, kit.stream().filter(SupplyMarks::box).findFirst().orElseThrow()), "reserve box must survive Kit save codec");
            }
            var definitions = WorldState.players().read(player.getUUID()).deepCopy();
            var custom = new ArrayList<com.google.gson.JsonElement>(java.util.Collections.nCopies(Kits.SIZE, com.google.gson.JsonNull.INSTANCE));
            custom.set(0, ItemStack.CODEC.encodeStart(Kits.ops(server), new ItemStack(Items.DIAMOND, 3)).getOrThrow());
            KitStore.putOverride(definitions, "troop:null_wraith.spoke", custom);
            var effective = Kits.effective(server, "troop:null_wraith.spoke", definitions);
            ctx.assertTrue(effective.get(0).is(Items.DIAMOND) && effective.get(0).getCount() == 3
                    && effective.subList(1, Kits.SIZE).stream().allMatch(ItemStack::isEmpty), "existing custom override must not receive builtin supplies");
            return true;
        });
    }

    private static io.github.noncontextual.playerecho.brain.core.OrderView targetView(boolean passive, java.util.UUID explicit) {
        return new io.github.noncontextual.playerecho.brain.core.OrderView(io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.LEADER, null,
                io.github.noncontextual.playerecho.brain.core.OrderView.Station.FORMATION,
                passive ? io.github.noncontextual.playerecho.brain.core.OrderView.Gate.PASSIVE : io.github.noncontextual.playerecho.brain.core.OrderView.Gate.ENEMY,
                io.github.noncontextual.playerecho.brain.core.OrderView.Scan.DYNAMIC, explicit, null, 0, 0, null, 0);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_active_targets", structure = "fakesoldiers-gametest:arena", maxTicks = 150)
    public void activeTargetEggSelection(GameTestHelper ctx) {
        var held = new GtFixtures.Held();
        run(ctx, "gt_active_types", (player, tick) -> {
            if (tick < 3) return false;
            var unit = held.poll(ctx, player.getUUID(), new Vec3(6.5, 1, 10.5));
            if (unit == null) return false;
            var army = LeaderArmy.nul();
            army.activeTargets.clear();
            army.members.put(player.getName().getString().toLowerCase(java.util.Locale.ROOT), 1);
            try {
                unit.view = targetView(false, null);
                var cow = ctx.spawn(net.minecraft.world.entity.EntityType.COW, new Vec3(14.5, 1, 12.5));
                var wolf = ctx.spawn(net.minecraft.world.entity.EntityType.WOLF, new Vec3(16.5, 1, 12.5));
                wolf.setOwner(player);
                ctx.assertTrue(!Stance.attackable(player, cow, unit), "unselected cow must not be an automatic target");
                StrikePanel.open(player);
                // 守则 1：交战设置是主面板第 4 行自己的格（原来是姿态格的右键）
                player.containerMenu.clicked(StrikePanel.ENGAGE_CELL, 0, ClickType.PICKUP, player);
                ctx.assertTrue(player.containerMenu instanceof LeaderChoices, "the 交战设置 cell must open active target editor");
                ctx.assertTrue(player.containerMenu.getSlot(GtFixtures.choice(player, 0)).getItem().is(Items.RED_WOOL), "combat settings must expose hostile teams before mob targets");
                player.containerMenu.clicked(GtFixtures.choice(player, 0), 0, ClickType.PICKUP, player);
                ctx.assertTrue(player.containerMenu instanceof LeaderChoices, "hostile teams remain editable from combat settings");
                player.containerMenu.clicked(PanelClick.BACK, 0, ClickType.PICKUP, player);
                ctx.assertTrue(player.containerMenu instanceof LeaderChoices
                        && player.containerMenu.getSlot(GtFixtures.choice(player, 0)).getItem().is(Items.RED_WOOL), "hostile team editor returns to combat settings");
                int cowSlot = -1;
                for (int i = 0; i < 45; i++) if (player.containerMenu.getSlot(i).getItem().is(Items.COW_SPAWN_EGG)) cowSlot = i;
                ctx.assertTrue(cowSlot >= 0 && !player.containerMenu.getSlot(cowSlot).getItem().hasFoil(), "cow egg must start unselected");
                player.containerMenu.clicked(cowSlot, 0, ClickType.PICKUP, player);
                ctx.assertTrue(army.activeTargets.contains("minecraft:cow") && player.containerMenu.getSlot(cowSlot).getItem().hasFoil(), "cow egg state and glint must match saved selection");
                ctx.assertTrue(Stance.attackable(player, cow, unit), "selected cow must enter active candidates");
                unit.view = targetView(true, null);
                ctx.assertTrue(!Stance.attackable(player, cow, unit), "passive stance must not use active type list");
                unit.view = targetView(true, cow.getUUID());
                ctx.assertTrue(Stance.attackable(player, cow, unit), "explicit panel command remains usable in passive stance");
                unit.view = targetView(false, null);
                army.activeTargets.add("minecraft:wolf");
                ctx.assertTrue(!Stance.attackable(player, wolf, unit), "selected type must not target own pet");
                // 生物蛋三态（作者 11-15「表里还需要加一个优先目标」，补稿 §8.5）：左键往下切（中立 → 敌对 → 优先），右键往回切；从「敌对」右键一次回到中立
                player.containerMenu.clicked(cowSlot, 1, ClickType.PICKUP, player);
                ctx.assertTrue(!army.activeTargets.contains("minecraft:cow") && !Stance.attackable(player, cow, unit)
                        && !player.containerMenu.getSlot(cowSlot).getItem().hasFoil(), "unselecting cow must remove automatic eligibility");
                player.containerMenu.clicked(PanelClick.BACK, 0, ClickType.PICKUP, player);
                ctx.assertTrue(player.containerMenu instanceof StrikePanel, "active target editor returns to main");
                cow.discard(); wolf.discard();
                return true;
            } finally {
                army.activeTargets.clear();
                army.members.remove(player.getName().getString().toLowerCase(java.util.Locale.ROOT));
            }
        });
    }

    /** F01 / AC-ACTIVE-TARGETS-2（design/active_targets.md 全选节）：交战设置首页的全选 / 全不选按真点击 */
    @GameTest(environment = "fakesoldiers-gametest:ac_active_targets_all", structure = "fakesoldiers-gametest:arena", maxTicks = 150)
    public void activeTargetSelectAllAndNone(GameTestHelper ctx) {
        var held = new GtFixtures.Held();
        run(ctx, "gt_active_all", (player, tick) -> {
            if (tick < 3) return false;
            var unit = held.poll(ctx, player.getUUID(), new Vec3(6.5, 1, 10.5));
            if (unit == null) return false;
            var army = LeaderArmy.nul();
            army.activeTargets.clear();
            army.activeTargets.add("missing_mod:neutral");
            army.members.put(player.getName().getString().toLowerCase(java.util.Locale.ROOT), 1);
            try {
                unit.view = targetView(false, null);
                var cow = ctx.spawn(net.minecraft.world.entity.EntityType.COW, new Vec3(14.5, 1, 12.5));
                var wolf = ctx.spawn(net.minecraft.world.entity.EntityType.WOLF, new Vec3(16.5, 1, 12.5));
                wolf.setOwner(player);
                var listed = Hostility.listedIds();
                ctx.assertTrue(listed.contains("minecraft:cow") && !listed.contains("minecraft:player") && !listed.contains("minecraft:ender_dragon")
                        && !listed.contains("minecraft:wither") && !listed.contains("minecraft:zombie"), "the list excludes players, bosses and hostile monsters: " + listed);
                StrikePanel.open(player);
                player.containerMenu.clicked(StrikePanel.ENGAGE_CELL, 0, ClickType.PICKUP, player);
                ctx.assertTrue(player.containerMenu instanceof LeaderChoices, "the 交战设置 cell must open combat settings");
                // R15（作者 11-08）：全选 / 全不选是整页操作，在最后一行（底行第 1、2 格 = 46 / 47）
                var engage = (LeaderChoices) player.containerMenu;
                int all = engage.footerSlot(0), none = engage.footerSlot(1);
                ctx.assertTrue(player.containerMenu.getSlot(GtFixtures.choice(player, 0)).getItem().is(Items.RED_WOOL)
                        && player.containerMenu.getSlot(all).getItem().is(Items.LIME_DYE) && all == 46
                        && player.containerMenu.getSlot(none).getItem().is(Items.GRAY_DYE) && none == 47, "hostile teams first; select all / none in the bottom row");
                player.containerMenu.clicked(all, 0, ClickType.PICKUP, player);
                ctx.assertTrue(army.activeTargets.containsAll(listed) && army.activeTargets.size() == listed.size() + 1
                        && army.activeTargets.contains("missing_mod:neutral"), "select all adds exactly the listed types: " + army.activeTargets.size() + " vs " + listed.size());
                ctx.assertTrue(player.containerMenu instanceof LeaderChoices && ((LeaderChoices) player.containerMenu).page() == 0, "select all stays on the first page");
                int eggs = 0, lit = 0;
                for (int i = ActiveTargets.HEAD; i < PanelClick.GRID; i++) {
                    var stack = player.containerMenu.getSlot(PanelClick.cell(i)).getItem();
                    if (stack.is(StrikePanel.filler().getItem())) continue;
                    eggs++;
                    if (stack.hasFoil()) lit++;
                }
                ctx.assertTrue(eggs > 0 && lit == eggs, "every listed egg glints after select all: " + lit + "/" + eggs);
                ctx.assertTrue(Stance.attackable(player, cow, unit), "select all makes the cow an automatic target");
                ctx.assertTrue(!Stance.attackable(player, wolf, unit), "select all never targets the leader's own pet");
                player.containerMenu.clicked(none, 0, ClickType.PICKUP, player);
                ctx.assertTrue(army.activeTargets.equals(java.util.Set.of("missing_mod:neutral")), "select none removes the listed types and keeps unknown saved IDs: " + army.activeTargets);
                lit = 0;
                for (int i = ActiveTargets.HEAD; i < PanelClick.GRID; i++) if (player.containerMenu.getSlot(PanelClick.cell(i)).getItem().hasFoil()) lit++;
                ctx.assertTrue(lit == 0, "no egg glints after select none: " + lit);
                ctx.assertTrue(!Stance.attackable(player, cow, unit), "select none removes the cow's automatic eligibility");
                player.containerMenu.clicked(PanelClick.BACK, 0, ClickType.PICKUP, player);
                ctx.assertTrue(player.containerMenu instanceof StrikePanel, "combat settings return to main");
                cow.discard(); wolf.discard();
                return true;
            } finally {
                army.activeTargets.clear();
                army.members.remove(player.getName().getString().toLowerCase(java.util.Locale.ROOT));
            }
        });
    }

}
