package io.github.noncontextual.playerecho.brain.core;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 战中风格漂移（design/mace_defence_drift_design.md Part B）：每兵一份，每 tick 从看得见的状态算 s ∈ [−1, 1]（s &gt; 0 偏进攻），
 * 只在决策点读：候选权重 × exp(k·s·tag) 再归一（{@link #weigh}），回血线 healAt.enter 平移 −2·s·k（{@link #healShift}）。
 * 不加新行为、不新增决策点；k = 0 时两处都返回原值（同一对象 / 0），trace 逐位不变。
 * <p>
 * 对手血估计 Ĥ（含吸收）只用看得见的线索：受伤动画上升沿（我刚打中 → 按我的武器 / 暴击 / 他看得见的护甲估这一下；别人打的 → 次数 × 均值），
 * 看见他吃完东西 +4 / 吸收 +4，档 3 不受伤每 80 tick +1；看见他爆图腾 → Ĥ = 1 + 吸收 8（AC-DRIFT-4②，0.8.0 part 8）。
 */
public final class StyleDrift {
    /** 交战结束（目标丢失）多少 tick 后 s 回 0 */
    public static final int LOST = 200;
    /** 别人打的一下按这个伤害估 */
    static final double OTHER_HIT = 5;

    private double s, a, hHp = 20, hAbs, c;
    private int prevHurt, sinceHurt, eatTicks, myHits, lost = LOST + 1;
    private int targetId = -1;
    private long lastMyHit = Long.MIN_VALUE, lastPop = Long.MIN_VALUE;
    private double sStar;

    public double s() {
        return s;
    }

    public double sStar() {
        return sStar;
    }

    /** 对手血估计（含吸收） */
    public double hEst() {
        return hHp + hAbs;
    }

    /** 没线索时按满血、有线索时按 Ĥ（按可信度 c 混合）；活着的人至少按 FOE_MIN（Ĥ 不知道保护附魔，会估低） */
    public double foeEhp() {
        return Math.max(FOE_MIN, c * hEst() + (1 - c) * 20);
    }

    static final double FOE_MIN = 4;
    /** 看见他手里不是武器、低头超过这个角度 = 往脚下扔药，按治疗 II 估 */
    static final double SPLASH_PITCH = 60;
    /** 脚下一瓶治疗 II 回的血（原版瞬间治疗 II） */
    public static final double SPLASH_HEAL = 8;
    private boolean splashing;

    /**
     * 每 tick 一次（Brain 建完快照之后）。tier = 本兵 tier.drift（只影响 Ĥ 的估计质量），tau = drift.tau（tick）
     */
    public void update(Snapshot snap, int tier, double tau) {
        Snapshot.SelfView me = snap.self;
        Snapshot.EnemyView t = snap.target();
        lost = t != null && t.visible ? 0 : Math.min(lost + 1, LOST + 1);
        if (t != null && t.id != targetId) {
            targetId = t.id;
            hHp = 20;
            hAbs = 0;
            c = 0;
            prevHurt = 0;
            sinceHurt = 0;
            eatTicks = 0;
            splashing = false;
            myHits = 0;
            a = 0;
            lastPop = Long.MIN_VALUE;
        }
        if (snap.report.hitEntity && t != null && snap.report.hitId == t.id) {
            lastMyHit = snap.tick;
            myHits++;
        }
        if (me.hitsInRow > 0) myHits = 0;
        if (t != null && t.visible) observe(snap, t, tier);
        else c *= 0.98;
        double h = me.hp + me.absorption;
        double hpT = clamp((h - 12) / 8, -1, 1);
        double diffT = tier <= 0 || t == null ? 0 : clamp((h - hEst()) / 8, -1, 1) * c;
        double comboT = me.hitsInRow >= 3 ? 1 : 0;
        double chaseT = clamp(-a, 0, 1);
        sStar = lost > LOST ? 0 : star(hpT, diffT, comboT, chaseT);
        s += (sStar - s) / Math.max(1, tau);
    }

    /** B2 的 s*（可单测） */
    public static double star(double hpT, double diffT, double comboT, double chaseT) {
        return clamp(0.35 * hpT + 0.35 * diffT - 0.5 * comboT + 0.2 * chaseT, -1, 1);
    }

    private void observe(Snapshot snap, Snapshot.EnemyView t, int tier) {
        c *= 0.995;
        double x = 0;
        // 逼近分数：他的径向速度朝我 > 0.1 = +1、远离 = −1；我连续命中 ≥ 2 = +0.8；看见他在吃 = −1.2（VexBot ADAPTIVE 的结构）
        Vec3 rel = t.pos.sub(snap.self.pos);
        double len = Math.hypot(rel.x(), rel.z());
        double vr = len < 1e-6 ? 0 : -(t.estVel.x() * rel.x() + t.estVel.z() * rel.z()) / len;
        if (vr > 0.1) x = 1;
        else if (vr < -0.1) x = -1;
        if (myHits >= 2) x = 0.8;
        if (t.eating) x = -1.2;
        a = 0.97 * a + 0.03 * x;
        if (tier <= 0) {
            prevHurt = t.hurtTime;
            return;
        }
        boolean edge = t.hurtTime > prevHurt;
        prevHurt = t.hurtTime;
        if (edge) {
            boolean mine = snap.tick - lastMyHit <= t.viewDelay + 2;
            double dmg;
            if (tier == 1) dmg = 4;
            else if (mine) dmg = DiveForecast.afterArmor(weapon(snap.self.mainHandClass) * (snap.self.prevAttack == Snapshot.AttackKind.CRIT ? 1.5 : 1),
                    t.armor, t.toughness, 0, 0, -1);
            else dmg = OTHER_HIT;
            double fromAbs = Math.min(hAbs, dmg);
            hAbs -= fromAbs;
            hHp = Math.max(0, hHp - (dmg - fromAbs));
            sinceHurt = 0;
            c = tier == 1 ? 0.5 : 1;
        } else {
            sinceHurt++;
            if (tier >= 3 && sinceHurt % 80 == 0) hHp = Math.min(20, hHp + 1);
        }
        // 看见爆图腾（原版：血量置 1、吸收 II 5 秒 = 8 点吸收）：覆盖同 tick 受伤上升沿的估计
        if (t.totemPopAt != Long.MIN_VALUE && t.totemPopAt > lastPop) {
            lastPop = t.totemPopAt;
            hHp = 1;
            hAbs = 8;
            c = 1;
        }
        boolean down = t.mainHandClass == null && !t.eating && t.onGround && t.pitch >= SPLASH_PITCH;
        if (splashing && !down && tier >= 2) {
            hHp = Math.min(20, hHp + SPLASH_HEAL);
            c = 1;
        }
        splashing = down;
        if (t.eating) {
            eatTicks++;
        } else {
            // 看见吃完（吃了 ≥ 30 tick 后放下）：金苹果按 +4 / 吸收 +4 估
            if (eatTicks >= 30 && tier >= 2) {
                hHp = Math.min(20, hHp + 4);
                hAbs = 4;
                c = 1;
            }
            eatTicks = 0;
        }
    }

    /** 武器类别的基础伤害（看自己手里的东西，自己知道） */
    static double weapon(String cls) {
        return Mechanics.baseDamage(cls);
    }

    /**
     * B3：w × exp(k·s·tag)，tag 取习惯 drift.tags.&lt;table&gt;.&lt;候选&gt;（缺省 0）。ks = k·s；ks = 0 时返回同一个 Map（逐位不变）。
     * 归一交给抽签方（按相对权重抽）
     */
    public static Map<String, Double> weigh(Map<String, Double> w, double ks, HabitNumbers h, String table) {
        if (ks == 0 || w.isEmpty() || h == null) return w;
        Map<String, Double> out = new LinkedHashMap<>(w);
        out.replaceAll((cand, v) -> {
            double tag = h.num("drift.tags." + table + "." + cand.replace(':', '_'), 0);
            return tag == 0 ? v : v * Math.exp(ks * tag);
        });
        return out;
    }

    /** healAt.enter 平移后的值：enter − 2·s·k，截到 [10, 14]（作者 11-04：低于 10 必开吃）；k·s = 0 时原值 */
    public static double healShift(double enter, double s, double k) {
        double ks = s * k;
        if (ks == 0) return enter;
        return Math.max(10, Math.min(14, enter - 2 * ks));
    }

    static double clamp(double v, double lo, double hi) {
        return v < lo ? lo : Math.min(v, hi);
    }
}
