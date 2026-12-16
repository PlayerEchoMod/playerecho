package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.Vec3;

/**
 * 出手门的诊断读数（磁带 K 行，design/sword_edge.md §1）：每兵一份（挂在 Footwork 上），MeleeSkill.aimed 每次被问时写，磁带关着时不写。
 * 只写不读，不进任何决策，不消耗随机数。
 * path：X = 准星标志（画出来的箱子上）、E = 准星下是另一名可打的敌人、B = 容差路（外推后的箱子上）、P = 耐心路、N = 不放行。
 */
public final class ClickProbe {
    /** 磁带开着（TapeRecorder 开 / 关时设）；关着时 aimed 不算额外的读数 */
    public static volatile boolean on;

    public long tick = Long.MIN_VALUE;
    public String skill = "-";
    public char path = 'N';
    /** 兵看到的偏差（度，对瞄准点）、目标碰撞箱的角半径（度）、当前准星在外推后的箱子上 */
    public double perr = Double.NaN, tol = Double.NaN;
    public boolean box;
    public int waited = -1, patience = -1;
    /** 外推后的碰撞箱脚下位置（AimTrack.predictedFeet）、瞄准点 */
    public Vec3 feet, at;

    void record(long tick, String skill, char path, double perr, double tol, boolean box, int waited, int patience, Vec3 feet, Vec3 at) {
        this.tick = tick;
        this.skill = skill;
        this.path = path;
        this.perr = perr;
        this.tol = tol;
        this.box = box;
        this.waited = waited;
        this.patience = patience;
        this.feet = feet;
        this.at = at;
    }
}
