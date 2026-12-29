package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.unit.Soldier;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.move.Navigator;
import io.github.noncontextual.playerecho.move.DescendWish;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.dev.DescendLog;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 天路失足（design/fall_rescue.md，录像 2026-11-14T15_22_21：屋顶 y≈195 跟着首领走，78 次 ≥ 30 格的坠落里 12 次摔死，每次死前都朝上扔了珍珠）。
 * 测试盒按「shaft」结构 140 格高：地面 y=0，5 格宽的天路 y=127（脚站 128），落差 127 格（> 原探针的 64 格视界）。首领站在天路上，
 * 兵带着剑、快捷栏的图腾（kit 原位 3）与 16 颗珍珠、副手是盾，站在天路边上 40 tick（跟随看着首领）后被推下去（水平 0.45 格 / tick 朝外，同 AC-FALL 的击退）。
 * 每回合记：从推下到落地的 tick、图腾第一次在副手的 tick、每颗珍珠出手时的俯仰 / 珍珠与身体的竖直速度 / 结局（传送了 / 落地时还在飞 / 没传送就没了）、
 * 落点（回到天路 / 地面）、活没活、图腾有没有爆。
 * 判：①活着；②没有一颗珍珠白扔（落地时还在飞或没传送就消失）；③落到地面的回合图腾在落地前 ≥ 20 tick 已在副手。
 */
public class FallRescueGameTests {
    /** S2c §2.9 (AC-S2C-RES-1). */
    @GameTest(environment = "fakesoldiers-gametest:ac_s2c_rescue_mace", structure = "fakesoldiers-gametest:sky", maxTicks = 300)
    public void ac_s2c_rescue_mace(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 12191);
        SoldierGameTests.arena(ctx, 25);
        for (int x = 6; x <= 12; x++) for (int z = 9; z <= 15; z++)
            ctx.setBlock(new BlockPos(x, 14, z), Blocks.STONE);
        // Push along the row centres and keep the projected landing away from the water-cell boundary.
        Vec3 start = new Vec3(12.58, 15, 12.5);
        SoldierGameTests.spawn(ctx, start, -90, TroopFixture.COMMANDER, null);
        ServerPlayer[] actor = {null};
        long[] pushAt = {-1};
        double[] predicted = {0}, hp = {0};
        ctx.failIfEver(() -> {
            if (actor[0] == null) {
                actor[0] = SoldierGameTests.unit(ctx);
                if (actor[0] == null) return;
                var p = actor[0];
                var inv = p.getInventory();
                for (int slot = 0; slot < inv.getContainerSize(); slot++) {
                    var item = inv.getItem(slot);
                    if (item.is(Items.WIND_CHARGE) || item.is(Items.ELYTRA) || item.is(Items.ENDER_PEARL)) inv.setItem(slot, ItemStack.EMPTY);
                }
                int spare = BotInput.hotbar(p, item -> item.is(Items.FIREWORK_ROCKET));
                ctx.assertTrue(spare >= 0, "AC-S2C-RES-1 fixture needs a spare rocket slot");
                inv.setItem(spare, new ItemStack(Items.WATER_BUCKET));
                p.setAbsorptionAmount(0);
                var h = NullArmy.unitOf(p).habits.profile();
                h.override("tier.place", 3);
                h.override("tier.aim", 3);
                h.override("aim.speed", 1);
                h.override("aim.sensitivity", 0.45);
                h.override("fallRescue.unit.water", 1);
                pushAt[0] = ctx.getTick() + 12;
            }
            ServerPlayer p = actor[0];
            if (ctx.getTick() < pushAt[0]) return;
            var pack = MacePack.LIVE.get(p.getUUID());
            ctx.assertTrue(pack != null, "AC-S2C-RES-1 fixture lost its mace");
            if (ctx.getTick() == pushAt[0]) {
                var at = ctx.absoluteVec(start);
                p.teleportTo(ctx.getLevel(), at.x, at.y, at.z, Set.of(), -90f, 0f, false);
                SoldierGameTests.dummy(ctx, new Vec3(18.5, 1, 12.5));
                hp[0] = p.getHealth();
                predicted[0] = DescendWish.fallModel(p).damage(14);
                var push = ctx.absoluteVec(start.add(0.55, 0, 0)).subtract(at);
                p.setDeltaMovement(push.x, 0.08, push.z);
                p.needsSync = true;
                return;
            }
            ctx.assertFalse(pack.airMacro(), "AC-S2C-RES-1 fixture entered an air macro");
            if (ctx.relativeVec(p.position()).y < 3 && (p.onGround() || p.isInWater())) {
                var rescue = DescendLog.EVENTS.stream().filter(e -> e.bot().equals(p.getName().getString()))
                        .map(DescendLog.Event::what).filter(e -> e.startsWith("rescue water ") || e.startsWith("rescue pearl ")).toList();
                ctx.assertTrue(!rescue.isEmpty(), "AC-S2C-RES-1: landing without water/pearl rescue");
                ctx.assertTrue(hp[0] - p.getHealth() < predicted[0] * 0.5,
                        "AC-S2C-RES-1: fall loss " + (hp[0] - p.getHealth()) + " vs prediction " + predicted[0]);
                SoldierGameTests.finish(ctx);
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_s2c_rescue_mace_macro", structure = "fakesoldiers-gametest:arena_open", maxTicks = 450)
    public void ac_s2c_rescue_mace_macro(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 12192);
        SoldierGameTests.arena(ctx, 24);
        SoldierGameTests.dummy(ctx, new Vec3(24.5, 1, 40.5));
        SoldierGameTests.spawn(ctx, new Vec3(20.5, 1, 40.5), -90, TroopFixture.COMMANDER, null);
        boolean[] configured = {false}, falling = {false};
        ctx.failIfEver(() -> {
            ServerPlayer p = SoldierGameTests.unit(ctx);
            if (p == null) return;
            MacePack pack = MacePack.LIVE.get(p.getUUID());
            if (pack == null || pack.snap == null) return;
            if (!configured[0]) {
                SoldierGameTests.maceFixPrep(pack, "windJumpSmash:height");
                configured[0] = true;
            }
            if (!p.onGround() && p.getDeltaMovement().y < -0.6 && ctx.relativeVec(p.position()).y > 4) falling[0] = true;
            if (falling[0]) {
                var rescue = DescendLog.EVENTS.stream().filter(e -> e.bot().equals(p.getName().getString())).map(DescendLog.Event::what)
                        .filter(e -> e.startsWith("rescue ") && !e.startsWith("rescue none")).toList();
                ctx.assertTrue(rescue.isEmpty(), "AC-S2C-RES-1: Descend attempted a rescue on the way to a smash: " + rescue);
                // 砸中就被风爆弹回去，不一定落地
                if (p.onGround() || p.getDeltaMovement().y > 0.5) SoldierGameTests.finish(ctx);
            }
        });
    }

    private static final int DECK = 127, TRIALS = 4;
    private static final Vec3 LEADER = new Vec3(8.5, DECK + 1, 14.5), EDGE = new Vec3(10.95, DECK + 1, 8.5), PUSH = new Vec3(0.45, 0.1, 0);

    private static final class Pearl {
        final int id;
        final long thrown;
        final double ownerPitch, pearlVy, bodyVy;
        Vec3 last;
        String fate = "flying";

        Pearl(int id, long thrown, double ownerPitch, double pearlVy, double bodyVy, Vec3 at) {
            this.id = id;
            this.thrown = thrown;
            this.ownerPitch = ownerPitch;
            this.pearlVy = pearlVy;
            this.bodyVy = bodyVy;
            this.last = at;
        }

        @Override
        public String toString() {
            return String.format(Locale.ROOT, "{t+%d pitch %.0f pearlVy %.2f bodyVy %.2f %s}", thrown, ownerPitch, pearlVy, bodyVy, fate);
        }
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_fall_sky_road", structure = "fakesoldiers-gametest:shaft", maxTicks = 3600)
    public void ac_fall_sky_road_pearl_totem(GameTestHelper ctx) {
        skyRoad(ctx, "gt_fall_sky_road", false, 1, -1);
    }

    /**
     * 同一条天路，落点是 3 格深的水池（录像里 22 次落进水的都没自救、也没事）：推演的落点先碰到水面 = 不掉血，不扔珍珠、不换图腾、活着、血不少
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_fall_sky_water", structure = "fakesoldiers-gametest:shaft", maxTicks = 3600)
    public void ac_fall_sky_road_water(GameTestHelper ctx) {
        skyRoad(ctx, "gt_fall_sky_water", true, 1, -1);
    }

    /**
     * 挤在天路边上的三名兵一起被推下去（录像里 44 / 78 次坠落起跳时 1 格内有队友）：同时下落，扔回去的珍珠可能砸在旁边队友身上（弹道只查方块）。
     * 判：三名都活着；没有一颗珍珠是"人落地时还在飞"（录像的死法）；落到地面的图腾提前 ≥ 20 tick 在副手。砸在队友身上没传送的那发只记数不判（它失败后要能接着扔 / 换做法）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_fall_sky_crowd", structure = "fakesoldiers-gametest:shaft", maxTicks = 3600)
    public void ac_fall_sky_road_crowd(GameTestHelper ctx) {
        skyRoad(ctx, "gt_fall_sky_crowd", false, 3, -1);
    }

    /** 同一条天路，档 1 的兵（tier.pearlThrow = tier.aim = 1：反应 8–14 tick、转头慢、瞄准有误差）：可以靠图腾活下来，但不许人先落地、珍珠还在飞 */
    @GameTest(environment = "fakesoldiers-gametest:ac_fall_sky_tier1", structure = "fakesoldiers-gametest:shaft", maxTicks = 3600)
    public void ac_fall_sky_road_tier1(GameTestHelper ctx) {
        skyRoad(ctx, "gt_fall_sky_tier1", false, 1, 1);
    }

    /** 一名兵一回合里的记录 */
    private static final class Bot {
        final String name;
        long landed = -1, totemAt = -1;
        int used;
        float prevHp = 20;
        boolean onDeck;
        final Map<Integer, Pearl> pearls = new HashMap<>();

        Bot(String name) {
            this.name = name;
        }
    }

    /**
     * @param mates 一起站在天路边上、一起被推下去的兵数（沿边隔 0.7 格）
     * @param tier  ≥ 0 时把 tier.pearlThrow 与 tier.aim 改成这一档（其余仍是 bestBot 的中心习惯）
     */
    private static void skyRoad(GameTestHelper ctx, String leaderName, boolean pool, int mates, int tier) {
        int[] phase = {0}, trial = {0};
        long[] at = {0}, push = {-1}, pushServer = {0};
        List<Bot> bots = new ArrayList<>();
        List<String> results = new ArrayList<>(), failures = new ArrayList<>();
        int[] retries = {0}, misses = {0};
        // 落点解法的开销（DescendProbe 的 dp:solve 段、落点推演次数 landing:sweep）：只在推下去到全部落地之间开剖析
        boolean oldProfile = io.github.noncontextual.playerecho.brain.core.Prof.profile;
        long[] cost = {0, 0, 0, 0, 0, 0, 0};
        SoldierGameTests.bestBot();
        LeaderPanelGameTests.run(ctx, leaderName, (leader, tick) -> {
            var world = ctx.getLevel();
            var server = world.getServer();
            try {
                if (tick < 2) return false;
                Vec3 lp = ctx.absoluteVec(LEADER);
                if (leader.position().distanceToSqr(lp) > 1e-4) leader.snapTo(lp);
                if (phase[0] == 0) {
                    SoldierGameTests.arena(ctx, 140);
                    for (int x = 6; x <= 10; x++) for (int z = 2; z <= 21; z++) ctx.setBlock(new BlockPos(x, DECK, z), Blocks.STONE);
                    // 水池：推下去的落点（x ≈ 12–15）周围 7 × 9、3 格深
                    if (pool) for (int x = 11; x <= 17; x++) for (int z = 4; z <= 12; z++) for (int y = 1; y <= 3; y++)
                        ctx.setBlock(new BlockPos(x, y, z), Blocks.WATER);
                    for (int i = 0; i < mates; i++) {
                        ctx.assertTrue(GtFixtures.troop(world, ctx.absoluteVec(edge(i)), 0,
                                TroopFixture.SOLDIER, leader.getUUID(), true, 4), "staged spawn " + i);
                        bots.add(new Bot(BotSpawning.lastSpawned));
                    }
                    phase[0] = 1;
                    return false;
                }
                if (phase[0] == 1) {
                    for (Bot b : bots) {
                        ServerPlayer p = server.getPlayerList().getPlayerByName(b.name);
                        if (p == null || p.tickCount < 5) return false;
                    }
                    for (int i = 0; i < bots.size(); i++) {
                        String name = bots.get(i).name;
                        ServerPlayer p = server.getPlayerList().getPlayerByName(name);
                        ctx.assertTrue(BotSpawning.release(server, name, world, ctx.absoluteVec(edge(i)), 0, null), "release");
                        SoldierGameTests.dropSavedPearls(p);
                        var h = NullArmy.unitOf(p).habits.profile();
                        h.override("offhand.default", "shield");
                        if (tier >= 0) {
                            h.override("tier.pearlThrow", tier);
                            h.override("tier.aim", tier);
                        }
                        SoldierGameTests.log("FALL-SKY soldier %s tier.pearlThrow %.1f tier.aim %.1f aim.speed %.3f fallRescue.unit.pearl %.3f", name,
                                h.num("tier.pearlThrow", Double.NaN), h.num("tier.aim", Double.NaN), h.num("aim.speed", Double.NaN), h.num("fallRescue.unit.pearl", Double.NaN));
                    }
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    // 一回合的准备：回到天路边、发物品、满血，站 40 tick（跟随看着首领）
                    for (int i = 0; i < bots.size(); i++) {
                        Bot b = bots.get(i);
                        ServerPlayer p = server.getPlayerList().getPlayerByName(b.name);
                        ctx.assertTrue(p != null && p.isAlive(), "soldier gone before trial " + trial[0]);
                        p.getInventory().clearContent();
                        p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
                        p.getInventory().setItem(0, new ItemStack(Items.NETHERITE_SWORD));
                        p.getInventory().setItem(3, new ItemStack(Items.TOTEM_OF_UNDYING));
                        p.getInventory().setItem(5, new ItemStack(Items.ENDER_PEARL, 16));
                        p.setHealth(p.getMaxHealth());
                        p.getFoodData().setFoodLevel(20);
                        b.used = p.getStats().getValue(Stats.ITEM_USED.get(Items.TOTEM_OF_UNDYING));
                        Vec3 e = ctx.absoluteVec(edge(i));
                        p.teleportTo(world, e.x, e.y, e.z, java.util.Set.of(), p.getYRot(), p.getXRot(), false);
                        p.setDeltaMovement(Vec3.ZERO);
                        p.fallDistance = 0;
                    }
                    at[0] = tick;
                    phase[0] = 3;
                    return false;
                }
                if (phase[0] == 3) {
                    for (int i = 0; i < bots.size(); i++) {
                        ServerPlayer p = server.getPlayerList().getPlayerByName(bots.get(i).name);
                        if (tick - at[0] == 36) {
                            Vec3 e = ctx.absoluteVec(edge(i));
                            p.teleportTo(world, e.x, e.y, e.z, java.util.Set.of(), p.getYRot(), p.getXRot(), false);
                            p.fallDistance = 0;
                        }
                        if (tick - at[0] >= 36 && tick - at[0] < 40) p.setDeltaMovement(Vec3.ZERO);
                    }
                    if (tick - at[0] < 40) return false;
                    Vec3 dir = ctx.absoluteVec(EDGE.add(PUSH.x, 0, PUSH.z)).subtract(ctx.absoluteVec(EDGE));
                    for (Bot b : bots) {
                        ServerPlayer p = server.getPlayerList().getPlayerByName(b.name);
                        p.setDeltaMovement(dir.x, PUSH.y, dir.z);
                        p.needsSync = true;
                        b.landed = b.totemAt = -1;
                        b.onDeck = false;
                        b.pearls.clear();
                        b.prevHp = p.getHealth();
                        SoldierGameTests.log("FALL-SKY trial %d %s push at pitch %.1f", trial[0], b.name, p.getXRot());
                    }
                    push[0] = tick;
                    pushServer[0] = server.getTickCount();
                    cost[0] -= prof("dp:solve")[0];
                    cost[1] -= prof("dp:solve")[1];
                    cost[2] -= counted("landing:sweep");
                    cost[4] -= prof("dp:solve:cols")[0];
                    cost[5] -= counted("dp:solve:pick");
                    cost[6] -= counted("dp:solve:active");
                    io.github.noncontextual.playerecho.brain.core.Prof.profile = true;
                    phase[0] = 4;
                    return false;
                }
                long rel = tick - push[0];
                if (phase[0] == 4) {
                    boolean all = true;
                    for (Bot b : bots) {
                        if (b.landed >= 0) continue;
                        ServerPlayer p = server.getPlayerList().getPlayerByName(b.name);
                        boolean dead = p == null || !p.isAlive();
                        if (!dead) {
                            if (b.totemAt < 0 && p.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) b.totemAt = rel;
                            boolean popNow = p.getStats().getValue(Stats.ITEM_USED.get(Items.TOTEM_OF_UNDYING)) > b.used;
                            trackPearls(ctx, p, rel, b.pearls, b.prevHp - p.getHealth() <= 5.01f && !popNow);
                            b.prevHp = p.getHealth();
                            if (rel % 3 == 0 || rel < 12) {
                                var d = descendView(p);
                                SoldierGameTests.log("FALL-SKY trace %s t+%d y %.1f vy %.2f pitch %.0f off %s main %s | %s | ground %.1f landTicks %d dmg %.1f falling %s voidPearl %s now %s sol %.0f/%.0f",
                                        b.name, rel, p.getY() - ctx.absoluteVec(Vec3.ZERO).y, p.getDeltaMovement().y, p.getXRot(), p.getOffhandItem().getItem(), p.getMainHandItem().getItem(),
                                        descendState(p), d == null ? Double.NaN : d.groundY - ctx.absoluteVec(Vec3.ZERO).y, d == null ? -9 : d.landTicks, d == null ? -1 : d.fallDamage,
                                        d != null && d.falling, d != null && d.voidPearl, d != null && d.voidPearlNow, d == null ? 0 : d.voidPearlYaw, d == null ? 0 : d.voidPearlPitch);
                            }
                        }
                        boolean down = dead || rel > 3 && (p.onGround() || p.isInWater());
                        if (!down) {
                            ctx.assertTrue(rel < 300, "trial " + trial[0] + ": " + b.name + " never landed");
                            all = false;
                            continue;
                        }
                        b.landed = rel;
                        b.onDeck = !dead && p.getY() - ctx.absoluteVec(Vec3.ZERO).y > DECK - 2;
                        for (Pearl q : b.pearls.values()) if (q.fate.equals("flying")) q.fate = "late";
                    }
                    if (!all) return false;
                    cost[0] += prof("dp:solve")[0];
                    cost[1] += prof("dp:solve")[1];
                    cost[2] += counted("landing:sweep");
                    cost[4] += prof("dp:solve:cols")[0];
                    cost[5] += counted("dp:solve:pick");
                    cost[6] += counted("dp:solve:active");
                    cost[3] += bots.size();
                    io.github.noncontextual.playerecho.brain.core.Prof.profile = oldProfile;
                    at[0] = tick;
                    phase[0] = 5;
                    return false;
                }
                if (phase[0] == 5) {
                    if (tick - at[0] < 15) return false;
                    boolean anyDead = false, notPushed = true;
                    List<String> lines = new ArrayList<>(), found = new ArrayList<>();
                    for (Bot b : bots) {
                        ServerPlayer p = server.getPlayerList().getPlayerByName(b.name);
                        boolean alive = p != null && p.isAlive();
                        boolean popped = p != null && p.getStats().getValue(Stats.ITEM_USED.get(Items.TOTEM_OF_UNDYING)) > b.used;
                        List<String> ev = new ArrayList<>();
                        for (var e : new ArrayList<>(DescendLog.EVENTS))
                            if (e.bot().equalsIgnoreCase(b.name) && e.tick() >= pushServer[0] - 2) ev.add("t+" + (e.tick() - pushServer[0]) + " " + e.what());
                        for (var e : new ArrayList<>(DescendLog.ENTRIES))
                            if (e.bot().equalsIgnoreCase(b.name) && e.tick() >= pushServer[0] - 2) ev.add("t+" + (e.tick() - pushServer[0]) + " end " + e.method() + " " + e.outcome());
                        long lead = b.totemAt < 0 ? -1 : b.landed - b.totemAt;
                        String line = String.format(Locale.ROOT, "trial %d %s: alive=%s popped=%s landed t+%d on %s, hp %.1f, totem in off hand from t+%d (%d ticks before landing), pearls %s",
                                trial[0], b.name, alive, popped, b.landed, b.onDeck ? "deck" : "ground", p == null ? 0 : p.getHealth(), b.totemAt, lead, b.pearls.values());
                        SoldierGameTests.log("FALL-SKY %s; events %s", line, ev);
                        lines.add(line);
                        notPushed &= alive && b.onDeck && b.pearls.isEmpty() && b.landed < 15;
                        if (!alive) {
                            anyDead = true;
                            found.add("trial " + trial[0] + " " + b.name + " died");
                        }
                        if (pool) {
                            if (!b.pearls.isEmpty()) found.add("trial " + trial[0] + " threw pearls into a pool landing " + b.pearls.values());
                            if (popped || p == null || p.getHealth() < 19) found.add("trial " + trial[0] + " hurt landing in water: hp " + (p == null ? 0 : p.getHealth()) + " popped " + popped);
                            if (ev.stream().anyMatch(e -> e.contains(" rescue pearl"))) found.add("trial " + trial[0] + " started a rescue over water " + ev);
                        } else {
                            for (Pearl q : b.pearls.values()) {
                                // 人先落地、珍珠还在飞 = 录像的死法，一律判；一名兵时没传送的也判，挤在一起时砸在队友身上的那发只记数（失败后要能接着扔 / 换做法）
                                if (q.fate.equals("late") || mates == 1 && !q.fate.equals("teleported")) found.add("trial " + trial[0] + " " + b.name + " wasted a pearl " + q);
                                else if (!q.fate.equals("teleported")) misses[0]++;
                            }
                            if (!b.onDeck && (b.totemAt < 0 || lead < 20)) found.add("trial " + trial[0] + " " + b.name + " totem " + (b.totemAt < 0 ? "never in the off hand" : "only " + lead + " ticks before landing"));
                        }
                    }
                    if (notPushed) {
                        // 推了没掉下去（边上被托住）：这一回合不算，重推
                        SoldierGameTests.log("FALL-SKY trial %d: not pushed off, again", trial[0]);
                        ctx.assertTrue(++retries[0] < 6, "the push never got the soldiers off the deck");
                        phase[0] = 2;
                        return false;
                    }
                    results.addAll(lines);
                    failures.addAll(found);
                    trial[0]++;
                    if (trial[0] >= TRIALS || anyDead) {
                        SoldierGameTests.log("FALL-SKY summary %s: %d soldier-trials, %d failures %s, pearls without a teleport (crowd) %d", leaderName, results.size(), failures.size(), failures, misses[0]);
                        SoldierGameTests.log("FALL-SKY cost %s: dp:solve %.2f ms over %d probe ticks (%.1f us / tick) per falling soldier %.2f ms (column scan %.2f ms), solver runs pick %d active %d, landing sweeps %d (%.1f per fall)", leaderName,
                                cost[0] / 1e6, cost[1], cost[1] == 0 ? 0 : cost[0] / 1e3 / cost[1], cost[3] == 0 ? 0 : cost[0] / 1e6 / cost[3], cost[3] == 0 ? 0 : cost[4] / 1e6 / cost[3],
                                cost[5], cost[6], cost[2], cost[3] == 0 ? 0 : cost[2] / (double) cost[3]);
                        ctx.assertTrue(failures.isEmpty(), "sky-road fall: " + failures);
                        io.github.noncontextual.playerecho.brain.assign.UnitDraw.bestBotForTests = false;
                        return true;
                    }
                    phase[0] = 2;
                    return false;
                }
                return false;
            } catch (RuntimeException failed) {
                io.github.noncontextual.playerecho.brain.assign.UnitDraw.bestBotForTests = false;
                io.github.noncontextual.playerecho.brain.core.Prof.profile = oldProfile;
                throw failed;
            }
        });
    }

    private static long[] prof(String key) {
        long[] a = io.github.noncontextual.playerecho.brain.core.Prof.PROF.get(key);
        return a == null ? new long[2] : a.clone();
    }

    private static long counted(String key) {
        long[] a = io.github.noncontextual.playerecho.brain.core.Prof.COUNTS.get(key);
        return a == null ? 0 : a[0];
    }

    /** 第 i 名兵站的天路边：第 0 名在 EDGE，其后两侧交替、隔 0.7 格（比身宽 0.6 多一点，挤着不重叠） */
    private static Vec3 edge(int i) {
        return EDGE.add(0, 0, i == 0 ? 0 : (i + 1) / 2 * 0.7 * (i % 2 == 0 ? 1 : -1));
    }

    private static io.github.noncontextual.playerecho.brain.core.DescendView descendView(ServerPlayer p) {
        BotUnit u = NullArmy.unitOf(p);
        return u == null || BrainProbe.of(u).legacy("shadow", Soldier.class) == null ? null
                : BrainProbe.of(u).legacy("shadow.snap.descend", io.github.noncontextual.playerecho.brain.core.DescendView.class);
    }

    private static String descendState(ServerPlayer p) {
        BotUnit u = NullArmy.unitOf(p);
        return u == null || BrainProbe.of(u).legacy("shadow.descend", io.github.noncontextual.playerecho.brain.skill.mobility.Descend.class) == null ? "-"
                : BrainProbe.of(u).legacy("shadow.descend.voidState()", String.class);
    }

    /** 这名兵扔出、还在飞的珍珠：新出现的记出手俯仰与速度；消失的那一 tick 兵在珍珠最后位置附近、这一 tick 掉血不超过珍珠的 5 点且没爆图腾 = 传送救上了 */
    private static void trackPearls(GameTestHelper ctx, ServerPlayer p, long rel, Map<Integer, Pearl> pearls, boolean unhurt) {
        var box = ctx.getBounds().inflate(48);
        var seen = new java.util.HashSet<Integer>();
        for (ThrownEnderpearl e : ctx.getLevel().getEntitiesOfClass(ThrownEnderpearl.class, box, e -> e.getOwner() == p)) {
            seen.add(e.getId());
            Pearl q = pearls.get(e.getId());
            if (q == null) pearls.put(e.getId(), q = new Pearl(e.getId(), rel, p.getXRot(), e.getDeltaMovement().y, p.getDeltaMovement().y, e.position()));
            else q.last = e.position();
        }
        for (Pearl q : pearls.values()) {
            if (!q.fate.equals("flying") || seen.contains(q.id)) continue;
            // 落地摔伤（或爆了图腾）的同一 tick 珍珠才落：人先落地，珍珠没救上
            q.fate = p.position().distanceTo(q.last) >= 4 ? "vanished" : unhurt ? "teleported" : "late";
        }
    }
}
