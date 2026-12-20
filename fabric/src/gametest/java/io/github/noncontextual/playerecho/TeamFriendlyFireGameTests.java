package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.ui.DevFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.ui.DevTools;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.army.ArmyTeams;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.LeaderTokens;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.TeamFriendlyFire;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.CalloutAnswer;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.ChatFormatting;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.Team;
import java.util.LinkedHashMap;
import java.util.Map;

public class TeamFriendlyFireGameTests {
    private static JsonObject policy() {
        var root=new JsonObject();DevTools.store(root);return root;
    }
    private static Map<String,Boolean> flags(Scoreboard board) {
        Map<String,Boolean> out=new LinkedHashMap<>();for(var team:board.getPlayerTeams())out.put(team.getName(),team.isAllowFriendlyFire());return out;
    }
    private static void restore(JsonObject policy,Map<String,Boolean> flags,net.minecraft.server.MinecraftServer server) {
        DevTools.load(policy);
        for(var entry:flags.entrySet()) {var team=server.getScoreboard().getPlayerTeam(entry.getKey());if(team!=null)team.setAllowFriendlyFire(entry.getValue());}
        WorldState.save();
    }
    private static void tap(ServerPlayer player,int button) {
        player.containerMenu.clicked(PanelFixtures.slot(StrikePanel.View.DEV,StrikePanel.Control.FRIENDLY_FIRE),button,ClickType.PICKUP,player);
    }
    private static PlayerTeam team(Scoreboard board,String name) {
        var old=board.getPlayerTeam(name);if(old!=null)board.removePlayerTeam(old);return board.addPlayerTeam(name);
    }
    private static void unchanged(GameTestHelper ctx,PlayerTeam team) {
        ctx.assertTrue(team.getColor()==ChatFormatting.BLUE&&team.getPlayerPrefix().getString().equals("before")
                &&team.getPlayerSuffix().getString().equals("after")&&team.getPlayers().contains("ff_sentinel")
                &&team.canSeeFriendlyInvisibles()&&team.getCollisionRule()==Team.CollisionRule.NEVER
                &&team.getNameTagVisibility()==Team.Visibility.HIDE_FOR_OTHER_TEAMS,"toggle preserves membership/color/prefix/suffix/collision/invisibility/name-tag flags");
    }

    @GameTest(environment="fakesoldiers-gametest:ac_team_friendly_fire",structure="fakesoldiers-gametest:arena",maxTicks=200)
    public void actualDevButtonPersistsAllTeamsAndNewTeamsAndRollsBackFailure(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx,"gt_team_ff",(player,tick)->{
            if(tick<3)return false;
            var server=ctx.getLevel().getServer();var board=server.getScoreboard();var previous=policy();var before=flags(board);
            var entry=new NameAndId(player.getGameProfile());
            server.getPlayerList().op(entry,java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.OWNER),java.util.Optional.empty());
            PlayerTeam a=team(board,"ff_old_open"),b=team(board,"ff_old_closed");
            var strike=NullStrike.settings(player);
            int previousSoldiers=strike.count(TroopFixture.SOLDIER.bot);
            try {
                TeamFriendlyFire.clear();a.setAllowFriendlyFire(true);b.setAllowFriendlyFire(false);
                a.setColor(ChatFormatting.BLUE);a.setPlayerPrefix(Component.literal("before"));a.setPlayerSuffix(Component.literal("after"));
                a.setSeeFriendlyInvisibles(true);a.setCollisionRule(Team.CollisionRule.NEVER);
                a.setNameTagVisibility(Team.Visibility.HIDE_FOR_OTHER_TEAMS);board.addPlayerToTeam("ff_sentinel",a);
                DevFixtures.settings(player);
                ctx.assertTrue(WorldState.save(),"fixture persists a developer player entry");
                DevTools.load(new JsonObject());
                ctx.assertTrue(a.isAllowFriendlyFire()&&!b.isAllowFriendlyFire(),"old unconfigured world does not force either existing team");
                StrikePanel.openView(player,StrikePanel.View.DEV);
                // 作者 11-17「我看二元开关不应该设置成两个呀，重新整理一下 dev 面板！」：队内伤害在第 3 行「队伍」（panel_rules 守则 14）
                ctx.assertTrue(PanelFixtures.slot(StrikePanel.View.DEV,StrikePanel.Control.FRIENDLY_FIRE)==19
                        &&player.containerMenu.getSlot(PanelFixtures.slot(StrikePanel.View.DEV,StrikePanel.Control.FRIENDLY_FIRE)).getItem().getHoverName().getString().equals("队内伤害")
                        &&"部分开启".equals(LoreAsserts.current(player.containerMenu.getSlot(PanelFixtures.slot(StrikePanel.View.DEV,StrikePanel.Control.FRIENDLY_FIRE)).getItem())),"actual mixed flags render at the team-row switch"); // 守则 16 的 2B
                var oldDev=WorldState.root().get("devSettings").deepCopy();
                strike.setCount(TroopFixture.SOLDIER.bot, previousSoldiers==1?2:1);
                var file=server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve(WorldState.FILE);
                var diskBefore=java.nio.file.Files.readString(file);
                long revision=WorldState.documentViewRevision();
                LeaderPanelGameTests.rejectWorldWrites(ctx,()->tap(player,0));
                ctx.assertTrue(a.isAllowFriendlyFire()&&!b.isAllowFriendlyFire()&&WorldState.root().get("devSettings").equals(oldDev),"failed save changes neither live team nor saved policy: a="+a.isAllowFriendlyFire()+" b="+b.isAllowFriendlyFire()+" dev "+oldDev+" -> "+WorldState.root().get("devSettings"));
                ctx.assertTrue(WorldState.documentViewRevision()==revision+1&&java.nio.file.Files.readString(file).equals(diskBefore),"rejected click attempts one save and leaves the file byte-for-byte intact");
                var unset=new JsonObject();TeamFriendlyFire.store(unset);ctx.assertTrue(!unset.has("friendlyFire"),"failed save restores absent override");
                // panel_rules 守则 2：状态格右键 = 上一个值；这一格只有开 / 关两档，右键同样切换（原来右键无反应）
                revision=WorldState.documentViewRevision();
                tap(player,1);
                ctx.assertTrue(WorldState.documentViewRevision()==revision+1,"successful click attempts one save");
                ctx.assertTrue(board.getPlayerTeams().stream().noneMatch(PlayerTeam::isAllowFriendlyFire),"mixed click (right = toggle for a state cell) closes ALL scoreboard teams");unchanged(ctx,a);
                ctx.assertTrue(!WorldState.root().getAsJsonObject("devSettings").get("friendlyFire").getAsBoolean(),"successful click persists explicit false");
                var disk=com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(file)).getAsJsonObject();
                ctx.assertTrue(!disk.getAsJsonObject("devSettings").get("friendlyFire").getAsBoolean(),"flag actually reaches native world save");
                PlayerTeam created=team(board,"ff_new_closed");ctx.assertTrue(!created.isAllowFriendlyFire(),"new real ServerScoreboard Team constructor inherits saved false");
                ctx.assertTrue(new Scoreboard().addPlayerTeam("ff_client").isAllowFriendlyFire(),"ordinary/client scoreboard retains vanilla friendly-fire default");
                a.setAllowFriendlyFire(true);DevTools.load(disk);
                ctx.assertTrue(board.getPlayerTeams().stream().noneMatch(PlayerTeam::isAllowFriendlyFire),"configuration reload reapplies explicit false to existing teams");unchanged(ctx,a);
                tap(player,0);ctx.assertTrue(board.getPlayerTeams().stream().allMatch(PlayerTeam::isAllowFriendlyFire),"all-closed click opens all teams");
                ctx.assertTrue(team(board,"ff_new_open").isAllowFriendlyFire(),"future team follows last saved true");unchanged(ctx,a);
                var saved=policy();TeamFriendlyFire.load(new JsonObject());TeamFriendlyFire.apply(board);
                ctx.assertTrue(board.getPlayerTeams().stream().allMatch(PlayerTeam::isAllowFriendlyFire),"switching to old world clears policy without changing live values");
                TeamFriendlyFire.load(saved);
                SoldierGameTests.log("AC-TEAM-FF actual DEV mixed→all off→all on; native new team/default isolation; save failure and reload verified");
                return true;
            } catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
            finally {
                strike.setCount(TroopFixture.SOLDIER.bot, previousSoldiers);
                for(String name:new String[]{"ff_old_open","ff_old_closed","ff_new_closed","ff_new_open"}){var t=board.getPlayerTeam(name);if(t!=null)board.removePlayerTeam(t);}
                restore(previous,before,server);server.getPlayerList().deop(entry);
            }
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_team_friendly_fire_pvp",structure="fakesoldiers-gametest:arena",maxTicks=250)
    public void nativePlayerMeleeRejectsSameTeamButStillDamagesDifferentTeam(GameTestHelper ctx) {
        CritFixGameTests.spawn(ctx,"gt_ff_target",new Vec3(12,1,10.5),90);
        int[] phase={0},last={0};JsonObject[] previous={null};
        @SuppressWarnings("unchecked") Map<String,Boolean>[] before=new Map[]{null};
        LeaderPanelGameTests.run(ctx,"gt_ff_attacker",(player,tick)->{
            var server=ctx.getLevel().getServer();var board=server.getScoreboard();var target=server.getPlayerList().getPlayerByName("gt_ff_target");
            if(tick<70||target==null||!target.connection.hasClientLoaded())return false;
            Runnable cleanup=()->{
                for(String name:new String[]{"ff_pvp_a","ff_pvp_b"}){var t=board.getPlayerTeam(name);if(t!=null)board.removePlayerTeam(t);}
                if(previous[0]!=null)restore(previous[0],before[0],server);
                CritFixGameTests.kill(ctx,"gt_ff_target");
            };
            try {
                if(phase[0]==0) {
                    previous[0]=policy();before[0]=flags(board);
                    PlayerTeam a=team(board,"ff_pvp_a");team(board,"ff_pvp_b");
                    board.addPlayerToTeam(player.getScoreboardName(),a);board.addPlayerToTeam(target.getScoreboardName(),a);
                    player.getInventory().clearContent();target.getInventory().clearContent();player.removeAllEffects();target.removeAllEffects();
                    player.setAbsorptionAmount(0);target.setAbsorptionAmount(0);target.setHealth(target.getMaxHealth());
                    var off=new JsonObject();var dev=new JsonObject();dev.addProperty("friendlyFire",false);off.add("devSettings",dev);
                    TeamFriendlyFire.load(off);TeamFriendlyFire.apply(board);
                    float health=target.getHealth();player.attack(target);
                    ctx.assertTrue(target.getHealth()==health,"actual native player melee must reject same-team damage when friendlyFire=false");
                    phase[0]=1;last[0]=tick;return false;
                }
                if(tick-last[0]<25)return false;
                if(phase[0]==1) {
                    board.addPlayerToTeam(target.getScoreboardName(),board.getPlayerTeam("ff_pvp_b"));
                    float health=target.getHealth();player.attack(target);
                    ctx.assertTrue(target.getHealth()<health,"same native melee must actually damage a different-team player while all friendlyFire flags remain false");
                    phase[0]=2;last[0]=tick;return false;
                }
                board.addPlayerToTeam(target.getScoreboardName(),board.getPlayerTeam("ff_pvp_a"));
                var on=new JsonObject();var dev=new JsonObject();dev.addProperty("friendlyFire",true);on.add("devSettings",dev);TeamFriendlyFire.load(on);TeamFriendlyFire.apply(board);
                float health=target.getHealth();player.attack(target);
                ctx.assertTrue(target.getHealth()<health,"same-team native melee works after enabling friendlyFire, without changing damage formula");
                SoldierGameTests.log("AC-TEAM-FF native PLAYER_ATTACK same-team off denied, enemy off damaged, same-team on damaged");
                cleanup.run();return true;
            }catch(RuntimeException failure){cleanup.run();throw failure;}
        });
    }

    /**
     * 作者 11-18「队内伤害默认开」的前提（TODO 4zao ② / 群 N42「一群 null 打他」）：没存过队内伤害的世界，新建的军队队伍允许友伤；
     * 开着友伤时同军两名 Bot 互相误伤——近战（PLAYER_ATTACK，横扫同一来源）与箭（arrow，射手是队友）——伤害真的落下，
     * 之后 100 tick 谁都不把对方当目标、不进反击记录、不算敌人（共享层：CalloutAnswer.enemyOf → Relations.friendly，LeaderTokens.memberHurt）
     */
    @GameTest(environment="fakesoldiers-gametest:ac_team_friendly_fire_infight",structure="fakesoldiers-gametest:arena",maxTicks=500)
    public void sameArmyMisfireNeverStartsInfighting(GameTestHelper ctx) {
        java.util.List<String> names=new java.util.ArrayList<>();
        int[] hitAt={-1};Boolean[] flag0={null};PlayerTeam[] army={null};
        LeaderPanelGameTests.run(ctx,"gt_ff_infight",(leader,tick)->{
            var server=ctx.getLevel().getServer();var board=server.getScoreboard();var w=ctx.getLevel();
            Runnable restore=()->{if(army[0]!=null&&flag0[0]!=null)army[0].setAllowFriendlyFire(flag0[0]);};
            try {
                if(tick==0) {
                    var saved=policy();TeamFriendlyFire.clear();
                    try {
                        PlayerTeam fresh=ArmyTeams.armyTeam(server,"gt_ff_default");
                        ctx.assertTrue(fresh.isAllowFriendlyFire(),"owner 11-18: a new army team allows friendly fire when the world never saved the switch");
                        board.removePlayerTeam(fresh);
                    } finally {TeamFriendlyFire.load(saved);}
                    for(int i=0;i<2;i++) {
                        ctx.assertTrue(GtFixtures.troop(w,ctx.absoluteVec(new Vec3(6.5+2*i,1,6.5)),0,
                                TroopFixture.SOLDIER,leader.getUUID(),false,Squad.POOL_SOLDIER),"soldier "+i);
                        names.add(BotSpawning.lastSpawned);
                    }
                    return false;
                }
                java.util.List<ServerPlayer> us=new java.util.ArrayList<>();
                for(String n:names){var u=NullArmy.units().get(n);var p=u==null?null:server.getPlayerList().getPlayer(u.id);if(p!=null)us.add(p);}
                if(hitAt[0]<0) {
                    if(us.size()<2||us.stream().anyMatch(p->p.tickCount<20)){ctx.assertTrue(tick<200,"soldiers not online: "+us.size());return false;}
                    ServerPlayer a=us.get(0),b=us.get(1);
                    army[0]=a.getTeam();
                    ctx.assertTrue(army[0]!=null&&army[0]==b.getTeam()&&ArmyTeams.armyTeam(army[0]),"both soldiers in the same army team: "+army[0]);
                    flag0[0]=army[0].isAllowFriendlyFire();army[0].setAllowFriendlyFire(true);
                    for(ServerPlayer p:us){p.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);p.setHealth(1024);}
                    float ha=a.getHealth(),hb=b.getHealth();
                    b.hurtServer(w,w.damageSources().playerAttack(a),4f);
                    var arrow=new Arrow(w,b,new ItemStack(Items.ARROW),null);
                    a.hurtServer(w,w.damageSources().arrow(arrow,b),4f);
                    ctx.assertTrue(b.getHealth()<hb&&a.getHealth()<ha,"friendly fire on: the melee and the arrow both land ("+ha+"->"+a.getHealth()+", "+hb+"->"+b.getHealth()+")");
                    ctx.assertTrue(b.getLastDamageSource().getEntity()==a&&a.getLastDamageSource().getEntity()==b,"each soldier knows who hit it");
                    hitAt[0]=tick;return false;
                }
                long now=server.getTickCount();
                for(int k=0;k<2;k++) {
                    ServerPlayer self=us.get(k),mate=us.get(1-k);BotUnit u=NullArmy.unitOf(self);
                    ctx.assertTrue(u!=null&&u.target!=mate,self.getName().getString()+" targeted its teammate after a misfire");
                    ctx.assertTrue(!CalloutAnswer.enemyOf(self,mate),self.getName().getString()+" counts its teammate as an enemy");
                    ctx.assertTrue(!LeaderArmy.ofUnit(u).counter.has(mate.getUUID(),now),"teammate entered the retaliation table of "+self.getName().getString());
                    ctx.assertTrue(u.combatScope.freshAttacker()!=mate,self.getName().getString()+" registered its teammate as a fresh attacker");
                }
                if(tick-hitAt[0]<100)return false;
                SoldierGameTests.log("AC-TEAM-FF infight: %s hit each other (melee + arrow) with friendly fire on; 100 ticks no target / counter / enemy",names);
                restore.run();return true;
            } catch(RuntimeException failure){restore.run();throw failure;}
        });
    }
}
