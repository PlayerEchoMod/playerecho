package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.dev.PvpBench;
import io.github.noncontextual.playerecho.kits.KitStore;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.world.WorldState;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.ChatFormatting;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/**
 * 贴脸举盾僵持（12-01 混战录像 report.txt #2：持剑兵面对举盾的敌人 ≥3 s 不出刀 265 段，最长例 r0943 ShoeBilly_ 单次举盾 49.4 s、对面剑兵 32.8 s 不出刀）。
 * 两名 NULL 士兵（默认 kit 拿掉斧子：剑 + 副手盾）在平地上敌对：举盾方 H 的出手偏好全部钉 0（= 录像里那段没有出手计划的持盾者，
 * 仲裁器只在出手的 T−1 松盾，没有出手计划盾就一直举着）；剑方 S 照常。S 没有斧、绕背被 H 转身跟着压成 0，对着举起的盾只剩等。
 * 断言（两人第一次进 3 格后观察 OBSERVE tick）：两人在 3.5 格内、S 一直没打中 H 的最长一段不超过 WINDOW tick；H 照常出手时（ac_shield_counter）单次举盾不超过 MAX_RAISE tick；
 * 出手钉 0 的 H 被连着砍时一直举着是对的，不限。
 * 改前三个盐：最长举盾 81 / 143 / 353 tick，盐 2 的 S 第 63 tick 打中一下后 340 tick 再没打中。
 */
public class ShieldStandoffGameTests {
    static final int JOIN_TIMEOUT = 600, JOIN_AGE = 80, WINDOW = 200, OBSERVE = 400, MAX_RAISE = 120, WINDOW_COUNTER = 60;
    static final String TEAM_H = "ss_h", TEAM_S = "ss_s";
    static final Vec3 SPAWN_H = new Vec3(36.5, 1, 40.5), SPAWN_S = new Vec3(44.5, 1, 40.5);
    static final String[] ENGAGE = {"critTiming", "sprintHit", "plainHit", "hitSelect", "tradeHit", "pCrit", "kbDisplacement", "hitBait",
            "axeBreak", "backstab", "waitOut", "stunSlam", "maceSmash"};

    @GameTest(environment = "fakesoldiers-gametest:ac_shield_standoff", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_shield_standoff(GameTestHelper ctx) {
        standoff(ctx, false);
    }

    /** 同一场景，H 照常出手、举盾熟练度最高：S 一直连砍时 H 挡下几刀后要还手，最长 WINDOW_COUNTER tick 没打中 S 算一直缩在盾后 */
    @GameTest(environment = "fakesoldiers-gametest:ac_shield_standoff", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_shield_counter(GameTestHelper ctx) {
        standoff(ctx, true);
    }

    private static void standoff(GameTestHelper ctx, boolean counter) {
        SoldierGameTests.reset(ctx, 12021);
        MinecraftServer server = ctx.getLevel().getServer();
        KitStore.removeOverride(WorldState.root(), "troop:null_soldier.spoke");
        NullMirrorGameTests.arena(ctx);
        PvpBenchGameTests.clearLoose(ctx);
        PvpBench.team(server, TEAM_H, ChatFormatting.RED);
        PvpBench.team(server, TEAM_S, ChatFormatting.BLUE);
        GtFixtures.enemyTeam(TEAM_H, true);
        GtFixtures.enemyTeam(TEAM_S, true);
        String[] names = new String[2];
        SoldierGameTests.forgetCachedIds(server);
        ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(SPAWN_H), -90f, TroopFixture.SOLDIER, null, true), "spawn H refused");
        names[0] = BotSpawning.lastSpawned;
        ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(SPAWN_S), 90f, TroopFixture.SOLDIER, null, true), "spawn S refused");
        names[1] = BotSpawning.lastSpawned;
        ServerPlayer[] bots = new ServerPlayer[2];
        // 阶段（1 等上线 / 2 对峙 / 3 收完）、进入本阶段的 tick、已配置、第一次进 3 格的 tick、第一次 S 打中 H 的 tick
        long[] st = {1, ctx.getTick(), 0, -1, -1};
        // S 打中 H 次数、H 单次举盾（S 在 3.5 格内）当前长度、最长、上一 tick H 的 hurtTime、3.5 格内没打中的当前长度、最长
        int[] n = {0, 0, 0, 0, 0, 0};
        // H 打中 S：次数、上一 tick S 的 hurtTime、3.5 格内没打中的当前长度、最长
        int[] back = {0, 0, 0, 0};
        ctx.failIfEver(() -> {
            long now = ctx.getTick();
            if (st[0] == 3) return;
            if (st[0] == 1) {
                ctx.assertTrue(now - st[1] < JOIN_TIMEOUT, "standoff bots did not join within " + JOIN_TIMEOUT + " ticks");
                for (int i = 0; i < 2; i++)
                    if (bots[i] == null) {
                        ServerPlayer p = server.getPlayerList().getPlayerByName(names[i]);
                        if (p != null && NullArmy.unitOf(p) != null) bots[i] = p;
                    }
                if (bots[0] == null || bots[1] == null) return;
                if (st[2] == 0) {
                    for (int i = 0; i < 2; i++) configure(server, bots[i], i == 0, counter);
                    st[2] = 1;
                }
                if (bots[0].tickCount < JOIN_AGE || bots[1].tickCount < JOIN_AGE) return;
                for (ServerPlayer p : bots) PvpBench.release(p);
                st[0] = 2;
                st[1] = now;
                return;
            }
            ServerPlayer h = bots[0], s = bots[1];
            ctx.assertTrue(h.isAlive() && s.isAlive(), "a bot died before the standoff was measured");
            double d = h.distanceTo(s);
            if (st[3] < 0 && d <= 3) st[3] = now;
            boolean hit = h.hurtTime > n[3] && h.getLastHurtByMob() == s;
            if (st[3] >= 0) {
                n[4] = hit || d > 3.5 ? 0 : n[4] + 1;
                n[5] = Math.max(n[5], n[4]);
            }
            if (hit) {
                n[0]++;
                if (st[4] < 0) st[4] = now;
                SoldierGameTests.log("STANDOFF hit t=%d dist=%.2f hRaising=%s hUseTicks=%d sMain=%s sPicks=%s", st[3] < 0 ? -1 : now - st[3], h.distanceTo(s),
                        h.isUsingItem(), h.getTicksUsingItem(), s.getMainHandItem().getItem(), picks(s));
            }
            n[3] = h.hurtTime;
            boolean returned = s.hurtTime > back[1] && s.getLastHurtByMob() == h;
            back[1] = s.hurtTime;
            if (returned) back[0]++;
            if (st[3] >= 0) back[3] = Math.max(back[3], back[2] = returned || d > 3.5 ? 0 : back[2] + 1);
            boolean raised = h.isUsingItem() && h.getUseItem().is(Items.SHIELD);
            if (!(raised && d <= 3.5) && n[1] >= 20) SoldierGameTests.log("STANDOFF raise end t=%d len=%d dist=%.2f", st[3] < 0 ? -1 : now - st[3], n[1], d);
            n[1] = raised && d <= 3.5 ? n[1] + 1 : 0;
            n[2] = Math.max(n[2], n[1]);
            for (ServerPlayer p : bots) if (p.getHealth() < 10) p.setHealth(p.getMaxHealth());
            if (now - st[1] > 600 && st[3] < 0) throw SoldierGameTests.error(ctx, "STANDOFF: the two never came within 3 blocks in 600 ticks");
            if (st[3] < 0 || now - st[3] < OBSERVE) return;
            st[0] = 3;
            long first = st[4] < 0 ? -1 : st[4] - st[3];
            SoldierGameTests.log("STANDOFF RESULT seed=%d H=%s S=%s hitsOnH=%d firstHitAfterClose=%d longestNoHitNear=%d longestHRaiseNearS=%d dist=%.2f",
                    SoldierGameTests.salted(12021), names[0], names[1], n[0], first, n[5], n[2], d);
            SoldierGameTests.log("STANDOFF picks S=%s H=%s", picks(s), picks(h));
            SoldierGameTests.log("STANDOFF counter=%s hitsOnS=%d longestNoCounterNear=%d", counter, back[0], back[3]);
            for (String nm : names) PvpBench.dismiss(server, nm);
            GtFixtures.enemyTeam(TEAM_H, false);
            GtFixtures.enemyTeam(TEAM_S, false);
            ctx.assertTrue(n[5] <= WINDOW, "STANDOFF: " + n[5] + " ticks within 3.5 blocks without S hitting H (line " + WINDOW + ")");
            if (counter) ctx.assertTrue(back[3] <= WINDOW_COUNTER, "STANDOFF: " + back[3] + " ticks within 3.5 blocks without H hitting back (line " + WINDOW_COUNTER + ")");
            if (counter) ctx.assertTrue(n[2] <= MAX_RAISE, "STANDOFF: H held one shield raise " + n[2] + " ticks with S within 3.5 blocks (line " + MAX_RAISE + ")");
            SoldierGameTests.finish(ctx);
        });
    }

    private static Object picks(ServerPlayer p) {
        return BrainProbe.of(NullArmy.soldier(p.getUUID())).legacy("shadow.engage.picks()", java.util.Map.class);
    }

    /** 进敌对队伍、拿掉斧子；H 的出手偏好全部钉 0 */
    private static void configure(MinecraftServer server, ServerPlayer p, boolean holder, boolean counter) {
        var board = server.getScoreboard();
        board.addPlayerToTeam(p.getScoreboardName(), board.getPlayerTeam(holder ? TEAM_H : TEAM_S));
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) if (inv.getItem(i).is(ItemTags.AXES)) inv.setItem(i, ItemStack.EMPTY);
        p.getEnderChestInventory().clearContent();
        if (!p.getOffhandItem().is(Items.SHIELD)) p.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
        BotUnit u = NullArmy.unitOf(p);
        if (holder && counter) u.habits.profile().set("tier.shieldUse", 3);
        if (holder && !counter) for (String k : ENGAGE) u.habits.profile().overridePref("engage", k, 0);
        SoldierGameTests.log("STANDOFF %s %s offhand=%s main=%s tier.backstab=%.1f", holder ? "H" : "S", p.getName().getString(),
                p.getOffhandItem().getItem(), p.getMainHandItem().getItem(), u.habits.profile().num("tier.backstab", -1));
    }
}
