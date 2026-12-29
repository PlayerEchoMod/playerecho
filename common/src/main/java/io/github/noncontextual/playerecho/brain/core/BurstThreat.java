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

    /** 末影水晶旁有敌人时按「随时会炸」估的剩余 tick（AI 助手代定：敌人走到打它要几 tick） */
    public static final int CRYSTAL_ETA = 6;
    /** 敌人离水晶多近算够得着打它（触及 3 + 走一步） */
    static final double CRYSTAL_REACH = 4.5;
    /** 飞行物从身边多近穿过算撞我 */
    static final double HIT_RADIUS = 1.2;
    /** 不回头也听得见的点燃 TNT / 矿车（格） */
    static final double HEAR_PRIMED = 6.0;

    /** 推出来的爆心与离爆炸的剩余 tick（没有引信为 0） */
    public record Blow(Vec3 centre, int ticks) {}

    /** 一次会砸到自己的重锤：谁、剩余 tick、过甲后的伤害 */
    public record Smash(Snapshot.ThreatView from, int ticks, double damage) {}

    /** 点燃的 TNT / 矿车在 HEAR_PRIMED 格内：滋滋声不用看也知道 */
    public static boolean heard(Snapshot s, Snapshot.BlastView.Explosive e) {
        return (e.kind == Blast.Kind.TNT || e.kind == Blast.Kind.TNT_CART) && e.centre.sub(s.self.pos).length() <= HEAR_PRIMED;
    }

    /**
     * 爆心与剩余 tick：飞行物从身边 HIT_RADIUS（烟花 5）内穿过 = 撞我、爆心取那时的位置，否则取宿主推的撞点；末影水晶旁没有够得着它的敌人为 null。
     * 从看到的那一帧起算
     */
    public static Blow project(Snapshot s, Snapshot.BlastView.Explosive e, long now) {
        int age = (int) Math.max(0, now - e.frame);
        Vec3 centre = e.centre;
        int ticks = e.ticks < 0 ? -1 : e.ticks - age;
        switch (e.kind) {
            case CRYSTAL -> {
                if (!enemyNear(s, e.pos)) return null;
                ticks = CRYSTAL_ETA;
            }
            case WITHER_SKULL, FIREBALL, FIREWORK -> {
                Vec3 body = s.self.pos.add(new Vec3(0, 0.9, 0));
                double v2 = e.vel.x() * e.vel.x() + e.vel.y() * e.vel.y() + e.vel.z() * e.vel.z();
                if (v2 > 1e-6) {
                    Vec3 rel = body.sub(e.pos);
                    double t = (rel.x() * e.vel.x() + rel.y() * e.vel.y() + rel.z() * e.vel.z()) / v2;
                    if (t > 0 && (e.ticks < 0 || t <= e.ticks + 1)) {
                        Vec3 at = e.pos.add(e.vel.scale(t));
                        if (at.sub(body).length() <= (e.kind == Blast.Kind.FIREWORK ? 5 : HIT_RADIUS)) {
                            centre = at;
                            ticks = (int) Math.ceil(t) - age;
                        }
                    }
                }
            }
            default -> {}
        }
        return new Blow(centre, Math.max(0, ticks));
    }

    /** 看得见的敌人在水晶 CRYSTAL_REACH 格内（够得着打它） */
    static boolean enemyNear(Snapshot s, Vec3 crystal) {
        for (Snapshot.EnemyView t : s.targets) if (t.visible && t.pos.sub(crystal).length() <= CRYSTAL_REACH) return true;
        for (Snapshot.ThreatView t : s.threats) if (t.visible && t.pos.sub(crystal).length() <= CRYSTAL_REACH) return true;
        for (Snapshot.ThreatView t : s.groundThreats) if (t.visible && t.pos.sub(crystal).length() <= CRYSTAL_REACH) return true;
        return false;
    }

    /** 站在 feet 挨的伤害（HP，过自己的甲）；exposure = 要不要问宿主的暴露度（否则按 1） */
    public static double damageAt(Blast.Kind k, double power, int stars, Vec3 centre, Vec3 feet, Snapshot s, boolean exposure) {
        Snapshot.SelfView me = s.self;
        Snapshot.BlastView b = s.blast;
        double d = centre.sub(feet).length();
        if (k == Blast.Kind.FIREWORK) {
            double raw = Blast.fireworkRaw(centre.sub(feet.add(new Vec3(0, 0.9, 0))).length(), stars);
            return raw <= 0 ? 0 : DiveForecast.afterArmor(raw, me.armor, me.toughness, 0, b.epf, me.resistance);
        }
        if (d > Blast.radius(power)) return 0;
        double open = Blast.damage(d, power, 1, b.difficulty, me.armor, me.toughness, b.epf, me.resistance);
        if (!exposure || open <= 0) return open;
        return Blast.damage(d, power, b.exposure(centre, feet), b.difficulty, me.armor, me.toughness, b.epf, me.resistance);
    }

    /** 这名看得见、在空中、持锤（或刚见过锤）的俯冲者按弹道推演会不会砸到站在 at、速度 vel 的自己（滑翔者取任一 tick 换甲下砸的最早接触，从看到的那一帧起算）；不会为 null */
    public static Smash smash(Snapshot s, Snapshot.ThreatView t, Vec3 at, Vec3 vel, boolean onGround) {
        if (!DiveForecast.armed(t)) return null;
        var me = DiveForecast.Body.moving(at, vel, onGround ? at.y() : DiveForecast.support(s), !onGround && s.self.gliding,
                !onGround && s.self.gliding ? DiveForecast.GLIDE_HEIGHT : DiveForecast.HEIGHT);
        var f = DiveForecast.incoming(s, t, t.observedFall).against(t, me, onGround, true);
        if (!f.threat()) return null;
        return new Smash(t, f.etaMin(),
                DiveForecast.received(s.self, f.fallAtMin(), t.glint, 1));
    }

    /** 会砸到自己的俯冲者与他的推演；pain = 砸中掉多少血 */
    public record Diver(Snapshot.ThreatView view, DiveForecast.Forecast contact, double pain) {
        /** 换过护甲（穿上翅膀）以后砸中掉多少血 */
        public double pain(Snapshot s, Snapshot.Armor change) {
            return DiveForecast.received(s.self, contact.fallAtMin(), view.glint, 1, change);
        }
    }

    /** 最先砸到的那名俯冲者（同时到取疼的）；没有为 null */
    public static Diver diver(Snapshot s) {
        Diver best = null;
        DiveForecast.Body me = null;
        for (var v : s.threats) {
            if (!DiveForecast.armed(v)) continue;
            if (me == null) me = DiveForecast.defender(s);
            var hit = DiveForecast.incoming(s, v, v.observedFall).against(v, me, s.self.onGround, true);
            if (!hit.threat()) continue;
            double pain = DiveForecast.received(s.self, hit.fallAtMin(), v.glint, 1);
            if (best == null || hit.etaMin() < best.contact.etaMin()
                    || hit.etaMin() == best.contact.etaMin() && pain > best.pain) best = new Diver(v, hit, pain);
        }
        return best;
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
        else if (hit) readyIn = Math.max(0, t.cooldown() - swingAgo);
        else if (t.estCooldown >= 1f) readyIn = 0;
        else readyIn = t.estCooldown > 0 ? swingAgo * (1 / t.estCooldown - 1) : Double.POSITIVE_INFINITY;
        double open = Math.max(reachIn, readyIn);
        if (!Double.isFinite(open)) return 0;
        double spread = 1 + (Float.isFinite(t.swingInterval) ? t.swingSpread : 0);
        return Math.max(0, Math.min(1, 0.5 + (window - open) / (2 * spread)));
    }
}
