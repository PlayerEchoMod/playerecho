package io.github.noncontextual.playerecho.brain.core;

/**
 * 被蛛网困住的感知（vexbot_reference §2.4 WebEscape，0.8.6 第 6 项），宿主的 WebProbe 每 tick 写。格子一律给方块格的最小角（整数坐标）。
 * trapped / cutCell 每 tick 都算；其余只在被困、或 WebEscape 还有事没做完（收水、等珍珠落地）时算，其他 tick 置空。
 * 全是真人看得见的：自己脚、头那两格是什么方块，准星此刻落在哪一格的哪一面，身边哪一格是静止水
 */
public final class WebView {
    /** 近战清障容许的完整时长，含按下左键的那一 tick。 */
    public static final int QUICK_TICKS = 10;
    /** 按此刻姿态和工具拆掉身上所有网的 tick；没有能砍的工具、一张要砍超过寻路 maxBreakTicks、改地形关着或这张在 WEB_CUT 退避里（砍网执行器不砍，SoldierHost 经 Navigator.webCuttable 清零）为 0 */
    public int cutTicks;

    /** 脚格或头格（眼睛所在格）是蛛网：与砍网（Navigator.cutWeb）挑网的两格相同 */
    public boolean trapped;
    /**
     * 泡在岩浆里（作者 11-13「做个珍珠离开岩浆呗，就像蜘蛛网一样」）：也算被困（trapped 为真），没有网可砍、不倒水，只有扔珍珠、吃紫颂果；
     * 都不值得（design/web_play.md §1.7）时不选做法，腿照 Navigator.lavaEscape 往岸上游
     */
    public boolean lava;
    /**
     * 头格（眼睛那一格）是网（design/web_play.md §1：准星射线起点在网的轮廓里，准星永远落在这张网上，打不到任何人）。每 tick 都算
     */
    public boolean headWeb;
    /** 脚格是网；头脚都是网时外面的近战（含锤）准星被网挡住 */
    public boolean feetWeb;
    /** 砍网先砍的那格（头格先，同 cutWeb）；没被困为 null */
    public Vec3 cutCell;
    /** 这个维度能放水（不是下界这类水会蒸发的维度，原版 WATER_EVAPORATES） */
    public boolean waterAllowed = true;
    /**
     * 倒水的格：本列最上面那张网的正上方一格（是空气、没有液体）；没有为 null。
     * 网在脚格、头格空：这一格就是头格（眼睛所在格）；头格是网：头格再上一格。头格是网、上一格不空（墙缝里的网）：头格旁边的一格空气
     */
    public Vec3 waterCell;
    /**
     * 对准这一点右键，水会放进 waterCell（[推] 原版 BucketItem：放在准星命中格沿命中面外移一格）。
     * 头格空：瞄脚格网的顶面中心（线段整段在头格里，先碰到的就是那张网的顶面）；眼睛在网里：射线起点在网的轮廓内，命中面取视线主方向的反面，
     * 所以瞄脚底中心（竖直分量占优 → 命中面朝上 → 外移一格 = 头格上一格）；倒进头格旁边那格时水平朝反方向看（命中面朝那一侧）
     */
    public Vec3 waterAim;
    /** 按此刻的朝向用水桶右键，原版会把水放进 WebEscape 正在倒的那一格（宿主按 BucketItem 的规则对准星射线判） */
    public boolean waterAimed;
    /** WebEscape 正在倒的那一格此刻是水（源或流动的都算） */
    public boolean waterPlaced;
    /** 身边最近的静止水源格（收水对准它的中心；正在倒的那一格是水源时优先它）；没有为 null */
    public Vec3 source;
    /** 按此刻的朝向用空桶右键会舀到一格水源（准星射线只认水源，同原版空桶） */
    public boolean drainAimed;

    /** 被困之外的字段置空（宿主没算的 tick） */
    public void clearDetail() {
        waterCell = waterAim = source = null;
        waterAimed = waterPlaced = drainAimed = false;
    }
}
