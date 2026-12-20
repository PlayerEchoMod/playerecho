package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.unit.UnitFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.core.Notice;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.perception.Visibility;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import java.util.*;

/** Executes the real prepare-time command-discovery entry against native world perception. No visibility boolean substitute. */
public class AttackDiscoveryGameTests {
    enum Case { TRACKING, INVISIBLE, ENGAGING }
    @GameTest(environment="fakesoldiers-gametest:ac_attack_tracking",structure="fakesoldiers-gametest:arena_escape",maxTicks=160)
    public void explicitUuidCannotDiscoverOutsideActualTrackingAndViewRange(GameTestHelper c){run(c,Case.TRACKING);}
    @GameTest(environment="fakesoldiers-gametest:ac_attack_invisible",structure="fakesoldiers-gametest:arena_escape",maxTicks=160)
    public void explicitUuidCannotDiscoverAnUndetectableInvisibleBody(GameTestHelper c){run(c,Case.INVISIBLE);}
    @GameTest(environment="fakesoldiers-gametest:ac_attack_engaging",structure="fakesoldiers-gametest:arena_escape",maxTicks=160)
    public void engagementKeepsLastSeenPositionUntilReacquired(GameTestHelper c){run(c,Case.ENGAGING);}
    static void run(GameTestHelper ctx,Case kind){
        var server=ctx.getLevel().getServer();int savedView=server.getPlayerList().getViewDistance();
        int[] phase={0};String[] name={null};net.minecraft.world.entity.monster.zombie.Husk[] enemy={null};var chunks=new HashSet<ChunkPos>();
        Runnable cleanup=()->{if(enemy[0]!=null)enemy[0].discard();server.getPlayerList().setViewDistance(savedView);for(var c:chunks)ctx.getLevel().setChunkForced(c.x,c.z,false);};
        LeaderPanelGameTests.run(ctx,"gt_atk_"+kind.name().toLowerCase(Locale.ROOT),(leader,tick)->{
            try{
                ctx.assertTrue(tick<120,"actual discovery fixture did not reach its preconditions phase="+phase[0]);
                if(phase[0]==0){
                    server.getPlayerList().setViewDistance(2);
                    for(int x=0;x<224;x++)for(int z=0;z<224;z++){
                        var at=ctx.absolutePos(new BlockPos(x,0,z));var c=new ChunkPos(at);if(chunks.add(c))ctx.getLevel().setChunkForced(c.x,c.z,true);
                        ctx.getLevel().getChunk(at);ctx.getLevel().setBlock(at,net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(),3);
                    }
                    var at=ctx.absoluteVec(new net.minecraft.world.phys.Vec3(110.5,1,110.5));var lead=ctx.absoluteVec(new net.minecraft.world.phys.Vec3(110.5,1,100.5));leader.teleportTo(ctx.getLevel(),lead.x,lead.y,lead.z,Set.of(),0,0,false);
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),at,0,TroopFixture.SOLDIER,leader.getUUID(),false,Squad.POOL_SOLDIER),"actual soldier for discovery boundary");
                    name[0]=BotSpawning.lastSpawned;phase[0]=1;return false;
                }
                var u=NullArmy.units().get(name[0]);var actor=u==null?null:server.getPlayerList().getPlayer(u.id);if(actor==null||actor.tickCount<6)return false;
                long now=server.getTickCount();
                if(phase[0]==1){
                    // Match the real far-target stagger; a skipped probe must never make a negative test vacuous.
                    if(((now+actor.getId())&3)!=0)return false;
                    double yaw=Math.toRadians(actor.getYRot()),distance=kind==Case.TRACKING?64:8;
                    var at=actor.position().add(-Math.sin(yaw)*distance,0,Math.cos(yaw)*distance);
                    enemy[0]=LeaderOrderGameTests.calm(ctx,EntityType.HUSK,ctx.relativeVec(at));
                    for(var slot:EquipmentSlot.values())enemy[0].setItemSlot(slot,ItemStack.EMPTY);
                    enemy[0].getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(1024);enemy[0].setHealth(1024);
                    if(kind==Case.INVISIBLE)enemy[0].setInvisible(true);
                    ctx.assertTrue(screen(actor,enemy[0],u)&&actor.hasLineOfSight(enemy[0]),String.format(Locale.ROOT,"negative and positive controls must really have on-screen geometric LOS: screen=%b canSee=%b yaw=%.1f pitch=%.1f fov=%.1f/%.1f enemy=%s actor=%s",
                            screen(actor,enemy[0],u),actor.hasLineOfSight(enemy[0]),actor.getYRot(),actor.getXRot(),u.noticeFov,u.noticeFovV,ctx.relativeVec(enemy[0].position()),ctx.relativeVec(actor.position())));
                    ctx.assertTrue(actor.distanceTo(enemy[0])<=128,"old ATTACK_SIGHT cap must actually admit this native target");
                    if(kind==Case.TRACKING)ctx.assertTrue(!Visibility.inRange(actor,enemy[0]),"native server view/tracking cap must really exclude the named UUID");
                    if(kind==Case.INVISIBLE)ctx.assertTrue(Visibility.hidden(actor,enemy[0])&&!Visibility.detectable(actor,enemy[0]),"actual unarmored invisible body must be undetectable");
                    if(kind==Case.ENGAGING)ctx.assertTrue(Visibility.detectable(actor,enemy[0]),"legitimate tracking control must have real detectable body evidence");
                    var reply=LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),LeaderDispatcher.Action.of("null","order","attack",enemy[0].getStringUUID()).at("0s"));ctx.assertTrue(reply.ok(),"actual UUID command must commit before discovery: "+reply.text());
                    var army=LeaderArmy.nul();int pool=TroopFixture.pool(TroopFixture.of(u));var temp=army.squads[pool].state.temp();ctx.assertTrue(temp!=null,"actual command creates persistent temporary task");
                    u.attackTick(actor,army,pool,temp,now);
                    ModLog.LOG.info("[attack-discovery-native] case={} tick={} screen={} detectable={} inRange={} LOS={} seen={} hunt={} distance={}",kind,now,screen(actor,enemy[0],u),Visibility.detectable(actor,enemy[0]),Visibility.inRange(actor,enemy[0]),actor.hasLineOfSight(enemy[0]),UnitFixtures.attackSeen(u),BrainProbe.of(u).legacy("command.hunt()",java.util.UUID.class),actor.distanceTo(enemy[0]));
                    if(kind!=Case.ENGAGING){
                        ctx.assertTrue(!UnitFixtures.attackSeen(u)&&BrainProbe.of(u).legacy("command.hunt()",java.util.UUID.class)==null,"explicit UUID cannot manufacture discovery beyond native detectable/tracking gates");cleanup.run();return true;
                    }
                    ctx.assertTrue(UnitFixtures.attackSeen(u)&&enemy[0].getUUID().equals(BrainProbe.of(u).legacy("command.hunt()",java.util.UUID.class)),"legitimate first on-screen evidence must authorize the original command");
                    phase[0]=2;return false;
                }
                // Wait for actual normal command hearing, so another prepare cannot clear this command's authorization.
                if(u.orderHeard==null||u.orderHeard.temp()==null||!u.orderHeard.temp().target().equals(enemy[0].getUUID())||!UnitFixtures.attackSeen(u)||!enemy[0].getUUID().equals(BrainProbe.of(u).legacy("command.hunt()",java.util.UUID.class)))return false;
                long lastSeen=BrainProbe.of(u).legacy("atkLastSeen",Long.class);
                var lastPos=BrainProbe.of(u).legacy("atkBase",net.minecraft.world.phys.Vec3.class);
                ctx.assertTrue(now-lastSeen<=1,"normal prepare must really be tracking this command before the off-screen probe");
                double yaw=Math.toRadians(actor.getYRot());
                // Target-only fixture relocation creates an actual off-screen body; this is not actor flight/motion evidence.
                enemy[0].snapTo(actor.position().add(Math.sin(yaw)*8,0,-Math.cos(yaw)*8));
                ctx.assertTrue(!screen(actor,enemy[0],u)&&Visibility.detectable(actor,enemy[0])&&actor.hasLineOfSight(enemy[0]),"existing engaging contract is tested with a real off-screen but detectable unobstructed body");
                var army=LeaderArmy.nul();int pool=TroopFixture.pool(TroopFixture.of(u));var temp=army.squads[pool].state.temp();
                u.attackTick(actor,army,pool,temp,now+1);
                ctx.assertTrue(UnitFixtures.attackSeen(u)&&enemy[0].getUUID().equals(BrainProbe.of(u).legacy("command.hunt()",java.util.UUID.class)),"brief loss of sight keeps the hunt active");
                ctx.assertTrue(BrainProbe.of(u).legacy("atkLastSeen",Long.class)==lastSeen&&lastPos.equals(BrainProbe.of(u).legacy("atkBase",net.minecraft.world.phys.Vec3.class)),"off-screen movement must not refresh the sighting or its position");
                enemy[0].snapTo(actor.position().add(-Math.sin(yaw)*5,0,Math.cos(yaw)*5));
                ctx.assertTrue(screen(actor,enemy[0],u)&&lastPos.distanceToSqr(enemy[0].position())>0.01,"target returns on screen at a different position");
                u.attackTick(actor,army,pool,temp,now+2);
                ctx.assertTrue(BrainProbe.of(u).legacy("atkLastSeen",Long.class)==now+2&&enemy[0].position().equals(BrainProbe.of(u).legacy("atkBase",net.minecraft.world.phys.Vec3.class)),"reacquisition refreshes both the sighting and position");
                cleanup.run();return true;
            }catch(RuntimeException failure){cleanup.run();throw failure;}
        });
    }
    static boolean screen(net.minecraft.server.level.ServerPlayer p,net.minecraft.world.entity.LivingEntity e,BotUnit u){
        var a=p.getEyePosition();var b=e.getEyePosition();return Notice.onScreen(new Vec3(a.x,a.y,a.z),p.getYRot(),p.getXRot(),new Vec3(b.x,b.y,b.z),u.noticeFov,u.noticeFovV);
    }
}
