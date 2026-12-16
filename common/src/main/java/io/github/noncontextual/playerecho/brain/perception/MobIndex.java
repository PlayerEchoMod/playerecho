package io.github.noncontextual.playerecho.brain.perception;

import io.github.noncontextual.playerecho.brain.core.SpatialGrid;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;

/**
 * 每 tick 每个维度一份的非玩家活体网格（PlayerIndex 的同类）：第一次被查时遍历一次该维度的实体，之后各兵只查自己的盒子。
 * 取代每名兵每 tick 各做一次 getEntitiesByClass(LivingEntity, 盒子扩到 144 格)——11-04 真实地图 JFR：快照构建里实体查询约占 18%。
 * 结果与原查询相同：碰撞箱与查询盒相交、不是玩家、没被移除。只在服务端线程读写。
 */
public final class MobIndex {
    private static final Map<ServerLevel, SpatialGrid> GRIDS = new IdentityHashMap<>();
    private static final Map<ServerLevel, Long> BUILT = new IdentityHashMap<>();
    private static final Map<ServerLevel, List<LivingEntity>> LISTS = new IdentityHashMap<>();

    private MobIndex() {}

    /** 碰撞箱与 box 相交、满足 filter 的非玩家活体 */
    public static void box(ServerLevel w, AABB box, Predicate<LivingEntity> filter, Consumer<LivingEntity> out) {
        io.github.noncontextual.playerecho.brain.core.MtGuard.check("MobIndex.box");
        SpatialGrid g = ensure(w);
        double cx = (box.minX + box.maxX) / 2, cy = (box.minY + box.maxY) / 2, cz = (box.minZ + box.maxZ) / 2;
        double hx = (box.maxX - box.minX) / 2, hy = (box.maxY - box.minY) / 2, hz = (box.maxZ - box.minZ) / 2;
        // 球半径盖住盒子的半对角线再加最大的生物半宽高（恶魂 4 × 4），之后按碰撞箱精确过滤
        double r = Math.sqrt(hx * hx + hy * hy + hz * hz) + 4;
        // 大半径按网格列扫要遍历上千个空列（144 格盒子 ≈ 半径 253，11-04 JFR：SpatialGrid.query 0.7% → 2.6%）：
        // 盖住的列数多于本维度生物数时直接线性扫列表
        List<LivingEntity> all = LISTS.get(w);
        double cols = (2 * r / 16 + 1) * (2 * r / 16 + 1);
        if (all != null && cols > all.size()) {
            for (LivingEntity le : all) if (!le.isRemoved() && le.getBoundingBox().intersects(box) && filter.test(le)) out.accept(le);
            return;
        }
        g.<LivingEntity>query(cx, cy, cz, r, e -> {
            LivingEntity le = e.ref();
            if (!le.isRemoved() && le.getBoundingBox().intersects(box) && filter.test(le)) out.accept(le);
        });
    }

    public static void clear() {
        GRIDS.clear();
        BUILT.clear();
        LISTS.clear();
    }

    private static SpatialGrid ensure(ServerLevel w) {
        long t = w.getServer().getTickCount();
        SpatialGrid g = GRIDS.computeIfAbsent(w, k -> new SpatialGrid());
        Long at = BUILT.get(w);
        if (at != null && at == t) return g;
        BUILT.put(w, t);
        g.clear();
        List<LivingEntity> list = LISTS.computeIfAbsent(w, k -> new ArrayList<>());
        list.clear();
        for (Entity e : w.getAllEntities())
            if (e instanceof LivingEntity le && !(e instanceof Player) && !e.isRemoved()) {
                g.add(e.getId(), e.getX(), e.getY(), e.getZ(), le);
                list.add(le);
            }
        return g;
    }
}
