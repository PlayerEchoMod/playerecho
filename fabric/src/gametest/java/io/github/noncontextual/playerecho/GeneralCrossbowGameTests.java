package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.brain.core.Ceremony;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.*;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/** Actual General Brain, select/F, vanilla draw/release and projectile spawn; charge components are observation only. */
public class GeneralCrossbowGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_general_crossbow_ammo",structure="fakesoldiers-gametest:arena_open",maxTicks=1300)
    public void hotbarStarsReplaceTheOffhandTotemLoadAndFireVanillaMultishot(GameTestHelper ctx){run(ctx,0);}
    @GameTest(environment="fakesoldiers-gametest:ac_crossbow_tier_one",structure="fakesoldiers-gametest:arena_open",maxTicks=1300)
    public void basicCrossbowTierLoadsAndFiresVanillaMultishot(GameTestHelper ctx){run(ctx,0,1);}
    @GameTest(environment="fakesoldiers-gametest:ac_general_crossbow_preload_last",structure="fakesoldiers-gametest:arena_open",maxTicks=1300)
    public void defaultIdlePreloadsStowsAndFiresItsLastRealLoadedRocket(GameTestHelper ctx){run(ctx,1);}
    @GameTest(environment="fakesoldiers-gametest:ac_general_crossbow_windows",structure="fakesoldiers-gametest:arena_open",maxTicks=1500)
    public void wallsAndAGenuineAllyRiskHoldYieldToMeleeThenTheShotWindowReopens(GameTestHelper ctx){run(ctx,2);}

    @GameTest(environment="fakesoldiers-gametest:ac_general_crossbow_trace",structure="fakesoldiers-gametest:arena_open",maxTicks=1100)
    public void traceStationaryCrossingsAndAnInterruptedNativeReload(GameTestHelper ctx){run(ctx,3);}

    @GameTest(environment="fakesoldiers-gametest:ac_crossbow_moving_load",structure="fakesoldiers-gametest:arena_open",maxTicks=1200)
    public void crossbowLoadsWhileMovingAndThenFires(GameTestHelper ctx){ run(ctx,4); }

    @GameTest(environment="fakesoldiers-gametest:ac_crossbow_risk_angle",structure="fakesoldiers-gametest:arena_open",maxTicks=1200)
    public void blockedLoadedCrossbowTakesASideAngleThenFires(GameTestHelper ctx){ run(ctx,5); }

    @GameTest(environment="fakesoldiers-gametest:ac_crossbow_load_pressure",structure="fakesoldiers-gametest:arena_open",maxTicks=1200)
    public void closingTargetWhileLoadingAtMidrange(GameTestHelper ctx){ run(ctx,8); }

    /** AG1128 R4b：弩的 see 过隐身判定（SKILLS §3.10）——上好弦对着变隐身（无装备）的目标不放，目标现身后照常放 */
    @GameTest(environment="fakesoldiers-gametest:ac_r4b_crossbow_invisible",structure="fakesoldiers-gametest:arena_open",maxTicks=1000)
    public void loadedCrossbowHoldsFireAtAnUndetectableTarget(GameTestHelper ctx){
        String[] name={null};int[] phase={0},since={0},base={0},kept={0};Husk[] target={null};
        LeaderPanelGameTests.run(ctx,"gt_r4b_xbow",(leader,tick)->{
            var world=ctx.getLevel();var server=world.getServer();
            ctx.assertTrue(tick<950,"invisible crossbow fixture did not finish, phase "+phase[0]);
            if(phase[0]==0){
                if(tick<3)return false;
                for(int x=0;x<40;x++)for(int z=0;z<32;z++){
                    ctx.setBlock(new BlockPos(x,0,z),Blocks.STONE);
                    for(int y=1;y<6;y++)ctx.setBlock(new BlockPos(x,y,z),Blocks.AIR);
                }
                ctx.assertTrue(GtFixtures.troop(world,ctx.absoluteVec(new Vec3(13.5,1,12.5)),-90,
                        TroopFixture.GENERAL,leader.getUUID(),false),"spawn a real General owned by the live leader");
                name[0]=BotSpawning.lastSpawned;phase[0]=1;return false;
            }
            var unit=NullArmy.units().get(name[0]);var actor=server.getPlayerList().getPlayerByName(name[0]);
            if(phase[0]==1){
                if(unit==null||actor==null||actor.tickCount<3)return false;
                ctx.assertTrue(GtFixtures.defaultTroop(unit,TroopFixture.GENERAL),"the selected General retains its troop treatment");
                actor.releaseUsingItem();actor.getInventory().clearContent();
                actor.getInventory().setItem(0,GtGear.crossbow(server));
                actor.getInventory().setItem(1,GtGear.sword(server));
                actor.getInventory().setItem(7,GtGear.blackRockets(8));
                actor.setItemSlot(EquipmentSlot.OFFHAND,new ItemStack(Items.TOTEM_OF_UNDYING));
                actor.getInventory().setSelectedSlot(0);
                target[0]=victim(ctx,new Vec3(27.5,1,12.5));
                for(var slot:EquipmentSlot.values())target[0].setItemSlot(slot,ItemStack.EMPTY);
                since[0]=tick;phase[0]=2;return false;
            }
            ctx.assertTrue(unit!=null&&actor!=null&&actor.isAlive(),"keep the same native General alive");
            if(phase[0]==2){
                ctx.assertTrue(tick-since[0]<500,"fixture: General never loaded at the visible target");
                if(unit.target!=target[0]||!CrossbowItem.isCharged(bow(actor))||!actor.hasLineOfSight(target[0]))return false;
                target[0].setInvisible(true);target[0].setCustomNameVisible(false);
                ctx.assertTrue(!io.github.noncontextual.playerecho.brain.perception.Visibility.detectable(actor,target[0]),"fixture: the invisible target has no gear and no particles");
                base[0]=used(actor);since[0]=tick;phase[0]=3;return false;
            }
            if(phase[0]==3){
                ctx.assertTrue(used(actor)==base[0],"loaded crossbow fired at an undetectable invisible target (kept "+kept[0]+" ticks)");
                if(unit.target==target[0])kept[0]++;
                if(tick-since[0]<60)return false;
                ctx.assertTrue(kept[0]>=10,"fixture: target dropped at once, the ranged path was not exercised; kept="+kept[0]);
                // 看不见时兵按记忆走近了：现身时把目标放回弩的距离上，正对照只问「看得见就照常放」
                var away=target[0].position().subtract(actor.position()).multiply(1,0,1);
                var back=actor.position().add(away.lengthSqr()<1e-6?new Vec3(14,0,0):away.normalize().scale(14));
                target[0].snapTo(back.x,actor.getY(),back.z);
                target[0].setInvisible(false);target[0].setCustomNameVisible(true);
                base[0]=used(actor);since[0]=tick;phase[0]=4;return false;
            }
            ctx.assertTrue(tick-since[0]<350,String.format(Locale.ROOT,"visible control: the General did not fire again once the target showed; target=%s dist=%.1f charged=%b los=%b hand=%s",
                    unit.target==null?"null":unit.target.getName().getString(),actor.distanceTo(target[0]),CrossbowItem.isCharged(bow(actor)),actor.hasLineOfSight(target[0]),actor.getMainHandItem().getItem()));
            if(used(actor)==base[0])return false;
            target[0].discard();return true;
        });
    }

    private static final class Movement {
        Vec3 last, blockedAt, perpendicular;
        int lastUse, streak, best, chargeBest, movingLoadAtUse = -1, usedAtHold, charges, blockedAge;
        boolean loaded, clear, pressing, pressureCharge;
        Vec3 lastFoe; int reacted, movingFoeTicks;

        boolean sample(GameTestHelper ctx, ServerPlayer leader, ServerPlayer actor, Husk target, int age, int mode) {
            var delta = target.position().subtract(actor.position()).multiply(1,0,1).normalize();
            var side = new Vec3(-delta.z,0,delta.x);
            var pos = actor.position();
            boolean chargedNow = CrossbowItem.isCharged(bow(actor));
            boolean newlyCharged = chargedNow && !loaded;
            if (newlyCharged) charges++;
            loaded = chargedNow;
            if (mode == 8) {
                int use=actor.isUsingItem() && actor.getUseItem().is(Items.CROSSBOW)?actor.getTicksUsingItem():0;
                if(!pressing && use>0 && use<=3 && NullArmy.unitOf(actor).target==target && actor.hasLineOfSight(target)
                        && actor.distanceTo(target)>10 && actor.distanceTo(target)<17){
                    pressing=true;lastUse=use;last=pos;lastFoe=target.position();
                }
                if(pressing && !pressureCharge){
                    var motion=pos.subtract(last);
                    boolean enemyClosing=lastFoe.subtract(target.position()).dot(delta)>.12;
                    if(use>lastUse && enemyClosing && actor.distanceTo(target)>8){
                        movingFoeTicks++;
                        boolean evading=motion.dot(delta)<-.012 || Math.abs(motion.dot(side))>.025 && motion.dot(delta)<.01;
                        reacted=evading?reacted+1:0; best=Math.max(best,reacted);
                    }
                    if(chargedNow){
                        pressureCharge=true; target.setDeltaMovement(Vec3.ZERO);
                        ctx.assertTrue(movingFoeTicks>=3,"fixture: approaching enemy overlapped too few native charge ticks: "+movingFoeTicks);
                        ctx.assertTrue(best>=3,"attacker visibly gained distance while crossbow charged, no sustained sidestep or retreat: pressureTicks="+movingFoeTicks+" best="+best);
                    } else {
                        // The fixture's stationary husk has AI disabled. Advance its visible position deterministically.
                        Vec3 next = target.position().subtract(delta.scale(.26));
                        lastFoe = target.position();
                        target.snapTo(next);
                        target.setDeltaMovement(Vec3.ZERO);
                    }
                    last=pos;lastUse=use;
                }
                if(pressureCharge && used(actor)>0)return true;
                ctx.assertTrue(age<380,"pressure fixture did not reach a real midrange load and shot, started="+pressing+" loaded="+pressureCharge);
                return false;
            }
            if (mode == 4) {
                int use = actor.isUsingItem() && actor.getUseItem().is(Items.CROSSBOW) ? actor.getTicksUsingItem() : 0;
                boolean inCombat = NullArmy.unitOf(actor).target == target;
                streak = inCombat && last != null && use > lastUse && lastUse > 0
                        && pos.subtract(last).dot(delta) > 0.012 ? streak + 1 : 0;
                chargeBest = Math.max(chargeBest, streak);
                best = Math.max(best, chargeBest);
                if (newlyCharged && chargeBest >= 3 && movingLoadAtUse < 0) movingLoadAtUse = used(actor);
                if (use == 0 || use < lastUse) chargeBest = 0;
                last = pos; lastUse = use;
                if (movingLoadAtUse >= 0 && used(actor) > movingLoadAtUse) {
                    SoldierGameTests.log("AC-MOVING-LOAD approach streak=%d native loads=%d uses=%d", best, charges, used(actor));
                    return true;
                }
                ctx.assertTrue(age < 340,"approach during a completed vanilla charge followed by a shot: best=" + best + " native loads=" + charges + " uses=" + used(actor));
                return false;
            }
            if (blockedAt == null) {
                if (holdFire(NullArmy.unitOf(actor)) <= 0) {
                    ctx.assertTrue(age < 240,"fixture: no real ally-risk refusal for the loaded rocket");
                    return false;
                }
                ctx.assertTrue(chargedNow && actor.hasLineOfSight(target) && actor.distanceTo(target)>8,"fixture: loaded visible enemy at range");
                loadedStars(ctx,bow(actor));
                blockedAt=pos; perpendicular=side; usedAtHold=used(actor); blockedAge=age;
                // Hold the ally at one fixed point on the original flight path: the shooter's own movement has to clear it.
                var mid=pos.lerp(target.position(),0.24);
                leader.teleportTo(ctx.getLevel(),mid.x,mid.y,mid.z,Set.of(),0,0,false);
                ctx.assertTrue(rocketRisk(actor,target,leader)>0,"fixture: stationary ally really obstructs the initial path");
                return false;
            }
            if (!clear) {
                ctx.assertTrue(chargedNow && used(actor)==usedAtHold && actor.getMainHandItem().is(Items.CROSSBOW),
                        "lost native charge, switched away, or fired during observed risk hold");
                double lateral=Math.abs(pos.subtract(blockedAt).dot(perpendicular));
                double along=Math.abs(pos.subtract(blockedAt).dot(new Vec3(perpendicular.z,0,-perpendicular.x)));
                if (rocketRisk(actor,target,leader)>0 || lateral<=along) {
                    ctx.assertTrue(age-blockedAge<24,"held loaded bow did not clear the fixed ally by a side angle; lateral="+lateral+" along="+along+" risk="+rocketRisk(actor,target,leader));
                    return false;
                }
                clear=true;
            }
            ctx.assertTrue(age < 380,"real shot window did not reopen after ally moved");
            return used(actor)>usedAtHold && !ctx.getLevel().getEntitiesOfClass(FireworkRocketEntity.class,actor.getBoundingBox().inflate(45),r->r.getOwner()==actor).isEmpty();
        }
    }

    private static int rocketRisk(ServerPlayer actor,Husk target,ServerPlayer ally) {
        var eye=actor.getEyePosition();var end=target.getBoundingBox().getCenter();var friend=ally.getBoundingBox().getCenter();
        return io.github.noncontextual.playerecho.brain.control.VolleyRisk.riskWeight(
                new io.github.noncontextual.playerecho.brain.core.Vec3(eye.x,eye.y,eye.z),new io.github.noncontextual.playerecho.brain.core.Vec3(end.x,end.y,end.z),
                List.of(new io.github.noncontextual.playerecho.brain.core.Vec3(friend.x,friend.y,friend.z)),io.github.noncontextual.playerecho.brain.data.NullTuning.get().volleyLineClearance);
    }

    @GameTest(environment="fakesoldiers-gametest:ac_crossbow_arrow_radius",structure="fakesoldiers-gametest:arena_open",maxTicks=900)
    public void arrowClearOfAnAllyBesideTheTargetHasNoBlastRadius(GameTestHelper ctx){ arrowWindow(ctx,false); }

    @GameTest(environment="fakesoldiers-gametest:ac_crossbow_slowfall_lane",structure="fakesoldiers-gametest:arena_open",maxTicks=900)
    public void slowFallBoltWaitsForFriendlyLaneThenAppliesItsEffect(GameTestHelper ctx){ arrowWindow(ctx,true); }

    private static void arrowWindow(GameTestHelper ctx,boolean slow) {
        var world=ctx.getLevel(); var server=world.getServer();
        String foe=slow?"gt_bolt_air":"gt_bolt_foot";
        String[] name={null}; int[] stage={0},since={0},usedBefore={0};
        ItemStack[] token={null}; boolean[] projectile={false},refused={false};
        LeaderPanelGameTests.run(ctx,slow?"gt_tip_lead":"gt_bolt_lead",(leader,tick)->{
            var pm=server.getPlayerList();
            try {
                ctx.assertTrue(tick<800,"bolt fixture timed out stage="+stage[0]+" slow="+slow);
                if(stage[0]==0){
                    for(int x=2;x<35;x++)for(int z=3;z<30;z++)ctx.setBlock(new BlockPos(x,0,z),Blocks.STONE);
                    ctx.assertTrue(GtFixtures.troop(world,ctx.absoluteVec(new Vec3(12.5,1,12.5)),-90,
                            TroopFixture.GENERAL,leader.getUUID(),false),"spawn actual crossbow user");
                    name[0]=BotSpawning.lastSpawned;
                    CritFixGameTests.spawn(ctx,foe,new Vec3(26.5,slow?5:1,12.5),90);
                    stage[0]++;return false;
                }
                var target=pm.getPlayerByName(foe);var actor=pm.getPlayerByName(name[0]);var unit=NullArmy.units().get(name[0]);
                if(target==null || actor==null || unit==null || actor.tickCount<5)return false;
                if(stage[0]==1){
                    actor.getInventory().clearContent();
                    ctx.assertTrue(GtFixtures.defaultTroop(unit,TroopFixture.GENERAL),"the selected General retains its troop treatment");
                    // Set the existing per-soldier risk tolerance at its documented zero endpoint, so a permitted random risk cannot mask a missing check.
                    BrainProbe.of(unit).refuseVolleyRisk();
                    target.getInventory().clearContent();
                    target.addTag("sr.enemy");
                    target.setNoGravity(slow);target.setOnGround(!slow);
                    var loc=ctx.absoluteVec(new Vec3(26.5,slow?5:1,12.5));target.teleportTo(loc.x,loc.y,loc.z);target.setDeltaMovement(Vec3.ZERO);
                    if(slow)target.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,new ItemStack(Items.MACE));
                    token[0]=leader.getMainHandItem().copy();
                    leader.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,new ItemStack(Items.CROSSBOW));
                    var ammo=slow?net.minecraft.world.item.alchemy.PotionContents.createItemStack(Items.TIPPED_ARROW,net.minecraft.world.item.alchemy.Potions.SLOW_FALLING):new ItemStack(Items.ARROW);
                    leader.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND,ammo);
                    leader.gameMode.useItem(leader,world,leader.getMainHandItem(),net.minecraft.world.InteractionHand.MAIN_HAND);
                    ctx.assertTrue(leader.isUsingItem(),"fixture: native donor started real crossbow draw");
                    stage[0]++;return false;
                }
                if(stage[0]==2){
                    var bow=leader.getMainHandItem();
                    if(leader.getTicksUsingItem()<CrossbowItem.getChargeDuration(bow,leader))return false;
                    leader.releaseUsingItem();
                    var load=bow.get(DataComponents.CHARGED_PROJECTILES);
                    ctx.assertTrue(load!=null && load.getItems().size()==1 && load.getItems().getFirst().is(slow?Items.TIPPED_ARROW:Items.ARROW),"fixture: actual native load has the intended single bolt");
                    actor.releaseUsingItem();actor.getInventory().clearContent();actor.getInventory().setItem(0,bow.copy());actor.getInventory().setSelectedSlot(0);
                    unit.habits.profile().set("tier.crossbowVolley", 3);
                    leader.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,token[0]);leader.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND,ItemStack.EMPTY);
                    var loc=ctx.absoluteVec(new Vec3(12.5,1,12.5));actor.teleportTo(loc.x,loc.y,loc.z);
                    LeaderOrderGameTests.look(actor,target.getEyePosition());
                    var reply=LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),LeaderDispatcher.Action.of("null","order","attack",target.getStringUUID()).at("0g"));
                    ctx.assertTrue(reply.ok(),"fixture: actual named enemy accepted: "+reply.text());
                    usedBefore[0]=used(actor);stage[0]++;since[0]=tick;
                }
                if(stage[0]==3){
                    var at=slow?actor.getEyePosition().lerp(target.getBoundingBox().getCenter(),0.55).add(0,-0.9,0):target.position().add(0,0,4.5);
                    leader.teleportTo(at.x,at.y,at.z);leader.setNoGravity(true);leader.setDeltaMovement(Vec3.ZERO);
                    boolean hold=holdFire(unit)>0;
                    if(!slow)ctx.assertTrue(!hold,"single normal arrow refused a friend 4.5 blocks beside the target, off the arrow path");
                    else{
                        refused[0]|=hold;
                        ctx.assertTrue(used(actor)==usedBefore[0],"native slow-fall bolt fired down an ally-occupied lane");
                        if(!refused[0]){ctx.assertTrue(tick-since[0]<180,"fixture: no slow-fall firing window or risk refusal");return false;}
                        var aside=ctx.absoluteVec(new Vec3(4.5,1,27.5));leader.teleportTo(aside.x,aside.y,aside.z);leader.setNoGravity(false);
                        stage[0]++;since[0]=tick;
                    }
                }
                projectile[0]|=!world.getEntitiesOfClass(net.minecraft.world.entity.projectile.arrow.Arrow.class,actor.getBoundingBox().inflate(45),e->e.getOwner()==actor).isEmpty();
                boolean hit=slow?target.hasEffect(net.minecraft.world.effect.MobEffects.SLOW_FALLING):target.getHealth()<target.getMaxHealth();
                ctx.assertTrue(tick-since[0]<250,"clear lane did not produce native bolt hit, fired="+(used(actor)-usedBefore[0])+" projectile="+projectile[0]+" slow="+slow);
                if(!hit || !projectile[0] || used(actor)==usedBefore[0])return false;
                CritFixGameTests.kill(ctx,foe);return true;
            } catch(RuntimeException|Error failure){
                if(pm.getPlayerByName(foe)!=null)CritFixGameTests.kill(ctx,foe);
                throw failure;
            }
        });
    }

    private static final class Trace {
        private int lastSlot = -1, swaps, interruptAt = -1, distantSwordSwitches;
        private boolean sawDraw, sawShot;
        private int closeStart = -1;

        boolean sample(GameTestHelper ctx, ServerPlayer actor, Husk target, int age, int shots) {
            var here = ctx.absoluteVec(new Vec3(10.5, 1, 12.5));
            actor.setPos(here);
            actor.setDeltaMovement(Vec3.ZERO);
            boolean crossing = age >= 100 && age < 220;
            double edge = io.github.noncontextual.playerecho.brain.data.NullTuning.get().rangedShootWithin;
            double distance = crossing ? edge + ((age - 100) / 15 % 2 == 0 ? 1.5 : -1.5) : 14;
            if (closeStart >= 0) distance = 2.5;
            target.setPos(here.x + distance, here.y, here.z);
            target.setDeltaMovement(Vec3.ZERO);
            var in = BotInput.of(actor);
            int slot = actor.getInventory().getSelectedSlot();
            boolean drawing = actor.isUsingItem() && actor.getUseItem().is(Items.CROSSBOW);
            boolean loaded = CrossbowItem.isCharged(bow(actor));
            sawDraw |= drawing;
            sawShot |= shots > 0;
            if (lastSlot >= 0 && lastSlot != slot) swaps++;
            var probe = BrainProbe.of(actor);
            int cooldown = probe.legacy("volley.volleyCooldown", Integer.class);
            int riskHold = probe.legacy("volley.holdFire", Integer.class);
            if (age <= 220 && NullArmy.unitOf(actor).target == target && lastSlot >= 0 && slot != lastSlot
                    && loaded && actor.getMainHandItem().is(Items.NETHERITE_SWORD)
                    && !Sight.inReachSeen(actor, target, 3)) distantSwordSwitches++;
            String stage = closeStart >= 0 ? "melee" : age < 100 ? "static" : crossing ? "boundary" : "interrupt";
            SoldierGameTests.log("XBOW-TRACE t=%d age=%d stage=%s range=%.1f slot=%d->%d item=%s off=%s draw=%d charged=%s used=%d cooldown=%d holdFire=%d visible=%s selectBy=%s selectResult=%s %s",
                    actor.level().getServer().getTickCount(), age, stage, actor.distanceTo(target), lastSlot, slot, actor.getMainHandItem().getItem(),
                    actor.getOffhandItem().getItem(), drawing ? actor.getTicksUsingItem() : -1, loaded, shots, cooldown, riskHold, actor.hasLineOfSight(target), in.selectBy, in.report.select, probe.handDecision());
            lastSlot = slot;
            if (age >= 220 && interruptAt < 0 && drawing && actor.getTicksUsingItem() >= 2 && !loaded) {
                int sword = BotInput.hotbar(actor, st -> st.is(Items.NETHERITE_SWORD) || st.is(Items.DIAMOND_SWORD));
                ctx.assertTrue(sword >= 0 && sword != slot, "fixture has a separate sword slot to interrupt real charging");
                BotInput.selectSlot(actor, sword);
                ctx.assertTrue(!actor.isUsingItem() && !CrossbowItem.isCharged(bow(actor)), "vanilla selected-slot update interrupted the uncharged crossbow");
                interruptAt = age;
                SoldierGameTests.log("XBOW-TRACE external interrupt T=%d slot=%d", age, sword);
            }
            if (age > 640 && interruptAt < 0) ctx.assertTrue(false, "no real charge to interrupt; consult XBOW-TRACE");
            if (interruptAt < 0 || age < interruptAt + 85) return false;
            if (closeStart < 0) {
                closeStart = age;
                return false;
            }
            var damage = target.getLastDamageSource();
            boolean swordHit = target.hurtTime > 0 && damage != null && damage.getEntity() == actor && damage.getDirectEntity() == actor
                    && actor.getMainHandItem().is(Items.NETHERITE_SWORD) && damage.is(net.minecraft.world.damagesource.DamageTypes.PLAYER_ATTACK);
            if (!swordHit) {
                ctx.assertTrue(age - closeStart < 120, "entering real melee reach must switch to a sword and land a native hit");
                return false;
            }
            ctx.assertTrue(sawDraw && sawShot && swaps > 0, "probe requires a real draw, real use and observed slot changes");
            SoldierGameTests.log("XBOW-TRACE completed swaps=%d interrupted=%d used=%d", swaps, interruptAt, shots);
            ctx.assertTrue(distantSwordSwitches == 0, "loaded crossbow changed to a sword outside melee reach " + distantSwordSwitches + " time(s)");
            return true;
        }
    }

    private static void run(GameTestHelper ctx,int mode){
        run(ctx, mode, 3);
    }

    private static void run(GameTestHelper ctx,int mode,int tier){
        var army=LeaderArmy.nul();var original=army.ceremoniesCopy();
        var trace = mode == 3 ? new Trace() : null;
        var movement = mode >= 4 ? new Movement() : null;
        String[] name={null};int[] phase={0},since={0},drawStart={-1},pull={0},usedBase={0},wallBase={0},rejectBase={0},wallX={-1};
        boolean[] offhand={false},drew={false},charged={false},stowed={false},wallMove={false};
        Husk[] target={null};Vec3[] wallFrom={null},rejectFrom={null};
        var rockets=new HashSet<UUID>();var earlierRockets=new HashSet<UUID>();int[] simultaneous={0};
        LeaderPanelGameTests.run(ctx,"gt_gen_bow_"+mode,(leader,tick)->{
            try{
                var world=ctx.getLevel();var server=world.getServer();
                ctx.assertTrue(tick<(mode==2?1400:1200),"General native crossbow phase did not finish: mode="+mode+" phase="+phase[0]);
                if(phase[0]==0){
                    if(tick<3)return false;
                    for(int x=0;x<40;x++)for(int z=0;z<32;z++){
                        ctx.setBlock(new BlockPos(x,0,z),Blocks.STONE);
                        for(int y=1;y<6;y++)ctx.setBlock(new BlockPos(x,y,z),Blocks.AIR);
                    }
                    java.util.Arrays.fill(army.ceremonies, Ceremony.DEFAULT);
                    ctx.assertTrue(GtFixtures.troop(world,ctx.absoluteVec(new Vec3(13.5,1,12.5)),-90,
                            TroopFixture.GENERAL,leader.getUUID(),false),"spawn a real General owned by the live leader");
                    name[0]=BotSpawning.lastSpawned;phase[0]=1;return false;
                }
                var unit=NullArmy.units().get(name[0]);var actor=server.getPlayerList().getPlayerByName(name[0]);
                if(phase[0]==1&&(unit==null||actor==null||actor.tickCount<3))return false;
                ctx.assertTrue(unit!=null&&actor!=null&&actor.isAlive(),"keep the same native General alive");
                if(phase[0]==1){
                    ctx.assertTrue(GtFixtures.defaultTroop(unit,TroopFixture.GENERAL),"the selected General retains its troop treatment");
                    // Initial inventory fixture only. Never install CHARGED_PROJECTILES or alter the actor after observation starts.
                    actor.releaseUsingItem();actor.getInventory().clearContent();
                    unit.habits.profile().set("tier.crossbowVolley", tier);
                    // 同将军 kit 的格位（弩 0、剑 1，v3_contracts §9 将军排法）：夹具不给背包整理留"放错格"要挪的东西
                    actor.getInventory().setItem(0,GtGear.crossbow(server));
                    actor.getInventory().setItem(1,GtGear.sword(server));
                    actor.getInventory().setItem(7,GtGear.blackRockets(mode==1?1:mode==3?64:8));
                    actor.setItemSlot(EquipmentSlot.OFFHAND,new ItemStack(Items.TOTEM_OF_UNDYING));
                    actor.getInventory().setSelectedSlot(0);
                    unit.habits.profile().override("idle.style","stand");
                    ctx.assertTrue(!CrossbowItem.isCharged(bow(actor))&&count(actor,Items.FIREWORK_ROCKET)==(mode==1?1:mode==3?64:8),"start with an uncharged vanilla multishot bow and real loose seven-star stock");
                    usedBase[0]=used(actor);since[0]=tick;
                    if(mode==0 || mode>=3)target[0]=victim(ctx,new Vec3(mode==4?35.5:27.5,1,12.5));
                    if(mode==5){
                        var at=target[0].position().add(0,0,2);
                        leader.teleportTo(world,at.x,at.y,at.z,Set.of(),0,0,false);
                        leader.setInvulnerable(true);
                    }
                    phase[0]=2;return false;
                }
                if (movement != null) {
                    if (!movement.sample(ctx, leader, actor, target[0], tick-since[0], mode)) return false;
                    army.ceremonies(original);
                    return true;
                }
                if (trace != null) {
                    if (!trace.sample(ctx, actor, target[0], tick - since[0], used(actor) - usedBase[0])) return false;
                    army.ceremonies(original);
                    return true;
                }
                ctx.assertTrue(count(actor,Items.CROSSBOW)==1&&count(actor,Items.TOTEM_OF_UNDYING)==1,"select/F/reload must conserve the original crossbow and totem");
                offhand[0]|=actor.getOffhandItem().is(Items.FIREWORK_ROCKET);
                if(actor.isUsingItem()&&actor.getUseItem().is(Items.CROSSBOW)){
                    drew[0]=true;
                    if(drawStart[0]<0){drawStart[0]=tick-actor.getTicksUsingItem();pull[0]=CrossbowItem.getChargeDuration(actor.getUseItem(),actor);}
                }
                ItemStack bow=bow(actor);
                if(CrossbowItem.isCharged(bow)){
                    if(!charged[0]){
                        ctx.assertTrue(drew[0]&&drawStart[0]>=0&&tick-drawStart[0]>=pull[0],"vanilla charge must follow a real full-length draw, not a manufactured flag");
                        loadedStars(ctx,bow);charged[0]=true;
                    }
                    stowed[0]|=!actor.getMainHandItem().is(Items.CROSSBOW)&&!actor.isUsingItem();
                }
                var live=world.getEntitiesOfClass(FireworkRocketEntity.class,actor.getBoundingBox().inflate(48),e->e.getOwner()==actor);
                simultaneous[0]=Math.max(simultaneous[0],live.size());for(var rocket:live)if(!earlierRockets.contains(rocket.getUUID()))rockets.add(rocket.getUUID());
                if(mode==0){
                    if(rockets.size()<3)return false;
                    ctx.assertTrue(offhand[0]&&drew[0]&&charged[0],"actual normalizer must first transfer hotbar rockets to offhand, then draw and load");
                    ctx.assertTrue(simultaneous[0]>=3&&used(actor)>usedBase[0]&&count(actor,Items.FIREWORK_ROCKET)<8,"real multishot must spawn three actor-owned rockets, record native bow use and consume stock");
                    SoldierGameTests.log("AC-GENERAL-BOW AMMO/F/draw/load/fire actual rockets=%d simultaneous=%d used=%d loose=%d",rockets.size(),simultaneous[0],used(actor)-usedBase[0],count(actor,Items.FIREWORK_ROCKET));
                    army.ceremonies(original);return true;
                }
                if(phase[0]==2){
                    if(!charged[0]||!stowed[0])return false;
                    ctx.assertTrue(unit.target==null&&drew[0]&&offhand[0],"safe no-target default idle must genuinely preload and put the bow away");
                    if(mode==1){
                        ctx.assertTrue(count(actor,Items.FIREWORK_ROCKET)==0,"the last loose round must already be inside the charged crossbow");
                        loadedStars(ctx,bow);usedBase[0]=used(actor);target[0]=victim(ctx,new Vec3(27.5,1,12.5));phase[0]=3;since[0]=tick;return false;
                    }
                    // R3-3：墙与靶子按将军此刻的实际位置摆（站位半径抽签可能让它站在 x=18 的老墙位上，in_wall 受伤、被推到墙另一侧）
                    double nearX=ctx.relativeVec(actor.position()).x;wallX[0]=(int)Math.floor(nearX)+3;
                    // 墙后 12 格的靶子可能落在 40 格地板外：脚下补一块地板
                    for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)ctx.setBlock(new BlockPos(wallX[0]+12+dx,0,12+dz),Blocks.STONE);
                    wall(ctx,wallX[0],true);target[0]=victim(ctx,new Vec3(wallX[0]+12.5,1,12.5));
                    wallFrom[0]=actor.position();wallBase[0]=used(actor);phase[0]=3;since[0]=tick;return false;
                }
                if(mode==1){
                    ctx.assertTrue(tick-since[0]<240,"visible shot window must use the last loaded round without waiting for nonexistent loose ammo");
                    if(rockets.size()<3)return false;
                    ctx.assertTrue(simultaneous[0]>=3&&used(actor)>usedBase[0]&&count(actor,Items.FIREWORK_ROCKET)==0,"last charged multishot must really fire and must not manufacture replacement ammunition");
                    SoldierGameTests.log("AC-GENERAL-BOW PRELOAD/STOW/last-loaded-shot actual delay=%d rockets=%d loose=0",tick-since[0],rockets.size());army.ceremonies(original);return true;
                }
                if(phase[0]==3){
                    ctx.assertTrue(ctx.relativeVec(actor.position()).x<wallX[0],"the General must stay on the near side of the actual wall: x="+ctx.relativeVec(actor.position()).x+" wall="+wallX[0]);
                    ctx.assertTrue(used(actor)==wallBase[0]&&rockets.isEmpty(),"the actual wall must keep the loaded crossbow from firing");
                    wallMove[0]|=actor.position().distanceTo(wallFrom[0])>.5;
                    if(tick-since[0]<12||!wallMove[0])return false;
                    ctx.assertTrue(!actor.hasLineOfSight(target[0]),"wall observation must occur while its ray is genuinely blocked");
                    wall(ctx,wallX[0],false);var at=target[0].position().add(0,0,2);
                    leader.teleportTo(world,at.x,at.y,at.z,Set.of(),0,0,false);leader.setInvulnerable(true);
                    phase[0]=4;since[0]=tick;return false;
                }
                if(phase[0]==4){
                    ctx.assertTrue(tick-since[0]<240,"a real ally in the target blast radius must produce an observed native risk refusal; probabilities remain unchanged");
                    if(holdFire(unit)<=0)return false;
                    ctx.assertTrue(CrossbowItem.isCharged(bow),"a risk refusal keeps the actual loaded projectiles");
                    rejectBase[0]=used(actor);rejectFrom[0]=actor.position();phase[0]=5;since[0]=tick;return false;
                }
                if(phase[0]==5){
                    ctx.assertTrue(used(actor)==rejectBase[0],"the accepted risk-hold interval must not issue another native shot");
                    boolean yielded=actor.position().distanceTo(rejectFrom[0])>.2;
                    if(!yielded){ctx.assertTrue(tick-since[0]<16,"risk hold must continue approaching without firing");return false;}
                    var at=ctx.absoluteVec(new Vec3(4.5,1,28.5));leader.teleportTo(world,at.x,at.y,at.z,Set.of(),0,0,false);
                    earlierRockets.addAll(rockets);rockets.clear();simultaneous[0]=0;usedBase[0]=used(actor);phase[0]=6;since[0]=tick;return false;
                }
                ctx.assertTrue(tick-since[0]<240,"clear visibility and no ally blast risk must let the normal shot window fire again");
                if(rockets.size()<3||used(actor)<=usedBase[0])return false;
                SoldierGameTests.log("AC-GENERAL-BOW wall/approach; actual ally hold/approach; ally removed then real rockets=%d used=%d",rockets.size(),used(actor)-usedBase[0]);
                army.ceremonies(original);return true;
            }catch(RuntimeException|Error failure){army.ceremonies(original);throw failure;}
        });
    }
    private static ItemStack bow(ServerPlayer p){int slot=BotInput.hotbar(p,ItemCaps::crossbow);return slot<0?ItemStack.EMPTY:p.getInventory().getItem(slot);}
    /** 身上（背包 36 格、盔甲、副手）加上光标上的（背包事务进行到一半时拿在光标上的那一组也算，R2-4） */
    private static int count(ServerPlayer p,net.minecraft.world.item.Item item){
        int n=0;for(int i=0;i<p.getInventory().getContainerSize();i++)if(p.getInventory().getItem(i).is(item))n+=p.getInventory().getItem(i).getCount();
        var cursor=p.containerMenu.getCarried();if(cursor.is(item))n+=cursor.getCount();
        return n;
    }
    private static int used(ServerPlayer p){return p.getStats().getValue(Stats.ITEM_USED.get(Items.CROSSBOW));}
    private static Husk victim(GameTestHelper ctx,Vec3 at){var h=SoldierGameTests.dummy(ctx,at);h.setSilent(true);h.setCustomName(Component.literal("General crossbow target"));h.setCustomNameVisible(true);return h;}
    private static void loadedStars(GameTestHelper ctx,ItemStack bow){
        var loaded=bow.get(DataComponents.CHARGED_PROJECTILES);ctx.assertTrue(loaded!=null&&loaded.getItems().size()==3,"native Multishot must load exactly three projectiles from one round");
        var expected=GtGear.blackRockets(1).get(DataComponents.FIREWORKS);
        for(var rocket:loaded.getItems())ctx.assertTrue(rocket.is(Items.FIREWORK_ROCKET)&&expected.equals(rocket.get(DataComponents.FIREWORKS)),"all real loaded projectiles retain the seven-star combat component");
    }
    private static int holdFire(BotUnit u){return BrainProbe.of(u).legacy("volley.holdFire",Integer.class);}
    private static void wall(GameTestHelper ctx,int x,boolean closed){for(int z=0;z<32;z++)for(int y=1;y<=5;y++)ctx.setBlock(new BlockPos(x,y,z),closed?Blocks.BEDROCK:Blocks.AIR);}
}
