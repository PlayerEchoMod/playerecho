package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.deploy.DeploymentFixtures;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.army.HornControl;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.deploy.DeploymentClaims;
import io.github.noncontextual.playerecho.deploy.PearlRecord;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Real Carpet damage/disconnect/relogin; no unit registration, Kit issuance or test-driven bot movement after deployment. */
public class StealthApproachLifecycleGameTests {
    private static final String TARGET = "gt_st_l_target";

    private static final class Fixture {
        int phase;
        String name, life, batch;
        UUID actor;
        Vec3 landing, deathAt;
        List<EquipmentEscrow.Entry> originals;
        ServerPlayer oldBody;
        ItemStack foreign;
        int foreignSlot = -1;
    }

    private static void spawn(GameTestHelper ctx, ServerPlayer owner) {
        var server = ctx.getLevel().getServer();
        ctx.assertTrue(Staging.platform(owner) == null && GtFixtures.troop(GtStaging.world(owner), GtStaging.cell(owner), 0, TroopFixture.SOLDIER, owner.getUUID(), true, 4), "real staged life");
        CritFixGameTests.spawn(ctx, TARGET, new Vec3(10.5, 1, 5.5), 0);
    }

    private static JsonObject batch(Fixture f) {
        return WorldState.root().getAsJsonObject(DeploymentClaims.BATCH_KEY).getAsJsonObject(f.batch);
    }

    private static JsonObject member(Fixture f) { return PearlRecord.members(batch(f)).getFirst(); }

    private static boolean claimed(Fixture f) {
        // The exact old life matters: reserved(name) would trivially return false after the runtime unit is gone.
        return DeploymentFixtures.reserved(WorldState.root(), new DeploymentClaims.Unit(f.name.toLowerCase(java.util.Locale.ROOT), f.life), Squad.COUNT);
    }

    private static int inBody(ServerPlayer body, ItemStack original) {
        if (body == null) return 0;
        int count = Kits.snapshotAll(body).stream().filter(s -> ItemStack.isSameItemSameComponents(s, original)).mapToInt(ItemStack::getCount).sum();
        var data = EquipmentEscrow.data(body);
        if (data != null) count += data.items().stream().map(EquipmentEscrow.Entry::stack)
                .filter(s -> ItemStack.isSameItemSameComponents(s, original)).mapToInt(ItemStack::getCount).sum();
        for (var recovery : EquipmentEscrow.recovery(body)) count += recovery.gear().items().stream().map(EquipmentEscrow.Entry::stack)
                .filter(s -> ItemStack.isSameItemSameComponents(s, original)).mapToInt(ItemStack::getCount).sum();
        return count;
    }

    private static int drops(GameTestHelper ctx, Fixture f, ItemStack original) {
        if (f.deathAt == null) return 0;
        return ctx.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(f.deathAt, f.deathAt).inflate(8),
                item -> ItemStack.isSameItemSameComponents(item.getItem(), original)).stream().mapToInt(item -> item.getItem().getCount()).sum();
    }

    private static void conserved(GameTestHelper ctx, Fixture f, ServerPlayer current) {
        for (var original : f.originals) ctx.assertTrue(inBody(current, original.stack()) + drops(ctx, f, original.stack()) == original.stack().getCount(),
                "one physical owner across native inventory/escrow/recovery/world drops for original slot " + original.slot());
    }

    private static boolean noColdFollow(UUID actor) {
        try {
            var cache = StealthDeployment.class.getDeclaredField("FOLLOW"); cache.setAccessible(true);
            ((java.util.Map<?, ?>) cache.get(null)).clear();
            var root = StealthDeployment.class.getDeclaredField("followEpoch"); root.setAccessible(true); root.setInt(null, -1);
            var reindex = StealthDeployment.class.getDeclaredMethod("indexFollow"); reindex.setAccessible(true); reindex.invoke(null);
            return !((java.util.Map<?, ?>) cache.get(null)).containsKey(actor);
        } catch (ReflectiveOperationException failure) { throw new RuntimeException(failure); }
    }

    private static void nativeLogin(GameTestHelper ctx, Fixture f) {
        var server = ctx.getLevel().getServer();
        var at = ctx.absoluteVec(new Vec3(10.5, 1, 21.5));
        GtBots.spawn(ctx.getLevel().getServer(), f.name, f.actor, at, 0, 0, ctx.getLevel().dimension().identifier());
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_stealth_approach_death", structure = "fakesoldiers-gametest:arena", maxTicks = 700)
    public void realDamageDeathConservesEquipmentAndReleasesOldLifeAfterNativeReturn(GameTestHelper ctx) { run(ctx, true); }

    @GameTest(environment = "fakesoldiers-gametest:ac_stealth_approach_body_logout", structure = "fakesoldiers-gametest:arena", maxTicks = 700)
    public void logoutRetainsConflictingNativeEscrowAndRecoversWithoutRecreatingUnit(GameTestHelper ctx) { run(ctx, false); }

    private static void run(GameTestHelper ctx, boolean death) {
        var f = new Fixture();
        LeaderPanelGameTests.run(ctx, death ? "gt_st_l_death" : "gt_st_l_logout", (owner, tick) -> {
            var server = ctx.getLevel().getServer();
            if (f.phase == 0) {
                if (tick < 3) return false;
                spawn(ctx, owner); f.phase = 1; return false;
            }
            var target = server.getPlayerList().getPlayerByName(TARGET);
            if (target == null || target.tickCount < 3) return false;
            if (f.phase == 1) {
                var u = NullArmy.units().values().stream().filter(unit -> owner.getUUID().equals(unit.owner)).findFirst().orElse(null);
                if (u == null) return false;
                var bot = server.getPlayerList().getPlayer(u.id);
                f.name = bot.getName().getString(); f.actor = bot.getUUID(); f.life = u.incarnation; f.oldBody = bot;
                for (var entry : EquipmentEscrow.snapshot(bot)) EquipmentEscrow.get(bot, entry.slot()).set(DataComponents.CUSTOM_NAME,
                        Component.literal((death ? "approach-death-" : "approach-logout-") + entry.slot()));
                f.originals = EquipmentEscrow.snapshot(bot);
                ctx.assertTrue(f.originals.size() == 6, "six real marked armor/hand items before escrow");
                var prefs = HornControl.preferences(owner);
                prefs.addProperty("targetKind", "player"); prefs.addProperty("targetPlayer", target.getStringUUID());
                ctx.assertTrue(StealthDeployment.prepareBatch(owner, ContentRegistry.NULL, Set.of(4)).startsWith("已分配")
                        && StealthDeployment.start(owner, ContentRegistry.NULL).startsWith("已提交"), "real approach transaction");
                f.batch = EquipmentEscrow.data(bot).task(); f.phase = 2; return false;
            }
            if (f.phase == 2) {
                var bot = server.getPlayerList().getPlayer(f.actor);
                if (GtStaging.standing(bot)) return false;
                if (f.landing == null) { f.landing = bot.position(); return false; }
                if (bot.position().distanceToSqr(f.landing) < 1) return false;
                ctx.assertTrue(EquipmentEscrow.held(bot) && bot.getMainHandItem().isEmpty() && claimed(f),
                        "lifecycle interruption starts during actual multi-frame naked approach, never a fabricated movement state");
                if (death) {
                    f.deathAt = bot.position();
                    // Hidden totems cannot pre-empt this hit. onDeath HEAD restores actual gear before vanilla death drops.
                    bot.setInvulnerable(false); bot.removeAllEffects(); bot.setAbsorptionAmount(0); bot.invulnerableTime = 0;
                    ctx.assertTrue(bot.hurtServer(ctx.getLevel(), bot.damageSources().generic(), 1000), "real native fatal damage accepted");
                    ctx.assertTrue(!EquipmentEscrow.held(bot) && f.originals.stream().allMatch(e -> drops(ctx, f, e.stack()) == e.stack().getCount()),
                            "real onDeath restores each original exactly once before native inventory drops");
                    conserved(ctx, f, bot);
                    // Carpet resets health then disconnects; it does not execute vanilla respawn/copyFrom here.
                } else {
                    f.foreign = new ItemStack(Items.DIAMOND_HELMET);
                    f.foreign.set(DataComponents.CUSTOM_NAME, Component.literal("logout-foreign-head"));
                    bot.setItemSlot(EquipmentSlot.HEAD, f.foreign);
                    server.getPlayerList().saveAll();
                    CritFixGameTests.kill(ctx, f.name); // Carpet disconnect, not fatal damage and not a new-life spawn.
                }
                f.phase = 3; return false;
            }
            if (f.phase == 3) {
                if (server.getPlayerList().getPlayer(f.actor) != null || NullArmy.unitOf(f.oldBody) != null) return false;
                ctx.assertTrue(batch(f).has("interrupted") && !member(f).has("follow") && claimed(f) != PearlRecord.done(member(f))
                        && (PearlRecord.done(member(f)) ? PearlRecord.text(batch(f), "state").equals("interrupted")
                                : PearlRecord.text(batch(f), "state").equals("revealing")),
                        "absent original is either fully settled or explicitly pending with its exact old-life claim, never fabricated FOLLOW");
                conserved(ctx, f, f.oldBody);
                ctx.assertTrue(ArmyFixtures.pending() == 0, "no replacement/Kit spawn is queued while original body is absent");
                nativeLogin(ctx, f); f.phase = 4; return false;
            }
            var returned = server.getPlayerList().getPlayer(f.actor);
            if (returned == null || returned.tickCount < 5) return false;
            ctx.assertTrue(returned != f.oldBody && returned.getUUID().equals(f.actor) && NullArmy.unitOf(returned) == null
                    && ArmyFixtures.pending() == 0 && !claimed(f) && PearlRecord.done(member(f)) && !member(f).has("follow"),
                    "native same-UUID login settles old-life authority without registering any soldier, replay or FOLLOW");
            ctx.assertTrue(noColdFollow(f.actor) && NullArmy.units().values().stream().noneMatch(u -> u.id.equals(f.actor)),
                    "actual cold journal scan creates neither a FOLLOW entry nor an old-life unit");
            conserved(ctx, f, returned);
            if (!death && f.phase == 4) {
                var escrow = EquipmentEscrow.data(returned);
                ctx.assertTrue(escrow != null && escrow.task().equals(f.batch) && escrow.life().equals(f.life) && escrow.items().size() == 1
                        && escrow.items().getFirst().slot() == 36 && ItemStack.matches(returned.getItemBySlot(EquipmentSlot.HEAD), f.foreign),
                        "foreign head is preserved; the sole conflicting original head remains native escrow, not lost or duplicated");
                f.foreignSlot = java.util.stream.IntStream.range(9, 36).filter(i -> returned.getInventory().getItem(i).isEmpty()).findFirst().orElseThrow();
                returned.getInventory().setItem(f.foreignSlot, returned.getItemBySlot(EquipmentSlot.HEAD));
                returned.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
                f.phase = 5; return false; // Let the existing orphan-escrow tick perform recovery.
            }
            if (!death) {
                if (EquipmentEscrow.held(returned)) return false;
                for (var original : f.originals) ctx.assertTrue(ItemStack.matches(EquipmentEscrow.get(returned, original.slot()), original.stack()),
                        "existing recovery tick restores each original exact slot/component after conflict clears");
                ctx.assertTrue(ItemStack.matches(returned.getInventory().getItem(f.foreignSlot), f.foreign), "foreign item survives exactly once");
            }
            ctx.assertTrue(!EquipmentEscrow.held(returned) && EquipmentEscrow.recovery(returned).isEmpty()
                    && !returned.isInvulnerable() && !returned.getTags().contains(StrikeJob.DEPLOY_TAG), "no orphan gear/protection authority after completed native recovery");
            conserved(ctx, f, returned);
            if (death) ctx.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(f.deathAt, f.deathAt).inflate(8),
                    item -> f.originals.stream().anyMatch(e -> ItemStack.isSameItemSameComponents(item.getItem(), e.stack()))).forEach(net.minecraft.world.entity.Entity::discard);
            SoldierGameTests.log("AC-STEALTH-APPROACH-LIFECYCLE death=%s nativeReturn=true oldLifeClaimReleased=true originals=%d noUnitOrFollow=true", death, f.originals.size());
            CritFixGameTests.kill(ctx, f.name); CritFixGameTests.kill(ctx, TARGET);
            return true;
        });
    }
}
