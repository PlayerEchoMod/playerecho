package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.unit.UnitFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.core.Need;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Setup supplies terrain/items, a real enemy and low health. Every wing, rocket, meal and transition is native. */
public class AirEscapeTransitionGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_escape_route_transition",structure="fakesoldiers-gametest:arena_escape",maxTicks=1800)
    public void activeOrdinaryRouteTurnsAwayAndKeepsItsTask(GameTestHelper c) { run(c,false); }
    @GameTest(environment="fakesoldiers-gametest:ac_escape_combat_transition",structure="fakesoldiers-gametest:arena_escape",maxTicks=1800)
    public void activeAirCombatTurnsAwayAndKeepsItsTask(GameTestHelper c) { run(c,true); }
    private static final boolean ROUTE_TRACE = Boolean.getBoolean("playerecho.routeEscapeTrace");

    private static io.github.noncontextual.playerecho.brain.core.Snapshot mountTrace;
    private static long mountTraceEnd;
    public static Need tracingMountNeed;

    public static boolean traceMounts(io.github.noncontextual.playerecho.brain.core.Snapshot s) {
        return ROUTE_TRACE && mountTrace==s && s.tick<=mountTraceEnd;
    }

    private static void traceRoute(net.minecraft.server.level.ServerPlayer actor,
                                   net.minecraft.world.entity.monster.zombie.Husk enemy, MacePack pack,
                                   int elapsed, int serverTick) {
        var s = pack.snap;
        if(elapsed==0) { mountTrace=s; mountTraceEnd=s.tick+2; }
        if(elapsed>=2) mountTrace=null;
        var target = s.target();
        var planner = BrainProbe.legacyOf(pack.lift, "escape.planner", Object.class);
        var probe = BrainProbe.of(actor);
        if (elapsed<=2) {
            var gates=probe.legacy("shadow.gates()",io.github.noncontextual.playerecho.brain.SkillGates.class);
            var facts=BrainProbe.legacyOf(gates,"facts",io.github.noncontextual.playerecho.brain.SkillClaims.Facts.class);
            var state=new StringBuilder();
            for(var resource:io.github.noncontextual.playerecho.brain.SkillClaims.Resource.values())
                state.append(' ').append(resource).append('=').append(probe.holders(resource));
            for(String fact:java.util.List.of("LIFT","CONT_ACTIVE","CONT_DIRECT","CONT_FOLLOW","LEDGER","CARRIES"))
                state.append(' ').append(fact).append('=').append(facts.is(io.github.noncontextual.playerecho.brain.SkillClaims.Fact.valueOf(fact)));
            ModLog.LOG.info("[route-holders] t={}{}",elapsed,state);
        }
        var layer = probe.legacy("brain.needs", Object.class);
        var until = BrainProbe.legacyOf(layer, "feasibleUntil", long[].class);
        var reasons = BrainProbe.legacyOf(layer, "infeasibleReason", String[].class);
        var zeroed = BrainProbe.legacyOf(layer, "zeroed", boolean[].class);
        var scored = new StringBuilder();
        for (Need need : java.util.List.of(Need.FIGHT, Need.AVOID, Need.HEAL)) {
            int i = need.ordinal();
            scored.append(' ').append(need).append('=').append(s.needUrgency[i])
                    .append("/zeroed:").append(zeroed[i]).append("/until:").append(until[i])
                    .append("/reason:").append(reasons[i]);
        }
        double maxCommit = java.util.Arrays.stream(probe.legacy("brain.commit", double[].class)).max().orElse(0);
        ModLog.LOG.info("[route-need-gate] t={} snap={} selected={} since={} previous={} cause={} maxMountCommit={} screenTicks={} scores={}",
                elapsed, s.tick, s.need, BrainProbe.legacyOf(layer, "since", Long.class),
                BrainProbe.legacyOf(layer, "previous", Need.class), BrainProbe.legacyOf(layer, "cause", Object.class),
                maxCommit, probe.legacy("brain.screenTicks", Integer.class), scored);
        ModLog.LOG.info("[route-escape-gate] t={} server={} snap={} husk={}/{} huskDist={} target={} visible={} seenDist={} hp={} hpLow={} need={} tags={} needed={} pressed={} glide={} boost={} probed={} wings={} rockets={} lift={} routing={} escaping={} revoked={} delegated={} air={} lastDemand={} observed={} courses={}",
                elapsed, serverTick, s.tick, enemy.getId(), enemy.getUUID(), actor.distanceTo(enemy),
                target == null ? null : target.id, target != null && target.visible,
                target == null ? null : target.dist, actor.getHealth(), s.hpLow, s.need, s.needTags,
                io.github.noncontextual.playerecho.brain.skill.escape.AirEscape.needed(s),
                io.github.noncontextual.playerecho.brain.skill.escape.AirEscape.pressured(s),
                actor.isFallFlying(), s.self.fireworkBoostLeft, s.mace.probed, s.mace.elytraUsable,
                s.mace.rocketStock, pack.lift.state(), pack.lift.routing(), pack.lift.escaping(),
                BrainProbe.legacyOf(pack.lift, "revoked", Boolean.class),
                BrainProbe.legacyOf(pack.lift, "delegated", Boolean.class), pack.air.phase(),
                BrainProbe.legacyOf(planner, "lastDemand", Long.class),
                BrainProbe.legacyOf(planner, "observed", Long.class),
                BrainProbe.legacyOf(planner, "cached", java.util.List.class).size());
    }

    private static void run(GameTestHelper ctx, boolean combat) {
        int[] phase={0},began={0},frames={0},stable={0},rocketBase={0},foodBase={0},granted={0};
        boolean[] previousGlide={false},previousOwner={false},airMeal={false};int[] observedFood={0};
        Object[] task={null}; String[] life={null}; java.util.UUID[] identity={null};
        boolean[] sawEscape={false}; Vec3[] previous={null},origin={null}; double[] separation={0},afterFoodHealth={Double.NaN};
        net.minecraft.world.entity.monster.zombie.Husk[] enemy={null}; var chunks=new java.util.HashSet<ChunkPos>();
        String fixtureName = combat ? "gt_air_escape_combat" : "gt_air_escape_route";
        boolean seedVanilla = !Boolean.getBoolean("playerecho.vanillaRandom");
        if (seedVanilla) DeterministicSeeds.start(SoldierGameTests.salted(fixtureName.hashCode()));
        Runnable cleanup = () -> {
            if (enemy[0] != null) enemy[0].discard();
            for (var chunk : chunks) ctx.getLevel().setChunkForced(chunk.x, chunk.z, false);
            if (seedVanilla) DeterministicSeeds.stop();
        };
        LeaderPanelGameTests.run(ctx,fixtureName,(leader,tick)->{
            try {
                var world=ctx.getLevel();var server=world.getServer();
                var destination=ctx.absoluteVec(new Vec3(combat?150.5:216.5,1,112.5));
                if(phase[0]==0) {
                    if(tick<3)return false;
                    for(int x=0;x<224;x++)for(int z=0;z<224;z++) {
                        var at=ctx.absolutePos(new BlockPos(x,0,z));var chunk=new ChunkPos(at);
                        if(chunks.add(chunk))world.setChunkForced(chunk.x,chunk.z,true);
                        world.getChunk(at);world.setBlock(at,Blocks.STONE.defaultBlockState(),3);
                    }
                    leader.teleportTo(world,destination.x,destination.y,destination.z,java.util.Set.of(),-90,0,false);
                    ctx.assertTrue(GtFixtures.troop(world,ctx.absoluteVec(new Vec3(150.5,1,112.5)),-90,
                            TroopFixture.COMMANDER,leader.getUUID(),false),"spawn the actual task owner");
                    phase[0]=1;return false;
                }
                if(leader.distanceToSqr(destination)>.0001)leader.snapTo(destination);
                var unit=NullArmy.units().values().stream().filter(u->leader.getUUID().equals(u.owner)).findFirst().orElse(null);
                if(unit==null)return false;var actor=server.getPlayerList().getPlayer(unit.id);if(actor==null||actor.tickCount<3)return false;
                if(phase[0]==1) {
                    actor.getInventory().clearContent();actor.setItemSlot(EquipmentSlot.CHEST,new ItemStack(Items.NETHERITE_CHESTPLATE));
                    actor.getInventory().setItem(2,new ItemStack(Items.ELYTRA));actor.getInventory().setItem(3,new ItemStack(Items.FIREWORK_ROCKET,64));
                    actor.setItemSlot(EquipmentSlot.OFFHAND,new ItemStack(Items.TOTEM_OF_UNDYING));
                    var h=unit.habits.profile();for(String atom:new String[]{"glide","firework","quickSwap","armorSwap","maceSmash","aim"})h.override("tier."+atom,3);
                    h.override("travel.preferFlight",combat?0:1);h.override("travel.windLaunch",0);h.override("airEscape.glide",1);h.override("airEat.glide",1);h.override("idle.style","stand");
                    if(combat) {
                        actor.getInventory().setItem(0,new ItemStack(Items.MACE));
                        for(String candidate:java.util.List.of("elytraDive","windJumpSmash:height","windJumpSmash:approach","windJumpSmash:moving","pearlWind:height","pearlWind:approach","lungeChase","windLunge:entry","elytraSpear","groundMelee","pursue"))
                            h.overridePref("mace",candidate,candidate.equals("elytraDive")?1:candidate.equals("pursue")||candidate.equals("groundMelee")?1e-9:0);
                        h.override("dive.takeoff","ground");h.override("diveRedive.use",0);h.override("glideSmash.use",1);
                        enemy[0]=SoldierGameTests.dummy(ctx,new Vec3(179.5,1,112.5));
                        LeaderArmy.nul().attack(java.util.List.of(LeaderArmy.nul().squads[4]),enemy[0],server.getTickCount(), true);
                    }
                    phase[0]=2;return false;
                }
                var pack=BrainProbe.of(unit).legacy("shadow.mace",MacePack.class);var input=BotInput.of(actor);
                if(phase[0]==2) {
                    ctx.assertTrue(tick<600,"must observe a genuinely running native source flight before triggering escape");
                    boolean realSource=actor.isFallFlying()&&(combat?pack.slot.airRunning():pack.lift.active()&&pack.lift.routing());
                    if(!realSource)return false;
                    if(!combat&&enemy[0]==null)enemy[0]=SoldierGameTests.dummy(ctx,ctx.relativeVec(new Vec3(actor.getX()+4,ctx.absoluteVec(new Vec3(0,1,0)).y,actor.getZ())));
                    enemy[0].getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(1024);enemy[0].setHealth(1024);
                    enemy[0].getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                    if(pack.snap.target()==null||!pack.snap.target().visible)return false;
                    actor.getInventory().setItem(4,new ItemStack(Items.GOLDEN_APPLE,4));actor.setHealth(6);
                    task[0]=unit.movementTask(actor);life[0]=unit.incarnation;identity[0]=actor.getUUID();previous[0]=origin[0]=actor.position();
                    rocketBase[0]=actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET));
                    foodBase[0]=actor.getStats().getValue(Stats.ITEM_USED.get(Items.GOLDEN_APPLE));
                    if(ROUTE_TRACE && !combat) traceRoute(actor,enemy[0],pack,0,server.getTickCount());
                    began[0]=tick;phase[0]=3;return false;
                }
                if(ROUTE_TRACE && !combat && tick-began[0]<=16 && enemy[0]!=null)
                    traceRoute(actor,enemy[0],pack,tick-began[0],server.getTickCount());
                ctx.assertTrue(actor.isAlive()&&identity[0].equals(actor.getUUID())&&life[0].equals(unit.incarnation),"transition retains the same living unit");
                ctx.assertTrue(task[0]==unit.movementTask(actor),"temporary survival must retain the original persistent task");
                ctx.assertTrue(actor.position().distanceTo(previous[0])<6,"transition uses continuous native movement");previous[0]=actor.position();
                if(actor.isFallFlying())frames[0]++;
                separation[0]=Math.max(separation[0],Math.hypot(actor.getX()-origin[0].x,actor.getZ()-origin[0].z));
                boolean escaping=combat?pack.slot.escaping():pack.lift.escaping();sawEscape[0]|=escaping;
                if(escaping&&input.frame().look()&&input.lookBy!=null&&input.moveBy!=null)granted[0]++;
                int rockets=actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET))-rocketBase[0];
                int food=actor.getStats().getValue(Stats.ITEM_USED.get(Items.GOLDEN_APPLE))-foodBase[0];
                boolean ownerActive=combat?pack.slot.busy():pack.lift.active();
                if(food>observedFood[0]&&!airMeal[0]) {
                    ctx.assertTrue(actor.isFallFlying()&&ownerActive || previousGlide[0]&&previousOwner[0],
                            "transition's first actual apple USED must occur during its airborne source owner, never later ground Sustain");
                    airMeal[0]=true;observedFood[0]=food;
                }
                previousGlide[0]=actor.isFallFlying();previousOwner[0]=ownerActive;
                if(!combat&&enemy[0]!=null&&sawEscape[0]&&airMeal[0]&&separation[0]>=8){
                    // End only the setup pressure after real escape/air consumption, so FOLLOW can finish its unchanged task.
                    ModLog.LOG.info("[air-escape-route-fixture-threat-ended] t={} separation={} airMeal={} sawEscape={} enemy={}",tick-began[0],separation[0],airMeal[0],sawEscape[0],enemy[0].getUUID());
                    enemy[0].discard();enemy[0]=null;
                }
                if((tick-began[0])%5==0)ModLog.LOG.info("[air-escape-transition] combat={} t={} pos={} vel={} source={} lift={} air={} escaping={} granted={} LOOK={} MOVE={} frame={} use={} consumed={} boost={} usedRocket={} usedFood={} task={} life={}",
                        combat,tick-began[0],ctx.relativeVec(actor.position()),actor.getDeltaMovement(),pack.slot.state(),pack.lift.state(),pack.air.phase(),escaping,granted[0],input.lookBy,input.moveBy,input.frame(),BotInput.report(actor).use,BotInput.report(actor).consumed,pack.snap.self.fireworkBoostLeft,rockets,food,task[0],unit.incarnation);
                boolean down=actor.onGround()&&!actor.isFallFlying()&&!pack.lift.active()&&!pack.slot.busy()&&!pack.escape.busy();
                boolean atTask=combat?Math.hypot(actor.getX()-enemy[0].getX(),actor.getZ()-enemy[0].getZ())<8:Math.hypot(actor.getX()-destination.x,actor.getZ()-destination.z)<7;
                stable[0]=down&&atTask?stable[0]+1:0;
                boolean resumedHit=false;
                if(combat&&food>0) {
                    if(Double.isNaN(afterFoodHealth[0]))afterFoodHealth[0]=enemy[0].getHealth();
                    var damage=enemy[0].getLastDamageSource();
                    resumedHit=combat&&enemy[0].getHealth()<afterFoodHealth[0]&&damage!=null&&damage.getEntity()==actor;
                }
                if(sawEscape[0]&&granted[0]>0&&frames[0]>10&&airMeal[0]&&separation[0]>=8&&(stable[0]>=20||resumedHit)) {
                    ctx.assertTrue(actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET))>0,"flight must have real native rocket consumption, including inherited source boost");
                    cleanup.run();return true;
                }
                ctx.assertTrue(tick-began[0]<1100,"actual source did not safely escape/eat/finish: "+UnitFixtures.state(pack));return false;
            } catch(RuntimeException failure){cleanup.run();throw failure;}
        });
    }
}
