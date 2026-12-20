package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.kits.KitStore;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.input.HostFetch;
import io.github.noncontextual.playerecho.world.WorldState;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.Vec3;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/** Default equipment, ordinary melee branch, real command/Brain/input/damage; no artificial weapon equip or damage. */
public class GroundSwordGameTests {
    private static final Map<UUID,Probe> ACTIVE=new HashMap<>();
    private static boolean registered;
    private static final class Probe {
        final ServerPlayer actor;int hits,swords,grounded,wrong,smashes;String last="none";
        Probe(ServerPlayer actor){this.actor=actor;}
    }
    private static void register() {
        if(registered)return;registered=true;
        ServerLivingEntityEvents.AFTER_DAMAGE.register((victim,source,base,taken,blocked)->{
            var probe=ACTIVE.get(victim.getUUID());if(probe==null||source.getEntity()!=probe.actor||taken<=0||blocked)return;
            if(source.is(DamageTypes.MACE_SMASH)){probe.smashes++;return;}
            if(!source.is(DamageTypes.PLAYER_ATTACK))return;
            // This callback runs within native damage application, before any later-tick weapon restoration.
            var actual=probe.actor.getMainHandItem();probe.last=actual.getItem().toString();probe.hits++;
            if(ItemCaps.sword(actual))probe.swords++;else probe.wrong++;
            if(probe.actor.onGround())probe.grounded++;
        });
    }
    @GameTest(environment="fakesoldiers-gametest:ac_ground_sword_underscore",structure="fakesoldiers-gametest:arena",maxTicks=900)
    public void defaultUnderscoreUsesSwordForActualOrdinaryMeleeHitsDespiteAnOldMacePreference(GameTestHelper ctx){run(ctx,false);}
    @GameTest(environment="fakesoldiers-gametest:ac_ground_sword_wraith",structure="fakesoldiers-gametest:arena",maxTicks=900)
    public void defaultWraithUsesSwordForActualOrdinaryMeleeHitsDespiteAnOldMacePreference(GameTestHelper ctx){run(ctx,true);}

    private static void run(GameTestHelper ctx,boolean wraith) {
        register();var root=WorldState.root();var saved=root.has(KitStore.KEY)?root.get(KitStore.KEY).deepCopy():null;
        Runnable restore=()->{if(saved==null)root.remove(KitStore.KEY);else root.add(KitStore.KEY,saved.deepCopy());};
        String kit=wraith?"troop:null_wraith.spoke":GtFixtures.UNDERSCORE.kit();String[] name={null};int[] phase={0},began={0};
        Husk[] target={null};Probe[] probe={null};ItemStack[] mace={null},sword={null};UUID[] originalId={null};String[] originalLife={null};
        LeaderPanelGameTests.run(ctx,wraith?"gt_sword_wraith":"gt_sword_under",(leader,tick)->{
            var server=ctx.getLevel().getServer();
            try {
                ctx.assertTrue(tick<850,"ordinary melee fixture did not land its real sword hits phase="+phase[0]+" hits="+(probe[0]==null?0:probe[0].hits));
                if(phase[0]==0) {
                    if(tick<3)return false;KitStore.removeOverride(root,kit);
                    boolean spawned=wraith?GtFixtures.troop(ctx.getLevel(),ctx.absoluteVec(new Vec3(10.5,1,12.5)),-90,TroopFixture.WRAITH,leader.getUUID(),false,4)
                            :GtFixtures.spawn(ctx.getLevel(),ctx.absoluteVec(new Vec3(10.5,1,12.5)),-90,GtFixtures.UNDERSCORE,leader.getUUID(),false,4);
                    ctx.assertTrue(spawned,"spawn actual dispatched default character");name[0]=BotSpawning.lastSpawned;phase[0]=1;return false;
                }
                var unit=NullArmy.units().get(name[0]);var actor=unit==null?null:server.getPlayerList().getPlayer(unit.id);
                if(actor==null||actor.tickCount<4)return false;
                ctx.assertTrue(actor.isAlive()&&!BrainProbe.of(unit).legacy("command.held()",Boolean.class)&&(wraith?GtFixtures.defaultTroop(unit, TroopFixture.WRAITH):GtFixtures.UNDERSCORE.bot().equals(unit.spec.bot())),"original dispatched role must remain alive with its normal Brain");
                if(phase[0]==1) {
                    if(tick<80||!actor.connection.hasClientLoaded()||HostFetch.of(actor).busy()||InventoryInput.inventoryOpen(actor)||BrainProbe.of(unit).legacy("shadow.mace.loadout.active()",Boolean.class))return false;
                    mace[0]=find(actor,Items.MACE).copy();sword[0]=find(actor,Items.NETHERITE_SWORD).copy();
                    var density=server.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.DENSITY);
                    ctx.assertTrue(!sword[0].isEmpty(), "default equipment must contain its sword");
                    // the hand-written underscore kit restored on 11-30 (8f40de1fd, kit_eras.md §8) carries a density mace like Wraith
                    ctx.assertTrue(EnchantmentHelper.getItemEnchantmentLevel(density, mace[0]) > 0,
                            "default Wraith and underscore kits have a density mace");
                    // Freeze only the tactical situation under test, not proficiency or available equipment.
                    // This reproduces a pre-existing mace ground preference while leaving the actual melee selector/input native.
                    var h=unit.habits.profile();h.override("mace.groundWeapon","mace");
                    // SUITE1207b：hotbar_lru_1207 §2 #14 去掉了「弓在背包、目标 12 格内不用弓」的门，切近战线只剩本兵习惯 bow.meleeWithin（U(5, 9)）。
                    // 盐 2 抽到的线在 9 格内，兵吃完金苹果后站在 9 格外拿背包弓射（箭有命中），测的近战分支不出现。线钉在封顶 meleeCap 12
                    h.override("bow.meleeWithin",12);
                    // SUITE1207 回归修复：riptide_1207 §7 起背包戟 + 水桶自湿让激流在干地上也可选，一并冻住
                    for(String candidate:List.of("riptideMace","elytraDive","windJumpSmash:height","windJumpSmash:approach","windJumpSmash:moving","pearlWind:height","pearlWind:approach","lungeChase","windLunge:entry","elytraSpear","groundMelee","pursue"))
                        h.overridePref("mace",candidate,candidate.equals("groundMelee")?1:candidate.equals("pursue")?1e-9:0);
                    target[0]=SoldierGameTests.dummy(ctx,new Vec3(12.5,1,12.5));target[0].getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                    probe[0]=new Probe(actor);ACTIVE.put(target[0].getUUID(),probe[0]);originalId[0]=actor.getUUID();originalLife[0]=StagedBots.life(name[0]);
                    LeaderArmy.nul().attack(List.of(LeaderArmy.nul().squads[4]),target[0],server.getTickCount(), true);began[0]=tick;phase[0]=2;return false;
                }
                if((tick-began[0])%40==0||tick-began[0]>=650)diagnose(ctx,kit,tick,began[0],actor,unit,target[0],probe[0]);
                ctx.assertTrue(originalId[0].equals(actor.getUUID())&&originalLife[0].equals(StagedBots.life(name[0])),"melee choice must not replace or re-kit the character");
                ctx.assertTrue(probe[0].wrong==0&&probe[0].smashes==0,"ordinary ground branch must only land sword attacks; actual last="+probe[0].last+" wrong="+probe[0].wrong+" smashes="+probe[0].smashes);
                if(probe[0].hits<2){ctx.assertTrue(tick-began[0]<650,"ordinary default character must actually damage its commanded target");return false;}
                ctx.assertTrue(probe[0].swords==probe[0].hits&&target[0].getHealth()<target[0].getMaxHealth(),"native AFTER_DAMAGE, not the final hand pose, must identify actual sword hits");
                ctx.assertTrue(ItemStack.matches(find(actor,Items.MACE),mace[0])&&ItemStack.matches(withoutWear(find(actor,Items.NETHERITE_SWORD)),withoutWear(sword[0])),"original mace inventory state and sword components except native durability wear must remain intact");
                SoldierGameTests.log("AC-GROUND-SWORD role=%s actualPlayerHits=%d actualSwordHits=%d groundedHits=%d smashHits=%d ticks=%d; default gear, focused ordinary melee branch, no overall combat-strength claim",kit,probe[0].hits,probe[0].swords,probe[0].grounded,probe[0].smashes,tick-began[0]);
                ACTIVE.remove(target[0].getUUID());target[0].discard();restore.run();return true;
            }catch(RuntimeException failure){if(target[0]!=null){ACTIVE.remove(target[0].getUUID());target[0].discard();}restore.run();throw failure;}
        });
    }
    private static void diagnose(GameTestHelper ctx,String kit,int tick,int began,ServerPlayer actor,BotUnit unit,Husk target,Probe probe) {
        var input=BotInput.of(actor);var s=BrainProbe.of(unit).legacy("shadow.mace.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class);
        var why=io.github.noncontextual.playerecho.brain.BrainSystem.why(actor.getUUID());
        SoldierGameTests.log("AC-GROUND-SWORD-DIAG role=%s t=%d elapsed=%d mode=%s actualPos=%s targetPos=%s distance=%.3f actualTarget=%s expectedTarget=%d actualGround=%s glide=%s hand=%s slot=%d by=%s lastChangeBy=%s lock=%d menu=%s pack=%s loadout=%s hp=%.2f targetHp=%.2f yaw=%.2f pitch=%.2f ready=%s hits=%d swords=%d wrong=%d smashes=%d order=%s why=%s",
                kit,tick,tick-began,MacePack.modeOf(actor.getUUID()),ctx.relativeVec(actor.position()),ctx.relativeVec(target.position()),actor.distanceTo(target),
                unit.target==null?"none":unit.target.getId(),target.getId(),actor.onGround(),actor.isFallFlying(),actor.getMainHandItem().getItem(),
                actor.getInventory().getSelectedSlot(),input.selectBy,input.hotbar.lastBy(),input.slotLock,InventoryInput.inventoryOpen(actor),HostFetch.of(actor).debug(),
                BrainProbe.of(unit).legacy("shadow.mace.loadout.active()",Boolean.class),actor.getHealth(),target.getHealth(),actor.getYRot(),actor.getXRot(),actor.connection.hasClientLoaded(),
                probe.hits,probe.swords,probe.wrong,probe.smashes,BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class),why);
        if(s!=null)SoldierGameTests.log("AC-GROUND-SWORD-VIEW role=%s snapTick=%d kit=%s situation=%s ground=%s melee=%s engage=%s selected=%d sword=%d mace=%d axe=%d slotLock=%d cursor=%s using=%s activeItem=%s airSkill=%s target=%s",
                kit,s.tick,s.self.kitClass,BrainProbe.of(unit).legacy("shadow.mace.snap.situation",io.github.noncontextual.playerecho.brain.core.Situation.class),s.self.onGround,s.fight.melee(),s.fight.engage(),s.inv.selected,s.inv.slotOf("#sword"),s.inv.slotOf("#mace"),s.inv.slotOf("#axe"),
                s.inv.slotLock,s.inv.cursorEmpty,s.self.usingItem,s.self.activeItem,s.mace.airSkillActive,s.target()==null?"none":"id="+s.target().id+" visible="+s.target().visible+" inReach="+s.target().inReach+" dist="+s.target().dist);
    }
    private static ItemStack find(ServerPlayer actor,net.minecraft.world.item.Item item){for(int i=0;i<actor.getInventory().getContainerSize();i++)if(actor.getInventory().getItem(i).is(item))return actor.getInventory().getItem(i);return ItemStack.EMPTY;}
    private static ItemStack withoutWear(ItemStack stack){var copy=stack.copy();copy.remove(DataComponents.DAMAGE);return copy;}
}
