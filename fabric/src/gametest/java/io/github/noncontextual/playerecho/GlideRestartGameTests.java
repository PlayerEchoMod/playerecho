package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.deploy.DeploymentFixtures;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.DeploymentClaims;
import io.github.noncontextual.playerecho.deploy.GlideCall;
import io.github.noncontextual.playerecho.deploy.PearlRecord;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import java.lang.management.ManagementFactory;
import java.util.UUID;

/** Each prepare/verify pair must run in genuinely separate JVMs against the same isolated world. */
public class GlideRestartGameTests {
    private static final String KEY = "glideRestartFixture", OWNER = "gt_cr_owner";

    static void register() {
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (!(WorldState.root().get(KEY) instanceof JsonObject fixture)
                    || fixture.get("jvm").getAsLong() != ManagementFactory.getRuntimeMXBean().getStartTime()) return;
            var actor = server.getPlayerList().getPlayer(UUID.fromString(PearlRecord.text(fixture, "uuid")));
            fixture.addProperty("presentAtStop", actor != null && actor.isAlive());
            if (actor != null) {
                fixture.add("nativeItems", ItemStack.OPTIONAL_CODEC.listOf().encodeStart(Kits.ops(server), Kits.snapshotAll(actor)).getOrThrow());
                fixture.addProperty("x", actor.getX()); fixture.addProperty("y", actor.getY()); fixture.addProperty("z", actor.getZ());
                fixture.addProperty("world", actor.level().dimension().identifier().toString());
            }
            var batch = WorldState.root().getAsJsonObject(DeploymentClaims.BATCH_KEY).getAsJsonObject(PearlRecord.text(fixture, "batch"));
            fixture.addProperty("stateAtStop", PearlRecord.text(batch, "state"));
            WorldState.save(); server.getPlayerList().saveAll();
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_glide_restart_waiting", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void prepareWaiting(GameTestHelper ctx) { prepare(ctx, true); }

    @GameTest(environment = "fakesoldiers-gametest:ac_glide_restart_enroute", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void prepareEnroute(GameTestHelper ctx) { prepare(ctx, false); }

    private static void prepare(GameTestHelper ctx, boolean waiting) {
        CritFixGameTests.floor(ctx); CritFixGameTests.spawn(ctx, OWNER, new Vec3(2.5, 1, 2.5), 0);
        int[] phase = {0};
        ctx.failIfEver(() -> {
            if (phase[0] == 2) return;
            var server = ctx.getLevel().getServer(); var owner = server.getPlayerList().getPlayerByName(OWNER);
            if (owner == null || owner.tickCount < 3) return;
            if (phase[0] == 0) {
                owner.getInventory().clearContent(); owner.setItemInHand(InteractionHand.MAIN_HAND, Tokens.issue(server, LeaderArmy.nul())); LeaderArmy.nul().idlefill = false;
                ctx.assertTrue(GtFixtures.spawn(ctx.getLevel(), ctx.absoluteVec(new Vec3(18.5, 1, 20.5)), 0,
                        GtFixtures.UNDERSCORE, owner.getUUID(), false, -1), "prepare original role and native inventory");
                phase[0] = 1; return;
            }
            var unit = NullArmy.units().get(GtFixtures.UNDERSCORE.nick());
            if (unit == null) return;
            var actor = server.getPlayerList().getPlayer(unit.id);
            if (!actor.onGround()) return;
            actor.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.HEAD).set(DataComponents.CUSTOM_NAME, Component.literal("restart original helmet"));
            if (waiting) actor.openMenu(new net.minecraft.world.SimpleMenuProvider((sync, inventory, player) ->
                    net.minecraft.world.inventory.ChestMenu.oneRow(sync, inventory), Component.literal("original open container")));
            String result = GlideCall.start(owner, ContentRegistry.NULL);
            ctx.assertTrue(result.contains(waiting ? "等待换物" : "正在赶来") && GlideCall.any(), "create actual runtime recall before stopping: " + result);
            String state = waiting ? "waiting" : "enroute";
            String id = WorldState.root().getAsJsonObject(DeploymentClaims.BATCH_KEY).entrySet().stream()
                    .filter(row -> row.getValue() instanceof JsonObject record && PearlRecord.text(record, "kind").equals("glide")
                            && PearlRecord.text(record, "owner").equals(owner.getStringUUID()) && PearlRecord.text(record, "state").equals(state))
                    .findFirst().orElseThrow().getKey();
            JsonObject fixture = new JsonObject(); fixture.addProperty("jvm", ManagementFactory.getRuntimeMXBean().getStartTime());
            fixture.addProperty("name", actor.getName().getString()); fixture.addProperty("uuid", actor.getStringUUID());
            fixture.addProperty("life", unit.incarnation); fixture.addProperty("batch", id); fixture.addProperty("expectedState", state);
            WorldState.root().add(KEY, fixture); ctx.assertTrue(WorldState.save(), "persist actual unfinished recall fixture");
            server.getPlayerList().saveAll(); phase[0] = 2; ctx.succeed();
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_glide_restart_verify", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void verify(GameTestHelper ctx) {
        ctx.assertTrue(WorldState.root().get(KEY) instanceof JsonObject, "reopen the actual prepared world");
        var fixture = WorldState.root().getAsJsonObject(KEY); var server = ctx.getLevel().getServer();
        ctx.assertTrue(fixture.get("jvm").getAsLong() != ManagementFactory.getRuntimeMXBean().getStartTime(), "must use a distinct JVM");
        ctx.assertTrue(fixture.get("presentAtStop").getAsBoolean() && PearlRecord.text(fixture, "stateAtStop").equals(PearlRecord.text(fixture, "expectedState")), "the original body and unfinished state must survive until real shutdown");
        var batch = WorldState.root().getAsJsonObject(DeploymentClaims.BATCH_KEY).getAsJsonObject(PearlRecord.text(fixture, "batch"));
        ctx.assertTrue(PearlRecord.text(batch, "state").equals("interrupted"), "startup must interrupt the saved " + PearlRecord.text(fixture, "expectedState") + " task");
        var key = new DeploymentClaims.Unit(PearlRecord.text(fixture, "name"), PearlRecord.text(fixture, "life"));
        ctx.assertTrue(!DeploymentFixtures.reserved(WorldState.root(), key, Squad.COUNT), "startup must release the exact saved life claim");
        ctx.assertTrue(!GlideCall.any() && NullArmy.units().isEmpty() && ArmyFixtures.pending() == 0, "startup must not replay recall or manufacture a unit");
        var targetWorld = server.getLevel(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION,
                net.minecraft.resources.Identifier.parse(PearlRecord.text(fixture, "world"))));
        Vec3 at = new Vec3(fixture.get("x").getAsDouble(), fixture.get("y").getAsDouble(), fixture.get("z").getAsDouble());
        var chunk = new net.minecraft.world.level.ChunkPos(net.minecraft.core.BlockPos.containing(at));
        targetWorld.setChunkForced(chunk.x, chunk.z, true);
        targetWorld.setBlock(net.minecraft.core.BlockPos.containing(at).below(), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 3);
        int[] tick = {0}; boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            try {
                if (++tick[0] < 20) {
                    ctx.assertTrue(!GlideCall.any() && NullArmy.units().isEmpty() && ArmyFixtures.pending() == 0, "journal alone must never recreate the original actor"); return;
                }
                String name = PearlRecord.text(fixture, "name");
                if (tick[0] == 20) {
                    GtBots.spawn(ctx.getLevel().getServer(), name, UUID.fromString(PearlRecord.text(fixture, "uuid")), at, 0, 0, net.minecraft.resources.Identifier.parse(PearlRecord.text(fixture, "world")));
                    return;
                }
                var actor = server.getPlayerList().getPlayerByName(name);
                if (actor == null || actor.tickCount < 5) return;
                ctx.assertTrue(actor.getStringUUID().equals(PearlRecord.text(fixture, "uuid")), "load the actual original native player file");
                var expected = ItemStack.OPTIONAL_CODEC.listOf().parse(Kits.ops(server), fixture.get("nativeItems")).getOrThrow(); var actual = Kits.snapshotAll(actor);
                for (int i = 0; i < expected.size(); i++) ctx.assertTrue(ItemStack.matches(expected.get(i), actual.get(i)), "original native item/components must load exactly once in slot " + i);
                ctx.assertTrue(!GlideCall.any() && NullArmy.unitOf(actor) == null && ArmyFixtures.pending() == 0, "natural login must not resume deployment or rekit the original player");
                ctx.assertTrue(!actor.isInvulnerable() && !actor.getTags().contains(StrikeJob.DEPLOY_TAG),
                        "orphan login must release old staging protection: invulnerable=" + actor.isInvulnerable()
                                + " deploy=" + actor.getTags().contains(StrikeJob.DEPLOY_TAG));
                ctx.assertTrue(actor.level() == targetWorld && Math.hypot(actor.getX() - at.x, actor.getZ() - at.z) < .01, "login must not replay a distant entry teleport");
                ModLog.LOG.info("[glide-restart] verified state={} oldJvm={} newJvm={} nativeSlots={} claimReleased=true noReplay=true", PearlRecord.text(fixture, "expectedState"), fixture.get("jvm"), ManagementFactory.getRuntimeMXBean().getStartTime(), actual.size());
                CritFixGameTests.kill(ctx, name); targetWorld.setChunkForced(chunk.x, chunk.z, false);
                WorldState.root().remove(KEY); ctx.assertTrue(WorldState.save(), "persist retired fixture"); done[0] = true; ctx.succeed();
            } catch (RuntimeException failure) { targetWorld.setChunkForced(chunk.x, chunk.z, false); throw failure; }
        });
    }
}
