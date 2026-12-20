package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.BotInput;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * replay_fix_1121 A1（录像 2026-11-21T14_05_24 t0–3200 / t5000–10700）：一群兵困在山体里一处 2 格高的死胡同，目标在山另一侧、比他们低，
 * 能走的路要先往上翻过山脊（比起点高 17 格，超出只走路搜索的 ±8 高度盒）。兵 staged 生成、驱动每 tick 调 nav().moveTo（同 TerrainRunGameTests）。
 * 场地 arena_tall：地面 y = 0；山体 x 20..75 全宽，西坡 1:1 升到 x 46..50 的山脊（顶 y 26）、东坡 1:1 降下；
 * 死胡同 = x 52..66、z 36..44、y 10..11 的空腔（x ≥ 65 露天，向东出口），目标 (5.5, 1, 40.5)。
 * 判：LIMIT tick 内到目标 6 格内的兵 ≥ 3/4；任一时刻 200 tick 没动过 1 格、仍在空腔里的兵 ≤ 3（不挤着挖）。
 */
public class DigCrowdGameTests {
    static final int N = Integer.getInteger("playerecho.gtDigCrowdN", 40), LIMIT = 2000, STILL = 100;
    static final Vec3 GOAL = new Vec3(5.5, 1, 40.5);
    private static final Map<String, MinecraftServer> DRIVES = new ConcurrentHashMap<>();
    private static boolean registered;

    static int top(int x) {
        if (x < 20 || x > 75) return 0;
        if (x <= 45) return x - 19;
        if (x <= 50) return 26;
        return 26 - (x - 50);
    }

    static boolean inPocket(Vec3 rel) {
        return rel.x >= 51 && rel.x <= 66 && rel.z >= 35 && rel.z <= 45 && rel.y >= 9.5 && rel.y <= 12;
    }

    /** 脚在山体表面以下（空腔或挖出的洞里） */
    static boolean underground(Vec3 rel) {
        return rel.y < top((int) Math.floor(rel.x)) + 0.5;
    }

    private static void register() {
        if (registered) return;
        registered = true;
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            for (var e : DRIVES.entrySet()) {
                if (e.getValue() != server) continue;
                BotUnit unit = NullArmy.units().get(e.getKey());
                ServerPlayer body = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
                if (body == null || !body.isAlive()) {
                    DRIVES.remove(e.getKey());
                    continue;
                }
                Vec3 dest = DEST.get(e.getKey());
                if (dest == null) continue;
                BotInput.of(body).release(body);
                unit.nav().leaderTrip(false, null, -1);
                unit.nav().moveTo(body, unit.st, dest, true, null, null, true);
            }
        });
    }

    static int stone(GameTestHelper ctx) {
        int n = 0;
        for (int x = 20; x <= 75; x++) for (int z = 0; z < 80; z++) for (int y = 1; y <= top(x); y++)
            if (ctx.getBlockState(new BlockPos(x, y, z)).is(Blocks.STONE)) n++;
        return n;
    }

    private static final Map<String, Vec3> DEST = new ConcurrentHashMap<>();

    @GameTest(environment = "fakesoldiers-gametest:ac_rfa_dig", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2400)
    public void ac_rfa_dig_crowd_over_ridge(GameTestHelper ctx) {
        run(ctx, 112101, false);
    }

    /** 同场地，空腔东口封死（录像 #2 的封闭洞）：只能挖出去；判到达 ≥ 3/4，不判静止（排队的兵本就站着） */
    @GameTest(environment = "fakesoldiers-gametest:ac_rfa_dig", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2400)
    public void ac_rfa_dig_crowd_sealed(GameTestHelper ctx) {
        run(ctx, 112102, true);
    }

    private static void run(GameTestHelper ctx, long seed, boolean sealed) {
        SoldierGameTests.reset(ctx, seed);
        SoldierGameTests.arena(ctx, 40);
        MinecraftServer server = ctx.getLevel().getServer();
        String dim = ctx.getLevel().dimension().identifier().toString();
        for (int x = 20; x <= 75; x++) {
            BlockPos a = ctx.absolutePos(new BlockPos(x, 1, 0)), b = ctx.absolutePos(new BlockPos(x, top(x), 79));
            SoldierGameTests.command(server, String.format(Locale.ROOT, "execute in %s run fill %d %d %d %d %d %d minecraft:stone", dim, a.getX(), a.getY(), a.getZ(), b.getX(), b.getY(), b.getZ()));
        }
        for (int x = 52; x <= (sealed ? 63 : 66); x++) for (int z = 36; z <= 44; z++) for (int y = 10; y <= 11; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.AIR);
        int[] stoneAtStart = {-1};
        register();
        List<String> names = new ArrayList<>();
        for (int i = 0; i < N; i++) {
            Vec3 at = new Vec3(53.5 + 1.5 * (i % 8), 10, 36.5 + 1.6 * (i / 8));
            if (!GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(at), 90f, TroopFixture.SOLDIER, null, true))
                throw SoldierGameTests.error(ctx, "BotSpawning.spawn refused");
            names.add(BotSpawning.lastSpawned);
        }
        Map<String, Vec3[]> hist = new HashMap<>();
        Map<String, Integer> still = new HashMap<>();
        long[] t0 = {-1};
        int[] maxStuck = {0}, maxStuckAt = {-1};
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            if (t0[0] < 0) {
                for (String n : names) {
                    BotUnit u = NullArmy.units().get(n);
                    ServerPlayer p = u == null ? null : server.getPlayerList().getPlayer(u.id);
                    if (p == null || p.tickCount < 3) return;
                }
                for (String n : names) {
                    BotUnit u = NullArmy.units().get(n);
                    ServerPlayer p = server.getPlayerList().getPlayer(u.id);
                    // staged standby is a spectator since 081a7b60e (owner 11-29): spectators pass through stone and never dig
                    io.github.noncontextual.playerecho.deploy.Staging.clearProtection(p);
                    DigGameTests.pickaxeInHotbar(ctx, p);
                    DEST.put(n, ctx.absoluteVec(GOAL));
                    DRIVES.put(n, server);
                }
                stoneAtStart[0] = stone(ctx);
                t0[0] = ctx.getTick();
                return;
            }
            int t = (int) (ctx.getTick() - t0[0]);
            int arrived = 0, stuck = 0, inPocket = 0;
            List<String> who = new ArrayList<>();
            for (String n : names) {
                BotUnit u = NullArmy.units().get(n);
                ServerPlayer p = u == null ? null : server.getPlayerList().getPlayer(u.id);
                if (p == null) continue;
                Vec3 rel = ctx.relativeVec(p.position());
                if (Math.hypot(rel.x - GOAL.x, rel.z - GOAL.z) <= 6 && Math.abs(rel.y - GOAL.y) <= 2) arrived++;
                Vec3[] h = hist.computeIfAbsent(n, k -> new Vec3[STILL]);
                Vec3 old = h[t % STILL];
                h[t % STILL] = rel;
                if (inPocket(rel)) inPocket++;
                if (old != null && old.distanceTo(rel) < 1 && underground(rel)) {
                    stuck++;
                    var in = io.github.noncontextual.playerecho.input.BotInput.of(p);
                    who.add(String.format(Locale.ROOT, "%s@(%.1f,%.1f,%.1f) nav[%s] move=%s:%d/%d refused=%s look=%s mining=%s", n, rel.x, rel.y, rel.z, u.nav().idleDebug(server.getTickCount()), in.moveBy, in.forward, in.strafe, in.walkRefused, in.lookBy, ((io.github.noncontextual.playerecho.mixin.ServerPlayerInteractionManagerAccessor) p.gameMode).fakesoldiers$mining()));
                }
            }
            if (stuck > maxStuck[0]) {
                maxStuck[0] = stuck;
                maxStuckAt[0] = t;
                if (stuck > 3) SoldierGameTests.log("AC-RFA-DIG sealed=%s t=%d still %d: %s", sealed, t, stuck, String.join("; ", who));
            }
            if (t % 100 == 0) {
                SoldierGameTests.log("AC-RFA-DIG sealed=" + sealed + " t=%d arrived=%d/%d inPocket=%d stuck%d=%d maxStuck=%d@%d mined=%d", t, arrived, N, inPocket, STILL, stuck, maxStuck[0], maxStuckAt[0], stoneAtStart[0] - stone(ctx));
            }
            if (arrived * 4 >= N * 3 || t >= LIMIT) {
                done[0] = true;
                for (String n : names) { DRIVES.remove(n); DEST.remove(n); }
                SoldierGameTests.log("AC-RFA-DIG end sealed=%s t=%d arrived=%d/%d maxStuck=%d@%d mined=%d", sealed, t, arrived, N, maxStuck[0], maxStuckAt[0], stoneAtStart[0] - stone(ctx));
                ctx.assertTrue(arrived * 4 >= N * 3, "AC-RFA-DIG: only " + arrived + "/" + N + " reached the goal over the ridge in " + t + " ticks");
                if (!sealed) ctx.assertTrue(maxStuck[0] <= 3, "AC-RFA-DIG: " + maxStuck[0] + " soldiers sat still " + STILL + " ticks underground at t=" + maxStuckAt[0]);
                SoldierGameTests.finish(ctx);
            }
        });
    }
}
