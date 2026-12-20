package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.unit.GtFlight;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.ElytraNet;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.Locale;
import java.util.Random;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;

/**
 * 鞘翅兜底冻住以后在虚空上（作者 11-15「鞘翅飞到最后阶段、下面是虚空时不应该用烟花拉上来吗」）：fallback 用完 FINAL 航向冻住、照航向最陡地滑下去，
 * 前面下面是虚空就是必死。场面：测试盒里一块 5 × 5 的 end_stone 台子悬在虚空上（台下 VOID_BELOW 格起登记为虚空），首领站在台上，
 * 一名带锤指挥官（鞘翅在背包主区、烟花一组、没有珍珠）先在台上站 STAND tick（起飞点），再被放到台子外 OUT 格、往外飞；兜底展开的第一 tick
 * 用测试钩子把驾驶推到冻住（GtFlight.expire）。
 * 判：落回台上（兜底放手、在地上连着站 SETTLE tick 以后，站在台上）、活着、从头到尾没掉到虚空线下面；滑翔速度方向累计 < TURNS 圈（鞘翅不许原地盘旋）。
 * 落地以后滑出台边、被下一次兜底接住落回台上也算过（落地速度快、在地上滑是兜底原有的落地问题，不是冻住回头这一条），日志里记 touchdown 和兜底次数。
 * 改前（以及 -Dplayerecho.finalVoidClimb=false）照航向滑下去掉进虚空，这个测试是红的
 */
public class NetFinalVoidGameTests {
    static final int H = 36, VOID_BELOW = 12, STAND = 60, END = 600, SETTLE = 40;
    static final double TURNS = 1.5;

    @GameTest(environment = "fakesoldiers-gametest:ac_boss1130_glide", structure = "fakesoldiers-gametest:arena_open", maxTicks = 480)
    public void aWraithCanBoostBackUpFromBelowTheBuildFloor(GameTestHelper ctx) {
        reset(ctx, 11306);
        var world = ctx.getLevel();
        var server = world.getServer();
        int bottom = world.getMinY();
        Vec3 origin = ctx.absoluteVec(new Vec3(38.5, 0, 40.5));
        Vec3 deck = new Vec3(origin.x, bottom + 9, origin.z);
        BlockPos centre = BlockPos.containing(deck);
        for (int x = -24; x <= 40; x++) for (int z = -20; z <= 20; z++) {
            for (int y = bottom; y < deck.y + 5; y++) {
                BlockPos cell = new BlockPos(centre.getX() + x, y, centre.getZ() + z);
                if (!world.getBlockState(cell).isAir()) world.setBlockAndUpdate(cell, Blocks.AIR.defaultBlockState());
            }
            if (Math.abs(x) <= 5 && Math.abs(z) <= 5) {
                world.setBlockAndUpdate(centre.offset(x, -1, z), Blocks.END_STONE.defaultBlockState());
            }
        }
        String leaderName = "gt_wraith_home";
        var leader = GtBots.spawn(server, leaderName, deck, 0, 0, world.dimension().identifier());
        ctx.assertTrue(leader != null, "the landing deck has a live leader");
        spawn(ctx, ctx.relativeVec(deck.add(-1, 0, 0)), 90, TroopFixture.WRAITH, leader.getUUID());
        ctx.failIfEver(new Runnable() {
            ServerPlayer actor;
            long gearAt, released = -1;
            boolean rescued, done;

            @Override public void run() {
                if (done) return;
                long now = ctx.getTick();
                if (actor == null) {
                    actor = unit(ctx);
                    if (actor == null) return;
                    actor.getInventory().clearContent();
                    actor.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.ELYTRA));
                    actor.getInventory().setItem(0, new ItemStack(Items.MACE));
                    actor.getInventory().setItem(6, new ItemStack(Items.FIREWORK_ROCKET, 48));
                    gearAt = now;
                }
                if (released < 0) {
                    if (now - gearAt < 40) return;
                    Vec3 below = deck.add(18, bottom - 5 - deck.y, 0);
                    actor.teleportTo(world, below.x, below.y, below.z, java.util.Set.of(), 90, -25, false);
                    actor.setOnGround(false);
                    actor.startFallFlying();
                    actor.setDeltaMovement(-.35, -.15, 0);
                    released = now;
                    return;
                }
                ctx.assertTrue(actor.isAlive() && !actor.isRemoved(), "Wraith survives the climb back from below min Y");
                int rockets = actor.getInventory().countItem(Items.FIREWORK_ROCKET);
                // 自己的飞行技能先放火箭爬升也算（ElytraNet 是兜底，不必是它）：看结果，不看走的哪条路
                if (ElytraNet.active(actor) || rockets < 48 && actor.getY() > bottom) rescued = true;
                if (now - released >= 48) ctx.assertTrue(rescued && rockets < 48,
                        "a rocket must lift the Wraith back above the build floor: " + actor.position() + " rockets " + rockets + " " + ElytraNet.describe(actor));
                if (rescued && rockets < 48 && actor.onGround() && actor.position().distanceTo(deck) < 8) {
                    done = true;
                    log("BOSS1130 Wraith rescued below minY=%d, used %d rockets, landed at %s", bottom, 48 - rockets, actor.position());
                    GtBots.kill(server, leaderName);
                    finish(ctx);
                }
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_net_final_void", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void aFrozenNetFlyerOverTheVoidClimbsBackWithRocketsAndLands(GameTestHelper ctx) {
        reset(ctx, 11151);
        arena(ctx, 60);
        MinecraftServer server = ctx.getLevel().getServer();
        Random rnd = new Random(salted(11152));
        final int cx = 16, cz = 40;
        for (int x = cx - 2; x <= cx + 2; x++) for (int z = cz - 2; z <= cz + 2; z++) ctx.setBlock(new BlockPos(x, H, z), Blocks.END_STONE);
        var w = ctx.getLevel();
        net.minecraft.world.phys.AABB zb = ctx.getBounds().inflate(8, 0, 8);
        var zone = io.github.noncontextual.playerecho.brain.mech.VoidZones.add(w, zb.minX, zb.minZ, zb.maxX, zb.maxZ, ctx.absoluteVec(new Vec3(0, H - VOID_BELOW, 0)).y, 1500);
        String leader = "gt_m_netfinal", tag = "AC-NET-FINAL-VOID";
        Vec3 lead = ctx.absoluteVec(new Vec3(cx + 1.5, H + 1, cz + 0.5));
        GtBots.spawn(server, leader, lead, 0, 0, w.dimension().identifier());
        // 放出去：台子外 OUT 格、高出台面 UP 格，往外（东偏 ±ANGLE）飞
        final double out = 8 + 6 * rnd.nextDouble(), up = 6 + 4 * rnd.nextDouble(), angle = Math.toRadians(-40 + 80 * rnd.nextDouble()), speed = 0.7 + 0.4 * rnd.nextDouble();
        log(tag + " deck 5x5 at H=%d, out %.1f up %.1f angle %.0f speed %.2f", H, out, up, Math.toDegrees(angle), speed);
        boolean[] spawned = {false};
        long[] t0 = {-1}, released = {-1}, frozenAt = {-1}, settled = {0};
        String[] name = {null};
        double[] turn = {0}, heading = {Double.NaN}, prev = {Double.NaN, Double.NaN}, minY = {1e9};
        Vec3[] touchdown = {null};
        ctx.failIfEver(() -> {
            ServerPlayer m = server.getPlayerList().getPlayerByName(leader);
            if (m == null) return;
            if (m.position().distanceToSqr(lead) > 1e-4) { m.snapTo(lead); m.setDeltaMovement(Vec3.ZERO); }
            if (!spawned[0]) {
                spawn(ctx, new Vec3(cx - 0.5, H + 1, cz + 0.5), -90f, TroopFixture.COMMANDER, m.getUUID());
                spawned[0] = true;
                return;
            }
            if (t0[0] < 0) {
                var us = units(ctx);
                if (us.isEmpty()) return;
                ServerPlayer q = us.get(0);
                name[0] = q.getName().getString();
                // 只带兜底要的东西：鞘翅在背包主区（兜底开背包换上）、烟花一组、锤（带锤才归兜底管）、胸甲；没有珍珠（别的救援不插手，只看兜底）
                q.getInventory().clearContent();
                q.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
                q.getInventory().setItem(9, new ItemStack(Items.ELYTRA));
                q.getInventory().setItem(6, new ItemStack(Items.FIREWORK_ROCKET, 64));
                q.getInventory().setItem(5, new ItemStack(Items.MACE));
                t0[0] = ctx.getTick();
                return;
            }
            long t = ctx.getTick() - t0[0];
            ServerPlayer q = server.getPlayerList().getPlayerByName(name[0]);
            if (t == STAND && q != null) {
                Vec3 to = ctx.absoluteVec(new Vec3(cx + 2.5 + out, H + 1 + up, cz + 0.5));
                q.teleportTo(w, to.x, to.y, to.z, java.util.Set.of(), -90f, 0, false);
                q.setDeltaMovement(Math.cos(angle) * speed, 0, Math.sin(angle) * speed);
                q.needsSync = true;
                released[0] = t;
                log(tag + " release t=%d %s", t, name[0]);
            }
            if (released[0] < 0) return;
            String fail = null;
            if (q == null || !q.isAlive()) fail = name[0] + " died";
            else {
                Vec3 r = ctx.relativeVec(q.position());
                minY[0] = Math.min(minY[0], r.y);
                if (frozenAt[0] < 0 && q.isFallFlying() && GtFlight.expire(q)) {
                    frozenAt[0] = t;
                    log(tag + " frozen t=%d at %.1f,%.1f,%.1f", t, r.x, r.y, r.z);
                }
                if (q.isFallFlying()) {
                    if (!Double.isNaN(prev[0])) {
                        double dx = r.x - prev[0], dz = r.z - prev[1];
                        if (dx * dx + dz * dz > 0.0025) {
                            double h = Math.atan2(dz, dx);
                            if (!Double.isNaN(heading[0])) turn[0] += (h - heading[0] + Math.PI * 3) % (Math.PI * 2) - Math.PI;
                            heading[0] = h;
                        }
                    }
                    prev[0] = r.x; prev[1] = r.z;
                }
                if (t % 10 == 0) log(tag + " t=%d pos %.1f,%.1f,%.1f v %.2f,%.2f,%.2f gliding %b turns %.2f net %s", t, r.x, r.y, r.z, q.getDeltaMovement().x, q.getDeltaMovement().y, q.getDeltaMovement().z,
                        q.isFallFlying(), turn[0] / (Math.PI * 2), ElytraNet.describe(q));
                if (touchdown[0] == null && frozenAt[0] >= 0 && q.onGround()) {
                    touchdown[0] = r;
                    log(tag + " touchdown t=%d at %.2f,%.2f,%.2f v %.2f,%.2f", t, r.x, r.y, r.z, q.getDeltaMovement().x, q.getDeltaMovement().z);
                }
                if (r.y < H - VOID_BELOW) fail = String.format(Locale.ROOT, "%s fell into the void at t=%d (%.1f,%.1f,%.1f), frozen at t=%d, turns %.2f", name[0], t, r.x, r.y, r.z, frozenAt[0], turn[0] / (Math.PI * 2));
                else if (Math.abs(turn[0]) / (Math.PI * 2) >= TURNS) fail = String.format(Locale.ROOT, "%s circled %.2f turns", name[0], turn[0] / (Math.PI * 2));
                else if ((settled[0] = q.onGround() && !ElytraNet.active(q) && frozenAt[0] >= 0 ? settled[0] + 1 : 0) >= SETTLE) {
                    // 站在台上：脚下碰撞箱（半宽 0.3）和 5 × 5 台面有重叠
                    boolean onDeck = Math.abs(r.y - (H + 1)) < 0.1 && Math.abs(r.x - (cx + 0.5)) < 2.8 && Math.abs(r.z - (cz + 0.5)) < 2.8;
                    int rockets = 0, episodes = 0;
                    for (ElytraNet.Entry e : ElytraNet.ENTRIES) if (e.unit().equals(name[0]) && e.trigger() >= server.getTickCount() - (t - STAND) - 5) { rockets += e.rockets(); episodes++; }
                    log(tag + " result: touchdown %s, standing at %.2f,%.2f,%.2f t=%d (frozen at t=%d, %d ticks after), on deck %b, turns %.2f, net episodes %d, rockets %d, lowest y %.1f",
                            touchdown[0], r.x, r.y, r.z, t, frozenAt[0], t - frozenAt[0], onDeck, turn[0] / (Math.PI * 2), episodes, rockets, minY[0]);
                    if (!onDeck) fail = String.format(Locale.ROOT, "%s landed off the deck at %.1f,%.1f,%.1f", name[0], r.x, r.y, r.z);
                    else {
                        GtBots.kill(server, leader);
                        io.github.noncontextual.playerecho.brain.mech.VoidZones.remove(zone);
                        finish(ctx);
                        return;
                    }
                } else if (t > STAND + END) fail = name[0] + " still flying at the end: " + ElytraNet.describe(q);
                else if (frozenAt[0] < 0 && t > STAND + 60) fail = name[0] + " net never deployed: " + ElytraNet.describe(q);
            }
            if (fail == null) return;
            log(tag + " result: FAIL %s", fail);
            if (server.getPlayerList().getPlayerByName(leader) != null) GtBots.kill(server, leader);
            io.github.noncontextual.playerecho.brain.mech.VoidZones.remove(zone);
            throw error(ctx, "%s", fail);
        });
    }
}
