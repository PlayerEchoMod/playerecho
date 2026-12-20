package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.deploy.GlideCall;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.HostFetch;
import io.github.noncontextual.playerecho.world.SupplyMarks;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Rng;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.FireworkExplosion;
import net.minecraft.world.item.component.Fireworks;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.phys.Vec3;
import it.unimi.dsi.fastutil.ints.IntList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/** Real inventory classification, box placement/menu/mining/pickup and subsequent native propulsion. */
public class FlightSupplyGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_flight_supply_mixed",structure="fakesoldiers-gametest:arena_open",maxTicks=1500)
    public void combatStackDoesNotMaskBoxedFlightFuelAndRecoveredFuelReallyFlies(GameTestHelper ctx) { run(ctx,0); }
    @GameTest(environment="fakesoldiers-gametest:ac_flight_supply_combat",structure="fakesoldiers-gametest:arena_open",maxTicks=1100)
    public void winglessGeneralStillRecoversCombatOnlySupplyThroughOriginalResourceThree(GameTestHelper ctx) { run(ctx,1); }
    @GameTest(environment="fakesoldiers-gametest:ac_flight_supply_no_clean",structure="fakesoldiers-gametest:arena_open",maxTicks=1100)
    public void wingsAndOnlyStarredRocketsCannotFabricateFlightFuelButCanWalk(GameTestHelper ctx) { run(ctx,2); }

    private static ItemStack rocket(int count,boolean starred) {
        var stack=new ItemStack(Items.FIREWORK_ROCKET,count);
        var star=new FireworkExplosion(FireworkExplosion.Shape.BURST,IntList.of(1973019),IntList.of(4408131),false,false);
        stack.set(DataComponents.FIREWORKS,new Fireworks(starred?1:3,starred?Collections.nCopies(7,star):List.of()));return stack;
    }
    private static int loose(net.minecraft.server.level.ServerPlayer actor,boolean flight) {
        int count=0;for(int i=0;i<36;i++) {var stack=actor.getInventory().getItem(i);if(ItemCaps.firework(stack)&&ItemCaps.flightFirework(stack)==flight)count+=stack.getCount();}
        var offhand=actor.getOffhandItem();if(ItemCaps.firework(offhand)&&ItemCaps.flightFirework(offhand)==flight)count+=offhand.getCount();return count;
    }
    private static int loadedCombat(net.minecraft.server.level.ServerPlayer actor) {
        // Native Multishot copies one consumed round into several stored projectiles; count each loaded bow once.
        int rounds=0;
        for(int i=0;i<36;i++) {
            var bow=actor.getInventory().getItem(i);if(!ItemCaps.crossbow(bow))continue;
            var charged=bow.get(DataComponents.CHARGED_PROJECTILES);
            if(charged!=null&&charged.getItems().stream().anyMatch(p->ItemCaps.firework(p)&&!ItemCaps.flightFirework(p)))rounds++;
        }
        return rounds;
    }
    private static int boxed(net.minecraft.server.level.ServerPlayer actor,boolean flight) {
        int count=0;for(int i=0;i<36;i++) {var stack=actor.getInventory().getItem(i);var contents=stack.get(DataComponents.CONTAINER);if(!SupplyMarks.box(stack)||contents==null)continue;for(var item:contents.nonEmptyStream().toList())if(ItemCaps.firework(item)&&ItemCaps.flightFirework(item)==flight)count+=item.getCount();}return count;
    }
    private static ItemStack box(net.minecraft.server.level.ServerPlayer actor) {
        for(int i=0;i<36;i++)if(SupplyMarks.box(actor.getInventory().getItem(i)))return actor.getInventory().getItem(i);return ItemStack.EMPTY;
    }
    private static void run(GameTestHelper ctx,int mode) {
        boolean oldTerrain=LeaderArmy.nul().terrain,oldFixture=TerrainFixture.enabled;Long oldSeed=BotUnit.testSeed;
        Runnable restore=()->{LeaderArmy.nul().terrain=oldTerrain;TerrainFixture.enabled=oldFixture;BotUnit.testSeed=oldSeed;};
        long seed=11030491L+mode;int[] phase={0},began={0},rocketBase={0};
        boolean[] placed={false},opened={false},glided={false},walked={false};BlockPos[] site={null};
        String[] name={null},life={null},lastBoxObservation={null};UUID[] id={null};Vec3[] previous={null},groundStart={null};
        LeaderPanelGameTests.run(ctx,"gt_fuel_"+mode,(leader,tick)->{
            try {
                var world=ctx.getLevel();var server=world.getServer();var source=ctx.absoluteVec(new Vec3(5.5,1,40.5));var far=ctx.absoluteVec(new Vec3(73.5,1,40.5));
                ctx.assertTrue(tick<(mode==0?1450:1050),"real supply fixture exceeded bounded native action window");
                if(phase[0]==0) {
                    if(tick<3)return false;
                    SoldierGameTests.arena(ctx,42);LeaderArmy.nul().terrain=true;TerrainFixture.enabled=true;BotUnit.testSeed=seed;
                    // C6（AI 助手代定（11-05 夜，作者授权））：自己的补给盒被友军捡走 = 这趟补给丢失。将军在 HOLD 生效前先跟向首领、到了就开盒，
                    // 首领在 10.5 时掉落点离首领约 1 格、被首领捡走（v3c）；mode 1 把首领放到 30.5，开盒前将军跑不到首领 4 格内。
                    // mode 0 有意留在 10.5：HOLD 听到得晚（hearDelay 3–60 tick）时兵先走到首领身边再补给，11-06 起放盒格避开别的玩家捡得到的范围
                    // （ShulkerRestock.pickSite），两条路径都必须拿回盒子；单环境调试跑走身边那条、全集跑多半在 HOLD 点那条
                    var near=ctx.absoluteVec(new Vec3(mode==1?30.5:10.5,1,40.5));leader.teleportTo(world,near.x,near.y,near.z,Set.of(),90,0,false);
                    if(mode==1) {
                        var oldRandom=GlobalRng.get();GlobalRng.set(Rng.seeded(seed));
                        try {ctx.assertTrue(GtFixtures.troop(world,source,-90,TroopFixture.GENERAL,leader.getUUID(),false),"spawn actual wingless crossbow general");}
                        finally {GlobalRng.set(oldRandom);}name[0]=BotSpawning.lastSpawned;
                    } else {
                        ctx.assertTrue(GtFixtures.spawn(world,source,-90,GtFixtures.UNDERSCORE,leader.getUUID(),false,-1),"spawn actual canonical wing owner");name[0]=GtFixtures.UNDERSCORE.nick();
                    }
                    phase[0]=1;return false;
                }
                var unit=NullArmy.units().get(name[0]);var actor=server.getPlayerList().getPlayerByName(name[0]);
                if(phase[0]>1)ctx.assertTrue(unit!=null&&actor!=null,"actual supply owner disappeared");
                if(unit==null||actor==null||actor.tickCount<3)return false;
                if(phase[0]==1) {
                    actor.getInventory().clearContent();actor.setItemSlot(EquipmentSlot.CHEST,new ItemStack(Items.NETHERITE_CHESTPLATE));actor.setItemSlot(EquipmentSlot.OFFHAND,new ItemStack(Items.TOTEM_OF_UNDYING));
                    actor.getInventory().setItem(0,new ItemStack(mode==1?Items.CROSSBOW:Items.MACE));actor.getInventory().setItem(1,new ItemStack(Items.NETHERITE_PICKAXE));
                    actor.getInventory().setItem(8,new ItemStack(Items.COOKED_BEEF,64));
                    if(mode!=1) {actor.getInventory().setItem(2,new ItemStack(Items.ELYTRA));actor.getInventory().setItem(4,rocket(64,true));}
                    var reserve=new ItemStack(Items.LIME_SHULKER_BOX);reserve.set(DataComponents.CUSTOM_NAME,Component.literal("flight-combat-supply"));
                    reserve.set(DataComponents.CONTAINER,ItemContainerContents.fromItems(mode==0?List.of(rocket(64,false),rocket(64,false),new ItemStack(Items.DIAMOND,3)):List.of(rocket(64,true),new ItemStack(Items.DIAMOND,3))));
                    actor.getInventory().setItem(10,reserve);
                    for(String atom:new String[]{"glide","firework","quickSwap","armorSwap"})unit.habits.profile().override("tier."+atom,3);
                    unit.habits.profile().override("travel.windLaunch",0);unit.habits.profile().override("idle.style","stand");
                    var hold=LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),LeaderDispatcher.Action.of("null","order","area",java.math.BigDecimal.valueOf(source.x).toPlainString(),java.math.BigDecimal.valueOf(source.y).toPlainString(),java.math.BigDecimal.valueOf(source.z).toPlainString()).at("all"));
                    ctx.assertTrue(hold.ok(),"real calm HOLD accepted before resource observation");
                    id[0]=unit.id;life[0]=unit.incarnation;began[0]=tick;previous[0]=groundStart[0]=actor.position();rocketBase[0]=actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET));
                    ctx.assertTrue(loose(actor,true)==0,"start with no loose flight fuel");
                    if(mode==0)ctx.assertTrue(loose(actor,false)==64&&boxed(actor,true)==128,"actual mixed fixture is64 combat loose plus128 clean boxed");
                    phase[0]=2;return false;
                }
                ctx.assertTrue(actor.isAlive()&&id[0].equals(unit.id)&&life[0].equals(unit.incarnation),"supply and travel retain the actual owner/life");
                ctx.assertTrue(actor.position().distanceTo(previous[0])<6,"all observed actor movement is native continuous motion");previous[0]=actor.position();
                var skill=BrainProbe.of(unit).legacy("shadow.restock",io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock.class);
                if((tick-began[0])%40==0) {
                    var snap=BrainProbe.of(unit).legacy("shadow.mace.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class);var input=BotInput.of(actor);
                    String observed="nativeMenu="+actor.containerMenu.getClass().getSimpleName()+" cursor="+actor.containerMenu.getCarried()
                            +" using="+actor.isUsingItem()+" active="+actor.getUseItem()+" selected="+actor.getInventory().getSelectedSlot()
                            +" main="+actor.getMainHandItem()+" offhand="+actor.getOffhandItem()+" hp="+actor.getHealth()+" food="+actor.getFoodData().getFoodLevel()
                            +" ground="+actor.onGround()+" activeSupply="+(skill!=null&&skill.active())+" checkpoint="+(skill==null?null:skill.checkpoint())
                            +" bagBusy="+HostFetch.of(actor).busy()+" sustain="+BrainProbe.of(unit).legacy("shadow.sustain.active()",Boolean.class)+" move="+input.moveBy+" look="+input.lookBy+" hotbar="+input.hotbar.lastBy();
                    if(snap!=null) {
                        var view=snap.restock;
                        observed+=" snap="+snap.tick+" situation="+BrainProbe.of(unit).legacy("shadow.mace.snap.situation",io.github.noncontextual.playerecho.brain.core.Situation.class)+" hpLow="+snap.hpLow+" slotLock="+snap.inv.slotLock+" sources="+view.sources
                                +" allowed="+view.allowed+" near="+view.near+" available="+view.available+" prepared="+view.prepared
                                +" sourceValid="+view.sourceValid+" boxReady="+view.boxReady+" ownedBox="+view.ownedBox+" menuOwned="+view.menuOwned+" otherMenu="+view.otherMenu
                                +" loose="+view.looseResource+" takeSlot="+view.takeSlot+" recovered="+view.recovered+" canPlace="+view.canPlace+" canTouch="+view.canTouch
                                +" attackLocked="+view.attackLocked+" tool="+view.tool+" target="+(snap.target()==null?null:snap.target().id);
                    }
                    SoldierGameTests.log("AC-FLIGHT-SUPPLY-DETAIL mode=%d t=%d phase=%d looseFlight=%d boxedFlight=%d looseCombat=%d loadedCombat=%d placed=%s opened=%s pos=%s %s",mode,tick-began[0],phase[0],loose(actor,true),boxed(actor,true),loose(actor,false),loadedCombat(actor),placed[0],opened[0],ctx.relativeVec(actor.position()),observed);
                }
                if(skill!=null&&skill.site()!=null) {var at=skill.site();site[0]=BlockPos.containing(at.x(),at.y(),at.z());placed[0]|=world.getBlockState(site[0]).getBlock() instanceof ShulkerBoxBlock;}
                // S2-6：档 3 开盒→取→关在一 tick 内做完，成功的容器事务同样是"真开过盒"的证据
                opened[0]|=actor.containerMenu instanceof ShulkerBoxMenu||BotInput.of(actor).containerTxnsDone>0;
                if(mode==1) {
                    String boxes=FlightSupplyBoxObservation.describe(actor,site[0],unit.incarnation);
                    if(!boxes.equals(lastBoxObservation[0])) {
                        SoldierGameTests.log("AC-FLIGHT-SUPPLY-BOXES mode=%d t=%d testPhase=%d checkpoint=%s %s",mode,tick-began[0],phase[0],skill==null?null:skill.checkpoint(),boxes);
                        lastBoxObservation[0]=boxes;
                    }
                }
                if(skill!=null&&skill.working()&&phase[0]==2)ctx.assertTrue(skill.resource()==(mode==0?8:3),"no unrelated resource may steal the isolated box trip");
                if(mode==2) {
                    ctx.assertTrue(skill==null||!skill.working(),"combat stock cannot become a fabricated flight supply demand");
                    ctx.assertTrue(loose(actor,true)==0&&boxed(actor,true)==0&&loose(actor,false)==64&&boxed(actor,false)==64,"starred-only actor must preserve every actual rocket and never invent clean fuel");
                    ctx.assertTrue(!actor.isFallFlying()&&actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET))==rocketBase[0],"starred-only stock must never propel the wing owner");
                    if(phase[0]==2) {
                        leader.teleportTo(world,far.x,far.y,far.z,Set.of(),90,0,false);
                        var follow=LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),LeaderDispatcher.Action.of("null","order","follow").at("all"));ctx.assertTrue(follow.ok(),"real no-fuel FOLLOW accepted");
                        ctx.assertTrue(GlideCall.start(leader, ContentRegistry.NULL).contains("需要可用鞘翅")&&!GlideCall.any(),"actual recall rejects combat-only fuel instead of burning it");phase[0]=4;began[0]=tick;
                    }
                    var keys=actor.getLastClientInput();walked[0]|=actor.onGround()&&actor.position().distanceTo(groundStart[0])>4&&(keys.forward()||keys.left()||keys.right()||keys.backward());
                    if(tick-began[0]>=220&&walked[0]) {restore.run();return true;}return false;
                }
                if(phase[0]==2) {
                    if(!placed[0]||!opened[0]||skill==null||skill.working())return false;
                    var returned=box(actor);if(returned.isEmpty())return false;
                    ctx.assertTrue(returned.getHoverName().getString().equals("flight-combat-supply")&&actor.containerMenu==actor.inventoryMenu&&actor.containerMenu.getCarried().isEmpty(),"recover the original named box and close the actual native menu/cursor");
                    ctx.assertTrue(site[0]!=null&&world.getBlockState(site[0]).isAir(),"actual placed supply box must be mined and recovered");
                    var contents=returned.get(DataComponents.CONTAINER).nonEmptyStream().toList();ctx.assertTrue(contents.stream().anyMatch(it->it.is(Items.DIAMOND)&&it.getCount()==3),"unrelated boxed components/count survive native recovery");
                    if(mode==1) {
                        ctx.assertTrue(loose(actor,false)+loadedCombat(actor)==64&&boxed(actor,false)==0&&loose(actor,true)==0,"legacy resource3 still retrieves all combat ammo; a native crossbow preload may own one round");
                        SoldierGameTests.log("AC-FLIGHT-SUPPLY PASS combat-only legacy3 loose=%d loaded=%d",loose(actor,false),loadedCombat(actor));restore.run();return true;
                    }
                    ctx.assertTrue(loose(actor,false)==64&&loose(actor,true)==64&&boxed(actor,true)==64,"flight restock preserves combat64 and moves exactly one clean64 stack from the128 reserve");
                    rocketBase[0]=actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET));
                    leader.teleportTo(world,far.x,far.y,far.z,Set.of(),90,0,false);
                    var follow=LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),LeaderDispatcher.Action.of("null","order","follow").at("all"));ctx.assertTrue(follow.ok(),"real flight after resupply retains ordinary FOLLOW");phase[0]=3;
                }
                if(phase[0]==3) {
                    glided[0]|=actor.isFallFlying();ctx.assertTrue(loose(actor,false)==64,"native propulsion cannot consume the combat stack");
                    int uses=actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET))-rocketBase[0];
                    if(glided[0]&&uses>0) {ctx.assertTrue(loose(actor,true)<64,"actual native flight must consume the recovered clean fuel");SoldierGameTests.log("AC-FLIGHT-SUPPLY PASS mixed cleanLoose=%d cleanBox=%d combat=%d rocketUses=%d",loose(actor,true),boxed(actor,true),loose(actor,false),uses);restore.run();return true;}
                }
                if((tick-began[0])%40==0)SoldierGameTests.log("AC-FLIGHT-SUPPLY mode=%d t=%d phase=%d restock=%s resource=%d looseFlight=%d boxedFlight=%d looseCombat=%d menu=%s pos=%s glide=%s lift=%s",mode,tick-began[0],phase[0],skill==null?-1:skill.phase(),skill==null?-1:skill.resource(),loose(actor,true),boxed(actor,true),loose(actor,false),actor.containerMenu.getClass().getSimpleName(),ctx.relativeVec(actor.position()),actor.isFallFlying(),BrainProbe.of(unit).legacy("shadow.mace.lift.state()",String.class));
                return false;
            } catch(RuntimeException|Error failure) {restore.run();throw failure;}
        });
    }
}
