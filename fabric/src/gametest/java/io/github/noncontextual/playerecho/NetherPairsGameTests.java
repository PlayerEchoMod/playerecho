package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.deploy.GtGates;
import io.github.noncontextual.playerecho.ui.PanelTitle;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.ui.StrikeDrafts;
import io.github.noncontextual.playerecho.army.GenerationDraft;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadPersons;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.DeployPlan;
import io.github.noncontextual.playerecho.deploy.GateRules;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.TntDeployment;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.weapons.TntBombard;
import io.github.noncontextual.playerecho.platform.CommandResult;
import io.github.noncontextual.playerecho.brain.core.Rng;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * design/army_model.md S6：地狱门的第三种节拍「成对走出」（作者 11-15）与下界王国阵营（首领 ClownPierce：只有地狱门和 TNT 矿车）。
 * 开门用测试自己建的 StrikeJob（不碰全服那一圈），节拍读的是首领对那支军队的设置，同 DeployModeGameTests
 */
public class NetherPairsGameTests {
    private static final String NETHER = "nether";
    private static final GtFixtures.Account BLAZE = new GtFixtures.Account("4Blaze", "preset:person:4Blaze.nether");
    private static final int GATES = 2;

    private static StrikeSettings gateSettings(int gates, StrikeSettings.Placement placement) {
        StrikeSettings s = new StrikeSettings();
        s.gates = gates;
        s.layers = 1;
        s.interval = 1;
        s.placement = placement;
        return s;
    }

    /** 出门的那一 tick 一名兵的记录：第几座门、出门时的 battle、落在哪一格、那一刻有没有「先走到这里」的点 */
    private record Exit(int gate, int battle, BlockPos cell, UnitOrders.GateStep step, long tick) {}

    /** 这一 tick 新出门（标签被摘）的兵记进 exits；门按兵落在哪座门的门方块里认 */
    private static void record(StrikeJob job, List<ServerPlayer> units, Map<String, Exit> exits, long tick) {
        for (ServerPlayer u : units) {
            String name = u.getName().getString();
            if (exits.containsKey(name) || u.getTags().contains(StrikeJob.DEPLOY_TAG)) continue;
            int gate = -1;
            for (int i = 0; i < job.gateCount(); i++) if (GtGates.portalBlocks(job, i).contains(u.blockPosition())) gate = i;
            BotUnit unit = NullArmy.unitOf(u);
            exits.put(name, new Exit(gate, job.battle, u.blockPosition(), unit == null ? null : unit.gateStep, tick));
        }
    }

    /** 成对的节拍：每座门每个 battle 出的兵数都是 size，同一座门同一 battle 的兵不在同一格，同一座门相邻两次至少隔 gap */
    private static void assertPairs(GameTestHelper ctx, String what, Map<String, Exit> exits, int size, int gap) {
        Map<Integer, Map<Integer, List<Exit>>> byGate = new TreeMap<>();
        for (Exit e : exits.values()) {
            ctx.assertTrue(e.gate() >= 0, what + ": a soldier did not come out inside a gate's portal: " + e);
            byGate.computeIfAbsent(e.gate(), k -> new TreeMap<>()).computeIfAbsent(e.battle(), k -> new ArrayList<>()).add(e);
        }
        for (var g : byGate.entrySet()) {
            int last = Integer.MIN_VALUE / 2;
            for (var b : g.getValue().entrySet()) {
                List<Exit> pair = b.getValue();
                ctx.assertTrue(pair.size() == size, what + ": gate " + g.getKey() + " sent " + pair.size() + " at battle " + b.getKey() + ", expected " + size + " — " + exits);
                if (size == 2) ctx.assertTrue(!pair.get(0).cell().equals(pair.get(1).cell()), what + ": the two of a pair stand in two different cells: " + pair);
                ctx.assertTrue(b.getKey() - last >= gap, what + ": gate " + g.getKey() + " sent again after " + (b.getKey() - last) + " ticks (minimum " + gap + ")");
                last = b.getKey();
            }
        }
    }

    private static String cell(StrikePanel h, StrikePanel.Control c) {
        return h.getSlot(PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, c)).getItem().getHoverName().getString();
    }

    /** 守则 16 的 2B */
    private static String cadence(StrikePanel h) {
        ItemStack st = h.getSlot(PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.DEPLOY_MODE)).getItem();
        return st.getHoverName().getString() + "=" + LoreAsserts.current(st);
    }

    private static boolean filler(StrikePanel h, int slot) {
        return h.getSlot(slot).getItem().is(Items.BLACK_STAINED_GLASS_PANE);
    }

    private static CommandResult set(ServerPlayer p, String faction, String key, String value) {
        return LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(p), LeaderDispatcher.Action.of(faction, "faction", "army", "set", key, value));
    }

    /**
     * S6.2：NULL 的出兵页「出兵节奏」在地狱门方式下三个值轮换（分批 → 单波 → 成对），成对时不画每批人数和批次间隔；珍珠方式没有成对。
     * 选成对出兵（1 指挥官 + 7 士兵、2 座门）：每座门每次同一 tick 出 2 名、在两个不同的格子上，同一座门相邻两次至少隔 20 tick，指挥官在第一对里，全部出完。
     * 对照：同一圈门、同一批兵，只把节奏改回分批 → 第 40 tick 才出第一波（改前的固定波次）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_deploy_pairs_null", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2000)
    public void nullGatesCanSendSoldiersOutInPairs(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        TroopFixture[] ranks = {TroopFixture.COMMANDER, TroopFixture.SOLDIER, TroopFixture.SOLDIER, TroopFixture.SOLDIER, TroopFixture.SOLDIER, TroopFixture.SOLDIER,
                TroopFixture.SOLDIER, TroopFixture.SOLDIER};
        int[] stage = {0};
        StrikeJob[] job = {null};
        Map<String, Exit> exits = new HashMap<>();
        Map<String, Long> stepped = new HashMap<>();
        List<ServerPlayer> units = new ArrayList<>();
        LeaderOrderGameTests.army(ctx, 6101, "gt_pairs_lead", ranks, (p, t) -> {
            try {
                switch (stage[0]) {
                    case 0 -> {
                        StrikePanel.openFeature(p, StrikePanel.View.DEPLOYMENT);
                        int mode = PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.DEPLOY_MODE);
                        StrikePanel h = (StrikePanel) p.containerMenu;
                        // PANELTEXT1212
                        ctx.assertTrue(cadence(h).equals("出兵节奏=分批"), "default cadence: " + cadence(h));
                        h.clicked(mode, 0, ClickType.PICKUP, p);
                        ctx.assertTrue(cadence(h).equals("出兵节奏=分批 → 单波"), "one left click: " + cadence(h));
                        h.clicked(mode, 0, ClickType.PICKUP, p);
                        ctx.assertTrue(cadence(h).equals("出兵节奏=分批 → 成对") && StrikeDrafts.draftSettings(p).deploy == StrikeSettings.Deploy.PAIRS,
                                "two left clicks reach the third cadence: " + cadence(h));
                        ctx.assertTrue(filler(h, PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.DEPLOY_WAVE))
                                && filler(h, PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.DEPLOY_GAP)), "pairs draws neither the wave size nor the wave gap");
                        ctx.assertTrue(NullStrike.settings(p).deploy == StrikeSettings.Deploy.BATCH, "the page only edits the draft");
                        h.clicked(mode, 1, ClickType.PICKUP, p);
                        ctx.assertTrue(cadence(h).equals("出兵节奏=分批 → 单波"), "a right click steps back: " + cadence(h));
                        p.closeContainer();
                        // 命令：地狱门方式收 pairs；珍珠方式不留着它、也不收它；换回地狱门是原来存着的成对
                        var ok = set(p, "null", "deploy", "pairs");
                        ctx.assertTrue(ok.ok() && NullStrike.settings(p).deploy == StrikeSettings.Deploy.PAIRS, "the command writes pairs with the gate transport: " + ok.text());
                        var pearl = set(p, "null", "transport", "PEARL");
                        ctx.assertTrue(pearl.ok() && NullStrike.settings(p).transport == StrikeSettings.Transport.PEARL && NullStrike.settings(p).deploy != StrikeSettings.Deploy.PAIRS,
                                "switching to the pearl transport leaves no pairs cadence: " + pearl.text() + " " + NullStrike.settings(p).deploy);
                        var no = set(p, "null", "deploy", "pairs");
                        ctx.assertTrue(!no.ok() && no.text().contains("珍珠") && NullStrike.settings(p).deploy != StrikeSettings.Deploy.PAIRS, "the pearl transport refuses pairs: " + no.text());
                        var back = set(p, "null", "transport", "GATE");
                        ctx.assertTrue(back.ok() && NullStrike.settings(p).deploy == StrikeSettings.Deploy.PAIRS, "back on the gate transport the saved cadence is pairs again: " + NullStrike.settings(p).deploy);
                        job[0] = StrikeJob.create(ctx.getLevel(), ctx.absolutePos(new BlockPos(40, 1, 58)), gateSettings(GATES, StrikeSettings.Placement.SURFACE), p.getUUID(), null, "gametest", Rng.seeded(6101));
                        stage[0] = 1;
                    }
                    case 1 -> {
                        job[0].tick(server);
                        if (!job[0].all) return false;
                        ctx.assertTrue(job[0].opened == GATES, "expected " + GATES + " gates, opened " + job[0].opened);
                        units.addAll(LeaderOrderGameTests.units(server));
                        ctx.assertTrue(units.size() == ranks.length, "units " + units.size());
                        for (ServerPlayer u : units) u.addTag(StrikeJob.DEPLOY_TAG);
                        ctx.assertTrue(job[0].deploying.deploy(server, null) == null && job[0].plan.pairs(), "the round runs in pairs: " + job[0].plan);
                        stage[0] = 2;
                    }
                    case 2 -> {
                        job[0].tick(server);
                        record(job[0], units, exits, t);
                        for (ServerPlayer u : units) {
                            String name = u.getName().getString();
                            if (exits.containsKey(name) && !stepped.containsKey(name) && NullArmy.unitOf(u).gateStep == null) stepped.put(name, t - exits.get(name).tick());
                        }
                        if (!job[0].roundDone) {
                            ctx.assertTrue(job[0].battle < 400, "pairs still running at battle " + job[0].battle + ", exits " + exits);
                            return false;
                        }
                        Map<String, String> brief = new TreeMap<>();
                        for (var e : exits.entrySet()) brief.put(e.getKey(), "gate " + e.getValue().gate() + " battle " + e.getValue().battle() + " cell " + e.getValue().cell().toShortString()
                                + " step done after " + stepped.get(e.getKey()));
                        SoldierGameTests.log("AC-DEPLOY-PAIRS-NULL: exits %s, round done at battle %d", brief, job[0].battle);
                        // 第一对走到门前第 2 格就算走开：下一对在最短间隔那一 tick 就出，不用等到上限
                        for (Exit e : exits.values()) ctx.assertTrue(e.battle() == 0 || e.battle() < GateRules.forFaction("null").pairWait(),
                                "the next pair leaves once the last one has walked clear, not by the time limit: " + e);
                        ctx.assertTrue(exits.size() == ranks.length, "all eight left the gates: " + exits.size());
                        assertPairs(ctx, "pairs", exits, 2, GateRules.forFaction("null").pairGap());
                        String cmdr = null;
                        for (ServerPlayer u : units) if (ArmyFixtures.isCommander(u.getName().getString())) cmdr = u.getName().getString();
                        ctx.assertTrue(cmdr != null && exits.get(cmdr).battle() == 0, "the commander is in the first pair: " + exits.get(cmdr));
                        // 对照：只把节奏改回分批
                        NullStrike.settings(p).deploy = StrikeSettings.Deploy.BATCH;
                        exits.clear();
                        for (ServerPlayer u : units) u.addTag(StrikeJob.DEPLOY_TAG);
                        ctx.assertTrue(job[0].deploying.deploy(server, null) == null && job[0].plan.batch(), "control: the same ring in batches: " + job[0].plan);
                        stage[0] = 3;
                    }
                    case 3 -> {
                        job[0].tick(server);
                        record(job[0], units, exits, t);
                        if (!job[0].roundDone) {
                            ctx.assertTrue(job[0].battle < 400, "control still running at battle " + job[0].battle);
                            return false;
                        }
                        int first = exits.values().stream().mapToInt(Exit::battle).min().orElse(-1);
                        SoldierGameTests.log("AC-DEPLOY-PAIRS-NULL control: exits %s", exits);
                        ctx.assertTrue(exits.size() == ranks.length && first == DeployPlan.FIRST, "control: in batches the first wave leaves at battle 40, not 0: " + first);
                        for (Exit e : exits.values()) ctx.assertTrue((e.battle() - DeployPlan.FIRST) % 20 == 0, "control: every exit is on a wave tick: " + e);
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

    /**
     * S6.3：成对出门的兵，前方两格安全时先走到门前第 2 格，走到之后才第一次读编队命令（orderHeard 一直是空的）。
     * 对照一（只差地形）：同样成对，悬空的门——门前第 2 格没有地面——没有这个点，出门后第一次决策就读到命令。
     * 对照二（判定本身）：平地上那个点存在；把它脚下换成岩浆、身位里放火、把脚下挖掉，都没有了
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_deploy_pairs_step", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2000)
    public void aPairStepsTwoBlocksOutBeforeTakingOrders(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        ServerLevel w = ctx.getLevel();
        int[] stage = {0};
        StrikeJob[] job = {null};
        Map<String, Exit> exits = new HashMap<>();
        Map<String, long[]> heard = new HashMap<>();   // 名字 → {第一次读到命令的 tick, 那一刻离那个点的距离 × 1000, 那一刻点清掉了没有}
        List<ServerPlayer> units = new ArrayList<>(), first = new ArrayList<>(), second = new ArrayList<>();
        LeaderOrderGameTests.army(ctx, 6102, "gt_pairs_step", 4, (p, t) -> {
            try {
                switch (stage[0]) {
                    case 0 -> {
                        NullStrike.settings(p).deploy = StrikeSettings.Deploy.PAIRS;
                        job[0] = StrikeJob.create(w, ctx.absolutePos(new BlockPos(40, 1, 58)), gateSettings(1, StrikeSettings.Placement.SURFACE), p.getUUID(), null, "gametest", Rng.seeded(6102));
                        stage[0] = 1;
                    }
                    case 1 -> {
                        job[0].tick(server);
                        if (!job[0].all) return false;
                        units.addAll(LeaderOrderGameTests.units(server));
                        ctx.assertTrue(job[0].opened == 1 && units.size() == 4, "fixture: one gate, four soldiers: " + job[0].opened + " / " + units.size());
                        // 对照二：判定本身
                        for (int col = 0; col < 2; col++) {
                            Vec3 to = GtGates.pairStep(job[0], 0, col);
                            ctx.assertTrue(to != null, "flat ground: column " + col + " has a point two blocks out");
                            BlockPos feet = BlockPos.containing(to);
                            ctx.assertTrue(Math.abs(feet.getX() - GtGates.pairSpawn(job[0], 0, col).getX()) + Math.abs(feet.getZ() - GtGates.pairSpawn(job[0], 0, col).getZ()) == 0,
                                    "on a ground gate the point is the column's own landing cell, the second block out of the frame: " + feet + " vs " + GtGates.pairSpawn(job[0], 0, col));
                            var floor = w.getBlockState(feet.below());
                            w.setBlockAndUpdate(feet.below(), Blocks.LAVA.defaultBlockState());
                            ctx.assertTrue(GtGates.pairStep(job[0], 0, col) == null, "lava underfoot: no point");
                            w.setBlockAndUpdate(feet.below(), Blocks.MAGMA_BLOCK.defaultBlockState());
                            ctx.assertTrue(GtGates.pairStep(job[0], 0, col) == null, "a magma block underfoot: no point");
                            w.setBlockAndUpdate(feet.below(), Blocks.AIR.defaultBlockState());
                            ctx.assertTrue(GtGates.pairStep(job[0], 0, col) == null, "a drop: no point");
                            w.setBlockAndUpdate(feet.below(), floor);
                            w.setBlockAndUpdate(feet, Blocks.FIRE.defaultBlockState());
                            ctx.assertTrue(GtGates.pairStep(job[0], 0, col) == null, "fire in the way: no point");
                            w.setBlockAndUpdate(feet, Blocks.AIR.defaultBlockState());
                            ctx.assertTrue(GtGates.pairStep(job[0], 0, col) != null, "restored: the point is back");
                        }
                        first.addAll(units.subList(0, 2));
                        second.addAll(units.subList(2, 4));
                        for (ServerPlayer u : first) u.addTag(StrikeJob.DEPLOY_TAG);
                        ctx.assertTrue(job[0].deploying.deploy(server, null) == null && job[0].plan.pairs(), "the round runs in pairs: " + job[0].plan);
                        stage[0] = 2;
                    }
                    case 2, 4 -> {
                        List<ServerPlayer> group = stage[0] == 2 ? first : second;
                        job[0].tick(server);
                        record(job[0], group, exits, t);
                        for (ServerPlayer u : group) {
                            String name = u.getName().getString();
                            Exit e = exits.get(name);
                            BotUnit unit = NullArmy.unitOf(u);
                            if (e == null || heard.containsKey(name)) continue;
                            if (unit.orderHeard == null) {
                                ctx.assertTrue(t - e.tick() < 200, name + " never read its squad's order after leaving the gate");
                                continue;
                            }
                            double d = e.step() == null ? -1 : Math.hypot(u.getX() - e.step().at().x(), u.getZ() - e.step().at().z());
                            heard.put(name, new long[]{t, Math.round(d * 1000), unit.gateStep == null ? 1 : 0});
                        }
                        if (group.stream().anyMatch(u -> !heard.containsKey(u.getName().getString()))) return false;
                        for (ServerPlayer u : group) {
                            String name = u.getName().getString();
                            Exit e = exits.get(name);
                            long[] h = heard.get(name);
                            SoldierGameTests.log("AC-DEPLOY-PAIRS-STEP %s %s: out at battle %d, step %s, first order read %d ticks later at %.2f from the point",
                                    stage[0] == 2 ? "ground" : "hover", name, e.battle(), e.step() == null ? "none" : "yes", h[0] - e.tick(), h[1] / 1000.0);
                            if (stage[0] == 2) {
                                ctx.assertTrue(e.step() != null, "flat ground: " + name + " got a point to walk to as it left the gate");
                                ctx.assertTrue(h[2] == 1 && h[1] / 1000.0 < 1.0, name + " read its first order only once it stood on the point: " + h[1] / 1000.0 + " away");
                                ctx.assertTrue(h[0] - e.tick() >= 3 && h[0] - e.tick() < UnitOrders.GateStep.TICKS,
                                        name + " walked there (not at once, not by the time limit): " + (h[0] - e.tick()) + " ticks");
                            } else {
                                ctx.assertTrue(e.step() == null && h[0] - e.tick() <= 2, "control: no ground two blocks out of a hovering gate, so " + name
                                        + " reads its order on its first decision: step " + e.step() + ", " + (h[0] - e.tick()) + " ticks");
                            }
                        }
                        if (stage[0] == 4) {
                            job[0].abort();
                            return true;
                        }
                        // 对照一：换一圈悬空的门，另外两名
                        job[0].abort();
                        job[0] = StrikeJob.create(w, ctx.absolutePos(new BlockPos(40, 1, 58)), gateSettings(1, StrikeSettings.Placement.AIR), p.getUUID(), null, "gametest", Rng.seeded(6103));
                        stage[0] = 3;
                    }
                    case 3 -> {
                        job[0].tick(server);
                        if (!job[0].all) return false;
                        ctx.assertTrue(job[0].opened == 1 && GtGates.pairStep(job[0], 0, 0) == null && GtGates.pairStep(job[0], 0, 1) == null, "control: a hovering gate has no point two blocks out");
                        for (ServerPlayer u : second) u.addTag(StrikeJob.DEPLOY_TAG);
                        ctx.assertTrue(job[0].deploying.deploy(server, null) == null && job[0].plan.pairs(), "control: the hovering gate runs in pairs too: " + job[0].plan);
                        stage[0] = 4;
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

    private static void end(GameTestHelper ctx, ServerPlayer leader) {
        MinecraftServer server = ctx.getLevel().getServer();
        LeaderArmy a = LeaderArmy.byId(NETHER);
        if (a != null) {
            StealthDeployment.disbanded(server, a.faction);
            Dismissal.dismissAll(server, a);
        }
        if (leader != null) {
            io.github.noncontextual.playerecho.army.GtArmies.releaseHolder(leader.getUUID());
            TntBombard.resetForTests(leader.getUUID());
        }
        io.github.noncontextual.playerecho.army.GtArmies.forget(NETHER);
    }

    private static List<BotUnit> unitsOf(LeaderArmy army) {
        List<BotUnit> out = new ArrayList<>();
        for (BotUnit u : NullArmy.units().values()) if (!u.standalone() && LeaderArmy.ofUnit(u) == army) out.add(u);
        return out;
    }

    private static ItemStack find(ServerPlayer p, Item item) {
        for (int i = 0; i < p.getInventory().getContainerSize(); i++) if (p.getInventory().getItem(i).is(item)) return p.getInventory().getItem(i);
        return ItemStack.EMPTY;
    }

    private static String trim(ItemStack armour) {
        var t = armour.get(DataComponents.TRIM);
        return t == null ? "" : t.pattern().unwrapKey().map(k -> k.identifier().getPath()).orElse("?") + "/" + t.material().unwrapKey().map(k -> k.identifier().getPath()).orElse("?");
    }

    private static int level(MinecraftServer server, ItemStack stack, net.minecraft.resources.ResourceKey<net.minecraft.world.item.enchantment.Enchantment> key) {
        return stack.getEnchantments().getLevel(server.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(key));
    }

    private static int count(StrikePanel panel, StrikePanel.Control c) {
        return (int) Arrays.stream(PanelFixtures.cells(panel)).filter(x -> x == c).count();
    }

    /**
     * S6.4：下界王国的面板与信物都按阵营数据出。主面板第 2 行只有地狱门和 TNT 矿车、没有灰格、没有光效音效、标题不写时期；出兵页没有节奏格
     *（固定成对）、没有投送方式格，有出兵范围；生成页一个兵种、五名人物；命令不收别的节奏。信物是不会坏的黑旗盾（耐久 III、经验修补），主手潜行才开面板。
     * 对照：同一个人的 NULL 面板有生物轨道炮格、出兵页有节奏格
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_faction_nether_panel", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void theNetherKingdomPanelShowsTheGateAndTheMinecartOnly(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        LeaderPanelGameTests.run(ctx, "gt_nk_panel", LeaderPanelGameTests.singleArmy((leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            try {
                LeaderArmy a = LeaderArmy.nul(), nk = LeaderArmy.of(NETHER);
                if (phase[0] == 0) {
                    ItemStack token = Tokens.issue(server, nk);
                    FactionDefs.TokenDef def = FactionDefs.token(NETHER);
                    var patterns = token.get(DataComponents.BANNER_PATTERNS);
                    ctx.assertTrue(token.is(Items.SHIELD) && token.get(DataComponents.BASE_COLOR) == DyeColor.BLACK && (patterns == null || patterns.layers().isEmpty())
                            && token.has(DataComponents.UNBREAKABLE) && level(server, token, Enchantments.UNBREAKING) == 3 && level(server, token, Enchantments.MENDING) == 1
                            && !def.voidOnPop() && def.open().equals("sneakUse"), "the token is an unbreakable plain black shield with Unbreaking III and Mending: " + token);
                    ctx.assertTrue(!Tokens.opensPanel(token, false) && Tokens.opensPanel(token, true), "it opens the panel only when sneaking");
                    leader.getInventory().setItem(9, token);
                    at[0] = tick;
                    phase[0] = 1;
                    return false;
                }
                if (tick - at[0] < 5) return false;
                ctx.assertTrue(leader.getUUID().equals(nk.leader) && leader.getUUID().equals(a.leader), "fixture: he leads both armies");
                for (String f : io.github.noncontextual.playerecho.kits.Abilities.PER_LEADER)
                    ctx.assertTrue(io.github.noncontextual.playerecho.kits.Abilities.offered(NETHER, f) == (f.equals(io.github.noncontextual.playerecho.kits.Abilities.NETHER_GATE) || f.equals(io.github.noncontextual.playerecho.kits.Abilities.TNT_MINECART)), "by data the faction has the gate and the minecart only: " + f);
                for (String ability : List.of("witherCannon", "totemRecall", "spokeNight", "deathSound")) ctx.assertTrue(!io.github.noncontextual.playerecho.kits.Abilities.factionAbilities(NETHER).contains(ability), "no faction ability " + ability);
                StrikePanel.open(leader, nk);
                ctx.assertTrue(leader.containerMenu instanceof StrikePanel, "the panel opened");
                StrikePanel p = (StrikePanel) leader.containerMenu;
                ctx.assertTrue(p.army() == nk && StrikePanel.mainTitle(nk).equals("下界王国 " + PanelTitle.LEADER), "the title names the faction and no era: " + StrikePanel.mainTitle(nk));
                ctx.assertTrue(PanelFixtures.cells(p)[StrikePanel.GATE_CELL] == StrikePanel.Control.GATE && PanelFixtures.cells(p)[StrikePanel.GATE_CELL + 1] == StrikePanel.Control.TNT, "row 2 starts with the gate and the minecart");
                for (int i = StrikePanel.GATE_CELL + 2; i < StrikePanel.GATE_CELL + 9; i++) ctx.assertTrue(PanelFixtures.cells(p)[i] == null && filler(p, i), "the rest of row 2 is empty: cell " + i + " " + PanelFixtures.cells(p)[i]);
                for (int i = 0; i < 54; i++) ctx.assertTrue(!p.getSlot(i).getItem().is(Items.GRAY_STAINED_GLASS_PANE), "no grey cell on the main panel: cell " + i);
                ctx.assertTrue(count(p, StrikePanel.Control.SPOKE) == 0 && count(p, StrikePanel.Control.SOUND) == 0 && count(p, StrikePanel.Control.MOB_ORBITAL) == 0
                        && count(p, StrikePanel.Control.CANNON) == 0 && count(p, StrikePanel.Control.STAGE) == 1 && count(p, StrikePanel.Control.DEPLOY) == 1, "no light, sound, mob orbital or cannon cell");
                var lore = LoreAsserts.raw(p.getSlot(StrikePanel.DEPLOY_CELL).getItem());
                String text = lore == null ? "" : lore.lines().stream().map(net.minecraft.network.chat.Component::getString).reduce("", (x, y) -> x + "|" + y);
                ctx.assertTrue(StrikeSettings.Deploy.PAIRS.label.equals(LoreAsserts.kv(p.getSlot(StrikePanel.DEPLOY_CELL).getItem(), "节奏")) && !text.contains("每批"), "the deploy cell says the cadence is pairs: " + text);
                // 出兵页
                StrikePanel.openFeature(leader, StrikePanel.View.DEPLOYMENT);
                StrikePanel d = (StrikePanel) leader.containerMenu;
                StrikeSettings s = NullStrike.settings(leader, nk);
                // 作者 11-15「clown 也可以三种出兵」：三种节奏都能选，没存过设置时缺省成对
                ctx.assertTrue(s.transport == StrikeSettings.Transport.GATE && s.deploy == StrikeSettings.Deploy.PAIRS && s.cadence(GateRules.forFaction(NETHER)) == StrikeSettings.Deploy.PAIRS,
                        "a fresh Nether Kingdom setting starts with pairs: " + s.deploy + " / " + s.cadence(GateRules.forFaction(NETHER)));
                ctx.assertTrue(cadence(d).contains("成对"), "the cadence cell is drawn and shows pairs: " + cadence(d));
                for (StrikePanel.Control c : new StrikePanel.Control[]{StrikePanel.Control.TRANSPORT, StrikePanel.Control.DEPLOY_ROD, StrikePanel.Control.EQUIPMENT_RECOVERY})
                    ctx.assertTrue(filler(d, PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, c)), "the deployment page does not draw " + c + ": " + cell(d, c));
                ctx.assertTrue(cell(d, StrikePanel.Control.DEPLOY_SCOPE).equals("出兵范围") && LoreAsserts.current(d.getSlot(PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.DEPLOY_SCOPE)).getItem()) != null, "it draws the deploy scope: " + cell(d, StrikePanel.Control.DEPLOY_SCOPE));
                leader.closeContainer();
                var batch = set(leader, NETHER, "deploy", "batch");
                ctx.assertTrue(batch.ok() && NullStrike.settings(leader, nk).cadence(GateRules.forFaction(NETHER)) == StrikeSettings.Deploy.BATCH, "the command takes batch too: " + batch.text());
                var back = set(leader, NETHER, "deploy", "pairs");
                ctx.assertTrue(back.ok() && NullStrike.settings(leader, nk).cadence(GateRules.forFaction(NETHER)) == StrikeSettings.Deploy.PAIRS, "and back to pairs: " + back.text());
                // 生成页
                StrikePanel.open(leader, nk);
                StrikePanel.openFeature(leader, StrikePanel.View.ARMY);
                StrikePanel g = (StrikePanel) leader.containerMenu;
                TroopFixture[] roster = TroopFixture.roster(NETHER);
                var persons = SquadPersons.of(NETHER);
                ctx.assertTrue(roster.length == 1 && PanelFixtures.cells(g)[StrikePanel.RANK_ROW] == StrikePanel.Control.RANK && PanelFixtures.cells(g)[StrikePanel.RANK_ROW + 1] != StrikePanel.Control.RANK
                        && g.getSlot(StrikePanel.RANK_ROW).getItem().getHoverName().getString().startsWith(roster[0].label),
                        "one troop cell, named after its Bot (" + roster[0].label + "): " + g.getSlot(StrikePanel.RANK_ROW).getItem().getHoverName().getString());
                ctx.assertTrue(persons.size() == 5, "five persons: " + persons.size());
                for (int i = 0; i < 5; i++) ctx.assertTrue(PanelFixtures.cells(g)[StrikePanel.POSITION_ROW + i] == StrikePanel.Control.POSITION
                        && g.getSlot(StrikePanel.POSITION_ROW + i).getItem().getHoverName().getString().contains(persons.get(i).name()), "person cell " + i + " is " + persons.get(i).name());
                // 对照：NULL 面板
                StrikePanel.open(leader, a);
                StrikePanel n = (StrikePanel) leader.containerMenu;
                ctx.assertTrue(count(n, StrikePanel.Control.MOB_ORBITAL) == 1 && count(n, StrikePanel.Control.CANNON) == 1, "control: the NULL main panel has the mob orbital and the wither cannon");
                StrikePanel.openFeature(leader, StrikePanel.View.DEPLOYMENT);
                ctx.assertTrue(!filler((StrikePanel) leader.containerMenu, PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.DEPLOY_MODE)), "control: the NULL deployment page has the cadence cell");
                leader.closeContainer();
                end(ctx, leader);
                return true;
            } catch (RuntimeException failed) {
                end(ctx, leader);
                throw failed;
            }
        }));
    }

    /**
     * S6.4：领 ClownPierce 的首领 kit 当上下界王国的首领（NULL 图腾还在）；生成 4 名下界士兵和人物 4Blaze：装备按 wiki（下界合金、Silence 纹饰红石 / 金、
     * 下界合金剑、盾、方块是下界岩），都在自己的池里。开门出兵：设置里存的节奏还是缺省的分批，实际成对——每座门一次 2 名、两格，相邻两次至少隔 20 tick。
     * 同场带着出兵标签的 NULL 兵不从这圈门出去
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_faction_nether_deploy", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void theNetherKingdomWalksOutOfItsGatesInPairs(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        int[] stage = {0};
        long[] at = {0};
        StrikeJob[] job = {null};
        ServerPlayer[] lead = {null};
        Map<String, Exit> exits = new HashMap<>();
        List<ServerPlayer> units = new ArrayList<>(), nullUnits = new ArrayList<>();
        LeaderOrderGameTests.army(ctx, 6104, "gt_nk_deploy", 1, (p, t) -> {
            lead[0] = p;
            try {
                LeaderArmy nk = LeaderArmy.of(NETHER);
                switch (stage[0]) {
                    case 0 -> {
                        FactionDefs.Leader owner = FactionDefs.leaderKitOwner("person:ClownPierce.nether_leader");
                        ctx.assertTrue(owner != null && NETHER.equals(owner.faction()) && "clownpierce".equals(owner.id()),
                                "person:ClownPierce.nether_leader is the Nether Kingdom's leader kit by data: " + (owner == null ? null : owner.faction() + "/" + owner.id()));
                        nullUnits.addAll(LeaderOrderGameTests.units(server));
                        String no = GtFixtures.claim(p, "nether", null, "person:ClownPierce.nether_leader");
                        ctx.assertTrue(no == null, "claiming the leader kit succeeds: " + no);
                        at[0] = t;
                        stage[0] = 1;
                    }
                    case 1 -> {
                        if (t - at[0] < 5) return false;
                        ctx.assertTrue(p.getUUID().equals(nk.leader) && Tokens.carries(p, NETHER) && Tokens.carries(p, "null") && NETHER.equals(Tokens.validArmy(p.getOffhandItem())),
                                "he leads the Nether Kingdom, its shield is in the off hand, and he still carries the NULL totem: " + p.getOffhandItem());
                        StrikeSettings s = NullStrike.settings(p, nk);
                        s.clearGeneration();
                        s.setCount(TroopFixture.roster(NETHER)[0].bot, 4);
                        s.toggle(BLAZE.row(), true);
                        String said = GenerationDraft.stageNew(p, s, s, nk).text();
                        ctx.assertTrue(said.contains("已生成 5 名"), "the army stages five: " + said);
                        at[0] = t;
                        stage[0] = 2;
                    }
                    case 2 -> {
                        List<BotUnit> mine = unitsOf(nk);
                        if (mine.size() < 5 || BotSpawning.joining() > 0 || mine.stream().anyMatch(u -> server.getPlayerList().getPlayer(u.id) == null || server.getPlayerList().getPlayer(u.id).tickCount < 10)) {
                            ctx.assertTrue(t - at[0] < 600, "the soldiers never came online: " + mine.size());
                            return false;
                        }
                        TroopFixture soldier = TroopFixture.roster(NETHER)[0];
                        int plain = 0;
                        for (BotUnit u : mine) {
                            ServerPlayer q = server.getPlayerList().getPlayer(u.id);
                            units.add(q);
                            ItemStack head = q.getItemBySlot(EquipmentSlot.HEAD);
                            String what = q.getName().getString() + ": head " + head + " trim " + trim(head);
                            ctx.assertTrue(head.is(Items.NETHERITE_HELMET) && !find(q, Items.NETHERITE_SWORD).isEmpty() && !find(q, Items.SHIELD).isEmpty() && !find(q, Items.NETHERRACK).isEmpty(), what);
                            if (u.spec.placement().troop()) {
                                plain++;
                                ctx.assertTrue(TroopFixture.of(u) == soldier && trim(head).equals("silence/redstone")
                                        && Integer.valueOf(TroopFixture.pool(soldier)).equals(nk.members.get(q.getName().getString().toLowerCase(Locale.ROOT))), what + " pool " + nk.members.get(q.getName().getString().toLowerCase(Locale.ROOT)));
                            } else ctx.assertTrue(BLAZE.bot().equals(u.spec.bot()) && q.getName().getString().equals(BLAZE.nick()) && trim(head).equals("silence/gold"), what);
                        }
                        ctx.assertTrue(plain == 4 && TroopFixture.pool(soldier) == 28, "four Nether soldiers in pool 28 and one person");
                        job[0] = StrikeJob.create(ctx.getLevel(), ctx.absolutePos(new BlockPos(40, 1, 58)), gateSettings(GATES, StrikeSettings.Placement.SURFACE), p.getUUID(), null, "gametest", Rng.seeded(6104));
                        job[0].army = nk;
                        stage[0] = 3;
                    }
                    case 3 -> {
                        // 门还一座都没开就下令出兵（「门全开后开始」）：成对的每门记录要跟着门数长
                        ctx.assertTrue(!job[0].all && job[0].opened == 0, "fixture: the order is given before any gate is open");
                        for (ServerPlayer u : nullUnits) u.addTag(StrikeJob.DEPLOY_TAG);
                        ctx.assertTrue(job[0].deploying.deploy(server, null) == null, "deploy refused");
                        // 作者 11-15「clown 也可以三种出兵」：没存过设置时缺省成对
                        ctx.assertTrue(job[0].plan.pairs() && NullStrike.settings(p, nk).deploy == StrikeSettings.Deploy.PAIRS && job[0].requested == 5,
                                "a fresh Nether Kingdom setting deploys in pairs; five to send: " + job[0].plan + " " + job[0].requested);
                        stage[0] = 4;
                    }
                    case 4 -> {
                        job[0].tick(server);
                        record(job[0], units, exits, t);
                        if (!job[0].roundDone) {
                            ctx.assertTrue(job[0].battle < 400, "still sending at battle " + job[0].battle + ", exits " + exits);
                            return false;
                        }
                        SoldierGameTests.log("AC-FACTION-NETHER-DEPLOY: exits %s, round done at battle %d", exits, job[0].battle);
                        ctx.assertTrue(exits.size() == 5, "all five left the gates: " + exits.size());
                        Map<String, Exit> full = new HashMap<>(exits);
                        // 五名、两座门：两对加落单的一名；落单的那一次只有 1 名，别的都是 2 名并排
                        Map<String, Integer> sizes = new HashMap<>();
                        for (Exit e : exits.values()) sizes.merge(e.gate() + "@" + e.battle(), 1, Integer::sum);
                        ctx.assertTrue(sizes.values().stream().filter(n -> n == 2).count() == 2 && sizes.values().stream().filter(n -> n == 1).count() == 1, "two pairs and one single: " + sizes);
                        full.values().removeIf(e -> sizes.get(e.gate() + "@" + e.battle()) == 1);
                        assertPairs(ctx, "nether", full, 2, GateRules.forFaction(NETHER).pairGap());
                        for (ServerPlayer u : nullUnits)
                            ctx.assertTrue(u.getTags().contains(StrikeJob.DEPLOY_TAG), "the NULL soldier carrying the deploy tag did not leave through the Nether Kingdom's gates");
                        job[0].abort();
                        end(ctx, p);
                        return true;
                    }
                    default -> {
                    }
                }
                return false;
            } catch (RuntimeException | AssertionError e) {
                if (job[0] != null && !job[0].finished) job[0].abort();
                end(ctx, lead[0]);
                throw e;
            }
        });
    }

    /**
     * S6.4：下界王国的门能喷 TNT 矿车。首领带着下界王国的信物开一圈悬空的门（属于下界王国），轰炸开始、有矿车喷出。
     * 对照：LAW 的时期数据里没有这项能力
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_faction_nether_tnt", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void theNetherKingdomGatesLaunchTntMinecarts(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        int[] stage = {0};
        long[] at = {0};
        StrikeJob[] job = {null};
        ServerPlayer[] lead = {null};
        LeaderOrderGameTests.army(ctx, 6105, "gt_nk_tnt", 1, (p, t) -> {
            lead[0] = p;
            try {
                LeaderArmy nk = LeaderArmy.of(NETHER);
                switch (stage[0]) {
                    case 0 -> {
                        TntBombard.resetForTests(p.getUUID());
                        p.getInventory().setItem(9, Tokens.issue(server, nk));
                        at[0] = t;
                        stage[0] = 1;
                    }
                    case 1 -> {
                        if (t - at[0] < 5) return false;
                        ctx.assertTrue(p.getUUID().equals(nk.leader), "fixture: he leads the Nether Kingdom");
                        ctx.assertTrue(io.github.noncontextual.playerecho.kits.Abilities.token(nk.preset()).refusal(io.github.noncontextual.playerecho.kits.Abilities.TNT_MINECART) == null && !io.github.noncontextual.playerecho.kits.Abilities.token(io.github.noncontextual.playerecho.army.TroopFixture.era("law", null)).allows(io.github.noncontextual.playerecho.kits.Abilities.TNT_MINECART),
                                "the Nether Kingdom's era has the minecart; control: LAW's has not");
                        job[0] = StrikeJob.create(ctx.getLevel(), ctx.absolutePos(new BlockPos(40, 1, 58)), gateSettings(GATES, StrikeSettings.Placement.AIR), p.getUUID(), null, "gametest", Rng.seeded(6105));
                        job[0].army = nk;
                        stage[0] = 2;
                    }
                    case 2 -> {
                        job[0].tick(server);
                        if (!job[0].all) return false;
                        var r = TntDeployment.fire(p, job[0], 6105);
                        ctx.assertTrue(r.ok() && TntBombard.running(p), "the bombardment starts from the Nether Kingdom's gates: " + r.text());
                        at[0] = t;
                        stage[0] = 3;
                    }
                    case 3 -> {
                        job[0].tick(server);
                        var run = TntBombard.last(p.getUUID());
                        if (run == null || run.spawned == 0) {
                            ctx.assertTrue(t - at[0] < 200, "no minecart left a gate within 200 ticks");
                            return false;
                        }
                        SoldierGameTests.log("AC-FACTION-NETHER-TNT: %d carts launched after %d ticks", run.spawned, t - at[0]);
                        TntBombard.stop(server, p.getUUID());
                        job[0].abort();
                        end(ctx, p);
                        return true;
                    }
                    default -> {
                    }
                }
                return false;
            } catch (RuntimeException | AssertionError e) {
                if (job[0] != null && !job[0].finished) job[0].abort();
                end(ctx, lead[0]);
                throw e;
            }
        });
    }
}
