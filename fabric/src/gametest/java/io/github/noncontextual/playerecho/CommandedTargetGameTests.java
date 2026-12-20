package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * W3 R3 L6（coding_loop「W3 R3 L6 落地」）：命令点名的目标看不见时不按遗忘习惯丢掉。
 * 场地：指挥官正前方 28 格一只不动的尸壳，兵先自己看见、取到它；随后尸壳被封进基岩（看不见、挖不开）。
 * ordered：封住那一 tick 下攻击令（每 300 tick 刷新一次，免得 §4.2 的 400 tick 丢失计时先结束命令），旧遗忘窗口
 * （graceTicks + 本兵 forgetMean）× 3 内目标一直在、命令层不给 REGROUP。
 * self：不下令，自己取到的目标照旧被忘（6 × 窗口内）。
 * blind：先封住再出兵（从没看见过），下攻击令后同样 3 × 窗口内不 REGROUP。
 */
public class CommandedTargetGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_target_ordered", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1800)
    public void orderedTargetOutOfSightIsKept(GameTestHelper ctx) { run(ctx, "gt_cmd_ordered", Kind.ORDERED); }

    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_target_self", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void selfAcquiredTargetOutOfSightIsForgotten(GameTestHelper ctx) { run(ctx, "gt_cmd_self", Kind.SELF); }

    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_target_blind", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1800)
    public void orderedNeverSeenTargetDoesNotRegroup(GameTestHelper ctx) { run(ctx, "gt_cmd_blind", Kind.BLIND); }

    enum Kind { ORDERED, SELF, BLIND }

    static final int REFRESH = 300, ACQUIRE_BOUND = 200;

    private static void seal(GameTestHelper ctx) {
        for (int x = 28; x <= 32; x++) for (int y = 1; y <= 5; y++) for (int z = 38; z <= 42; z++)
            ctx.setBlock(new BlockPos(x, y, z), x == 30 && z == 40 && y <= 2 ? Blocks.AIR.defaultBlockState() : Blocks.BEDROCK.defaultBlockState());
    }

    private static void run(GameTestHelper ctx, String name, Kind kind) {
        class Run implements LeaderPanelGameTests.Scenario {
            boolean spawned;
            int sealedAt = -1, window, lastOrder, droppedAt = -1, regroupAt = -1;
            net.minecraft.world.entity.monster.zombie.Husk enemy;

            void order(ServerPlayer leader, int tick) {
                var r = LeaderOrderGameTests.say(leader, "playerecho army order attack " + enemy.getStringUUID() + " @all");
                ctx.assertTrue(r.result() == 1, "attack order: " + r.text());
                lastOrder = tick;
            }

            public boolean tick(ServerPlayer leader, int tick) {
                var world = ctx.getLevel();
                var server = world.getServer();
                Vec3 origin = ctx.absoluteVec(new Vec3(30.5, 1, 12.5));
                if (!spawned) {
                    if (tick < 3) return false;
                    SoldierGameTests.arena(ctx, 60);
                    enemy = SoldierGameTests.dummy(ctx, new Vec3(30.5, 1, 40.5));
                    if (kind == Kind.BLIND) seal(ctx);
                    leader.snapTo(ctx.absoluteVec(new Vec3(30.5, 1, 8.5)));
                    ctx.assertTrue(GtFixtures.troop(world, origin, 0,
                            TroopFixture.COMMANDER, leader.getUUID(), false), "spawn commander");
                    spawned = true;
                    return false;
                }
                var unit = NullArmy.units().values().stream().filter(u -> leader.getUUID().equals(u.owner)).findFirst().orElse(null);
                var actor = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
                if (actor == null || actor.tickCount < 3) return false;
                ctx.assertTrue(actor.isAlive(), "soldier died");
                var tg = unit.engagedTarget();
                if (sealedAt < 0) {
                    if (kind != Kind.BLIND && tg != enemy) {
                        ctx.assertTrue(actor.tickCount < ACQUIRE_BOUND, "never acquired the husk in the open");
                        return false;
                    }
                    if (kind != Kind.BLIND) seal(ctx);
                    if (kind != Kind.SELF) order(leader, tick);
                    var mp = unit.memory.params();
                    window = mp.graceTicks() + (int) Math.round(mp.forgetMean());
                    sealedAt = tick;
                    SoldierGameTests.log("CMD-TGT %s sealed t%d grace=%d forgetMean=%.0f window=%d", kind, actor.tickCount, mp.graceTicks(), mp.forgetMean(), window);
                    return false;
                }
                int age = tick - sealedAt;
                if (kind != Kind.SELF && tick - lastOrder >= REFRESH) order(leader, tick);
                var mode = unit.order() == null ? null : unit.order().mode();
                if (mode == io.github.noncontextual.playerecho.brain.core.CommandLayer.Mode.REGROUP && regroupAt < 0) regroupAt = age;
                if (tg != enemy && droppedAt < 0) droppedAt = age;
                if (age % 40 == 0)
                    SoldierGameTests.log("CMD-TGT %s t%d tgt=%s mode=%s pos=%s dropped=%d regroup=%d", kind, age, tg == null ? "-" : tg.getName().getString(), mode,
                            ctx.relativeVec(actor.position()), droppedAt, regroupAt);
                switch (kind) {
                    case ORDERED -> {
                        ctx.assertTrue(droppedAt < 0, "ordered target dropped at t" + droppedAt + " (window " + window + ")");
                        ctx.assertTrue(regroupAt < 0, "regrouped at t" + regroupAt + " under an attack order (window " + window + ")");
                    }
                    case BLIND -> ctx.assertTrue(regroupAt < 0, "regrouped at t" + regroupAt + " under an attack order (window " + window + ")");
                    case SELF -> {
                        if (droppedAt >= 0) {
                            SoldierGameTests.log("CMD-TGT-RESULT SELF dropped=%d window=%d", droppedAt, window);
                            return true;
                        }
                        ctx.assertTrue(age < 6 * window, "self-acquired target still held after " + age + " ticks (window " + window + ")");
                        return false;
                    }
                }
                if (age >= 3 * window) {
                    SoldierGameTests.log("CMD-TGT-RESULT %s held=%d window=%d dropped=%d regroup=%d", kind, age, window, droppedAt, regroupAt);
                    return true;
                }
                return false;
            }
        }
        LeaderPanelGameTests.run(ctx, name, new Run());
    }
}
