package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.brain.assign.TierPins;
import io.github.noncontextual.playerecho.army.Hostility;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.kits.KitStore;
import io.github.noncontextual.playerecho.dev.BenchRecorder;
import io.github.noncontextual.playerecho.dev.BenchStats;
import io.github.noncontextual.playerecho.dev.PvpBench;
import io.github.noncontextual.playerecho.dev.TapeRecorder;
import io.github.noncontextual.playerecho.world.WorldState;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 两名普通 NULL 士兵近战对打的测量（作者 11-11「修好以后召唤两个 null 小兵近战，看看会不会出现群友说的一直转圈圈打不到」）。
 * 不是门槛：required = false，只断言夹具跑起来了（两名都上线、磁带写了、每名的 M 行数 = 它对打阶段存活的 tick 数 ±2）。
 * 两名取本时期的默认 Bot（Rank.SOLDIER、无首领、staged），领玩家拿到的 null:soldier（reset 钉的老排版撤掉、回内置默认），
 * 各进一个敌对队伍（Hostility），不锁定对手——对打第 100 tick 还没有目标的才补锁定（日志记一行）。
 * 档位：tN 组把每名的熟练度钉成 N（在解析 Bot 时钉基础档，保留熟练度修正）；
 * spawned 组不钉（默认难度预设 = 老兵的抽签）；bare 组同 spawned 的种子（同名同习惯），另把图腾、金苹果、治疗类药水和末影箱拿掉。
 * 每局一个 environment（同批的测试并发、互相看得见），一局 ROUND tick 或有人死亡结束，中途不回血；
 * 磁带写 &lt;bench 目录&gt;/null_mirror_&lt;组&gt;_r&lt;局&gt;.csv，离线用 tools/replay/mirror_stall.py 算转圈 / 僵持。
 */
public class NullMirrorGameTests {
    static final int ROUND = 1200, MAX_TICKS = 3000, JOIN_AGE = 80, JOIN_TIMEOUT = 600, HUNT_AFTER = 100;
    static final String TEAM_A = "nm_a", TEAM_B = "nm_b";
    static final Vec3 SPAWN_A = new Vec3(32.5, 1, 40.5), SPAWN_B = new Vec3(48.5, 1, 40.5);


    @GameTest(environment = "fakesoldiers-gametest:null_mirror_t3_r1", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void null_mirror_t3_r1(GameTestHelper ctx) {round(ctx, "t3", 3, false, 9911, 1);}

    @GameTest(environment = "fakesoldiers-gametest:null_mirror_t3_r2", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void null_mirror_t3_r2(GameTestHelper ctx) {round(ctx, "t3", 3, false, 9911, 2);}

    @GameTest(environment = "fakesoldiers-gametest:null_mirror_t3_r3", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void null_mirror_t3_r3(GameTestHelper ctx) {round(ctx, "t3", 3, false, 9911, 3);}

    @GameTest(environment = "fakesoldiers-gametest:null_mirror_t2_r1", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void null_mirror_t2_r1(GameTestHelper ctx) {round(ctx, "t2", 2, false, 9921, 1);}

    @GameTest(environment = "fakesoldiers-gametest:null_mirror_t2_r2", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void null_mirror_t2_r2(GameTestHelper ctx) {round(ctx, "t2", 2, false, 9921, 2);}

    @GameTest(environment = "fakesoldiers-gametest:null_mirror_t2_r3", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void null_mirror_t2_r3(GameTestHelper ctx) {round(ctx, "t2", 2, false, 9921, 3);}

    @GameTest(environment = "fakesoldiers-gametest:null_mirror_t1_r1", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void null_mirror_t1_r1(GameTestHelper ctx) {round(ctx, "t1", 1, false, 9931, 1);}

    @GameTest(environment = "fakesoldiers-gametest:null_mirror_t1_r2", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void null_mirror_t1_r2(GameTestHelper ctx) {round(ctx, "t1", 1, false, 9931, 2);}

    @GameTest(environment = "fakesoldiers-gametest:null_mirror_t1_r3", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void null_mirror_t1_r3(GameTestHelper ctx) {round(ctx, "t1", 1, false, 9931, 3);}

    @GameTest(environment = "fakesoldiers-gametest:null_mirror_spawned_r1", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void null_mirror_spawned_r1(GameTestHelper ctx) {round(ctx, "spawned", 0, false, 9941, 1);}

    @GameTest(environment = "fakesoldiers-gametest:null_mirror_spawned_r2", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void null_mirror_spawned_r2(GameTestHelper ctx) {round(ctx, "spawned", 0, false, 9941, 2);}

    @GameTest(environment = "fakesoldiers-gametest:null_mirror_spawned_r3", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void null_mirror_spawned_r3(GameTestHelper ctx) {round(ctx, "spawned", 0, false, 9941, 3);}

    @GameTest(environment = "fakesoldiers-gametest:null_mirror_bare_r1", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void null_mirror_bare_r1(GameTestHelper ctx) {round(ctx, "bare", 0, true, 9941, 1);}

    @GameTest(environment = "fakesoldiers-gametest:null_mirror_bare_r2", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void null_mirror_bare_r2(GameTestHelper ctx) {round(ctx, "bare", 0, true, 9941, 2);}

    @GameTest(environment = "fakesoldiers-gametest:null_mirror_bare_r3", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void null_mirror_bare_r3(GameTestHelper ctx) {round(ctx, "bare", 0, true, 9941, 3);}

    /**
     * 放网对镜（design/web_play.md §10 AC-WEB-MIRROR）：同 t3 组（同种子、双方都是档 3 参照兵、webPlay 钉 1），每名另带 16 张网（快捷栏第一个空格）。
     * 量僵持：本组与 t3 组按局比打满 1200 tick 超时的局数与最长无伤段
     */
    @GameTest(environment = "fakesoldiers-gametest:null_mirror_t3web_r1", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void null_mirror_t3web_r1(GameTestHelper ctx) {round(ctx, "t3web", 3, false, 9911, 1, 16);}

    @GameTest(environment = "fakesoldiers-gametest:null_mirror_t3web_r2", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void null_mirror_t3web_r2(GameTestHelper ctx) {round(ctx, "t3web", 3, false, 9911, 2, 16);}

    @GameTest(environment = "fakesoldiers-gametest:null_mirror_t3web_r3", structure = "fakesoldiers-gametest:arena_open", maxTicks = MAX_TICKS, required = false)
    public void null_mirror_t3web_r3(GameTestHelper ctx) {round(ctx, "t3web", 3, false, 9911, 3, 16);}

    private static void round(GameTestHelper ctx, String group, int tier, boolean bare, long base, int r) {
        round(ctx, group, tier, bare, base, r, 0);
    }

    /** 一局：tier = 0 不钉档；bare = 拿掉图腾 / 回血物品；webs = 每名另带几张网（0 = 不带）；种子 = base · 31 + 第几局（reset 再加盐） */
    private static void round(GameTestHelper ctx, String group, int tier, boolean bare, long base, int r, int webs) {
        SoldierGameTests.reset(ctx, base * 31 + r);
        MinecraftServer server = ctx.getLevel().getServer();
        // 玩家拿到的是内置默认 kit（北方议会-新快照）；reset 把 null:soldier 钉成老排版给 mace 技能用例，这里撤掉
        KitStore.removeOverride(WorldState.root(), "troop:null_soldier.spoke");
        arena(ctx);
        PvpBenchGameTests.clearLoose(ctx);
        PvpBench.team(server, TEAM_A, ChatFormatting.RED);
        PvpBench.team(server, TEAM_B, ChatFormatting.BLUE);
        GtFixtures.enemyTeam(TEAM_A, true);
        GtFixtures.enemyTeam(TEAM_B, true);
        String label = "null_mirror_" + group + "_r" + r;
        Path tape = BenchStats.dir().resolve(label + ".csv");
        String[] names = new String[2];
        SoldierGameTests.forgetCachedIds(server);
        ctx.assertTrue(GtFixtures.duelist(ctx.getLevel(), ctx.absoluteVec(SPAWN_A), -90f, tier), "spawn A refused");
        names[0] = BotSpawning.lastSpawned;
        ctx.assertTrue(GtFixtures.duelist(ctx.getLevel(), ctx.absoluteVec(SPAWN_B), 90f, tier), "spawn B refused");
        names[1] = BotSpawning.lastSpawned;
        ServerPlayer[] bots = new ServerPlayer[2];
        int[] ids = new int[2], alive = new int[2];
        boolean[] hunted = new boolean[2];
        BenchRecorder[] rec = {null};
        // 阶段（1 等上线 / 2 对打 / 3 收完）、进入本阶段的 tick、已配置
        long[] st = {1, ctx.getTick(), 0};
        ctx.failIfEver(() -> {
            long now = ctx.getTick();
            if (st[0] == 3) return;
            if (st[0] == 1) {
                ctx.assertTrue(now - st[1] < JOIN_TIMEOUT, "mirror bots did not join within " + JOIN_TIMEOUT + " ticks: " + names[0] + " / " + names[1]);
                for (int i = 0; i < 2; i++)
                    if (bots[i] == null) {
                        ServerPlayer p = server.getPlayerList().getPlayerByName(names[i]);
                        if (p != null && NullArmy.unitOf(p) != null) bots[i] = p;
                    }
                if (bots[0] == null || bots[1] == null) return;
                if (st[2] == 0) {
                    for (int i = 0; i < 2; i++) {
                        if (webs > 0) giveWebs(bots[i], webs);
                        configure(server, bots[i], i == 0 ? TEAM_A : TEAM_B, bare, label, (char) ('A' + i));
                    }
                    st[2] = 1;
                }
                if (bots[0].tickCount < JOIN_AGE || bots[1].tickCount < JOIN_AGE) return;
                for (ServerPlayer p : bots) PvpBench.release(p);
                rec[0] = new BenchRecorder(server, bots[0], new BenchStats.Side("A", bots[0].getName().getString(), tier, true), null,
                        bots[1], new BenchStats.Side("B", bots[1].getName().getString(), tier, true), null);
                try {
                    ctx.assertTrue(TapeRecorder.startAuto(tape), "another tape is recording; mirror tape not started");
                } catch (IOException e) {
                    throw new IllegalStateException("mirror tape " + tape, e);
                }
                for (int i = 0; i < 2; i++) ids[i] = bots[i].getId();
                st[0] = 2;
                st[1] = now;
            }
            for (int i = 0; i < 2; i++) if (bots[i].isAlive() && !bots[i].isRemoved()) alive[i]++;
            long t = now - st[1];
            if (t == HUNT_AFTER)
                for (int i = 0; i < 2; i++) {
                    BotUnit u = NullArmy.unitOf(bots[i]);
                    if (u == null || u.shadow == null || u.shadow.snap == null || u.shadow.snap.target() != null) continue;
                    u.command.hunt(bots[1 - i].getUUID());
                    hunted[i] = true;
                    SoldierGameTests.log("[mirror] %s %c had no target at fight tick %d: hunt lock set", label, (char) ('A' + i), t);
                }
            if (t == 0) return;
            String end = rec[0].end(ROUND, 0);
            if (end == null) return;
            TapeRecorder.stopAuto();
            BenchStats.Round round = rec[0].finish(end);
            st[0] = 3;
            int[] rows = mRows(tape, ids);
            SoldierGameTests.log("[mirror] %s seed=%d end=%s win=%s ticks=%d firstHit=%d maxGap=%d hunt=%b/%b mrows=%d/%d alive=%d/%d tape=%s",
                    label, SoldierGameTests.salted(base * 31 + r), round.end, round.winner == null ? "-" : round.winner, round.ticks, round.firstDamage,
                    round.maxGap, hunted[0], hunted[1], rows[0], rows[1], alive[0], alive[1], tape);
            if (webs > 0) {
                for (int i = 0; i < 2; i++) {
                    var wp = WebPlayGameTests.webPlay(bots[i]);
                    SoldierGameTests.log("[mirror] %s %c webs: knocks %d rolled %d started %d placed %d, webs left %d", label, (char) ('A' + i),
                            wp == null ? -1 : wp.knocks, wp == null ? -1 : wp.rolled, wp == null ? -1 : wp.started, wp == null ? -1 : wp.placed,
                            SoldierGameTests.count(bots[i], s -> s.is(Items.COBWEB)));
                }
            }
            SoldierGameTests.log("[mirror] %s %s", label, BenchStats.side(round.a));
            SoldierGameTests.log("[mirror] %s %s", label, BenchStats.side(round.b));
            for (String n : names) PvpBench.dismiss(server, n);
            GtFixtures.enemyTeam(TEAM_A, false);
            GtFixtures.enemyTeam(TEAM_B, false);
            for (int i = 0; i < 2; i++)
                ctx.assertTrue(Math.abs(rows[i] - alive[i]) <= 2, String.format(Locale.ROOT, "%s: bot %c has %d M rows for %d alive ticks", label, (char) ('A' + i), rows[i], alive[i]));
            SoldierGameTests.finish(ctx);
        });
    }

    /** 镜像对打围栏的高度（相对地面 y = 0）：评测台的 5 格屏障挡不住珍珠（F6g） */
    static final int FENCE_TOP = 64;

    /**
     * 镜像对打的竞技场：评测台竞技场（PvpBenchGameTests.arena，场内 16–63、屏障围栏 5 格高），围栏加高到 FENCE_TOP。
     * F6g（docs/design/shield_axe_093.md F6）：三局「互相看不见、隔一格站着不打」都是一方的末影珍珠飞过 5 格高的围栏落在场外，
     * 两人走到围栏两侧、视线与准星都被屏障挡住，直到局末
     */
    static void arena(GameTestHelper ctx) {
        PvpBenchGameTests.arena(ctx, true);
        int lo = PvpBenchGameTests.LO - 1, hi = PvpBenchGameTests.HI + 1;
        for (int x = lo; x <= hi; x++)
            for (int z = lo; z <= hi; z++) {
                if (x > lo && x < hi && z > lo && z < hi) continue;
                for (int y = PvpBenchGameTests.WALL + 1; y <= FENCE_TOP; y++) ctx.setBlock(new net.minecraft.core.BlockPos(x, y, z), net.minecraft.world.level.block.Blocks.BARRIER);
            }
    }

    /**
     * F6g 的夹具检查：从场内离东侧围栏 3.5 格处、眼高，按 60° 仰角朝围栏外扔一颗珍珠（速度 1.5，原版投掷速度），它不能落到围栏外
     * （改前 5 格高的围栏：越过时离地约 8 格，落在场外）
     */
    @GameTest(environment = "fakesoldiers-gametest:null_mirror_arena_pearl", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void null_mirror_arena_pearl(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 9951);
        arena(ctx);
        var pearl = new net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl(net.minecraft.world.entity.EntityType.ENDER_PEARL, ctx.getLevel());
        Vec3 start = ctx.absoluteVec(new Vec3(PvpBenchGameTests.HI - 3, 2.62, 40.5));
        pearl.setPos(start.x, start.y, start.z);
        pearl.setDeltaMovement(0.75, 1.3, 0);
        ctx.getLevel().addFreshEntity(pearl);
        double[] maxX = {Double.NEGATIVE_INFINITY};
        ctx.failIfEver(() -> {
            if (!pearl.isRemoved()) {
                maxX[0] = Math.max(maxX[0], ctx.relativeVec(pearl.position()).x);
                return;
            }
            SoldierGameTests.log("[mirror] arena pearl: farthest x %.2f (fence at %d)", maxX[0], PvpBenchGameTests.HI + 1);
            ctx.assertTrue(maxX[0] < PvpBenchGameTests.HI + 1, String.format(Locale.ROOT, "pearl crossed the fence: x %.2f >= %d", maxX[0], PvpBenchGameTests.HI + 1));
            SoldierGameTests.finish(ctx);
        });
    }

    /** 网放进快捷栏第一个空格（没有空格放背包主区第一个空格） */
    static void giveWebs(ServerPlayer p, int n) {
        var inv = p.getInventory();
        for (int i = 0; i < 36; i++)
            if (inv.getItem(i).isEmpty()) {
                inv.setItem(i, new ItemStack(Items.COBWEB, n));
                return;
            }
    }

    /** 上线后、放开前：进敌对队伍；bare 时拿掉图腾 / 回血物品与末影箱；记下 kit 与档位 */
    private static void configure(MinecraftServer server, ServerPlayer p, String team, boolean bare, String label, char side) {
        var board = server.getScoreboard();
        board.addPlayerToTeam(p.getScoreboardName(), board.getPlayerTeam(team));
        List<String> removed = new ArrayList<>();
        var inv = p.getInventory();
        if (bare) {
            for (int i = 0; i < inv.getContainerSize(); i++) {
                ItemStack s = inv.getItem(i);
                if (!s.isEmpty() && healing(s)) {
                    removed.add(i + ":" + key(s) + "x" + s.getCount());
                    inv.setItem(i, ItemStack.EMPTY);
                }
            }
            for (int i = 0; i < p.getEnderChestInventory().getContainerSize(); i++) {
                ItemStack s = p.getEnderChestInventory().getItem(i);
                if (!s.isEmpty()) removed.add("ender" + i + ":" + key(s) + "x" + s.getCount());
            }
            p.getEnderChestInventory().clearContent();
        }
        StringBuilder kit = new StringBuilder();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty()) kit.append(' ').append(i).append(':').append(key(s)).append('x').append(s.getCount());
        }
        StringBuilder ender = new StringBuilder();
        for (int i = 0; i < p.getEnderChestInventory().getContainerSize(); i++) {
            ItemStack s = p.getEnderChestInventory().getItem(i);
            if (!s.isEmpty()) ender.append(' ').append(key(s)).append('x').append(s.getCount());
        }
        BotUnit u = NullArmy.unitOf(p);
        var prof = u.habits.profile();
        int[] hist = new int[4];
        for (String k : TierPins.tierHabits(3).keySet()) {
            int v = (int) Math.round(prof.num(k, -1));
            if (v >= 0 && v <= 3) hist[v]++;
        }
        SoldierGameTests.log("[mirror] %s %c %s rank=%s kitClass=%s tier.base=%.2f tierKeys t0/t1/t2/t3=%d/%d/%d/%d", label, side, p.getName().getString(),
                TroopFixture.of(u).key, u.equipment.kitClass(), prof.num("tier.base", -1), hist[0], hist[1], hist[2], hist[3]);
        SoldierGameTests.log("[mirror] %s %c kit:%s", label, side, kit);
        SoldierGameTests.log("[mirror] %s %c ender:%s", label, side, ender.length() == 0 ? " (empty)" : ender);
        if (bare) SoldierGameTests.log("[mirror] %s %c removed:%s", label, side, removed.isEmpty() ? " (nothing)" : " " + String.join(" ", removed));
    }

    private static final Set<Holder<MobEffect>> HEAL_EFFECTS = Set.of(MobEffects.INSTANT_HEALTH, MobEffects.REGENERATION,
            MobEffects.ABSORPTION, MobEffects.HEALTH_BOOST);

    /** 图腾、金苹果、带回血类效果的药水 */
    private static boolean healing(ItemStack s) {
        if (s.is(Items.TOTEM_OF_UNDYING) || s.is(Items.GOLDEN_APPLE) || s.is(Items.ENCHANTED_GOLDEN_APPLE)) return true;
        var pc = s.get(DataComponents.POTION_CONTENTS);
        if (pc == null) return false;
        for (var e : pc.getAllEffects())
            for (var h : HEAL_EFFECTS) if (e.getEffect().value() == h.value()) return true;
        return false;
    }

    private static String key(ItemStack s) {
        String k = BuiltInRegistries.ITEM.getKey(s.getItem()).getPath();
        var pc = s.get(DataComponents.POTION_CONTENTS);
        if (pc != null) k += "(" + pc.potion().map(e -> e.getRegisteredName().replace("minecraft:", "")).orElse("?") + ")";
        return k;
    }

    /** 磁带里两名兵各自的 M 行数 */
    private static int[] mRows(Path tape, int[] ids) {
        int[] rows = new int[2];
        try {
            for (String line : Files.readAllLines(tape)) {
                if (!line.startsWith("M,")) continue;
                String[] f = line.split(",", -1);
                int id = Integer.parseInt(f[2]);
                for (int i = 0; i < 2; i++) if (id == ids[i]) rows[i]++;
            }
        } catch (IOException e) {
            throw new IllegalStateException("mirror tape " + tape, e);
        }
        return rows;
    }
}
