package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.SoldierEquipment;
import io.github.noncontextual.playerecho.unit.ElytraNet;
import io.github.noncontextual.playerecho.kits.KitStore;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InputTick;
import io.github.noncontextual.playerecho.input.InputTable;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import io.github.noncontextual.playerecho.brain.control.HotbarLayout;
import io.github.noncontextual.playerecho.brain.core.DescendView;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.mech.DescendProbe;
import io.github.noncontextual.playerecho.brain.mech.MaceProbe;
import it.unimi.dsi.fastutil.ints.IntList;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.FireworkExplosion;
import net.minecraft.world.item.component.Fireworks;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

public class CombatRocketGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_combat_rockets_seven",structure="fakesoldiers-gametest:arena_open",maxTicks=100)
    public void realPropulsionStockCountsMainHotbarAndOffhandOnceAcrossNativeTransfers(GameTestHelper ctx){
        var player=ctx.makeMockServerPlayerInLevel();var inv=player.getInventory();inv.clearContent();player.getEnderChestInventory().clearContent();
        try{
            inv.setItem(9,GtGear.elytraRockets(17));inv.setItem(2,GtGear.elytraRockets(5));
            player.setItemSlot(EquipmentSlot.OFFHAND,GtGear.elytraRockets(3));inv.setItem(10,GtGear.blackRockets(64));
            var box=new ItemStack(Items.SHULKER_BOX);box.set(DataComponents.CONTAINER,
                    net.minecraft.world.item.component.ItemContainerContents.fromItems(List.of(GtGear.elytraRockets(32))));
            inv.setItem(11,box);player.getEnderChestInventory().setItem(0,GtGear.elytraRockets(48));
            var probe=new MaceProbe();var view=new MaceView();probe.fill(view,player,player.getMainHandItem(),false);
            ctx.assertTrue(view.rocketStock==25&&view.fireworks==5,"only 17 main + 5 hotbar + 3 offhand clean rockets count; star ammunition, box and ender stock do not");
            player.inventoryMenu.clicked(9,0,net.minecraft.world.inventory.ClickType.SWAP,player);
            probe.fill(view,player,player.getMainHandItem(),false);
            ctx.assertTrue(inv.getItem(9).isEmpty()&&inv.getItem(0).getCount()==17&&view.rocketStock==25&&view.fireworks==22,
                    "a real main-to-hotbar swap must not masquerade as consumption in total propulsion stock");
            player.inventoryMenu.clicked(36,40,net.minecraft.world.inventory.ClickType.SWAP,player);
            probe.fill(view,player,player.getMainHandItem(),false);
            ctx.assertTrue(player.getOffhandItem().getCount()==17&&view.rocketStock==25&&view.fireworks==8,
                    "a real hotbar/offhand swap retains total stock and counts the offhand exactly once");
            probe.fill(view,player,player.getMainHandItem(),false);
            ctx.assertTrue(view.rocketStock==25,"repeated perception must reset rather than accumulate total stock");
            player.setItemSlot(EquipmentSlot.OFFHAND,GtGear.blackRockets(13));probe.fill(view,player,player.getMainHandItem(),false);
            ctx.assertTrue(view.rocketStock==8,"explosive offhand ammunition must not confirm or postpone an ordinary propulsion request");
            SoldierGameTests.log("AC-FIREWORK-STOCK actual main/hotbar/offhand SWAPs retain 25 clean rockets; explosive/boxed/ender stock excluded and repeated fill resets");
            ctx.succeed();
        }finally{inv.clearContent();player.getEnderChestInventory().clearContent();}
    }

    @GameTest(environment="fakesoldiers-gametest:ac_combat_rockets_seven",structure="fakesoldiers-gametest:arena_open",maxTicks=100)
    public void sevenStarCombatDefaultsPreserveFlightSuppliesAndUserOverrides(GameTestHelper ctx) {
        var server=ctx.getLevel().getServer();
        combat(ctx,GtGear.blackRockets(13),13,"factory");
        combat(ctx,KitFind.first(Kits.builtinDefault(server,"person:SpokeIsHere.null_leader"),s->s.is(Items.FIREWORK_ROCKET)&&!s.getOrDefault(DataComponents.FIREWORKS,new Fireworks(1,List.of())).explosions().isEmpty()),64,"null:leader combat rockets");
        for(String id:List.of("troop:null_general.spoke","troop:null_general.jamato")){
            var items=Kits.builtinDefault(server,id);
            combat(ctx,items.get(7),64,id+"/7");combat(ctx,items.get(40),64,id+"/40");
        }
        flight(ctx,GtGear.elytraRockets(17),"flight factory");
        ctx.assertTrue(GtGear.elytraRockets(17).getCount()==17,"flight factory must preserve requested count");
        for(String id:List.of("troop:null_commander.spoke","troop:null_commander.jamato",GtFixtures.SLICEE.kit()))
            ctx.assertTrue(flightSupplies(ctx,Kits.builtinDefault(server,id),id)>0,"actual commander and slicee defaults must still supply flight rockets: "+id);
        String wraith = "troop:null_wraith.spoke";
        ctx.assertTrue(flightSupplies(ctx,Kits.builtinDefault(server,wraith),wraith)==192,"Wraith must carry 192 unstarred flight-three rockets including boxed reserves: "+wraith);
        preserveOverride(ctx);
        SoldierGameTests.log("AC-COMBAT-ROCKETS factory plus five saved default stacks have seven black large-ball stars without fade/flight one; flight supplies unchanged; user override retained");
        ctx.succeed();
    }
    @GameTest(environment="fakesoldiers-gametest:ac_combat_rocket_probes",structure="fakesoldiers-gametest:arena_open",maxTicks=200)
    public void flightSelectionAndRealProbesExcludeBothOneAndSevenStarAmmunition(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx,"gt_combat_flight",(player,tick)->{
            var one=new ItemStack(Items.FIREWORK_ROCKET,9);one.set(DataComponents.FIREWORKS,new Fireworks(1,List.of(explosion())));
            var seven=GtGear.blackRockets(11);var plain=GtGear.elytraRockets(17);var vanilla=new ItemStack(Items.FIREWORK_ROCKET);
            vanilla.remove(DataComponents.FIREWORKS);
            ctx.assertTrue(!ItemCaps.flightFirework(one)&&!ItemCaps.flightFirework(seven)&&ItemCaps.flightFirework(plain)&&ItemCaps.flightFirework(vanilla)
                    &&!ItemCaps.flightFirework(new ItemStack(Items.ARROW)),"propulsion must accept only unstarred rockets, including a missing fireworks component");
            ctx.assertTrue(ItemCaps.firework(one)&&ItemCaps.firework(seven)&&ItemCaps.category(seven)==HotbarLayout.Cat.FIREWORK,"combat ammunition and generic firework classification must remain usable");
            var inv=player.getInventory();inv.clearContent();inv.setItem(0,one);inv.setItem(1,seven);inv.setItem(3,new ItemStack(Items.MACE));inv.setItem(4,new ItemStack(Items.ELYTRA));inv.setItem(12,plain);
            SoldierEquipment.settle(player,null);
            int flightSlot=BotInput.hotbar(player,ItemCaps::flightFirework);ctx.assertTrue(flightSlot>=0&&inv.getItem(flightSlot).getCount()==17,"starred hotbar ammunition must not prevent fetching unstarred backpack rockets");
            var mace=new MaceView();new MaceProbe().fill(mace,player,ItemStack.EMPTY,false);
            var descend=new DescendView();new DescendProbe().fill(descend,player,true,null,false,ctx.getLevel().getServer().getTickCount());
            ctx.assertTrue(mace.firework==flightSlot&&mace.fireworks==17&&mace.fireworkFlight==3,"actual mace probe must select and count only the flight supply");
            ctx.assertTrue(descend.fireworks==17&&descend.fireworkFlight==3&&descend.fireworkSlot==flightSlot,"actual descent probe must exclude combat ammunition and expose the actual flight slot");
            ctx.assertTrue(ElytraNet.missing(player)==null,"mixed inventory retains genuine flight capability");
            inv.setItem(flightSlot,ItemStack.EMPTY);
            new MaceProbe().fill(mace,player,ItemStack.EMPTY,false);
            new DescendProbe().fill(descend,player,true,null,false,ctx.getLevel().getServer().getTickCount());
            ctx.assertTrue(mace.firework<0&&mace.fireworks==0&&descend.fireworks==0&&descend.fireworkSlot<0&&"no rockets".equals(ElytraNet.missing(player)),"star-only inventories must not claim propulsion capability");
            combat(ctx,Kits.builtinDefault(ctx.getLevel().getServer(),"troop:null_general.spoke").get(40),64,"crossbow offhand ammunition remains seven-star");
            SoldierGameTests.log("AC-COMBAT-FLIGHT real mixed-inventory probes select/count unstarred rockets; one/seven-star-only inventory has no propulsion");
            return true;
        });
    }
    @GameTest(environment="fakesoldiers-gametest:ac_combat_rockets_seven",structure="fakesoldiers-gametest:arena_open",maxTicks=220)
    public void nativeInputRechecksLateStarredHandsWithoutBlockingOrdinaryMainHandUse(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx,"gt_rocket_input",(player,tick)->{
            if(tick<70||(tick-70)%6!=0)return false;
            int mode=(tick-70)/6;var input=BotInput.of(player);input.release(player);player.releaseUsingItem();
            player.getInventory().clearContent();player.getInventory().setSelectedSlot(0);
            player.snapTo(ctx.absoluteVec(new Vec3(10.5,15,10.5)),0,-80);player.setYHeadRot(0);
            player.setDeltaMovement(Vec3.ZERO);player.setOnGround(false);player.setItemSlot(EquipmentSlot.CHEST,new ItemStack(Items.ELYTRA));player.startFallFlying();
            ctx.assertTrue(player.isFallFlying(),"input fixture must really be gliding");
            ItemStack main=switch(mode){case 0,2->GtGear.elytraRockets(7);case 1->ItemStack.EMPTY;
                case 3->new ItemStack(Items.GOLDEN_APPLE,2);case 4->new ItemStack(Items.CROSSBOW);default->new ItemStack(Items.SHIELD);};
            player.setItemInHand(InteractionHand.MAIN_HAND,main);player.setItemInHand(InteractionHand.OFF_HAND,mode==0?ItemStack.EMPTY:GtGear.blackRockets(8));
            int before=ctx.getLevel().getEntitiesOfClass(FireworkRocketEntity.class,player.getBoundingBox().inflate(8),e->true).size();
            float health=player.getHealth();BotInput.use(player);
            if(mode==0)player.setItemInHand(InteractionHand.MAIN_HAND,GtGear.blackRockets(8));
            flush(player);
            if(mode<=1){
                var hand=mode==0?InteractionHand.MAIN_HAND:InteractionHand.OFF_HAND;
                ctx.assertTrue(player.getItemInHand(hand).getCount()==8&&player.getHealth()==health,"late or offhand seven-star rocket must not be consumed or damage the gliding bot");
                ctx.assertTrue(ctx.getLevel().getEntitiesOfClass(FireworkRocketEntity.class,player.getBoundingBox().inflate(8),e->true).size()==before,"blocked explosive rocket must not spawn through the native input path");
            }else if(mode==2){
                ctx.assertTrue(player.getMainHandItem().getCount()==6&&player.getOffhandItem().getCount()==8,"native unstarred main-hand rocket must still boost without using starred offhand ammunition");
                ctx.assertTrue(ctx.getLevel().getEntitiesOfClass(FireworkRocketEntity.class,player.getBoundingBox().inflate(8),e->true).size()>before,"clean propulsion must create the real vanilla rocket");
            }else{
                ctx.assertTrue(player.isUsingItem()&&player.getUsedItemHand()==InteractionHand.MAIN_HAND&&player.getUseItem().is(main.getItem()),"starred offhand must not suppress main-hand food, crossbow charging or shield use: "+mode);
                ctx.assertTrue(player.getOffhandItem().getCount()==8,"ordinary main-hand use must leave combat ammunition untouched");
            }
            if(mode==5){
                SoldierGameTests.log("AC-COMBAT-ROCKET-INPUT native flush rejects late/offhand starred rockets while gliding; clean boost, food, crossbow and shield still work");return true;
            }
            return false;
        });
    }
    private static void flush(net.minecraft.server.level.ServerPlayer player) {
        InputTick.beforeTick(player);InputTick.afterTick(player);
        // Match InputGameTests: this isolated input pass must not be consumed again by natural ticking.
        try{
            var stamp=InputTable.Entry.class.getDeclaredField("stamp");stamp.setAccessible(true);
            stamp.setInt(BotInput.of(player),player.level().getServer().getTickCount()-3);
        }catch(ReflectiveOperationException failure){throw new IllegalStateException(failure);}
        BotInput.of(player).audit.reset();
    }
    private static FireworkExplosion explosion() {
        return new FireworkExplosion(FireworkExplosion.Shape.LARGE_BALL,IntList.of(DyeColor.BLACK.getFireworkColor()),IntList.of(),false,false);
    }
    private static void combat(GameTestHelper ctx,ItemStack rocket,int count,String label) {
        ctx.assertTrue(rocket.is(Items.FIREWORK_ROCKET)&&rocket.getCount()==count,"combat rocket type/count changed: "+label);
        var expected=new Fireworks(1,Collections.nCopies(7,explosion()));
        ctx.assertTrue(expected.equals(rocket.get(DataComponents.FIREWORKS)),"combat stars, flight, shape, colors, fade, trail or twinkle mismatch: "+label);
    }
    private static void flight(GameTestHelper ctx,ItemStack rocket,String label) {
        ctx.assertTrue(rocket.is(Items.FIREWORK_ROCKET)&&new Fireworks(3,List.of()).equals(rocket.get(DataComponents.FIREWORKS)),
                "flight rockets must remain unstarred and flight three: "+label);
    }
    private static int flightSupplies(GameTestHelper ctx,List<ItemStack> items,String label) {
        int count=0;
        for(var item:items){
            if(item.is(Items.FIREWORK_ROCKET)){flight(ctx,item,label);count+=item.getCount();}
            var contents=item.get(DataComponents.CONTAINER);
            if(contents!=null)count+=flightSupplies(ctx,contents.nonEmptyStream().toList(),label+"/container");
        }
        return count;
    }
    private static void preserveOverride(GameTestHelper ctx) {
        var server=ctx.getLevel().getServer();var root=WorldState.players().read(SoldierGameTests.KIT_OWNER);
        var custom=new ItemStack(Items.FIREWORK_ROCKET,12);
        custom.set(DataComponents.FIREWORKS,new Fireworks(2,List.of(explosion())));
        custom.set(DataComponents.CUSTOM_NAME,Component.literal("player custom one-star rocket").withStyle(s->s.withItalic(false)));
        var raw=new ArrayList<JsonElement>(Collections.nCopies(Kits.SIZE,JsonNull.INSTANCE));
        raw.set(7,ItemStack.CODEC.encodeStart(Kits.ops(server),custom).getOrThrow());
        KitStore.putOverride(root,"troop:null_general.spoke",raw);
        var before=root.get(KitStore.KEY).deepCopy();
        var other=WorldState.players().read(java.util.UUID.randomUUID());
        combat(ctx,Kits.effective(server,"troop:null_general.spoke",other).get(7),64,"another owner retains the default");
        combat(ctx,Kits.builtinDefault(server,"troop:null_general.spoke").get(7),64,"default behind override");
        ctx.assertTrue(ItemStack.matches(custom,Kits.effective(server,"troop:null_general.spoke",root).get(7)),"existing custom rocket components and count must override the updated builtin");
        ctx.assertTrue(before.equals(root.get(KitStore.KEY)),"reading new defaults must not migrate or rewrite player overrides");
    }
    @GameTest(environment="fakesoldiers-gametest:ac_combat_rocket_damage",structure="fakesoldiers-gametest:arena_open",maxTicks=400)
    public void vanillaExplosionsDealMoreActualDamageWithSevenStarsUnderMatchedConditions(GameTestHelper ctx) {
        CritFixGameTests.floor(ctx);
        var world=ctx.getLevel();Vec3 center=ctx.absoluteVec(new Vec3(10.5,2,10.5)),targetAt=ctx.absoluteVec(new Vec3(12.5,1,10.5));
        int[] stars={1,7,7,1},trial={0};long[] began={-1};int[] lifetimes=new int[4];double[] damage=new double[4];
        float[] nativeHealth={0},nativeHeight={0},nativeWidth={0};boolean[] finished={false};
        Villager[] target={null};FireworkRocketEntity[] rocket={null};
        Runnable cleanup=()->{if(rocket[0]!=null&&!rocket[0].isRemoved())rocket[0].discard();if(target[0]!=null&&!target[0].isRemoved())target[0].discard();};
        ctx.failIfEver(()->{
            if(finished[0])return;
            try{
                int i=trial[0];
                if(rocket[0]==null){
                    target[0]=ctx.spawn(EntityType.VILLAGER,new Vec3(12.5,1,10.5));
                    target[0].setNoAi(true);target[0].setNoGravity(true);
                    var victim=target[0];
                    if(i==0){nativeHealth[0]=victim.getHealth();nativeHeight[0]=victim.getBbHeight();nativeWidth[0]=victim.getBbWidth();}
                    ctx.assertTrue(victim.getHealth()==nativeHealth[0]&&victim.getMaxHealth()==nativeHealth[0]
                            &&victim.getBbHeight()==nativeHeight[0]&&victim.getBbWidth()==nativeWidth[0],"each trial must start with the same native full health and body geometry");
                    ctx.assertTrue(victim.getArmorValue()==0&&victim.getAbsorptionAmount()==0&&victim.getActiveEffects().isEmpty()
                            &&!victim.isInvulnerable()&&victim.hurtTime==0&&victim.invulnerableTime==0&&victim.getLastDamageSource()==null,
                            "fresh victim must have no armor, effects, prior damage or invulnerability frames");
                    for(var slot:List.of(EquipmentSlot.HEAD,EquipmentSlot.CHEST,EquipmentSlot.LEGS,EquipmentSlot.FEET,EquipmentSlot.MAINHAND,EquipmentSlot.OFFHAND))
                        ctx.assertTrue(victim.getItemBySlot(slot).isEmpty(),"damage comparison must not hide equipment protection");
                    var ammunition=GtGear.blackRockets(1);var fireworks=ammunition.get(DataComponents.FIREWORKS);
                    ctx.assertTrue(fireworks!=null&&fireworks.flightDuration()==1&&fireworks.explosions().size()==7,"comparison must begin with the actual seven-star flight-one factory stack");
                    if(stars[i]==1)ammunition.set(DataComponents.FIREWORKS,new Fireworks(1,List.of(fireworks.explosions().getFirst())));
                    // A stationary crossbow-style rocket keeps both trials' blast center identical.
                    // Its vanilla lifespan and explosion path are untouched; no damage or explode method is invoked.
                    rocket[0]=new FireworkRocketEntity(world,ammunition,center.x,center.y,center.z,true);
                    rocket[0].setNoGravity(true);rocket[0].setDeltaMovement(Vec3.ZERO);
                    ctx.assertTrue(world.addFreshEntity(rocket[0]),"spawn actual vanilla firework entity");began[0]=ctx.getTick();return;
                }
                var victim=target[0];var projectile=rocket[0];
                ctx.assertTrue(projectile.position().distanceToSqr(center)<1e-10,"both vanilla rockets must explode at the identical fixed center");
                double delta=nativeHealth[0]-victim.getHealth();
                if(!projectile.isRemoved()){
                    ctx.assertTrue(victim.position().distanceToSqr(targetAt)<1e-10,"the undamaged target must remain at the same explosion distance");
                    ctx.assertTrue(delta==0&&victim.getAbsorptionAmount()==0&&victim.getArmorValue()==0&&victim.getActiveEffects().isEmpty()
                            &&victim.hurtTime==0&&victim.invulnerableTime==0&&victim.getLastDamageSource()==null,
                            "unrelated damage or protection must not contaminate a pending trial");
                    ctx.assertTrue(ctx.getTick()-began[0]<=80,"flight-one rocket must naturally expire; the fixture must not force an explosion");return;
                }
                var source=victim.getLastDamageSource();
                ctx.assertTrue(ctx.getTick()-began[0]>=10&&delta>0&&delta<nativeHealth[0]&&victim.getHealth()>0,"actual natural explosion must deal measurable damage without health-floor clipping");
                ctx.assertTrue(source!=null&&source.is(DamageTypes.FIREWORKS)&&source.getDirectEntity()==projectile,"only this real rocket's vanilla explosion may supply the measured health delta");
                damage[i]=delta;lifetimes[i]=(int)(ctx.getTick()-began[0]);
                SoldierGameTests.log("AC-COMBAT-ROCKET-DAMAGE trial=%d stars=%d lifeTicks=%d blast=%s target=%s nativeHp=%.2f afterHp=%.2f actualDelta=%.3f source=FIREWORKS",
                        i,stars[i],lifetimes[i],center,targetAt,nativeHealth[0],victim.getHealth(),delta);
                cleanup.run();rocket[0]=null;target[0]=null;trial[0]++;
                if(trial[0]<stars.length)return;
                double minSeven=Math.min(damage[1],damage[2]),maxOne=Math.max(damage[0],damage[3]);
                ctx.assertTrue(minSeven>=maxOne*1.5&&minSeven>maxOne+2,"seven-star actual health damage must materially exceed both one-star controls: "+java.util.Arrays.toString(damage));
                SoldierGameTests.log("AC-COMBAT-ROCKET-DAMAGE pass ABBA stars=%s actualDeltas=%s naturalLifeTicks=%s minSeven/maxOne=%.3f; explosion effect only, not total combat strength",
                        java.util.Arrays.toString(stars),java.util.Arrays.toString(damage),java.util.Arrays.toString(lifetimes),minSeven/maxOne);
                finished[0]=true;ctx.succeed();
            }catch(RuntimeException failure){finished[0]=true;cleanup.run();throw failure;}
        });
    }
}
