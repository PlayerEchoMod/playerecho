package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.phys.Vec3;

/**
 * first_principles_1104 C1（群聊 #17 #18「首领被打小兵看都不看一眼」）：首领挨打 → 亲眼看见的兵把攻击者作为 LEADER 来源候选。
 * 攻击者在首领第一次挨打的那一 tick 才出现，免得兵先经 NEAREST 锁定它；改前 leaderAttacker 恒为 null，leaderAttackerPicks 必为 0。
 */
public class LeaderProtectGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_leader_protect", structure = "fakesoldiers-gametest:arena_open", maxTicks = 600)
    public void soldiers_turn_on_whoever_hits_their_leader(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 9510);
        SoldierGameTests.arena(ctx, 3);
        var server = ctx.getLevel().getServer();
        String leaderName = "GtLeadP";
        CritFixGameTests.spawn(ctx, leaderName, new Vec3(30.5, 1, 40.5), 0);
        boolean[] spawned = {false};
        Husk[] husk = {null};
        long[] firstHit = {-1};
        ctx.failIfEver(() -> {
            var leader = server.getPlayerList().getPlayerByName(leaderName);
            if (leader == null || leader.tickCount < 3) return;
            if (!spawned[0]) {
                leader.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                leader.setHealth(1024);
                for (int k = 0; k < 4; k++) {
                    double a = k * Math.PI / 2;
                    SoldierGameTests.spawn(ctx, new Vec3(30.5 + Math.cos(a) * 3, 1, 40.5 + Math.sin(a) * 3), 0f, TroopFixture.SOLDIER, leader.getUUID());
                }
                spawned[0] = true;
                return;
            }
            var units = NullArmy.units().values().stream().filter(u -> leader.getUUID().equals(u.calloutAnswer.masterId())).toList();
            if (units.size() < 4 || units.stream().anyMatch(u -> server.getPlayerList().getPlayer(u.id) == null)) return;
            if (husk[0] == null) {
                if (units.stream().anyMatch(u -> server.getPlayerList().getPlayer(u.id).tickCount < 60)) return;
                husk[0] = SoldierGameTests.dummy(ctx, new Vec3(30.5, 1, 50.5));
                husk[0].setSilent(true);
                firstHit[0] = ctx.getTick();
            }
            long since = ctx.getTick() - firstHit[0];
            if (since % 20 == 0) {
                leader.hurtServer(ctx.getLevel(), ctx.getLevel().damageSources().mobAttack(husk[0]), 1f);
                leader.setHealth(1024);
                husk[0].setHealth(1024f);
            }
            int picks = 0, onIt = 0;
            for (var u : units) { picks += u.targetPick.leaderAttackerPicks; if (u.target == husk[0]) onIt++; }
            if (picks > 0 && onIt > 0) {
                SoldierGameTests.log("LEADER-PROTECT picks=%d onAttacker=%d/%d after %d ticks", picks, onIt, units.size(), since);
                husk[0].discard();
                CritFixGameTests.kill(ctx, leaderName);
                SoldierGameTests.finish(ctx);
                return;
            }
            ctx.assertTrue(since < 300, "no soldier took the leader's attacker within 300 ticks: picks=" + picks + " onAttacker=" + onIt);
        });
    }
}
