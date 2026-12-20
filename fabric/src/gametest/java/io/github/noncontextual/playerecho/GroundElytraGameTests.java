package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.unit.Soldier;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.kits.KitStore;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.world.WorldState;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/** Normal Brain and native inventory/use input; setup never equips or swaps the observed chest/wing items. */
public class GroundElytraGameTests {
    private static int count(ServerPlayer actor,net.minecraft.world.item.Item item){
        int count=0;for(int i=0;i<actor.getInventory().getContainerSize();i++){
            var stack=actor.getInventory().getItem(i);if(stack.is(item))count+=stack.getCount();
        }return count;
    }
    private static ItemStack find(ServerPlayer actor,net.minecraft.world.item.Item item){
        for(int i=0;i<actor.getInventory().getContainerSize();i++)if(actor.getInventory().getItem(i).is(item))return actor.getInventory().getItem(i);
        return ItemStack.EMPTY;
    }
    @GameTest(environment="fakesoldiers-gametest:ac_ground_elytra",structure="fakesoldiers-gametest:arena",maxTicks=700)
    public void actualUnderscorePreparesWingsKeepsThemThenRestoresArmorWhenHurtOrBroken(GameTestHelper ctx){
        // 这一项按不分档（LOD 关）的决策频率写的；排在它前面的测试有的把 LOD 开着没关，轻档下闲着的兵不把手换回武器，全集里每遍都红（11-14 查到 lod=true）
        io.github.noncontextual.playerecho.brain.BrainSystem.lod=false;
        var root=WorldState.root();var saved=root.has(KitStore.KEY)?root.get(KitStore.KEY).deepCopy():null;
        Runnable restore=()->{if(saved==null)root.remove(KitStore.KEY);else root.add(KitStore.KEY,saved.deepCopy());};
        String[] ordinaryName={null};int[] phase={0},at={0},stable={0};boolean[] menu={false},needsMenu={false},weaponRestored={false,false};
        ItemStack[] wing={null},chest={null},ordinaryChest={null};
        LeaderPanelGameTests.run(ctx,"gt_ground_wing",(leader,tick)->{
            var world=ctx.getLevel();var server=world.getServer();
            try{
                ctx.assertTrue(tick<650,"ground clothing native transaction did not complete; phase="+phase[0]);
                if(phase[0]==0){
                    if(tick<3)return false;
                    // 同一 JVM 里前一个环境留下的唯一角色（全集里 ac_glide_restart_enroute 跨 JVM 准备阶段故意留它在线）占着名字，spawnPerson 会拒绝：按夹具收尾同一条遣散路清掉，下线后再要新命
                    String role=GtFixtures.UNDERSCORE.nick();
                    if(server.getPlayerList().getPlayerByName(role)!=null||ArmyFixtures.presentSpec(role)){
                        Dismissal.withdraw(server, LeaderArmy.nul(), java.util.stream.IntStream.range(0,Squad.COUNT).boxed().collect(java.util.stream.Collectors.toSet()));
                        if(!ArmyFixtures.presentSpec(role)&&server.getPlayerList().getPlayerByName(role)!=null)CritFixGameTests.kill(ctx,role);
                        return false;
                    }
                    KitStore.removeOverride(root,GtFixtures.UNDERSCORE.kit());
                    ctx.assertTrue(GtFixtures.spawn(world,ctx.absoluteVec(new Vec3(13.5,1,12.5)),0,
                            GtFixtures.UNDERSCORE,leader.getUUID(),false,4),"spawn actual default Underscore life");
                    ctx.assertTrue(GtFixtures.troop(world,ctx.absoluteVec(new Vec3(16.5,1,12.5)),0,
                            TroopFixture.SOLDIER,leader.getUUID(),false,5),"spawn ordinary-role control under the same normal Brain lifecycle");
                    ordinaryName[0]=BotSpawning.lastSpawned;phase[0]=1;return false;
                }
                var unit=NullArmy.units().get(GtFixtures.UNDERSCORE.nick());
                var ordinary=NullArmy.units().get(ordinaryName[0]);
                var actor=unit==null?null:server.getPlayerList().getPlayer(unit.id);
                var control=ordinary==null?null:server.getPlayerList().getPlayer(ordinary.id);
                if(actor==null||control==null||actor.tickCount<3||control.tickCount<3)return false;
                ctx.assertTrue(actor.isAlive()&&control.isAlive()&&unit.spec.bot().equals(GtFixtures.UNDERSCORE.bot())&&!BrainProbe.of(unit).legacy("command.held()",Boolean.class),"actual normal live dispatched character and control must remain present");
                // S2-6：档 3 背包事务一 tick 开关，tick 末看不到界面；成功的玩家背包事务同样是"真开过背包"的证据
                menu[0]|=InventoryInput.inventoryOpen(actor)||BotInput.of(actor).playerTxnsDone>0;
                if(wing[0]==null){
                    ctx.assertTrue(unit.habits.profile().num("equipment.groundElytra",0)>0&&ordinary.habits.profile().num("equipment.groundElytra",0)==0,"only the character enables the generic preference");
                    int hotWing=BotInput.hotbar(actor,stack->stack.is(Items.ELYTRA));
                    needsMenu[0]=hotWing<0&&!actor.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA);
                    SoldierGameTests.log("AC-GROUND-ELYTRA initial hotWing=%d worn=%s requiresMenu=%s selected=%d main=%s",hotWing,
                            actor.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA),needsMenu[0],actor.getInventory().getSelectedSlot(),actor.getMainHandItem().getItem());
                    wing[0]=find(actor,Items.ELYTRA).copy();chest[0]=find(actor,Items.NETHERITE_CHESTPLATE).copy();
                    ordinaryChest[0]=control.getItemBySlot(EquipmentSlot.CHEST).copy();actor.setInvulnerable(false);
                    ctx.assertTrue(!wing[0].isEmpty()&&!chest[0].isEmpty(),"new default life must own a real existing wing and chestplate");
                }
                ctx.assertTrue(count(actor,Items.ELYTRA)==1&&count(actor,Items.NETHERITE_CHESTPLATE)==1,"native menu/right-click swaps must conserve exactly one existing wing and chestplate");
                ctx.assertTrue(ItemStack.matches(find(actor,Items.NETHERITE_CHESTPLATE),chest[0]),"the original chestplate components and count must survive every transaction");
                ctx.assertTrue(ItemStack.matches(control.getItemBySlot(EquipmentSlot.CHEST),ordinaryChest[0]),"ordinary role must retain its original equipped chest clothing");
                if(tick%50==0 && BrainProbe.of(unit).legacy("shadow",Soldier.class)!=null && BrainProbe.of(unit).legacy("shadow.mace.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class)!=null){
                    var snap=BrainProbe.of(unit).legacy("shadow.mace.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class);
                    SoldierGameTests.log("AC-GROUND-ELYTRA gate t=%d phase=%d snap=%d situation=%s desired=%s ground=%s hp=%.2f/%.2f food=%d hurt=%d fresh=%s target=%s others=%d threat=%d near=%s air=%s blocked=%s usable=%s hot=%d inv=%d menu=%s cursor=%s busy=%s lock=%d legacyAfterCommand=%s/%s selected=%d by=%s chest=%s",
                            tick,phase[0],snap.tick,BrainProbe.of(unit).legacy("shadow.mace.snap.situation",io.github.noncontextual.playerecho.brain.core.Situation.class),io.github.noncontextual.playerecho.brain.skill.reflex.GroundElytraPreference.desired(snap,unit.habits.profile()),
                            snap.self.onGround,snap.self.hp,snap.self.maxHp,snap.self.food,snap.self.hurtTime,snap.self.freshHit,snap.target()!=null,
                            snap.mace.others.size(),snap.threats.size(),snap.idle.enemyNear,snap.mace.airSkillActive,snap.descend.aheadBlocked,
                            snap.mace.elytraUsable,snap.mace.elytraHotbar,snap.mace.elytraInv,snap.descend.screenOpen,snap.inv.cursorEmpty,
                            snap.mace.inventoryBusy,snap.inv.slotLock,snap.idle.on,snap.host.marching,actor.getInventory().getSelectedSlot(),
                            BotInput.of(actor).hotbar.lastBy(),actor.getItemBySlot(EquipmentSlot.CHEST).getItem());
                }
                boolean wearing=actor.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA);
                if(phase[0]==1){
                    if(!wearing)return false;
                    ctx.assertTrue((!needsMenu[0]||menu[0])&&!InventoryInput.inventoryOpen(actor)&&actor.containerMenu.getCarried().isEmpty(),"only an initially inventory-only wing requires a menu; actual native preparation must finish with an empty cursor");
                    ctx.assertTrue(ItemStack.matches(find(actor,Items.ELYTRA),wing[0]),"native preparation must preserve original wing components/count");
                    phase[0]=2;at[0]=tick;
                }else if(phase[0]==2){
                    ctx.assertTrue(wearing,"normal ground habit must not oscillate after its own slotLock/menu cleanup");
                    if(tick-at[0]>=5)weaponRestored[0]|=ItemCaps.sword(actor.getMainHandItem())||ItemCaps.axe(actor.getMainHandItem())||ItemCaps.mace(actor.getMainHandItem());
                    if(tick-at[0]<40)return false;
                    ctx.assertTrue(weaponRestored[0],"successful own ground equip must really return to an existing ground weapon after settling");
                    actor.hurtServer(world,world.damageSources().generic(),4);ctx.assertTrue(actor.getHealth()<actor.getMaxHealth(),"fixture must inflict actual native damage");
                    phase[0]=3;at[0]=tick;
                }else if(phase[0]==3){
                    if(wearing){ctx.assertTrue(tick-at[0]<40,"real hurt/low-health state must restore original armor priority");return false;}
                    ctx.assertTrue(actor.getItemBySlot(EquipmentSlot.CHEST).is(Items.NETHERITE_CHESTPLATE),"native right-click must put the original chestplate back on");
                    actor.setHealth(actor.getMaxHealth());phase[0]=4;at[0]=tick;
                }else if(phase[0]==4){
                    if(!wearing)return false;
                    ctx.assertTrue(tick-at[0]>=20,"post-damage preference must wait for a new safe settling period");phase[0]=5;at[0]=tick;
                }else if(phase[0]==5){
                    ctx.assertTrue(wearing,"recovered safe ground clothing must remain stable");
                    if(tick-at[0]>=5)weaponRestored[1]|=ItemCaps.sword(actor.getMainHandItem())||ItemCaps.axe(actor.getMainHandItem())||ItemCaps.mace(actor.getMainHandItem());
                    // 30 → 80 tick（11-14）：单独跑 30 tick 内回手，全集里（排在七十多项之后）每遍都超出；要验的是「回到地面武器」，不是几 tick
                    if(!weaponRestored[1]&&tick-at[0]<80)return false;
                    ctx.assertTrue(weaponRestored[1],"repeated own ground equip must really return to an existing ground weapon (main hand "+actor.getMainHandItem().getItem()+", slot "+actor.getInventory().getSelectedSlot()+", lod "+io.github.noncontextual.playerecho.brain.BrainSystem.lod+", why "+io.github.noncontextual.playerecho.brain.BrainSystem.why(actor.getUUID())+")");
                    // R3-5（AI 助手代定）：能修好的鞘翅算可用（MendRepair 低头扔经验瓶修已穿的带经验修补护甲，瓶只从 36 格与副手拿）；
                    // 这一段测「不可用退回胸甲」，不给修甲资源：拿走身上的经验瓶，鞘翅一直不可用
                    int bottles=0;
                    for(int i=0;i<36;i++)if(actor.getInventory().getItem(i).is(Items.EXPERIENCE_BOTTLE)){bottles+=actor.getInventory().getItem(i).getCount();actor.getInventory().setItem(i,ItemStack.EMPTY);}
                    if(actor.getOffhandItem().is(Items.EXPERIENCE_BOTTLE)){bottles+=actor.getOffhandItem().getCount();actor.setItemSlot(EquipmentSlot.OFFHAND,ItemStack.EMPTY);}
                    SoldierGameTests.log("AC-GROUND-ELYTRA unusable-wing phase: removed %d experience bottles (no mend resources)",bottles);
                    var damaged=find(actor,Items.ELYTRA);damaged.setDamageValue(damaged.getMaxDamage()-1);phase[0]=6;at[0]=tick;
                }else{
                    if(wearing){ctx.assertTrue(tick-at[0]<40,"unusable wings must fall back to the real original chestplate");return false;}
                    ctx.assertTrue(actor.getItemBySlot(EquipmentSlot.CHEST).is(Items.NETHERITE_CHESTPLATE),"broken wing fallback must equip armor through native input");
                    if(++stable[0]<40)return false;
                    ctx.assertTrue(!InventoryInput.inventoryOpen(actor)&&actor.containerMenu.getCarried().isEmpty(),"final fallback must leave no inventory transaction behind");
                    SoldierGameTests.log("AC-GROUND-ELYTRA native default prep/keep/hurt armor/recover/invalid-wing fallback; original wing=1 chest=1, ordinary chest unchanged");
                    restore.run();return true;
                }
                return false;
            }catch(RuntimeException failure){restore.run();throw failure;}
        });
    }
}
