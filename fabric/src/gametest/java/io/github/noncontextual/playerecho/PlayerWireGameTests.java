package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.EntryFixtures;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.army.EntryStore;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Proficiencies;
import io.github.noncontextual.playerecho.army.SoloBots;
import io.github.noncontextual.playerecho.army.Styles;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;

import java.util.Map;

/** design/player_layer_1213.md §3 P5d：bot 命令召带自建打法 + 自建熟练度的 Bot，上线后习惯、偏好倍率与档是自建的；事后 tier N 保留自建修正 */
public class PlayerWireGameTests {
    private static final String BOT = "Gtwire";
    private static final Map<String, Double> PREFS = Map.of("maceOpener.ground", 2.0);

    @GameTest(environment = "fakesoldiers-gametest:ac_player_wire", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void acPlayerWire(GameTestHelper ctx) {
        int[] phase = {0}, at = {0}, nos = {0, 0};
        LeaderPanelGameTests.run(ctx, "gt_player_wire", (player, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            try {
                if (phase[0] == 0) {
                    Map<String, JsonElement> habits = Map.of("invisibility.renew", new JsonPrimitive(1));
                    nos[0] = EntryFixtures.add(player.getUUID(), EntryStore.STYLES, new Styles.Style("gt 隐身", null, "preset:troop:null_soldier.spoke", habits, PREFS, java.util.List.of()));
                    nos[1] = EntryFixtures.add(player.getUUID(), EntryStore.PROFICIENCIES, new Proficiencies.Proficiency("gt 锤 +1", null, new JsonPrimitive(2), 0, Map.of("maceSmash", 1)));
                    ctx.assertTrue(nos[0] > 0 && nos[1] > 0, "entries saved");
                    ctx.assertTrue(run(player, "playerecho bot Gtwirebad spawn style custom:99999") == 0, "unknown custom style refused");
                    ctx.assertTrue(run(player, "playerecho bot Gtwirebad spawn proficiency custom:99999") == 0, "unknown custom proficiency refused");
                    ctx.assertTrue(run(player, "playerecho bot " + BOT + " spawn at ~3 ~ ~ style custom:" + nos[0] + " proficiency custom:" + nos[1]) == 1, "spawn accepted");
                    phase[0] = 1;
                    return false;
                }
                if (phase[0] == 1) {
                    ServerPlayer bot = online(server, BOT);
                    if (bot == null) return false;
                    ctx.assertTrue(online(server, "Gtwirebad") == null && !NullArmy.present("Gtwirebad"), "refused bot never spawned");
                    var unit = NullArmy.unitOf(bot);
                    ResolvedProfile rp = unit.habits.profile();
                    ctx.assertTrue(rp.required("invisibility.renew") == 1.0, "custom style habit: " + rp.required("invisibility.renew"));
                    ctx.assertTrue(PREFS.equals(unit.spec.prefs()) && ResolvedProfile.mulOverlay(PREFS).equals(rp.layers().get(0)), "custom style prefs layer: " + unit.spec.prefs());
                    ctx.assertTrue(rp.required("tier.base") == 2.0 && rp.required("tier.maceSmash") == 3.0,
                            "custom proficiency: base " + rp.required("tier.base") + " maceSmash " + rp.required("tier.maceSmash"));
                    ctx.assertTrue(("custom:" + nos[1]).equals(unit.spec.proficiency()), "proficiency ref kept on the spec: " + unit.spec.proficiency());
                    ctx.assertTrue(run(player, "playerecho bot " + BOT + " tier 1") == 1, "tier 1 accepted");
                    ctx.assertTrue(rp.required("tier.base") == 1.0 && rp.required("tier.maceSmash") == 2.0,
                            "tier 1 keeps the custom correction: base " + rp.required("tier.base") + " maceSmash " + rp.required("tier.maceSmash"));
                    ctx.assertTrue(run(player, "playerecho bot " + BOT + " kill") == 1, "kill");
                    ctx.assertTrue(EntryFixtures.delete(player.getUUID(), EntryStore.STYLES, nos[0]) == 0 && EntryFixtures.delete(player.getUUID(), EntryStore.PROFICIENCIES, nos[1]) == 0, "entries removed");
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (tick - at[0] < SoloBots.PRUNE_EVERY * 3) return false;
                ctx.assertTrue(online(server, BOT) == null && !NullArmy.present(BOT), BOT + " gone");
                return true;
            } catch (RuntimeException | AssertionError ex) {
                SoloBots.kill(server, BOT);
                if (nos[0] > 0) EntryFixtures.delete(player.getUUID(), EntryStore.STYLES, nos[0]);
                if (nos[1] > 0) EntryFixtures.delete(player.getUUID(), EntryStore.PROFICIENCIES, nos[1]);
                throw ex;
            }
        });
    }

    private static ServerPlayer online(net.minecraft.server.MinecraftServer server, String name) {
        ServerPlayer p = server.getPlayerList().getPlayerByName(name);
        return p != null && NullArmy.unitOf(p) != null ? p : null;
    }

    private static int run(ServerPlayer player, String command) {
        return CommandGameTests.run(CommandGameTests.asOp(player), command).result();
    }
}
