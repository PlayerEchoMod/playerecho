package io.github.noncontextual.playerecho.brain.perception;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.mt.MtWorld;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.entity.LivingEntity;

/**
 * 可见性几何射线的短期缓存与每 tick 全服预算（docs/SKILLS.md §3.9–3.10）。
 * 同一对（兵, 实体）在 ttl tick 内、两边都没挪动超过 MOVED 格时用上次的结果；需要新射线而本 tick 预算用完时，当这一 tick 看不见（下一 tick 预算重置后再射）。只在服务端线程读写。
 */
public final class LosCache {
    /** docs/design/perf_parallel_decide.md ADR M2 */
    static final class Observations {
        private final it.unimi.dsi.fastutil.ints.Int2BooleanOpenHashMap bodies =
                new it.unimi.dsi.fastutil.ints.Int2BooleanOpenHashMap();
        private final it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap parts = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();

        void capture(LivingEntity observer, LivingEntity target, Seen vision) {
            io.github.noncontextual.playerecho.brain.core.MtGuard.check("LosCache.Observations.capture");
            boolean seen = vision.of(observer, target);
            bodies.put(target.getId(), seen);
            parts.put(target.getId(), seen ? exposed(observer, target) : Visibility.EYE);
        }

        /** 看得见时是眼睛线通（EYE）还是只看得见某一处身体点（Snapshot.EnemyView.BODY_*，P-115） */
        int part(int id) {
            return parts.get(id);
        }

        boolean body(int id) {
            if (!bodies.containsKey(id)) throw new IllegalStateException("LOS was not prepared for " + id);
            return bodies.get(id);
        }
    }

    /** 全服每 tick 最多新射几条（按 GameTest 基准实测的单条耗时定，见 SKILLS §3.9） */
    public static int budget = 32;
    private static final double MOVED = 1.0;
    private static final int EXPIRE = 40;

    static final class Ray {
        long tick;
        double ox, oy, oz, tx, ty, tz;
        boolean result;
        /** result 为真时：眼睛线通（Visibility.EYE）或看得见的身体点 */
        int part;

        /** null 表示还需补射。旧命中只在缓存有效期内可用。 */
        Boolean cached(long now, int ttl, boolean moved, boolean canCast) {
            // 同一 tick 里目标也可能被传走（珍珠、紫颂果、指令）：挪过位的不算命中
            if (!moved && (tick == now || now - tick < ttl)) {
                hits++;
                return result;
            }
            if (canCast) return null;
            deferred++;
            return false;
        }
    }

    /** 原始 long 键（P3a #5）：键不装箱；语义同原 HashMap<Long, Ray> */
    private static final Long2ObjectOpenHashMap<Ray> CACHE = new Long2ObjectOpenHashMap<>();
    private static long tick = Long.MIN_VALUE;
    private static final it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<Prediction> landings =
            new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>();

    // MC1223 C2
    private static boolean takeRay() {
        io.github.noncontextual.playerecho.brain.core.MtGuard.check("LosCache.takeRay");
        if (used >= budget) {
            deferred++;
            return false;
        }
        used++;
        cast++;
        return true;
    }

    static boolean seesPearl(LivingEntity observer, net.minecraft.world.entity.Entity pearl, Seen vision) {
        var at = pearl.position();
        double fog = Visibility.fogRange(observer);
        return observer.distanceToSqr(at) < fog * fog && vision.inCone(observer, at)
                && takeRay() && Visibility.clear(observer, observer.getEyePosition(), at);
    }

    record Prediction(Ballistics.PearlLanding hit) {}

    static Prediction landing(Entity pearl) {
        int id = pearl.getId();
        var cached = landings.get(id);
        if (cached != null) {
            hits++;
            return cached;
        }
        var prediction = predict(pearl);
        if (prediction != null) landings.put(id, prediction);
        return prediction;
    }

    // MC1223 C2
    private static Prediction predict(Entity pearl) {
        Vec3 at = pearl.position(), v = pearl.getDeltaMovement();
        for (int age = 0; age < 48; age += 4) {
            Vec3 from = at;
            for (int i = 0; i < 4; i++) {
                v = v.add(0, -Ballistics.PEARL_GRAVITY, 0).scale(Ballistics.PEARL_DRAG);
                at = at.add(v);
            }
            if (!takeRay()) return null;
            var hit = MtWorld.raycast(pearl.level(), new ClipContext(from, at, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, pearl));
            if (hit.getType() == HitResult.Type.BLOCK) {
                Vec3 end = hit.getLocation();
                double eta = age + 4 * from.distanceTo(end) / Math.max(1e-6, from.distanceTo(at));
                return new Prediction(new Ballistics.PearlLanding(
                        new io.github.noncontextual.playerecho.brain.core.Vec3(end.x, end.y, end.z), eta));
            }
        }
        return new Prediction(null);
    }

    private static int used, deferred, cast, hits, bodyCast;

    private LosCache() {}

    /** 每服务端 tick 开头：预算重置，过期的清掉 */
    public static void beginTick(long now) {
        Visibility.tick();
        tick = now;
        used = 0;
        landings.clear();
        if (now % EXPIRE == 0) CACHE.values().removeIf(r -> now - r.tick > EXPIRE);
    }

    /** p 看不看得见 e（缓存 ttl tick）；priority = 不受每 tick 预算限制（当前目标），照样计入用量 */
    public static boolean canSee(LivingEntity p, LivingEntity e, int ttl, boolean priority) {
        io.github.noncontextual.playerecho.brain.core.MtGuard.check("LosCache.canSee");
        if (!Visibility.detectable(p, e)) return false;
        long key = key(p, e);
        Ray r = CACHE.get(key);
        boolean canCast = priority || used < budget;
        if (r != null) {
            Boolean cached = r.cached(tick, ttl, moved(r, p, e), canCast);
            if (cached != null) return cached;
        } else if (!canCast) {
            deferred++;
            return false;
        }
        used++;
        cast++;
        if (r == null) CACHE.put(key, r = new Ray());
        r.tick = tick;
        r.ox = p.getX();
        r.oy = p.getY();
        r.oz = p.getZ();
        r.tx = e.getX();
        r.ty = e.getY();
        r.tz = e.getZ();
        long rt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        // MT-0：K-RAY 的消费点（只计预测命中率，perf_mt.md §2.2）
        if (io.github.noncontextual.playerecho.brain.mt.Mt.on) io.github.noncontextual.playerecho.brain.mt.MtWorld.ray(p, e);
        // P-115 的身体线也占预算；预算外只有当前目标（priority）照射
        long body = Visibility.bodyRays;
        int part = Visibility.sight(p, e, priority ? Visibility.bodyCap : Math.min(Visibility.bodyCap, budget - used));
        int extra = (int) (Visibility.bodyRays - body);
        used += extra;
        bodyCast += extra;
        r.result = part != Visibility.BLOCKED;
        r.part = r.result ? part : Visibility.EYE;
        io.github.noncontextual.playerecho.brain.core.Prof.lap(priority ? "los:rayPriority" : "los:ray", rt);
        return r.result;
    }

    /** 上一次射线判定看得见的是哪一处（canSee 之后读；没有记录或看不见为 Visibility.EYE） */
    public static int exposed(LivingEntity p, LivingEntity e) {
        Ray r = CACHE.get(key(p, e));
        return r == null || !r.result ? Visibility.EYE : r.part;
    }

    /**
     * 原版身体射线 = p.hasLineOfSight(e)（COLLIDER、不看流体、到对方眼高）：不过 Visibility（不管隐身 / 迷雾，玻璃、树叶、栅栏照样挡）、不缓存、不占预算；
     * 在大脑工作线程上走 MtWorld 的区块表。给「打不打得着 / 出手前那一下」与首领侧这类不是「兵看见没有」的问法；感知（兵注意到、认出）用 canSee。
     * 实体对实体的视线只经这两个口子（ArchitectureGuardTest.entitySightOnlyViaLosCache，AG1128 R4）
     */
    public static boolean clearRay(LivingEntity p, net.minecraft.world.entity.Entity e) {
        return io.github.noncontextual.playerecho.brain.mt.MtWorld.canSee(p, e);
    }

    /**
     * 感知用的「看见」，不缓存、不占预算：先过 Visibility.detectable（隐身 / 雾 / 跟踪范围，SKILLS §3.10），再一条原版身体射线（clearRay）。
     * 首领挨打时看见攻击者、被捶时看见对方、坚守原地的远程「看得见」、弩的 see 等（AG1128 R4b）；Visibility.detectable 在 perception 外只经这里与 canSee
     */
    public static boolean sees(LivingEntity p, LivingEntity e) {
        return Visibility.detectable(p, e) && clearRay(p, e);
    }

    /** 这次问视线要不要新射一条（缓存过期或挪动了）：调用方据此只为真正的新射线计扫描上限 */
    public static boolean needsCast(LivingEntity p, LivingEntity e, int ttl) {
        if (!Visibility.detectable(p, e)) return false;
        Ray r = CACHE.get(key(p, e));
        return r == null || r.tick != tick && (tick - r.tick >= ttl || moved(r, p, e));
    }

    private static long key(LivingEntity p, LivingEntity e) {
        return key(p.getId(), e.getId());
    }

    static long key(int p, int e) {
        return ((long) p << 32) ^ (e & 0xffffffffL);
    }

    private static boolean moved(Ray r, LivingEntity p, LivingEntity e) {
        return sq(r.ox - p.getX(), r.oy - p.getY(), r.oz - p.getZ()) > MOVED * MOVED || sq(r.tx - e.getX(), r.ty - e.getY(), r.tz - e.getZ()) > MOVED * MOVED;
    }

    private static double sq(double x, double y, double z) {
        return x * x + y * y + z * z;
    }

    /** 统计：累计新射线、命中缓存、因预算推迟的次数、眼睛线被挡后补射的身体线（基准与 debug 用） */
    public static int[] stats() {
        return new int[]{cast, hits, deferred, bodyCast};
    }

    /** 诊断（GameTest 失败消息）：这一对的缓存条目（tick、结果、记下的两端位置）与此刻重射一条的结果，不写缓存、不计用量 */
    public static String explain(LivingEntity p, LivingEntity e) {
        Ray r = CACHE.get(key(p, e));
        String c = r == null ? "none" : String.format(java.util.Locale.ROOT, "tick %d (now %d) result %b from %.1f %.1f %.1f to %.1f %.1f %.1f", r.tick, tick, r.result, r.ox, r.oy, r.oz, r.tx, r.ty, r.tz);
        return "cache " + c + ", fresh " + Visibility.raycast(p, e) + ", detectable " + Visibility.detectable(p, e);
    }

    public static void resetStats() {
        cast = hits = deferred = bodyCast = 0;
    }

    public static void clear() {
        CACHE.clear();
        landings.clear();
        resetStats();
    }
}
