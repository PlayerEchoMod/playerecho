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
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import java.util.Locale;

/**
 * 作者 11-19「士兵在高草丛 / 花丛不劈开杂草后攻击」：两人之间与脚下是一片高草（夹着玫瑰丛、丁香），原版准星（OUTLINE）先落在草上。
 * 兵照原版客户端左键：准星在草上就先把草劈掉（一下瞬间破坏），草没了准星才落到人身上。不让攻击穿草。
 * 一名兵（tier = aim 档）对一名站着不动的敌方假人 800 tick：命中 ≥ 10 次、劈掉的植物 ≥ 1 株
 */
public class GrassCutGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_grass_cut", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void grass_cut_t3(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return; run(ctx, 3, 9431); }

    @GameTest(environment = "fakesoldiers-gametest:ac_grass_cut", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void grass_cut_t1(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return; run(ctx, 1, 9432); }

    private static final int X0 = 24, X1 = 42, Z0 = 34, Z1 = 47;

    private static void run(GameTestHelper ctx, int tier, long seed) {
        SoldierGameTests.reset(ctx, seed);
        SoldierGameTests.bestBot();
        SoldierGameTests.arena(ctx, 4);
        int plants = 0;
        for (int x = X0; x <= X1; x++) for (int z = Z0; z <= Z1; z++) {
            BlockState s = ((x + 2 * z) % 9 == 0 ? Blocks.ROSE_BUSH : (x * 3 + z) % 11 == 0 ? Blocks.LILAC : Blocks.TALL_GRASS).defaultBlockState();
            // 高草 / 花只长在泥土类方块上：石头地面上 neighbor update 当场把它弹掉
            ctx.setBlock(new BlockPos(x, 0, z), Blocks.GRASS_BLOCK);
            DoublePlantBlock.placeAt(ctx.getLevel(), s, ctx.absolutePos(new BlockPos(x, 1, z)), 3);
            plants++;
        }
        int placed = 0;
        for (int x = X0; x <= X1; x++) for (int z = Z0; z <= Z1; z++) if (ctx.getBlockState(new BlockPos(x, 2, z)).getBlock() instanceof DoublePlantBlock) placed++;
        int total = placed;
        if (total < plants * 9 / 10) throw SoldierGameTests.error(ctx, "GRASS-CUT: only %d / %d tall plants placed", total, plants);
        var server = ctx.getLevel().getServer();
        var board = server.getScoreboard();
        if (board.getPlayerTeam("gt_law") == null) board.addPlayerTeam("gt_law");
        GtFixtures.enemyTeam("gt_law", true);
        String target = "GtGrass" + tier;
        SoldierGameTests.spawn(ctx, new Vec3(30.5, 1, 40.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        boolean[] spawned = {false};
        long[] start = {-1};
        int[] hits = {0}, lastHurt = {0}, firstHit = {-1};
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = SoldierGameTests.unit(ctx)) == null) return;
            if (!spawned[0]) {
                spawned[0] = true;
                CritFixGameTests.spawn(ctx, target, new Vec3(36.5, 1, 40.5), 90);
                return;
            }
            var t = server.getPlayerList().getPlayerByName(target);
            if (t == null || t.tickCount < 3) return;
            var p = bot[0];
            if (start[0] < 0) {
                board.addPlayerToTeam(t.getScoreboardName(), board.getPlayerTeam("gt_law"));
                t.getInventory().clearContent();
                t.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
                t.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                t.setHealth(1024);
                NullArmy.setHabit(p.getName().getString(), "tier.aim", String.valueOf(tier));
                start[0] = ctx.getTick();
                return;
            }
            long age = ctx.getTick() - start[0];
            if (age % 20 == 0) {
                t.setHealth(1024);
                p.setHealth(p.getMaxHealth());
                CritFixGameTests.command(ctx, "player " + target + " look at " + String.format(Locale.ROOT, "%.2f %.2f %.2f", p.getX(), p.getEyeY(), p.getZ()));
            }
            if (t.hurtTime > lastHurt[0] && t.getLastHurtByMob() == p && hits[0]++ == 0) firstHit[0] = (int) age;
            lastHurt[0] = t.hurtTime;
            if (age < 800) return;
            int left = 0;
            for (int x = X0; x <= X1; x++) for (int z = Z0; z <= Z1; z++) if (ctx.getBlockState(new BlockPos(x, 2, z)).getBlock() instanceof DoublePlantBlock) left++;
            SoldierGameTests.log("GRASS-CUT t%d hits=%d firstHit=t%d plantsCut=%d/%d", tier, hits[0], firstHit[0], total - left, total);
            CritFixGameTests.kill(ctx, target);
            if (hits[0] < 10) throw SoldierGameTests.error(ctx, "GRASS-CUT t%d: only %d hits in 800 ticks through tall grass (plants cut %d / %d)", tier, hits[0], total - left, total);
            if (total - left < 1) throw SoldierGameTests.error(ctx, "GRASS-CUT t%d: no plant was cut", tier);
            SoldierGameTests.finish(ctx);
        });
    }
}
