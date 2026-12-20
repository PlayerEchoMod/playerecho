package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.CalloutAnswer;
import io.github.noncontextual.playerecho.brain.core.SimpleTargetPolicy;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Actual melee attacks and witnessed events. The soldier's body, selector and observations are never patched. */
public class SimpleLeaderTargetGameTests {
    private static Husk dummy(GameTestHelper ctx,Vec3 absolute) {
        var target=SoldierGameTests.dummy(ctx,ctx.relativeVec(absolute));target.setSilent(true);return target;
    }
    private static void strike(GameTestHelper ctx,ServerPlayer leader,LivingEntity target,boolean mustDamage) {
        ctx.assertTrue(leader.distanceTo(target)<2.8&&leader.hasLineOfSight(target),"leader must physically reach and see its actual melee target");
        float hp=target.getHealth();LeaderOrderGameTests.look(leader,target.getEyePosition());
        // Vanilla PlayerEntity.attack -> LeaderSwing.attacked; actual reach/LOS above, not a direct event callback.
        leader.attack(target);
        if(mustDamage)ctx.assertTrue(target.getHealth()<hp,"leader's real vanilla sword attack must actually damage the target");
    }
    private static void screen(GameTestHelper ctx,Vec3 actor,Vec3 hidden,List<BlockPos> blocks) {
        int x=(int)Math.floor(hidden.x)-1,z=(int)Math.floor(hidden.z),y=(int)Math.floor(actor.y);
        for(int dy=0;dy<=7;dy++){var at=new BlockPos(x,y+dy,z);blocks.add(at);ctx.getLevel().setBlock(at,Blocks.BEDROCK.defaultBlockState(),3);}
    }
    private static void removeScreen(GameTestHelper ctx,List<BlockPos> blocks) {
        for(var at:blocks)ctx.getLevel().setBlock(at,Blocks.AIR.defaultBlockState(),3);blocks.clear();
    }
    @GameTest(environment="fakesoldiers-gametest:ac_simple_target_leader_event",structure="fakesoldiers-gametest:arena_escape",maxTicks=900)
    public void realLeaderAttackIsThirdPriorityWithVisualAndFriendlyGatesAndNoIncomingDamageFanout(GameTestHelper ctx) {
        int[] phase={0},mark={0};Husk[] remote={null},local={null},a={null},b={null};
        LivingEntity[] friend={null};var wall=new ArrayList<BlockPos>();long[] acquired={0};
        LeaderOrderGameTests.army(ctx,11040505,"gt_simple_leader",1,(leader,tick)->{
            var world=ctx.getLevel();var server=world.getServer();
            ctx.assertTrue(NullArmy.soldiers().size()==1,"leader-event fixture requires one actual soldier");
            var unit=NullArmy.soldiers().iterator().next();var actor=server.getPlayerList().getPlayer(unit.id);
            ctx.assertTrue(actor!=null&&actor.isAlive(),"actual soldier body must remain alive");
            ctx.assertTrue(tick<760,"leader-event fixture timeout phase="+phase[0]);
            if(phase[0]==0){
                var receipt=LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),LeaderDispatcher.Action.of("null","order","area",
                        SoldierGameTests.plain(actor.getX()),SoldierGameTests.plain(actor.getY()),SoldierGameTests.plain(actor.getZ())).at("all"));
                ctx.assertTrue(receipt.ok(),"actual stationary task accepted");
                var totem=leader.getMainHandItem().copy();leader.setItemInHand(InteractionHand.OFF_HAND,totem);leader.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.NETHERITE_SWORD));
                phase[0]=1;mark[0]=tick.intValue();return false;
            }
            if(phase[0]==1){
                if(unit.orderHeard==null||!"hold".equals(unit.orderHeard.order().type())){ctx.assertTrue(tick-mark[0]<120,"actor did not hear HOLD before owner relocation");return false;}
                ctx.assertTrue(unit.target==null,"incoming-damage control starts without a target");
                var at=actor.position();var lead=at.add(40,0,2);
                leader.teleportTo(world,lead.x,lead.y,lead.z,Set.of(),90,0,false);
                remote[0]=dummy(ctx,at.add(40,0,0));screen(ctx,at,remote[0].position(),wall);
                ctx.assertTrue(actor.hasLineOfSight(leader)&&!actor.hasLineOfSight(remote[0])&&leader.distanceTo(remote[0])<=2.1,
                        "remote attacker must be hidden from soldier while actual leader and its close melee attack remain visible/reachable");
                float hp=leader.getHealth();
                ctx.assertTrue(remote[0].doHurtTarget(world,leader)&&leader.getHealth()<hp,"actual nearby Husk melee must damage leader");
                ctx.assertTrue(!unit.calloutAnswer.sawRecently(true,remote[0].getId(),server.getTickCount()),"incoming leader damage must not fan out a remote attacker prior");
                phase[0]=2;mark[0]=tick.intValue();return false;
            }
            if(phase[0]==2){
                // first_principles_1104 C9（作者 11-07「首领挨打自动呼救」）：首领挨打会喊，这名驻扎、闲着的兵会应呼救跑过去、看见后经 CALLOUT 取它；
                // 本段只守「看不见的远处攻击者不进首领先验（LEADER）」
                if(unit.target==remote[0])ctx.assertTrue(unit.targeting.lastAcquiredSource()!=SimpleTargetPolicy.Source.LEADER,"later visible acquisition must not claim incoming leader prior");
                if(tick-mark[0]<20)return false;
                remote[0].discard();local[0]=dummy(ctx,actor.position().add(0,0,6));phase[0]=3;mark[0]=tick.intValue();return false;
            }
            if(phase[0]==3){
                ctx.assertTrue(unit.target!=remote[0],"removed remote attacker must be released");
                if(unit.target!=local[0]){ctx.assertTrue(tick-mark[0]<100,"ordinary nearest acquisition must still work after leader damage");return false;}
                ctx.assertTrue(unit.targeting.lastAcquiredSource()==SimpleTargetPolicy.Source.NEAREST,"local enemy uses ordinary source, not incoming leader prior");
                local[0].discard();remote[0].discard();removeScreen(ctx,wall);phase[0]=4;mark[0]=tick.intValue();return false;
            }
            if(phase[0]==4){
                if(unit.target!=null){ctx.assertTrue(tick-mark[0]<40,"removed enemy must be released before leader attack test");return false;}
                var at=actor.position();var lead=at.add(6,0,2);
                leader.teleportTo(world,lead.x,lead.y,lead.z,Set.of(),90,0,false);
                // Friendly actual attack must not generate a leader prior. Only this fixture entity joins the existing owner team.
                var cow=ctx.spawn(EntityType.COW,ctx.relativeVec(lead.add(0,0,1.5)));cow.setNoAi(true);cow.setSilent(true);friend[0]=cow;
                var team=actor.getTeam();ctx.assertTrue(team!=null&&leader.isAlliedTo(actor),"real owner team is required for friendly negative control");
                server.getScoreboard().addPlayerToTeam(cow.getScoreboardName(),team);
                ctx.assertTrue(leader.isAlliedTo(cow)&&!CalloutAnswer.enemyOf(actor,cow),"friendly fixture must actually be illegal to target");
                strike(ctx,leader,cow,false);
                ctx.assertTrue(!unit.calloutAnswer.sawRecently(false,cow.getId(),server.getTickCount()),"friendly leader strike cannot produce a target event");
                server.getScoreboard().removePlayerFromTeam(cow.getScoreboardName(),team);cow.discard();phase[0]=5;mark[0]=tick.intValue();return false;
            }
            if(phase[0]==5){
                if(tick-mark[0]<22)return false; // Actual sword cooldown and any friendly damage iframe settle.
                var at=actor.position();var lead=at.add(6,0,2);
                leader.teleportTo(world,lead.x,lead.y,lead.z,Set.of(),90,0,false);
                a[0]=dummy(ctx,at.add(6,0,0));screen(ctx,at,a[0].position(),wall);
                ctx.assertTrue(actor.hasLineOfSight(leader)&&!actor.hasLineOfSight(a[0])&&CalloutAnswer.enemyOf(actor,a[0]),"actual witnessed leader attack can still have a wall-hidden legal enemy");
                ctx.assertTrue(unit.target==null,"leader acquisition starts with no retained target");strike(ctx,leader,a[0],true);
                ctx.assertTrue(unit.calloutAnswer.sawRecently(false,a[0].getId(),server.getTickCount()),"real leader hit must produce the observed active-attack event");
                phase[0]=6;mark[0]=tick.intValue();return false;
            }
            if(phase[0]==6){
                ctx.assertTrue(unit.target!=a[0]&&!actor.hasLineOfSight(a[0]),"leader event does not grant sight through the wall");
                if(tick-mark[0]<12)return false;
                removeScreen(ctx,wall);ctx.assertTrue(actor.hasLineOfSight(a[0]),"actual wall removal must expose A");phase[0]=7;mark[0]=tick.intValue();return false;
            }
            if(phase[0]==7){
                if(unit.target!=a[0]){ctx.assertTrue(tick-mark[0]<60,"visible legal leader target was not adopted");return false;}
                ctx.assertTrue(unit.targeting.lastAcquiredSource()==SimpleTargetPolicy.Source.LEADER,"no-target bot must adopt A through active leader attack source");
                acquired[0]=unit.targeting.lastAcquiredTick();b[0]=dummy(ctx,leader.position().add(1.5,0,0));strike(ctx,leader,b[0],true);
                ctx.assertTrue(unit.calloutAnswer.sawRecently(false,b[0].getId(),server.getTickCount()),"new actual leader hit B must be recorded");phase[0]=8;mark[0]=tick.intValue();return false;
            }
            ctx.assertTrue(unit.target==a[0]&&unit.targeting.source()==SimpleTargetPolicy.Source.RETAINED,"valid previous A must beat new leader attack B");
            ctx.assertTrue(unit.targeting.lastAcquiredTick()==acquired[0],"retaining A cannot fabricate another acquisition time");
            if(tick-mark[0]>=12){
                SoldierGameTests.log("AC-SIMPLE-LEADER actualMelee=true incomingRemoteInjected=false nearestStillWorks=true friendlyRejected=true wallGate=true adoptedSource=LEADER retainedOverNewLeader=true");
                a[0].discard();b[0].discard();return true;
            }
            return false;
        });
    }
}
