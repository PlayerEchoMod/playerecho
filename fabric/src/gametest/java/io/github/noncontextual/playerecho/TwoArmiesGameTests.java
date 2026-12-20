package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Relations;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.unit.MaceKit;
import io.github.noncontextual.playerecho.unit.BotUnit;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;

/**
 * 两支军队（design/army_relations.md 第 6 步）：各有自己的信物、首领、兵、编队表、记分板队伍；互不算自己人；声明敌对后互为敌人；
 * 一支军队的信物被触发只带走它自己的兵
 */
public class TwoArmiesGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_two_armies", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void twoArmiesKeepTheirOwnLeaderSoldiersAndToken(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String[] names = new String[2];
        String other = "gt_two_b", id = "gt_b";
        LeaderPanelGameTests.run(ctx, "gt_two_a", (leaderA, tick) -> {
            if (tick < 3) return false;
            var world = ctx.getLevel();
            var server = world.getServer();
            try {
                if (phase[0] == 0) {
                    LeaderArmy.of(id);
                    CritFixGameTests.spawn(ctx, other, new Vec3(30.5, 1, 14.5), 0);
                    phase[0] = 1;
                    return false;
                }
                LeaderArmy a = LeaderArmy.nul(), b = LeaderArmy.byId(id);
                var leaderB = server.getPlayerList().getPlayerByName(other);
                if (leaderB == null || leaderB.tickCount < 5) return false;
                if (phase[0] == 1) {
                    leaderB.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
                    leaderB.getInventory().clearContent();
                    leaderB.setItemInHand(InteractionHand.MAIN_HAND, Tokens.issue(server, b));
                    ctx.assertTrue("null".equals(Tokens.heldArmy(leaderA)) && id.equals(Tokens.heldArmy(leaderB)), "each leader holds a token valid for its own army: "
                            + Tokens.heldArmy(leaderA) + " / " + Tokens.heldArmy(leaderB));
                    ctx.assertTrue(!Tokens.carries(leaderB, LeaderArmy.ROOT_KEYED), "the second army's token is not a NULL-army token");
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    if (tick - at[0] < 5) return false;
                    ctx.assertTrue(leaderA.getUUID().equals(a.leader) && leaderB.getUUID().equals(b.leader), "each army tracks its own leader: " + a.leader + " / " + b.leader);
                    ctx.assertTrue(Tokens.heldArmies(leaderA).equals(java.util.List.of("null")) && Tokens.heldArmies(leaderB).equals(java.util.List.of(id))
                            && LeaderArmy.forOwner(leaderB.getUUID()) == b, "armies are found by the tokens their leaders carry");
                    ctx.assertTrue(GtFixtures.troop(world, ctx.absoluteVec(new Vec3(14.5, 1, 20.5)), 0,
                            TroopFixture.SOLDIER, leaderA.getUUID(), false, 4), "army A soldier");
                    names[0] = BotSpawning.lastSpawned;
                    ctx.assertTrue(GtFixtures.troop(world, ctx.absoluteVec(new Vec3(26.5, 1, 20.5)), 0,
                            TroopFixture.SOLDIER, leaderB.getUUID(), false, 4), "army B soldier");
                    names[1] = BotSpawning.lastSpawned;
                    phase[0] = 3;
                    return false;
                }
                var pa = server.getPlayerList().getPlayerByName(names[0]);
                var pb = server.getPlayerList().getPlayerByName(names[1]);
                if (phase[0] == 3) {
                    // 首领 B 刚上线的 60 tick 有原版的入场无敌，等过了再让他挨那一下
                    if (pa == null || pb == null || pa.tickCount < 10 || pb.tickCount < 10 || leaderB.tickCount < 90) return false;
                    BotUnit ua = NullArmy.unitOf(pa), ub = NullArmy.unitOf(pb);
                    if (ua == null || ub == null) return false;
                    ctx.assertTrue(LeaderArmy.ofUnit(ua) == a && LeaderArmy.ofUnit(ub) == b, "each soldier belongs to its summoner's army");
                    ctx.assertTrue(a.members.containsKey(names[0]) && !a.members.containsKey(names[1]) && b.members.containsKey(names[1]) && !b.members.containsKey(names[0]),
                            "each army has its own squad roster: " + a.members.keySet() + " / " + b.members.keySet());
                    ctx.assertTrue(pa.getTeam() != null && pb.getTeam() != null && !pa.isAlliedTo(pb), "the armies use different scoreboard teams: "
                            + (pa.getTeam() == null ? null : pa.getTeam().getName()) + " / " + (pb.getTeam() == null ? null : pb.getTeam().getName()));
                    ctx.assertTrue(Relations.friendly(pa, leaderA) && Relations.friendly(pb, leaderB), "a soldier is friendly to its own leader");
                    ctx.assertTrue(!Relations.friendly(pa, pb) && !Relations.friendly(pb, pa) && !Relations.friendly(pa, leaderB) && !Relations.friendly(pb, leaderA),
                            "soldiers and leaders of the other army are not ours");
                    ctx.assertTrue(!MaceKit.isEnemy(pa, pb) && !MaceKit.isEnemy(pb, pa), "armies are neutral to each other until declared hostile");
                    b.hostility.declareHostile("null");
                    ctx.assertTrue(MaceKit.isEnemy(pa, pb) && MaceKit.isEnemy(pb, pa) && MaceKit.isEnemy(pa, leaderB) && MaceKit.isEnemy(pb, leaderA),
                            "once one side declares it, soldiers and leaders of the two armies are enemies");
                    ctx.assertTrue(!MaceKit.isEnemy(pa, leaderA) && !MaceKit.isEnemy(pb, leaderB), "never its own leader");
                    OrderFixtures.clearHostile(b);
                    // 第二支军队的信物被触发（首领 B 濒死弹图腾）：只带走 B 军的兵
                    leaderB.setHealth(1f);
                    leaderB.hurtServer(world, world.damageSources().generic(), 50f);
                    at[0] = tick;
                    phase[0] = 4;
                    return false;
                }
                if (tick - at[0] < 10) return false;
                ctx.assertTrue(leaderB.isAlive() && Tokens.heldArmy(leaderB) == null, "leader B survived on the token and it is spent: alive=" + leaderB.isAlive());
                ctx.assertTrue(!NullArmy.units().containsKey(names[1]), "army B's soldier left with its token");
                ctx.assertTrue(NullArmy.units().containsKey(names[0]) && "null".equals(Tokens.heldArmy(leaderA)) && leaderA.getUUID().equals(a.leader),
                        "army A keeps its soldier, token and leader");
                io.github.noncontextual.playerecho.army.GtArmies.forget(id);
                CritFixGameTests.kill(ctx, other);
                return true;
            } catch (RuntimeException failed) {
                io.github.noncontextual.playerecho.army.GtArmies.forget(id);
                CritFixGameTests.kill(ctx, other);
                throw failed;
            }
        });
    }
}
