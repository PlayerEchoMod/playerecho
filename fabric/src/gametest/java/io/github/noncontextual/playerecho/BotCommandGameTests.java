package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.SoloBots;
import io.github.noncontextual.playerecho.world.SkinCards;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;

import java.util.List;

/** BOT1213（design/bot_command_1213.md）：生成、批量、选择器下令、移除后军队一起去掉 */
public class BotCommandGameTests {
    private static final String ONE = "Gtbot", PREFIX = "Gtbat", TAG = "gt_bot_red", TEAM = "gt_bot_team";

    @GameTest(environment = "fakesoldiers-gametest:ac_bot_command", structure = "fakesoldiers-gametest:arena", maxTicks = 900)
    public void acBotCommand(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        LeaderPanelGameTests.run(ctx, "gt_bot_command", (player, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            try {
                if (phase[0] == 0) {
                    ctx.assertTrue(run(player, "pecho bot " + ONE + " spawn at ~3 ~ ~ kit mctiers sword tier 2") == 1, "spawn accepted");
                    ctx.assertTrue(run(player, "playerecho bot " + ONE + " spawn") == 0, "same name refused while pending");
                    if (server.getScoreboard().getPlayerTeam(TEAM) == null) server.getScoreboard().addPlayerTeam(TEAM);
                    ctx.assertTrue(run(player, "playerecho bot Gtnoteam spawn team gt_no_such_team") == 0, "unknown team refused");
                    ctx.assertTrue(run(player, "playerecho bot batch " + PREFIX + " 3 at ~ ~ ~4 tag " + TAG + " team " + TEAM) == 1, "batch accepted");
                    ctx.assertTrue(run(player, "playerecho bot Gtx spawn tier 6") == 0, "tier outside 1-5 refused");
                    ctx.assertTrue(run(player, "playerecho bot Gtgear spawn kit law:lawman") == 1, "kit alone accepted");
                    ctx.assertTrue(run(player, "playerecho bot Gtstyle spawn player person:_slicee kit null:soldier") == 0, "a bare Kit cannot select a Bot");
                    ctx.assertTrue(run(player, "playerecho bot Gtstyle spawn player preset:person:_slicee kit null:soldier skin null tier 5") == 1, "player with a kit override accepted");
                    phase[0] = 1;
                    return false;
                }
                if (phase[0] == 1) {
                    ServerPlayer one = online(server, ONE);
                    List<ServerPlayer> batch = List.of(PREFIX + "1", PREFIX + "2", PREFIX + "3").stream().map(n -> online(server, n)).toList();
                    if (one == null || batch.contains(null) || batch.stream().anyMatch(p -> !p.getTags().contains(TAG))) return false;
                    ctx.assertTrue(SoloBots.is(one) && batch.stream().allMatch(SoloBots::is), "all are independent bots");
                    // PLAYER1213：五样各自独立——只给 kit 不带打法与出身；player 给打法，kit 单独覆盖
                    ServerPlayer gear = online(server, "Gtgear"), style = online(server, "Gtstyle");
                    if (gear == null || style == null) return false;
                    var gearUnit = NullArmy.unitOf(gear);
                    var styleUnit = NullArmy.unitOf(style);
                    ctx.assertTrue(gear.getTags().contains("pe.kit.troop:law_lawman.lettuce") && SoloBots.NEUTRAL_STYLE.equals(gearUnit.profile()) && SoloBots.NEUTRAL_PROFICIENCY.equals(gearUnit.spec.proficiency()) && "null".equals(gearUnit.origin.faction()),
                            "a kit alone (old id resolved to the current one) takes the neutral style and proficiency, NULL origin: " + gear.getTags() + " " + gearUnit.profile() + " " + gearUnit.spec.proficiency() + " " + gearUnit.origin);
                    ctx.assertTrue(style.getTags().contains("pe.kit.troop:null_soldier.spoke") && styleUnit.profile().endsWith("slicee"),
                            "player sets the style, kit overrides the gear: " + styleUnit.profile() + " " + style.getTags());
                    ctx.assertTrue(batch.stream().allMatch(p -> p.getTeam() != null && p.getTeam().getName().equals(TEAM)), "batch joined the vanilla team");
                    ctx.assertTrue(one.getTeam() == null, "no per-bot scoreboard team");
                    // 没写皮肤时 /pecho bot 按名字查正版皮（SoloBots.spawn 的 onlineLookup）；GameTest 服不联网，穿原版皮，不套 Bot 自己的表皮
                    ctx.assertTrue(batch.stream().allMatch(p -> SkinCards.get().local(p.getGameProfile()) == null && p.getGameProfile().properties().get("textures").isEmpty()),
                            "a named Bot without a skin option looks its name up (vanilla offline): "
                            + batch.stream().map(p -> p.getName().getString() + "=" + SkinCards.get().local(p.getGameProfile()) + "/" + p.getGameProfile().properties().keySet()).toList());
                    ctx.assertTrue(io.github.noncontextual.playerecho.army.Relations.friendly(batch.get(0), batch.get(1)), "same team are friends");
                    ctx.assertTrue(!io.github.noncontextual.playerecho.army.Relations.friendly(one, batch.get(0)), "different bots are not friends");
                    ctx.assertTrue(LeaderArmy.ofUnit(NullArmy.unitOf(one)).faction.equals("bot:" + ONE.toLowerCase()), "own army");
                    ctx.assertTrue(LeaderArmy.ofUnit(NullArmy.unitOf(batch.get(0))) != LeaderArmy.ofUnit(NullArmy.unitOf(batch.get(1))), "each batch bot has its own army");
                    ctx.assertTrue(SkinCards.get().signed(style.getGameProfile(), "null") || "null".equals(SkinCards.get().local(style.getGameProfile())), "skin chosen apart from the name");
                    ctx.assertTrue(one.getInventory().getNonEquipmentItems().stream().anyMatch(s -> s.is(Items.DIAMOND_SWORD) || s.is(Items.NETHERITE_SWORD)), "mctiers sword kit");
                    ctx.assertTrue(run(player, "playerecho bot @a[tag=" + TAG + "] stance passive") == 3, "selector reaches the three batch bots");
                    ctx.assertTrue(run(player, "playerecho bot " + PREFIX + "1 attack " + player.getGameProfile().name()) == 1, "may attack the issuer");
                    ctx.assertTrue(run(player, "pecho bot " + ONE + " follow") == 1, "follow the issuer via the short command");
                    ctx.assertTrue(run(player, "pecho bot " + ONE + " stop") == 1, "stand via the short command");
                    ctx.assertTrue(run(player, "pecho bot " + ONE + " status") == 1, "status");
                    ctx.assertTrue(run(player, "pecho bot " + ONE + " stance ceasefire") == 1, "ceasefire");
                    ctx.assertTrue(run(player, "pecho bot " + ONE + " stance active") == 1, "resume");
                    ctx.assertTrue(run(player, "playerecho bot " + ONE + " area ~ ~ ~6") == 1, "area");
                    ctx.assertTrue(run(player, "pecho bot " + ONE + " tier 5") == 1, "lowest player level");
                    ctx.assertTrue(run(player, "playerecho bot " + ONE + " tier 0") == 1 && io.github.noncontextual.playerecho.brain.data.Perfect.on(NullArmy.unitOf(one).habits.profile()), "tier 0 is the perfect tier");
                    ctx.assertTrue(run(player, "playerecho bot " + ONE + " tier 1") == 1, "tier change");
                    ctx.assertTrue(run(player, "playerecho bot " + player.getGameProfile().name() + " status") == 0, "a real player is not a bot");
                    ctx.assertTrue(run(player, "playerecho bot @a[tag=" + TAG + "] kill") == 0, "several need confirm");
                    ctx.assertTrue(run(player, "playerecho bot @a[tag=" + TAG + "] kill confirm") == 1, "kill confirmed");
                    ctx.assertTrue(run(player, "pecho bot " + ONE + " kill") == 1, "kill one");
                    ctx.assertTrue(run(player, "playerecho bot Gtgear kill") == 1 && run(player, "playerecho bot Gtstyle kill") == 1, "kill the two player-layer bots");
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (tick - at[0] < SoloBots.PRUNE_EVERY * 3) return false;
                for (String n : List.of("Gtgear", "Gtstyle", ONE, PREFIX + "1", PREFIX + "2", PREFIX + "3")) {
                    ctx.assertTrue(online(server, n) == null && !NullArmy.present(n), n + " gone");
                    ctx.assertTrue(LeaderArmy.byId("bot:" + n.toLowerCase()) == null, n + " army dropped");
                }
                return true;
            } catch (RuntimeException | AssertionError ex) {
                for (String n : List.of(ONE, PREFIX + "1", PREFIX + "2", PREFIX + "3")) SoloBots.kill(server, n);
                throw ex;
            }
        });
    }

    /** 两支原版队伍的独立 Bot：什么都不设不开打；两边打 sr.enemy 标签开打；只给一边开 ffa 也开打；同队从不互打 */
    @GameTest(environment = "fakesoldiers-gametest:ac_bot_command", structure = "fakesoldiers-gametest:arena", maxTicks = 1200)
    public void two_vanilla_teams_fight_by_tag_or_ffa(GameTestHelper ctx) {
        int[] arm = {0}, at = {-1};
        java.util.Set<String> hits = new java.util.TreeSet<>();
        LeaderPanelGameTests.run(ctx, "gt_team_fight", (player, tick) -> {
            var server = ctx.getLevel().getServer();
            if (tick < 3) return false;
            // 每组换名字：同名 Bot 会带着上一条命的受击记录
            String g = "Gt" + arm[0];
            List<String> names = List.of(g + "a1", g + "a2", g + "b1", g + "b2");
            try {
                if (at[0] < 0) {
                    hits.clear();
                    for (String t : List.of("111", "222")) if (server.getScoreboard().getPlayerTeam(t) == null) server.getScoreboard().addPlayerTeam(t);
                    ctx.assertTrue(run(player, "pecho bot batch " + g + "a 2 at ~ ~ ~3 team 111 kit mctiers sword") == 1, "team 111 spawned");
                    ctx.assertTrue(run(player, "pecho bot batch " + g + "b 2 at ~ ~ ~8 team 222 kit mctiers sword") == 1, "team 222 spawned");
                    at[0] = 0;
                    return false;
                }
                var bots = names.stream().map(n -> online(server, n)).toList();
                if (at[0] == 0) {
                    if (bots.stream().anyMatch(p -> p == null || p.getTeam() == null)) return false;
                    if (arm[0] == 1) ctx.assertTrue(run(player, "tag @a[team=111] add sr.enemy") == 2 && run(player, "tag @a[team=222] add sr.enemy") == 2, "vanilla selectors find both teams");
                    if (arm[0] == 2) ctx.assertTrue(run(player, "pecho bot @a[team=111] ffa") == 2, "ffa on one team");
                    at[0] = tick;
                }
                for (ServerPlayer p : bots) if (p != null && p.getLastHurtByMob() instanceof ServerPlayer by && names.contains(by.getScoreboardName()))
                    hits.add(by.getScoreboardName() + ">" + p.getScoreboardName());
                boolean cross = hits.stream().anyMatch(h -> h.charAt(3) != h.charAt(8)), same = hits.stream().anyMatch(h -> h.charAt(3) == h.charAt(8));
                if (tick - at[0] < (arm[0] == 0 ? 100 : 300) && !same && !(arm[0] > 0 && cross)) return false;
                SoldierGameTests.log("TEAM-FIGHT arm=%d ticks=%d hits=%s", arm[0], tick - at[0], hits);
                ctx.assertTrue(!same && cross == arm[0] > 0, "arm " + arm[0] + " (0 none, 1 sr.enemy, 2 ffa): " + hits);
                for (String n : names) SoloBots.kill(server, n);
                at[0] = -1;
                return ++arm[0] == 3;
            } catch (RuntimeException | AssertionError ex) {
                for (String n : names) SoloBots.kill(server, n);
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
