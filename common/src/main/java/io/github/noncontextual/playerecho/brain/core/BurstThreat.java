package io.github.noncontextual.playerecho.brain.core;

/**
 * 共享效用因子：高爆发威胁度 B_burst ∈ [0, 1]（docs/design/utility_factors_1209.md §一）。
 * 只读 Snapshot 已有字段（C2 零每 tick 世界扫描，C4 单一出处），统一供食物效用、防锤/图腾预备、脱网急救消费。
 */
public final class BurstThreat {
    private BurstThreat() {}

    /** 重锤手 / 爆炸物计入高爆发威胁的有效半径（格） */
    public static final double MACE_RANGE = 24.0, BLAST_RANGE = 16.0;

    /**
     * 当前局面存在一击高爆发/秒杀风险的平滑估计 [0, 1]，按独立事件概率合成 1 − ∏(1 − b_i)：
     * 1) 刚爆图腾（justPopped）→ 1.0
     * 2) 极低血（hp ≤ 6，即 ≤ 3 心）→ 随血量平滑升至 0.95
     * 3) 可见重锤威胁（俯冲 threats、地面 groundThreats、可见持锤目标）→ 按距离抬高至 0.75–0.95
     * 4) 可见爆炸物（末地水晶 / TNT 矿车 / TNT / 凋零头）→ 按距离抬高至 0.85–1.0
     */
    public static double level(Snapshot s) {
        if (s == null) return 0;
        if (s.self.justPopped) return 1.0;
        double safe = 1.0;

        // 1) 极低血紧迫度：活体有效血量（hp + absorption）≤ 6 HP（3 心）平滑拉升（hp == 0 视为未初始化或已死亡快照）
        float effHp = s.self.hp + s.self.absorption;
        if (s.self.hp > 0.0f && effHp <= 6.0f) {
            double b = Math.clamp(0.65 + (6.0 - Math.max(0, effHp)) * 0.05, 0.0, 0.95);
            safe *= 1.0 - b;
        }

        // 2) 俯冲重锤威胁 + 地面重锤手（按实体 ID 原始数组去重，取最高单人威胁度，0 HashMap/装箱分配，C2）
        int[] seenIds = null;
        double[] seenB = null;
        int seenCount = 0;
        for (int i = 0, n = s.threats.size(); i < n; i++) {
            Snapshot.ThreatView t = s.threats.get(i);
            if (!t.visible) continue;
            double d = Vec3.horizontalDistance(s.self.pos, t.pos);
            if (d <= MACE_RANGE) {
                double b = Math.clamp(0.95 - 0.35 * (d / MACE_RANGE), 0.55, 0.95);
                if (seenIds == null) { seenIds = new int[8]; seenB = new double[8]; }
                seenCount = mergeThreat(seenIds, seenB, seenCount, t.id, b);
            }
        }
        for (int i = 0, n = s.groundThreats.size(); i < n; i++) {
            Snapshot.ThreatView t = s.groundThreats.get(i);
            if (!t.visible) continue;
            double d = Vec3.horizontalDistance(s.self.pos, t.pos);
            if (d <= MACE_RANGE) {
                double b = Math.clamp(0.80 - 0.30 * (d / MACE_RANGE), 0.45, 0.80);
                if (seenIds == null) { seenIds = new int[8]; seenB = new double[8]; }
                seenCount = mergeThreat(seenIds, seenB, seenCount, t.id, b);
            }
        }
        for (var e : s.visibleEnemies()) {
            if (!"mace".equals(e.mainHandClass)) continue;
            if (e.dist <= MACE_RANGE) {
                double b = Math.clamp(0.85 - 0.35 * (e.dist / MACE_RANGE), 0.45, 0.85);
                if (seenIds == null) { seenIds = new int[8]; seenB = new double[8]; }
                seenCount = mergeThreat(seenIds, seenB, seenCount, e.id, b);
            }
        }
        for (int i = 0; i < seenCount; i++) safe *= 1.0 - seenB[i];

        // 4) 可见爆炸物（水晶 / TNT 矿车 / TNT 等）
        for (Snapshot.BlastView.Explosive ex : s.blast.list) {
            double d = s.self.pos.sub(ex.pos).length();
            if (d <= BLAST_RANGE) {
                double b = Math.clamp(0.95 - 0.40 * (d / BLAST_RANGE), 0.50, 0.95);
                safe *= 1.0 - b;
            }
        }

        return Math.clamp(1.0 - safe, 0.0, 1.0);
    }

    private static int mergeThreat(int[] ids, double[] vals, int count, int id, double b) {
        for (int i = 0; i < count; i++) {
            if (ids[i] == id) {
                if (b > vals[i]) vals[i] = b;
                return count;
            }
        }
        if (count < ids.length) {
            ids[count] = id;
            vals[count] = b;
            return count + 1;
        }
        return count;
    }

    /**
     * 共享暴露风险 R_open ∈ [0, 1]（多敌独立概率合成 1 − ∏(1 − r_i)）：
     * 供 OpenRisk / WebEscape / MendRepair 共用单一出处（C4），避免 skill 子包相互依赖成环。
     *
     * @param hurtTicks 受伤无敌/红闪基线（由调用方传 Primitives.HURT_TICKS，保持 brain.core 零反向依赖）
     */
    public static double openRisk(Snapshot s, double window, double selfClosing, int hurtTicks) {
        if (s == null) return 0;
        var enemies = s.visibleEnemies();
        // P1 #4：仅将受击冷却归因给最近的一名触及内敌方，避免 A 刚命中时把满蓄力的 B 也误判为刚挥手
        int hurtCreditId = Integer.MIN_VALUE;
        if (s.self.hurtTime > 0) {
            double bestDist = Double.POSITIVE_INFINITY;
            for (Snapshot.EnemyView e : enemies) {
                double edge = Double.isNaN(e.reachDist) ? e.dist : e.reachDist;
                if (edge <= Range.MELEE_REACH && edge < bestDist) {
                    bestDist = edge;
                    hurtCreditId = e.id;
                }
            }
        }
        double safe = 1;
        for (Snapshot.EnemyView e : enemies) {
            double r = openRiskOf(s, e, window, selfClosing, hurtTicks, e.id == hurtCreditId);
            if (r >= 1) return 1;
            safe *= 1 - r;
        }
        return 1 - safe;
    }

    private static double openRiskOf(Snapshot s, Snapshot.EnemyView t, double window, double selfClosing, int hurtTicks, boolean creditHurt) {
        double edge = Double.isNaN(t.reachDist) ? t.dist : t.reachDist, gap = Math.max(0, edge - Range.MELEE_REACH);
        Vec3 to = new Vec3(s.self.pos.x() - t.pos.x(), 0, s.self.pos.z() - t.pos.z());
        double len = to.horizontalLength(), closing = selfClosing + (len < 1e-6 ? 0 : (t.estVel.x() * to.x() + t.estVel.z() * to.z()) / len);
        double reachIn = gap <= 0 ? 0 : closing > 1e-6 ? gap / closing : Double.POSITIVE_INFINITY;
        double swingAgo = t.swingAgo;
        boolean hit = false;
        if (creditHurt && s.self.hurtTime > 0 && gap <= 0) {
            int since = hurtTicks - s.self.hurtTime;
            if (since < swingAgo) {
                swingAgo = since;
                hit = true;
            }
        }
        double readyIn;
        if (Float.isFinite(t.swingInterval)) readyIn = Math.max(0, t.swingInterval - swingAgo);
        else if (hit) readyIn = Math.max(0, Mechanics.attackCooldownTicks(t.mainHandClass) - swingAgo);
        else if (t.estCooldown >= 1f) readyIn = 0;
        else readyIn = t.estCooldown > 0 ? swingAgo * (1 / t.estCooldown - 1) : Double.POSITIVE_INFINITY;
        double open = Math.max(reachIn, readyIn);
        if (!Double.isFinite(open)) return 0;
        double spread = 1 + (Float.isFinite(t.swingInterval) ? t.swingSpread : 0);
        return Math.max(0, Math.min(1, 0.5 + (window - open) / (2 * spread)));
    }
}
