package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.input.Crosshair;
import io.github.noncontextual.playerecho.input.BotInput;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;

/**
 * 挖掘取舍与卡住兜底（docs/research/dig_1108.md；作者 11-08 A / D / E 与「注意挖门还有石栅栏」，AC §48）。
 * 场地 arena（28 × 6 × 24），地面 y = 0，兵在 (5.5, 1, 11.5) 朝东，靶子（名牌可见的尸壳）在墙后 (14.5, 1, 11.5)
 */
public class DigGameTests {
    /** x = 10 一道贯穿场地、height 格高的墙，z = gap0..gap1 留缺口（-1 = 不留）；返回墙的每一格 */
    static Map<BlockPos, BlockState> wall(GameTestHelper ctx, BlockState block, int height, int gap0, int gap1) {
        arena(ctx, 6);
        Map<BlockPos, BlockState> out = new HashMap<>();
        for (int z = 0; z < 24; z++) {
            if (z >= gap0 && z <= gap1) continue;
            for (int y = 1; y <= height; y++) {
                BlockPos rel = new BlockPos(10, y, z);
                ctx.setBlock(rel, block);
                out.put(ctx.absolutePos(rel), ctx.getBlockState(rel));
            }
        }
        return out;
    }

    /** 原来是墙、现在不是那种方块的格数（栅栏 / 墙会随邻格改连接状态，按方块种类比） */
    static int gone(GameTestHelper ctx, Map<BlockPos, BlockState> was) {
        int n = 0;
        for (var e : was.entrySet()) if (!ctx.getLevel().getBlockState(e.getKey()).is(e.getValue().getBlock())) n++;
        return n;
    }

    static Husk target(GameTestHelper ctx, Vec3 rel) {
        Husk t = dummy(ctx, rel);
        t.setCustomName(Component.literal("dig target"));
        t.setCustomNameVisible(true);
        return t;
    }

    static ItemStack pickaxe(GameTestHelper ctx) {
        ItemStack pick = new ItemStack(Items.NETHERITE_PICKAXE);
        var reg = ctx.getLevel().registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT);
        pick.enchant(reg.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.EFFICIENCY), 5);
        return pick;
    }

    /** 背包里别的镐清掉，效率 V 下界合金镐放进快捷栏（第一个空格，没有空格放 6） */
    static int pickaxeInHotbar(GameTestHelper ctx, ServerPlayer p) {
        var inv = p.getInventory();
        for (int i = 0; i < 36; i++) if (inv.getItem(i).is(net.minecraft.tags.ItemTags.PICKAXES)) inv.setItem(i, ItemStack.EMPTY);
        int slot = 6;
        for (int i = 0; i < 9; i++) if (inv.getItem(i).isEmpty()) { slot = i; break; }
        inv.setItem(slot, pickaxe(ctx));
        return slot;
    }

    static void noPickaxe(ServerPlayer p) {
        var inv = p.getInventory();
        for (int i = 0; i < 36; i++) if (inv.getItem(i).is(net.minecraft.tags.ItemTags.PICKAXES)) inv.setItem(i, ItemStack.EMPTY);
    }

    /** 背包里能放的方块、珍珠、风弹全拿掉：只剩挖这一条路（不垫、不搭、不扔珍珠飞出去） */
    static void noBlocksNoPearls(ServerPlayer p) {
        var inv = p.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (s.getItem() instanceof net.minecraft.world.item.BlockItem || s.is(Items.ENDER_PEARL) || s.is(Items.WIND_CHARGE)) inv.setItem(i, ItemStack.EMPTY);
        }
    }

    /**
     * AC-DIG-ORDER-1：2 格高石墙贯穿场地，只在 z = 21..22 留缺口（从兵到靶子绕约 20 格），快捷栏有效率 V 下界合金镐：
     * 兵挖穿墙（1–4 块）走过去，不往缺口走（z 不超过 16.5），400 tick 内够到靶子。修前：第一阶段找到绕 20 格的路就走，从不考虑挖
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_dig_long_detour", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void ac_dig_long_detour_wall(GameTestHelper ctx) {
        reset(ctx, 11081);
        Map<BlockPos, BlockState> w = wall(ctx, Blocks.STONE.defaultBlockState(), 2, 21, 22);
        Husk t = target(ctx, new Vec3(14.5, 1, 11.5));
        spawn(ctx, new Vec3(5.5, 1, 11.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        double[] maxZ = {0};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                pickaxeInHotbar(ctx, bot[0]);
            }
            ServerPlayer p = bot[0];
            Vec3 rel = ctx.relativeVec(p.position());
            maxZ[0] = Math.max(maxZ[0], rel.z);
            int mined = gone(ctx, w);
            if (maxZ[0] > 16.5) throw error(ctx, "AC-DIG-ORDER-1: walked toward the far gap (z=%.1f), mined %d", maxZ[0], mined);
            if (Crosshair.inReach(p, t, Range.MELEE_REACH) && p.hasLineOfSight(t) && rel.x > 11) {
                log("AC-DIG-ORDER-1 pass: through the wall at tick %d, mined %d, max z %.1f", ctx.getTick(), mined, maxZ[0]);
                ctx.assertTrue(mined >= 1 && mined <= 4, "AC-DIG-ORDER-1: mined " + mined);
                finish(ctx);
            }
            if (ctx.getTick() >= 400) throw error(ctx, "AC-DIG-ORDER-1: not through at %s, mined %d", rel, mined);
        });
    }

    /** 专用的军队（不是 null 军，不碰别的测试的兵）：这名兵编进第 3 队、这一队单独关掉「地形破坏」；测试结束（含失败）退出、开回来 */
    static final String OFF_ARMY = "gt_dig_off";
    static final int OFF_SQUAD = 3;

    /** 11-08 起地形破坏按编队：全军默认照旧允许，只有这名兵所在的编队单独设了不允许 */
    static void terrainOff(ServerPlayer p) {
        LeaderArmy a = LeaderArmy.of(OFF_ARMY);
        a.members.put(p.getName().getString().toLowerCase(Locale.ROOT), OFF_SQUAD);
        a.terrain = true;
        a.squadTerrain.put(OFF_SQUAD, false);
        if (OrderFixtures.terrainAllowed(p)) throw new IllegalStateException("AC-DIG-OFF-1 fixture: the squad setting must disable terrain");
    }

    static void terrainRestore() {
        LeaderArmy a = LeaderArmy.of(OFF_ARMY);
        a.members.clear();
        a.terrain = true;
        a.squadTerrain.clear();
    }

    /**
     * AC-DIG-OFF-1：同 AC-DIG-ORDER-1 的场地与镐，这名兵所在的编队单独设了「地形破坏 不允许」（全军默认允许）：墙一块不少，兵绕缺口过去，600 tick 内够到靶子
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_dig_terrain_off", structure = "fakesoldiers-gametest:arena", maxTicks = 700)
    public void ac_dig_terrain_off(GameTestHelper ctx) {
        reset(ctx, 11082);
        terrainRestore();
        Map<BlockPos, BlockState> w = wall(ctx, Blocks.STONE.defaultBlockState(), 2, 21, 22);
        Husk t = target(ctx, new Vec3(14.5, 1, 11.5));
        spawn(ctx, new Vec3(5.5, 1, 11.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        ctx.failIfEver(() -> {
            try {
                if (bot[0] == null) {
                    if ((bot[0] = unit(ctx)) == null) return;
                    pickaxeInHotbar(ctx, bot[0]);
                    terrainOff(bot[0]);
                }
                ServerPlayer p = bot[0];
                int mined = gone(ctx, w);
                if (mined > 0) throw error(ctx, "AC-DIG-OFF-1: terrain off but %d wall blocks changed", mined);
                if (Crosshair.inReach(p, t, Range.MELEE_REACH) && p.hasLineOfSight(t) && ctx.relativeVec(p.position()).x > 11) {
                    log("AC-DIG-OFF-1 pass: around the wall at tick %d, mined 0", ctx.getTick());
                    terrainRestore();
                    finish(ctx);
                    return;
                }
                if (ctx.getTick() >= 600) throw error(ctx, "AC-DIG-OFF-1: not around at %s", ctx.relativeVec(p.position()));
            } catch (RuntimeException e) {
                terrainRestore();
                throw e;
            }
        });
    }

    /**
     * AC-DIG-STUCK-1：锤兵（指挥官）站在 2 格高的 1 × 1 石圈里（上面空着），靶子在圈外 7 格，背包里的方块 / 珍珠 / 风弹 / 烟花全拿掉、快捷栏有效率 V 下界合金镐，
     * 卡住兜底的延迟钉成 60 tick（每兵习惯 build.stuckDigTicks，3–5 秒）：从绑定起 110 tick 内挖开圈（≥ 1 块）走出原格。
     * 修前：锤兵交战中不改地形（第二阶段不跑），四面能看见天、不算四面封死，一直站着（research/dig_1108 §3.3）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_dig_stuck_pit", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void ac_dig_stuck_pit_mace(GameTestHelper ctx) {
        reset(ctx, 11083);
        arena(ctx, 6);
        Map<BlockPos, BlockState> ring = new HashMap<>();
        for (int x = 4; x <= 6; x++) for (int z = 10; z <= 12; z++) for (int y = 1; y <= 2; y++) {
            if (x == 5 && z == 11) continue;
            BlockPos rel = new BlockPos(x, y, z);
            ctx.setBlock(rel, Blocks.STONE);
            ring.put(ctx.absolutePos(rel), ctx.getBlockState(rel));
        }
        Husk t = target(ctx, new Vec3(12.5, 1, 11.5));
        spawn(ctx, new Vec3(5.5, 1, 11.5), -90f, TroopFixture.COMMANDER, null);
        ServerPlayer[] bot = {null};
        long[] bound = {-1};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                noBlocksNoPearls(bot[0]);
                var inv = bot[0].getInventory();
                for (int i = 0; i < 36; i++) if (inv.getItem(i).is(Items.FIREWORK_ROCKET)) inv.setItem(i, ItemStack.EMPTY);
                pickaxeInHotbar(ctx, bot[0]);
                NullArmy.unitOf(bot[0]).nav().stuckDigTicks(60);
                bound[0] = ctx.getTick();
            }
            ServerPlayer p = bot[0];
            long dt = ctx.getTick() - bound[0];
            BlockPos feet = BlockPos.containing(ctx.relativeVec(p.position()).add(0, 0.01, 0));
            int mined = gone(ctx, ring);
            if (feet.getX() != 5 || feet.getZ() != 11) {
                log("AC-DIG-STUCK-1 pass: out of the pit %d ticks after binding, mined %d, at %s", dt, mined, ctx.relativeVec(p.position()));
                ctx.assertTrue(mined >= 1, "AC-DIG-STUCK-1: left the pit without digging (mined 0)");
                ctx.assertTrue(dt <= 110, "AC-DIG-STUCK-1: out after " + dt + " ticks");
                finish(ctx);
                return;
            }
            if (dt > 110) throw error(ctx, "AC-DIG-STUCK-1: still in the pit after %d ticks, mined %d", dt, mined);
        });
    }

    static void pickaxeInPack(GameTestHelper ctx, ServerPlayer p) {
        noPickaxe(p);
        p.getInventory().setItem(20, pickaxe(ctx));
    }

    /** 这一 tick 输入层在破坏方块（按住左键挖着），手里不是镐 */
    static boolean diggingWithoutPickaxe(ServerPlayer p) {
        return BotInput.of(p).mining.breaking() && !p.getMainHandItem().is(net.minecraft.tags.ItemTags.PICKAXES);
    }

    /** S2c §2.8 (AC-S2C-Q3-1). */
    @GameTest(environment = "fakesoldiers-gametest:ac_s2c_q3_dig_mace", structure = "fakesoldiers-gametest:arena", maxTicks = 630)
    public void ac_s2c_q3_dig_mace(GameTestHelper ctx) {
        reset(ctx, 12181);
        arena(ctx, 6);
        Map<BlockPos, BlockState> wall = new HashMap<>();
        for (int x = 0; x < 28; x++) for (int z = 0; z < 24; z++) {
            ctx.setBlock(new BlockPos(x, 4, z), Blocks.STONE);
            for (int y = 1; y <= 3; y++) {
                BlockPos pos = new BlockPos(x, y, z);
                if (x >= 10 && x <= 12) {
                    ctx.setBlock(pos, Blocks.STONE);
                    wall.put(ctx.absolutePos(pos), ctx.getBlockState(pos));
                } else if (x == 0 || x == 27 || z == 0 || z == 23) {
                    ctx.setBlock(pos, Blocks.BEDROCK);
                }
            }
        }
        Husk victim = target(ctx, new Vec3(17.5, 1, 11.5));
        spawn(ctx, new Vec3(5.5, 1, 11.5), -90f, TroopFixture.COMMANDER, null);
        ServerPlayer[] actor = {null};
        boolean[] reached = {false};
        ctx.failIfEver(() -> {
            if (actor[0] == null) {
                actor[0] = unit(ctx);
                if (actor[0] == null) return;
                ctx.assertTrue(MacePack.carries(actor[0]), "AC-S2C-Q3-1 fixture needs a mace");
                pickaxeInPack(ctx, actor[0]);
            }
            ServerPlayer p = actor[0];
            MacePack pack = MacePack.LIVE.get(p.getUUID());
            ctx.assertTrue(pack != null, "AC-S2C-Q3-1: lost mace observation in the tunnel");
            ctx.assertFalse(p.isFallFlying() || pack.lift.active() || pack.slot.airRunning(), "AC-S2C-Q3-1: started a flight macro in the tunnel");
            ctx.assertFalse(diggingWithoutPickaxe(p), "AC-S2C-Q3-1: dug without a pickaxe at tick " + ctx.getTick());
            Vec3 at = ctx.relativeVec(p.position());
            reached[0] |= at.x > 13 && Crosshair.inReach(p, victim, Range.MELEE_REACH);
            if (reached[0] && victim.getHealth() < victim.getMaxHealth()) {
                ctx.assertTrue(DigGameTests.gone(ctx, wall) >= 3, "AC-S2C-Q3-1: reached the target without digging through the three layers");
                finish(ctx);
            } else if (ctx.getTick() >= 600) {
                throw error(ctx, "AC-S2C-Q3-1: no melee hit after 600 ticks, mined=%d reached=%s at=%s",
                        DigGameTests.gone(ctx, wall), reached[0], at);
            }
        });
    }

    /**
     * AC-DIG-TOOL-1 ①：2 格厚石墙贯穿场地、y = 3 封顶（绕不过、垫不过），效率 V 下界合金镐只在背包 20 格：兵先把镐取上来再挖——
     * 输入层在破坏方块的每一 tick 手里都是镐（0 次例外），580 tick 内过墙够到靶子。修前：取物还没到手就拿着剑 / 斧挖（0.8.9 非锤兵 18%、锤兵 98% 的挖掘采样）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_dig_tool_pack", structure = "fakesoldiers-gametest:arena", maxTicks = 700)
    public void ac_dig_tool_from_pack(GameTestHelper ctx) {
        reset(ctx, 11084);
        arena(ctx, 6);
        Map<BlockPos, BlockState> w = new HashMap<>();
        for (int x = 0; x < 28; x++) for (int z = 0; z < 24; z++) ctx.setBlock(new BlockPos(x, 3, z), Blocks.STONE);
        for (int x = 10; x <= 11; x++) for (int z = 0; z < 24; z++) for (int y = 1; y <= 2; y++) {
            BlockPos rel = new BlockPos(x, y, z);
            ctx.setBlock(rel, Blocks.STONE);
            w.put(ctx.absolutePos(rel), ctx.getBlockState(rel));
        }
        Husk t = target(ctx, new Vec3(16.5, 1, 11.5));
        spawn(ctx, new Vec3(5.5, 1, 11.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        int[] wrong = {0}, digging = {0};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                pickaxeInPack(ctx, bot[0]);
            }
            ServerPlayer p = bot[0];
            if (BotInput.of(p).mining.breaking()) digging[0]++;
            if (diggingWithoutPickaxe(p)) {
                wrong[0]++;
                log("AC-DIG-TOOL-1 digging with %s at tick %d", p.getMainHandItem().getItem(), ctx.getTick());
            }
            if (Crosshair.inReach(p, t, Range.MELEE_REACH) && p.hasLineOfSight(t) && ctx.relativeVec(p.position()).x > 12) {
                log("AC-DIG-TOOL-1 pass: through at tick %d, mined %d, breaking ticks %d, without pickaxe %d", ctx.getTick(), gone(ctx, w), digging[0], wrong[0]);
                ctx.assertTrue(wrong[0] == 0, "AC-DIG-TOOL-1: " + wrong[0] + " breaking ticks without the pickaxe in hand");
                finish(ctx);
            }
            if (ctx.getTick() >= 580) throw error(ctx, "AC-DIG-TOOL-1: not through, mined %d, at %s", gone(ctx, w), ctx.relativeVec(p.position()));
        });
    }

    /**
     * AC-DIG-TOOL-1 ②：同 AC-DIG-STUCK-1 的圈（末地石），指挥官（锤兵）的镐只在背包 20 格（0.8.9 实机锤兵的镐全在背包主区）：卡住兜底挖出前先取镐，
     * 破坏方块的每一 tick 手里都是镐，绑定后 160 tick 内走出原格
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_dig_tool_pack_mace", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void ac_dig_tool_from_pack_mace(GameTestHelper ctx) {
        reset(ctx, 11085);
        arena(ctx, 6);
        Map<BlockPos, BlockState> ring = new HashMap<>();
        for (int x = 4; x <= 6; x++) for (int z = 10; z <= 12; z++) for (int y = 1; y <= 2; y++) {
            if (x == 5 && z == 11) continue;
            BlockPos rel = new BlockPos(x, y, z);
            ctx.setBlock(rel, Blocks.END_STONE);
            ring.put(ctx.absolutePos(rel), ctx.getBlockState(rel));
        }
        target(ctx, new Vec3(12.5, 1, 11.5));
        spawn(ctx, new Vec3(5.5, 1, 11.5), -90f, TroopFixture.COMMANDER, null);
        ServerPlayer[] bot = {null};
        long[] bound = {-1};
        int[] wrong = {0};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                noBlocksNoPearls(bot[0]);
                var inv = bot[0].getInventory();
                for (int i = 0; i < 36; i++) if (inv.getItem(i).is(Items.FIREWORK_ROCKET)) inv.setItem(i, ItemStack.EMPTY);
                pickaxeInPack(ctx, bot[0]);
                NullArmy.unitOf(bot[0]).nav().stuckDigTicks(60);
                bound[0] = ctx.getTick();
            }
            ServerPlayer p = bot[0];
            long dt = ctx.getTick() - bound[0];
            if (diggingWithoutPickaxe(p)) wrong[0]++;
            BlockPos feet = BlockPos.containing(ctx.relativeVec(p.position()).add(0, 0.01, 0));
            if (feet.getX() != 5 || feet.getZ() != 11) {
                log("AC-DIG-TOOL-1 mace pass: out %d ticks after binding, mined %d, without pickaxe %d", dt, gone(ctx, ring), wrong[0]);
                ctx.assertTrue(wrong[0] == 0, "AC-DIG-TOOL-1 mace: " + wrong[0] + " breaking ticks without the pickaxe");
                ctx.assertTrue(gone(ctx, ring) >= 1, "AC-DIG-TOOL-1 mace: left without digging");
                finish(ctx);
                return;
            }
            if (dt > 160) throw error(ctx, "AC-DIG-TOOL-1 mace: still in the ring after %d ticks, mined %d, without pickaxe %d", dt, gone(ctx, ring), wrong[0]);
        });
    }

    /**
     * AC-DIG-XHAIR-1：x 10 起是高 1 格的台子（y 1），台边那一列台面上压着两块石头（y 2、3），y 4 封顶（垫不上去，只能挖着上台阶），兵从偏 0.8 格的侧前方走近：
     * 准星先落在哪一块就先挖哪一块，挖掘原子一次都不失败（DIG 失败记忆为空），400 tick 内站上台面够到靶子。
     * 修前：固定上面那块先挖，人站偏时准星被下面那块挡住（0.8.9 NBgn3PO8Cmx 同一格 27 秒重找 81 次）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_dig_xhair", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void ac_dig_crosshair_first(GameTestHelper ctx) {
        reset(ctx, 11086);
        arena(ctx, 6);
        Map<BlockPos, BlockState> cap = new HashMap<>();
        for (int x = 10; x < 28; x++) for (int z = 0; z < 24; z++) {
            ctx.setBlock(new BlockPos(x, 1, z), Blocks.STONE);
            ctx.setBlock(new BlockPos(x, 4, z), Blocks.STONE);
            if (x == 10) for (int y = 2; y <= 3; y++) {
                BlockPos rel = new BlockPos(x, y, z);
                ctx.setBlock(rel, Blocks.STONE);
                cap.put(ctx.absolutePos(rel), ctx.getBlockState(rel));
            }
        }
        Husk t = target(ctx, new Vec3(14.5, 2, 12.3));
        spawn(ctx, new Vec3(5.5, 1, 10.7), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                pickaxeInHotbar(ctx, bot[0]);
            }
            ServerPlayer p = bot[0];
            var fails = NullArmy.unitOf(p).nav().atomFails;
            int failed = fails == null ? 0 : fails.size(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.DIG, p.level().getServer().getTickCount());
            if (failed > 0) throw error(ctx, "AC-DIG-XHAIR-1: %d dig atoms failed (mined %d)", failed, gone(ctx, cap));
            if (Crosshair.inReach(p, t, Range.MELEE_REACH) && p.hasLineOfSight(t) && ctx.relativeVec(p.position()).y > 1.9) {
                log("AC-DIG-XHAIR-1 pass: on the step at tick %d, mined %d", ctx.getTick(), gone(ctx, cap));
                finish(ctx);
            }
            if (ctx.getTick() >= 400) throw error(ctx, "AC-DIG-XHAIR-1: not up at %s, mined %d", ctx.relativeVec(p.position()), gone(ctx, cap));
        });
    }

    // ---------------- 门、活板门、墙、栅栏（作者 11-08「注意挖门还有石栅栏这种东西」，AC-DIG-OBST-1） ----------------

    /**
     * AC-DIG-OBST-1 ①：黑曜石墙（硬名单）贯穿场地、y = 3 封顶，z = 11 是一扇关着的橡木门（1 格宽的唯一通路），快捷栏有镐：
     * 兵右键开门走过去（门还是橡木门、没被挖、没被关上再走），黑曜石一块不少，400 tick 内够到靶子
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_dig_door_corridor", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void ac_dig_wooden_door_opens(GameTestHelper ctx) {
        reset(ctx, 11087);
        arena(ctx, 6);
        for (int x = 0; x < 28; x++) for (int z = 0; z < 24; z++) ctx.setBlock(new BlockPos(x, 3, z), Blocks.STONE);
        Map<BlockPos, BlockState> w = new HashMap<>();
        for (int z = 0; z < 24; z++) for (int y = 1; y <= 2; y++) {
            if (z == 11) continue;
            BlockPos rel = new BlockPos(10, y, z);
            ctx.setBlock(rel, Blocks.OBSIDIAN);
            w.put(ctx.absolutePos(rel), ctx.getBlockState(rel));
        }
        BlockPos doorLo = new BlockPos(10, 1, 11);
        BlockState door = Blocks.OAK_DOOR.defaultBlockState().setValue(net.minecraft.world.level.block.DoorBlock.FACING, net.minecraft.core.Direction.EAST);
        ctx.setBlock(doorLo, door.setValue(net.minecraft.world.level.block.DoorBlock.HALF, net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER));
        ctx.setBlock(doorLo.above(), door.setValue(net.minecraft.world.level.block.DoorBlock.HALF, net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER));
        Husk t = target(ctx, new Vec3(14.5, 1, 11.5));
        spawn(ctx, new Vec3(5.5, 1, 11.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        boolean[] opened = {false};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                pickaxeInHotbar(ctx, bot[0]);
            }
            ServerPlayer p = bot[0];
            BlockState d = ctx.getBlockState(doorLo);
            if (!d.is(Blocks.OAK_DOOR)) throw error(ctx, "AC-DIG-OBST-1 door: the wooden door was broken (%s)", d);
            if (d.getValue(net.minecraft.world.level.block.DoorBlock.OPEN)) opened[0] = true;
            ctx.assertTrue(gone(ctx, w) == 0, "AC-DIG-OBST-1 door: obsidian mined");
            if (Crosshair.inReach(p, t, Range.MELEE_REACH) && p.hasLineOfSight(t) && ctx.relativeVec(p.position()).x > 11) {
                log("AC-DIG-OBST-1 door pass: through at tick %d, opened %s", ctx.getTick(), opened[0]);
                ctx.assertTrue(opened[0], "AC-DIG-OBST-1 door: through without opening the door");
                finish(ctx);
            }
            if (ctx.getTick() >= 400) throw error(ctx, "AC-DIG-OBST-1 door: not through at %s, door open=%s", ctx.relativeVec(p.position()), d.getValue(net.minecraft.world.level.block.DoorBlock.OPEN));
        });
    }

    /**
     * AC-DIG-OBST-1 ②：一排连着的圆石墙（碰撞 1.5 格高，跳不过）贯穿场地，z = 21..22 留缺口（绕约 20 格），快捷栏有效率 V 下界合金镐：
     * 兵用镐挖开墙（按墙块本身判挡路，挖 1–3 块）走过去，z 不超过 16.5，400 tick 内够到靶子
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_dig_cobble_wall", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void ac_dig_cobblestone_wall_line(GameTestHelper ctx) {
        reset(ctx, 11088);
        BlockState wallState = Blocks.COBBLESTONE_WALL.defaultBlockState().setValue(net.minecraft.world.level.block.WallBlock.UP, false)
                .setValue(net.minecraft.world.level.block.WallBlock.NORTH, net.minecraft.world.level.block.state.properties.WallSide.LOW)
                .setValue(net.minecraft.world.level.block.WallBlock.SOUTH, net.minecraft.world.level.block.state.properties.WallSide.LOW);
        Map<BlockPos, BlockState> w = wall(ctx, wallState, 1, 21, 22);
        Husk t = target(ctx, new Vec3(14.5, 1, 11.5));
        spawn(ctx, new Vec3(5.5, 1, 11.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        double[] maxZ = {0};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                pickaxeInHotbar(ctx, bot[0]);
            }
            ServerPlayer p = bot[0];
            Vec3 rel = ctx.relativeVec(p.position());
            maxZ[0] = Math.max(maxZ[0], rel.z);
            int mined = gone(ctx, w);
            if (maxZ[0] > 16.5) throw error(ctx, "AC-DIG-OBST-1 wall: walked toward the far gap (z=%.1f), mined %d", maxZ[0], mined);
            if (Crosshair.inReach(p, t, Range.MELEE_REACH) && p.hasLineOfSight(t) && rel.x > 11) {
                log("AC-DIG-OBST-1 wall pass: through at tick %d, mined %d", ctx.getTick(), mined);
                ctx.assertTrue(mined >= 1 && mined <= 3, "AC-DIG-OBST-1 wall: mined " + mined);
                finish(ctx);
            }
            if (ctx.getTick() >= 400) throw error(ctx, "AC-DIG-OBST-1 wall: not through at %s, mined %d", rel, mined);
        });
    }

    /**
     * AC-DIG-OBST-1 ③：黑曜石墙（2 格高）贯穿场地，z = 21..22 留缺口（绕约 20 格），z = 11 是一扇关着的铁门（徒手打不开），快捷栏有效率 V 下界合金镐：
     * 兵用镐挖掉铁门走过去（不绕缺口：z 不超过 16.5），黑曜石一块不少，400 tick 内够到靶子
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_dig_iron_door_detour", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void ac_dig_iron_door_instead_of_detour(GameTestHelper ctx) {
        reset(ctx, 11089);
        Map<BlockPos, BlockState> w = wall(ctx, Blocks.OBSIDIAN.defaultBlockState(), 2, 21, 22);
        BlockPos doorLo = new BlockPos(10, 1, 11);
        BlockState door = Blocks.IRON_DOOR.defaultBlockState().setValue(net.minecraft.world.level.block.DoorBlock.FACING, net.minecraft.core.Direction.EAST);
        ctx.setBlock(doorLo, door.setValue(net.minecraft.world.level.block.DoorBlock.HALF, net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER));
        ctx.setBlock(doorLo.above(), door.setValue(net.minecraft.world.level.block.DoorBlock.HALF, net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER));
        w.remove(ctx.absolutePos(doorLo));
        w.remove(ctx.absolutePos(doorLo.above()));
        Husk t = target(ctx, new Vec3(14.5, 1, 11.5));
        spawn(ctx, new Vec3(5.5, 1, 11.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        double[] maxZ = {0};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                pickaxeInHotbar(ctx, bot[0]);
            }
            ServerPlayer p = bot[0];
            Vec3 rel = ctx.relativeVec(p.position());
            maxZ[0] = Math.max(maxZ[0], rel.z);
            ctx.assertTrue(gone(ctx, w) == 0, "AC-DIG-OBST-1 iron door: obsidian mined");
            boolean doorGone = !ctx.getBlockState(doorLo).is(Blocks.IRON_DOOR);
            if (maxZ[0] > 16.5) throw error(ctx, "AC-DIG-OBST-1 iron door: walked toward the far gap (z=%.1f), door gone=%s", maxZ[0], doorGone);
            if (Crosshair.inReach(p, t, Range.MELEE_REACH) && p.hasLineOfSight(t) && rel.x > 11) {
                log("AC-DIG-OBST-1 iron door pass: through at tick %d, door gone=%s", ctx.getTick(), doorGone);
                ctx.assertTrue(doorGone, "AC-DIG-OBST-1 iron door: through with the door intact");
                finish(ctx);
            }
            if (ctx.getTick() >= 400) throw error(ctx, "AC-DIG-OBST-1 iron door: not through at %s, door gone=%s", rel, doorGone);
        });
    }

    /**
     * AC-DIG-PIT-1（B14，NAVIGATION §8.2「挖开平走 + 下落」；作者录像 2026-11-25T18_40_34）：y 1–2 铺成台子（兵脚 y 3），x 12 z 11 一列 y 1–2 挖空成 1 × 1、两格深的坑，
     * 坑口 (12, 3, 11) 石头盖着（与兵脚同层，上面 (12, 4, 11) 再压一块），坑的上层朝西开一格口 (11, 2, 11)、口上 (11, 3–4, 11) 也盖着；靶子站在坑底。
     * 兵带效率 V 下界合金镐、没有方块 / 珍珠 / 风弹 / 烟花，从 3 格外出发：300 tick 内挖开坑盖并对靶子出手（打中，或落进坑里且进触及、看得见）。
     * 修前：平走挖开要求目标列脚下有地面，整步不成立，第一 / 二阶段都 NO_PATH，卡住兜底 f=noFloor
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_dig_covered_pit", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void ac_dig_covered_pit(GameTestHelper ctx) {
        reset(ctx, 11259);
        arena(ctx, 6);
        for (int x = 2; x <= 22; x++) for (int z = 4; z <= 19; z++) for (int y = 1; y <= 2; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE);
        for (int y = 1; y <= 2; y++) ctx.setBlock(new BlockPos(12, y, 11), Blocks.AIR);
        ctx.setBlock(new BlockPos(11, 2, 11), Blocks.AIR);
        BlockPos cover = new BlockPos(12, 3, 11), cap = new BlockPos(11, 3, 11);
        // 盖子上面再压一块（录像里坑盖上方也是混凝土）：盖顶不可站，兵不会站上去停在离靶子 3 格内
        for (int y = 3; y <= 4; y++) {
            ctx.setBlock(new BlockPos(12, y, 11), Blocks.STONE);
            ctx.setBlock(new BlockPos(11, y, 11), Blocks.STONE);
        }
        Husk t = target(ctx, new Vec3(12.5, 1, 11.5));
        float hp0 = t.getHealth();
        spawn(ctx, new Vec3(15.5, 3, 11.5), 90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        boolean[] inPit = {false};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                noBlocksNoPearls(bot[0]);
                var inv = bot[0].getInventory();
                for (int i = 0; i < 36; i++) if (inv.getItem(i).is(Items.FIREWORK_ROCKET)) inv.setItem(i, ItemStack.EMPTY);
                pickaxeInHotbar(ctx, bot[0]);
            }
            ServerPlayer p = bot[0];
            t.snapTo(ctx.absoluteVec(new Vec3(12.5, 1, 11.5)));
            t.setDeltaMovement(Vec3.ZERO);
            Vec3 rel = ctx.relativeVec(p.position());
            BlockPos feet = BlockPos.containing(rel.add(0, 0.01, 0));
            if (feet.getX() == 12 && feet.getZ() == 11 && feet.getY() <= 2) inPit[0] = true;
            boolean coverGone = !ctx.getBlockState(cover).is(Blocks.STONE);
            boolean hit = t.getHealth() < hp0;
            boolean reach = Crosshair.inReach(p, t, Range.MELEE_REACH) && p.hasLineOfSight(t);
            if (coverGone && (hit || inPit[0] && reach)) {
                log("AC-DIG-PIT-1 pass: tick %d cover gone, hit=%s reach=%s inPit=%s capGone=%s at %s", ctx.getTick(), hit, reach, inPit[0],
                        !ctx.getBlockState(cap).is(Blocks.STONE), rel);
                finish(ctx);
                return;
            }
            if (ctx.getTick() >= 300) throw error(ctx, "AC-DIG-PIT-1: cover gone=%s hit=%s reach=%s inPit=%s at %s", coverGone, hit, reach, inPit[0], rel);
        });
    }

    /**
     * 录像 2026-11-25T18_40_34 的坑原样（AC-DIG-PIT-1 录像版，AI 助手 11-25）：本机 data/20261125_noattack/lowy 地形，x 34652–34658 × z 149–155 × y 7–13 的白色混凝土 / 空气
     * 逐格复刻（W = 混凝土），录像 (34652, 7, 149) 对 (37, 0, 37)；7 × 7 外是同高的平地（顶面 y 2）、上面空着。作者在坑底 (34655.7, 8, 152.7)，坑盖 (34655, 10, 152)，
     * y 9 层朝西 (34654) 朝北 (151) 各开一格口；3 名带镐的兵站在录像里的位置（y 10）。600 tick 内挖开坑盖，且打中靶子、或有一名落进坑里进触及且看得见
     */
    static final String[] REPLAY_PIT = {
            "WWWWWWW/WWWWWWW/WWWWWWW/WWWWWWW/WWWWWWW/WWWWWWW/WWWWWWW",
            "WWWWWWW/WWWWWWW/WWWWWWW/WWW.WWW/WWWWWWW/WWWWWWW/WWWWWWW",
            "WWWWWWW/WWWWWWW/WWW.WWW/WW..WWW/WWWWWWW/WWWWWWW/WWWWWWW",
            "W....../WW...../WW....W/.W.WW.W/WWWWWWW/WWWWWWW/WWWWWWW",
            "W....../WW...../WW.W..W/.W.W..W/WWWWWWW/WWWWWWW/WWWWWWW",
            "WWWWWWW/WWWWWWW/WWWWWWW/WWWWWWW/WWWWWWW/WWWWWWW/WWWWWWW",
            "WWWWWWW/WWWWWWW/WWWWWWW/WWWWWWW/WWWWWWW/WWWWWWW/WWWWWWW"
    };

    @GameTest(environment = "fakesoldiers-gametest:ac_dig_covered_pit_replay", structure = "fakesoldiers-gametest:arena_open", maxTicks = 700)
    public void ac_dig_covered_pit_replay(GameTestHelper ctx) {
        reset(ctx, 11260);
        arena(ctx, 10);
        for (int x = 10; x < 70; x++) for (int z = 10; z < 70; z++) for (int y = 1; y <= 2; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.WHITE_CONCRETE);
        for (int dy = 0; dy < REPLAY_PIT.length; dy++) {
            String[] rows = REPLAY_PIT[dy].split("/");
            for (int dz = 0; dz < rows.length; dz++) for (int dx = 0; dx < rows[dz].length(); dx++)
                ctx.setBlock(new BlockPos(37 + dx, dy, 37 + dz), rows[dz].charAt(dx) == 'W' ? Blocks.WHITE_CONCRETE : Blocks.AIR);
        }
        BlockPos cover = new BlockPos(40, 3, 40);
        Vec3 pit = new Vec3(40.7, 1, 40.7);
        Husk t = target(ctx, pit);
        float hp0 = t.getHealth();
        for (Vec3 at : new Vec3[]{new Vec3(39.32, 3, 39.73), new Vec3(41.56, 3, 39.70), new Vec3(40.86, 3, 38.70)})
            spawn(ctx, at, 0f, TroopFixture.SOLDIER, null);
        java.util.Set<java.util.UUID> armed = new java.util.HashSet<>();
        boolean[] inPit = {false};
        ctx.failIfEver(() -> {
            var all = units(ctx);
            for (ServerPlayer p : all) {
                if (!armed.add(p.getUUID())) continue;
                noBlocksNoPearls(p);
                var inv = p.getInventory();
                for (int i = 0; i < 36; i++) if (inv.getItem(i).is(Items.FIREWORK_ROCKET)) inv.setItem(i, ItemStack.EMPTY);
                pickaxeInHotbar(ctx, p);
            }
            if (armed.size() < 3) return;
            t.snapTo(ctx.absoluteVec(pit));
            t.setDeltaMovement(Vec3.ZERO);
            boolean coverGone = !ctx.getBlockState(cover).is(Blocks.WHITE_CONCRETE), hit = t.getHealth() < hp0, reachInPit = false;
            StringBuilder at = new StringBuilder();
            for (ServerPlayer p : all) {
                Vec3 rel = ctx.relativeVec(p.position());
                BlockPos feet = BlockPos.containing(rel.add(0, 0.01, 0));
                boolean in = feet.getX() == 40 && feet.getZ() == 40 && feet.getY() <= 2;
                inPit[0] |= in;
                reachInPit |= in && Crosshair.inReach(p, t, Range.MELEE_REACH) && p.hasLineOfSight(t);
                at.append(String.format(Locale.ROOT, " (%.1f,%.1f,%.1f)", rel.x, rel.y, rel.z));
            }
            if (coverGone && (hit || reachInPit)) {
                log("AC-DIG-PIT-1 replay pass: tick %d hit=%s reachInPit=%s inPit=%s at%s", ctx.getTick(), hit, reachInPit, inPit[0], at);
                finish(ctx);
                return;
            }
            if (ctx.getTick() % 100 == 0) log("AC-DIG-PIT-1 replay t=%d cover gone=%s hit=%s inPit=%s at%s", ctx.getTick(), coverGone, hit, inPit[0], at);
            if (ctx.getTick() >= 600) throw error(ctx, "AC-DIG-PIT-1 replay: cover gone=%s hit=%s inPit=%s at%s", coverGone, hit, inPit[0], at);
        });
    }
}
