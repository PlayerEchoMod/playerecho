package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.unit.LeaderDraws;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.CalloutAnswer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Team;
import java.util.Set;

import static io.github.noncontextual.playerecho.LeaderOrderGameTests.*;

public class TargetBoundaryGameTests {
    private static final String ARENA = "fakesoldiers-gametest:arena_open";
    private static final int POOL = Squad.POOL_SOLDIER;

    private static void order(GameTestHelper ctx, ServerPlayer leader, String args) {
        var reply = say(leader, "playerecho army " + args + " @0s");
        ctx.assertTrue(reply.result() == 1, args + " failed: " + reply.text());
    }

    @GameTest(environment="fakesoldiers-gametest:ac_primary_scope_source",structure=ARENA,maxTicks=1100)
    public void sameOutsidePlayerAutomaticAndManual(GameTestHelper ctx) {
        var pm = ctx.getLevel().getServer().getPlayerList();
        int originalView = pm.getViewDistance();
        int[] stage = {0};
        long[] since = {0};
        boolean[] autoAcquired = {false}, manualAcquired = {false};
        double[] autoRadius = {0};
        army(ctx, 181101, "gt_src_lead", 1, (leader,t) -> {
            try {
                var q = fake(ctx,"gt_src_foe", new Vec3(40.5,1,48.5),false);
                if (q == null || q.tickCount < 3) return false;
                var actor = units(ctx.getLevel().getServer()).getFirst();
                if (stage[0] == 0) {
                    pm.setViewDistance(2);
                    q.setInvulnerable(true);
                    ctx.assertTrue(horiz(leader.position(),q.position()) > 25.6, "fixture: outside FOLLOW radius");
                    order(ctx,leader,"target set " + q.getStringUUID());
                    since[0] = t;
                    stage[0]++;
                } else if (stage[0] == 1) {
                    autoAcquired[0] |= anyTargets(q);
                    autoRadius[0] = Math.max(autoRadius[0],horiz(leader.position(),actor.position()));
                    if (t - since[0] < 160) return false;
                    order(ctx,leader,"target clear");
                    order(ctx,leader,"order attack " + q.getStringUUID());
                    since[0] = t;
                    stage[0]++;
                } else {
                    manualAcquired[0] |= anyTargets(q) && horiz(leader.position(),actor.position()) > 25.6;
                    if (!manualAcquired[0] && t - since[0] < 240) return false;
                    pm.setViewDistance(originalView);
                    ctx.assertTrue(manualAcquired[0], "control: manual UUID attack never pursued the same player beyond the circle");
                    ctx.assertTrue(!autoAcquired[0] && autoRadius[0] < 26.2, "auto acquired outside target=" + autoAcquired[0] + " max radius=" + autoRadius[0] + ", manual pursuit=" + manualAcquired[0]);
                    return true;
                }
                return false;
            } catch (RuntimeException | AssertionError failure) {
                pm.setViewDistance(originalView);
                throw failure;
            }
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_primary_hidden_move",structure=ARENA,maxTicks=1300)
    public void hiddenRelocationDoesNotSeedANewSearch(GameTestHelper ctx) {
        long[] moved = {-1};
        boolean[] named = {false};
        var sealed = ctx.absoluteVec(new Vec3(52.5,1,33.5));
        army(ctx,181102,"gt_hide_lead",1,(leader,t) -> {
            var q = fake(ctx,"gt_hide_p",new Vec3(40.5,1,29.5),false);
            if (q == null || q.tickCount < 3) return false;
            var actor = units(ctx.getLevel().getServer()).getFirst();
            if (!named[0]) {
                q.setInvulnerable(true);
                order(ctx,leader,"target set " + q.getStringUUID());
                named[0] = true;
            }
            if (moved[0] < 0) {
                look(actor,q.getEyePosition());
                if (!anyTargets(q) || !actor.hasLineOfSight(q)) {
                    ctx.assertTrue(t < 280,"fixture: visible A must be acquired before concealment");
                    return false;
                }
                for (int x=51; x<=53; x++) for (int y=1; y<=3; y++) for (int z=32; z<=34; z++)
                    if (x!=52 || z!=33 || y==3) ctx.setBlock(new BlockPos(x,y,z),Blocks.BEDROCK);
                var board = ctx.getLevel().getScoreboard();
                var team = board.getPlayerTeam("gt_hidden_b");
                if (team == null) team = board.addPlayerTeam("gt_hidden_b");
                team.setNameTagVisibility(Team.Visibility.NEVER);
                board.addPlayerToTeam(q.getScoreboardName(),team);
                q.setSilent(true);
                q.setShiftKeyDown(true);
                q.teleportTo(ctx.getLevel(),sealed.x,sealed.y,sealed.z,Set.of(),0,0,false);
                moved[0] = t;
                return false;
            }
            ctx.assertTrue(!actor.hasLineOfSight(q) && !leader.hasLineOfSight(q), "fixture: B must remain fully occluded");
            var temp = sq(POOL).state.temp();
            var known = temp == null ? null : temp.known();
            var base = BrainProbe.of(NullArmy.unitOf(actor)).legacy("atkBase",Vec3.class);
            boolean orderKnows = known != null && Math.hypot(known.x()-sealed.x,known.z()-sealed.z)<0.01;
            boolean unitKnows = base != null && Math.hypot(base.x-sealed.x,base.z-sealed.z)<0.01;
            ctx.assertTrue(!orderKnows && !unitKnows,"unobserved B entered search at tick +" + (t-moved[0]) + " squad=" + known + " actor=" + base
                    + " temp=" + (temp == null ? null : temp.type() + "#" + temp.id()) + " tick=" + ctx.getLevel().getServer().getTickCount()
                    + " glow=" + q.isCurrentlyGlowing() + " discrete=" + q.isDiscrete() + " shows=" + q.shouldShowName()
                    + " units=" + units(ctx.getLevel().getServer()).stream().map(u -> u.getName().getString() + ":" + io.github.noncontextual.playerecho.brain.perception.Visibility.position(u, q, 180, 90)
                            + "/" + u.hasLineOfSight(q)).toList());
            return t-moved[0] >= LeaderArmy.LOST_AFTER + 65;
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_manual_target_creative",structure=ARENA,maxTicks=1000)
    public void creativeTargetReleasesManualAttackForLegalPrimary(GameTestHelper ctx) {
        int[] stage={0};
        long[] since={0};
        army(ctx,181103,"gt_legal_lead",1,(leader,t) -> {
            var a=fake(ctx,"gt_legal_a",new Vec3(40.5,1,29.5),false);
            var b=fake(ctx,"gt_legal_b",new Vec3(41.5,1,29.5),false);
            if(a==null || b==null || a.tickCount<3 || b.tickCount<3)return false;
            var actor=units(ctx.getLevel().getServer()).getFirst();
            if(stage[0]==0){
                a.setInvulnerable(true); b.setInvulnerable(true);
                order(ctx,leader,"order attack "+a.getStringUUID());
                order(ctx,leader,"target set "+b.getStringUUID());
                stage[0]++;
            }else if(stage[0]==1){
                look(actor,a.getEyePosition());
                if(!anyTargets(a)){ctx.assertTrue(t<240,"fixture: survival A never acquired");return false;}
                a.setGameMode(GameType.CREATIVE);
                since[0]=t;stage[0]++;
            }else{
                look(actor,b.getEyePosition());
                var temp=sq(POOL).state.temp();
                if(anyTargets(b) && (temp==null || !a.getUUID().equals(temp.target())))return true;
                ctx.assertTrue(t-since[0]<130,"creative A kept manual attack; legal B waiting, order="+temp+" live target="+NullArmy.unitOf(actor).target);
            }
            return false;
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_counter_target_creative",structure=ARENA,maxTicks=1000)
    public void liveRetaliationRechecksCreativeState(GameTestHelper ctx) {
        int[] stage={0}; long[] since={0};
        var server=ctx.getLevel().getServer();
        army(ctx,181104,"gt_ctr_lead",1,(leader,t)->{
            var a=fake(ctx,"gt_ctr_player",new Vec3(39.5,1,26.5),false);
            if(a==null || a.tickCount<3)return false;
            var actor=units(server).getFirst();
            if(stage[0]==0){
                order(ctx,leader,"stance passive");
                a.setInvulnerable(true);
                since[0]=t; stage[0]++;
            }else if(stage[0]==1 && t-since[0]>LeaderDraws.HEAR_MAX+4){
                actor.hurtServer(ctx.getLevel(),a.damageSources().playerAttack(a),2);
                ctx.assertTrue(army().counter.has(a.getUUID(),server.getTickCount()),"fixture: real survival damage created counter entry");
                since[0]=t;stage[0]++;
            }else if(stage[0]==2){
                if(!anyTargets(a)){look(actor,a.getEyePosition());ctx.assertTrue(t-since[0]<90,"fixture: passive retaliation never acquired survival A");return false;}
                a.setGameMode(GameType.CREATIVE);
                since[0]=t;stage[0]++;
            }else if(stage[0]==3 && t-since[0]>=30){
                boolean eligible=CalloutAnswer.enemyOf(actor,a);
                ctx.assertTrue(!eligible && !anyTargets(a),"creative A remained attackable after retaliation, eligible="+eligible+" selected="+anyTargets(a)+" counter="+army().counter.has(a.getUUID(),server.getTickCount()));
                return true;
            }
            return false;
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_primary_friendly_edit",structure=ARENA,maxTicks=900)
    public void removeOneNewAllyAndKeepOtherSelectedPlayer(GameTestHelper ctx) {
        army(ctx,181105,"gt_edit_lead",1,(leader,t)->{
            var a=fake(ctx,"gt_edit_a",new Vec3(40.5,1,26.5),false);
            var b=fake(ctx,"gt_edit_b",new Vec3(41.5,1,26.5),false);
            var c=fake(ctx,"gt_edit_c",new Vec3(42.5,1,26.5),false);
            if(a==null || b==null || c==null || a.tickCount<3 || b.tickCount<3 || c.tickCount<3)return false;
            var heads=PanelGameTests.openPrimary(ctx,leader);
            for(var player:java.util.List.of(a,b)){
                int cell=PanelGameTests.headCell(heads,player.getScoreboardName());
                ctx.assertTrue(cell>=0,"fixture: legal candidate "+player.getScoreboardName()+" missing");
                heads.clicked(cell,0,ClickType.PICKUP,leader);
            }
            heads.clicked(heads.confirmSlot(),0,ClickType.PICKUP,leader);
            PanelGameTests.through(leader);
            ctx.assertTrue(army().primaryPick.primary(POOL).equals(Set.of(a.getUUID(),b.getUUID())),"fixture: A and B saved");
            var board=ctx.getLevel().getScoreboard();
            var team=leader.getTeam();
            if(team==null){
                team=board.getPlayerTeam("gt_edit_team");
                if(team==null)team=board.addPlayerTeam("gt_edit_team");
                board.addPlayerToTeam(leader.getScoreboardName(),team);
            }
            board.addPlayerToTeam(a.getScoreboardName(),team);
            ctx.assertTrue(!army().primaryPick.canNamePrimary(ctx.getLevel().getServer(),leader,a),"fixture: A is now friendly");
            heads=PanelGameTests.openPrimary(ctx,leader);
            // Accept either a removable stale row or a draft which has already discarded that entry.
            for(int slot=0;slot<heads.confirmSlot();slot++){
                var item=heads.getSlot(slot).getItem();
                var profile=item.get(net.minecraft.core.component.DataComponents.PROFILE);
                if(profile!=null && a.getUUID().equals(profile.partialProfile().id())){
                    heads.clicked(slot,0,ClickType.PICKUP,leader);
                    break;
                }
            }
            int add=PanelGameTests.headCell(heads,c.getScoreboardName());
            ctx.assertTrue(add>=0,"fixture: C can be added while editing");
            heads.clicked(add,0,ClickType.PICKUP,leader);
            heads.clicked(heads.confirmSlot(),0,ClickType.PICKUP,leader);
            PanelGameTests.through(leader);
            ctx.assertTrue(army().primaryPick.primary(POOL).equals(Set.of(b.getUUID(),c.getUUID())),"ally A could not be removed individually and C added while retaining B: "+army().primaryPick.primary(POOL));
            return true;
        });
    }
}
