package io.github.noncontextual.playerecho.world;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.scores.PlayerTeam;

/**
 * perf P3a #3：每 tick 一张「实体 → 记分板队伍」表，敌我判定里的队友 / 敌对队伍改查表（原来每次判定 3–7 次按名字查记分板）。
 * 只对玩家（含 Carpet 假人）记：原版 PlayerEntity / ServerPlayerEntity / 假人都不覆写 getScoreboardTeam / isInSameTeam（1.21.11 javap 核过），
 * 其余实体（宠物按驯服它的玩家算队伍）照走原版。失效：服务端记分板的成员 / 队伍增删（ScoreboardMixin）与每 tick 开头（PlayerEcho 在 BrainSystem.tick 之前调 tick）都换代清表，
 * 所以同一 tick 里中途改队伍也当场生效；结果与直接调原版逐次相同。只在服务端线程用
 */
public final class TeamCache {
    public static final java.util.function.Function<net.minecraft.world.entity.LivingEntity, Object> LOOKUP = TeamCache::team;
    private static final Object NONE = new Object();
    private static final Memo MEMO = new Memo();
    private static int epoch;

    private TeamCache() {}

    /** 服务端记分板的成员或队伍变了（ScoreboardMixin） */
    public static void changed() {
        epoch++;
    }

    /** 每服务端 tick 开头 / 停服：清表 */
    public static void tick() {
        epoch++;
    }

    /** 当前代号（MT-0 预测键：fork 与消费之间队伍有没有变） */
    public static int epoch() {
        return epoch;
    }

    /** = e.getScoreboardTeam(). A brain worker reads the scoreboard itself: the memo belongs to the server thread. */
    public static PlayerTeam team(Entity e) {
        if (!(e instanceof Player) || io.github.noncontextual.playerecho.brain.core.MtGuard.onWorker()) return e.getTeam();
        Object v = MEMO.get(e.getId(), epoch);
        if (v == null) MEMO.put(e.getId(), v = box(e.getTeam()));
        return v == NONE ? null : (PlayerTeam) v;
    }

    /** = a.isTeammate(b)（Entity.isTeammate：b 为空假、同一实体真、否则 a.isInSameTeam(b) ∨ b.isInSameTeam(a)，isInSameTeam = 自己队伍非空 ∧ isEqual(对方队伍)） */
    public static boolean teammate(Entity a, Entity b) {
        if (!(a instanceof Player) || !(b instanceof Player)) return a.isAlliedTo(b);
        if (a == b) return true;
        PlayerTeam ta = team(a), tb = team(b);
        return ta != null && ta.isAlliedTo(tb) || tb != null && tb.isAlliedTo(ta);
    }

    private static Object box(PlayerTeam t) {
        return t == null ? NONE : t;
    }

    /** 按代清空的 int → 值表：get 时代号变了就先清表；没有为 null */
    static final class Memo {
        private final Int2ObjectOpenHashMap<Object> map = new Int2ObjectOpenHashMap<>();
        private int stamp = Integer.MIN_VALUE;
        private boolean any;

        Object get(int key, int epoch) {
            if (epoch != stamp) {
                stamp = epoch;
                if (any) map.clear();
                any = false;
                return null;
            }
            return map.get(key);
        }

        void put(int key, Object v) {
            map.put(key, v);
            any = true;
        }
    }
}
