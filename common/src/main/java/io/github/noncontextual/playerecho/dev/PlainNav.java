package io.github.noncontextual.playerecho.dev;

import io.github.noncontextual.playerecho.move.AllyBlocks;
import io.github.noncontextual.playerecho.move.ClimbQueue;
import io.github.noncontextual.playerecho.move.Navigator;
import io.github.noncontextual.playerecho.unit.BotUnit;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.brain.BrainSystem;
import io.github.noncontextual.playerecho.brain.control.nav.CombatNav;
import io.github.noncontextual.playerecho.brain.control.nav.NavBudget;
import io.github.noncontextual.playerecho.brain.control.nav.Retarget;
import io.github.noncontextual.playerecho.brain.control.nav.WalkRejoin;
import io.github.noncontextual.playerecho.brain.core.Crowd;

/**
 * 直白寻路（作者 11-13「能不能让我试一下在没 bug 的情况下最直白的寻路？就像 0.8.0 那样，不做优化？」）：一个总开关，把 0.8.0 之后加的
 * 协调与省算力规则一起关掉，每个兵自己看、自己算路、自己搭，互不商量。修 bug 的东西不动（精确碰撞、游泳、岩浆脱困、悬崖边不失足、
 * 失败记忆、11-13 的三处寻路提速）。命令 /playerecho dev plainnav on|off|status；不存盘，重开游戏回到协调模式。
 *
 * 直白模式关掉的：往上搭的名额 / 等候圈 / 让道（N4、N5、Q1）、复用旧路（N3）、走路路接回（R1）、追敌接回与懒改地形、追敌重定目标的新规则、
 * 首领站稳才算高度（N6）、保留队友搭的方块、借别人的路 / 走廊（SharedRoutes，0.8.0 没有）、按距离降低思考频率（LOD）、寻路墙钟上限与轮转。
 * 留着的「不挤」（作者 11-13「但是需要不挤」「不然没法搭路呀」）：各兵各占一根柱子列、相邻柱子不共边（climbPlan）、旁边有人垫高时的罚分、
 * 桥头排队与单列过窄道（QueueGate）、按人数放大的站位与柱顶平台（Crowd）。
 * 墙钟上限另有单独的开关（/playerecho dev navcap on|off）：直白模式下卡了可以只把它打开
 */
public final class PlainNav {
    private PlainNav() {}

    private static boolean plain;
    /** 进直白模式前各开关的值（命令行 / 默认值给的），退出时照原样放回 */
    private static boolean[] saved;

    public static boolean on() {
        return plain;
    }

    public static void clearRuntime() {
        set(false);
        saved = null;
    }

    public static String set(boolean v) {
        if (v == plain) return status();
        if (v) {
            saved = new boolean[]{ClimbQueue.ON, Navigator.NAV_REUSE, Navigator.NAV_QUEUE, Navigator.NAV_SHARED, WalkRejoin.ON, CombatNav.CHASE_REJOIN,
                    CombatNav.LAZY_EDIT, Retarget.on, BotUnit.FOLLOW_SETTLED, AllyBlocks.ON, Crowd.ON, BrainSystem.lod, BrainSystem.lodFar, NavBudget.capOn};
            boolean[] off = new boolean[saved.length];
            // 「不挤」留着（作者 11-13「但是需要不挤」「不然没法搭路呀」）：桥头排队 / 单列过窄道、按人数放大的站位与柱顶平台照进直白前的值
            off[2] = saved[2];
            off[10] = saved[10];
            apply(off);
        } else {
            apply(saved);
        }
        plain = v;
        ModLog.LOG.info("[plainnav] {}", v ? "on" : "off");
        return status();
    }

    private static void apply(boolean[] s) {
        ClimbQueue.ON = s[0];
        Navigator.NAV_REUSE = s[1];
        Navigator.NAV_QUEUE = s[2];
        Navigator.NAV_SHARED = s[3];
        WalkRejoin.ON = s[4];
        CombatNav.CHASE_REJOIN = s[5];
        CombatNav.LAZY_EDIT = s[6];
        Retarget.on = s[7];
        BotUnit.FOLLOW_SETTLED = s[8];
        AllyBlocks.ON = s[9];
        Crowd.ON = s[10];
        BrainSystem.lod = s[11];
        BrainSystem.lodFar = s[12];
        NavBudget.capOn = s[13];
    }

    public static String cap(boolean v) {
        NavBudget.capOn = v;
        // 退出直白模式时不把上限放回进直白前的值：作者单独动过它，以它为准
        if (saved != null) saved[13] = v;
        return status();
    }

    public static String status() {
        return "[寻路] " + (plain ? "直白模式（各 Bot 自己算路、自己搭，不借路、不限名额；不挤的规则留着）" : "协调模式（默认）") + "；寻路限时 " + (NavBudget.capOn ? "开" : "关");
    }
}
