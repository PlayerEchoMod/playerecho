package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.unit.Soldier;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.unit.UnitFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.move.ColumnClimb;
import io.github.noncontextual.playerecho.kits.KitStore;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.input.HostFetch;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonElement;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Rng;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.Vec3;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/** Actual default commander, native navigation/placement and native movement. */
public class CommanderBuildGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_mixed_rise_wide_ladder",structure="fakesoldiers-gametest:arena_open",maxTicks=1800)
    public void emptyMaterialsStillFindTheDistantLadderAfterMixedPlanningFails(GameTestHelper ctx){
        boolean oldTerrain=LeaderArmy.nul().terrain,oldDebug=InputSession.debug,oldLod=io.github.noncontextual.playerecho.brain.BrainSystem.lod;Long oldSeed=BotUnit.testSeed;
        var previousWork=SharedNavigationProbe.active;var work=new SharedNavigationProbe.Work();
        Runnable restore=()->{LeaderArmy.nul().terrain=oldTerrain;BotUnit.testSeed=oldSeed;InputSession.debug=oldDebug;io.github.noncontextual.playerecho.brain.BrainSystem.lod=oldLod;SharedNavigationProbe.active=previousWork;};
        int[] phase={0},began={0},stable={0};String[] name={null};Object[] life={null},brain={null};
        boolean[] mixed={false},wide={false},ladder={false};Vec3[] previous={null};
        LeaderPanelGameTests.run(ctx,"gt_mixed_wide_ladder",(leader,tick)->{
            try{
                var world=ctx.getLevel();var server=world.getServer();var top=ctx.absoluteVec(new Vec3(49.5,9,40.5));
                ctx.assertTrue(tick<1700,"the real mixed-to-wide ladder route must finish within its bounded action window");
                if(phase[0]==0){
                    if(tick<3)return false;
                    ctx.assertTrue(ctx.getRelativeBounds().contains(new Vec3(16,1,8))&&ctx.getRelativeBounds().contains(new Vec3(59,12,51)),"the entire distant ladder and platform must fit the declared world fixture");
                    SoldierGameTests.arena(ctx,42);LeaderArmy.nul().terrain=true;BotUnit.testSeed=11030451L;InputSession.debug=true;
                    io.github.noncontextual.playerecho.brain.BrainSystem.lod=true;
                    SharedNavigationProbe.active=work;
                    for(int x=40;x<=58;x++)for(int z=8;z<=50;z++)for(int y=1;y<=8;y++)
                        world.setBlock(ctx.absolutePos(new BlockPos(x,y,z)),Blocks.BEDROCK.defaultBlockState(),3);
                    for(int y=1;y<=8;y++)world.setBlock(ctx.absolutePos(new BlockPos(39,y,8)),Blocks.LADDER.defaultBlockState().setValue(net.minecraft.world.level.block.LadderBlock.FACING,net.minecraft.core.Direction.WEST),3);
                    leader.teleportTo(world,top.x,top.y,top.z,java.util.Set.of(),90,0,false);
                    var rng=GlobalRng.get();GlobalRng.set(Rng.seeded(11030451L));
                    try{ctx.assertTrue(GtFixtures.troop(world,ctx.absoluteVec(new Vec3(16.5,1,40.5)),-90,TroopFixture.SOLDIER,leader.getUUID(),true,4),"spawn the genuine staged ordinary soldier");}
                    finally{GlobalRng.set(rng);}
                    name[0]=BotSpawning.lastSpawned;phase[0]=1;return false;
                }
                var actor=server.getPlayerList().getPlayerByName(name[0]);var unit=NullArmy.units().get(name[0]);
                if(actor==null||unit==null)return false;
                if(phase[0]==1){
                    if(actor.tickCount<3)return false;
                    GtStaging.enablePhysics(actor);
                    ctx.assertTrue(!actor.isSpectator() && unit.command.held(), "ladder fixture needs survival physics with the order still held");
                    if(!actor.onGround())return false;
                    for(int i=0;i<actor.getInventory().getContainerSize();i++){
                        var item=actor.getInventory().getItem(i);
                        if(item.getItem() instanceof net.minecraft.world.item.BlockItem||ItemCaps.pearl(item)||ItemCaps.glider(item)||ItemCaps.flightFirework(item)||ItemCaps.windCharge(item))actor.getInventory().setItem(i,ItemStack.EMPTY);
                    }
                    actor.getEnderChestInventory().clearContent();
                    ctx.assertTrue(io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(actor)==0,"the fixture must have no construction materials or hidden container supplies");
                    var result=LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),LeaderDispatcher.Action.of("null","order","follow").at("all"));
                    ctx.assertTrue(result.ok(),"the real FOLLOW command must be accepted");
                    actor.setInvulnerable(false);unit.command.hold(false);unit.arrive();
                    life[0]=unit.incarnation;brain[0]=BrainProbe.of(unit).legacy("shadow",Soldier.class);previous[0]=actor.position();began[0]=tick;phase[0]=2;return false;
                }
                ctx.assertTrue(actor.isAlive()&&unit.incarnation.equals(life[0])&&BrainProbe.of(unit).legacy("shadow",Soldier.class)==brain[0],"retain the same living native actor and brain");
                ctx.assertTrue(actor.position().distanceTo(previous[0])<2,"the distant ladder must be reached through continuous native movement");previous[0]=actor.position();
                ctx.assertTrue(io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(actor)==0,"the route may not gain material or manufacture a tower");
                var nav=unit.nav();var search=BrainProbe.of(unit).legacy("nav().plan.search",io.github.noncontextual.playerecho.brain.control.nav.PathSearch.class);
                if(search!=null)mixed[0]|=search.edits();
                // A material-free search can be created and exhausted within the same native tick.
                mixed[0]|=work.stageCreated[3]>0;
                wide[0]|=BrainProbe.of(unit).legacy("nav().plan.searchWide",Boolean.class);
                ladder[0]|=world.getBlockState(actor.blockPosition()).is(Blocks.LADDER);
                if(tick%10==0&&Math.hypot(ctx.relativeVec(actor.position()).x-39.5,ctx.relativeVec(actor.position()).z-8.5)<6){
                    var input=BotInput.of(actor);
                    SoldierGameTests.log("AC-MIXED-LADDER elapsed=%d pos=%s velocity=%s climb=%s ground=%s yaw=%.2f step=%s goal=%s command=%s hunt=%s held=%s seq=%d/%d pathJump=%s plan=%s owners=%s/%s native=%s input=%s",tick-began[0],ctx.relativeVec(actor.position()),actor.getDeltaMovement(),actor.onClimbable(),actor.onGround(),actor.getYRot(),nav.stepDebug(),nav.goalDebug(),BrainProbe.of(unit).legacy("command.mode()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Mode.class),BrainProbe.of(unit).legacy("command.hunt()",java.util.UUID.class),BrainProbe.of(unit).legacy("command.held()",Boolean.class),unit.heardSeq,BrainProbe.of(unit).legacy("view.seq()",Integer.class),input.leg,input.guard.plan==null?"none":input.guard.plan.why(),input.lookBy,input.moveBy,actor.getLastClientInput(),input.frame());
                }
                if((tick-began[0])%80==0)SoldierGameTests.log("AC-MIXED-WIDE elapsed=%d pos=%s mixed=%s wide=%s ladder=%s path=%s triggers=%s",tick-began[0],ctx.relativeVec(actor.position()),mixed[0],wide[0],ladder[0],nav.pathKind(),nav.trigDebug());
                boolean arrived=actor.onGround()&&Math.abs(actor.getY()-top.y)<.15&&actor.position().distanceTo(top)<12;
                stable[0]=arrived?stable[0]+1:0;if(stable[0]<20)return false;
                // 爬回去（ColumnClimb，docs/design/climb_back.md）开着时不先跑带改地形的搜索：第一条就是放宽的只走路搜索（PROBE），没块的兵有路就走——要看到它没选列、没判做不到
                if(ColumnClimb.ON)ctx.assertTrue(nav.columnClimb().chosen==0&&nav.columnClimb().infeasible==0,"the column climb's walk probe must take the distant ladder without choosing a column: "+nav.columnDebug()+" infeasible="+nav.columnClimb().infeasible);
                ctx.assertTrue((ColumnClimb.ON||mixed[0])&&wide[0]&&ladder[0]&&nav.trig[18]>0,"actual mixed failure must fall back to a wider complete walking route and native ladder ascent");
                SoldierGameTests.log("AC-MIXED-WIDE PASS mixed=%s wide=%s nativeLadder=%s stable=%d elapsed=%d",mixed[0],wide[0],ladder[0],stable[0],tick-began[0]);restore.run();return true;
            }catch(RuntimeException ex){restore.run();throw ex;}
        });
    }
    @GameTest(environment="fakesoldiers-gametest:ac_commander_build_follow",structure="fakesoldiers-gametest:arena_open",maxTicks=1000)
    public void nearbyFollowBuildsWithTheDefaultFlightKit(GameTestHelper ctx){run(ctx,false,false,true);}
    @GameTest(environment="fakesoldiers-gametest:ac_commander_build_hold",structure="fakesoldiers-gametest:arena_open",maxTicks=1000)
    public void nearbyExplicitHoldBuildsWithTheDefaultFlightKit(GameTestHelper ctx){run(ctx,true,false,true);}
    @GameTest(environment="fakesoldiers-gametest:ac_commander_build_no_rocket",structure="fakesoldiers-gametest:arena_open",maxTicks=1000)
    public void missingRocketsDoNotDisableGroundConstruction(GameTestHelper ctx){run(ctx,false,true,true);}
    @GameTest(environment="fakesoldiers-gametest:ac_commander_build_terrain_off",structure="fakesoldiers-gametest:arena_open",maxTicks=1000)
    public void armyTerrainOffStillForbidsCommanderPlacement(GameTestHelper ctx){run(ctx,false,false,false);}

    @GameTest(environment="fakesoldiers-gametest:ac_wraith_build_follow",structure="fakesoldiers-gametest:arena_open",maxTicks=1000)
    public void nearbyWraithBuildsWithTheDefaultFlightKit(GameTestHelper ctx){run(ctx,false,false,true,true);}
    @GameTest(environment="fakesoldiers-gametest:ac_wraith_build_terrain_off",structure="fakesoldiers-gametest:arena_open",maxTicks=1000)
    public void armyTerrainOffStillForbidsWraithPlacement(GameTestHelper ctx){run(ctx,false,false,false,true);}

    @GameTest(environment = "fakesoldiers-gametest:ac_wraith_glass_pocket", structure = "fakesoldiers-gametest:arena_open", maxTicks = 450)
    public void wraithFollowsOutOfTwoBlockGlassPocket(GameTestHelper ctx) {
        var world = ctx.getLevel();
        var server = world.getServer();
        var army = LeaderArmy.nul();
        boolean oldTerrain = army.terrain;
        String[] name = {null};
        int[] began = {-1};
        int[] firstNoPath = {-1};
        int[] supplied = {-1};
        var top = ctx.absoluteVec(new Vec3(40.5, 3, 40.5));
        var pocket = new BoundingBox(31, 1, 37, 33, 2, 43);
        LeaderPanelGameTests.run(ctx, "gt_wraith_glass_pocket", (leader, tick) -> {
            try {
                if (name[0] == null) {
                    if (tick < 3) return false;
                    SoldierGameTests.arena(ctx, 42);
                    for (int x = 27; x <= 53; x++) for (int z = 32; z <= 48; z++) {
                        world.setBlockAndUpdate(ctx.absolutePos(new BlockPos(x, 0, z)), Blocks.PURPLE_STAINED_GLASS.defaultBlockState());
                        var deck = new BlockPos(x, 2, z);
                        if (!pocket.isInside(deck)) {
                            world.setBlockAndUpdate(ctx.absolutePos(deck), Blocks.PURPLE_STAINED_GLASS.defaultBlockState());
                        }
                    }
                    army.terrain = true;
                    leader.teleportTo(world, top.x, top.y, top.z, java.util.Set.of(), 90, 0, false);
                    ctx.assertTrue(GtFixtures.troop(world,
                            ctx.absoluteVec(new Vec3(33.7, 1, 40.5)), -90, TroopFixture.WRAITH, leader.getUUID(), false),
                            "spawn a Wraith two blocks below the leader's glass deck");
                    name[0] = BotSpawning.lastSpawned;
                    return false;
                }
                var actor = server.getPlayerList().getPlayerByName(name[0]);
                var unit = NullArmy.units().get(name[0]);
                if (actor == null || unit == null) return false;
                if (began[0] < 0) {
                    if (actor.tickCount < 3) return false;
                    for (int i = 0; i < actor.getInventory().getContainerSize(); i++) {
                        ItemStack item = actor.getInventory().getItem(i);
                        if (item.getItem() instanceof BlockItem || ItemCaps.pearl(item) || ItemCaps.glider(item)
                                || ItemCaps.flightFirework(item) || ItemCaps.windCharge(item)) {
                            actor.getInventory().setItem(i, ItemStack.EMPTY);
                        }
                    }
                    actor.getEnderChestInventory().clearContent();
                    var order = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),
                            LeaderDispatcher.Action.of("null", "order", "follow").at("all"));
                    ctx.assertTrue(order.ok(), "the follow order must be accepted");
                    actor.setInvulnerable(false);
                    actor.removeTag(StrikeJob.DEPLOY_TAG);
                    unit.command.hold(false);
                    unit.arrive();
                    began[0] = tick;
                }
                boolean waiting = unit.nav().waitingNoPath(server.getTickCount());
                if (supplied[0] < 0 && (waiting || firstNoPath[0] >= 0)) {
                    var feet = ctx.relativeVec(actor.position());
                    if (firstNoPath[0] < 0) {
                        firstNoPath[0] = tick;
                        SoldierGameTests.log("WRAITH-POCKET first noPath at t=%d at=%s onGround=%s",
                                tick - began[0], feet, actor.onGround());
                    }
                    ctx.assertTrue(waiting && pocket.isInside(BlockPos.containing(feet)),
                            "the Wraith must stay inside the glass pocket in its first no-path wait until supplied, at " + feet);
                    if (actor.onGround()) {
                        ctx.assertTrue(Math.abs(actor.getY() - (top.y - 2)) < 0.01 && LeaderArmy.placeAllowed(actor)
                                        && actor.getInventory().add(new ItemStack(Items.END_STONE, 8)),
                                "restore genuine construction material on the pocket floor with terrain permission");
                        supplied[0] = tick;
                        SoldierGameTests.log("WRAITH-POCKET supplied %d ticks after first noPath", tick - firstNoPath[0]);
                    }
                }
                if (supplied[0] >= 0 && actor.onGround() && actor.getY() >= top.y - 0.01 && actor.position().distanceTo(top) < 7) {
                    ctx.assertTrue(unit.nav().columnClimb().chosen > 0 && used(actor, Items.END_STONE) > 0,
                            "the shared climb fallback must select a column and place a block to leave the pocket");
                    SoldierGameTests.log("WRAITH-POCKET escaped in %d ticks after supply", tick - supplied[0]);
                    army.terrain = oldTerrain;
                    return true;
                }
                int elapsed = tick - began[0];
                if (elapsed % 40 == 0) SoldierGameTests.log("WRAITH-POCKET t=%d at=%s terrain=%s/%s %s %s", elapsed,
                        ctx.relativeVec(actor.position()), LeaderArmy.digAllowed(actor), LeaderArmy.placeAllowed(actor),
                        unit.nav().goalDebug(), unit.nav().idleDebug(server.getTickCount()));
                ctx.assertTrue(firstNoPath[0] < 0 || tick - firstNoPath[0] < 160, "Wraith must leave before the ordinary no-path wait expires");
                ctx.assertTrue(elapsed < 350, "Wraith must climb out and follow, at " + ctx.relativeVec(actor.position()));
                return false;
            } catch (RuntimeException failure) {
                army.terrain = oldTerrain;
                throw failure;
            }
        });
    }

    private static void run(GameTestHelper ctx,boolean hold,boolean noRocket,boolean terrain){
        run(ctx,hold,noRocket,terrain,false);
    }

    private static void run(GameTestHelper ctx,boolean hold,boolean noRocket,boolean terrain,boolean wraith){
        var rank=wraith?TroopFixture.WRAITH:TroopFixture.COMMANDER;
        boolean oldTerrain=LeaderArmy.nul().terrain;
        boolean oldDebug=InputSession.debug;
        Long oldSeed=BotUnit.testSeed;
        // 这一组测的是「带着飞行套装的兵也会搭」这项能力本身；作者 11-14 定了「先飞，飞不成再搭」，默认会先起飞，这里把先飞关掉再测搭
        boolean oldFlyFirst=io.github.noncontextual.playerecho.brain.core.CommandLayer.FLY_FIRST;
        io.github.noncontextual.playerecho.brain.core.CommandLayer.FLY_FIRST=false;
        JsonElement oldOverride=WorldState.root().has(KitStore.KEY)?WorldState.root().get(KitStore.KEY).deepCopy():null;
        JsonElement oldEra=WorldState.root().has(LeaderArmy.PRESET_KEY)?WorldState.root().get(LeaderArmy.PRESET_KEY).deepCopy():null;
        Runnable restore=()->{
            LeaderArmy.nul().terrain=oldTerrain;BotUnit.testSeed=oldSeed;
            InputSession.debug=oldDebug;
            io.github.noncontextual.playerecho.brain.core.CommandLayer.FLY_FIRST=oldFlyFirst;
            if(oldOverride==null)WorldState.root().remove(KitStore.KEY);else WorldState.root().add(KitStore.KEY,oldOverride);
            if(oldEra==null)WorldState.root().remove(LeaderArmy.PRESET_KEY);else WorldState.root().add(LeaderArmy.PRESET_KEY,oldEra);
        };
        int[] phase={0},start={0},usedAt={0},stockAt={0},rocketAt={0},stable={0};
        String[] name={null};Object[] identity={null},brain={null},previousOwner={null};
        UnitOrders.State[] requested={null};
        Vec3[] previous={null};double[] highest={1};int[] protectedFrames={0};
        String tag=(wraith?"wraith_":"")+(hold?"hold":noRocket?"no_rocket":terrain?"follow":"terrain_off");
        LeaderPanelGameTests.run(ctx,"gt_cmd_build_"+tag,(leader,tick)->{
            try{
                ctx.assertTrue(tick<920,"commander building fixture exceeded its bounded900-tick action window");
                var world=ctx.getLevel();var server=world.getServer();var top=ctx.absoluteVec(new Vec3(40.5,9,40.5));
                if(phase[0]==0){
                    if(tick<3)return false;
                    ctx.assertTrue(ctx.getRelativeBounds().contains(new Vec3(20,1,25))&&ctx.getRelativeBounds().contains(new Vec3(50,12,55)),"all setup and placement scan positions must be inside the declared fixture");
                    SoldierGameTests.arena(ctx,42);
                    for(int x=37;x<=43;x++)for(int z=37;z<=43;z++)world.setBlock(ctx.absolutePos(new BlockPos(x,8,z)),Blocks.STONE.defaultBlockState(),3);
                    KitStore.removeOverride(WorldState.root(),wraith?"troop:null_wraith.spoke":"troop:null_commander.spoke");WorldState.root().remove(LeaderArmy.PRESET_KEY);
                    BotUnit.testSeed=11030381L;LeaderArmy.nul().terrain=terrain;
                    if(wraith&&terrain)InputSession.debug=true;
                    leader.teleportTo(world,top.x,top.y,top.z,java.util.Set.of(),90,0,false);
                    // UUID contributes to the habit seed; fixing testSeed alone does not make this actor replayable.
                    var random=GlobalRng.get();
                    GlobalRng.set(Rng.seeded(11030381L+Long.getLong("fakesoldiers.seedSalt",0)));
                    try{
                        ctx.assertTrue(GtFixtures.troop(world,ctx.absoluteVec(new Vec3(28.5,1,40.5)),-90,
                                rank,leader.getUUID(),false),"spawn the real default NULL "+rank);
                    }finally{GlobalRng.set(random);}
                    name[0]=BotSpawning.lastSpawned;phase[0]=1;return false;
                }
                var actor=server.getPlayerList().getPlayerByName(name[0]);var unit=NullArmy.units().get(name[0]);
                if(actor==null||unit==null)return false;
                ctx.assertTrue(TroopFixture.of(unit)==rank&&MacePack.carries(actor),"must remain an actual mace-carrying "+rank+", not an ordinary soldier");
                if(phase[0]==1){
                    if(noRocket)for(int slot=0;slot<actor.getInventory().getContainerSize();slot++)
                        if(ItemCaps.flightFirework(actor.getInventory().getItem(slot)))actor.getInventory().setItem(slot,ItemStack.EMPTY);
                    ctx.assertTrue(io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(actor)>=16,"default kit must really contain construction blocks");
                    // 11-21 起飞还是搭由选路效用定（作者 11-20 movement_fit_o11 §9-5，o11_decision_registry #35-#39）：原「普通指挥官近处不飞、去搭」的规则作废；
                    // 本组验的是搭的执行，按每兵族偏移把鞘翅族、珍珠族压到不选（同 travel.preferFlight 旧口径的测试钉法）
                    unit.habits.profile().override("route.ELYTRA",-1000);unit.habits.profile().override("route.PEARL",-1000);unit.habits.profile().override("route.WIND",-1000); // W5R-T2
                    stockAt[0]=count(actor,Items.END_STONE);ctx.assertTrue(stockAt[0]>=16,"default end-stone material is needed to attribute actual native placements");
                    SoldierGameTests.log("AC-COMMANDER-IDENTITY mode=%s id=%s seed=%d salt=%d",tag,actor.getUUID(),unit.seedEpoch,Long.getLong("fakesoldiers.seedSalt",0));
                    // Earlier cases may leave a persistent HOLD in every pool; establish this case's actual order.
                    var action=hold?LeaderDispatcher.Action.of("null","order","area",java.math.BigDecimal.valueOf(top.x).toPlainString(),java.math.BigDecimal.valueOf(top.y).toPlainString(),java.math.BigDecimal.valueOf(top.z).toPlainString())
                            :LeaderDispatcher.Action.of("null","order","follow");
                    var result=LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),action.at("all"));
                    ctx.assertTrue(result.ok(),"real requested order must be accepted: "+result.text());
                    requested[0]=LeaderArmy.nul().squads[LeaderArmy.nul().squadOf(name[0])].state;
                    usedAt[0]=used(actor,Items.END_STONE);rocketAt[0]=used(actor,Items.FIREWORK_ROCKET);
                    identity[0]=unit.incarnation;brain[0]=BrainProbe.of(unit).legacy("shadow",Soldier.class);previous[0]=actor.position();start[0]=tick;phase[0]=2;return false;
                }
                if(phase[0]==2){
                    if(unit.orderHeard!=requested[0])return false;
                    ctx.assertTrue(requested[0].order().type().equals(hold?"hold":"follow"),"must hear the exact requested case order");
                    usedAt[0]=used(actor,Items.END_STONE);rocketAt[0]=used(actor,Items.FIREWORK_ROCKET);
                    stockAt[0]=count(actor,Items.END_STONE);previous[0]=actor.position();start[0]=tick;phase[0]=3;
                }
                int elapsed=tick-start[0];var pack=BrainProbe.of(unit).legacy("shadow.mace",MacePack.class);var input=BotInput.of(actor);
                ctx.assertTrue(actor.isAlive()&&identity[0].equals(unit.incarnation)&&brain[0]==BrainProbe.of(unit).legacy("shadow",Soldier.class),"same living incarnation and brain must finish the task");
                ctx.assertTrue(actor.position().distanceTo(previous[0])<6,"all post-setup actor movement must be native and continuous");previous[0]=actor.position();
                Object owner=flightOwner(pack);
                if(owner!=null&&owner==previousOwner[0]){
                    protectedFrames[0]++;
                    ctx.assertTrue(!java.util.Arrays.asList("legacyCommand","follow","moveTo","regroup").contains(input.moveBy),"ground command must not steal MOVE from an ongoing flight/combat/recovery owner: "+UnitFixtures.state(pack));
                }
                previousOwner[0]=owner;
                highest[0]=Math.max(highest[0],ctx.relativeVec(actor.position()).y);
                int placed=used(actor,Items.END_STONE)-usedAt[0];
                if(wraith&&terrain&&elapsed<=120&&elapsed%5==0)SoldierGameTests.log("AC-WRAITH-INPUT elapsed=%d pos=%s velocity=%s yaw=%.2f pitch=%.2f frame=%s sprinting=%s menu=%s open=%s busy=%s nativeKeys=%s path=%s why=%s",
                        elapsed,ctx.relativeVec(actor.position()),actor.getDeltaMovement(),actor.getYRot(),actor.getXRot(),input.frame(),BotInput.clientSprinting(actor),actor.containerMenu.getClass().getSimpleName(),InventoryInput.inventoryOpen(actor),InventoryInput.inventoryBusy(actor),actor.getLastClientInput(),unit.nav().pathKind(),io.github.noncontextual.playerecho.brain.BrainSystem.why(unit.id));
                if(wraith&&terrain&&elapsed>120&&elapsed%20==0)SoldierGameTests.log("AC-WRAITH-PILLAR elapsed=%d at=%s frame=%s nativeKeys=%s base=%s wait=%d fails=%d nav=%s cantReturn=%s wantsLift=%s wanted=%s clear=%s canLift=%s liftGoal=%s why=%s",
                        elapsed,ctx.relativeVec(actor.position()),input.frame(),actor.getLastClientInput(),unit.st.pillarBase,unit.st.pillarWait,unit.st.pillarFails,unit.nav().pillarDebug(server.getTickCount()),BrainProbe.of(unit).legacy("command.returnTries.cantReturn()",Boolean.class),BrainProbe.of(unit).legacy("command.wantsLift()",Boolean.class),pack.snap.lift.wanted,pack.snap.lift.clear,pack.lift.canTry(pack.snap),pack.snap.lift.goal,io.github.noncontextual.playerecho.brain.BrainSystem.why(unit.id));
                if(wraith&&terrain&&elapsed%10==0)SoldierGameTests.log("AC-WRAITH-GATES elapsed=%d fight=%s/%s loadout=%s recovery=%s lift=%s sustain=%s invisibility=%s descend=%s escape=%s pearl=%s restock=%s backpack=%s digOut=%s digStep=%s",
                        elapsed,pack.snap.fight.style,pack.snap.fight.phase,pack.loadout.active(),pack.recovery.owned(),pack.lift.active(),BrainProbe.of(unit).legacy("shadow.sustain.active()",Boolean.class),BrainProbe.of(unit).legacy("shadow.invisibility",io.github.noncontextual.playerecho.brain.skill.sustain.SplashInvisibility.class).active(pack.snap.tick),BrainProbe.of(unit).legacy("shadow.descend.active()",Boolean.class),BrainProbe.of(unit).legacy("shadow.escape.busy()",Boolean.class),BrainProbe.of(unit).legacy("shadow.pearlEscape.active()",Boolean.class),BrainProbe.of(unit).legacy("shadow.restock.active()",Boolean.class),HostFetch.of(actor).busy(),BrainProbe.of(unit).legacy("nav().clutter.unsticker.digOut",BlockPos.class),BrainProbe.of(unit).legacy("nav().clutter.unsticker.digStep",BlockPos.class));
                if(!terrain){
                    ctx.assertTrue(placed==0&&(elapsed<300||countWorld(ctx)==0),"terrain-off must produce no actual native construction");
                    if(elapsed<300)return false;
                    SoldierGameTests.log("AC-COMMANDER-BUILD PASS mode=%s placed=0 top=%.3f protectedFrames=%d",tag,highest[0],protectedFrames[0]);restore.run();return true;
                }
                boolean progressed=placed>=2&&highest[0]>=5&&countWorld(ctx)>=2&&count(actor,Items.END_STONE)<stockAt[0];
                if(progressed&&ctx.relativeVec(actor.position()).y>=4&&actor.onGround()&&!actor.isFallFlying())stable[0]++;else stable[0]=0;
                if(elapsed%40==0)SoldierGameTests.log("AC-COMMANDER-BUILD mode=%s elapsed=%d rank=%s at=%s usedBlocks=%d stock=%d highest=%.3f mode=%s flightOwner=%s move=%s look=%s order=%s leader=%s remembered=%s edits=%s nav=%s triggers=%s",tag,elapsed,TroopFixture.of(unit),ctx.relativeVec(actor.position()),placed,count(actor,Items.END_STONE),highest[0],UnitFixtures.state(pack),owner,input.moveBy,input.lookBy,BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class),ctx.relativeVec(leader.position()),BrainProbe.of(unit).legacy("command.leader()",io.github.noncontextual.playerecho.brain.core.Vec3.class),BrainProbe.of(unit).legacy("command",io.github.noncontextual.playerecho.brain.core.CommandLayer.class).groundEdits(),unit.nav().goalDebug(),unit.nav().trigDebug());
                ctx.assertTrue(elapsed<900,"default commander failed actual placement and height progress");
                if(stable[0]<3)return false;
                ctx.assertTrue(used(actor,Items.FIREWORK_ROCKET)==rocketAt[0],"this nearby construction positive must not be satisfied by flight");
                SoldierGameTests.log("AC-COMMANDER-BUILD PASS mode=%s placed=%d top=%.3f nativeGroundStable=%d protectedFrames=%d",tag,placed,highest[0],stable[0],protectedFrames[0]);restore.run();return true;
            }catch(RuntimeException ex){restore.run();throw ex;}
        });
    }
    private static int used(net.minecraft.server.level.ServerPlayer p,net.minecraft.world.item.Item item){return p.getStats().getValue(Stats.ITEM_USED.get(item));}
    private static int count(net.minecraft.server.level.ServerPlayer p,net.minecraft.world.item.Item item){int n=0;for(int i=0;i<p.getInventory().getContainerSize();i++)if(p.getInventory().getItem(i).is(item))n+=p.getInventory().getItem(i).getCount();return n;}
    private static int countWorld(GameTestHelper ctx){int n=0;for(int x=20;x<=50;x++)for(int y=1;y<=12;y++)for(int z=25;z<=55;z++)if(ctx.getLevel().getBlockState(ctx.absolutePos(new BlockPos(x,y,z))).is(Blocks.END_STONE))n++;return n;}
    private static Object flightOwner(MacePack pack){
        if(pack.lift.active())return pack.lift;
        if(pack.recovery.owned())return pack.recovery;
        if(pack.slot.airRunning())return BrainProbe.legacyOf(pack.slot,"run",Object.class);
        return null;
    }
}
