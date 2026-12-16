package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.perception.PlayerIndex;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

/**
 * 当前目标的可达性（BotUnit 的不可达判定与 Boss 锁定的改打）：上次朝它有进展的 tick、最近距离、沿路剩余格数；
 * Boss 锁定的目标够不着时改打的那名
 */
final class ReachWatch {
    /** AI 助手 12-02 代定：锁定目标没进展 5 s 才找替补（不锁定的目标是 forgetTicks 10 s 丢）；每 1 s 找一次、最多 4 条视线；替补 48 格内、高差 ≤ 4 格（坑底 / 高台上的不算够得着） */
    static final int STALL = 100, SCAN = 20, RAYS = 4;
    static final double RANGE = 48, DY = 4;

    private int id = -1, at;
    private double best;
    private Object pathOf;
    private int pathBest;
    LivingEntity divert;
    private int scanAt;

    void forget(int keep) {
        if (keep != id) id = -1;
    }

    void reset() {
        id = -1;
        divert = null;
    }

    /** 离上一次有进展过了多少 tick：走近 ≥ 0.5 格、沿同一条路剩下的格数比见过的最少再少 ≥ 1 格，或宿主给的别的进展（other） */
    int stall(int target, double d, Object pathId, int remaining, boolean other, int now) {
        if (target != id) {
            id = target;
            best = Double.MAX_VALUE;
            at = now;
        }
        // AC-UNR-1：绕路时直线距离先变远，不能按直线判；换路只重新起数
        boolean onPath = false;
        if (pathId == null) pathOf = null;
        else if (pathId != pathOf) {
            pathOf = pathId;
            pathBest = remaining;
        } else if (remaining <= pathBest - 1) {
            pathBest = remaining;
            onPath = true;
        }
        if (other || d < best - 0.5 || onPath) {
            best = Math.min(best, d);
            at = now;
        }
        return now - at;
    }

    /**
     * 锁定目标 t 卡住了（stalled）且到了找替补的 tick：找看得见、高差不大、eligible 放行的最近一名别的敌人记进 divert，找到返回 true。
     * 找不到就照旧守着 t（坑边等 / 能挖就挖，不走开、不站桩）
     */
    boolean scan(ServerPlayer p, LivingEntity t, boolean stalled, int now, Predicate<LivingEntity> eligible, Predicate<LivingEntity> sees) {
        if (!stalled || now < scanAt) return false;
        scanAt = now + SCAN;
        List<LivingEntity> c = new ArrayList<>();
        java.util.function.Consumer<LivingEntity> offer = e -> {
            if (e != t && e != p && e.isAlive() && Math.abs(e.getY() - p.getY()) <= DY && p.distanceToSqr(e) <= RANGE * RANGE) c.add(e);
        };
        PlayerIndex.query(p.level(), p.getX(), p.getY(), p.getZ(), RANGE, offer);
        io.github.noncontextual.playerecho.brain.perception.MobIndex.box(p.level(), p.getBoundingBox().inflate(RANGE), e -> true, offer);
        c.sort(Comparator.comparingDouble(p::distanceToSqr));
        int rays = 0;
        for (LivingEntity e : c) {
            if (!eligible.test(e)) continue;
            if (rays++ >= RAYS) break;
            if (sees.test(e)) {
                divert = e;
                return true;
            }
        }
        return false;
    }
}
