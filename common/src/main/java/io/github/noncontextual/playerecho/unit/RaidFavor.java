package io.github.noncontextual.playerecho.unit;

import net.minecraft.world.entity.Entity;

import java.util.UUID;

/**
 * UNIFY1211 §2：远程开门的目标在这名兵选目标「最近的」那一档里距离按 ÷ k 排（距离平方 ÷ k²）；不下指令，
 * 正在打别人的兵照旧保持当前目标。首领放远程开门时给本军每名兵写一份（AutoSkills），到 until tick 失效
 */
public final class RaidFavor {
    private UUID target;
    private double k = 1;
    private int until;

    public void set(UUID target, double k, int until) {
        this.target = target;
        this.k = Math.max(1, k);
        this.until = until;
    }

    /** 乘在距离平方上的系数：是远程开门的目标且没过期为 1 / k²，否则 1 */
    public double scale(Entity e, int now) {
        return target == null || now >= until || !target.equals(e.getUUID()) ? 1 : 1 / (k * k);
    }
}
