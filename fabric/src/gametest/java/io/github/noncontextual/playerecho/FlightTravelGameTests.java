package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.unit.Soldier;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.ElytraNet;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.move.DescendHandoff;
import io.github.noncontextual.playerecho.move.FlightRoutes;
import io.github.noncontextual.playerecho.move.LiftProbe;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.core.PearlLanding;

import io.github.noncontextual.playerecho.brain.skill.mace.MaceAir;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

public class FlightTravelGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_flight_plan_fair", structure = "fakesoldiers-gametest:arena_open", maxTicks = 650)
    public void fixedOrderFollowersAllReceivePlanningTurns(GameTestHelper ctx) throws ReflectiveOperationException {
        var slot = DescendHandoff.class.getDeclaredMethod("followSlot", net.minecraft.server.level.ServerLevel.class, long.class);
        slot.setAccessible(true);
        int count = 300;
        var followers = new DescendHandoff[count];
        var first = new int[count];
        var last = new int[count];
        var maxWait = new int[count];
        java.util.Arrays.setAll(followers, i -> new DescendHandoff());
        java.util.Arrays.fill(first, -1);
        java.util.Arrays.fill(last, -1);
        var elapsed = new int[]{0};
        ctx.failIfEver(() -> {
            int at = elapsed[0]++;
            if (at >= 600) return;
            int grants = 0;
            for (int i = 0; i < count; i++) {
                boolean granted;
                try {
                    granted = (boolean) slot.invoke(followers[i], ctx.getLevel(), (long) ctx.getLevel().getServer().getTickCount());
                } catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
                if (granted) {
                    if (first[i] == -1) first[i] = at;
                    maxWait[i] = Math.max(maxWait[i], at - last[i]);
                    last[i] = at;
                    grants++;
                }
            }
            ctx.assertTrue(grants <= 2, "world cap exceeded at " + at + ": " + grants);
            if (at != 599) return;
            for (int i = 0; i < count; i++) maxWait[i] = Math.max(maxWait[i], at - last[i]);
            long served = java.util.Arrays.stream(first).filter(t -> t >= 0).count();
            int firstMax = java.util.Arrays.stream(first).max().orElseThrow();
            int waitMax = java.util.Arrays.stream(maxWait).max().orElseThrow();
            SoldierGameTests.log("AC-FLIGHT-FAIR served=%d/%d latestFirst=%d maxWait=%d window=%d", served, count, firstMax, waitMax, at + 1);
            ctx.assertTrue(served == count && waitMax <= count, "planning starvation: served=" + served + " maxWait=" + waitMax);
            ctx.succeed();
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_flight_no_landing_cache", structure = "fakesoldiers-gametest:arena_open", maxTicks = 450)
    public void fullHighPlatformIsRetriedAfterItExpands(GameTestHelper ctx) { planningPressure(ctx, "platform"); }

    @GameTest(environment = "fakesoldiers-gametest:ac_flight_blocked_budget", structure = "fakesoldiers-gametest:arena_open", maxTicks = 650)
    public void blockedGlideFindsSafeGround(GameTestHelper ctx) { planningPressure(ctx, "blocked"); }

    @GameTest(environment = "fakesoldiers-gametest:ac_flight_supply_budget", structure = "fakesoldiers-gametest:arena_open", maxTicks = 650)
    public void exhaustedFireworkStockStillAllowsSafeLanding(GameTestHelper ctx) { planningPressure(ctx, "supply"); }

    private static void planningPressure(GameTestHelper ctx, String condition) {
        boolean platform = condition.equals("platform");
        class Run implements LeaderPanelGameTests.Scenario {
            boolean spawned;
            int watching = -1, changed = -1, misses, stable, triggerFrames;
            java.util.List<FlightPlanningProbe.Sample> samples;
            java.util.List<BlockPos> wall = new java.util.ArrayList<>();
            public boolean tick(net.minecraft.server.level.ServerPlayer leader, int tick) {
                var world = ctx.getLevel();
                var server = world.getServer();
                var start = ctx.absoluteVec(new Vec3(5.5, 1, 40.5));
                var goal = ctx.absoluteVec(platform ? new Vec3(12.5, 18, 40.5) : new Vec3(74.5, 1, 40.5));
                if (!spawned) {
                    if (tick < 3) return false;
                    SoldierGameTests.arena(ctx, 36);
                    if (platform) world.setBlockAndUpdate(BlockPos.containing(goal).below(), Blocks.STONE.defaultBlockState());
                    leader.snapTo(goal);
                    ctx.assertTrue(GtFixtures.troop(world, start, -90,
                            TroopFixture.COMMANDER, leader.getUUID(), false), "spawn traveling unit");
                    spawned = true;
                    return false;
                }
                var unit = NullArmy.units().values().stream().filter(u -> leader.getUUID().equals(u.owner)).findFirst().orElse(null);
                var actor = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
                if (actor == null) return false;
                if (watching < 0) {
                    actor.getInventory().clearContent();
                    if (!platform) {
                        actor.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.ELYTRA));
                        actor.getInventory().setItem(2, new ItemStack(Items.FIREWORK_ROCKET, 64));
                    }
                    for (String atom : new String[]{"glide", "firework", "armorSwap", "quickSwap"}) unit.habits.profile().override("tier." + atom, 3);
                    unit.habits.profile().override("travel.preferFlight", 1000);unit.habits.profile().override("route.ELYTRA", 1000);
                    unit.habits.profile().override("travel.windLaunch", 0);
                    unit.habits.profile().override("idle.style", "stand");
                    samples = FlightPlanningProbe.begin(actor, platform ? "goal" : "safety");
                    watching = tick;
                }
                ctx.assertTrue(actor.isAlive(), "traveling unit survived " + condition);
                if (platform) {
                    if (changed < 0 && !samples.isEmpty() && server.getTickCount() - samples.getFirst().tick() >= 40) {
                        ctx.assertTrue(samples.stream().allMatch(s -> s.result() == null), "single-cell occupied platform has no landing");
                        misses = samples.size();
                        var floor = BlockPos.containing(goal).below();
                        for (int x = 1; x <= 3; x++) world.setBlockAndUpdate(floor.offset(x, 0, 0), Blocks.STONE.defaultBlockState());
                        changed = tick;
                    }
                    if (changed < 0 || samples.stream().noneMatch(s -> s.result() != null)) return false;
                    SoldierGameTests.log("AC-FLIGHT-PLATFORM missCalls=%d reopenDelay=%d", misses, tick - changed);
                    FlightPlanningProbe.end(actor);
                    ctx.assertTrue(misses <= 5 && tick - changed <= 30, "misses in 40 ticks=" + misses + " reopenDelay=" + (tick - changed));
                    return true;
                }
                var mace = BrainProbe.of(unit).legacy("shadow.mace", MacePack.class);
                if (changed < 0) {
                    if (!actor.isFallFlying() || !mace.lift.routing() || actor.getY() - goal.y < 4) return false;
                    if (condition.equals("supply")) {
                        for (int i = 0; i < actor.getInventory().getContainerSize(); i++)
                            if (actor.getInventory().getItem(i).is(Items.FIREWORK_ROCKET)) actor.getInventory().setItem(i, ItemStack.EMPTY);
                    } else {
                        var centre = actor.blockPosition().offset(5, 0, 0);
                        for (int z = -4; z <= 4; z++) for (int y = -3; y <= 4; y++) {
                            var cell = centre.offset(0, y, z);
                            if (world.getBlockState(cell).isAir()) {
                                wall.add(cell);
                                world.setBlockAndUpdate(cell, Blocks.STONE.defaultBlockState());
                            }
                        }
                    }
                    changed = tick;
                    return false;
                }
                boolean hazard = condition.equals("supply") ? io.github.noncontextual.playerecho.brain.skill.mace.FollowLift.lowSupply(mace.snap) : !mace.snap.lift.routeClear;
                if (hazard && mace.lift.routing()) triggerFrames++;
                if (!wall.isEmpty() && tick - changed >= 12) {
                    for (var cell : wall) world.setBlockAndUpdate(cell, Blocks.AIR.defaultBlockState());
                    wall.clear();
                }
                stable = actor.onGround() && !actor.isFallFlying() && !mace.lift.active() ? stable + 1 : 0;
                if (stable < 10) return false;
                int calls = samples.size();
                long hits = samples.stream().filter(s -> s.result() != null).count();
                boolean grounded = !world.getBlockState(actor.blockPosition().below()).isAir();
                SoldierGameTests.log("AC-FLIGHT-PRESSURE kind=%s hazardFrames=%d calls=%d hits=%d landed=%s elapsed=%d samples=%s",
                        condition, triggerFrames, calls, hits, actor.blockPosition(), tick - changed, samples);
                FlightPlanningProbe.end(actor);
                ctx.assertTrue(calls > 0 && triggerFrames > 0 && grounded, "native hazard and safe landing required: " + condition + ", searches=" + calls);
                ctx.assertTrue(calls <= 2 + (triggerFrames + 2) / 3,
                        "repeated full landing searches: " + condition + " calls=" + calls + " hazardFrames=" + triggerFrames);
                return true;
            }
        }
        LeaderPanelGameTests.run(ctx, "gt_fl_" + condition, new Run());
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_travel_leader_turn", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ordinaryFollowerTracksAMovingLeader(GameTestHelper ctx) { movingDestination(ctx, false); }

    @GameTest(environment = "fakesoldiers-gametest:ac_travel_chase_turn", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void pursuitOnTheSameCourse(GameTestHelper ctx) { movingDestination(ctx, true); }

    private static void movingDestination(GameTestHelper ctx, boolean chase) {
        class Run implements LeaderPanelGameTests.Scenario {
            int start = -1, firstGlide = -1, halfway = -1, catchUp = -1, rocketsAtCatch, stable, usedAtStart;
            boolean spawned, rerouted;
            Vec3 previous;
            io.github.noncontextual.playerecho.brain.core.Vec3 firstLanding;
            net.minecraft.world.entity.monster.zombie.Husk enemy;

            public boolean tick(net.minecraft.server.level.ServerPlayer leader, int tick) {
                var world = ctx.getLevel();
                var server = world.getServer();
                Vec3 origin = ctx.absoluteVec(new Vec3(5.5, 1, 20.5));
                Vec3 first = ctx.absoluteVec(new Vec3(65.5, 1, 20.5));
                if (!spawned) {
                    if (tick < 3) return false;
                    SoldierGameTests.arena(ctx, 36);
                    leader.snapTo(chase ? origin : first);
                    if (chase) enemy = SoldierGameTests.dummy(ctx, ctx.relativeVec(first));
                    ctx.assertTrue(GtFixtures.troop(world, origin, -90,
                            TroopFixture.COMMANDER, leader.getUUID(), false), "spawn equipped follower");
                    spawned = true;
                    return false;
                }
                var unit = NullArmy.units().values().stream().filter(u -> leader.getUUID().equals(u.owner)).findFirst().orElse(null);
                var actor = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
                if (actor == null) return false;
                if (start < 0) {
                    actor.getInventory().clearContent();
                    actor.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
                    actor.getInventory().setItem(0, new ItemStack(Items.MACE));
                    actor.getInventory().setItem(1, new ItemStack(Items.ELYTRA));
                    actor.getInventory().setItem(2, new ItemStack(Items.FIREWORK_ROCKET, 64));
                    for (String atom : new String[]{"glide", "firework", "quickSwap", "armorSwap", "maceSmash", "aim"})
                        unit.habits.profile().override("tier." + atom, 3);
                    unit.habits.profile().override("travel.preferFlight", 0);
                    unit.habits.profile().override("travel.windLaunch", 0);
                    unit.habits.profile().override("glideSmash.use", 1);
                    unit.habits.profile().override("idle.style", "stand");
                    if (chase) {
                        var order = LeaderOrderGameTests.say(leader, "playerecho army order attack " + enemy.getStringUUID() + " @all");
                        ctx.assertTrue(order.result() == 1, "begin actual pursuit: " + order.text());
                    }
                    start = tick;
                    usedAtStart = actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET));
                    previous = actor.position();
                }
                int elapsed = tick - start;
                Vec3 target = first.add(Math.min(elapsed, 15) * .20, 0, Math.clamp(elapsed - 15, 0, 85) * .32);
                if (chase) enemy.snapTo(target);
                else leader.snapTo(target);
                ctx.assertTrue(actor.isAlive() && previous.distanceTo(actor.position()) < 6, "native continuous travel");
                previous = actor.position();
                double distance = Math.hypot(actor.getX() - target.x, actor.getZ() - target.z);
                int rockets = actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET)) - usedAtStart;
                if (actor.isFallFlying() && firstGlide < 0) firstGlide = elapsed;
                if (distance <= 30 && halfway < 0) halfway = elapsed;
                if (distance <= 12 && catchUp < 0) {
                    catchUp = elapsed;
                    rocketsAtCatch = rockets;
                }
                var lift = BrainProbe.of(unit).legacy("shadow.mace.lift", io.github.noncontextual.playerecho.brain.skill.mace.FollowLift.class);
                var snap = BrainProbe.of(unit).legacy("shadow.mace.snap", io.github.noncontextual.playerecho.brain.core.Snapshot.class);
                if (elapsed % 10 == 0)
                    SoldierGameTests.log("FLIGHT-MOVING frame mode=%s t=%d pos=%s target=%s anchor=%s live=%s long=%s clear=%s phase=%s track=%s goal=%s route=%s glide=%s rockets=%d",
                            chase ? "chase" : "follow", elapsed, ctx.relativeVec(actor.position()), ctx.relativeVec(target),
                            unit.view.anchor(), snap.lift.followLeader, snap.lift.longFollow, snap.lift.clear, lift.state(),
                            lift.canTrack(leader.getUUID()), snap.lift.goal, unit.nav().flightPlanWhy(), actor.isFallFlying(), rockets);
                if (!chase && actor.isFallFlying() && lift.canTrack(leader.getUUID()) && snap.lift.goal != null) {
                    if (firstLanding == null) firstLanding = snap.lift.goal;
                    // Compare actual checked endpoints; both can lie several blocks beside the leader.
                    if (snap.lift.goal.z() >= firstLanding.z() + 2 && snap.lift.goal.sub(firstLanding).horizontalLength() >= 3)
                        rerouted = true;
                }
                if (chase) {
                    if (catchUp < 0 || firstGlide < 0 || rockets == 0) return false;
                } else {
                    boolean settled = elapsed >= 100 && actor.onGround() && !actor.isFallFlying() && !lift.active()
                            && unit.order() != null && unit.order().mode() == io.github.noncontextual.playerecho.brain.core.CommandLayer.Mode.FOLLOW
                            && distance < 14;
                    stable = settled ? stable + 1 : 0;
                    if (stable < 20) return false;
                    ctx.assertTrue(firstGlide >= 0 && catchUp >= 0 && rockets > 0 && rerouted,
                            "expected real rocket flight and checked moving destination: glide=" + firstGlide
                                    + " catch=" + catchUp + " rockets=" + rockets + " reroute=" + rerouted);
                }
                SoldierGameTests.log("FLIGHT-MOVING mode=%s glide=%d half=%d catch=%d rocketsAtCatch=%d totalRockets=%d finish=%d reroute=%s",
                        chase ? "chase" : "follow", firstGlide, halfway, catchUp, rocketsAtCatch, rockets, elapsed, rerouted);
                return true;
            }
        }
        LeaderPanelGameTests.run(ctx, chase ? "gt_moving_chase" : "gt_moving_follow", new Run());
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_travel_combat", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void routeFlightHandsVisibleEnemyToMaceCombat(GameTestHelper ctx) {
        int[] phase = {0}, spotted = {-1}, hitAt = {-1}, returned = {0};
        boolean[] pendingSeen={false},adoptedSeen={false},primedSeen={false},actualGrant={false},releasedSeen={false},landedSeen={false};
        io.github.noncontextual.playerecho.brain.skill.mace.DiveTransfer[] observed={null};
        net.minecraft.world.entity.monster.zombie.Husk[] target = {null};
        Vec3[] previous = {null};
        LeaderPanelGameTests.run(ctx, "gt_route_combat", (leader, tick) -> {
            var world = ctx.getLevel(); var server = world.getServer();
            Vec3 destination = ctx.absoluteVec(new Vec3(73.5, 1, 40.5));
            if (phase[0] == 0) {
                if (tick < 3) return false;
                SoldierGameTests.arena(ctx, 45);
                leader.teleportTo(world, destination.x, destination.y, destination.z, java.util.Set.of(), 90, 0, false);
                ctx.assertTrue(GtFixtures.troop(world, ctx.absoluteVec(new Vec3(5.5, 1, 40.5)), -90,
                        TroopFixture.COMMANDER, leader.getUUID(), false), "spawn a real traveling mace unit");
                phase[0] = 1; return false;
            }
            if (leader.distanceToSqr(destination) > .0001) leader.snapTo(destination);
            var unit = NullArmy.units().values().stream().filter(u -> leader.getUUID().equals(u.owner)).findFirst().orElse(null);
            if (unit == null) return false;
            var actor = server.getPlayerList().getPlayer(unit.id);
            if (phase[0] == 1) {
                actor.getInventory().clearContent();
                actor.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
                actor.getInventory().setItem(0, new ItemStack(Items.MACE));
                actor.getInventory().setItem(1, new ItemStack(Items.NETHERITE_SWORD));
                actor.getInventory().setItem(2, new ItemStack(Items.ELYTRA));
                actor.getInventory().setItem(3, new ItemStack(Items.FIREWORK_ROCKET, 64));
                actor.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                for (String atom : new String[]{"glide", "firework", "quickSwap", "armorSwap", "maceSmash", "aim"}) unit.habits.profile().override("tier." + atom, 3);
                // S1 起跟随起飞是加权抽签（legacy_migration 裁决 3），偏好 1 在 68 格约 0.81 选飞、按兵名定流；本项测路线飞行交给锤战，钉 1000（同 bbde4fff，L-102）
                unit.habits.profile().override("travel.preferFlight", 1000);unit.habits.profile().override("route.ELYTRA", 1000);
                unit.habits.profile().override("travel.windLaunch", 0);
                unit.habits.profile().override("glideSmash.use", 1);
                unit.habits.profile().override("idle.style", "stand");
                BotInput.of(actor).aim = null;
                previous[0] = actor.position(); phase[0] = 2; return false;
            }
            ctx.assertTrue(actor != null && actor.isAlive(), "travel-to-combat transition must retain the live unit");
            ctx.assertTrue(previous[0].distanceTo(actor.position()) < 6, "combat handoff must preserve continuous native flight");
            previous[0] = actor.position();
            var mace = BrainProbe.of(unit).legacy("shadow.mace",MacePack.class);
            var offer=mace.hook.routeOffer();var input=BotInput.of(actor);
            if(actor.isFallFlying()&&(mace.lift.active()||mace.slot.airRunning()||mace.recovery.owned()))
                ctx.assertTrue(!java.util.Arrays.asList("legacyCommand","follow","moveTo","regroup").contains(input.moveBy),"ground build fallback must not steal actual airborne combat/travel MOVE");
            if(offer!=null){
                if(observed[0]!=offer){observed[0]=offer;actualGrant[0]=false;pendingSeen[0]=adoptedSeen[0]=primedSeen[0]=releasedSeen[0]=false;}
                pendingSeen[0]=true;adoptedSeen[0]|=offer.adopted();primedSeen[0]|=offer.initialized();
                actualGrant[0]|=MaceAir.Lift.ELYTRA.key.equals(input.lookBy)&&MaceAir.Lift.ELYTRA.key.equals(input.moveBy)
                        &&input.guard.plan!=null&&input.guard.plan.flight()&&"routeDivePending".equals(input.guard.plan.why());
                if(offer.committed()){
                    ctx.assertTrue(!mace.lift.active(),"native commit must really release the original route owner");releasedSeen[0]=true;
                }else ctx.assertTrue(mace.lift.active(),"tentative receiver must keep the original route owner until actual confirmation");
            }
            if(observed[0]!=null){
                adoptedSeen[0]|=observed[0].adopted();primedSeen[0]|=observed[0].initialized();
                if(observed[0].committed()&&!releasedSeen[0]){
                    ctx.assertTrue(!mace.lift.active(),"the old source must really release at native commit");releasedSeen[0]=true;
                }
            }
            if (phase[0] == 2) {
                if (!actor.isFallFlying() || !mace.lift.routing() || actor.getY() - destination.y < 5) return false;
                target[0] = SoldierGameTests.dummy(ctx, ctx.relativeVec(new Vec3(actor.getX() + 20, destination.y, actor.getZ())));
                target[0].getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                unit.command.hunt(target[0].getUUID());
                phase[0] = 3;
            }
            if (mace.snap.target() != null && mace.snap.target().visible && spotted[0] < 0) spotted[0] = tick;
            boolean handed = mace.slot.picks().getOrDefault("glideSmash", 0) > 0;
            if (tick % 10 == 0) ModLog.LOG.info("[travel-combat] t={} pos={} visible={} lift={} combat={} handed={} targetAlive={} target={} eyeLine={} yaw={} pitch={} defendOnly={} radius={} returning={} heard={} gate={} hunt={}",
                    tick, ctx.relativeVec(actor.position()), spotted[0] >= 0, mace.lift.state(), mace.slot.state(), handed,
                    target[0]!=null&&target[0].isAlive(),target[0]==null?null:ctx.relativeVec(target[0].position()),target[0]!=null&&actor.hasLineOfSight(target[0]),
                    actor.getYRot(),actor.getXRot(),unit.combatScope.combatDefendOnly(),unit.followCombat.radius(),unit.followCombat.returning(),unit.orderHeard,BrainProbe.of(unit).legacy("view.gate()",io.github.noncontextual.playerecho.brain.core.OrderView.Gate.class),BrainProbe.of(unit).legacy("command.hunt()",java.util.UUID.class));
            if(tick%10==0)SoldierGameTests.log("AC-TRAVEL-BODY t%d target=%s visible=%s ground=%s glide=%s vel=%s move=%s look=%s follow=%s order=%s recovery=%s",tick,mace.snap.target()==null?null:mace.snap.target().id,mace.snap.target()!=null&&mace.snap.target().visible,actor.onGround(),actor.isFallFlying(),actor.getDeltaMovement(),input.moveBy,input.lookBy,unit.followBranch,BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class),mace.recovery.owned());
            var source = target[0] == null ? null : target[0].getLastDamageSource();
            if (hitAt[0]<0 && source != null && source.getEntity() == actor && source.typeHolder().getRegisteredName().equals("minecraft:mace_smash")) {
                ctx.assertTrue(handed, "route flight must hand off to the existing glide-smash skill");
                ctx.assertTrue(pendingSeen[0]&&adoptedSeen[0]&&primedSeen[0]&&actualGrant[0]&&releasedSeen[0],"observe real route sender, both receiver stages, actual flight grants and native release before the real smash");
                hitAt[0]=tick;target[0].discard();phase[0]=4;
            }
            ctx.assertTrue(spotted[0] < 0 || handed || tick - spotted[0] < 60, "navigation flight blocked visible-enemy mace combat for 60 ticks");
            if(hitAt[0]>=0){
                landedSeen[0]|=actor.onGround()||actor.isInWater();
                var order=BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class);
                boolean following=order!=null&&order.mode()==io.github.noncontextual.playerecho.brain.core.CommandLayer.Mode.FOLLOW;
                boolean home=following&&landedSeen[0]&&actor.onGround()&&!mace.slot.busy()
                        &&actor.position().distanceTo(destination)<7;
                returned[0]=home?returned[0]+1:0;
                if(tick%20==0)SoldierGameTests.log("AC-TRAVEL-REJOIN t%d hit=%d pos=%s following=%s landed=%s stable=%d slot=%s lift=%s move=%s look=%s order=%s formation=%s nav=%s",tick,hitAt[0],ctx.relativeVec(actor.position()),following,landedSeen[0],returned[0],mace.slot.state(),mace.lift.state(),input.moveBy,input.lookBy,order,NullArmy.formation,unit.nav().stepDebug());
                if(returned[0]>=20){
                    SoldierGameTests.log("AC-TRAVEL-REJOIN PASS hit=%d returned=%d pos=%s",hitAt[0],tick,ctx.relativeVec(actor.position()));return true;
                }
            }
            ctx.assertTrue(tick < 800, "route encounter must really smash, land and resume its original FOLLOW without external repositioning: hit="+hitAt[0]+" pos="+ctx.relativeVec(actor.position())+" slot="+mace.slot.state()+" lift="+mace.lift.state());
            return false;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_travel_platform", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1000)
    public void requiredHighPlatformLanding(GameTestHelper ctx) {
        var history = new java.util.HashMap<java.util.UUID, java.util.ArrayDeque<String>>();
        var observed = new java.util.HashMap<java.util.UUID, Integer>();
        var flew = new java.util.HashSet<java.util.UUID>();
        var groundedAfterFlight = new java.util.HashMap<java.util.UUID, Long>();
        var previousActive = new java.util.HashMap<java.util.UUID, Boolean>();
        ctx.failIfEver(() -> {
            for (var unit : NullArmy.units().values()) {
                var player = ctx.getLevel().getServer().getPlayerList().getPlayer(unit.id);
                if (player == null || player.level() != ctx.getLevel()) continue;
                var input = BotInput.of(player);
                var frames = history.computeIfAbsent(unit.id, id -> new java.util.ArrayDeque<>());
                frames.addLast("t=" + ctx.getTick() + " slot=" + player.getInventory().getSelectedSlot() + " item="
                        + io.github.noncontextual.playerecho.brain.perception.ItemFacts.id(player.getMainHandItem())
                        + " by=" + input.hotbar.lastBy() + " compose=" + BrainProbe.of(unit).legacy("shadow.idle.composing()",Boolean.class));
                while (frames.size() > 9) frames.removeFirst();
                int before = observed.getOrDefault(unit.id, 0);
                if (input.hotbar.flickers > before) ModLog.LOG.info("[platform-slot] {} {}", player.getName().getString(), frames);
                observed.put(unit.id, input.hotbar.flickers);
                var pack = BrainProbe.of(unit).legacy("shadow.mace",MacePack.class);
                if (pack == null || pack.snap == null) continue;
                boolean active = pack.lift.active();
                if (player.isFallFlying() || active && !player.onGround()) flew.add(unit.id);
                if (flew.contains(unit.id) && player.onGround() && !player.isFallFlying() && !active) groundedAfterFlight.putIfAbsent(unit.id, ctx.getTick());
                boolean restarted = groundedAfterFlight.containsKey(unit.id) && active && !previousActive.getOrDefault(unit.id, false);
                previousActive.put(unit.id, active);
                if (ctx.getTick() % 10 == 0 || pack.lift.state().equals("swapback") || restarted) {
                    ModLog.LOG.info("[platform-flight] name={} t={} pos={} vel={} lift={} misses={} rescue={}/{} recovery={} loadout={} combat={} ground={} glide={} boost={} look={} crouch={} chest={}",
                            player.getName().getString(), ctx.getTick(), ctx.relativeVec(player.position()), player.getDeltaMovement(), pack.lift.state(), pack.lift.failures(),
                            BrainProbe.of(unit).legacy("shadow.descend.active()",Boolean.class), BrainProbe.of(unit).legacy("shadow.descend.method()",io.github.noncontextual.playerecho.brain.skill.mobility.Descend.Method.class), pack.recovery.active(), pack.loadout.active(), pack.slot.state(), player.onGround(), player.isFallFlying(),
                            pack.snap.self.fireworkBoostLeft, input.lookBy, player.isShiftKeyDown(), player.getItemBySlot(EquipmentSlot.CHEST).getItem());
                    var s = pack.snap;
                    var nav = unit.nav();
                    int now = ctx.getLevel().getServer().getTickCount();
                    ModLog.LOG.info("[platform-restart] name={} t={} frame={} world={} groundAfterFlight={} restarted={} phase={} branch={} moveBy={} wanted={} overBridge={} hop={} goal={} leader={} route={} order={} retry={} wantsLift={} cantReturn={} pathBuilds={} noRoad={} fallback={} descendWanted={} asked={} navGoal={} routeWhy={} liftTrace={}",
                            player.getName().getString(), ctx.getTick(), s.tick, player.level().dimension().identifier(), groundedAfterFlight.get(unit.id), restarted,
                            pack.lift.state(), unit.followBranch, input.moveBy, s.lift.wanted, s.lift.overBridge, s.lift.hop, s.lift.goal, s.lift.leader, s.lift.route, unit.order(),
                            s.lift.retryAllowed, unit.command.wantsLift(), unit.command.returnTries.cantReturn(), nav.pathBuilds(now), nav.noRoad(now), nav.flightFallback(now), s.descend.wanted, nav.asked(), nav.goal(), nav.flightPlanWhy(),
                            BrainProbe.of(unit).legacy("shadow.flightIntake.liftTrace", String.class));
                }
                if (ctx.getTick() == 100 || ctx.getTick() == 400) ModLog.LOG.info("[platform-engine] {} compose={} {}",
                        player.getName().getString(), BrainProbe.of(unit).legacy("shadow.idle.composing()",Boolean.class), input.hotbar.summary());
            }
        });
        // Reuse the original strict six-unit fixture under a required test, so failure cannot be a skipped receipt.
        NavGameTests.highPlatform(ctx, 600);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_travel_arc", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void preferredOpenArc(GameTestHelper ctx) { travel(ctx, false, false); }

    @GameTest(environment = "fakesoldiers-gametest:ac_travel_fallback", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2200)
    public void noGroundRouteFallsBackToFlight(GameTestHelper ctx) { travel(ctx, true, false); }

    @GameTest(environment = "fakesoldiers-gametest:ac_travel_wind", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void windLaunchWithMaceUsesSameRoute(GameTestHelper ctx) { travel(ctx, false, true); }

    @GameTest(environment="fakesoldiers-gametest:ac_travel_restart_commander",structure="fakesoldiers-gametest:arena_open",maxTicks=1500)
    public void commanderFlightLandingThenLeaderRestart(GameTestHelper ctx){travel(ctx,false,false,"commander");}

    @GameTest(environment="fakesoldiers-gametest:ac_travel_restart_underscore",structure="fakesoldiers-gametest:arena_open",maxTicks=1500)
    public void underscoreFlightLandingThenLeaderRestart(GameTestHelper ctx){travel(ctx,false,false,"underscore");}

    /**
     * 11-07 hotbar_v2 迁移补漏（作者「那为啥喷完药没换回来？」）：同一条，出发前把 _________ 快捷栏里的推进烟花全挪进背包；跟随起飞由统一前奏当场取上来，照样飞到、降落、重启
     */
    @GameTest(environment="fakesoldiers-gametest:ac_travel_restart_underscore_pack",structure="fakesoldiers-gametest:arena_open",maxTicks=1500)
    public void underscoreFlightWithRocketsOnlyInThePackStillFlies(GameTestHelper ctx){travel(ctx,false,false,"underscore",true);}

    private static void travel(GameTestHelper ctx,boolean gap,boolean wind){travel(ctx,gap,wind,null);}
    private static void travel(GameTestHelper ctx,boolean gap,boolean wind,String restartRole){travel(ctx,gap,wind,restartRole,false);}
    private static void travel(GameTestHelper ctx, boolean gap, boolean wind,String restartRole,boolean rocketsInPack) {
        int[] phase = {0}, start = {0}, frames = {0}, stable = {0}, baseline = {0}, steep = {0}, mostSteep = {0};
        double[] top = {Double.NEGATIVE_INFINITY};
        Vec3[] previous = {null};
        boolean[] arrived = {false}, ordinaryObserved = {false};
        int[] ordinaryGlideFrames={0};
        int[] restartAt={-1},wakeAt={-1};Vec3[] restartPosition={null};BotUnit[] sameUnit={null};Object[] sameShadow={null};
        boolean[] moveOrder={false};
        boolean oldTerrain = LeaderArmy.nul().terrain;
        LeaderPanelGameTests.run(ctx, restartRole!=null ? (rocketsInPack?"gt_rs_us_pack":"gt_restart_"+restartRole) : gap ? "gt_travel_gap" : wind ? "gt_travel_wind" : "gt_travel_arc", (leader, tick) -> {
            try {
                var world = ctx.getLevel(); var server = world.getServer();
                Vec3 destination = ctx.absoluteVec(new Vec3(73.5, 1, 40.5));
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    SoldierGameTests.arena(ctx, 42);
                    if (gap) for (int x = 18; x <= 50; x++) for (int z = 0; z < 80; z++)
                        for (int y = -12; y <= 0; y++) world.setBlock(ctx.absolutePos(new BlockPos(x, y, z)), Blocks.AIR.defaultBlockState(), 3);
                    LeaderArmy.nul().terrain = false;
                    leader.teleportTo(world, destination.x, destination.y, destination.z, java.util.Set.of(), 90, 0, false);
                    ctx.assertTrue("underscore".equals(restartRole)
                            ? GtFixtures.spawn(world,ctx.absoluteVec(new Vec3(5.5,1,40.5)),-90,GtFixtures.UNDERSCORE,leader.getUUID(),false,-1)
                            : GtFixtures.troop(world, ctx.absoluteVec(new Vec3(5.5, 1, 40.5)), -90,
                            TroopFixture.COMMANDER, leader.getUUID(), false), "spawn real following unit");
                    phase[0] = 1; return false;
                }
                if (phase[0]!=3 && leader.position().distanceToSqr(destination) > .0001) leader.snapTo(destination);
                var unit = NullArmy.units().values().stream().filter(u -> leader.getUUID().equals(u.owner)).findFirst().orElse(null);
                if (unit == null) return false;
                var player = server.getPlayerList().getPlayer(unit.id);
                if(phase[0]==3) {
                    int elapsed=tick-restartAt[0];
                    leader.snapTo(destination.add(0,0,Math.min(15,elapsed*FollowCmdGameTests.WALK)));
                    var in=BotInput.of(player);var sh=BrainProbe.of(unit).legacy("shadow",Soldier.class);var order=BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class);
                    ctx.assertTrue(unit==sameUnit[0] && BrainProbe.of(unit).legacy("shadow",Soldier.class)==sameShadow[0],"restart must keep the same unit/brain instance");
                    ctx.assertTrue(player.isAlive() && previous[0].distanceTo(player.position())<6,"restart must use continuous native bot movement");
                    previous[0]=player.position();
                    moveOrder[0]|=order!=null&&order.move();
                    if(moveOrder[0]&&Math.hypot(player.getX()-restartPosition[0].x,player.getZ()-restartPosition[0].z)>=.3&&wakeAt[0]<0)wakeAt[0]=elapsed;
                    if(elapsed%5==0)SoldierGameTests.log("FLIGHT-LAND-RESTART role=%s t=%d server=%d snapshot=%s branchTick=%d held=%s starting=%s homing=%s escrow=%s order=%s pos=%s velocity=%s moveOwner=%s lookOwner=%s keys=%d,%d sustain=%s restock=%s invisibility=%s descend=%s escape=%s pearlEscape=%s loadout=%s maceSustain=%s recovery=%s lift=%s netActive=%s net=%s why=%s",
                            restartRole,elapsed,server.getTickCount(),sh.snap==null?null:sh.snap.tick,unit.followBranchTick,BrainProbe.of(unit).legacy("command.held()",Boolean.class),BrainProbe.of(unit).legacy("command.starting()",Boolean.class),BrainProbe.of(unit).legacy("command.homing()",Boolean.class),EquipmentEscrow.held(player),order,ctx.relativeVec(player.position()),player.getDeltaMovement(),in.moveBy,in.lookBy,in.forward,in.strafe,sh.sustain.active(),sh.restock.active(),sh.snap!=null&&sh.invisibility.active(sh.snap.tick),sh.descend.active(),sh.escape.busy(),sh.pearlEscape.active(),sh.mace.loadout.active(),sh.snap!=null&&sh.mace.sustain.active(sh.snap.tick),sh.mace.recovery.active(),sh.mace.lift.active(),ElytraNet.active(player),ElytraNet.describe(player),io.github.noncontextual.playerecho.brain.BrainSystem.why(unit.id));
                    if(elapsed<100)return false;
                    ctx.assertTrue(wakeAt[0]>=0,"existing100tick walk-away restart gate after actual landing: "+restartRole);
                    SoldierGameTests.log("FLIGHT-LAND-RESTART PASS role=%s wake=%d sameBrain=true",restartRole,wakeAt[0]);
                    LeaderArmy.nul().terrain=oldTerrain;return true;
                }
                if (phase[0] == 1) {
                    if(restartRole==null) {
                    player.getInventory().clearContent();
                    player.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
                    player.getInventory().setItem(2, new ItemStack(Items.ELYTRA));
                    player.getInventory().setItem(3, new ItemStack(Items.FIREWORK_ROCKET, 64));
                    if (wind) {
                        player.getInventory().setItem(0, new ItemStack(Items.MACE));
                        player.getInventory().setItem(4, new ItemStack(Items.WIND_CHARGE, 64));
                        unit.habits.profile().override("tier.windThrow", 3);
                    }
                    player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                    }
                    if (rocketsInPack) {
                        // 推进烟花全挪进背包（换到背包的空格；没空格就跟背包第一格非烟花的东西对换）
                        var inv = player.getInventory();
                        for (int h = 0; h < 9; h++) {
                            if (!ItemCaps.flightFirework(inv.getItem(h))) continue;
                            int to = -1;
                            for (int i = 9; i < 36 && to < 0; i++) if (inv.getItem(i).isEmpty()) to = i;
                            for (int i = 9; i < 36 && to < 0; i++) if (!ItemCaps.flightFirework(inv.getItem(i))) to = i;
                            ItemStack a = inv.getItem(h).copy(), b = inv.getItem(to).copy();
                            inv.setItem(h, b); inv.setItem(to, a);
                        }
                        for (int h = 0; h < 9; h++) ctx.assertTrue(!ItemCaps.flightFirework(inv.getItem(h)), "fixture: no flight rockets left on the hotbar");
                        ctx.assertTrue(inv.countItem(Items.FIREWORK_ROCKET) > 0, "fixture: rockets still carried in the pack");
                    }
                    for (String atom : new String[]{"glide", "firework", "quickSwap", "armorSwap"}) unit.habits.profile().override("tier." + atom, 3);
                    // S1 起跟随起飞是加权抽签（legacy_migration 作者裁决 3），偏好 1 在 68 格约 0.81 选飞；本组测的是飞行 / 降落 / 重启，偏好压到 1000 让抽签几乎必选飞
                    unit.habits.profile().override("travel.preferFlight", gap ? 0 : 1000);unit.habits.profile().override("route.ELYTRA", gap ? 0 : 1000);
                    // 风弹起飞：11-21 起风弹起不起只看选路 M0 是否选了风弹起跳纯滑翔（o11_decision_registry #42；原 travel.windLaunch = 1 抽签强制作废）。
                    // 本项改验「没有烟花、带风弹与鞘翅的锤兵 M0 选风弹起跳滑翔，真放了风弹」：拿掉烟花
                    if (wind) {
                        var inv = player.getInventory();
                        for (int i = 0; i < inv.getContainerSize(); i++) if (inv.getItem(i).is(Items.FIREWORK_ROCKET)) inv.setItem(i, ItemStack.EMPTY);
                    }
                    unit.habits.profile().override("idle.style", "stand");
                    baseline[0] = player.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET));
                    start[0] = tick; previous[0] = player.position(); phase[0] = 2; return false;
                }
                ctx.assertTrue(player.isAlive(), "travel must not kill its unit");
                ctx.assertTrue(previous[0].distanceTo(player.position()) < 6, "flight must use real continuous movement");
                previous[0] = player.position();
                if(!wind && restartRole==null){
                    ctx.assertTrue(!MacePack.carries(player),"ordinary travel fixture must still carry no mace anywhere in its inventory");
                    if(!BrainProbe.of(unit).legacy("shadow.observesMace()",Boolean.class))ordinaryObserved[0]=true;
                    if(ordinaryObserved[0])ctx.assertTrue(!BrainProbe.of(unit).legacy("shadow.observesMace()",Boolean.class)&&!MacePack.LIVE.containsKey(unit.id),"an ordinary wing/firework owner must not migrate into the mace column on a later snapshot");
                    if(player.isFallFlying()&&!BrainProbe.of(unit).legacy("shadow.observesMace()",Boolean.class))ordinaryGlideFrames[0]++;
                }
                double distance = Math.hypot(player.getX() - destination.x, player.getZ() - destination.z);
                top[0] = Math.max(top[0], player.getY() - destination.y);
                if (player.isFallFlying()) {
                    frames[0]++;
                    steep[0] = player.getXRot() < -70 ? steep[0] + 1 : 0;
                    mostSteep[0] = Math.max(mostSteep[0], steep[0]);
                }
                var lift = BrainProbe.of(unit).legacy("shadow.mace.lift",io.github.noncontextual.playerecho.brain.skill.mace.FollowLift.class);
                if(player.isFallFlying()&&(lift.active()||BrainProbe.of(unit).legacy("shadow.mace.recovery.owned()",Boolean.class)||BrainProbe.of(unit).legacy("shadow.mace.slot.airRunning()",Boolean.class)))
                    ctx.assertTrue(!java.util.Arrays.asList("legacyCommand","follow","moveTo","regroup").contains(BotInput.of(player).moveBy),"ground build fallback must yield actual remote flight/recovery MOVE");
                if (tick - start[0] <= 50) {
                    var in = BotInput.of(player); var snap = BrainProbe.of(unit).legacy("shadow.mace.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class);
                    var why = io.github.noncontextual.playerecho.brain.BrainSystem.why(unit.id); var report = BotInput.report(player);
                    ModLog.LOG.info("[ordinary-flight-frame] wind={} gap={} t={} server={} id={} pos={} vel={} ground={} glide={} chest={} hand={} selected={} slotBy={} frame={} moveBy={} lookBy={} net={} wanted={} airEntry={} route={} goal={} snapGround={} snapGlide={} floor={} headroom={} invBusy={} cursor={} lock={} lift={} misses={} recovery={} descend={} reportUse={} reportSelect={} reportSlot={} reportItem={} consumed={} why={}",
                            wind, gap, tick - start[0], server.getTickCount(), unit.id, ctx.relativeVec(player.position()), player.getDeltaMovement(),
                            player.onGround(), player.isFallFlying(), player.getItemBySlot(EquipmentSlot.CHEST).getItem(), player.getMainHandItem().getItem(),
                            player.getInventory().getSelectedSlot(), in.hotbar.lastBy(), in.frame(), in.moveBy, in.lookBy, in.netActive,
                            snap.lift.wanted, snap.lift.airEntry, snap.lift.route.size(), snap.lift.goal, snap.self.onGround, snap.self.gliding,
                            snap.mace.groundY, snap.mace.headroom, snap.mace.inventoryBusy, snap.inv.cursorEmpty, snap.inv.slotLock,
                            lift.state(), lift.failures(), BrainProbe.of(unit).legacy("shadow.mace.recovery.active()",Boolean.class), BrainProbe.of(unit).legacy("shadow.descend.active()",Boolean.class), report.use,
                            report.select, report.selectedSlot, report.selectedItem, report.consumed, why);
                }
                if ((tick - start[0]) % 20 == 0) ModLog.LOG.info("[travelgt] gap={} t={} pos={} dist={} vel={} pitch={} gliding={} boost={} flight={} misses={} nav={}",
                        gap, tick - start[0], ctx.relativeVec(player.position()), distance, player.getDeltaMovement(), player.getXRot(), player.isFallFlying(),
                        BrainProbe.of(unit).legacy("shadow.mace.snap.self.fireworkBoostLeft",Integer.class), lift.state(), lift.failures(), unit.nav().pathKind());
                boolean grounded = frames[0] > 10 && player.onGround() && !player.isFallFlying() && !lift.active()
                        && Math.abs(player.getY() - destination.y) < .6;
                if (grounded && distance < 7) arrived[0] = true;
                var order = BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class);
                boolean atAssignedSpot = order != null && order.dest() != null
                        && Math.hypot(player.getX() - order.dest().x(), player.getZ() - order.dest().z()) < 3;
                boolean landed = grounded && arrived[0] && (distance < 7 || atAssignedSpot);
                stable[0] = landed ? stable[0] + 1 : 0;
                if (stable[0] >= 20) {
                    int spent = player.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET)) - baseline[0];
                    ctx.assertTrue((wind ? spent == 0 : spent > 0) && mostSteep[0] < 50 && top[0] < 35,
                            "real rocket arc with bounded vertical climb: rockets=" + spent + " steepRun=" + mostSteep[0]
                                    + " maxAbove=" + top[0] + " glidingFrames=" + frames[0]);
                    if(!wind && restartRole==null)ctx.assertTrue(ordinaryObserved[0]&&ordinaryGlideFrames[0]>10,"real no-mace flight must run through the actual ordinary shared mount for more than ten native frames");
                    if (wind) ctx.assertTrue(player.getStats().getValue(Stats.ITEM_USED.get(Items.WIND_CHARGE)) > 0, "actual wind charge must launch the mace-equipped flyer");
                    ModLog.LOG.info("[travelgt] PASS gap={} ticks={} gliding={} rockets={} maxAbove={} steepRun={}", gap, tick - start[0], frames[0], spent, top[0], mostSteep[0]);
                    if(restartRole!=null) {
                        ctx.assertTrue(frames[0]>10 && !lift.active() && !ElytraNet.active(player),"setup: actual flight must land and release flight owners before restart");
                        SoldierGameTests.log("FLIGHT-LAND-RESTART setup role=%s flightFrames=%d groundedStable=%d lift=%s net=%s",restartRole,frames[0],stable[0],lift.state(),ElytraNet.describe(player));
                        sameUnit[0]=unit;sameShadow[0]=BrainProbe.of(unit).legacy("shadow",Soldier.class);restartAt[0]=tick;restartPosition[0]=player.position();phase[0]=3;return false;
                    }
                    LeaderArmy.nul().terrain = oldTerrain;
                    return true;
                }
                ctx.assertTrue(tick - start[0] < (gap ? 2000 : 1000), "flight did not arrive: " + lift.state() + " dist=" + distance + " misses=" + lift.failures());
                return false;
            } catch (RuntimeException error) { LeaderArmy.nul().terrain = oldTerrain; throw error; }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_travel_corridor", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void collisionLandingAndLowCeiling(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx, "gt_flight_probe", (leader, tick) -> {
            if (tick < 3) return false;
            SoldierGameTests.arena(ctx, 42);
            var target = ctx.absoluteVec(new Vec3(73.5, 1, 40.5));
            var destination = new io.github.noncontextual.playerecho.brain.core.Vec3(target.x, target.y, target.z);
            ctx.assertTrue(!FlightRoutes.plan(leader, destination).isEmpty(), "open corridor must be available");
            for (int x = 7; x <= 14; x++) for (int z = 7; z <= 14; z++) ctx.setBlock(new BlockPos(x, 3, z), Blocks.STONE);
            ctx.assertTrue(FlightRoutes.plan(leader, destination).isEmpty(), "low takeoff roof rejects flight");
            for (int x = 7; x <= 14; x++) for (int z = 7; z <= 14; z++) ctx.setBlock(new BlockPos(x, 3, z), Blocks.AIR);
            for (int x = 68; x <= 78; x++) for (int z = 35; z <= 46; z++) ctx.setBlock(new BlockPos(x, 0, z), Blocks.STONE_SLAB);
            var slab = FlightRoutes.plan(leader, new io.github.noncontextual.playerecho.brain.core.Vec3(target.x, target.y - .5, target.z));
            ctx.assertTrue(!slab.isEmpty() && Math.abs(slab.getLast().y() - (target.y - .5)) < .01, "landing uses actual slab collision height");
            for (int z = 15; z <= 35; z++) for (int y = 1; y <= 40; y++) ctx.setBlock(new BlockPos(38, y, z), Blocks.STONE);
            var around = FlightRoutes.plan(leader, new io.github.noncontextual.playerecho.brain.core.Vec3(target.x, target.y - .5, target.z));
            ctx.assertTrue(!around.isEmpty() && around.stream().anyMatch(p -> Math.abs(p.z() - target.z) > 10), "high obstacle requires an actually checked lateral corridor");
            var a = ctx.absoluteVec(new Vec3(20.5, 7, 30.5));
            var b = ctx.absoluteVec(new Vec3(22.5, 7, 30.5));
            ctx.setBlock(new BlockPos(21, 7, 30), Blocks.LAVA);
            ctx.assertTrue(!FlightRoutes.clear(leader, new io.github.noncontextual.playerecho.brain.core.Vec3(a.x, a.y, a.z),
                    new io.github.noncontextual.playerecho.brain.core.Vec3(b.x, b.y, b.z)), "empty collision shapes do not make lava a safe flight corridor");
            for (int x = 36; x <= 40; x++) for (int z = 36; z <= 40; z++) ctx.setBlock(new BlockPos(x, 10, z), Blocks.STONE);
            var platform = ctx.absoluteVec(new Vec3(38.5, 11, 38.5));
            var interior = LiftProbe.goal(leader, new io.github.noncontextual.playerecho.brain.core.Vec3(platform.x, platform.y, platform.z), ctx.getTick());
            ctx.assertTrue(interior != null && Math.abs(interior.x() - platform.x) < 1.5 && Math.abs(interior.z() - platform.z) < 1.5,
                    "prefer available landing margin over outer edge spacing");
            LiftProbe.release(leader.getUUID());
            for (int z = 54; z <= 56; z++) ctx.setBlock(new BlockPos(55, 10, z), Blocks.STONE);
            var narrow = ctx.absoluteVec(new Vec3(55.5, 11, 55.5));
            ctx.assertTrue(LiftProbe.goal(leader, new io.github.noncontextual.playerecho.brain.core.Vec3(narrow.x, narrow.y, narrow.z), ctx.getTick()) != null,
                    "an exposed narrow platform is a fallback, not forbidden");
            LiftProbe.release(leader.getUUID());
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_follow_wind_pearl_bank", structure = "fakesoldiers-gametest:arena_open", maxTicks = 700)
    public void followsAcrossWallWithWindThenPearl(GameTestHelper ctx) {
        class Run implements LeaderPanelGameTests.Scenario {
            boolean spawned, configured, crossing, airborneThrow, arrived, insideAtTeleport;
            PearlLanding accepted;
            double impactError = Double.NaN;
            int windAt = -1, pearlAt = -1, tpStart, windStart, pearlStart;
            double bankX;

            void fill(int x0, int y0, int z0, int x1, int y1, int z1) {
                for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++)
                    ctx.setBlock(new BlockPos(x, y, z), Blocks.OBSIDIAN);
            }

            public boolean tick(net.minecraft.server.level.ServerPlayer leader, int tick) {
                var server = ctx.getLevel().getServer();
                var start = ctx.absoluteVec(new Vec3(17.5, 10, 40.5));
                var destination = ctx.absoluteVec(new Vec3(40.5, 10, 40.5));
                if (!spawned) {
                    if (tick < 3) return false;
                    SoldierGameTests.arena(ctx, 32);
                    fill(8, 9, 33, 19, 9, 47);
                    fill(33, 9, 33, 49, 9, 47);
                    // The wall hangs in the gap. Its top cannot provide a walkable path at bank height.
                    fill(26, 10, 32, 26, 12, 48);
                    fill(10, 27, 32, 48, 27, 48);
                    leader.snapTo(destination);
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), start, -90,
                            TroopFixture.COMMANDER, leader.getUUID(), false), "spawn actual follower");
                    spawned = true;
                    bankX = ctx.absoluteVec(new Vec3(33, 10, 40)).x;
                    return false;
                }
                var unit = NullArmy.units().values().stream().filter(u -> leader.getUUID().equals(u.owner)).findFirst().orElse(null);
                var actor = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
                if (actor == null) return false;
                if (!configured) {
                    configured = true;
                    actor.getInventory().clearContent();
                    actor.getInventory().setItem(1, new ItemStack(Items.WIND_CHARGE, 3));
                    actor.getInventory().setItem(2, new ItemStack(Items.ENDER_PEARL, 3));
                    for (String atom : new String[]{"windThrow", "pearlThrow", "aim", "quickSwap"})
                        unit.habits.profile().override("tier." + atom, 3);
                    LeaderOrderGameTests.say(leader, "playerecho army order follow @all");
                    tpStart = io.github.noncontextual.playerecho.brain.perception.PearlTeleports.count(unit.id);
                    windStart = actor.getStats().getValue(Stats.ITEM_USED.get(Items.WIND_CHARGE));
                    pearlStart = actor.getStats().getValue(Stats.ITEM_USED.get(Items.ENDER_PEARL));
                }
                var lift = BrainProbe.of(unit).legacy("shadow.mace.lift", io.github.noncontextual.playerecho.brain.skill.mace.FollowLift.class);
                crossing |= lift.crossing();
                if (lift.crossing()) accepted = BrainProbe.of(unit).legacy("shadow.mace.lift.pearl.goal", PearlLanding.class);
                if ((lift.crossing() || windAt >= 0 && tick - windAt < 40) && (tick % 2 == 0 || pearlAt >= 0 && tick - pearlAt < 25)) {
                    var probe = BrainProbe.of(unit);
                    var snap = probe.legacy("shadow.mace.snap", io.github.noncontextual.playerecho.brain.core.Snapshot.class);
                    var phase = probe.legacy("shadow.mace.lift.pearl.phase", Object.class);
                    var aim = probe.legacy("shadow.mace.lift.pearl.aim", Object.class);
                    if (accepted != null && phase.toString().equals("AIM") && !snap.self.onGround
                            && snap.self.pos.y() - start.y > 3 && tick % 2 == 0) {
                        var terrain = new io.github.noncontextual.playerecho.brain.mech.PearlTerrain(() -> actor);
                        var impact = io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan.travelImpact(
                                snap.self.eye,snap.self.projectileMotion,false,snap.self.yaw,snap.self.pitch,
                                io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan.visibleEnemies(snap),terrain);
                        SoldierGameTests.log("AC-CROSS-AIM t=%d actually=%.2f/%.2f movement=%s expectedTP=%s top=%s visible=%s",
                                tick,snap.self.yaw,snap.self.pitch,snap.self.projectileMotion,
                                impact == null ? "miss" : impact.teleport().sub(accepted.feet()),
                                impact != null && impact.top(),terrain.test(snap.self.eye,accepted.feet().add(new io.github.noncontextual.playerecho.brain.core.Vec3(0,.15,0))));
                    }
                    var input = BotInput.of(actor);
                    SoldierGameTests.log("AC-FOLLOW-CROSS tick=%d phase=%s lift=%s goal=%s admitted=%s pos=%s vy=%.2f grounded=%s yaw=%.1f pitch=%.1f aimed=%s owner=%s windCd=%s slot=%d lock=%d look=%s select=%s hand=%s used=%s fall=%s impact=%d height=%.1f pearls=%d recovery=%s",
                            tick,phase,lift.state(),snap.lift.crossing,snap.lift.crossingAdmission,actor.position().subtract(start),
                            actor.getDeltaMovement().y,actor.onGround(),actor.getYRot(),actor.getXRot(),aim,snap.primary,
                            snap.self.itemCooldowns.containsKey("minecraft:wind_charge"), snap.inv.slotOf("minecraft:ender_pearl"),snap.inv.slotLock,input.lookBy,input.selectBy,input.holdBy,BotInput.report(actor).consumed,
                            snap.descend.explosionLift,snap.descend.landTicks,snap.mace.height(snap.self.pos.y()),snap.self.ownPearls,
                            probe.legacy("shadow.mace.recovery.owned()",Boolean.class));
                }
                int wind = actor.getStats().getValue(Stats.ITEM_USED.get(Items.WIND_CHARGE)) - windStart;
                int pearls = actor.getStats().getValue(Stats.ITEM_USED.get(Items.ENDER_PEARL)) - pearlStart;
                if (windAt < 0 && wind > 0) windAt = tick;
                if (crossing && accepted != null && !actor.getEnderPearls().isEmpty()) {
                    var entity = actor.getEnderPearls().iterator().next();
                    var target = new Vec3(accepted.feet().x(),accepted.feet().y(),accepted.feet().z());
                    var snap = BrainProbe.of(unit).legacy("shadow.mace.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class);
                    SoldierGameTests.log("AC-CROSS-BALL t=%d age=%d projectile=%s v=%s eye=%s shooter=%s aim=%.4f/%.4f player=%.4f/%.4f",
                            tick,entity.tickCount,entity.position().subtract(target),entity.getDeltaMovement(),snap.self.eye.sub(accepted.feet()),
                            snap.self.vel,snap.self.yaw,snap.self.pitch,actor.getYRot(),actor.getXRot());
                }
                if (pearlAt < 0 && pearls > 0) {
                    pearlAt = tick;
                    airborneThrow = !actor.onGround() && actor.getY() > start.y + 1;
                }
                boolean transported = io.github.noncontextual.playerecho.brain.perception.PearlTeleports.count(unit.id) > tpStart;
                if (transported && accepted != null && Double.isNaN(impactError)) {
                    impactError = Math.hypot(actor.getX() - accepted.feet().x(), actor.getZ() - accepted.feet().z());
                    insideAtTeleport = accepted.coversFootprint(new io.github.noncontextual.playerecho.brain.core.Vec3(actor.getX(),accepted.feet().y(),actor.getZ()));
                    SoldierGameTests.log("AC-CROSS-TP t=%d relative=%s",tick,actor.position().subtract(accepted.feet().x(),accepted.feet().y(),accepted.feet().z()));
                }
                if (!arrived && transported && insideAtTeleport && !lift.active() && lift.failures() == 0 && accepted != null
                        && accepted.coversFootprint(new io.github.noncontextual.playerecho.brain.core.Vec3(actor.getX(),actor.getY(),actor.getZ()))
                        && actor.getX() >= bankX && actor.onGround()) {
                    arrived = true;
                    leader.snapTo(ctx.absoluteVec(new Vec3(47.5, 10, 40.5)));
                }
                boolean resumed = arrived && !lift.active() && actor.getX() > bankX + 6;
                if (resumed || tick == 580) {
                    String trace = "crossing=" + crossing + " wind=" + wind + "@" + windAt + " pearl=" + pearls + "@" + pearlAt
                            + " airborne=" + airborneThrow + " tp=" + transported + " arrived=" + arrived + " resumed=" + resumed
                            + " impactError=" + impactError + " insideAtTeleport=" + insideAtTeleport + " misses=" + lift.failures() + " actual=" + actor.position() + " lift=" + lift.state() + " navSearch=" + unit.nav().searches;
                    SoldierGameTests.log("AC-FOLLOW-WIND-PEARL %s", trace);
                    // 风弹数只要求起跳那一颗在珍珠之前（≥ 1）：珍珠在飞的 ~19 tick 里兵从 6 格高落回起跳岸，落地保护（airRecovery）可能自己再用一颗风弹缓冲，
                    // 那是另一个技能的选择，不属赶路组合（11-21 o11/reds 实测 wind=2@76：第二颗在 tick ~100、airRecovery 持视角）
                    ctx.assertTrue(crossing && wind >= 1 && pearls == 1 && windAt >= 0 && pearlAt > windAt && airborneThrow
                            && transported && arrived && resumed && actor.isAlive(), trace);
                    return true;
                }
                return false;
            }
        }
        LeaderPanelGameTests.run(ctx, "gt_windpearl", new Run());
    }
}
