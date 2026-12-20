package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.ElytraNet;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Rng;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;

/**
 * 鞘翅兜底在「漏洞百出、还在长的高台」上（作者 11-14 录像 2026-11-14T13_42_04：142 名兵过门到 y=264 的台子上，台子是兵边站边铺的 end_stone，
 * 到处是洞；____I____ 从台子中间的洞掉下去，在台子底下 4–5 格转了 20 圈；_slicee 在首领上空 6 格转了 16 圈）。
 * 场面照那一局搭：测试盒里 H 格高的一层 1 格厚的台子，随机留洞（首领脚下 3 × 3 实心），每 FILL_EVERY tick 补上一个洞（台子在长）；
 * 首领站在中间，CROWD 名步兵站在台上围着他（首领身边的格有人占着）；FLY 名指挥官带锤、鞘翅（在背包里，不在快捷栏）和烟花，
 * 第 DROP tick 起一半从首领附近的洞里掉下去（落到台子底下），一半从台边掉出去。血压低，落差按「会摔死」触发兜底。
 * 每段滑翔按速度方向累计净转了几圈、这段飞过的水平范围；每次兜底记触发 → 展开 → 落地的 tick 和烟花数。
 * 判：没有一段滑翔转满 TURNS 圈（不管飞过的范围多大：录像里 ____I____ 的圈在 31 格见方里漂着转）；每次兜底展开后 NET_BUDGET tick 内落地；
 * 每次兜底烟花 ≤ 3；带锤的兵都活着。ac_net_deck_walk 同一场面，首领从掉人前 WALK_FROM tick 起在台上沿 x 来回走 ±WALK 格（0.2 格 / tick），
 * 落点要跟着首领换台面（ElytraNet「leader moved」）
 */
public class NetDeckGameTests {
    static final int VOID_BELOW = 10, H = 26, HALF_X = 14, HALF_Z = 10, FILL_EVERY = 4, DROP = 200, DROP_GAP = 8, END = 760, NET_BUDGET = 160, ROCKETS = 3;
    static final double HOLES = 0.22, TURNS = 1.5, WALK = 8, WALK_SPEED = 0.2;
    static final int WALK_FROM = 40;



    /** 一段滑翔：起止 tick、带符号累计航向（弧度）、水平范围、上一 tick 的位置与航向 */
    private static final class Seg {
        long start, ticks;
        double turn = 0, heading = Double.NaN, px = Double.NaN, pz = Double.NaN, minX = 1e9, maxX = -1e9, minZ = 1e9, maxZ = -1e9, minY = 1e9, maxY = -1e9;
        double laps() { return Math.abs(turn) / (Math.PI * 2); }
        double box() { return Math.max(maxX - minX, maxZ - minZ); }
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_net_deck", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void aNettedFlyerOverAPorousCrowdedDeckLandsWithoutCircling(GameTestHelper ctx) { run(ctx, false); }

    @GameTest(environment = "fakesoldiers-gametest:ac_net_deck_walk", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void aNettedFlyerFollowsAWalkingLeaderAcrossThePorousDeckWithoutCircling(GameTestHelper ctx) { run(ctx, true); }

    /** 首领这一 tick 在哪（相对坐标）：不走时钉在台子中间；走时掉人前 WALK_FROM tick 起沿 x 来回 ±WALK 格 */
    private static Vec3 leaderAt(Vec3 top, boolean walk, long t) {
        if (!walk || t < DROP - WALK_FROM) return top;
        double s = (t - (DROP - WALK_FROM)) * WALK_SPEED, period = 4 * WALK;
        double ph = s % period;
        double x = ph < WALK ? ph : ph < 3 * WALK ? 2 * WALK - ph : ph - 4 * WALK;
        return top.add(x, 0, 0);
    }

    private static void run(GameTestHelper ctx, boolean walk) {
        reset(ctx, 26413);
        arena(ctx, 40);
        MinecraftServer server = ctx.getLevel().getServer();
        net.minecraft.world.phys.AABB tb = ctx.getRelativeBounds();
        final int cx = (int) Math.floor((tb.minX + tb.maxX) / 2), cz = (int) Math.floor((tb.minZ + tb.maxZ) / 2);
        final int crowd = Integer.getInteger("playerecho.gtDeckCrowd", 40), fly = Integer.getInteger("playerecho.gtDeckFly", 6);
        Random rnd = new Random(salted(5521));
        // 台子：首领脚下 3 × 3 实心，其余格按 HOLES 留洞；落下去用的洞（首领附近 4–6 格）先挖好、掉完之前不补
        Set<Long> holes = new HashSet<>();
        List<int[]> dropHoles = new ArrayList<>();
        for (int x = cx - HALF_X; x <= cx + HALF_X; x++) for (int z = cz - HALF_Z; z <= cz + HALF_Z; z++) {
            boolean core = Math.abs(x - cx) <= 1 && Math.abs(z - cz) <= 1;
            if (!core && rnd.nextDouble() < HOLES) holes.add(BlockPos.asLong(x, H, z));
            else ctx.setBlock(new BlockPos(x, H, z), Blocks.END_STONE);
        }
        int[][] drops = {{4, 1}, {-3, 4}, {1, -5}, {-5, -2}, {5, 4}, {-1, 6}};
        for (int[] d : drops) {
            BlockPos at = new BlockPos(cx + d[0], H, cz + d[1]);
            ctx.setBlock(at, Blocks.AIR);
            holes.remove(at.asLong());
            dropHoles.add(new int[]{at.getX(), at.getZ()});
        }
        Vec3 top = new Vec3(cx + 0.5, H + 1, cz + 0.5);
        String leader = walk ? "gt_m_netwalk" : "gt_m_netdeck", tag = walk ? "AC-NET-DECK-WALK" : "AC-NET-DECK";
        // 录像里台子在 y=264，下面 64 格内没有方块：兜底按虚空接管（大脑的坠落自救让给它）。测试盒做不出那么深，台下 VOID_BELOW 格起登记成虚空
        var w = ctx.getLevel();
        net.minecraft.world.phys.AABB zb = ctx.getBounds().inflate(8, 0, 8);
        var zone = io.github.noncontextual.playerecho.brain.mech.VoidZones.add(w, zb.minX, zb.minZ, zb.maxX, zb.maxZ, ctx.absoluteVec(new Vec3(0, H - VOID_BELOW, 0)).y, 1500);
        GtFixtures.master(ctx, leader, top);
        if (Boolean.getBoolean("playerecho.gtDeckDebug")) InputSession.debug = true;
        log(tag + " deck %dx%d at H=%d, holes %d, crowd %d, flyers %d, leader walks %s", 2 * HALF_X + 1, 2 * HALF_Z + 1, H, holes.size(), crowd, fly, walk);
        boolean[] spawned = {false};
        long[] t0 = {-1}, serverT0 = {-1};
        List<String> flyers = new ArrayList<>();
        Map<String, Seg> live = new HashMap<>();
        List<String> failures = new ArrayList<>();
        int[] segs = {0}, worstLoops = {0};
        double[] mostLaps = {0};
        ctx.failIfEver(() -> {
            ServerPlayer m = server.getPlayerList().getPlayerByName(leader);
            if (m == null) return;
            Vec3 here = ctx.absoluteVec(leaderAt(top, walk, t0[0] < 0 ? -1 : ctx.getTick() - t0[0]));
            if (m.position().distanceToSqr(here) > 1e-4) { m.snapTo(here); m.setDeltaMovement(Vec3.ZERO); }
            if (!spawned[0]) {
                GlobalRng.set(Rng.of(new Random(salted("ac_net_deck".hashCode()))));
                // 人站在首领周围的实心格上：近的先（首领身边站满）
                List<int[]> cells = new ArrayList<>();
                for (int x = cx - 6; x <= cx + 6; x++) for (int z = cz - 6; z <= cz + 6; z++)
                    if ((x != cx || z != cz) && !holes.contains(BlockPos.asLong(x, H, z)) && !ctx.getBlockState(new BlockPos(x, H, z)).isAir()) cells.add(new int[]{x, z});
                cells.sort(java.util.Comparator.comparingDouble(c -> Math.hypot(c[0] - cx, c[1] - cz)));
                for (int k = 0; k < crowd + fly && k < cells.size(); k++)
                    spawn(ctx, new Vec3(cells.get(k)[0] + 0.5, H + 1, cells.get(k)[1] + 0.5), 0f, k < fly ? TroopFixture.COMMANDER : TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            var us = units(ctx);
            if (t0[0] < 0) {
                if (us.size() < crowd + fly) return;
                t0[0] = ctx.getTick();
                serverT0[0] = server.getTickCount();
                for (ServerPlayer q : us) {
                    if (TroopFixture.of(NullArmy.unitOf(q)) != TroopFixture.COMMANDER) continue;
                    // 鞘翅在背包主区（录像里兜底开背包换上），烟花一组、锤（带锤才归兜底管）
                    q.getInventory().setItem(9, new ItemStack(Items.ELYTRA));
                    q.getInventory().setItem(6, new ItemStack(Items.FIREWORK_ROCKET, 64));
                    q.getInventory().setItem(5, new ItemStack(Items.MACE));
                    flyers.add(q.getName().getString());
                }
            }
            long t = ctx.getTick() - t0[0];
            // 台子在长：补一个洞（掉落用的洞掉完之前不补）
            if (t % FILL_EVERY == 0 && !holes.isEmpty()) {
                var list = new ArrayList<>(holes);
                long pick = list.get(rnd.nextInt(list.size()));
                holes.remove(pick);
                ctx.setBlock(BlockPos.of(pick), Blocks.END_STONE);
            }
            // 掉下去：一半从首领附近的洞里（落到台子底下），一半从台边（东西两侧）
            if (t >= DROP && (t - DROP) % DROP_GAP == 0) {
                int k = (int) ((t - DROP) / DROP_GAP);
                if (k < flyers.size()) {
                    ServerPlayer q = server.getPlayerList().getPlayerByName(flyers.get(k));
                    if (q != null) {
                        Vec3 to;
                        if (k % 2 == 0) {
                            int[] h = dropHoles.get(k / 2 % dropHoles.size());
                            to = new Vec3(h[0] + 0.5, H + 0.6, h[1] + 0.5);
                        } else {
                            int side = (k / 2) % 2 == 0 ? 1 : -1;
                            to = new Vec3(cx + side * (HALF_X + 1.6) + 0.5, H + 1, cz + (k - 2) + 0.5);
                        }
                        Vec3 abs = ctx.absoluteVec(to);
                        q.teleportTo(ctx.getLevel(), abs.x, abs.y, abs.z, java.util.Set.of(), q.getYRot(), 0, false);
                        q.setDeltaMovement(Vec3.ZERO);
                        q.setHealth(8f);
                        log(tag + " drop t=%d %s %s at %.1f,%.1f,%.1f", t, q.getName().getString(), k % 2 == 0 ? "through a hole" : "off the edge", to.x, to.y, to.z);
                    }
                }
            }
            // 每段滑翔：速度方向累计转角与水平范围
            for (String name : flyers) {
                ServerPlayer q = server.getPlayerList().getPlayerByName(name);
                boolean gliding = q != null && q.isAlive() && q.isFallFlying();
                Seg s = live.get(name);
                if (gliding) {
                    if (s == null) { s = new Seg(); s.start = t; live.put(name, s); }
                    Vec3 r = ctx.relativeVec(q.position());
                    if (!Double.isNaN(s.px)) {
                        double dx = r.x - s.px, dz = r.z - s.pz;
                        if (dx * dx + dz * dz > 0.0025) {
                            double h = Math.atan2(dz, dx);
                            if (!Double.isNaN(s.heading)) s.turn += (h - s.heading + Math.PI * 3) % (Math.PI * 2) - Math.PI;
                            s.heading = h;
                        }
                    }
                    s.px = r.x; s.pz = r.z; s.ticks++;
                    s.minX = Math.min(s.minX, r.x); s.maxX = Math.max(s.maxX, r.x); s.minZ = Math.min(s.minZ, r.z); s.maxZ = Math.max(s.maxZ, r.z);
                    s.minY = Math.min(s.minY, r.y); s.maxY = Math.max(s.maxY, r.y);
                    if (t % 10 == 0)
                        log(tag + " glide t=%d %s pos %.1f,%.1f,%.1f v %.2f,%.2f,%.2f yaw %.0f pitch %.0f turns %.1f net %s", t, name, r.x, r.y, r.z, q.getDeltaMovement().x, q.getDeltaMovement().y, q.getDeltaMovement().z,
                                q.getYRot(), q.getXRot(), s.turn / (Math.PI * 2), ElytraNet.describe(q));
                } else if (s != null) {
                    live.remove(name);
                    endSegment(tag, name, s, t, failures, segs, worstLoops, mostLaps);
                }
            }
            boolean done = t > DROP + DROP_GAP * flyers.size() + 40;
            for (String name : flyers) {
                ServerPlayer q = server.getPlayerList().getPlayerByName(name);
                if (q != null && q.isAlive() && (ElytraNet.active(q) || q.isFallFlying() || !q.onGround())) done = false;
            }
            if (t % 100 == 0) log(tag + " t=%d: glide segments ended %d, most turns %.1f, segments >= %.1f turns %d, gliding %d", t, segs[0], mostLaps[0], TURNS, worstLoops[0], live.size());
            if (!done && t < END) return;
            for (var e : new ArrayList<>(live.entrySet())) {
                endSegment(tag, e.getKey(), e.getValue(), t, failures, segs, worstLoops, mostLaps);
                failures.add(e.getKey() + " still gliding at the end");
            }
            // 兜底记录：这一场里这几名兵的每一次
            int episodes = 0;
            for (ElytraNet.Entry e : new ArrayList<>(ElytraNet.ENTRIES)) {
                if (!flyers.contains(e.unit()) || e.trigger() < serverT0[0]) continue;
                episodes++;
                long flight = e.deployed() < 0 ? -1 : e.end() - e.deployed();
                log(tag + " net %s: trigger +%d, deployed %s, landed after %d ticks of flight (%d from trigger), rockets %d, target %s -> %s", e.unit(), e.trigger() - serverT0[0],
                        e.deployed() < 0 ? "never" : "+" + (e.deployed() - e.trigger()), flight, e.end() - e.trigger(), e.rockets(), e.target(), e.result());
                if (e.result().contains("not armed")) continue;
                if (flight > NET_BUDGET) failures.add(e.unit() + " flew " + flight + " ticks before landing");
                if (e.rockets() > ROCKETS) failures.add(e.unit() + " used " + e.rockets() + " rockets");
            }
            for (String name : flyers) {
                ServerPlayer q = server.getPlayerList().getPlayerByName(name);
                if (q == null || !q.isAlive()) failures.add(name + " died");
                else if (ctx.relativeVec(q.position()).y < H - VOID_BELOW) failures.add(name + " fell into the void");
                else if (ElytraNet.active(q)) failures.add(name + " net still active: " + ElytraNet.describe(q));
            }
            log(tag + " result: %d net episodes, %d glide segments, most turns %.1f, failures %d %s", episodes, segs[0], mostLaps[0], failures.size(), failures);
            GtFixtures.killMaster(ctx, leader);
            io.github.noncontextual.playerecho.brain.mech.VoidZones.remove(zone);
            if (!failures.isEmpty()) throw error(ctx, "%s", String.join("; ", failures));
            finish(ctx);
        });
    }

    private static void endSegment(String tag, String name, Seg s, long t, List<String> failures, int[] segs, int[] worstLoops, double[] mostLaps) {
        segs[0]++;
        mostLaps[0] = Math.max(mostLaps[0], s.laps());
        log(tag + " segment %s: t=%d..%d (%d ticks), turns %.1f, box %.1f (x %.1f..%.1f z %.1f..%.1f y %.1f..%.1f)", name, s.start, t, s.ticks, s.laps(), s.box(),
                s.minX, s.maxX, s.minZ, s.maxZ, s.minY, s.maxY);
        if (s.laps() >= TURNS) {
            worstLoops[0]++;
            failures.add(String.format(Locale.ROOT, "%s circled %.1f turns (box %.1f)", name, s.laps(), s.box()));
        }
    }
}
