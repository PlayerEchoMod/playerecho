package io.github.noncontextual.playerecho.brain.core;

import java.util.Locale;

/**
 * 磁带 M 行（docs/design/melee_trace.md §2）：一名兵一 tick 决策结束后的近战状态，只读快照与调用方给的值。
 * 列顺序固定，列数 = COLUMNS，离线脚本 tools/replay/melee_trace.py 按同一个数校验：
 * M,tick,id,need,slot,due,clicked,prog,since,ground,vy,fall,sprint,using,hurt,tid,vis,reach,xh,xhe,rdist,dist,thurt,tblock,vd,report,mouseL,look,move,style
 */
public final class MeleeTrace {
    public static final int COLUMNS = 30;

    private MeleeTrace() {}

    /**
     * slot：运行中的候选键（null 写 -）；planned：它的 plannedAttack（NO_PLAN 或 slot 为 null 写 NA）；clicked：交了出手捆待确认；
     * mouseL / look / move：通道赢家的技能 id（原样写，"-" = 没人拿到、"?" = 读不到）；style：Footwork.style()（null 写 -）
     */
    public static String row(long tick, int id, Snapshot s, String slot, long planned, boolean clicked, String mouseL, String look, String move, String style) {
        Snapshot.SelfView me = s.self;
        StringBuilder b = new StringBuilder(192).append("M,").append(tick).append(',').append(id).append(',').append(s.need).append(',')
                .append(slot == null ? "-" : slot).append(',').append(slot == null || planned == IntentOwner.NO_PLAN ? "NA" : Long.toString(planned - tick))
                .append(',').append(clicked ? 1 : 0);
        b.append(String.format(Locale.ROOT, ",%.3f,%d,%d,%.3f,%.3f,%d,%d,%d", me.attackProgress, me.sinceSwing, me.onGround ? 1 : 0, me.vel.y(), me.fallDistance,
                me.sprinting ? 1 : 0, me.usingItem ? 1 : 0, me.hurtTime));
        Snapshot.EnemyView t = s.target();
        if (t == null) b.append(",-1,NA,NA,NA,NA,NA,NA,NA,NA,NA");
        else b.append(String.format(Locale.ROOT, ",%d,%d,%d,%d,%d,%s,%.3f,%d,%d,%d", t.id, t.visible ? 1 : 0, t.inReach ? 1 : 0, t.crosshair ? 1 : 0,
                t.enemyInCrosshair ? 1 : 0, Double.isNaN(t.reachDist) ? "NA" : String.format(Locale.ROOT, "%.3f", t.reachDist), t.dist, t.hurtTime,
                t.raising || t.blocking ? 1 : 0, t.viewDelay));
        return b.append(',').append(s.report.attack).append(',').append(mouseL).append(',').append(look).append(',').append(move).append(',')
                .append(style == null ? "-" : style).toString();
    }
}
