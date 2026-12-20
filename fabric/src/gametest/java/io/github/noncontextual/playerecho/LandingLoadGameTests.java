package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.brain.BrainSystem;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import java.util.*;
import io.github.noncontextual.playerecho.brain.core.Prof;

/**
 * 测量（11-16 Cerise 反馈「放完兵以后会突然变卡，而且是百分百的」：0.9.6.1 珍珠投送 115 名落在首领身边后服务端 198 / 306 / 414 ms/tick）：
 * 平地上一名首领，N 名自己的兵（每 10 名 1 指挥官 1 将军，其余士兵）一次生成在他身边 3–8 格。从兵全上线起量 MEASURE tick 的服务端每 tick 墙钟
 * 与 BrainSystem 分段，打印头 60 tick 的逐 tick 曲线。只量不判（required = false）。-Dplayerecho.gtLandN 改人数
 */
public class LandingLoadGameTests {
    private static final int MEASURE = 400;
    private static final Map<MinecraftServer, long[]> RUN = new IdentityHashMap<>();
    private static final Map<MinecraftServer, long[]> STARTED = new IdentityHashMap<>();
    // 计时钩子经 TickClock 排在本模组大脑之后（静态块直接 register 时开发环境的模组初始化次序会让 END 早于大脑，ms/tick 漏掉兵决策）
    static {
        TickClock.start(s -> { if (RUN.containsKey(s)) STARTED.put(s, new long[]{System.nanoTime()}); });
        TickClock.end(s -> {
            long[] out = RUN.get(s), t = STARTED.get(s);
            if (out == null || t == null) return;
            int i = (int) out[MEASURE];
            if (i < MEASURE) { out[i] = System.nanoTime() - t[0]; out[MEASURE]++; }
        });
    }

    /** 分段累计里最大的 k 段（每 tick 平均，ticks 个 tick 摊） */
    static String top(Map<String, long[]> prof, int ticks, int k) {
        List<Map.Entry<String, long[]>> rows = new ArrayList<>(prof.entrySet());
        rows.sort((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
        StringBuilder sb = new StringBuilder();
        for (var e : rows.subList(0, Math.min(k, rows.size())))
            sb.append(String.format(Locale.ROOT, " %s=%.0fus/tick(%d calls)", e.getKey(), e.getValue()[0] / 1e3 / ticks, e.getValue()[1] / ticks));
        return sb.toString();
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_landing_load", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3000, required = false)
    public void landing_load(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 8411);
        SoldierGameTests.arena(ctx, 4);
        MinecraftServer server = ctx.getLevel().getServer();
        int n = Integer.getInteger("playerecho.gtLandN", 115);
        String leader = "gt_land_lead";
        Vec3 home = new Vec3(40.5, 1, 40.5), abs = ctx.absoluteVec(home);
        GtBots.spawn(server, leader, abs, 0, 0, ctx.getLevel().dimension().identifier());
        boolean[] spawned = {false};
        long[] begin = {-1};
        Random r = new Random(8411);
        String[] early = {null};
        ctx.failIfEver(() -> {
            ServerPlayer m = server.getPlayerList().getPlayerByName(leader);
            if (m == null) return;
            if (!spawned[0]) {
                spawned[0] = true;
                for (int i = 0; i < n; i++) {
                    double a = r.nextDouble() * Math.PI * 2, d = 3 + r.nextDouble() * 5;
                    TroopFixture rank = i % 10 == 0 ? TroopFixture.COMMANDER : i % 10 == 1 ? TroopFixture.GENERAL : TroopFixture.SOLDIER;
                    SoldierGameTests.spawn(ctx, home.add(Math.cos(a) * d, 0, Math.sin(a) * d), 0f, rank, m.getUUID());
                }
                return;
            }
            if (begin[0] < 0) {
                if (NullArmy.soldiers().size() < n) {
                    ctx.assertTrue(ctx.getTick() < 2000, "fixture did not finish joining: " + NullArmy.soldiers().size() + " of " + n);
                    return;
                }
                begin[0] = ctx.getTick();
                Prof.PROF.clear();
                Prof.profile = true;
                RUN.put(server, new long[MEASURE + 1]);
                return;
            }
            long[] out = RUN.get(server);
            if (out != null && out[MEASURE] >= 20 && early[0] == null) {
                early[0] = top(Prof.PROF, 20, 80);
                SoldierGameTests.log("LANDING-LOAD first 20 ticks sections:%s", early[0]);
            }
            if (out == null || out[MEASURE] < MEASURE) return;
            Prof.profile = false;
            RUN.remove(server);
            STARTED.remove(server);
            StringBuilder head = new StringBuilder();
            for (int i = 0; i < 60; i++) head.append(String.format(Locale.ROOT, "%.0f ", out[i] / 1e6));
            long[] t = Arrays.copyOf(out, MEASURE);
            Arrays.sort(t);
            int over50 = 0;
            for (long v : t) if (v > 50_000_000L) over50++;
            List<Map.Entry<String, long[]>> rows = new ArrayList<>(Prof.PROF.entrySet());
            rows.sort((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
            StringBuilder sb = new StringBuilder();
            for (var e : rows.subList(0, Math.min(80, rows.size())))
                sb.append(String.format(Locale.ROOT, " %s=%.0fus/tick(%.1fus/call,max?)", e.getKey(), e.getValue()[0] / 1e3 / MEASURE, e.getValue()[0] / 1e3 / Math.max(1, e.getValue()[1])));
            SoldierGameTests.log("LANDING-LOAD n=%d alive=%d tick ms p50=%.1f p95=%.1f p99=%.1f max=%.1f over50=%d/%d; first 60 ticks ms: %s; sections:%s", n, NullArmy.soldiers().size(),
                    t[MEASURE / 2] / 1e6, t[(int) (MEASURE * .95)] / 1e6, t[(int) (MEASURE * .99)] / 1e6, t[MEASURE - 1] / 1e6, over50, MEASURE, head, sb);
            if (server.getPlayerList().getPlayerByName(leader) != null) GtBots.kill(server, leader);
            SoldierGameTests.finish(ctx);
        });
    }
}
