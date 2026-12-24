package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.DragonWait;
import io.github.noncontextual.playerecho.brain.core.FormationKind;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.melee.Footwork;

/**
 * 近战族打法（击退流 / 暴击流 / 游击，s2_design S2b）：共用接近原子的近战分支（脱困、环格、后撤窗口、看不见去找、栖龙站位、接近、交战）。
 * 出手是 engage（MainSlot）等零件挂载，读本打法写的 Snapshot.fight。可行性：有目标、不是只自卫、不是够不着的高空龙（着火时照打，同改前 act）、阵型与本打法相符。
 * 武器不进可行性：空手也能打
 */
abstract class MeleeFamily extends StyleBase {
    /** 走位的打法（A35：Footwork.style 读当前打法）；null = 不改（游击沿用最近一次开始的出手） */
    private final String footStyle;
    private Footwork footwork;

    MeleeFamily(StyleDecl decl, String footStyle) {
        super(decl);
        this.footStyle = footStyle;
    }

    /** 接上本兵的走位状态（宿主建脑时） */
    public MeleeFamily footwork(Footwork f) {
        footwork = f;
        return this;
    }


    /**
     * 近身防抖选择锁（docs/design/unified_attack_utility_1209.md §2.3）：
     * 仅在近身交战（触及内或 6 格内）锁定击退/暴击流，敌人拉远后自动释放，避免并层后死锁远程/矿车
     */
    static boolean holdCloseMelee(Snapshot s) {
        var t = s == null ? null : s.target();
        if (t == null) return false;
        return t.inReach || t.dist <= 6.0;
    }

    /** W4-B */
    @Override
    public double commitment(SkillContext c) {
        return Math.max(super.commitment(c), ready(c) && SwitchCost.keepMelee(c.snap) ? 1 : 0);
    }

    abstract boolean skirmish();

    @Override public Motion motion() { return skirmish() ? Motion.DEFAULT : Motion.MELEE; }

    @Override public boolean yieldsHold(Snapshot s) {
        return s.target() != null && (!s.target().inReach || s.self.attackProgress < 0.75f);
    }

    @Override
    public boolean ready(SkillContext c) {
        return c.snap.standardMelee() && reachable(c.snap) && skirmish(c.snap) == skirmish();
    }

    @Override
    FightPort.Step run(SkillRun r, SkillContext c) {
        if (footwork != null && footStyle != null) {
            footwork.style(footStyle);
            footwork.observeMelee(c,footStyle);
        }
        return approach.melee(r, c, this, skirmish());
    }

    @Override public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        Status result = super.tick(r,c,out);
        if (footStyle != null && footwork != null && footwork.waitTick() == c.snap.tick) {
            footwork.waitOwner(r);
        }
        return result;
    }

    @Override public void denied(SkillRun r, Intent i) {
        super.denied(r,i);
        if (footwork != null && i.get(Channel.MOVE_PLANAR) == Move.NONE) footwork.releaseWait();
    }

    /** 近战族共同的可行性：有目标、不是只自卫、不是要站着等的高空龙 */
    static boolean reachable(Snapshot s) {
        return s.target() != null && !s.combatDefendOnly && !(DragonWait.wanted(s) && !s.host.onFire);
    }

    /** 阵型 = 游击（命令参数，v3_contracts §1.3；现写死各自为战，作者 Q1） */
    static boolean skirmish(Snapshot s) {
        return s.command != null && FormationKind.SKIRMISH.name().equalsIgnoreCase(s.command.formation());
    }
}
