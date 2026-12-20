package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.brain.assign.Repertoire;
import io.github.noncontextual.playerecho.brain.data.Difficulty;
import io.github.noncontextual.playerecho.dev.BenchStats;
import io.github.noncontextual.playerecho.dev.PvpBench;
import io.github.noncontextual.playerecho.dev.TapeRecorder;
import io.github.noncontextual.playerecho.unit.MacePack;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * UT1206 U2 取证（docs/waves/UT1206.md「U2 复现与实施」）：B 站反馈输入 = 难度 5（tier.perfect）+ 全技能，两名 NULL 指挥官按真实出兵路径生成
 * （BotSpawning.spawn 指挥官、自带 kit 与习惯，不用 tier:mace 档案覆盖），互为敌对对打 ROUND tick。按兵记风弹锤（windJumpSmash:*）与烟花锤（elytraDive）
 * 宏段：开场 tick、退出结局、段内锤击出手数；数 40 tick 内 A→B→A、开场后未出手就退出、手持风弹 ↔ 烟花 10 tick 内往返。不是门槛（required = false）。
 */
public class U2CommanderGameTests {
    static final int ROUND = 2400, MAX_TICKS = 6000, JOIN_AGE = 80, JOIN_TIMEOUT = 600, BOUNCE = 40, FLIP = 10;
    static final String TEAM_A = "u2_a", TEAM_B = "u2_b", KIT = "mctiers:mace.standard";
    static final Vec3 SPAWN_A = new Vec3(32.5, 1, 40.5), SPAWN_B = new Vec3(48.5, 1, 40.5);

    @GameTest(environment = "fakesoldiers-gametest:u2_commander_perfect_full", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void u2_commander_perfect_full(GameTestHelper ctx) {
        duel(ctx, "u2_commander_perfect_full", TroopFixture.COMMANDER, 12071);
    }

    /** 对手换成地面近战的 NULL 士兵（同难度 5 + 全技能，自带 kit）：指挥官对地面移动目标 */
    @GameTest(environment = "fakesoldiers-gametest:u2_commander_vs_soldier", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void u2_commander_vs_soldier(GameTestHelper ctx) {
        duel(ctx, "u2_commander_vs_soldier", TroopFixture.SOLDIER, 12072);
    }

    private static void duel(GameTestHelper ctx, String label, io.github.noncontextual.playerecho.army.TroopFixture opp, long seed) {
        SoldierGameTests.reset(ctx, seed);
        MinecraftServer server = ctx.getLevel().getServer();
        NullMirrorGameTests.arena(ctx);
        PvpBenchGameTests.clearLoose(ctx);
        PvpBench.team(server, TEAM_A, ChatFormatting.RED);
        PvpBench.team(server, TEAM_B, ChatFormatting.BLUE);
        GtFixtures.enemyTeam(TEAM_A, true);
        GtFixtures.enemyTeam(TEAM_B, true);
        Difficulty.Preset diff0 = Difficulty.current();
        Repertoire.Option rep0 = Repertoire.stored();
        Runnable restore = () -> {Difficulty.set(diff0); Repertoire.set(rep0);};
        Path tape = BenchStats.dir().resolve(label + ".csv");
        SoldierGameTests.nameSeed(ctx, label);
        ServerPlayer[] bots = new ServerPlayer[2];
        List<Track> all = new ArrayList<>();
        Track[] tr = new Track[2];
        java.util.Set<java.util.UUID> used = new java.util.HashSet<>();
        // 阶段（0 出兵 / 1 等上线 / 2 对打 / 3 收完）、进入本阶段的 tick、已配置、累计对打 tick、第几局
        long[] st = {0, ctx.getTick(), 0, 0, 0};
        ctx.failIfEver(() -> {
            long now = ctx.getTick();
            if (st[0] == 3) return;
            if (st[0] == 0) {
                if (now - st[1] < 20) return;
                Difficulty.set(Difficulty.Preset.PERFECT);
                Repertoire.set(Repertoire.of("full"));
                SoldierGameTests.spawnHeld(ctx, SPAWN_A, -90f, TroopFixture.COMMANDER, null);
                SoldierGameTests.spawnHeld(ctx, SPAWN_B, 90f, opp, null);
                st[0] = 1;
                st[1] = now;
                st[2] = 0;
                return;
            }
            if (st[0] == 1) {
                if (now - st[1] >= JOIN_TIMEOUT) restore.run();
                ctx.assertTrue(now - st[1] < JOIN_TIMEOUT, "u2 commanders did not join within " + JOIN_TIMEOUT + " ticks");
                if (st[2] == 0) {
                    List<ServerPlayer> units = new ArrayList<>();
                    for (ServerPlayer p : server.getPlayerList().getPlayers())
                        if (p.isAlive() && !used.contains(p.getUUID()) && NullArmy.unitOf(p) != null) units.add(p);
                    if (units.size() < 2) return;
                    units.sort((a, b) -> Double.compare(a.getX(), b.getX()));
                    bots[0] = units.get(0);
                    bots[1] = units.get(1);
                    restore.run();
                    PvpBench.configure(bots[0], TEAM_A, bots[1].getUUID());
                    PvpBench.configure(bots[1], TEAM_B, bots[0].getUUID());
                    st[2] = 1;
                    for (int i = 0; i < 2; i++) {
                        ServerPlayer p = bots[i];
                        used.add(p.getUUID());
                        tr[i] = null;
                        if (MacePack.LIVE.get(p.getUUID()) == null) continue;
                        tr[i] = new Track(p.getName().getString() + "#" + st[4]);
                        all.add(tr[i]);
                        var h = NullArmy.unitOf(p).habits.profile();
                        SoldierGameTests.log("[u2] %s perfect=%s base=%s maceSmash=%s glide=%s firework=%s windThrow=%s opener elytra=%s windJump=%s pearlWind=%s afterLift=%s",
                                tr[i].name, h.num("tier.perfect", 0), h.num("tier.base", -1), h.num("tier.maceSmash", -1), h.num("tier.glide", -1),
                                h.num("tier.firework", -1), h.num("tier.windThrow", -1), h.num("mace.opener.elytra", -1), h.num("mace.opener.windJump", -1),
                                h.num("mace.opener.pearlWind", -1), h.num("firework.afterLift", -1));
                    }
                }
                if (bots[0].tickCount < JOIN_AGE || bots[1].tickCount < JOIN_AGE) return;
                for (ServerPlayer p : bots) PvpBench.release(p);
                if (st[4] == 0) {
                    try {
                        ctx.assertTrue(TapeRecorder.startAuto(tape), "another tape is recording; u2 tape not started");
                    } catch (IOException e) {
                        throw new IllegalStateException("u2 tape " + tape, e);
                    }
                }
                st[0] = 2;
                st[1] = now;
                return;
            }
            long t = st[3]++;
            boolean dead = false;
            for (int i = 0; i < 2; i++) {
                ServerPlayer p = bots[i];
                if (!p.isAlive() || p.isRemoved()) {dead = true; continue;}
                MacePack pack = MacePack.LIVE.get(p.getUUID());
                if (pack != null && tr[i] != null) tr[i].tick(t, p, pack);
            }
            if (!dead && st[3] < ROUND) return;
            for (int i = 0; i < 2; i++) if (tr[i] != null) tr[i].close(t);
            SoldierGameTests.log("[u2] round %d end at fight tick %d (round %d t) alive=%s/%s", st[4], st[3], now - st[1], bots[0].isAlive(), bots[1].isAlive());
            for (ServerPlayer p : bots) PvpBench.dismiss(server, p.getName().getString());
            st[4]++;
            if (st[3] < ROUND) {
                st[0] = 0;
                st[1] = now;
                return;
            }
            TapeRecorder.stopAuto();
            st[0] = 3;
            int[] sum = new int[6];
            for (Track k : all) {
                int[] r = k.report();
                for (int j = 0; j < sum.length; j++) sum[j] += r[j];
            }
            SoldierGameTests.log("[u2] TOTAL fightTicks=%d rounds=%d wind=%d elytra=%d bounce40=%d noHit=%d switchNoHit=%d heldFlip10=%d tape=%s",
                    st[3], st[4], sum[0], sum[1], sum[2], sum[3], sum[4], sum[5], tape);
            GtFixtures.enemyTeam(TEAM_A, false);
            GtFixtures.enemyTeam(TEAM_B, false);
            SoldierGameTests.finish(ctx);
        });
    }

    /** 宏段：键、开场 tick、结束 tick、结局、段内锤击出手数 */
    record Seg(String key, long start, long end, String exit, int swings) {}

    static final class Track {
        final String name;
        Track(String name) {this.name = name;}
        final List<Seg> segs = new ArrayList<>();
        final Map<String, Integer> phases = new TreeMap<>();
        String curKey;
        long curStart;
        int curSwings0, curHit0;
        String held, prevHeld;
        long heldAt, prevHeldAt;
        int flips;

        static String macro(String state) {
            if (state.startsWith("windJumpSmash:") || state.startsWith("elytraDive") || state.startsWith("pearlWind:")) {
                int a = state.indexOf(':');
                return state.startsWith("elytraDive") ? "elytraDive" : state.substring(0, state.indexOf(':', a + 1) < 0 ? state.length() : state.indexOf(':', a + 1));
            }
            return null;
        }

        void tick(long t, ServerPlayer p, MacePack pack) {
            String state = pack.slot.state();
            phases.merge(state, 1, Integer::sum);
            String key = pack.slot.busy() ? macro(state) : null;
            int swings = pack.smash == null ? 0 : pack.smash.swings(), hit = p.getLastHurtMobTimestamp();
            if (curKey != null && !curKey.equals(key)) {
                segs.add(new Seg(curKey, curStart, t, pack.slot.last(), swings - curSwings0 + (hit != curHit0 ? 1 : 0)));
                curKey = null;
            }
            if (key != null && curKey == null) {
                curKey = key;
                curStart = t;
                curSwings0 = swings;
                curHit0 = hit;
            }
            String item = BuiltInRegistries.ITEM.getKey(p.getMainHandItem().getItem()).getPath();
            if (!item.equals(held)) {
                // 风弹 ↔ 烟花 往返：A（t0）→ B → A，A 两次相隔 ≤ FLIP
                if (prevHeld != null && prevHeld.equals(item) && held != null && (item.equals("wind_charge") && held.equals("firework_rocket") || item.equals("firework_rocket") && held.equals("wind_charge"))
                        && t - prevHeldAt <= FLIP) flips++;
                prevHeld = held;
                prevHeldAt = heldAt;
                held = item;
                heldAt = t;
            }
        }

        static boolean pair(String a, String b) {
            boolean wa = a.startsWith("windJumpSmash"), wb = b.startsWith("windJumpSmash");
            return wa && b.equals("elytraDive") || a.equals("elytraDive") && wb;
        }

        void close(long t) {
            if (curKey != null) segs.add(new Seg(curKey, curStart, t, "open", 0));
            curKey = null;
        }

        /** wind, elytra, bounce40, noHit, switchNoHit, heldFlip10 */
        int[] report() {
            int wind = 0, elytra = 0, bounce = 0, noSwing = 0, switchNoSwing = 0;
            for (int i = 0; i < segs.size(); i++) {
                Seg s = segs.get(i);
                if (s.key.startsWith("windJumpSmash")) wind++;
                if (s.key.equals("elytraDive")) elytra++;
                boolean target = s.key.startsWith("windJumpSmash") || s.key.equals("elytraDive");
                if (target && s.swings == 0) noSwing++;
                if (target && s.swings == 0 && i + 1 < segs.size() && pair(s.key, segs.get(i + 1).key)) switchNoSwing++;
                if (i + 2 < segs.size() && pair(s.key, segs.get(i + 1).key) && pair(segs.get(i + 1).key, segs.get(i + 2).key)
                        && segs.get(i + 2).start - s.start <= BOUNCE) bounce++;
            }
            Map<String, Integer> exits = new TreeMap<>();
            for (Seg s : segs) exits.merge(s.key + "=" + s.exit.substring(s.exit.lastIndexOf(':') + 1) + (s.swings == 0 ? "/0" : "/act"), 1, Integer::sum);
            SoldierGameTests.log("[u2] %s segs=%d wind=%d elytra=%d bounce40=%d noHit=%d switchNoHit=%d heldFlip10=%d exits=%s",
                    name, segs.size(), wind, elytra, bounce, noSwing, switchNoSwing, flips, exits);
            StringBuilder b = new StringBuilder();
            phases.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).limit(12).forEach(e -> b.append(e.getKey()).append('=').append(e.getValue()).append(' '));
            SoldierGameTests.log("[u2] %s phases %s", name, b);
            StringBuilder q = new StringBuilder();
            for (Seg s : segs) q.append(s.start).append(':').append(s.key).append('>').append(s.end).append(':').append(s.exit.substring(s.exit.lastIndexOf(':') + 1)).append('/').append(s.swings).append(' ');
            SoldierGameTests.log("[u2] %s segs %s", name, q);
            return new int[]{wind, elytra, bounce, noSwing, switchNoSwing, flips};
        }
    }
}
