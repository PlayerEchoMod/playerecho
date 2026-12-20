package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.BotInput;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * research/airborne：平地上按路标赶路（直走 / 45° 转弯 / 90° 转弯），10 名兵各走一条互不相交的 L 形道，只量不判。
 * 驱动同 TerrainRunGameTests（staged 兵、每 tick 末 nav().moveTo(当前路标, 疾跑)），但保留每兵的步态（Gait），风格按 ac_follow_gait 的份额钉住。
 * 到了拐点（水平 1.5 格内）换下一个路标。结束时 {@link AirTally} 报「腾空不疾跑」的来源拆解
 */
public class AirborneGameTests {
    private static final String[] MIX = {"walk", "walk", "sprint", "sprint", "sprint", "mixed", "mixed", "mixed", "sprintJump", "sprintJump"};
    private static final Map<String, Route> ROUTES = new ConcurrentHashMap<>();
    private static boolean driverRegistered;

    private static final class Route {
        final MinecraftServer server;
        final List<Vec3> pts;
        int i;

        Route(MinecraftServer server, List<Vec3> pts) {
            this.server = server;
            this.pts = pts;
        }
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_follow_gait", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void airborne_straight(GameTestHelper ctx) {
        run(ctx, 7101, "straight", 0);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_follow_gait", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void airborne_turn45(GameTestHelper ctx) {
        run(ctx, 7102, "turn45", 45);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_follow_gait", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void airborne_turn90(GameTestHelper ctx) {
        run(ctx, 7103, "turn90", 90);
    }

    /** 直走过一级级 1 格的台阶：沿 x 高度 0 → 1 → 2 → 1 → 0 → 1 → 0 → 1 → 0（每级 8 格），横跨全部道 */
    @GameTest(environment = "fakesoldiers-gametest:ac_follow_gait", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void airborne_steps(GameTestHelper ctx) {
        run(ctx, 7104, "steps", -1);
    }

    private static final int[] STEPS = {0, 1, 2, 1, 0, 1, 0, 1, 0};

    private static void steps(GameTestHelper ctx) {
        for (int x = 12; x < 80; x++) {
            int h = STEPS[Math.min(STEPS.length - 1, (x - 12) / 8 + 1)];
            for (int z = 0; z < 80; z++) for (int y = 1; y <= h; y++) ctx.setBlock(new net.minecraft.core.BlockPos(x, y, z), net.minecraft.world.level.block.Blocks.STONE);
        }
    }

    private static void registerDriver() {
        if (driverRegistered) return;
        driverRegistered = true;
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            for (var e : ROUTES.entrySet()) {
                Route r = e.getValue();
                if (r.server != server) continue;
                BotUnit unit = NullArmy.units().get(e.getKey());
                ServerPlayer body = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
                if (body == null || !body.isAlive()) {
                    ROUTES.remove(e.getKey());
                    continue;
                }
                Vec3 to = r.pts.get(r.i);
                if (r.i + 1 < r.pts.size() && Math.hypot(to.x - body.getX(), to.z - body.getZ()) < 1.5) to = r.pts.get(++r.i);
                BotInput.of(body).release(body);
                unit.nav().moveTo(body, unit.st, to, true, null, null, false);
            }
        });
    }

    /** 第 k 条道：起点 (4, 4 + 3k) 往 +x 到拐点 (44 − 3k, 4 + 3k)，再按 turn 度（0 = 不转）往 +z 方向偏走 24 格；道两两不相交 */
    private static List<Vec3> lane(GameTestHelper ctx, int k, int turn) {
        List<Vec3> pts = new ArrayList<>();
        double cz = 4.5 + 3 * k, cx = 44.5 - 3 * k;
        double a = Math.toRadians(turn);
        if (turn <= 0) {
            pts.add(ctx.absoluteVec(new Vec3(74.5, turn < 0 ? 1 + STEPS[STEPS.length - 1] : 1, cz)));
        } else {
            pts.add(ctx.absoluteVec(new Vec3(cx, 1, cz)));
            pts.add(ctx.absoluteVec(new Vec3(cx + 24 * Math.cos(a), 1, cz + 24 * Math.sin(a))));
        }
        return pts;
    }

    private static void run(GameTestHelper ctx, long seed, String tag, int turn) {
        SoldierGameTests.reset(ctx, seed);
        SoldierGameTests.arena(ctx, 4);
        if (turn < 0) steps(ctx);
        registerDriver();
        MinecraftServer server = ctx.getLevel().getServer();
        List<String> names = new ArrayList<>();
        for (int k = 0; k < MIX.length; k++) {
            if (!GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(4.5, 1, 4.5 + 3 * k)), -90f, TroopFixture.SOLDIER, null, true))
                throw SoldierGameTests.error(ctx, "BotSpawning.spawn refused");
            names.add(BotSpawning.lastSpawned);
        }
        AirTally tally = new AirTally();
        long[] t0 = {-1};
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            if (t0[0] < 0) {
                for (String n : names) {
                    BotUnit u = NullArmy.units().get(n);
                    ServerPlayer p = u == null ? null : server.getPlayerList().getPlayer(u.id);
                    // staged standby is a spectator above the spawn point since 081a7b60e (owner 11-29); the driver needs a survival body on the ground
                    if (p != null && p.isSpectator()) io.github.noncontextual.playerecho.deploy.Staging.clearProtection(p);
                    if (p == null || p.tickCount < 3 || !p.onGround()) return;
                }
                for (int k = 0; k < names.size(); k++) {
                    BotUnit u = NullArmy.units().get(names.get(k));
                    ServerPlayer p = server.getPlayerList().getPlayer(u.id);
                    SoldierGameTests.habits(p).override("gait.style", MIX[k]);
                    ROUTES.put(names.get(k), new Route(server, lane(ctx, k, turn)));
                }
                t0[0] = ctx.getTick();
                return;
            }
            int arrived = 0;
            for (String n : names) {
                BotUnit u = NullArmy.units().get(n);
                ServerPlayer p = u == null ? null : server.getPlayerList().getPlayer(u.id);
                if (p == null) continue;
                tally.sample(p);
                Route r = ROUTES.get(n);
                Vec3 end = r == null ? null : r.pts.get(r.pts.size() - 1);
                if (r == null || r.i == r.pts.size() - 1 && Math.hypot(end.x - p.getX(), end.z - p.getZ()) < 2) arrived++;
            }
            if (arrived < names.size() && ctx.getTick() - t0[0] < 1000) return;
            done[0] = true;
            for (String n : names) ROUTES.remove(n);
            tally.report(tag + " arrived=" + arrived + "/" + names.size() + " ticks=" + (ctx.getTick() - t0[0]));
            SoldierGameTests.finish(ctx);
        });
    }
}
