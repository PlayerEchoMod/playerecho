package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.unit.SoldierHost;
import io.github.noncontextual.playerecho.unit.UnitRank;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * first_principles_1104 S2-1（A1 A2 D1）残血制造窗口的验收：
 * ①锤兵 / 士兵 HP = 8、对手贴身（每 tick 跟到 1.5 格内，被击退的那几 tick 不跟）每 10 tick 打一下，300 tick：任意 200 tick 内"出手或开吃" ≥ 1，
 * "连续 40 tick 没有任何输入"（不移动、不用物品、不挥手）的段数 = 0；
 * ②背靠墙吃苹果（边吃边退的习惯钉成 back、对手在正前方远处、有开吃窗口）：吃的期间水平碰撞 tick ≤ 3。
 * 打人用无来源的魔法伤害（没有击退）：兵自己的位移只来自它自己的按键，"无输入"才量得出来。
 */
public class RetreatWindowGameTests {
    static final int WINDOW = 300, ACT_GAP = 200, IDLE_LIMIT = 40, HIT_EVERY = 10;

    @GameTest(environment = "fakesoldiers-gametest:ac_s21_soldier_window", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void s21_low_hp_soldier_makes_window(GameTestHelper ctx) {
        pressure(ctx, NullArmy.Rank.SOLDIER, 21041);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_s21_commander_window", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void s21_low_hp_commander_makes_window(GameTestHelper ctx) {
        pressure(ctx, NullArmy.Rank.COMMANDER, 21042);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_s21_eat_wall", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void s21_eat_against_wall(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 21043);
        SoldierGameTests.arena(ctx, 6);
        Vec3 at = new Vec3(20.5, 1, 30.5);
        // 身后（−x）一面两格高的墙，碰撞箱后沿离墙 0.2 格
        for (int z = 22; z <= 38; z++) for (int y = 1; y <= 2; y++) ctx.setBlock(new BlockPos(19, y, z), Blocks.STONE);
        Husk husk = SoldierGameTests.dummy(ctx, at.add(12, 0, 0));
        husk.setSilent(true);
        SoldierGameTests.spawnHeld(ctx, at, -90, NullArmy.Rank.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] start = {-1};
        int[] eatTicks = {0}, bumps = {0}, eaten = {0}, apples = {-1};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                ServerPlayer p = SoldierGameTests.unit(ctx);
                if (p == null) return;
                bot[0] = p;
                start[0] = ctx.getTick();
                var h = NullArmy.unitOf(p).habits.profile();
                lowHeal(h);
                h.override("heal.moveWhileEating", "back");
                h.override("heal.facing", "toward");
                apples(p);
                p.setHealth(8);
                return;
            }
            ServerPlayer p = bot[0];
            long t = ctx.getTick() - start[0];
            int n = p.getInventory().countItem(Items.GOLDEN_APPLE);
            if (apples[0] >= 0 && n < apples[0]) eaten[0] += apples[0] - n;
            apples[0] = n;
            if (p.isUsingItem() && p.getUseItem().is(Items.GOLDEN_APPLE)) {
                eatTicks[0]++;
                if (p.horizontalCollision) bumps[0]++;
            }
            // 吃完一个压回残血，再吃一轮（同一面墙）
            if (eaten[0] == 1 && !p.isUsingItem() && p.getHealth() > 8) p.setHealth(8);
            if (t < WINDOW && eaten[0] < 2) return;
            SoldierGameTests.log("S2-1 wall: eaten %d, eating ticks %d, horizontal collision while eating %d", eaten[0], eatTicks[0], bumps[0]);
            ctx.assertTrue(eatTicks[0] > 0, "S2-1 wall: never started eating with a window in front");
            ctx.assertTrue(bumps[0] <= 3, "S2-1 wall: " + bumps[0] + " horizontal-collision ticks while eating with the wall behind");
            husk.discard();
            SoldierGameTests.finish(ctx);
        });
    }

    /** 回血线抬到 10（HP 8 必在 HEAL），逃逸线压到 4 / 6（不进 ESCAPE），不珍珠拉开（只测拉开 / 打 / 吃这一条线） */
    static void lowHeal(io.github.noncontextual.playerecho.brain.data.ResolvedProfile h) {
        h.override("healAt.enter", 10);
        h.override("healAt.exit", 14);
        h.override("retreatHp.enter", 4);
        h.override("retreatHp.exit", 6);
        h.override("escapePearl.use", 0);
    }

    static void apples(ServerPlayer p) {
        if (p.getInventory().countItem(Items.GOLDEN_APPLE) < 4) p.getInventory().add(new ItemStack(Items.GOLDEN_APPLE, 16));
    }

    private static void pressure(GameTestHelper ctx, UnitRank rank, long seed) {
        SoldierGameTests.reset(ctx, seed);
        SoldierGameTests.arena(ctx, 6);
        // OR1126 #56
        Vec3 at = new Vec3(60.5, 1, 40.5);
        Husk husk = SoldierGameTests.dummy(ctx, at.add(1.5, 0, 0));
        husk.setSilent(true);
        // 对手只沿地面跟（R5-7）：兵飞起来时尸壳留在地面，不跟上天
        double groundY = ctx.absoluteVec(at).y;
        SoldierGameTests.spawnHeld(ctx, at, -90, rank, null);
        ServerPlayer[] bot = {null};
        long[] start = {-1}, lastAct = {0}, lastInput = {0};
        int[] swings = {0}, eats = {0}, idleRuns = {0}, healTicks = {0}, seenActs = {0}, seenSwings = {0};
        int[] maxActGap = {0};
        Vec3[] prev = {null};
        boolean[] wasEating = {false};
        java.util.concurrent.atomic.AtomicReference<java.util.function.BiConsumer<java.util.UUID, String>> probe = new java.util.concurrent.atomic.AtomicReference<>();
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                ServerPlayer p = SoldierGameTests.unit(ctx);
                if (p == null) return;
                if (rank == NullArmy.Rank.COMMANDER && MacePack.LIVE.get(p.getUUID()) == null) return;
                bot[0] = p;
                start[0] = ctx.getTick();
                var h = NullArmy.unitOf(p).habits.profile();
                lowHeal(h);
                apples(p);
                p.setHealth(8);
                java.util.UUID me = p.getUUID();
                probe.set((id, owner) -> {
                    if (id.equals(me)) swings[0]++;
                });
                GtInput.clickProbes.add(probe.get());
                return;
            }
            ServerPlayer p = bot[0];
            long t = ctx.getTick() - start[0];
            // 对手贴身：没在被击退时每 tick 水平跟到兵 1.5 格内（兵往哪退都跟上），高度取地面
            Vec3 bp = p.position(), hp = husk.position();
            Vec3 d = new Vec3(hp.x - bp.x, 0, hp.z - bp.z);
            if (husk.hurtTime == 0 && d.horizontalDistance() > 1.8) {
                Vec3 to = bp.add(d.normalize().scale(1.5));
                husk.snapTo(to.x, groundY, to.z, husk.getYRot(), husk.getXRot());
            }
            if (t > 0 && t % HIT_EVERY == 0) {
                p.hurtServer(ctx.getLevel(), ctx.getLevel().damageSources().magic(), 1f);
                if (p.getHealth() < 3) p.setHealth(3);
            }
            // 吃完回血离开 HEAL 时压回残血，保持整段在 HEAL 里
            if (!p.isUsingItem() && p.getHealth() > 8) p.setHealth(8);
            apples(p);
            boolean eating = p.isUsingItem() && p.getUseItem().is(Items.GOLDEN_APPLE);
            if (eating && !wasEating[0]) eats[0]++;
            wasEating[0] = eating;
            var u = NullArmy.unitOf(p);
            if (u != null && BrainProbe.of(u).legacy("shadow",SoldierHost.Soldier.class) != null && BrainProbe.of(u).legacy("shadow.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class) != null && BrainProbe.of(u).legacy("shadow.snap.situation",io.github.noncontextual.playerecho.brain.core.Situation.class) == io.github.noncontextual.playerecho.brain.core.Situation.HEAL) healTicks[0]++;
            boolean moved = prev[0] != null && new Vec3(bp.x - prev[0].x, 0, bp.z - prev[0].z).horizontalDistance() > 0.01;
            prev[0] = bp;
            // 出手或开吃：两次之间（含开场到第一次、最后一次到结束）最长隔多少 tick
            int acts = swings[0] + eats[0];
            if (acts > seenActs[0]) {
                maxActGap[0] = Math.max(maxActGap[0], (int) (t - lastAct[0]));
                lastAct[0] = t;
                seenActs[0] = acts;
            }
            // 任何输入：自己挪了位置（打人没有击退）、在用物品、出了手
            boolean swung = swings[0] > seenSwings[0];
            seenSwings[0] = swings[0];
            if (moved || p.isUsingItem() || swung) {
                if (t - lastInput[0] > IDLE_LIMIT) idleRuns[0]++;
                lastInput[0] = t;
            }
            if (t < WINDOW) return;
            if (t - lastInput[0] > IDLE_LIMIT) idleRuns[0]++;
            maxActGap[0] = Math.max(maxActGap[0], (int) (t - lastAct[0]));
            GtInput.clickProbes.remove(probe.get());
            var retreat = u != null && BrainProbe.of(u).legacy("shadow",SoldierHost.Soldier.class) != null ? BrainProbe.of(u).legacy("shadow.retreat",io.github.noncontextual.playerecho.brain.skill.sustain.RetreatGap.class) : null;
            SoldierGameTests.log("S2-1 %s: HEAL ticks %d/%d, swings %d, eats %d, longest act gap %d, idle runs >= %d ticks: %d, retreat ok %d fail %d ticks %d, engage %s",
                    rank, healTicks[0], WINDOW, swings[0], eats[0], maxActGap[0], IDLE_LIMIT, idleRuns[0],
                    retreat == null ? -1 : retreat.successes(), retreat == null ? -1 : retreat.failures(), retreat == null ? -1 : retreat.ticks(),
                    MacePack.LIVE.get(p.getUUID()) == null ? "-" : MacePack.LIVE.get(p.getUUID()).slot.state());
            ctx.assertTrue(healTicks[0] >= WINDOW / 2, "S2-1 " + rank + ": fixture not in HEAL (" + healTicks[0] + " ticks)");
            ctx.assertTrue(swings[0] + eats[0] > 0 && maxActGap[0] <= ACT_GAP, "S2-1 " + rank + ": longest stretch without a swing or a meal " + maxActGap[0] + " ticks (swings " + swings[0] + ", eats " + eats[0] + ")");
            ctx.assertTrue(idleRuns[0] == 0, "S2-1 " + rank + ": " + idleRuns[0] + " stretches of >= " + IDLE_LIMIT + " ticks with no input");
            husk.discard();
            SoldierGameTests.finish(ctx);
        });
    }
}
