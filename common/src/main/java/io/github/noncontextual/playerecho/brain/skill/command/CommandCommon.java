package io.github.noncontextual.playerecho.brain.skill.command;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.AttackAtom;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;

/**
 * 指令技能每 tick 的公共部分（每兵一份，各指令技能共用）：收盾、登记足迹、只自卫、听令停顿（prelude），脱困（unstuck，赶路的技能在体内调）。
 * 只自卫时不听令（follow 里听令跳过只自卫）；只自卫照常脱困（legacy_migration 裁决 8：牵引区外只还手归队卡住照常脱困）
 */
public final class CommandCommon {
    /** 只自卫出手的冷却线（原版攻击冷却读数，AI 助手代定）；冷却没到不点，免得空挥 */
    static final float DEFEND_READY = 0.9f;
    /** 打中后到冷却再到了之前，只自卫看目标的 LOOK 让给同一 owner 的赶路看路（subPriority 低一档）：边走边打时照旧看路，站着时转向攻击者 */
    static final int DEFEND_LOOK_SUB = -1;
    /** 还手的看向（Glance）压过赶路看路（同 owner 赶路看路是 subPriority 0）与同在 COMMAND 档的闲置环顾（Idle，0） */
    static final int DEFEND_GLANCE_SUB = 1;

    @FunctionalInterface
    public interface Approach {
        boolean tick(io.github.noncontextual.playerecho.brain.skill.SkillRun run,
                     io.github.noncontextual.playerecho.brain.skill.SkillContext c, IntentSink out);
    }

    final NavPort nav;
    final Approach approach;
    /** 这一 tick 的观察里只自卫的单击确认打中了（攻击原子回 DONE）；每次 defend 用完清掉 */
    private boolean landed;
    private final AttackAtom defend = new AttackAtom(r -> landed |= r.done());
    private final Glance glance = new Glance();
    /** 调试钩子（-PgtDebug 时由宿主装，打印只自卫还手的每 tick 条件） */
    public static java.util.function.Consumer<String> DEBUG;

    public CommandCommon(NavPort nav) { this(nav, null); }

    public CommandCommon(NavPort nav, Approach approach) {
        this.nav = nav;
        this.approach = approach;
    }

    /** 身体卡住时脱困（旧 act() 的 Navigator.unstick，朝阵位）。true = 这一 tick 在脱困 */
    public boolean unstuck(IntentOwner o, Snapshot s) {
        return nav.unstick(o, s.command.anchor());
    }

    /** 收盾、登记足迹、只自卫、听令停顿；true = 这一 tick 站住听喊话，技能不再动腿（应呼救要跑过去时不站住，腿交给 CommandSkill 的 answer） */
    public boolean prelude(IntentOwner o, Snapshot s, IntentSink out) {
        // 仪态按着右键时手归姿态车道（举盾 = 右键长按 + 副手盾，stance_v3 §4）；旧 follow：COMMAND 的收盾会每隔一 tick 抢在闲置前面。
        // 闲着（idle.on 且不只环顾）时手归 IdleShield：这里收盾会在举起后下一 tick 抢先松掉、再被仲裁的松手不应期挡 5 tick，
        // 盾 1 tick 举、6 tick 放地闪（ac_idle_shield）。没人按住的盾仲裁默认松
        boolean idleHands = s.idle.on && !s.idle.lookOnly;
        if (s.ceremony.settings.right() == io.github.noncontextual.playerecho.brain.core.Ceremony.Press.NONE && !idleHands) nav.lowerShield(o);
        nav.footprints();
        if (s.targetFacts.defendOnly()) {
            defend(o, s, out);
            return false;
        }
        Vec3 heard = nav.callout();
        if (heard == null || nav.calloutRun() != null) return false;
        nav.face(o, new Vec3(heard.x(), heard.y() + 1.5, heard.z()));
        return true;
    }

    /**
     * 归队途中只自卫（brain_v3_target §2.5 / §3 combatDefendOnly 行）：目标层给的目标（只自卫过滤后只剩够得着、近期打过我的攻击者）看得见、在触及内时，
     * 看它（压过赶路看路直到打中，打中后让回看路到冷却再到了，见 Glance）并在冷却到了、准星在它身上时点左键（攻击原子）。走路不停
     */
    void defend(IntentOwner o, Snapshot s, IntentSink out) {
        Snapshot.EnemyView t = s.target();
        defend.observe(s);
        boolean hitLanded = landed;
        landed = false;
        boolean engage = s.targetFacts.id() >= 0 && t != null && t.id == s.targetFacts.id() && t.visible && t.inReach;
        boolean ready = s.self.attackProgress >= DEFEND_READY && !s.self.usingItem;
        boolean outranks = engage && glance.outranks(ready, hitLanded);
        Intent hit = engage && ready ? defend.click(s, o, t, Button.CLICK, AttackAtom.Basis.CROSSHAIR) : null;
        // 诊断（11-07 回归修复：AC-LEASH hold 还手没打着时分清是没转过去（yawErr）、看向没压过（glance）还是原子没点（click））
        if (DEBUG != null) DEBUG.accept(String.format(java.util.Locale.ROOT, "[defend] t%d facts=%d target=%s vis=%s reach=%s dist=%.2f prog=%.2f using=%s yawErr=%.0f glance=%s click=%s",
                s.tick, s.targetFacts.id(), t == null ? "-" : String.valueOf(t.id), t != null && t.visible, t != null && t.inReach, t == null ? -1.0 : t.dist, s.self.attackProgress, s.self.usingItem,
                t == null ? -1.0 : yawError(s.self, t.eye), outranks, hit != null));
        if (!engage) return;
        out.submit(Intent.of(o).put(Channel.LOOK, new Aim(t.eye)).subPriority(outranks ? DEFEND_GLANCE_SUB : DEFEND_LOOK_SUB));
        if (hit != null) out.submit(hit);
    }

    /** 自身朝向与指向 at 的水平夹角（度，原版 yaw：朝向 = (−sin, cos)） */
    static double yawError(Snapshot.SelfView self, Vec3 at) {
        double want = Ballistics.yawTo(at.x() - self.pos.x(), at.z() - self.pos.z());
        double d = Angles.wrapWithOffset(want - self.yaw);
        return Math.abs(d);
    }

    /**
     * 只自卫还手的看向（AC-FIX-R3-7，取代 AC-FIX-L1 的 6 tick 一瞥；AI 助手代定，11-05 夜，作者授权）：目标看得见、在触及内时看目标一律压过闲置 / 赶路看路，
     * 不等冷却，持续到打中或目标出触及（出触及时 defend 不提交看目标）；打中后让回看路，冷却再到了（下一下又要准星对上）再压过。
     * 理由：1 档瞄准 180° 转身约 13 tick，6 tick 一瞥转不到位，CROSSHAIR 口径的攻击原子一直不点。腿不受影响（只改 LOOK 的先后；
     * 赶路看路在此情形已被 ReturnDefenceLook 降档，边走边看路照旧）
     */
    static final class Glance {
        /** 上一下打中了、在让回看路（冷却再到了清掉） */
        private boolean yielded;

        /** 本 tick 看目标是否压过看路；调用方只在目标看得见、在触及内时问。ready = 冷却到了且没在用物品，landed = 上一次单击这一 tick 确认打中 */
        boolean outranks(boolean ready, boolean landed) {
            if (landed) yielded = true;
            else if (ready) yielded = false;
            return !yielded;
        }
    }
}
