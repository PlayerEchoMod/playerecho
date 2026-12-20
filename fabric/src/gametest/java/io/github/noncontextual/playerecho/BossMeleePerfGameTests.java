package io.github.noncontextual.playerecho;

import net.minecraft.core.UUIDUtil;
import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.army.Hostility;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.dev.PerfTicks;
import io.github.noncontextual.playerecho.dev.TickProf;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import io.github.noncontextual.playerecho.brain.core.Prof;

// PERF1128
public class BossMeleePerfGameTests {
    private static final String[] BOSSES = {"SpokeIsHere", "LettuceK", "Saparata", "ClownPierce", "Wemmbu"};
    private static final String[] ARMIES = {"null", "law", "cinder", "nether"};
    private static final String[] TEMPLATE_BOSSES = {"JamatoP", "LettuceK", "Ashswagg"};
    private static final String[] TEMPLATE_ARMIES = {"null", "law", "mafia"};
    /** 作者 11-30「开一把混战（除了 jamatop）」：除 JamatoP 外的内置阵营互相敌对，FlameFrags、Wemmbu 单人参战 */
    private static final String[] BRAWL_BOSSES = {"SpokeIsHere", "LettuceK", "Ashswagg", "ClownPierce", "Saparata", "FlameFrags", "Wemmbu"};
    private static final String[] BRAWL_SOLO = {"FlameFrags", "Wemmbu"};
    private static final int BRAWL_QUIET = 1200, BRAWL_CAP = 12000;
    private static final String[] BRAWL_ARMIES = {"null", "law", "mafia", "nether", "cinder"};
    private static final int MEASURE = 2400, WIN = 100, SIZE = 120, RING = 30;
    private static final Map<MinecraftServer, long[][]> RUN = new IdentityHashMap<>();
    private static final long[] AT = new long[2];

    static {
        TickClock.start(s -> {
            if (!RUN.containsKey(s)) return;
            AT[0] = System.nanoTime();
            AT[1] = PerfTicks.brainNanos;
        });
        TickClock.end(s -> {
            long[][] r = RUN.get(s);
            if (r == null) return;
            int i = (int) r[3][0];
            if (i >= r[0].length || AT[0] == 0) return;
            r[0][i] = System.nanoTime() - AT[0];
            r[1][i] = PerfTicks.brainNanos - AT[1];
            r[2][i] = TickProf.on ? TickProf.CUR[TickProf.ENT0] : -1;
            r[3][0]++;
            AT[0] = 0;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_boss_melee_perf_vanilla", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1800, required = false)
    public void ac_boss_melee_perf_vanilla_terrain(GameTestHelper ctx) {
        runVanillaTerrain(ctx, BOSSES, ARMIES, "ac_boss_melee_perf_vanilla_terrain", true, 800);
    }

    private static int vanillaHeight(int x, int z) {
        double h = 3.0 + 1.8 * Math.sin(x * 0.09) * Math.cos(z * 0.08) + 1.2 * Math.cos((x + z) * 0.06);
        // 中央偏北挖一条浅水沟/池塘（模拟原版河道与湿地）
        double pond = Math.hypot((x - 58) * 0.8, (z - 48) * 1.4);
        if (pond < 9.0) h -= (9.0 - pond) * 0.35;
        return Math.max(1, Math.min(7, (int) Math.round(h)));
    }

    private static void buildVanillaTerrain(GameTestHelper ctx) {
        int waterLevel = 2;
        for (int x = 0; x < SIZE; x++) {
            for (int z = 0; z < SIZE; z++) {
                int h = vanillaHeight(x, z);
                ctx.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
                for (int y = 1; y <= 14; y++) {
                    if (y < h) ctx.setBlock(new BlockPos(x, y, z), y <= 1 ? Blocks.STONE : Blocks.DIRT);
                    else if (y == h) ctx.setBlock(new BlockPos(x, y, z), h <= waterLevel ? Blocks.SAND : Blocks.GRASS_BLOCK);
                    else if (y <= waterLevel) ctx.setBlock(new BlockPos(x, y, z), Blocks.WATER);
                    else ctx.setBlock(new BlockPos(x, y, z), Blocks.AIR);
                }
            }
        }
        // 散布 14 棵原版橡树（树干 + 3x3 树冠，压测寻路、视线遮挡与鞘翅障碍检测）
        int[][] trees = {
            {22, 24}, {38, 22}, {76, 26}, {94, 30}, {24, 58}, {44, 68}, {72, 66},
            {92, 62}, {30, 88}, {56, 92}, {82, 86}, {64, 34}, {46, 40}, {78, 50}
        };
        for (int[] t : trees) {
            int tx = t[0], tz = t[1], base = vanillaHeight(tx, tz);
            if (base <= waterLevel) continue;
            for (int dy = 1; dy <= 4; dy++) ctx.setBlock(new BlockPos(tx, base + dy, tz), Blocks.OAK_LOG);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    ctx.setBlock(new BlockPos(tx + dx, base + 4, tz + dz), Blocks.OAK_LEAVES);
                    if (Math.abs(dx) + Math.abs(dz) <= 1) ctx.setBlock(new BlockPos(tx + dx, base + 5, tz + dz), Blocks.OAK_LEAVES);
                }
            }
        }
    }

    private static void runVanillaTerrain(GameTestHelper ctx, String[] participants, String[] armies, String scene, boolean wemmbu, int measureTicks) {
        SoldierGameTests.reset(ctx, 120923);
        MinecraftServer server = ctx.getLevel().getServer();
        BossSummons.removeAll(server);
        for (String who : participants) io.github.noncontextual.playerecho.army.SoloBots.kill(server, who);
        io.github.noncontextual.playerecho.boss.BossSummons.remove("jamatop", server);
        buildVanillaTerrain(ctx);
        boolean prevTickProf = TickProf.on;
        TickProf.on = true;
        boolean[] summoned = new boolean[participants.length], hostile = {false}, done = {false};
        long[] begin = {-1};
        int windows = measureTicks / WIN;
        int[] alive = new int[windows], deployed = new int[windows], total = new int[windows], bosses = new int[windows];
        ctx.failIfEver(() -> {
            if (done[0]) return;
            try {
                if (begin[0] < 0) {
                    int ok = 0;
                    for (int i = 0; i < participants.length; i++) {
                        if (!summoned[i]) {
                            double a = i * Math.PI * 2 / participants.length;
                            int sx = (int) Math.round(SIZE / 2.0 + Math.cos(a) * RING);
                            int sz = (int) Math.round(SIZE / 2.0 + Math.sin(a) * RING);
                            int sy = Math.max(2, vanillaHeight(sx, sz)) + 1;
                            Vec3 at = ctx.absoluteVec(new Vec3(sx + 0.5, sy, sz + 0.5));
                            float yaw = (float) Math.toDegrees(Math.atan2(Math.cos(a), -Math.sin(a)));
                            var src = server.createCommandSourceStack().withLevel(ctx.getLevel()).withPosition(at).withRotation(new Vec2(0, yaw));
                            var r = CommandGameTests.run(src, String.format(Locale.ROOT, "pecho summon %s at %.1f %.1f %.1f", participants[i], at.x, at.y, at.z));
                            summoned[i] = r.result() == 1;
                            if (summoned[i] || ctx.getTick() % 100 == 0) SoldierGameTests.log("BOSS-MELEE summon %s: %s", participants[i], r.out().strings());
                        }
                        if (summoned[i]) ok++;
                    }
                    ctx.assertTrue(ctx.getTick() < 400, "vanilla terrain templates summoned: " + Arrays.toString(summoned));
                    if (ok < participants.length) return;
                    begin[0] = ctx.getTick();
                    Prof.PROF.clear();
                    Prof.profile = true;
                    RUN.put(server, new long[][]{new long[measureTicks], new long[measureTicks], new long[measureTicks], new long[1]});
                    return;
                }
                long age = ctx.getTick() - begin[0];
                if (!hostile[0] && age >= 40) {
                    hostile[0] = true;
                    for (String a : armies) {
                        LeaderArmy army = LeaderArmy.of(a);
                        for (String b : armies) if (!a.equals(b)) Hostility.set(army, Hostility.Kind.ARMY, b, Hostility.Level.ENEMY, null);
                        if (wemmbu) Hostility.set(army, Hostility.Kind.PLAYER, UUIDUtil.createOfflinePlayerUUID("Wemmbu").toString(), Hostility.Level.ENEMY, "Wemmbu");
                    }
                }
                if (age % WIN == WIN - 1 && age < measureTicks) {
                    int w = (int) (age / WIN);
                    for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                        BotUnit u = NullArmy.unitOf(p);
                        if (u == null && !"Wemmbu".equals(p.getScoreboardName())) continue;
                        if (Arrays.asList(participants).contains(p.getScoreboardName()) && p.isAlive()) bosses[w]++;
                        if (p.level() == ctx.getLevel() && p.isAlive()) alive[w]++;
                        if (u != null && !u.command.held() && p.level() == ctx.getLevel() && p.isAlive()) deployed[w]++;
                    }
                    total[w] = NullArmy.units().size();
                }
                long[][] r = RUN.get(server);
                if (r == null || r[3][0] < measureTicks) return;
                Prof.profile = false;
                TickProf.on = prevTickProf;
                RUN.remove(server);
                reportN(r, alive, deployed, total, bosses, measureTicks);
                done[0] = true;
                cleanup(server, armies, wemmbu);
                SoldierGameTests.finish(ctx);
            } catch (RuntimeException failed) {
                done[0] = true;
                RUN.remove(server);
                Prof.profile = false;
                TickProf.on = prevTickProf;
                cleanup(server, armies, wemmbu);
                throw failed;
            }
        });
    }

    private static void reportN(long[][] r, int[] alive, int[] deployed, int[] total, int[] bosses, int n) {
        SoldierGameTests.log("VANILLA-BRAWL-PERF win  srv_p50  srv_p95  srv_max  brain_ms  ent_soldier_ms  alive  deployed  units  bosses");
        for (int w = 0; w < n / WIN; w++) {
            long[] t = Arrays.copyOfRange(r[0], w * WIN, (w + 1) * WIN);
            Arrays.sort(t);
            SoldierGameTests.log("VANILLA-BRAWL-PERF %3d  %7.2f  %7.2f  %7.2f  %8.2f  %14.2f  %5d  %8d  %5d  %6d",
                    w, pct(t, .5), pct(t, .95), t[WIN - 1] / 1e6,
                    mean(r[1], w * WIN, (w + 1) * WIN), r[2][0] < 0 ? -1 : mean(r[2], w * WIN, (w + 1) * WIN),
                    alive[w], deployed[w], total[w], bosses[w]);
        }
        long[] all = r[0].clone();
        Arrays.sort(all);
        int over50 = 0;
        for (long v : all) if (v > 50_000_000L) over50++;
        int maxAlive = Arrays.stream(alive).max().orElse(0), maxDep = Arrays.stream(deployed).max().orElse(0);
        SoldierGameTests.log("VANILLA-BRAWL-PERF TOTAL srv_mean=%.2f p50=%.2f p95=%.2f p99=%.2f max=%.2f over50=%d/%d brain_mean=%.2f ent_soldier_mean=%.2f alive_max=%d deployed_max=%d alive_end=%d",
                mean(r[0], 0, n), pct(all, .5), pct(all, .95), pct(all, .99), all[n - 1] / 1e6, over50, n,
                mean(r[1], 0, n), r[2][0] < 0 ? -1 : mean(r[2], 0, n), maxAlive, maxDep, alive[alive.length - 1]);
        List<Map.Entry<String, long[]>> rows = new ArrayList<>(Prof.PROF.entrySet());
        rows.sort((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
        for (var e : rows.subList(0, Math.min(25, rows.size()))) {
            SoldierGameTests.log("VANILLA-BRAWL-PERF SECTION %s %.3f ms/tick %d calls", e.getKey(), e.getValue()[0] / 1e6 / n, e.getValue()[1]);
        }
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_boss_melee_perf", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3200, required = false)
    public void ac_boss_melee_perf_five(GameTestHelper ctx) {
        run(ctx, BOSSES, ARMIES, "ac_boss_melee_perf_five", true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_selfplay_factions", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3200)
    public void selfPlayFactionTemplates(GameTestHelper ctx) {
        run(ctx, TEMPLATE_BOSSES, TEMPLATE_ARMIES, "ac_selfplay_factions", false);
    }

    /** 同一角色连续观察 100 tick，准星命中原目标和大脑仍在追它分开统计。 */
    private static final class StallWatch {
        final long start;
        final int targetId;
        final String target;
        int swings, ally, onTarget, elsewhere, tracking, visible, inReach, aimed, vsShield, guarding;

        StallWatch(long start, ServerPlayer other) {
            this.start = start;
            targetId = other.getId();
            target = other.getScoreboardName();
        }

        void sample(ServerPlayer actor, long age) {
            if (actor.swingTime == 1) swings++;
            var hit = io.github.noncontextual.playerecho.input.Sight.crosshair(actor);
            if (!(hit instanceof net.minecraft.world.phys.EntityHitResult eh && eh.getEntity() instanceof ServerPlayer q)) {
                elsewhere++;
                return;
            }
            var unit = NullArmy.unitOf(actor);
            if (q.getId() != targetId) {
                var other = NullArmy.unitOf(q);
                if (other != null && unit != null && LeaderArmy.ofUnit(other) == LeaderArmy.ofUnit(unit)) ally++;
                else elsewhere++;
                return;
            }
            onTarget++;
            if (unit == null || unit.targeting.current() != targetId) return;
            tracking++;
            var probe = BrainProbe.of(unit);
            var view = probe.targetView();
            if (view == null || view.id != targetId || !view.visible) return;
            visible++;
            if (!view.inReach) return;
            inReach++;
            if (!view.crosshair) return;
            aimed++;
            if (view.blocking) vsShield++;
            if (actor.isBlocking()) guarding++;
            if (swings == 0 && (aimed == 1 || aimed % 20 == 0)) {
                SoldierGameTests.log("BRAWL AIM %s t=%d target=%s aimed=%d dist=%.2f need=%s primary=%s cooldown=%.2f using=%s blocking=%s targetShield=%s observedShield=%s axe=%s item=%s mouse=%s",
                        actor.getScoreboardName(), age, target, aimed, actor.distanceTo(q), probe.need(), probe.primarySkill(),
                        actor.getAttackStrengthScale(0.5f), actor.isUsingItem(), actor.isBlocking(), q.isBlocking(), view.blocking,
                        unit.shadow.snap.inv.where("#axe"), actor.getMainHandItem().getItem(), probe.mouseL());
            }
        }
    }

    /** 一名 Bot 的胸甲位：穿上鞘翅几次、其中几次没展开又换回胸甲（白换） */
    private static final class WingWatch {
        int on, idle;
        private boolean worn, opened;
        private long since;
        private String by = "";

        void sample(ServerPlayer p, long age) {
            boolean now = p.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).is(net.minecraft.world.item.Items.ELYTRA);
            if (now && !worn) {
                on++;
                opened = false;
                since = age;
                by = who(p);
            }
            if (now && p.isFallFlying()) opened = true;
            if (!now && worn && !opened && ++idle <= 12)
                SoldierGameTests.log("BRAWL WING-IDLE %s t=%d worn=%d ground=%s on by %s off by %s", p.getScoreboardName(), since, age - since, p.onGround(), by, who(p));
            worn = now;
        }

        private static String who(ServerPlayer p) {
            var u = NullArmy.unitOf(p);
            var in = io.github.noncontextual.playerecho.input.BotInput.of(p);
            return u == null ? "-" : BrainProbe.of(u).primarySkill() + "/hotbar " + in.hotbar.lastBy() + "/move " + in.moveBy;
        }
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_selfplay_brawl", structure = "fakesoldiers-gametest:arena_open", maxTicks = BRAWL_CAP + 600)
    /** 作者 11-30：混战（除 JamatoP，含 FlameFrags、Wemmbu），打到一分钟没有死亡为止 */
    public void selfPlayBrawlWithoutJamatoP(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 11300);
        MinecraftServer server = ctx.getLevel().getServer();
        BossSummons.removeAll(server);
        io.github.noncontextual.playerecho.boss.BossSummons.remove("jamatop", server);
        for (int x = 0; x < SIZE; x++) for (int z = 0; z < SIZE; z++) {
            ctx.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            for (int y = 1; y <= 12; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.AIR);
        }
        String[] who = BRAWL_BOSSES;
        boolean[] summoned = new boolean[who.length], hostile = {false}, done = {false};
        long[] begin = {-1}, lastDeath = {-1};
        int[] lastAlive = {-1}, deaths = {0};
        UnitTracker[] track = {null};
        // 作者 12-01「首领一直出现闪盾」：每人副手物品换了几次、举盾 / 放盾切了几次
        var offhandWas = new java.util.HashMap<String, String>();
        var blockWas = new java.util.HashMap<String, Boolean>();
        var swaps = new java.util.HashMap<String, Integer>();
        var blocks = new java.util.HashMap<String, Integer>();
        // 作者 12-01 截图「这俩人互相绕圈圈好久没出手」：5 格内、互相敌对的两人谁都没打中谁超过 200 tick 就记一次双方状态
        var pairSince = new java.util.HashMap<String, Long>();
        var pairLogged = new java.util.HashSet<String>();
        var watch = new HashMap<String, StallWatch>();
        // 作者 12-01「举了斧头但对面没举盾然后卡住」：手拿斧、目标 3 格内没举盾，连续多少 tick
        var axeIdle = new java.util.HashMap<String, Integer>();
        var axeLogged = new java.util.HashMap<String, Integer>();
        var wings = new HashMap<String, WingWatch>();
        Runnable cleanup = () -> {
            for (String a : BRAWL_ARMIES) {
                LeaderArmy army = LeaderArmy.of(a);
                for (String b : BRAWL_ARMIES) if (!a.equals(b)) Hostility.set(army, Hostility.Kind.ARMY, b, Hostility.Level.NEUTRAL, null);
                for (String solo : BRAWL_SOLO) Hostility.set(army, Hostility.Kind.PLAYER, UUIDUtil.createOfflinePlayerUUID(solo).toString(), Hostility.Level.NEUTRAL, null);
            }
            BossSummons.removeAll(server);
        };
        ctx.failIfEver(() -> {
            if (done[0]) return;
            try {
                if (begin[0] < 0) {
                    int ok = 0;
                    for (int i = 0; i < who.length; i++) {
                        if (!summoned[i]) {
                            double a = i * Math.PI * 2 / who.length;
                            Vec3 at = ctx.absoluteVec(new Vec3(SIZE / 2.0 + Math.cos(a) * RING, 1, SIZE / 2.0 + Math.sin(a) * RING));
                            float yaw = (float) Math.toDegrees(Math.atan2(Math.cos(a), -Math.sin(a)));
                            var src = server.createCommandSourceStack().withLevel(ctx.getLevel()).withPosition(at).withRotation(new Vec2(0, yaw));
                            var r = CommandGameTests.run(src, String.format(Locale.ROOT, "pecho summon %s at %.1f %.1f %.1f", who[i], at.x, at.y, at.z));
                            summoned[i] = r.result() == 1;
                            if (summoned[i]) SoldierGameTests.log("BRAWL summon %s: %s", who[i], r.out().strings());
                        }
                        if (summoned[i]) ok++;
                    }
                    ctx.assertTrue(ctx.getTick() < 400, "brawl summons: " + Arrays.toString(summoned));
                    if (ok < who.length) return;
                    begin[0] = ctx.getTick();
                    if (UnitTracker.wanted()) track[0] = UnitTracker.start(ctx, null, 20, Set.of(who));
                    return;
                }
                long now = ctx.getTick(), age = now - begin[0];
                if (!hostile[0] && age >= 40) {
                    hostile[0] = true;
                    for (String a : BRAWL_ARMIES) {
                        LeaderArmy army = LeaderArmy.of(a);
                        for (String b : BRAWL_ARMIES) if (!a.equals(b)) Hostility.set(army, Hostility.Kind.ARMY, b, Hostility.Level.ENEMY, null);
                        for (String solo : BRAWL_SOLO) Hostility.set(army, Hostility.Kind.PLAYER, UUIDUtil.createOfflinePlayerUUID(solo).toString(), Hostility.Level.ENEMY, solo);
                    }
                    lastDeath[0] = now;
                }
                if (hostile[0]) for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                    if (!p.isAlive() || p.level() != ctx.getLevel()) continue;
                    String n = p.getScoreboardName(), off = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(p.getOffhandItem().getItem()).getPath();
                    String before = offhandWas.put(n, off);
                    if (before != null && !before.equals(off)) {
                        swaps.merge(n, 1, Integer::sum);
                        if ("SpokeIsHere".equals(n) && swaps.get(n) <= 40) {
                            var u = NullArmy.unitOf(p);
                            SoldierGameTests.log("BRAWL SPOKE-SWAP t=%d %s->%s hp=%.1f blocking=%s using=%s main=%s primary=%s", age, before, off, p.getHealth() + p.getAbsorptionAmount(),
                                    p.isBlocking(), p.isUsingItem(), net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(p.getMainHandItem().getItem()).getPath(),
                                    u == null ? "-" : BrainProbe.of(u).primarySkill());
                        }
                    }
                    wings.computeIfAbsent(n, k -> new WingWatch()).sample(p, age);
                    Boolean was = blockWas.put(n, p.isBlocking());
                    if (was != null && was != p.isBlocking()) blocks.merge(n, 1, Integer::sum);
                }
                for (var it = watch.entrySet().iterator(); it.hasNext(); ) {
                    var e = it.next();
                    ServerPlayer z = io.github.noncontextual.playerecho.dev.PvpBench.online(server, e.getKey());
                    var w = e.getValue();
                    boolean alive = z != null && z.isAlive();
                    if (alive) w.sample(z, age);
                    if (age - w.start >= 100 || !alive) {
                        ctx.assertTrue(!alive || w.ally + w.onTarget + w.elsewhere == 100, "incomplete brawl watch: " + e.getKey());
                        SoldierGameTests.log("BRAWL STALL-WATCH %s swings=%d crosshairOnAlly=%d onTarget=%d elsewhere=%d alive=%s start=%d target=%s tracking=%d visible=%d inReach=%d aimed=%d vsShield=%d guarding=%d",
                                e.getKey(), w.swings, w.ally, w.onTarget, w.elsewhere, alive, w.start, w.target, w.tracking, w.visible, w.inReach, w.aimed, w.vsShield, w.guarding);
                        it.remove();
                    }
                }
                if (hostile[0]) for (ServerPlayer z : server.getPlayerList().getPlayers()) {
                    var u = z.isAlive() && z.level() == ctx.getLevel() ? NullArmy.unitOf(z) : null;
                    var tg = u == null ? null : z.level().getEntity(u.targeting.current());
                    boolean idle = u != null && z.getMainHandItem().getItem() instanceof net.minecraft.world.item.AxeItem && tg instanceof ServerPlayer tp
                            && z.distanceTo(tp) <= 3 && !tp.isBlocking();
                    int n = idle ? axeIdle.merge(z.getScoreboardName(), 1, Integer::sum) : 0;
                    if (!idle) axeIdle.remove(z.getScoreboardName());
                    if (n == 40 && axeLogged.merge(z.getScoreboardName(), 1, Integer::sum) <= 3) {
                        var probe = BrainProbe.of(u);
                        SoldierGameTests.log("BRAWL AXE-IDLE %s t=%d army=%s target=%s dist=%.1f primary=%s swingCooldown=%.2f selected=%d hotbar=%s", z.getScoreboardName(), age,
                                LeaderArmy.ofUnit(u).faction, tg.getName().getString(), z.distanceTo(tg), probe.primarySkill(), z.getAttackStrengthScale(0.5f),
                                z.getInventory().getSelectedSlot(), java.util.stream.IntStream.range(0, 9).mapToObj(i -> net.minecraft.core.registries.BuiltInRegistries.ITEM
                                        .getKey(z.getInventory().getItem(i).getItem()).getPath().replace("netherite_", "n_")).toList());
                    }
                }
                if (hostile[0] && age % 10 == 0) {
                    var ps = server.getPlayerList().getPlayers().stream().filter(q -> q.isAlive() && q.level() == ctx.getLevel() && NullArmy.unitOf(q) != null).toList();
                    var seen = new java.util.HashSet<String>();
                    for (int i = 0; i < ps.size(); i++) for (int j = i + 1; j < ps.size(); j++) {
                        ServerPlayer x = ps.get(i), y = ps.get(j);
                        if (x.distanceTo(y) > 5 || LeaderArmy.ofUnit(NullArmy.unitOf(x)) == LeaderArmy.ofUnit(NullArmy.unitOf(y))) continue;
                        String key = x.getScoreboardName() + "|" + y.getScoreboardName();
                        seen.add(key);
                        boolean hit = x.hurtTime > 0 && x.getLastHurtByMob() == y || y.hurtTime > 0 && y.getLastHurtByMob() == x;
                        if (hit) { pairSince.put(key, now); continue; }
                        long since = pairSince.computeIfAbsent(key, k -> now);
                        if (now - since >= 200 && pairLogged.add(key)) for (ServerPlayer z : java.util.List.of(x, y)) {
                            var u = NullArmy.unitOf(z);
                            ServerPlayer other = z == x ? y : x;
                            if (u.targeting.current() == other.getId() && watch.size() < 12)
                                watch.computeIfAbsent(z.getScoreboardName(), ignored -> new StallWatch(age, other));
                            var tgt = z.level().getEntity(u.targeting.current());
                            SoldierGameTests.log("BRAWL STALL %s t=%d %s army=%s target=%s dist=%.1f blocking=%s using=%s main=%s off=%s hp=%.1f primary=%s", key, age, z.getScoreboardName(),
                                    LeaderArmy.ofUnit(u).faction, tgt == null ? "-" : tgt.getName().getString(), x.distanceTo(y), z.isBlocking(), z.isUsingItem(),
                                    net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(z.getMainHandItem().getItem()).getPath(),
                                    net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(z.getOffhandItem().getItem()).getPath(),
                                    z.getHealth() + z.getAbsorptionAmount(), BrainProbe.of(u).primarySkill());
                        }
                    }
                    pairSince.keySet().retainAll(seen);
                }
                if (age % 20 == 0) {
                    int alive = 0;
                    for (ServerPlayer p : server.getPlayerList().getPlayers())
                        if (p.isAlive() && p.level() == ctx.getLevel() && (NullArmy.unitOf(p) != null || Arrays.asList(BRAWL_SOLO).contains(p.getScoreboardName()))) alive++;
                    if (lastAlive[0] >= 0 && alive < lastAlive[0]) { deaths[0] += lastAlive[0] - alive; lastDeath[0] = now; }
                    lastAlive[0] = alive;
                    if (age % 600 == 0) SoldierGameTests.log("BRAWL t=%d alive=%d deaths=%d quiet=%d", age, alive, deaths[0], now - lastDeath[0]);
                }
                boolean quiet = hostile[0] && now - lastDeath[0] >= BRAWL_QUIET;
                if (quiet || age >= BRAWL_CAP) {
                    SoldierGameTests.log("BRAWL END t=%d alive=%d deaths=%d reason=%s", age, lastAlive[0], deaths[0], quiet ? "one quiet minute" : "cap");
                    swaps.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).limit(12)
                            .forEach(e -> SoldierGameTests.log("BRAWL OFFHAND %s swaps=%d blockToggles=%d", e.getKey(), e.getValue(), blocks.getOrDefault(e.getKey(), 0)));
                    SoldierGameTests.log("BRAWL WINGS total put on=%d never opened=%d", wings.values().stream().mapToInt(w -> w.on).sum(), wings.values().stream().mapToInt(w -> w.idle).sum());
                    wings.entrySet().stream().sorted((x, y) -> y.getValue().on - x.getValue().on).limit(12)
                            .forEach(e -> SoldierGameTests.log("BRAWL WINGS %s put on=%d never opened=%d", e.getKey(), e.getValue().on, e.getValue().idle));
                    for (String b : who) SoldierGameTests.log("BRAWL OFFHAND-BOSS %s swaps=%d blockToggles=%d", b, swaps.getOrDefault(b, 0), blocks.getOrDefault(b, 0));
                    blocks.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).limit(6)
                            .forEach(e -> SoldierGameTests.log("BRAWL BLOCKS %s toggles=%d swaps=%d", e.getKey(), e.getValue(), swaps.getOrDefault(e.getKey(), 0)));
                    if (track[0] != null) track[0].stop("ac_selfplay_brawl");
                    done[0] = true;
                    cleanup.run();
                    SoldierGameTests.finish(ctx);
                }
            } catch (RuntimeException failed) {
                done[0] = true;
                if (track[0] != null) track[0].stop("ac_selfplay_brawl");
                cleanup.run();
                throw failed;
            }
        });
    }

    private static void run(GameTestHelper ctx, String[] participants, String[] armies, String scene, boolean wemmbu) {
        SoldierGameTests.reset(ctx, 11280);
        MinecraftServer server = ctx.getLevel().getServer();
        BossSummons.removeAll(server);
        for (String who : participants) io.github.noncontextual.playerecho.army.SoloBots.kill(server, who);
        io.github.noncontextual.playerecho.boss.BossSummons.remove("jamatop", server);
        for (int x = 0; x < SIZE; x++) for (int z = 0; z < SIZE; z++) {
            ctx.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            for (int y = 1; y <= 12; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.AIR);
        }
        boolean sections = Boolean.getBoolean("playerecho.perfSections");
        boolean[] summoned = new boolean[participants.length], hostile = {false}, done = {false};
        long[] begin = {-1};
        UnitTracker[] track = {null};
        int[] alive = new int[MEASURE / WIN], deployed = new int[MEASURE / WIN], total = new int[MEASURE / WIN], bosses = new int[MEASURE / WIN];
        ctx.failIfEver(() -> {
            if (done[0]) return;
            try {
                if (begin[0] < 0) {
                    int ok = 0;
                    for (int i = 0; i < participants.length; i++) {
                        if (!summoned[i]) {
                            double a = i * Math.PI * 2 / participants.length;
                            Vec3 at = ctx.absoluteVec(new Vec3(SIZE / 2.0 + Math.cos(a) * RING, 1, SIZE / 2.0 + Math.sin(a) * RING));
                            float yaw = (float) Math.toDegrees(Math.atan2(Math.cos(a), -Math.sin(a)));
                            var src = server.createCommandSourceStack().withLevel(ctx.getLevel()).withPosition(at).withRotation(new Vec2(0, yaw));
                            var r = CommandGameTests.run(src, String.format(Locale.ROOT, "pecho summon %s at %.1f %.1f %.1f", participants[i], at.x, at.y, at.z));
                            summoned[i] = r.result() == 1;
                            if (summoned[i] || ctx.getTick() % 100 == 0) SoldierGameTests.log("BOSS-MELEE summon %s: %s", participants[i], r.out().strings());
                        }
                        if (summoned[i]) ok++;
                    }
                    ctx.assertTrue(ctx.getTick() < 400, "templates summoned: " + Arrays.toString(summoned));
                    if (ok < participants.length) return;
                    begin[0] = ctx.getTick();
                    if (sections) { Prof.PROF.clear(); Prof.profile = true; }
                    // ANOMALY1128
                    if (UnitTracker.wanted()) track[0] = UnitTracker.start(ctx, null, 20, Set.of(participants));
                    RUN.put(server, new long[][]{new long[MEASURE], new long[MEASURE], new long[MEASURE], new long[1]});
                    return;
                }
                long age = ctx.getTick() - begin[0];
                if (!hostile[0] && age >= 40) {
                    hostile[0] = true;
                    for (String a : armies) {
                        LeaderArmy army = LeaderArmy.of(a);
                        for (String b : armies) if (!a.equals(b)) Hostility.set(army, Hostility.Kind.ARMY, b, Hostility.Level.ENEMY, null);
                        if (wemmbu) Hostility.set(army, Hostility.Kind.PLAYER, UUIDUtil.createOfflinePlayerUUID("Wemmbu").toString(), Hostility.Level.ENEMY, "Wemmbu");
                    }
                }
                if (age % WIN == WIN - 1 && age < MEASURE) {
                    int w = (int) (age / WIN);
                    for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                        BotUnit u = NullArmy.unitOf(p);
                        if (u == null && !"Wemmbu".equals(p.getScoreboardName())) continue;
                        if (Arrays.asList(participants).contains(p.getScoreboardName()) && p.isAlive()) bosses[w]++;
                        if (p.level() == ctx.getLevel() && p.isAlive()) alive[w]++;
                        if (u != null && !u.command.held() && p.level() == ctx.getLevel() && p.isAlive()) deployed[w]++;
                    }
                    total[w] = NullArmy.units().size();
                }
                long[][] r = RUN.get(server);
                if (r == null || r[3][0] < MEASURE) return;
                Prof.profile = false;
                RUN.remove(server);
                report(ctx, r, alive, deployed, total, bosses, sections);
                if (track[0] != null) track[0].stop(scene);
                done[0] = true;
                cleanup(server, armies, wemmbu);
                SoldierGameTests.finish(ctx);
            } catch (RuntimeException failed) {
                done[0] = true;
                RUN.remove(server);
                Prof.profile = false;
                if (track[0] != null) track[0].stop(scene);
                cleanup(server, armies, wemmbu);
                throw failed;
            }
        });
    }

    private static void cleanup(MinecraftServer server, String[] armies, boolean wemmbu) {
        for (String a : armies) {
            LeaderArmy army = LeaderArmy.of(a);
            for (String b : armies) if (!a.equals(b)) Hostility.set(army, Hostility.Kind.ARMY, b, Hostility.Level.NEUTRAL, null);
            if (wemmbu) Hostility.set(army, Hostility.Kind.PLAYER, UUIDUtil.createOfflinePlayerUUID("Wemmbu").toString(), Hostility.Level.NEUTRAL, null);
        }
        BossSummons.removeAll(server);
    }

    private static double pct(long[] sorted, double q) {
        return sorted[Math.min(sorted.length - 1, (int) (sorted.length * q))] / 1e6;
    }

    private static double mean(long[] a, int from, int to) {
        long s = 0;
        for (int i = from; i < to; i++) s += Math.max(0, a[i]);
        return s / 1e6 / (to - from);
    }

    private static void report(GameTestHelper ctx, long[][] r, int[] alive, int[] deployed, int[] total, int[] bosses, boolean sections) {
        List<String> out = new ArrayList<>();
        String label = System.getProperty("playerecho.perfLabel", "run");
        out.add(String.format(Locale.ROOT, "# BOSS-MELEE %s salt=%d tickProf=%s sections=%s", label, SoldierGameTests.SEED_SALT, TickProf.on, sections));
        out.add("win  srv_p50  srv_p95  srv_max  brain_ms  ent_soldier_ms  alive  deployed  units  bosses");
        for (int w = 0; w < MEASURE / WIN; w++) {
            long[] t = Arrays.copyOfRange(r[0], w * WIN, (w + 1) * WIN);
            Arrays.sort(t);
            out.add(String.format(Locale.ROOT, "%3d  %7.2f  %7.2f  %7.2f  %8.2f  %14.2f  %5d  %8d  %5d  %6d", w, pct(t, .5), pct(t, .95), t[WIN - 1] / 1e6,
                    mean(r[1], w * WIN, (w + 1) * WIN), r[2][0] < 0 ? -1 : mean(r[2], w * WIN, (w + 1) * WIN), alive[w], deployed[w], total[w], bosses[w]));
        }
        long[] all = r[0].clone();
        Arrays.sort(all);
        int over50 = 0;
        for (long v : all) if (v > 50_000_000L) over50++;
        int maxAlive = Arrays.stream(alive).max().orElse(0), maxDep = Arrays.stream(deployed).max().orElse(0);
        out.add(String.format(Locale.ROOT, "TOTAL srv_mean=%.2f p50=%.2f p95=%.2f p99=%.2f max=%.2f over50=%d/%d brain_mean=%.2f ent_soldier_mean=%.2f alive_max=%d deployed_max=%d alive_end=%d units_end=%d",
                mean(r[0], 0, MEASURE), pct(all, .5), pct(all, .95), pct(all, .99), all[MEASURE - 1] / 1e6, over50, MEASURE, mean(r[1], 0, MEASURE),
                r[2][0] < 0 ? -1 : mean(r[2], 0, MEASURE), maxAlive, maxDep, alive[alive.length - 1], total[total.length - 1]));
        out.add(String.format(Locale.ROOT, "LATE(w8-23) srv_mean=%.2f brain_mean=%.2f ent_soldier_mean=%.2f", mean(r[0], 800, MEASURE), mean(r[1], 800, MEASURE),
                r[2][0] < 0 ? -1 : mean(r[2], 800, MEASURE)));
        if (sections) {
            List<Map.Entry<String, long[]>> rows = new ArrayList<>(Prof.PROF.entrySet());
            rows.sort((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
            for (var e : rows.subList(0, Math.min(30, rows.size())))
                out.add(String.format(Locale.ROOT, "SECTION %s %.3f ms/tick %d calls", e.getKey(), e.getValue()[0] / 1e6 / MEASURE, e.getValue()[1]));
        }
        for (String line : out) SoldierGameTests.log("BOSS-MELEE %s", line);
        try {
            Path dir = Path.of(System.getProperty("playerecho.perfOut", "build/perf/boss_melee"));
            Files.createDirectories(dir);
            Files.write(dir.resolve(label + "_s" + SoldierGameTests.SEED_SALT + (sections ? "_sec" : "") + ".txt"), out, StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            SoldierGameTests.log("BOSS-MELEE write failed: %s", e);
        }
    }
}
