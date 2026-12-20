package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.unit.Soldier;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.brain.perception.PearlTeleports;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.SoldierHost;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitIssue;
import io.github.noncontextual.playerecho.input.Crosshair;
import io.github.noncontextual.playerecho.input.BotInput;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/** 0.7.7：感知距离（AC-VIS-6 / 7）、人多包围（AC-COL-*）、举盾按住右键（AC-Q4-*） */
public class ChaseGameTests {

    private static void spawnFake(MinecraftServer server, GameTestHelper ctx, String name, Vec3 rel, float yaw) {
        Vec3 at = ctx.absoluteVec(rel);
        GtBots.spawn(server, name, at, yaw, 0, ctx.getLevel().dimension().identifier());
    }

    private static void killFake(MinecraftServer server, String name) {
        ServerPlayer p = server.getPlayerList().getPlayerByName(name);
        if (p != null) {
            BotInput.remove(p.getUUID());
            GtBots.kill(server, name);
        }
    }

    /** 测试用的靶子假人：敌对标签、1024 血、不掉落 */
    private static void dummyPlayer(ServerPlayer e) {
        e.addTag("sr.enemy");
        e.setNoGravity(true);
        e.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
        e.setHealth(1024f);
    }

    // ---------------- AC-VIS-6 远处获取与放弃 ----------------

    private static final String FAR = "gt_far_enemy";

    @GameTest(environment = "fakesoldiers-gametest:ac_vis_6", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1000)
    public void ac_vis_6_far_acquire(GameTestHelper ctx) {
        reset(ctx, 7701);
        MinecraftServer server = ctx.getLevel().getServer();
        killFake(server, FAR);
        // 260 格长、7 格宽的平地，上方 4 格全空：视线只受距离限制
        for (int x = 0; x < 260; x++)
            for (int z = 37; z <= 43; z++) {
                ctx.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
                for (int y = 1; y <= 4; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.AIR);
            }
        spawnFake(server, ctx, FAR, new Vec3(102.5, 1, 40.5), 90f);
        spawn(ctx, new Vec3(2.5, 1, 40.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null}, tgt = {null};
        int[] phase = {0}, unseen = {0};
        long[] since = {0};
        ctx.failIfEver(() -> {
            if (tgt[0] == null) {
                if ((tgt[0] = server.getPlayerList().getPlayerByName(FAR)) == null) return;
                dummyPlayer(tgt[0]);
            }
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0], e = tgt[0];
            BotUnit u = NullArmy.soldier(p.getUUID());
            if (u == null) return;
            long now = ctx.getTick();
            if (phase[0] == 0) {
                phase[0] = 1;
                since[0] = now;
            }
            double d = switch (phase[0]) {
                case 1 -> 100;
                case 2 -> 120;
                case 3 -> 136;
                default -> 150;
            };
            Vec3 at = new Vec3(p.getX() + d, ctx.absoluteVec(new Vec3(0, 1, 0)).y, ctx.absoluteVec(new Vec3(0, 0, 40.5)).z);
            e.snapTo(at.x, at.y, at.z, 90, 0);
            e.setDeltaMovement(Vec3.ZERO);
            e.setHealth(1024f);
            boolean has = u.targeting.current() == e.getId();
            long t = now - since[0];
            switch (phase[0]) {
                case 1 -> {
                    if (has) {
                        log("AC-VIS-6: acquired at %.1f blocks after %d ticks", p.distanceTo(e), t);
                        phase[0] = 2;
                        since[0] = now;
                    } else if (t > 100) throw error(ctx, "AC-VIS-6: target at 100 blocks not acquired in 100 ticks");
                }
                case 2 -> {
                    if (!has) throw error(ctx, "AC-VIS-6: lost the target at %.1f blocks after %d ticks", p.distanceTo(e), t);
                    if (!u.targetSeen()) unseen[0]++;
                    if (t >= 150) {
                        log("AC-VIS-6: held at 120 for %d ticks, unseen ticks %d", t, unseen[0]);
                        ctx.assertTrue(unseen[0] == 0, "AC-VIS-6: unseen at 120 blocks for " + unseen[0] + " ticks");
                        phase[0] = 3;
                        since[0] = now;
                    }
                }
                case 3 -> {
                    if (!has) throw error(ctx, "AC-VIS-6: lost the target at %.1f blocks (128–144 band) after %d ticks", p.distanceTo(e), t);
                    if (t >= 30) {
                        phase[0] = 4;
                        since[0] = now;
                    }
                }
                default -> {
                    if (!has) {
                        log("AC-VIS-6: dropped at %.1f blocks after %d ticks", p.distanceTo(e), t);
                        killFake(server, FAR);
                        finish(ctx);
                        phase[0] = 9;
                    } else if (t > 600) throw error(ctx, "AC-VIS-6: still targeting at %.1f blocks after %d ticks", p.distanceTo(e), t);
                }
            }
        });
    }

    // ---------------- AC-VIS-7 30 兵每 tick 用时与已加载区块 ----------------

    private static final double[][] PERF_ENEMIES = {{30.5, 22.5}, {22.5, 30.5}, {12.5, 30.5}, {77.5, 77.5}, {78.5, 45.5}, {45.5, 78.5}};

    @GameTest(environment = "fakesoldiers-gametest:ac_vis_7", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_vis_7_perf_30(GameTestHelper ctx) {
        reset(ctx, 7702);
        arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        for (int i = 0; i < PERF_ENEMIES.length; i++) {
            killFake(server, "gt_pf_e" + i);
            spawnFake(server, ctx, "gt_pf_e" + i, new Vec3(PERF_ENEMIES[i][0], 1, PERF_ENEMIES[i][1]), 180f);
        }
        for (int i = 0; i < 30; i++) spawn(ctx, new Vec3(8.5 + 2 * (i % 6), 1, 8.5 + 2 * (i / 6)), -45f, TroopFixture.SOLDIER, null);
        ServerPlayer[] enemies = new ServerPlayer[PERF_ENEMIES.length];
        List<Long> times = new ArrayList<>();
        int[] chunks = {0, 0};
        long[] start = {-1};
        ctx.failIfEver(() -> {
            for (int i = 0; i < enemies.length; i++) {
                if (enemies[i] == null) {
                    if ((enemies[i] = server.getPlayerList().getPlayerByName("gt_pf_e" + i)) == null) continue;
                    dummyPlayer(enemies[i]);
                }
                Vec3 at = ctx.absoluteVec(new Vec3(PERF_ENEMIES[i][0], 1, PERF_ENEMIES[i][1]));
                enemies[i].snapTo(at.x, at.y, at.z, 180, 0);
                enemies[i].setDeltaMovement(Vec3.ZERO);
                enemies[i].setHealth(1024f);
            }
            if (start[0] < 0) {
                if (units(ctx).size() < 30 || Arrays.stream(enemies).anyMatch(e -> e == null)) return;
                start[0] = ctx.getTick();
                chunks[0] = ctx.getLevel().getChunkSource().getLoadedChunksCount();
            }
            long t = ctx.getTick() - start[0];
            if (t >= 100 && t < 700) times.add(server.getTickTimesNanos()[(server.getTickCount() - 1) % server.getTickTimesNanos().length]);
            if (t == 700) {
                chunks[1] = ctx.getLevel().getChunkSource().getLoadedChunksCount();
                long[] s = times.stream().mapToLong(Long::longValue).sorted().toArray();
                int far = 0;
                for (ServerPlayer p : units(ctx)) {
                    BotUnit u = NullArmy.soldier(p.getUUID());
                    for (int i = 3; i < enemies.length; i++) if (u != null && u.targeting.current() == enemies[i].getId()) far++;
                }
                log("AC-VIS-7: 30 soldiers, tick ms median %.3f p95 %.3f (n=%d); loaded chunks %d -> %d; soldiers on far enemies at end %d; client view %d",
                        s[s.length / 2] / 1e6, s[(int) (s.length * 0.95)] / 1e6, s.length, chunks[0], chunks[1], far, units(ctx).get(0).requestedViewDistance());
                for (int i = 0; i < enemies.length; i++) killFake(server, "gt_pf_e" + i);
                ctx.assertTrue(units(ctx).stream().allMatch(p -> p.requestedViewDistance() == 2), "AC-VIS-7: soldier client view distance changed");
                finish(ctx);
            }
        });
    }

    // ---------------- AC-VEX-1 档 3 认得出挡不住的盾 ----------------

    private static final String LEAK_FOE = "gt_leak_foe";

    /**
     * 档 3 士兵（axeBreak / reaction 3）对一名一直面朝它、不还手的假人，各 600 tick：
     * A 段假人举原版盾（右键按住，原版 5 tick 起效、斧击进冷却）——斧破盾照常：盾进冷却 ≥ 2 次；
     * B 段假人每 tick 松开再举（举盾动画一直在，用时永远到不了 5 tick，挡不住，同 VexBot 3.1.8 perfect）——后 400 tick 斧击 ≤ 2、剑击命中 ≥ 10
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_vex_1", structure = "fakesoldiers-gametest:arena", maxTicks = 1700)
    public void ac_vex_1_shield_leak(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        reset(ctx, 7731);
        arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        killFake(server, LEAK_FOE);
        spawnFake(server, ctx, LEAK_FOE, new Vec3(16.5, 1, 16.5), 90f);
        spawn(ctx, new Vec3(9.5, 1, 16.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null}, foe = {null};
        long[] start = {-1};
        boolean[] cooling = {false};
        int[] n = {0, 0, 0, 0};  // A 段盾进冷却次数、B 段后 400 tick 斧击命中、剑击命中、B 段全部斧击命中
        ctx.failIfEver(() -> {
            if (foe[0] == null) {
                if ((foe[0] = server.getPlayerList().getPlayerByName(LEAK_FOE)) == null) return;
                dummyPlayer(foe[0]);
                foe[0].setNoGravity(false);
                foe[0].getInventory().clearContent();
                foe[0].setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.SHIELD));
                command(server, "player " + LEAK_FOE + " stop");
                BotInput.remove(foe[0].getUUID());
            }
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                NullArmy.setHabit(bot[0].getName().getString(), "tier.axeBreak", "3");
                NullArmy.setHabit(bot[0].getName().getString(), "tier.reaction", "3");
            }
            ServerPlayer p = bot[0], e = foe[0];
            // 不每 tick 回满（兵按"受击时血掉没掉"判盾挡没挡住）；1024 血够 1200 tick
            if (e.getHealth() < 300) e.setHealth(1024f);
            Vec3 home = ctx.absoluteVec(new Vec3(16.5, 1, 16.5));
            if (e.distanceToSqr(home) > 0.04) e.snapTo(home.x, e.getY(), home.z, e.getYRot(), e.getXRot());
            float yaw = (float) (Math.toDegrees(Math.atan2(p.getZ() - e.getZ(), p.getX() - e.getX())) - 90);
            e.setYRot(yaw);
            e.setYHeadRot(yaw);
            e.setYBodyRot(yaw);
            long now = ctx.getTick();
            if (start[0] < 0) {
                if (p.distanceTo(e) > 6) return;
                start[0] = now;
            }
            long t = now - start[0];
            boolean fake = t >= 600;
            if (!fake) {
                BotInput.of(e).release(e);
                BotInput.holdUse(e);
            } else {
                // 每 tick 重新开始用盾：isUsingItem 一直为真，用时到不了原版 5 tick 的起效线
                e.getCooldowns().addCooldown(e.getOffhandItem(), 0);
                e.releaseUsingItem();
                e.startUsingItem(net.minecraft.world.InteractionHand.OFF_HAND);
            }
            boolean cd = e.getCooldowns().isOnCooldown(e.getOffhandItem());
            if (!fake && cd && !cooling[0]) n[0]++;
            cooling[0] = cd;
            var r = BotInput.of(p).report;
            if (r.attack == io.github.noncontextual.playerecho.brain.core.Snapshot.Outcome.EXECUTED && t < 1200) {
                var u = NullArmy.unitOf(p);
                var tv = u == null || BrainProbe.of(u).legacy("shadow",Soldier.class) == null || BrainProbe.of(u).legacy("shadow.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class) == null ? null : BrainProbe.of(u).legacy("shadow.snap.target()",io.github.noncontextual.playerecho.brain.core.Snapshot.EnemyView.class);
                log("VEX1 t=%d att=%s hit=%s main=%s foeUse=%s foeBlock=%s foeCd=%s foeHurt=%d foeHp=%.1f leaks=%d raising=%s raiseTicks=%d dist=%.2f",
                        t, r.attack, r.hitEntity, p.getMainHandItem().getItem(), e.isUsingItem(), e.isBlocking(), cd, e.hurtTime, e.getHealth(),
                        tv == null ? -1 : tv.shieldLeaks, tv != null && tv.raising, tv == null ? -1 : tv.raiseTicks, p.distanceTo(e));
            }
            if (fake && r.attack == io.github.noncontextual.playerecho.brain.core.Snapshot.Outcome.EXECUTED && r.hitEntity) {
                boolean axe = p.getMainHandItem().is(net.minecraft.tags.ItemTags.AXES);
                if (axe) n[3]++;
                if (t >= 800) {
                    if (axe) n[1]++;
                    else if (p.getMainHandItem().is(net.minecraft.tags.ItemTags.SWORDS)) n[2]++;
                }
            }
            if (t == 1200) {
                log("AC-VEX-1 real shield: cooldowns %d; fake shield: axe hits %d (last 400 ticks %d), sword hits last 400 ticks %d", n[0], n[3], n[1], n[2]);
                killFake(server, LEAK_FOE);
                ctx.assertTrue(n[0] >= 2, "AC-VEX-1 A: real shield went into cooldown only " + n[0] + " times");
                ctx.assertTrue(n[1] <= 2, "AC-VEX-1 B: " + n[1] + " axe hits on a shield that never blocks (last 400 ticks)");
                ctx.assertTrue(n[2] >= 10, "AC-VEX-1 B: only " + n[2] + " sword hits (last 400 ticks)");
                finish(ctx);
            }
        });
    }

    // ---------------- AC-KIT-17④ 将军的斧在背包：斧破盾当场取斧 ----------------

    private static final String AXE_FOE = "gt_axe_pack_foe";

    /**
     * 11-07（hotbar_v2 §2 迁移补漏）：将军领内置默认 kit（快捷栏 9 格照作者排法全满、斧在背包），贴身（≤ 弩 closeEnter 5 格）对一名一直举原版盾、
     * 不还手的假人：斧破盾由统一前奏把背包里的斧取上快捷栏，用斧砍进盾冷却。改前 AxeBreak 只认快捷栏，将军从不破盾
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_general_axe_pack", structure = "fakesoldiers-gametest:arena", maxTicks = 1100)
    public void generalFetchesItsBackpackAxeAndBreaksARaisedShield(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        reset(ctx, 7741);
        arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        killFake(server, AXE_FOE);
        spawnFake(server, ctx, AXE_FOE, new Vec3(16.5, 1, 16.5), 90f);
        spawn(ctx, new Vec3(13.5, 1, 16.5), -90f, TroopFixture.GENERAL, null);
        ServerPlayer[] bot = {null}, foe = {null};
        long[] start = {-1};
        ctx.failIfEver(() -> {
            if (foe[0] == null) {
                if ((foe[0] = server.getPlayerList().getPlayerByName(AXE_FOE)) == null) return;
                dummyPlayer(foe[0]);
                foe[0].setNoGravity(false);
                foe[0].getInventory().clearContent();
                foe[0].setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.SHIELD));
                command(server, "player " + AXE_FOE + " stop");
                BotInput.remove(foe[0].getUUID());
            }
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                // 内置默认本身（不读存档覆盖）；断言斧确实只在背包
                KitIssue.apply(bot[0], Kits.builtinDefault(server, io.github.noncontextual.playerecho.army.TroopFixture.kit(io.github.noncontextual.playerecho.army.LeaderArmy.nullPreset(), "general")), null);
                var inv = bot[0].getInventory();
                boolean hot = false, pack = false;
                for (int i = 0; i < 36; i++) if (inv.getItem(i).is(net.minecraft.tags.ItemTags.AXES)) { if (i < 9) hot = true; else pack = true; }
                ctx.assertTrue(!hot && pack, "builtin general kit: axe only in the backpack (hotbar " + hot + ", pack " + pack + ")");
                String name = bot[0].getName().getString();
                // 钉住被测分支以外的抽值（L-102）：档 3（同 AC-VEX-1；tier.perfect 不是档案里的数值习惯，不能 setHabit，档 3 每 decideEvery tick 重掷切不切斧）
                NullArmy.setHabit(name, "tier.axeBreak", "3");
                NullArmy.setHabit(name, "tier.reaction", "3");
            }
            ServerPlayer p = bot[0], e = foe[0];
            if (e.getHealth() < 300) e.setHealth(1024f);
            Vec3 home = ctx.absoluteVec(new Vec3(16.5, 1, 16.5));
            if (e.distanceToSqr(home) > 0.04) e.snapTo(home.x, e.getY(), home.z, e.getYRot(), e.getXRot());
            float yaw = (float) (Math.toDegrees(Math.atan2(p.getZ() - e.getZ(), p.getX() - e.getX())) - 90);
            e.setYRot(yaw);
            e.setYHeadRot(yaw);
            e.setYBodyRot(yaw);
            BotInput.of(e).release(e);
            BotInput.holdUse(e);
            long now = ctx.getTick();
            if (start[0] < 0) start[0] = now;
            long t = now - start[0];
            boolean axe = p.getMainHandItem().is(net.minecraft.tags.ItemTags.AXES);
            if (e.getCooldowns().isOnCooldown(e.getOffhandItem()) && axe) {
                log("AC-KIT-17 PASS general broke the shield with the fetched axe after %d ticks (axe slot %d)", t, p.getInventory().getSelectedSlot());
                killFake(server, AXE_FOE);
                finish(ctx);
                return;
            }
            if (t % 100 == 0) log("AC-KIT-17 axe t=%d main=%s dist=%.2f foeBlock=%s", t, p.getMainHandItem().getItem(), p.distanceTo(e), e.isBlocking());
            if (t >= 1000) {
                killFake(server, AXE_FOE);
                ctx.assertTrue(false, "AC-KIT-17: the general never broke the raised shield with its backpack axe in 1000 ticks");
            }
        });
    }

    // ---------------- AC-Q4-2 交战中举盾不点按右键 ----------------

    private static final String SHIELD_FOE = "gt_shield_foe";

    /**
     * 兵（默认 kit，副手盾）对一名拿剑、每 12 tick 挥一次、一直面朝兵的敌对假人（站着不动），交战 600 tick：
     * 逐 tick 记服务端举盾状态与右键按下 / 松开，按"举起不到 5 tick（盾还没生效）又放下"的次数判点按
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_q4_combat", structure = "fakesoldiers-gametest:arena", maxTicks = 900)
    public void ac_q4_2_shield_combat(GameTestHelper ctx) {
        reset(ctx, 7704);
        arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        killFake(server, SHIELD_FOE);
        spawnFake(server, ctx, SHIELD_FOE, new Vec3(16.5, 1, 16.5), 90f);
        spawn(ctx, new Vec3(9.5, 1, 16.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null}, foe = {null};
        long[] start = {-1};
        int[] runs = {0, 0, 0, 0, 0};  // 当前举盾连续 tick、举起次数、不到 5 tick 就放下的次数、放下连续 tick、放下 ≤ 2 tick 又举起的次数
        boolean[] was = {false};
        int[] share = {0, 0};  // AC-COMP-6 照报：副手有盾、对手 ≤ 6 格的 tick 数，其中举着盾的 tick 数
        StringBuilder trace = new StringBuilder();
        java.util.ArrayDeque<String> ring = new java.util.ArrayDeque<>();
        io.github.noncontextual.playerecho.brain.Brain.rProbe = (h, line) -> {
            if (h instanceof SoldierHost ls && ls.p != null && ls.p == bot[0]) {
                ring.addLast("brain s" + server.getTickCount() + " " + line);
                while (ring.size() > 16) ring.removeFirst();
            }
        };
        ctx.failIfEver(() -> {
            if (foe[0] == null) {
                if ((foe[0] = server.getPlayerList().getPlayerByName(SHIELD_FOE)) == null) return;
                dummyPlayer(foe[0]);
                foe[0].setNoGravity(false);
                foe[0].getInventory().setItem(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_SWORD));
                foe[0].getInventory().setSelectedSlot(0);
            }
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0], e = foe[0];
            e.setHealth(1024f);
            Vec3 home = ctx.absoluteVec(new Vec3(16.5, 1, 16.5));
            if (e.distanceToSqr(home) > 0.04) e.snapTo(home.x, e.getY(), home.z, e.getYRot(), e.getXRot());
            double dx = p.getX() - e.getX(), dz = p.getZ() - e.getZ();
            float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90);
            e.setYRot(yaw);
            e.setYHeadRot(yaw);
            e.setYBodyRot(yaw);
            long now = ctx.getTick();
            if (start[0] < 0) {
                if (p.distanceTo(e) > 6) return;
                start[0] = now;
            }
            long t = now - start[0];
            if (t % 12 == 0 && p.distanceTo(e) < 3.2) {
                e.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                e.attack(p);
            }
            boolean up = p.isUsingItem() && p.getUseItem().is(net.minecraft.world.item.Items.SHIELD);
            ring.addLast(String.format(java.util.Locale.ROOT, "test  s%d t=%d up %b hurt %d dist %.2f foeSwing %d", server.getTickCount(), t, up, p.hurtTime, p.distanceTo(e), e.swingTime));
            while (ring.size() > 16) ring.removeFirst();
            if (!up && was[0] && runs[0] < 5) log("AC-Q4-2 short raise (%d ticks) lowered at t=%d; last ticks:\n%s", runs[0], t, String.join("\n", ring));
            if (up) {
                if (!was[0] && runs[1] > 0 && runs[3] <= 2) {runs[4]++;log("AC-Q4-2 re-raise at t=%d after %d down ticks; dist %.2f hurt %d foeSwing %d sel %s; last ticks:\n%s", t, runs[3], p.distanceTo(e), p.hurtTime, e.swingTime, p.getMainHandItem().getItem(), String.join("\n", ring));}
                if (!was[0]) runs[1]++;
                runs[0]++;
                runs[3] = 0;
            } else {
                if (was[0] && runs[0] < 5) runs[2]++;
                runs[0] = 0;
                runs[3]++;
            }
            was[0] = up;
            if (t < 600 && p.getOffhandItem().is(net.minecraft.world.item.Items.SHIELD) && p.distanceTo(e) <= 6) {
                share[0]++;
                if (up) share[1]++;
            }
            if (t < 600) trace.append(up ? '#' : '.');
            if (t == 600) {
                log("AC-Q4-2 trace (600 ticks, # = shield up): %s", trace);
                log("AC-COMP-6 shield-up share (offhand shield, foe <= 6 blocks): %d / %d = %.3f", share[1], share[0], share[0] == 0 ? Double.NaN : (double) share[1] / share[0]);
                log("AC-Q4-2: raises %d, raised < 5 ticks then lowered %d, re-raised within 2 ticks %d (600 ticks of combat)", runs[1], runs[2], runs[4]);
                io.github.noncontextual.playerecho.brain.Brain.rProbe = null;
                killFake(server, SHIELD_FOE);
                ctx.assertTrue(runs[1] >= 3, "AC-Q4-2: only " + runs[1] + " raises");
                ctx.assertTrue(runs[2] <= 0.1 * runs[1], "AC-Q4-2: " + runs[2] + " of " + runs[1] + " raises shorter than the 5-tick block delay");
                ctx.assertTrue(runs[4] == 0, "AC-Q4-2: re-raised within 2 ticks " + runs[4] + " times");
                finish(ctx);
            }
        });
    }

    // ---------------- AC-PARAM-7⑤ 近战决策点没有空集 ----------------

    private static final String EMPTY_FOE = "gt_param7_foe";

    /** NULL 士兵只拿剑（副手清空）对站桩假人（每 12 tick 挥铁剑）600 tick：engage 普通决策点的空集次数照报（预期 0），每个决策点都有选中项或"本 tick 不出手"的记录 */
    @GameTest(environment = "fakesoldiers-gametest:ac_param_7", structure = "fakesoldiers-gametest:arena", maxTicks = 900)
    public void ac_param_7_no_empty_melee(GameTestHelper ctx) {
        reset(ctx, 7731);
        arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        killFake(server, EMPTY_FOE);
        spawnFake(server, ctx, EMPTY_FOE, new Vec3(16.5, 1, 16.5), 90f);
        spawn(ctx, new Vec3(9.5, 1, 16.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null}, foe = {null};
        long[] start = {-1};
        int[] n = {0, 0};  // 决策点、其中空集
        java.util.Map<String, Integer> picks = new java.util.TreeMap<>();
        io.github.noncontextual.playerecho.brain.skill.melee.MainSlot.decisionProbe = (id, key) -> {
            if (!"engage".equals(id) || start[0] < 0) return;
            n[0]++;
            if (key == null) n[1]++;
            picks.merge(key == null ? "<empty>" : key, 1, Integer::sum);
        };
        ctx.failIfEver(() -> {
            if (foe[0] == null) {
                if ((foe[0] = server.getPlayerList().getPlayerByName(EMPTY_FOE)) == null) return;
                dummyPlayer(foe[0]);
                foe[0].setNoGravity(false);
                foe[0].getInventory().setItem(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_SWORD));
                foe[0].getInventory().setSelectedSlot(0);
            }
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0], e = foe[0];
            if (!p.getOffhandItem().isEmpty()) p.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND, net.minecraft.world.item.ItemStack.EMPTY);
            e.setHealth(1024f);
            p.setHealth(20f);
            Vec3 home = ctx.absoluteVec(new Vec3(16.5, 1, 16.5));
            if (e.distanceToSqr(home) > 0.04) e.snapTo(home.x, e.getY(), home.z, e.getYRot(), e.getXRot());
            double dx = p.getX() - e.getX(), dz = p.getZ() - e.getZ();
            float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90);
            e.setYRot(yaw);
            e.setYHeadRot(yaw);
            e.setYBodyRot(yaw);
            long now = ctx.getTick();
            if (start[0] < 0) {
                if (p.distanceTo(e) > 6) return;
                start[0] = now;
            }
            long t = now - start[0];
            if (t % 12 == 0 && p.distanceTo(e) < 3.2) {
                e.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                e.attack(p);
            }
            if (t == 600) {
                io.github.noncontextual.playerecho.brain.skill.melee.MainSlot.decisionProbe = null;
                log("AC-PARAM-7⑤: %d engage decision points, %d empty; picks %s", n[0], n[1], picks);
                killFake(server, EMPTY_FOE);
                ctx.assertTrue(n[0] > 0, "AC-PARAM-7⑤: no decision point traced");
                ctx.assertTrue(n[1] == 0, "AC-PARAM-7⑤: " + n[1] + " empty sets out of " + n[0]);
                finish(ctx);
            }
        });
    }

    /** 600 tick 的举盾 / 命中统计（AC-COMP-5 / 6）；merge 把几段合起来（命中间隔只在段内算） */
    static final class DuelStats {
        int raises, shortRaises, reRaise, shareDen, shareNum, hits;
        /** 照报：潜行 tick、主手不是剑的 tick（间隙动作真的做了没有） */
        int sneakTicks, offWeaponTicks;
        /** 每次举起那一 tick（实际举起的前一 tick 授予）分到右键 HOLD 的技能；短举那次的来源 / 举了几 tick */
        final List<String> raisedBy = new java.util.ArrayList<>(), shortBy = new java.util.ArrayList<>(), reRaiseBy = new java.util.ArrayList<>();
        final List<Integer> hitTicks = new java.util.ArrayList<>();
        final List<Double> gaps = new java.util.ArrayList<>();

        void hit(int t) {
            hits++;
            if (!hitTicks.isEmpty()) gaps.add((double) (t - hitTicks.get(hitTicks.size() - 1)));
            hitTicks.add(t);
        }

        DuelStats merge(DuelStats o) {
            raises += o.raises;
            shortRaises += o.shortRaises;
            reRaise += o.reRaise;
            shareDen += o.shareDen;
            shareNum += o.shareNum;
            hits += o.hits;
            sneakTicks += o.sneakTicks;
            offWeaponTicks += o.offWeaponTicks;
            raisedBy.addAll(o.raisedBy);
            shortBy.addAll(o.shortBy);
            reRaiseBy.addAll(o.reRaiseBy);
            gaps.addAll(o.gaps);
            return this;
        }

        double share() {
            return shareDen == 0 ? Double.NaN : (double) shareNum / shareDen;
        }

        double medianGap() {
            return gaps.isEmpty() ? Double.NaN : SoldierGameTests.median(gaps);
        }

        @Override
        public String toString() {
            return String.format(java.util.Locale.ROOT, "raises %d, <5-tick %d %s, re-raise<=2 %d %s, shield-up share %d/%d = %.3f, hits %d, hit gap median %.1f (n %d), sneak ticks %d, off-sword ticks %d",
                    raises, shortRaises, shortBy, reRaise, reRaiseBy, shareNum, shareDen, share(), hits, medianGap(), gaps.size(), sneakTicks, offWeaponTicks);
        }
    }

    /** 原版玩家上线后 60 tick 无敌（ServerPlayerEntity.joinInvulnerabilityTicks）；再留 10 tick */
    static final int JOIN_WAIT = 70;

    /**
     * AC-Q4-2 场景（站桩假人面朝兵、每 12 tick 在 3.2 格内挥铁剑；每个用它的测试单独一个 environment = 单独一批，不与别的测试同时跑：
     * 两个同种子的 shieldDuel 同时跑会抽到同一个兵名，互相把对方的兵顶掉，part 11 整套第一次就是这样）。seeds 里每个种子出兵两次（同一测试里先后出兵，出兵前把种子流重置到这个种子，
     * 所以两次是同一名兵；不同种子是不同的兵），每次 600 tick（从兵进 6 格算）；兵出来后 config(0 / 1 = 这个种子的第几次, 兵) 改设置；
     * 全部跑完把每个种子的两次统计（runs[i][0 / 1]）交给 judge。
     * 每次出兵走同一条路：等假人上线满 JOIN_WAIT tick、上一名兵真正下线、假人在原位静止满 WorldTape.SIZE + 8 tick，删掉同名的 playerdata，把种子流重置后出兵。
     * part 10 单种子版的两次并不同起点：①第二次出兵时第一名兵还没下线，同名被占改抽了另一个名字（= 另一名兵，mCECJ002UB 对 tnqCWnCN82）；
     * ②假人第一次刚上线，原版上线后 60 tick 的无敌吞掉了第一次的头一剑；③假人留着第一次末尾的几厘米击退偏移和 WorldTape 里的挥手帧。
     * 修完这三处后同配置（两次都关 compose）重跑仍不逐 tick 相同：服务端整体不确定（同一 jar 连跑两次，第一次的结果也不同），单兵命中间隔中位在 20–36 之间跳
     */
    private static void shieldDuel(GameTestHelper ctx, long[] seeds, String foeName, java.util.function.BiConsumer<Integer, ServerPlayer> config,
                                   java.util.function.Consumer<DuelStats[][]> judge) {
        shieldDuel(ctx, seeds, 2, foeName, config, judge);
    }

    /** 同上，每个种子出兵 variants 次（config 的第一个参数 = 这个种子的第几次，0..variants − 1；judge 拿 runs[种子][第几次]） */
    private static void shieldDuel(GameTestHelper ctx, long[] seeds, int variants, String foeName, java.util.function.BiConsumer<Integer, ServerPlayer> config,
                                   java.util.function.Consumer<DuelStats[][]> judge) {
        reset(ctx, seeds[0]);
        arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        killFake(server, foeName);
        spawnFake(server, ctx, foeName, new Vec3(16.5, 1, 16.5), 90f);
        int n = seeds.length * variants;
        ServerPlayer[] bot = {null}, foe = {null};
        String[] names = new String[n], ids = {""};
        long[] start = {-1, 0, 0};  // 本次开始 tick、上一次结束 tick、假人上线 tick
        int[] st = {0, 0, 0, -1};  // 当前举盾连续 tick、放下连续 tick、第几次（0..n-1）、本次已配置（-1 = 等着出兵）
        boolean[] was = {false};
        DuelStats[][] ph = new DuelStats[seeds.length][variants];
        for (DuelStats[] r : ph) for (int k = 0; k < variants; k++) r[k] = new DuelStats();
        String[] useBy = {""};
        GtInput.useProbe = x -> useBy[0] = x;
        java.util.ArrayDeque<String> ring = new java.util.ArrayDeque<>();
        io.github.noncontextual.playerecho.brain.Brain.rProbe = (h, line) -> {
            if (h instanceof SoldierHost ls && ls.p != null && ls.p == bot[0]) {
                ring.addLast("brain s" + server.getTickCount() + " " + line);
                while (ring.size() > 16) ring.removeFirst();
            }
        };
        ctx.failIfEver(() -> {
            if (st[2] >= n) return;
            if (foe[0] == null) {
                if ((foe[0] = server.getPlayerList().getPlayerByName(foeName)) == null) return;
                start[1] = start[2] = ctx.getTick();
                dummyPlayer(foe[0]);
                foe[0].setNoGravity(false);
                foe[0].getInventory().setItem(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_SWORD));
                foe[0].getInventory().setSelectedSlot(0);
            }
            if (st[3] == -1) {
                Vec3 h0 = ctx.absoluteVec(new Vec3(16.5, 1, 16.5));
                foe[0].snapTo(h0.x, h0.y, h0.z, 90f, 0f);
                foe[0].setDeltaMovement(Vec3.ZERO);
                foe[0].setHealth(1024f);
                foe[0].hurtTime = 0;
                foe[0].invulnerableTime = 0;
                String prev = st[2] == 0 ? null : names[st[2] - 1];
                if (prev != null && server.getPlayerList().getPlayerByName(prev) != null || unit(ctx) != null
                        || ctx.getTick() - start[1] < io.github.noncontextual.playerecho.brain.perception.WorldTape.SIZE + 8 || ctx.getTick() - start[2] < JOIN_WAIT) return;
                // 同名再上线会读回上次下线时存的 playerdata / 统计
                if (!ids[0].isEmpty())
                    for (var sp : java.util.List.of(net.minecraft.world.level.storage.LevelResource.PLAYER_DATA_DIR, net.minecraft.world.level.storage.LevelResource.PLAYER_STATS_DIR, net.minecraft.world.level.storage.LevelResource.PLAYER_ADVANCEMENTS_DIR))
                        try (var files = java.nio.file.Files.list(server.getWorldPath(sp))) {
                            for (var f : (Iterable<java.nio.file.Path>) files::iterator) if (f.getFileName().toString().startsWith(ids[0])) java.nio.file.Files.deleteIfExists(f);
                        } catch (java.io.IOException | RuntimeException ignored) {}
                long seed = seeds[st[2] / variants];
                BotUnit.testSeed = seed;
                io.github.noncontextual.playerecho.brain.core.GlobalRng.set(io.github.noncontextual.playerecho.brain.core.Rng.of(new java.util.Random(seed)));
                spawn(ctx, new Vec3(9.5, 1, 16.5), -90f, TroopFixture.SOLDIER, null);
                st[3] = 0;
                return;
            }
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0], e = foe[0];
            names[st[2]] = p.getName().getString();
            ids[0] = p.getStringUUID();
            if (st[3] == 0) {
                config.accept(st[2] % variants, p);
                st[3] = 1;
            }
            boolean hit = e.getHealth() < 1024f;
            e.setHealth(1024f);
            Vec3 home = ctx.absoluteVec(new Vec3(16.5, 1, 16.5));
            if (e.distanceToSqr(home) > 0.04) e.snapTo(home.x, e.getY(), home.z, e.getYRot(), e.getXRot());
            double dx = p.getX() - e.getX(), dz = p.getZ() - e.getZ();
            float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90);
            e.setYRot(yaw);
            e.setYHeadRot(yaw);
            e.setYBodyRot(yaw);
            long now = ctx.getTick();
            if (start[0] < 0) {
                if (p.distanceTo(e) > 6) return;
                start[0] = now;
                st[0] = st[1] = 0;
                was[0] = false;
            }
            long t = now - start[0];
            DuelStats d = ph[st[2] / variants][st[2] % variants];
            if (t >= 600) {
                // 只清自己这名兵（同批里别的测试的兵不动）
                String mine = names[st[2]];
                Dismissal.dismissWhere(server, q -> q.getName().getString().equals(mine));
                bot[0] = null;
                start[0] = -1;
                start[1] = now;
                st[3] = -1;
                if (++st[2] < n) return;
                GtInput.useProbe = null;
                io.github.noncontextual.playerecho.brain.Brain.rProbe = null;
                killFake(server, foeName);
                for (int i = 0; i < seeds.length; i++) {
                    StringBuilder line = new StringBuilder();
                    for (int k = 0; k < variants; k++) line.append(" | ").append(names[variants * i + k]).append(": ").append(ph[i][k]);
                    log("shieldDuel %s seed %d%s", foeName, seeds[i], line);
                    for (int k = 1; k < variants; k++)
                        ctx.assertTrue(names[variants * i] != null && names[variants * i].equals(names[variants * i + k]), "shieldDuel fixture: seed " + seeds[i] + " spawned different soldiers " + names[variants * i] + " / " + names[variants * i + k]);
                }
                judge.accept(ph);
                finish(ctx);
                return;
            }
            if (hit) d.hit((int) t);
            if (t % 12 == 0 && p.distanceTo(e) < 3.2) {
                e.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                e.attack(p);
            }
            boolean up = p.isUsingItem() && p.getUseItem().is(net.minecraft.world.item.Items.SHIELD);
            if (p.isShiftKeyDown()) d.sneakTicks++;
            if (!p.getMainHandItem().is(net.minecraft.tags.ItemTags.SWORDS)) d.offWeaponTicks++;
            ring.addLast(String.format(java.util.Locale.ROOT, "test  s%d t=%d up %b hurt %d dist %.2f", server.getTickCount(), t, up, p.hurtTime, p.distanceTo(e)));
            while (ring.size() > 16) ring.removeFirst();
            if (up) {
                if (!was[0] && d.raises > 0 && st[1] <= 2) {
                    log("shieldDuel %s re-raise t=%d after %d down; last ticks:\n%s", foeName, t, st[1], String.join("\n", ring));
                    d.reRaise++;
                    d.reRaiseBy.add(useBy[0].trim() + "/down" + st[1] + "/t" + t);
                }
                if (!was[0]) {
                    d.raises++;
                    d.raisedBy.add(useBy[0].trim());
                }
                st[0]++;
                st[1] = 0;
            } else {
                if (was[0] && st[0] < 5) {
                    d.shortRaises++;
                    d.shortBy.add(d.raisedBy.isEmpty() ? "?" : d.raisedBy.get(d.raisedBy.size() - 1) + "/" + st[0] + "/t" + t);
                }
                st[0] = 0;
                st[1]++;
            }
            was[0] = up;
            if (p.getOffhandItem().is(net.minecraft.world.item.Items.SHIELD) && p.distanceTo(e) <= 6) {
                d.shareDen++;
                if (up) d.shareNum++;
            }
        });
    }

    /** 各种子第 k 次（0 / 1）合起来 */
    private static DuelStats pooled(DuelStats[][] runs, int k) {
        DuelStats all = new DuelStats();
        for (DuelStats[] r : runs) all.merge(r[k]);
        return all;
    }

    /** AC-COMP-5 的 20 个种子（7704 = AC-Q4-2 的种子；0.8.1 起 7711–7729） */
    static final long[] COMP5_SEEDS = java.util.stream.LongStream.concat(java.util.stream.LongStream.of(7704), java.util.stream.LongStream.rangeClosed(7711, 7729)).toArray();

    /**
     * AC-COMP-5（0.8.1 测法）：间隙动作不拖慢出手——20 个种子，每个种子同一名兵出兵 3 次：关 / 开 / 再关（A / A 对照量服务端不确定的噪声）；
     * 间隙习惯钉人群上端（潜行 8 次/分、滚格 16 串/分）。①每个种子命中间隔中位差（开 − 关）的中位 ≤ 1 tick；②合计命中 开 ≥ 关 × 0.9；③开着时合并的 AC-Q4-2 原线。
     * 不是必过项（③待 AC-Q4-2 换兵不稳裁）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_comp_5", structure = "fakesoldiers-gametest:arena", maxTicks = 48000, required = false)
    public void ac_comp_5_lull_no_delay(GameTestHelper ctx) {
        shieldDuel(ctx, COMP5_SEEDS, 3, "gt_comp5_foe", (k, p) -> {
            habits(p).set("compose.off", k == 1 ? 0 : 1);
            habits(p).override("compose.lull.sneak", 8);
            habits(p).override("compose.lull.hotbar", 16);
        }, runs -> {
            DuelStats off = pooled(runs, 0), on = pooled(runs, 1);
            List<Double> d = new ArrayList<>(), aa = new ArrayList<>();
            for (DuelStats[] r : runs) {
                if (!Double.isNaN(r[0].medianGap()) && !Double.isNaN(r[1].medianGap())) d.add(r[1].medianGap() - r[0].medianGap());
                if (!Double.isNaN(r[0].medianGap()) && !Double.isNaN(r[2].medianGap())) aa.add(r[2].medianGap() - r[0].medianGap());
            }
            double md = median(d);
            log("AC-COMP-5 (%d seeds x off/on/off): paired gap diff on-off %s; A/A off2-off %s | pooled off: %s | on: %s", runs.length, dist(d), dist(aa), off, on);
            ctx.assertTrue(d.size() >= runs.length / 2 && md <= 1, "AC-COMP-5 1: median paired hit-gap diff (on - off) " + md + " over " + d.size() + " seeds; " + dist(d));
            ctx.assertTrue(on.hits >= 0.9 * off.hits, "AC-COMP-5 2: hits on " + on.hits + " vs off " + off.hits);
            ctx.assertTrue(on.raises >= 3 && on.shortRaises <= 0.1 * on.raises && on.reRaise == 0, "AC-COMP-5 3: AC-Q4-2 lines with compose on: " + on);
        });
    }

    /** EM1128-T1 场景：名字、兵数、目标走法（S 站桩挥剑 / C 绕圈 / W 走停） */
    private record FlickCond(String name, int n, char kind) {}

    private static final List<FlickCond> FLICK_CONDS = List.of(
            new FlickCond("t1_n4", 4, 'S'), new FlickCond("t1_n6", 6, 'S'), new FlickCond("t1_n8", 8, 'S'),
            new FlickCond("t2_n4", 4, 'C'), new FlickCond("t2_n6", 6, 'C'), new FlickCond("t2_n8", 8, 'C'),
            new FlickCond("t3_n6", 6, 'W'));

    /**
     * EM1128-T1（docs/waves/BF1128.md「EM1128-T1」）：N 名兵从同一侧接近一个目标，七个场景各 600 tick；间隙滚格钉人群上端（16 串/分）。
     * 近战接近 / 交战里 ComposeDrive 的滚格与打法 holdWeapon 切回剑互抢会隔 tick 频闪：composeDrive 一方的 HotbarAudit 频闪合计须为 0
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_t1_compose_flicker", structure = "fakesoldiers-gametest:arena_open", maxTicks = 7200)
    public void ac_t1_compose_flicker(GameTestHelper ctx) {
        reset(ctx, 11281);
        arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        final int run = 600, setupMax = 300, spawnR = 15, circleR = 6, swingEvery = 12;
        final double arc = Math.toRadians(20), circleSpeed = 0.2;
        final Vec3 mid = new Vec3(40.5, 1, 40.5);
        int[] ci = {0}, phase = {0}, swing = {0}, flick = {0, 0};
        long[] t0 = {0};
        ServerPlayer[] tgt = {null};
        Vec3[] pos = {null}, kb = {Vec3.ZERO};
        double[] theta = {0};
        List<ServerPlayer> us = new ArrayList<>();
        java.util.Map<ServerPlayer, Boolean> sprinting = new java.util.HashMap<>();
        net.minecraft.world.phys.AABB box = ctx.getBounds().inflate(8);
        String tname = "gt_t1_flick";
        ctx.failIfEver(() -> {
            if (ci[0] >= FLICK_CONDS.size()) return;
            FlickCond c = FLICK_CONDS.get(ci[0]);
            long now = ctx.getTick();
            switch (phase[0]) {
                case 0 -> {
                    Dismissal.dismissWhere(server, p -> p.level() == ctx.getLevel() && box.contains(p.position()));
                    if (!units(ctx).isEmpty()) return;
                    killFake(server, tname);
                    Vec3 tAt = c.kind == 'C' ? mid.add(circleR, 0, 0) : mid;
                    spawnFake(server, ctx, tname, tAt, 0f);
                    for (int i = 0; i < c.n; i++) {
                        double a = -Math.PI / 2 - arc + 2 * arc * i / (c.n - 1);
                        Vec3 at = mid.add(Math.cos(a) * spawnR, 0, Math.sin(a) * spawnR);
                        spawn(ctx, at, (float) Math.toDegrees(Math.atan2(-(mid.x - at.x), mid.z - at.z)), TroopFixture.SOLDIER, null);
                    }
                    pos[0] = ctx.absoluteVec(tAt);
                    kb[0] = Vec3.ZERO;
                    theta[0] = 0;
                    tgt[0] = null;
                    swing[0] = 0;
                    t0[0] = now;
                    phase[0] = 1;
                }
                case 1 -> {
                    ctx.assertTrue(now - t0[0] < setupMax, "EM1128-T1 setup " + c.name);
                    if (tgt[0] == null && (tgt[0] = server.getPlayerList().getPlayerByName(tname)) != null) dummyPlayer(tgt[0]);
                    if (tgt[0] != null) flickPlace(tgt[0], pos[0], 0);
                    us.clear();
                    us.addAll(units(ctx));
                    if (tgt[0] == null || us.size() < c.n) return;
                    for (ServerPlayer q : us) {
                        habits(q).override("compose.lull.hotbar", 16);
                        habits(q).override("compose.lull.sneak", 0);
                    }
                    sprinting.clear();
                    t0[0] = now;
                    phase[0] = 2;
                }
                case 2 -> {
                    ServerPlayer e = tgt[0];
                    long t = now - t0[0];
                    if (e.getHealth() < 1024f) {
                        // 每 tick 摆位置会吃掉原版击退：加回（基础 0.4、疾跑一击 + 0.5，地面摩擦 × 0.546）
                        net.minecraft.world.entity.Entity a = e.getLastDamageSource() == null ? null : e.getLastDamageSource().getEntity();
                        if (c.kind != 'S' && a instanceof ServerPlayer ap) {
                            double kx = pos[0].x - ap.getX(), kz = pos[0].z - ap.getZ(), kd = Math.hypot(kx, kz), ks = 0.4 + (sprinting.getOrDefault(ap, ap.isSprinting()) ? 0.5 : 0);
                            if (kd > 1e-6) kb[0] = kb[0].add(kx / kd * ks, 0, kz / kd * ks);
                        }
                        e.setHealth(1024f);
                    }
                    Vec3 prev = pos[0];
                    if (c.kind == 'C') {
                        theta[0] += circleSpeed / circleR;
                        Vec3 m = ctx.absoluteVec(mid);
                        pos[0] = new Vec3(m.x + Math.cos(theta[0]) * circleR, pos[0].y, m.z + Math.sin(theta[0]) * circleR).add(kb[0]);
                        kb[0] = kb[0].scale(0.546);
                    } else if (c.kind == 'W') {
                        if (kb[0].lengthSqr() > 1e-4) {
                            pos[0] = pos[0].add(kb[0]);
                            kb[0] = kb[0].scale(0.546);
                        } else if (t > 20 && (t - 20) % 60 < 40) pos[0] = flee(ctx, pos[0], us, 0.2);
                    }
                    ServerPlayer near = null;
                    for (ServerPlayer q : us) if (q.isAlive() && (near == null || q.distanceToSqr(pos[0]) < near.distanceToSqr(pos[0]))) near = q;
                    double mx = pos[0].x - prev.x, mz = pos[0].z - prev.z;
                    float yaw = c.kind == 'W' && Math.hypot(mx, mz) > 0.05 ? flickYaw(mx, mz) : near == null ? 0 : flickYaw(near.getX() - pos[0].x, near.getZ() - pos[0].z);
                    flickPlace(e, pos[0], yaw);
                    if (c.kind != 'W' && near != null && ++swing[0] >= swingEvery && near.distanceTo(e) <= 3.0) {
                        swing[0] = 0;
                        e.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                        e.attack(near);
                    }
                    for (ServerPlayer q : us) sprinting.put(q, q.isSprinting());
                    if (t < run) return;
                    int fc = 0, fo = 0;
                    for (ServerPlayer q : us)
                        for (var en : BotInput.of(q).hotbar.pairs.entrySet())
                            if (en.getKey().contains("composeDrive")) fc += en.getValue();
                            else fo += en.getValue();
                    flick[0] += fc;
                    flick[1] += fo;
                    log("T1-FLICKER cond=%s compose=%d other=%d", c.name, fc, fo);
                    killFake(server, tname);
                    ci[0]++;
                    phase[0] = 0;
                    if (ci[0] >= FLICK_CONDS.size()) {
                        Dismissal.dismissWhere(server, p -> p.level() == ctx.getLevel() && box.contains(p.position()));
                        log("T1-FLICKER total compose=%d other=%d", flick[0], flick[1]);
                        ctx.assertTrue(flick[0] == 0, "EM1128-T1: composeDrive hotbar flickers " + flick[0]);
                        finish(ctx);
                    }
                }
                default -> { }
            }
        });
    }

    private static void flickPlace(ServerPlayer e, Vec3 at, float yaw) {
        e.snapTo(at.x, at.y, at.z, yaw, 0);
        e.setYHeadRot(yaw);
        e.setDeltaMovement(Vec3.ZERO);
    }

    /** 原版 yaw：朝向 (dx, dz) */
    private static float flickYaw(double dx, double dz) {
        return (float) Math.toDegrees(Math.atan2(-dx, dz));
    }

    /** 配对差的分布：n、p10 / p50 / p90、符号检验 90% 区间（第 k 小到第 n − k + 1 小，k 取二项 n, 0.5 的 5% 分位） */
    static String dist(List<Double> xs) {
        if (xs.isEmpty()) return "n 0";
        List<Double> s = new ArrayList<>(xs);
        s.sort(null);
        int n = s.size(), k = 0;
        double cum = 0;
        for (int i = 0; i <= n; i++) {
            double pr = Math.exp(lnC(n, i) - n * Math.log(2));
            if (cum + pr > 0.05) break;
            cum += pr;
            k = i + 1;
        }
        String ci = k >= 1 && k <= n - k + 1 ? String.format(java.util.Locale.ROOT, "[%.1f, %.1f]", s.get(k - 1), s.get(n - k)) : "n/a";
        return String.format(java.util.Locale.ROOT, "n %d p10 %.1f p50 %.1f p90 %.1f sign-90%% %s", n, s.get((int) (0.1 * (n - 1))), median(s), s.get((int) Math.ceil(0.9 * (n - 1))), ci);
    }

    private static double lnC(int n, int k) {
        double r = 0;
        for (int i = 1; i <= k; i++) r += Math.log(n - k + i) - Math.log(i);
        return r;
    }

    // ---------------- AC-ENC-2 / 3 人多时包围 ----------------

    /** 背离 16 格内士兵平均位置走 speed 格；离场地中心 25 格外开始往中心拐，留在 80 × 80 里 */
    private static Vec3 flee(GameTestHelper ctx, Vec3 at, List<ServerPlayer> soldiers, double speed) {
        double cx = 0, cz = 0;
        int n = 0;
        for (ServerPlayer q : soldiers) {
            if (q.distanceToSqr(at) > 16 * 16) continue;
            cx += q.getX();
            cz += q.getZ();
            n++;
        }
        if (n == 0) return at;
        double ax = at.x - cx / n, az = at.z - cz / n, a = Math.hypot(ax, az);
        if (a < 1e-6) return at;
        Vec3 mid = ctx.absoluteVec(new Vec3(40, 1, 40));
        double mx = mid.x - at.x, mz = mid.z - at.z, m = Math.hypot(mx, mz), pull = Math.max(0, (m - 25) / 10);
        double dx = ax / a + (m > 1e-6 ? pull * mx / m : 0), dz = az / a + (m > 1e-6 ? pull * mz / m : 0), d = Math.hypot(dx, dz);
        return d < 1e-6 ? at : new Vec3(at.x + dx / d * speed, at.y, at.z + dz / d * speed);
    }

    /** 8 格内士兵相对目标的方位，相邻方位最大夹角（度）；不到 min 名返回 NaN */
    static double maxGap(Vec3 target, List<ServerPlayer> soldiers, int min) {
        List<Double> b = new ArrayList<>();
        for (ServerPlayer q : soldiers)
            if (Math.hypot(q.getX() - target.x, q.getZ() - target.z) <= 8) b.add(Math.toDegrees(Math.atan2(q.getZ() - target.z, q.getX() - target.x)));
        if (b.size() < min) return Double.NaN;
        b.sort(null);
        double gap = 360 - (b.get(b.size() - 1) - b.get(0));
        for (int i = 1; i < b.size(); i++) gap = Math.max(gap, b.get(i) - b.get(i - 1));
        return gap;
    }

    private static double median(List<Double> xs) {
        if (xs.isEmpty()) return Double.NaN;
        List<Double> s = new ArrayList<>(xs);
        s.sort(null);
        return s.get(s.size() / 2);
    }

    private static final String ENC_T = "gt_enc_t";
    private static final Vec3 ENC_TARGET = new Vec3(40.5, 1, 30.5);

    // AC-ENC-2（包围覆盖带）的测试 11-14 删掉：0.7.7 起从没过过（缺口中位 200–318°，线 180°），一直是「照报不必过」，每遍全集都红（作者 11-14「扔掉没用的测试」）

    private static final String[] ENC_FOES = {"gt_enc_f0", "gt_enc_f1", "gt_enc_f2"};

    /** AC-ENC-3：2 名兵对 3 名敌人（一名逃、两名在它左右 2 格跟着），encircle.use 钉 1，400 tick 不占方位 */
    @GameTest(environment = "fakesoldiers-gametest:ac_enc_3", structure = "fakesoldiers-gametest:arena_open", maxTicks = 700)
    public void ac_enc_3_outnumbered(GameTestHelper ctx) {
        reset(ctx, 7706);
        arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        for (int i = 0; i < 3; i++) {
            killFake(server, ENC_FOES[i]);
            spawnFake(server, ctx, ENC_FOES[i], ENC_TARGET.add(2 * i - 2, 0, 0), 0f);
        }
        spawn(ctx, new Vec3(38.5, 1, 20.5), 0f, TroopFixture.SOLDIER, null);
        spawn(ctx, new Vec3(42.5, 1, 20.5), 0f, TroopFixture.SOLDIER, null);
        ServerPlayer[] foes = new ServerPlayer[3];
        List<ServerPlayer> us = new ArrayList<>();
        long[] start = {-1};
        int[] flankTicks = {0}, done = {0};
        Vec3[] pos = {null};
        ctx.failIfEver(() -> {
            if (done[0] == 1) return;
            for (int i = 0; i < 3; i++) if (foes[i] == null && (foes[i] = server.getPlayerList().getPlayerByName(ENC_FOES[i])) != null) dummyPlayer(foes[i]);
            if (Arrays.stream(foes).anyMatch(f -> f == null)) return;
            if (us.size() < 2) {
                us.clear();
                us.addAll(units(ctx));
                if (us.size() < 2) return;
                for (ServerPlayer q : us) NullArmy.soldier(q.getUUID()).habits.profile().override("encircle.use", 1.0);
                start[0] = ctx.getTick();
                pos[0] = ctx.absoluteVec(ENC_TARGET);
            }
            long t = ctx.getTick() - start[0];
            Vec3 prev = pos[0];
            if (t > 20) pos[0] = flee(ctx, pos[0], us, 0.2);
            double dx = pos[0].x - prev.x, dz = pos[0].z - prev.z, d = Math.hypot(dx, dz);
            double sx = d > 1e-6 ? -dz / d : 1, sz = d > 1e-6 ? dx / d : 0;
            for (int i = 0; i < 3; i++) {
                Vec3 at = pos[0].add(sx * 2 * (i - 1), 0, sz * 2 * (i - 1));
                foes[i].snapTo(at.x, at.y, at.z, 0, 0);
                foes[i].setDeltaMovement(Vec3.ZERO);
                foes[i].setHealth(1024f);
            }
            for (ServerPlayer q : us) {
                var snap = BrainProbe.of(NullArmy.soldier(q.getUUID())).legacy("shadow.snap", io.github.noncontextual.playerecho.brain.core.Snapshot.class);
                if (snap != null && snap.encircle.flanking) flankTicks[0]++;
            }
            if (t >= 400) {
                log("AC-ENC-3: 2 vs 3, flanking soldier-ticks %d", flankTicks[0]);
                for (String f : ENC_FOES) killFake(server, f);
                done[0] = 1;
                ctx.assertTrue(flankTicks[0] == 0, "AC-ENC-3: soldiers flanked while outnumbered (" + flankTicks[0] + " soldier-ticks)");
                finish(ctx);
            }
        });
    }

    // ---------------- AC-UNR-1 绕远路追一个站着的靶子不丢目标（0.7.8，TODO 4m） ----------------

    /**
     * AC-UNR-1：两块 10 格高的台子（x 1–10、x 23–34，z 10–78）隔 12 格空当，桥在 z = 75；兵在左台中段（z 40.5），靶子（不动的尸壳）在右台正对面，
     * 兵手里方块只剩 4 块。走到桥再回来，离靶子的直线距离先变远后变近：从第一次获取到够着它，当前目标一直是它（丢目标 0 次），
     * 且直线最近距离不缩短 0.5 格的最长一段 > 200 tick（场景确实考到不可达规则）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_unr_1", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void ac_unr_1_detour_keeps_target(GameTestHelper ctx) {
        reset(ctx, 7802);
        arena(ctx, 16);
        GtFixtures.fillUpdate(ctx, 1, 1, 10, 10, 10, 78, Blocks.STONE);
        GtFixtures.fillUpdate(ctx, 23, 1, 10, 34, 10, 78, Blocks.STONE);
        GtFixtures.fillUpdate(ctx, 11, 10, 75, 22, 10, 75, Blocks.STONE);
        net.minecraft.world.entity.monster.zombie.Husk target = dummy(ctx, new Vec3(28.5, 11, 40.5));
        spawn(ctx, new Vec3(6.5, 11, 40.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        boolean[] prepared = {false};
        long[] acquired = {-1}, bestAt = {-1};
        int[] drops = {0}, longest = {0};
        double[] best = {Double.MAX_VALUE};
        boolean[] had = {false};
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            if (!prepared[0]) {
                // 方块只留 4 块：搭不过 12 格空当；B3-2 起追敌也经 M0 选珍珠 / 风弹 / 鞘翅，这些也拿走，场景才考到绕路规则
                var inv = p.getInventory();
                boolean kept = false;
                if (p.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).is(net.minecraft.world.item.Items.ELYTRA))
                    p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, net.minecraft.world.item.ItemStack.EMPTY);
                for (int i = 0; i < 36; i++) {
                    var st = inv.getItem(i);
                    if (st.is(net.minecraft.world.item.Items.ENDER_PEARL) || st.is(net.minecraft.world.item.Items.WIND_CHARGE) || st.is(net.minecraft.world.item.Items.ELYTRA)
                            || st.is(net.minecraft.world.item.Items.FIREWORK_ROCKET)) inv.setItem(i, net.minecraft.world.item.ItemStack.EMPTY);
                    if (!ItemCaps.block(inv.getItem(i))) continue;
                    if (!kept) {
                        inv.getItem(i).setCount(4);
                        kept = true;
                    } else inv.setItem(i, net.minecraft.world.item.ItemStack.EMPTY);
                }
                prepared[0] = true;
                return;
            }
            BotUnit su = NullArmy.soldier(p.getUUID());
            long now = ctx.getTick();
            boolean has = su != null && su.targeting.current() == target.getId();
            if (has && acquired[0] < 0) {
                acquired[0] = now;
                bestAt[0] = now;
            }
            if (had[0] && !has) {
                drops[0]++;
                log("AC-UNR-1 t=%d dropped the target at %.1f blocks (path %s)", now, p.distanceTo(target), su == null ? "?" : su.nav().following());
            }
            had[0] = has;
            if (acquired[0] >= 0) {
                double d = p.distanceTo(target);
                if (d < best[0] - 0.5) {
                    best[0] = d;
                    bestAt[0] = now;
                }
                longest[0] = (int) Math.max(longest[0], now - bestAt[0]);
            }
            Vec3 rel = ctx.relativeVec(p.position());
            if (now % 100 == 0) log("AC-UNR-1 t=%d pos=%.1f,%.1f,%.1f target=%b", now, rel.x, rel.y, rel.z, has);
            if (rel.y < 9) throw error(ctx, "AC-UNR-1: fell to y=%.2f", rel.y);
            if (Crosshair.inReach(p, target, Range.MELEE_REACH) && p.hasLineOfSight(target) && rel.x > 20) {
                log("AC-UNR-1: reached the target at tick %d (acquired %d), drops %d, longest no-closer streak %d ticks", now, acquired[0], drops[0], longest[0]);
                ctx.assertTrue(drops[0] == 0, "AC-UNR-1: dropped the target " + drops[0] + " times on the detour");
                ctx.assertTrue(longest[0] > 200, "AC-UNR-1: the detour never went 200 ticks without getting closer (" + longest[0] + "), scenario does not test the rule");
                finish(ctx);
            }
            if (now >= 2380) throw error(ctx, "AC-UNR-1: did not reach the target, at %.1f,%.1f,%.1f, drops %d", rel.x, rel.y, rel.z, drops[0]);
        });
    }
    // ---------------- AC-PE-2..4 士兵残血珍珠拉开再吃（0.7.8，TODO 4g） ----------------

    /** 一回合的记录：扔珍珠、传送、传送后着地点、第一口金苹果、离地最高、珍珠出手时是否在空中 */
    private static final class PearlRound {
        long start, pearlAt = -1, tpAt = -1, eatAt = -1, droppedAt = -1;
        int thrown;
        double landAway = Double.NaN, peak;
        boolean pearlInAir;
        int teleports;
        /** 诊断：出手那一 tick 快照里逃生看得见的敌人数（目标 + 其余）、珍珠实体最后的位置与是否还在 */
        int seenAtThrow = -1;
        Vec3 pearlLast;
        boolean pearlAlive;
    }

    private static int countItem(ServerPlayer p, net.minecraft.world.item.Item item) {
        int n = 0;
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) if (inv.getItem(i).is(item)) n += inv.getItem(i).getCount();
        return n;
    }

    /**
     * 士兵血量 6、escapePearl.use 钉 1，敌对村民（不动）站在 rings 的位置、轮流每 10 tick 打它一下；每回合开头把兵摆回 (40.5, 1, 40.5)、
     * 补满珍珠（pearls 为假时拿掉）、wind 为真时第 6 格放风弹；回合之间先回满血 40 tick（离开 HEAL，下一段残血重新掷签）。
     * 每回合最多 maxAge tick，回合记录交给 judge
     */
    /** 调试 AC-PE-2：逐 tick 记连招状态（扔出到开吃之间） */
    private static final boolean PE_TRACE = false;

    private static void pearlTrials(GameTestHelper ctx, String teamName, long seed, double[][] rings, boolean pearls, boolean wind, int rounds, int maxAge,
                                    java.util.function.Consumer<List<PearlRound>> judge) {
        pearlTrials(ctx, teamName, seed, rings, pearls, wind, rounds, maxAge, 0, false, judge);
    }

    /** @param dropTo &gt; 0：连招进 PEARL 段、珍珠还没出手时把血量压到这个值（到出手或开吃为止），之后围着的人不再打（PE-RECHECK） */
    private static void pearlTrials(GameTestHelper ctx, String teamName, long seed, double[][] rings, boolean pearls, boolean wind, int rounds, int maxAge,
                                    float dropTo, boolean pursue, java.util.function.Consumer<List<PearlRound>> judge) {
        reset(ctx, seed);SoldierGameTests.bestBot();
        arena(ctx, 6);
        var ring = GtFixtures.pearlThreats(ctx, teamName, rings);
        Vec3 home = new Vec3(40.5, 1, 40.5);
        spawn(ctx, home, 0f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        List<PearlRound> done = new ArrayList<>();
        PearlRound[] cur = {null};
        long[] restUntil = {-1};
        int[] pearlsLeft = {0};
        ctx.failIfEver(() -> {
            if (done.size() >= rounds) return;
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            BotUnit u = NullArmy.soldier(p.getUUID());
            if (u == null || BrainProbe.of(u).legacy("shadow",Soldier.class) == null || BrainProbe.of(u).legacy("shadow.pearlEscape",io.github.noncontextual.playerecho.brain.skill.escape.SoldierPearlEscape.class) == null) return;
            long now = ctx.getTick();
            if (cur[0] == null) {
                // 上一回合的连招 / 进食结束了才歇（不然下一回合接着吃上一口）
                if (restUntil[0] < 0 && (BrainProbe.of(u).legacy("shadow.pearlEscape.active()",Boolean.class) || p.isUsingItem())) {
                    p.setHealth(20f);
                    return;
                }
                if (restUntil[0] < 0) {
                    // 回满血歇一会：离开 HEAL，下一段残血重新掷签
                    p.setHealth(20f);
                    GtFixtures.enemyTeam(teamName, false);
                    restUntil[0] = now + 40;
                    return;
                }
                if (now < restUntil[0]) return;
                restUntil[0] = -1;
                // 本组验收投珠连招，避免抽到直飞或疾跑击退。
                u.habits.profile().override("airEscape.glide", 0);
                u.habits.profile().override("knock.pref", 0);
                u.habits.profile().override("escapePearl.use", 1.0);
                var inv = p.getInventory();
                for (int i = 0; i < inv.getContainerSize(); i++)
                    if (inv.getItem(i).is(net.minecraft.world.item.Items.ENDER_PEARL) || inv.getItem(i).is(net.minecraft.world.item.Items.WIND_CHARGE)) inv.setItem(i, net.minecraft.world.item.ItemStack.EMPTY);
                if (pearls) inv.setItem(5, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.ENDER_PEARL, 16));
                if (wind) inv.setItem(6, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.WIND_CHARGE, 64));
                // 血量 6 时 TotemSwap（REFLEX）会抢快捷栏把图腾换到副手，抢的那几 tick 进食那一捆被拒、开吃晚 3–4 tick（S4 第 4 回合 14 tick）；
                // 本测试测的是逃生连招，开局就让副手是图腾（多数兵在这个血量本来就已换上）
                inv.setItem(40, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.TOTEM_OF_UNDYING));
                Vec3 h = ctx.absoluteVec(home);
                GtFixtures.resetRing(ctx, ring, rings);
                // 面向前两名，起跳前就能看到包围。
                p.snapTo(h.x, h.y, h.z, -45, 0);
                p.setOnGround(true);
                GtFixtures.enemyTeam(teamName, true);
                p.setDeltaMovement(Vec3.ZERO);
                // 上一回合的金苹果留下吸收 4 和再生：逃逸线比 health + absorption（situations.json lowHp），6 + 4 = 10 高过 retreatHp.enter
                // （AC-PE-2 种子 7821 那名兵抽到 8），回合开头就不在残血线下、要等吸收被打掉——每回合都从同一个「血量 6、没有吸收」开始
                p.removeAllEffects();
                p.setAbsorptionAmount(0f);
                p.setHealth(6f);
                cur[0] = new PearlRound();
                cur[0].start = now;
                cur[0].teleports = PearlTeleports.count(p.getUUID());
                pearlsLeft[0] = countItem(p, net.minecraft.world.item.Items.ENDER_PEARL);
                return;
            }
            PearlRound r = cur[0];
            long age = now - r.start;
            double floor = ctx.absoluteVec(home).y;
            r.peak = Math.max(r.peak, p.getY() - floor);
            // 围着的人轮流打一下（传送走之前；之后离得远，打不着）
            if (dropTo > 0 && r.droppedAt < 0 && r.pearlAt < 0
                    && "pearl".equals(BrainProbe.of(u).legacy("shadow.pearlEscape.inner()",io.github.noncontextual.playerecho.brain.skill.escape.WindPearlEscape.class).phase())) r.droppedAt = age;
            // 自然回血会在出手前把血量拉回珍珠扣血线上（kit 保护 16 时扣 1.8，1 血 10 tick 回到 1.83）：压到出手或开吃为止
            if (r.droppedAt >= 0 && r.pearlAt < 0 && r.eatAt < 0 && p.getHealth() > dropTo) p.setHealth(dropTo);
            if (age % 10 == 0 && r.tpAt < 0 && r.droppedAt < 0) p.hurtServer(ctx.getLevel(), ctx.getLevel().damageSources().mobAttack(ring.get((int) (age / 10) % ring.size())), 0.5f);
            if (p.getHealth() > 8f && r.eatAt < 0) p.setHealth(6f);
            int left = countItem(p, net.minecraft.world.item.Items.ENDER_PEARL);
            if (r.pearlAt < 0 && left < pearlsLeft[0]) {
                r.pearlAt = age;
                r.pearlInAir = !p.onGround();
                var sn = BrainProbe.of(u).legacy("shadow.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class);
                r.seenAtThrow = sn == null ? -1 : io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan.visibleEnemies(sn).size();
            }
            if (r.pearlAt >= 0 && r.tpAt < 0) {
                var flying = ctx.getLevel().getEntitiesOfClass(net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl.class, p.getBoundingBox().inflate(64), e -> e.getOwner() == p);
                r.pearlAlive = !flying.isEmpty();
                if (!flying.isEmpty()) r.pearlLast = ctx.relativeVec(flying.get(0).position());
            }
            Vec3 at = p.position();
            if (r.pearlAt >= 0 && r.tpAt < 0 && PearlTeleports.count(p.getUUID()) > r.teleports) {
                r.tpAt = age;
                if (pursue) {
                    Vec3 dest = at.add(p.getLookAngle().multiply(1, 0, 1).normalize().scale(4));
                    ring.get(0).snapTo(dest.x, dest.y, dest.z, 0, 0);
                }
            }
            if (r.tpAt >= 0 && Double.isNaN(r.landAway) && p.onGround()) {
                double away = Double.MAX_VALUE;
                for (var v : ring) away = Math.min(away, Math.hypot(at.x - v.getX(), at.z - v.getZ()));
                r.landAway = away;
            }
            if (r.eatAt < 0 && p.isUsingItem() && p.getUseItem().is(net.minecraft.world.item.Items.GOLDEN_APPLE)) r.eatAt = age;
            if (PE_TRACE && r.eatAt < 0 && age <= 40) {
                BotInput bi = BotInput.of(p);
                log("PE trace round %d age %d: %s | sel=%d using=%s active=%s pearls=%d use=%s ground=%s",
                        done.size() + 1, age, BrainProbe.of(u).legacy("shadow.pearlEscape.inner()",io.github.noncontextual.playerecho.brain.skill.escape.WindPearlEscape.class).debugState(ctx.getLevel().getServer().getTickCount()), p.getInventory().getSelectedSlot(), p.isUsingItem(),
                        p.getUseItem().getItem(), left, bi.report.use, p.onGround());
            }
            r.thrown = pearlsLeft[0] - left;
            // 0.7.9（AC-PE-6）起珍珠还在飞就开吃：扔过珍珠的回合要等传送落地才收
            boolean finished = r.eatAt >= 0 && (r.pearlAt < 0 || !Double.isNaN(r.landAway)) && age >= r.eatAt + 2 && (!pursue || age >= r.pearlAt + 60) && (r.droppedAt < 0 || age >= r.droppedAt + 40);
            if (finished || age >= maxAge) {
                log("AC-PE round %d: pearl@%d (air %b) tp@%d eat@%d landAway=%.1f peak=%.1f starts=%d thrown=%d side=%.0f enemiesSeen=%d%s", done.size() + 1, r.pearlAt, r.pearlInAir, r.tpAt, r.eatAt,
                        r.landAway, r.peak, BrainProbe.of(u).legacy("shadow.pearlEscape.starts()",Integer.class), r.thrown, BrainProbe.of(u).legacy("shadow.pearlEscape.inner().side()",Double.class), r.seenAtThrow,
                        r.pearlAt >= 0 && r.tpAt < 0 ? String.format(java.util.Locale.ROOT, " pearlAlive=%b pearlLast=%s unit=%s", r.pearlAlive, r.pearlLast, ctx.relativeVec(p.position())) : "");
                done.add(r);
                cur[0] = null;
                if (done.size() >= rounds) {
                    GtFixtures.enemyTeam(teamName, false);
                    judge.accept(done);
                    finish(ctx);
                }
            }
        });
    }

    /** AC-PE-2：两名村民 2.5 格、地上扔珍珠：5 回合落点离最近村民中位 ≥ 20 格，每回合第一口在出手后 6–12 tick（AC-PE-6，珍珠飞行中开吃） */
    @GameTest(environment = "fakesoldiers-gametest:ac_pe_2", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1800)
    public void ac_pe_2_pearl_escape(GameTestHelper ctx) {
        pearlTrials(ctx, "gt_pe2", 7821, new double[][]{{43.0, 40.5}, {40.5, 43.0}}, true, false, 5, 200, rs -> {
            List<Double> away = new ArrayList<>();
            for (PearlRound r : rs) {
                ctx.assertTrue(r.pearlAt >= 0 && r.pearlAt <= 100, "AC-PE-2: no pearl within 100 ticks (" + r.pearlAt + ")");
                ctx.assertTrue(r.tpAt >= 0, "AC-PE-2: pearl thrown but never landed");
                ctx.assertTrue(r.eatAt >= r.pearlAt + 6 && r.eatAt <= r.pearlAt + 12, "AC-PE-2: first bite at " + r.eatAt + ", pearl at " + r.pearlAt);
                away.add(r.landAway);
            }
            double med = median(away);
            log("AC-PE-2: landing distances %s, median %.1f", away, med);
            ctx.assertTrue(med >= 20, "AC-PE-2: landing median " + med + " < 20");
        });
    }

    /** AC-PE-3：同 AC-PE-2 拿掉珍珠：连招一次都不开始、不扔珍珠 */
    @GameTest(environment = "fakesoldiers-gametest:ac_pe_3", structure = "fakesoldiers-gametest:arena_open", maxTicks = 600)
    public void ac_pe_3_no_pearl(GameTestHelper ctx) {
        pearlTrials(ctx, "gt_pe3", 7822, new double[][]{{43.0, 40.5}, {40.5, 43.0}}, false, false, 1, 200, rs -> {
            PearlRound r = rs.get(0);
            ServerPlayer p = unit(ctx);
            int starts = p == null ? -1 : BrainProbe.of(NullArmy.soldier(p.getUUID())).legacy("shadow.pearlEscape.starts()",Integer.class);
            log("AC-PE-3: no pearl: starts %d, pearl %d, eat %d", starts, r.pearlAt, r.eatAt);
            ctx.assertTrue(starts == 0 && r.pearlAt < 0, "AC-PE-3: escape started without a pearl (" + starts + ")");
        });
    }

    /** AC-PE-4：三名村民围着、快捷栏有风弹：3 回合 ≥ 2 回合离地 ≥ 3 格、珍珠空中扔出、传送了、珍珠出手后 6–12 tick 开吃（飞行中开吃，AC-PE-6） */
    @GameTest(environment = "fakesoldiers-gametest:ac_pe_4", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void ac_pe_4_surrounded_wind(GameTestHelper ctx) {
        pearlTrials(ctx, "gt_pe4", 7823, new double[][]{{43.0, 40.5}, {40.5, 43.0}, {38.7, 38.7}}, true, true, 3, 220, rs -> {
            int ok = 0;
            for (PearlRound r : rs) if (r.peak >= 3 && r.pearlAt >= 0 && r.pearlInAir && r.tpAt >= 0 && r.eatAt >= r.pearlAt + 6 && r.eatAt <= r.pearlAt + 12) ok++;
            log("AC-PE-4: surrounded wind+pearl rounds ok %d/3", ok);
            ctx.assertTrue(ok >= 2, "AC-PE-4: wind >= 3, pearl in the air, eat 6-12 t after the pearl (AC-PE-6): " + ok + "/3");
        });
    }

    /** PE-RECHECK（自对战 12-02 b1_flat：start 时扛得住、出手时血已掉到 0.99，落地摔死）：进 PEARL 段后、出手前血量掉到 0.5（低于任何 kit 保护下的珍珠扣血），就不扔珍珠、改吃 */
    @GameTest(environment = "fakesoldiers-gametest:ac_pe_recheck", structure = "fakesoldiers-gametest:arena_open", maxTicks = 600)
    public void ac_pe_recheck_low_hp_no_throw(GameTestHelper ctx) {
        pearlTrials(ctx, "gt_perc", 7821, new double[][]{{43.0, 40.5}, {40.5, 43.0}}, true, false, 1, 200, 0.5f, false, rs -> {
            PearlRound r = rs.get(0);
            ServerPlayer p = unit(ctx);
            log("PE-RECHECK: dropped@%d pearl@%d thrown=%d eat@%d alive=%b hp=%.2f", r.droppedAt, r.pearlAt, r.thrown, r.eatAt, p != null && p.isAlive(), p == null ? -1f : p.getHealth());
            ctx.assertTrue(r.droppedAt >= 0, "PE-RECHECK: escape never reached the pearl phase before throwing");
            ctx.assertTrue(r.thrown == 0, "PE-RECHECK: threw " + r.thrown + " pearl(s) after hp dropped to 0.5 (pearl@" + r.pearlAt + ", dropped@" + r.droppedAt + ")");
            ctx.assertTrue(p != null && p.isAlive(), "PE-RECHECK: soldier died");
        });
    }

    /** AC-PE-6④：第一颗落地后，追兵出现在前方 4 格，须补第二颗 */
    @GameTest(environment = "fakesoldiers-gametest:ac_pe_6", structure = "fakesoldiers-gametest:arena_open", maxTicks = 800)
    public void ac_pe_6_second_pearl(GameTestHelper ctx) {
        pearlTrials(ctx, "gt_pe6", 7826, new double[][]{{43.0, 40.5}, {40.5, 43.0}}, true, false, 1, 300, 0, true, rs -> {
            PearlRound r = rs.get(0);
            log("AC-PE-6: pearls thrown in the round %d", r.thrown);
            ctx.assertTrue(r.tpAt >= 0 && r.landAway < 10 && r.thrown == 2, "AC-PE-6: no second pearl (thrown " + r.thrown + ")");
        });
    }

    // ---------------- 4z5a 目标分散的测量（照报，非必过；TODO 4z5a「先测」） ----------------

    /** A：12 兵对 6 个分散的活尸壳，首领不动手 */
    @GameTest(environment = "fakesoldiers-gametest:m_spread_a", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400, required = false)
    public void m_spread_a_plain(GameTestHelper ctx) {
        spreadMeasure(ctx, 45101, 'a');
    }

    /** B：同 A，首领每 20 tick 打一下身边的 0 号 */
    @GameTest(environment = "fakesoldiers-gametest:m_spread_b", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400, required = false)
    public void m_spread_b_leader_hits(GameTestHelper ctx) {
        spreadMeasure(ctx, 45102, 'b');
    }

    /** C：同 A，对 0 号下攻击指令 */
    @GameTest(environment = "fakesoldiers-gametest:m_spread_c", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400, required = false)
    public void m_spread_c_attack_order(GameTestHelper ctx) {
        spreadMeasure(ctx, 45103, 'c');
    }

    /**
     * 每 5 tick 采样 600 tick：每名敌人此刻被几名兵当目标（分布、每 tick 最大值、0 号所占份额），各兵当前目标的获取来源（SimpleTargetPolicy.Source）。
     * 敌人开 AI 会还手、每 tick 回满血不死；只照报
     */
    private static void spreadMeasure(GameTestHelper ctx, long seed, char mode) {
        net.minecraft.world.entity.monster.zombie.Husk[] en = new net.minecraft.world.entity.monster.zombie.Husk[6];
        long[] mark = {-1};
        int[] perEnemy = new int[13], maxTick = new int[13];
        java.util.Map<io.github.noncontextual.playerecho.brain.core.SimpleTargetPolicy.Source, Integer> src = new java.util.EnumMap<>(io.github.noncontextual.playerecho.brain.core.SimpleTargetPolicy.Source.class);
        int[] zero = {0, 0};
        LeaderOrderGameTests.army(ctx, seed, "gt_spread_" + mode, 12, (p, t) -> {
            if (mark[0] < 0) {
                for (int k = 0; k < 6; k++) {
                    Vec3 at = k == 0 && mode == 'b' ? new Vec3(40.5, 1, 22.5) : new Vec3(30.5 + (k % 3) * 10, 1, 42.5 + (k / 3) * 10);
                    en[k] = dummy(ctx, at);
                    en[k].setNoAi(false);
                }
                if (mode == 'c') LeaderOrderGameTests.say(p, "playerecho army order attack " + en[0].getStringUUID() + " @all");
                mark[0] = t;
                return false;
            }
            for (var e : en) if (e.getHealth() < 900) e.setHealth(1024);
            long dt = t - mark[0];
            if (mode == 'b' && dt % 20 == 0 && p.distanceTo(en[0]) < 3) p.connection.handleInteract(net.minecraft.network.protocol.game.ServerboundInteractPacket.createAttackPacket(en[0], false));
            if (dt >= 100 && dt % 5 == 0) {
                int[] cnt = new int[6];
                for (ServerPlayer q : LeaderOrderGameTests.units(ctx.getLevel().getServer())) {
                    BotUnit u = NullArmy.unitOf(q);
                    if (u == null || u.target == null) continue;
                    for (int k = 0; k < 6; k++) if (u.target == en[k]) cnt[k]++;
                    src.merge(u.targeting.lastAcquiredSource(), 1, Integer::sum);
                }
                int mx = 0;
                for (int k = 0; k < 6; k++) {
                    perEnemy[Math.min(12, cnt[k])]++;
                    mx = Math.max(mx, cnt[k]);
                    zero[1] += cnt[k];
                }
                zero[0] += cnt[0];
                maxTick[Math.min(12, mx)]++;
            }
            if (dt < 700) return false;
            log("M-SPREAD %c: per-enemy attackers hist %s; per-tick max hist %s; share on #0 %.2f (n %d); acquired %s",
                    mode, Arrays.toString(perEnemy), Arrays.toString(maxTick), zero[0] / (double) Math.max(1, zero[1]), zero[1], src);
            for (var e : en) e.discard();
            return true;
        });
    }
}
