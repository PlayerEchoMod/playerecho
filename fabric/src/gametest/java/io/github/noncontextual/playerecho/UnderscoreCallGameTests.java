package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.unit.Soldier;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.deploy.DeploymentFixtures;
import io.github.noncontextual.playerecho.unit.UnitFixtures;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.army.HornControl;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.deploy.DeploymentClaims;
import io.github.noncontextual.playerecho.deploy.GlideCall;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import io.github.noncontextual.playerecho.unit.ElytraNet;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.Stance;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.move.FlightRoutes;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

public class UnderscoreCallGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_call_local", structure = "fakesoldiers-gametest:arena_call", maxTicks = 1500)
    public void existingRoleFliesToCaller(GameTestHelper ctx) { recall(ctx, false); }

    @GameTest(environment = "fakesoldiers-gametest:ac_call_cross", structure = "fakesoldiers-gametest:arena_call", maxTicks = 1500)
    public void crossWorldEntryOpensRealWings(GameTestHelper ctx) { recall(ctx, true); }

    @GameTest(environment = "fakesoldiers-gametest:ac_horn_sequence", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void boundStealthFirstThenRecallDuringReveal(GameTestHelper ctx) {
        int[] phase = {0};
        java.util.UUID[] actorId = {null}; String[] life = {null};
        Vec3[] before = {null};
        LeaderPanelGameTests.run(ctx, "gt_horn_sequence", (leader, tick) -> {
            var world = ctx.getLevel(); var server = world.getServer();
            if (phase[0] == 0) {
                if (tick < 3) return false;
                for (int x = 0; x < 80; x++) for (int z = 0; z < 80; z++)
                    world.setBlock(ctx.absolutePos(new BlockPos(x, 0, z)), Blocks.STONE.defaultBlockState(), 3);
                ctx.assertTrue(Staging.platform(leader) == null && GtFixtures.troop(GtStaging.world(leader), GtStaging.cell(leader), 0,
                        TroopFixture.SOLDIER, leader.getUUID(), true, 4), "stage a separate stealth soldier");
                ctx.assertTrue(GtFixtures.spawn(world, ctx.absoluteVec(new Vec3(65.5, 1, 40.5)),
                        0, GtFixtures.UNDERSCORE, leader.getUUID(), true, -1), "hold the existing role far from the leader");
                phase[0] = 1; return false;
            }
            var unit = NullArmy.units().get(GtFixtures.UNDERSCORE.nick());
            var soldier = NullArmy.units().entrySet().stream().filter(row -> LeaderArmy.nul().squadOf(row.getKey()) == 4).findFirst().orElse(null);
            if (unit == null || soldier == null) return false;
            var actor = server.getPlayerList().getPlayer(unit.id);
            var hidden = server.getPlayerList().getPlayer(soldier.getValue().id);
            var horn = leader.getMainHandItem();
            if (phase[0] == 1) {
                ctx.assertTrue(StealthDeployment.prepareBatch(leader, ContentRegistry.NULL, java.util.Set.of(4)).startsWith("已分配"), "bind the real staged soldier");
                leader.closeContainer();
                leader.getInventory().setItem(9, leader.getMainHandItem().copy());
                horn = KitFind.leaderHorn(server); leader.setItemInHand(InteractionHand.MAIN_HAND, horn);
                actorId[0] = unit.id; life[0] = unit.incarnation; before[0] = actor.position();
                ctx.assertTrue(actor.distanceToSqr(leader) > 64 && HornControl.mode(leader, LeaderArmy.nul()).equals("stealth"), "far role must not bypass the first bound stealth blow");
                var heldHorn = horn;
                LeaderPanelGameTests.rejectWorldWrites(ctx, () -> leader.gameMode.useItem(leader, world, heldHorn, InteractionHand.MAIN_HAND));
                ctx.assertTrue(HornControl.mode(leader, LeaderArmy.nul()).equals("stealth") && !DeploymentFixtures.active() && !GlideCall.any(), "failed choice save must preserve first-blow priority");
                phase[0] = 2; return false;
            }
            if (phase[0] == 2) {
                if (leader.getCooldowns().isOnCooldown(horn)) return false;
                HornControl.preferences(leader).addProperty("targetKind", "player");
                HornControl.preferences(leader).addProperty("targetPlayer", "not-a-player");
                ctx.assertTrue(leader.gameMode.useItem(leader, world, horn, InteractionHand.MAIN_HAND).consumesAction(), "native blow must attempt the bound batch");
                // OR1126 #82（作者 11-27「继续试投送（现行）」）
                ctx.assertTrue(!DeploymentFixtures.active() && StealthDeployment.ready(leader, ContentRegistry.NULL) == 1 && HornControl.mode(leader, LeaderArmy.nul()).equals("stealth"), "a rejected target keeps the next blow on stealth delivery: active=" + DeploymentFixtures.active() + " ready=" + StealthDeployment.ready(leader, ContentRegistry.NULL) + " mode=" + HornControl.mode(leader, LeaderArmy.nul()) + " pending=" + LeaderNotify.pending(leader));
                String binding = StealthDeployment.binding(leader, ContentRegistry.NULL);
                HornControl.preferences(leader).remove("targetKind"); HornControl.preferences(leader).remove("targetPlayer");
                ctx.assertTrue(StealthDeployment.prepareBatch(leader, ContentRegistry.NULL, java.util.Set.of(4)).startsWith("已分配")
                        && !StealthDeployment.binding(leader, ContentRegistry.NULL).equals(binding) && HornControl.mode(leader, LeaderArmy.nul()).equals("stealth"), "rebinding must restore first-blow priority even when the prepared batch id is reused");
                phase[0] = 3; return false;
            }
            if (phase[0] == 3) {
                if (leader.getCooldowns().isOnCooldown(horn)) return false;
                ctx.assertTrue(leader.gameMode.useItem(leader, world, horn, InteractionHand.MAIN_HAND).consumesAction() && DeploymentFixtures.active(), "first blow after rebind must really deploy stealth");
                HornControl.afterBlow(leader, InteractionHand.MAIN_HAND, horn);
                ctx.assertTrue(!GlideCall.any() && BrainProbe.of(unit).legacy("command.held()",Boolean.class) && actor.position().distanceTo(before[0]) < .01
                        && EquipmentEscrow.held(hidden), "duplicate callback must not recall the role or reveal the soldier");
                phase[0] = 4; return false;
            }
            if (phase[0] == 4) {
                if (leader.getCooldowns().isOnCooldown(horn)) return false;
                ctx.assertTrue(DeploymentFixtures.active() && EquipmentEscrow.held(hidden), "second blow fixture must still be in the unarmored wait");
                ctx.assertTrue(leader.gameMode.useItem(leader, world, horn, InteractionHand.MAIN_HAND).consumesAction() && GlideCall.any(), "second native blow must recall the separate role during reveal");
                ctx.assertTrue(EquipmentEscrow.held(hidden) && BrainProbe.of(soldier.getValue()).legacy("command.held()",Boolean.class), "recall must not steal the hidden soldier's body or equipment");
                phase[0] = 5; return false;
            }
            ctx.assertTrue(actor != null && actor.isAlive() && unit.id.equals(actorId[0]) && unit.incarnation.equals(life[0]), "both horn tasks must retain the original role");
            if (DeploymentFixtures.active() && EquipmentEscrow.held(hidden) && !GtStaging.standing(hidden))
                StealthTestClicks.reveal(leader);
            if (DeploymentFixtures.active() || GlideCall.any()) return false;
            ctx.assertTrue(!EquipmentEscrow.held(hidden) && !BrainProbe.of(soldier.getValue()).legacy("command.held()",Boolean.class) && actor.distanceToSqr(leader) <= 64,
                    "separate reveal and recall tasks must both finish normally");
            return true;
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_call_ground_wing",structure="fakesoldiers-gametest:arena_call",maxTicks=1500)
    public void groundWornDefaultRoleActuallyReturnsAfterHorn(GameTestHelper ctx){groundWornArrival(ctx,true);}

    @GameTest(environment="fakesoldiers-gametest:ac_follow_ground_wing",structure="fakesoldiers-gametest:arena_call",maxTicks=1500)
    public void groundWornDefaultRoleActuallyReturnsByOrdinaryFollowing(GameTestHelper ctx){groundWornArrival(ctx,false);}

    private static void groundWornArrival(GameTestHelper ctx,boolean horn){
        int[] phase={0},started={0},wingAt={-1},frames={0},lookFrames={0},settled={0},rockets={0};
        boolean[] followSent={false};
        java.util.UUID[] identity={null};String[] life={null};Vec3[] previous={null};
        var forced=new java.util.HashSet<net.minecraft.world.level.ChunkPos>();
        LeaderPanelGameTests.run(ctx,horn?"gt_call_worn":"gt_follow_worn",(leader,tick)->{
            var world=ctx.getLevel();var server=world.getServer();
            try{
                if(phase[0]==0){
                    if(tick<3)return false;
                    for(int x=0;x<224;x++)for(int z=0;z<80;z++){
                        var at=ctx.absolutePos(new BlockPos(x,0,z));var chunk=new net.minecraft.world.level.ChunkPos(at);
                        if(forced.add(chunk))world.setChunkForced(chunk.x,chunk.z,true);
                        world.getChunk(at);world.setBlock(at,Blocks.STONE.defaultBlockState(),3);
                    }
                    var near=ctx.absoluteVec(new Vec3(73.5,1,40.5));
                    leader.teleportTo(world,near.x,near.y,near.z,java.util.Set.of(),90,0,false);
                    if (!horn) {
                        var start = ctx.absoluteVec(new Vec3(69.5, 1, 40.5));
                        var initial = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),
                                LeaderDispatcher.Action.of("null", "order", "area", coordinate(start.x), coordinate(start.y), coordinate(start.z)).at("0p"));
                        ctx.assertTrue(initial.ok(), "establish a real HOLD before testing a changed FOLLOW: " + initial.text());
                    }
                    ctx.assertTrue(GtFixtures.spawn(world,ctx.absoluteVec(new Vec3(69.5,1,40.5)),
                            -90,GtFixtures.UNDERSCORE,leader.getUUID(),false,-1),"spawn real default role near leader before any travel request");
                    phase[0]=1;return false;
                }
                var unit=NullArmy.units().get(GtFixtures.UNDERSCORE.nick());
                var actor=unit==null?null:server.getPlayerList().getPlayer(unit.id);
                if(actor==null||actor.tickCount<3)return false;
                if(phase[0]==1){
                    // L-102：起飞还是走路是每兵按名字抽的签（FlightDraw，preferFlight × 局面权重 vs walk），本条验的是飞，钉住飞的偏好与道具可行性的两个档
                    // （同 FlightTravelGameTests；0.8.9 候选里同名兵抽到了走，一路 phase=idle goal=null）
                    var h=unit.habits.profile();h.override("travel.preferFlight",1000);h.override("tier.glide",Math.max(1,h.num("tier.glide",1)));h.override("tier.firework",Math.max(1,h.num("tier.firework",1)));
                    if(!horn&&!followSent[0]){
                        SoldierGameTests.log("AC-WORN-COMMAND before view=%s order=%s cmdLeader=%s globalLeader=%s expected=%s owner=%s squad=%d",
                                BrainProbe.of(unit).legacy("view",io.github.noncontextual.playerecho.brain.core.OrderView.class),BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class),BrainProbe.of(unit).legacy("command.leader()",io.github.noncontextual.playerecho.brain.core.Vec3.class),NullArmy.leader(),leader.getUUID(),unit.owner,LeaderArmy.nul().squadOf(GtFixtures.UNDERSCORE.nick()));
                        int no=LeaderArmy.nul().squadOf(GtFixtures.UNDERSCORE.nick());
                        String selector=Squad.token(LeaderArmy.ROOT_KEYED, no);int[] selected=LeaderDispatcher.parseSquad(LeaderArmy.ROOT_KEYED, selector);
                        ctx.assertTrue(selected.length==1&&selected[0]==no,"FOLLOW selector must address the actor's actual squad: "+selector+" != "+no);
                        int before=LeaderArmy.nul().squads[no].seq;
                        var result=LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),LeaderDispatcher.Action.of("null","order","follow").at(selector));
                        ctx.assertTrue(result.ok(),"normal-follow fixture must issue its real FOLLOW command: "+result.text());
                        ctx.assertTrue(LeaderArmy.nul().squadOf(GtFixtures.UNDERSCORE.nick())==no&&LeaderArmy.nul().squads[no].seq>before,
                                "real FOLLOW must update the actor's own squad sequence: "+selector);followSent[0]=true;
                    }
                    boolean accepted=horn||BrainProbe.of(unit).legacy("view.anchor()",io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.class)==io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.LEADER&&BrainProbe.of(unit).legacy("view.fixed()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Leader.class)==null
                            &&BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class)!=null&&BrainProbe.of(unit).legacy("command.leader()",io.github.noncontextual.playerecho.brain.core.Vec3.class)!=null&&leader.getUUID().equals(NullArmy.leader());
                    if(tick%40==0||tick>=248){
                        var snap=BrainProbe.of(unit).legacy("shadow",Soldier.class)==null?null:BrainProbe.of(unit).legacy("shadow.mace.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class);
                        SoldierGameTests.log("AC-WORN-GROUND horn=%s t=%d accepted=%s view=%s order=%s cmdLeader=%s global=%s expected=%s squad=%d heard=%d seed=%s best=%s pos=%s ground=%s worn=%s wingAt=%d",
                                horn,tick,accepted,BrainProbe.of(unit).legacy("view",io.github.noncontextual.playerecho.brain.core.OrderView.class),BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class),BrainProbe.of(unit).legacy("command.leader()",io.github.noncontextual.playerecho.brain.core.Vec3.class),NullArmy.leader(),leader.getUUID(),
                                LeaderArmy.nul().squadOf(GtFixtures.UNDERSCORE.nick()),unit.heardSeq,BotUnit.testSeed,
                                io.github.noncontextual.playerecho.brain.assign.UnitDraw.bestBotForTests,ctx.relativeVec(actor.position()),actor.onGround(),
                                actor.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).getItem(),wingAt[0]);
                        if(snap!=null)SoldierGameTests.log("AC-WORN-GATE tick=%d snap=%d desired=%s habit=%.1f situation=%s ground=%s glide=%s water=%s climb=%s vehicle=%s hp=%.2f/%.2f low=%s food=%d consume=%s hurt=%d hit=%s pop=%s target=%s others=%d threats=%d near=%s escape=%s air=%s blocked=%s spots=%s safe=%s usable=%s hot=%d inv=%d using=%s menu=%s cursor=%s busy=%s lock=%d loadout=%s selected=%d by=%s",
                                tick,snap.tick,io.github.noncontextual.playerecho.brain.skill.reflex.GroundElytraPreference.desired(snap,unit.habits.profile()),
                                unit.habits.profile().num("equipment.groundElytra",0),BrainProbe.of(unit).legacy("shadow.mace.snap.situation",io.github.noncontextual.playerecho.brain.core.Situation.class),snap.self.onGround,snap.self.gliding,snap.self.inWater,snap.self.climbing,snap.self.vehicle,
                                snap.self.hp,snap.self.maxHp,snap.hpLow,snap.self.food,snap.self.activeConsumable,snap.self.hurtTime,snap.self.freshHit,snap.self.justPopped,
                                snap.target()!=null,snap.mace.others.size(),snap.threats.size(),snap.idle.enemyNear,snap.compose.escape,snap.mace.airSkillActive,snap.descend.aheadBlocked,
                                snap.idle.spots!=null,snap.idle.spots!=null&&snap.idle.safe(snap.self.pos),snap.mace.elytraUsable,snap.mace.elytraHotbar,snap.mace.elytraInv,
                                snap.self.usingItem,snap.descend.screenOpen,snap.inv.cursorEmpty,snap.mace.inventoryBusy,snap.inv.slotLock,BrainProbe.of(unit).legacy("shadow.mace.loadout.active()",Boolean.class),
                                actor.getInventory().getSelectedSlot(),BotInput.of(actor).hotbar.lastBy());
                    }
                    ctx.assertTrue(tick<250,"ground-wing setup failed: commandAccepted="+accepted+" onGround="+actor.onGround()
                            +" chest="+actor.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).getItem()+" wingAt="+wingAt[0]);
                    if(!accepted)return false;
                    if(!actor.onGround()||!actor.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).is(Items.ELYTRA)){
                        wingAt[0]=-1;return false;
                    }
                    if(wingAt[0]<0)wingAt[0]=tick;
                    if(tick-wingAt[0]<20)return false;
                    identity[0]=actor.getUUID();life[0]=unit.incarnation;rockets[0]=actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET));
                    SoldierGameTests.log("AC-WORN-COMMAND accepted horn=%s view=%s order=%s cmdLeader=%s globalLeader=%s expected=%s owner=%s",
                            horn,BrainProbe.of(unit).legacy("view",io.github.noncontextual.playerecho.brain.core.OrderView.class),BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class),BrainProbe.of(unit).legacy("command.leader()",io.github.noncontextual.playerecho.brain.core.Vec3.class),NullArmy.leader(),leader.getUUID(),unit.owner);
                    var destination=ctx.absoluteVec(new Vec3(169.5,1,40.5));
                    leader.teleportTo(world,destination.x,destination.y,destination.z,java.util.Set.of(),90,0,false);
                    SoldierGameTests.log("AC-WORN-COMMAND moved horn=%s view=%s order=%s cmdLeader=%s actualLeader=%s globalLeader=%s",
                            horn,BrainProbe.of(unit).legacy("view",io.github.noncontextual.playerecho.brain.core.OrderView.class),BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class),BrainProbe.of(unit).legacy("command.leader()",io.github.noncontextual.playerecho.brain.core.Vec3.class),leader.position(),NullArmy.leader());
                    if(horn){
                        var item=KitFind.leaderHorn(server);
                        leader.getInventory().setItem(9,leader.getMainHandItem().copy());leader.setItemInHand(InteractionHand.MAIN_HAND,item);
                        ctx.assertTrue(leader.gameMode.useItem(leader,world,item,InteractionHand.MAIN_HAND).consumesAction()&&GlideCall.any(),"real horn must recall the already ground-winged body");
                    }
                    started[0]=tick;previous[0]=actor.position();phase[0]=2;return false;
                }
                ctx.assertTrue(actor.isAlive()&&actor.getUUID().equals(identity[0])&&unit.incarnation.equals(life[0]),"same living default role must complete its travel");
                ctx.assertTrue(previous[0].distanceTo(actor.position())<6,"recall/follow flight must move continuously without relocating the actor");previous[0]=actor.position();
                var input=BotInput.of(actor);if(actor.isFallFlying())frames[0]++;if(actor.isFallFlying()&&input.lookBy.equals("followLift"))lookFrames[0]++;
                if((tick-started[0])%20==0){
                    var snap=BrainProbe.of(unit).legacy("shadow.mace.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class);
                    SoldierGameTests.log("AC-WORN-ARRIVAL horn=%s t=%d pos=%s leader=%s phase=%s vel=%s bodyYaw=%.2f inputYaw=%.2f pitch=%.2f lookBy=%s moveBy=%s goal=%s route=%s boost=%d",
                            horn,tick-started[0],ctx.relativeVec(actor.position()),ctx.relativeVec(leader.position()),BrainProbe.of(unit).legacy("shadow.mace.lift.state()",String.class),actor.getDeltaMovement(),
                            actor.getYRot(),input.yaw,actor.getXRot(),input.lookBy,input.moveBy,snap.lift.goal,snap.lift.route,snap.self.fireworkBoostLeft);
                    if((tick-started[0])%100==0)SoldierGameTests.log("AC-WORN-COMMAND running view=%s order=%s cmdLeader=%s remembered=%s globalLeader=%s expected=%s owner=%s net=%s loadout=%s recovery=%s",
                            BrainProbe.of(unit).legacy("view",io.github.noncontextual.playerecho.brain.core.OrderView.class),BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class),BrainProbe.of(unit).legacy("command.leader()",io.github.noncontextual.playerecho.brain.core.Vec3.class),BrainProbe.of(unit).legacy("command",io.github.noncontextual.playerecho.brain.core.CommandLayer.class).rememberedLeader(world.dimension().identifier().toString()),NullArmy.leader(),leader.getUUID(),unit.owner,
                            ElytraNet.describe(actor),BrainProbe.of(unit).legacy("shadow.mace.loadout.active()",Boolean.class),BrainProbe.of(unit).legacy("shadow.mace.recovery.active()",Boolean.class));
                }
                if(actor.onGround()&&!actor.isFallFlying()&&!BrainProbe.of(unit).legacy("shadow.mace.lift.active()",Boolean.class)&&actor.distanceToSqr(leader)<=64)settled[0]++;else settled[0]=0;
                if(settled[0]>=3&&(!horn||!GlideCall.any())){
                    ctx.assertTrue(frames[0]>10&&lookFrames[0]>10,"actual glide and granted FollowLift LOOK must be observed, not just an incidental ground walk");
                    ctx.assertTrue(actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET))>rockets[0],"default carried native rockets must propel travel");
                    for(var chunk:forced)world.setChunkForced(chunk.x,chunk.z,false);return true;
                }
                ctx.assertTrue(tick-started[0]<1200,"real default ground-wing flight did not arrive within its existing finite window");return false;
            }catch(RuntimeException failure){for(var chunk:forced)world.setChunkForced(chunk.x,chunk.z,false);throw failure;}
        });
    }

    private static void recall(GameTestHelper ctx, boolean cross) {
        int[] phase = {0}, started = {0}, frames = {0}, rockets = {0}; double[] apex = {Double.NEGATIVE_INFINITY};
        java.util.UUID[] identity = {null}; String[] life = {null};
        Vec3[] previous = {null};
        var forced = new java.util.HashSet<net.minecraft.world.level.ChunkPos>();
        LeaderPanelGameTests.run(ctx, cross ? "gt_call_cross" : "gt_call_local", (leader, tick) -> {
            var world = ctx.getLevel(); var server = world.getServer();
            try {
                Vec3 destination = ctx.absoluteVec(new Vec3(73.5, 1, 40.5));
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    ctx.assertTrue(GlideCall.start(leader, ContentRegistry.NULL).contains("没有在场"), "absent role must not be created by the horn");
                    // The cross-world entry is 128 blocks away; load and floor its actual flight corridor.
                    for (int x = 0; x < 224; x++) for (int z = 0; z < 80; z++) {
                        var at = ctx.absolutePos(new BlockPos(x, 0, z));
                        var chunk = new net.minecraft.world.level.ChunkPos(at);
                        if (forced.add(chunk)) world.setChunkForced(chunk.x, chunk.z, true);
                        world.getChunk(at); world.setBlock(at, Blocks.STONE.defaultBlockState(), 3);
                    }
                    leader.teleportTo(world, destination.x, destination.y, destination.z, java.util.Set.of(), 90, 0, false);
                    var origin = cross ? server.getLevel(ServerLevel.NETHER) : world;
                    // 旁观待命只在已加载的区块上线（BotSpawner）：下界原点区块要自己载上，不靠前面的测试碰巧载过
                    if (cross && origin != null) { origin.setChunkForced(0, 0, true); origin.getChunk(0, 0); }
                    ctx.assertTrue(origin != null && GtFixtures.spawn(origin,
                            cross ? new Vec3(.5, 200, .5) : ctx.absoluteVec(new Vec3(5.5, 1, 40.5)), -90,
                            GtFixtures.UNDERSCORE, leader.getUUID(), cross, -1), "spawn the unique role through its real person path");
                    ctx.assertTrue(!GtFixtures.spawn(world, destination, 0,
                            GtFixtures.UNDERSCORE, leader.getUUID(), false, -1), "pending role must already be unique");
                    phase[0] = 1; return false;
                }
                if (leader.distanceToSqr(destination) > .0001) leader.snapTo(destination);
                var unit = NullArmy.units().get(GtFixtures.UNDERSCORE.nick());
                if (unit == null) {
                    if (tick % 100 == 0) SoldierGameTests.log("call %s: phase %d, role not online, pending %d, taken %s", cross ? "cross" : "local", phase[0],
                            StagedBots.stagedPending(LeaderArmy.forOwner(leader.getUUID()), null), BotSpawning.nameTaken(server, GtFixtures.UNDERSCORE.nick()));
                    return false;
                }
                var actor = server.getPlayerList().getPlayer(unit.id);
                if (phase[0] == 1) {
                    ctx.assertTrue(TroopFixture.of(unit) == null
                            && unit.spec.placement().matches(GtFixtures.UNDERSCORE.row(), GtFixtures.UNDERSCORE.bot(), leader.getUUID(), false)
                            && unit.spec.actions().contains("underscoreCannon")
                            && unit.habits.profile().num("travel.preferFlight", 0) == 1,
                            "person must use its own travel habits");
                    ctx.assertTrue(unit.habits.profile().num("invisibility.renew", 0) == 0, "commander role must not inherit Wraith entry invisibility");
                    identity[0] = unit.id; life[0] = unit.incarnation;
                    rockets[0] = actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET));
                    double flightTier = unit.habits.profile().num("tier.glide", 0);
                    unit.habits.profile().override("tier.glide", 0);
                    ctx.assertTrue(GlideCall.start(leader, ContentRegistry.NULL).contains("需要可用鞘翅") && !GlideCall.any(), "untrained role must not begin a call");
                    unit.habits.profile().override("tier.glide", flightTier);
                    var originalWorld = actor.level(); var originalPosition = actor.position();
                    if (cross) {
                        var at = destination.add(128, 48, 0); var cell = BlockPos.containing(at);
                        var body = new net.minecraft.world.phys.AABB(at.x - .6, at.y + .05, at.z - .6, at.x + .6, at.y + 1.9, at.z + .6);
                        var goal = new io.github.noncontextual.playerecho.brain.core.Vec3(destination.x, destination.y, destination.z);
                        var entry = new io.github.noncontextual.playerecho.brain.core.Vec3(at.x, at.y, at.z);
                        ModLog.LOG.info("[callprobe] pos={} loaded={} empty={} block={} border={} clear={} route={}", at,
                                world.hasChunkAt(cell), world.noCollision(actor, body), world.getBlockState(cell), world.getWorldBorder().isWithinBounds(cell),
                                FlightRoutes.clear(world, actor, entry, entry.add(new io.github.noncontextual.playerecho.brain.core.Vec3(0, 3, 0))), FlightRoutes.plan(world, actor, entry, goal, 192));
                    }
                    boolean held = BrainProbe.of(unit).legacy("command.held()",Boolean.class);
                    String[] rejected = {null};
                    LeaderPanelGameTests.rejectWorldWrites(ctx, () -> rejected[0] = GlideCall.start(leader, ContentRegistry.NULL));
                    ctx.assertTrue(rejected[0].contains("保存失败") && !GlideCall.any() && BrainProbe.of(unit).legacy("command.held()",Boolean.class) == held
                            && actor.level() == originalWorld && actor.position().equals(originalPosition),
                            "failed save must preserve actual position, standby and absence of a live task: " + rejected[0]);
                    var horn = KitFind.leaderHorn(server);
                    leader.getInventory().setItem(9, leader.getMainHandItem().copy());
                    leader.setItemInHand(InteractionHand.MAIN_HAND, horn);
                    HornControl.preferences(leader).addProperty("mode", "stealth");
                    ctx.assertTrue(HornControl.mode(leader, LeaderArmy.nul()).equals("call"), "legacy manual stealth mode must not override the default recall");
                    boolean accepted = leader.gameMode.useItem(leader, world, horn, InteractionHand.MAIN_HAND).consumesAction();
                    ctx.assertTrue(accepted && GlideCall.any(), "accepted native horn use must request the existing actor: "
                            + (GlideCall.any() ? "active" : GlideCall.start(leader, ContentRegistry.NULL)));
                    var beforeRepeat = WorldState.root().getAsJsonObject(DeploymentClaims.BATCH_KEY).deepCopy();
                    ctx.assertTrue(GlideCall.start(leader, ContentRegistry.NULL).contains("正在赶来")
                            && beforeRepeat.equals(WorldState.root().getAsJsonObject(DeploymentClaims.BATCH_KEY)), "repeat call must reuse the live task");
                    ctx.assertTrue(actor.level() == world, "cross-world call must transfer the same actor");
                    if(cross)ctx.assertTrue(GlideCall.pendingOpening(unit,actor,server.getTickCount()),
                            "saved successful cross-world preflight must protect the first HEAD before its target-world snapshot");
                    if (cross) ctx.assertTrue(Math.hypot(actor.getX() - leader.getX(), actor.getZ() - leader.getZ()) >= 127.99
                            && actor.getY() > leader.getY() + 8, "first cross-world position must be distant and high");
                    previous[0] = actor.position(); started[0] = tick; phase[0] = 2; return false;
                }
                ctx.assertTrue(actor != null && actor.isAlive() && actor.getUUID().equals(identity[0]) && unit.incarnation.equals(life[0]), "recall must preserve the original living incarnation");
                ctx.assertTrue(previous[0].distanceTo(actor.position()) < 6, "after entry, flight must move continuously");
                previous[0] = actor.position();
                if(cross && tick-started[0]<=20 && actor.getY()>leader.getY()+8){
                    ctx.assertTrue(!BrainProbe.of(unit).legacy("shadow.mace.lift.state()",String.class).equals("wind"),"preflighted high cross-world entry must never execute a ground wind-charge launch");
                    if(BrainProbe.of(unit).legacy("shadow.mace.snap.lift.airEntry",Boolean.class)&&BrainProbe.of(unit).legacy("shadow.mace.lift.launching()",Boolean.class))
                        ctx.assertTrue(!GlideCall.pendingOpening(unit,actor,server.getTickCount()),"the first legal target-world snapshot must consume opening proof before normal launching takes over");
                    if(BrainProbe.of(unit).legacy("shadow.mace.lift.launching()",Boolean.class))ctx.assertTrue(!BotInput.of(actor).netActive,
                            "new-world pilot opening must not be overwritten by old-world rescue actions: "+ElytraNet.describe(actor));
                    if(actor.isFallFlying()&&BrainProbe.of(unit).legacy("shadow.mace.lift.routing()",Boolean.class)&&!BrainProbe.of(unit).legacy("shadow.mace.lift.launching()",Boolean.class))
                        ctx.assertTrue(!ElytraNet.active(actor),"existing rescue must atomically hand control to the fresh authorized route pilot");
                }
                if (actor.isFallFlying()) frames[0]++;
                // 飞行剖面（role_travel 11-05：作者「先飞到头上好多格」）：全程离首领最高多少格
                apex[0] = Math.max(apex[0], actor.getY() - leader.getY());
                if (tick - started[0] <= 12 || (tick - started[0]) % 20 == 0) {
                    var snap = BrainProbe.of(unit).legacy("shadow.mace.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class);
                    ModLog.LOG.info("[callgt] cross={} t={} pos={} flight={} glide={} pitch={} caller={} entry={} rescue={}/{} void={}/{} loadout={} recovery={} chest={}",
                            cross, tick - started[0], ctx.relativeVec(actor.position()), BrainProbe.of(unit).legacy("shadow.mace.lift.state()",String.class), actor.isFallFlying(), actor.getXRot(), GlideCall.caller(unit, actor) != null,
                            snap.lift.airEntry, BrainProbe.of(unit).legacy("shadow.descend.active()",Boolean.class), BrainProbe.of(unit).legacy("shadow.descend.method()",io.github.noncontextual.playerecho.brain.skill.mobility.Descend.Method.class), snap.descend.voidFall, snap.descend.glideVoid,
                            BrainProbe.of(unit).legacy("shadow.mace.loadout.active()",Boolean.class), BrainProbe.of(unit).legacy("shadow.mace.recovery.active()",Boolean.class), actor.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST));
                }
                if(tick-started[0]<=12 || (tick-started[0])%20==0){
                    var input=BotInput.of(actor);var snap=BrainProbe.of(unit).legacy("shadow.mace.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class);
                    SoldierGameTests.log("AC-CALL-CONTROL t=%d ground=%s floorGap=%.2f entry=%s vel=%s bodyYaw=%.2f inputYaw=%.2f inputPitch=%.2f lookBy=%s moveBy=%s goal=%s route=%s",
                            tick-started[0],actor.onGround(),snap.mace.height(snap.self.pos.y()),snap.lift.airEntry,actor.getDeltaMovement(),actor.getYRot(),input.yaw,input.pitch,input.lookBy,input.moveBy,snap.lift.goal,snap.lift.route);
                    SoldierGameTests.log("AC-CALL-NET active=%s headTakeover=%s state=%s",ElytraNet.active(actor),input.netActive,ElytraNet.describe(actor));
                }
                if (!GlideCall.any()) {
                    SoldierGameTests.log("AC-CALL-PROFILE cross=%s apexAboveLeader=%.1f rockets=%d ticks=%d chestWorn=%s", cross, apex[0],
                            actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET)) - rockets[0], tick - started[0],
                            actor.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).getItem());
                    ctx.assertTrue(frames[0] > 10 && actor.onGround() && actor.distanceToSqr(leader) <= 64,
                            "task must finish only after actual flight and arrival");
                    ctx.assertTrue(actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET)) > rockets[0], "native rocket use must propel the actor");
                    for (var chunk : forced) world.setChunkForced(chunk.x, chunk.z, false);
                    if (cross) server.getLevel(ServerLevel.NETHER).setChunkForced(0, 0, false);
                    return true;
                }
                ctx.assertTrue(tick - started[0] < 1200, "recall failed to arrive before its finite timeout");
                return false;
            } catch (RuntimeException error) {
                for (var chunk : forced) world.setChunkForced(chunk.x, chunk.z, false);
                if (cross) ctx.getLevel().getServer().getLevel(ServerLevel.NETHER).setChunkForced(0, 0, false);
                throw error;
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_call_order_redirect", structure = "fakesoldiers-gametest:arena_call", maxTicks = 1800)
    public void attackRecallThenNewPositionOrder(GameTestHelper ctx) {
        int[] phase = {0}, began = {0}, stable = {0};
        net.minecraft.world.entity.animal.cow.Cow[] enemy = {null};
        LeaderPanelGameTests.run(ctx, "gt_call_redirect", (leader, tick) -> {
            var world = ctx.getLevel(); var server = world.getServer();
            if (phase[0] == 0) {
                if (tick < 3) return false;
                for (int x = 0; x < 224; x++) for (int z = 0; z < 80; z++)
                    world.setBlock(ctx.absolutePos(new BlockPos(x, 0, z)), Blocks.STONE.defaultBlockState(), 3);
                ctx.assertTrue(GtFixtures.spawn(world,
                        ctx.absoluteVec(new Vec3(90.5, 1, 40.5)), 0, GtFixtures.UNDERSCORE, leader.getUUID(), false, -1), "spawn existing role");
                enemy[0] = LeaderOrderGameTests.calm(ctx, net.minecraft.world.entity.EntityType.COW, new Vec3(90.5, 1, 52.5));
                phase[0] = 1; return false;
            }
            var unit = NullArmy.units().get(GtFixtures.UNDERSCORE.nick());
            if (unit == null) return false;
            var actor = server.getPlayerList().getPlayer(unit.id); if (actor == null || actor.tickCount < 3) return false;
            var army = LeaderArmy.nul(); int no = army.squadOf(GtFixtures.UNDERSCORE.nick()); var sq = army.squads[no];
            String selector = Squad.token(LeaderArmy.ROOT_KEYED, no);
            if (phase[0] == 1) {
                ctx.assertTrue(LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),
                        LeaderDispatcher.Action.of("null", "order", "attack", enemy[0].getStringUUID()).at(selector)).ok(), "issue legal attack");
                began[0] = tick; phase[0] = 2; return false;
            }
            if (phase[0] == 2) {
                if (!enemy[0].getUUID().equals(BrainProbe.of(unit).legacy("command.hunt()",java.util.UUID.class))) {
                    ctx.assertTrue(tick - began[0] < 160, "attack must first really discover and authorize the enemy"); return false;
                }
                ctx.assertTrue(GlideCall.start(leader, ContentRegistry.NULL).startsWith("已召来"), "same-world recall must start after explicit attack on a non-hostile cow");
                ctx.assertTrue(BrainProbe.of(unit).legacy("command.hunt()",java.util.UUID.class) == null, "recall must immediately revoke the old attack execution");
                ctx.assertTrue(!Stance.passive(actor, enemy[0]), "fixture target cannot be independently acquired as a hostile monster during passive recall");
                var saved = sq.state; int seq = sq.seq; var pts = army.file.json().deepCopy();
                var group = LeaderDispatcher.lastGroup(leader);
                ctx.assertTrue(LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "status")).ok()
                        && GlideCall.any(), "status must preserve recall");
                int other = no == 1 ? 2 : 1;
                var unrelated = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),
                        LeaderDispatcher.Action.of("null", "order", "follow").at(String.valueOf(other)));
                ctx.assertTrue(unrelated.ok() && GlideCall.any(), "another squad must preserve recall: @" + other + " " + unrelated.text());
                // Capture after the unrelated, successfully persisted command.
                pts = army.file.json().deepCopy(); var before = pts; group = LeaderDispatcher.lastGroup(leader); var beforeGroup = group;
                LeaderPanelGameTests.rejectWorldWrites(ctx, () -> {
                    var failed = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "order", "area", "150", "1", "40").at(selector));
                    ctx.assertTrue(!failed.ok(), "rejected persistence must reject the order");
                });
                ctx.assertTrue(GlideCall.any() && sq.state == saved && sq.seq == seq && army.file.json().equals(before)
                        && LeaderDispatcher.lastGroup(leader).equals(beforeGroup), "failed save must restore full state, hearing points, selection and recall");
                ctx.assertTrue(LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "stance", "passive").at(selector)).ok()
                        && GlideCall.any(), "stance changes must preserve recall and continue ordinary command hearing");
                phase[0] = 3; began[0] = tick; return false;
            }
            if (phase[0] == 3) {
                ctx.assertTrue(BrainProbe.of(unit).legacy("command.hunt()",java.util.UUID.class) == null, "recall must not reacquire old attack authorization");
                if (!actor.isFallFlying() || !BrainProbe.of(unit).legacy("shadow.mace.lift.active()",Boolean.class) || unit.heardSeq != sq.seq) {
                    ctx.assertTrue(tick - began[0] < 600, "recall must enter real flight before replacement"); return false;
                }
                var goal = ctx.absoluteVec(new Vec3(150.5, 1, 40.5));
                var order = LeaderDispatcher.Action.of("null", "order", "area", coordinate(goal.x), coordinate(goal.y), coordinate(goal.z)).at(selector);
                ctx.assertTrue(LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), order).ok() && !GlideCall.any(), "new position order must cancel only after save");
                began[0] = tick; phase[0] = 4; return false;
            }
            ctx.assertTrue(actor.isAlive() && actor.level() == world, "replacement keeps the original living body");
            ctx.assertTrue(!GlideCall.any(), "recall must remain cancelled");
            if (BrainProbe.of(unit).legacy("shadow.mace.lift.revoked()",Boolean.class)) {
                if (actor.isFallFlying()) ctx.assertTrue(BotInput.of(actor).frame().look(), "each cancelled glide frame retains actual landing LOOK control");
            }
            var destination = ctx.absoluteVec(new Vec3(150.5, 1, 40.5));
            if (actor.onGround() && !actor.isFallFlying() && actor.position().distanceTo(destination) <= 8) stable[0]++; else stable[0] = 0;
            if (stable[0] >= 20) { enemy[0].discard(); return true; }
            ctx.assertTrue(tick - began[0] < 1000, "after safe landing, latest position order must actually be reached");
            return false;
        });
    }

    /**
     * AC-LAYER-RECALL-1（作者 11-08）：号角召来结束后，编队回到召来前的移动命令。_________ 驻扎在 (40, 40)、首领在 60 格外：召来 → 飞到首领身边、任务结束；
     * 编队状态与序号从头到尾没变（召来只压执行、不改命令），之后 900 tick 内自己回到驻扎点
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_layer_recall_resume", structure = "fakesoldiers-gametest:arena_call", maxTicks = 3000)
    public void recallEndsBackOnThePreviousMoveOrder(GameTestHelper ctx) {
        int[] phase = {0}, began = {0};
        UnitOrders.State[] saved = {null}; int[] seq = {0};
        LeaderPanelGameTests.run(ctx, "gt_call_resume", (leader, tick) -> {
            var world = ctx.getLevel(); var server = world.getServer();
            Vec3 home = ctx.absoluteVec(new Vec3(100.5, 1, 40.5)), hold = ctx.absoluteVec(new Vec3(40.5, 1, 40.5));
            if (phase[0] == 0) {
                if (tick < 3) return false;
                for (int x = 0; x < 224; x++) for (int z = 0; z < 80; z++)
                    world.setBlock(ctx.absolutePos(new BlockPos(x, 0, z)), Blocks.STONE.defaultBlockState(), 3);
                leader.teleportTo(world, home.x, home.y, home.z, java.util.Set.of(), 90, 0, false);
                ctx.assertTrue(GtFixtures.spawn(world, hold, 0, GtFixtures.UNDERSCORE, leader.getUUID(), false, -1), "spawn existing role");
                phase[0] = 1; return false;
            }
            if (leader.distanceToSqr(home) > .0001) leader.snapTo(home);
            var unit = NullArmy.units().get(GtFixtures.UNDERSCORE.nick());
            var actor = unit == null ? null : server.getPlayerList().getPlayer(unit.id); if (actor == null || actor.tickCount < 3) return false;
            var army = LeaderArmy.nul(); var sq = army.squads[army.squadOf(GtFixtures.UNDERSCORE.nick())];
            if (phase[0] == 1) {
                var order = LeaderDispatcher.Action.of("null", "order", "area", coordinate(hold.x), coordinate(hold.y), coordinate(hold.z)).at(Squad.token(LeaderArmy.ROOT_KEYED, sq.no));
                ctx.assertTrue(LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), order).ok(), "hold at its own spot");
                began[0] = tick; phase[0] = 2; return false;
            }
            if (phase[0] == 2) {
                if (unit.heardSeq != sq.seq || !actor.onGround() || actor.position().distanceTo(hold) > 2.5) {
                    ctx.assertTrue(tick - began[0] < 400, "fixture: the role settles on its hold point"); return false;
                }
                saved[0] = sq.state; seq[0] = sq.seq;
                ctx.assertTrue(GlideCall.start(leader, ContentRegistry.NULL).startsWith("已召来") && GlideCall.any(), "start actual recall");
                began[0] = tick; phase[0] = 3; return false;
            }
            ctx.assertTrue(sq.state == saved[0] && sq.seq == seq[0], "AC-LAYER-RECALL-1: the recall changed the squad's move order: " + sq.state);
            if (phase[0] == 3) {
                if (GlideCall.any()) { ctx.assertTrue(tick - began[0] < 1300, "recall failed to arrive before its finite timeout"); return false; }
                ctx.assertTrue(actor.distanceToSqr(leader) <= 64, "fixture: the recall really ended next to the leader");
                ctx.assertTrue(sq.state.order().type().equals("hold"), "AC-LAYER-RECALL-1: the squad is back on hold");
                began[0] = tick; phase[0] = 4; return false;
            }
            if (actor.onGround() && !actor.isFallFlying() && actor.position().distanceTo(hold) <= 2.5) {
                SoldierGameTests.log("AC-LAYER-RECALL-1 pass: back on its hold point %d ticks after the recall ended", tick - began[0]);
                return true;
            }
            ctx.assertTrue(tick - began[0] < 900, "AC-LAYER-RECALL-1: after the recall the role did not go back to its hold point");
            return false;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_call_order_repeat", structure = "fakesoldiers-gametest:arena_call", maxTicks = 300)
    public void repeatedStandingOrderCancelsRecallWithoutSequenceChange(GameTestHelper ctx) {
        int[] phase = {0};
        LeaderPanelGameTests.run(ctx, "gt_call_repeat", (leader, tick) -> {
            var world = ctx.getLevel(); var server = world.getServer();
            if (phase[0] == 0) {
                if (tick < 3) return false;
                ctx.assertTrue(GtFixtures.spawn(world,
                        ctx.absoluteVec(new Vec3(65.5, 1, 40.5)), 0, GtFixtures.UNDERSCORE, leader.getUUID(), false, -1), "spawn role");
                phase[0] = 1; return false;
            }
            var unit = NullArmy.units().get(GtFixtures.UNDERSCORE.nick());
            var actor = unit == null ? null : server.getPlayerList().getPlayer(unit.id); if (actor == null || actor.tickCount < 3) return false;
            var sq = LeaderArmy.nul().squads[LeaderArmy.nul().squadOf(GtFixtures.UNDERSCORE.nick())];
            var order = LeaderDispatcher.Action.of("null", "order", "follow").at(Squad.token(LeaderArmy.ROOT_KEYED, sq.no));
            ctx.assertTrue(LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), order).ok(), "initial standing order");
            int seq = sq.seq; var state = sq.state;
            ctx.assertTrue(GlideCall.start(leader, ContentRegistry.NULL).startsWith("已召来") && GlideCall.any(), "start actual recall");
            ctx.assertTrue(LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), order).ok(), "accept repeated order");
            ctx.assertTrue(!GlideCall.any() && sq.seq == seq && sq.state == state, "successful semantic repeat cancels recall while preserving order idempotence");
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_attack_relocation_hook", structure = "fakesoldiers-gametest:arena_call", maxTicks = 300)
    public void relocationHookRevokesDiscoveryButPreservesSquadAttack(GameTestHelper ctx) {
        int[] phase = {0}, began = {0};
        net.minecraft.world.entity.animal.cow.Cow[] enemy = {null};
        LeaderPanelGameTests.run(ctx, "gt_attack_relocate", (leader, tick) -> {
            var world = ctx.getLevel(); var server = world.getServer();
            if (phase[0] == 0) {
                if (tick < 3) return false;
                ctx.assertTrue(GtFixtures.spawn(world,
                        ctx.absoluteVec(new Vec3(30.5, 1, 30.5)), 0, GtFixtures.UNDERSCORE, leader.getUUID(), false, -1), "spawn original role");
                enemy[0] = LeaderOrderGameTests.calm(ctx, net.minecraft.world.entity.EntityType.COW, new Vec3(30.5, 1, 48.5));
                phase[0] = 1; return false;
            }
            var unit = NullArmy.units().get(GtFixtures.UNDERSCORE.nick());
            var actor = unit == null ? null : server.getPlayerList().getPlayer(unit.id); if (actor == null || actor.tickCount < 3) return false;
            var army = LeaderArmy.nul(); int no = army.squadOf(GtFixtures.UNDERSCORE.nick()); var sq = army.squads[no];
            if (phase[0] == 1) {
                ctx.assertTrue(LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),
                        LeaderDispatcher.Action.of("null", "order", "attack", enemy[0].getStringUUID()).at(Squad.token(LeaderArmy.ROOT_KEYED, no))).ok(), "legal attack");
                began[0] = tick; phase[0] = 2; return false;
            }
            if (!enemy[0].getUUID().equals(BrainProbe.of(unit).legacy("command.hunt()",java.util.UUID.class))) {
                ctx.assertTrue(tick - began[0] < 160, "must establish real attack sight before relocation"); return false;
            }
            var state = sq.state;
            // Exercise the normal world-transfer invalidation hook without administrator teleport as a product behavior.
            unit.relocated(actor);
            actor.setYRot(180); actor.setXRot(0);
            unit.attackTick(actor, army, no, state.temp(), server.getTickCount());
            ctx.assertTrue(!UnitFixtures.attackSeen(unit) && BrainProbe.of(unit).legacy("command.hunt()",java.util.UUID.class) == null, "old discovery grace cannot reauthorize a target without fresh sight after relocation");
            ctx.assertTrue(sq.state == state && state.temp() != null, "persistent squad attack survives loss of local discovery");
            enemy[0].discard(); return true;
        });
    }

    /** Brigadier Vec3 coordinates do not accept the exponent notation produced at large GameTest origins. */
    private static String coordinate(double value) {
        return java.math.BigDecimal.valueOf(value).toPlainString();
    }
}
