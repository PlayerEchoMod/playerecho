package io.github.noncontextual.playerecho.brain.mech;

import io.github.noncontextual.playerecho.brain.core.DescendView;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.enderdragon.phases.EnderDragonPhase;
import net.minecraft.world.level.block.Blocks;

/**
 * 龙来时站返回门基岩碗内侧（design/end_campaign.md §2.4，AI 助手 11-01 改）：龙在扫射 / 冲撞阶段、离自己 &lt; THREAT 格且正朝自己来（水平速度与龙 → 自己的方向点积 &gt; 0），
 * 自己在返回门 NEAR 格内（水平）、
 * 与碗底站立高度差 ≤ 3 时，给出碗内要站的格（离中心柱中心 ≤ 2 格的碗底格，选离自己近、没被别的玩家占着的；选定后只要还空着就不换）。
 * 条件消失后再保持 HOLD tick（龙从栖息转起飞的那几 tick 翼扫最狠）。
 * 返回门（原版 EndPortalFeature）：中心柱 4 格高基岩立在碗底中心；碗底 = 柱脚下一层、半径 2.5 内的基岩；碗沿 = 碗底上一层、半径 2.5–3.5 的基岩环。
 * 位置取龙的 fightOrigin 那一列（原版龙战与 dev endtrial 都是原点），找不到这种结构就当没有。
 */
public final class BowlProbe {
    public static void clear() { BOWLS.clear(); DRAGONS.clear(); }

    static final double THREAT = 20, NEAR = 10, HOLD = 20, MAX_FROM_PILLAR = 2;
    /**
     * 扫射（射火球的掠过）与冲撞。栖息（降落进近到起飞）不算：那是近战打龙的主要窗口，原规则把栖息算进去，进碗的兵不出手
     * （AC-END-15 首版龙掉血 232.2 → 70.1、掉落没降，AI 助手 11-01 改）
     */
    public static final Set<EnderDragonPhase<?>> PHASES = Set.of(EnderDragonPhase.STRAFE_PLAYER, EnderDragonPhase.CHARGING_PLAYER);
    /** 栖息（降落到起飞前；end_campaign §2.7 的打头站位、AC-END-16 的"第一次栖息"） */
    public static final Set<EnderDragonPhase<?>> PERCH = Set.of(EnderDragonPhase.LANDING, EnderDragonPhase.SITTING_SCANNING, EnderDragonPhase.SITTING_ATTACKING, EnderDragonPhase.SITTING_FLAMING);

    public static boolean perched(EnderDragon d) {
        return PERCH.contains(d.getPhaseManager().getCurrentPhase().getPhase());
    }

    /** 每个世界的返回门（中心柱列 x、z 与碗底站立高度），REFRESH tick 重找一次 */
    private static final WeakHashMap<ServerLevel, long[]> BOWLS = new WeakHashMap<>();
    private static final long REFRESH = 200, NONE = Long.MIN_VALUE;

    private long holdUntil = Long.MIN_VALUE / 2;
    private BlockPos cell;

    void fill(DescendView d, ServerPlayer p, long tick) {
        d.bowlSpot = null;
        ServerLevel w = p.level();
        var dragons = dragons(w);
        if (dragons.isEmpty()) {
            cell = null;
            return;
        }
        EnderDragon dragon = null;
        for (EnderDragon e : dragons) if (dragon == null || e.distanceToSqr(p) < dragon.distanceToSqr(p)) dragon = e;
        long[] b = bowl(w, dragon, w.getServer().getTickCount());
        if (b[3] == NONE) return;
        int ox = (int) b[0], oz = (int) b[1], sy = (int) b[2];
        boolean near = Math.hypot(p.getX() - (ox + 0.5), p.getZ() - (oz + 0.5)) <= NEAR && Math.abs(p.getY() - sy) <= 3;
        if (!near) {
            cell = null;
            return;
        }
        if (PHASES.contains(dragon.getPhaseManager().getCurrentPhase().getPhase()) && p.distanceTo(dragon) < THREAT && coming(dragon, p)) holdUntil = tick + (long) HOLD;
        if (tick > holdUntil) {
            cell = null;
            return;
        }
        if (cell == null || !free(w, p, cell, sy)) cell = pick(w, p, ox, oz, sy);
        if (cell != null) d.bowlSpot = new Vec3(cell.getX() + 0.5, sy, cell.getZ() + 0.5);
    }

    /** 这一世界的返回门（第一条活着的龙的 fightOrigin 那一列）{柱列 x, z, 碗底站立高度}；没有龙或找不到为 null（门边作战平台 EndRing，end_campaign §2.6） */
    public static int[] portal(ServerLevel w) {
        var ds = dragons(w);
        if (ds.isEmpty()) return null;
        long[] b = bowl(w, ds.get(0), w.getServer().getTickCount());
        return b[3] == NONE ? null : new int[]{(int) b[0], (int) b[1], (int) b[2]};
    }

    /** 这一世界第一条活着的龙（与 portal 同一条）；没有为 null */
    public static EnderDragon dragon(ServerLevel w) {
        var ds = dragons(w);
        return ds.isEmpty() ? null : ds.get(0);
    }

    /** 这一世界活着的龙，每 tick 查一次（getAliveEnderDragons 按类型遍历实体，每兵每 tick 各查一遍在大军里不划算） */
    private static final WeakHashMap<ServerLevel, Object[]> DRAGONS = new WeakHashMap<>();

    @SuppressWarnings("unchecked")
    private static java.util.List<? extends EnderDragon> dragons(ServerLevel w) {
        long now = w.getServer().getTickCount();
        Object[] c = DRAGONS.get(w);
        // 没有龙的世界每 10 tick 找一次：遍历的是这个世界的全部实体
        if (c != null && now >= (long) c[0] && now - (long) c[0] < (((java.util.List<?>) c[1]).isEmpty() ? 10 : 1)) return (java.util.List<? extends EnderDragon>) c[1];
        var list = w.getDragons();
        DRAGONS.put(w, new Object[]{now, list});
        return list;
    }

    /** 龙正朝自己来：这一 tick 的水平位移（速度为 0 时取与上一 tick 的位置差）与龙 → 自己的方向点积 &gt; 0 */
    public static boolean coming(EnderDragon dragon, ServerPlayer p) {
        double vx = dragon.getDeltaMovement().x, vz = dragon.getDeltaMovement().z;
        if (vx * vx + vz * vz < 1e-6) {
            vx = dragon.getX() - dragon.xo;
            vz = dragon.getZ() - dragon.zo;
        }
        return vx * (p.getX() - dragon.getX()) + vz * (p.getZ() - dragon.getZ()) > 0;
    }

    /** 碗底离中心柱中心 ≤ MAX_FROM_PILLAR 的格里，能站、没被别人占着、离自己最近的 */
    private static BlockPos pick(ServerLevel w, ServerPlayer p, int ox, int oz, int sy) {
        BlockPos best = null;
        double bestD = Double.POSITIVE_INFINITY;
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
            if (dx == 0 && dz == 0 || Math.hypot(dx, dz) > MAX_FROM_PILLAR) continue;
            BlockPos c = new BlockPos(ox + dx, sy, oz + dz);
            if (!free(w, p, c, sy)) continue;
            double d = Math.hypot(c.getX() + 0.5 - p.getX(), c.getZ() + 0.5 - p.getZ());
            if (d < bestD) {
                bestD = d;
                best = c;
            }
        }
        return best;
    }

    /** 脚、头两格没有碰撞，脚下有碰撞；没有别的玩家站在这一格里 */
    private static boolean free(ServerLevel w, ServerPlayer p, BlockPos c, int sy) {
        if (!w.getBlockState(c).getCollisionShape(w, c).isEmpty() || !w.getBlockState(c.above()).getCollisionShape(w, c.above()).isEmpty()) return false;
        if (w.getBlockState(c.below()).getCollisionShape(w, c.below()).isEmpty()) return false;
        var box = new net.minecraft.world.phys.AABB(c.getX(), sy, c.getZ(), c.getX() + 1, sy + 2, c.getZ() + 1);
        for (ServerPlayer q : w.players()) if (q != p && q.isAlive() && !q.isSpectator() && q.getBoundingBox().intersects(box)) return false;
        return true;
    }

    /** {柱列 x, 柱列 z, 碗底站立高度, 找到时的 tick（找不到为 NONE）} */
    private static long[] bowl(ServerLevel w, EnderDragon dragon, long now) {
        BlockPos o = dragon.getFightOrigin();
        long[] c = BOWLS.get(w);
        if (c != null && c[0] == o.getX() && c[1] == o.getZ() && now - c[4] < REFRESH) return c;
        long[] r = {o.getX(), o.getZ(), 0, NONE, now};
        BOWLS.put(w, r);
        int x = o.getX(), z = o.getZ();
        if (!w.getChunkSource().hasChunk(x >> 4, z >> 4)) return r;
        int topBedrock = Integer.MIN_VALUE;
        for (int y = w.getMaxY(); y >= w.getMinY(); y--) {
            if (w.getBlockState(new BlockPos(x, y, z)).is(Blocks.BEDROCK)) {
                topBedrock = y;
                break;
            }
        }
        if (topBedrock == Integer.MIN_VALUE) return r;
        // 柱高 4（原版），柱脚 = 碗底站立高度；碗底（柱脚下一层，x + 1 那一格）与碗沿（柱脚那层，x + 3 那一格）都是基岩
        int sy = topBedrock - 3;
        if (!w.getBlockState(new BlockPos(x + 1, sy - 1, z)).is(Blocks.BEDROCK) || !w.getBlockState(new BlockPos(x + 3, sy, z)).is(Blocks.BEDROCK)) return r;
        r[2] = sy;
        r[3] = now;
        return r;
    }
}
