package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.unit.UnitFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.unit.ElytraNet;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.kits.KitStore;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Notice;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.perception.Visibility;
import io.github.noncontextual.playerecho.brain.skill.mace.DiveTransfer;
import io.github.noncontextual.playerecho.brain.skill.mace.MaceAir;
import com.google.gson.JsonElement;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.enderdragon.phases.EnderDragonPhase;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/** Full normal Brain and native Carpet movement. Only setup deployment and explicit failure interventions are scripted. */
public class NetDiveGameTests {
    private enum Mode { COMMIT, TURN, ORDER, TRANSACTION, TARGET, SAFETY, ORDINARY, UNSEEN_STEER, SEEN_STEER, NO_STRIKE, OBSERVE, STANDOFF }
    /** STANDOFF：看着龙、够不上衔接（CHAIN 关）的兜底兵这么多 tick 内要么落地、要么还在飞，速度方向都不许累计转满 STANDOFF_TURNS 圈 */
    private static final int STANDOFF_WATCH=450;private static final double STANDOFF_TURNS=1.5;
    private static boolean hooks;
    private static Fixture active;
    private static void hooks(){
        if(hooks)return;hooks=true;
        ServerTickEvents.END_SERVER_TICK.register(server->{
            var f=active;if(f==null||f.server!=server)return;
            try{f.afterBrain();}catch(RuntimeException ex){f.failure=ex;active=null;}
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server->{
            var f=active;if(f!=null&&f.server==server)try{f.close();}catch(RuntimeException ex){ModLog.LOG.warn("Net fixture stop cleanup",ex);}
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_net_dive_commit",structure="fakesoldiers-gametest:arena_call",maxTicks=900)
    public void nativeRescueKeepsControlUntilThePrimedReceiverReallyWinsFlightInputs(GameTestHelper ctx){run(ctx,Mode.COMMIT);}
    @GameTest(environment="fakesoldiers-gametest:ac_net_dive_turn",structure="fakesoldiers-gametest:arena_call",maxTicks=900)
    public void losingSightDuringTheNativeTurnKeepsTheReceiverInRecovery(GameTestHelper ctx){run(ctx,Mode.TURN);}
    @GameTest(environment="fakesoldiers-gametest:ac_net_dive_order",structure="fakesoldiers-gametest:arena_call",maxTicks=900)
    public void aNewIssuedOrderBetweenPrimedGrantAndHeadRejectsTheOldDive(GameTestHelper ctx){run(ctx,Mode.ORDER);}
    @GameTest(environment="fakesoldiers-gametest:ac_net_dive_transaction",structure="fakesoldiers-gametest:arena_call",maxTicks=900)
    public void aRealNativeCursorTransactionRejectsHandoffWithoutLosingItsItem(GameTestHelper ctx){run(ctx,Mode.TRANSACTION);}
    @GameTest(environment="fakesoldiers-gametest:ac_net_dive_target",structure="fakesoldiers-gametest:arena_call",maxTicks=900)
    public void lossOfTheActualDragonBetweenPrimedGrantAndHeadRetainsRescue(GameTestHelper ctx){run(ctx,Mode.TARGET);}

    @GameTest(environment="fakesoldiers-gametest:ac_net_dive_old_entry_safety",structure="fakesoldiers-gametest:arena_call",maxTicks=900)
    public void originalNinetyOverFiftyEightEntryMustFindRealGroundWithoutBlindKineticDeath(GameTestHelper ctx){run(ctx,Mode.SAFETY);}

    @GameTest(environment="fakesoldiers-gametest:ac_net_dive_ordinary_recovery_lease",structure="fakesoldiers-gametest:arena_call",maxTicks=900)
    public void realInventoryWingLossTransfersOrdinaryRecoveryOnlyAfterNativeBodyInputsThenCommitsAReceiver(GameTestHelper ctx){run(ctx,Mode.ORDINARY);}

    @GameTest(environment="fakesoldiers-gametest:ac_net_unseen_steer",structure="fakesoldiers-gametest:arena_call",maxTicks=900)
    public void actualNativeSteerDoesNotArmFromAnUndetectableUnacquiredDragon(GameTestHelper ctx){run(ctx,Mode.UNSEEN_STEER);}
    @GameTest(environment="fakesoldiers-gametest:ac_net_seen_steer",structure="fakesoldiers-gametest:arena_call",maxTicks=900)
    public void actualNativeSteerStillEvadesAFreshLegallyAcquiredVisibleDragon(GameTestHelper ctx){run(ctx,Mode.SEEN_STEER);}

    /** 评审 11-15 第 1 条：龙看得见时的守候只为等衔接俯冲；够不上衔接的兵（这里 CHAIN 关）不许绕着首领守到烟花用完 */
    @GameTest(environment="fakesoldiers-gametest:ac_net_standoff_unready",structure="fakesoldiers-gametest:arena_call",maxTicks=900)
    public void aVisibleDragonDoesNotHoldANettedFlyerThatCannotChainInAStandoffCircle(GameTestHelper ctx){run(ctx,Mode.STANDOFF);}
    @GameTest(environment="fakesoldiers-gametest:ac_net_no_attack_over_dragon",structure="fakesoldiers-gametest:arena_call",maxTicks=900)
    public void ordinaryFallFarAboveADragonMustStillEnterNativeRescue(GameTestHelper ctx){run(ctx,Mode.NO_STRIKE);}

    @GameTest(environment="fakesoldiers-gametest:ac_dragon_observation_history",structure="fakesoldiers-gametest:arena_call",maxTicks=900)
    public void delayedDragonObservationUsesItsActualRecordedPose(GameTestHelper ctx){run(ctx,Mode.OBSERVE);}

    private static final class Fixture implements AutoCloseable {
        static final long SEED=90311130L;
        final GameTestHelper ctx;final MinecraftServer server;final Mode mode;
        final Long oldSeed=BotUnit.testSeed;final Rng oldRng=GlobalRng.get();
        final boolean oldLod=io.github.noncontextual.playerecho.brain.BrainSystem.lod,oldNet=ElytraNet.ENABLED,oldChain=ElytraNet.CHAIN;
        final JsonElement overrides,era;final Set<ChunkPos> forced=new HashSet<>();
        String name,life;UUID identity,owner;EnderDragon dragon;
        DiveTransfer seen;RuntimeException failure;long intervention=-1,commit=-1,released=-1,recoveryObservedAt=-1,attackIssuedAt=-1;
        final java.util.ArrayDeque<String> continuityFrames=new java.util.ArrayDeque<>();
        net.minecraft.world.phys.Vec3 previousVelocity;Object previousWorld;long previousNativeTick=-1;
        net.minecraft.world.phys.Vec3 committedPos,previousPosition;int rocketBefore,framesAfterCommit,offers;boolean adopted,primed,realGrant,netBeforeCommit,closed,recoveryStarted,recoveryTransferred;
        ItemStack transactionItem;int transactionCount;
        DiveTransfer ordinaryOffer;long ordinaryPressureAt=-1,ordinaryCommitAt=-1;
        boolean ordinaryAdopted,ordinaryPrimed,ordinaryGrant,ordinaryNetBeforeCommit;
        int pressureWings,pressureChests;net.minecraft.world.item.Item pressureChest;
        net.minecraft.world.phys.Vec3 ordinaryCommittedPos;
        long steerTrigger=-1,steerSpawnAt=-1;int steerHeads;
        long watchFrom=-1;double watchTurn,watchHeading=Double.NaN;
        Fixture(GameTestHelper ctx,Mode mode){
            this.ctx=ctx;this.mode=mode;server=ctx.getLevel().getServer();
            overrides=WorldState.root().has(KitStore.KEY)?WorldState.root().get(KitStore.KEY).deepCopy():null;
            era=WorldState.root().has(LeaderArmy.PRESET_KEY)?WorldState.root().get(LeaderArmy.PRESET_KEY).deepCopy():null;
            KitStore.removeOverride(WorldState.root(),"troop:null_commander.spoke");WorldState.root().remove(LeaderArmy.PRESET_KEY);
            BotUnit.testSeed=SEED;GlobalRng.set(Rng.seeded(SEED));SoldierGameTests.seeded=ctx;// R7-3：自己钉的种子，LeaderPanelGameTests.run 不再按场景名复位
            io.github.noncontextual.playerecho.brain.BrainSystem.lod=false;ElytraNet.ENABLED=true;ElytraNet.CHAIN=mode!=Mode.STANDOFF;
        }
        void afterBrain(){
            if(name==null||released<0)return;
            var leader=server.getPlayerList().getPlayer(owner);var actor=server.getPlayerList().getPlayerByName(name);
            if(leader==null||!leader.isAlive()||actor==null||!actor.isAlive())throw new IllegalStateException("Net fixture lost a live participant");
            var unit=NullArmy.unitOf(actor);var pack=MacePack.LIVE.get(actor.getUUID());if(pack==null)return;
            var nativeTrace=NetRecoveryFlightProbe.LIVE.get(actor.getUUID());
            if(nativeTrace!=null&&nativeTrace.failure!=null)throw new IllegalStateException(nativeTrace.failure);
            if(mode==Mode.NO_STRIKE||mode==Mode.OBSERVE)return;
            long now=server.getTickCount();
            recoveryStarted|=pack.recovery.active();
            boolean steerCase=mode==Mode.UNSEEN_STEER||mode==Mode.SEEN_STEER||mode==Mode.STANDOFF;
            if(steerCase&&pack.recovery.active()&&recoveryObservedAt<0)recoveryObservedAt=now;
            // Steering probes wait for physical Net control; a completed source need not still be active.
            if(dragon==null&&(steerCase?recoveryStarted:pack.recovery.active())){
                if(steerCase&&(nativeTrace==null||nativeTrace.netHeadTick!=now||!ElytraNet.active(actor)||!actor.isFallFlying()||!BotInput.of(actor).netActive))return;
                if(!steerCase)recoveryObservedAt=now;
                // 低处的龙能在进入盘旋半径前完成交接。TURN 保留原高度，交接当刻转向丢失视野。
                net.minecraft.world.phys.Vec3 spawn=steerCase?ctx.relativeVec(actor.position().add(mode==Mode.UNSEEN_STEER?new net.minecraft.world.phys.Vec3(0,0,14):new net.minecraft.world.phys.Vec3(-Math.sin(Math.toRadians(actor.getYRot()))*14,0,Math.cos(Math.toRadians(actor.getYRot()))*14)))
                        :new net.minecraft.world.phys.Vec3(100.5,mode==Mode.SAFETY?58:mode==Mode.COMMIT?80:88,40.5);
                if(steerCase&&!ctx.getRelativeBounds().contains(spawn))throw new IllegalStateException("native steer setup dragon must remain inside the declared fixture");
                if(mode==Mode.UNSEEN_STEER){
                    int wx=actor.getBlockX(),wy=actor.getBlockY(),wz=actor.getBlockZ()+7;
                    var bounds=ctx.getBounds();
                    if(!bounds.contains(new net.minecraft.world.phys.Vec3(wx-16,wy-16,wz))||!bounds.contains(new net.minecraft.world.phys.Vec3(wx+17,wy+25,wz+1)))
                        throw new IllegalStateException("opaque steer wall must remain inside the declared fixture");
                    for(int x=wx-16;x<=wx+16;x++)for(int y=wy-16;y<=wy+24;y++)
                        actor.level().setBlock(new BlockPos(x,y,wz),Blocks.BEDROCK.defaultBlockState(),2);
                }
                dragon=ctx.spawn(EntityType.ENDER_DRAGON,spawn);
                if(steerCase)steerSpawnAt=now;
                dragon.getPhaseManager().setPhase(EnderDragonPhase.HOVERING);dragon.setSilent(true);
                if(mode!=Mode.UNSEEN_STEER){
                    var command=LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),LeaderDispatcher.Action.of("null","order","attack",dragon.getStringUUID()).at("1"));
                    if(!command.ok())throw new IllegalStateException("real attack after actual mounted Recovery was rejected: "+command.text());
                    attackIssuedAt=now;
                }
                if(steerCase)SoldierGameTests.log("AC-NET-STEER-SETUP mode=%s recoveryObservedAt=%d attackIssuedAt=%d actor=%s dragon=%s",mode,recoveryObservedAt,attackIssuedAt,ctx.relativeVec(actor.position()),ctx.relativeVec(dragon.position()));
                else SoldierGameTests.log("AC-NET-MOUNTED-SOURCE mode=%s recoveryObservedAt=%d attackIssuedAt=%d recovery=%s/%s actualActor=%s dragon=%s",mode,recoveryObservedAt,attackIssuedAt,pack.recovery.active(),pack.recovery.owned(),ctx.relativeVec(actor.position()),ctx.relativeVec(dragon.position()));
            }
            if(dragon==null||mode==Mode.UNSEEN_STEER)return;
            if(!recoveryTransferred&&pack.recovery.owned()&&!pack.recovery.active()&&ElytraNet.active(actor)&&BotInput.of(actor).netActive){
                if(!actor.isFallFlying()||InventoryInput.inventoryBusy(actor))throw new IllegalStateException("recovery transferred without a controlled, transaction-free native glide");
                if(!recoveryTransferred)SoldierGameTests.log("AC-NET-DIVE recovery-transferred mode=%s now=%d state=%s",mode,now,ElytraNet.describe(actor));
                recoveryTransferred=true;
            }
            long elapsed=now-released;
            if(elapsed<=30&&elapsed%2==0){
                net.minecraft.world.phys.Vec3 eye=actor.getEyePosition(),targetEye=dragon.getEyePosition();
                boolean screen=Notice.onScreen(new Vec3(eye.x,eye.y,eye.z),actor.getYRot(),actor.getXRot(),new Vec3(targetEye.x,targetEye.y,targetEye.z),unit.noticeFov,unit.noticeFovV);
                int pool=LeaderArmy.nul().squadOf(name);var squad=LeaderArmy.nul().squads[pool];
                SoldierGameTests.log("AC-NET-ENTRY mode=%s elapsed=%d pos=%s eye=%s dragonEye=%s yaw=%.2f pitch=%.2f fovH=%.2f fovV=%.2f viewChunks=%d screen=%s detectable=%s LOS=%s attackSeen=%s hunt=%s target=%s sq=%d seq=%d heard=%d view=%d temp=%s recovery=%s/%s net=%s",mode,elapsed,ctx.relativeVec(actor.position()),ctx.relativeVec(eye),ctx.relativeVec(targetEye),actor.getYRot(),actor.getXRot(),unit.noticeFov,unit.noticeFovV,server.getPlayerList().getViewDistance(),screen,Visibility.detectable(actor,dragon),actor.hasLineOfSight(dragon),UnitFixtures.attackSeen(unit),BrainProbe.of(unit).legacy("command.hunt()",java.util.UUID.class),unit.target==null?-1:unit.target.getId(),pool,squad.seq,unit.heardSeq,BrainProbe.of(unit).legacy("view.seq()",Integer.class),squad.state.temp(),pack.recovery.active(),pack.recovery.owned(),ElytraNet.describe(actor));
            }
            if((elapsed<=40&&elapsed%2==0||elapsed%40==0)&&pack.snap!=null){
                var snap=pack.snap;var inputNow=BotInput.of(actor);var t=snap.target();
                SoldierGameTests.log("AC-NET-GATES mode=%s elapsed=%d snapAge=%d slot=%s busy=%s descend=%s/void%s lift=%s loadout=%s escape=%s sustain=%s restock=%s invisible=%s recovery=%s/%s netReady=%s situation=%s hpLow=%s defendOnly=%s visible=%s snapshotGlide=%s wearing=%s usable=%s mace=%d chest=%d invBusy=%s cursor=%s lock=%d using=%s hurt=%d aboveDragon=%.3f minFall=%.3f distance=%.3f safeAt=%s voidFall=%s glideVoid=%s guard=%s/%s/%s native=%s",
                        mode,elapsed,now-snap.tick,pack.slot.state(),pack.slot.busy(),pack.descend.active(),pack.descend.voidActive(),pack.lift.active(),pack.loadout.active(),pack.escape.busy(),pack.sustain.active(now),BrainProbe.of(unit).legacy("shadow.restock.active()",Boolean.class),BrainProbe.of(unit).legacy("shadow.invisibility",io.github.noncontextual.playerecho.brain.skill.sustain.SplashInvisibility.class).active(now),pack.recovery.active(),pack.recovery.owned(),io.github.noncontextual.playerecho.brain.skill.mace.MaceDive.netReady(snap,unit.habits.profile()),snap.situation,snap.hpLow,snap.combatDefendOnly,t!=null&&t.visible,snap.self.gliding,snap.mace.wearingElytra,snap.mace.elytraUsable,snap.mace.mace,snap.mace.chestHotbar,snap.mace.inventoryBusy,snap.inv.cursorEmpty,snap.inv.slotLock,actor.isUsingItem(),actor.hurtTime,actor.getY()-dragon.getBoundingBox().minY,unit.habits.profile().num("mace.minFall",4),Math.hypot(actor.getX()-dragon.getX(),actor.getZ()-dragon.getZ()),snap.descend.safeAt,snap.descend.voidFall,snap.descend.glideVoid,inputNow.lookBy,inputNow.moveBy,inputNow.guard.plan==null?"none":inputNow.guard.plan.why(),nativeGates(actor));
            }
            var offer=pack.hook.netOffer();
            if(offer!=null&&(seen==null||seen.cancelled()&&!seen.committed())){seen=offer;offers++;}
            if(seen==null)return;
            adopted|=seen.adopted();primed|=seen.initialized();
            var input=BotInput.of(actor);
            boolean grant=offer==seen&&seen.initialized()&&!seen.committed()&&pack.snap.tick==now
                    &&MaceAir.Lift.ELYTRA.key.equals(input.lookBy)&&MaceAir.Lift.ELYTRA.key.equals(input.moveBy)
                    &&input.guard.plan!=null&&input.guard.plan.flight()&&"netDivePending".equals(input.guard.plan.why());
            if(grant){realGrant=true;netBeforeCommit|=ElytraNet.active(actor)&&input.netActive;}
            if((mode==Mode.ORDER||mode==Mode.TARGET||mode==Mode.TRANSACTION)&&intervention<0&&grant){
                intervention=now;
                if(mode==Mode.ORDER){
                    int pool=LeaderArmy.nul().squadOf(name);
                    var at=leader.position();
                    var action=LeaderDispatcher.Action.of("null","order","area",coordinate(at.x),coordinate(at.y),coordinate(at.z)).at(Squad.token(LeaderArmy.ROOT_KEYED, pool));
                    var result=LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),action);
                    if(!result.ok())throw new IllegalStateException("real replacement command rejected: "+result.text());
                }else if(mode==Mode.TARGET)dragon.discard();
                else{
                    int slot=-1;
                    for(int i=9;i<36;i++){
                        var stack=actor.getInventory().getItem(i);
                        if(!stack.isEmpty()&&!ItemCaps.mace(stack)&&!ItemCaps.glider(stack)&&!ItemCaps.flightFirework(stack)){slot=i;break;}
                    }
                    if(slot<0)throw new IllegalStateException("default Kit has no native transaction item");
                    transactionItem=actor.getInventory().getItem(slot).copy();transactionCount=count(actor,transactionItem);
                    actor.inventoryMenu.clicked(slot,0,ClickType.PICKUP,actor);
                    input.screen().requestOpen();
                    if(actor.inventoryMenu.getCarried().isEmpty())throw new IllegalStateException("native pickup did not put the real item on the cursor");
                }
                SoldierGameTests.log("AC-NET-DIVE intervene=%s now=%d adopted=%s prime=%s look=%s move=%s net=%s state=%s",mode,now,seen.adopted(),seen.initialized(),input.lookBy,input.moveBy,input.netActive,ElytraNet.describe(actor));
            }
            if(mode==Mode.ORDINARY)ordinaryRecoveryPressure(actor,pack,now);
            if((mode==Mode.COMMIT||mode==Mode.TURN||mode==Mode.SEEN_STEER)&&seen.committed()){
                if(commit<0){
                    commit=now;committedPos=actor.position();
                    if(mode==Mode.TURN&&(pack.snap.target()==null||pack.snap.target().visible||!pack.slot.recoveryForNet()))
                        throw new IllegalStateException("expected loss of sight and recovery on the commit tick");
                    if(mode==Mode.SEEN_STEER)NetRecoveryFlightProbe.expectReceiver(actor,seen.receiver());
                    if(ElytraNet.active(actor)||input.netActive)throw new IllegalStateException("committed native HEAD did not actually release rescue inputs");
                }
                framesAfterCommit++;
            }
        }
        void observeContinuity(ServerPlayer actor,long now){
            var world=actor.level();var input=BotInput.of(actor);var pack=MacePack.LIVE.get(actor.getUUID());
            var snap=pack==null?null:pack.snap;var damage=actor.getLastDamageSource();
            var connection=(io.github.noncontextual.playerecho.mixin.ServerPlayNetworkHandlerAccessor)actor.connection;
            double delta=actor.position().distanceTo(previousPosition);
            String frame=String.format(java.util.Locale.ROOT,"mode=%s now=%d gap=%d actorAge=%d world=%s/%d sameWorld=%s previous=%s actual=%s delta=%.9f previousVelocity=%s velocity=%s yaw=%.5f pitch=%.5f pose=%s ground=%s gliding=%s hp=%.3f absorption=%.3f hurt=%d damage=%s attacker=%s slot=%s Net={%s} HEADtick=%s HEADworldSame=%s input=%s appliedForward=%d rocketUsed=%d boostPresence=%d snapTick=%d snapPos=%s snapVelocity=%s correctionId=%d pendingCorrection=%s",
                    mode,now,previousNativeTick<0?-1:now-previousNativeTick,actor.tickCount,world.dimension().identifier(),System.identityHashCode(world),world==previousWorld,
                    previousPosition,actor.position(),delta,previousVelocity,actor.getDeltaMovement(),actor.getYRot(),actor.getXRot(),actor.getPose(),actor.onGround(),actor.isFallFlying(),actor.getHealth(),actor.getAbsorptionAmount(),actor.hurtTime,damage,damage==null?null:damage.getEntity(),
                    pack==null?"absent":pack.slot.state(),ElytraNet.describe(actor),BrainProbe.legacyOf(input,"headTick",Integer.class),BrainProbe.legacyOf(input,"headWorld",Object.class)==world,input.frame(),input.appliedForward,
                    actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET))-rocketBefore,snap==null?-1:snap.self.fireworkBoostLeft,snap==null?-1:snap.tick,snap==null?null:snap.self.pos,snap==null?null:snap.self.vel,connection.fakesoldiers$teleportId(),connection.fakesoldiers$pendingPosition());
            if(continuityFrames.size()==8)continuityFrames.removeFirst();continuityFrames.addLast(frame);
            if(!(delta<6))for(String observed:continuityFrames)SoldierGameTests.log("AC-NET-CONTINUITY-RING %s",observed);
            previousNativeTick=now;previousWorld=world;previousVelocity=actor.getDeltaMovement();
        }
        void ordinaryRecoveryPressure(ServerPlayer actor,MacePack pack,long now){
            if(ordinaryPressureAt<0&&seen!=null&&seen.committed()&&pack.slot.recoveryForNet()&&!ElytraNet.active(actor)
                    &&actor.isFallFlying()&&ElytraNet.isElytra(actor.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST))
                    &&ctx.relativeVec(actor.position()).y>70&&NetRecoveryFlightProbe.ordinaryBodyGranted(actor)&&!InventoryInput.inventoryBusy(actor)&&actor.containerMenu==actor.inventoryMenu
                    &&actor.inventoryMenu.getCarried().isEmpty()&&pack.snap!=null&&pack.snap.tick==now&&pack.snap.inv.slotLock==0){
                int chest=pack.snap.mace.chestHotbar;
                if(chest<0||chest>8||ItemCaps.glider(actor.getInventory().getItem(chest)))throw new IllegalStateException("ordinary inventory pressure needs the real returned chestplate hotbar slot");
                if(ElytraNet.danger(actor)==null)throw new IllegalStateException("ordinary source must be above the original genuine no-support scan window");
                var wings=actor.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).copy();var armor=actor.getInventory().getItem(chest).copy();
                pressureChest=armor.getItem();pressureWings=countItem(actor,Items.ELYTRA);pressureChests=countItem(actor,pressureChest);
                if(armor.isEmpty())throw new IllegalStateException("ordinary pressure cannot invent chestplate gear");
                NetRecoveryFlightProbe.armInventoryPressure(actor);
                // Explicit inventory pressure: the real handler swaps existing gear, never a gliding/velocity flag.
                actor.inventoryMenu.clicked(6,chest,ClickType.SWAP,actor);
                if(!ItemStack.isSameItemSameComponents(wings,actor.getInventory().getItem(chest))
                        ||!ItemStack.isSameItemSameComponents(armor,actor.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST))
                        ||!actor.inventoryMenu.getCarried().isEmpty()||actor.containerMenu!=actor.inventoryMenu
                        ||countItem(actor,Items.ELYTRA)!=pressureWings||countItem(actor,pressureChest)!=pressureChests)
                    throw new IllegalStateException("real native chest/wing SWAP must conserve both actual items, handler and empty cursor");
                ordinaryPressureAt=now;
                // Keep the real inventory open through its native OPENING tick so Recovery cannot re-equip before native glide validation sees the lost wing.
                BotInput.of(actor).screen().requestOpen();
                SoldierGameTests.log("AC-NET-ORDINARY-INVENTORY pressureAt=%d source=%d recoveryStart=%d airStart=%d actualActor=%s actualGlidingBeforeNative=%s handler=%d cursorEmpty=%s wings=%d chest=%d",now,System.identityHashCode(NetRecoveryFlightProbe.LIVE.get(actor.getUUID()).pressureSource),NetRecoveryFlightProbe.LIVE.get(actor.getUUID()).pressureRecoveryClock,NetRecoveryFlightProbe.LIVE.get(actor.getUUID()).pressureAirClock,ctx.relativeVec(actor.position()),actor.isFallFlying(),actor.containerMenu.containerId,actor.inventoryMenu.getCarried().isEmpty(),pressureWings,pressureChests);
            }
            if(ordinaryPressureAt<0)return;
            var offer=pack.hook.netOffer();
            if(offer!=null&&offer!=seen&&(ordinaryOffer==null||ordinaryOffer.cancelled()&&!ordinaryOffer.committed()))ordinaryOffer=offer;
            if(ordinaryOffer==null)return;
            ordinaryAdopted|=ordinaryOffer.adopted();ordinaryPrimed|=ordinaryOffer.initialized();
            var input=BotInput.of(actor);
            if(offer==ordinaryOffer&&ordinaryOffer.initialized()&&!ordinaryOffer.committed()&&pack.slot.ownsNet(ordinaryOffer)
                    &&pack.snap.tick==now&&MaceAir.Lift.ELYTRA.key.equals(input.lookBy)&&MaceAir.Lift.ELYTRA.key.equals(input.moveBy)
                    &&input.guard.plan!=null&&input.guard.plan.flight()&&"netDivePending".equals(input.guard.plan.why())){
                ordinaryGrant=true;ordinaryNetBeforeCommit|=ElytraNet.active(actor)&&input.netActive;
            }
            if(ordinaryOffer.committed()){
                if(ElytraNet.active(actor)||input.netActive)throw new IllegalStateException("second receiver committed before native Net released its body");
                if(ordinaryCommitAt<0){ordinaryCommitAt=now;ordinaryCommittedPos=actor.position();NetRecoveryFlightProbe.expectReceiver(actor,ordinaryOffer.receiver());}
            }
        }
        public void close(){
            if(closed)return;closed=true;if(active==this)active=null;
            try{
                if(identity!=null)NetRecoveryFlightProbe.LIVE.remove(identity);
                if(dragon!=null)dragon.discard();
                for(var chunk:forced)ctx.getLevel().setChunkForced(chunk.x,chunk.z,false);
            }finally{
            BotUnit.testSeed=oldSeed;GlobalRng.set(oldRng);io.github.noncontextual.playerecho.brain.BrainSystem.lod=oldLod;
            ElytraNet.ENABLED=oldNet;ElytraNet.CHAIN=oldChain;
            if(overrides==null)WorldState.root().remove(KitStore.KEY);else WorldState.root().add(KitStore.KEY,overrides);
            if(era==null)WorldState.root().remove(LeaderArmy.PRESET_KEY);else WorldState.root().add(LeaderArmy.PRESET_KEY,era);
            }
        }
    }
    /** Test-only observation of native gates; never changes a controller field or grant. */
    private static String nativeGates(ServerPlayer actor){
        {
            var net=((java.util.Map<?,?>)BrainProbe.legacyOf(ElytraNet.class,"STATE",java.util.Map.class)).get(actor.getUUID());if(net==null)return "absent";
            var result=new StringBuilder();
            for(String name:new String[]{"step","deployed","evadeFrom","refill","steeredAt","pendingDive","landingHeightKnown","fallbackCommitted"}){
                var value=BrainProbe.legacyOf(net,name,Object.class);
                if(value instanceof DiveTransfer transfer)value="adopted="+transfer.adopted()+",prime="+transfer.initialized()+",cancel="+transfer.cancelled()+",commit="+transfer.committed();
                result.append(name).append('=').append(value).append(';');
            }
            return result.toString();
        }
    }
    private static void verifyStrikeObservation(GameTestHelper ctx,ServerPlayer actor,EnderDragon dragon,String life){
        var builder=new io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder();
        var snap=new io.github.noncontextual.playerecho.brain.core.Snapshot();long tick=actor.level().getServer().getTickCount();
        builder.delay(new io.github.noncontextual.playerecho.brain.core.ViewDelay(0,new io.github.noncontextual.playerecho.brain.core.Dist.Fixed(5),20),Rng.seeded(1),new io.github.noncontextual.playerecho.brain.perception.Seen(55,35));
        builder.dragonStrike(true,life);
        builder.build(snap,tick,actor,dragon,false,0,BotInput.of(actor).report,3,null,false);
        ctx.assertTrue(snap.target()!=null,"visible dragon must be in the snapshot: "+io.github.noncontextual.playerecho.brain.perception.LosCache.explain(actor,dragon));
        var observed=snap.target().dragonStrike;
        Vec3 remembered=snap.target().pos;
        ctx.assertTrue(snap.target().visible&&observed!=null,"actual visible builder must supply attack geometry");
        var past=io.github.noncontextual.playerecho.brain.perception.WorldTape.at(dragon,tick,tick-5);
        ctx.assertTrue(past.tick<tick&&observed.frame()==past.tick&&observed.parts().equals(past.dragonParts),"delayed attack geometry must use exact recorded part boxes from its historical frame");
        var part=io.github.noncontextual.playerecho.brain.core.DragonStrikeView.nearest(past.dragonParts,new Vec3(actor.getEyePosition().x,actor.getEyePosition().y,actor.getEyePosition().z),past.dragonPerched);
        ctx.assertTrue(part!=null&&snap.target().pos.equals(part.feet())&&snap.target().eye.equals(part.center()),"ordinary aiming and strike protection must use the same historical pose");
        var previous=io.github.noncontextual.playerecho.brain.perception.WorldTape.at(dragon,tick,past.tick-1);
        if(previous.tick==past.tick-1)for(var old:previous.dragonParts)if(old.name().equals(part.name())){
            ctx.assertTrue(snap.target().estVel.equals(part.feet().sub(old.feet())),"observed velocity must compare the same named part across consecutive historical frames");break;
        }
        builder.build(snap,tick,actor,dragon,false,0,BotInput.of(actor).report,3,remembered,true);
        ctx.assertTrue(!snap.target().visible&&snap.target().dragonStrike==observed,"label-only body must retain the exact last legal geometry without resampling");
        builder.dragonStrike(true,life+"-next");
        builder.build(snap,tick,actor,dragon,false,0,BotInput.of(actor).report,3,remembered,true);
        ctx.assertTrue(snap.target().dragonStrike==null,"a new life cannot inherit concealed geometry");
        builder.dragonStrike(true,life);
        builder.build(snap,tick,actor,dragon,false,0,BotInput.of(actor).report,3,null,false);
        builder.build(snap,tick,actor,null,false,0,BotInput.of(actor).report,3,null,false);
        builder.build(snap,tick,actor,dragon,false,0,BotInput.of(actor).report,3,remembered,true);
        ctx.assertTrue(snap.target().dragonStrike==null,"losing and reacquiring a hidden target must not revive an old strike observation");
        builder.dragonStrike(false,life);
        builder.build(snap,tick,actor,dragon,false,0,BotInput.of(actor).report,3,null,false);
        ctx.assertTrue(snap.target().dragonStrike==null,"ordinary noncombat perception must not allocate dragon strike geometry");
    }
    private static String coordinate(double value){return java.math.BigDecimal.valueOf(value).toPlainString();}

    private static int countItem(ServerPlayer actor,net.minecraft.world.item.Item item){
        int count=0;for(int i=0;i<actor.getInventory().getContainerSize();i++){var stack=actor.getInventory().getItem(i);if(stack.is(item))count+=stack.getCount();}
        var cursor=actor.inventoryMenu.getCarried();return count+(cursor.is(item)?cursor.getCount():0);
    }
    private static int count(ServerPlayer actor,ItemStack needle){
        int total=0;var inv=actor.getInventory();
        for(int i=0;i<inv.getContainerSize();i++)if(ItemStack.isSameItemSameComponents(inv.getItem(i),needle))total+=inv.getItem(i).getCount();
        var cursor=actor.inventoryMenu.getCarried();if(ItemStack.isSameItemSameComponents(cursor,needle))total+=cursor.getCount();
        return total;
    }
    private static void run(GameTestHelper ctx,Mode mode){
        hooks();var f=new Fixture(ctx,mode);int[] phase={0};
        LeaderPanelGameTests.run(ctx,"gt_net_"+mode.name().toLowerCase(java.util.Locale.ROOT),(leader,tick)->{
            try{
                if(f.failure!=null)throw f.failure;
                var current=f.name==null?null:f.server.getPlayerList().getPlayerByName(f.name);
                ctx.assertTrue(tick<(mode==Mode.STANDOFF?895:820),"native Net handoff exceeded its bounded fixture: "+(current==null?"no actor":ElytraNet.describe(current)));
                if(phase[0]==0){
                    if(tick<3)return false;
                    var world=ctx.getLevel();
                    for(int x=0;x<224;x++)for(int z=0;z<80;z++){
                        var pos=ctx.absolutePos(new BlockPos(x,0,z));var chunk=new ChunkPos(pos);
                        if(!world.getForceLoadedChunks().contains(chunk.toLong())&&f.forced.add(chunk))world.setChunkForced(chunk.x,chunk.z,true);
                        world.getChunk(pos);world.setBlock(pos,Blocks.STONE.defaultBlockState(),3);
                    }
                    ctx.assertTrue(Staging.platform(leader)==null,"initialize the genuine staging platform");
                    ctx.assertTrue(GtFixtures.troop(GtStaging.world(leader),GtStaging.cell(leader),-90,TroopFixture.COMMANDER,leader.getUUID(),true,1),"spawn a real default Kit commander");
                    f.name=BotSpawning.lastSpawned;f.owner=leader.getUUID();phase[0]=1;return false;
                }
                var unit=NullArmy.units().get(f.name);var actor=f.server.getPlayerList().getPlayerByName(f.name);
                if(unit==null||actor==null)return false;
                if(phase[0]==1){
                    ctx.assertTrue(BrainProbe.of(unit).legacy("command.held()",Boolean.class),"configure only the genuine staged actor");
                    for(String skill:new String[]{"glide","maceSmash","armorSwap","firework"})unit.habits.profile().override("tier."+skill,3);
                    actor.setHealth(actor.getMaxHealth());actor.getFoodData().setFoodLevel(20);actor.fallDistance=0;
                    f.identity=actor.getUUID();f.life=unit.incarnation;
                    f.rocketBefore=actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET));
                    ctx.assertTrue(BotSpawning.release(f.server,f.name,ctx.getLevel(),ctx.absoluteVec(new net.minecraft.world.phys.Vec3(40.5,90,40.5)),-90,null),"only the initial real deployment places the actor in air");
                    if(mode==Mode.NO_STRIKE||mode==Mode.OBSERVE){
                        f.dragon=ctx.spawn(EntityType.ENDER_DRAGON,new net.minecraft.world.phys.Vec3(40.5,20,40.5));
                        f.dragon.getPhaseManager().setPhase(EnderDragonPhase.HOVERING);f.dragon.setSilent(true);
                        io.github.noncontextual.playerecho.brain.perception.WorldTape.at(f.dragon,f.server.getTickCount(),f.server.getTickCount());
                    }
                    f.released=f.server.getTickCount();f.previousPosition=actor.position();f.previousVelocity=actor.getDeltaMovement();f.previousWorld=actor.level();f.previousNativeTick=f.released;NetRecoveryFlightProbe.track(actor);active=f;phase[0]=2;
                    SoldierGameTests.log("AC-NET-DIVE mode=%s seedEpoch=%d actualSeedEpoch=%d uuid=%s life=%s origin=%s actor=%s dragonAbs=%s dragonRelative=%s",mode,Fixture.SEED,unit.seedEpoch,f.identity,f.life,ctx.absoluteVec(net.minecraft.world.phys.Vec3.ZERO),ctx.relativeVec(actor.position()),f.dragon==null?"await-mounted-recovery":f.dragon.position(),f.dragon==null?"await-mounted-recovery":ctx.relativeVec(f.dragon.position()));
                    return false;
                }
                ctx.assertTrue(actor.isAlive()&&actor.getUUID().equals(f.identity)&&unit.incarnation.equals(f.life),"keep the original living incarnation");
                f.observeContinuity(actor,f.server.getTickCount());
                ctx.assertTrue(actor.position().distanceTo(f.previousPosition)<6,"all post-deployment flight positions must remain native and continuous");
                f.previousPosition=actor.position();
                if(mode==Mode.OBSERVE){
                    if(f.server.getTickCount()-f.released<8)return false;
                    LeaderOrderGameTests.look(actor,f.dragon.getEyePosition());
                    verifyStrikeObservation(ctx,actor,f.dragon,unit.incarnation);
                    SoldierGameTests.log("AC-DRAGON-OBSERVATION PASS actualHistoricalParts=true samePartVelocity=true");
                    f.close();return true;
                }
                if(mode==Mode.NO_STRIKE){
                    var pack=BrainProbe.of(unit).legacy("shadow.mace",MacePack.class);var in=BotInput.of(actor);
                    ctx.assertTrue(BrainProbe.of(unit).legacy("command.hunt()",java.util.UUID.class)==null&&!pack.slot.busy(),"no attack command or accepted combat macro may exist");
                    ctx.assertTrue(actor.getY()-f.dragon.getY()>40,"counterexample must remain vertically far above the dragon");
                    boolean oldProjection=false;
                    for(var part:f.dragon.getSubEntities()){
                        var b=part.getBoundingBox();double dx=Math.max(0,Math.max(b.minX-actor.getX(),actor.getX()-b.maxX));
                        double dz=Math.max(0,Math.max(b.minZ-actor.getZ(),actor.getZ()-b.maxZ));
                        oldProjection|=Math.hypot(dx,dz)<=2.5&&actor.getY()>b.minY&&actor.getDeltaMovement().y<0;
                    }
                    if(actor.getDeltaMovement().y>=0)return false;
                    ctx.assertTrue(oldProjection,"calibrate the original world-dragon projection false-positive");
                    ctx.assertTrue(!ElytraNet.striking(actor),"unowned ordinary fall must not impersonate a strike");
                    ctx.assertTrue(f.server.getTickCount()-f.released<12,"native Net must start within the original reaction window");
                    var receipt=NetRecoveryFlightProbe.LIVE.get(actor.getUUID());
                    if(!ElytraNet.active(actor)||!in.netActive||receipt==null||receipt.netHeadTick!=f.server.getTickCount())return false;
                    SoldierGameTests.log("AC-NET-NO-STRIKE PASS oldProjection=%s acceptedCombat=%s nativeHead=%d net=%s",oldProjection,pack.slot.busy(),receipt.netHeadTick,ElytraNet.describe(actor));
                    f.close();return true;
                }
                if(f.dragon==null){ctx.assertTrue(f.server.getTickCount()-f.released<40,"setup must observe real mounted Recovery before spawning and issuing ATTACK");return false;}
                if(mode==Mode.STANDOFF&&f.watchFrom>=0){
                    long now=f.server.getTickCount();net.minecraft.world.phys.Vec3 v=actor.getDeltaMovement();
                    if(v.horizontalDistance()>0.3){
                        double h=Math.atan2(v.z,v.x);
                        if(!Double.isNaN(f.watchHeading))f.watchTurn+=(h-f.watchHeading+Math.PI*3)%(Math.PI*2)-Math.PI;
                        f.watchHeading=h;
                    }
                    double laps=Math.abs(f.watchTurn)/(Math.PI*2);
                    if((now-f.watchFrom)%20==0)SoldierGameTests.log("AC-NET-STANDOFF t+%d pos=%s v=%.2f turns=%.2f net=%s",now-f.watchFrom,ctx.relativeVec(actor.position()),v.horizontalDistance(),laps,ElytraNet.describe(actor));
                    ctx.assertTrue(laps<STANDOFF_TURNS,String.format(java.util.Locale.ROOT,"a netted flyer that cannot chain circled %.2f turns in %d ticks with the dragon visible: %s",laps,now-f.watchFrom,ElytraNet.describe(actor)));
                    if(ElytraNet.active(actor)&&now-f.watchFrom<STANDOFF_WATCH)return false;
                    SoldierGameTests.log("AC-NET-STANDOFF PASS ticks=%d turns=%.2f netActive=%s pos=%s",now-f.watchFrom,laps,ElytraNet.active(actor),ctx.relativeVec(actor.position()));
                    f.close();return true;
                }
                if(mode==Mode.UNSEEN_STEER||mode==Mode.SEEN_STEER||mode==Mode.STANDOFF){
                    long now=f.server.getTickCount();var pack=BrainProbe.of(unit).legacy("shadow.mace",MacePack.class);var input=BotInput.of(actor);
                    ctx.assertTrue(now-f.released<(mode==Mode.STANDOFF?300:160),"actual Net steering authority probe did not reach its real native flight window");
                    var receipt=NetRecoveryFlightProbe.LIVE.get(actor.getUUID());
                    if(mode==Mode.SEEN_STEER&&f.commit>=0){
                        if(receipt==null||receipt.receiverHeads<1)return false;
                        ctx.assertTrue(f.seen!=null&&f.seen.committed()&&!f.seen.cancelled()&&f.adopted&&f.primed&&f.realGrant&&f.netBeforeCommit,"visible control must use the real original prepare/adopt/prime/grant/native commit contract");
                        ctx.assertTrue(!ElytraNet.active(actor)&&!input.netActive&&ElytraNet.lastChain(actor.getUUID())>=f.commit-1,"a legitimate receiver now owns the physical body");
                        SoldierGameTests.log("AC-NET-STEER-AUTHORITY mode=%s oracle=authorizedReceiver actualReceiverHeads=%d commit=%d",mode,receipt.receiverHeads,f.commit);
                        f.close();return true;
                    }
                    if(now<=f.steerSpawnAt||receipt==null||receipt.netHeadTick!=now)return false;
                    if(!ElytraNet.active(actor)||!actor.isFallFlying()||!input.netActive||pack.snap==null||now-pack.snap.tick>1)return false;
                    {
                        var net=((java.util.Map<?,?>)BrainProbe.legacyOf(ElytraNet.class,"STATE",java.util.Map.class)).get(actor.getUUID());
                        if(BrainProbe.legacyOf(net,"steeredAt",Long.class)!=now)return false;
                        if(f.steerTrigger<0)f.steerTrigger=BrainProbe.legacyOf(net,"trigger",Long.class);
                        ctx.assertTrue(BrainProbe.legacyOf(net,"trigger",Long.class)==f.steerTrigger,"perception changes cannot create a new rescue source clock");
                        var view=pack.snap.target();
                        if(mode==Mode.UNSEEN_STEER){
                            ctx.assertTrue(BrainProbe.of(unit).legacy("command.hunt()",java.util.UUID.class)==null,"hidden fixture must not issue an explicit hunt");
                            var swirls=f.dragon.getEntityData().get(io.github.noncontextual.playerecho.mixin.LivingEntityAccessor.fakesoldiers$potionSwirls());
                            SoldierGameTests.log("AC-NET-STEER-WALL mode=%s tick=%d invisible=%s hidden=%s swirls=%s glowing=%s gear=%s/%s/%s/%s/%s/%s detectable=%s LOS=%s actualTarget=%s snapshotId=%d visible=%s hunt=%s nativeNetHead=%d spawnAt=%d since=%d",mode,now,f.dragon.isInvisible(),Visibility.hidden(actor,f.dragon),swirls,f.dragon.isCurrentlyGlowing(),f.dragon.getMainHandItem(),f.dragon.getOffhandItem(),f.dragon.getItemBySlot(EquipmentSlot.HEAD),f.dragon.getItemBySlot(EquipmentSlot.CHEST),f.dragon.getItemBySlot(EquipmentSlot.LEGS),f.dragon.getItemBySlot(EquipmentSlot.FEET),Visibility.detectable(actor,f.dragon),actor.hasLineOfSight(f.dragon),unit.target,view==null?-1:view.id,view!=null&&view.visible,BrainProbe.of(unit).legacy("command.hunt()",java.util.UUID.class),receipt.netHeadTick,f.steerSpawnAt,BrainProbe.legacyOf(net,"evadeFrom",Long.class));
                            ctx.assertTrue(!actor.hasLineOfSight(f.dragon)&&unit.target!=f.dragon&&(view==null||view.id!=f.dragon.getId()||!view.visible),"actual opaque wall must prevent acquisition; no visibility flag or target may be forged");
                            ctx.assertTrue(actor.distanceTo(f.dragon)<24,"real hidden dragon must still be within the original evade range");
                            ctx.assertTrue(BrainProbe.legacyOf(net,"evadeFrom",Long.class)<0,"actual native steer must not use an unacquired hidden dragon position to arm escape LOOK/USE");
                        }else{
                            // STANDOFF 只要龙被看见、被当成目标就开始看（背不背龙不要紧，守候的条件里没有它）
                            if(unit.target!=f.dragon||view==null||view.id!=f.dragon.getId()||!view.visible||mode!=Mode.STANDOFF&&BrainProbe.legacyOf(net,"evadeFrom",Long.class)<0)return false;
                        }
                        if(mode==Mode.STANDOFF){
                            f.watchFrom=now;
                            SoldierGameTests.log("AC-NET-STANDOFF watch from=%d pos=%s dragon=%s chainOff=%s",now,ctx.relativeVec(actor.position()),ctx.relativeVec(f.dragon.position()),!ElytraNet.CHAIN);
                            return false;
                        }
                        if(++f.steerHeads<(mode==Mode.SEEN_STEER?1:3))return false;
                        SoldierGameTests.log("AC-NET-STEER-AUTHORITY mode=%s nativeHeads=%d trigger=%d since=%d actualGlide=%s target=%s visible=%s yaw=%.2f pitch=%.2f",mode,f.steerHeads,f.steerTrigger,BrainProbe.legacyOf(net,"evadeFrom",Long.class),actor.isFallFlying(),unit.target,view!=null&&view.visible,input.yaw,input.pitch);
                        f.close();return true;
                    }
                }
                ctx.assertTrue(f.recoveryObservedAt>=f.released&&f.attackIssuedAt>=f.recoveryObservedAt,"actual mounted source must precede the real ATTACK");
                if(tick%40==0)SoldierGameTests.log("AC-NET-DIVE %s t%d pos=%s target=%s dragon=%s phase=%s mode=%s token=%s/%s/%s recovery=%s/%s net=%s inputs=%s/%s",mode,tick,ctx.relativeVec(actor.position()),unit.target,ctx.relativeVec(f.dragon.position()),f.dragon.getPhaseManager().getCurrentPhase().getPhase(),BrainProbe.of(unit).legacy("shadow.mace.slot.state()",String.class),f.seen!=null&&f.seen.adopted(),f.seen!=null&&f.seen.initialized(),f.seen!=null&&f.seen.committed(),BrainProbe.of(unit).legacy("shadow.mace.recovery.active()",Boolean.class),BrainProbe.of(unit).legacy("shadow.mace.recovery.owned()",Boolean.class),ElytraNet.describe(actor),BotInput.of(actor).lookBy,BotInput.of(actor).moveBy);
                if(tick%20==0)try{
                    var cls=io.github.noncontextual.playerecho.unit.ElytraNet.class;
                    var stf=cls.getDeclaredField("STATE");stf.setAccessible(true);
                    Object net=((java.util.Map<?,?>)stf.get(null)).get(actor.getUUID());
                    if(net!=null){
                        java.util.function.Function<String,Object> fld=n->{try{var x=cls.getDeclaredField(n);x.setAccessible(true);return x.get(net);}catch(ReflectiveOperationException e){return "?";}};
                        java.util.function.Function<String,Object> st=n->{try{var x=cls.getDeclaredMethod(n,net.minecraft.server.level.ServerPlayer.class);x.setAccessible(true);return x.invoke(null,actor);}catch(ReflectiveOperationException e){return "?"+e;}};
                        var dh=cls.getDeclaredField("diveHandoff");dh.setAccessible(true);Object handoff=dh.get(net);
                        var dk=handoff.getClass().getDeclaredMethod("diveKey",net.minecraft.server.level.ServerPlayer.class);dk.setAccessible(true);
                        var d=f.dragon;
                        SoldierGameTests.log("AC-NET-OFFERGATE t%d evadeFrom=%s pending=%s deployed=%s equipped=%s ready=%s key=%s dy=%.1f dxz=%.1f rockets=%s step=%s hint=%s/%s standoffY=%s standoffTicks=%s pilot=%s dragonY=%.1f",tick,fld.apply("evadeFrom"),fld.apply("pendingDive"),fld.apply("deployed"),
                                st.apply("chainEquipped"),st.apply("chainReady"),dk.invoke(handoff,actor)!=null,actor.getY()-d.getBoundingBox().minY,Math.hypot(d.getX()-actor.getX(),d.getZ()-actor.getZ()),st.apply("rockets"),
                                fld.apply("step"),fld.apply("landingHint"),fld.apply("landingHeightKnown"),fld.apply("standoffY"),fld.apply("standoffTicks"),
                                fld.apply("pilot") instanceof io.github.noncontextual.playerecho.brain.core.NetPilot pl?pl.phase():"-",d.getBoundingBox().minY);
                    }
                }catch(ReflectiveOperationException e){SoldierGameTests.log("AC-NET-OFFERGATE probe %s",e);}
                if(tick%40==0){
                    var pack=MacePack.LIVE.get(actor.getUUID());
                    if(pack!=null&&pack.snap!=null){
                        var snap=pack.snap;var in=BotInput.of(actor);
                        SoldierGameTests.log("AC-NET-LANDING mode=%s t%d snapAge=%d y=%.3f ground=%.3f h=%.3f vy=%.3f hv=%.3f pitch=%.2f inputPitch=%.2f ahead=%s boost=%d macro=%s",mode,tick,f.server.getTickCount()-snap.tick,actor.getY(),snap.mace.groundY,snap.mace.height(actor.getY()),actor.getDeltaMovement().y,actor.getDeltaMovement().horizontalDistance(),actor.getXRot(),in.pitch,snap.descend.aheadBlocked,snap.self.fireworkBoostLeft,pack.slot.state());
                    }
                }
                ctx.assertTrue(mode==Mode.SAFETY||mode==Mode.ORDINARY&&f.seen!=null&&f.seen.committed()||f.server.getTickCount()-f.released<500||f.commit>=0||f.intervention>=0,"setup failure: normal Brain and native Net never produced a primed flight grant");
                if(mode==Mode.ORDINARY){
                    var receipt=NetRecoveryFlightProbe.LIVE.get(actor.getUUID());
                    ctx.assertTrue(f.ordinaryPressureAt>=0||f.server.getTickCount()-f.released<300,"setup must naturally reach real high ordinary Recovery before inventory pressure");
                    ctx.assertTrue(f.ordinaryPressureAt<0||f.ordinaryCommitAt>=0||f.server.getTickCount()-f.ordinaryPressureAt<250,"ordinary Net lease did not lead to a fresh native receiver within its bounded pressure episode (probe failure="+(receipt==null?"no receipt":receipt.failure)+")");
                    if(f.ordinaryCommitAt<0||receipt==null||receipt.receiverHeads<3)return false;
                    ctx.assertTrue(receipt.failure==null&&receipt.accepted>0&&receipt.acceptedAt>f.ordinaryPressureAt,"observe actual native LOOK+MOVE acceptance after the genuine old source and handler SWAP: failure="+receipt.failure+" accepted="+receipt.accepted+" acceptedAt="+receipt.acceptedAt+" pressureAt="+f.ordinaryPressureAt);
                    ctx.assertTrue(receipt.source==receipt.pressureSource&&receipt.sourceRecoveryClock==receipt.pressureRecoveryClock&&receipt.sourceAirClock==receipt.pressureAirClock,"same original source id and clocks must survive the native Net lease");
                    ctx.assertTrue(receipt.pressureMenuAt>f.ordinaryPressureAt&&receipt.nativeWingStoppedAt>f.ordinaryPressureAt&&receipt.nativeRedeployedAt>=receipt.nativeWingStoppedAt&&f.ordinaryCommitAt>receipt.acceptedAt,"observe actual inventory opening, real native wing stop, redeployment, then later receiver commit");
                    ctx.assertTrue(f.ordinaryAdopted&&f.ordinaryPrimed&&f.ordinaryGrant&&f.ordinaryNetBeforeCommit,"second receiver must traverse original prepare/adopt/prime/grant/native commit");
                    ctx.assertTrue(!BrainProbe.of(unit).legacy("shadow.mace.slot.netRecoveryOwned()",Boolean.class)&&!ElytraNet.active(actor)&&!BotInput.of(actor).netActive,"accepted second receiver must be the sole actual body owner, with its old source lease retired");
                    ctx.assertTrue(!BrainProbe.of(unit).legacy("shadow.mace.slot.netRecoveryOwned()",Boolean.class)&&!ElytraNet.active(actor)&&!BotInput.of(actor).netActive,"accepted second receiver must be the sole actual body owner, with its old source lease retired");
                    ctx.assertTrue(actor.position().distanceTo(f.ordinaryCommittedPos)>2,"three real receiver HEADs must produce actual body movement");
                    ctx.assertTrue(actor.containerMenu==actor.inventoryMenu&&actor.inventoryMenu.getCarried().isEmpty()
                            &&countItem(actor,Items.ELYTRA)==f.pressureWings&&countItem(actor,f.pressureChest)==f.pressureChests,"handler/cursor and actual chest/wing items remain conserved after pressure and rescue");
                    SoldierGameTests.log("AC-NET-ORDINARY PASS inventoryPressure=true source=%d recoveryStart=%d airStart=%d pressure=%d nativeMenu=%d nativeStop=%d nativeRedeploy=%d nativeAccepted=%d secondCommit=%d receiverHEADs=%d",System.identityHashCode(receipt.source),receipt.sourceRecoveryClock,receipt.sourceAirClock,f.ordinaryPressureAt,receipt.pressureMenuAt,receipt.nativeWingStoppedAt,receipt.nativeRedeployedAt,receipt.acceptedAt,f.ordinaryCommitAt,receipt.receiverHeads);
                }else if(mode==Mode.SAFETY){
                    var damage=actor.getLastDamageSource();
                    ctx.assertTrue(damage==null||!damage.is(net.minecraft.world.damagesource.DamageTypes.FLY_INTO_WALL),"the original no-memory high entry must not take kinetic wall damage");
                    boolean landed=(actor.onGround()||actor.isInWater())&&ctx.relativeVec(actor.position()).y<2;
                    ctx.assertTrue(landed||f.server.getTickCount()-f.released<500,"original 90/58 no-memory rescue did not actually reach real ground before its safety deadline");
                    if(!landed)return false;
                }else if(mode==Mode.COMMIT||mode==Mode.TURN){
                    if(f.commit<0||f.framesAfterCommit<8)return false;
                    ctx.assertTrue(f.recoveryStarted&&f.recoveryTransferred,"real running Recovery must explicitly transfer to the still-owning native Net before preparing the dive");
                    ctx.assertTrue(f.adopted&&f.primed&&f.realGrant&&f.netBeforeCommit,"observe both actual receiver preparation and still-owning Net");
                    ctx.assertTrue(actor.position().distanceTo(f.committedPos)>2,"the accepted controller must actually move the real body");
                    var picks=((java.util.Map<String,Integer>)BrainProbe.of(unit).legacy("shadow.mace.slot.picks()",java.util.Map.class)).getOrDefault("glideSmash",0);
                    if(mode==Mode.TURN)ctx.assertTrue(picks==0,"a lost target at handoff must not trigger a blind dive");
                    else ctx.assertTrue(picks>0,"normal Brain must really start the received macro");
                    ctx.assertTrue(ElytraNet.lastChain(actor.getUUID())>=f.commit-1,"chain record must be written only after native commit");
                    ctx.assertTrue(actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET))>f.rocketBefore,"real native rockets must have propelled the rescue");
                }else{
                    if(f.intervention<0||f.server.getTickCount()-f.intervention<3)return false;
                    ctx.assertTrue(f.seen.cancelled()&&!f.seen.committed(),"the intervened old offer must never commit");
                    ctx.assertTrue(f.recoveryStarted&&f.recoveryTransferred,"negative fixtures must also traverse real Recovery-to-Net ownership transfer");
                    ctx.assertTrue(f.realGrant&&f.netBeforeCommit,"negative intervention follows real primed InputWriter flight grants");
                    ctx.assertTrue(ElytraNet.active(actor),"rejected transfer must retain the existing native rescue owner");
                    if(mode==Mode.TRANSACTION)ctx.assertTrue(count(actor,f.transactionItem)==f.transactionCount,"native pickup/close must conserve the original carried item");
                }
                SoldierGameTests.log("AC-NET-DIVE PASS %s offers=%d commit=%d intervention=%d pos=%s rockets=%d",mode,f.offers,f.commit,f.intervention,ctx.relativeVec(actor.position()),actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET))-f.rocketBefore);
                f.close();return true;
            }catch(RuntimeException ex){f.close();throw ex;}
        });
    }
}
