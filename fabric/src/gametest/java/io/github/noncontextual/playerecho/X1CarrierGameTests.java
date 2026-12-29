package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.unit.Soldier;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.brain.Brain;
import io.github.noncontextual.playerecho.brain.BrainSystem;
import io.github.noncontextual.playerecho.brain.SkillClaims;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest;
import io.github.noncontextual.playerecho.brain.skill.mace.FlightContinuation;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * X1 第 4 步（design/x1_registry_n3.md §4 第 4 步、§8.4）：载体一次一个持有者、推进契约、大脑异常重建。作者 11-05 实机两例（日志 12:59:29 的
 * 「a flight already has an owner」、Revenant 等原地 8 分钟）的回归。AC-X1-6..8
 */
public class X1CarrierGameTests {
    /**
     * AC-X1-6：直飞逃生在飞时，把同一身体的跟随起飞强行接成续航持有者（实例 A 的反方向先占）——注册表门把逃生挂载关掉、直接再申请被拒，不抛；
     * 兵一直在名单与大脑里，落地，逃生最终放手
     */
    @GameTest(environment="fakesoldiers-gametest:ac_x1_6_carrier_claim", structure="fakesoldiers-gametest:arena_escape", maxTicks=1600)
    public void secondCarrierClaimIsRefusedAndTheUnitLands(GameTestHelper ctx) {
        int[] phase={0}, started={0}, forcedAt={-1}, stable={0};
        boolean[] gateChecked={false};
        net.minecraft.world.entity.monster.zombie.Husk[] enemy={null};
        var forced=new HashSet<ChunkPos>();
        Runnable cleanup=()->{if(enemy[0]!=null)enemy[0].discard();for(var chunk:forced)ctx.getLevel().setChunkForced(chunk.x,chunk.z,false);};
        LeaderPanelGameTests.run(ctx,"gt_x1_carrier",(leader,tick)->{
            try{
                var world=ctx.getLevel();var server=world.getServer();
                if(phase[0]==0){
                    if(tick<3)return false;
                    for(int x=0;x<224;x++)for(int z=0;z<224;z++){
                        var at=ctx.absolutePos(new BlockPos(x,0,z));var chunk=new ChunkPos(at);
                        if(forced.add(chunk))world.setChunkForced(chunk.x,chunk.z,true);
                        world.getChunk(at);world.setBlock(at,Blocks.STONE.defaultBlockState(),3);
                    }
                    var near=ctx.absoluteVec(new Vec3(110.5,1,120.5));
                    leader.teleportTo(world,near.x,near.y,near.z,Set.of(),0,0,false);
                    ctx.assertTrue(GtFixtures.troop(world,ctx.absoluteVec(new Vec3(110.5,1,130.5)),0,
                            TroopFixture.SOLDIER,leader.getUUID(),false),"spawn an ordinary soldier (direct flight escape is weapon-independent)");
                    phase[0]=1;return false;
                }
                var unit=unit(leader);if(unit==null)return false;var actor=server.getPlayerList().getPlayer(unit.id);if(actor==null||actor.tickCount<3)return false;
                if(phase[0]>=3)ctx.assertTrue(registered(unit),"the unit stays in the army and in BrainSystem (no host.fail after a refused carrier claim)");
                if(phase[0]==1){
                    actor.getInventory().clearContent();actor.setItemSlot(EquipmentSlot.CHEST,new ItemStack(Items.NETHERITE_CHESTPLATE));
                    actor.getInventory().setItem(2,new ItemStack(Items.ELYTRA));actor.getInventory().setItem(3,new ItemStack(Items.FIREWORK_ROCKET,64));
                    actor.setItemSlot(EquipmentSlot.OFFHAND,new ItemStack(Items.TOTEM_OF_UNDYING));
                    var h=unit.habits.profile();
                    for(String atom:new String[]{"glide","firework","quickSwap","armorSwap"})h.override("tier."+atom,3);
                    h.override("tier.maceSmash",0);h.override("idle.style","stand");h.override("airEscape.glide",1);h.override("airEat.glide",1);
                    double yaw=Math.toRadians(actor.getYRot());
                    enemy[0]=LeaderOrderGameTests.calm(ctx,net.minecraft.world.entity.EntityType.HUSK,ctx.relativeVec(actor.position().add(-Math.sin(yaw)*4,0,Math.cos(yaw)*4)));
                    enemy[0].getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(1024);enemy[0].setHealth(1024);
                    enemy[0].getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                    phase[0]=2;return false;
                }
                var pack=BrainProbe.of(unit).legacy("shadow.mace",MacePack.class);
                var continuation=BrainProbe.of(unit).legacy("shadow.mace.continuation",FlightContinuation.class);
                if(phase[0]==2){
                    ctx.assertTrue(tick<240,"fixture must discover the visible threat before low health");
                    var visible=BrainProbe.of(unit).legacy("shadow.snap.target()",io.github.noncontextual.playerecho.brain.core.Snapshot.EnemyView.class);if(unit.target!=enemy[0]||visible==null||!visible.visible)return false;
                    actor.getInventory().setItem(4,new ItemStack(Items.GOLDEN_APPLE,4));actor.setHealth(6);
                    started[0]=tick;phase[0]=3;return false;
                }
                if(phase[0]==3){
                    ctx.assertTrue(tick-started[0]<400,"direct flight escape did not get airborne");
                    if(!pack.escape.busy()||!actor.isFallFlying())return false;
                    // 跟随起飞（真实挂载的 run）申请同一身体的载体：逃生的续航还没开始就接上，已开始则被拒
                    SkillRun liftRun=run(unit,pack.lift);
                    if(liftRun==null)return false;
                    var ctxRun=new SkillContext(pack.snap,null,null,unit.habits.profile(),Purpose.ESCAPE,Rng.seeded(1),0,unit.atomFails);
                    boolean already=continuation.active();
                    boolean took=continuation.begin(liftRun,ctxRun,FlightContinuation.Source.FOLLOW,pack.snap.tick,pack.snap.tick+300,new FireworkRequest());
                    ctx.assertTrue(took!=already,"a free carrier is taken by the first claimant; a held one refuses the second (begin returned "+took+", already="+already+")");
                    // 不论谁先占着，任何剩下的直接再申请都返回 false、不抛
                    int before=continuation.refusals();
                    var foreign=new SkillRun(pack.escape,Purpose.ESCAPE,io.github.noncontextual.playerecho.brain.core.Band.ESCAPE,99,pack.snap.tick,null);
                    ctx.assertFalse(continuation.begin(foreign,ctxRun,FlightContinuation.Source.DIRECT,pack.snap.tick,pack.snap.tick+300,new FireworkRequest()),
                            "the second claimant is refused, not thrown");
                    ctx.assertTrue(continuation.refusals()==before+1,"refusal counted");
                    forcedAt[0]=tick;phase[0]=4;return false;
                }
                // 注册表门：跟随续航持有载体时，逃生挂载（always = 续航归属）关着，直飞逃生走不到再申请那一步
                if(continuation.from(FlightContinuation.Source.FOLLOW)&&!gateChecked[0]){
                    var gates=BrainProbe.of(unit).legacy("shadow.gates()",io.github.noncontextual.playerecho.brain.SkillGates.class);
                    ctx.assertFalse(gates.peek(SkillClaims.of("escape")),"the escape mount is closed while a FOLLOW flight holds the carrier");
                    gateChecked[0]=true;
                }
                ctx.assertTrue(actor.isAlive(),"the body survives the refused claim");
                boolean done=actor.onGround()&&!actor.isFallFlying()&&!continuation.active()&&!pack.escape.busy()&&!pack.lift.active();
                stable[0]=done?stable[0]+1:0;
                if((tick-forcedAt[0])%20==0)ModLog.LOG.info("[x1-carrier] t={} pos={} glide={} ground={} cont={} follow={} escape={} lift={} refusals={} stalls(lift/escape)={}/{}",
                        tick-forcedAt[0],ctx.relativeVec(actor.position()),actor.isFallFlying(),actor.onGround(),continuation.active(),continuation.from(FlightContinuation.Source.FOLLOW),
                        pack.escape.busy(),pack.lift.active(),continuation.refusals(),BrainProbe.of(unit).stalls("lift"),BrainProbe.of(unit).stalls("escape"));
                if(stable[0]>=20){cleanup.run();return true;}
                ctx.assertTrue(tick-forcedAt[0]<1000,"unit did not land and release the carrier after the refused claim");
                return false;
            }catch(RuntimeException failed){cleanup.run();throw failed;}
        });
    }

    /**
     * AC-X1-7：跟随续航持有载体、身体悬在空中不动（不着地、不滑翔：实例 B 的墙上卡住，用无重力造这个几何）→ 推进契约 60 tick 判卡死，[stall]、
     * 续航放下；恢复重力后兵落地并按跟随命令走回首领身边
     */
    @GameTest(environment="fakesoldiers-gametest:ac_x1_7_stall", structure="fakesoldiers-gametest:arena_open", maxTicks=900)
    public void stalledCarrierHolderIsForceEndedAndTheUnitRegroups(GameTestHelper ctx) {
        int[] phase={0}, began={-1}, stalledAt={-1}, base={0};
        Vec3[] stallPos={null};
        UUID[] actorId={null};
        Runnable cleanup=()->{var p=actorId[0]==null?null:ctx.getLevel().getServer().getPlayerList().getPlayer(actorId[0]);if(p!=null)p.setNoGravity(false);};
        LeaderPanelGameTests.run(ctx,"gt_x1_stall",(leader,tick)->{
            try{
                var world=ctx.getLevel();var server=world.getServer();
                if(phase[0]==0){
                    if(tick<3)return false;
                    floor(ctx,40);
                    var follow=LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),LeaderDispatcher.Action.of("null","order","follow").at("all"));
                    ctx.assertTrue(follow.ok(),"FOLLOW accepted: "+follow.text());
                    ctx.assertTrue(GtFixtures.troop(world,ctx.absoluteVec(new Vec3(22.5,1,10.5)),0,
                            TroopFixture.SOLDIER,leader.getUUID(),false),"spawn soldier");
                    phase[0]=1;return false;
                }
                var unit=unit(leader);if(unit==null)return false;var actor=server.getPlayerList().getPlayer(unit.id);if(actor==null||actor.tickCount<10)return false;
                ctx.assertTrue(registered(unit),"the unit stays registered");
                var pack=BrainProbe.of(unit).legacy("shadow.mace",MacePack.class);var continuation=BrainProbe.of(unit).legacy("shadow.mace.continuation",FlightContinuation.class);var gates=BrainProbe.of(unit).legacy("shadow.gates()",io.github.noncontextual.playerecho.brain.SkillGates.class);
                if(phase[0]==1){
                    actorId[0]=actor.getUUID();
                    unit.habits.profile().override("idle.style","stand");
                    var at=ctx.absoluteVec(new Vec3(22.5,4.2,10.5));
                    actor.setNoGravity(true);actor.teleportTo(world,at.x,at.y,at.z,Set.of(),0,0,false);actor.setDeltaMovement(Vec3.ZERO);
                    base[0]=gates.stalls("lift");phase[0]=2;return false;
                }
                // 无重力下没有竖直位移，原版不重算着地标记，传送前的「着地」会一直留着，兵就在半空里走着跟随（夹具造不出「悬空不动」）：每 tick 清掉
                if(phase[0]==2||phase[0]==3)actor.setOnGround(false);
                if(phase[0]==2){
                    actor.setDeltaMovement(Vec3.ZERO);
                    SkillRun liftRun=run(unit,pack.lift);
                    ctx.assertTrue(tick<400,"fixture never got an airborne snapshot and a lift run: ground="+actor.onGround()+" snap="+(pack.snap==null?"null":"ground="+pack.snap.self.onGround+" tick="+pack.snap.tick)
                            +" liftRun="+(liftRun!=null)+" registered="+BrainSystem.registered(unit.id)+" pos="+ctx.relativeVec(actor.position())+" noGravity="+actor.isNoGravity()+" why="+BrainSystem.why(unit.id));
                    if(actor.onGround()||pack.snap==null||pack.snap.self.onGround)return false;
                    if(liftRun==null)return false;
                    var c=new SkillContext(pack.snap,null,null,unit.habits.profile(),Purpose.ESCAPE,Rng.seeded(1),0,unit.atomFails);
                    // 期限放远：要证明的是推进契约放下持有者，不是期限
                    ctx.assertTrue(continuation.begin(liftRun,c,FlightContinuation.Source.FOLLOW,pack.snap.tick,pack.snap.tick+600,new FireworkRequest()),"carrier free before the forced hold");
                    began[0]=tick;phase[0]=3;return false;
                }
                if(phase[0]==3){
                    if(gates.stalls("lift")>base[0]){
                        stalledAt[0]=tick;stallPos[0]=actor.position();
                        var last=gates.stallLog().get(gates.stallLog().size()-1);
                        ctx.assertTrue(last.resources().contains(Skill.Resource.CARRIER)&&last.resources().contains(Skill.Resource.LEGS),"stall names the held body resources: "+last);
                        ctx.assertFalse(continuation.from(FlightContinuation.Source.FOLLOW),"forceEnd released the FOLLOW flight");
                        ctx.assertTrue(tick-began[0]<=100,"[stall] within ~5 s, was "+(tick-began[0]));
                        actor.setNoGravity(false);phase[0]=4;return false;
                    }
                    ctx.assertTrue(tick-began[0]<=100,"no [stall] within 100 ticks of an unmoving carrier holder (lift="+pack.lift.active()+" cont="+continuation.active()+")");
                    return false;
                }
                double moved=Math.hypot(actor.getX()-stallPos[0].x,actor.getZ()-stallPos[0].z);
                if((tick-stalledAt[0])%20==0)ModLog.LOG.info("[x1-stall] t={} pos={} ground={} moved={} lift={} cont={} moveBy={} why={}",tick-stalledAt[0],ctx.relativeVec(actor.position()),
                        actor.onGround(),moved,pack.lift.active(),continuation.active(),BotInput.of(actor).moveBy,BrainSystem.why(unit.id));
                if(actor.onGround()&&moved>=2&&!pack.lift.active()){cleanup.run();return true;}
                ctx.assertTrue(tick-stalledAt[0]<200,"unit did not resume follow movement within 10 s of the stall");
                return false;
            }catch(RuntimeException failed){cleanup.run();throw failed;}
        });
    }

    /** AC-X1-8：技能抛一次异常 → 宿主重建大脑（同一身体、同一命令），兵仍在 BrainSystem、继续跟随 */
    @GameTest(environment="fakesoldiers-gametest:ac_x1_8_rebuild", structure="fakesoldiers-gametest:arena_open", maxTicks=800)
    public void skillExceptionRebuildsTheBrainAndTheUnitKeepsFollowing(GameTestHelper ctx) {
        int[] phase={0}, faultAt={-1}, fired={0};
        Object[] oldHost={null};
        Vec3[] dest={null};
        Runnable cleanup=()->Brain.faultHook=null;
        LeaderPanelGameTests.run(ctx,"gt_x1_rebuild",(leader,tick)->{
            try{
                var world=ctx.getLevel();var server=world.getServer();
                if(phase[0]==0){
                    if(tick<3)return false;
                    floor(ctx,40);
                    var follow=LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),LeaderDispatcher.Action.of("null","order","follow").at("all"));
                    ctx.assertTrue(follow.ok(),"FOLLOW accepted: "+follow.text());
                    ctx.assertTrue(GtFixtures.troop(world,ctx.absoluteVec(new Vec3(14.5,1,10.5)),0,
                            TroopFixture.SOLDIER,leader.getUUID(),false),"spawn soldier");
                    phase[0]=1;return false;
                }
                var unit=unit(leader);if(unit==null)return false;var actor=server.getPlayerList().getPlayer(unit.id);if(actor==null||actor.tickCount<20)return false;
                if(phase[0]==1){
                    unit.habits.profile().override("idle.style","stand");
                    var host=BrainProbe.of(unit).legacy("shadow",Soldier.class);oldHost[0]=host;
                    Brain.faultHook=(h,id)->h==host&&java.util.Arrays.asList("follow","wander","stand").contains(id)&&fired[0]++==0;
                    faultAt[0]=tick;phase[0]=2;return false;
                }
                ctx.assertTrue(registered(unit),"one exception does not unregister the unit");
                if(phase[0]==2){
                    ctx.assertTrue(tick-faultAt[0]<40,"the fault hook never fired");
                    if(fired[0]==0||BrainProbe.of(unit).legacy("shadow",Soldier.class)==oldHost[0])return false;
                    ctx.assertTrue(fired[0]==1,"exactly one injected exception");
                    ctx.assertTrue(BrainSystem.hostName(unit.id)!=null,"a brain is still registered for the unit");
                    Brain.faultHook=null;
                    dest[0]=ctx.absoluteVec(new Vec3(30.5,1,30.5));
                    leader.teleportTo(world,dest[0].x,dest[0].y,dest[0].z,Set.of(),0,0,false);
                    faultAt[0]=tick;phase[0]=3;return false;
                }
                if(leader.distanceToSqr(dest[0])>.0001)leader.snapTo(dest[0]);
                double d=actor.position().distanceTo(leader.position());
                if((tick-faultAt[0])%20==0)ModLog.LOG.info("[x1-rebuild] t={} dist={} host={} why={}",tick-faultAt[0],d,BrainSystem.hostName(unit.id),BrainSystem.why(unit.id));
                if(d<6){cleanup.run();return true;}
                ctx.assertTrue(tick-faultAt[0]<500,"rebuilt brain did not follow the leader (dist "+d+")");
                return false;
            }catch(RuntimeException failed){cleanup.run();throw failed;}
        });
    }

    private static BotUnit unit(ServerPlayer leader) {
        return NullArmy.units().values().stream().filter(u->leader.getUUID().equals(u.owner)).findFirst().orElse(null);
    }

    private static boolean registered(BotUnit unit) {
        return NullArmy.units().containsValue(unit)&&BrainSystem.registered(unit.id);
    }

    /** 石头地板（y = 0）、上方清空 */
    private static void floor(GameTestHelper ctx, int size) {
        for(int x=0;x<size;x++)for(int z=0;z<size;z++){
            ctx.setBlock(new BlockPos(x,0,z),Blocks.STONE);
            for(int y=1;y<8;y++)ctx.setBlock(new BlockPos(x,y,z),Blocks.AIR);
        }
    }

    /** 大脑里挂着这个技能实例的那条 run（真实挂载的 run：技能据此认出自己） */
    @SuppressWarnings("unchecked")
    private static SkillRun run(BotUnit unit, io.github.noncontextual.playerecho.brain.skill.Skill skill) {
        if(!BrainSystem.registered(unit.id))return null;
        for(SkillRun r:(List<SkillRun>)BrainProbe.of(unit).legacy("brain.runs",List.class))if(r.skill.underlying()==skill)return r;
        return null;
    }
}
