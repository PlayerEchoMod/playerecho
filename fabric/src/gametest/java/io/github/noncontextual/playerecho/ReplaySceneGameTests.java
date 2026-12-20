package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.UnitFixtures;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.LedgeGuard;
import io.github.noncontextual.playerecho.dev.DescendLog;
import io.github.noncontextual.playerecho.dev.PvpBench;
import io.github.noncontextual.playerecho.brain.skill.mobility.Descend;
import io.github.noncontextual.playerecho.mixin.LivingEntityAccessor;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.GZIPInputStream;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;

/**
 * 录像回放场景：把作者录像里某一刻的真实地形（快照 + 截至那一刻的方块变化）、首领和兵的位置原样搬进测试世界，复现「在作者地图上才出」的问题。
 * 文件由录像解析导出（scratchpad export.py）：L 首领起点 / 落点，U 兵名与位置，P 方块名（按行号编号），R 一列里连续的同种方块（x z y0 y1 编号）；坐标都相对录像里的原点。
 * tower_1115：作者 11-15 录像 2026-11-15T11_32_48 第 11,100 tick——首领站在兵自己搭的末地石台面上（离地约 116 格、下面是丛林树冠），随后鞘翅下到 55 格外的地面；
 * 1,500 tick 后 46 名兵还在台面上。判：首领离开后 1,500 tick 内，台面上的兵 ≥ 50 % 下到录像里 130 格以下
 */
public class ReplaySceneGameTests {
    record Scene(double[] leader, List<String> names, List<Vec3> units, List<BlockState> palette, List<int[]> runs) {}

    static Scene load(String res) {
        var raw = ReplaySceneGameTests.class.getResourceAsStream(res);
        if (raw == null) throw new IllegalStateException("Replay terrain fixture " + res + " is excluded from public source distributions");
        try (var in = new BufferedReader(new InputStreamReader(new GZIPInputStream(raw), StandardCharsets.UTF_8))) {
            double[] leader = null;
            List<String> names = new ArrayList<>();
            List<Vec3> units = new ArrayList<>();
            List<BlockState> palette = new ArrayList<>();
            List<int[]> runs = new ArrayList<>();
            for (String line; (line = in.readLine()) != null; ) {
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] f = line.split(" ");
                switch (f[0]) {
                    case "L" -> leader = new double[]{Double.parseDouble(f[1]), Double.parseDouble(f[2]), Double.parseDouble(f[3]), Double.parseDouble(f[4]), Double.parseDouble(f[5]), Double.parseDouble(f[6])};
                    case "U" -> { names.add(f[1]); units.add(new Vec3(Double.parseDouble(f[2]), Double.parseDouble(f[3]), Double.parseDouble(f[4]))); }
                    case "P" -> {
                        BlockState s = BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace(f[1])).defaultBlockState();
                        // 树叶不能腐烂（录像里的树干可能在区域外）
                        if (s.hasProperty(LeavesBlock.PERSISTENT)) s = s.setValue(LeavesBlock.PERSISTENT, true);
                        palette.add(s);
                    }
                    case "R" -> runs.add(new int[]{Integer.parseInt(f[1]), Integer.parseInt(f[2]), Integer.parseInt(f[3]), Integer.parseInt(f[4]), Integer.parseInt(f[5])});
                    default -> {}
                }
            }
            return new Scene(leader, names, units, palette, runs);
        } catch (Exception e) {
            throw new IllegalStateException(res, e);
        }
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_replay_tower_down", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3000)
    public void ac_replay_tower_down(GameTestHelper ctx) {
        reset(ctx, 9511);
        LedgeGuard.resetStats();
        DescendLog.ENTRIES.clear();
        DescendLog.EVENTS.clear();
        io.github.noncontextual.playerecho.brain.core.Prof.PROF.clear();
        io.github.noncontextual.playerecho.brain.core.Prof.profile = true;
        Scene sc = load("/replay/tower_1115.txt.gz");
        final int OY = 1;
        var world = ctx.getLevel();
        MinecraftServer server = world.getServer();
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
        for (int[] r : sc.runs()) {
            BlockState s = sc.palette().get(r[4]);
            for (int y = r[2]; y <= r[3]; y++) world.setBlock(ctx.absolutePos(new BlockPos(r[0], y + OY, r[1])), s, flags);
        }
        double[] L = sc.leader();
        Vec3 top = new Vec3(L[0], L[1] + OY, L[2]), land = new Vec3(L[3], L[4] + OY, L[5]);
        String leader = "gt_m_rt";
        Vec3 m0 = ctx.absoluteVec(top);
        GtBots.spawn(server, leader, m0, -90f, 0, world.dimension().identifier());
        int n = sc.units().size();
        boolean[] spawned = {false};
        ReplayTowerDiagnostics[] cohort = {null};
        long[] t0 = {-1};
        final double DOWN = 130 - 70 + OY;
        int endTick = Boolean.getBoolean("playerecho.towerTail") ? 2600 : 1600;
        log("AC-REPLAY-TOWER %d runs, %d soldiers on the deck", sc.runs().size(), n);
        ctx.failIfEver(() -> {
            ServerPlayer m = server.getPlayerList().getPlayerByName(leader);
            if (m == null) return;
            if (!spawned[0]) {
                if (!m.onGround()) return;
                // 录像里的指挥官（____X____）带鞘翅和烟花：照指挥官生成，量它们飞不飞下来
                List<String> initialNames = new ArrayList<>();
                for (int i = 0; i < sc.units().size(); i++) {
                    spawn(ctx, sc.units().get(i).add(0, OY, 0), 90f, sc.names().get(i).matches("____.____") ? TroopFixture.COMMANDER : TroopFixture.SOLDIER, m.getUUID());
                    initialNames.add(BotSpawning.lastSpawned);
                }
                cohort[0] = new ReplayTowerDiagnostics(ctx, initialNames, sc.names());
                spawned[0] = true;
                return;
            }
            List<ServerPlayer> us = new ArrayList<>();
            cohort[0].observe(ctx.getTick(), DOWN);
            var box = ctx.getBounds().inflate(200, 400, 200);
            for (ServerPlayer q : world.players()) if (NullArmy.isUnit(q.getName().getString()) && box.contains(q.position())) us.add(q);
            if (t0[0] < 0) {
                if (ctx.getTick() % 40 == 0) log("AC-REPLAY-TOWER waiting: %d / %d online", us.size(), n);
                if (us.size() < n * 0.9) return;
                t0[0] = ctx.getTick();
            }
            long t = ctx.getTick() - t0[0];
            m.snapTo(ctx.absoluteVec(t < 100 ? top : land));
            m.setOnGround(true);
            if (t % 20 == 0) cohort[0].sample(t, DOWN, top.y - 3, t == 1600 || t == endTick);
            if (endTick > 1600 && t >= 1600) cohort[0].observeTail(t, DOWN, m.getUUID(), t == endTick);
            if (t % 100 != 0) return;
            int down = 0, deck = 0, mid = 0, sneak = 0;
            Map<String, Integer> held = new TreeMap<>(), branch = new TreeMap<>();
            for (ServerPlayer q : us) {
                double y = ctx.relativeVec(q.position()).y;
                if (y < DOWN) down++; else if (y > top.y - 3) deck++; else mid++;
                if (q.isShiftKeyDown()) sneak++;
                held.merge(q.getMainHandItem().isEmpty() ? "air" : q.getMainHandItem().getItem().toString().replace("minecraft:", ""), 1, Integer::sum);
                BotUnit u = NullArmy.unitOf(q);
                if (u != null) branch.merge(u.followBranch, 1, Integer::sum);
            }
            int cmd = 0, cmdDown = 0;
            for (ServerPlayer q : us) {
                BotUnit u = NullArmy.unitOf(q);
                if (u == null || TroopFixture.of(u) != TroopFixture.COMMANDER) continue;
                cmd++;
                if (ctx.relativeVec(q.position()).y < DOWN) cmdDown++;
            }
            log("AC-REPLAY-TOWER t=%d down %d mid %d deck %d / %d | commanders down %d / %d | sneaking %d | held %s | branch %s", t, down, mid, deck, us.size(), cmdDown, cmd, sneak, held, branch);
            if (t % 400 == 0) for (ServerPlayer q : us) {
                BotUnit u = NullArmy.unitOf(q);
                if (u == null || TroopFixture.of(u) != TroopFixture.COMMANDER || ctx.relativeVec(q.position()).y < DOWN || u.shadow == null) continue;
                var dsc = u.shadow.descend;
                log("AC-REPLAY-TOWER t=%d commander %s at %s ground=%s glide=%s chest=%s lift=%s descend %s/%s/%s noMethod=%s nav %s", t, q.getName().getString(), ctx.relativeVec(q.position()),
                        q.onGround(), q.isFallFlying(), q.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).getItem(), u.shadow.mace == null ? "-" : u.shadow.mace.lift.state(),
                        dsc == null ? "-" : dsc.active(), dsc == null ? "-" : dsc.method(), dsc == null ? "-" : dsc.phaseName(), dsc == null ? "-" : dsc.noMethod(),
                        u.nav().descendWish.descendDebug(ctx.getLevel().getServer().getTickCount()));
            }
            if (t % 400 == 0) {
                log("AC-REPLAY-TOWER t=%d ledge: %s", t, LedgeGuard.report());
                Map<String, Integer> outs = new TreeMap<>(), evs = new TreeMap<>();
                synchronized (DescendLog.ENTRIES) { for (var e : DescendLog.ENTRIES) outs.merge(e.method() + ":" + e.outcome(), 1, Integer::sum); }
                synchronized (DescendLog.EVENTS) { for (var e : DescendLog.EVENTS) evs.merge(e.what().split(" ")[0] + (e.what().startsWith("rescue") ? " " + e.what().split(" ")[1] : ""), 1, Integer::sum); }
                log("AC-REPLAY-TOWER t=%d descend outcomes %s events %s", t, outs, evs);
                if (t == 800) {
                    String who = null;
                    synchronized (DescendLog.ENTRIES) { for (var e : DescendLog.ENTRIES) if (e.outcome() == io.github.noncontextual.playerecho.brain.skill.mobility.Descend.Outcome.ABORTED) { who = e.bot(); break; } }
                    if (who != null) {
                        StringBuilder sb = new StringBuilder();
                        synchronized (DescendLog.EVENTS) { for (var e : DescendLog.EVENTS) if (e.bot().equals(who) && sb.length() < 1800) sb.append(" | ").append(e.tick()).append(' ').append(e.what()); }
                        synchronized (DescendLog.ENTRIES) { for (var e : DescendLog.ENTRIES) if (e.bot().equals(who)) sb.append(" | END ").append(e.tick()).append(' ').append(e.outcome()).append(" after ").append(e.ticks()); }
                        log("AC-REPLAY-TOWER t=%d trace %s%s", t, who, sb);
                    }
                    var g0 = us.isEmpty() ? null : NullArmy.unitOf(us.get(0));
                    for (ServerPlayer q : us) {
                        BotUnit u = NullArmy.unitOf(q);
                        if (u == null || u.shadow == null || UnitFixtures.gates(u.shadow) == null || !q.getName().getString().equals(who)) continue;
                        for (var st : UnitFixtures.gates(u.shadow).stallLog()) log("AC-REPLAY-TOWER t=%d stall %s %s", t, who, st);
                    }
                }
                Map<String, Long> leaves = new TreeMap<>();
                io.github.noncontextual.playerecho.brain.core.Prof.PROF.forEach((key, v) -> { if (key.startsWith("needLeave:") || key.startsWith("revokeTakeover:")) leaves.put(key, v[1]); });
                int stalls = 0;
                for (ServerPlayer q : us) { BotUnit u = NullArmy.unitOf(q); var g = u == null || u.shadow == null ? null : UnitFixtures.gates(u.shadow); if (g != null) stalls += g.stalls("descend"); }
                log("AC-REPLAY-TOWER t=%d descend stall-ends %d; need changes %s", t, stalls, leaves);
                // 半空里蹲着的兵：谁在管腿、边缘意图、拦了几次跳、挂边 / 被挤 tick
                int k = 0;
                for (ServerPlayer q : us) {
                    double y = ctx.relativeVec(q.position()).y;
                    if (y >= DOWN && k++ < 8) {
                        BotInput in = BotInput.of(q);
                        BotUnit u = NullArmy.unitOf(q);
                        var dsc = u == null || u.shadow == null ? null : u.shadow.descend;
                        log("AC-REPLAY-TOWER t=%d stuck %s at %s ground=%s moveBy=%s leg=%s holds=%d hangs=%d crowd=%d takeoffs=%d branch=%s nav=%s descend wanted=%s active=%s method=%s phase=%s noMethod=%s",
                                t, q.getName().getString(), ctx.relativeVec(q.position()), q.onGround(), in.moveBy, in.leg, in.ledge.holds, in.ledge.hangs, in.crowdGuard, in.ledge.takeoffs,
                                u == null ? "-" : u.followBranch, u == null ? "-" : u.nav().columnDebug(), u == null ? "-" : u.nav().descendWish.descendWanted(ctx.getLevel().getServer().getTickCount(), q),
                                dsc == null ? "-" : dsc.active(), dsc == null ? "-" : dsc.method(), dsc == null ? "-" : dsc.phaseName(), dsc == null ? "-" : dsc.noMethod());
                        log("AC-REPLAY-TOWER t=%d nav %s %s", t, q.getName().getString(), u == null ? "-" : u.nav().descendWish.descendDebug(ctx.getLevel().getServer().getTickCount()));
                    }
                }
            }
            if (t == endTick) {
                GtBots.kill(server, leader);
                io.github.noncontextual.playerecho.brain.core.Prof.profile = false;
            }
            if (t == 1600) {
                ctx.assertTrue(down >= Math.ceil(0.5 * us.size()), String.format(Locale.ROOT,
                        "AC-REPLAY-TOWER: only %d / %d soldiers came down below the canopy by t=1600 (deck %d, mid %d, sneaking %d, held %s, branch %s)",
                        down, us.size(), deck, mid, sneak, held, branch));
            }
            if (t == endTick) finish(ctx);
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_replay_tower_rim_shallow", structure = "fakesoldiers-gametest:arena_open", maxTicks = 500)
    public void ac_replay_tower_rim_shallow(GameTestHelper ctx) {
        replayTowerRim(ctx, "shallow", 34.29993337765336);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_replay_tower_rim_deep", structure = "fakesoldiers-gametest:arena_open", maxTicks = 500)
    public void ac_replay_tower_rim_deep(GameTestHelper ctx) {
        replayTowerRim(ctx, "deep", 34.16565565392375);
    }

    private void replayTowerRim(GameTestHelper ctx, String arm, double x) {
        reset(ctx, 9511);
        Scene scene = load("/replay/tower_1115.txt.gz");
        var world = ctx.getLevel();
        var server = world.getServer();
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
        for (int[] run : scene.runs()) {
            int z = run[1], column = run[0];
            if (!(column >= 27 && column <= 43 && z >= 24 && z <= 42)
                    && !(column >= 83 && column <= 90 && z >= 15 && z <= 22)) continue;
            BlockState state = scene.palette().get(run[4]);
            for (int y = run[2]; y <= run[3]; y++) world.setBlock(ctx.absolutePos(new BlockPos(column, y + 1, z)), state, flags);
        }
        double[] route = scene.leader();
        Vec3 low = new Vec3(route[3], route[4] + 1, route[5]);
        ctx.setBlock(BlockPos.containing(low).below(), Blocks.END_STONE);
        Vec3 high = ctx.absoluteVec(new Vec3(33.5, 182, 32.5));
        String leader = "gt_m_rim_" + arm.charAt(0);
        GtBots.spawn(server, leader, high, -90f, 0, world.dimension().identifier());

        class RimRun {
            final Vec3 start = new Vec3(x, 182, 36.2950058485294);
            String botName;
            long placed = -1, configured = -1;
            boolean lastGround, lastJump, launched, airPulse;
            int stood, eligibleRequests, guardStrips;

            void step() {
                var master = server.getPlayerList().getPlayerByName(leader);
                if (master == null) return;
                if (botName == null) {
                    if (!master.onGround()) return;
                    // The normal spin-up spawn rounds to two decimals. Keep support until placing the exact initial feet.
                    Vec3 spawnAt = ctx.absoluteVec(new Vec3(Math.min(x, 34.29), start.y, start.z));
                    ctx.assertTrue(GtFixtures.troop(world, spawnAt, 134.40504f,
                            TroopFixture.COMMANDER, master.getUUID(), true), "could not stage replay rim actor");
                    botName = BotSpawning.lastSpawned;
                    return;
                }
                var p = server.getPlayerList().getPlayerByName(botName);
                var unit = p == null ? null : NullArmy.unitOf(p);
                if (unit == null) return;
                if (placed < 0) {
                    GtStaging.enablePhysics(p);
                    ctx.assertTrue(!p.isSpectator() && unit.command.held(), "rim setup needs survival physics with the order still held");
                    p.getInventory().clearContent();
                    p.snapTo(ctx.absoluteVec(start));
                    placed = ctx.getTick();
                    return;
                }
                if (configured < 0) {
                    // A copied near-edge spawn can spend its first physics frames recovering. Start FOLLOW only after the staged body settles.
                    var shadow = unit.shadow;
                    boolean recovery = shadow != null && (shadow.mace.recovery.owned()
                            || shadow.descend != null && shadow.descend.active());
                    if (p.onGround() && p.position().distanceToSqr(ctx.absoluteVec(start)) < 1e-8 && !recovery) stood++;
                    else stood = 0;
                    if (stood < 3) {
                        ctx.assertTrue(ctx.getTick() - placed < 60, "staged rim actor did not stand at the recorded feet without recovery");
                        return;
                    }
                    p.getInventory().setItem(0, new ItemStack(Items.NETHERITE_SWORD));
                    p.getInventory().setItem(3, new ItemStack(Items.ELYTRA));
                    p.getInventory().setItem(7, new ItemStack(Items.FIREWORK_ROCKET, 37));
                    p.getInventory().setItem(8, new ItemStack(Items.ENDER_PEARL, 16));
                    p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
                    var habits = unit.habits.profile();
                    habits.override("tier.glide", 3);
                    habits.override("descend.only", "elytra");
                    habits.override("descend.hesitate", 0);
                    master.snapTo(ctx.absoluteVec(low));
                    PvpBench.release(p);
                    configured = ctx.getTick();
                    log("AC-TOWER-RIM arm=%s initial=%s absolute=%s leader=%s", arm, ctx.relativeVec(p.position()), p.position(), master.position());
                    return;
                }
                var d = unit.shadow == null ? null : unit.shadow.descend;
                var snap = unit.shadow == null ? null : unit.shadow.snap;
                var in = BotInput.of(p);
                boolean ground = p.onGround(), nativeJump = p.getLastClientInput().jump();
                boolean active = d != null && d.active() && d.method() == Descend.Method.ELYTRA;
                boolean canGlide = ((LivingEntityAccessor) p).fakesoldiers$canGlide();
                long age = ctx.getTick() - configured;
                var verdict = in.guard.last == null || in.guard.last.startsWith("dropHeld ") ? null : in.guard.cVerdict;
                boolean guardStripped = verdict != null && in.guard.cKeys.jump() && !in.guard.skippedNow
                        && verdict.changed() && !verdict.keys().jump() && !nativeJump;
                if (active || launched || age <= 4) {
                    var plan = in.guard.plan;
                    log("AC-TOWER-RIM arm=%s t=%d pos=%s vel=%s phase=%s decision=%s decisionGround=%s head=%d moveBy=%s jumpBy=%s leg=%s plan=%s guard=%s guardStripped=%s request=%s native=%s ground=%s glide=%s canGlideNow=%s chest=%s hand=%s order=%s",
                            arm, age, ctx.relativeVec(p.position()), p.getDeltaMovement(), d == null ? "-" : d.phaseName(), snap == null ? "-" : snap.tick,
                            snap == null ? "-" : snap.self.onGround, BrainProbe.legacyOf(in, "headTick", Integer.class), in.moveBy, in.jumpBy,
                            in.leg, plan == null ? "-" : plan.why(), in.guard.last, guardStripped, in.frame(), p.getLastClientInput(), ground, p.isFallFlying(),
                            canGlide, p.getItemBySlot(EquipmentSlot.CHEST).getItem(),
                            p.getMainHandItem().getItem(), unit.order());
                }
                if (!launched && lastGround && !ground && nativeJump && active && "descend".equals(in.jumpBy)) launched = true;
                if (launched && !lastGround && !lastJump && nativeJump && "descend".equals(in.jumpBy)) airPulse = true;
                if (launched && !lastGround && !ground && canGlide && in.frame().jump()) {
                    eligibleRequests++;
                    if (guardStripped) guardStrips++;
                }
                if (launched && p.isFallFlying()) {
                    GtBots.kill(server, leader);
                    ctx.assertTrue(airPulse && eligibleRequests > 0, "opening wings requires an actual eligible airborne input edge owned by Descend");
                    finish(ctx);
                    return;
                }
                if ((launched && ground) || age >= 200) {
                    GtBots.kill(server, leader);
                    throw error(ctx, "replay rim arm %s: launched=%s ground=%s airborneJump=%s eligibleRequests=%d guardStrips=%d",
                            arm, launched, ground, airPulse, eligibleRequests, guardStrips);
                }
                lastGround = ground;
                lastJump = nativeJump;
            }
        }
        RimRun run = new RimRun();
        ctx.failIfEver(run::step);
    }

    /** 录像里的兵种：____X____ 与两个人物（带鞘翅、烟花）按指挥官，Wraith 按名字 */
    private static final java.util.Set<String> WRAITHS = java.util.Set.of("Veil", "Shroud", "Haunt", "Lich", "Revenant", "Banshee", "Wraith", "Phantasm", "Gloam", "Umbra");

    private static TroopFixture rankOf(String name) {
        return WRAITHS.contains(name) ? TroopFixture.WRAITH : name.matches("____.____") || name.equals("_slicee") || name.equals("_________") ? TroopFixture.COMMANDER : TroopFixture.SOLDIER;
    }

    /**
     * roof_1115b：作者 11-15 晚录像 2026-11-15T15_18_29 第 100 tick——首领一直在 y≈199 的楼顶上（整局没下去），81 名兵在同一片楼顶。
     * 录像里第 150–250 tick Wraith、指挥官、人物一起放烟花冲到 y 270–284 再落回；第 262–290 tick 6 名兵站在楼顶上扔珍珠下到 y≈105；
     * 整局 40 tick 内掉 12 格以上 125 次。量：首领不动，1200 tick 里每次开鞘翅、每次下到楼顶 12 格以下时，谁在管腿、下高处 / 锤兵升空的状态、寻路的目的地
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_replay_roof_stay", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void ac_replay_roof_stay(GameTestHelper ctx) {
        reset(ctx, 9512);
        DescendLog.ENTRIES.clear();
        DescendLog.EVENTS.clear();
        Scene sc = load("/replay/roof_1115b.txt.gz");
        final int OY = 1;
        var world = ctx.getLevel();
        MinecraftServer server = world.getServer();
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
        for (int[] r : sc.runs()) {
            BlockState s = sc.palette().get(r[4]);
            for (int y = r[2]; y <= r[3]; y++) world.setBlock(ctx.absolutePos(new BlockPos(r[0], y + OY, r[1])), s, flags);
        }
        double[] L = sc.leader();
        Vec3 top = new Vec3(L[0], L[1] + OY, L[2]);
        String leader = "gt_m_rs";
        Vec3 m0 = ctx.absoluteVec(top);
        GtBots.spawn(server, leader, m0, -90f, 0, world.dimension().identifier());
        int n = sc.units().size();
        boolean[] spawned = {false};
        long[] t0 = {-1};
        Map<String, Boolean> gliding = new java.util.HashMap<>();
        java.util.Set<String> below = new java.util.HashSet<>();
        Map<String, Integer> glides = new TreeMap<>(), downs = new TreeMap<>();
        Map<String, java.util.ArrayDeque<String>> trail = new java.util.HashMap<>();
        int[] dumped = {0};
        Map<String, List<Double>> glidePitch = new java.util.HashMap<>();
        LedgeGuard.resetStats();
        // 每次下落把起跳前 48 tick 的按键、速度、离悬崖列的距离、身边人数打进日志（[ledge] trace）
        LedgeGuard.TRACE = true;
        log("AC-REPLAY-ROOF %d runs, %d soldiers on the roof", sc.runs().size(), n);
        ctx.failIfEver(() -> {
            ServerPlayer m = server.getPlayerList().getPlayerByName(leader);
            if (m == null) return;
            if (!spawned[0]) {
                if (!m.onGround()) return;
                for (int i = 0; i < sc.units().size(); i++) spawn(ctx, sc.units().get(i).add(0, OY, 0), 90f, rankOf(sc.names().get(i)), m.getUUID());
                spawned[0] = true;
                return;
            }
            List<ServerPlayer> us = new ArrayList<>();
            var box = ctx.getBounds().inflate(200, 400, 200);
            for (ServerPlayer q : world.players()) if (NullArmy.isUnit(q.getName().getString()) && box.contains(q.position())) us.add(q);
            if (t0[0] < 0) {
                if (us.size() < n * 0.9) return;
                t0[0] = ctx.getTick();
            }
            long t = ctx.getTick() - t0[0];
            m.snapTo(ctx.absoluteVec(top));
            m.setOnGround(true);
            int now = server.getTickCount();
            for (ServerPlayer q : us) {
                String name = q.getName().getString();
                BotUnit u = NullArmy.unitOf(q);
                if (u == null) continue;
                BotInput in0 = BotInput.of(q);
                var tr = trail.computeIfAbsent(name, k -> new java.util.ArrayDeque<>());
                int close = 0;
                for (ServerPlayer o : us) if (o != q && o.distanceToSqr(q) < 1.0) close++;
                tr.addLast(String.format(Locale.ROOT, "%d %s v=%.2f,%.2f,%.2f g=%s sn=%s fwd=%d leg=%s close=%d", t, ctx.relativeVec(q.position()), q.getDeltaMovement().x, q.getDeltaMovement().y, q.getDeltaMovement().z,
                        q.onGround(), q.isShiftKeyDown(), in0.forward, in0.leg, close));
                if (tr.size() > 12) tr.removeFirst();
                boolean g = q.isFallFlying(), was = gliding.getOrDefault(name, false);
                if (g) glidePitch.computeIfAbsent(name, k -> new ArrayList<>()).add((double) q.getXRot());
                gliding.put(name, g);
                double y = ctx.relativeVec(q.position()).y;
                boolean start = g && !was, down = y < top.y - 12 && below.add(name);
                if (!start && !down) continue;
                (start ? glides : downs).merge(TroopFixture.of(u).name(), 1, Integer::sum);
                BotInput in = BotInput.of(q);
                var dsc = u.shadow == null ? null : u.shadow.descend;
                log("AC-REPLAY-ROOF t=%d %s %s %s at %s held=%s leg=%s branch=%s lift=%s descend %s/%s/%s nav %s", t, start ? "GLIDE" : "DOWN", TroopFixture.of(u), name, ctx.relativeVec(q.position()),
                        q.getMainHandItem().getItem().toString().replace("minecraft:", ""), in.leg, u.followBranch,
                        u.shadow == null || u.shadow.mace == null ? "-" : u.shadow.mace.lift.state(), dsc == null ? "-" : dsc.active(), dsc == null ? "-" : dsc.method(), dsc == null ? "-" : dsc.phaseName(),
                        u.nav().descendWish.descendDebug(now));
                if (down && dumped[0]++ < 6) for (String row : tr) log("AC-REPLAY-ROOF trail %s %s", name, row);
            }
            if (t % 200 == 0) log("AC-REPLAY-ROOF t=%d glide starts %s, went 12+ below the roof %s (%d / %d)", t, glides, downs, below.size(), us.size());
            if (t == 1200) {
                Map<String, Integer> outs = new TreeMap<>();
                synchronized (DescendLog.ENTRIES) { for (var e : DescendLog.ENTRIES) outs.merge(e.method() + ":" + e.outcome(), 1, Integer::sum); }
                log("AC-REPLAY-ROOF descend outcomes %s", outs);
                log("AC-REPLAY-ROOF ledge: %s", LedgeGuard.report());
                // 滑翔俯仰：每名兵滑翔时的俯仰中位，再看这些中位分得多开（录像里普通兵全是 3°）
                List<Double> med = new ArrayList<>();
                for (var e : glidePitch.values()) if (e.size() >= 10) { var c = new ArrayList<>(e); java.util.Collections.sort(c); med.add(c.get(c.size() / 2)); }
                java.util.Collections.sort(med);
                log("AC-REPLAY-ROOF glide pitch medians n=%d %s", med.size(), med.stream().map(v -> String.format(Locale.ROOT, "%.0f", v)).toList());
                LedgeGuard.TRACE = false;
                GtBots.kill(server, leader);
                finish(ctx);
            }
        });
    }
}
