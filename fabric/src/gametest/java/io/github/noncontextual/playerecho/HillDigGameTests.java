package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.brain.core.Range;

import io.github.noncontextual.playerecho.input.Crosshair;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import java.util.HashMap;
import java.util.Map;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;

/**
 * 追敌上山不凿台阶（docs/research/replay_city_hill_1120.md，作者 11-20「我上去以后他们倾向于阶梯式挖穿山到达山顶，这是不合理的，
 * 珍珠，把两格 / 三个高的高度差搭到一个高度差更合理」）。场地 arena_tall，地面 y = 0，兵在 (4.5, 1, 9.5) 朝东，靶子（不动的尸壳）在台上。
 * 兵手上：默认装备（64 块末地石）+ 效率 V 下界合金镐；珍珠、风弹拿掉（只比走 / 搭 / 挖）
 */
public class HillDigGameTests {
    /** 泥土块（录像里挖得最多的是泥 / 草，非对口工具 15 tick 一块）；返回每一格 */
    static Map<BlockPos, BlockState> fillRecorded(GameTestHelper ctx, int x0, int y0, int z0, int x1, int y1, int z1, Map<BlockPos, BlockState> out) {
        for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) {
            BlockPos rel = new BlockPos(x, y, z);
            ctx.setBlock(rel, Blocks.DIRT);
            out.put(ctx.absolutePos(rel), ctx.getBlockState(rel));
        }
        return out;
    }

    /** 场内 y 1..top 新出现的末地石（兵垫 / 搭的块） */
    static int placed(GameTestHelper ctx, int top) {
        int n = 0;
        for (int x = 0; x < 40; x++) for (int z = 0; z < 30; z++) for (int y = 1; y <= top; y++)
            if (ctx.getBlockState(new BlockPos(x, y, z)).is(Blocks.END_STONE)) n++;
        return n;
    }

    static void kit(GameTestHelper ctx, ServerPlayer p) {
        var inv = p.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (s.is(Items.ENDER_PEARL) || s.is(Items.WIND_CHARGE)) inv.setItem(i, ItemStack.EMPTY);
        }
        DigGameTests.pickaxeInHotbar(ctx, p);
    }

    /**
     * AC-HILL-1（F1）：录像地形 #3（5 格高台，15 格外有坡道）/ #10（6 格高台，一侧长坡）的 moveTo 驱动、全套道具，种子同 ac_terrain_mv_t03_full /
     * t10_full：台一块不挖、放块 ≤ 2（走坡），到终点。修前（o11_stage_c_1120 §3.4 第 4 条）：目标高出 3 格直接跑贪心的改地形搜索，
     * 70% / 90% 的趟次挖高台，从不和走坡比价；作者在这两块从没挖过。
     * （原先自建的 8 格山 + 坡：靶子在山顶时兵走到半坡就看不见靶子、脱离交战，测的不是选路，换成 moveTo 驱动的录像地形）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_hill_dig", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_hill_walk_t03(GameTestHelper ctx) {
        walk(ctx, 1631091066L, "ac_hill_walk_t03", 3, "AC-HILL-1 t03");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_hill_dig", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_hill_walk_t10(GameTestHelper ctx) {
        walk(ctx, 1104871520L, "ac_hill_walk_t10", 10, "AC-HILL-1 t10");
    }

    private static void walk(GameTestHelper ctx, long seed, String test, int tid, String tag) {
        // moveTo 驱动：兵按 reset 的种子出（同种子 = 同 ac_terrain_mv_t03_full / t10_full 那名兵）
        TerrainRunGameTests.run(ctx, seed, test, tid, "full", false, false, r -> {
            log("%s outcome=%s ticks=%d placed=%d mined=%d", tag, r.outcome(), r.ticks(), r.placed(), r.mined());
            ctx.assertTrue("arrived".equals(r.outcome()), tag + ": " + r.outcome() + " after " + r.ticks() + " ticks");
            ctx.assertTrue(r.mined() == 0, tag + ": dug " + r.mined() + " block(s) into the platform");
            ctx.assertTrue(r.placed() <= 2, tag + ": placed " + r.placed() + " blocks instead of walking the ramp");
        });
    }

    /**
     * AC-HILL-2 / 3（F2）：场地整宽的泥土台（x ≥ 12，2 / 3 格高，绕不过去），靶子在台上。兵垫块上台：台一块不挖，至少放 1 块，400 tick 内够到靶子。
     * 修前：挖上 1 格（9 + 15 + 20 ≈ 44）比垫 1 块再上（9 + 10 + 60 + 9 = 88）便宜，兵往台里凿台阶
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_hill_dig", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 600)
    public void ac_hill_rise_2_places(GameTestHelper ctx) {
        rise(ctx, 2, 11202, "AC-HILL-2");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_hill_dig", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 600)
    public void ac_hill_rise_3_places(GameTestHelper ctx) {
        rise(ctx, 3, 11203, "AC-HILL-3");
    }

    private static void rise(GameTestHelper ctx, int h, long seed, String tag) {
        reset(ctx, seed);
        arena(ctx, 8);
        Map<BlockPos, BlockState> hill = fillRecorded(ctx, 12, 1, 0, 79, h, 79, new HashMap<>());
        run(ctx, hill, new Vec3(17.5, 1 + h, 9.5), h + 1, 400, -1, tag);
    }

    /** maxPlaced < 0：至少放 1 块（垫上去）；否则至多放这么多块 */
    private static void run(GameTestHelper ctx, Map<BlockPos, BlockState> hill, Vec3 targetAt, int top, int limit, int maxPlaced, String tag) {
        Husk t = DigGameTests.target(ctx, targetAt);
        spawn(ctx, new Vec3(4.5, 1, 9.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        int[] start = {-1};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                kit(ctx, bot[0]);
                start[0] = (int) ctx.getTick();
            }
            ServerPlayer p = bot[0];
            int mined = DigGameTests.gone(ctx, hill), tick = (int) ctx.getTick() - start[0];
            if (mined > 0) throw error(ctx, "%s: dug %d hill block(s) at tick %d, at %s", tag, mined, tick, ctx.relativeVec(p.position()));
            if (Crosshair.inReach(p, t, Range.MELEE_REACH) && p.hasLineOfSight(t)) {
                int placed = placed(ctx, top + 2);
                log("%s pass: reached the target at tick %d, mined 0, placed %d, at %s", tag, tick, placed, ctx.relativeVec(p.position()));
                if (maxPlaced < 0) ctx.assertTrue(placed >= 1, tag + ": reached the top without placing a block");
                else ctx.assertTrue(placed <= maxPlaced, tag + ": placed " + placed + " blocks instead of walking the slope");
                finish(ctx);
            }
            if (tick >= limit) throw error(ctx, "%s: not at the target after %d ticks (at %s, placed %d)", tag, limit, ctx.relativeVec(p.position()), placed(ctx, top + 2));
        });
    }
}
