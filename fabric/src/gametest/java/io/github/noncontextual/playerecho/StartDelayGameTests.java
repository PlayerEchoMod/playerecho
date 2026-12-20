package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.Formation;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.core.CommandLayer;
import io.github.noncontextual.playerecho.brain.core.FormationKind;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.StartDelay;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import java.util.*;
import static io.github.noncontextual.playerecho.SoldierGameTests.*;

public class StartDelayGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_start_delay",structure="fakesoldiers-gametest:arena_open",maxTicks=800)
    public void tenFollowersActuallyStartAtDifferentTicks(GameTestHelper ctx) {
        reset(ctx,110311);arena(ctx,6);
        String owner="gt_start_ten";var server=ctx.getLevel().getServer();
        net.minecraft.world.phys.Vec3 home=new net.minecraft.world.phys.Vec3(24.5,1,40.5);CritFixGameTests.spawn(ctx,owner,home,270);
        boolean[] spawned={false};long[] ready={-1},departure={-1};int[] still={0};
        List<UUID> ids=new ArrayList<>();List<net.minecraft.world.phys.Vec3> before=new ArrayList<>(),origin=new ArrayList<>();
        int[] moved=new int[10];Arrays.fill(moved,-1);
        int[] tier={0,0,0,1,1,1,2,2,3,3};
        ctx.failIfEver(()->{
            var master=server.getPlayerList().getPlayerByName(owner);if(master==null)return;
            if(!spawned[0]){
                for(int i=0;i<10;i++){
                    Vec3 at=CommandLayer.followPoint(FormationKind.WEDGE,new Vec3(home.x,home.y,home.z),270,i,0,0);
                    spawn(ctx,new net.minecraft.world.phys.Vec3(at.x(),at.y(),at.z()),270,TroopFixture.SOLDIER,master.getUUID());
                }
                spawned[0]=true;return;
            }
            if(ready[0]<0){
                var actors=units(ctx);if(actors.size()<10)return;
                actors.sort(Comparator.comparingInt(q->BrainProbe.of(NullArmy.unitOf(q)).legacy("command.slot()",Integer.class)));
                for(int i=0;i<10;i++){
                    var p=actors.get(i);prepare(p);habits(p).override("tier.reaction",tier[i]);
                    ids.add(p.getUUID());before.add(p.position());
                }
                ready[0]=ctx.getTick();return;
            }
            if(departure[0]<0){
                boolean quiet=true;long waited=ctx.getTick()-ready[0];
                for(int i=0;i<10;i++){
                    var p=server.getPlayerList().getPlayer(ids.get(i));ctx.assertTrue(p!=null,"all ten followers remain online");
                    // 站定 = 走到了自己的站位（命令层 order().dest()，不再按楔形阵位算：preview.17 起所有阵型的 kind 都是 FREE、跟随用每兵空闲站位，
                    // Formation.java「no runtime caller can reactivate coordinated geometry」；red_ledger ac_start_delay）
                    var u=NullArmy.unitOf(p);Vec3 dest=BrainProbe.of(u).legacy("order().dest()",Vec3.class);
                    boolean ground=p.onGround(),still2=horizontal2(p.position(),before.get(i))<0.0001,
                            near=dest!=null&&horizontal2(p.position(),new net.minecraft.world.phys.Vec3(dest.x(),dest.y(),dest.z()))<6.25,
                            homing=BrainProbe.of(u).legacy("command.homing()",Boolean.class),starting=BrainProbe.of(u).legacy("command.starting()",Boolean.class);
                    boolean ok=ground&&still2&&near&&!homing&&!starting;
                    quiet&=ok;
                    if(waited%50==49&&!ok)log("AC-START-DELAY settle t=%d #%d %s ground=%b still=%b near=%b homing=%b starting=%b skill=%s rel=%s dest=%s",
                            waited,i,p.getName().getString(),ground,still2,near,homing,starting,BrainProbe.of(p).primarySkill(),ctx.relativeVec(p.position()),
                            dest==null?null:ctx.relativeVec(new net.minecraft.world.phys.Vec3(dest.x(),dest.y(),dest.z())));
                    before.set(i,p.position());
                }
                still[0]=quiet?still[0]+1:0;
                if(still[0]>=5 && ctx.getTick()-ready[0]>=20){
                    origin.addAll(before);departure[0]=ctx.getTick();
                    master.snapTo(ctx.absoluteVec(home.add(35,0,0)));
                    return;
                }
                ctx.assertTrue(ctx.getTick()-ready[0]<300,"ten followers must naturally settle before the simultaneous departure");
                return;
            }
            int tick=(int)(ctx.getTick()-departure[0]);boolean all=true,progress=true;
            for(int i=0;i<10;i++){
                var p=server.getPlayerList().getPlayer(ids.get(i));ctx.assertTrue(p!=null,"all departing followers remain online");
                ctx.assertTrue(Math.abs(p.getY()-ctx.absoluteVec(home).y)<0.05,"flat-floor start must not jump or fall");
                ctx.assertTrue(NullArmy.unitOf(p).targeting.current()<0,"start measurement must remain free of combat");
                if(moved[i]<0 && horizontal2(p.position(),origin.get(i))>0.0016)moved[i]=tick;
                all&=moved[i]>=0;progress&=p.getX()-origin.get(i).x>=3;
            }
            if(all&&progress){
                int lo=Arrays.stream(moved).min().orElseThrow(),hi=Arrays.stream(moved).max().orElseThrow();
                log("AC-START-DELAY actual first movement ticks=%s tier=%s spread=%d",Arrays.toString(moved),Arrays.toString(tier),hi-lo);
                ctx.assertTrue(hi-lo>=6,"actual ten-follower movement onset must span at least six ticks: "+Arrays.toString(moved));
                CritFixGameTests.kill(ctx,owner);finish(ctx);return;
            }
            if(tick>220){log("AC-START-DELAY timeout actual first movement=%s",Arrays.toString(moved));throw error(ctx,"all ten soldiers must actually leave and advance three blocks");}
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_start_delay_combat",structure="fakesoldiers-gametest:arena_open",maxTicks=600)
    public void actualCombatInterruptsAnUnfinishedStartPause(GameTestHelper ctx) {
        reset(ctx,110312);arena(ctx,6);NullArmy.formation=Formation.FREE;
        String owner="gt_start_fight";var server=ctx.getLevel().getServer();net.minecraft.world.phys.Vec3 home=new net.minecraft.world.phys.Vec3(24.5,1,40.5);
        CritFixGameTests.spawn(ctx,owner,home,270);
        boolean[] spawned={false};UUID[] actor={null};long[] ready={-1},departure={-1},deadline={-1},enemyAt={-1};
        int[] quiet={0};net.minecraft.world.phys.Vec3[] previous={null},origin={null};Husk[] enemy={null};
        ctx.failIfEver(()->{
            var master=server.getPlayerList().getPlayerByName(owner);if(master==null)return;
            if(!spawned[0]){spawn(ctx,new net.minecraft.world.phys.Vec3(22.9,1,38.9),270,TroopFixture.SOLDIER,master.getUUID());spawned[0]=true;return;}
            if(actor[0]==null){
                var actors=units(ctx);if(actors.isEmpty())return;var p=actors.getFirst();actor[0]=p.getUUID();prepare(p);
                // A long configured pause separates reaction cancellation from ordinary expiry.
                NullArmy.unitOf(p).command.startDelay(Rng.seeded(110312),new StartDelay.Params(60,60,0,60,60));
                previous[0]=p.position();ready[0]=ctx.getTick();return;
            }
            var p=server.getPlayerList().getPlayer(actor[0]);ctx.assertTrue(p!=null,"combat actor remains online");var u=NullArmy.unitOf(p);
            if(departure[0]<0){
                quiet[0]=p.onGround()&&horizontal2(previous[0],p.position())<0.0001&&!BrainProbe.of(u).legacy("command.starting()",Boolean.class)?quiet[0]+1:0;
                previous[0]=p.position();
                if(quiet[0]>=5 && ctx.getTick()-ready[0]>=20){
                    origin[0]=p.position();departure[0]=ctx.getTick();
                    master.snapTo(ctx.absoluteVec(home.add(35,0,0)));return;
                }
                ctx.assertTrue(ctx.getTick()-ready[0]<200,"combat actor must naturally settle before departure");return;
            }
            if(enemy[0]==null){
                if(!BrainProbe.of(u).legacy("command.starting()",Boolean.class)){ctx.assertTrue(ctx.getTick()-departure[0]<10,"actual departure must enter its configured pause");return;}
                ctx.assertTrue(horizontal2(origin[0],p.position())<0.0016,"actor must still be physically stationary in its start pause");
                deadline[0]=BrainProbe.of(u).legacy("command.wakeAt()",Long.class);ctx.assertTrue(deadline[0]-server.getTickCount()>=40,"interruption fixture needs an unfinished long start pause");
                net.minecraft.world.phys.Vec3 forward=p.getViewVector(1);net.minecraft.world.phys.Vec3 at=p.position().add(new net.minecraft.world.phys.Vec3(forward.x,0,forward.z).normalize().scale(2.3));
                enemy[0]=dummy(ctx,ctx.relativeVec(at));u.command.hunt(enemy[0].getUUID());enemyAt[0]=server.getTickCount();return;
            }
            if(BotInput.of(p).report.hitEntity&&BotInput.of(p).report.hitId==enemy[0].getId()){
                log("AC-START-DELAY actual combat hit after %d ticks, remaining original pause=%d",server.getTickCount()-enemyAt[0],deadline[0]-server.getTickCount());
                ctx.assertTrue(server.getTickCount()<deadline[0],"native combat hit must occur before the cancelled start pause would expire");
                ctx.assertTrue(!BrainProbe.of(u).legacy("command.starting()",Boolean.class),"target acquisition must cancel the pending start gate");
                enemy[0].discard();CritFixGameTests.kill(ctx,owner);finish(ctx);return;
            }
            ctx.assertTrue(server.getTickCount()<deadline[0],"no actual hit before the original start deadline");
        });
    }

    private static void prepare(ServerPlayer p){
        // 站着等（idle.style stand）：空闲走动会让十名里总有一名在挪，"十名同时静止 5 tick"这个出发前提等不到（red_ledger ac_start_delay）
        var h=habits(p);h.override("idle.engine","chain");h.override("idle.style","stand");h.override("idle.social.punchRate",0);h.override("idle.shieldLove",0);
        h.override("bridge.link",0);h.override("bridge.widen",0);h.override("bridge.extra",0);
        p.getInventory().clearContent();p.getInventory().setItem(0,new ItemStack(Items.NETHERITE_SWORD));BotInput.selectSlot(p,0);
        p.getFoodData().setFoodLevel(20);p.getFoodData().setSaturation(20);
        NullArmy.unitOf(p).nav().gait(null);
    }

    private static double horizontal2(net.minecraft.world.phys.Vec3 a,net.minecraft.world.phys.Vec3 b){double x=a.x-b.x,z=a.z-b.z;return x*x+z*z;}
}
