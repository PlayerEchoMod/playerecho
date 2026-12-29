package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.data.Perfect;
import io.github.noncontextual.playerecho.brain.core.Mechanics;
import io.github.noncontextual.playerecho.brain.core.Range;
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
abstract class MeleeFamily extends StyleBase implements FightStyle.Walking {
    /** 走位的打法（A35：Footwork.style 读当前打法）；null = 不改（游击沿用最近一次开始的出手） */
    private final String footStyle;
    private Footwork footwork;

    MeleeFamily(StyleDecl decl, String footStyle) {
        super(decl);
        this.footStyle = footStyle;
    }

    /** 走过去砍一样多；走位只顺着一种出手，那种出手比另一种少拿的扣掉 */
    @Override public double value(SkillContext c) {
        if (c.snap.target() == null) return Double.NaN;
        double ground = ShotValue.comparing(c.snap) ? ShotValue.walk(c.snap) : AttackUtility.ground(c.snap);
        return footwork == null || footStyle == null ? ground : ground - footwork.behind(footStyle, c.snap);
    }

    /** FOLLOWHIT1228 */
    @Override public double followUp(SkillContext c, Footing.Scene scene) {
        var s = c.snap;
        var foe = s.target();
        if (!ready(c) || foe == null || !foe.visible || s.inv.bestMeleeDmg <= 0 && !Perfect.on(c.habit)) return 0;
        // 没有武器就用拳头，挨打的人 10 tick 才吃得下一下
        double cooldown = s.inv.bestMeleeDmg > 0 ? s.inv.bestMeleeCd : Primitives.HURT_TICKS;
        int ready = Mechanics.ticksToReady(s.self.attackProgress, s.self.attackPerTick, 1);
        if (scene.busy() > 0) ready = Math.max(ready, scene.busy() + (int) Math.ceil(cooldown));
        return AttackUtility.strikeAfter(s, scene, ready, 0, Range.MELEE_REACH,
                NeedValue.strike(s, foe), cooldown, null);
    }

    /** 接上本兵的走位状态（宿主建脑时） */
    public MeleeFamily footwork(Footwork f) {
        footwork = f;
        return this;
    }

    /** W4-B */
    @Override
    public boolean holdsSelection(SkillContext c) {
        return !ShotValue.comparing(c.snap) && ready(c) && SwitchCost.keepMelee(c.snap);
    }

    abstract boolean skirmish();

    @Override public Motion motion() { return skirmish() ? Motion.DEFAULT : Motion.MELEE; }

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
