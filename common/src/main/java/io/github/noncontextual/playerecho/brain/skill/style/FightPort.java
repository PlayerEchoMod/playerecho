package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;

/**
 * 打法与共用接近原子能用的宿主走法（s2_design S2b，职责表 A14–A30）：宿主实现 = fakesoldiers.NavService（同指令技能的 NavPort），按键经
 * SoldierHost.segment 交成 owner 的意图，<b>不带</b>命令赶路的行军收尾（marchLook / ReturnDefenceLook 只改 NavPort.travel 的意图，4(f)），
 * 打法自己的瞄准 LOOK 不被降档。各分支的寻路细节（接近点、门边站位、地形开关、留暴击、找人转头）仍是宿主的 Navigator 零件；单测用脚本实现
 */
public interface FightPort {
    @FunctionalInterface
    interface Draft {
        boolean commit(Runnable apply);
    }

    default Draft draft(SkillContext context) { return null; }

    /** 一个分支这一 tick 做了什么：phase = 写进 Snapshot.fight 的阶段（null = 不是近战阶段）；walk = 动了腿（走 / 跑 / 挖 / 搭）；stand = 故意站着（自报推进） */
    record Step(Snapshot.FightView.Phase phase, boolean walk, boolean stand) {
        public static final Step NONE = new Step(null, false, false);

        public static Step walk(Snapshot.FightView.Phase p) {
            return new Step(p, true, false);
        }

        public static Step stand(Snapshot.FightView.Phase p) {
            return new Step(p, false, true);
        }
    }

    /** 身体卡住时朝目标的估计位置脱困（A14，Navigator.unstick）；true = 这一 tick 在脱困 */
    boolean unstick(IntentOwner o);

    /** 追龙环格（A15，end_campaign §2.6：目标是龙且此刻够不着，弩打法按射得着判）：true = 这一 tick 在搭 / 走上环格 */
    boolean ring(IntentOwner o);

    /** 等高空龙（A16）：离命令目的地远先走过去（walk），否则看着龙站着（stand） */
    Step dragonWait(IntentOwner o, FightStyle.Motion motionKind);

    /**
     * 近战族的接近与交战（A23–A30，原 BotUnit.melee）：skirmish = 游击打法（后撤窗口开着时这一 tick 返回 RETREAT，按键由 {@link #retreatKeys} 交）；
     * wasEngaged = 上一 tick 在触及内交战（留暴击只在接近段判，B7）
     */
    Step melee(IntentOwner o, FightStyle.Motion motionKind, boolean skirmish, boolean wasEngaged);

    /** 弩打法（A18–A21，原 BotUnit.ranged）：装填 / 对准 / 齐射，打不了的那一 tick 顺手近战（裁决 5，返回近战的阶段） */
    Step crossbow(IntentOwner o, FightStyle.Motion motionKind, boolean wasEngaged);

    /** 游击后撤按键（A31）：拿武器、举盾、面朝目标按 RetreatDir 后撤；意图提到 COMMAND 档，压过同 tick 的近战零件（原命令段 band） */
    void retreatKeys(IntentOwner o);

    /** 寻路器在倒退搭路的中段（搭桥承诺，N3 §2.2） */
    boolean bridging();

    /** 寻路器这一 tick 在故意等（桥头排队、等让路）或在朝目标挖 / 搭路：推进契约登记为推进 */
    boolean working();

    /** 追击的最后一跳松了疾跑、还在空中（Navigator.critSetup，快照 host.chaseCrit：接近原子跑完后按本 tick 写，B4） */
    boolean chaseCrit();

    /** 脚本 / 未接宿主时的空实现 */
    FightPort NONE = new FightPort() {
        public boolean unstick(IntentOwner o) { return false; }
        public boolean ring(IntentOwner o) { return false; }
        public Step dragonWait(IntentOwner o, FightStyle.Motion motionKind) { return Step.NONE; }
        public Step melee(IntentOwner o, FightStyle.Motion motionKind, boolean skirmish, boolean wasEngaged) { return Step.NONE; }
        public Step crossbow(IntentOwner o, FightStyle.Motion motionKind, boolean wasEngaged) { return Step.NONE; }
        public void retreatKeys(IntentOwner o) {}
        public boolean bridging() { return false; }
        public boolean working() { return false; }
        public boolean chaseCrit() { return false; }
    };
}
