package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.Locale;

/**
 * W3-6（docs/coding_loop.md「W3 L5 落地」）：暴击流剑兵（档 2）对一名来回走、不还手的假人 1200 tick（不还手：击退腾空不混进起跳与暴击的计数）。tunnel = 1 宽 2 高的通道（顶 = 脚上 2.0 格），open = 开阔地。
 * 计：起跳次数、其中顶头的次数、命中、暴击命中（出手前一 tick 在下落、没疾跑）、Footwork 问 Ceiling 的次数、宿主读方块的次数。
 * 判据：命中 ≥ 10；通道里每次命中的起跳 ≤ JUMPS_PER_HIT 且有暴击命中（顶头跳的暴击窗口第 2 tick）
 */
public class HeadroomJumpGameTests {
    static final double JUMPS_PER_HIT = 2.0;

    @GameTest(environment = "fakesoldiers-gametest:ac_w3_6_headroom_tunnel", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1700, required = false)
    public void w3_6_headroom_tunnel(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return; run(ctx, true, 9461); }

    @GameTest(environment = "fakesoldiers-gametest:ac_w3_6_headroom_open", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1700, required = false)
    public void w3_6_headroom_open(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return; run(ctx, false, 9462); }

    private static final String[] HIT_SKILLS = {"critTiming", "sprintHit", "plainHit", "axeBreak", "hitSelect", "tradeHit", "pCrit", "backstab", "kbDisplacement", "hitBait"};

    private static void run(GameTestHelper ctx, boolean tunnel, long seed) {
        SoldierGameTests.reset(ctx, seed);
        SoldierGameTests.bestBot();
        SoldierGameTests.arena(ctx, 4);
        if (tunnel) {
            for (int x = 22; x <= 46; x++) {
                for (int y = 1; y <= 2; y++) {
                    ctx.setBlock(new BlockPos(x, y, 39), Blocks.STONE);
                    ctx.setBlock(new BlockPos(x, y, 41), Blocks.STONE);
                }
                for (int z = 39; z <= 41; z++) ctx.setBlock(new BlockPos(x, 3, z), Blocks.STONE);
            }
        }
        var server = ctx.getLevel().getServer();
        var board = server.getScoreboard();
        if (board.getPlayerTeam("gt_law") == null) board.addPlayerTeam("gt_law");
        GtFixtures.enemyTeam("gt_law", true);
        String target = tunnel ? "GtHeadT" : "GtHeadO";
        SoldierGameTests.spawn(ctx, new Vec3(30.5, 1, 40.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        boolean[] spawned = {false}, air = {false}, bonked = {false};
        long[] start = {-1};
        int[] n = new int[6], lastHurt = {0}, base = {0};
        double[] prevVy = {0};
        boolean[] prevFalling = {false};
        double ceilAbs = ctx.absoluteVec(new Vec3(0, 3, 0)).y;
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = SoldierGameTests.unit(ctx)) == null) return;
            if (!spawned[0]) {
                spawned[0] = true;
                CritFixGameTests.spawn(ctx, target, new Vec3(35.5, 1, 40.5), 90);
                return;
            }
            var t = server.getPlayerList().getPlayerByName(target);
            if (t == null || t.tickCount < 3) return;
            var p = bot[0];
            var u = NullArmy.unitOf(p);
            if (start[0] < 0) {
                board.addPlayerToTeam(t.getScoreboardName(), board.getPlayerTeam("gt_law"));
                t.getInventory().clearContent();
                t.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
                t.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                t.setHealth(1024);
                String name = p.getName().getString();
                for (String k : HIT_SKILLS) NullArmy.setPref(name, "engage", k, k.equals("critTiming") ? 1 : 0);
                NullArmy.setHabit(name, "style.knock", "0");
                NullArmy.setHabit(name, "tier.jumpCrit", "2");
                NullArmy.setHabit(name, "strafe.adTap.use", "0");
                start[0] = ctx.getTick();
                return;
            }
            long age = ctx.getTick() - start[0];
            if (age % 2 == 0) CritFixGameTests.command(ctx, "player " + target + " look at " + String.format(Locale.ROOT, "%.2f %.2f %.2f", p.getX(), p.getEyeY(), p.getZ()));
            if (age % 50 == 0) CritFixGameTests.command(ctx, "player " + target + " move forward");
            if (age % 50 == 30) CritFixGameTests.command(ctx, "player " + target + " move backward");
            if (age % 20 == 0) { p.setHealth(p.getMaxHealth()); t.setHealth(1024); }
            if (!p.onGround()) {
                if (!air[0]) { n[0]++; bonked[0] = false; air[0] = true; }
                if (air[0] && !bonked[0] && tunnel && p.getY() + 1.8 >= ceilAbs - 1e-3) { n[1]++; bonked[0] = true; }
            } else air[0] = false;
            if (t.hurtTime > lastHurt[0] && t.getLastHurtByMob() == p) {
                n[2]++;
                if (prevFalling[0]) n[3]++;
            }
            lastHurt[0] = t.hurtTime;
            prevFalling[0] = !p.onGround() && p.fallDistance > 0 && !p.isSprinting();
            prevVy[0] = p.getDeltaMovement().y;
            if (age < 1200) return;
            var s = u.shadow;
            int reads = s == null || s.footwork == null ? -1 : s.footwork.ceilingReads, blocks = s == null || s.ceiling == null ? -1 : s.ceiling.blockReads;
            SoldierGameTests.log("W3-6 %s jumps=%d bonks=%d hits=%d crits=%d jumpsPerHit=%.2f ceilingReads=%d blockReads=%d", tunnel ? "tunnel" : "open",
                    n[0], n[1], n[2], n[3], n[2] == 0 ? Double.NaN : n[0] / (double) n[2], reads, blocks);
            CritFixGameTests.kill(ctx, target);
            if (n[2] < 10) throw SoldierGameTests.error(ctx, "W3-6 %s: only %d hits", tunnel ? "tunnel" : "open", n[2]);
            if (tunnel && (n[0] > JUMPS_PER_HIT * n[2] || n[3] == 0))
                throw SoldierGameTests.error(ctx, "W3-6 tunnel: %d jumps for %d hits (> %.1f per hit) or no crit hit (%d)", n[0], n[2], JUMPS_PER_HIT, n[3]);
            SoldierGameTests.finish(ctx);
        });
    }
}
