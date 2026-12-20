package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.brain.core.AtomFailMemory;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.move.Survival;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;

/**
 * atoms_framework §5 / §7.3 B 线验收："失败后第二次计划不同"。
 * 旧代码上（没有挖掘原子的耐心）：开挖后挖不动的块要等 PathFollow 的 BUSY_WATCH 240 tick 才重找，期间一直按着左键挖同一格（红）
 */
public class AtomPlaceDigGameTests {
    /** 开挖后多少 tick 内必须判失败并换掉挖这一格的计划（徒手挖干草块预计 15 tick → 耐心 32） */
    static final int REPLAN_WITHIN = 100;

    @GameTest(environment = "fakesoldiers-gametest:ac_boss1130_build_hand", structure = "fakesoldiers-gametest:arena", maxTicks = 90)
    public void anUnsupportedPlacementLeavesTheSwordInHand(GameTestHelper ctx) {
        CritFixGameTests.floor(ctx);
        var world = ctx.getLevel();
        var server = world.getServer();
        String name = "gt_boss30_build";
        var actor = GtBots.spawn(server, name, ctx.absoluteVec(new Vec3(8.5, 1, 10.5)), 0, 0, world.dimension().identifier());
        ctx.assertTrue(actor != null, "builder is present");
        actor.getInventory().clearContent();
        actor.getInventory().add(new ItemStack(Items.NETHERITE_SWORD));
        actor.getInventory().add(new ItemStack(Items.END_STONE, 16));
        int sword = BotInput.hotbar(actor, stack -> stack.is(Items.NETHERITE_SWORD));
        int block = BotInput.hotbar(actor, stack -> stack.is(Items.END_STONE));
        BotInput.selectSlot(actor, sword);
        BlockPos unsupported = ctx.absolutePos(new BlockPos(8, 4, 12));
        BlockPos supported = ctx.absolutePos(new BlockPos(8, 1, 12));
        ctx.runAtTickTime(10, () -> {
            BotInput.of(actor).release(actor);
            ctx.assertTrue(!Survival.place(actor, unsupported), "an unsupported placement cannot click");
            ctx.assertTrue(BotInput.of(actor).frame().select() != block, "an unsupported attempt must never request the end stone slot");
        });
        ctx.runAtTickTime(11, () -> {
            ctx.assertTrue(actor.getMainHandItem().is(Items.NETHERITE_SWORD), "the main hand stays on the sword");
            BotInput.of(actor).release(actor);
            Survival.place(actor, supported);
            ctx.assertTrue(BotInput.of(actor).frame().select() == block, "a reachable face still requests the preferred block");
        });
        ctx.runAtTickTime(12, () -> {
            var aim = Sight.rotationTo(actor, Vec3.atBottomCenterOf(supported));
            actor.setYRot(aim[0]);
            actor.setXRot(aim[1]);
            BotInput.selectSlot(actor, block);
            BotInput.of(actor).release(actor);
            ctx.assertTrue(Survival.place(actor, supported), "the selected end stone can use the reachable face");
        });
        ctx.runAtTickTime(16, () -> {
            ctx.assertTrue(world.getBlockState(supported).is(Blocks.END_STONE), "the native placement wrote the block");
            GtBots.kill(server, name);
            ctx.succeed();
        });
    }

    /**
     * 封闭走廊（z 9..11、净高 2，两侧石墙、石顶，x = 0 端封死）里 x = 8 一堵两格高的干草墙，墙后 x = 20 一个挂可见名牌的靶子；兵在 x = 3 出生，身上的镐 / 斧 / 锹 / 锄都拿掉
     * （徒手挖石头超过挖掘上限，只能挖干草）。兵开始挖第一格干草时给它挖掘疲劳 III（开挖时的预计破坏 tick 不变，实际挖不动）。
     * 断言：REPLAN_WITHIN tick 内这一格写进通用失败记忆 (DIG, 格)，且兵不再挖它、现在的路也不再改这一格
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_atom_dig_fail", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_atom_dig_fail_second_plan_differs(GameTestHelper ctx) {
        reset(ctx, 7301);
        arena(ctx, 8);
        for (int x = 0; x <= 32; x++) {
            for (int y = 1; y <= 3; y++) {
                ctx.setBlock(new BlockPos(x, y, 8), Blocks.STONE);
                ctx.setBlock(new BlockPos(x, y, 12), Blocks.STONE);
            }
            for (int z = 9; z <= 11; z++) ctx.setBlock(new BlockPos(x, 3, z), Blocks.STONE);
        }
        for (int y = 1; y <= 2; y++) for (int z = 9; z <= 11; z++) {
            ctx.setBlock(new BlockPos(0, y, z), Blocks.STONE);
            ctx.setBlock(new BlockPos(8, y, z), Blocks.HAY_BLOCK);
        }
        // 名牌可见：隔着干草墙只能靠名牌知道靶子在哪（SKILLS §3.8.6，同 SoldierGameTests.digTarget）；不挂可见名牌兵选不上它、原地不动
        var target = dummy(ctx, new Vec3(20.5, 1, 10.5));
        target.setCustomName(net.minecraft.network.chat.Component.literal("ATOM-DIG target"));
        target.setCustomNameVisible(true);
        boolean[] spawned = {false};
        ServerPlayer[] bot = {null};
        long[] cell = {Long.MIN_VALUE};
        int[] startedAt = {-1}, failedAt = {-1};
        ctx.failIfEver(() -> {
            if (!spawned[0]) {
                spawn(ctx, new Vec3(3.5, 1, 10.5), -90f, TroopFixture.SOLDIER, null);
                spawned[0] = true;
                return;
            }
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            BotUnit u = NullArmy.unitOf(p);
            if (u == null) return;
            int tick = (int) ctx.getTick();
            int now = ctx.getLevel().getServer().getTickCount();
            if (cell[0] == Long.MIN_VALUE) {
                var inv = p.getInventory();
                for (int i = 0; i < inv.getContainerSize(); i++) {
                    ItemStack s = inv.getItem(i);
                    if (s.is(ItemTags.PICKAXES) || s.is(ItemTags.AXES) || s.is(ItemTags.SHOVELS) || s.is(ItemTags.HOES)) inv.setItem(i, ItemStack.EMPTY);
                }
                long c = u.nav().digging();
                if (c != Long.MIN_VALUE) {
                    cell[0] = c;
                    startedAt[0] = tick;
                    p.addEffect(new MobEffectInstance(MobEffects.MINING_FATIGUE, 2000, 2));
                    log("ATOM-DIG: started digging %d at tick %d, mining fatigue III applied", c, tick);
                } else if (tick > 600) {
                    throw error(ctx, "ATOM-DIG: never started digging the hay wall (at %s, path %s)", ctx.relativeVec(p.position()), u.nav().pathKind());
                }
                return;
            }
            boolean failed = u.atomFails.failed(AtomFailMemory.Kind.DIG, cell[0], now);
            if (failed && failedAt[0] < 0) {
                failedAt[0] = tick;
                log("ATOM-DIG: dig of %d failed %d ticks after it started", cell[0], tick - startedAt[0]);
            }
            boolean stillDigging = u.nav().digging() == cell[0], planned = u.nav().pathEdits(cell[0]);
            if (failedAt[0] >= 0 && !stillDigging && !planned) {
                log("ATOM-DIG: second plan at tick %d no longer digs %d (path %s, trig %s)", tick, cell[0], u.nav().pathKind(), u.nav().trigDebug());
                finish(ctx);
                return;
            }
            if (tick - startedAt[0] > REPLAN_WITHIN)
                throw error(ctx, "ATOM-DIG: %d ticks after digging started: failure recorded %s, still digging %s, path still edits the cell %s (path %s)",
                        tick - startedAt[0], failedAt[0] >= 0, stillDigging, planned, u.nav().pathKind());
        });
    }
}
