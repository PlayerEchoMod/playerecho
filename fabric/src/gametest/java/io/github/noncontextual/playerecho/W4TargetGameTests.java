package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.boss.BossBlockRule;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** W4-B / W4-C（docs/coding_loop.md「W4 设计 v2」「W4 L6 落地」） */
public class W4TargetGameTests {
    private static String troopKey(io.github.noncontextual.playerecho.unit.BotUnit u) {
        var troop = TroopFixture.of(u);
        return troop == null ? null : troop.key;
    }

    /** W4-B：回满以后这么多 tick 内要对 3.5 格外的锁定目标挥手 */
    static final int W4B_SWING = 300;

    /** W4-B（r1 t5817–6160 `_________`）：锁定目标把一名剑兵打到 2.3 血、站在它 3.5 格外不动（无敌）；回满后 W4B_SWING tick 内挥手 */
    @GameTest(environment = "fakesoldiers-gametest:ac_w4b_heal_swing", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void afterHealingFullTheMinionHitsTheLockedEnemyBesideIt(GameTestHelper ctx) {
        String foeName = "gt_w4b_foe";
        int[] at = {-1}, hitAt = {-1}, fullAt = {-1}, swings = {0}, lastSwing = {0};
        boolean[] was = {false};
        BotUnit[] mine = {null};
        Vec3[] foeAbs = {null};
        JamatoBossGameTests.run(ctx, 900, (boss, b, t) -> {
            var server = ctx.getLevel().getServer();
            try {
                if (at[0] < 0) {
                    foeAbs[0] = boss.position().add(0, 0, 16);
                    CritFixGameTests.spawn(ctx, foeName, ctx.relativeVec(foeAbs[0]), 180);
                    at[0] = t;
                    return false;
                }
                // 录像里你拿锤在它身边起落（地面 ↔ 高 8 格），每 30 tick 换一次
                boolean up = hitAt[0] >= 0 && ((t - hitAt[0]) / 30) % 2 == 1;
                var foe = JamatoBossGameTests.pin(server, foeName, up ? foeAbs[0].add(0, 8, 0) : foeAbs[0]);
                if (foe == null) {
                    ctx.assertTrue(t - at[0] < 100, "the enemy joins");
                    return false;
                }
                if (hitAt[0] < 0) {
                    if (!foe.getUUID().equals(b.driver.current)) {
                        ctx.assertTrue(t - at[0] < 300, "the boss locks the enemy: current=" + b.driver.current);
                        return false;
                    }
                    if (t - at[0] < 120) return false;
                    ServerPlayer pick = null;
                    for (var player : server.getPlayerList().getPlayers()) {
                        var u = NullArmy.unitOf(player);
                        if (u == null || u.standalone() || LeaderArmy.ofUnit(u) != b.army || u.command.held() || player == boss) continue;
                        if (player.getInventory().contains(s -> s.is(net.minecraft.world.item.Items.MACE))) continue;
                        boolean general = "general".equals(troopKey(u));
                        if (pick == null || general && !"general".equals(troopKey(NullArmy.unitOf(pick))) || player.distanceTo(foe) < pick.distanceTo(foe)
                                && general == "general".equals(troopKey(NullArmy.unitOf(pick)))) pick = player;
                    }
                    ctx.assertTrue(pick != null, "a fielded sword minion");
                    mine[0] = NullArmy.unitOf(pick);
                    // 录像的圈 = 视距 16 × 16 × 0.8（GameTest 服务端视距小，圈只有 26 格）
                    GtScope.pin(mine[0], 204.8);
                    pick.snapTo(foeAbs[0].add(3.5, 0, 0));
                    pick.setDeltaMovement(Vec3.ZERO);
                    pick.hurtServer(ctx.getLevel(), foe.damageSources().playerAttack(foe), 1f);
                    pick.setHealth(2.3f);
                    hitAt[0] = t;
                    return false;
                }
                var u = mine[0];
                ServerPlayer m = server.getPlayerList().getPlayer(u.id);
                ctx.assertTrue(m != null && m.isAlive(), "the minion is alive");
                boolean sw = m.swinging && (!was[0] || m.swingTime < lastSwing[0]);
                was[0] = m.swinging;
                lastSwing[0] = m.swingTime;
                double flat = Math.hypot(foe.getX() - m.getX(), foe.getZ() - m.getZ());
                if (fullAt[0] < 0 && m.getHealth() >= m.getMaxHealth()) fullAt[0] = t;
                if (sw && fullAt[0] >= 0 && flat <= 4.5) swings[0]++;
                var snap = u.shadow == null ? null : u.shadow.snap;
                var g = io.github.noncontextual.playerecho.brain.control.route.Goals.goalOf(u);
                if ((t - hitAt[0]) % 10 == 0 || sw)
                    SoldierGameTests.log("W4B t%d full=%d hp=%.1f flat=%.1f dy=%.1f swing=%s swings=%d tgt=%d foe=%d src=%s lock=%s mem=%d known=%s seen=%s rank=%s need=%s primary=%s goal=%s held=%s escrow=%s ret=%s defend=%s scope=%s hunt=%s hand=%s",
                            t - hitAt[0], fullAt[0] < 0 ? -1 : t - fullAt[0], m.getHealth(), flat, m.getY() - foe.getY(), sw, swings[0], u.targeting.current(), foe.getId(),
                            u.targeting.source(), u.lockedOn == null ? null : u.lockedOn.equals(foe.getUUID()) ? "foe" : u.lockedOn, u.memory.id(), u.memory.known(), u.memory.seen(), troopKey(u),
                            snap == null ? null : snap.need, snap == null ? null : snap.primary, g == null ? null : g.source(), u.command.held(), u.targets.escrowRule.active(), u.returns.defending(), u.combatScope.combatDefendOnly(),
                            snap == null ? null : snap.targetFacts.scope(), u.command.hunt(), net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(m.getMainHandItem().getItem()).getPath());
                ctx.assertTrue(t - hitAt[0] < 900 || fullAt[0] >= 0, "the minion heals to full");
                if (fullAt[0] < 0) return false;
                if (swings[0] > 0) {
                    GtScope.pin(u, Double.NaN);
                    CritFixGameTests.kill(ctx, foeName);
                    return true;
                }
                ctx.assertTrue(t - fullAt[0] < W4B_SWING, "after full HP the minion swings at the locked enemy within " + W4B_SWING + " ticks: flat " + flat);
                return false;
            } catch (RuntimeException | AssertionError failure) {
                if (mine[0] != null) GtScope.pin(mine[0], Double.NaN);
                CritFixGameTests.kill(ctx, foeName);
                throw failure;
            }
        });
    }

    /**
     * W4-C（r2 `____Y____`，只量）：锁定目标关在基岩竖井里（看不见、挖不开），竖井里把它从 y1 抬到 y6；一名小兵在 Boss 西 40 格、圈半径钉 R。
     * 记小兵的终点（Goals.goalOf）与目标实时位置之差、视距圈状态；断言只验既有裁决：看不见时锁定不丢（boss_jamatop_1116 锁定，作者 11-19）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_w4c_lock_goal", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void aLockedMinionsGoalAndScopeBehindAWall(GameTestHelper ctx) {
        String foeName = "gt_w4c_foe";
        int[] at = {-1}, pickAt = {-1};
        BotUnit[] mine = {null};
        Vec3[] foeAbs = {null}, bossAt = {null};
        boolean placeBefore = BossBlockRule.PLACE.enabled, digBefore = BossBlockRule.DIG.enabled;
        Runnable restore = () -> {
            if (mine[0] != null) GtScope.pin(mine[0], Double.NaN);
            BossBlockRule.PLACE.enabled = placeBefore;
            BossBlockRule.DIG.enabled = digBefore;
            CritFixGameTests.kill(ctx, foeName);
        };
        JamatoBossGameTests.run(ctx, 900, (boss, b, t) -> {
            var server = ctx.getLevel().getServer();
            try {
                if (at[0] < 0) {
                    BossBlockRule.PLACE.enabled = false;
                    BossBlockRule.DIG.enabled = false;
                    for (int x = 39; x <= 41; x++) for (int y = 1; y <= 10; y++) for (int z = 59; z <= 61; z++)
                        ctx.setBlock(new net.minecraft.core.BlockPos(x, y, z), x == 40 && z == 60 && y <= 8 ? net.minecraft.world.level.block.Blocks.AIR : net.minecraft.world.level.block.Blocks.BEDROCK);
                    foeAbs[0] = ctx.absoluteVec(new Vec3(40.5, 1, 60.5));
                    CritFixGameTests.spawn(ctx, foeName, new Vec3(40.5, 1, 60.5), 180);
                    at[0] = t;
                    return false;
                }
                if (bossAt[0] == null) bossAt[0] = boss.position();
                boss.snapTo(bossAt[0]);
                boss.setDeltaMovement(Vec3.ZERO);
                var foe = JamatoBossGameTests.pin(server, foeName, foeAbs[0]);
                if (foe == null) {
                    ctx.assertTrue(t - at[0] < 100, "the enemy joins");
                    return false;
                }
                if (pickAt[0] < 0) {
                    if (!foe.getUUID().equals(b.driver.current)) {
                        ctx.assertTrue(t - at[0] < 300, "the boss locks the enemy: current=" + b.driver.current);
                        return false;
                    }
                    if (t - at[0] < 120) return false;
                    StringBuilder roster = new StringBuilder();
                    for (var player : server.getPlayerList().getPlayers()) {
                        var u = NullArmy.unitOf(player);
                        if (u == null || u.standalone() || LeaderArmy.ofUnit(u) != b.army || player == boss) continue;
                        roster.append(String.format(java.util.Locale.ROOT, " %s:%s/held=%s/bounded=%s/r=%.0f", player.getName().getString(), troopKey(u), u.command.held(),
                                u.followCombat.bounded(), u.followCombat.radius()));
                        if (mine[0] == null && !u.command.held()) mine[0] = u;
                    }
                    SoldierGameTests.log("W4C roster%s", roster);
                    ctx.assertTrue(mine[0] != null, "a fielded minion");
                    var m = server.getPlayerList().getPlayer(mine[0].id);
                    GtScope.pin(mine[0], 80);
                    m.snapTo(bossAt[0].add(-40, 0, 0));
                    m.setDeltaMovement(Vec3.ZERO);
                    pickAt[0] = t;
                    return false;
                }
                int since = t - pickAt[0];
                var u = mine[0];
                var m = server.getPlayerList().getPlayer(u.id);
                ctx.assertTrue(m != null && m.isAlive(), "the minion is alive");
                if (since == 300) foeAbs[0] = foeAbs[0].add(0, 5, 0);
                if (since == 600) GtScope.pin(u, 30);
                ctx.assertTrue(!m.hasLineOfSight(foe), "the enemy stays out of sight");
                var g = io.github.noncontextual.playerecho.brain.control.route.Goals.goalOf(u);
                if (since % 20 == 0)
                    SoldierGameTests.log("W4C t%d R=%.0f self->boss=%.1f foe->boss=%.1f tgt=%s src=%s lock=%s goal=%s goal-foe=%s goalDy=%s bounded=%s beyond=%s defendOnly=%s need=%s primary=%s",
                            since, u.followCombat.radius(), Math.hypot(m.getX() - boss.getX(), m.getZ() - boss.getZ()), Math.hypot(foe.getX() - boss.getX(), foe.getZ() - boss.getZ()),
                            u.targeting.current() == foe.getId() ? "foe" : String.valueOf(u.targeting.current()), u.targeting.source(), u.lockedOn != null && u.lockedOn.equals(foe.getUUID()),
                            g == null ? null : g.source(), g == null ? null : String.format(java.util.Locale.ROOT, "%.1f", g.at().sub(new io.github.noncontextual.playerecho.brain.core.Vec3(foe.getX(), foe.getY(), foe.getZ())).length()),
                            g == null ? null : String.format(java.util.Locale.ROOT, "%.1f", g.at().y() - foe.getY()), u.followCombat.bounded(), u.followCombat.beyond(), u.combatScope.combatDefendOnly(),
                            u.shadow == null ? null : u.shadow.snap.need, u.shadow == null ? null : u.shadow.snap.primary);
                if (since < 600) ctx.assertTrue(u.targeting.current() == foe.getId() || since < 40, "an unseen locked enemy inside the circle stays the target (11-19)");
                if (since < 900) return false;
                restore.run();
                return true;
            } catch (RuntimeException | AssertionError failure) {
                restore.run();
                throw failure;
            }
        });
    }
}
