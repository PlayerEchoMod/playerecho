package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.move.BridgeQueue;
import io.github.noncontextual.playerecho.brain.control.route.ReservationShadow;
import io.github.noncontextual.playerecho.brain.control.route.RouteScorer;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Rng;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.Collections;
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
 * M7 预约（movement_fit_o11 §2.7、§2.4）：
 * <ul>
 * <li>并排规则（作者 11-20「3 格宽三个人并排都能走呀」）：离地 20 格的起点台与终点台（首领钉住）之间一道 W 格宽、14 格长的悬空桥，9 名兵跟随。
 * 量全部到达 / 九成到达的 tick、排队（Navigator.waiting）兵-tick 占比、同一横截面（沿桥同一格）上最多几人并排、并排兵-tick 占比、掉落。
 * W = 1 单列；W ≥ 2 不排队。</li>
 * <li>拥挤量法（只量不判）：40 名同样装备（64 圆石、16 珍珠）的兵在一道 4 格宽的虚空沟 / 一个 4 格宽 6 格深的坑前跟随对岸的首领，
 * 影子打分（-Dplayerecho.debug=route）不计等待 / 计等待（M7 expectedWait）两份：首选手段集中度、每兵每 100 tick 换手段次数、落点冲突。</li>
 * </ul>
 */
public class ReservationGameTests {



    private static List<ServerPlayer> sorted(GameTestHelper ctx) {
        var us = units(ctx);
        us.sort(java.util.Comparator.comparing(p -> p.getName().getString()));
        return us;
    }

    // ---------------- 并排规则 ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_bridge_15", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1800)
    public void resv_narrow_abreast_w1(GameTestHelper ctx) { abreast(ctx, 1); }

    @GameTest(environment = "fakesoldiers-gametest:ac_bridge_15", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1800)
    public void resv_narrow_abreast_w2(GameTestHelper ctx) { abreast(ctx, 2); }

    @GameTest(environment = "fakesoldiers-gametest:ac_bridge_15", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1800)
    public void resv_narrow_abreast_w3(GameTestHelper ctx) { abreast(ctx, 3); }

    private static void abreast(GameTestHelper ctx, int w) {
        reset(ctx, 8700 + w);
        arena(ctx, 26);
        MinecraftServer server = ctx.getLevel().getServer();
        int z0 = 40 - (w - 1) / 2, z1 = z0 + w - 1;
        GtFixtures.fillUpdate(ctx, 22, 20, 36, 30, 20, 44, Blocks.STONE);
        GtFixtures.fillUpdate(ctx, 31, 20, z0, 44, 20, z1, Blocks.STONE);
        GtFixtures.fillUpdate(ctx, 45, 20, 35, 55, 20, 45, Blocks.STONE);
        Vec3 top = new Vec3(50.5, 21, 40.5);
        String name = "gt_m_rab" + w;
        GtFixtures.master(ctx, name, top, 90f);
        final int n = 9;
        boolean[] spawned = {false};
        long[] t0 = {-1}, onTicks = {0}, sideTicks = {0}, queuedTicks = {0}, liveTicks = {0};
        int[] maxAbreast = {0};
        Map<UUID, Long> arrivedAt = new HashMap<>();
        Set<UUID> ids = new HashSet<>();
        NavGameTests.FallWatch fw = new NavGameTests.FallWatch();
        String[] failed = {null};
        String tag = String.format(Locale.ROOT, "RESV-ABREAST w=%d", w);
        ctx.failIfEver(() -> {
            if (failed[0] != null) throw error(ctx, "%s", failed[0]);
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) {
                if (spawned[0]) throw error(ctx, "%s: leader left", tag);
                return;
            }
            if (m.position().distanceToSqr(ctx.absoluteVec(top)) > 1e-4) m.snapTo(ctx.absoluteVec(top));
            if (!spawned[0]) {
                GlobalRng.set(Rng.of(new Random(salted(("resv_abreast" + w).hashCode()))));
                for (int k = 0; k < n; k++) spawn(ctx, new Vec3(23.5 + 2 * (k % 3), 21, 37.5 + 2 * (k / 3)), 270f, NullArmy.Rank.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            var us = sorted(ctx);
            if (t0[0] < 0) {
                if (us.size() < n) return;
                t0[0] = ctx.getTick();
                for (ServerPlayer q : us) ids.add(q.getUUID());
            }
            long t = ctx.getTick() - t0[0];
            int now = server.getTickCount();
            fw.tick(ctx, us);
            Map<Integer, List<Double>> slices = new HashMap<>();
            for (ServerPlayer q : us) {
                Vec3 r = ctx.relativeVec(q.position());
                var u = NullArmy.unitOf(q);
                // 到达：上了终点台，或已站定（不在跟路）且离首领 ≤ 10 格（3 格宽的桥尾在跟随站位圈内，兵在桥上站定也算到了）
                boolean settled = u != null && "-".equals(u.nav().stepDebug()) && q.onGround() && Math.hypot(r.x - top.x, r.z - top.z) <= 10;
                if ((r.x >= 45 || settled) && q.onGround() && Math.abs(r.y - 21) < 0.6) arrivedAt.putIfAbsent(q.getUUID(), t);
                if (arrivedAt.containsKey(q.getUUID())) continue;
                liveTicks[0]++;
                if (u != null && u.nav().waiting(now)) queuedTicks[0]++;
                if (r.x >= 31 && r.x < 45 && r.y > 20.5 && r.y < 23.5) slices.computeIfAbsent(Mth.floor(r.x), k -> new ArrayList<>()).add(r.z);
            }
            for (List<Double> zs : slices.values()) {
                onTicks[0] += zs.size();
                maxAbreast[0] = Math.max(maxAbreast[0], zs.size());
                if (zs.size() >= 2) sideTicks[0] += zs.size();
            }
            if (t % 100 == 0) log("%s t=%d arrived=%d falls=%d", tag, t, arrivedAt.size(), fw.falls);
            int lost = 0;
            for (UUID id : ids) if (us.stream().noneMatch(q -> q.getUUID().equals(id))) lost++;
            boolean done = arrivedAt.size() >= n && t >= 20 + arrivedAt.values().stream().mapToLong(Long::longValue).max().orElse(0);
            if (!done && t < 1500) return;
            List<Long> at = new ArrayList<>(arrivedAt.values());
            Collections.sort(at);
            long all = at.size() < n ? -1 : at.get(n - 1), p90 = at.size() < (int) Math.ceil(0.9 * n) ? -1 : at.get((int) Math.ceil(0.9 * n) - 1);
            double queued = liveTicks[0] == 0 ? 0 : queuedTicks[0] / (double) liveTicks[0], side = onTicks[0] == 0 ? 0 : sideTicks[0] / (double) onTicks[0];
            for (ServerPlayer q : us) if (!arrivedAt.containsKey(q.getUUID())) log("%s not arrived %s at %s nav=%s", tag, q.getName().getString(), ctx.relativeVec(q.position()), NullArmy.unitOf(q).nav().stepDebug());
            log("%s end: arrived %d/%d all=%d p90=%d median=%d queued %d/%d (%.3f) on-bridge %d abreast-share %.3f max-abreast %d falls %d lost %d at %s%s",
                    tag, at.size(), n, all, p90, at.isEmpty() ? -1 : at.get(at.size() / 2), queuedTicks[0], liveTicks[0], queued, onTicks[0], side, maxAbreast[0], fw.falls, lost, at, fw.log);
            String fail = fw.falls != 0 || lost != 0 ? tag + ": " + fw.falls + " falls, " + lost + " lost" + fw.log
                    : at.size() < n ? tag + ": only " + at.size() + "/" + n + " arrived"
                    : w >= 3 && queued > 0.05 ? String.format(Locale.ROOT, "%s: queued share %.3f on a %d-wide bridge", tag, queued, w)
                    : w >= 3 && maxAbreast[0] < 2 ? tag + ": never two abreast on a 3-wide bridge" : null;
            if (fail != null) {
                if (failed[0] == null) {
                    failed[0] = fail;
                    GtFixtures.killMaster(ctx, name);
                }
                throw error(ctx, "%s", fail);
            }
            GtFixtures.killMaster(ctx, name);
            finish(ctx);
        });
    }

    // ---------------- 拥挤量法 ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_bridge_15", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1000, required = false)
    public void resv_crowd_gap_40(GameTestHelper ctx) { crowd(ctx, false); }

    @GameTest(environment = "fakesoldiers-gametest:ac_bridge_15", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1000, required = false)
    public void resv_crowd_pit_40(GameTestHelper ctx) { crowd(ctx, true); }

    private static void crowd(GameTestHelper ctx, boolean pit) {
        reset(ctx, pit ? 8711 : 8710);
        arena(ctx, 26);
        MinecraftServer server = ctx.getLevel().getServer();
        // 近岸 x 4..30、远岸 x 35..60，z 10..60；中间 x 31..34 = 4 格宽的沟（坑：底在 y 14，6 格深）
        GtFixtures.fillUpdate(ctx, 4, 20, 10, 30, 20, 60, Blocks.STONE);
        GtFixtures.fillUpdate(ctx, 35, 20, 10, 60, 20, 60, Blocks.STONE);
        if (pit) GtFixtures.fillUpdate(ctx, 31, 14, 10, 34, 14, 60, Blocks.STONE);
        Vec3 top = new Vec3(48.5, 21, 35.5);
        String name = pit ? "gt_m_rcp" : "gt_m_rcg";
        GtFixtures.master(ctx, name, top, 270f);
        final int n = 40, span = 600;
        boolean[] spawned = {false}, kitted = {false};
        long[] t0 = {-1};
        Map<UUID, Long> arrivedAt = new HashMap<>();
        String tag = String.format(Locale.ROOT, "RESV-CROWD %s n=%d shadow=%s", pit ? "pit" : "gap", n, RouteScorer.SHADOW);
        ctx.failIfEver(() -> {
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) return;
            if (m.position().distanceToSqr(ctx.absoluteVec(top)) > 1e-4) m.snapTo(ctx.absoluteVec(top));
            if (!spawned[0]) {
                GlobalRng.set(Rng.of(new Random(salted((pit ? "resv_crowd_pit" : "resv_crowd_gap").hashCode()))));
                for (int k = 0; k < n; k++) spawn(ctx, new Vec3(14.5 + 2 * (k % 5), 21, 22.5 + 2 * (k / 5)), 270f, NullArmy.Rank.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            var us = sorted(ctx);
            if (t0[0] < 0) {
                if (us.size() < n) return;
                if (!kitted[0]) {
                    for (ServerPlayer q : us) {
                        var inv = q.getInventory();
                        for (int i = 0; i < inv.getContainerSize(); i++) inv.setItem(i, ItemStack.EMPTY);
                        inv.setItem(0, new ItemStack(Items.IRON_SWORD));
                        inv.setItem(1, new ItemStack(Items.COBBLESTONE, 64));
                        inv.setItem(5, new ItemStack(Items.ENDER_PEARL, 16));
                    }
                    kitted[0] = true;
                }
                ReservationShadow.reset();
                t0[0] = ctx.getTick();
            }
            long t = ctx.getTick() - t0[0];
            for (ServerPlayer q : us) {
                Vec3 r = ctx.relativeVec(q.position());
                if (r.x >= 35 && q.onGround() && Math.abs(r.y - 21) < 0.6) arrivedAt.putIfAbsent(q.getUUID(), t);
            }
            if (t % 100 == 0) log("%s t=%d arrived=%d plain[%s] waited[%s]", tag, t, arrivedAt.size(), ReservationShadow.PLAIN.summary(), ReservationShadow.WAITED.summary());
            if (t < span) return;
            List<Long> at = new ArrayList<>(arrivedAt.values());
            Collections.sort(at);
            log("%s end t=%d arrived %d/%d (p50=%d p90=%d) plain[%s] waited[%s]", tag, t, at.size(), n, at.isEmpty() ? -1 : at.get(at.size() / 2),
                    at.size() < 36 ? -1 : at.get(35), ReservationShadow.PLAIN.summary(), ReservationShadow.WAITED.summary());
            GtFixtures.killMaster(ctx, name);
            finish(ctx);
        });
    }
}
