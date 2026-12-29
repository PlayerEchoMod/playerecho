package io.github.noncontextual.playerecho.brain.core;

/**
 * 放方块的准星与可放性（design/web_play.md §4 放网执行器）：宿主按原版规则回答，技能每 tick 只问它要用的那一格。只读，不改世界。
 * 格子一律按方块格的最小角（整数坐标）。全是兵看得见的：方块是什么、准星此刻落在哪一格的哪一面、面在不在触及内
 */
public interface PlaceProbe {
    /** 这一格此刻：空（空气或可替换的草 / 雪片 / 水这类，右键放块会占掉它） */
    int EMPTY = 0;
    /** 已经是蛛网 */
    int WEB = 1;
    /** 别的方块（放不进去） */
    int BLOCKED = 2;

    int cell(int x, int y, int z);

    default boolean coverBudget() { return true; }

    default Vec3 nearbyWater() { return null; }

    default boolean poursNow(Vec3 cell) { return false; }

    default Object dimension() { return null; }

    enum Drain { WAIT, AIMED, GONE }

    default Drain drain(Vec3 cell, Fluid kind) { return Drain.WAIT; }

    default boolean drainsNow(Vec3 source) { return false; }

    /**
     * 一个能把方块放进 (x, y, z) 的点击点：这一格的某个邻格（实心方块或蛛网，轮廓盖住朝这一格的那一面）上朝这一格的那一面，从眼睛 eye 直视看得到
     * （OUTLINE 射线先碰到的就是这一面）、在方块触及内、视线上没有别的活体挡着。挑离眼睛最近、偏角最小的那个；没有为 null
     */
    Vec3 face(int x, int y, int z, Vec3 eye);

    /** 按此刻的朝向和手上的东西右键，原版会把方块放进 (x, y, z)（准星落在方块上、在触及内、命中面外移或可替换格就是它） */
    boolean placesNow(int x, int y, int z);

    /** 这名兵现在许不许放方块（编队的「放置」权限，design/web_play.md §8） */
    boolean placeAllowed();

    /** WATER1226 */
    default Vec3 drainSpot(Vec3 pos, Vec3 eye) {
        return null;
    }
}
