package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.unit.Soldier;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.Brain;
import io.github.noncontextual.playerecho.brain.BrainSystem;
import io.github.noncontextual.playerecho.brain.core.Attention;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;

/**
 * 交战分档（docs/design/engage_tiers.md §13）：LOD 开、far 关（GameTest 世界没有真人，far 会先把远处的兵降频；关掉它模拟作者在场）。
 * 三项各用自己的 environment。只断言宽松的区间并把数打出来，收紧由设计者在合并轮按开关关时的数填（TODO 标在各常量上）
 */
public class EngageTierGameTests {
    private static final String LEAD = "gt_et_lead", FOE = "gt_et_foe", LEAD2 = "gt_et_lead2";

    private static void spawnFake(MinecraftServer server, GameTestHelper ctx, String name, Vec3 rel, float yaw) {
        Vec3 at = ctx.absoluteVec(rel);
        GtBots.spawn(server, name, at, yaw, 0, ctx.getLevel().dimension().identifier());
    }

    private static void killFake(MinecraftServer server, String name) {
        ServerPlayer p = server.getPlayerList().getPlayerByName(name);
        if (p == null) return;
        BotInput.remove(p.getUUID());
        GtBots.kill(server, name);
    }

    private static void setup(GameTestHelper ctx, long seed) {
        reset(ctx, seed);
        MinecraftServer server = ctx.getLevel().getServer();
        for (String n : new String[]{LEAD, FOE, LEAD2}) killFake(server, n);
        arena(ctx, 6);
        BrainSystem.lod = true;
        BrainSystem.lodFar = false;
    }

    /** close 的两名对打兵各自的队伍（互相敌对） */
    private static final String[] DUEL_TEAMS = {"gt_et_duel_a", "gt_et_duel_b"};

    private static void cleanup(GameTestHelper ctx) {
        for (String t : DUEL_TEAMS) GtFixtures.enemyTeam(t, false);
        BrainSystem.recorder = null;
        BrainSystem.lodFar = true;
        DeterministicSeeds.stop();
        MinecraftServer server = ctx.getLevel().getServer();
        for (String n : new String[]{LEAD, FOE, LEAD2}) killFake(server, n);
    }

    /** 这名兵的大脑 → 它的 UUID（recorder 回调里认兵） */
    private static UUID idOf(Brain b) {
        return b.host() instanceof Soldier s ? s.unit().id : null;
    }

    /** 首领每 tick 沿 dir 挪 speed 格（传送；假人没有 AI），到 stop 为止 */
    private static void walk(GameTestHelper ctx, ServerPlayer lead, Vec3 from, Vec3 dir, double speed, long t, double max) {
        double s = Math.min(max, speed * t);
        Vec3 at = ctx.absoluteVec(from.add(dir.scale(s)));
        float yaw = (float) Math.toDegrees(Math.atan2(-dir.x, dir.z));
        lead.teleportTo((ServerLevel) lead.level(), at.x, at.y, at.z, java.util.Set.of(), yaw, 0, false);
    }

    // ---------------- 行军：按到敌人的距离分段的决策率与到达时间 ----------------

    /** TODO(设计者)：-PengageTiers=false 跑这一项时打出的 arrival，填进来后断言开着的到达时间 ≤ 1.05 × 它；≤ 0 = 只打印 */
    static final long SWITCH_OFF_ARRIVAL = -1;

    /**
     * 20 名兵跟着 Carpet 首领沿 +x 直线走 66 格（0.25 格/tick，场地 80 格），远端站一名不结盟的假人（没有 sr.enemy：兵不去打它、行军不被打断，
     * 分档按「不是本军、不同队伍的玩家」把它算敌对，engage_tiers.md §12-4）。按兵到它的距离分段统计每兵·tick 的决策数：> 48 格 ≈ 0.25，
     * 24–48 ≈ 0.5，≤ 12 ≈ 1（只算首领在走的那段）；到达 = 首领停下后 ≥ 15 名兵进了自己的站位范围（roamLimit），从开走算
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_engage_tiers_march", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void ac_engage_tiers_march(GameTestHelper ctx) {
        setup(ctx, 9611);
        MinecraftServer server = ctx.getLevel().getServer();
        Vec3 start = new Vec3(4.5, 1, 40.5), dir = new Vec3(1, 0, 0);
        final double length = 66, speed = 0.25;
        spawnFake(server, ctx, LEAD, start, -90);
        spawnFake(server, ctx, FOE, new Vec3(77.5, 1, 40.5), 90);
        final int n = 20;
        int[] phase = {0};
        long[] t0 = {-1}, arrival = {-1};
        long[][] ticks = new long[4][1], decisions = new long[4][1];
        boolean[] marching = {true};
        Map<UUID, Integer> ours = new HashMap<>();
        Map<String, Long> reasons = new TreeMap<>();
        ServerPlayer[] foe = {null};
        ctx.failIfEver(() -> {
            try {
                ServerPlayer lead = server.getPlayerList().getPlayerByName(LEAD);
                if (lead == null || (foe[0] = server.getPlayerList().getPlayerByName(FOE)) == null) return;
                foe[0].setHealth(foe[0].getMaxHealth());
                switch (phase[0]) {
                    case 0 -> {
                        if (lead.tickCount < 2) return;
                        for (int k = 0; k < n; k++)
                            // 都在场地里（原来 2.5 − k%5 有一列在 x = −1.5，测试框外没铺地，那 4 名一直站在起点不跟，开关关时也一样；red_ledger 第二轮）
                            spawn(ctx, new Vec3(3.5 - (k % 5) * 0.75, 1, 37.5 + (k / 5) * 2), -90f, TroopFixture.SOLDIER, lead.getUUID());
                        phase[0] = 1;
                    }
                    case 1 -> {
                        for (BotUnit u : NullArmy.soldiers()) {
                            ServerPlayer p = server.getPlayerList().getPlayer(u.id);
                            if (p != null && p.level() == ctx.getLevel() && lead.getUUID().equals(u.owner)) ours.putIfAbsent(u.id, ours.size());
                        }
                        if (ours.size() < n) {
                            if (ctx.getTick() > 400) throw error(ctx, "ac_engage_tiers_march: only %d of %d soldiers joined", ours.size(), n);
                            return;
                        }
                        BrainSystem.recorder = (b, draws) -> {
                            UUID id = idOf(b);
                            if (id == null || !ours.containsKey(id) || !marching[0]) return;
                            ServerPlayer p = server.getPlayerList().getPlayer(id);
                            if (p == null) return;
                            decisions[band(p.distanceTo(foe[0]))][0]++;
                            reasons.merge(b.attn().key, 1L, Long::sum);
                        };
                        t0[0] = ctx.getTick();
                        phase[0] = 2;
                    }
                    case 2 -> {
                        long t = ctx.getTick() - t0[0];
                        walk(ctx, lead, start, dir, speed, t, length);
                        int near = 0;
                        boolean stopped = speed * t >= length;
                        // 决策率只统计行军段（首领在走）：首领停下后兵在站位上闲着，轻档（restful ∧ light）每 4 tick 决策，与分档无关（开关关时 ≤12 档同样 0.59）
                        marching[0] = !stopped;
                        for (UUID id : ours.keySet()) {
                            ServerPlayer p = server.getPlayerList().getPlayer(id);
                            if (p == null) continue;
                            if (!stopped) ticks[band(p.distanceTo(foe[0]))][0]++;
                            // 到了 = 在自己的空闲站位范围里（FREE：每兵 homeRadius 的站位，同 LeaderOrderGameTests.roamLimit），不是首领 6 格内
                            if (p.distanceTo(lead) <= LeaderOrderGameTests.roamLimit(NullArmy.soldier(id))) near++;
                        }
                        if (stopped && arrival[0] < 0 && near >= 15) arrival[0] = t;
                        if (t < length / speed + 120) return;
                        BrainSystem.recorder = null;
                        double[] rate = new double[4];
                        for (int b = 0; b < 4; b++) rate[b] = ticks[b][0] == 0 ? Double.NaN : (double) decisions[b][0] / ticks[b][0];
                        log("ac_engage_tiers_march: tiers=%s decisions/soldier-tick >48=%.3f (n=%d) 24-48=%.3f (n=%d) 12-24=%.3f (n=%d) <=12=%.3f (n=%d) arrival=%d switchOffArrival=%d reasons=%s",
                                BrainSystem.engageTiers, rate[0], ticks[0][0], rate[1], ticks[1][0], rate[2], ticks[2][0], rate[3], ticks[3][0], arrival[0], SWITCH_OFF_ARRIVAL, reasons);
                        if (arrival[0] <= 0) for (UUID id : ours.keySet()) {
                            ServerPlayer q = server.getPlayerList().getPlayer(id);
                            BotUnit u = NullArmy.soldier(id);
                            if (q != null && u != null) log("ac_engage_tiers_march: %s toLead=%.1f toFoe=%.1f target=%s skill=%s hp=%.1f", q.getName().getString(), q.distanceTo(lead), q.distanceTo(foe[0]),
                                    u.target == null ? null : u.target.getName().getString(), BrainProbe.of(q).primarySkill(), q.getHealth());
                        }
                        ctx.assertTrue(arrival[0] > 0, "ac_engage_tiers_march: the column never gathered at the stopped leader");
                        if (BrainSystem.engageTiers) {
                            // TODO(设计者)：按合并轮的数收紧；现在只挡「完全没降频」与「近处被降频」
                            ctx.assertTrue(ticks[0][0] > 0 && rate[0] <= 0.5, "far band (>48) should be near 0.25, got " + rate[0]);
                            ctx.assertTrue(ticks[1][0] == 0 || rate[1] <= 0.85, "24-48 band should be near 0.5, got " + rate[1]);
                            ctx.assertTrue(ticks[3][0] == 0 || rate[3] >= 0.95, "<=12 band must decide every tick, got " + rate[3]);
                            if (SWITCH_OFF_ARRIVAL > 0)
                                ctx.assertTrue(arrival[0] <= SWITCH_OFF_ARRIVAL * 1.05, "arrival " + arrival[0] + " > 1.05 x switch-off " + SWITCH_OFF_ARRIVAL);
                        } else ctx.assertTrue(Double.isNaN(rate[0]) || rate[0] >= 0.99, "switch off: every tick, got " + rate[0]);
                        phase[0] = 3;
                        cleanup(ctx);
                        finish(ctx);
                    }
                    default -> {
                    }
                }
            } catch (RuntimeException | AssertionError e) {
                cleanup(ctx);
                throw e;
            }
        });
    }

    /** 0 = > 48，1 = 24–48，2 = 12–24，3 = ≤ 12 */
    private static int band(double d) {
        return d > 48 ? 0 : d > 24 ? 1 : d > 12 ? 2 : 3;
    }

    // ---------------- 反应：远处出现的敌人与远处中箭 ----------------

    /**
     * 一名兵跟着慢走的首领（不闲置），走了 60 tick 后 60 格外出现一名敌对假人（sr.enemy）：出现后 ≤ 4 tick 内有一次决策（自动驾驶最多晚 3 tick），
     * 200 tick 内获取它（打印获取延迟，与开关关时的同项比）。之后 3 格外射来一支箭：看到 hurtTime 的那一 tick 前后一 tick 内决策，其后 25 tick 每 tick 决策
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_engage_tiers_react", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void ac_engage_tiers_react(GameTestHelper ctx) {
        setup(ctx, 9612);
        MinecraftServer server = ctx.getLevel().getServer();
        Vec3 start = new Vec3(10.5, 1, 6.5), dir = new Vec3(0, 0, 1);
        spawnFake(server, ctx, LEAD, start, 0);
        int[] phase = {0};
        long[] t0 = {-1}, appear = {-1}, firstAfter = {-1}, acquired = {-1}, hurt = {-1}, shot = {-1};
        List<Long> decided = new ArrayList<>();
        UUID[] me = {null};
        ServerPlayer[] foe = {null};
        ctx.failIfEver(() -> {
            try {
                ServerPlayer lead = server.getPlayerList().getPlayerByName(LEAD);
                if (lead == null) return;
                long now = server.getTickCount();
                switch (phase[0]) {
                    case 0 -> {
                        if (lead.tickCount < 2) return;
                        spawn(ctx, new Vec3(10.5, 1, 3.5), 0f, TroopFixture.SOLDIER, lead.getUUID());
                        phase[0] = 1;
                    }
                    case 1 -> {
                        for (BotUnit u : NullArmy.soldiers())
                            if (lead.getUUID().equals(u.owner) && server.getPlayerList().getPlayer(u.id) != null) me[0] = u.id;
                        if (me[0] == null) return;
                        BrainSystem.recorder = (b, draws) -> {
                            if (me[0].equals(idOf(b))) decided.add((long) server.getTickCount());
                        };
                        t0[0] = ctx.getTick();
                        phase[0] = 2;
                    }
                    case 2 -> {
                        long t = ctx.getTick() - t0[0];
                        walk(ctx, lead, start, dir, 0.25, t, 66);
                        ServerPlayer p = server.getPlayerList().getPlayer(me[0]);
                        if (p == null) throw error(ctx, "ac_engage_tiers_react: soldier left");
                        if (t == 60) {
                            Vec3 rel = ctx.relativeVec(p.position());
                            spawnFake(server, ctx, FOE, new Vec3(Math.min(78.5, rel.x + 60), 1, rel.z), 90);
                        }
                        if (foe[0] == null && (foe[0] = server.getPlayerList().getPlayerByName(FOE)) != null) {
                            foe[0].addTag("sr.enemy");
                            foe[0].setNoGravity(true);
                            appear[0] = now;
                            long skipped = 0;
                            for (long k = now - 40; k < now; k++) if (!decided.contains(k)) skipped++;
                            log("ac_engage_tiers_react: enemy appears at %.1f blocks; the soldier skipped %d of the last 40 ticks", p.distanceTo(foe[0]), skipped);
                        }
                        if (appear[0] < 0) return;
                        foe[0].setHealth(foe[0].getMaxHealth());
                        if (firstAfter[0] < 0) for (long d : decided) if (d >= appear[0]) {
                            firstAfter[0] = d;
                            break;
                        }
                        BotUnit u = NullArmy.soldier(me[0]);
                        if (acquired[0] < 0 && u != null && u.target == foe[0]) acquired[0] = now;
                        if (acquired[0] < 0 && now - appear[0] > 200) throw error(ctx, "ac_engage_tiers_react: no acquisition in 200 ticks (first decision after appearance %d)", firstAfter[0] - appear[0]);
                        if (acquired[0] < 0) return;
                        if (shot[0] < 0) {
                            ctx.assertTrue(firstAfter[0] >= 0 && firstAfter[0] - appear[0] <= 4, "ac_engage_tiers_react: first decision " + (firstAfter[0] - appear[0]) + " ticks after the enemy appeared");
                            log("ac_engage_tiers_react: first decision +%d, acquired +%d ticks after appearance (compare with -PengageTiers=false)", firstAfter[0] - appear[0], acquired[0] - appear[0]);
                            // 盾拿掉：兵带盾，看见来箭会举盾格挡，hurtTime 不起、「箭没打中」（red_ledger 第二轮）；这一段要的是真的中箭
                            for (int i = 0; i < p.getInventory().getContainerSize(); i++) if (p.getInventory().getItem(i).is(Items.SHIELD)) p.getInventory().setItem(i, ItemStack.EMPTY);
                            p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND, ItemStack.EMPTY);
                            p.releaseUsingItem();
                            // 瞄着兵的身体中心、按它这一 tick 的速度提前 2 tick 射（原来平射到 3 格外的眼睛高度：兵跟着首领往 +z 走，箭从它身旁 0.3–0.6 格擦过，
                            // red_ledger 第二轮逐 tick 记录）
                            Vec3 aim = p.position().add(p.getDeltaMovement().scale(2)).add(0, p.getBbHeight() * 0.5, 0);
                            Arrow arrow = new Arrow(ctx.getLevel(), p.getX() + 3, aim.y + 0.1, p.getZ(), new ItemStack(Items.ARROW), null);
                            arrow.setOwner(foe[0]);
                            arrow.shoot(aim.x - arrow.getX(), aim.y - arrow.getY(), aim.z - arrow.getZ(), 1.5f, 0f);
                            ctx.getLevel().addFreshEntity(arrow);
                            shot[0] = now;
                            return;
                        }
                        if (hurt[0] < 0) {
                            if (now - shot[0] <= 6 || now - shot[0] == 40)
                                for (Arrow a : ctx.getLevel().getEntitiesOfClass(Arrow.class, p.getBoundingBox().inflate(8), e -> true))
                                    log("ac_engage_tiers_react: +%d arrow at %s v=%s removed=%b soldier at %s blocking=%b hurt=%d", now - shot[0], ctx.relativeVec(a.position()), a.getDeltaMovement(),
                                            a.isRemoved(), ctx.relativeVec(p.position()), p.isBlocking(), p.hurtTime);
                            if (p.hurtTime > 0) hurt[0] = now;
                            else if (now - shot[0] > 40) throw error(ctx, "ac_engage_tiers_react: the arrow did not hit");
                            return;
                        }
                        if (now - hurt[0] < 27) return;
                        boolean onHit = decided.contains(hurt[0] - 1) || decided.contains(hurt[0]) || decided.contains(hurt[0] + 1);
                        int missing = 0;
                        for (long k = hurt[0] + 1; k <= hurt[0] + 25; k++) if (!decided.contains(k)) missing++;
                        log("ac_engage_tiers_react: hit at %d, decided around the hit %s, missing decisions in the next 25 ticks %d", hurt[0], onHit, missing);
                        ctx.assertTrue(onHit, "ac_engage_tiers_react: no decision on the tick the arrow hit");
                        ctx.assertTrue(missing == 0, "ac_engage_tiers_react: " + missing + " ticks without a decision inside the alert window");
                        phase[0] = 3;
                        cleanup(ctx);
                        finish(ctx);
                    }
                    default -> {
                    }
                }
            } catch (RuntimeException | AssertionError e) {
                cleanup(ctx);
                throw e;
            }
        });
    }

    // ---------------- 近战：分档不碰贴身的仗 ----------------

    static final int CLOSE_TICKS = 300;

    /**
     * 两名互为敌对（sr.enemy）、没有首领的兵相距 6 格对打：带决策记录 300 tick，两人每 tick 都决策（分档跳过 0、每次决策的档都是满）；
     * 决策带与 ac_engage_tiers/close_&lt;种子&gt;.txt.gz 比较——金带用 -PgoldenRecord -PengageTiers=false 录（开关关 = 今天）。TODO(设计者)：录金带；
     * 没有金带时只打印、不判红
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_engage_tiers_close", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void ac_engage_tiers_close(GameTestHelper ctx) {
        final long seed = 9613;
        setup(ctx, seed);
        MinecraftServer server = ctx.getLevel().getServer();
        ServerLevel w = ctx.getLevel();
        DecisionTape tape = new DecisionTape(server);
        int[] phase = {0};
        long[] mark = {ctx.getTick()};
        List<UUID> duel = new ArrayList<>();
        Map<UUID, long[]> count = new HashMap<>();
        long[] notFull = {0};
        Map<UUID, java.util.Set<Long>> decidedAt = new HashMap<>();
        Map<Long, Double> gap = new HashMap<>();
        Map<UUID, Map<Long, String>> attnAt = new HashMap<>();
        ctx.failIfEver(() -> {
            try {
                switch (phase[0]) {
                    case 0 -> {
                        spawn(ctx, new Vec3(37.5, 1, 40.5), -90f, TroopFixture.SOLDIER, null);
                        spawn(ctx, new Vec3(43.5, 1, 40.5), 90f, TroopFixture.SOLDIER, null);
                        phase[0] = 1;
                    }
                    case 1 -> {
                        duel.clear();
                        for (BotUnit u : NullArmy.soldiers()) {
                            ServerPlayer p = server.getPlayerList().getPlayer(u.id);
                            if (p != null && p.level() == w && u.owner == null && ctx.getBounds().contains(p.position())) duel.add(u.id);
                        }
                        if (duel.size() < 2) {
                            if (ctx.getTick() - mark[0] > 300) throw error(ctx, "ac_engage_tiers_close: duelists did not join");
                            return;
                        }
                        // 两名都是没有首领的 NULL 兵（同一支军队）：sr.enemy 标签不让本军互打，两人一直没有目标、闲着，按轻档每 4 tick 决策一次
                        //（red_ledger 第二轮：decided 75 of 300）。各进一个互相敌对的队伍（同 NullMirrorGameTests）才是真的对打
                        var board = server.getScoreboard();
                        for (int i = 0; i < duel.size(); i++) {
                            ServerPlayer p = server.getPlayerList().getPlayer(duel.get(i));
                            String team = DUEL_TEAMS[i];
                            if (board.getPlayerTeam(team) == null) board.addPlayerTeam(team);
                            board.addPlayerToTeam(p.getScoreboardName(), board.getPlayerTeam(team));
                            GtFixtures.enemyTeam(team, true);
                            count.put(duel.get(i), new long[2]);
                        }
                        mark[0] = ctx.getTick();
                        phase[0] = 2;
                    }
                    case 2 -> {
                        for (UUID id : duel) {
                            ServerPlayer p = server.getPlayerList().getPlayer(id);
                            if (p != null && p.getHealth() <= 4) p.setHealth(20);
                        }
                        // 对齐到服务端 tick ≡ 0 (mod 400)：按绝对 tick 错峰的周期每次同相
                        if (ctx.getTick() - mark[0] < 60 || w.getChunkSource().getLightEngine().hasLightWork() || (server.getTickCount() + 1) % 400 != 0) return;
                        w.random.setSeed(seed * 31);
                        DeterministicSeeds.start(seed * 1009);
                        for (ServerPlayer q : server.getPlayerList().getPlayers())
                            if (q.level() == w) q.getRandom().setSeed(seed ^ q.getUUID().getLeastSignificantBits());
                        tape.start();
                        java.util.function.ObjLongConsumer<Brain> taped = BrainSystem.recorder;
                        BrainSystem.recorder = (b, draws) -> {
                            if (taped != null) taped.accept(b, draws);
                            long[] c = count.get(idOf(b));
                            if (c == null) return;
                            c[0]++;
                            decidedAt.computeIfAbsent(idOf(b), k -> new java.util.HashSet<>()).add((long) server.getTickCount());
                            ServerPlayer a0 = server.getPlayerList().getPlayer(duel.get(0)), a1 = server.getPlayerList().getPlayer(duel.get(1));
                            if (b.attn() != Attention.Reason.NONE && !b.attn().full() && a0 != null && a1 != null && a0.distanceTo(a1) <= Attention.params.nearFull()) notFull[0]++;
                        };
                        mark[0] = server.getTickCount();
                        phase[0] = 3;
                    }
                    case 3 -> {
                        for (UUID id : duel) {
                            ServerPlayer p = server.getPlayerList().getPlayer(id);
                            if (p != null && p.getHealth() <= 4) p.setHealth(20);
                            BotUnit u = NullArmy.soldier(id);
                            Brain br = u == null ? null : BrainProbe.of(u).legacy("brain", Brain.class);
                            ServerPlayer o = server.getPlayerList().getPlayer(duel.get(duel.indexOf(id) == 0 ? 1 : 0));
                            if (br != null) attnAt.computeIfAbsent(id, k -> new HashMap<>()).put((long) server.getTickCount(),
                                    br.attn() + " d=" + (p == null || o == null ? "?" : String.format(Locale.ROOT, "%.1f", p.distanceTo(o))) + " target=" + (u.target != null));
                        }
                        ServerPlayer a0 = server.getPlayerList().getPlayer(duel.get(0)), a1 = server.getPlayerList().getPlayer(duel.get(1));
                        if (a0 != null && a1 != null) gap.put((long) server.getTickCount(), (double) a0.distanceTo(a1));
                        if (server.getTickCount() - mark[0] < CLOSE_TICKS) return;
                        tape.stop();
                        BrainSystem.recorder = null;
                        // 判据（engage_tiers.md §3 A1：敌人在 nearFull 内满档）：两人相距 ≤ nearFull 的 tick 一个都不许跳；两人拉开到 nearFull 外的 tick 按分档本来就可以半档
                        //（red_ledger 第二轮：对打中一方被打飞 / 跑开到 24.4–24.6 格，那 1 tick 是 MID、警觉窗刚过，不是缺陷）
                        for (UUID id : duel) {
                            long[] c = count.get(id);
                            long inside = 0;
                            for (long k = mark[0]; k < mark[0] + CLOSE_TICKS; k++)
                                if (!decidedAt.getOrDefault(id, java.util.Set.of()).contains(k) && gap.getOrDefault(k, 0.0) <= Attention.params.nearFull()) inside++;
                            c[1] = inside;
                            if (c[0] < CLOSE_TICKS) for (long k = mark[0]; k < mark[0] + CLOSE_TICKS; k++)
                                if (!decidedAt.getOrDefault(id, java.util.Set.of()).contains(k))
                                    log("ac_engage_tiers_close: %s skipped %d (lambda-time attention %d: %s, %d: %s)", id, k, k, attnAt.getOrDefault(id, Map.of()).get(k), k + 1, attnAt.getOrDefault(id, Map.of()).get(k + 1));
                            log("ac_engage_tiers_close: %s decided %d of %d ticks, skipped %d with the duel inside nearFull %.0f", id, c[0], CLOSE_TICKS, inside, Attention.params.nearFull());
                            ctx.assertTrue(inside == 0, "ac_engage_tiers_close: a duelist skipped " + inside + " ticks with the opponent inside nearFull");
                        }
                        ctx.assertTrue(notFull[0] == 0, "ac_engage_tiers_close: " + notFull[0] + " decisions in a non-full tier with the opponent inside nearFull");
                        List<String> got = tape.lines.stream().filter(l -> Long.parseLong(l.substring(0, l.indexOf(' '))) < CLOSE_TICKS).toList();
                        Path dir = DecisionTape.dir();
                        Path file = dir == null ? null : dir.resolve("ac_engage_tiers/close_" + seed + ".txt.gz");
                        if (file != null && DecisionTape.recordMode()) {
                            DecisionTape.write(file, got);
                            log("ac_engage_tiers_close: recorded %d lines (engageTiers=%s) -> %s", got.size(), BrainSystem.engageTiers, file);
                        } else if (file != null && Files.exists(file)) {
                            String d = DecisionTape.diff(DecisionTape.read(file), got);
                            log("ac_engage_tiers_close: tape vs switch-off golden: %s", d == null ? got.size() + " lines identical" : d);
                            ctx.assertTrue(d == null, "ac_engage_tiers_close: decision tape differs from the switch-off golden: " + d);
                        } else log("ac_engage_tiers_close: TODO no switch-off golden at %s (record with -PgoldenRecord -PengageTiers=false); %d lines not compared", file, got.size());
                        phase[0] = 4;
                        cleanup(ctx);
                        finish(ctx);
                    }
                    default -> {
                    }
                }
            } catch (java.io.IOException e) {
                cleanup(ctx);
                throw error(ctx, "ac_engage_tiers_close: golden io %s", e);
            } catch (RuntimeException | AssertionError e) {
                cleanup(ctx);
                throw e;
            }
        });
    }
}
