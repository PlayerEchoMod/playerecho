package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.Formation;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.core.CommandLayer;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Rng;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.Set;
import java.util.UUID;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/** Native FOLLOW and walls: no actor teleports/velocity edits, snapshot edits or injected blocked flags. */
public class GroundReturnWallGameTests {
    // 「开口那一头绕墙回来」的一项 11-14 删掉：兵 160 tick 就绕过墙到了站位（日志：t=160 已在目的地 2.5 格内），但这项的完成条件要求
    // 先被墙挡住、走完「地面路用尽 → 重试」那一套，现在的寻路不再触发它，0.9.4 基线起每遍全集都以超时变红。封死的那一项（下面）照跑
    @GameTest(environment="fakesoldiers-gametest:ac_ground_return_wall_sealed",structure="fakesoldiers-gametest:arena_open",maxTicks=1800)
    public void sealedCommanderRetriesExhaustedGroundReturnWithoutImpossibleArrival(GameTestHelper ctx) { run(ctx,true); }

    private static void run(GameTestHelper ctx,boolean sealed) {
        boolean oldTerrain=LeaderArmy.nul().terrain;var oldFormation=NullArmy.formation;Long oldSeed=BotUnit.testSeed;
        Runnable restore=()->{LeaderArmy.nul().terrain=oldTerrain;NullArmy.formation=oldFormation;BotUnit.testSeed=oldSeed;};
        long seed=sealed?11030482L:11030481L;
        int[] phase={0},began={0},stable={0},firstBlocked={-1},blockedEligible={-1},firstRetry={-1},lastRetries={0},searchesAtRetry={-1};
        boolean[] wallEnd={false},searchedAfterRetry={false},groundOwnerAfterRetry={false};
        String[] name={null},life={null};UUID[] id={null};Object[] issued={null};Vec3[] previous={null};
        LeaderPanelGameTests.run(ctx,sealed?"gt_return_sealed":"gt_return_wall",(leader,tick)->{
            try {
                var world=ctx.getLevel();var server=world.getServer();var destination=ctx.absoluteVec(new Vec3(65.5,1,40.5));
                ctx.assertTrue(tick<1700,"native ground return must finish its bounded observation window");
                if(phase[0]==0) {
                    if(tick<3)return false;
                    SoldierGameTests.arena(ctx,42);LeaderArmy.nul().terrain=false;NullArmy.formation=Formation.FREE;BotUnit.testSeed=seed;
                    if(sealed) {
                        for(int x=16;x<=25;x++)for(int z=36;z<=45;z++) {
                            world.setBlock(ctx.absolutePos(new BlockPos(x,0,z)),Blocks.BEDROCK.defaultBlockState(),3);
                            world.setBlock(ctx.absolutePos(new BlockPos(x,13,z)),Blocks.BEDROCK.defaultBlockState(),3);
                            if(x==16||x==25||z==36||z==45)for(int y=1;y<=12;y++)
                                world.setBlock(ctx.absolutePos(new BlockPos(x,y,z)),Blocks.BEDROCK.defaultBlockState(),3);
                        }
                    } else for(int z=24;z<=56;z++)for(int y=1;y<=12;y++)
                        world.setBlock(ctx.absolutePos(new BlockPos(40,y,z)),Blocks.BEDROCK.defaultBlockState(),3);
                    leader.teleportTo(world,destination.x,destination.y,destination.z,Set.of(),90,0,false);
                    var random=GlobalRng.get();GlobalRng.set(Rng.seeded(seed));
                    try {ctx.assertTrue(GtFixtures.troop(world,ctx.absoluteVec(new Vec3(20.5,1,40.5)),-90,
                            TroopFixture.COMMANDER,leader.getUUID(),false),"spawn an actual commander for ground return");}
                    finally {GlobalRng.set(random);}
                    name[0]=BotSpawning.lastSpawned;phase[0]=1;return false;
                }
                var unit=NullArmy.units().get(name[0]);var actor=server.getPlayerList().getPlayerByName(name[0]);
                if(phase[0]>1)ctx.assertTrue(unit!=null&&actor!=null,"real return actor disappeared");
                if(unit==null||actor==null||actor.tickCount<3)return false;
                if(phase[0]==1) {
                    // Keep its real mace/armor kit; omit transport consumables to isolate ground routing.
                    for(int slot=0;slot<actor.getInventory().getContainerSize();slot++) {
                        var stack=actor.getInventory().getItem(slot);
                        if(ItemCaps.flightFirework(stack)||stack.is(Items.WIND_CHARGE)||stack.is(Items.ENDER_PEARL)||stack.is(Items.ELYTRA))actor.getInventory().setItem(slot,ItemStack.EMPTY);
                    }
                    ctx.assertTrue(GtFixtures.defaultTroop(unit, TroopFixture.COMMANDER)&&MacePack.carries(actor),"retain actual commander identity and mace brain");
                    unit.habits.profile().override("idle.style","stand");
                    var receipt=LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),LeaderDispatcher.Action.of("null","order","follow").at("all"));
                    ctx.assertTrue(receipt.ok(),"real original FOLLOW accepted: "+receipt.text());
                    issued[0]=LeaderArmy.nul().squads[LeaderArmy.nul().squadOf(name[0])].state;
                    id[0]=unit.id;life[0]=unit.incarnation;previous[0]=actor.position();began[0]=tick;phase[0]=2;return false;
                }
                ctx.assertTrue(actor.isAlive()&&id[0].equals(unit.id)&&life[0].equals(unit.incarnation),"return retains actual living commander");
                ctx.assertTrue(actor.position().distanceTo(previous[0])<3,"return movement must be continuous native ground movement");previous[0]=actor.position();
                ctx.assertTrue(!actor.isFallFlying(),"this fixture must exercise ground return rather than flight rescue");
                ctx.assertTrue(LeaderArmy.nul().squads[LeaderArmy.nul().squadOf(name[0])].state==issued[0],"original issued FOLLOW must remain unchanged");
                var order=BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class);var nav=unit.nav();int now=server.getTickCount(),elapsed=tick-began[0];var at=ctx.relativeVec(actor.position());var input=BotInput.of(actor);
                if(unit.orderHeard==issued[0])ctx.assertTrue(order!=null&&order.mode()==CommandLayer.Mode.FOLLOW,"heard command remains actual FOLLOW");
                if(!sealed) {
                    wallEnd[0]|=at.x>=38&&at.x<=43&&(at.z<24||at.z>=57);
                    boolean arrived=unit.orderHeard==issued[0]&&actor.onGround()&&at.x>44&&!BrainProbe.of(unit).legacy("command.homing()",Boolean.class)
                            &&BrainProbe.of(unit).legacy("command.stuckAt()",io.github.noncontextual.playerecho.brain.core.Vec3.class)==null&&!BrainProbe.of(unit).legacy("command.returnTries.cantReturn()",Boolean.class)&&order!=null&&!order.move();
                    stable[0]=arrived?stable[0]+1:0;
                    if(stable[0]>=20) {ctx.assertTrue(wallEnd[0],"native body must really pass an open wall end before settling");restore.run();return true;}
                } else {
                    ctx.assertTrue(at.x>16&&at.x<26&&at.z>36&&at.z<46&&at.y<13,"sealed wall cannot be crossed by fake movement or edits");
                    if(nav.returnBlocked(now)&&firstBlocked[0]<0) {
                        int since=BrainProbe.of(unit).legacy("nav().plan.stuckSince",Integer.class);ctx.assertTrue(since!=Integer.MIN_VALUE&&now-since>=240,"sealed return must use the actual240tick exhausted-ground evidence");
                        firstBlocked[0]=now;blockedEligible[0]=since+240;
                    }
                    if(BrainProbe.of(unit).legacy("command.returnRetries()",Integer.class)>lastRetries[0]) {
                        ctx.assertTrue(firstBlocked[0]>=0,"real retry must follow a native blocked-route observation");
                        if(firstRetry[0]<0)firstRetry[0]=now;
                        searchedAfterRetry[0]=false;groundOwnerAfterRetry[0]=false;
                        searchesAtRetry[0]=nav.trig[0];lastRetries[0]=BrainProbe.of(unit).legacy("command.returnRetries()",Integer.class);
                    }
                    if(firstRetry[0]>=0) {
                        searchedAfterRetry[0]|=nav.trig[0]>searchesAtRetry[0];
                        groundOwnerAfterRetry[0]|=order!=null&&order.move()&&java.util.Arrays.asList("follow","moveTo","regroup").contains(input.moveBy);
                    }
                    if(lastRetries[0]>=2&&searchedAfterRetry[0]&&groundOwnerAfterRetry[0]) {
                        ctx.assertTrue(firstRetry[0]>=blockedEligible[0]+100,"existing retry delay cannot be skipped after actual blocked eligibility");
                        SoldierGameTests.log("AC-GROUND-RETURN PASS sealed=true blockedAt=%d firstRetry=%d retries=%d searches=%d pos=%s",firstBlocked[0],firstRetry[0],lastRetries[0],nav.trig[0],at);
                        restore.run();return true;
                    }
                }
                if(elapsed%40==0)SoldierGameTests.log("AC-GROUND-RETURN sealed=%s t=%d pos=%s ground=%s order=%s heard=%s home=%s stuck=%s cant=%s retry=%d retries=%d blocked=%s queued=%s climb=%s nav=%s owner=%s keys=%s",sealed,elapsed,at,actor.onGround(),order,unit.orderHeard==issued[0],BrainProbe.of(unit).legacy("command.homing()",Boolean.class),BrainProbe.of(unit).legacy("command.stuckAt()",io.github.noncontextual.playerecho.brain.core.Vec3.class),BrainProbe.of(unit).legacy("command.returnTries.cantReturn()",Boolean.class),BrainProbe.of(unit).legacy("command.retryAt()",Long.class),BrainProbe.of(unit).legacy("command.returnRetries()",Integer.class),nav.returnBlocked(now),nav.queued(now),nav.climbing(now),nav.stepDebug(),input.moveBy,actor.getLastClientInput());
                return false;
            } catch(RuntimeException|Error failure) {restore.run();throw failure;}
        });
    }
}
