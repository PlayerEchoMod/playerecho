package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.bot.Bots;
import io.github.noncontextual.playerecho.ui.JoinNotice;
import io.github.noncontextual.playerecho.army.BotJoinLines;
import io.github.noncontextual.playerecho.army.BotProfiles;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.platform.Platform;
import io.github.noncontextual.playerecho.world.JoinNoticeStore;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.access.Perm;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 进入世界提示（docs/design/join_notice_1117.md）。Carpet 假人进服不发（JOIN 那一步按类名排除），这里直接调 JoinNotice.onJoin = 真人进服时走的那一步，
 * 看它返回的行：管理员 / 非管理员行数、同版本不重发、记录版本改旧重发、开关关掉不发
 */
public class JoinNoticeGameTests {
    private static int lines(boolean op) {
        int n = 0;
        for (var e : JoinNotice.text().entrySet())
            if (!e.getKey().startsWith("_") && !e.getKey().equals("kitUpdate") && e.getValue() instanceof JsonObject o
                    && (op || !o.get("ops").getAsBoolean())) n++;
        return n;
    }

    private static boolean clickable(List<Component> lines, String command) {
        for (Component line : lines) {
            List<Component> parts = new ArrayList<>(line.getSiblings());
            parts.add(line);
            for (Component t : parts)
                if (t.getStyle().getClickEvent() instanceof ClickEvent.SuggestCommand sc && sc.command().equals(command)) return true;
        }
        return false;
    }

    private static String text(List<Component> lines) {
        return String.join("\n", lines.stream().map(Component::getString).toList());
    }

    private static void markOld(String uuid) {
        WorldState.root().getAsJsonObject(JoinNoticeStore.KEY).getAsJsonObject(JoinNoticeStore.SEEN).getAsJsonObject(uuid)
                .addProperty(JoinNoticeStore.MOD, "0.0.1-old");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_join_notice", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void joinNoticeOncePerVersionByRoleWithPanelShortcutsAndSwitch(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx, "gt_join_notice", (player, tick) -> {
            if (tick < 3) return false;
            var root = WorldState.root();
            JsonElement savedNotice = root.has(JoinNoticeStore.KEY) ? root.get(JoinNoticeStore.KEY).deepCopy() : null;
            try {
                root.remove(JoinNoticeStore.KEY);
                JoinNotice.enabled = true;
                String uuid = player.getStringUUID(), mod = Platform.I.modVersion();
                ctx.assertTrue(!Perm.op(player), "fixture: the test player is not an operator");
                ctx.assertTrue(JoinNotice.onJoin(player).isEmpty(), "operator commands are hidden for other players");
                ctx.assertTrue(JoinNoticeStore.due(root, uuid, mod), "not marked seen before gaining permission");
                SpecialItemsGameTests.asOperator(ctx, player, () -> {
                    List<Component> admin = JoinNotice.onJoin(player);
                    ctx.assertTrue(admin.size() == 2 && clickable(admin.subList(0, 1), "/pecho")
                            && clickable(admin.subList(1, 2), "/pecho dev"), "two panel shortcuts in order: " + text(admin));
                    ctx.assertTrue(JoinNotice.onJoin(player).isEmpty(), "operator, same version: not again");
                    // 开关关掉：版本记录是旧的也不发、不记已看过；/pecho welcome 照样能看
                    markOld(uuid);
                    JoinNotice.enabled = false;
                    ctx.assertTrue(JoinNotice.onJoin(player).isEmpty(), "switched off: nothing sent");
                    ctx.assertTrue(JoinNoticeStore.due(root, uuid, mod), "switched off: not marked as seen");
                    ctx.assertTrue(JoinNotice.welcome(player).size() >= lines(true), "welcome ignores the switch");
                    JoinNotice.enabled = true;
                    ctx.assertTrue(!JoinNotice.onJoin(player).isEmpty(), "switched back on: sent");
                });
            } finally {
                JoinNotice.enabled = true;
                if (savedNotice == null) root.remove(JoinNoticeStore.KEY); else root.add(JoinNoticeStore.KEY, savedNotice);
            }
            return true;
        });
    }

    private static boolean chatLine(String name, String verb) {
        return MessageLog.MSGS.stream().anyMatch(m -> !m.overlay() && m.text().toLowerCase(Locale.ROOT).contains(name) && m.text().contains(verb));
    }

    /** 真死（Bot 的 kill 是直接下线，不算死） */
    private static void die(GameTestHelper ctx, net.minecraft.server.level.ServerPlayer p) {
        p.hurtServer(ctx.getLevel(), p.damageSources().fellOutOfWorld(), Float.MAX_VALUE);
    }

    private static String spawnStaged(GameTestHelper ctx, net.minecraft.server.level.ServerPlayer owner) {
        ctx.assertTrue(GtFixtures.troop(GtStaging.world(owner), GtStaging.cell(owner), 0,
                TroopFixture.SOLDIER, owner.getUUID(), true, -1, LeaderArmy.nul()), "fixture: staged soldier");
        return BotSpawning.lastSpawned;
    }

    /**
     * QUIETJOIN1213：开着时本模组 Bot 进服 / 退出不进聊天栏，召唤者动作栏收到「生成 名字 n/m」（分批上线时 m = 这一批的总数）；关掉恢复原版的加入 / 退出行。
     * 对照 = 同一名首领、只差开关
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_quiet_bot_join", structure = "fakesoldiers-gametest:arena", maxTicks = 800)
    public void quietBotJoinReplacesChatLinesWithLeaderProgress(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        List<String> names = new ArrayList<>();
        int joins0 = BotSpawning.JOINS_PER_TICK;
        Runnable restore = () -> {
            MessageLog.stop();
            GtEvents.notifyLogging = false;
            BotJoinLines.enabled = true;
            BotJoinLines.deathQuiet = false;
            BotSpawning.JOINS_PER_TICK = joins0;
        };
        LeaderPanelGameTests.run(ctx, "gt_qjoin", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            String me = leader.getName().getString();
            try {
                switch (phase[0]) {
                    case 0 -> {
                        MessageLog.track(me);
                        GtEvents.notifications.clear();
                        GtEvents.notifyLogging = true;
                        BotJoinLines.enabled = true;
                        BotSpawning.JOINS_PER_TICK = 1;
                        for (int i = 0; i < 3; i++) names.add(spawnStaged(ctx, leader));
                        phase[0] = 1;
                        return false;
                    }
                    case 1 -> {
                        if (names.stream().anyMatch(n -> BotProfiles.online(server, n) == null)) return false;
                        for (String n : names) ctx.assertTrue(!chatLine(n, "joined"), "switched on: no chat join line for " + n + ": " + MessageLog.MSGS);
                        String first = BotProfiles.online(server, names.get(0)).getName().getString(), last = BotProfiles.online(server, names.get(2)).getName().getString();
                        ctx.assertTrue(GtEvents.notifications.contains(me + ": 生成 " + first + " 1/3") && GtEvents.notifications.contains(me + ": 生成 " + last + " 3/3"),
                                "switched on: the leader's action bar counts the batch: " + GtEvents.notifications);
                        BotJoinLines.enabled = false;
                        names.add(spawnStaged(ctx, leader));
                        phase[0] = 2;
                        return false;
                    }
                    case 2 -> {
                        String n = names.get(3);
                        if (BotProfiles.online(server, n) == null) return false;
                        ctx.assertTrue(chatLine(n, "joined"), "switched off: the vanilla join line is back: " + MessageLog.MSGS);
                        ctx.assertTrue(GtEvents.notifications.stream().noneMatch(l -> l.toLowerCase(Locale.ROOT).contains("生成 " + n)), "switched off: no progress line");
                        BotJoinLines.enabled = true;
                        Dismissal.dismissWhere(server, q -> names.subList(0, 3).contains(q.getName().getString().toLowerCase(Locale.ROOT)));
                        at[0] = tick;
                        phase[0] = 3;
                        return false;
                    }
                    case 3 -> {
                        if (names.subList(0, 3).stream().anyMatch(n -> BotProfiles.online(server, n) != null)) return false;
                        for (String n : names.subList(0, 3)) ctx.assertTrue(!chatLine(n, "left"), "switched on: no chat left line for " + n + ": " + MessageLog.MSGS);
                        BotJoinLines.enabled = false;
                        Dismissal.dismissWhere(server, q -> q.getName().getString().equalsIgnoreCase(names.get(3)));
                        phase[0] = 4;
                        return false;
                    }
                    case 4 -> {
                        if (BotProfiles.online(server, names.get(3)) != null) return false;
                        ctx.assertTrue(chatLine(names.get(3), "left"), "switched off: the vanilla left line is back: " + MessageLog.MSGS);
                        // 阵亡退出另一个开关：进服 / 解散开关关着，阵亡开关开着 → 死了不发退出行
                        BotJoinLines.deathQuiet = true;
                        for (int i = 0; i < 4; i++) names.add(spawnStaged(ctx, leader));
                        phase[0] = 5;
                        return false;
                    }
                    case 5 -> {
                        if (names.subList(4, 8).stream().anyMatch(n -> BotProfiles.online(server, n) == null)) return false;
                        die(ctx, BotProfiles.online(server, names.get(4)));
                        phase[0] = 6;
                        return false;
                    }
                    case 6 -> {
                        if (BotProfiles.online(server, names.get(4)) != null) return false;
                        ctx.assertTrue(!chatLine(names.get(4), "left"), "death switch on: no chat left line after dying even with the join switch off: " + MessageLog.MSGS);
                        // 默认的一组：进服 / 解散不显示，阵亡显示。战死、/kill、掉进虚空三种
                        BotJoinLines.enabled = true;
                        BotJoinLines.deathQuiet = false;
                        var defeated = BotProfiles.online(server, names.get(5));
                        die(ctx, defeated);
                        Bots.despawn(defeated); // 陪练在死亡当 tick 收尾
                        BotProfiles.online(server, names.get(6)).kill(ctx.getLevel());
                        var falling = BotProfiles.online(server, names.get(7));
                        falling.teleportTo(falling.getX(), ctx.getLevel().getMinY() - 80, falling.getZ());
                        phase[0] = 7;
                        return false;
                    }
                    default -> {
                        if (names.subList(5, 8).stream().anyMatch(n -> BotProfiles.online(server, n) != null)) return false;
                        for (String n : names.subList(5, 8)) {
                            long exits = MessageLog.MSGS.stream().filter(m -> !m.overlay()
                                    && m.text().toLowerCase(Locale.ROOT).contains(n + " left the game")).count();
                            ctx.assertTrue(exits == 1, "expected one exit for " + n + ": " + MessageLog.MSGS);
                        }
                        restore.run();
                        return true;
                    }
                }
            } catch (RuntimeException failed) {
                restore.run();
                throw failed;
            }
        });
    }
}
