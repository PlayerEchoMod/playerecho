package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.TeamVisibility;
import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.ChatFormatting;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.Team;
import java.util.UUID;

public class TeamVisibilityGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_team_visibility",structure="fakesoldiers-gametest:arena_open",maxTicks=100)
    public void constructorAndExistingTeamMigrationOnlyChangeFriendlyInvisibility(GameTestHelper ctx) {
        // Real Minecraft classes under the transformed server, isolated from other tests' live teams.
        var board=new Scoreboard();var constructed=new PlayerTeam(board,"gv_constructor");
        ctx.assertTrue(!constructed.canSeeFriendlyInvisibles(),"the actual Team constructor mixin must change the vanilla default");
        ctx.assertTrue(constructed.getNameTagVisibility()==Team.Visibility.ALWAYS,"constructor must retain normal name-tag visibility");
        PlayerTeam first=board.addPlayerTeam("gv_old_a"),second=board.addPlayerTeam("gv_old_b");
        first.setSeeFriendlyInvisibles(true);second.setSeeFriendlyInvisibles(true);
        first.setAllowFriendlyFire(false);second.setAllowFriendlyFire(true);
        first.setColor(ChatFormatting.BLUE);second.setColor(ChatFormatting.RED);
        first.setNameTagVisibility(Team.Visibility.ALWAYS);second.setNameTagVisibility(Team.Visibility.NEVER);
        first.setCollisionRule(Team.CollisionRule.NEVER);second.setCollisionRule(Team.CollisionRule.ALWAYS);
        board.addPlayerToTeam("gv_member_a",first);board.addPlayerToTeam("gv_member_b",second);
        TeamVisibility.applyDefaults(board);
        ctx.assertTrue(board.getPlayerTeams().stream().noneMatch(PlayerTeam::canSeeFriendlyInvisibles),"migration must cover all pre-existing teams, not just sr_army");
        ctx.assertTrue(!first.isAllowFriendlyFire()&&second.isAllowFriendlyFire(),"migration must not change either friendly-fire setting");
        ctx.assertTrue(first.getColor()==ChatFormatting.BLUE&&second.getColor()==ChatFormatting.RED,"migration must preserve team colors");
        ctx.assertTrue(first.getNameTagVisibility()==Team.Visibility.ALWAYS&&second.getNameTagVisibility()==Team.Visibility.NEVER,"migration must preserve independent name-tag rules");
        ctx.assertTrue(first.getCollisionRule()==Team.CollisionRule.NEVER&&second.getCollisionRule()==Team.CollisionRule.ALWAYS,"migration must preserve collision rules");
        ctx.assertTrue(first.getPlayers().contains("gv_member_a")&&second.getPlayers().contains("gv_member_b"),"migration must preserve membership");
        ctx.assertTrue(!board.addPlayerTeam("gv_future").canSeeFriendlyInvisibles(),"future teams must use the new constructor default after migration");
        SoldierGameTests.log("AC-TEAM-VISIBILITY real constructor and pre-existing team migration disable friendly invisibility only; membership/colors/friendly-fire/name-tag/collision rules retained");
        ctx.succeed();
    }

    @GameTest(environment="fakesoldiers-gametest:ac_team_visibility",structure="fakesoldiers-gametest:arena_open",maxTicks=100)
    public void realEntityVisibilityAndExplicitCommandOverride(GameTestHelper ctx) {
        var server=ctx.getLevel().getServer();var board=server.getScoreboard();
        String suffix=UUID.randomUUID().toString().substring(0,8);
        PlayerTeam own=board.addPlayerTeam("gv_a_"+suffix),enemy=board.addPlayerTeam("gv_b_"+suffix);
        var observer=player(ctx,"gv_observer");
        var target=player(ctx,"gv_target");
        var opponent=player(ctx,"gv_opponent");
        Runnable cleanup=()->{board.removePlayerTeam(own);board.removePlayerTeam(enemy);};
        try{
            board.addPlayerToTeam(observer.getScoreboardName(),own);board.addPlayerToTeam(target.getScoreboardName(),own);
            board.addPlayerToTeam(opponent.getScoreboardName(),enemy);
            ctx.assertTrue(!observer.isSpectator()&&!opponent.isSpectator(),"observers must use normal player visibility rules");
            ctx.assertTrue(!own.canSeeFriendlyInvisibles()&&!enemy.canSeeFriendlyInvisibles(),"actual server teams must start without friendly invisible bodies");
            target.setInvisible(false);
            ctx.assertTrue(!target.isInvisibleTo(observer)&&!target.isInvisibleTo(opponent),"ordinary visible players must remain visible to both teams");
            ctx.assertTrue(own.getNameTagVisibility()==Team.Visibility.ALWAYS,"normal name-tag visibility must retain the vanilla default");
            target.setInvisible(true);
            ctx.assertTrue(target.isInvisibleTo(observer)&&target.isInvisibleTo(opponent),"same-team invisibility must hide the body just like enemy invisibility");
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(),"team modify "+own.getName()+" seeFriendlyInvisibles true");
            ctx.assertTrue(own.canSeeFriendlyInvisibles()&&!target.isInvisibleTo(observer)&&target.isInvisibleTo(opponent),"an explicit vanilla command must still enable friendly invisibility for only that team");
            ctx.runAtTickTime(4,()->{
                try{
                    ctx.assertTrue(own.canSeeFriendlyInvisibles()&&!target.isInvisibleTo(observer),"startup migration must not become a per-tick override of an explicit setting");
                    target.setInvisible(false);
                    ctx.assertTrue(!target.isInvisibleTo(observer)&&own.getNameTagVisibility()==Team.Visibility.ALWAYS,"ordinary body and name-tag rules must still be intact after the override");
                    SoldierGameTests.log("AC-TEAM-VISIBILITY normal bodies/name-tag rule preserved; invisible allies/enemies hidden by default; explicit command survives later ticks");
                    ctx.succeed();
                }finally{cleanup.run();}
            });
        }catch(RuntimeException failure){cleanup.run();throw failure;}
    }

    private static ServerPlayer player(GameTestHelper ctx,String name) {
        return new ServerPlayer(ctx.getLevel().getServer(),ctx.getLevel(),new GameProfile(UUID.randomUUID(),name),ClientInformation.createDefault());
    }
}
