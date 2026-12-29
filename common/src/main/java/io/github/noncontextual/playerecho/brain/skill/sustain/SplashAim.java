package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Mechanics;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.SplashPath;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;

/**
 * 往自己脚下扔喷溅药的落点检查（群 N35「喷药的时候如果在方块边缘会扔掉药水」，AC-SPLASH-EDGE-1）：SplashInvisibility、BuffSplash、仪式的 throwAtFeet 共用。
 * 瓶子从眼睛沿身体中心那一列往下掉，原版再给它 低头角的水平分量 × 0.5 与扔的人的水平速度；靠边潜行时中心可越出格边 0.3 格（碰撞箱挂着），
 * 这时瓶子落到下面那一层、喷不到自己。落不到脚下就先往碰撞箱压着的那一列挪（潜行，不掉下去），最多等 {@link #EDGE_WAIT} tick 再照扔
 */
public final class SplashAim {
    /** 落不到脚下时最多先挪这么久，之后照扔（总比一直不喷强） */
    public static final int EDGE_WAIT = 40;

    private SplashAim() {}

    private static final java.util.Set<Skill.Resource> HANDS = java.util.Set.of(Skill.Resource.HANDS, Skill.Resource.INVENTORY);

    static java.util.Set<Skill.Resource> requested(java.util.Set<Skill.Resource> declared, Snapshot s, boolean fetching) {
        if (fetching && s != null && SplashPath.moving(s)) return HANDS;
        if (s == null || !SplashPath.moving(s) || !s.buff.available(s.inv)) return declared;
        var hit = SplashPath.offer(s);
        return hit != null && hit.aligned() ? HANDS : declared;
    }

    static boolean canLand(Snapshot s) {
        return SplashPath.moving(s) ? SplashPath.offer(s) != null : inReach(s, false);
    }

    public static boolean inReach(Snapshot s, boolean up) {
        return !s.self.inWater || s.idle.spots != null && s.idle.spots.splashInReach(up, s.tick, s.self.pos);
    }

    /** 落不到脚下时该挪去的那一列中心；落得到（或宿主没给落点检查）为 null */
    public static Vec3 step(Snapshot s) {
        if (s.idle.spots == null) return null;
        Vec3 d = Mechanics.splashDrift(s, s.self.pitch);
        return s.idle.spots.splashStep(s.self.pos.x(), s.self.pos.y(), s.self.pos.z(), d.x(), d.z());
    }

    /** 这一 tick 因为落不到脚下而先不扔（since = 开始瞄准的 tick） */
    public static boolean waiting(Vec3 step, long now, long since) {
        return step != null && now - since < EDGE_WAIT;
    }

    /**
     * 仪态锁死手上（stance_v3 §4，作者 11-08「仪态锁死手上」）：主手归仪态时只能用选中格或 pinMask 允许的格（同 Arbiter.pin）上的药；
     * 药在别的格、只在背包（取上来也换不到手上）= 不换手去扔。slot = 药的快捷栏格（不在快捷栏 −1）
     */
    public static boolean handLocked(Snapshot s, int slot) {
        return s.mainHeld() && slot != s.inv.selected && (slot < 0 || (s.ceremony.pinMask >>> slot & 1) == 0);
    }

    /** 朝 at 那一列挪的方向键（按本 tick 的朝向换成前后 / 左右；低头时朝向不动） */
    public static Move toward(Snapshot s, Vec3 at) {
        return io.github.noncontextual.playerecho.brain.skill.MaceKit.toward(s, at.x() - s.self.pos.x(), at.z() - s.self.pos.z());
    }

    /** 往脚下扔药时的统一视角目标（BuffSplash / SplashInvisibility / CeremonyPosture 共用） */
    public static Aim feetLook(Snapshot s) {
        return Aim.steady(s.self.pos.add(new Vec3(0, 0.05, 0)));
    }

    /** 若处于边缘且仍在等待窗口内，返回需挪向的格心；否则 null */
    public static Vec3 activeEdgeStep(Snapshot s, long aimSince) {
        if (SplashPath.moving(s)) return null;
        Vec3 step = step(s);
        return waiting(step, s.tick, aimSince) ? step : null;
    }

    /** 统一抛投就绪判据：选中药格 + 低头到位 + 水平停稳（或过 settle 上限）+ 不在边缘等待 */
    public static boolean readyToThrow(Snapshot s, int slot, double minPitch, double settleTicks, long aimSince, Vec3 edgeStep) {
        if (SplashPath.moving(s)) {
            var hit = SplashPath.offer(s);
            return hit != null && hit.aligned() && s.inv.selected == slot && !s.self.usingItem && !s.descend.screenOpen;
        }
        boolean settled = settleTicks <= 0 || s.self.vel.horizontalLength() < 0.08 || s.tick - aimSince >= settleTicks;
        return s.inv.selected == slot && s.self.pitch >= minPitch && settled && edgeStep == null;
    }

    /** 喷溅药取药/瞄准期的腿部姿态意图：靠边时潜行挪回格心，水中保持跳跃上浮不沉水 */
    static Intent aim(Intent toss, Snapshot s) {
        return aim(toss, s, null);
    }

    static Intent aim(Intent toss, Snapshot s, java.util.function.Consumer<SplashPath.Hit> projected) {
        var hit = SplashPath.offer(s);
        if (hit == null) return toss.put(Channel.LOOK, feetLook(s));
        if (hit.aligned()) toss.acceptsAim(winner -> {
            var shared = SplashPath.shared(s, winner);
            if (shared == null) return false;
            if (projected != null) projected.accept(shared);
            return true;
        });
        return toss.put(Channel.LOOK, hit.look(s));
    }

    public static Intent stanceIntent(SkillRun run, Snapshot s, Vec3 edgeStep) {
        boolean step = edgeStep != null;
        return Intent.of(run)
                .put(Channel.MOVE_PLANAR, step ? toward(s, edgeStep) : new Move(0, 0))
                .put(Channel.JUMP, s.self.inWater)
                .put(Channel.SPRINT, false)
                .put(Channel.SNEAK, step);
    }
}
