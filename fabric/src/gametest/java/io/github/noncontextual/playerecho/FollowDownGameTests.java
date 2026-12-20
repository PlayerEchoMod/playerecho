package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Rng;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;

/**
 * 首领从高处下去，兵跟下来（作者 11-15 录像 2026-11-15T11_32_48：首领从 234 格高的楼顶鞘翅下到地面，1500 tick 后塔顶还站着 46 名兵，
 * 600 tick 一步没挪，半数按着潜行在边上来回；同一张地图 11-14 的 0.9.6 录像里，首领下去 600 tick 后兵的高度中位数已到地面，靠扔珍珠下来）。
 * 场景：H 格高、7 × 7 的实心石塔，首领和 n 名默认 kit 的兵站在塔顶；第 100 tick 首领到塔外 25 格的地面上站着。
 * 判：第 1,200 tick ≥ 80 % 的兵到了地面（脚高 ≤ 地面 + 2）。每 100 tick 报：各高度段人数、按着潜行的人数、手上拿的、跟随走的哪一支
 */
public class FollowDownGameTests {
    /** 首领站的地面（arena 地板上一格，相对坐标） */
    private static final int FLOOR_Y = 1;

    @GameTest(environment = "fakesoldiers-gametest:ac_follow_down", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1700)
    public void ac_follow_down(GameTestHelper ctx) {
        scene(ctx, "AC-FOLLOW-DOWN", "gt_m_fd", Integer.getInteger("playerecho.gtDownN", 12), true, false, -1);
    }

    /**
     * 录像里的真样子：兵站在自己搭的悬空末地石台面上（351 块，离地 116 格，下面 80 格处是丛林树冠），不是楼顶。
     * 台面悬空、下面没有塔，H = 116，台下 38 格一层 9 × 9 的丛林树叶
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_follow_down_sky", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1700)
    public void ac_follow_down_sky(GameTestHelper ctx) {
        scene(ctx, "AC-FOLLOW-DOWN-SKY", "gt_m_fds", Integer.getInteger("playerecho.gtDownN", 12), true, true, Integer.getInteger("playerecho.gtDownSkyH", 116));
    }

    private static void scene(GameTestHelper ctx, String tag, String leader, int n, boolean judge, boolean sky, int skyH) {
        reset(ctx, 9411);
        arena(ctx, 63);
        MinecraftServer server = ctx.getLevel().getServer();
        net.minecraft.world.phys.AABB tb = ctx.getRelativeBounds();
        final int H = sky ? skyH : Math.min(Integer.getInteger("playerecho.gtDownH", 40), (int) tb.getYsize() - 8);
        final int cx = 14, cz = 14, half = sky ? 4 : 3;
        if (sky) {
            // OR1126 #17
            net.minecraft.server.level.ServerLevel w = ctx.getLevel();
            for (int x = (int) Math.floor(tb.minX); x < (int) Math.ceil(tb.maxX); x++) for (int z = (int) Math.floor(tb.minZ); z < (int) Math.ceil(tb.maxZ); z++)
                for (int y = 63; y < H; y++) {
                    BlockPos at = ctx.absolutePos(new BlockPos(x, y, z));
                    if (!w.getBlockState(at).isAir()) w.setBlock(at, Blocks.AIR.defaultBlockState(), 2);
                }
            for (int x = cx - half; x <= cx + half; x++) for (int z = cz - half; z <= cz + half; z++) {
                ctx.setBlock(new BlockPos(x, H, z), Blocks.END_STONE);
                ctx.setBlock(new BlockPos(x, H - 80, z), Blocks.JUNGLE_LEAVES.defaultBlockState().setValue(net.minecraft.world.level.block.LeavesBlock.PERSISTENT, true));
            }
        } else for (int x = cx - half; x <= cx + half; x++) for (int z = cz - half; z <= cz + half; z++) for (int y = 1; y <= H; y++)
            ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE);
        Vec3 top = new Vec3(cx + 0.5, H + 1, cz + 0.5), down = new Vec3(cx + 25.5, 1, cz + 0.5);
        Vec3 m0 = ctx.absoluteVec(top);
        GtBots.spawn(server, leader, m0, -90f, 0, ctx.getLevel().dimension().identifier());
        boolean[] spawned = {false};
        long[] t0 = {-1};
        log(tag + " tower %dx%d H=%d n=%d", 2 * half + 1, 2 * half + 1, H, n);
        ctx.failIfEver(() -> {
            ServerPlayer m = server.getPlayerList().getPlayerByName(leader);
            if (m == null) return;
            if (!spawned[0]) {
                if (ctx.getTick() % 20 == 0) log(tag + " waiting: leader at %s ground %s", ctx.relativeVec(m.position()), m.onGround());
                if (!m.onGround()) return;
                GlobalRng.set(Rng.of(new Random(SoldierGameTests.salted("ac_follow_down".hashCode()))));
                for (int k = 0; k < n; k++)
                    spawn(ctx, new Vec3(cx - 2.5 + (k % 5) * 1.5, H + 1, cz - 2.5 + (k / 5) * 1.5), 90f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            // 台面在测试框上面（录像里离地 116 格）：按水平范围数兵，不按测试框的高度
            List<ServerPlayer> us = new java.util.ArrayList<>();
            net.minecraft.world.phys.AABB box = ctx.getBounds().inflate(4, 400, 4);
            for (ServerPlayer q : ctx.getLevel().players()) if (NullArmy.isUnit(q.getName().getString()) && box.contains(q.position())) us.add(q);
            if (t0[0] < 0) {
                if (ctx.getTick() % 20 == 0) log(tag + " waiting: %d / %d soldiers online", us.size(), n);
                if (us.size() < n) return;
                t0[0] = ctx.getTick();
            }
            long t = ctx.getTick() - t0[0];
            m.snapTo(ctx.absoluteVec(t < 100 ? top : down));
            m.setOnGround(true);
            if (t % 100 != 0 && t != 1200) return;
            int ground = 0, mid = 0, onTop = 0, sneak = 0;
            Map<String, Integer> held = new TreeMap<>(), branch = new TreeMap<>();
            for (ServerPlayer q : us) {
                double y = ctx.relativeVec(q.position()).y;
                // W5R-T5：按脚高判到了地面（地面 y 1），不按这一 tick 着没着地：闲逛起跳的那一 tick 不算回到半空
                if (y <= FLOOR_Y + 2) ground++;
                else if (y >= H + 0.5) onTop++;
                else mid++;
                if (q.isShiftKeyDown()) sneak++;
                held.merge(q.getMainHandItem().isEmpty() ? "air" : q.getMainHandItem().getItem().toString(), 1, Integer::sum);
                BotUnit u = NullArmy.unitOf(q);
                if (u != null) branch.merge(u.followBranch, 1, Integer::sum);
            }
            log(tag + " t=%d ground %d mid %d top %d / %d | sneaking %d | held %s | branch %s", t, ground, mid, onTop, us.size(), sneak, held, branch);
            if (judge && t == 1200) {
                GtBots.kill(server, leader);
                ctx.assertTrue(ground >= Math.ceil(0.8 * us.size()), String.format(Locale.ROOT,
                        "%s: only %d / %d soldiers came down to the leader by t=1200 (top %d, mid %d, sneaking %d, held %s, branch %s)",
                        tag, ground, us.size(), onTop, mid, sneak, held, branch));
                finish(ctx);
            }
        });
    }
}
