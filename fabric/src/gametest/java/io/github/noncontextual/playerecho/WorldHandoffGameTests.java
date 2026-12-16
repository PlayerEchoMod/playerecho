package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.UnitFixtures;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.deploy.DeploymentClaims;
import io.github.noncontextual.playerecho.deploy.DeploymentReservations;
import io.github.noncontextual.playerecho.deploy.GlideCall;
import io.github.noncontextual.playerecho.deploy.PearlRecord;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.SoldierHost;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.input.HostFetch;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.WorldState;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

public class WorldHandoffGameTests {
    private record Arrival(boolean grounded, boolean gliding, double distance, Vec3 position, int tick) {}
    private static String observedTask;
    private static java.util.UUID observedActor, observedLeader;
    private static Arrival arrival;

    static void register() {
        var phase = net.minecraft.resources.Identifier.fromNamespaceAndPath("playerecho", "recall_arrival_observe");
        var event = net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK;
        event.addPhaseOrdering(net.fabricmc.fabric.api.event.Event.DEFAULT_PHASE, phase);
        event.register(phase, server -> {
            if (observedTask == null || arrival != null || !(WorldState.root().get(DeploymentClaims.BATCH_KEY) instanceof com.google.gson.JsonObject batches)
                    || !(batches.get(observedTask) instanceof com.google.gson.JsonObject task) || !PearlRecord.text(task, "state").equals("complete")) return;
            var actor = server.getPlayerList().getPlayer(observedActor); var leader = server.getPlayerList().getPlayer(observedLeader);
            if (actor == null || leader == null) return;
            arrival = new Arrival(actor.onGround(), actor.isFallFlying(), actor.distanceToSqr(leader), actor.position(), server.getTickCount());
            ModLog.LOG.info("[call-arrival] {}", arrival);
        });
    }

    private static void stopObserving() { observedTask = null; observedActor = observedLeader = null; arrival = null; }

    @GameTest(environment = "fakesoldiers-gametest:ac_call_air_handoff", structure = "fakesoldiers-gametest:arena_call", maxTicks = 1800)
    public void existingFlightTransfersWorldWithoutOldPilot(GameTestHelper ctx) { activeWorldHandoff(ctx, 0); }

    @GameTest(environment = "fakesoldiers-gametest:ac_call_rescue_handoff", structure = "fakesoldiers-gametest:arena_call", maxTicks = 1800)
    public void existingRescueTransfersWorldWithoutOldInputs(GameTestHelper ctx) { activeWorldHandoff(ctx, 1); }

    @GameTest(environment = "fakesoldiers-gametest:ac_call_combat_handoff", structure = "fakesoldiers-gametest:arena_call", maxTicks = 2200)
    public void existingCombatTransfersWorldAndCanFightAgain(GameTestHelper ctx) { activeWorldHandoff(ctx, 2); }

    private static void activeWorldHandoff(GameTestHelper ctx, int mode) {
        int[] phase = {0}, started = {0}, gliding = {0}, settle = {-1};
        boolean[] localRecovery = {false};
        BotUnit[] original = {null}; SoldierHost.Soldier[] host = {null}; Object[] profile = {null};
        java.util.List<net.minecraft.world.item.ItemStack>[] inventory = new java.util.List[]{null};
        Vec3[] previous = {null}; String[] life = {null};
        net.minecraft.world.entity.monster.zombie.Husk[] enemy = {null}, nextEnemy = {null};
        var forced = new java.util.HashMap<ServerLevel, java.util.Set<ChunkPos>>();
        LeaderPanelGameTests.run(ctx, mode == 1 ? "gt_call_rescue" : mode == 2 ? "gt_call_combat" : "gt_call_air", (leader, tick) -> {
            var targetWorld = ctx.getLevel(); var server = targetWorld.getServer();
            var origin = server.getLevel(ServerLevel.NETHER);
            try {
                Vec3 sourceGoal = mode == 1 ? new Vec3(10.5, 74, 40.5) : new Vec3(73.5, 40, 40.5), destination = ctx.absoluteVec(new Vec3(73.5, 1, 40.5));
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    ctx.assertTrue(origin != null, "source dimension must exist");
                    for (int x = 0; x < 224; x++) for (int z = 0; z < 80; z++) {
                        var at = ctx.absolutePos(new BlockPos(x, 0, z)); force(forced, targetWorld, at);
                        targetWorld.setBlock(at, Blocks.STONE.defaultBlockState(), 3);
                    }
                    // A real, loaded Nether flight corridor below its logical roof.
                    for (int x = 0; x <= 80; x++) for (int z = 30; z <= 50; z++) {
                        force(forced, origin, new BlockPos(x, 39, z));
                        for (int y = 39; y <= 86; y++) origin.setBlock(new BlockPos(x, y, z),
                                y == 39 || y == 86 || z == 30 || z == 50 ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), 3);
                    }
                    if (mode == 1) for (int x = 8; x <= 13; x++) for (int z = 38; z <= 43; z++)
                        origin.setBlock(new BlockPos(x, 73, z), Blocks.STONE.defaultBlockState(), 3);
                    leader.teleportTo(origin, sourceGoal.x, sourceGoal.y, sourceGoal.z, java.util.Set.of(), 90, 0, false);
                    ctx.assertTrue(GtFixtures.spawn(origin, new Vec3(5.5, mode == 1 ? 74 : 40, 40.5), -90,
                            GtFixtures.UNDERSCORE, leader.getUUID(), false, -1), "spawn the existing native role in the source world");
                    phase[0] = 1; started[0] = tick; return false;
                }
                var unit = NullArmy.units().get(GtFixtures.UNDERSCORE.nick());
                if (unit == null) return false;
                var actor = server.getPlayerList().getPlayer(unit.id);
                ctx.assertTrue(actor != null && actor.isAlive(), "the original actor must remain alive");
                if (phase[0] < 3 && leader.distanceToSqr(sourceGoal) > .0001) leader.snapTo(sourceGoal);
                if (phase[0] == 1) {
                    ctx.assertTrue(unit.rank == NullArmy.Rank.COMMANDER
                            && unit.spec.placement().matches(GtFixtures.UNDERSCORE.row(), GtFixtures.UNDERSCORE.bot(), leader.getUUID()),
                            "handoff starts with the selected Bot in its account");
                    original[0] = unit; host[0] = BrainProbe.of(unit).legacy("shadow",SoldierHost.Soldier.class); profile[0] = unit.habits.profile(); life[0] = unit.incarnation;
                    unit.habits.profile().override("travel.windLaunch", 0);
                    if (mode == 2) unit.habits.profile().override("glideSmash.use", 1);
                    actor.getItemBySlot(EquipmentSlot.HEAD).set(DataComponents.CUSTOM_NAME, Component.literal("handoff marker"));
                    phase[0] = 2;
                }
                if (phase[0] == 2) {
                    ctx.assertTrue(tick - started[0] < 600, "source actor did not enter the actual requested controller: mode=" + mode + " state=" + BrainProbe.of(unit).legacy("shadow.mace.state()",String.class));
                    var mace = BrainProbe.of(unit).legacy("shadow.mace",MacePack.class);
                    if (mode == 1) {
                        if (!mace.recovery.active()) return false;
                    } else if (mode == 2) {
                        if (enemy[0] == null) {
                            if (!actor.isFallFlying() || !mace.lift.routing() || actor.getY() - sourceGoal.y < 5) return false;
                            enemy[0] = net.minecraft.world.entity.EntityType.HUSK.create(origin, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
                            enemy[0].snapTo(actor.getX() + 20, 40, actor.getZ(), 0, 0);
                            enemy[0].setNoAi(true); enemy[0].setPersistenceRequired();
                            enemy[0].getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(1024); enemy[0].setHealth(1024);
                            ctx.assertTrue(origin.addFreshEntity(enemy[0]), "spawn the real source-world opponent"); unit.command.hunt(enemy[0].getUUID());
                        }
                        if (!mace.slot.busy() || mace.slot.picks().getOrDefault("glideSmash", 0) == 0) return false;
                    } else if (!actor.isFallFlying() || !mace.lift.routing()) return false;
                    if (InventoryInput.inventoryBusy(actor)) return false;
                    ModLog.LOG.info("[active-world-handoff] mode={} oldState={} recovery={} look={} actions={}", mode, UnitFixtures.state(mace), mace.recovery.active(), BotInput.of(actor).frame().look(), BotInput.of(actor).frame().actions());
                    inventory[0] = Kits.snapshotAll(actor);
                    leader.teleportTo(targetWorld, destination.x, destination.y, destination.z, java.util.Set.of(), 90, 0, false);
                    if (mode == 2) {
                        var oldInput = BotInput.of(actor).frame(); var oldPosition = actor.position();
                        EntryTransportFault.rejectPlayer = actor.getUUID();
                        ctx.assertTrue(GlideCall.start(leader, ContentRegistry.NULL).contains("传送失败") && EntryTransportFault.rejectPlayer == null && !GlideCall.any(), "reject the actual transfer before recalling again");
                        ctx.assertTrue(actor.level() == origin && actor.position().equals(oldPosition) && BrainProbe.of(unit).legacy("shadow",SoldierHost.Soldier.class) == host[0]
                                && BotInput.of(actor).frame().equals(oldInput), "a rejected transfer must preserve the active source-world combat inputs and controller");
                    }
                    leader.getInventory().setItem(9, leader.getMainHandItem().copy());
                    var horn = KitFind.leaderHorn(server); leader.setItemInHand(InteractionHand.MAIN_HAND, horn);
                    ctx.assertTrue(leader.gameMode.useItem(leader, targetWorld, horn, InteractionHand.MAIN_HAND).consumesAction() && GlideCall.any(), "blow a real horn while the source pilot is active");
                    ctx.assertTrue(actor.level() == targetWorld && Math.hypot(actor.getX() - leader.getX(), actor.getZ() - leader.getZ()) >= 127.99,
                            "transfer must enter the destination at least 128 horizontal blocks away");
                    var after = Kits.snapshotAll(actor);
                    ctx.assertTrue(after.size() == inventory[0].size() && java.util.stream.IntStream.range(0, after.size()).allMatch(i -> net.minecraft.world.item.ItemStack.matches(after.get(i), inventory[0].get(i))),
                            "the transfer itself must preserve every real item and component: " + (after.size() != inventory[0].size() ? after.size() + " vs " + inventory[0].size()
                                    : java.util.stream.IntStream.range(0, after.size()).filter(i -> !net.minecraft.world.item.ItemStack.matches(after.get(i), inventory[0].get(i)))
                                    .mapToObj(i -> i + ":" + inventory[0].get(i) + "->" + after.get(i)).toList()));
                    var frame = BotInput.of(actor).frame();
                    ctx.assertTrue(frame.actions() == 0 && !frame.look() && frame.select() < 0 && !frame.useHeld() && !frame.jump()
                            && !frame.swap() && !frame.sneak() && !frame.sprint() && frame.slotLock() == 0
                            && frame.forward() == 0 && frame.strafe() == 0, "cross-world transfer must cancel old inputs before the next movement frame: " + frame);
                    previous[0] = actor.position(); phase[0] = 3; started[0] = tick; return false;
                }
                if (leader.distanceToSqr(destination) > .0001) leader.snapTo(destination);
                ctx.assertTrue(unit == original[0] && unit.habits.profile() == profile[0] && unit.incarnation.equals(life[0]), "handoff must retain the unit, proficiency and life");
                ctx.assertTrue(previous[0].distanceTo(actor.position()) < 6, "only the initial world transfer may teleport"); previous[0] = actor.position();
                if (actor.isFallFlying()) gliding[0]++;
                if (tick - started[0] >= 3) ctx.assertTrue(BrainProbe.of(unit).legacy("shadow",SoldierHost.Soldier.class) != host[0], "the old-world pilot must be replaced before continuing");
                if ((tick - started[0]) % 20 == 0) ModLog.LOG.info("[world-handoff] t={} pos={} lift={} old={} glide={} active={}", tick - started[0],
                        ctx.relativeVec(actor.position()), BrainProbe.of(unit).legacy("shadow.mace.lift.state()",String.class), BrainProbe.of(unit).legacy("shadow",SoldierHost.Soldier.class) == host[0], actor.isFallFlying(), GlideCall.any());
                if (tick - started[0] >= 3 && mode != 0) {
                    ctx.assertTrue(BrainProbe.of(unit).legacy("shadow.mace.recovery",io.github.noncontextual.playerecho.brain.skill.mace.AirRecovery.class) != host[0].mace.recovery
                            && (unit.target == null || unit.target.level() == targetWorld), "the source-world rescue/target must not survive in the new controller");
                    if (!localRecovery[0] && BrainProbe.of(unit).legacy("shadow.mace.recovery.active()",Boolean.class)) {
                        localRecovery[0] = true;
                        ModLog.LOG.info("[handoff-local-recovery] mode={} t={} pos={} velocity={} lift={} old={}", mode, tick - started[0],
                                ctx.relativeVec(actor.position()), actor.getDeltaMovement(), BrainProbe.of(unit).legacy("shadow.mace.lift.state()",String.class), BrainProbe.of(unit).legacy("shadow",SoldierHost.Soldier.class) == host[0]);
                    }
                }
                if (phase[0] == 4) {
                    if ((tick - started[0]) % 40 == 0) ModLog.LOG.info(
                            "[handoff-combat-diag] t={} actor={} enemy={} distance={} target={} hunt={} order={} state={} picks={} ground={} glide={} step={} input={}",
                            tick - started[0], ctx.relativeVec(actor.position()), ctx.relativeVec(nextEnemy[0].position()),
                            actor.distanceTo(nextEnemy[0]), unit.target == null ? null : unit.target.getUUID(), BrainProbe.of(unit).legacy("command.hunt()",java.util.UUID.class),
                            BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class), BrainProbe.of(unit).legacy("shadow.mace.state()",String.class), ((java.util.Map<String,Integer>)BrainProbe.of(unit).legacy("shadow.mace.slot.picks()",java.util.Map.class)), actor.onGround(), actor.isFallFlying(),
                            unit.nav().stepDebug(), BotInput.of(actor).frame());
                    var damage = nextEnemy[0].getLastDamageSource();
                    if (damage != null && damage.getEntity() == actor) {
                        ctx.assertTrue(((java.util.Map<String,Integer>)BrainProbe.of(unit).legacy("shadow.mace.slot.picks()",java.util.Map.class)).values().stream().mapToInt(Integer::intValue).sum() > 0, "the new-world combat controller must make an actual decision");
                        ModLog.LOG.info("[handoff-combat-resumed] damage={} picks={}", damage.getMsgId(), ((java.util.Map<String,Integer>)BrainProbe.of(unit).legacy("shadow.mace.slot.picks()",java.util.Map.class)));
                        enemy[0].discard(); nextEnemy[0].discard(); release(forced); return true;
                    }
                    ctx.assertTrue(tick - started[0] < 500, "the recalled role did not fight its new-world opponent"); return false;
                }
                if (!GlideCall.any()) {
                    // 召来在 END_SERVER_TICK 判到达（在地上、离首领 8 格内）；本回调在下一 tick 兵移动之后才跑（MinecraftServer.tickWorlds：世界 → 网络 → TestManager，
                    // END_SERVER_TICK 在其后），跑跳的兵着地那 tick 判到达、下一 tick 已起跳（0.9.0 验收 mode 2 红）。先读召来记录确认是到达不是中止，再给 40 tick 站稳
                    if (settle[0] < 0) {
                        String state = lastGlideState();
                        ctx.assertTrue("complete".equals(state) && gliding[0] > 10, "new-world pilot must really glide and arrive: call " + state + ", glide ticks " + gliding[0]);
                        settle[0] = tick;
                    }
                    if (!actor.onGround() || actor.distanceToSqr(leader) > 64) {
                        ctx.assertTrue(tick - settle[0] <= 40, "new-world pilot must really glide and settle near the leader: " + ctx.relativeVec(actor.position())
                                + " ground " + actor.onGround() + " distance " + Math.sqrt(actor.distanceToSqr(leader)));
                        return false;
                    }
                    ctx.assertTrue(actor.getItemBySlot(EquipmentSlot.HEAD).getHoverName().getString().equals("handoff marker"), "the original marked armor must remain");
                    if (mode == 2) {
                        ctx.assertTrue(enemy[0].isAlive() && enemy[0].level() == origin && BrainProbe.of(unit).legacy("command.hunt()",java.util.UUID.class).equals(enemy[0].getUUID()), "recall must preserve the permanent source command without bringing its target across worlds");
                        nextEnemy[0] = SoldierGameTests.dummy(ctx, ctx.relativeVec(new Vec3(actor.getX() + 3, actor.getY(), actor.getZ())));
                        unit.command.hunt(nextEnemy[0].getUUID()); phase[0] = 4; started[0] = tick; return false;
                    }
                    release(forced); return true;
                }
                ctx.assertTrue(tick - started[0] < 1200, "new-world flight did not finish"); return false;
            } catch (RuntimeException failure) { EntryTransportFault.rejectPlayer = null; if (enemy[0] != null) enemy[0].discard(); if (nextEnemy[0] != null) nextEnemy[0].discard(); release(forced); throw failure; }
        });
    }

    /** 最近一条召来记录的 state（WorldState 的 deploymentBatches 按插入顺序，kind = glide） */
    private static String lastGlideState() {
        String state = null;
        if (WorldState.root().get(DeploymentClaims.BATCH_KEY) instanceof com.google.gson.JsonObject batches)
            for (var row : batches.entrySet())
                if (row.getValue() instanceof com.google.gson.JsonObject r && PearlRecord.text(r, "kind").equals("glide")) state = PearlRecord.text(r, "state");
        return state;
    }

    // Native clicks require survival. Keep the command held while the body settles on the fixture floor.
    private static boolean readyForPickup(ServerPlayer actor) {
        Staging.survival(actor);
        return actor.onGround();
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_call_inventory_wait", structure = "fakesoldiers-gametest:arena_call", maxTicks = 1800)
    public void recallWaitsForNativeThreeClickSwap(GameTestHelper ctx) {
        int[] phase = {0}, started = {0}, wingSlot = {-1}; String[] id = {null};
        net.minecraft.world.item.ItemStack[] chest = {null}, wing = {null};
        var forced = new java.util.HashMap<ServerLevel, java.util.Set<ChunkPos>>();
        LeaderPanelGameTests.run(ctx, "gt_call_swap", (leader, tick) -> {
            var world = ctx.getLevel(); var server = world.getServer(); var origin = server.getLevel(ServerLevel.NETHER);
            try {
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    for (int x = 0; x < 224; x++) for (int z = 0; z < 80; z++) {
                        var at = ctx.absolutePos(new BlockPos(x, 0, z)); force(forced, world, at);
                        world.setBlock(at, Blocks.STONE.defaultBlockState(), 3);
                    }
                    for (int x = 0; x < 8; x++) for (int z = 0; z < 8; z++) {
                        force(forced, origin, new BlockPos(x, 39, z));
                        for (int y = 39; y < 44; y++) origin.setBlock(new BlockPos(x, y, z),
                                y == 39 ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), 3);
                    }
                    var goal = ctx.absoluteVec(new Vec3(73.5, 1, 40.5));
                    leader.snapTo(goal);
                    ctx.assertTrue(GtFixtures.spawn(origin, new Vec3(3.5, 40, 3.5), 0,
                            GtFixtures.UNDERSCORE, leader.getUUID(), true, -1), "spawn the original waiting role");
                    phase[0] = 1; return false;
                }
                var unit = NullArmy.units().get(GtFixtures.UNDERSCORE.nick());
                if (unit == null) return false;
                var actor = server.getPlayerList().getPlayer(unit.id);
                ctx.assertTrue(actor != null && actor.isAlive(), "the original body must remain alive");
                if (phase[0] == 1) {
                    if (!readyForPickup(actor)) return false;
                    int slot = -1;
                    for (int i = 0; i < 9; i++) if (actor.getInventory().getItem(i).is(net.minecraft.world.item.Items.ELYTRA)) slot = i;
                    ctx.assertTrue(slot >= 0, "the actual kit must supply an elytra");
                    // Use the actual client click packet path; no copied inventory is restored by the test.
                    chest[0] = actor.getItemBySlot(EquipmentSlot.CHEST).copy();
                    wing[0] = actor.getInventory().getItem(slot).copy();
                    wingSlot[0] = slot;
                    io.github.noncontextual.playerecho.brain.mech.ClientInventory.click(actor, 36 + slot, 0, net.minecraft.world.inventory.ClickType.PICKUP);
                    ctx.assertTrue(net.minecraft.world.item.ItemStack.matches(actor.containerMenu.getCarried(), wing[0]), "first native pickup must hold the original wing");
                    LeaderPanelGameTests.rejectWorldWrites(ctx, () -> ctx.assertTrue(GlideCall.start(leader, ContentRegistry.NULL).contains("保存失败"), "waiting submission must persist before acceptance"));
                    ctx.assertTrue(!GlideCall.any() && actor.level() == origin && BrainProbe.of(unit).legacy("command.held()",Boolean.class), "failed save must leave the original task and body unchanged");
                    leader.getInventory().setItem(9, leader.getMainHandItem().copy());
                    var horn = KitFind.leaderHorn(server); leader.setItemInHand(InteractionHand.MAIN_HAND, horn);
                    ctx.assertTrue(leader.gameMode.useItem(leader, world, horn, InteractionHand.MAIN_HAND).consumesAction() && GlideCall.any(), "actual horn must accept a busy actor");
                    var batches = WorldState.root().getAsJsonObject(DeploymentClaims.BATCH_KEY);
                    id[0] = batches.entrySet().stream().filter(row -> row.getValue() instanceof com.google.gson.JsonObject record
                            && PearlRecord.text(record, "kind").equals("glide") && PearlRecord.text(record, "state").equals("waiting")).findFirst().orElseThrow().getKey();
                    started[0] = tick; phase[0] = 2; return false;
                }
                if (phase[0] == 2 || phase[0] == 3) {
                    ctx.assertTrue(actor.level() == origin && BrainProbe.of(unit).legacy("command.held()",Boolean.class) && GlideCall.caller(unit, actor) == null,
                            "waiting must not transfer, release hold or override the original command");
                    var expected = phase[0] == 2 ? wing[0] : chest[0];
                    ctx.assertTrue(net.minecraft.world.item.ItemStack.matches(actor.containerMenu.getCarried(), expected), "waiting must not close or discard the real cursor");
                    var record = WorldState.root().getAsJsonObject(DeploymentClaims.BATCH_KEY).getAsJsonObject(id[0]);
                    ctx.assertTrue(PearlRecord.text(record, "state").equals("waiting") && DeploymentReservations.reserved(GtFixtures.UNDERSCORE.nick()), "waiting must retain the original life claim");
                    int count = WorldState.root().getAsJsonObject(DeploymentClaims.BATCH_KEY).size();
                    ctx.assertTrue(GlideCall.start(leader, ContentRegistry.NULL).contains("正在赶来") && WorldState.root().getAsJsonObject(DeploymentClaims.BATCH_KEY).size() == count,
                            "repeated recall must reuse the waiting task");
                    if (tick - started[0] < (phase[0] == 2 ? 30 : 5)) return false;
                    int slot = wingSlot[0];
                    io.github.noncontextual.playerecho.brain.mech.ClientInventory.click(actor, phase[0] == 2 ? 6 : 36 + slot, 0, net.minecraft.world.inventory.ClickType.PICKUP);
                    started[0] = tick; phase[0]++; return false;
                }
                if (phase[0] == 4) {
                    if (actor.level() == origin) {
                        ctx.assertTrue(tick - started[0] < 10, "safe inventory gap must launch promptly"); return false;
                    }
                    ctx.assertTrue(actor.containerMenu.getCarried().isEmpty() && !BrainProbe.of(unit).legacy("command.held()",Boolean.class), "only completed swap may release the actor");
                    ctx.assertTrue(GlideCall.airEntry(unit, server.getTickCount()), "entry grace must start at the actual transfer after more than 20 waiting ticks");
                    ctx.assertTrue(net.minecraft.world.item.ItemStack.matches(actor.getItemBySlot(EquipmentSlot.CHEST), wing[0]), "original native swap must finish before transfer");
                    ctx.assertTrue(Math.hypot(actor.getX() - leader.getX(), actor.getZ() - leader.getZ()) >= 127.99, "queued transfer must still enter at least 128 blocks away");
                    phase[0] = 5; started[0] = tick;
                }
                if (!GlideCall.any()) {
                    ctx.assertTrue(actor.onGround() && actor.distanceToSqr(leader) <= 64, "queued recall must actually arrive");
                    long armor = Kits.snapshotAll(actor).stream().filter(stack -> net.minecraft.world.item.ItemStack.matches(stack, chest[0])).count();
                    ctx.assertTrue(armor == 1, "the original swapped chestplate must survive exactly once");
                    release(forced); return true;
                }
                ctx.assertTrue(tick - started[0] < 1200, "queued recall did not finish"); return false;
            } catch (RuntimeException failure) { release(forced); throw failure; }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_call_wait_authority", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void lostAuthorityCancelsWaitingWithoutTouchingCursor(GameTestHelper ctx) {
        int[] phase = {0}; Vec3[] at = {null}; net.minecraft.world.item.ItemStack[] cursor = {null};
        String[] id = {null};
        LeaderPanelGameTests.run(ctx, "gt_call_wait_auth", (leader, tick) -> {
            var world = ctx.getLevel(); var server = world.getServer();
            if (phase[0] == 0) {
                if (tick < 3) return false;
                ctx.assertTrue(GtFixtures.spawn(world, ctx.absoluteVec(new Vec3(18.5, 1, 20.5)), 0,
                        GtFixtures.UNDERSCORE, leader.getUUID(), true, -1), "prepare existing held role");
                phase[0] = 1; return false;
            }
            var unit = NullArmy.units().get(GtFixtures.UNDERSCORE.nick());
            if (unit == null) return false;
            var actor = server.getPlayerList().getPlayer(unit.id);
            if (phase[0] == 1) {
                if (!readyForPickup(actor)) return false;
                io.github.noncontextual.playerecho.brain.mech.ClientInventory.click(actor, 6, 0, net.minecraft.world.inventory.ClickType.PICKUP);
                cursor[0] = actor.containerMenu.getCarried().copy(); at[0] = actor.position();
                ctx.assertTrue(!cursor[0].isEmpty() && GlideCall.start(leader, ContentRegistry.NULL).contains("等待换物"), "accept the original chestplate transaction");
                id[0] = WorldState.root().getAsJsonObject(DeploymentClaims.BATCH_KEY).entrySet().stream()
                        .filter(row -> row.getValue() instanceof com.google.gson.JsonObject record && PearlRecord.text(record, "kind").equals("glide")
                                && PearlRecord.text(record, "owner").equals(leader.getStringUUID()) && PearlRecord.text(record, "state").equals("waiting"))
                        .findFirst().orElseThrow().getKey();
                phase[0] = 2; return false;
            }
            if (phase[0] == 2) {
                ctx.assertTrue(GlideCall.any(), "waiting must remain live before authority changes");
                leader.getInventory().clearContent(); phase[0] = 3; return false;
            }
            if (phase[0] == 3) {
                // 没有在线首领不满 600 tick：召来只是暂停（design/army_model.md S3.6）；把「最后一次有首领」拨到 600 tick 之前，之后才中断
                ctx.assertTrue(GlideCall.any(), "a call whose leader just lost the token is paused, not cancelled");
                LeaderArmy.nul().lastHeld -= LeaderArmy.GRACE; phase[0] = 4; return false;
            }
            if (GlideCall.any()) return false;
            ctx.assertTrue(actor.position().distanceToSqr(at[0]) < .001, "cancellation must not move the grounded body: " + at[0] + " -> " + actor.position());
            ctx.assertTrue(BrainProbe.of(unit).legacy("command.held()",Boolean.class), "cancellation must not release the original task");
            ctx.assertTrue(net.minecraft.world.item.ItemStack.matches(actor.containerMenu.getCarried(), cursor[0]), "cancellation must preserve the real cursor item");
            ctx.assertTrue(!DeploymentReservations.reserved(GtFixtures.UNDERSCORE.nick()), "interruption must release the life claim");
            ctx.assertTrue(PearlRecord.text(WorldState.root().getAsJsonObject(DeploymentClaims.BATCH_KEY).getAsJsonObject(id[0]), "state")
                    .equals("interrupted"), "the original waiting journal must be terminal after losing authority");
            io.github.noncontextual.playerecho.brain.mech.ClientInventory.click(actor, 6, 0, net.minecraft.world.inventory.ClickType.PICKUP);
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_call_wait_save", structure = "fakesoldiers-gametest:arena_call", maxTicks = 300)
    public void waitingPromotionSaveFailureLeavesOriginalBody(GameTestHelper ctx) { waitingFailure(ctx, true); }

    @GameTest(environment = "fakesoldiers-gametest:ac_call_wait_transfer", structure = "fakesoldiers-gametest:arena_call", maxTicks = 300)
    public void waitingTransferRejectionLeavesOriginalBody(GameTestHelper ctx) { waitingFailure(ctx, false); }

    private static void waitingFailure(GameTestHelper ctx, boolean saveFailure) {
        int[] phase = {0}, started = {0}; String[] id = {null}; Vec3[] at = {null}; Object[] host = {null};
        java.util.List<net.minecraft.world.item.ItemStack>[] before = new java.util.List[]{null};
        var forced = new java.util.HashMap<ServerLevel, java.util.Set<ChunkPos>>();
        LeaderPanelGameTests.run(ctx, saveFailure ? "gt_call_wait_save" : "gt_call_wait_xfer", (leader, tick) -> {
            var world = ctx.getLevel(); var server = world.getServer(); var origin = server.getLevel(ServerLevel.NETHER);
            try {
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    for (int x = 0; x < 224; x++) for (int z = 0; z < 80; z++) {
                        var block = ctx.absolutePos(new BlockPos(x, 0, z)); force(forced, world, block);
                        world.setBlock(block, Blocks.STONE.defaultBlockState(), 3);
                    }
                    for (int x = 0; x < 8; x++) for (int z = 0; z < 8; z++) {
                        force(forced, origin, new BlockPos(x, 39, z));
                        for (int y = 39; y < 44; y++) origin.setBlock(new BlockPos(x, y, z), y == 39 ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), 3);
                    }
                    leader.snapTo(ctx.absoluteVec(new Vec3(73.5, 1, 40.5)));
                    ctx.assertTrue(GtFixtures.spawn(origin, new Vec3(3.5, 40, 3.5), 0,
                            GtFixtures.UNDERSCORE, leader.getUUID(), true, -1), "prepare the original cross-world body");
                    phase[0] = 1; return false;
                }
                var unit = NullArmy.units().get(GtFixtures.UNDERSCORE.nick());
                if (unit == null) return false;
                var actor = server.getPlayerList().getPlayer(unit.id);
                if (phase[0] == 1) {
                    if (!readyForPickup(actor)) return false;
                    actor.getItemBySlot(EquipmentSlot.CHEST).set(DataComponents.CUSTOM_NAME, Component.literal("recall failure original"));
                    before[0] = Kits.snapshotAll(actor); at[0] = actor.position(); host[0] = BrainProbe.of(unit).legacy("shadow",SoldierHost.Soldier.class);
                    io.github.noncontextual.playerecho.brain.mech.ClientInventory.click(actor, 6, 0, net.minecraft.world.inventory.ClickType.PICKUP);
                    ctx.assertTrue(GlideCall.start(leader, ContentRegistry.NULL).contains("等待换物"), "accept the actual cursor transaction before failure");
                    id[0] = WorldState.root().getAsJsonObject(DeploymentClaims.BATCH_KEY).entrySet().stream()
                            .filter(row -> row.getValue() instanceof com.google.gson.JsonObject record && PearlRecord.text(record, "kind").equals("glide")
                                    && PearlRecord.text(record, "owner").equals(leader.getStringUUID()) && PearlRecord.text(record, "state").equals("waiting"))
                            .findFirst().orElseThrow().getKey();
                    phase[0] = 2; return false;
                }
                if (phase[0] == 2) {
                    ctx.assertTrue(GlideCall.any() && !actor.containerMenu.getCarried().isEmpty(), "waiting must preserve the native pickup");
                    if (saveFailure) GlideSaveFault.arm(id[0]); else EntryTransportFault.rejectPlayer = actor.getUUID();
                    io.github.noncontextual.playerecho.brain.mech.ClientInventory.click(actor, 6, 0, net.minecraft.world.inventory.ClickType.PICKUP);
                    phase[0] = 3; started[0] = tick; return false;
                }
                if (GlideCall.any()) { ctx.assertTrue(tick - started[0] < 10, "failed promotion must terminate"); return false; }
                ctx.assertTrue(saveFailure ? GlideSaveFault.rejected : EntryTransportFault.rejectPlayer == null, "the exact promotion fault must have fired");
                ctx.assertTrue(actor.level() == origin && actor.position().distanceToSqr(at[0]) < .001
                        && BrainProbe.of(unit).legacy("command.held()",Boolean.class) && BrainProbe.of(unit).legacy("shadow",SoldierHost.Soldier.class) == host[0], "failure must not transfer, release or replace the original body/controller");
                var after = Kits.snapshotAll(actor);
                for (int i = 0; i < after.size(); i++) ctx.assertTrue(net.minecraft.world.item.ItemStack.matches(before[0].get(i), after.get(i)), "failure must preserve native item/components in slot " + i);
                ctx.assertTrue(actor.containerMenu.getCarried().isEmpty() && !DeploymentReservations.reserved(GtFixtures.UNDERSCORE.nick()), "finished transaction must stay finished and the failed recall must release its claim");
                var saved = com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve(WorldState.FILE))).getAsJsonObject();
                ctx.assertTrue(PearlRecord.text(saved.getAsJsonObject(DeploymentClaims.BATCH_KEY).getAsJsonObject(id[0]), "state").equals("failed"), "terminal failure must actually persist");
                GlideSaveFault.clear(); EntryTransportFault.rejectPlayer = null; release(forced); return true;
            } catch (java.io.IOException failure) { GlideSaveFault.clear(); EntryTransportFault.rejectPlayer = null; release(forced); throw new java.io.UncheckedIOException(failure); }
            catch (RuntimeException failure) { GlideSaveFault.clear(); EntryTransportFault.rejectPlayer = null; release(forced); throw failure; }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_staging_recovery_guards", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void orphanRecoveryPreservesManagedAndUnmarkedProtection(GameTestHelper ctx) {
        int[] phase = {0};
        LeaderPanelGameTests.run(ctx, "gt_stage_guards", (leader, tick) -> {
            if (phase[0] == 0) {
                if (tick < 3) return false;
                leader.setInvulnerable(true); Staging.recover(leader);
                ctx.assertTrue(leader.isInvulnerable(), "an unmarked player must retain unrelated invulnerability");
                var original = leader.getMainHandItem(); Staging.hold(leader);
                EquipmentEscrow.hide(leader, "guard-fixture", java.util.UUID.randomUUID().toString());
                var escrow = EquipmentEscrow.data(leader); Staging.recover(leader);
                ctx.assertTrue(leader.isInvulnerable() && leader.getTags().contains(StrikeJob.DEPLOY_TAG)
                        && EquipmentEscrow.data(leader) == escrow, "active native escrow must keep its protection and actual item ownership");
                ctx.assertTrue(EquipmentEscrow.restore(leader) && leader.getMainHandItem() == original, "the same native stack must restore exactly once");
                Staging.recover(leader);
                ctx.assertTrue(!leader.isInvulnerable() && !leader.getTags().contains(StrikeJob.DEPLOY_TAG)
                        && leader.getMainHandItem() == original, "only orphan protection may clear, without editing inventory");
                ctx.assertTrue(GtFixtures.spawn(ctx.getLevel(),
                        ctx.absoluteVec(new Vec3(18.5, 1, 20.5)), 0, GtFixtures.UNDERSCORE, leader.getUUID(), true, -1), "prepare a genuinely managed staged role");
                phase[0] = 1; return false;
            }
            var unit = NullArmy.units().get(GtFixtures.UNDERSCORE.nick()); if (unit == null) return false;
            var actor = ctx.getLevel().getServer().getPlayerList().getPlayer(unit.id); Staging.recover(actor);
            ctx.assertTrue(BrainProbe.of(unit).legacy("command.held()",Boolean.class) && actor.isInvulnerable() && actor.getTags().contains(StrikeJob.DEPLOY_TAG), "an active staged life must keep its protection");
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_call_backpack_wait", structure = "fakesoldiers-gametest:arena_call", maxTicks = 1800)
    public void autonomousRocketRestockFinishesBeforeWorldTransfer(GameTestHelper ctx) {
        int[] phase = {0}, started = {0}, rockets = {0}, used = {0}, gliding = {0}; long[] opened = {-1};
        boolean[] screenSeen = {false}; BotUnit[] original = {null}; String[] life = {null}; Vec3[] previous = {null};
        var forced = new java.util.HashMap<ServerLevel, java.util.Set<ChunkPos>>();
        LeaderPanelGameTests.run(ctx, "gt_call_pack", (leader, tick) -> {
            var world = ctx.getLevel(); var server = world.getServer(); var origin = server.getLevel(ServerLevel.NETHER);
            try {
                var goal = ctx.absoluteVec(new Vec3(73.5, 1, 40.5));
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    // C14
                    if (Boolean.getBoolean("playerecho.debug")) InputSession.debug = true;
                    stopObserving();
                    for (int x = 0; x < 224; x++) for (int z = 0; z < 80; z++) {
                        var at = ctx.absolutePos(new BlockPos(x, 0, z)); force(forced, world, at); world.setBlock(at, Blocks.STONE.defaultBlockState(), 3);
                    }
                    for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) {
                        force(forced, origin, new BlockPos(x, 39, z));
                        for (int y = 39; y < 45; y++) origin.setBlock(new BlockPos(x, y, z), y == 39 ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), 3);
                    }
                    leader.teleportTo(origin, 8.5, 40, 8.5, java.util.Set.of(), 0, 0, false);
                    // OR1126 #89
                    var stay = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "order", "hold", "3.5", "40", "3.5").at("0p"));
                    ctx.assertTrue(stay.ok(), "hold the role where it spawns: " + stay.text());
                    ctx.assertTrue(GtFixtures.spawn(origin, new Vec3(3.5, 40, 3.5), 0,
                            GtFixtures.UNDERSCORE, leader.getUUID(), false, -1), "spawn an active existing role, not a held test puppet");
                    phase[0] = 1; return false;
                }
                var unit = NullArmy.units().get(GtFixtures.UNDERSCORE.nick()); if (unit == null) return false;
                var actor = server.getPlayerList().getPlayer(unit.id); var bag = HostFetch.of(actor);
                // v3_contracts §9 R2-2：快捷栏消耗品补货只归兵自己的背包整理技能（Loadout），这里观察它的那一笔背包事务
                if (unit.shadow == null) return false;
                var loadout = unit.shadow.mace.loadout;
                if (phase[0] == 1) {
                    if (!actor.onGround()) return false;
                    unit.habits.profile().override("travel.windLaunch", 0);
                    // 本测试验"事务进行中来了号角召回要等它做完"：S2-6 起档 3 背包事务 1 tick 做完、测试看不到进行中，按低档节奏（每步隔 3 tick）留出窗口
                    BotInput.of(actor).stepGapForTests = 3;
                    original[0] = unit; life[0] = unit.incarnation;
                    var inventory = actor.getInventory(); int moved = 0;
                    // Fixture placement only: exchange original stacks, without creating any rocket or driving the transaction.
                    for (int hot = 0; hot < 9; hot++) if (inventory.getItem(hot).is(net.minecraft.world.item.Items.FIREWORK_ROCKET)) {
                        int destination = -1;
                        for (int slot = 9; slot < 36 && destination < 0; slot++) if (!inventory.getItem(slot).is(net.minecraft.world.item.Items.FIREWORK_ROCKET)) destination = slot;
                        ctx.assertTrue(destination >= 0, "the original inventory needs a non-rocket exchange slot");
                        var stack = inventory.getItem(hot); inventory.setItem(hot, inventory.getItem(destination)); inventory.setItem(destination, stack); moved++;
                    }
                    ctx.assertTrue(moved > 0 && BotInput.hotbar(actor, ItemCaps::firework) < 0, "only the soldier's own inventory transaction may provide the missing hotbar rockets");
                    rockets[0] = Kits.snapshotAll(actor).stream().filter(stack -> stack.is(net.minecraft.world.item.Items.FIREWORK_ROCKET)).mapToInt(net.minecraft.world.item.ItemStack::getCount).sum();
                    used[0] = actor.getStats().getValue(net.minecraft.stats.Stats.ITEM_USED.get(net.minecraft.world.item.Items.FIREWORK_ROCKET));
                    ModLog.LOG.info("[call-backpack-setup] now={} opened={} swapped={} {}", server.getTickCount(), bag.openedAt, bag.swappedAt, bag.debug());
                    started[0] = tick; phase[0] = 2; return false;
                }
                if (phase[0] == 2) {
                    ctx.assertTrue(tick - started[0] < 100, "the soldier's own loadout did not start its rocket restock: active=" + loadout.active() + " " + bag.debug());
                    if (!loadout.active() || !InventoryInput.inventoryBusy(actor)) return false;
                    ModLog.LOG.info("[call-backpack-request] now={} loadout={} screen={} {}", server.getTickCount(), loadout.active(), InventoryInput.inventoryOpen(actor), bag.debug());
                    opened[0] = tick; screenSeen[0] = InventoryInput.inventoryOpen(actor);
                    leader.teleportTo(world, goal.x, goal.y, goal.z, java.util.Set.of(), 90, 0, false);
                    double tier = unit.habits.profile().num("tier.glide", 0); unit.habits.profile().override("tier.glide", 0);
                    ctx.assertTrue(GlideCall.start(leader, ContentRegistry.NULL).contains("需要可用鞘翅") && !GlideCall.any(), "a known untrained role must reject even while its inventory is busy");
                    unit.habits.profile().override("tier.glide", tier); MessageLog.track(leader.getName().getString());
                    leader.getInventory().setItem(9, leader.getMainHandItem().copy());
                    var horn = KitFind.leaderHorn(server); leader.setItemInHand(InteractionHand.MAIN_HAND, horn);
                    ctx.assertTrue(leader.gameMode.useItem(leader, world, horn, InteractionHand.MAIN_HAND).consumesAction() && GlideCall.any(), "a real horn must accept the autonomous inventory transaction");
                    ctx.assertTrue(actor.level() == origin && GlideCall.caller(unit, actor) == null && !BrainProbe.of(unit).legacy("command.held()",Boolean.class), "waiting must preserve the active original task instead of freezing it");
                    observedActor = actor.getUUID(); observedLeader = leader.getUUID();
                    observedTask = WorldState.root().getAsJsonObject(DeploymentClaims.BATCH_KEY).entrySet().stream()
                            .filter(row -> row.getValue() instanceof com.google.gson.JsonObject record && PearlRecord.text(record, "kind").equals("glide")
                                    && PearlRecord.text(record, "owner").equals(leader.getStringUUID()) && PearlRecord.text(record, "state").equals("waiting"))
                            .findFirst().orElseThrow().getKey();
                    phase[0] = 3; started[0] = tick; return false;
                }
                if (phase[0] == 3) {
                    screenSeen[0] |= InventoryInput.inventoryOpen(actor);
                    if (actor.level() == origin) {
                        var view = new io.github.noncontextual.playerecho.brain.core.MaceView();
                        new io.github.noncontextual.playerecho.brain.mech.MaceProbe().fill(view, actor, actor.getMainHandItem(), false);
                        ModLog.LOG.info("[call-backpack-wait] t={} live={} {} opened={} swapped={} screen={} busy={} hot={} pos={} state={} loadout={} cursor={}",
                                tick - started[0], GlideCall.any(), bag.debug(), bag.openedAt, bag.swappedAt, InventoryInput.inventoryOpen(actor), InventoryInput.inventoryBusy(actor),
                                BotInput.hotbar(actor, ItemCaps::firework), actor.position(), BrainProbe.of(unit).legacy("shadow.mace.state()",String.class), BrainProbe.of(unit).legacy("shadow.mace.loadout.active()",Boolean.class), actor.containerMenu.getCarried());
                        ctx.assertTrue(GlideCall.any() && tick - started[0] < 100 && !BrainProbe.of(unit).legacy("command.held()",Boolean.class), "autonomous swap must finish without a test click or a hold: "
                                + bag.debug() + " opened=" + bag.openedAt + " swapped=" + bag.swappedAt + " screen=" + InventoryInput.inventoryOpen(actor) + " live=" + GlideCall.any() + " wingHot=" + view.elytraHotbar + " wingInv=" + view.elytraInv
                                + " wingUsable=" + view.elytraUsable + " fireworks=" + view.fireworks + " messages=" + MessageLog.MSGS.stream().map(MessageLog.Msg::text).toList()); return false;
                    }
                    ctx.assertTrue(screenSeen[0] && !loadout.active() && !InventoryInput.inventoryBusy(actor), "the soldier's own inventory transaction (loadout) must open, move the rockets and close before the transfer");
                    ctx.assertTrue(BotInput.hotbar(actor, ItemCaps::firework) >= 0, "original native rockets must now be available in the hotbar");
                    ctx.assertTrue(BotInput.hotbar(actor, stack -> stack.is(net.minecraft.tags.ItemTags.SPEARS)) >= 0, "weapon preparation must still finish with the original spear available");
                    ctx.assertTrue(Math.hypot(actor.getX() - leader.getX(), actor.getZ() - leader.getZ()) >= 127.99, "deferred cross-world entry must retain its 128-block distance");
                    previous[0] = actor.position(); phase[0] = 4; started[0] = tick; return false;
                }
                if (leader.distanceToSqr(goal) > .0001) leader.snapTo(goal);
                ctx.assertTrue(unit == original[0] && unit.incarnation.equals(life[0]), "the autonomous transaction must retain the same unit and life");
                ctx.assertTrue(previous[0].distanceTo(actor.position()) < 6, "only initial cross-world entry may teleport"); previous[0] = actor.position();
                if (actor.isFallFlying()) gliding[0]++;
                if (!GlideCall.any()) {
                    int spent = actor.getStats().getValue(net.minecraft.stats.Stats.ITEM_USED.get(net.minecraft.world.item.Items.FIREWORK_ROCKET)) - used[0];
                    int remaining = Kits.snapshotAll(actor).stream().filter(stack -> stack.is(net.minecraft.world.item.Items.FIREWORK_ROCKET)).mapToInt(net.minecraft.world.item.ItemStack::getCount).sum();
                    ModLog.LOG.info("[call-arrival-observed] completion={} laterGround={} laterDistance={} laterPosition={} glidingFrames={} spent={}",
                            arrival, actor.onGround(), actor.distanceToSqr(leader), actor.position(), gliding[0], spent);
                    ctx.assertTrue(arrival != null && arrival.grounded() && !arrival.gliding() && arrival.distance() <= 64 && gliding[0] > 10 && spent > 0,
                            "the autonomous restock must lead to actual rocket flight and grounded arrival: " + arrival + " frames=" + gliding[0] + " spent=" + spent);
                    ctx.assertTrue(remaining == rockets[0] - spent, "native restock and flight must conserve original rockets except actual vanilla use");
                    ModLog.LOG.info("[call-backpack] opened={} swapped={} nativeScreen={} initialRockets={} spent={} remaining={} glidingFrames={}", opened[0], bag.swappedAt, screenSeen[0], rockets[0], spent, remaining, gliding[0]);
                    MessageLog.stop(); stopObserving(); release(forced); return true;
                }
                ctx.assertTrue(tick - started[0] < 1200, "restocked actor did not finish recall"); return false;
            } catch (RuntimeException failure) { MessageLog.stop(); stopObserving(); release(forced); throw failure; }
        });
    }

    private static void force(java.util.Map<ServerLevel, java.util.Set<ChunkPos>> forced, ServerLevel world, BlockPos at) {
        var chunk = new ChunkPos(at);
        if (forced.computeIfAbsent(world, key -> new java.util.HashSet<>()).add(chunk)) world.setChunkForced(chunk.x, chunk.z, true);
        world.getChunk(at);
    }

    private static void release(java.util.Map<ServerLevel, java.util.Set<ChunkPos>> forced) {
        forced.forEach((world, chunks) -> chunks.forEach(chunk -> world.setChunkForced(chunk.x, chunk.z, false)));
    }
}
