package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.unit.UnitFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.deploy.GlideCall;
import io.github.noncontextual.playerecho.unit.ElytraNet;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.brain.mech.StandingSite;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.dev.DescendLog;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.skill.mace.FlightContinuation;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Rng;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.stats.Stats;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.*;

/** Real terrain/menu/HEAD acceptance. Snapshot flags, actor velocity, glide state and actor position are never manufactured. */
public class ContinuationVoidGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_continuation_air_void",structure="fakesoldiers-gametest:arena_escape",maxTicks=2400)
    public void airContinuationSurvivesRejectedMenuThenRealVoidReceiverAndSecondEscape(GameTestHelper c){run(c,true);}
    @GameTest(environment="fakesoldiers-gametest:ac_continuation_direct_void",structure="fakesoldiers-gametest:arena_escape",maxTicks=2400)
    public void directContinuationSurvivesRejectedMenuThenRealVoidReceiverAndSecondEscape(GameTestHelper c){run(c,false);}
    @GameTest(environment="fakesoldiers-gametest:ac_continuation_direct_selected_safe_landing",structure="fakesoldiers-gametest:arena_escape",maxTicks=2400)
    public void directContinuationAcceptsSelectedSafeLandingThenCurrentFollowAndSecondEscape(GameTestHelper c){run(c,false,true);}
    @GameTest(environment="fakesoldiers-gametest:ac_continuation_air_selected_safe_landing",structure="fakesoldiers-gametest:arena_escape",maxTicks=2400)
    public void airContinuationAcceptsSelectedSafeLandingThenCurrentFollowAndSecondEscape(GameTestHelper c){run(c,true,true);}
    private static void run(GameTestHelper ctx,boolean combat){
        run(ctx,combat,false);
    }
    private static void run(GameTestHelper ctx,boolean combat,boolean safeReturn){
        Long oldSeed=BotUnit.testSeed;
        int[] phase={0},began={0},menuAt={0},stable={0},secondPicks={0},foodBase={0};
        int[] rescueStable={0},rescueRocketBase={0};
        int[] secondRocketBase={0};
        CommandReceipt[] rescueFollow={null},observationHold={null},suppliedFollow={null};
        io.github.noncontextual.playerecho.brain.core.Vec3[] selectedFlightGround={null};
        Object[] selectedFlightEpisode={null};
        long[] acceptedScanAt={-1},lastActiveScanAt={-1};
        Vec3[] acceptedScanPos={null},lastActiveScanPos={null};
        boolean[] glideScanHadSafe={false},activeScanVerified={false};
        net.minecraft.server.level.ServerPlayer[] trackedActor={null};
        UUID[] actorId={null};String[] life={null};Vec3[] previous={null};
        boolean[] previousAir={false},previousOwner={false},ateInAir={false},followed={false},enemyHidden={false};
        BlockPos[] hazardPlatform={null};
        ContinuationHeadProbe.Track[] trace={null};net.minecraft.world.entity.monster.zombie.Husk[] enemy={null};
        var chunks=new HashSet<ChunkPos>();
        // 整场跑在本测试自己的全局随机流上，收尾还回去（11-07 回归修复 C8）：原先只在出兵那一下换流、之后接着用套件里前面各项留下的流，
        // 前面任何一项多抽 / 少抽一次全局随机数（S2a 删旧换副手段就少了它的反应抽签）这一项后半段的抽值就变，套件里红、单跑绿
        Rng[] suiteRng={null};
        Runnable cleanup=()->{if(suiteRng[0]!=null){GlobalRng.set(suiteRng[0]);suiteRng[0]=null;}BotUnit.testSeed=oldSeed;AirEscapeSourceProbe.unit=null;io.github.noncontextual.playerecho.brain.mech.VoidLanding.VOID_LAND_SCAN=null;if(actorId[0]!=null)ContinuationHeadProbe.remove(actorId[0]);if(enemy[0]!=null)enemy[0].discard();for(var c:chunks)ctx.getLevel().setChunkForced(c.x,c.z,false);};
        LeaderPanelGameTests.run(ctx,combat?"gt_cont_air_void":safeReturn?"gt_cont_safe_return":"gt_cont_direct_void",(leader,tick)->{
            try{
                var world=ctx.getLevel();var server=world.getServer();var destination=ctx.absoluteVec(new Vec3(110.5,1,200.5));
                if(phase[0]==0){
                    if(tick<3)return false;
                    ctx.assertTrue(ctx.getRelativeBounds().contains(new Vec3(110.5,1,140.5))&&ctx.getRelativeBounds().contains(new Vec3(110.5,1,200.5)),"entire setup lies inside the declared escape structure");
                    for(int x=0;x<224;x++)for(int z=0;z<224;z++){
                        var at=ctx.absolutePos(new BlockPos(x,0,z));var c=new ChunkPos(at);if(chunks.add(c))world.setChunkForced(c.x,c.z,true);world.getChunk(at);world.setBlock(at,Blocks.STONE.defaultBlockState(),3);
                    }
                    leader.teleportTo(world,destination.x,destination.y,destination.z,Set.of(),180,0,false);
                    var reset=LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),LeaderDispatcher.Action.of("null","order","follow").at("all"));ctx.assertTrue(reset.ok(),"real initial FOLLOW accepted: "+reset.text());
                    // Both the UUID and birth seed feed the real habit draw; retain them for cross-batch replay.
                    BotUnit.testSeed=11030401L;
                    var random=GlobalRng.get();GlobalRng.set(Rng.seeded(11030401L+Long.getLong("fakesoldiers.seedSalt",0)));
                    try{
                        ctx.assertTrue(GtFixtures.troop(world,ctx.absoluteVec(new Vec3(110.5,1,140.5)),0,
                                combat?TroopFixture.COMMANDER:TroopFixture.SOLDIER,leader.getUUID(),false),"spawn real flight source");
                    }finally{GlobalRng.set(Rng.seeded(11030401L*31+(combat?1:safeReturn?2:3)+Long.getLong("fakesoldiers.seedSalt",0)));}
                    suiteRng[0]=random;
                    phase[0]=1;return false;
                }
                if(leader.distanceToSqr(destination)>.0001)leader.snapTo(destination);
                var original=trackedActor[0];
                if(original!=null && (!original.isAlive() || server.getPlayerList().getPlayer(actorId[0])!=original))
                    ctx.assertTrue(false,"original follower lost during phase "+phase[0]+" at fixture tick "+tick
                            +" uuid="+actorId[0]+" life="+life[0]+" hp="+original.getHealth()
                            +" removal="+original.getRemovalReason()+" pos="+original.position()+" platform="+hazardPlatform[0]);
                var unit=NullArmy.units().values().stream().filter(u->leader.getUUID().equals(u.owner)).findFirst().orElse(null);if(unit==null)return false;
                var actor=server.getPlayerList().getPlayer(unit.id);if(actor==null||actor.tickCount<3)return false;var pack=BrainProbe.of(unit).legacy("shadow.mace",MacePack.class);
                if(safeReturn&&phase[0]>=4&&phase[0]<=9&&BrainProbe.of(unit).legacy("shadow.descend.voidActive()",Boolean.class)){
                    var episode=BrainProbe.of(unit).legacy("shadow.descend.voidLandingEpisode",Object.class);
                    var actual=BrainProbe.of(unit).legacy("shadow.descend.voidGoal",io.github.noncontextual.playerecho.brain.core.Vec3.class);
                    if(selectedFlightEpisode[0]==null)selectedFlightEpisode[0]=episode;
                    if(episode==selectedFlightEpisode[0]&&actual!=null)selectedFlightGround[0]=actual;
                }
                if(tick%20==0)diagnose(ctx,combat,phase[0],tick,began[0],foodBase[0],ateInAir[0],stable[0],unit,actor,trace[0]);
                if(phase[0]==1){
                    SoldierGameTests.log("AC-CONTINUATION-IDENTITY combat=%s id=%s seed=%d salt=%d",combat,actor.getUUID(),unit.seedEpoch,Long.getLong("fakesoldiers.seedSalt",0));
                    AirEscapeSourceProbe.unit=unit;
                    io.github.noncontextual.playerecho.brain.mech.VoidLanding.VOID_LAND_SCAN=scan->{if(scan.player().equals(actor.getUUID())){
                        ModLog.LOG.info("[continuation-loaded-lands] combat={} {}",combat,scan);
                        if(BrainProbe.of(unit).legacy("shadow.descend.active()",Boolean.class)){
                            lastActiveScanAt[0]=scan.tick();lastActiveScanPos[0]=new Vec3(scan.pos().x(),scan.pos().y(),scan.pos().z());
                        }else if(scan.geometricBest()!=null)glideScanHadSafe[0]=true;
                    }};
                    actor.getInventory().clearContent();actor.setItemSlot(EquipmentSlot.CHEST,new ItemStack(Items.NETHERITE_CHESTPLATE));
                    actor.getInventory().setItem(2,new ItemStack(Items.ELYTRA));actor.getInventory().setItem(3,new ItemStack(Items.FIREWORK_ROCKET,64));
                    actor.setItemSlot(EquipmentSlot.OFFHAND,new ItemStack(Items.TOTEM_OF_UNDYING));
                    var h=unit.habits.profile();for(String atom:List.of("glide","firework","maceSmash","quickSwap","armorSwap","aim"))h.override("tier."+atom,3);
                    h.override("airEscape.glide",1);h.override("airEat.glide",1);h.override("travel.preferFlight",0);h.override("travel.windLaunch",0);h.override("idle.style","stand");
                    if(combat){
                        actor.getInventory().setItem(0,new ItemStack(Items.MACE));
                        for(String candidate:List.of("elytraDive","windJumpSmash:height","windJumpSmash:approach","windJumpSmash:moving","pearlWind:height","pearlWind:approach","lungeChase","windLunge:entry","elytraSpear","groundMelee","pursue"))h.overridePref("mace",candidate,candidate.equals("elytraDive")?1:candidate.equals("pursue")||candidate.equals("groundMelee")?1e-9:0);
                        h.override("dive.takeoff","ground");h.override("diveRedive.use",0);
                    }
                    enemy[0]=SoldierGameTests.dummy(ctx,new Vec3(110.5,1,combat?164.5:144.5));
                    enemy[0].getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(1024);enemy[0].setHealth(1024);
                    enemy[0].getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                    if(combat){
                        String canonical=NullArmy.units().entrySet().stream().filter(e->e.getValue()==unit&&e.getValue().id.equals(actor.getUUID()))
                                .map(Map.Entry::getKey).findFirst().orElseThrow();
                        ctx.assertTrue(LeaderArmy.nul().members.containsKey(canonical),"actual source UUID must resolve to a real canonical army member, not a default squad lookup");
                        int actualSquad=LeaderArmy.nul().squadOf(canonical);
                        var squad=LeaderArmy.nul().squads[actualSquad];
                        LeaderArmy.nul().attack(List.of(squad),enemy[0],server.getTickCount(), true);
                        ctx.assertTrue(squad.state.temp()!=null&&enemy[0].getUUID().equals(squad.state.temp().target()),"source flight requires the actual actor's committed attack order");
                    }
                    trackedActor[0]=actor;actorId[0]=actor.getUUID();life[0]=unit.incarnation;previous[0]=actor.position();began[0]=tick;phase[0]=2;return false;
                }
                ctx.assertTrue(actor.isAlive()&&actorId[0].equals(actor.getUUID())&&life[0].equals(unit.incarnation),"retain real actor life/identity through receiver and second episode");
                ctx.assertTrue(actor.position().distanceTo(previous[0])<6,"no actor teleport/velocity correction in scene");previous[0]=actor.position();
                if(safeReturn&&phase[0]>=4&&phase[0]<=9&&phase[0]!=6&&phase[0]!=7){
                    int used=actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET))-rescueRocketBase[0];
                    int left=java.util.stream.IntStream.range(0,36).map(i->actor.getInventory().getItem(i).is(Items.FIREWORK_ROCKET)?actor.getInventory().getItem(i).getCount():0).sum();
                    ctx.assertTrue(used<=1&&left<=1,"selected-safe rescue retains the original one-rocket budget before actual settled landing");
                }
                if(phase[0]==2){
                    if(combat&&(tick-began[0]==1||tick%20==0))diagnoseAttack(tick,unit,actor,enemy[0]);
                    ctx.assertTrue(tick-began[0]<500,"source must really start before escape setup");
                    if(pack.snap.target()==null||!pack.snap.target().visible||combat&&(!actor.isFallFlying()||!pack.slot.airRunning()))return false;
                    // Real inventory consumption supplies the health needed for the postescape flight; no status effects are injected.
                    foodBase[0]=actor.getStats().getValue(Stats.ITEM_USED.get(Items.ENCHANTED_GOLDEN_APPLE));
                    actor.getInventory().setItem(4,new ItemStack(Items.ENCHANTED_GOLDEN_APPLE,2));actor.setHealth(6);phase[0]=3;return false;
                }
                if(phase[0]==3){
                    // R3-1：每段等待都有期限，失败走 catch 收尾（超时不收尾，首领与靶子会留给后面的测试）
                    ctx.assertTrue(tick-began[0]<1950,"airborne apple must finish and the original source must hand over to AIR_ROUTE continuation: ateInAir="+ateInAir[0]+" gliding="+actor.isFallFlying());
                    int used=actor.getStats().getValue(Stats.ITEM_USED.get(Items.ENCHANTED_GOLDEN_APPLE))-foodBase[0];
                    boolean sourceOwner=combat?pack.slot.busy():pack.escape.busy();
                    if(used>0&&!ateInAir[0]){ctx.assertTrue(actor.isFallFlying()&&sourceOwner||previousAir[0]&&previousOwner[0],"native first enchanted apple must actually finish under the airborne source");ateInAir[0]=true;}
                    previousAir[0]=actor.isFallFlying();previousOwner[0]=sourceOwner;
                    var continuation=BrainProbe.of(unit).legacy("shadow.mace.continuation",FlightContinuation.class);
                    // R5-4：逃生结束（AirEscape DONE → 续飞以 AIR 来源接手）后敌人隐身且不出声：回血哪一 tick 结束都不会把空战拉回来，
                    // 等「AIR_ROUTE 无推进 ≥ 20 tick」的窗口不再依赖回血时长（原版烟花寿命自带随机，不受 testSeed）。
                    // R6-5 复验（11-06 AI 助手定）：同一写法补到两个 void 变体（直飞来源：续飞以 DIRECT 来源接手）；直飞 safe_landing 不在范围。这只敌人在阶段 5 本来就移除，第二段另生
                    if((combat||!safeReturn)&&!enemyHidden[0]&&ateInAir[0]&&continuation.from(combat?FlightContinuation.Source.AIR:FlightContinuation.Source.DIRECT)){
                        enemy[0].addEffect(new MobEffectInstance(MobEffects.INVISIBILITY,MobEffectInstance.INFINITE_DURATION,0,false,false));enemy[0].setSilent(true);enemyHidden[0]=true;
                        ModLog.LOG.info("[continuation-enemy-hidden] tick={} mode={} hp={}",tick,continuation.mode(),actor.getHealth());
                    }
                    if(!ateInAir[0]||!continuation.active()||continuation.mode()!=FlightContinuation.Mode.AIR_ROUTE||!actor.isFallFlying()||pack.snap.self.fireworkBoostLeft>0)return false;
                    var request=BrainProbe.of(unit).legacy("shadow.mace.continuation.request",io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest.class);
                    if(request.pending()||actor.getDeltaMovement().y>0)return false;
                    long boostAt=BrainProbe.of(unit).legacy("shadow.probe.boostAt",Long.class);
                    if(pack.snap.tick-boostAt<20)return false;
                    ctx.assertTrue(continuation.from(combat?FlightContinuation.Source.AIR:FlightContinuation.Source.DIRECT),"must continue the original source owner, not an unrelated controller");
                    rescueRocketBase[0]=actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET));
                    trace[0]=ContinuationHeadProbe.track(unit);hazardPlatform[0]=createHazard(ctx,actor);actor.getInventory().setItem(3,new ItemStack(Items.FIREWORK_ROCKET,1));
                    InventoryInput.openInventory(actor);menuAt[0]=tick;phase[0]=4;return false;
                }
                if(phase[0]==4){
                    if((tick-menuAt[0])%5==0)diagnoseVoid(combat,tick,tick-menuAt[0],unit,actor,hazardPlatform[0]);
                    var t=trace[0];ctx.assertTrue(!t.badRelease,"menu rejection must retain the original continuation owner");
                    if(t.rejected>0){ctx.assertTrue(t.continuation.active(),"no accepted HEAD while menu blocks MOVE");InventoryInput.closeInventory(actor);phase[0]=5;return false;}
                    ctx.assertTrue(tick-menuAt[0]<28,"terrain must produce a real receiver proposal before the bounded menu window ends: "+t.last);return false;
                }
                if(phase[0]==5){
                    var t=trace[0];ctx.assertTrue(!t.badRelease,"no source release on a blocked native frame");
                    ctx.assertTrue(tick-began[0]<1950,"actual receiver HEAD must follow the closed menu: "+t.last);
                    if(t.descendHeads+t.netHeads==0)return false;
                    ctx.assertTrue(glideScanHadSafe[0],"real glideCheck must have produced a non-null safe candidate before native receiver acceptance");
                    acceptedScanAt[0]=server.getTickCount();acceptedScanPos[0]=actor.position();
                    var result=LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),LeaderDispatcher.Action.of("null","order","follow").at("all"));ctx.assertTrue(result.ok(),"new current FOLLOW really accepted: "+result.text());
                    if(safeReturn)rescueFollow[0]=committedCommand(ctx,unit,"follow");
                    enemy[0].discard();enemy[0]=null;phase[0]=8;return false;
                }
                if(phase[0]==8||phase[0]==9){
                    if(!activeScanVerified[0]&&lastActiveScanAt[0]>acceptedScanAt[0]&&lastActiveScanPos[0]!=null
                            &&lastActiveScanPos[0].distanceToSqr(acceptedScanPos[0])>.0001){
                        activeScanVerified[0]=true;
                        ModLog.LOG.info("[continuation-active-scan-verified] combat={} acceptedTick={} scanTick={} acceptedPos={} scannedPos={} safeAt={}",combat,acceptedScanAt[0],lastActiveScanAt[0],acceptedScanPos[0],lastActiveScanPos[0],pack.snap.descend.safeAt);
                    }
                    if(!activeScanVerified[0]&&server.getTickCount()-acceptedScanAt[0]>=12)
                        ctx.assertTrue(false,"active native receiver must rescan actual moved position after glideCheck populated safeAt; lastActiveScan="+lastActiveScanAt[0]+", accepted="+acceptedScanAt[0]);
                    if(tick%10==0&&tick-menuAt[0]<120&&BrainProbe.of(unit).legacy("shadow.descend.voidActive()",Boolean.class))diagnoseModel(tick,unit,actor);
                    var t=trace[0];var platform=hazardPlatform[0];
                    boolean settled=actor.onGround()&&!actor.isFallFlying()&&!t.continuation.active()&&!pack.slot.busy()&&!pack.escape.busy()&&!BrainProbe.of(unit).legacy("shadow.descend.active()",Boolean.class);
                    boolean supported=platform!=null&&actor.getX()>=platform.getX()-2+.3&&actor.getX()<=platform.getX()+3-.3
                            &&actor.getZ()>=platform.getZ()-2+.3&&actor.getZ()<=platform.getZ()+3-.3
                            &&Math.abs(actor.getY()-(platform.getY()+1))<.1
                            &&world.getBlockState(actor.blockPosition().below()).is(Blocks.STONE);
                    // 11-13 学了作者的鞘翅落地之后，兵常常滑出 40 格的坑、落在坑外的实地上，不停在那块 5 × 5 的小台子上：同样是活着落在实心地面，算数
                    //（后面的阶段不依赖它站在台子上）
                    if(!supported&&!safeReturn)supported=platform!=null&&world.getBlockState(actor.blockPosition().below()).isRedstoneConductor(world,actor.blockPosition().below());
                    if(safeReturn){
                        settled=settled&&!pack.lift.active()&&!pack.recovery.owned()&&!ElytraNet.active(actor)&&!BotInput.of(actor).netActive&&settledInventory(actor);
                        supported=selectedFlightEpisode[0]!=null&&selectedSafeGround(world,actor,selectedFlightGround[0],pack.snap.idle.spots);
                    }
                    if(safeReturn&&phase[0]==8){
                        // A distant post-combat FOLLOW executes REGROUP until it reaches the formation.
                        var order=BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class);
                        boolean currentFollow=currentCommand(unit,rescueFollow[0])&&"follow".equals(unit.orderHeard.order().type())
                                &&order!=null&&(order.mode()==io.github.noncontextual.playerecho.brain.core.CommandLayer.Mode.FOLLOW
                                ||order.mode()==io.github.noncontextual.playerecho.brain.core.CommandLayer.Mode.REGROUP&&order.move()&&order.dest()!=null);
                        if(tick%20==0)ModLog.LOG.info("[continuation-landing-gates] combat={} tick={} settled={} supported={} currentFollow={} selected={} receipt={} heardSquad={} heardSeq={} viewSeq={} sameOrder={} sameTask={} order={} lift={} recovery={} receiver={} slot={} escape={}",
                                combat,tick,settled,supported,currentFollow,selectedFlightGround[0],rescueFollow[0],unit.heardSquad,unit.heardSeq,BrainProbe.of(unit).legacy("view.seq()",Integer.class),
                                rescueFollow[0]!=null&&unit.orderHeard!=null&&unit.orderHeard.order()==rescueFollow[0].order(),
                                rescueFollow[0]!=null&&pack.snap.lift.taskKey==rescueFollow[0].order(),BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class),pack.lift.active(),pack.recovery.owned(),BrainProbe.of(unit).legacy("shadow.descend.active()",Boolean.class),pack.slot.busy(),pack.escape.busy());
                        ctx.assertTrue(tick-began[0]<1950,"selected safe landing and resumed current FOLLOW must precede the observation HOLD: "+t.last);
                        if(!settled||!supported||!currentFollow)return false;
                        var at=actor.position();
                        var hold=LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),LeaderDispatcher.Action.of("null","order","area",
                                String.format(Locale.ROOT,"%.6f",at.x),String.format(Locale.ROOT,"%.6f",at.y),String.format(Locale.ROOT,"%.6f",at.z)).at("all"));
                        ctx.assertTrue(hold.ok(),"real observation HOLD at actual safe landing accepted: "+hold.text());
                        observationHold[0]=committedCommand(ctx,unit,"hold");
                        ModLog.LOG.info("[continuation-landed-follow-before-hold] combat={} tick={} actualPos={} selectedGround={} heardSeq={} order={} ownerEnded=true safeSupport=true",combat,tick,at,selectedFlightGround[0],unit.heardSeq,BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class));
                        rescueStable[0]=0;phase[0]=9;return false;
                    }
                    if(safeReturn)settled=settled&&currentCommand(unit,observationHold[0])&&"hold".equals(unit.orderHeard.order().type())
                            &&BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class)!=null&&BrainProbe.of(unit).legacy("order().mode()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Mode.class)==io.github.noncontextual.playerecho.brain.core.CommandLayer.Mode.FOLLOW&&NavigationLoadGameTests.atCurrentOrder(unit,actor);
                    if(safeReturn&&phase[0]==9&&tick%20==0)ModLog.LOG.info("[continuation-hold-gates] tick={} settled={} supported={} command={} order={} actualPos={}",tick,settled,supported,currentCommand(unit,observationHold[0]),BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class),actor.position());
                    rescueStable[0]=settled&&supported?rescueStable[0]+1:0;
                    if(rescueStable[0]<20){ctx.assertTrue(tick-began[0]<1950,(safeReturn?"one-rocket rescue must settle on its actual selected safe support surface: ":"one-rocket rescue must first really settle on its isolated platform: ")+t.last);return false;}
                    ctx.assertTrue(activeScanVerified[0],"native landing cannot substitute for verifying continued active probe scans");
                    int used=actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET))-rescueRocketBase[0];
                    int left=java.util.stream.IntStream.range(0,36).map(i->actor.getInventory().getItem(i).is(Items.FIREWORK_ROCKET)?actor.getInventory().getItem(i).getCount():0).sum();
                    ctx.assertTrue(used<=1&&left<=1,"no extra rocket may enter or be consumed during the actual rescue segment");
                    ctx.assertTrue(t.rejected>0&&t.descendHeads+t.netHeads>0,"menu rejection and actual receiver HEAD must precede rescue completion");
                    ModLog.LOG.info("[continuation-rescue-landed] combat={} tick={} stable={} actualPos={} support={} rescueRocketUsed={} rescueRocketLeft={} originalOwnerEnded=true",combat,tick,rescueStable[0],actor.position(),actor.blockPosition().below(),used,left);
                    if(safeReturn)ModLog.LOG.info("[continuation-selected-safe-landed] tick={} stable={} selectedKind={} selectedGround={} sourceEpisode={} actualPos={} support={} rocketsUsed={} rocketsLeft={} ownerEnded=true menuClosed=true cursorEmpty=true",tick,rescueStable[0],selectedFlightGround[0].y()<platform.getY()+1?"selectedLower":"selectedHigh",selectedFlightGround[0],System.identityHashCode(selectedFlightEpisode[0]),actor.position(),actor.blockPosition().below(),used,left);
                    // Only the completed physical rescue unlocks a separate supplied return stage.
                    actor.getInventory().setItem(3,new ItemStack(Items.FIREWORK_ROCKET,32));
                    unit.habits.profile().override("travel.preferFlight", 1000);unit.habits.profile().override("route.ELYTRA", 1000);
                    var result=LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),LeaderDispatcher.Action.of("null","order","follow").at("all"));
                    ctx.assertTrue(result.ok(),"supplied current FOLLOW really accepted after stable rescue landing: "+result.text());
                    if(safeReturn)suppliedFollow[0]=committedCommand(ctx,unit,"follow");
                    ModLog.LOG.info("[continuation-return-supplied] combat={} tick={} actualPos={} rockets=32 preferFlight=1 currentFOLLOW=true",combat,tick,actor.position());
                    stable[0]=0;phase[0]=6;return false;
                }
                if(phase[0]==6){
                    var t=trace[0];boolean down=actor.onGround()&&!actor.isFallFlying()&&!t.continuation.active()&&!pack.slot.busy()&&!pack.escape.busy()&&!BrainProbe.of(unit).legacy("shadow.descend.active()",Boolean.class);
                    if(safeReturn)down=down&&!pack.lift.active()&&!pack.recovery.owned()&&!ElytraNet.active(actor)&&!BotInput.of(actor).netActive&&settledInventory(actor)&&safeGround(world,actor);
                    double dist=Math.hypot(actor.getX()-destination.x,actor.getZ()-destination.z);
                    boolean currentFollow=safeReturn&&currentCommand(unit,suppliedFollow[0])&&"follow".equals(unit.orderHeard.order().type())
                            &&BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class)!=null&&BrainProbe.of(unit).legacy("order().mode()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Mode.class)==io.github.noncontextual.playerecho.brain.core.CommandLayer.Mode.FOLLOW&&(NavigationLoadGameTests.atCurrentOrder(unit,actor)||followSettled(unit,actor));
                    if(safeReturn&&tick%20==0)ModLog.LOG.info("[continuation-return-gates] tick={} down={} arrived={} command={} order={} actualPos={}",tick,down,currentFollow,currentCommand(unit,suppliedFollow[0]),BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class),actor.position());
                    // 跟随的站格可以离首领 12 格（home.base 2 + home.extra 上限 10，同 NavigationLoadGameTests.arrived 的 14）：落在 7 格内、再走到自己 7 格外的站格站着也是 FOLLOW 做完了
                    //（11-17 elyz-all2：落地离首领 2.6、7 格内站了 18 tick，follow 走到 12.1 格处转闲置 700 tick，按原来的 dist<7 判红）
                    boolean atFollow=dist<7||dist<=14&&(NavigationLoadGameTests.atCurrentOrder(unit,actor)||followSettled(unit,actor));
                    stable[0]=down&&(safeReturn?currentFollow:atFollow)?stable[0]+1:0;
                    if(stable[0]<20){ctx.assertTrue(tick-began[0]<1950,"real landing/current FOLLOW did not finish: "+t.last+" dist="+dist);return false;}
                    followed[0]=true;ctx.assertTrue(t.rejected>0&&t.descendHeads+t.netHeads>0,"must observe both actual rejected and accepted native HEADs");
                    if(safeReturn)ModLog.LOG.info("[continuation-safe-follow-stable] tick={} stable={} actualPos={} leaderDistance={} currentOrder={} currentOrderArrived=true sameLife={} noActiveOwner=true",tick,stable[0],actor.position(),dist,BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class),life[0]);
                    // Second low-health fixture episode supplies resources/health state, not actor motion or a receiver flag.
                    actor.getInventory().setItem(3,new ItemStack(Items.FIREWORK_ROCKET,32));actor.getInventory().setItem(4,new ItemStack(Items.GOLDEN_APPLE,2));
                    if(safeReturn)secondRocketBase[0]=actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET));
                    enemy[0]=SoldierGameTests.dummy(ctx,ctx.relativeVec(actor.position().add(0,0,4)));
                    actor.setAbsorptionAmount(0);actor.setHealth(6);secondPicks[0]=pack.escape.picks().getOrDefault("escape:directFlight",0);phase[0]=7;return false;
                }
                if(phase[0]==7){
                    // 阶段 6 本身可以用到 1950，这里的期限只比 maxTicks 2400 早一点（run 的 tick 从首领 age ≥ 2 起数，比测试 tick 少），含义同原来的超时，只是失败能走 catch 收尾
                    ctx.assertTrue(tick<2350,"real second native escape did not start: picks="+pack.escape.picks().getOrDefault("escape:directFlight",0)+"/"+secondPicks[0]+" gliding="+actor.isFallFlying());
                    if(pack.escape.picks().getOrDefault("escape:directFlight",0)<=secondPicks[0]||!actor.isFallFlying())return false;
                    if(safeReturn){
                        int used=actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET))-secondRocketBase[0];
                        if(used<=0)return false;
                        ctx.assertTrue(pack.escape.busy()||trace[0].continuation.active()&&trace[0].continuation.from(FlightContinuation.Source.DIRECT),"real second escape retains an actual direct-flight source owner");
                        ModLog.LOG.info("[continuation-safe-second-escape] tick={} actualPos={} rocketUsed={} gliding=true actualNewPick=true sameLife={}",tick,actor.position(),used,life[0]);
                    }
                    ctx.assertTrue(followed[0]&&trace[0].heads>0,"real FOLLOW and actual HEAD history precede the second native escape");cleanup.run();return true;
                }
                return false;
            }catch(RuntimeException failure){cleanup.run();throw failure;}
        });
    }
    private record CommandReceipt(int squad,int seq,UnitOrders.Order order) {}
    /** Capture committed state immediately after dispatch, before the actor's ordinary hearing delay. */
    private static CommandReceipt committedCommand(GameTestHelper ctx,BotUnit unit,String type){
        String canonical=NullArmy.units().entrySet().stream().filter(e->e.getValue()==unit&&e.getValue().id.equals(unit.id))
                .map(Map.Entry::getKey).findFirst().orElseThrow();
        var army=LeaderArmy.nul();ctx.assertTrue(army.members.containsKey(canonical),"command receipt requires actual army membership");
        var squad=army.squads[army.squadOf(canonical)];
        ctx.assertTrue(squad.state.temp()==null&&type.equals(squad.state.order().type()),"dispatch must commit the requested standing command for the actual actor");
        return new CommandReceipt(squad.no,squad.seq,squad.state.order());
    }
    /** The live command view and flight task must both derive from this exact dispatched order. */
    /** 跟随自己认为到了（命令不再要求移动）、着地、离目的地 3 格内：跟随的到达范围比 atCurrentOrder 的 1 格宽，兵站在 1.7 格处不再动也是到了 */
    private static boolean followSettled(BotUnit unit,net.minecraft.server.level.ServerPlayer actor){
        var order=BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class);
        return order!=null&&order.dest()!=null&&!order.move()&&actor.onGround()&&Math.abs(actor.getY()-order.dest().y())<.1
                &&Math.hypot(actor.getX()-order.dest().x(),actor.getZ()-order.dest().z())<=3;
    }
    private static boolean currentCommand(BotUnit unit,CommandReceipt receipt){
        return receipt!=null&&unit.heardSquad==receipt.squad()&&unit.heardSeq==receipt.seq()
                &&unit.orderHeard!=null&&unit.orderHeard.temp()==null&&unit.orderHeard.order()==receipt.order()
                &&BrainProbe.of(unit).legacy("view.seq()",Integer.class)==receipt.seq()&&BrainProbe.of(unit).legacy("shadow.mace.snap.lift.taskKey",Object.class)==receipt.order();
    }
    static boolean safeGround(net.minecraft.server.level.ServerLevel world,net.minecraft.server.level.ServerPlayer actor){
        return safeSupport(world,actor)!=null;
    }
    private static Vec3 safeSupport(net.minecraft.server.level.ServerLevel world,net.minecraft.server.level.ServerPlayer actor){
        if(InventoryInput.inventoryBusy(actor)||!actor.containerMenu.getCarried().isEmpty()||BotInput.of(actor).slotLock!=0)return null;
        Vec3 support=StandingSite.stand(world,actor.blockPosition().below(),actor);
        // 兵接上跟随后会走到台子边上蹲着（身体中心已经出了台沿、脚还踩在台上）：按身体四角找支撑，不只看正下方那一格
        //（11-14：四次里两次因此一直「没站在安全地面上」直到超时）
        for(double dx:new double[]{-.3,.3})for(double dz:new double[]{-.3,.3})if(support==null||Math.abs(support.y-actor.getY())>.01)
            support=StandingSite.stand(world,BlockPos.containing(actor.getX()+dx,actor.getY()-.01,actor.getZ()+dz),actor);
        if(support==null||Math.abs(support.y-actor.getY())>.01)return null;
        var body=actor.getDimensions(net.minecraft.world.entity.Pose.STANDING).makeBoundingBox(actor.position());
        if(!world.noCollision(actor,body)||!world.getEntities(actor,body).isEmpty())return null;
        for(BlockPos at:BlockPos.betweenClosed(BlockPos.containing(body.minX,body.minY-.01,body.minZ),BlockPos.containing(body.maxX,body.maxY,body.maxZ)))
            if(!world.hasChunkAt(at)||StandingSite.danger(world.getBlockState(at)))return null;
        return support;
    }
    private static boolean settledInventory(net.minecraft.server.level.ServerPlayer actor){
        return !actor.isUsingItem()&&actor.connection.hasClientLoaded()&&!InventoryInput.inventoryBusy(actor)&&!InventoryInput.inventoryOpen(actor)
                &&actor.containerMenu==actor.inventoryMenu&&actor.containerMenu.getCarried().isEmpty()&&BotInput.of(actor).slotLock==0;
    }
    private static boolean selectedSafeGround(net.minecraft.server.level.ServerLevel world,net.minecraft.server.level.ServerPlayer actor,
                                             io.github.noncontextual.playerecho.brain.core.Vec3 selected,
                                             io.github.noncontextual.playerecho.brain.core.Snapshot.IdleView.Spots spots){
        if(selected==null||Math.abs(actor.getY()-selected.y())>.1||spots==null)return false;
        Vec3 support=safeSupport(world,actor);
        if(support==null)return false;
        BlockPos floor=BlockPos.containing(selected.x(),selected.y()-.01,selected.z());
        if(!world.hasChunkAt(floor)||StandingSite.stand(world,floor,actor)==null)return false;
        // The standing body can overlap a connected support that the navigation probe's inset corners omit.
        return spots.joined(actor.getX(),actor.getY(),actor.getZ(),selected.x(),selected.y(),selected.z())
                ||spots.joined(support.x,support.y,support.z,selected.x(),selected.y(),selected.z());
    }
    /** Read the actual committed/heard/executing attack chain; never call a target-selection update. */
    private static void diagnoseAttack(int tick,BotUnit unit,net.minecraft.server.level.ServerPlayer actor,
                                       net.minecraft.world.entity.LivingEntity enemy){
        var army=LeaderArmy.nul();
        String canonical=NullArmy.units().entrySet().stream().filter(e->e.getValue()==unit&&e.getValue().id.equals(actor.getUUID())).map(Map.Entry::getKey).findFirst().orElse(null);
        int rawNo=army.squadOf(actor.getName().getString()),no=canonical==null||!army.members.containsKey(canonical)?-1:army.squadOf(canonical);
        var squad=no<0?null:army.squads[no];
        var heard=unit.orderHeard;var temp=heard==null?null:heard.temp();var committed=squad==null?null:squad.state.temp();
        double fov=BrainProbe.of(unit).legacy("noticeFov",Double.class),vertical=BrainProbe.of(unit).legacy("noticeFovV",Double.class);
        var eye=actor.getEyePosition();var targetEye=enemy==null?eye:enemy.getEyePosition();
        boolean onScreen=enemy!=null&&io.github.noncontextual.playerecho.brain.core.Notice.onScreen(new io.github.noncontextual.playerecho.brain.core.Vec3(eye.x,eye.y,eye.z),actor.getYRot(),actor.getXRot(),new io.github.noncontextual.playerecho.brain.core.Vec3(targetEye.x,targetEye.y,targetEye.z),fov,vertical);
        boolean detectable=enemy!=null&&io.github.noncontextual.playerecho.brain.perception.Visibility.detectable(actor,enemy);
        var caller=GlideCall.caller(unit,actor);var snapshot=BrainProbe.of(unit).legacy("shadow.mace.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class);
        ModLog.LOG.info("[continuation-source-attack] t={} nativeTick={} actor={} actorId={} actorPos={} yaw={} pitch={} canonical={} profileName={} rawNameSquad={} squad={} squadSeq={} committedTemp={} committedTarget={} heardSeq={} heardSquad={} hearAt={} heardOrder={} heardTemp={} heardTarget={} viewAnchor={} viewAttack={} attackSeen={} atkId={} atkEntity={} atkHunt={} atkRestrict={} lastSeen={} hunt={} recallCaller={} enemy={} enemyAlive={} enemyWorldSame={} enemyPos={} distance={} detectable={} onScreen={} canSee={} armyFriend={} fov={} verticalFov={} aimTier={} reactionTier={} snapshotTarget={}",
                tick,actor.level().getServer().getTickCount(),actor.getUUID(),actor.getId(),actor.position(),actor.getYRot(),actor.getXRot(),canonical,actor.getGameProfile().name(),rawNo,no,squad==null?-1:squad.seq,committed==null?-1:committed.id(),committed==null?null:committed.target(),unit.heardSeq,unit.heardSquad,unit.hearAt,heard==null?null:heard.order().type(),temp==null?-1:temp.id(),temp==null?null:temp.target(),BrainProbe.of(unit).legacy("view.anchor()",io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.class),BrainProbe.of(unit).legacy("view.attack()",java.util.UUID.class),UnitFixtures.attackSeen(unit),BrainProbe.of(unit).legacy("atkId",Long.class),BrainProbe.of(unit).legacy("atkEntity",Integer.class),BrainProbe.of(unit).legacy("atkHunt",Boolean.class),BrainProbe.of(unit).legacy("atkRestrict",Boolean.class),BrainProbe.of(unit).legacy("atkLastSeen",Long.class),BrainProbe.of(unit).legacy("command.hunt()",java.util.UUID.class),caller==null?null:caller.getUUID(),enemy==null?null:enemy.getUUID(),enemy!=null&&enemy.isAlive(),enemy!=null&&enemy.level()==actor.level(),enemy==null?null:enemy.position(),enemy==null?Double.NaN:actor.distanceTo(enemy),detectable,onScreen,enemy!=null&&actor.hasLineOfSight(enemy),enemy!=null&&army.friend(actor.level().getServer(),enemy),fov,vertical,unit.habits.profile().num("tier.aim",-1),unit.habits.profile().num("tier.reaction",-1),snapshot==null||snapshot.target()==null?-1:snapshot.target().id);
    }
    private static void diagnoseModel(int tick,BotUnit unit,net.minecraft.server.level.ServerPlayer actor){
        var s=BrainProbe.of(unit).legacy("shadow.mace.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class);var receiver=BrainProbe.of(unit).legacy("shadow.descend",io.github.noncontextual.playerecho.brain.skill.mobility.Descend.class);
        var goal=BrainProbe.of(unit).legacy("shadow.descend.voidGoal",io.github.noncontextual.playerecho.brain.core.Vec3.class);
        var model=BrainProbe.of(unit).legacy("shadow.descend.voidTravel",io.github.noncontextual.playerecho.brain.skill.flight.TravelGlide.class);
        double dist=goal==null?Double.NaN:Math.hypot(goal.x()-s.self.pos.x(),goal.z()-s.self.pos.z());
        double above=goal==null?Double.NaN:s.self.pos.y()-goal.y();
        double error=BrainProbe.of(unit).legacy("shadow.descend.voidCrossing.approachErr",Double.class);
        double limit=Math.max(16,model.approachDistance(s)+s.self.vel.horizontalLength()*error);
        String recent=DescendLog.EVENTS.stream().filter(e->e.bot().equals(actor.getName().getString())&&e.tick()>=s.tick-20)
                .map(e->e.tick()+":"+e.what()).collect(java.util.stream.Collectors.joining(" | "));
        ModLog.LOG.info("[continuation-landing-model] t={} nativeTick={} snapshotTick={} actualPos={} actualVel={} actualYaw={} actualPitch={} safeAt={} voidGoal={} distance={} above={} modelLimit={} abovePlaneGate={} currentModelGate={} cadence={} boostAt={} snapshotBoost={} turn30Decisions={} turn90Decisions={} actualRocketStack={} receiver={} realControllerEvents={}",
                tick,actor.level().getServer().getTickCount(),s.tick,actor.position(),actor.getDeltaMovement(),actor.getYRot(),actor.getXRot(),s.descend.safeAt,goal,dist,above,limit,above>.5,above>.5&&dist<=limit,BrainProbe.of(unit).legacy("shadow.descend.voidTravel.cadence",Integer.class),BrainProbe.of(unit).legacy("shadow.descend.voidTravel.boostAt",Long.class),s.self.fireworkBoostLeft,s.lift.flightTurnTicks==null?-1:s.lift.flightTurnTicks.applyAsInt(30),s.lift.flightTurnTicks==null?-1:s.lift.flightTurnTicks.applyAsInt(90),actor.getInventory().getItem(3),receiver.voidState(),recent);
    }
    private static void diagnose(GameTestHelper ctx,boolean combat,int phase,int tick,int began,int foodBase,boolean ateInAir,int stable,
                                 BotUnit unit,net.minecraft.server.level.ServerPlayer actor,ContinuationHeadProbe.Track trace){
        var pack=BrainProbe.of(unit).legacy("shadow.mace",MacePack.class);var s=pack.snap;
        if(s==null){ModLog.LOG.info("[continuation-native-phase] combat={} t={} phase={} snapshot=absent",combat,tick,phase);return;}
        var c=BrainProbe.of(unit).legacy("shadow.mace.continuation",FlightContinuation.class);var target=s.target();var in=BotInput.of(actor);var report=BotInput.report(actor);
        var direct=BrainProbe.of(unit).legacy("shadow.mace.directFlight",io.github.noncontextual.playerecho.brain.skill.escape.DirectFlightEscape.class);
        var flight=combat?BrainProbe.of(unit).legacy("shadow.mace.air.escape",io.github.noncontextual.playerecho.brain.skill.escape.AirEscape.class)
                :direct==null?null:BrainProbe.of(unit).legacy("shadow.mace.directFlight.flight",io.github.noncontextual.playerecho.brain.skill.escape.AirEscape.class);
        String controller=flight==null?"absent":"method="+flight.method()+",pending="+flight.fireworkRequest().pending()
                +",rocket="+BrainProbe.legacyOf(flight,"rocket",Boolean.class)+",eatAt="+BrainProbe.legacyOf(flight,"eatAt",Long.class)
                +",helperAte="+BrainProbe.legacyOf(flight,"ate",Boolean.class)+",directClosing="+(!combat&&direct.recovering());
        int used=actor.getStats().getValue(Stats.ITEM_USED.get(Items.ENCHANTED_GOLDEN_APPLE))-foodBase;
        String wait=switch(phase){
            case 1->"setup";
            case 2->"visible="+(target!=null&&target.visible)+",sourceGlide="+actor.isFallFlying()+",airRunning="+pack.slot.airRunning();
            case 3->"ateInAir="+ateInAir+",active="+(c!=null&&c.active())+",route="+(c!=null&&c.mode()==FlightContinuation.Mode.AIR_ROUTE)+",glide="+actor.isFallFlying()+",boostSettled="+(s.self.fireworkBoostLeft<=0);
            case 4->"menuRejected="+(trace==null?0:trace.rejected);
            case 5->"acceptedDescend="+(trace==null?0:trace.descendHeads)+",acceptedNet="+(trace==null?0:trace.netHeads);
            case 6->"stableFollow="+stable+",leaderDistance="+Math.hypot(actor.getX()-ctx.absoluteVec(new Vec3(110.5,1,200.5)).x,actor.getZ()-ctx.absoluteVec(new Vec3(110.5,1,200.5)).z);
            case 8->"awaitActualIsolatedPlatformLandingBeforeAnyReturnSupply";
            case 7->"secondEscapePicks="+pack.escape.picks()+",glide="+actor.isFallFlying();
            default->"unknown";
        };
        String source=c==null?"absent":Arrays.stream(FlightContinuation.Source.values()).filter(c::from).map(Enum::name).findFirst().orElse("none");
        ModLog.LOG.info("[continuation-native-phase] combat={} t={} elapsed={} phase={} wait={} pos={} vel={} hp={} absorption={} ground={} glide={} slot={} escape={} escapeLast={} air={} lift={} continuationSource={} mode={} active={} pendingTakeover={} descend={} boost={} target={} visible={} hpLow={} task={} taskWanted={} goal={} life={} LOOK={} MOVE={} input={} HEAD={}",
                combat,tick,tick-began,phase,wait,ctx.relativeVec(actor.position()),actor.getDeltaMovement(),actor.getHealth(),actor.getAbsorptionAmount(),actor.onGround(),actor.isFallFlying(),pack.slot.state(),pack.escape.state(),pack.escape.last(),pack.air.phase(),pack.lift.state(),source,c==null?null:c.mode(),c!=null&&c.active(),c!=null&&c.takeoverPending(),BrainProbe.of(unit).legacy("shadow.descend.active()",Boolean.class),s.self.fireworkBoostLeft,target==null?-1:target.id,target!=null&&target.visible,s.hpLow,Integer.toHexString(System.identityHashCode(s.lift.taskKey)),s.lift.wanted,s.lift.goal,unit.incarnation,in.lookBy,in.moveBy,in.frame(),trace==null?"not-installed":trace.last);
        ModLog.LOG.info("[continuation-native-meal] combat={} t={} phase={} actualEnchantedUSED={} ateInAir={} controller={} actualUsing={} active={} useTicks={} useLeft={} hand={} selected={} enchantedSlot4={} healSlot={} snapUsing={} snapConsumable={} snapActive={} snapAte={} inventoryBusy={} cursor={} lock={} reportUse={} consumed={} why={}",
                combat,tick,phase,used,ateInAir,controller,actor.isUsingItem(),io.github.noncontextual.playerecho.brain.perception.ItemFacts.id(actor.getUseItem()),actor.getTicksUsingItem(),actor.getUseItemRemainingTicks(),actor.getMainHandItem(),actor.getInventory().getSelectedSlot(),actor.getInventory().getItem(4),s.inv.slotOf(ItemIds.HEAL),s.self.usingItem,s.self.activeConsumable,s.self.activeItem,s.self.ate,InventoryInput.inventoryBusy(actor),actor.containerMenu.getCarried(),s.inv.slotLock,report.use,report.consumed,io.github.noncontextual.playerecho.brain.BrainSystem.why(unit.id));
    }
    /** Sparse phase-4 observation only; never invokes a mutable controller/probe operation. */
    private static void diagnoseVoid(boolean combat,int tick,int menuAge,BotUnit unit,
                                     net.minecraft.server.level.ServerPlayer actor,BlockPos platform){
        var pack=BrainProbe.of(unit).legacy("shadow.mace",MacePack.class);var s=pack.snap;if(s==null)return;var d=s.descend;var receiver=BrainProbe.of(unit).legacy("shadow.descend",io.github.noncontextual.playerecho.brain.skill.mobility.Descend.class);
        var probe=BrainProbe.of(unit).legacy("shadow.probe",io.github.noncontextual.playerecho.brain.mech.DescendProbe.class);
        long boostAt=BrainProbe.of(unit).legacy("shadow.probe.boostAt",Long.class),glideAt=BrainProbe.of(unit).legacy("shadow.probe.glideAt",Long.class);
        long seen=BrainProbe.of(unit).legacy("shadow.descend.voidSeen",Long.class);int react=BrainProbe.of(unit).legacy("shadow.descend.voidReact",Integer.class);
        double distance=d.safeAt==null?Double.NaN:Math.hypot(d.safeAt.x()-s.self.pos.x(),d.safeAt.z()-s.self.pos.z());
        double climb=d.safeAt==null?Double.NaN:d.safeAt.y()+1-s.self.pos.y();
        int needed=d.safeAt==null?-1:io.github.noncontextual.playerecho.brain.core.Ballistics.rocketsNeeded(distance,climb,d.fireworkFlight);
        boolean noRocketReach=d.safeAt!=null&&io.github.noncontextual.playerecho.brain.core.Ballistics.glideReach(distance,climb,0,1);
        boolean withRocketReach=d.safeAt!=null&&io.github.noncontextual.playerecho.brain.core.Ballistics.glideReach(distance,climb,d.fireworkSlot>=0?d.fireworks:0,d.fireworkFlight);
        int dx=platform==null?-1:Math.max(0,Math.abs(actor.getBlockX()-platform.getX())-2);
        int dz=platform==null?-1:Math.max(0,Math.abs(actor.getBlockZ()-platform.getZ())-2);
        double nearestColumn=platform==null?Double.NaN:Math.hypot(dx,dz);
        String recent=DescendLog.EVENTS.stream().filter(e->e.bot().equals(actor.getName().getString())&&e.tick()>=s.tick-8)
                .map(e->e.tick()+":"+e.what()).collect(java.util.stream.Collectors.joining(" | "));
        ModLog.LOG.info("[continuation-native-void-gates] combat={} t={} menuAge={} nativeTick={} snapshotTick={} snapshotPos={} actualPos={} actualVel={} groundY={} probed={} voidFall={} voidTicks={} voidDeadline={} glideVoid={} safeAt={} safeMemory={} safeDistance={} climb={} noRocketReach={} neededRockets={} fireworkSlot={} fireworks={} flight={} withRocketReach={} rocketBoost={} boostAge={} glideProbeAge={} wearing={} usable={} elytraHotbar={} elytraInventory={} voidGate={} receiverActive={} receiverState={} voidEnabled={} voidDecided={} voidSeen={} voidReact={} reactAge={} staticHasElytra={} staticElytraOk={} staticPearlOk={} platform={} nearestPlatformScanColumn={} platformStillSolid={} menu={} hpLow={} recentEvents={}",
                combat,tick,menuAge,actor.level().getServer().getTickCount(),s.tick,s.self.pos,actor.position(),actor.getDeltaMovement(),d.groundY,d.probed,d.voidFall,d.voidTicks,d.voidDeadline,d.glideVoid,d.safeAt,d.safeMemory,distance,climb,noRocketReach,needed,d.fireworkSlot,d.fireworks,d.fireworkFlight,withRocketReach,d.rocketBoost,s.tick-boostAt,s.tick-glideAt,d.wearingElytra,d.elytraUsable,s.inv.slotOf("minecraft:elytra"),d.elytraSlot,d.voidFall||d.glideVoid||receiver.voidActive(),receiver.active(),receiver.voidState(),BrainProbe.of(unit).legacy("shadow.descend.voidEnabled",Boolean.class),BrainProbe.of(unit).legacy("shadow.descend.voidDecided",Boolean.class),seen,react,seen<0?-1:s.tick-seen,descendCheck("hasElytra",s),descendCheck("voidElytraOk",s),descendCheck("voidPearlOk",s),platform,nearestColumn,platform!=null&&!actor.level().getBlockState(platform).isAir(),InventoryInput.inventoryBusy(actor),s.hpLow,recent);
    }
    private static boolean descendCheck(String name,io.github.noncontextual.playerecho.brain.core.Snapshot snapshot){
        try{
            var method=io.github.noncontextual.playerecho.brain.skill.mobility.Descend.class.getDeclaredMethod(name,io.github.noncontextual.playerecho.brain.core.Snapshot.class);
            method.setAccessible(true);return (boolean)method.invoke(null,snapshot);
        }catch(ReflectiveOperationException failure){throw new IllegalStateException(failure);}
    }
    private static BlockPos createHazard(GameTestHelper ctx,net.minecraft.server.level.ServerPlayer actor){
        var world=ctx.getLevel();var center=actor.blockPosition();var local=ctx.relativeVec(actor.position());
        ctx.assertTrue(local.x>42&&local.x<182&&local.z>42&&local.z<182,"hazard and receiver platform remain inside the declared structure");
        int floor=ctx.absolutePos(BlockPos.ZERO).getY();
        for(int x=center.getX()-40;x<=center.getX()+40;x++)for(int z=center.getZ()-40;z<=center.getZ()+40;z++)for(int y=world.getMinY();y<=floor;y++){
            var at=new BlockPos(x,y,z);if(!world.getBlockState(at).isAir())world.setBlock(at,Blocks.AIR.defaultBlockState(),3);
        }
        // A side-only platform drifted beyond the 24-column scan before the real reaction elapsed.
        // Keep this reachable target ahead and to the side; it must remain a rescue, not a glide-through landing.
        var velocity=actor.getDeltaMovement();double speed=Math.hypot(velocity.x,velocity.z);
        ctx.assertTrue(speed>.1,"hazard requires actual forward glide momentum");
        double vx=velocity.x/speed,vz=velocity.z/speed;
        int px=center.getX()+(int)Math.round(12*vx-12*vz),pz=center.getZ()+(int)Math.round(12*vz+12*vx);
        int py=actor.getBlockY()+2;
        for(int x=px-2;x<=px+2;x++)for(int z=pz-2;z<=pz+2;z++)world.setBlock(new BlockPos(x,py,z),Blocks.STONE.defaultBlockState(),3);
        ModLog.LOG.info("[continuation-native-terrain] actor={} velocity={} hole={}..{} platform={} floor={} remainingRocket=1",actor.position(),actor.getDeltaMovement(),center.offset(-40,world.getMinY()-center.getY(),-40),center.offset(40,floor-center.getY(),40),new BlockPos(px,py,pz),floor);
        return new BlockPos(px,py,pz);
    }
}
