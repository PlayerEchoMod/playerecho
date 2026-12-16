package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Situation;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Steer;

import java.util.List;

/**
 * 撞墙松键（pvp_skills_0806.md §4，参考 VexBot MeleeWallGuard）：近战中（情境 ENGAGE、有目标）着地、快照说前方 wallGuard.probe 格处
 * 脚格与头格都实心（Snapshot.SelfView.wallAhead）时，这一 tick 不按前进：Move 去掉 W，Steer 去掉沿朝向向前的分量；侧移、后退照常。
 * 只改按键，不碰速度（I5）。不是技能：挂在仲裁之后、写输入之前（SoldierHost.Soldier.write），近战各技能与旧近战段的移动都经过这里。
 * ESCAPE 以上（逃生、下高处、落地保护）的移动、带离地计划的移动、走下边缘（Drop）不过滤。
 */
public final class WallGuard {
    /** Steer 去掉向前分量后剩下的不到原长的这一比例时整个松开（剩一点横向会被量化成整格侧移键，不是原来的意思） */
    static final double KEEP_MIN = 0.25;

    private WallGuard() {}

    /** 这一 tick 要不要过滤 */
    public static boolean applies(Snapshot s) {
        return s.self.onGround && s.self.wallAhead && s.situation == Situation.ENGAGE && s.target() != null;
    }

    /** 过滤仲裁结果里的移动键（就地改），返回改了几捆 */
    public static int apply(Snapshot s, List<Intent> granted) {
        if (!applies(s)) return 0;
        int n = 0;
        for (Intent it : granted) {
            if (!governs(it)) continue;
            Object v = it.get(Channel.MOVE_PLANAR), w = deflect(v, s.self.yaw);
            if (w == v) continue;
            it.put(Channel.MOVE_PLANAR, w);
            n++;
        }
        return n;
    }

    /** 这捆申请的移动归近战走位管：有 MOVE_PLANAR、band < ESCAPE、没有离地计划（Drop 不是 Move / Steer，deflect 原样放过） */
    static boolean governs(Intent it) {
        return it.has(Channel.MOVE_PLANAR) && it.band().value < Band.ESCAPE.value && it.plan() == null;
    }

    /**
     * 近战要守的脚下格高（melee_edge_1207 §2.3）：已经在打这个目标时 = 目标脚下格高，否则 NaN。宿主写进 BotInput.guard.holdY。
     * 「在打」= 打法在近战段、目标水平距离 ≤ 触及 REACH_PRESS + 进场余量 CATCH_UP（SprintHit），且有一捆 governs 的非 Drop 移动由近战族（近战技能（按 underlying 认，
     * 挂载时有包装）或近战族打法）申请，或者没有任何一捆申请移动（只剩冲势，melee_edge_1207 §6.3）；
     * 更远是追击段，追下台阶、越沟不收回程代价
     */
    public static double holdY(Snapshot s, List<Intent> granted) {
        if (s == null || s.target() == null || !s.fight.melee()) return Double.NaN;
        Snapshot.EnemyView t = s.target();
        if (Math.hypot(t.pos.x() - s.self.pos.x(), t.pos.z() - s.self.pos.z()) > SprintHit.REACH_PRESS + SprintHit.CATCH_UP) return Double.NaN;
        boolean legs = false;
        for (Intent it : granted) {
            if (governs(it) && meleeOwner(s, it) && !(it.get(Channel.MOVE_PLANAR) instanceof io.github.noncontextual.playerecho.brain.core.Drop)) return Math.floor(t.pos.y() + 0.01);
            legs |= it.has(Channel.MOVE_PLANAR);
        }
        return legs ? Double.NaN : Math.floor(t.pos.y() + 0.01);
    }

    /** 诊断（debug 类别 ledge）：holdY 为什么是 NaN */
    public static String holdWhy(Snapshot s, List<Intent> granted) {
        if (s == null) return "noSnap";
        if (s.target() == null) return "noTarget";
        if (!s.fight.melee()) return "notMelee";
        Snapshot.EnemyView t = s.target();
        double d = Math.hypot(t.pos.x() - s.self.pos.x(), t.pos.z() - s.self.pos.z());
        if (d > SprintHit.REACH_PRESS + SprintHit.CATCH_UP) return String.format(java.util.Locale.ROOT, "far%.1f", d);
        StringBuilder b = new StringBuilder("own");
        for (Intent it : granted) if (it.has(Channel.MOVE_PLANAR))
            b.append(':').append(it.owner() instanceof io.github.noncontextual.playerecho.brain.skill.SkillRun r ? r.skill.id() : String.valueOf(it.owner()))
                    .append('/').append(it.band()).append(it.plan() == null ? "" : "+plan").append(meleeOwner(s, it) ? "" : "!m=" + (it.owner() instanceof io.github.noncontextual.playerecho.brain.skill.SkillRun r ? r.skill.getClass().getName() : "-"));
        return b.append("|style=").append(s.fight.style).toString();
    }

    /** 申请方是近战族：本包的近战技能（解开挂载包装看），或写 fight 的近战族打法本身（Approach 的接近 / 交战走位记在打法名下，fight.style = 打法 id） */
    static boolean meleeOwner(Snapshot s, Intent it) {
        return it.owner() instanceof io.github.noncontextual.playerecho.brain.skill.SkillRun r
                && (r.skill.underlying().getClass().getPackageName().equals(WallGuard.class.getPackageName()) || r.skill.id().equals(s.fight.style));
    }

    /** 去掉向前的部分；没有向前的部分（或不是 Move / Steer）原样返回同一个对象 */
    static Object deflect(Object v, float yaw) {
        if (v instanceof Move m) return m.forward() > 0 ? new Move(0, m.strafe()) : m;
        if (!(v instanceof Steer st)) return v;
        double r = Math.toRadians(yaw), fx = -Math.sin(r), fz = Math.cos(r);
        double along = st.dx() * fx + st.dz() * fz;
        if (along <= 1e-9) return st;
        double dx = st.dx() - along * fx, dz = st.dz() - along * fz;
        if (Math.hypot(dx, dz) < KEEP_MIN * Math.hypot(st.dx(), st.dz())) return Move.NONE;
        return new Steer(dx, dz);
    }
}
