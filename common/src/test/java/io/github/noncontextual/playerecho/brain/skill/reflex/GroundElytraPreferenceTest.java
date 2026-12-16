package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.skill.sustain.Loadout;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import static org.junit.jupiter.api.Assertions.*;

class GroundElytraPreferenceTest {
    private static HabitView habit(boolean enabled){return new HabitView(){
        public double num(String key,double fallback){
            return switch(key){
                case "equipment.groundElytra" -> enabled?1:0;
                case "tier.glide","tier.firework","tier.spearStab","lunge.use" -> 1;
                default -> fallback;
            };
        }
        public String str(String key,String fallback){return fallback;}
    };}
    private static Snapshot safe(){
        var s=new Snapshot();s.self.onGround=true;s.self.hp=s.self.maxHp=20;s.self.food=20;
        s.mace.column=true;s.mace.elytraUsable=true;s.mace.elytraHotbar=3;s.inv.offhand="minecraft:shield";
        s.idle.on=true;s.idle.spots=(x,y,z)->true;return s;
    }
    private static SkillContext context(Snapshot s,boolean enabled){return new SkillContext(s,null,null,habit(enabled),null,Rng.of(new java.util.Random(1)));}
    private static List<Intent> tick(EquipmentNormalizer normalizer,Snapshot s,boolean enabled){
        var out=new ArrayList<Intent>();normalizer.tick(new SkillRun(normalizer,null,Band.BASELINE,0,0,null),context(s,enabled),out::add);return out;
    }
    @Test void safeGroundWaitsTwentyTicksThenUsesExistingHotbarItemThroughRightClick(){
        var s=safe();var n=new EquipmentNormalizer(new OffhandSwap(new Dist.Fixed(0)));
        for(int i=0;i<20;i++){s.tick=i;assertTrue(tick(n,s,true).isEmpty());}
        s.tick=21;var intents=tick(n,s,true);assertEquals(1,intents.size());
        assertEquals(new HotbarSlot(3),intents.getFirst().get(Channel.HOTBAR));
        assertEquals(Button.CLICK,intents.getFirst().get(Channel.MOUSE_R));
    }
    @Test void actualSnapshotResetThenReflexThenCommandOrderCanStartOnSafeOrdinaryFollowing(){
        var s=safe();var n=new EquipmentNormalizer(new OffhandSwap(new Dist.Fixed(0)));
        for(int tick=0;tick<=21;tick++){
            s.tick=tick;s.fight.reset();
            // Brain classifies from target/health before mounts; no-target ordinary following is IDLE even while moving.
            s.situation=Situation.IDLE;s.self.vel=new Vec3(.15,0,0);
            var intents=tick(n,s,true);
            if(tick<20)assertTrue(intents.isEmpty());
            if(tick==21)assertEquals(Button.CLICK,intents.getFirst().get(Channel.MOUSE_R));
            // Command publishes these only after the normalizer has already run.
            s.host.marching=true;
        }
    }
    @Test void ownEquipSlotLockAndInventoryCleanupNeverReverseTheDesiredClothing(){
        var s=safe();var n=new EquipmentNormalizer(new OffhandSwap(new Dist.Fixed(0)));
        tick(n,s,true);s.tick=21;assertFalse(tick(n,s,true).isEmpty());
        s.mace.wearingElytra=true;s.mace.elytraHotbar=-1;s.mace.chestHotbar=3;
        for(int i=22;i<100;i++){
            s.tick=i;s.inv.slotLock=i<28?3:0;s.mace.inventoryBusy=i<30;
            s.descend.screenOpen=i==24;s.inv.cursorEmpty=i!=24;
            assertTrue(tick(n,s,true).isEmpty(),"own swap/cleanup must not start a chest/wing loop at tick "+i);
        }
    }
    @Test void onlyOurConfirmedSwapRestoresTheGroundWeaponAfterLockAndSettling(){
        var s=safe();s.inv.slots.put("#sword",1);
        var n=new EquipmentNormalizer(new OffhandSwap(new Dist.Fixed(0)));
        tick(n,s,true);s.tick=21;assertFalse(tick(n,s,true).isEmpty());
        s.mace.wearingElytra=true;s.mace.elytraHotbar=-1;s.mace.chestHotbar=3;s.inv.selected=3;
        for(int i=22;i<30;i++){s.tick=i;s.inv.slotLock=2;assertTrue(tick(n,s,true).isEmpty());}
        s.inv.slotLock=0;s.tick=30;
        s.nav.handBusy=true; // Suppress ordinary weapon recovery to isolate the confirmed ground swap.
        var restored=tick(n,s,true);assertEquals(1,restored.size());assertEquals("#sword",restored.getFirst().get(Channel.HOTBAR));
        s.inv.selected=1;s.tick=31;assertTrue(tick(n,s,true).isEmpty());
        var other=new EquipmentNormalizer(new OffhandSwap(new Dist.Fixed(0)));s.inv.selected=3;
        assertTrue(tick(other,s,true).isEmpty(),"an already worn wing without our own swap must not create a new hand-selection rule");
    }
    @Test void combatRestoresChestThenOnlyASafePostCombatStreakAllowsWingsAgain(){
        var s=safe();var n=new EquipmentNormalizer(new OffhandSwap(new Dist.Fixed(0)));
        s.mace.wearingElytra=true;s.mace.chestHotbar=3;tick(n,s,true);
        var enemy=new Snapshot.EnemyView();enemy.id=1;s.targets.add(enemy);s.tick=1;
        assertEquals(new HotbarSlot(3),tick(n,s,true).getFirst().get(Channel.HOTBAR));
        s.mace.wearingElytra=false;s.mace.elytraHotbar=3;s.targets.clear();
        for(int i=2;i<22;i++){s.tick=i;assertTrue(tick(n,s,true).isEmpty());}
        s.tick=24;assertEquals(Button.CLICK,tick(n,s,true).getFirst().get(Channel.MOUSE_R));
    }
    @Test void allSafetyExitsRejectThePreferenceButInventoryGatesOnlyPreventStarting(){
        List<Consumer<Snapshot>> exits=List.of(s->s.self.onGround=false,s->s.self.gliding=true,s->s.self.inWater=true,
                s->s.self.climbing=true,s->s.self.vehicle=true,s->s.self.hp=19,s->s.self.activeConsumable=true,
                s->s.self.hurtTime=3,s->s.self.freshHit=true,s->s.self.justPopped=true,
                s->s.hpLow=true,s->s.self.food=17,s->s.idle.enemyNear=true,s->s.compose.escape=true,
                s->s.mace.airSkillActive=true,s->s.descend.aheadBlocked=true,s->s.idle.spots=(x,y,z)->false,
                s->s.idle.spots=null,s->s.mace.elytraUsable=false,s->s.situation=Situation.ESCAPE);
        for(var exit:exits){var s=safe();exit.accept(s);assertFalse(GroundElytraPreference.desired(s,habit(true)));}
        var s=safe();var preference=new GroundElytraPreference();preference.update(s,habit(true));s.tick=40;
        s.inv.slotLock=3;s.mace.inventoryBusy=true;s.descend.screenOpen=true;s.inv.cursorEmpty=false;
        preference.update(s,habit(true));assertTrue(preference.keep());assertFalse(preference.canStart(s));
        s.inv.slotLock=0;s.mace.inventoryBusy=false;s.descend.screenOpen=false;s.inv.cursorEmpty=true;
        preference.update(s,habit(true));assertTrue(preference.canStart(s));
    }
    @Test void ordinaryRolesAndBrokenWingsRetainTheOriginalChestRestoration(){
        for(boolean enabled:new boolean[]{false,true}){
            var s=safe();s.mace.wearingElytra=true;s.mace.chestHotbar=3;
            if(enabled)s.mace.elytraUsable=false;
            var n=new EquipmentNormalizer(new OffhandSwap(new Dist.Fixed(0)));
            assertEquals(Button.CLICK,tick(n,s,enabled).getFirst().get(Channel.MOUSE_R));
        }
    }
    @Test void inventoryOnlyWingsReuseTheExistingNativeLoadoutClickSequence(){
        var s=safe();s.self.hitsInRow=1;s.mace.elytraHotbar=-1;s.mace.elytraInv=9;s.mace.emptySlot=3;
        var skill=new Loadout();var run=new SkillRun(skill,null,Band.MAIN,0,0,null);var operations=new ArrayList<InvOp>();
        // S2-6：整理是一个背包事务（开 / 关由事务补全），断言事务里的点击序列
        for(int i=0;i<=20;i++){
            s.tick=i;
            skill.tick(run,context(s,true),intent->{if(intent.get(Channel.HOTBAR) instanceof InvTxn t && operations.isEmpty())operations.addAll(t.clicks());});
        }
        assertEquals(List.of(InvOp.pickup(9),InvOp.pickup(39),InvOp.pickup(9)),operations);
        // v3_contracts §9 R2-1：鞘翅是杂项，运行中不想在地面穿就不从背包提上快捷栏（AC-DESC-9：背包穿戴走自己的路），只在出生整理时补
        s.self.hitsInRow=0;
        var ordinary=new Loadout();var out=new ArrayList<Intent>();s.descend.screenOpen=false;
        ordinary.tick(new SkillRun(ordinary,null,Band.MAIN,0,0,null),context(s,false),out::add);assertTrue(out.isEmpty());
    }
    @Test void inventoryOnlyWingsCanDisplaceAnUnclaimedFullHotbarSlotThroughTheExistingNativeSequence(){
        var s=safe();s.self.kitClass="mace";s.mace.elytraHotbar=-1;s.mace.elytraInv=9;s.mace.emptySlot=-1;
        s.inv.mainKinds[9]="GLIDER";
        s.mace.mace=0;s.mace.sword=1;s.mace.wind=4;s.mace.pearl=5;s.mace.spear=6;s.mace.firework=7;s.mace.backpackFlex=8;
        s.inv.slots.put(ItemIds.HEAL,2);
        var skill=new Loadout();var run=new SkillRun(skill,null,Band.MAIN,0,0,null);var operations=new ArrayList<InvOp>();
        // S2-6：整理是一个背包事务（开 / 关由事务补全），断言事务里的点击序列
        for(int i=0;i<=20;i++){
            s.tick=i;
            skill.tick(run,context(s,true),intent->{if(intent.get(Channel.HOTBAR) instanceof InvTxn t && operations.isEmpty())operations.addAll(t.clicks());});
        }
        assertEquals(List.of(InvOp.pickup(9),InvOp.pickup(39),InvOp.pickup(9)),operations,
                "the source slot also receives the displaced item; critical hotbar slots and the backpack flex slot stay reserved");
    }
    @Test void fullHotbarWithEverySlotClaimedStillDefersGroundWings(){
        var s=safe();s.self.kitClass="mace";s.mace.elytraHotbar=-1;s.mace.elytraInv=9;s.mace.emptySlot=-1;
        s.inv.mainKinds[9]="GLIDER";
        s.mace.mace=0;s.mace.sword=1;s.mace.wind=2;s.mace.firework=3;s.mace.pearl=4;s.mace.spear=5;s.mace.axe=6;s.mace.chestHotbar=7;s.mace.backpackFlex=8;
        var skill=new Loadout();var out=new ArrayList<Intent>();
        skill.tick(new SkillRun(skill,null,Band.MAIN,0,0,null),context(s,true),out::add);
        assertFalse(skill.active());assertTrue(out.isEmpty(),"ground clothing cannot evict any active resource/weapon/armor slot");
    }
}
