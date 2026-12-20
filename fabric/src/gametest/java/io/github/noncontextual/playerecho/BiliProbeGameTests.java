package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.brain.Brain;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.LedgeGuard;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * BILI1207 probes (docs/waves/BILI1207.md): Bilibili feedback on 0.9.7 -- (2) ordinary soldiers waste wind charges on in-place jumps,
 * (3) Wraiths sometimes do not follow the leader after an order. Measurement only: every probe passes and logs BILI-* lines.
 */
public final class BiliProbeGameTests {
    private static final int SOLDIERS = 3, WATCH = 40, TAIL = 100, RUN = 600;

    /** One observed wind charge spent by a soldier and what followed in the next WATCH ticks */
    private static final class Throw {
        String unit, entry, primary, liftPhase, windJump;
        int at, hitAt = -1;
        double landY = Double.NaN;
        boolean ground, hit, higher, closer;
        Vec3 from;
        double goalDist0, maxHoriz, landHoriz = Double.NaN, minGoalDist = Double.MAX_VALUE;
        boolean airborne;
    }

    /** melee_edge_1207 §4: per-soldier perch state -- landed on the top (rel y 5), leg on the last grounded tick, last seen hit stamp */
    private static final class Perch {
        boolean perched, grounded = true;
        LedgeGuard.Leg groundLeg = LedgeGuard.Leg.FREE;
        Vec3 leftFrom;
        int leftAt, hitStamp = Integer.MIN_VALUE;
    }

    @GameTest(environment = "fakesoldiers-gametest:bili_wind_idle", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900, required = false)
    public void windIdle(GameTestHelper ctx) { wind(ctx, "idle"); }

    @GameTest(environment = "fakesoldiers-gametest:bili_wind_fight", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900, required = false)
    public void windFight(GameTestHelper ctx) { wind(ctx, "fight"); }

    @GameTest(environment = "fakesoldiers-gametest:bili_wind_chase", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900, required = false)
    public void windChase(GameTestHelper ctx) { wind(ctx, "chase"); }

    /** The foe towered up: stands on a 1x1 stone pillar, feet 4 blocks above the floor (out of sword reach from the ground) */
    @GameTest(environment = "fakesoldiers-gametest:bili_wind_pillar", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900, required = false)
    public void windPillar(GameTestHelper ctx) { wind(ctx, "pillar"); }

    /** The foe stands in the middle of a 3x3 stone perch whose top is 4 blocks up: room to land beside it */
    @GameTest(environment = "fakesoldiers-gametest:bili_wind_perch", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900, required = false)
    public void windPerch(GameTestHelper ctx) { wind(ctx, "perch"); }

    /** No foe: the leader stands on a 5x5 deck 4 blocks up, soldiers follow from the floor */
    @GameTest(environment = "fakesoldiers-gametest:bili_wind_deck", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900, required = false)
    public void windDeck(GameTestHelper ctx) { wind(ctx, "deck"); }

    private static void wind(GameTestHelper ctx, String scene) {
        var world = ctx.getLevel();
        var server = world.getServer();
        String team = "bili_wind_" + scene;
        List<String> names = new ArrayList<>();
        Map<String, Integer> stock = new LinkedHashMap<>();
        List<Throw> open = new ArrayList<>(), done = new ArrayList<>();
        List<Villager> foes = new ArrayList<>();
        int[] began = {-1};
        Map<String, Perch> perch = new LinkedHashMap<>();
        int[] drops = {0}, hits = {0}, perchHits = {0};
        LeaderPanelGameTests.run(ctx, "gt_bili_wind_" + scene, (leader, tick) -> {
            if (began[0] < 0 && names.isEmpty()) {
                if (tick < 3) return false;
                SoldierGameTests.arena(ctx, 12);
                if (scene.equals("pillar")) for (int y = 1; y <= 4; y++) world.setBlockAndUpdate(ctx.absolutePos(new BlockPos(30, y, 34)), Blocks.STONE.defaultBlockState());
                if (scene.equals("perch")) for (int x = 29; x <= 31; x++) for (int z = 33; z <= 35; z++) for (int y = 1; y <= 4; y++)
                    world.setBlockAndUpdate(ctx.absolutePos(new BlockPos(x, y, z)), Blocks.STONE.defaultBlockState());
                if (scene.equals("deck")) for (int x = 28; x <= 32; x++) for (int z = 38; z <= 42; z++) for (int y = 1; y <= 4; y++)
                    world.setBlockAndUpdate(ctx.absolutePos(new BlockPos(x, y, z)), Blocks.STONE.defaultBlockState());
                Vec3 lead = ctx.absoluteVec(scene.equals("deck") ? new Vec3(30.5, 5, 40.5) : new Vec3(30.5, 1, 20.5));
                leader.teleportTo(world, lead.x, lead.y, lead.z, java.util.Set.of(), 0, 0, false);
                for (int i = 0; i < SOLDIERS; i++) {
                    ctx.assertTrue(GtFixtures.troop(world,
                            ctx.absoluteVec(new Vec3(26.5 + 4 * i, 1, 26.5)), 0, TroopFixture.SOLDIER, leader.getUUID(), false), "spawn soldier");
                    names.add(BotSpawning.lastSpawned);
                }
                if (!scene.equals("idle") && !scene.equals("deck")) {
                    var board = server.getScoreboard();
                    var t = board.getPlayerTeam(team);
                    if (t == null) t = board.addPlayerTeam(team);
                    int n = scene.equals("fight") ? 2 : 1;
                    for (int i = 0; i < n; i++) {
                        Villager v = ctx.spawn(EntityType.VILLAGER, scene.equals("pillar") || scene.equals("perch") ? new Vec3(30.5, 5, 34.5) : new Vec3(28.5 + 6 * i, 1, 33.5));
                        v.setNoAi(true);
                        v.setSilent(true);
                        v.getAttribute(Attributes.MAX_HEALTH).setBaseValue(4096);
                        v.setHealth(4096f);
                        board.addPlayerToTeam(v.getScoreboardName(), t);
                        foes.add(v);
                    }
                    GtFixtures.enemyTeam(team, true);
                }
                return false;
            }
            if (began[0] < 0) {
                for (String n : names) {
                    var p = server.getPlayerList().getPlayerByName(n);
                    var u = NullArmy.units().get(n);
                    if (p == null || u == null || p.tickCount < 3) return false;
                }
                for (String n : names) {
                    var p = server.getPlayerList().getPlayerByName(n);
                    var u = NullArmy.units().get(n);
                    p.getInventory().setItem(6, new ItemStack(Items.WIND_CHARGE, 64));
                    p.removeTag(StrikeJob.DEPLOY_TAG);
                    u.command.hold(false);
                    u.arrive();
                    stock.put(n, p.getStats().getValue(Stats.ITEM_USED.get(Items.WIND_CHARGE)));
                }
                var order = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "order", "follow").at("all"));
                ctx.assertTrue(order.ok(), "follow order accepted");
                began[0] = tick;
                return false;
            }
            int age = tick - began[0];
            // idle: leader stands, then walks off 18 blocks at t=300 (one follow leg); chase: the single foe slides back and forth along x
            if (scene.equals("idle") && age == 300) {
                Vec3 to = ctx.absoluteVec(new Vec3(48.5, 1, 40.5));
                leader.teleportTo(world, to.x, to.y, to.z, java.util.Set.of(), 0, 0, false);
            }
            if (scene.equals("chase") && !foes.isEmpty()) {
                double x = 14.5 + Math.abs(((age * 0.12) % 64) - 32) * 1.2;
                Vec3 to = ctx.absoluteVec(new Vec3(x, 1, 36.5));
                foes.get(0).snapTo(to.x, to.y, to.z, 0, 0);
            }
            for (String n : names) {
                var p = server.getPlayerList().getPlayerByName(n);
                if (p == null) continue;
                int now = p.getStats().getValue(Stats.ITEM_USED.get(Items.WIND_CHARGE));
                int was = stock.getOrDefault(n, now);
                stock.put(n, now);
                if (now > was) {
                    Throw t = new Throw();
                    t.unit = n;
                    t.at = age;
                    t.from = p.position();
                    t.ground = p.onGround();
                    t.goalDist0 = goalDist(p, leader, foes);
                    t.minGoalDist = t.goalDist0;
                    var probe = BrainProbe.of(p);
                    try {
                        Brain b = probe.legacy("brain", Brain.class);
                        t.entry = b.channelOwner(Channel.MOUSE_R);
                    } catch (RuntimeException e) {
                        t.entry = "?";
                    }
                    t.primary = String.valueOf(probe.primarySkill());
                    try {
                        t.liftPhase = String.valueOf(probe.legacy("shadow.mace.lift.phase", Object.class));
                    } catch (RuntimeException e) {
                        t.liftPhase = "?";
                    }
                    try {
                        Object wj = probe.legacy("shadow.flightIntake.travel.windJump", Object.class);
                        t.windJump = wj == null ? "-" : String.valueOf(wj);
                    } catch (RuntimeException e) {
                        t.windJump = "?";
                    }
                    open.add(t);
                }
            }
            // melee_edge_1207 §4: a FREE-leg step off the top (landed at rel y 5, next landing at y <= 3) is one melee drop
            for (String n : names) {
                var p = server.getPlayerList().getPlayerByName(n);
                if (p == null) continue;
                Perch st = perch.computeIfAbsent(n, k -> new Perch());
                double ry = ctx.relativeVec(p.position()).y;
                if (p.onGround()) {
                    if (!st.grounded) {
                        if (ry >= 4.9) st.perched = true;
                        else if (ry <= 3.1 && st.perched) {
                            st.perched = false;
                            if (st.groundLeg == LedgeGuard.Leg.FREE) {
                                drops[0]++;
                                SoldierGameTests.log("BILI-WIND-DROP scene=%s salt=%s unit=%s t=%d left=%d from=%s land=%s primary=%s", scene, SoldierGameTests.SEED_SALT,
                                        n, age, st.leftAt, fmt(ctx.relativeVec(st.leftFrom)), fmt(ctx.relativeVec(p.position())), BrainProbe.of(p).primarySkill());
                            }
                        }
                    }
                    st.groundLeg = BotInput.of(p).ledge.legNow;
                } else if (st.grounded) {
                    st.leftFrom = p.position();
                    st.leftAt = age;
                }
                st.grounded = p.onGround();
                if (foes.contains(p.getLastHurtMob()) && p.getLastHurtMobTimestamp() != st.hitStamp) {
                    hits[0]++;
                    if (ry >= 4.9) perchHits[0]++;
                    st.hitStamp = p.getLastHurtMobTimestamp();
                }
            }
            for (var it = open.iterator(); it.hasNext(); ) {
                Throw t = it.next();
                var p = server.getPlayerList().getPlayerByName(t.unit);
                if (p == null) { it.remove(); continue; }
                double h = Math.hypot(p.getX() - t.from.x, p.getZ() - t.from.z);
                t.maxHoriz = Math.max(t.maxHoriz, h);
                if (!p.onGround()) t.airborne = true;
                else if (t.airborne && Double.isNaN(t.landHoriz)) {
                    t.landHoriz = h;
                    t.landY = ctx.relativeVec(p.position()).y;
                    if (age - t.at <= WATCH && p.getY() >= t.from.y + 0.9) t.higher = true;
                }
                double gd = goalDist(p, leader, foes);
                if (age - t.at <= WATCH) t.minGoalDist = Math.min(t.minGoalDist, gd);
                for (Villager v : foes) if (t.hitAt < 0 && p.getLastHurtMob() == v && p.getLastHurtMobTimestamp() > p.tickCount - (age - t.at) - 1) t.hitAt = age - t.at;
                t.hit = t.hitAt >= 0 && t.hitAt <= WATCH;
                if (age - t.at == WATCH) t.closer = t.goalDist0 - t.minGoalDist >= 1.5;
                if (age - t.at >= TAIL) {
                    if (Double.isNaN(t.landHoriz)) t.landHoriz = h;
                    boolean waste = t.landHoriz < 1.5 && !t.hit && !t.higher && !t.closer;
                    SoldierGameTests.log("BILI-WIND scene=%s salt=%s unit=%s t=%d entry=%s primary=%s lift=%s windJump=%s ground=%s from=%s landHoriz=%.2f maxHoriz=%.2f goal0=%.1f goalMin=%.1f hit=%s hitAt=%d landY=%.1f higher=%s closer=%s waste=%s",
                            scene, SoldierGameTests.SEED_SALT, t.unit, t.at, t.entry, t.primary, t.liftPhase, t.windJump, t.ground,
                            fmt(ctx.relativeVec(t.from)), t.landHoriz, t.maxHoriz, t.goalDist0, t.minGoalDist, t.hit, t.hitAt, t.landY, t.higher, t.closer, waste);
                    done.add(t);
                    it.remove();
                }
            }
            if (age % 100 == 0) for (String n : names) {
                var p = server.getPlayerList().getPlayerByName(n);
                if (p == null) continue;
                var probe = BrainProbe.of(p);
                SoldierGameTests.log("BILI-WIND-STATE scene=%s t=%d unit=%s at=%s primary=%s windUsed=%d goal=%.1f", scene, age, n, fmt(ctx.relativeVec(p.position())),
                        probe.primarySkill(), stock.getOrDefault(n, -1), goalDist(p, leader, foes));
            }
            if (age >= RUN && open.isEmpty()) {
                long waste = done.stream().filter(t -> t.landHoriz < 1.5 && !t.hit && !t.higher && !t.closer).count();
                Map<String, Integer> by = new LinkedHashMap<>();
                for (Throw t : done) by.merge(t.entry + "/" + t.primary, 1, Integer::sum);
                SoldierGameTests.log("BILI-WIND-SUMMARY scene=%s throws=%d waste=%d drops=%d hits=%d perchHits=%d entries=%s", scene, done.size(), waste,
                        drops[0], hits[0], perchHits[0], by);
                if (!foes.isEmpty()) GtFixtures.enemyTeam(team, false);
                for (Villager v : foes) v.discard();
                return true;
            }
            return false;
        });
    }

    private static double goalDist(ServerPlayer p, ServerPlayer leader, List<Villager> foes) {
        double best = Double.MAX_VALUE;
        for (Villager v : foes) best = Math.min(best, p.position().distanceTo(v.position()));
        return foes.isEmpty() ? p.position().distanceTo(leader.position()) : best;
    }

    private static String fmt(Vec3 v) {
        return String.format(Locale.ROOT, "(%.1f %.1f %.1f)", v.x, v.y, v.z);
    }

    /**
     * (3) Wraith follow after an order: three Wraiths, three legs -- leader 30 blocks off on flat ground, leader on an 8-high deck,
     * leader and Wraiths invisible with the leader 25 blocks off. A Wraith "arrives" within 6 blocks horizontally and 3 vertically.
     */
    @GameTest(environment = "fakesoldiers-gametest:bili_wraith_follow", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2200, required = false)
    public void wraithFollowLegs(GameTestHelper ctx) {
        var world = ctx.getLevel();
        var server = world.getServer();
        List<String> names = new ArrayList<>();
        int[] began = {-1}, leg = {0}, legAt = {0};
        Map<String, Integer> arrived = new LinkedHashMap<>();
        Vec3[] spots = {new Vec3(50.5, 1, 50.5), new Vec3(20.5, 9, 50.5), new Vec3(45.5, 1, 15.5)};
        String[] legName = {"far30", "deck8", "invisible25"};
        LeaderPanelGameTests.run(ctx, "gt_bili_wraith", (leader, tick) -> {
            if (began[0] < 0 && names.isEmpty()) {
                if (tick < 3) return false;
                SoldierGameTests.arena(ctx, 16);
                for (int x = 18; x <= 22; x++) for (int z = 48; z <= 52; z++) for (int y = 1; y <= 8; y++)
                    world.setBlockAndUpdate(ctx.absolutePos(new BlockPos(x, y, z)), Blocks.STONE.defaultBlockState());
                Vec3 at = ctx.absoluteVec(new Vec3(25.5, 1, 20.5));
                leader.teleportTo(world, at.x, at.y, at.z, java.util.Set.of(), 0, 0, false);
                for (int i = 0; i < 3; i++) {
                    ctx.assertTrue(GtFixtures.troop(world,
                            ctx.absoluteVec(new Vec3(22.5 + 3 * i, 1, 24.5)), 0, TroopFixture.WRAITH, leader.getUUID(), false), "spawn Wraith");
                    names.add(BotSpawning.lastSpawned);
                }
                return false;
            }
            if (began[0] < 0) {
                for (String n : names) {
                    var p = server.getPlayerList().getPlayerByName(n);
                    var u = NullArmy.units().get(n);
                    if (p == null || u == null || p.tickCount < 3) return false;
                }
                for (String n : names) {
                    var p = server.getPlayerList().getPlayerByName(n);
                    var u = NullArmy.units().get(n);
                    p.removeTag(StrikeJob.DEPLOY_TAG);
                    u.command.hold(false);
                    u.arrive();
                }
                var order = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "order", "follow").at("all"));
                ctx.assertTrue(order.ok(), "follow order accepted");
                began[0] = tick;
                legAt[0] = 60;
                return false;
            }
            int age = tick - began[0];
            if (age == legAt[0] && leg[0] < 3) {
                Vec3 to = ctx.absoluteVec(spots[leg[0]]);
                leader.teleportTo(world, to.x, to.y, to.z, java.util.Set.of(), 0, 0, false);
                if (leg[0] == 2) {
                    leader.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 2000, 0));
                    for (String n : names) {
                        var p = server.getPlayerList().getPlayerByName(n);
                        if (p != null) p.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 2000, 0));
                    }
                }
                arrived.clear();
                SoldierGameTests.log("BILI-WRAITH leg=%s start t=%d leader=%s", legName[leg[0]], age, fmt(ctx.relativeVec(leader.position())));
            }
            if (leg[0] >= 3) {
                SoldierGameTests.log("BILI-WRAITH done");
                return true;
            }
            if (age < legAt[0]) return false;
            int el = age - legAt[0];
            for (String n : names) {
                var p = server.getPlayerList().getPlayerByName(n);
                var u = NullArmy.units().get(n);
                if (p == null || u == null) continue;
                double h = Math.hypot(p.getX() - leader.getX(), p.getZ() - leader.getZ()), dy = Math.abs(p.getY() - leader.getY());
                if (!arrived.containsKey(n) && h <= 6 && dy <= 3 && p.onGround()) {
                    arrived.put(n, el);
                    SoldierGameTests.log("BILI-WRAITH leg=%s unit=%s arrived t=%d", legName[leg[0]], n, el);
                }
                if (!arrived.containsKey(n) && el % 40 == 0) {
                    var probe = BrainProbe.of(p);
                    var order = u.order();
                    SoldierGameTests.log("BILI-WRAITH leg=%s unit=%s t=%d at=%s h=%.1f dy=%.1f ground=%s fly=%s invis=%s order=%s primary=%s need=%s nav=%s idle=%s",
                            legName[leg[0]], n, el, fmt(ctx.relativeVec(p.position())), h, dy, p.onGround(), p.isFallFlying(), p.isInvisible(),
                            order == null ? "-" : order.mode(), probe.primarySkill(), probe.need(), u.nav().goalDebug(), u.nav().idleDebug(server.getTickCount()));
                }
            }
            if (arrived.size() == names.size() || el >= 500) {
                SoldierGameTests.log("BILI-WRAITH leg=%s end t=%d arrived=%d/%d %s", legName[leg[0]], el, arrived.size(), names.size(), arrived);
                leg[0]++;
                legAt[0] = age + 20;
            }
            return false;
        });
    }
}
