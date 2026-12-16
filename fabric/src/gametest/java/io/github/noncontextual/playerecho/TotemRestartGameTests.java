package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.kits.EquipmentFixtures;
import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.army.ArmyKits;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import java.lang.management.ManagementFactory;
import java.util.UUID;

/** Three real server processes share a disposable world and native playerdata, never a reconstructed token. */
public class TotemRestartGameTests {
    private static final String KEY = "totemRestartFixture", A = "gt_tr_a", B = "gt_tr_b";

    @GameTest(environment = "fakesoldiers-gametest:ac_totem_restart_prepare", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void prepare(GameTestHelper ctx) {
        ctx.assertTrue(!WorldState.root().has(KEY), "do not overwrite an unfinished restart fixture");
        CritFixGameTests.floor(ctx); CritFixGameTests.spawn(ctx, A, new Vec3(10.5, 1, 10.5), 0); CritFixGameTests.spawn(ctx, B, new Vec3(13.5, 1, 10.5), 0);
        int[] stage = {0}, at = {-1}; boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            var server = ctx.getLevel().getServer(); var a = server.getPlayerList().getPlayerByName(A); var b = server.getPlayerList().getPlayerByName(B);
            if (a == null || b == null || a.tickCount < 3 || b.tickCount < 3) return;
            if (stage[0] == 0) {
                a.getInventory().clearContent(); b.getInventory().clearContent(); a.setItemInHand(InteractionHand.MAIN_HAND, Tokens.issue(server, LeaderArmy.nul())); stage[0] = 1; return;
            }
            if (stage[0] == 1) {
                if (!a.getUUID().equals(NullArmy.leader())) return;
                pickup(ctx, a, b); at[0] = server.getTickCount(); stage[0] = 2; return;
            }
            if (server.getTickCount() < at[0] + 5) return;
            ctx.assertTrue(b.getUUID().equals(NullArmy.leader()) && a.getTeam() == null, "prepare actual handoff before shutdown");
            var fixture = new JsonObject(); fixture.addProperty("a", a.getStringUUID()); fixture.addProperty("b", b.getStringUUID());
            fixture.addProperty("tokenId", WorldState.root().get("totemId").getAsString()); checkpoint(ctx, fixture, "locked");
            done[0] = true; ctx.succeed();
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_totem_restart_resume", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void resumeLockedMembershipThenClaimKit(GameTestHelper ctx) { resume(ctx, false); }

    @GameTest(environment = "fakesoldiers-gametest:ac_totem_restart_unlocked", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void verifyKitUnlockSurvivesAnotherProcess(GameTestHelper ctx) { resume(ctx, true); }

    private static void resume(GameTestHelper ctx, boolean unlocked) {
        var server = ctx.getLevel().getServer(); var root = WorldState.root();
        ctx.assertTrue(root.get(KEY) instanceof JsonObject, "must reopen the prepared world"); var fixture = root.getAsJsonObject(KEY);
        ctx.assertTrue(fixture.get("jvm").getAsLong() != jvm(), "restart verification must run in a different JVM");
        ctx.assertTrue(fixture.get("phase").getAsString().equals(unlocked ? "unlocked" : "locked"), "require the preceding actual process checkpoint");
        ctx.assertTrue(root.get("totemId").getAsString().equals(fixture.get("tokenId").getAsString()), "startup must keep the actual token identity");
        ctx.assertTrue((server.getScoreboard().getPlayersTeam(A) != null) == unlocked && (server.getScoreboard().getPlayersTeam(B) == null) == unlocked,
                "offline scoreboard membership must already match the previous process before either player rejoins");
        CritFixGameTests.floor(ctx); spawn(ctx, A, UUID.fromString(fixture.get("a").getAsString()), 10.5); spawn(ctx, B, UUID.fromString(fixture.get("b").getAsString()), 13.5);
        int[] stage = {0}, at = {-1}; boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            var a = server.getPlayerList().getPlayerByName(A); var b = server.getPlayerList().getPlayerByName(B);
            if (a == null || b == null || a.tickCount < 5 || b.tickCount < 5) return;
            if (stage[0] == 0) {
                var holder = unlocked ? a : b;
                ctx.assertTrue(Tokens.carries(holder, LeaderArmy.ROOT_KEYED) && holder.getUUID().equals(NullArmy.leader()), "native saved player inventory must restore the valid holder and real leadership");
                if (unlocked) {
                    server.getScoreboard().removePlayerFromTeam(A); Tokens.ensureLeaderTeam(server, a, LeaderArmy.nul()); Tokens.ensureLeaderTeam(server, b, LeaderArmy.nul());
                    ctx.assertTrue(a.getTeam() != null && b.getTeam() == null, "the holder A is put back on the team and the non-holder B is not, across a second restart");
                    a.getInventory().clearContent(); b.getInventory().clearContent(); server.getPlayerList().saveAll();
                    CritFixGameTests.kill(ctx, A); CritFixGameTests.kill(ctx, B); server.getScoreboard().removePlayerFromTeam(A); server.getScoreboard().removePlayerFromTeam(B);
                    root.remove(KEY); Tokens.load(new JsonObject(), BossSummons::ownsToken); ctx.assertTrue(WorldState.save(), "persist verified fixture cleanup");
                    done[0] = true; ctx.succeed(); return;
                }
                ctx.assertTrue(a.getTeam() == null, "returning former holder must not automatically rejoin NULL");
                pickup(ctx, b, a); at[0] = server.getTickCount(); stage[0] = 1; return;
            }
            if (server.getTickCount() < at[0] + 5) return;
            if (stage[0] == 1) {
                // design/army_model.md §5.2：归属人一律在队里，拿回信物即回队；交出去的那位出队
                ctx.assertTrue(a.getUUID().equals(NullArmy.leader()) && a.getTeam() != null && b.getTeam() == null,
                        "after restart, retaking the actual token puts the holder back on the team and the one who gave it up out");
                ArmyKits.claim(a, Kits.list(server).stream().filter(EquipmentFixtures::isLeader).findFirst().orElseThrow()); at[0] = server.getTickCount(); stage[0] = 2; return;
            }
            ctx.assertTrue(a.getTeam() != null && b.getTeam() == null && Tokens.carries(a, LeaderArmy.ROOT_KEYED), "actual Kit claim unlocks only its claimant");
            checkpoint(ctx, fixture, "unlocked"); done[0] = true; ctx.succeed();
        });
    }

    private static void checkpoint(GameTestHelper ctx, JsonObject fixture, String phase) {
        fixture.addProperty("phase", phase); fixture.addProperty("jvm", jvm()); WorldState.root().add(KEY, fixture);
        ctx.assertTrue(WorldState.save(), "checkpoint must actually persist the existing world document");
        ctx.getLevel().getServer().getPlayerList().saveAll();
        ModLog.LOG.info("[totem-restart] phase={} jvm={} fixture={}", phase, jvm(), fixture);
    }

    private static long jvm() { return ManagementFactory.getRuntimeMXBean().getStartTime(); }

    private static void spawn(GameTestHelper ctx, String name, UUID id, double x) {
        var at = ctx.absoluteVec(new Vec3(x, 1, 10.5));
        GtBots.spawn(ctx.getLevel().getServer(), name, id, at, 0, 0, ctx.getLevel().dimension().identifier());
    }

    private static void pickup(GameTestHelper ctx, ServerPlayer from, ServerPlayer to) {
        for (int slot = 0; slot < from.getInventory().getContainerSize(); slot++) if (ArmyFixtures.isValid(from.getInventory().getItem(slot))) {
            var dropped = from.drop(from.getInventory().removeItemNoUpdate(slot), false); dropped.setPickUpDelay(0); dropped.playerTouch(to);
            ctx.assertTrue(dropped.isRemoved() && Tokens.carries(to, LeaderArmy.ROOT_KEYED), "actual saved token must transfer by native pickup"); return;
        }
        throw new IllegalStateException("native inventory must contain the saved token");
    }
}
