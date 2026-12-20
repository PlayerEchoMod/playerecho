package io.github.noncontextual.playerecho;

import net.minecraft.core.UUIDUtil;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.boss.BossSummons;
import net.minecraft.world.InteractionHand;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import java.util.List;
import java.util.UUID;

/**
 * TOKOFF1213（design/army_model.md §2.6）：归属人带着信物下线 = 放开，谁领都是接管，他身上那枚作废、回来时被清掉。
 * 真人和 bot 同一条（C21）：地图 Carpet 假人捡走信物后被打死（keepInventory 开）或被踢、修之前卡住的存档、真人替身带着下线。
 * 对照：归属人在线带着时别人领被拒绝
 */
public class TokenBotGameTests {
    private static final String ARMY = LeaderArmy.ROOT_KEYED;

    private static int tokenSlot(ServerPlayer p) {
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) if (ARMY.equals(Tokens.validArmy(inv.getItem(i)))) return i;
        return -1;
    }

    private static boolean anyToken(ServerPlayer p) {
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) if (Tokens.isToken(inv.getItem(i))) return true;
        return false;
    }

    /** 首领把信物丢到假人脚下、假人捡起（同一 tick）；下一次扫描它成了归属人 */
    private static void handOver(GameTestHelper ctx, ServerPlayer leader, ServerPlayer bot) {
        int slot = tokenSlot(leader);
        ctx.assertTrue(slot >= 0, "fixture: the leader carries the NULL token");
        ItemEntity e = leader.drop(leader.getInventory().removeItemNoUpdate(slot), false);
        e.setPos(bot.getX(), bot.getY(), bot.getZ());
        e.setDeltaMovement(Vec3.ZERO);
        e.setPickUpDelay(0);
        e.playerTouch(bot);
        ctx.assertTrue(e.isRemoved() && tokenSlot(bot) >= 0, "the map bot picks the token up");
    }

    /** 他离线、档案记着他带着：领 = 接管，成功，新信物在领的人身上，旧的那枚作废 */
    private static void claimFromOffline(GameTestHelper ctx, ServerPlayer claimer, UUID offline, ItemStack old) {
        LeaderArmy a = LeaderArmy.nul();
        ctx.assertTrue(offline.equals(a.holder()) && Tokens.carriedAway(ARMY), "fixture: the holder is offline and recorded as carrying the token");
        Tokens.Plan plan = Tokens.plan(claimer, a);
        ctx.assertTrue(plan.branch() == Tokens.Branch.TAKEOVER, "an offline holder does not block the claim, it is a takeover: " + plan.line());
        var claim = Tokens.claim(claimer, a, false, false);
        ctx.assertTrue(claim.done() && claim.branch() == Tokens.Branch.TAKEOVER, "claim the offline holder's token: " + claim.line());
        claimer.setItemInHand(InteractionHand.OFF_HAND, claim.token());
        ctx.assertTrue(tokenSlot(claimer) >= 0, "the new holder carries the replacement");
        ctx.assertTrue(Tokens.validArmy(old) == null, "the offline holder's token is void");
    }

    /** 让假人离开；返回一行现场（打不死时写进断言） */
    private interface Leave { String run(MinecraftServer server, ServerPlayer bot); }

    private static final Leave KILLED = (server, bot) -> {
        float before = bot.getHealth();
        boolean hurt = bot.hurtServer(bot.level(), bot.damageSources().fellOutOfWorld(), 1000f);
        return "hurt=" + hurt + " health " + before + "->" + bot.getHealth() + " alive=" + bot.isAlive();
    };
    /** Carpet 假人不理原版 /kick（只认挂机和重复登录），踢它是 /player 名 kill：不死亡、直接离开服务器 */
    private static final Leave KICKED = (server, bot) -> {
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), "player " + bot.getScoreboardName() + " kill");
        return "";
    };

    private static void botLeaves(GameTestHelper ctx, String leaderName, String botName, Leave leave) {
        if (!GtBots.requireCarpet(ctx)) return;
        int[] phase = {0}, at = {0};
        String[] why = {""};
        ItemStack[] old = {ItemStack.EMPTY};
        UUID botId = UUIDUtil.createOfflinePlayerUUID(botName);
        LeaderPanelGameTests.run(ctx, leaderName, (leader, tick) -> {
            if (tick < 3) return false;
            MinecraftServer server = ctx.getLevel().getServer();
            LeaderArmy a = LeaderArmy.nul();
            Runnable finish = () -> {
                if (server.getPlayerList().getPlayerByName(botName) != null) GtBots.kill(server, botName);
                TokenStateGameTests.end(ctx, List.of(), List.of(), List.of(botId));
            };
            try {
                ServerPlayer bot = server.getPlayerList().getPlayerByName(botName);
                if (phase[0] == 0) {
                    GtBots.spawnCarpet(ctx, botName, botId, new Vec3(13.5, 1, 10.5), 0);
                    phase[0] = 1;
                    return false;
                }
                if (phase[0] == 1) {
                    if (bot == null || bot.tickCount < 5) return false;
                    handOver(ctx, leader, bot);
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    // 原版新上线的玩家 60 tick 内不受伤害（等客户端载入，ServerPlayer.hasClientLoaded）
                    if (tick - at[0] < 3 || bot.tickCount < 70) return false;
                    ctx.assertTrue(botId.equals(a.holder()) && botId.equals(a.leader), "the map bot that picked the token up is the holder and leads");
                    Tokens.Plan held = Tokens.plan(leader, a);
                    ctx.assertTrue(held.branch() == Tokens.Branch.REFUSED, "control: while the bot is online with the token the claim is refused: " + held.line());
                    old[0] = bot.getInventory().getItem(tokenSlot(bot)).copy();
                    why[0] = leave.run(server, bot);
                    at[0] = tick;
                    phase[0] = 3;
                    return false;
                }
                if (bot != null) {
                    ctx.assertTrue(tick - at[0] < 60, "fixture: the map bot left the server: " + why[0]);
                    return false;
                }
                if (phase[0] == 3) {
                    at[0] = tick;
                    phase[0] = 4;
                    return false;
                }
                if (phase[0] == 4) {
                    if (tick - at[0] < 3) return false;
                    claimFromOffline(ctx, leader, botId, old[0]);
                    at[0] = tick;
                    phase[0] = 5;
                    return false;
                }
                if (tick - at[0] < 3) return false;
                ctx.assertTrue(leader.getUUID().equals(a.holder()) && leader.getUUID().equals(a.leader), "the claimer leads");
                finish.run();
                return true;
            } catch (RuntimeException failed) {
                finish.run();
                throw failed;
            }
        });
    }

    /** 报告原样：地图 bot 捡走信物，被打死（keepInventory 开，信物还在它背包里）后离开世界 */
    @GameTest(environment = "fakesoldiers-gametest:ac_tokbot_killed", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void aKilledMapBotDoesNotKeepTheToken(GameTestHelper ctx) {
        botLeaves(ctx, "gt_tokbot_k", "gt_tokbot_kmap", KILLED);
    }

    /** 报告原样：地图 bot 捡走信物后被踢（Carpet 的踢法，见 KICKED） */
    @GameTest(environment = "fakesoldiers-gametest:ac_tokbot_kicked", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void aKickedMapBotDoesNotKeepTheToken(GameTestHelper ctx) {
        botLeaves(ctx, "gt_tokbot_c", "gt_tokbot_cmap", KICKED);
    }

    /**
     * 修之前已经卡住的存档：读进来是归属人 = 已下线的地图 bot、「带着」。直接领 = 接管；同名 bot 带着旧的那枚回来，旧的被清掉、它不是首领
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_tokbot_stuck_save", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void aSaveStuckOnAGoneBotIsClaimable(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        String botName = "gt_tokbot_smap";
        UUID botId = UUIDUtil.createOfflinePlayerUUID(botName);
        int[] phase = {0}, at = {0};
        JsonObject[] stuck = {null};
        ItemStack[] old = {ItemStack.EMPTY};
        LeaderPanelGameTests.run(ctx, "gt_tokbot_s", (leader, tick) -> {
            if (tick < 3) return false;
            MinecraftServer server = ctx.getLevel().getServer();
            LeaderArmy a = LeaderArmy.nul();
            Runnable finish = () -> {
                if (server.getPlayerList().getPlayerByName(botName) != null) GtBots.kill(server, botName);
                TokenStateGameTests.end(ctx, List.of(), List.of(), List.of(botId));
            };
            try {
                ServerPlayer bot = server.getPlayerList().getPlayerByName(botName);
                switch (phase[0]) {
                    case 0 -> {
                        GtBots.spawnCarpet(ctx, botName, botId, new Vec3(13.5, 1, 10.5), 0);
                        phase[0] = 1;
                    }
                    case 1 -> {
                        if (bot == null || bot.tickCount < 5) return false;
                        handOver(ctx, leader, bot);
                        at[0] = tick;
                        phase[0] = 2;
                    }
                    case 2 -> {
                        if (tick - at[0] < 3) return false;
                        ctx.assertTrue(botId.equals(a.holder()), "fixture: the map bot is the holder");
                        stuck[0] = new JsonObject();
                        Tokens.store(stuck[0]);
                        stuck[0].getAsJsonObject(Tokens.OWNERSHIP).addProperty("carried", true);
                        old[0] = bot.getInventory().getItem(tokenSlot(bot)).copy();
                        KICKED.run(server, bot);
                        phase[0] = 3;
                    }
                    case 3 -> {
                        if (bot != null) return false;
                        Tokens.load(stuck[0], BossSummons::ownsToken);
                        claimFromOffline(ctx, leader, botId, old[0]);
                        at[0] = tick;
                        phase[0] = 4;
                    }
                    case 4 -> {
                        if (tick - at[0] < 3) return false;
                        ctx.assertTrue(leader.getUUID().equals(a.holder()) && leader.getUUID().equals(a.leader), "the claimer leads");
                        GtBots.spawnCarpet(ctx, botName, botId, new Vec3(13.5, 1, 10.5), 0);
                        phase[0] = 5;
                    }
                    case 5 -> {
                        if (bot == null || bot.tickCount < 5) return false;
                        // 它的 playerdata 里有旧的那枚；没读回来时（夹具）放一枚同样的
                        if (!anyToken(bot)) bot.getInventory().add(old[0].copy());
                        at[0] = tick;
                        phase[0] = 6;
                    }
                    default -> {
                        if (tick - at[0] < 3) return false;
                        ctx.assertTrue(!anyToken(bot), "the old token the bot came back with is swept");
                        ctx.assertTrue(leader.getUUID().equals(a.holder()) && leader.getUUID().equals(a.leader), "the claimer still leads");
                        finish.run();
                        return true;
                    }
                }
                return false;
            } catch (RuntimeException failed) {
                finish.run();
                throw failed;
            }
        });
    }

    /**
     * 真人（本模组 BotPlayer 替身，同 TokenStateGameTests 的「他带着下线」）带着信物下线：别人领 = 接管；他带着旧的那枚回来，旧的被清掉，首领不变
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_tokoff_player", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void anOfflinePlayerHolderDoesNotLockTheArmy(GameTestHelper ctx) {
        String holder = "gt_tokoff_h";
        UUID holderId = UUIDUtil.createOfflinePlayerUUID(holder);
        int[] phase = {0}, at = {0};
        ItemStack[] old = {ItemStack.EMPTY};
        LeaderPanelGameTests.run(ctx, "gt_tokoff_a", (claimer, tick) -> {
            if (tick < 3) return false;
            MinecraftServer server = ctx.getLevel().getServer();
            LeaderArmy a = LeaderArmy.nul();
            Runnable finish = () -> TokenStateGameTests.end(ctx, List.of(), List.of(), List.of(holderId), holder);
            try {
                ServerPlayer h = server.getPlayerList().getPlayerByName(holder);
                switch (phase[0]) {
                    case 0 -> {
                        GtBots.spawn(server, holder, holderId, ctx.absoluteVec(new Vec3(15.5, 1, 10.5)), 0, 0, ctx.getLevel().dimension().identifier());
                        phase[0] = 1;
                    }
                    case 1 -> {
                        if (h == null || h.tickCount < 5) return false;
                        h.getInventory().clearContent();
                        h.getInventory().setItem(9, claimer.getInventory().removeItemNoUpdate(tokenSlot(claimer)));
                        at[0] = tick;
                        phase[0] = 2;
                    }
                    case 2 -> {
                        if (tick - at[0] < 3) return false;
                        ctx.assertTrue(holderId.equals(a.holder()) && holderId.equals(a.leader), "fixture: the other player carries the token and leads");
                        Tokens.Plan held = Tokens.plan(claimer, a);
                        ctx.assertTrue(held.branch() == Tokens.Branch.REFUSED, "control: while he is online with the token the claim is refused: " + held.line());
                        old[0] = h.getInventory().getItem(tokenSlot(h)).copy();
                        CritFixGameTests.kill(ctx, holder);
                        at[0] = tick;
                        phase[0] = 3;
                    }
                    case 3 -> {
                        if (h != null || tick - at[0] < 5) return false;
                        claimFromOffline(ctx, claimer, holderId, old[0]);
                        at[0] = tick;
                        phase[0] = 4;
                    }
                    case 4 -> {
                        if (tick - at[0] < 3) return false;
                        ctx.assertTrue(claimer.getUUID().equals(a.holder()) && claimer.getUUID().equals(a.leader), "the claimer leads");
                        GtBots.spawn(server, holder, holderId, ctx.absoluteVec(new Vec3(15.5, 1, 10.5)), 0, 0, ctx.getLevel().dimension().identifier());
                        phase[0] = 5;
                    }
                    case 5 -> {
                        if (h == null || h.tickCount < 5) return false;
                        // 他的 playerdata 里有旧的那枚；没读回来时（夹具）放一枚同样的
                        if (!anyToken(h)) h.getInventory().add(old[0].copy());
                        at[0] = tick;
                        phase[0] = 6;
                    }
                    default -> {
                        if (tick - at[0] < 3) return false;
                        ctx.assertTrue(!anyToken(h), "the old token he came back with is swept");
                        ctx.assertTrue(claimer.getUUID().equals(a.holder()) && claimer.getUUID().equals(a.leader), "the claimer still leads");
                        finish.run();
                        return true;
                    }
                }
                return false;
            } catch (RuntimeException failed) {
                finish.run();
                throw failed;
            }
        });
    }

    /** 首领带着信物下线、服务器照常运行：已出场的 Bot 一直在场（量到中断批次的 600 tick 之后），只有待命区的被遣散 */
    @GameTest(environment = "fakesoldiers-gametest:ac_tokoff_fielded", structure = "fakesoldiers-gametest:arena", maxTicks = 1200)
    public void fieldedBotsStayWhenTheLeaderLogsOut(GameTestHelper ctx) {
        String holder = "gt_tokoff_f";
        UUID holderId = UUIDUtil.createOfflinePlayerUUID(holder);
        int[] phase = {0}, at = {0};
        String[] names = new String[3];
        LeaderPanelGameTests.run(ctx, "gt_tokoff_b", (first, tick) -> {
            if (tick < 3) return false;
            MinecraftServer server = ctx.getLevel().getServer();
            LeaderArmy a = LeaderArmy.nul();
            Runnable finish = () -> TokenStateGameTests.end(ctx, List.of(), List.of(), List.of(holderId), holder);
            try {
                ServerPlayer h = server.getPlayerList().getPlayerByName(holder);
                switch (phase[0]) {
                    case 0 -> {
                        GtBots.spawn(server, holder, holderId, ctx.absoluteVec(new Vec3(15.5, 1, 10.5)), 0, 0, ctx.getLevel().dimension().identifier());
                        phase[0] = 1;
                    }
                    case 1 -> {
                        if (h == null || h.tickCount < 5) return false;
                        h.getInventory().clearContent();
                        h.getInventory().setItem(9, first.getInventory().removeItemNoUpdate(tokenSlot(first)));
                        at[0] = tick;
                        phase[0] = 2;
                    }
                    case 2 -> {
                        if (tick - at[0] < 3) return false;
                        ctx.assertTrue(holderId.equals(a.leader), "fixture: the other player leads");
                        for (int i = 0; i < names.length; i++) {
                            ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(14.5 + i * 3, 1, 20.5)), 0,
                                    io.github.noncontextual.playerecho.army.TroopFixture.SOLDIER, holderId, true, 4), "staged spawn");
                            names[i] = BotSpawning.lastSpawned;
                        }
                        phase[0] = 3;
                    }
                    case 3 -> {
                        for (String n : names) {
                            ServerPlayer b = server.getPlayerList().getPlayerByName(n);
                            if (b == null || b.tickCount < 5) return false;
                        }
                        for (int i = 0; i < 2; i++)
                            ctx.assertTrue(BotSpawning.release(server, names[i], ctx.getLevel(), ctx.absoluteVec(new Vec3(12.5 + i * 3, 1, 14.5)), 0, null), "release");
                        at[0] = tick;
                        phase[0] = 4;
                    }
                    case 4 -> {
                        if (tick - at[0] < 40) return false;
                        CritFixGameTests.kill(ctx, holder);
                        at[0] = tick;
                        phase[0] = 5;
                    }
                    default -> {
                        int since = tick - at[0];
                        if (since < 5) return false;
                        for (int i = 0; i < 2; i++) ctx.assertTrue(server.getPlayerList().getPlayerByName(names[i]) != null,
                                "fielded Bot " + names[i] + " went offline " + since + " ticks after the leader logged out");
                        ctx.assertTrue(server.getPlayerList().getPlayerByName(names[2]) == null, "the staged Bot is dismissed with the leader");
                        if (since < 700) return false;
                        finish.run();
                        return true;
                    }
                }
                return false;
            } catch (RuntimeException failed) {
                finish.run();
                throw failed;
            }
        });
    }
}
