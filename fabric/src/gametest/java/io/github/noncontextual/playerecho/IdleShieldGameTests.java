package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.input.BotInput;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.*;
import static io.github.noncontextual.playerecho.SoldierGameTests.*;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

public class IdleShieldGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_idle_shield",structure="fakesoldiers-gametest:arena_open",maxTicks=2200)
    public void bothEnginesRaiseAndLowerShieldsThenResumeActualCombat(GameTestHelper ctx) {
        reset(ctx,110303);arena(ctx,6);
        var server=ctx.getLevel().getServer();String owner="gt_idle_shield";
        CritFixGameTests.spawn(ctx,owner,new Vec3(40.5,1,40.5),0);
        boolean[] spawned={false};long[] start={-1},combatAt={-1};
        List<UUID> ids=new ArrayList<>();int[] raises=new int[6],lowers=new int[6],idleTicks=new int[6];boolean[] before=new boolean[6];
        UUID[] attacker={null};net.minecraft.world.entity.monster.zombie.Husk[] target={null};int[] seenRaises={-1};int[] planned0=new int[6];
        ctx.failIfEver(()->{
            var master=server.getPlayerList().getPlayerByName(owner);if(master==null)return;
            if(!spawned[0]){for(int i=0;i<6;i++)spawn(ctx,new Vec3(34.5+2*i,1,35.5),0,TroopFixture.SOLDIER,master.getUUID());spawned[0]=true;return;}
            var us=units(ctx);us.sort(Comparator.comparing(p->p.getName().getString()));
            if(start[0]<0){if(us.size()<6)return;start[0]=ctx.getTick();
                for(int i=0;i<6;i++){var q=us.get(i);ids.add(q.getUUID());var h=habits(q);
                    h.override("idle.engine",i<3?"chain":"compose");h.override("idle.compose.engagement","afk");
                    h.override("idle.social.punchRate",0);h.override("idle.shieldLove",i%3==0?0:i%3==1?3:90);
                    q.getInventory().clearContent();q.getInventory().setItem(0,new ItemStack(Items.NETHERITE_SWORD));
                    q.setItemInHand(InteractionHand.OFF_HAND,new ItemStack(Items.SHIELD));BotInput.selectSlot(q,0);
                    q.getFoodData().setFoodLevel(20);q.getFoodData().setSaturation(20);
                }return;}
            long tick=ctx.getTick()-start[0];
            for(int i=0;i<6;i++){var q=server.getPlayerList().getPlayer(ids.get(i));ctx.assertTrue(q!=null,"all idle actors must remain online");
                boolean using=q.isUsingItem()&&ItemCaps.shield(q.getUseItem());
                if(tick==100)planned0[i]=BrainProbe.of(NullArmy.unitOf(q)).legacy("shadow.idle.shieldRaises()",Integer.class);
                if(tick>=100&&tick<700){if(using&&!before[i])raises[i]++;if(!using&&before[i])lowers[i]++;
                    var snap=BrainProbe.of(NullArmy.unitOf(q)).legacy("shadow.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class);if(snap!=null&&snap.idle.on&&!snap.idle.lookOnly)idleTicks[i]++;}
                before[i]=using;ctx.assertTrue(q.getY()>=ctx.absoluteVec(Vec3.ZERO).y,"idle actor fell below floor");
            }
            if(tick>=700 && combatAt[0]<0){
                if(tick==700){int[] planned=new int[6];for(int k=0;k<6;k++)planned[k]=BrainProbe.of(NullArmy.unitOf(server.getPlayerList().getPlayer(ids.get(k)))).legacy("shadow.idle.shieldRaises()",Integer.class)-planned0[k];
                    log("AC-IDLE-SHIELD 600tick actual raises=%s lowers=%s planned=%s idleTicks=%s",Arrays.toString(raises),Arrays.toString(lowers),Arrays.toString(planned),Arrays.toString(idleTicks));
                    // 看得见的举盾次数 = 闲置举盾自己排的次数（窗口边界差 1）：多出来的是一次举盾中途被放下又举起的闪盾（12-03：命令层收盾抢先松手）
                    for(int k=0;k<6;k++)ctx.assertTrue(raises[k]<=planned[k]+1,"idle shield must not flicker within one raise: soldier "+k+" actual "+raises[k]+" planned "+planned[k]);
                    ctx.assertTrue(raises[0]==0&&raises[3]==0,"zero-love personalities must not raise idle shields");
                    ctx.assertTrue(raises[2]>=2&&lowers[2]>=2&&raises[5]>=2&&lowers[5]>=2,"each engine needs repeated actual raise/release");
                    ctx.assertTrue(raises[2]>=3*Math.max(1,raises[1])&&raises[5]>=3*Math.max(1,raises[4]),"enthusiasts must differ from occasional users");}
                for(int i:new int[]{2,5})if(before[i]){var q=server.getPlayerList().getPlayer(ids.get(i));attacker[0]=q.getUUID();
                    var at=q.position().add(q.getViewVector(1).scale(2.3));
                    target[0]=dummy(ctx,ctx.relativeVec(new Vec3(at.x,q.getY(),at.z)));
                    NullArmy.unitOf(q).command.hunt(target[0].getUUID());combatAt[0]=ctx.getTick();break;}
                ctx.assertTrue(tick<1200||combatAt[0]>=0,"must transition while an enthusiast is actually using its shield");
                return;
            }
            if(combatAt[0]>=0){var q=server.getPlayerList().getPlayer(attacker[0]);var u=NullArmy.unitOf(q);var snap=BrainProbe.of(u).legacy("shadow.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class);
                if(snap!=null&&!snap.targets.isEmpty()){
                    int count=BrainProbe.of(u).legacy("shadow.idle.shieldRaises()",Integer.class);if(seenRaises[0]<0)seenRaises[0]=count;
                    ctx.assertTrue(count==seenRaises[0],"new idle raises must stop after combat acquires the target");}
                if(BotInput.of(q).report.hitEntity&&BotInput.of(q).report.hitId==target[0].getId()){
                    log("AC-IDLE-SHIELD actual idle shield transitioned to native sword hit after %d ticks",ctx.getTick()-combatAt[0]);
                    target[0].discard();CritFixGameTests.kill(ctx,owner);finish(ctx);return;}
                if(ctx.getTick()-combatAt[0]>400){target[0].discard();CritFixGameTests.kill(ctx,owner);throw error(ctx,"idle shield actor failed to attack after hunting target");}
            }
        });
    }
}
