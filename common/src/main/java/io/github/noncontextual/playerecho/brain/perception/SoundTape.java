package io.github.noncontextual.playerecho.brain.perception;

import io.github.noncontextual.playerecho.brain.core.Hearing;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;

/**
 * 4c 的声音录像带（docs/SKILLS.md §3.8.3）：服务端发给客户端的声音（ServerWorld.playSound / playSoundFromEntity，
 * 方块破坏的世界事件 2001）在发出那一刻记一条：位置、音量、传播距离、发出者。原版客户端拿到的是带坐标的声音包，
 * 兵拿到的位置由 Hearing.perceive 加上人耳的误差，这里只负责"发生了什么声音、谁发的"。
 * 发出者：声音带的来源实体是活体就是它（玩家自己的脚步、受伤、吃东西、放方块）；没有来源时取声音位置 1 格内最近的活体
 * （生物的脚步、挨打声），找不到就不记（环境声、和活体无关的声音）。全服一份，只在服务端线程读写，留 KEEP tick。
 */
public final class SoundTape {
    private static final int KEEP = 8;

    /** P3a #4：按 tick 分桶；结果与原"整表 removeIf + 全表过滤"逐条相同（SoundTapeBucketsTest） */
    private static final Buckets<ServerLevel> TAPE = new Buckets<>(KEEP);
    /** 有兵在听时才记（BrainSystem.tick：有兵 ∧ HearingSwitch.on()），免得没有 NULL 或听觉关着时每个脚步都查一次实体 */
    public static boolean listening;

    private SoundTape() {}

    // Kept separate from general hearing. Owner is only for ignoring one's own charge.
    private static final Buckets<ServerLevel> WIND = new Buckets<>(KEEP);
    /** 高显著事件：珍珠传送落地声，不受脚步声总开关限制 */
    private static final Buckets<ServerLevel> PEARL = new Buckets<>(KEEP);

    public static void wind(ServerLevel world, Entity owner, double x, double y, double z, float range) {
        WIND.add(world, new Hearing.Sound(world.getServer().getTickCount(), owner == null ? -1 : owner.getId(), x, y, z, 4f, range));
    }

    public static void pearl(ServerLevel world, Entity owner, double x, double y, double z, float range) {
        if (owner != null) PEARL.add(world, new Hearing.Sound(world.getServer().getTickCount(), owner.getId(), x, y, z, 2f, range));
    }

    static void windSince(ServerLevel world, long after, List<Hearing.Sound> out) {
        out.clear();
        WIND.since(world, after, out);
    }

    static boolean hasPearl() {
        return !PEARL.buckets.isEmpty();
    }

    static void pearlSince(ServerLevel world, long after, List<Hearing.Sound> out) {
        out.clear();
        PEARL.since(world, after, out);
    }

    /** 一次声音（mixin 调用）：source = 原版的来源实体（发给除它以外的玩家），可为 null */
    public static void record(ServerLevel w, Entity source, double x, double y, double z, float volume, float range) {
        if (!listening) return;
        // 剖析开着时记录本身的耗时（含无来源声音按位置找最近活体的那次实体查询）：听觉关着时这一项为 0（hearing_off.md §5）
        long t0 = io.github.noncontextual.playerecho.brain.core.Prof.profile ? System.nanoTime() : 0;
        LivingEntity emitter = source instanceof LivingEntity l ? l : nearestLiving(w, x, y, z);
        if (emitter != null) {
            long tick = w.getServer().getTickCount();
            TAPE.add(w, new Hearing.Sound(tick, emitter.getId(), x, y, z, volume, range));
            recorded++;
        }
        if (t0 != 0) io.github.noncontextual.playerecho.brain.core.Prof.count("snd:tape:record", System.nanoTime() - t0);
    }

    /** 累计记下的声音条数（MT-0 声音粗筛键：大脑阶段中途有没有新声音） */
    private static long recorded;

    public static long recorded() {
        return recorded;
    }

    /** 同 {@link #since(ServerLevel, long)}，追加进调用方复用的 out（先清空） */
    public static void since(ServerLevel w, long after, List<Hearing.Sound> out) {
        out.clear();
        TAPE.since(w, after, out);
    }

    public static void clear() {
        TAPE.clear();
        WIND.clear();
        PEARL.clear();
    }

    /**
     * 一 tick 一桶，桶按记入顺序排。记一条时先丢掉 tick < now − keep 的桶（原：每记一条对整表 removeIf 同一条件；
     * 同一 tick 里阈值不变，所以每 tick 只需做一次）；since 跳过 tick ≤ after 的整桶，桶内按记入顺序过滤世界
     */
    static final class Buckets<W> {
        private final int keep;
        private final java.util.ArrayDeque<Bucket<W>> buckets = new java.util.ArrayDeque<>();
        private long trimmedAt = Long.MIN_VALUE;

        Buckets(int keep) {
            this.keep = keep;
        }

        private static final class Bucket<W> {
            final long tick;
            final List<W> worlds = new ArrayList<>();
            final List<Hearing.Sound> sounds = new ArrayList<>();

            Bucket(long tick) {
                this.tick = tick;
            }
        }

        void add(W w, Hearing.Sound s) {
            long now = s.tick();
            if (now != trimmedAt) {
                trimmedAt = now;
                // 原条件逐条照搬（tick 单调时只会删在队头的桶）
                buckets.removeIf(b -> b.tick < now - keep);
            }
            Bucket<W> last = buckets.peekLast();
            if (last == null || last.tick != now) buckets.addLast(last = new Bucket<>(now));
            last.worlds.add(w);
            last.sounds.add(s);
        }

        void since(W w, long after, List<Hearing.Sound> out) {
            for (Bucket<W> b : buckets) {
                if (b.tick <= after) continue;
                for (int i = 0; i < b.sounds.size(); i++) if (b.worlds.get(i) == w) out.add(b.sounds.get(i));
            }
        }

        void clear() {
            buckets.clear();
            trimmedAt = Long.MIN_VALUE;
        }
    }

    private static LivingEntity nearestLiving(ServerLevel w, double x, double y, double z) {
        LivingEntity best = null;
        double bestD = 1.0;
        for (LivingEntity l : w.getEntitiesOfClass(LivingEntity.class, new AABB(x - 1, y - 1, z - 1, x + 1, y + 2, z + 1), Entity::isAlive)) {
            double d = l.position().distanceToSqr(x, y, z);
            if (d <= bestD) {
                bestD = d;
                best = l;
            }
        }
        return best;
    }
}
