package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderTokens;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Relations;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.CalloutAnswer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.Vec3;

/**
 * 首领不在军队的记分板队伍里时（没领首领 Kit、被别的模组 / 命令移到别的队），他伤到自己的兵不进反击记录、兵不打他
 *（群 11-14：「有 totem 的情况下 null 会攻击我」「给自己首领的图腾打没了」）
 */
public class LeaderImmunityGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_leader_immunity", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void soldiersNeverCounterTheirOwnLeaderWhateverTheTeam(GameTestHelper ctx) {
        int[] phase = {0};
        int[] at = {0};
        float[] hp = {0};
        String[] name = {null};
        boolean before = LeaderTokens.LEADER_IMMUNE;
        LeaderPanelGameTests.run(ctx, "gt_leader_immune", (leader, tick) -> {
            if (tick < 3) return false;
            var world = ctx.getLevel();
            var server = world.getServer();
            var counter = LeaderArmy.nul().counter;
            if (phase[0] == 0) {
                ctx.assertTrue(GtFixtures.troop(world, ctx.absoluteVec(new Vec3(20.5, 1, 20.5)), 0,
                        TroopFixture.SOLDIER, leader.getUUID(), true, 4), "staged spawn");
                name[0] = BotSpawning.lastSpawned;
                phase[0] = 1;
                return false;
            }
            var soldier = server.getPlayerList().getPlayerByName(name[0]);
            if (soldier == null) return false;
            if (phase[0] == 1) {
                if (soldier.tickCount < 5) return false;
                ctx.assertTrue(BotSpawning.release(server, name[0], world, ctx.absoluteVec(new Vec3(13.5, 1, 10.5)), 0, null), "release");
                var sb = server.getScoreboard();
                var other = sb.getPlayerTeam("gt_other") != null ? sb.getPlayerTeam("gt_other") : sb.addPlayerTeam("gt_other");
                sb.addPlayerToTeam(leader.getScoreboardName(), other);
                ctx.assertTrue(!soldier.isAlliedTo(leader), "the fixture needs the leader off the soldiers' team");
                leader.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
                // 对照：关掉修复，首领的伤害进反击记录（改前的行为）
                LeaderTokens.LEADER_IMMUNE = false;
                counter.reset();
                soldier.hurtServer(world, world.damageSources().playerAttack(leader), 2f);
                ctx.assertTrue(counter.has(leader.getUUID(), server.getTickCount()), "control: without the guard the leader's hit is recorded for retaliation");
                LeaderTokens.LEADER_IMMUNE = true;
                counter.reset();
                soldier.invulnerableTime = 0;
                soldier.hurtServer(world, world.damageSources().playerAttack(leader), 2f);
                ctx.assertTrue(!counter.has(leader.getUUID(), server.getTickCount()), "the army must not record its own leader for retaliation");
                hp[0] = leader.getHealth();
                at[0] = tick;
                phase[0] = 2;
                return false;
            }
            // 每 20 tick 再打一下（「过分打他」）
            if ((tick - at[0]) % 20 == 0) {
                soldier.invulnerableTime = 0;
                soldier.hurtServer(world, world.damageSources().playerAttack(leader), 1f);
                soldier.setHealth(soldier.getMaxHealth());
            }
            ctx.assertTrue(leader.getHealth() >= hp[0], "the soldier hit its own leader at tick " + (tick - at[0]));
            ctx.assertTrue(!counter.has(leader.getUUID(), server.getTickCount()) && !CalloutAnswer.enemyOf(soldier, leader), "the leader must never become a target");
            if (tick - at[0] < 200) return false;
            LeaderTokens.LEADER_IMMUNE = before;
            server.getScoreboard().removePlayerFromTeam(leader.getScoreboardName(), server.getScoreboard().getPlayerTeam("gt_other"));
            return true;
        });
    }

    /**
     * 成员表是事实来源、记分板是输出（design/army_relations.md §6 ②③④）：把兵移出记分板队伍，它仍认同军的兵和首领，20 tick 内被放回队伍；
     * 盟友表里的玩家（不在记分板队伍里）伤到兵不进反击记录，移出盟友表后才进
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_army_relations", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void membershipNotScoreboardDecidesWhoIsOurs(GameTestHelper ctx) {
        int[] phase = {0};
        int[] at = {0};
        String[] names = new String[2];
        String ally = "gt_rel_ally";
        boolean before = LeaderTokens.LEADER_IMMUNE;
        LeaderTokens.LEADER_IMMUNE = true;
        LeaderPanelGameTests.run(ctx, "gt_army_rel", (leader, tick) -> {
            if (tick < 3) return false;
            var world = ctx.getLevel();
            var server = world.getServer();
            var army = LeaderArmy.nul();
            var sb = server.getScoreboard();
            if (phase[0] == 0) {
                for (int i = 0; i < 2; i++) {
                    ctx.assertTrue(GtFixtures.troop(world, ctx.absoluteVec(new Vec3(20.5 + i * 3, 1, 20.5)), 0,
                            TroopFixture.SOLDIER, leader.getUUID(), true, 4), "staged spawn");
                    names[i] = BotSpawning.lastSpawned;
                }
                CritFixGameTests.spawn(ctx, ally, new Vec3(26.5, 1, 14.5), 0);
                phase[0] = 1;
                return false;
            }
            var a = server.getPlayerList().getPlayerByName(names[0]);
            var b = server.getPlayerList().getPlayerByName(names[1]);
            var friend = server.getPlayerList().getPlayerByName(ally);
            if (a == null || b == null || friend == null) return false;
            try {
                if (phase[0] == 1) {
                    if (a.tickCount < 5 || b.tickCount < 5 || friend.tickCount < 5) return false;
                    for (int i = 0; i < 2; i++)
                        ctx.assertTrue(BotSpawning.release(server, names[i], world, ctx.absoluteVec(new Vec3(13.5 + i * 2, 1, 12.5)), 0, null), "release");
                    ctx.assertTrue(a.getTeam() != null && a.isAlliedTo(b), "soldiers start on one scoreboard team");
                    sb.removePlayerFromTeam(a.getScoreboardName(), a.getTeam());
                    ctx.assertTrue(a.getTeam() == null && !a.isAlliedTo(b), "fixture: the soldier is off the scoreboard team");
                    ctx.assertTrue(!CalloutAnswer.enemyOf(a, b) && !CalloutAnswer.enemyOf(b, a) && !CalloutAnswer.enemyOf(a, leader)
                            && Relations.friendly(a, b) && Relations.friendly(b, a) && Relations.friendly(a, leader),
                            "a soldier off the scoreboard team still belongs to its army");
                    army.counter.reset();
                    a.hurtServer(world, world.damageSources().playerAttack(b), 1f);
                    ctx.assertTrue(!army.counter.has(b.getUUID(), server.getTickCount()), "a same-army soldier is never recorded for retaliation");
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    if (tick - at[0] < 45) return false;
                    ctx.assertTrue(a.getTeam() != null && a.isAlliedTo(b), "the scoreboard team is written back within 45 ticks");
                    // 盟友：不在记分板队伍里、在盟友表里
                    friend.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
                    ctx.assertTrue(friend.getTeam() == null && !Relations.friendly(a, friend), "fixture: a stranger is not ours");
                    army.counter.reset();
                    a.invulnerableTime = 0;
                    a.hurtServer(world, world.damageSources().playerAttack(friend), 1f);
                    ctx.assertTrue(army.counter.has(friend.getUUID(), server.getTickCount()), "control: a stranger who hurts a soldier is recorded");
                    army.counter.reset();
                    army.allies.add(friend.getUUID());
                    ctx.assertTrue(Relations.friendly(a, friend) && !CalloutAnswer.enemyOf(a, friend) && army.friend(server, friend), "an enrolled ally is ours without any scoreboard team");
                    a.invulnerableTime = 0;
                    a.hurtServer(world, world.damageSources().playerAttack(friend), 1f);
                    ctx.assertTrue(!army.counter.has(friend.getUUID(), server.getTickCount()), "an ally who hurts a soldier is not recorded");
                    army.allies.remove(friend.getUUID());
                    a.invulnerableTime = 0;
                    a.hurtServer(world, world.damageSources().playerAttack(friend), 1f);
                    ctx.assertTrue(army.counter.has(friend.getUUID(), server.getTickCount()), "once removed from the allies the same player is recorded again");
                    army.counter.reset();
                    LeaderTokens.LEADER_IMMUNE = before;
                    CritFixGameTests.kill(ctx, ally);
                    return true;
                }
                return false;
            } catch (RuntimeException failed) {
                LeaderTokens.LEADER_IMMUNE = before;
                army.allies.remove(friend.getUUID());
                CritFixGameTests.kill(ctx, ally);
                throw failed;
            }
        });
    }
}
