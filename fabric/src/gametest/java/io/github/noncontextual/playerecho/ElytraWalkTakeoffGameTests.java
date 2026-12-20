package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.MacePack;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * wemmbu_1207 §6.1 情形 2：脚下净空不够、8 格内有起飞格 → ElytraFlight WALK 走过去再起飞（AC-ELY-WALK-1）；
 * 对照：棚大到 8 格内没有起飞格 → 不走，改别的招，不卡在棚下（AC-ELY-WALK-2）。
 * 锤兵 = 指挥官 kit 走 MacePack，偏好钉成烟花锤（forceMace），靶子是同层 28 格外不动的尸壳；玻璃顶 y = 5（脚下 4 格空，就地爬不到巡航高 12）
 */
public class ElytraWalkTakeoffGameTests {
    private static final Vec3 AT = new Vec3(20.5, 1, 40.5), FOE = new Vec3(48.5, 1, 40.5);
    private static final int ROOF_Y = 5;

    /** 5×5 棚（x 18–22, z 38–42），最近的露天格离兵 3 格 */
    @GameTest(environment = "fakesoldiers-gametest:ac_ely_walk_takeoff", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void ac_ely_walk_takeoff(GameTestHelper ctx) {
        run(ctx, 2, 5, true);
    }

    /** 20×20 棚（x 11–30, z 31–50），出生点离最近的棚外格 10 格 */
    @GameTest(environment = "fakesoldiers-gametest:ac_ely_walk_covered", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void ac_ely_walk_covered(GameTestHelper ctx) {
        run(ctx, 9, 20, false);
    }

    /** 棚 = x、z 各从出生格 − lo 起 n 格 */
    private static boolean under(Vec3 rel, int lo, int n) {
        int x0 = (int) Math.floor(AT.x) - lo, z0 = (int) Math.floor(AT.z) - lo;
        return rel.x >= x0 - 0.3 && rel.x <= x0 + n + 0.3 && rel.z >= z0 - 0.3 && rel.z <= z0 + n + 0.3;
    }

    /** 离最近的棚外格（水平）多远；用于「8 格内有没有起飞格」 */
    private static double toOpen(Vec3 rel, int lo, int n) {
        int x0 = (int) Math.floor(AT.x) - lo, z0 = (int) Math.floor(AT.z) - lo;
        return Math.min(Math.min(rel.x - (x0 - 0.5), x0 + n + 0.5 - rel.x), Math.min(rel.z - (z0 - 0.5), z0 + n + 0.5 - rel.z));
    }

    private static void run(GameTestHelper ctx, int lo, int n, boolean walkExpected) {
        String tag = walkExpected ? "AC-ELY-WALK-1" : "AC-ELY-WALK-2";
        SoldierGameTests.reset(ctx, walkExpected ? 12081 : 12082);
        SoldierGameTests.nameSeed(ctx, walkExpected ? "ac_ely_walk_takeoff" : "ac_ely_walk_covered");
        SoldierGameTests.arena(ctx, 2);
        int x0 = (int) Math.floor(AT.x) - lo, z0 = (int) Math.floor(AT.z) - lo;
        for (int x = x0; x < x0 + n; x++) for (int z = z0; z < z0 + n; z++) ctx.setBlock(new BlockPos(x, ROOF_Y, z), Blocks.GLASS);
        var target = SoldierGameTests.dummy(ctx, FOE);
        target.setSilent(true);
        SoldierGameTests.spawnHeld(ctx, AT, -90, TroopFixture.COMMANDER, null);
        ServerPlayer[] bot = {null};
        boolean[] configured = {false}, done = {false}, wasGliding = {false};
        long[] start = {0}, walkAt = {-1}, reachedAt = {-1}, takeoffAt = {-1}, smashAt = {-1}, leftCore = {-1};
        Vec3[] takeoffPos = {null};
        int[] glideUnder = {0}, walks = {0}, timeouts = {0};
        List<String> events = new ArrayList<>();
        ctx.failIfEver(() -> {
            if (done[0]) return;
            if (bot[0] == null && (bot[0] = SoldierGameTests.unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            MacePack host = MacePack.LIVE.get(p.getUUID());
            if (host == null) return;
            long now = ctx.getTick();
            if (!configured[0]) {
                configured[0] = true;
                start[0] = now;
                SoldierGameTests.forceMace(host, "elytraDive");
                host.habits.profile().override("diveRedive.use", 0);
                host.air.listener((event, s) -> {
                    Vec3 rel = ctx.relativeVec(p.position());
                    if (events.size() < 40) events.add(String.format(Locale.ROOT, "%d:%s@%.1f,%.1f,%.1f", ctx.getTick() - start[0], event, rel.x, rel.y, rel.z));
                    if (event.startsWith("walk to takeoff")) {
                        walks[0]++;
                        if (walkAt[0] < 0) walkAt[0] = ctx.getTick();
                        // 对照：离棚外格超过搜索半径 8 时不该有 WALK（§6.1 半径是算力上限）
                        if (!walkExpected) ctx.assertTrue(toOpen(rel, lo, n) <= 8.5, tag + " walk began " + String.format(Locale.ROOT, "%.1f", toOpen(rel, lo, n)) + " blocks from the nearest open cell (search radius 8): " + event);
                        else ctx.assertTrue(under(rel, lo, n), tag + " walk began outside the roof: " + rel);
                    }
                    if (event.startsWith("takeoff site reached") && reachedAt[0] < 0) reachedAt[0] = ctx.getTick();
                    if (event.startsWith("takeoff walk timeout")) timeouts[0]++;
                    if (event.equals("smash") && smashAt[0] < 0) smashAt[0] = ctx.getTick();
                });
            }
            if (host.snap == null) return;
            Vec3 rel = ctx.relativeVec(p.position());
            boolean gliding = p.isFallFlying();
            if (gliding && !wasGliding[0]) {
                if (under(rel, lo, n)) glideUnder[0]++;
                if (takeoffAt[0] < 0) { takeoffAt[0] = now; takeoffPos[0] = rel; }
            }
            wasGliding[0] = gliding;
            if (leftCore[0] < 0 && toOpen(rel, lo, n) <= 8.5) leftCore[0] = now;
            long age = now - start[0];
            String diag = String.format(Locale.ROOT, " (age %d, pos %.1f,%.1f,%.1f, air %s, slot %s, picks %s, walks %d, timeouts %d, glide-under-roof %d, events %s)",
                    age, rel.x, rel.y, rel.z, host.air.phase(), host.slot.state(), host.slot.picks(), walks[0], timeouts[0], glideUnder[0], events);
            ctx.assertTrue(glideUnder[0] == 0, tag + " opened wings under the roof" + diag);
            if (walkExpected) {
                ctx.assertTrue(timeouts[0] == 0, tag + " walk to the takeoff site timed out" + diag);
                if (takeoffAt[0] >= 0) {
                    ctx.assertTrue(walkAt[0] >= 0 && walkAt[0] <= takeoffAt[0], tag + " took off without a WALK phase first" + diag);
                    ctx.assertTrue(reachedAt[0] >= 0 && reachedAt[0] <= takeoffAt[0], tag + " took off before reaching the site" + diag);
                    ctx.assertTrue(!under(takeoffPos[0], lo, n), tag + " takeoff position " + takeoffPos[0] + " is under the roof" + diag);
                }
                if (smashAt[0] < 0) {
                    ctx.assertTrue(age < 1200, tag + " no firework mace smash" + diag);
                    return;
                }
                ctx.assertTrue(takeoffAt[0] >= 0 && takeoffAt[0] < smashAt[0], tag + " smash without an elytra takeoff" + diag);
                SoldierGameTests.log("%s walk at +%d, site reached +%d, takeoff +%d at %.1f,%.1f (outside roof), smash +%d; walks %d, glide-under-roof %d",
                        tag, walkAt[0] - start[0], reachedAt[0] - start[0], takeoffAt[0] - start[0], takeoffPos[0].x, takeoffPos[0].z, smashAt[0] - start[0], walks[0], glideUnder[0]);
            } else {
                // 不卡死：别的招把兵带出棚（离棚外格 8 格以内之后走去起飞也合法）；途中锤到靶子也算
                if (under(rel, lo, n) && smashAt[0] < 0) {
                    ctx.assertTrue(age < 700, tag + " stuck under the covered roof" + diag);
                    return;
                }
                int other = 0;
                for (var e : host.slot.picks().entrySet()) if (!e.getKey().equals("elytraDive") && !e.getKey().startsWith("elytra")) other += e.getValue();
                ctx.assertTrue(other > 0, tag + " left the core without another pick" + diag);
                SoldierGameTests.log("%s left the 8-block core at +%d, out from under the roof at +%d via %s; first walk %s, glide-under-roof %d",
                        tag, leftCore[0] - start[0], age, host.slot.picks(), walkAt[0] < 0 ? "none" : "+" + (walkAt[0] - start[0]), glideUnder[0]);
            }
            done[0] = true;
            SoldierGameTests.finish(ctx);
        });
    }
}
