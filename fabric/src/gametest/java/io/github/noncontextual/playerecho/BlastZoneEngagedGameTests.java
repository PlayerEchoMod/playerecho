package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.TntDeployment;
import io.github.noncontextual.playerecho.weapons.TntBombard;
import io.github.noncontextual.playerecho.weapons.TntPlan;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.skill.reflex.BlastDefence;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.vehicle.minecart.MinecartTNT;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * R1126 H5（录像 13:40 份 00:54–00:58：首领 TNT 矿车轰炸自己正在打的敌人，一兵 83 tick 被炸 8 次）：首领的门圈悬在敌人上方，
 * 4 名兵在打这名敌人（轰炸目标 = 这名敌人，跟着他动），三波矿车。量每名兵被炸几次；每次被炸记下：在不在本兵算的轰炸区里（d < R）、
 * 防爆这一段的状态（没开 / 反应中 / 上一 tick 有没有申请）、最近一次爆点离区心多远——分 (a) 撤离断续 与 (b) 落点在推算区外
 */
public class BlastZoneEngagedGameTests {
    private static final int C = 40, TOP = 3;

    /** 首领的门圈（同 BossSummons / GateBatches：目标点固定在开门时的圈心）悬在敌人上方 16 格，平地 */
    @GameTest(environment = "fakesoldiers-gametest:ac_blast_zone_engaged", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ownBombardmentOnTheEnemyWeFightDoesNotKeepHittingUs(GameTestHelper ctx) {
        run(ctx, false);
    }

    /** 同上，圈里地面高低不平（录像那片是自然地形：1 格台阶、坑） */
    @GameTest(environment = "fakesoldiers-gametest:ac_blast_zone_engaged_rough", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ownBombardmentOnRoughGroundDoesNotKeepHittingUs(GameTestHelper ctx) {
        run(ctx, true);
    }

    /** 录像那一兵（13:40 份 00:54，-57 61 270）浮在一片 1 格深的水里打，岸比水面高 1 格 */
    @GameTest(environment = "fakesoldiers-gametest:ac_blast_zone_engaged_pond", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ownBombardmentWhileFightingInAPondDoesNotKeepHittingUs(GameTestHelper ctx) {
        run(ctx, false, true);
    }

    private static void run(GameTestHelper ctx, boolean rough) {
        run(ctx, rough, false);
    }

    private static void run(GameTestHelper ctx, boolean rough, boolean pond) {
        String foe = pond ? "gt_h5p_foe" : rough ? "gt_h5r_foe" : "gt_h5_foe";
        List<String> names = new ArrayList<>();
        StrikeJob[] job = {null};
        TntBombard.Run[] run = {null};
        int[] stage = {0}, start = {0}, endAt = {-1};
        Map<String, Float> hp = new HashMap<>();
        Map<String, Integer> hits = new HashMap<>(), latch0 = new HashMap<>();
        int[] kind = new int[4];
        Map<String, Integer> silent = new java.util.TreeMap<>();
        LeaderPanelGameTests.run(ctx, pond ? "gt_h5p_lead" : rough ? "gt_h5r_lead" : "gt_h5_lead", (leader, tick) -> {
            var server = ctx.getLevel().getServer();
            if (job[0] != null && !job[0].finished) job[0].tick(server);
            try {
                if (tick == 0) {
                    BlastDefenceGameTests.listen();
                    TntBombard.resetForTests(leader.getUUID());
                    for (int x = 0; x < 80; x++) for (int z = 0; z < 80; z++) {
                        for (int y = 0; y <= TOP; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE);
                        for (int y = TOP + 1; y < 24; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.AIR);
                        // 2 × 2 的 1 格台阶，约三分之一的地面（固定的散列，不抽签）
                        if (rough && Math.abs(x - C) < 26 && Math.abs(z - C) < 26 && Math.floorMod((x / 2) * 7919 + (z / 2) * 104729, 3) == 0)
                            ctx.setBlock(new BlockPos(x, TOP + 1, z), Blocks.STONE);
                        if (pond && Math.abs(x - C) <= 5 && Math.abs(z - C) <= 5) ctx.setBlock(new BlockPos(x, TOP, z), Blocks.WATER);
                    }
                    Vec3 lead = ctx.absoluteVec(new Vec3(6.5, TOP + 1, 6.5));
                    leader.teleportTo(ctx.getLevel(), lead.x, lead.y, lead.z, Set.of(), 0, 0, false);
                    CritFixGameTests.spawn(ctx, foe, new Vec3(C + 0.5, TOP + 3, C + 0.5), 180);
                    return false;
                }
                ServerPlayer enemy = server.getPlayerList().getPlayerByName(foe);
                if (enemy == null || enemy.tickCount < 2) {
                    ctx.assertTrue(tick < 200, "fixture: enemy");
                    return false;
                }
                if (stage[0] == 0) {
                    enemy.getInventory().clearContent();
                    enemy.addTag("sr.enemy");
                    enemy.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                    enemy.setHealth(1024);
                    StrikeSettings s = new StrikeSettings();
                    s.gates = 8; s.layers = 1; s.interval = 1; s.placement = StrikeSettings.Placement.AIR; s.density = StrikeSettings.Density.PACKED;
                    job[0] = StrikeJob.create(ctx.getLevel(), ctx.absolutePos(new BlockPos(C, TOP + 17, C)), s, leader.getUUID(), null, foe, Rng.seeded(4051));
                    for (int i = 0; i < 4; i++) {
                        ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(C - 3 + 2 * i + 0.5, TOP + 3, C - 2.5)), 0,
                                TroopFixture.SOLDIER, leader.getUUID(), false, Squad.POOL_SOLDIER), "soldier " + i);
                        names.add(BotSpawning.lastSpawned);
                    }
                    stage[0] = 1;
                    return false;
                }
                List<ServerPlayer> units = BlastDefenceGameTests.players(ctx, names);
                if (stage[0] == 1) {
                    if (!(job[0].all && job[0].opened > 0) || units.size() < 4 || units.stream().anyMatch(p -> p.tickCount < 20)) {
                        ctx.assertTrue(tick < 500, "fixture not ready");
                        return false;
                    }
                    for (ServerPlayer p : units) {
                        p.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                        p.setHealth(1024);
                        p.getFoodData().setFoodLevel(17);
                        p.getFoodData().setSaturation(0f);
                    }
                    var reply = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "order", "attack", enemy.getStringUUID()).at("0s"));
                    ctx.assertTrue(reply.ok(), "attack order: " + reply.text());
                    start[0] = tick;
                    stage[0] = 2;
                    return false;
                }
                if (stage[0] == 2) {
                    // 兵先贴上去打起来（同录像：轰炸开始时兵正围着目标打）
                    long engaged = units.stream().filter(p -> NullArmy.unitOf(p) != null && NullArmy.unitOf(p).target == enemy && p.distanceTo(enemy) < 4).count();
                    if (engaged < 3 && tick - start[0] < 200) return false;
                    TntPlan.Settings t = NullStrike.settings(leader).tnt;
                    t.waves = 4; t.gap = 20; t.gates = 4; t.carts = 1; t.speed = TntPlan.SPEED_AUTO; t.spread = 10;
                    TntBombard.resetForTests(leader.getUUID());
                    var r = TntDeployment.fire(leader, job[0], 9911);
                    ctx.assertTrue(r.ok(), "fire: " + r.text());
                    run[0] = TntBombard.last(leader.getUUID());
                    for (ServerPlayer p : units) {
                        hp.put(p.getName().getString(), p.getHealth());
                        var sk = BlastDefenceGameTests.skill(p);
                        latch0.put(p.getName().getString(), sk == null ? 0 : sk.latches);
                    }
                    start[0] = tick;
                    stage[0] = 3;
                    SoldierGameTests.log("H5 fire: engaged %d, %s", engaged, r.text());
                    return false;
                }
                long now = server.getTickCount();
                for (ServerPlayer p : units) {
                    var sk0 = BlastDefenceGameTests.skill(p);
                    var b0 = NullArmy.unitOf(p).shadow.snap.blast;
                    if (sk0 != null && b0.zone && Math.hypot(p.getX() - b0.zoneCentre.x(), p.getZ() - b0.zoneCentre.z()) < sk0.zoneR && sk0.lastSubmit < now - 1) {
                        String why = !sk0.active() ? "idle" : sk0.reacting(now) ? "reacting" : sk0.silentWhy;
                        silent.merge(why, 1, Integer::sum);
                    }
                }
                for (ServerPlayer p : units) {
                    String n = p.getName().getString();
                    float h0 = hp.get(n), h1 = p.getHealth();
                    hp.put(n, h1);
                    var src = p.getLastDamageSource();
                    if (h1 >= h0 - 1e-3 || src == null || !(src.getDirectEntity() instanceof MinecartTNT)) continue;
                    hits.merge(n, 1, Integer::sum);
                    var sk = BlastDefenceGameTests.skill(p);
                    var sn = NullArmy.unitOf(p).shadow.snap.blast;
                    double d = sn.zone ? Math.hypot(p.getX() - sn.zoneCentre.x(), p.getZ() - sn.zoneCentre.z()) : Double.NaN;
                    double r = sk == null ? Double.NaN : sk.zoneR;
                    boolean inZone = sn.zone && d < r;
                    String state = sk == null ? "-" : !sk.active() ? "idle" : sk.reacting(now) ? "reacting" : now - sk.lastSubmit > 1 ? "silent" : "acting";
                    // (a) = 在本兵算的区里、防爆没在跑（没开 / 反应中 / 没申请）；(b) = 区外挨炸（或根本没有区）
                    int k = inZone ? (state.equals("acting") ? 0 : 1) : 2;
                    if (!sn.zone) k = 3;
                    kind[k]++;
                    TntBombard.Impact last = run[0].impacts.isEmpty() ? null : run[0].impacts.get(run[0].impacts.size() - 1);
                    var why = io.github.noncontextual.playerecho.brain.BrainSystem.why(p.getUUID());
                    SoldierGameTests.log((pond ? "H5 pond hit +%d %s" : rough ? "H5 rough hit +%d %s" : "H5 hit +%d %s")+" -%.1f zone=%b d=%.1f R=%.1f scatter=%.1f state=%s choice=%s latches=%d lastImpact=%s impactFromCentre=%.1f winner=%s grants=%s",
                            tick - start[0], n, h0 - h1, sn.zone, d, r, sn.zoneScatter, state, sk == null ? "-" : sk.choice(), sk == null ? -1 : sk.latches - latch0.get(n),
                            last == null ? "-" : String.format(Locale.ROOT, "%.1f,%.1f", last.pos().x, last.pos().z),
                            last == null || !sn.zone ? Double.NaN : Math.hypot(last.pos().x - sn.zoneCentre.x(), last.pos().z - sn.zoneCentre.z()),
                            why == null ? "-" : why.winner(), why == null ? "-" : why.grants());
                }
                if (run[0].finished() && run[0].live() == 0) {
                    if (endAt[0] < 0) endAt[0] = tick;
                    if (tick - endAt[0] < 20) return false;
                    int worst = 0;
                    StringBuilder per = new StringBuilder();
                    for (ServerPlayer p : units) {
                        String n = p.getName().getString();
                        int h = hits.getOrDefault(n, 0);
                        worst = Math.max(worst, h);
                        var sk = BlastDefenceGameTests.skill(p);
                        per.append(String.format(Locale.ROOT, " %s hits=%d latches=%d", n, h, sk == null ? -1 : sk.latches - latch0.get(n)));
                    }
                    SoldierGameTests.log("H5 summary%s: impacts %d, duds %d, per soldier%s | hits in zone & defence acting %d, in zone & defence not acting (a) %d, outside own zone (b) %d, no zone %d | soldier-ticks in own zone without a defence request %s",
                            pond ? " (pond)" : rough ? " (rough)" : "", run[0].impacts.size(), run[0].duds, per, kind[0], kind[1], kind[2], kind[3], silent);
                    TntBombard.stop(server, leader.getUUID());
                    if (job[0] != null && !job[0].finished) job[0].abort();
                    CritFixGameTests.kill(ctx, foe);
                    // 修前（池塘）：19 次里 15 次挨在本兵自己的区里、防爆却没在申请（找不到方向 129 兵·tick、愣住 112）；平地 / 台阶 0
                    ctx.assertTrue(kind[1] == 0, kind[1] + " hits landed while the soldier stood inside its own zone and blast defence was idle / silent (worst soldier " + worst + " hits; recording: 8 in 83 ticks)");
                    ctx.assertTrue(worst <= 4, "a soldier was hit by its own leader's bombardment " + worst + " times (recording: 8 in 83 ticks)");
                    return true;
                }
                ctx.assertTrue(tick - start[0] < 900, "bombardment did not finish");
                return false;
            } catch (RuntimeException | Error e) {
                TntBombard.stop(server, leader.getUUID());
                if (job[0] != null && !job[0].finished) job[0].abort();
                if (server.getPlayerList().getPlayerByName(foe) != null) CritFixGameTests.kill(ctx, foe);
                throw e;
            }
        });
    }
}
