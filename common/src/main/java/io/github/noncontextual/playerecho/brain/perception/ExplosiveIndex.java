package io.github.noncontextual.playerecho.brain.perception;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.Blast;
import io.github.noncontextual.playerecho.brain.core.Notice;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.MtGuard;
import io.github.noncontextual.playerecho.brain.mt.ChunkView;
import io.github.noncontextual.playerecho.brain.mt.Mt;
import io.github.noncontextual.playerecho.brain.mt.MtAbort;
import io.github.noncontextual.playerecho.brain.mt.MtWorld;
import io.github.noncontextual.playerecho.mixin.CreeperEntityAccessor;
import io.github.noncontextual.playerecho.mixin.FireballEntityAccessor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.entity.projectile.hurtingprojectile.LargeFireball;
import net.minecraft.world.entity.projectile.hurtingprojectile.WitherSkull;
import net.minecraft.world.entity.vehicle.minecart.MinecartTNT;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.HitResult;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import io.github.noncontextual.playerecho.brain.core.Prof;

/**
 * 防爆的共享索引（design/blast_defence.md §7）：每个世界记下「可能是爆炸物」的实体（载入 / 卸载事件，按实体 id 排序），每 tick 第一次被查时刷新一遍，
 * 只收此刻正在危险的（点燃的 TNT、在掉或点燃的 TNT 矿车、膨胀的苦力怕、末影水晶、飞行的凋灵之首 / 恶魂火球、带星的弩射烟花、生成中的凋灵），
 * 每个记最近 FRAMES 帧（位置、速度、宿主推的爆心与剩余 tick、威力）。兵按自己的视图延迟读帧（{@link #perceive}）。危险表为空时每兵零开销。
 * 只在服务端线程读写（兵的暴露度回调可在 BrainWorker 上射线，走 MtWorld）。
 */
public final class ExplosiveIndex {
    private ExplosiveIndex() {}

    public static final boolean enabled = true;

    static final int FRAMES = 8;
    /** 视线每几 tick 重查（同目标的 LOS_PERIOD） */
    static final int LOS_PERIOD = 4;
    /** 矿车 / 飞行物往前推多少 tick */
    static final int SIM_TICKS = 160;
    /** 飞行物沿速度射线最远推多少格 */
    static final double RAY_RANGE = 64;

    /** 一帧：脚、速度、爆心、剩余 tick（−1 没有时钟）、威力、星数 */
    record Frame(long tick, double x, double y, double z, double vx, double vy, double vz, double cx, double cy, double cz, int ticks, double power, int stars) {}

    static final class Track {
        final Entity e;
        final Blast.Kind kind;
        final Frame[] frames = new Frame[FRAMES];
        int n;
        long last = Long.MIN_VALUE;
        /** 本 tick 最新帧与对应感知半径平方（ensure 里算一次，perceive 直接读） */
        Frame cur;
        double rangeSq;
        net.minecraft.world.phys.Vec3 center;
        long rayTick = Long.MIN_VALUE;

        Track(Entity e, Blast.Kind kind) {
            this.e = e;
            this.kind = kind;
        }

        void add(Frame f) {
            frames[(int) Math.floorMod(f.tick, (long) FRAMES)] = f;
            n = Math.min(FRAMES, n + 1);
            last = f.tick;
            cur = f;
            center = e.getBoundingBox().getCenter();
            double r = range(kind, f.power);
            rangeSq = r * r;
        }

        /** tick 那一帧；没有（还没记到、太旧）为 null */
        Frame at(long tick) {
            Frame f = frames[(int) Math.floorMod(tick, (long) FRAMES)];
            return f != null && f.tick == tick ? f : null;
        }

        Frame latest() {
            return at(last);
        }
    }

    static final class WorldIdx {
        /** 候选（可能是爆炸物的实体），按 id */
        final TreeMap<Integer, Entity> candidates = new TreeMap<>();
        final TreeMap<Integer, Track> tracks = new TreeMap<>();
        /** 本 tick 的危险表（按 id）与含感知半径的水平包围盒（O(1) 粗剔除） */
        final List<Track> live = new ArrayList<>();
        /** 本 tick 停着、没点燃的 TNT 矿车（同一次候选遍历顺带收，tnt_friendly_avoid_1210 §4） */
        final List<Entity> dormant = new ArrayList<>();
        double minX, maxX, minZ, maxZ;
        long builtTick = Long.MIN_VALUE;
        /** live 第 i 条的近表判据量连排（i × NEAR_STRIDE 起：本体 x y z、爆心 x y z、感知半径平方），perceive 顺序读，不逐条追 Track → Frame */
        double[] nearKeys = new double[NEAR_STRIDE * 64];
    }

    static final int NEAR_STRIDE = 7;

    private static void packNear(WorldIdx x) {
        int n = x.live.size();
        double[] k = x.nearKeys;
        if (k.length < n * NEAR_STRIDE) x.nearKeys = k = new double[Math.max(n, k.length / NEAR_STRIDE * 2) * NEAR_STRIDE];
        for (int i = 0, b = 0; i < n; i++, b += NEAR_STRIDE) {
            Track t = x.live.get(i);
            Frame f = t.cur;
            k[b] = f.x; k[b + 1] = f.y; k[b + 2] = f.z;
            k[b + 3] = f.cx; k[b + 4] = f.cy; k[b + 5] = f.cz;
            k[b + 6] = t.rangeSq;
        }
    }

    /** 键 = 世界对象，只按键取、关服时整个清，不遍历 */
    private static final Map<ServerLevel, WorldIdx> WORLDS = new IdentityHashMap<>();

    /** 宿主的实体载入事件（PlayerEcho 注册）；鞘翅加速烟花（非斜射或无烟花星）不入候选表 */
    public static void loaded(Entity e, ServerLevel w) {
        if (!candidate(e)) return;
        if (e instanceof FireworkRocketEntity r) {
            if (!r.isShotAtAngle()) return;
            var fw = r.getItem().get(DataComponents.FIREWORKS);
            if (fw == null || fw.explosions().isEmpty()) return;
        }
        WORLDS.computeIfAbsent(w, k -> new WorldIdx()).candidates.put(e.getId(), e);
    }

    /** 宿主的实体卸载事件 */
    public static void unloaded(Entity e, ServerLevel w) {
        WorldIdx x = WORLDS.get(w);
        if (x != null && x.candidates.remove(e.getId(), e)) x.tracks.remove(e.getId());
    }

    /** 停服（宿主的 STOPPING 事件） */
    public static void clear() {
        WORLDS.clear();
    }

    static boolean candidate(Entity e) {
        return e instanceof PrimedTnt || e instanceof MinecartTNT || e instanceof Creeper || e instanceof EndCrystal
                || e instanceof WitherSkull || e instanceof LargeFireball || e instanceof FireworkRocketEntity || e instanceof WitherBoss;
    }

    /** 本 tick 的危险表；空表 = 全服这一世界此刻没有危险爆炸物 */
    static List<Track> live(ServerLevel w) {
        WorldIdx x = WORLDS.get(w);
        if (x == null) return List.of();
        ensure(x, w);
        return x.live;
    }

    /** 危险表里有爆炸物的爆心或本体在 (x, y, z) 的 2P + 4 格内（注意力档 T0:blast，只多算不少算） */
    public static boolean near(ServerLevel w, double x, double y, double z) {
        for (Track t : live(w)) {
            Frame f = t.latest();
            if (f == null) continue;
            double r = range(t.kind, f.power);
            if (sq(f.x - x, f.y - y, f.z - z) <= r * r || sq(f.cx - x, f.cy - y, f.cz - z) <= r * r) return true;
        }
        return false;
    }

    /** 收进兵视图的距离：伤害半径 + 4（飞行 / 下落的含点燃 TNT 按至少 24：高空落下的核弹 TNT 会砸过来） */
    static double range(Blast.Kind k, double power) {
        double r = Blast.radius(power) + 4;
        return switch (k) {
            case TNT, TNT_CART, WITHER_SKULL, FIREBALL, FIREWORK -> Math.max(24, r);
            default -> r;
        };
    }

    private static void ensure(WorldIdx x, ServerLevel w) {
        long now = w.getServer().getTickCount();
        if (x.builtTick == now) return;
        x.builtTick = now;
        long t0 = Prof.t0();
        x.live.clear();
        x.dormant.clear();
        double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        for (Iterator<Map.Entry<Integer, Entity>> it = x.candidates.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<Integer, Entity> en = it.next();
            Entity e = en.getValue();
            if (e.isRemoved() || !WorldScope.same(e, w)) {
                it.remove();
                x.tracks.remove(en.getKey());
                continue;
            }
            Blast.Kind k = kind(e);
            Track t = x.tracks.get(en.getKey());
            Frame f = k == null ? null : frame(e, k, w, now, t);
            if (f == null) {
                x.tracks.remove(en.getKey());
                if (e instanceof MinecartTNT c && !c.isPrimed() && c.onGround() && !c.isPassenger() && !c.isInWaterOrRain()) x.dormant.add(e);
                continue;
            }
            if (t == null) {
                x.tracks.put(en.getKey(), t = new Track(e, k));
                t.rayTick = now;
            }
            t.add(f);
            x.live.add(t);
            double r = range(k, f.power);
            minX = Math.min(minX, Math.min(f.x, f.cx) - r);
            maxX = Math.max(maxX, Math.max(f.x, f.cx) + r);
            minZ = Math.min(minZ, Math.min(f.z, f.cz) - r);
            maxZ = Math.max(maxZ, Math.max(f.z, f.cz) + r);
        }
        x.minX = minX; x.maxX = maxX; x.minZ = minZ; x.maxZ = maxZ;
        packNear(x);
        if (Prof.profile) Prof.count("blast:live", x.live.size());
        Prof.lap("blast:index", t0);
    }

    private static Blast.Kind kind(Entity e) {
        if (e instanceof PrimedTnt) return Blast.Kind.TNT;
        if (e instanceof MinecartTNT) return Blast.Kind.TNT_CART;
        if (e instanceof Creeper) return Blast.Kind.CREEPER;
        if (e instanceof EndCrystal) return Blast.Kind.CRYSTAL;
        if (e instanceof WitherSkull) return Blast.Kind.WITHER_SKULL;
        if (e instanceof LargeFireball) return Blast.Kind.FIREBALL;
        if (e instanceof FireworkRocketEntity) return Blast.Kind.FIREWORK;
        if (e instanceof WitherBoss) return Blast.Kind.WITHER_SPAWN;
        return null;
    }

    /** 此刻危险时的一帧；不危险（没点燃且在地上的矿车、没膨胀的苦力怕、不带星的烟花、生成完的凋灵、会落空的矿车）为 null */
    static Frame frame(Entity e, Blast.Kind k, ServerLevel w, long now, Track prev) {
        double x = e.getX(), y = e.getY(), z = e.getZ();
        double vx = x - e.xo, vy = y - e.yo, vz = z - e.zo;
        switch (k) {
            case TNT -> {
                PrimedTnt tnt = (PrimedTnt) e;
                int fuse = tnt.getFuse();
                net.minecraft.world.phys.Vec3 v = tnt.getDeltaMovement();
                double cx = x, cy = y, cz = z;
                if (!tnt.onGround() || v.lengthSqr() > 1e-4) {
                    Frame pf = prev == null ? null : prev.cur;
                    if (pf != null && fuse > 4 && (now & 1L) == 1L
                            && Math.abs(vx - pf.vx) < 0.08 && Math.abs(vz - pf.vz) < 0.08 && Math.abs(vy - pf.vy) < 0.12) {
                        cx = pf.cx; cy = pf.cy; cz = pf.cz;
                    } else {
                        double[] land = tntLanding(w, x, y, z, v.x, v.y, v.z, fuse);
                        cx = land[0]; cy = land[1]; cz = land[2];
                    }
                }
                return new Frame(now, x, y, z, vx, vy, vz, cx, cy, cz, fuse, Blast.power(k), 0);
            }
            case TNT_CART -> {
                MinecartTNT c = (MinecartTNT) e;
                net.minecraft.world.phys.Vec3 v = c.getDeltaMovement();
                if (c.isPrimed()) return new Frame(now, x, y, z, vx, vy, vz, x, y, z, c.getFuse(), io.github.noncontextual.playerecho.brain.core.Blast.minecartPower(v.horizontalDistance(), 1), 0);
                if (c.onGround() || c.isPassenger()) return null;
                Frame pf = prev == null ? null : prev.cur;
                if (pf != null && pf.ticks > 4 && (now & 1L) == 1L
                        && Math.abs(vx - pf.vx) < 0.08 && Math.abs(vz - pf.vz) < 0.08 && Math.abs(vy - pf.vy) < 0.12) {
                    return new Frame(now, x, y, z, vx, vy, vz, pf.cx, pf.cy, pf.cz, Math.max(1, pf.ticks - 1), pf.power, 0);
                }
                double[] land = cartLanding(w, x, y, z, v.x, v.y, v.z, c.fallDistance);
                if (land == null) return null;
                return new Frame(now, x, y, z, vx, vy, vz, land[0], land[1], land[2], (int) land[3], land[4], 0);
            }
            case CREEPER -> {
                Creeper c = (Creeper) e;
                if (c.getSwellDir() <= 0 && !c.isIgnited()) return null;
                CreeperEntityAccessor a = (CreeperEntityAccessor) c;
                int left = Math.max(0, a.playerecho$fuseTime() - a.playerecho$currentFuseTime());
                double p = a.playerecho$explosionRadius() * (c.isPowered() ? 2.0 : 1.0);
                return new Frame(now, x, y, z, vx, vy, vz, x, y, z, left, p, 0);
            }
            case CRYSTAL -> {
                return new Frame(now, x, y, z, vx, vy, vz, x, y, z, -1, Blast.power(k), 0);
            }
            case WITHER_SKULL, FIREBALL, FIREWORK -> {
                int stars = 0;
                double p = Blast.power(k);
                if (k == Blast.Kind.FIREWORK) {
                    FireworkRocketEntity r = (FireworkRocketEntity) e;
                    var fw = r.getItem().get(DataComponents.FIREWORKS);
                    stars = fw == null ? 0 : fw.explosions().size();
                    if (stars == 0 || !r.isShotAtAngle()) return null;
                } else if (k == Blast.Kind.FIREBALL) {
                    p = ((FireballEntityAccessor) e).playerecho$explosionPower();
                }
                net.minecraft.world.phys.Vec3 v = e.getDeltaMovement();
                double sp = v.length();
                if (sp < 1e-3) return new Frame(now, x, y, z, vx, vy, vz, x, y, z, 0, p, stars);
                // 直线飞行物（弩烟花 / 凋灵之首 / 火球）速度方向未变且未到重查周期时复用上次射线落点，避免每 tick 重做 64 格射线
                Frame pf = prev == null ? null : prev.cur;
                if (pf != null && pf.ticks > 2 && now - prev.rayTick < 4
                        && sq(vx - pf.vx, vy - pf.vy, vz - pf.vz) < 1e-3) {
                    return new Frame(now, x, y, z, vx, vy, vz, pf.cx, pf.cy, pf.cz, Math.max(1, pf.ticks - 1), p, stars);
                }
                net.minecraft.world.phys.Vec3 from = new net.minecraft.world.phys.Vec3(x, y + e.getBbHeight() / 2, z), to = from.add(v.scale(RAY_RANGE / sp));
                var hit = MtWorld.raycast(w, new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, e));
                net.minecraft.world.phys.Vec3 c = hit.getType() == HitResult.Type.MISS ? to : hit.getLocation();
                int ticks = (int) Math.ceil(c.distanceTo(from) / sp);
                if (prev != null) prev.rayTick = now;
                return new Frame(now, x, y, z, vx, vy, vz, c.x, c.y, c.z, ticks, p, stars);
            }
            case WITHER_SPAWN -> {
                int inv = ((WitherBoss) e).getInvulnerableTicks();
                if (inv <= 0) return null;
                return new Frame(now, x, y, z, vx, vy, vz, x, y + e.getEyeHeight(), z, inv, Blast.power(k), 0);
            }
        }
        return null;
    }

    /**
     * 没点燃、在空中的矿车按原版离轨运动（重力 0.04、移动、× 0.95）往前推到碰到方块：竖直落地且总落差 ≥ 3 → 炸；
     * 水平撞上且水平速度 ≥ 0.1（v² ≥ 0.01）→ 炸；否则落空（null）。返回 {爆心 x, y, z, tick, 威力}
     */
    static double[] cartLanding(ServerLevel w, double x, double y, double z, double vx, double vy, double vz, double fall0) {
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        double fall = Math.max(0, fall0);
        long loaded = Long.MIN_VALUE;
        LevelChunk chunk = null;
        for (int t = 1; t <= SIM_TICKS; t++) {
            vy -= Blast.CART_GRAVITY;
            double nx = x + vx, ny = y + vy, nz = z + vz;
            m.set(nx, ny, nz);
            long ck = chunkKey(m);
            if (ck != loaded) {
                if (!w.hasChunkAt(m)) return null;
                loaded = ck;
                chunk = w.getChunk(m.getX() >> 4, m.getZ() >> 4);
            }
            if (ny < w.getMinY()) return null;
            if (solid(w, chunk, m)) {
                // 进了方块：竖直落进去（同一列上一 tick 不在方块里）= 落地；否则当水平撞上
                m.set(nx, y, nz);
                boolean side = solid(w, chunk, m);
                if (!side) {
                    double top = Math.floor(ny) + 1;
                    fall += Math.max(0, y - top);
                    if (fall < Blast.CART_MIN_FALL) return null;
                    return new double[]{nx, top, nz, t, Blast.cartPower(fall)};
                }
                double h2 = vx * vx + vz * vz;
                if (h2 < 0.01) return null;
                return new double[]{x, y, z, t, io.github.noncontextual.playerecho.brain.core.Blast.minecartPower(Math.sqrt(h2), 1)};
            }
            if (ny < y) fall += y - ny;
            x = nx;
            y = ny;
            z = nz;
            vx *= Blast.CART_DRAG;
            vy *= Blast.CART_DRAG;
            vz *= Blast.CART_DRAG;
        }
        return null;
    }

    /** 点燃的 TNT 按原版物理（重力 0.04、阻力 0.98）推演 fuse tick 后的爆炸位置，让地面 Bot 能提前躲避高空下落的 TNT */
    private static double[] tntLanding(ServerLevel w, double x, double y, double z, double vx, double vy, double vz, int fuse) {
        int steps = Math.clamp(fuse, 0, SIM_TICKS);
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        long loaded = Long.MIN_VALUE;
        LevelChunk chunk = null;
        int minY = w.getMinY();
        for (int t = 0; t < steps; t++) {
            vy -= 0.04;
            double nx = x + vx, ny = y + vy, nz = z + vz;
            m.set(nx, ny, nz);
            long ck = chunkKey(m);
            if (ck != loaded) {
                if (!w.hasChunkAt(m)) break;
                loaded = ck;
                chunk = w.getChunk(m.getX() >> 4, m.getZ() >> 4);
            }
            if (ny < minY) break;
            if (solid(w, chunk, m)) {
                m.set(nx, y, nz);
                if (!solid(w, chunk, m)) {
                    y = Math.floor(ny) + 1;
                    x = nx;
                    z = nz;
                    vy = 0;
                    vx *= 0.7;
                    vz *= 0.7;
                } else {
                    vx = 0;
                    vz = 0;
                }
            } else {
                x = nx;
                y = ny;
                z = nz;
            }
            vx *= 0.98;
            vy *= 0.98;
            vz *= 0.98;
            if (Math.abs(vx) < 1e-4 && Math.abs(vz) < 1e-4 && vy == 0) break;
        }
        return new double[]{x, y, z};
    }

    /** hasChunkAt 只看 x、z 所在区块；同一次推演里区块载入状态不变，同区块只查一次（区块对象同 Level.getBlockState 取的那一个） */
    private static long chunkKey(BlockPos p) {
        return io.github.noncontextual.playerecho.brain.core.CellKey.column(p.getX() >> 4, p.getZ() >> 4);
    }

    /** = Level.getBlockState 拆开：界外是 VOID_AIR（空气，不实心），界内读 p 所在列的区块 */
    private static boolean solid(ServerLevel w, LevelChunk chunk, BlockPos p) {
        if (!w.isInValidBounds(p)) return false;
        BlockState b = chunk.getBlockState(p);
        if (b.isAir()) return false;
        return !b.getCollisionShape(w, p).isEmpty() || !b.getFluidState().isEmpty();
    }

    /** 每兵的视线缓存与暴露度回调（宿主一兵一份） */
    public static final class Eye {
        private final TreeMap<Integer, long[]> los = new TreeMap<>();
        private long epfAt = Long.MIN_VALUE;
        private float epf;
        private ServerPlayer p;
        private long exposureTick = Long.MIN_VALUE;
        private final Map<ExpKey, Double> exposures = new java.util.HashMap<>();
        private Draft draft;
        /** perceive 的近表（复用），按 id 升序 */
        private final List<Track> near = new ArrayList<>();
        /** 近表下标的最小堆与排序键（只弹出用得上的前几条，顺序同整表排序） */
        private int[] heap = new int[16];
        private boolean[] view = new boolean[16];
        private double[] dist = new double[16];
        final Snapshot.BlastView.Exposure exposure = this::exposure;

        private double exposure(Vec3 c, Vec3 feet) {
            ServerPlayer q = p;
            if (q == null) return 1;
            long now = q.level().getServer().getTickCount();
            if (now != exposureTick) {
                exposureTick = now;
                exposures.clear();
            }
            ExpKey key = new ExpKey(Math.round(c.x() * 8), Math.round(c.y() * 8), Math.round(c.z() * 8), Math.round(feet.x() * 8),
                    Math.round(feet.y() * 8), Math.round(feet.z() * 8));
            Double hit = exposures.get(key);
            if (hit != null) return hit;
            net.minecraft.world.phys.Vec3 centre = new net.minecraft.world.phys.Vec3(c.x(), c.y(), c.z());
            int open = 0;
            for (double dy : BODY) {
                var ctx = new ClipContext(new net.minecraft.world.phys.Vec3(feet.x(), feet.y() + dy, feet.z()), centre, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, q);
                if (MtWorld.raycast(q.level(), ctx).getType() == HitResult.Type.MISS) open++;
            }
            if (Prof.profile) Prof.count("blast:exposure", BODY.length);
            double v = open / (double) BODY.length;
            exposures.put(key, v);
            return v;
        }
    }

    private record ExpKey(long cx, long cy, long cz, long fx, long fy, long fz) {}

    /** 有目标的兵看得到的停着的 TNT 矿车：水平 DORMANT_RANGE 格内最近的 DORMANT_MAX 辆（插入排序，表很短） */
    static final double DORMANT_RANGE = 48;

    private static void dormant(Snapshot.BlastView v, List<Entity> all, double px, double pz) {
        double[] d = new double[Snapshot.BlastView.DORMANT_MAX];
        Entity[] e = new Entity[Snapshot.BlastView.DORMANT_MAX];
        int n = 0;
        for (Entity c : all) {
            double q = (c.getX() - px) * (c.getX() - px) + (c.getZ() - pz) * (c.getZ() - pz);
            if (q > DORMANT_RANGE * DORMANT_RANGE || n == d.length && q >= d[n - 1]) continue;
            int i = n < d.length ? n++ : n - 1;
            while (i > 0 && d[i - 1] > q) { d[i] = d[i - 1]; e[i] = e[i - 1]; i--; }
            d[i] = q;
            e[i] = c;
        }
        for (int i = 0; i < n; i++) v.dormant.add(new Snapshot.BlastView.Dormant(e[i].getId(), new Vec3(e[i].getX(), e[i].getY(), e[i].getZ())));
    }

    /** 暴露度取样的高度（脚上 0.2、腰 0.9、头 1.6；原版是碰撞箱里 45 点） */
    static final double[] BODY = {0.2, 0.9, 1.6};

    /**
     * 兵建快照时（宿主 host:blast 段）：本兵 delay tick 前那一帧里看得见的爆炸物，最多 BlastView.MAX 个，在看的方向里的优先、再按水平距离近到远（同距按 id）。
     * 危险表为空 → 清空返回（空表快路）。fovH / fovV = 本兵的视野半角
     */
    public static void perceive(Snapshot s, ServerPlayer p, long tick, int delay, double fovH, double fovV, Eye eye) {
        Draft d = eye.draft;
        eye.draft = null;
        if (d == null || !d.equals(new Draft(tick, delay, fovH, s.target() != null, p.position(), p.getEyePosition(), p.getYRot(), Mt.blocks))) {
            if (p.level() instanceof ServerLevel w && WORLDS.get(w) instanceof WorldIdx idx) ensure(idx, w);
            sense(s, p, tick, delay, fovH, eye);
        }
        if (eye.near.isEmpty() && s.target() == null && s.blast.dormant.isEmpty()) return;
        ServerLevel w = p.level();
        if (eye.epfAt == Long.MIN_VALUE || tick - eye.epfAt >= 20 || eye.epfAt > tick) {
            eye.epfAt = tick;
            eye.epf = net.minecraft.world.item.enchantment.EnchantmentHelper.getDamageProtection(w, p, p.damageSources().explosion(null, null));
        }
        s.blast.epf = eye.epf;
        s.blast.difficulty = w.getDifficulty().getId();
        if (!eye.near.isEmpty()) s.blast.kbResist = p.getAttributeValue(Attributes.EXPLOSION_KNOCKBACK_RESISTANCE);
    }

    /** 线程池里算好的感知是按什么条件算的；提交时有一项变了就在主线程重算 */
    private record Draft(long tick, int delay, double fov, boolean target, net.minecraft.world.phys.Vec3 at, net.minecraft.world.phys.Vec3 eye,
                         float yaw, long blocks) {}

    /** 进线程池前（主线程）：建好本 tick 的危险表、备好区块；附近没有爆炸物为 false，不用派活 */
    public static boolean prepare(ServerPlayer p) {
        WorldIdx idx = WORLDS.get(p.level());
        if (idx == null) return false;
        ensure(idx, p.level());
        if (idx.live.isEmpty() || p.getX() < idx.minX || p.getX() > idx.maxX || p.getZ() < idx.minZ || p.getZ() > idx.maxZ) return false;
        ChunkView.of(p.level()).prefetchAround(p.getBlockX(), p.getBlockZ(), 1);
        return true;
    }

    /** 工作线程：只写本兵的快照与 eye；碰到没备好的区块就作废，留给 {@link #perceive} */
    public static void draft(Snapshot s, ServerPlayer p, long tick, int delay, double fovH, Eye eye) {
        eye.draft = null;
        try {
            sense(s, p, tick, delay, fovH, eye);
            eye.draft = new Draft(tick, delay, fovH, s.target() != null, p.position(), p.getEyePosition(), p.getYRot(), Mt.blocks);
        } catch (MtAbort unavailable) {
            if (Prof.profile) Prof.count("blast:serialUnavailable", 1);
        }
    }

    /** 危险表已建好；结果写进 s.blast，近表留在 eye.near */
    private static void sense(Snapshot s, ServerPlayer p, long tick, int delay, double fovH, Eye eye) {
        eye.near.clear();
        Snapshot.BlastView v = s.blast;
        v.list.clear();
        v.dormant.clear();
        eye.p = p;
        v.exposure = eye.exposure;
        if (!(p.level() instanceof ServerLevel w)) return;
        WorldIdx idx = WORLDS.get(w);
        if (idx == null) {
            if (Prof.profile) Prof.count("blast:empty", 1);
            if (!eye.los.isEmpty()) eye.los.clear();
            return;
        }
        if (!idx.dormant.isEmpty() && s.target() != null) dormant(v, idx.dormant, p.getX(), p.getZ());
        List<Track> live = idx.live;
        if (live.isEmpty()) {
            if (Prof.profile) Prof.count("blast:empty", 1);
            if (!eye.los.isEmpty()) eye.los.clear();
            return;
        }
        double px = p.getX(), py = p.getY(), pz = p.getZ();
        if (px < idx.minX || px > idx.maxX || pz < idx.minZ || pz > idx.maxZ) {
            if (!eye.los.isEmpty()) eye.los.clear();
            return;
        }
        List<Track> near = eye.near;
        double[] k = idx.nearKeys;
        for (int i = 0, n = live.size(), b = 0; i < n; i++, b += NEAR_STRIDE) {
            double rSq = k[b + 6];
            if (sq(k[b] - px, k[b + 1] - py, k[b + 2] - pz) <= rSq || sq(k[b + 3] - px, k[b + 4] - py, k[b + 5] - pz) <= rSq) {
                Track t = live.get(i);
                // 弩烟花爆炸半径仅 5 格：整条飞行线段离本兵超过 12 格就不可能伤到，跳过排序与视线射线
                if (t.kind == Blast.Kind.FIREWORK && segDistSq(px, py, pz, k[b], k[b + 1], k[b + 2], k[b + 3], k[b + 4], k[b + 5]) > 144.0) continue;
                near.add(t);
            }
        }
        if (near.isEmpty()) {
            if (!eye.los.isEmpty()) eye.los.clear();
            return;
        }
        net.minecraft.world.phys.Vec3 eyePos = p.getEyePosition();
        Vec3 me = new Vec3(eyePos.x, eyePos.y, eyePos.z);
        float yaw = p.getYRot();
        boolean sorted = near.size() > 1;
        int hn = near.size();
        if (eye.heap.length < hn) {
            int size = Math.max(hn, eye.heap.length * 2);
            eye.heap = new int[size];
            eye.view = new boolean[size];
            eye.dist = new double[size];
        }
        int[] heap = eye.heap;
        for (int i = 0; i < hn; i++) {
            heap[i] = i;
            if (sorted) {
                // 名额（MAX）先给在看的方向里的，再按水平距离近到远、同距按 id（近表按 id 升序，下标小的在前）
                Frame f = near.get(i).cur;
                eye.view[i] = Notice.inView(me, yaw, new Vec3(f.x, f.y, f.z), fovH);
                eye.dist[i] = (f.x - px) * (f.x - px) + (f.z - pz) * (f.z - pz);
            }
        }
        // 比较器是全序：按堆依次弹出 = 整表排序后的顺序，只是不排用不上的尾巴
        for (int i = hn / 2 - 1; i >= 0; i--) siftDown(eye, i, hn);
        // 视线缓存只留本 tick 还在近表里的；两边都按 id 升序，并着走一遍
        if (!eye.los.isEmpty()) {
            int j = 0;
            for (Iterator<Integer> it = eye.los.keySet().iterator(); it.hasNext(); ) {
                int id = it.next();
                while (j < near.size() && near.get(j).e.getId() < id) j++;
                if (j == near.size() || near.get(j).e.getId() != id) it.remove();
            }
        }
        while (hn > 0) {
            if (v.list.size() >= Snapshot.BlastView.MAX) break;
            int top = heap[0];
            Track t = near.get(top);
            heap[0] = heap[--hn];
            siftDown(eye, 0, hn);
            Frame f = t.at(tick - delay);
            if (f == null) continue;
            if (Prof.profile) Prof.count("blast:perceived", 1);
            if (!los(eye, t, p, eyePos, tick)) continue;
            Snapshot.BlastView.Explosive x = new Snapshot.BlastView.Explosive();
            x.id = t.e.getId();
            x.kind = t.kind;
            x.frame = f.tick;
            x.pos = new Vec3(f.x, f.y, f.z);
            x.vel = new Vec3(f.vx, f.vy, f.vz);
            x.centre = new Vec3(f.cx, f.cy, f.cz);
            x.ticks = f.ticks;
            x.power = f.power;
            x.stars = f.stars;
            // 在看的方向里 = 水平视野半角内（竖直不另限：头顶上方那个方向有东西在掉、在膨胀，真人会抬眼看；背后的不算，design §3）
            x.inView = sorted && f == t.cur ? eye.view[top] : Notice.inView(me, yaw, x.pos, fovH);
            v.list.add(x);
        }
    }

    private static boolean before(Eye eye, int a, int b) {
        if (eye.view[a] != eye.view[b]) return eye.view[a];
        int c = Double.compare(eye.dist[a], eye.dist[b]);
        return c != 0 ? c < 0 : a < b;
    }

    private static void siftDown(Eye eye, int i, int n) {
        if (n == 0) return;
        int[] h = eye.heap;
        int x = h[i];
        while (true) {
            int c = 2 * i + 1;
            if (c >= n) break;
            if (c + 1 < n && before(eye, h[c + 1], h[c])) c++;
            if (!before(eye, h[c], x)) break;
            h[i] = h[c];
            i = c;
        }
        h[i] = x;
    }

    /** 视线（眼睛 → 实体中心，方块轮廓挡、流体不挡），每 LOS_PERIOD tick 重查一次 */
    private static boolean los(Eye eye, Track t, ServerPlayer p, net.minecraft.world.phys.Vec3 eyePos, long tick) {
        long[] c = eye.los.get(t.e.getId());
        if (c != null && tick - c[0] < LOS_PERIOD && tick >= c[0]) return c[1] != 0;
        if (Prof.profile) Prof.count("blast:los", 1);
        net.minecraft.world.phys.Vec3 to = t.center != null ? t.center : t.e.getBoundingBox().getCenter();
        var ray = new ClipContext(eyePos, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p);
        boolean ok = (MtGuard.onWorker() ? ChunkView.of(p.level()).clip(ray) : MtWorld.raycast(p.level(), ray)).getType() == HitResult.Type.MISS;
        if (c != null) {
            c[0] = tick;
            c[1] = ok ? 1 : 0;
        } else eye.los.put(t.e.getId(), new long[]{tick, ok ? 1 : 0});
        return ok;
    }

    /** 点 (px,py,pz) 到线段 (ax,ay,az)-(bx,by,bz) 的最近距离平方 */
    private static double segDistSq(double px, double py, double pz, double ax, double ay, double az, double bx, double by, double bz) {
        double abx = bx - ax, aby = by - ay, abz = bz - az;
        double lenSq = abx * abx + aby * aby + abz * abz;
        if (lenSq < 1e-6) return sq(px - ax, py - ay, pz - az);
        double u = Math.clamp(((px - ax) * abx + (py - ay) * aby + (pz - az) * abz) / lenSq, 0.0, 1.0);
        return sq(px - (ax + abx * u), py - (ay + aby * u), pz - (az + abz * u));
    }

    private static double sq(double dx, double dy, double dz) {
        return dx * dx + dy * dy + dz * dz;
    }
}
