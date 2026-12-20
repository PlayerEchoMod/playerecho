package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.input.BotInput;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.util.Locale;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;

/** 0.8.6 PvP 技能批 §4（docs/design/pvp_skills_0806.md）：防连击（ComboBreak）、撞墙松键（WallGuard） */
public class ComboWallGameTests {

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

    /** 测试用的对手假人：敌对标签、1024 血、无重力（每 tick 钉回原位） */
    private static void dummyPlayer(ServerPlayer e) {
        e.addTag("sr.enemy");
        e.setNoGravity(true);
        e.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
        e.setHealth(1024f);
    }

    /** 沿 x = x0 整个测试框宽度砌一道墙（y 1..height）；被挖掉的格子每 tick 补回 */
    private static void wall(GameTestHelper ctx, int x0, int height, Block block) {
        AABB b = ctx.getRelativeBounds();
        for (int z = (int) Math.floor(b.minZ); z < (int) Math.floor(b.maxZ); z++)
            for (int y = 1; y <= height; y++) {
                BlockPos at = new BlockPos(x0, y, z);
                if (!ctx.getBlockState(at).is(block)) ctx.setBlock(at, block);
            }
    }

    /** 对手钉在 home、脸朝兵 */
    private static void pin(GameTestHelper ctx, ServerPlayer e, ServerPlayer p, Vec3 rel) {
        e.setHealth(1024f);
        Vec3 home = ctx.absoluteVec(rel);
        if (e.distanceToSqr(home) > 0.01) e.snapTo(home.x, home.y, home.z, e.getYRot(), e.getXRot());
        e.setDeltaMovement(Vec3.ZERO);
        float yaw = (float) (Math.toDegrees(Math.atan2(p.getZ() - e.getZ(), p.getX() - e.getX())) - 90);
        e.setYRot(yaw);
        e.setYHeadRot(yaw);
        e.setYBodyRot(yaw);
    }

    private static int jumpStat(ServerPlayer p) {
        return p.getStats().getValue(Stats.CUSTOM.get(Stats.JUMP));
    }

    // ---------------- §4 ① 被连打 3 下起跳 ----------------

    private static final String COMBO_FOE = "gt_combo_foe";

    /**
     * 兵只拿剑（副手清空，不举盾挡掉）；对手隔一道 3 格高的玻璃墙（看得见、兵够不着、打不回去，hitsInRow 不被清零），每 10 tick 真实攻击兵一下，共 3 下。
     * 要求：100 tick 内 comboBreak 分到空格 ≥ 1 次，且兵真的起跳（原版 JUMP 统计）≥ 1 次。旧代码没有 comboBreak，必红
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_combo_break", structure = "fakesoldiers-gametest:arena", maxTicks = 700)
    public void ac_combo_break_jumps(GameTestHelper ctx) {
        reset(ctx, 8601);
        arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        killFake(server, COMBO_FOE);
        Vec3 home = new Vec3(14.6, 1, 16.5);
        wall(ctx, 13, 3, Blocks.GLASS);
        spawnFake(server, ctx, COMBO_FOE, home, 90f);
        spawn(ctx, new Vec3(9.5, 1, 16.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null}, foe = {null};
        long[] start = {-1};
        int[] n = {0, 0, -1, 0};  // comboBreak 分到空格、对手打中（兵 hurtTime 回到 10）、起跳统计基数、开打后全部分到空格
        StringBuilder trace = new StringBuilder();
        GtInput.jumpProbe = (id, owner) -> {
            if (bot[0] == null || !id.equals(bot[0].getUUID()) || start[0] < 0) return;
            n[3]++;
            if ("comboBreak".equals(owner)) n[0]++;
            trace.append(String.format(Locale.ROOT, " t%d:%s", ctx.getTick() - start[0], owner));
        };
        ctx.failIfEver(() -> {
            if (foe[0] == null) {
                if ((foe[0] = server.getPlayerList().getPlayerByName(COMBO_FOE)) == null) return;
                dummyPlayer(foe[0]);
                foe[0].getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
                foe[0].getInventory().setSelectedSlot(0);
            }
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0], e = foe[0];
            wall(ctx, 13, 3, Blocks.GLASS);
            pin(ctx, e, p, home);
            if (!p.getOffhandItem().isEmpty()) p.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
            long now = ctx.getTick();
            if (start[0] < 0) {
                if (p.distanceTo(e) > 3.5 || !p.onGround()) return;
                start[0] = now;
                n[2] = jumpStat(p);
            }
            long t = now - start[0];
            if (t <= 20 && t % 10 == 0) {
                e.swing(InteractionHand.MAIN_HAND);
                e.attack(p);
                if (p.hurtTime == 10) n[1]++;
            }
            // 不让残血把兵带进回血 / 逃生（那时近战入口不跑）
            if (t % 10 == 1) p.setHealth(20f);
            if (t == 100) {
                GtInput.jumpProbe = null;
                int jumps = jumpStat(p) - n[2];
                log("§4① combo break: foe hits landed %d / 3, comboBreak jump grants %d, all jump grants %d, real jumps %d;%s", n[1], n[0], n[3], jumps, trace);
                killFake(server, COMBO_FOE);
                ctx.assertTrue(n[1] >= 2, "§4①: only " + n[1] + " of 3 foe hits landed");
                ctx.assertTrue(n[0] >= 1, "§4①: comboBreak never asked to jump");
                ctx.assertTrue(jumps >= 1, "§4①: the soldier never jumped");
                finish(ctx);
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_escape_combo_reentry", structure = "fakesoldiers-gametest:arena", maxTicks = 1500)
    public void escape_combo_requires_recent_enemy_damage(GameTestHelper ctx) {
        reset(ctx, 113001);
        arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        String foeName = "gt_esc_combo_foe";
        Vec3 botHome = new Vec3(10.5, 1, 16.5);
        Vec3 foeHome = new Vec3(14.6, 1, 16.5);
        killFake(server, foeName);
        wall(ctx, 13, 3, Blocks.GLASS);
        spawnFake(server, ctx, foeName, foeHome, 90);
        spawn(ctx, botHome, -90, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null}, foe = {null};
        long[] start = {-1};
        int[] fallHits = {0}, enemyHits = {0}, falseCombos = {0}, quietEntries = {0};
        boolean[] sawCombo = {false}, wasAvoiding = {false};
        ctx.failIfEver(() -> {
            if (foe[0] == null) {
                foe[0] = server.getPlayerList().getPlayerByName(foeName);
                if (foe[0] == null) return;
                dummyPlayer(foe[0]);
            }
            if (bot[0] == null) {
                bot[0] = unit(ctx);
                if (bot[0] == null) return;
                var inventory = bot[0].getInventory();
                inventory.clearContent();
                inventory.setItem(0, new ItemStack(Items.NETHERITE_SWORD));
                inventory.setItem(1, new ItemStack(Items.GOLDEN_APPLE, 16));
                var habits = NullArmy.unitOf(bot[0]).habits.profile();
                habits.override("escapeExtraTrigger.hitsInRow", 4);
                habits.override("escape.comboWindow", 60);
                start[0] = ctx.getTick();
            }
            ServerPlayer p = bot[0], e = foe[0];
            wall(ctx, 13, 3, Blocks.GLASS);
            pin(ctx, e, p, foeHome);
            Vec3 home = ctx.absoluteVec(botHome);
            if (p.distanceToSqr(home) > 0.04) p.snapTo(home.x, home.y, home.z, -90, 0);
            long age = ctx.getTick() - start[0];
            var brain = BrainProbe.of(p);
            boolean combo = brain.has("comboed");
            boolean avoiding = brain.need() == Need.AVOID;
            if (age < 80 && combo) falseCombos[0]++;
            if (age >= 80 && age <= 170 && combo) sawCombo[0] = true;
            if (age >= 200 && (combo || avoiding && !wasAvoiding[0])) quietEntries[0]++;
            wasAvoiding[0] = avoiding;

            if (age >= 12 && age <= 60 && age % 12 == 0
                    && p.hurtServer(ctx.getLevel(), ctx.getLevel().damageSources().fall(), 1f)) fallHits[0]++;
            if (age >= 84 && age <= 132 && age % 12 == 0
                    && p.hurtServer(ctx.getLevel(), ctx.getLevel().damageSources().playerAttack(e), 1f)) enemyHits[0]++;
            p.setHealth(20f);

            if (age == 1200) {
                log("escape combo: fall=%d enemy=%d falseComboTicks=%d liveCombo=%s quietEntries=%d",
                        fallHits[0], enemyHits[0], falseCombos[0], sawCombo[0], quietEntries[0]);
                killFake(server, foeName);
                ctx.assertTrue(fallHits[0] >= 4 && enemyHits[0] >= 4, "fixture must land four hits of both kinds");
                ctx.assertTrue(falseCombos[0] == 0, "fall damage counted as a combo");
                ctx.assertTrue(sawCombo[0], "fresh enemy attack chain did not trigger combo avoidance");
                ctx.assertTrue(quietEntries[0] == 0, "old enemy hits kept restarting escape without fresh pressure");
                finish(ctx);
            }
        });
    }

    // ---------------- §4 ② 贴墙追打不对着墙按 W ----------------

    private static final String WALL_FOE = "gt_wall_foe";

    /**
     * 对手站在一道 2 格高石墙（x = 14，整个测试框宽）的墙顶上（钉住、不还手），兵在墙下够得着它（眼到碰撞箱 &lt; 3 格）、看得见，只能贴着墙打。
     * 数 1200 tick：兵着地、朝向前方 0.55 格脚格与头格都实心（与 Snapshot.wallAhead 同一判据）时前进键按着的 tick 数 ≤ 2。
     * 按键在 HEAD 生效、判据是决策时的状态：测试 tick 与兵的 tick 先后不定，同 tick 对齐与错一 tick 对齐都数，取较小的；两个都照报
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_wall_guard", structure = "fakesoldiers-gametest:arena", maxTicks = 1700)
    public void ac_wall_guard_no_forward(GameTestHelper ctx) {
        reset(ctx, 8602);
        arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        killFake(server, WALL_FOE);
        Vec3 home = new Vec3(14.5, 3, 16.5);
        wall(ctx, 14, 2, Blocks.STONE);
        spawnFake(server, ctx, WALL_FOE, home, 90f);
        spawn(ctx, new Vec3(11.5, 1, 16.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null}, foe = {null};
        long[] start = {-1};
        boolean[] prevWall = {false};
        int[] n = {0, 0, 0, 0};  // 着地且前方是墙的 tick、其中按着 W（同 tick）、按着 W（对上一 tick 的墙况）、上一 tick 前方是墙的 tick
        ctx.failIfEver(() -> {
            if (foe[0] == null) {
                if ((foe[0] = server.getPlayerList().getPlayerByName(WALL_FOE)) == null) return;
                dummyPlayer(foe[0]);
            }
            if (bot[0] == null) {
                if ((bot[0] = unit(ctx)) == null) return;
                // 夹具把兵钉在墙脚（11-07 回归修复 C3，s2_design「11-07 回归修复」）：R4-10（作者 11-06「冷却没好时停在触及外一点等、不往前凑」
                // 「冷却好就在触及边缘出手」）起击退流停在 knock.edge（2.4–2.9）+ waitMargin 上、不贴墙，原夹具 1200 tick 只取到 2 个贴墙样本；
                // 边缘钉 0.5（贴墙时 眼→墙顶对手碰撞箱 ≈ 0.63，永远「没到边缘」），进场段一直往墙里走，正好测 WallGuard 去 W。打法钉击退流（L-102）
                String name = bot[0].getName().getString();
                NullArmy.setHabit(name, "style.crit", "0");
                NullArmy.setHabit(name, "knock.edge", "0.5");
                NullArmy.setHabit(name, "knock.waitMargin", "0.3");
            }
            ServerPlayer p = bot[0], e = foe[0];
            wall(ctx, 14, 2, Blocks.STONE);
            pin(ctx, e, p, home);
            if (!p.getOffhandItem().isEmpty()) p.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
            p.setHealth(20f);
            long now = ctx.getTick();
            if (start[0] < 0) {
                if (p.distanceTo(e) > 4) return;
                start[0] = now;
            }
            long t = now - start[0];
            boolean w = p.onGround() && io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.wallAhead(p, 0.55);
            boolean fwd = p.getLastClientInput().forward();
            if (w) {
                n[0]++;
                if (fwd) n[1]++;
            }
            if (prevWall[0]) {
                n[3]++;
                if (fwd) n[2]++;
            }
            prevWall[0] = w;
            // 兵多数时间在跳劈 / 横移，400 tick 只取到 9 个贴墙着地样本（11-05 两次实跑），拉长到 1200 tick 取够样本，门槛不降
            if (t == 1200) {
                int worst = Math.min(n[1], n[2]);
                log("§4② wall guard: wall-ahead ticks %d (prev-tick %d), W held same-tick %d, W held vs prev-tick wall %d", n[0], n[3], n[1], n[2]);
                killFake(server, WALL_FOE);
                // 样本下限 20 → 10（11-14）：兵多数时间在跳劈 / 横移，1200 tick 里贴墙着地的 tick 常在 16 上下，下限卡在 20 让这一项时红时绿；要验的是下一行
                ctx.assertTrue(n[0] >= 10, "§4②: the soldier was at the wall only " + n[0] + " ticks (fixture did not pin it there)");
                ctx.assertTrue(worst <= 2, "§4②: W held into the wall " + worst + " ticks (same-tick " + n[1] + ", prev-tick " + n[2] + ")");
                finish(ctx);
            }
        });
    }
}
