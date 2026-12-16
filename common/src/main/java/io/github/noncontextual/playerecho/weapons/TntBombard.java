package io.github.noncontextual.playerecho.weapons;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;

import io.github.noncontextual.playerecho.platform.CommandResult;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.world.MsptGuard;
import io.github.noncontextual.playerecho.platform.Hooks;
import io.github.noncontextual.playerecho.brain.core.Rng;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.vehicle.minecart.MinecartTNT;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.EntityBasedExplosionDamageCalculator;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * TNT 矿车轰炸（design/tnt_minecart.md §2，NULL 首领技能）：按波次从当前这一圈地狱门里够高的门的出兵点喷出原版 TNT 矿车，带朝目标的水平初速度。
 * 不点燃，只靠原版摔落（≥ 3 格）引爆，落差越大威力越大（作者 11-12 第二次裁决，design §2.0）；够高 = 推算落差 ≥ 4 格。
 * 爆炸、伤害（不分敌我，题 1）全部原版；地形破坏开关关着时只把爆炸来源 TNT → NONE（原版 NONE = DestructionType.KEEP，TntMinecartEntityMixin）。
 * 不消耗物资；冷却 = 结束那一 tick + 200（题 3）；只用当前这一圈门（题 4）。每名首领同一时间只有一次轰炸。停住 100 tick 没炸的哑弹悄悄移除
 */
public final class TntBombard {
    private TntBombard() {}

    public static final String TAG = "playerecho.tnt";
    /** 还在动却一直没炸的（卡在没加载的区块、tntExplodes 关着）这么多 tick 后清掉 */
    static final int MAX_FLIGHT_TICKS = 600;
    /** 推算落点时最多往前推这么多 tick（落差约 120 格） */
    static final int PROBE_TICKS = 160;

    /** 一座门这一次的推算：出射点、落点、落差（出射点到落点方块顶面）、落点是不是液体、能不能轰炸（落差 ≥ 4、不掉出世界） */
    public record Probe(int gate, Vec3 from, Vec3 landing, double drop, boolean fluid, boolean capable) {}

    /** 这一圈门这一次的推算：每座门一条（喷口被挡的不在里面） */
    public record Survey(int open, List<Probe> probes) {
        public List<Integer> capable() {
            List<Integer> out = new ArrayList<>();
            for (Probe p : probes) if (p.capable()) out.add(p.gate());
            return out;
        }

        /** 页上那一行「落差 a–b 格 → 威力 4.0–y」；没有够高的门为 null */
        public String dropLine() {
            String v = dropValue();
            return v == null ? null : "落差 " + v;
        }

        /** dropLine 的值（格的键值段「落差：…」）；没有够高的门为 null */
        public String dropValue() {
            double lo = Double.MAX_VALUE, hi = 0;
            for (Probe p : probes) if (p.capable()) { lo = Math.min(lo, p.drop()); hi = Math.max(hi, p.drop()); }
            return hi == 0 ? null : TntPlan.dropValue(lo, hi);
        }

        /** 够高的门里过半落点是液体（design §2.0 第 7 条） */
        public boolean mostlyFluid() {
            int n = 0, wet = 0;
            for (Probe p : probes) if (p.capable()) { n++; if (p.fluid()) wet++; }
            return n > 0 && wet * 2 > n;
        }
    }

    public static final String ALL_DESTROYED = "门都被破坏了：重新开门";
    public static final String NO_HIGH_GATE = "没有够高的门：要悬空的门（离地 ≥ 4 格）——开门时放置选悬空 / 混合，层数加高";
    public static final String FLUID_HINT = "落点多是水 / 岩浆：落进液体不摔、不炸";

    /** 一次爆炸：位置与原版算出的威力 */
    public record Impact(Vec3 pos, float power) {}

    public interface Gates {
        public ServerLevel world();
        String targetName();
        String eraRefusal();
        public boolean finished();
        boolean closing();
        boolean paused();
        int gateCount();
        int intactCount();
        boolean intact(int gate);
        Vec3 target(MinecraftServer server);
        Vec3 nozzle(int gate, Vec3 target);
        boolean shields(BlockPos pos);
    }

    /** 一次轰炸（测试与日志读） */
    public static final class Run {
        public final UUID leader;
        public final String leaderName;
        public final Gates job;
        public final ServerLevel world;
        public final TntPlan.Settings settings;
        public final TntPlan.Plan plan;
        public final TntPlan.Schedule schedule;
        public final Survey survey;
        public final int startTick;
        final Rng rng;
        /** 已推进的 tick 数（阵营暂停期间不变） */
        public int t;
        /** duds = 停住没炸、移除的；expired = 动了太久没炸、移除的；lost = 没炸就不见了（掉出世界、换了维度、所在区块卸载） */
        public int endTick = -1, spawned, skipped, expired, lost, duds, maxLive;
        /** 轮到时那座门已被破坏、跳过的辆数 */
        public int brokenSkips;
        /** 避友（tnt_friendly_avoid_1210 §2）：推迟过的车次（每辆每 tick 记一次）、等满作废的辆数、瞄点挪开目标的辆数 */
        public int holdTicks, dropped, shifted;
        /** 取单位的半径（目标周围）：最远射程 + 最大挪点 + 最大威力的伤害半径 + 余量 */
        final double bodyRange;
        public String stopped;
        boolean logged;
        public final List<Shot> shots = new ArrayList<>();
        public final List<Impact> impacts = new ArrayList<>();

        Run(ServerPlayer leader, Gates job, TntPlan.Settings settings, Survey survey, int startTick, long seed) {
            this.leader = leader.getUUID();
            this.leaderName = leader.getName().getString();
            this.job = job;
            this.world = job.world();
            this.settings = settings;
            this.survey = survey;
            List<Integer> capable = survey.capable();
            this.plan = TntPlan.plan(settings, capable.size());
            this.startTick = startTick;
            this.rng = Rng.seeded(seed);
            this.schedule = new TntPlan.Schedule(plan, capable, rng);
            double drop = 0;
            for (Probe p : survey.probes()) if (p.capable()) drop = Math.max(drop, p.drop());
            this.bodyRange = TntPlan.AXIS_CAP / (1 - TntPlan.AIR_DRAG) + BombardAim.MAX_SHIFT + 2 * TntPlan.maxPower(drop) + 4;
        }

        public boolean finished() {
            return endTick >= 0;
        }

        /** 本次喷出的矿车还在的数量 */
        public int live() {
            int n = 0;
            for (Flight f : FLIGHTS.values()) if (f.run == this) n++;
            return n;
        }
    }

    /** 喷出的一辆：第几波、哪座门、出射点、初速度（水平）、目标点、喷出后的引信（−1 = 没点燃） */
    public record Shot(int wave, int gate, Vec3 from, Vec3 velocity, Vec3 target, UUID cart, int fuse) {}

    private static final class Flight {
        final Run run;
        final int born;
        Vec3 last;
        int still;

        Flight(Run run, int born, Vec3 at) {
            this.run = run;
            this.born = born;
            this.last = at;
        }
    }

    private static final Map<UUID, Flight> FLIGHTS = new HashMap<>();
    /**
     * 这一 tick 已爆过的矿车 → 它的轰炸：原版 TntMinecartEntity.tick 在 super.tick（落地爆）之后不看 isRemoved，同一 tick 还会按水平碰撞再爆一次
     * （javap tick @72 / @104 两处 explode），第二次爆也要护住本圈门（11-12 GameTest：只看在飞表时 2 层 8 座里 2–3 座被第二次爆炸熄掉）；每 tick 开头清空
     */
    private static final Map<UUID, Run> EXPLODED = new HashMap<>();
    /** 首领 UUID → 冷却结束的服务器 tick（不落盘：重启后没有冷却） */
    private static final Map<UUID, Integer> READY_AT = new HashMap<>();
    /** 首领 UUID → 进行中的 / 最近一次轰炸 */
    private static final Map<UUID, Run> ACTIVE = new HashMap<>(), LAST = new HashMap<>();

    /** 首领 → 给一名玩家分友（−1）/ 敌（+1）/ 中立（0）；启动层注入（weapons 不依赖 army，tnt_friendly_avoid_1210 §2） */
    private static Function<ServerPlayer, ToIntFunction<ServerPlayer>> sides = leader -> p -> p == leader ? -1 : 0;

    public static void register(Predicate<ServerPlayer> hasCommandArmy, BiConsumer<ServerPlayer, String> notice,
                                Function<ServerPlayer, ToIntFunction<ServerPlayer>> sideOf) {
        sides = sideOf;
        Hooks.TICK_END.register(server -> tick(server, hasCommandArmy, notice));
        // 服务器停止时进行中的轰炸直接丢掉（不落盘、不续）；在飞的矿车清掉，免得重开后留在世界里
    }

    /** 这一批门还有轰炸在喷（自动批次喷完关门用） */
    public static boolean busy(Gates job) {
        for (Run r : ACTIVE.values()) if (r.job == job) return true;
        return false;
    }

    public static boolean running(ServerPlayer leader) {
        return ACTIVE.containsKey(leader.getUUID());
    }

    public static Run last(UUID leader) {
        return LAST.get(leader);
    }

    /** 防爆（design/blast_defence.md §5）：本军知道的轰炸区。world 里以 centre 为目标、落点散布 scatter 格、最大威力 power；firing = 还在喷 */
    public record DangerZone(ServerLevel world, Vec3 centre, double scatter, double power, boolean firing) {}

    /**
     * 防爆的只读入口：首领 leader 的轰炸在进行中、或结束后还有矿车在飞时的危险区，否则 null。散布 = 各能轰炸的门推算落点到目标的水平距离
     * + 门到目标水平距离 × sin(散布角)；最大威力按最大落差（TntPlan.maxPower）。不改任何状态
     */
    public static DangerZone dangerZone(UUID leader, MinecraftServer server) {
        Run r = ACTIVE.get(leader);
        if (r == null) {
            r = LAST.get(leader);
            if (r == null || r.live() == 0) return null;
        }
        Vec3 target = r.job.target(server);
        double scatter = 0, drop = 0, sin = Math.sin(Math.toRadians(r.settings.spread));
        for (Probe p : r.survey.probes()) {
            if (!p.capable() || p.landing() == null) continue;
            double gate = Math.hypot(p.from().x - target.x, p.from().z - target.z);
            scatter = Math.max(scatter, Math.hypot(p.landing().x - target.x, p.landing().z - target.z) + gate * sin + BombardAim.MAX_SHIFT);
            drop = Math.max(drop, p.drop());
        }
        return new DangerZone(r.world, target, scatter, TntPlan.maxPower(drop), !r.finished());
    }

    /** 冷却还剩几 tick（0 = 可以用） */
    public static int cooldownLeft(ServerPlayer leader) {
        Integer at = READY_AT.get(leader.getUUID());
        return at == null ? 0 : Math.max(0, at - leader.level().getServer().getTickCount());
    }

    /**
     * 每座门推算一次（design §2.0 第 2 条）：出射点按这次的速度、朝目标（不加散布）用原版离轨运动逐 tick 往前推，碰到第一个非空气方块（含液体）算落点，
     * 落差 = 出射点高度 − 那一格顶面；落差 ≥ 4 才能轰炸。推到没加载的区块、掉出世界底 = 不能轰炸
     */
    public static Survey survey(Gates job, TntPlan.Settings s, MinecraftServer server) {
        List<Probe> out = new ArrayList<>();
        Vec3 target = job.target(server);
        for (int i = 0; i < job.gateCount(); i++) {
            // 被破坏的门不喷（design §4.3）
            if (!job.intact(i)) continue;
            Vec3 from = job.nozzle(i, target);
            if (from == null) continue;
            out.add(probe(job.world(), i, from, target, s));
        }
        return new Survey(job.gateCount(), out);
    }

    public static Probe probe(ServerLevel world, int gate, Vec3 from, Vec3 target, TntPlan.Settings s) {
        double dx = target.x - from.x, dz = target.z - from.z, dist = Math.hypot(dx, dz);
        double ux = dist < 1e-6 ? 1 : dx / dist, uz = dist < 1e-6 ? 0 : dz / dist;
        double v = s.auto() ? TntPlan.autoSpeed(dist, from.y - target.y, TntPlan.AXIS_CAP) : Math.min(s.speedValue(), TntPlan.AXIS_CAP);
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (double[] p : TntPlan.path(v, PROBE_TICKS)) {
            double x = from.x + ux * p[0], y = from.y + p[1], z = from.z + uz * p[0];
            if (y < world.getMinY()) return new Probe(gate, from, new Vec3(x, y, z), from.y - world.getMinY(), false, false);
            m.set(x, y, z);
            if (!world.hasChunkAt(m)) return new Probe(gate, from, new Vec3(x, y, z), Double.NaN, false, false);
            BlockState b = world.getBlockState(m);
            boolean fluid = !b.getFluidState().isEmpty();
            // 矿车穿得过的（空气、草、传送门方块——矿车带传送门冷却）不算落点
            if (!fluid && b.getCollisionShape(world, m).isEmpty()) continue;
            double top = m.getY() + 1;
            double drop = from.y - top;
            return new Probe(gate, from, new Vec3(x, top, z), drop, fluid, drop >= TntPlan.MIN_DROP);
        }
        return new Probe(gate, from, null, Double.NaN, false, false);
    }

    public static String missingBatch(TntPlan.Settings settings) {
        return "第 " + settings.batch + " 批地狱门未开或正在关闭：请先开这一批，或改用其他批次";
    }

    public static String blockedReason(ServerPlayer leader, Gates job, TntPlan.Settings s, String eraNo) {
        if (eraNo != null) return eraNo;
        if (job == null || job.finished() || job.closing()) return s.batch == TntPlan.BATCH_AUTO ? "先开地狱门：矿车从这一圈门里喷出" : missingBatch(s);
        if (job.gateCount() == 0) return "地狱门还没开出来：等第一座门开好";
        if (job.intactCount() == 0) return ALL_DESTROYED;
        int cd = cooldownLeft(leader);
        if (cd > 0) return "冷却中：还要 " + (cd + 19) / 20 + " 秒";
        if (survey(job, s, leader.level().getServer()).capable().isEmpty()) return NO_HIGH_GATE;
        return null;
    }

    /** 开始轰炸；回执以「TNT 矿车轰炸：」开头 */
    public static CommandResult fire(ServerPlayer leader, Gates job, Supplier<TntPlan.Settings> settings, Supplier<String> eraRefusal, long seed) {
        if (ACTIVE.containsKey(leader.getUUID())) return CommandResult.no("轰炸进行中：主面板「TNT 矿车轰炸」格左键停止");
        TntPlan.Settings s = settings.get().copy();
        s.clamp();
        String why = blockedReason(leader, job, s, eraRefusal.get());
        if (why != null) return CommandResult.no(why);
        // MSPT 保护开着时不开始新的轰炸（进行中的照常走完，同出兵，design §2.5）
        if (MsptGuard.throttled()) return CommandResult.no("服务器卡（MSPT 保护），不开始新的轰炸");
        MinecraftServer server = leader.level().getServer();
        Survey survey = survey(job, s, server);
        Run run = new Run(leader, job, s, survey, server.getTickCount(), seed);
        ACTIVE.put(run.leader, run);
        LAST.put(run.leader, run);
        step(server, run);
        int capable = survey.capable().size();
        ModLog.LOG.info("[tnt] {} bombards {} with {} (high gates {}/{}, destroyed {}, {}, seed {})", run.leaderName, job.targetName(), run.plan.summary(),
                capable, job.gateCount(), job.gateCount() - job.intactCount(), survey.dropLine(), seed);
        String part = capable < job.gateCount() ? "（够高的门 " + capable + " / " + job.gateCount() + " 座）" : "";
        return CommandResult.ok("TNT 矿车轰炸：" + run.plan.summary() + part + " → " + job.targetName());
    }

    /** 停止（面板格轰炸中左键 / 命令 stop）；已喷出的矿车照原版飞完。leader 为 null（控制台）= 停掉所有首领的轰炸 */
    public static CommandResult stop(MinecraftServer server, UUID leader) {
        List<Run> runs = new ArrayList<>();
        for (Run r : ACTIVE.values()) if (leader == null || r.leader.equals(leader)) runs.add(r);
        if (runs.isEmpty()) return CommandResult.ok("已经是 没在轰炸");
        int spawned = 0, total = 0;
        for (Run r : runs) {
            end(server, r, "已停止");
            spawned += r.spawned;
            total += r.plan.total();
        }
        return CommandResult.ok("TNT 矿车轰炸：已停止（喷出 " + spawned + " / " + total + " 辆）");
    }

    public static void disbanded(MinecraftServer server, Predicate<Gates> belongs) {
        for (Run run : List.copyOf(ACTIVE.values()))
            if (belongs.test(run.job)) end(server, run, "已停止");
    }

    private static void end(MinecraftServer server, Run r, String why) {
        r.endTick = server.getTickCount();
        r.stopped = why;
        READY_AT.put(r.leader, r.endTick + TntPlan.COOLDOWN_EXTRA);
        ACTIVE.remove(r.leader, r);
    }

    private static void tick(MinecraftServer server, Predicate<ServerPlayer> hasCommandArmy, BiConsumer<ServerPlayer, String> notice) {
        EXPLODED.clear();
        if (!FLIGHTS.isEmpty()) sweep(server);
        for (Run r : new ArrayList<>(ACTIVE.values())) {
            String stop = stopReason(server, r, hasCommandArmy);
            if (stop != null) {
                end(server, r, stop);
                notice.accept(server.getPlayerList().getPlayer(r.leader), "TNT 矿车轰炸停止：" + stop);
                continue;
            }
            // 阵营暂停（出兵暂停在半路）时轰炸也停在当前进度，继续后接着走（design §2.5）
            if (r.job.paused()) continue;
            r.t++;
            step(server, r);
        }
        // 结束且矿车都有了结果：一行收尾日志（作者看浪费了多少哑弹，design §2.0 第 6 条）
        for (Run r : LAST.values()) {
            if (r.logged || !r.finished() || r.live() > 0) continue;
            r.logged = true;
            ModLog.LOG.info("[tnt] {} done: spawned {}, exploded {}, duds {}, expired {}, lost {}, skipped {}, skipped at destroyed gates {}, gates destroyed {}/{}, friendly hold {} cart-ticks, dropped {}, shifted {}{}",
                    r.leaderName, r.spawned, r.impacts.size(), r.duds, r.expired, r.lost, r.skipped, r.brokenSkips, r.job.gateCount() - r.job.intactCount(), r.job.gateCount(),
                    r.holdTicks, r.dropped, r.shifted,
                    r.stopped == null ? "" : " (" + r.stopped + ")");
        }
    }

    private static String stopReason(MinecraftServer server, Run r, Predicate<ServerPlayer> hasCommandArmy) {
        String eraNo = r.job.eraRefusal();
        if (eraNo != null) return eraNo;
        // 关门 = 这圈门 finished（开新的一圈之前必须先关这一圈）
        if (r.job.finished()) return "这一圈门关了";
        ServerPlayer p = server.getPlayerList().getPlayer(r.leader);
        if (p == null) return "首领离线";
        if (server.getTickCount() % 20 == 0 && !hasCommandArmy.test(p)) return "首领已无可指挥的军队";
        return null;
    }

    /** 这一 tick：到点的波排进队，按同时存活上限喷（多的顺延），喷口被挡的门这一辆跳过；每辆按落点效用选瞄点或推迟（tnt_friendly_avoid_1210 §2） */
    private static void step(MinecraftServer server, Run r) {
        r.schedule.advance(r.t);
        int live = r.live();
        Vec3 target = r.job.target(server);
        List<TntPlan.Launch> take = r.schedule.take(live);
        Bodies bodies = take.isEmpty() ? null : bodies(server, r, target);
        List<TntPlan.Launch> held = new ArrayList<>();
        for (TntPlan.Launch l : take) {
            // 每一辆都查门是否完好（不只开始时查，design §4.3）
            if (!r.job.intact(l.gate())) {
                r.brokenSkips++;
                continue;
            }
            Vec3 from = r.job.nozzle(l.gate(), target);
            if (from == null) {
                r.skipped++;
                continue;
            }
            BombardAim.Choice c = BombardAim.choose(from.x, from.y, from.z, target.x, target.y, target.z, r.settings.auto(), r.settings.speedValue(),
                    r.settings.spread, bodies.xyz, bodies.side, bodies.n, r.t - l.due());
            if (!c.fire()) {
                if (c.drop()) r.dropped++;
                else {
                    r.holdTicks++;
                    held.add(l);
                }
                continue;
            }
            if (c.index() != 0) r.shifted++;
            Vec3 aim = new Vec3(c.aimX(), target.y, c.aimZ());
            double[] v = TntPlan.velocity(aim.x - from.x, aim.z - from.z, from.y - aim.y, r.settings, r.rng);
            MinecartTNT cart = new MinecartTNT(EntityType.TNT_MINECART, r.world);
            float yaw = (float) Ballistics.yawTo(v[0], v[1]);
            cart.snapTo(from.x, from.y, from.z, yaw, 0);
            cart.setDeltaMovement(v[0], 0, v[1]);
            cart.addTag(TAG);
            // 不进别的门：矿车穿过相邻门的传送门方块会被原版送去下界（Entity.tryUsePortal @0–11 有冷却时只续冷却、不传送）；同出兵的 portalGuard
            cart.setPortalCooldown(MAX_FLIGHT_TICKS + 100);
            if (!r.world.addFreshEntity(cart)) {
                r.skipped++;
                continue;
            }
            // 不点燃（作者 11-12 第二次裁决）：只靠摔落引爆
            FLIGHTS.put(cart.getUUID(), new Flight(r, server.getTickCount(), from));
            r.shots.add(new Shot(l.wave(), l.gate(), from, new Vec3(v[0], 0, v[1]), aim, cart.getUUID(), cart.getFuse()));
            r.spawned++;
        }
        if (!held.isEmpty()) r.schedule.hold(held);
        r.maxLive = Math.max(r.maxLive, r.live());
        if (r.schedule.done()) end(server, r, null);
    }

    /** 目标周围的单位（本 tick 的 PlayerIndex 列网格），按首领分友 / 敌 / 中立；每次轰炸每 tick 一次 */
    private record Bodies(double[] xyz, int[] side, int n) {}

    private static Bodies bodies(MinecraftServer server, Run r, Vec3 target) {
        ServerPlayer leader = server.getPlayerList().getPlayer(r.leader);
        if (leader == null) return new Bodies(new double[0], new int[0], 0);
        ToIntFunction<ServerPlayer> side = sides.apply(leader);
        List<ServerPlayer> near = new ArrayList<>();
        io.github.noncontextual.playerecho.brain.perception.PlayerIndex.query(r.world, target.x, target.y, target.z, r.bodyRange, e -> {
            if (e instanceof ServerPlayer p) near.add(p);
        });
        double[] xyz = new double[near.size() * 3];
        int[] sd = new int[near.size()];
        int n = 0;
        for (ServerPlayer p : near) {
            int k = side.applyAsInt(p);
            if (k == 0) continue;
            xyz[3 * n] = p.getX();
            xyz[3 * n + 1] = p.getY();
            xyz[3 * n + 2] = p.getZ();
            sd[n++] = k;
        }
        return new Bodies(xyz, sd, n);
    }

    /** 清掉已经没了的、停住的哑弹（不炸）、动了太久的 */
    private static void sweep(MinecraftServer server) {
        int now = server.getTickCount();
        for (Iterator<Map.Entry<UUID, Flight>> it = FLIGHTS.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            Flight f = e.getValue();
            Entity cart = f.run.world.getEntity(e.getKey());
            if (cart == null || cart.isRemoved()) {
                f.run.lost++;
                it.remove();
                continue;
            }
            Vec3 at = cart.position();
            f.still = at.distanceToSqr(f.last) < 1e-4 ? f.still + 1 : 0;
            f.last = at;
            if (f.still >= TntPlan.DUD_TICKS) {
                cart.discard();
                f.run.duds++;
                it.remove();
            } else if (now - f.born > MAX_FLIGHT_TICKS) {
                cart.discard();
                f.run.expired++;
                it.remove();
            }
        }
    }

    public static boolean isOurs(Entity e) {
        return e instanceof MinecartTNT && e.getTags().contains(TAG);
    }

    /**
     * TntMinecartEntityMixin：原版爆炸之前，换爆炸行为（design/tnt_minecart.md §4.4 B，AI 助手代定 11-12）：本圈轰炸的矿车不破坏本圈门的门方块、框、平台，
     * 其余照原版（伤实体、击退、别的方块按地形破坏开关）。别人的爆炸、玩家、活塞照样能拆门
     */
    static ExplosionDamageCalculator shield(MinecartTNT cart, ExplosionDamageCalculator vanilla) {
        if (!isOurs(cart)) return vanilla;
        Flight f = FLIGHTS.get(cart.getUUID());
        Run r = f != null ? f.run : EXPLODED.get(cart.getUUID());
        if (r == null || r.job.finished()) return vanilla;
        return new RingShield(vanilla != null ? vanilla : new EntityBasedExplosionDamageCalculator(cart), r.job);
    }

    /** 原版行为套一层：只在 canDestroyBlock 上对本圈门的格子说不 */
    private static final class RingShield extends ExplosionDamageCalculator {
        private final ExplosionDamageCalculator inner;
        private final Gates job;

        RingShield(ExplosionDamageCalculator inner, Gates job) {
            this.inner = inner;
            this.job = job;
        }

        @Override
        public java.util.Optional<Float> getBlockExplosionResistance(Explosion e, BlockGetter w, BlockPos pos, BlockState state, FluidState fluid) {
            return inner.getBlockExplosionResistance(e, w, pos, state, fluid);
        }

        @Override
        public boolean shouldBlockExplode(Explosion e, BlockGetter w, BlockPos pos, BlockState state, float power) {
            return !job.shields(pos) && inner.shouldBlockExplode(e, w, pos, state, power);
        }

        @Override
        public boolean shouldDamageEntity(Explosion e, Entity entity) {
            return inner.shouldDamageEntity(e, entity);
        }

        @Override
        public float getKnockbackMultiplier(Entity entity) {
            return inner.getKnockbackMultiplier(entity);
        }

        @Override
        public float getEntityDamageAmount(Explosion e, Entity entity, float amount) {
            return inner.getEntityDamageAmount(e, entity, amount);
        }
    }

    /** TntMinecartEntityMixin：原版爆炸之前。记爆点与威力；地形破坏关着时来源 TNT → NONE（只伤实体不炸方块） */
    static Level.ExplosionInteraction explode(MinecartTNT cart, float power, Level.ExplosionInteraction vanilla) {
        if (!isOurs(cart)) return vanilla;
        Flight f = FLIGHTS.remove(cart.getUUID());
        if (f != null) {
            f.run.impacts.add(new Impact(cart.position(), power));
            EXPLODED.put(cart.getUUID(), f.run);
        }
        // 爆炸时只读 dev 全局值；旧存档矿车的 tnt_keep 标签也不再覆盖。
        return ExplosionRules.tntType(vanilla);
    }

    /** 面板说明里的进度 */
    public static String progress(ServerPlayer leader) {
        Run r = ACTIVE.get(leader.getUUID());
        return r == null ? "" : "第 " + Math.min(r.schedule.wavesDue, r.plan.waves()) + " / " + r.plan.waves() + " 波，已喷 " + r.spawned + " / " + r.plan.total() + " 辆";
    }

    /** 测试用：清冷却与记录 */
    public static void resetForTests(UUID leader) {
        READY_AT.remove(leader);
        ACTIVE.remove(leader);
        LAST.remove(leader);
    }

    /** 停服前（STOPPING），RuntimeState 按登记顺序调（AG1128 R6 S-T1） */
    public static void runtimeStopping(net.minecraft.server.MinecraftServer server) {
        for (Map.Entry<UUID, Flight> e : FLIGHTS.entrySet()) {
            Entity cart = e.getValue().run.world.getEntity(e.getKey());
            if (cart != null) cart.discard();
        }
        FLIGHTS.clear();
        READY_AT.clear();
        ACTIVE.clear();
        EXPLODED.clear();
        LAST.clear();
    }
}
