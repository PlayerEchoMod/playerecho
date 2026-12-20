package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.unit.Soldier;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.Hostility;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.BotUnit;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

/** R1126 H7（docs/waves/R1126.md H7；录像 13:25 份 00:15–00:42：35 兵追 125 格外一只溺尸） */
public class R1126TargetGameTests {
    static final int N = 8;
    /** 钉的习惯：前面 0–2 人值得（e^-1 = 0.37 ≥ 0.3），第 4 名起不值（e^-1.5 = 0.22） */
    static final double HALF = 2, STAY = 0.3;
    static final int CAP = 3;

    /**
     * 首领 + 8 兵跟随，圈钉成录像的 204.8 格（视距 16），首领东 100 格一只不动的尸壳（圈内、MOB_RANGE 内）。
     * 断言：兵不出圈；同时追它的人数不超过钉的习惯给的 3 人；记人数分布
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_r1126_far_mob_crowd", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1800)
    public void aLoneFarMobInsideTheCircleIsChasedByASaturatedFew(GameTestHelper ctx) {
        run(ctx, false);
    }

    /** 对照（作者 11-26「只对生物饱和」）：同场景尸壳换成敌对的 Carpet 假人（无敌、不动），8/8 都追 */
    @GameTest(environment = "fakesoldiers-gametest:ac_r1126_far_player_all", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1800)
    public void aLoneFarEnemyPlayerIsChasedByTheWholeArmy(GameTestHelper ctx) {
        run(ctx, true);
    }

    private static void run(GameTestHelper ctx, boolean player) {
        String foeName = "gt_r1126_foe";
        var server = ctx.getLevel().getServer();
        int savedView = server.getPlayerList().getViewDistance();
        var chunks = new HashSet<ChunkPos>();
        List<String> names = new ArrayList<>();
        net.minecraft.world.entity.LivingEntity[] mob = {null};
        int[] phase = {0}, t0 = {-1}, firstAt = {-1}, maxAfter = {0};
        int[] hist = new int[N + 1];
        double[] farthest = {0};
        Runnable cleanup = () -> {
            if (player) {
                var foe = server.getPlayerList().getPlayerByName(foeName);
                if (foe != null) Hostility.set(LeaderArmy.nul(), Hostility.Kind.PLAYER, foe.getStringUUID(), Hostility.Level.NEUTRAL, foeName);
                CritFixGameTests.kill(ctx, foeName);
            } else if (mob[0] != null) mob[0].discard();
            for (String n : names) { var u = NullArmy.units().get(n); if (u != null) GtScope.pin(u, Double.NaN); }
            server.getPlayerList().setViewDistance(savedView);
            for (var c : chunks) ctx.getLevel().setChunkForced(c.x, c.z, false);
        };
        LeaderPanelGameTests.run(ctx, player ? "gt_r1126_h7p" : "gt_r1126_h7", (leader, tick) -> {
            try {
                if (phase[0] == 0) {
                    server.getPlayerList().setViewDistance(8);
                    for (int x = 0; x < 124; x++) for (int z = 0; z < 24; z++) {
                        var at = ctx.absolutePos(new BlockPos(x, 0, z));
                        var c = new ChunkPos(at);
                        if (chunks.add(c)) ctx.getLevel().setChunkForced(c.x, c.z, true);
                        ctx.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
                        for (int y = 1; y < 5; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.AIR);
                    }
                    for (int i = 0; i < N; i++) {
                        ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),
                                ctx.absoluteVec(new Vec3(12.5 + i % 4, 1, 7.5 + 2 * (i / 4))), -90, TroopFixture.SOLDIER, leader.getUUID(), false, 1), "spawn soldier " + i);
                        names.add(BotSpawning.lastSpawned);
                    }
                    phase[0] = 1;
                    return false;
                }
                ctx.assertTrue(tick < 1700, "timeout phase=" + phase[0]);
                List<BotUnit> units = new ArrayList<>();
                for (String n : names) {
                    var u = NullArmy.units().get(n);
                    var a = u == null ? null : server.getPlayerList().getPlayer(u.id);
                    if (a == null || a.tickCount < 6 || BrainProbe.of(u).legacy("shadow", Soldier.class) == null) return false;
                    units.add(u);
                }
                if (phase[0] == 1) {
                    for (var u : units) {
                        GtScope.pin(u, 204.8);
                        // 修前没有这两个习惯：不钉，照跑以复现（红）
                        try {
                            u.habits.profile().override("crowd.joinHalf", HALF);
                            u.habits.profile().override("crowd.joinStay", STAY);
                        } catch (IllegalArgumentException missing) {
                            SoldierGameTests.log("R1126-H7 habit missing: %s", missing.getMessage());
                        }
                    }
                    if (player) {
                        if (server.getPlayerList().getPlayerByName(foeName) == null) CritFixGameTests.spawn(ctx, foeName, new Vec3(110.5, 1, 10.5), 90);
                        var foe = server.getPlayerList().getPlayerByName(foeName);
                        if (foe == null || foe.tickCount < 2) return false;
                        foe.setInvulnerable(true);
                        Hostility.set(LeaderArmy.nul(), Hostility.Kind.PLAYER, foe.getStringUUID(), Hostility.Level.ENEMY, foeName);
                        mob[0] = foe;
                    } else {
                        Husk h = LeaderOrderGameTests.calm(ctx, EntityType.HUSK, new Vec3(110.5, 1, 10.5));
                        h.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                        h.setHealth(1024);
                        h.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                        mob[0] = h;
                    }
                    t0[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (player) {
                    mob[0].teleportTo(ctx.absoluteVec(new Vec3(110.5, 1, 10.5)).x, mob[0].getY(), ctx.absoluteVec(new Vec3(110.5, 1, 10.5)).z);
                    mob[0].setDeltaMovement(Vec3.ZERO);
                }
                int since = tick - t0[0], chasers = 0;
                StringBuilder row = new StringBuilder();
                for (var u : units) {
                    var a = server.getPlayerList().getPlayer(u.id);
                    double d = Math.hypot(a.getX() - leader.getX(), a.getZ() - leader.getZ());
                    farthest[0] = Math.max(farthest[0], d);
                    ctx.assertTrue(d <= u.followCombat.radius() + 1, String.format(Locale.ROOT, "%s left the follow circle: %.1f > %.1f", a.getName().getString(), d, u.followCombat.radius()));
                    boolean on = u.targeting.current() == mob[0].getId();
                    if (on) chasers++;
                    row.append(String.format(Locale.ROOT, " %s:%s/%.0f/%.0f", a.getName().getString(), on ? "M" : u.targeting.current() < 0 ? "-" : "o",
                            d, Math.hypot(a.getX() - mob[0].getX(), a.getZ() - mob[0].getZ())));
                }
                if (chasers > 0 && firstAt[0] < 0) firstAt[0] = since;
                if (firstAt[0] >= 0 && since - firstAt[0] >= 20) {
                    hist[chasers]++;
                    maxAfter[0] = Math.max(maxAfter[0], chasers);
                }
                if (since % 20 == 0) SoldierGameTests.log("R1126-H7 " + (player ? "player" : "mob") + " t%d chasers=%d first=%d max=%d farthest=%.1f R=%.1f%s", since, chasers, firstAt[0], maxAfter[0], farthest[0],
                        units.get(0).followCombat.radius(), row);
                ctx.assertTrue(firstAt[0] >= 0 || since < 900, "nobody took the far mob in 900 ticks (fixture vacuous)");
                if (!player) ctx.assertTrue(maxAfter[0] <= CAP, "more than " + CAP + " soldiers chase the same mob: " + maxAfter[0]);
                else ctx.assertTrue(firstAt[0] < 0 || since - firstAt[0] < 420 || maxAfter[0] == N, "an enemy player is not saturated: max chasers " + maxAfter[0] + " of " + N);
                if (firstAt[0] < 0 || since - firstAt[0] < 420 && !(player && maxAfter[0] == N)) return false;
                SoldierGameTests.log("R1126-H7 " + (player ? "player" : "mob") + " done first=%d max=%d farthest=%.1f hist=%s", firstAt[0], maxAfter[0], farthest[0], java.util.Arrays.toString(hist));
                cleanup.run();
                return true;
            } catch (RuntimeException | AssertionError failure) {
                cleanup.run();
                throw failure;
            }
        });
    }
}
