package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InputTick;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.Locale;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;

/**
 * O11 阶段 D 第 1 批（地面执行层，docs/research/o11_stage_c_1120.md §3.3、§3.4）：一名兵单独走，首领站在终点不动。
 * 场地离测试框底 20 格悬空（下面 19 格空气 = 掉下去摔伤），兵空手（清背包和盔甲）。
 */
public class GroundD1GameTests {
    static final int Y = 20;



    private static void slab(GameTestHelper ctx, int x0, int z0, int x1, int z1) {
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) ctx.setBlock(new BlockPos(x, Y - 1, z), Blocks.STONE);
    }

    private static void empty(ServerPlayer p) {
        p.getInventory().clearContent();
        for (EquipmentSlot s : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.OFFHAND})
            p.setItemSlot(s, ItemStack.EMPTY);
    }

    /**
     * 一名兵从 startX 出发，首领站在 (endX, Y, 15.5)。每 tick 调 check；返回 null 继续、非 null 结束（"" = 通过，其余 = 失败原因）
     */
    interface Check {
        String tick(ServerPlayer p, Vec3 rel, long t);
    }

    private static void run(GameTestHelper ctx, String tag, long seed, double startX, double startZ, double endX, double endZ, int limit, java.util.function.Consumer<ServerPlayer> setup, Check check) {
        reset(ctx, seed);
        arena(ctx, Y + 8);
        String leader = "gt_m_d1" + Math.floorMod(tag.hashCode(), 100000);
        Vec3 lead = new Vec3(endX, Y, endZ);
        GtFixtures.master(ctx, leader, lead, -90f);
        MinecraftServer server = ctx.getLevel().getServer();
        boolean[] spawned = {false};
        long[] t0 = {-1};
        ctx.failIfEver(() -> {
            ServerPlayer m = server.getPlayerList().getPlayerByName(leader);
            if (m == null) return;
            m.snapTo(ctx.absoluteVec(lead));
            m.setOnGround(true);
            if (!spawned[0]) {
                if (!m.onGround()) return;
                nameSeed(ctx, tag);
                spawn(ctx, new Vec3(startX, Y, startZ), -90f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            java.util.List<ServerPlayer> us = units(ctx);
            if (us.isEmpty()) return;
            ServerPlayer q = us.getFirst();
            if (t0[0] < 0) {
                empty(q);
                setup.accept(q);
                t0[0] = ctx.getTick();
                return;
            }
            long t = ctx.getTick() - t0[0];
            Vec3 r = ctx.relativeVec(q.position());
            String v = !q.isAlive() || r.y < Y - 3 ? String.format(Locale.ROOT, "%s: fell at t=%d pos=%s", tag, t, r) : check.tick(q, r, t);
            if (v == null && t > limit) v = String.format(Locale.ROOT, "%s: timeout t=%d pos=%s", tag, t, r);
            if (v == null) return;
            GtFixtures.killMaster(ctx, leader);
            if (!v.isEmpty()) throw error(ctx, "%s", v);
            finish(ctx);
        });
    }

    /** 跳坑习惯固定（parkour 0.8，其余照默认）：跳不跳只看物理与代价，不看抽到的意愿 */
    private static void parkour(ServerPlayer p) {
        NullArmy.unitOf(p).nav().build(new Moves.Style(1, 1, 1, 0.8, 0, 7, 0), 0.8, 1);
    }

    /**
     * 4 格虚空沟（作者录像 #5：空手疾跑跳过了 2 / 3 / 4 格沟；改前兵 0/20）：起跳岸 x 2..20、对岸 x 25..45，沟 x 21..24（4 格），z 10..20。
     * 空手（没有方块、珍珠、鞘翅），只能跳过去。判：600 tick 内站上对岸，不掉下去
     */
    private static void gap4(GameTestHelper ctx, String tag, long seed, double startX) {
        run(ctx, tag, seed, startX, 15.5, 38.5, 15.5, 600, q -> {
            parkour(q);
            habits(q).override("gait.style", "sprint");
        }, (q, r, t) -> {
            if (r.x >= 25.2 && q.onGround() && r.y > Y - 0.5) {
                log("%s PASS: across at t=%d pos=%s leapAborts=%d", tag, t, r, NullArmy.unitOf(q).nav().leapAborts());
                return "";
            }
            if (t % 50 == 0) log("%s t=%d pos=%s %s leapAborts=%d", tag, t, r, NullArmy.unitOf(q).nav().followDebug(), NullArmy.unitOf(q).nav().leapAborts());
            return null;
        });
        slab(ctx, 2, 10, 20, 20);
        slab(ctx, 25, 10, 45, 20);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_d1_ground", structure = "fakesoldiers-gametest:arena_open", maxTicks = 800)
    public void ac_d1_gap4_far(GameTestHelper ctx) {
        gap4(ctx, "AC-D1-GAP4-FAR", 11201, 3.5);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_d1_ground", structure = "fakesoldiers-gametest:arena_open", maxTicks = 800)
    public void ac_d1_gap4_mid(GameTestHelper ctx) {
        gap4(ctx, "AC-D1-GAP4-MID", 11202, 9.5);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_d1_ground", structure = "fakesoldiers-gametest:arena_open", maxTicks = 800)
    public void ac_d1_gap4_near(GameTestHelper ctx) {
        gap4(ctx, "AC-D1-GAP4-NEAR", 11203, 13.5);
    }

    /**
     * 虚空窄路疾跑（作者录像 #6：疾跑 0.99，兵 0.12）：起点台 x 1..4、z 13..17，1 格宽的路 x 5..44（z 15），终点台 x 45..50。
     * 一名兵单独走（步态风格固定 sprint）；判：在路上（x 8..40）的移动 tick 里疾跑 ≥ 0.8，不掉下去
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_d1_ground", structure = "fakesoldiers-gametest:arena_open", maxTicks = 800)
    public void ac_d1_narrow_sprint(GameTestHelper ctx) {
        String tag = "AC-D1-NARROW-SPRINT";
        int[] n = new int[2];
        // 诊断：路上不疾跑的 tick 各来源（BotInput.sprintOffWhy）与当时 x 段
        java.util.Map<String, Integer> off = new java.util.TreeMap<>();
        run(ctx, tag, 11204, 2.5, 15.5, 48.5, 15.5, 600, q -> habits(q).override("gait.style", "sprint"), (q, r, t) -> {
            if (r.x >= 8 && r.x <= 40 && q.onGround()) {
                double v = q.getDeltaMovement().horizontalDistance();
                if (v > 0.03) {
                    n[0]++;
                    if (q.isSprinting()) n[1]++;
                    else off.merge(BotInput.of(q).sprintOffWhy + "@x" + (int) (r.x / 4) * 4, 1, Integer::sum);
                }
            }
            if (r.x < 44) return null;
            double share = n[0] == 0 ? 0 : n[1] / (double) n[0];
            log("%s path moving ticks %d, sprinting %d (%.2f); not sprinting by why@x %s", tag, n[0], n[1], share, off);
            return share >= 0.8 ? "" : String.format(Locale.ROOT, "%s: sprint share on the 1-wide void path %.2f (%d/%d) < 0.8", tag, share, n[1], n[0]);
        });
        slab(ctx, 1, 13, 4, 17);
        slab(ctx, 5, 15, 44, 15);
        slab(ctx, 45, 12, 50, 18);
    }

    /**
     * 贴边潜行（作者录像：边下 ≥ 4 格时 294 个边上 tick 潜行 0；兵 ko 12–46 %）：1 格宽、拐两个直角弯的悬空路（x 5..20 @ z 15 → z 15..25 @ x 20 → x 20..44 @ z 25），
     * 档 3（tier.base 3）的兵按抽到的习惯沿路走过去。判：离首领 8 格以外（还在走、不是到了要停）的着地 tick 里靠边习惯按的潜行 = 0；不掉下去。
     * 11-21：不再把习惯钉成 hold——作者 11-20 撤掉靠边潜行习惯（「边上要潜行是因为士兵有小动作和人挤人，如果小动作不寻到那边的路那就行了」，defaults.json edgeSneak.mode 全 none），
     * 钉 hold 测的是撤掉后保留待重开的代码（拐角松方向键那一 tick 照按，1 / 192），本测试改验现行：默认抽签的兵过悬空窄路不按靠边潜行
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_d1_ground", structure = "fakesoldiers-gametest:arena_open", maxTicks = 800)
    public void ac_d1_edge_pass_no_sneak(GameTestHelper ctx) {
        String tag = "AC-D1-EDGE-PASS";
        int[] n = new int[2];
        run(ctx, tag, 11205, 2.5, 15.5, 48.5, 25.5, 600, q -> {
            habits(q).override("tier.base", 3);
            habits(q).override("gait.style", "sprint");
        }, (q, r, t) -> {
            boolean onPath = r.x >= 5 && r.x < 41 && q.onGround();
            if (onPath) {
                n[0]++;
                if (BotInput.of(q).edgeSneakBy == 1) n[1]++;
            }
            if (r.x < 41 || Math.abs(r.z - 25.5) > 1) return null;
            log("%s on-path ground ticks %d, habit edge-sneak %d", tag, n[0], n[1]);
            return n[1] == 0 ? "" : String.format(Locale.ROOT, "%s: top-tier soldier sneaked by habit on %d / %d ground ticks while walking the void path", tag, n[1], n[0]);
        });
        slab(ctx, 1, 13, 4, 17);
        slab(ctx, 5, 15, 20, 15);
        slab(ctx, 20, 15, 20, 25);
        slab(ctx, 20, 25, 44, 25);
        slab(ctx, 45, 22, 50, 28);
    }

    /**
     * 3 格宽、两边悬空的台阶（fix/idle-water ac_climb_wait_walk 原版：3 宽时兵反复从台阶侧面掉下去，9 宽没事）：
     * 21 × 21、高 8 格的台子（x 30..50、z 25..45），首领站在台面上；台阶 x 31..33，z 24（顶 y 8）往北每格低一级到 z 17（顶 y 1）。
     * 兵从台西 10 格的地上出发（空手）。判：600 tick 内站上台面，途中不从台阶上掉下来（从台阶上一次离地、着地时低 ≥ 2 格记一次）
     */
    // fix/d1-exec 11-20：侧摔的起跳一类已修（PathFollow.lined 一个对齐闸，路径上一级、撞墙就跳、StepUp 提前跳、直走 StepUp 都查它、上一级之后拐弯不带疾跑、跟路撞墙就跳只由 PathFollow 判、贴墙擦过不跳、
    // 朝向偏出时路上没有的 ≥ 2 格落差只转头）。改后 4 轮 × 3 = 12 次侧摔 0；剩 1 次超时：AimModel 转头慢、沿旧朝向按 W 从第一级（落差 1 格）走下去反复重来，最后放弃寻路站着。
    // 不是侧摔，属朝向滞后时按键的取向。O11 M6 11-20：转头没到位、旧朝向前面有 ≥ 1 格落差时改按当前朝向换算出的 WASD 组合（InputTick.steerKeys，跟路步与 walkTo 都管），
    // 起跳闸改为原版运动模拟（JumpSim）；改后 a / b / c 各连续 ≥ 3 次绿，转为必过
    private static void stair3(GameTestHelper ctx, String tag, long seed) {
        reset(ctx, seed);
        arena(ctx, 20);
        for (int x = 30; x <= 50; x++) for (int z = 25; z <= 45; z++) for (int y = 1; y <= 8; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE);
        for (int i = 0; i < 8; i++) for (int x = 31; x <= 33; x++) for (int y = 1; y <= 8 - i; y++) ctx.setBlock(new BlockPos(x, y, 24 - i), Blocks.STONE);
        String leader = "gt_m_st3" + (seed % 10);
        Vec3 lead = new Vec3(40.5, 9, 35.5);
        GtFixtures.master(ctx, leader, lead, -90f);
        MinecraftServer server = ctx.getLevel().getServer();
        boolean[] spawned = {false};
        long[] t0 = {-1};
        double[] top = {0};
        int[] falls = {0};
        ctx.failIfEver(() -> {
            ServerPlayer m = server.getPlayerList().getPlayerByName(leader);
            if (m == null) return;
            m.snapTo(ctx.absoluteVec(lead));
            m.setOnGround(true);
            if (!spawned[0]) {
                nameSeed(ctx, tag);
                spawn(ctx, new Vec3(20.5, 1, 35.5), -90f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            java.util.List<ServerPlayer> us = units(ctx);
            if (us.isEmpty()) return;
            ServerPlayer q = us.getFirst();
            if (t0[0] < 0) {
                empty(q);
                t0[0] = ctx.getTick();
                return;
            }
            long t = ctx.getTick() - t0[0];
            Vec3 r = ctx.relativeVec(q.position());
            if (Boolean.getBoolean("playerecho.gtD1Trace") && r.x > 27 && r.x < 37 && r.z > 15 && r.z < 26)
                log("%s trace t=%d pos=(%.2f,%.2f,%.2f) v=(%.3f,%.3f,%.3f) yaw=%.0f og=%s sp=%s sn=%s jump=%s keys=%s:%d/%d look=%s %s", tag, t, r.x, r.y, r.z, q.getDeltaMovement().x, q.getDeltaMovement().y, q.getDeltaMovement().z,
                        q.getYRot(), q.onGround(), q.isSprinting(), q.isShiftKeyDown(), BotInput.of(q).headJumpBy, BotInput.of(q).moveBy, BotInput.of(q).forward, BotInput.of(q).strafe,
                        BotInput.of(q).lookBy, nextRel(ctx, NullArmy.unitOf(q).nav().followDebug()) + " want=" + Math.round(BotInput.of(q).wantYaw) + " jWhy=" + BotInput.of(q).jumpWhy + " sOff=" + BotInput.of(q).sprintOffWhy + " sDiag=" + Integer.toHexString(BotInput.of(q).sprintDiag));
            // 侧摔 = 一次离地到着地落了 ≥ 2 格、起点着地在台阶上（11-21：原「在台阶上到过的最高着地高度 − 此刻 ≥ 2」把一级一级走下台阶也记成侧摔，
            // o11/reds 盐 10 stair3_c t=124：从第 2 级走回第 1 级再走下去，3 → 2 → 1）
            if (q.onGround()) {
                boolean onStair = r.x >= 30.7 && r.x <= 34.3 && r.z >= 17 && r.z < 25;
                if (top[0] > 0 && top[0] - r.y >= 2) {
                    falls[0]++;
                    log("%s side fall %d at t=%d pos=%s (left the stairs at y %.1f)", tag, falls[0], t, r, top[0]);
                }
                top[0] = onStair ? r.y : 0;
            }
            if (r.y >= 8.9 && q.onGround() && r.z >= 25) {
                GtFixtures.killMaster(ctx, leader);
                if (falls[0] > 0) throw error(ctx, "%s: on the deck at t=%d but fell off the 3-wide stairs %d times", tag, t, falls[0]);
                log("%s PASS: on the deck at t=%d, no side falls", tag, t);
                finish(ctx);
                return;
            }
            if (t > 600) {
                GtFixtures.killMaster(ctx, leader);
                throw error(ctx, "%s: still below the deck at t=%d pos=%s, side falls %d", tag, t, r, falls[0]);
            }
        });
    }

    /**
     * 空闲小动作不去边上（作者 11-20「边上要潜行是因为士兵有小动作和人挤人，如果小动作不寻到那边的路那就行了」）：7 × 5、离框底 20 格悬空的台子（x 20..26、z 13..17），
     * 首领站在台子中间，8 名兵（空手、靠边习惯 none；一半 compose 引擎 restless = 走得多、会疾跑走和跑跳，一半旧链）闲着 1,200 tick。
     * 判：掉下去 0；最近一次按移动键的是空闲技能时的挂边保护（身体中心落在悬崖列上才按的潜行，LedgeGuard.hanging）0——小动作没把兵带到边外；
     * 跟随走位的挂边、被挤的保护潜行照记不判
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_d1_ground", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1700)
    public void ac_d1_idle_edge(GameTestHelper ctx) {
        String tag = "AC-D1-IDLE-EDGE", leader = "gt_m_d1idle";
        reset(ctx, 11206);
        arena(ctx, Y + 8);
        slab(ctx, 20, 13, 26, 17);
        Vec3 lead = new Vec3(23.5, Y, 15.5);
        GtFixtures.master(ctx, leader, lead, -90f);
        MinecraftServer server = ctx.getLevel().getServer();
        boolean[] spawned = {false};
        long[] t0 = {-1};
        int[] n = new int[4];
        java.util.Map<java.util.UUID, Integer> hang0 = new java.util.HashMap<>(), crowd0 = new java.util.HashMap<>(), last = new java.util.HashMap<>();
        java.util.Map<java.util.UUID, String> mover = new java.util.HashMap<>(), episode = new java.util.HashMap<>();
        java.util.Map<java.util.UUID, Long> hungAt = new java.util.HashMap<>();
        java.util.Map<java.util.UUID, java.util.ArrayDeque<String>> trail = new java.util.HashMap<>();
        ctx.failIfEver(() -> {
            ServerPlayer m = server.getPlayerList().getPlayerByName(leader);
            if (m == null) return;
            m.snapTo(ctx.absoluteVec(lead));
            m.setOnGround(true);
            if (!spawned[0]) {
                if (!m.onGround()) return;
                nameSeed(ctx, tag);
                for (int k = 0; k < 8; k++) spawn(ctx, new Vec3(21.5 + (k % 4), Y, k < 4 ? 14.5 : 16.5), 0f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            java.util.List<ServerPlayer> us = units(ctx);
            if (t0[0] < 0) {
                if (us.size() < 8) return;
                for (int k = 0; k < us.size(); k++) {
                    ServerPlayer q = us.get(k);
                    empty(q);
                    habits(q).override("edgeSneak.mode", "none");
                    habits(q).override("idle.engine", k % 2 == 0 ? "compose" : "chain");
                    if (k % 2 == 0) habits(q).override("idle.compose.engagement", "restless");
                    hang0.put(q.getUUID(), BotInput.of(q).ledge.hangs);
                    crowd0.put(q.getUUID(), BotInput.of(q).crowdGuard);
                }
                t0[0] = ctx.getTick();
                return;
            }
            long t = ctx.getTick() - t0[0];
            for (ServerPlayer q : us) {
                Vec3 r = ctx.relativeVec(q.position());
                java.util.ArrayDeque<String> tr = trail.computeIfAbsent(q.getUUID(), u -> new java.util.ArrayDeque<>());
                tr.addLast(String.format(Locale.ROOT, "t=%d pos=(%.2f,%.2f,%.2f) v=(%.3f,%.3f,%.3f) og=%s keys=%s:%d/%d jump=%s sp=%s sn=%s look=%s",
                        t, r.x, r.y, r.z, q.getDeltaMovement().x, q.getDeltaMovement().y, q.getDeltaMovement().z, q.onGround(), BotInput.of(q).moveBy,
                        BotInput.of(q).forward, BotInput.of(q).strafe, BotInput.of(q).headJumpBy, q.isSprinting(), q.isShiftKeyDown(), BotInput.of(q).lookBy));
                if (tr.size() > 25) tr.removeFirst();
                if (!q.isAlive() || r.y < Y - 3) {
                    for (String line : tr) log("%s fall trail %s %s", tag, q.getName().getString(), line);
                    GtFixtures.killMaster(ctx, leader);
                    throw error(ctx, "%s: %s fell at t=%d pos=%s", tag, q.getName().getString(), t, r);
                }
                if (q.onGround() && BotInput.of(q).edgeSneakBy == 1) n[0]++;
                // 挂边算在这一段挂边开始时最近一次按移动键的技能头上（松键后滑出去的也算它）：idle = 小动作。
                // 连续挂着的后续 tick 记在同一段上：别的技能冲到边上、idle 接着往里走回站位，不算 idle 的
                if (BotInput.of(q).moveBy != null) mover.put(q.getUUID(), BotInput.of(q).moveBy);
                int h = BotInput.of(q).ledge.hangs;
                Integer was = last.put(q.getUUID(), h);
                if (was != null && h > was) {
                    Long prev = hungAt.put(q.getUUID(), t);
                    if (prev == null || prev != t - 1) episode.put(q.getUUID(), mover.getOrDefault(q.getUUID(), "-"));
                    String by = episode.get(q.getUUID());
                    if (by.equals("idle")) n[2]++;
                    if (n[1]++ < 12) log("%s hang t=%d %s pos=%s v=(%.3f,%.3f) keys=%s:%d/%d episodeBy=%s sprint=%s", tag, t, q.getName().getString(), r, q.getDeltaMovement().x, q.getDeltaMovement().z,
                            BotInput.of(q).moveBy, BotInput.of(q).forward, BotInput.of(q).strafe, by, q.isSprinting());
                }
            }
            if (t < 1200) return;
            int hangs = 0, crowd = 0;
            for (ServerPlayer q : us) {
                hangs += BotInput.of(q).ledge.hangs - hang0.getOrDefault(q.getUUID(), 0);
                crowd += BotInput.of(q).crowdGuard - crowd0.getOrDefault(q.getUUID(), 0);
            }
            GtFixtures.killMaster(ctx, leader);
            log("%s: 8 soldiers idle 1200 ticks on a 7 x 5 void deck: falls 0, hang-guard sneak ticks %d (after an idle move %d), crowd-guard sneak ticks %d, habit sneak ticks %d", tag, hangs, n[2], crowd, n[0]);
            if (n[2] > 0 || n[0] > 0) throw error(ctx, "%s: idle moves took soldiers over the edge: hang-guard sneak ticks after an idle move %d, habit sneak ticks %d", tag, n[2], n[0]);
            finish(ctx);
        });
    }

    /** 诊断：followDebug 里 next=KIND@x,y,z 的世界坐标换成测试框相对坐标 */
    private static String nextRel(GameTestHelper ctx, String f) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("next=([A-Z_]+)@(-?[0-9]+),(-?[0-9]+),(-?[0-9]+)").matcher(f);
        if (!m.find()) return f;
        BlockPos r = ctx.relativePos(new BlockPos(Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4))));
        return f.substring(0, m.start()) + "next=" + m.group(1) + "@" + r.getX() + "," + r.getY() + "," + r.getZ() + f.substring(m.end());
    }

    /**
     * TR1208 F4b：沟里别人垫的之字台阶，上一级要转 90°（docs/design/trench_1208.md §8）。沟 x 5..45、z 34..36、深 3 格（沟底站立面 y 1，沟沿 y 4）；
     * 台阶 A (24, 1, 35) 顶 y 2、B (25, 1..2, 35) 顶 y 3、C (25, 1..3, 36) 顶 y 4，从 C 往 +z 上沟沿。兵空手（不能搭）从沟西头沿沟跑来，首领站在北沿。
     * 判：400 tick 内站上沟沿，途中没有从台阶上掉回沟底
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_d1_ground", structure = "fakesoldiers-gametest:arena_open", maxTicks = 600)
    public void ac_d1_zigzag(GameTestHelper ctx) {
        String tag = "AC-D1-ZIGZAG", leader = "gt_m_zig";
        reset(ctx, 12081);
        arena(ctx, 12);
        for (int x = 3; x <= 47; x++) for (int z = 26; z <= 46; z++) {
            if (x >= 5 && x <= 45 && z >= 34 && z <= 36) continue;
            for (int y = 1; y <= 3; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE);
        }
        ctx.setBlock(new BlockPos(24, 1, 35), Blocks.STONE);
        for (int y = 1; y <= 2; y++) ctx.setBlock(new BlockPos(25, y, 35), Blocks.STONE);
        for (int y = 1; y <= 3; y++) ctx.setBlock(new BlockPos(25, y, 36), Blocks.STONE);
        Vec3 lead = new Vec3(30.5, 4, 41.5);
        GtFixtures.master(ctx, leader, lead, -90f);
        MinecraftServer server = ctx.getLevel().getServer();
        boolean[] spawned = {false}, onStep = {false};
        long[] t0 = {-1};
        int[] falls = {0};
        ctx.failIfEver(() -> {
            ServerPlayer m = server.getPlayerList().getPlayerByName(leader);
            if (m == null) return;
            m.snapTo(ctx.absoluteVec(lead));
            m.setOnGround(true);
            if (!spawned[0]) {
                nameSeed(ctx, tag);
                spawn(ctx, new Vec3(7.5, 1, 35.5), -90f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            java.util.List<ServerPlayer> us = units(ctx);
            if (us.isEmpty()) return;
            ServerPlayer q = us.getFirst();
            if (t0[0] < 0) {
                empty(q);
                GtFixtures.followRadius(q, 2.0);
                t0[0] = ctx.getTick();
                return;
            }
            long t = ctx.getTick() - t0[0];
            Vec3 r = ctx.relativeVec(q.position());
            if (Boolean.getBoolean("playerecho.gtD1Trace") && r.x > 19 && r.x < 30)
                log("%s trace t=%d pos=(%.2f,%.2f,%.2f) v=(%.3f,%.3f,%.3f) yaw=%.0f og=%s sp=%s jump=%s keys=%s:%d/%d look=%s %s", tag, t, r.x, r.y, r.z, q.getDeltaMovement().x, q.getDeltaMovement().y, q.getDeltaMovement().z,
                        q.getYRot(), q.onGround(), q.isSprinting(), BotInput.of(q).headJumpBy, BotInput.of(q).moveBy, BotInput.of(q).forward, BotInput.of(q).strafe,
                        BotInput.of(q).lookBy, nextRel(ctx, NullArmy.unitOf(q).nav().followDebug()) + " want=" + Math.round(BotInput.of(q).wantYaw) + " jWhy=" + BotInput.of(q).jumpWhy);
            if (q.onGround()) {
                if (r.y >= 1.9 && r.y < 3.9) onStep[0] = true;
                else if (r.y < 1.5 && onStep[0]) {
                    falls[0]++;
                    onStep[0] = false;
                    log("%s fell back into the trench %d at t=%d pos=%s", tag, falls[0], t, r);
                }
            }
            if (r.y >= 3.9 && q.onGround() && r.z >= 36.7) {
                GtFixtures.killMaster(ctx, leader);
                if (falls[0] > 0) throw error(ctx, "%s: out of the trench at t=%d but fell back from the steps %d times", tag, t, falls[0]);
                log("%s PASS: out of the trench at t=%d, no falls", tag, t);
                finish(ctx);
                return;
            }
            if (t > 400) {
                GtFixtures.killMaster(ctx, leader);
                throw error(ctx, "%s: still in the trench at t=%d pos=%s, falls %d", tag, t, r, falls[0]);
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_d1_ground", structure = "fakesoldiers-gametest:arena_open", maxTicks = 800)
    public void ac_d1_stair3_a(GameTestHelper ctx) {
        stair3(ctx, "AC-D1-STAIR3-A", 9317);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_d1_ground", structure = "fakesoldiers-gametest:arena_open", maxTicks = 800)
    public void ac_d1_stair3_b(GameTestHelper ctx) {
        stair3(ctx, "AC-D1-STAIR3-B", 9318);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_d1_ground", structure = "fakesoldiers-gametest:arena_open", maxTicks = 800)
    public void ac_d1_stair3_c(GameTestHelper ctx) {
        stair3(ctx, "AC-D1-STAIR3-C", 9319);
    }
}
