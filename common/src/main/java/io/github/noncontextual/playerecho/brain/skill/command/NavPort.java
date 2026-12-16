package io.github.noncontextual.playerecho.brain.skill.command;

import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.Vec3;

/**
 * 指令技能能用的寻路与宿主事实（brain_v3_target §2.8：X2 组件经 NavService 给技能，技能不碰寻路器内部）。宿主实现 = fakesoldiers.NavService；
 * 带 owner 的调用写下的按键由宿主交成 owner 的意图（同 WebEscape 的砍网）。单测用脚本实现
 */
public interface NavPort {
    /** 放下没人要的盾（闲置举盾仪式要时不调） */
    void lowerShield(IntentOwner o);

    /** 登记首领足迹：站在阵位上不走时也记，首领起步之前走过的格也要有 */
    void footprints();

    /** 听到小队喊话时攻击者所在的位置（脚底）；没在听为 null */
    Vec3 callout();

    /**
     * 应呼救要跑去的点（喊话那一刻攻击者的位置，first_principles_1104 C9）：离得远、还没跑到时非 null；为 null 时听令照旧站住转头看 callout()
     */
    default Vec3 calloutRun() {
        return null;
    }

    /** 应呼救跑向 dest（疾跑寻路，不挂首领行程 / 足迹 / 接力；收尾同 travel 的行军看路） */
    default void run(IntentOwner o, Vec3 dest) {
        travel(o, dest, true);
    }

    /** 转头看 at（听令停顿） */
    void face(IntentOwner o, Vec3 at);

    /** 身体卡住时脱困（朝 toward）；true = 这一 tick 在脱困，别的移动不做 */
    boolean unstick(IntentOwner o, Vec3 toward);

    /** 身体此刻被困（无副作用；闲置的「站住」按它判可行，没命令的兵也脱困） */
    default boolean trapped() {
        return false;
    }

    /** 首领过了门时自己该走进的门格（只有领袖锚点跟过门、装备托管中不跟）；不跟为 null */
    Vec3 portalGate();

    /** 已站在门框里（等原版传送） */
    boolean insidePortal();

    /** 走进门格（精确目标，不搭首领行程） */
    void enterPortal(IntentOwner o, Vec3 gate);

    /**
     * 按命令赶路去阵位：首领行程（精确目标 / 首领脚下格 / 搭上去编号）、行军步态与看路、首领足迹（追猎不挂）、接力目的地（跟随首领时），
     * 改地形按命令赶路的规则；dest = 命令层的阵位。收尾 = 行军看路（compose 行军降档、按看路方向的世界方向走）与只自卫还手时保住赶路方向（ReturnDefenceLook）
     */
    void travel(IntentOwner o, Vec3 dest, boolean sprint);

    /** 走向一点（寻路器，不挂首领行程与足迹；补给盒回程 / 捡远处的东西由这两个技能自己调，legacy_migration S1） */
    void walk(IntentOwner o, Vec3 dest);

    /** 寻路器这一 tick 在故意等（桥头排队、等让路）：推进契约登记为推进，不判卡死 */
    boolean waiting();

    /** 寻路器手上的完整路已走到头、按到了站着（没在搜 / 直走 / 重找 / 没路等待）；调完 travel 后问 */
    default boolean pathSpent() {
        return false;
    }

    /** 在倒退搭路的中段（搭桥承诺，N3 §2.2） */
    boolean bridging();

    /** 这一 tick 旧近战段在出门（leavePortal，载体车道拆出前）：指令技能这一 tick 不动 */
    boolean leavingPortal();

    /** 末地门边平台：dest 在返回门的收活范围内（end_campaign §2.6） */
    boolean ringSite(Vec3 dest);

    /** 坑底走上已有碗沿的脚点；不是建造活，不适用为 null。 */
    default Vec3 ringEntry() {
        return null;
    }

    /** 精确走上已有碗沿，禁止挖放；不能经 buildTo 或首领台面补缝。 */
    default void walkRingEntry(IntentOwner o, Vec3 entry) {
        walk(o, entry);
    }

    /** 这名兵现在该补的环格（方块坐标）；没活为 null */
    Vec3 ringJob();

    /** 同一环格搭多少 tick 还没搭上就封掉 */
    int ringStall();

    /** 对自己封掉这一环格 */
    void ringBan(Vec3 cell);

    /** 精确目标走上这一环格，下面空着就搭 */
    void buildTo(IntentOwner o, Vec3 cell);

    /** 写停顿状态（Idle 姿态读）；why = 调试用的分支名 */
    void pause(Pause p, String why);
}
