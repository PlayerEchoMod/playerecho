package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.DragonWait;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;

/**
 * 共用接近原子（s2_design S2b 第 1 条，职责表 A14 A15 A16 A24 A25 A26 A28 A29）：每兵一份，打法、弓的追射、锤打法的地面组共用；不是技能，不挂载。
 * 次序同改前 act() / melee()：带目标脱困 → 追龙环格 → 分支（等龙 / 近战：后撤窗口、看不见去找、栖龙站位、步态追打信息、留暴击、接近、交战）。
 * 走法经 {@link FightPort}（宿主 NavService，不带行军收尾）。每次跑完写 Snapshot.fight（谁跑的、阶段）与 host.chaseCrit（本 tick 寻路器状态），
 * 并记下：动腿的 tick（腿的占用、过渡续做、搭桥承诺只认真在走的那个打法）、站着 / 寻路器在等或挖搭的推进计数（推进契约 STEP）、交战的 tick（B7：下一 tick 的留暴击与游击窗口读）
 */
public final class Approach {
    private final FightPort port;
    private long movedAt = Long.MIN_VALUE / 2, heldAt = Long.MIN_VALUE / 2, engagedAt = Long.MIN_VALUE / 2;
    private long steps;
    private boolean searching;
    /** 上一次跑接近原子的技能实例（打法、弓、锤打法）：续做与承诺只认它 */
    private Object owner;
    /** 过渡续做中仲裁把腿给了别人（移动被拒）：不再续做，直到再被选中 */
    boolean legsLost;

    public Approach(FightPort port) {
        this.port = port == null ? FightPort.NONE : port;
    }

    public FightPort port() {
        return port;
    }

    /** 近战族（击退流 / 暴击流 / 游击）：脱困、追龙环格，然后接近 / 交战；游击的后撤窗口这一 tick 交后撤按键 */
    public FightPort.Step melee(IntentOwner o, SkillContext c, FightStyle who, boolean skirmish) {
        if (!usable(c)) return FightPort.Step.NONE;
        FightPort.Step p = prefix(o);
        if (p == null) {
            p = port.melee(o, who.motion(), skirmish, wasEngaged(c.snap.tick));
            if (p.phase() == Snapshot.FightView.Phase.RETREAT) port.retreatKeys(o);
        }
        return record(c, who, p);
    }

    /** 弩打法：脱困、追龙环格（按射得着判够不着），然后装填 / 对准 / 齐射（打不了的那一 tick 顺手近战） */
    public FightPort.Step crossbow(IntentOwner o, SkillContext c, FightStyle who) {
        if (!usable(c)) return FightPort.Step.NONE;
        FightPort.Step p = prefix(o);
        return record(c, who, p != null ? p : port.crossbow(o, who.motion(), wasEngaged(c.snap.tick)));
    }

    /** 等高空龙：脱困、追龙环格，然后走向命令目的地或看着龙等 */
    public FightPort.Step dragonWait(IntentOwner o, SkillContext c, FightStyle who) {
        if (!usable(c)) return FightPort.Step.NONE;
        FightPort.Step p = prefix(o);
        return record(c, who, p != null ? p : port.dragonWait(o, who.motion()));
    }

    /** 弓追射、锤地面组共用接近，只有选中 CrossbowStyle 才走弩分支。 */
    public FightPort.Step full(IntentOwner o, SkillContext c, FightStyle who) {
        if (!usable(c)) return FightPort.Step.NONE;
        FightPort.Step p = prefix(o);
        if (p == null) {
            Snapshot s = c.snap;
            if (!s.host.onFire && DragonWait.wanted(s)) p = port.dragonWait(o, who.motion());
            else p = port.melee(o, who.motion(), false, wasEngaged(s.tick));
        }
        return record(c, who, p);
    }

    /** 有目标、不是只自卫（只自卫还手归指令技能的公共部分，改前 act 的只自卫支不动腿） */
    static boolean usable(SkillContext c) {
        return c.snap.target() != null && !c.snap.combatDefendOnly;
    }

    /** 带目标脱困、追龙环格（先于各分支，A14 / A15）；都没做为 null */
    private FightPort.Step prefix(IntentOwner o) {
        if (port.unstick(o) || port.ring(o)) return new FightPort.Step(null, true, true);
        return null;
    }

    private FightPort.Step record(SkillContext c, FightStyle who, FightPort.Step p) {
        Snapshot s = c.snap;
        long t = s.tick;
        owner = who;
        s.fight.set(who.id(), p.phase());
        s.host.chaseCrit = port.chaseCrit();
        if (p.walk()) movedAt = t;
        if (p.phase() == Snapshot.FightView.Phase.ENGAGE) engagedAt = t;
        else if (p.walk() || p.stand()) heldAt = t;
        boolean atSearchPoint = p.stand() && p.phase() == Snapshot.FightView.Phase.SEEK;
        if (atSearchPoint ? !searching : p.stand() || port.working()) steps++;
        searching = atSearchPoint;
        return p;
    }

    /** who 这一 tick 或上一 tick 用接近原子动过腿 */
    public boolean moving(Object who, long tick) {
        return owner == who && movedAt >= tick - 1;
    }

    /** 这一 tick 或上一 tick 有打法在接近原子的非交战阶段占着腿（走 / 故意站着；SkillClaims holds 的事实） */
    public boolean held(long tick) {
        return heldAt >= tick - 1;
    }

    /** 上一 tick 在触及内交战（B7：留暴击只在接近段判、游击窗口在交战后开） */
    public boolean wasEngaged(long tick) {
        return engagedAt == tick - 1;
    }

    public Object owner() {
        return owner;
    }

    /** 推进契约的自报进度：到达搜索点只记一次，其余故意站立、寻路等待或挖搭每 tick 记一步 */
    public long steps() {
        return steps;
    }

    /** 推进契约判卡死：放下占用（不提交意图） */
    public void forceEnd() {
        movedAt = heldAt = Long.MIN_VALUE / 2;
        legsLost = false;
    }
}
