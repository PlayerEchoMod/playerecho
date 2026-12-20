package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.move.BridgeQueue;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.UUID;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;

/**
 * first_principles_1104 S3-1 寻路失败记忆与循环出口：桥线中段不可替换格 / 静止盔甲架（B0 B1）、追击路上的蛛网与头顶落网（D2）。
 * 旧代码上：网 / 盔甲架那一格每 60 tick 看门狗重找出同一步、永远放不下（红）；蛛网只会慢慢穿过、砍网次数 0（红）
 */
public class NavFailGameTests {
    /** 停滞上限（tick）：这么久既没放下新块、也没往前推进 1 格就算卡住（验收 ≤ 120 tick 绕开或上报） */
    static final int BRIDGE_STALL = 120;

    @GameTest(environment = "fakesoldiers-gametest:ac_s31_bridge_web", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_s31_bridge_web_midspan(GameTestHelper ctx) {
        bridgeBlocked(ctx, "S31-BRIDGE-WEB", 3101, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_s31_bridge_stand", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_s31_bridge_armor_stand_midspan(GameTestHelper ctx) {
        bridgeBlocked(ctx, "S31-BRIDGE-STAND", 3102, true);
    }

    /**
     * 搭路跑道（同 NavGameTests.bridgeLanes 的一条：台面高 10、x 21..32 的 12 格沟、对岸靶子）：桥线中段 x = 26 那一格（脚下的放块格 y 10）
     * 放蛛网（三格宽，z 24..26）或一个静止盔甲架。断言：不掉沟；任何时候连续 BRIDGE_STALL tick 没放新块也没往前推进 1 格就红；
     * 到对岸，或上报"到不了"且不再占着桥头
     */
    private static void bridgeBlocked(GameTestHelper ctx, String tag, long seed, boolean stand) {
        reset(ctx, seed);
        arena(ctx, 20);
        int lz = 25;
        for (int x = 2; x <= 20; x++) for (int y = 1; y <= 10; y++) for (int z = lz - 5; z <= lz + 5; z++) ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE);
        for (int x = 33; x <= 50; x++) for (int y = 1; y <= 10; y++) for (int z = lz - 5; z <= lz + 5; z++) ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE);
        dummy(ctx, new Vec3(40.5, 11, lz + 0.5)).setCustomName(net.minecraft.network.chat.Component.literal(tag + " target"));
        ArmorStand[] blocker = {null};
        if (stand) {
            Vec3 at = ctx.absoluteVec(new Vec3(26.5, 10, lz + 0.5));
            blocker[0] = new ArmorStand(ctx.getLevel(), at.x, at.y, at.z);
            blocker[0].setNoGravity(true);
            ctx.getLevel().addFreshEntity(blocker[0]);
        } else {
            for (int z = lz - 1; z <= lz + 1; z++) ctx.setBlock(new BlockPos(26, 10, z), Blocks.COBWEB);
        }
        boolean[] spawned = {false};
        ServerPlayer[] bot = {null};
        int[] placed = {0}, lastProgress = {0}, unreachable = {0};
        double[] bestX = {Double.NEGATIVE_INFINITY};
        Runnable cleanup = () -> {
            if (blocker[0] != null) blocker[0].discard();
        };
        ctx.failIfEver(() -> {
            if (!spawned[0]) {
                spawn(ctx, new Vec3(15.5, 11, lz + 0.5), -90f, TroopFixture.SOLDIER, null);
                spawned[0] = true;
                return;
            }
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            int tick = (int) ctx.getTick();
            int now = ctx.getLevel().getServer().getTickCount();
            Vec3 r = ctx.relativeVec(p.position());
            if (r.y < 9) {
                cleanup.run();
                throw error(ctx, "%s: fell into the trench at %.2f,%.2f,%.2f", tag, r.x, r.y, r.z);
            }
            int n = 0;
            for (int x = 21; x <= 32; x++) for (int z = lz - 5; z <= lz + 5; z++) {
                var st = ctx.getBlockState(new BlockPos(x, 10, z));
                if (!st.isAir() && !st.is(Blocks.COBWEB)) n++;
            }
            if (n > placed[0] || r.x > bestX[0] + 1) {
                placed[0] = Math.max(placed[0], n);
                bestX[0] = Math.max(bestX[0], r.x);
                lastProgress[0] = tick;
            }
            BotUnit u = NullArmy.unitOf(p);
            if (u != null && u.nav().unreachable(now)) {
                unreachable[0]++;
                boolean held = BridgeQueue.claimedByOther(WorldScope.id(p), UUID.randomUUID(), p.getBlockX(), p.getBlockY() - 1, p.getBlockZ(), now);
                log("%s: reported unreachable at tick %d at %s, placed %d, bridge head still claimed %s", tag, tick, r, placed[0], held);
                if (held) {
                    cleanup.run();
                    throw error(ctx, "%s: reported unreachable but still holds the bridge-head claim at %s", tag, r);
                }
                lastProgress[0] = tick;
            }
            if (r.x >= 33.5 && r.y >= 10.9 && p.onGround()) {
                log("%s: crossed at tick %d, placed %d, unreachable reports %d, trig %s", tag, tick, placed[0], unreachable[0], u == null ? "-" : u.nav().trigDebug());
                cleanup.run();
                finish(ctx);
                return;
            }
            if (unreachable[0] > 0 && tick - lastProgress[0] > 20) {
                log("%s: gave up cleanly (unreachable) at tick %d at %s", tag, tick, r);
                cleanup.run();
                finish(ctx);
                return;
            }
            if (tick - lastProgress[0] > BRIDGE_STALL) {
                cleanup.run();
                throw error(ctx, "%s: no new block and no progress for %d ticks at %s (placed %d, path %s, %s)", tag, tick - lastProgress[0], r, placed[0],
                        u == null ? "-" : u.nav().pathKind(), u == null ? "-" : u.nav().pillarDebug(now));
            }
            if (tick > 1500) {
                cleanup.run();
                throw error(ctx, "%s: not across after %d ticks at %s (placed %d)", tag, tick, r, placed[0]);
            }
        });
    }

    /**
     * 追击路上的蛛网（D2）：3 格宽走廊（z 9..11，两侧石墙），x = 8 一格厚、x = 14..16 三格厚的网（脚、头两层），x = 28 一个靶子；兵过了 x = 20 时
     * 在它头格落一张网。断言：砍掉的网 &gt; 0；走到靶子 3 格内前没有 &gt; 40 tick 的停滞（离靶子的最近距离 40 tick 内没缩短 0.5 格）；头顶的网 40 tick 内砍掉
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_s31_web_chase", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_s31_web_chase_cuts(GameTestHelper ctx) {
        reset(ctx, 3103);
        arena(ctx, 8);
        for (int x = 0; x <= 32; x++) for (int y = 1; y <= 3; y++) {
            ctx.setBlock(new BlockPos(x, y, 8), Blocks.STONE);
            ctx.setBlock(new BlockPos(x, y, 12), Blocks.STONE);
        }
        int webs = 0;
        for (int x : new int[]{8, 14, 15, 16}) for (int y = 1; y <= 2; y++) for (int z = 9; z <= 11; z++) {
            ctx.setBlock(new BlockPos(x, y, z), Blocks.COBWEB);
            webs++;
        }
        int total = webs;
        Vec3 target = new Vec3(28.5, 1, 10.5);
        dummy(ctx, target).setCustomName(net.minecraft.network.chat.Component.literal("S31-WEB target"));
        boolean[] spawned = {false};
        ServerPlayer[] bot = {null};
        double[] best = {Double.POSITIVE_INFINITY};
        int[] lastImprove = {0}, headAt = {-1};
        BlockPos[] head = {null};
        ctx.failIfEver(() -> {
            if (!spawned[0]) {
                spawn(ctx, new Vec3(2.5, 1, 10.5), -90f, TroopFixture.SOLDIER, null);
                spawned[0] = true;
                return;
            }
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                ServerPlayer p = bot[0];
                if (count(p, s -> s.is(Items.NETHERITE_SWORD) || s.is(Items.DIAMOND_SWORD) || s.is(Items.IRON_SWORD)) == 0)
                    p.getInventory().add(new ItemStack(Items.DIAMOND_SWORD));
                lastImprove[0] = (int) ctx.getTick();
            }
            ServerPlayer p = bot[0];
            int tick = (int) ctx.getTick();
            Vec3 r = ctx.relativeVec(p.position());
            double d = Math.hypot(r.x - target.x, r.z - target.z);
            if (d < best[0] - 0.5) {
                best[0] = d;
                lastImprove[0] = tick;
            }
            if (head[0] == null && r.x > 20 && p.onGround()) {
                head[0] = BlockPos.containing(ctx.relativeVec(new Vec3(p.getX(), p.getEyeY(), p.getZ())));
                ctx.setBlock(head[0], Blocks.COBWEB);
                headAt[0] = tick;
            }
            if (head[0] != null && headAt[0] >= 0) {
                if (!ctx.getBlockState(head[0]).is(Blocks.COBWEB)) {
                    log("S31-WEB: head web cut %d ticks after it fell", tick - headAt[0]);
                    headAt[0] = -1;
                } else if (tick - headAt[0] > 40) {
                    throw error(ctx, "S31-WEB: web at the head %s not cut after %d ticks", head[0], tick - headAt[0]);
                }
            }
            int left = 0;
            for (int x : new int[]{8, 14, 15, 16}) for (int y = 1; y <= 2; y++) for (int z = 9; z <= 11; z++) if (ctx.getBlockState(new BlockPos(x, y, z)).is(Blocks.COBWEB)) left++;
            if (d <= 3 && headAt[0] < 0 && head[0] != null) {
                log("S31-WEB: reached the target at tick %d, path webs cut %d / %d", tick, total - left, total);
                if (total - left <= 0) throw error(ctx, "S31-WEB: walked through every web, cut 0");
                finish(ctx);
                return;
            }
            // 60：一处头脚叠两张网 = 2 ×（剑砍 8 tick + 转头瞄准）+ 起步，实测 9 + 17 + 起步 ≈ 41（11-04）
            if (d > 3 && tick - lastImprove[0] > 60)
                throw error(ctx, "S31-WEB: stalled %d ticks at %s (best %.1f from target, cut %d / %d)", tick - lastImprove[0], r, best[0], total - left, total);
            if (tick > 850) throw error(ctx, "S31-WEB: did not reach the target, at %s, cut %d / %d", r, total - left, total);
        });
    }
}
