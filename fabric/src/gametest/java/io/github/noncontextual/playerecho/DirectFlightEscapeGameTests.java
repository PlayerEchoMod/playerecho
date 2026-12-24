package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.move.FlightRoutes;
import io.github.noncontextual.playerecho.brain.mech.StandingSite;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.escape.AirEscape;
import io.github.noncontextual.playerecho.brain.skill.escape.EscapeSlot;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Native flight, propulsion and food observations; setup supplies items/low health, never flight physics. */
public class DirectFlightEscapeGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_escape_direct_ground", structure="fakesoldiers-gametest:arena_escape", maxTicks=1400)
    public void ordinaryUnitEquipsOpensBoostsAwayAndReallyEats(GameTestHelper ctx) { run(ctx, true); }
    @GameTest(environment="fakesoldiers-gametest:ac_escape_direct_empty", structure="fakesoldiers-gametest:arena_escape", maxTicks=1400)
    /** 残血、身上没有食物的兵接着打，不飞走（作者 11-13 P-110「残血没食物还是打吧」；原判据「没食物也飞走」作废） */
    public void ordinaryUnitWithoutFoodKeepsFightingAndDoesNotFlyAway(GameTestHelper ctx) { run(ctx, false); }

    @GameTest(environment="fakesoldiers-gametest:ac_escape_riptide_launch", structure="fakesoldiers-gametest:arena_escape", maxTicks=1400)
    /** 作者 11-30「把激流当成珍珠风弹这种拉升的手段」：雨里被压着打、快捷栏有激流三叉戟的兵先激流升空再开鞘翅 */
    public void wetEscapeLaunchesByRiptideThenGlides(GameTestHelper ctx) { run(ctx, true, false, null, true); }

    @GameTest(environment = "fakesoldiers-gametest:ac_selfplay_escape", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1000)
    public void woundedWraithDoesNotRestartFlightOnceMeleePressureEnds(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 120101);
        SoldierGameTests.arena(ctx, 16);
        Vec3 home = new Vec3(40.5, 1, 40.5);
        var near = ctx.absoluteVec(home.add(3, 0, 0));
        var far = ctx.absoluteVec(home.add(18, 0, 0));
        var enemy = SoldierGameTests.dummy(ctx, home.add(18, 0, 0));
        SoldierGameTests.spawn(ctx, home, -90, TroopFixture.WRAITH, null);
        int[] rounds = {0}, nextTrial = {0}, airborne = {0}, quietFlights = {0};
        ServerPlayer[] subject = {null};
        ctx.failIfEver(() -> {
            int tick = (int) ctx.getTick();
            if (subject[0] == null) {
                var actor = SoldierGameTests.unit(ctx);
                if (actor == null || actor.tickCount < 3) return;
                var inventory = actor.getInventory();
                inventory.clearContent();
                inventory.setItem(0, new ItemStack(Items.NETHERITE_SWORD));
                inventory.setItem(1, new ItemStack(Items.ELYTRA));
                inventory.setItem(2, new ItemStack(Items.FIREWORK_ROCKET, 32));
                inventory.setItem(3, new ItemStack(Items.ENDER_PEARL, 16));
                inventory.setItem(4, new ItemStack(Items.WIND_CHARGE, 16));
                inventory.setItem(5, new ItemStack(Items.GOLDEN_APPLE, 16));
                actor.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
                var habit = NullArmy.unitOf(actor).habits.profile();
                for (String atom : new String[]{"glide", "firework", "quickSwap", "armorSwap", "pearlThrow"}) {
                    habit.override("tier." + atom, 3);
                }
                habit.override("retreatHp.enter", 5);
                habit.override("healAt.enter", 13);
                subject[0] = actor;
                nextTrial[0] = tick + 30;
            }
            var actor = subject[0];
            ctx.assertTrue(actor.isAlive() && NullArmy.unitOf(actor) != null, "Wraith must remain alive for all three trials");
            var probe = BrainProbe.of(actor);
            if (tick == nextTrial[0]) {
                actor.setHealth(20);
                actor.snapTo(ctx.absoluteVec(home));
                enemy.snapTo(near);
                ctx.assertTrue(actor.hurtServer(ctx.getLevel(), ctx.getLevel().damageSources().mobAttack(enemy), 1),
                        "the melee hit must reach the Wraith before separation");
            }
            if (tick == nextTrial[0] + 1) {
                enemy.snapTo(far);
                actor.snapTo(ctx.absoluteVec(home.add(0, 5, 0)));
                actor.setDeltaMovement(Vec3.ZERO);
                actor.setHealth(9);
                rounds[0]++;
                nextTrial[0] += 180;
            }
            int age = tick - (nextTrial[0] - 179);
            if (rounds[0] > 0 && age >= 1 && age <= 30) {
                var snap = probe.legacy("shadow.mace.snap", Snapshot.class);
                var escape = probe.legacy("shadow.mace.escape", EscapeSlot.class);
                boolean quiet = !snap.self.onGround && !AirEscape.pressured(snap) && !snap.escapeLow && snap.hpLow;
                if (quiet) {
                    airborne[0]++;
                    if (snap.need == Need.HEAL && "escape:directFlight".equals(probe.primarySkill())
                            || "escape:directFlight".equals(BotInput.of(actor).lookBy)) {
                        quietFlights[0]++;
                    }
                }
                if (quiet || age == 30) SoldierGameTests.log(
                        "SELFPLAY-ESCAPE bot=%s round=%d t=%d hp=%.1f ground=%s pressure=%s escapeLow=%s need=%s primary=%s picks=%s pearlStarts=%d rockets=%d pearls=%d wind=%d",
                        actor.getScoreboardName(), rounds[0], tick, actor.getHealth(), snap.self.onGround,
                        AirEscape.pressured(snap), snap.escapeLow, snap.need, probe.primarySkill(), escape.picks(), escape.soldier().starts(),
                        actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET)),
                        actor.getStats().getValue(Stats.ITEM_USED.get(Items.ENDER_PEARL)),
                        actor.getStats().getValue(Stats.ITEM_USED.get(Items.WIND_CHARGE)));
                if (rounds[0] == 3 && age == 30) {
                    enemy.discard();
                    ctx.assertTrue(airborne[0] > 0, "fixture must observe wounded airborne Wraith after melee pressure ends");
                    ctx.assertTrue(quietFlights[0] == 0, "direct flight selected on " + quietFlights[0]
                            + " quiet airborne healing ticks across three repeat encounters");
                    SoldierGameTests.finish(ctx);
                }
            }
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_escape_real_wall", structure="fakesoldiers-gametest:arena_escape", maxTicks=600)
    public void realStoneWallStillStopsEscapeIntoOwnedUnpoweredRecovery(GameTestHelper ctx) { run(ctx,true,true); }

    @GameTest(environment="fakesoldiers-gametest:ac_escape_flank_control", structure="fakesoldiers-gametest:arena_escape", maxTicks=600)
    public void unopposedCourseAfterTakeoff(GameTestHelper ctx) { flankTrial(ctx,false); }
    @GameTest(environment="fakesoldiers-gametest:ac_escape_flank_threat", structure="fakesoldiers-gametest:arena_escape", maxTicks=600)
    public void nativeFlankChangesCourseAfterTakeoff(GameTestHelper ctx) { flankTrial(ctx,true); }

    private static void flankTrial(GameTestHelper ctx, boolean inject) {
        SoldierGameTests.reset(ctx,181119);
        run(ctx,true,false,new Flank(inject));
    }

    /** 蛇形飞行左右最多摆 24°，身体转向有惯性，留 8° */
    private static final double WEAVE=32;

    private static final class Flank {
        final boolean inject;
        net.minecraft.world.entity.monster.Blaze threat;
        int started=-1, seen, frames, changed, replans, owned;
        double initialYaw, velocityYaw, decisionTurn, physicalTurn, awayTurn, drift, near=Double.POSITIVE_INFINITY;
        long firstPlan;
        Vec3 threatStart;

        Flank(boolean inject) { this.inject=inject; }

        boolean observe(GameTestHelper ctx, int tick, BrainProbe probe, net.minecraft.server.level.ServerPlayer actor,
                        int used, double travel) {
            String path="shadow.mace.directFlight.flight.";
            boolean departing=probe.legacy(path+"departing",Boolean.class);
            boolean expert=probe.legacy(path+"expert",Boolean.class);
            double yaw=probe.legacy(path+"yaw",Double.class);
            long plan=probe.legacy(path+"lastPlan",Long.class);
            var snap=probe.legacy("shadow.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class);
            Vec3 velocity=actor.getDeltaMovement();
            double actualYaw=Math.toDegrees(Math.atan2(-velocity.x,velocity.z));
            if(started<0) {
                ctx.assertTrue(tick<200,"expected powered expert flight beyond the first 16 blocks");
                if(!expert||departing||!actor.isFallFlying()||used<1||travel<16)return false;
                started=tick; firstPlan=plan; initialYaw=yaw; velocityYaw=actualYaw;
                if(inject) {
                    double rad=Math.toRadians(yaw);
                    var offset=new Vec3(-15.5*Math.sin(rad)+6*Math.cos(rad),0,15.5*Math.cos(rad)+6*Math.sin(rad));
                    threat=LeaderOrderGameTests.calm(ctx,net.minecraft.world.entity.EntityType.BLAZE,ctx.relativeVec(actor.position().add(offset)));
                    threat.setNoAi(false);
                    threat.setTarget(actor);
                    threatStart=threat.position();
                    ctx.assertTrue(actor.distanceTo(threat)>16,"flank initially outside the 16-block neighbor sensor");
                    threat.setDeltaMovement(-.35*Math.cos(rad),0,-.35*Math.sin(rad));
                }
                SoldierGameTests.log("AC-ESCAPE-FLANK inject=%s start=%d travel=%.2f course=%.1f motion=%.1f speed=%.2f used=%d",inject,tick,travel,yaw,actualYaw,velocity.horizontalDistance(),used);
                return false;
            }
            var foe=threat;
            boolean visible=foe!=null && java.util.stream.Stream.concat(snap.targets.stream(),snap.mace.others.stream())
                    .anyMatch(e->e.id==foe.getId()&&e.visible);
            if(visible)seen++;
            double gap=foe==null?Double.NaN:actor.distanceTo(foe);
            if(foe!=null)near=Math.min(near,gap);
            ctx.assertTrue(!actor.horizontalCollision && (actor.getLastDamageSource()==null || !actor.getLastDamageSource().is(net.minecraft.world.damagesource.DamageTypes.FLY_INTO_WALL)),"native flank trial struck terrain at t="+tick);
            if(actor.isFallFlying()&&expert) {
                frames++;
                double chosen=Math.abs(Math.IEEEremainder(yaw-initialYaw,360));
                double flown=Math.abs(Math.IEEEremainder(actualYaw-velocityYaw,360));
                if(visible&&plan>firstPlan&&chosen>=20)changed++;
                if(plan>firstPlan)replans++;
                if("escape:directFlight".equals(BotInput.of(actor).lookBy)) {
                    owned++;
                    // Positive yaw turns away from the injected contact in this geometry.
                    if(seen>0 && plan>firstPlan)awayTurn=Math.max(awayTurn,Math.IEEEremainder(actualYaw-velocityYaw,360));
                }
                decisionTurn=Math.max(decisionTurn,chosen);
                physicalTurn=Math.max(physicalTurn,flown);
                drift=Math.max(drift,Math.abs(Math.IEEEremainder(actualYaw-yaw,360)));
            }
            int age=tick-started;
            if(age<=12||age%5==0)SoldierGameTests.log("AC-ESCAPE-FLANK inject=%s age=%d visible=%s course=%.1f plan=%d motion=%.1f gliding=%s gap=%.2f rockets=%d look=%.1f/%.1f",inject,age,visible,yaw,plan-firstPlan,actualYaw,actor.isFallFlying(),gap,used,actor.getYRot(),actor.getXRot());
            if(age<20)return false;
            String evidence=" frames="+frames+" seen="+seen+" changed="+changed+" planFrames="+replans+" ownedLook="+owned+" awayTurn="+awayTurn+" contactTravel="+(foe==null?0:threatStart.distanceTo(foe.position()))+" chosenTurn="+decisionTurn+" velocityTurn="+physicalTurn+" drift="+drift+" minGap="+near+" finalGap="+gap;
            SoldierGameTests.log("AC-ESCAPE-FLANK result inject=%s%s",inject,evidence);
            ctx.assertTrue(frames>=12 && owned>=12 && used>0,"native powered flight"+evidence);
            if(inject)ctx.assertTrue(seen>0 && changed>0 && awayTurn>=12 && gap>=near+5 && threatStart.distanceTo(foe.position())>.25,"visible side enemy changes active course, native movement and separation"+evidence);
            else ctx.assertTrue(decisionTurn<15 && drift<=WEAVE,"without a new threat the flight weaves around one course"+evidence);
            return true;
        }
    }

    /** 墙离起点约 35 格，在按距离掉头（48 格）之前；飞到这么近才算真的遇上了墙 */
    private static final int WALL_Z=95;
    private static final double WALL_MET=16;

    private static void run(GameTestHelper ctx, boolean food) { run(ctx,food,false); }
    private static void run(GameTestHelper ctx, boolean food, boolean wall) { run(ctx,food,wall,null); }
    private static void run(GameTestHelper ctx, boolean food, boolean wall, Flank flank) { run(ctx,food,wall,flank,false); }
    private static void run(GameTestHelper ctx, boolean food, boolean wall, Flank flank, boolean riptide) {
        int[] phase={0}, started={0}, glide={0}, stable={0}, rockets={0}, apples={0}, wallFailure={-1}, tridents={0}, launchedBeforeGlide={-1};
        boolean[] previousGlide={false}, previousOwner={false}, airMeal={false}, probedFailure={false}; int[] observedFood={0};
        String[] life={null}; java.util.UUID[] identity={null};
        Vec3[] previous={null}, origin={null}; double[] moved={0},wallNear={Double.POSITIVE_INFINITY};
        net.minecraft.world.entity.monster.zombie.Husk[] enemy={null};
        var forced=new java.util.HashSet<ChunkPos>();
        Runnable cleanup=()->{if(flank!=null&&flank.threat!=null)flank.threat.discard();if(enemy[0]!=null)enemy[0].discard();for(var chunk:forced)ctx.getLevel().setChunkForced(chunk.x,chunk.z,false);};
        LeaderPanelGameTests.run(ctx, riptide?"gt_direct_rip":flank!=null?"gt_flankpilot":wall?"gt_direct_wall":food?"gt_direct_food":"gt_direct_empty", (leader,tick)->{
            try {
                var world=ctx.getLevel();var server=world.getServer();
                if(phase[0]==0) {
                    if(tick<3)return false;
                    ctx.assertTrue(ctx.getRelativeBounds().contains(new Vec3(110.5,1,130.5))
                            && ctx.getRelativeBounds().contains(new Vec3(110.5,1,120.5)),
                            "escape setup must stay inside the declared native test area");
                    for(int x=0;x<224;x++)for(int z=0;z<224;z++) {
                        var at=ctx.absolutePos(new BlockPos(x,0,z));var chunk=new ChunkPos(at);
                        if(forced.add(chunk))world.setChunkForced(chunk.x,chunk.z,true);
                        world.getChunk(at);world.setBlock(at,Blocks.STONE.defaultBlockState(),3);
                    }
                    if(wall)for(int x=70;x<=150;x++)for(int y=1;y<=48;y++)world.setBlock(ctx.absolutePos(new BlockPos(x,y,WALL_Z)),Blocks.STONE.defaultBlockState(),3);
                    var near=ctx.absoluteVec(new Vec3(110.5,1,120.5));
                    leader.teleportTo(world,near.x,near.y,near.z,java.util.Set.of(),0,0,false);
                    ctx.assertTrue(GtFixtures.troop(world,ctx.absoluteVec(new Vec3(110.5,1,130.5)),0,
                            TroopFixture.SOLDIER,leader.getUUID(),false),"spawn an ordinary soldier, not a role or mace specialist");
                    phase[0]=1;return false;
                }
                var unit=NullArmy.units().values().stream().filter(u->leader.getUUID().equals(u.owner)).findFirst().orElse(null);
                if(unit==null)return false;var actor=server.getPlayerList().getPlayer(unit.id);if(actor==null||actor.tickCount<3)return false;
                if(phase[0]==1) {
                    actor.getInventory().clearContent();actor.setItemSlot(EquipmentSlot.CHEST,new ItemStack(Items.NETHERITE_CHESTPLATE));
                    actor.getInventory().setItem(2,new ItemStack(Items.ELYTRA));actor.getInventory().setItem(3,new ItemStack(Items.FIREWORK_ROCKET,64));
                    actor.setItemSlot(EquipmentSlot.OFFHAND,new ItemStack(Items.TOTEM_OF_UNDYING));
                    if(riptide){var rip=new ItemStack(Items.TRIDENT);rip.enchant(server.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT).getOrThrow(net.minecraft.world.item.enchantment.Enchantments.RIPTIDE),3);
                        actor.getInventory().setItem(5,rip);
                        BlockPos foot=actor.blockPosition();
                        for(int dx=-3;dx<=3;dx++)for(int dz=-3;dz<=3;dz++){BlockPos at=foot.offset(dx,0,dz);boolean rim=Math.abs(dx)==3||Math.abs(dz)==3;
                            world.setBlockAndUpdate(at.below(),Blocks.STONE.defaultBlockState());world.setBlockAndUpdate(at,rim?Blocks.COPPER_GRATE.defaultBlockState():Blocks.AIR.defaultBlockState());}
                        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){BlockPos at=foot.offset(dx,-1,dz);world.setBlockAndUpdate(at,Blocks.WATER.defaultBlockState());}}
                    for(String atom:new String[]{"glide","firework","quickSwap","armorSwap"})unit.habits.profile().override("tier."+atom,3);
                    unit.habits.profile().override("tier.maceSmash",0);unit.habits.profile().override("idle.style","stand");
                    if(flank!=null){unit.habits.profile().override("airEscape.glide",1);unit.habits.profile().override("airEat.glide",1);}
                    double yaw=Math.toRadians(actor.getYRot());
                    enemy[0]=LeaderOrderGameTests.deadly(ctx,net.minecraft.world.entity.EntityType.HUSK,
                            ctx.relativeVec(actor.position().add(-Math.sin(yaw)*4,0,Math.cos(yaw)*4)));
                    enemy[0].getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(1024);enemy[0].setHealth(1024);
                    enemy[0].getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                    phase[0]=2;return false;
                }
                if(phase[0]==2) {
                    ctx.assertTrue(tick<240,"fixture must discover the real visible threat before supplying food/low health");
                    var visible=BrainProbe.of(unit).legacy("shadow.snap.target()",io.github.noncontextual.playerecho.brain.core.Snapshot.EnemyView.class);if(unit.target!=enemy[0]||visible==null||!visible.visible)return false;
                    if(food)actor.getInventory().setItem(4,new ItemStack(Items.GOLDEN_APPLE,4));
                    actor.setHealth(6);identity[0]=actor.getUUID();life[0]=unit.incarnation;
                    previous[0]=origin[0]=actor.position();
                    rockets[0]=actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET));tridents[0]=actor.getStats().getValue(Stats.ITEM_USED.get(Items.TRIDENT));
                    apples[0]=actor.getStats().getValue(Stats.ITEM_USED.get(Items.GOLDEN_APPLE));
                    started[0]=tick;phase[0]=3;return false;
                }
                ctx.assertTrue(actor.isAlive()&&actor.getUUID().equals(identity[0])&&unit.incarnation.equals(life[0]),"escape preserves the existing living identity");
                ctx.assertTrue(!MacePack.carries(actor),"ordinary flight escape must never acquire a mace");
                ctx.assertTrue(actor.position().distanceTo(previous[0])<6,"flight uses continuous native movement");previous[0]=actor.position();
                moved[0]=Math.max(moved[0],Math.hypot(actor.getX()-origin[0].x,actor.getZ()-origin[0].z));
                if(riptide&&tick-started[0]<=40){var rs=BrainProbe.of(unit).legacy("shadow.mace.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class);
                    var fl=BrainProbe.of(unit).legacy("shadow.mace.directFlight.flight",io.github.noncontextual.playerecho.brain.skill.escape.AirEscape.class);ModLog.LOG.info("[rip-esc] chest={} sel={} pitch={} ready={} fromGround={} picks={} launchable={}",actor.getItemBySlot(EquipmentSlot.CHEST).getItem(),actor.getInventory().getSelectedSlot(),actor.getXRot(),fl.flightReady(rs,unit.habits.profile()),fl.fromGround(rs),BrainProbe.of(unit).legacy("shadow.mace.escape",io.github.noncontextual.playerecho.brain.skill.escape.EscapeSlot.class).picks(),io.github.noncontextual.playerecho.brain.skill.escape.AirEscape.riptideLaunchable(rs));
                    ModLog.LOG.info("[rip-esc] t={} need={} pressured={} inWater={} ground={} glide={} rain={} wet={} slot={} headroom={} useTicks={} active={} lookBy={}",tick-started[0],rs.need,io.github.noncontextual.playerecho.brain.skill.escape.AirEscape.pressured(rs),rs.self.inWater,actor.onGround(),actor.isFallFlying(),actor.isInWaterOrRain(),rs.mace.riptideWet,rs.mace.riptideSlot,rs.mace.headroom,rs.self.useTicks,rs.self.activeItem,BotInput.of(actor).lookBy);}
                if(actor.isFallFlying()){if(glide[0]==0)launchedBeforeGlide[0]=actor.getStats().getValue(Stats.ITEM_USED.get(Items.TRIDENT))-tridents[0];glide[0]++;}
                if(riptide&&glide[0]>10){ctx.assertTrue(launchedBeforeGlide[0]>0,"wet escape with a riptide trident launches by riptide before opening the elytra (owner 11-30)");cleanup.run();return true;}
                int used=actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET))-rockets[0];
                int eaten=actor.getStats().getValue(Stats.ITEM_USED.get(Items.GOLDEN_APPLE))-apples[0];
                if(eaten>0)ctx.assertTrue(used>0&&moved[0]>=8,"actual food consumption must follow real propulsion and separation");
                if(flank!=null){if(!flank.observe(ctx,tick,BrainProbe.of(unit),actor,used,moved[0]))return false;cleanup.run();return true;}
                if(!food&&!wall) {
                    ctx.assertTrue(!actor.isFallFlying()&&used==0,"a low soldier without food must keep fighting, not fly away (P-110): glide="+actor.isFallFlying()+" rockets="+used);
                    if(tick-started[0]<300)return false;
                    ctx.assertTrue(unit.target==enemy[0]&&moved[0]<24,"it must still be fighting the same enemy nearby: moved="+moved[0]);
                    cleanup.run();return true;
                }
                var escape=BrainProbe.of(unit).legacy("shadow.mace.escape",io.github.noncontextual.playerecho.brain.skill.escape.EscapeSlot.class);
                if(wall) {
                    var control=BrainProbe.of(unit).legacy("shadow.mace.directFlight",io.github.noncontextual.playerecho.brain.skill.escape.DirectFlightEscape.class);
                    var snap=BrainProbe.of(unit).legacy("shadow.mace.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class);
                    boolean realBlocked=!FlightRoutes.clear(actor,snap.self.pos,snap.self.pos.add(snap.self.vel.scale(6)));
                    if(control.recovering()&&BrainProbe.of(unit).legacy("shadow.mace.directFlight.failed",Boolean.class)&&realBlocked&&wallFailure[0]<0)wallFailure[0]=tick;
                    if(wallFailure[0]>=0) {
                        ctx.assertTrue(world.getBlockState(ctx.absolutePos(new BlockPos(110,10,WALL_Z))).is(Blocks.STONE),"real wall must remain present when the safety controller exits");
                        ctx.assertTrue(escape.busy()&&actor.isAlive(),"blocked escape retains its original living recovery owner");
                        ctx.assertTrue(BotInput.of(actor).frame().look()&&"escape:directFlight".equals(BotInput.of(actor).lookBy),"owned recovery continues real input after the blocked corridor");
                        if(tick-wallFailure[0]>=2){ctx.assertTrue(glide[0]>10&&used>0,"negative requires actual launched flight before real wall rejection");cleanup.run();return true;}
                    }
                    ctx.assertTrue(actor.getLastDamageSource()==null||!actor.getLastDamageSource().is(net.minecraft.world.damagesource.DamageTypes.FLY_INTO_WALL),"escape flew into the wall");
                    wallNear[0]=Math.min(wallNear[0],Math.abs(actor.getZ()-ctx.absoluteVec(new Vec3(0,0,WALL_Z+.5)).z));
                    if(glide[0]>10&&used>0&&wallNear[0]<=WALL_MET&&actor.onGround()&&!actor.isFallFlying()&&!escape.busy()) {
                        SoldierGameTests.log("AC-ESCAPE-WALL turned away nearest=%.2f",wallNear[0]);cleanup.run();return true;
                    }
                    ctx.assertTrue(tick-started[0]<400,"nearest="+wallNear[0]+" deliberate wall did not produce a real rejected corridor and owned recovery");
                }
                if(eaten>observedFood[0]&&!airMeal[0]) {
                    ctx.assertTrue(actor.isFallFlying()&&escape.busy() || previousGlide[0]&&previousOwner[0],
                            "first actual apple USED must belong to an airborne escape frame; ground Sustain cannot claim it");
                    airMeal[0]=true;observedFood[0]=eaten;
                }
                if(tick-started[0]<=90) {
                    var control=BrainProbe.of(unit).legacy("shadow.mace.directFlight",io.github.noncontextual.playerecho.brain.skill.escape.DirectFlightEscape.class);
                    var flight=BrainProbe.of(unit).legacy("shadow.mace.directFlight.flight",io.github.noncontextual.playerecho.brain.skill.escape.AirEscape.class);
                    var request=BrainProbe.of(unit).legacy("shadow.mace.directFlight.flight.firework",io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest.class);
                    var snap=BrainProbe.of(unit).legacy("shadow.mace.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class);var report=BotInput.report(actor);var in=BotInput.of(actor);
                    if(control.recovering()&&BrainProbe.of(unit).legacy("shadow.mace.directFlight.failed",Boolean.class)&&!probedFailure[0]) {
                        probedFailure[0]=true;corridorFailure(ctx,actor,snap);
                    }
                    ModLog.LOG.info("[air-meal-frame] t={} tick={} glide={} owner={} closing={} failed={} method={} rocket={} pending={} eatAt={} helperAte={} actualUsing={} actualActive={} actualUseTicks={} actualUseLeft={} hand={} slot={} healSlot={} snapUsing={} snapConsumable={} snapActive={} snapUseTicks={} snapUseLeft={} snapAte={} invBusy={} cursor={} lock={} reportUse={} consumed={} LOOK={} MOVE={} input={} why={}",
                            tick-started[0],snap.tick,actor.isFallFlying(),escape.busy(),control.recovering(),BrainProbe.of(unit).legacy("shadow.mace.directFlight.failed",Boolean.class),flight.method(),BrainProbe.of(unit).legacy("shadow.mace.directFlight.flight.rocket",Boolean.class),request.pending(),BrainProbe.of(unit).legacy("shadow.mace.directFlight.flight.eatAt",Long.class),BrainProbe.of(unit).legacy("shadow.mace.directFlight.flight.ate",Boolean.class),
                            actor.isUsingItem(),io.github.noncontextual.playerecho.brain.perception.ItemFacts.id(actor.getUseItem()),actor.getTicksUsingItem(),actor.getUseItemRemainingTicks(),actor.getMainHandItem().getItem(),actor.getInventory().getSelectedSlot(),snap.inv.slotOf(ItemIds.HEAL),
                            snap.self.usingItem,snap.self.activeConsumable,snap.self.activeItem,snap.self.useTicks,snap.self.useLeft,snap.self.ate,snap.mace.inventoryBusy,snap.inv.cursorEmpty,snap.inv.slotLock,report.use,report.consumed,in.lookBy,in.moveBy,in.frame(),io.github.noncontextual.playerecho.brain.BrainSystem.why(unit.id));
                }
                previousGlide[0]=actor.isFallFlying();previousOwner[0]=escape.busy();
                if((tick-started[0])%20==0)ModLog.LOG.info("[direct-escape-native] food={} t={} pos={} velocity={} glide={} frames={} rockets={} apples={} moved={} busy={} state={} picks={} input={}",
                        food,tick-started[0],ctx.relativeVec(actor.position()),actor.getDeltaMovement(),actor.isFallFlying(),glide[0],used,eaten,moved[0],escape.busy(),escape.state(),escape.picks(),BotInput.of(actor).frame());
                // 飞完、吃过、落地、逃生放手之后把那只（不动的）尸壳拿走：不然兵回去跳着打它，着地一 tick 一 tick 地断，20 tick 连续着地凑不齐
                // （acc091b 等 12 / 61 次红：飞行、进食、落地都已做完）。稳定判据不变
                if(!wall&&enemy[0]!=null&&glide[0]>10&&used>0&&moved[0]>=8&&(!food||airMeal[0])&&actor.onGround()&&!actor.isFallFlying()&&!escape.busy()){enemy[0].discard();enemy[0]=null;}
                boolean done=glide[0]>10&&used>0&&moved[0]>=8&&(!food||airMeal[0])&&actor.onGround()&&!actor.isFallFlying()&&!escape.busy();
                stable[0]=done?stable[0]+1:0;
                if(!wall&&stable[0]>=20){ctx.assertTrue(escape.picks().getOrDefault("escape:directFlight",0)>0,"native escape must use the new resource-qualified candidate");cleanup.run();return true;}
                ctx.assertTrue(tick-started[0]<1100,"native escape did not complete real flight/food and stable landing");
                return false;
            } catch(RuntimeException failed){cleanup.run();throw failed;}
        });
    }
    private static void corridorFailure(GameTestHelper ctx,net.minecraft.server.level.ServerPlayer actor,
                                        io.github.noncontextual.playerecho.brain.core.Snapshot snapshot) {
        var previous=new io.github.noncontextual.playerecho.brain.core.Vec3[]{snapshot.self.pos};boolean[] first={true};
        var result=io.github.noncontextual.playerecho.brain.core.NetFlightSafety.forecast(snapshot.self.pos,snapshot.self.vel,
                snapshot.self.yaw,snapshot.self.pitch,snapshot.self.fireworkBoostLeft,at->{
            boolean clear=FlightRoutes.clear(actor,previous[0],at);
            if(!clear&&first[0]) {
                first[0]=false;
                var body=new net.minecraft.world.phys.AABB(at.x()-.6,at.y()+.05,at.z()-.6,at.x()+.6,at.y()+1.9,at.z()+.6);
                var world=actor.level();var blocks=new java.util.ArrayList<String>();
                for(var cell:net.minecraft.core.BlockPos.betweenClosed(net.minecraft.core.BlockPos.containing(body.minX,body.minY,body.minZ),net.minecraft.core.BlockPos.containing(body.maxX,body.maxY,body.maxZ))) {
                    var state=world.getBlockState(cell);
                    if(!state.isAir()&&blocks.size()<12)blocks.add(cell+"="+state+" danger="+StandingSite.danger(state));
                }
                var loaded=new java.util.ArrayList<Boolean>();
                for(double x:new double[]{body.minX,body.maxX})for(double z:new double[]{body.minZ,body.maxZ})
                    loaded.add(world.hasChunkAt(net.minecraft.core.BlockPos.containing(x,body.minY,z)));
                ModLog.LOG.info("[air-meal-corridor] snapTick={} source={} vel={} yaw={} pitch={} boost={} from={} blockedAt={} body={} loaded={} border={} vertical={} spaceEmpty={} blocks={} entities={}",
                        snapshot.tick,snapshot.self.pos,snapshot.self.vel,snapshot.self.yaw,snapshot.self.pitch,snapshot.self.fireworkBoostLeft,previous[0],at,body,loaded,
                        world.getWorldBorder().isWithinBounds(net.minecraft.core.BlockPos.containing(at.x(),at.y(),at.z())),at.y()>=world.getMinY()&&at.y()+2<=world.getMaxY(),world.noCollision(actor,body),blocks,
                        world.getEntities(actor,body).stream().map(e->e.getType()+"@"+e.position()).toList());
            }
            previous[0]=at;
            return clear?io.github.noncontextual.playerecho.brain.core.NetFlightSafety.Cell.CLEAR:io.github.noncontextual.playerecho.brain.core.NetFlightSafety.Cell.BLOCK;
        });
        ModLog.LOG.info("[air-meal-corridor-result] tick={} end={} samples={} distance={} replayClear={}",snapshot.tick,result.end(),result.samples(),result.distance(),result.clear());
    }
}
