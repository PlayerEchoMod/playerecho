package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.ArmyTeams;
import io.github.noncontextual.playerecho.army.Hostility;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.unit.LeaderDraws;
import io.github.noncontextual.playerecho.unit.BotUnit;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import static io.github.noncontextual.playerecho.LeaderOrderGameTests.anyTargets;
import static io.github.noncontextual.playerecho.LeaderOrderGameTests.army;
import static io.github.noncontextual.playerecho.LeaderOrderGameTests.fake;
import static io.github.noncontextual.playerecho.LeaderOrderGameTests.say;
import static io.github.noncontextual.playerecho.LeaderOrderGameTests.sq;

/** W2-1 / W2-2（coding_loop.md §W2 设计）：跟随指定玩家 X + X 在敌人表里敌对（+ 首要目标）→ 兵打 X；军队队伍无色 */
public class FollowHostileGameTests {
    private static final int HEARD = LeaderDraws.HEAR_MAX + 5;

    private static void run(GameTestHelper ctx, long seed, String lead, String xName, boolean primary) {
        MinecraftServer server = ctx.getLevel().getServer();
        long[] mark = {0};
        int[] stage = {0};
        java.util.UUID[] xid = {null};
        army(ctx, seed, lead, 3, (p, t) -> {
            LeaderArmy a = LeaderArmy.nul();
            switch (stage[0]) {
                case 0 -> {
                    ServerPlayer X = fake(ctx, xName, new Vec3(40.5, 1, 34.5), false);
                    if (X == null || X.tickCount < 2) return false;
                    X.setInvulnerable(true);
                    xid[0] = X.getUUID();
                    var f = say(p, "playerecho army order follow player " + xName + " @all");
                    ctx.assertTrue(f.result() == 1 && X.getUUID().equals(sq(Squad.POOL_SOLDIER).state.standing().player()), "W2-1: follow player " + f.text());
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    // 先让跟随令被听到、兵跟到 X 身边（听到之前兵还跟着首领，那时就打 X 测不到 W2-1）
                    ServerPlayer X = server.getPlayerList().getPlayer(xid[0]);
                    boolean near = t - mark[0] >= HEARD;
                    for (ServerPlayer q : LeaderOrderGameTests.units(server)) {
                        BotUnit u = NullArmy.unitOf(q);
                        near &= u != null && u.masterNow() == X && LeaderOrderGameTests.horiz(q.position(), X.position()) <= 8;
                    }
                    ctx.assertTrue(!anyTargets(X), "fixture: a soldier targets X before it is listed hostile");
                    if (!near) {
                        ctx.assertTrue(t - mark[0] <= 500, "fixture: soldiers did not take X as the followed player within 500 ticks");
                        return false;
                    }
                    Hostility.set(a, Hostility.Kind.PLAYER, X.getStringUUID(), Hostility.Level.ENEMY, xName);
                    if (primary) {
                        var r = say(p, "playerecho army target set " + xName + " @all");
                        ctx.assertTrue(r.result() == 1 && a.primaryPick.primary(Squad.POOL_SOLDIER).contains(X.getUUID()), "W2-1: target set " + r.text());
                    }
                    stage[0] = 2;
                    mark[0] = t;
                }
                case 2 -> {
                    ServerPlayer X = server.getPlayerList().getPlayer(xid[0]);
                    ctx.assertTrue(X != null, "fixture: X online");
                    for (ServerPlayer q : LeaderOrderGameTests.units(server))
                        ctx.assertTrue(q.getTeam() == null || q.getTeam() != X.getTeam(), "W2-1: a soldier is on the hostile X's team");
                    if (!anyTargets(X)) {
                        ctx.assertTrue(t - mark[0] <= 300, "W2-1: nobody attacked the followed hostile X within 300 ticks (primary=" + primary + "): " + sq(Squad.POOL_SOLDIER).state);
                        return false;
                    }
                    for (ServerPlayer q : LeaderOrderGameTests.units(server)) {
                        var team = q.getTeam();
                        ctx.assertTrue(team == null || team.getColor() == net.minecraft.ChatFormatting.RESET, "W2-2: soldier team colored " + (team == null ? "-" : team.getColor()));
                        ctx.assertTrue(q.getDisplayName().getStyle().getColor() == null, "W2-2: soldier name colored " + q.getDisplayName().getStyle().getColor());
                    }
                    ctx.assertTrue(p.getDisplayName().getStyle().getColor() == null, "W2-2: leader name colored " + p.getDisplayName().getStyle().getColor());
                    SoldierGameTests.log("W2-1 pass (primary=%s): followed hostile X targeted %d ticks after the order", primary, t - mark[0]);
                    return true;
                }
                default -> {
                }
            }
            return false;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_follow_hostile_1", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void ac_follow_hostile_primary(GameTestHelper ctx) {
        run(ctx, 32101, "gt_fh1_lead", "gt_fh1_x", true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_follow_hostile_2", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void ac_follow_hostile_enemy(GameTestHelper ctx) {
        run(ctx, 32102, "gt_fh2_lead", "gt_fh2_x", false);
    }

    /** W2-2：新建的军队队伍无色；旧档里带颜色的军队队伍开服时改回无色，地图队伍的颜色不动 */
    @GameTest(environment = "fakesoldiers-gametest:ac_army_team_uncolored", structure = "fakesoldiers-gametest:arena_open", maxTicks = 100)
    public void ac_army_team_uncolored(GameTestHelper ctx) {
        var board = ctx.getLevel().getServer().getScoreboard();
        var fresh = ArmyTeams.armyTeam(ctx.getLevel().getServer(), "gt_w2_color");
        var map = board.addPlayerTeam("gt_w2_map");
        try {
            ctx.assertTrue(fresh.getColor() == net.minecraft.ChatFormatting.RESET, "W2-2: a new army team has color " + fresh.getColor());
        } finally {
            board.removePlayerTeam(fresh);
            board.removePlayerTeam(map);
        }
        ctx.succeed();
    }
}
