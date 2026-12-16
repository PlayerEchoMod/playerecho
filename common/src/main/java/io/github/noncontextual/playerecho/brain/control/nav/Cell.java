package io.github.noncontextual.playerecho.brain.control.nav;

/** 寻路网格一格的分类位（docs/NAVIGATION.md §4.1）；适配器按方块状态给出，判定节点与移动只看这些位 */
public final class Cell {
    /** 碰撞不进入格中心柱：身体可占 */
    public static final int OPEN = 1;
    /** 中心柱碰撞顶高 (0, 1)：脚节点在本格，实际支撑高度由网格提供 */
    public static final int LOW = 1 << 1;
    /** 中心柱碰撞顶高为 1：挡身体，顶面可站 */
    public static final int SOLID = 1 << 2;
    /** 中心柱碰撞顶高 > 1.0（栅栏、墙）：挡身体，跳不上去 */
    public static final int TALL = 1 << 3;
    public static final int WATER = 1 << 4;
    /** 进入或站上会受伤 / 卡住 */
    public static final int AVOID = 1 << 5;
    public static final int PORTAL = 1 << 6;
    /** 关着、徒手右键能打开的门 / 栅栏门 */
    public static final int DOOR = 1 << 7;
    /** 身体格：蛛网；地面格：灵魂沙、蜂蜜块 */
    public static final int SLOW = 1 << 8;
    /** 区块没加载、世界外：当墙 */
    public static final int UNLOADED = 1 << 9;
    /** 随 LOW 一起置：顶高 > 0.25（下半砖这类）。从整块地面跳上上一级的这种格要起 > 1.25 格，跳高只有 1.2522；三层雪（0.25）不置 */
    public static final int HIGH_LOW = 1 << 10;
    /** 梯子：身体可占，允许沿同列上下攀爬。 */
    public static final int CLIMB = 1 << 11;
    /** 随 OPEN 一起置：身体可占但方块不可替换（火把、花、按钮、铁轨、梯子、开着的门、蛛网……）：右键放不进方块（first_principles_1104 S3-1 B1） */
    public static final int FIXED = 1 << 12;
    /** 蛛网（随 OPEN | SLOW | FIXED 一起置）：可破坏的慢格，有剑 / 剪刀时可规划砍开（S3-1 D2） */
    public static final int WEB = 1 << 13;
    /** 随 WATER 一起置：下沉气泡柱（岩浆块上，BubbleColumnBlock.DRAG）：往上游不过去（docs/design/swimming.md §1.7） */
    public static final int DOWNDRAFT = 1 << 14;
    /** W5-0b：随 SOLID / TALL / LOW 置：挖不动（硬名单或硬度 &lt; 0，只按方块状态，不含按位置保护的格） */
    public static final int UNBREAKABLE = 1 << 15;

    private static final int BLOCKED = AVOID | PORTAL | UNLOADED;

    private Cell() {}

    public static boolean has(int cell, int bits) {
        return (cell & bits) != 0;
    }

    /** 脚可以在这一格 */
    public static boolean feet(int cell) {
        return has(cell, OPEN | LOW | WATER | DOOR) && !has(cell, BLOCKED);
    }

    /** 头可以在这一格（LOW 挡头） */
    public static boolean head(int cell) {
        return has(cell, OPEN | WATER | DOOR) && !has(cell, BLOCKED);
    }

    /** 能站在这一格的顶面上 */
    public static boolean floor(int cell) {
        return has(cell, SOLID) && !has(cell, BLOCKED);
    }

    /** 走位时不能踏进去 */
    public static boolean hazard(int cell) {
        return has(cell, AVOID | PORTAL);
    }
}
