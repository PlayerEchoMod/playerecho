package io.github.noncontextual.playerecho.brain.core;

import java.util.ArrayList;
import java.util.List;

/**
 * 下高处的感知（docs/DESCEND.md §6）：寻路器的"想下去"与人看得见的地形，由宿主的 DescendProbe 每 tick 写入（只在想下去或
 * Descend 运行时算，其余 tick 保留旧值、probed = false）。
 */
public final class DescendView {
    /** 寻路器找不到安全的路、目标在下方（或绕远路下山），DESCEND.md §3 */
    public boolean wanted;
    /** 失足下落（0.7.3，AC-FALL-7）：空中、vy &lt; 0、不在滑翔 / 水里 / 载具 / 攀爬上 */
    public boolean falling;
    /** 下落中按已摔距离 + 离地高度预测的落地伤害（落点是水为 0）；不在下落为 0 */
    public double fallDamage;
    /** fallDamage 用的摔落距离（已摔 + 离地高度）与本兵的摔伤模型：放减伤方块接住时按同一份算（FallRescue.damage） */
    public double fallDistance;
    public FallModel fallModel = FallModel.BARE;
    /** 这次腾空是风弹 / 爆炸炸起来的 */
    public boolean explosionLift;
    /** 炸起来的那个爆点的高度：原版只从这里往下算摔落；不是炸起来的为 NaN */
    public double blastY = Double.NaN;
    /** 快捷栏里落地时接得住人的东西：物品 id → 怎么接（下落中才填） */
    public final java.util.Map<String, FallModel.Cushion> cushions = new java.util.LinkedHashMap<>();
    /** 按剩余下落时间空中横移够得着、摔得最轻的一处（水面、干草、蛛网……，瞄准点）与它怎么接；没有为 null */
    public Vec3 softNear;
    public FallModel.Cushion soft;
    /** 这一 tick 算过（其余字段有效） */
    public boolean probed;
    /** 想去的点（寻路目标） */
    public Vec3 goal = Vec3.ZERO;
    /** 摔落 / 珍珠伤害的保护点数（保护 + 摔落保护附魔，未封顶） */
    public double protection;
    /** 能放水（不是下界这类 ultrawarm 维度） */
    public boolean waterAllowed = true;
    /** 身体碰到传送门（站在悬空门里）：不原地扔珍珠 */
    public boolean inPortal;
    /**
     * 落点高度（脚会站的 y）：空中（不在滑翔）= 无输入下落推演着地处（先碰到液面就是液面，design/fall_rescue.md §1），落向虚空为 NaN；
     * 站着 / 滑翔中 = 脚下那一列往下 64 格内第一个可站面或水面，没有为 NaN
     */
    public double groundY = Double.NaN;
    /** 空中（不在滑翔）、推演会落在方块上：还有几次移动着地；落向虚空、不在空中为 −1 */
    public int landTicks = -1;
    /** Same fresh no-input forecast as landTicks, also during the ascent before descent probing is needed. */
    public Vec3 predictedLanding;
    /** 最近一次站着的那一格的脚高（起跳的那一层；失足自救的珍珠先试扔回这一层）；没站过为 NaN */
    public double takeoffY = Double.NaN;
    /** 脚下那一列的落点是水 */
    public boolean groundWater;
    /** 脚边 2 格内最近的水源方块的水面中心（收水对准它）；没有为 null */
    public Vec3 waterSource;
    /** 滑翔中沿速度方向 4 格内有方块（撞墙风险） */
    public boolean aheadBlocked;
    /** 看几个方向的墙（从 yaw 0 起均分一圈） */
    public static final int WALLS = 8;
    // OVERHANG1228
    public static final int WALL_SIGHT = 32;
    /** 往下掉或滑翔时，身体高度上每个方向多远有墙（格，∞ = 看得到的地方没有）；null = 没看 */
    public double[] walls;

    /** 朝 yaw 多远撞墙；夹在两条视线之间的按平的墙面算 */
    public double wall(double yaw) {
        if (walls == null) return Double.POSITIVE_INFINITY;
        double step = 360.0 / WALLS, turn = ((yaw % 360) + 360) % 360 / step;
        int i = (int) turn % WALLS;
        double a = Math.toRadians((turn - Math.floor(turn)) * step), all = Math.toRadians(step);
        double near = (Math.sin(all - a) / walls[i] + Math.sin(a) / walls[(i + 1) % WALLS]) / Math.sin(all);
        return near <= 0 ? Double.POSITIVE_INFINITY : 1 / near;
    }
    /** 背包界面开着 */
    public boolean screenOpen;
    /** 鞘翅只在背包里（不在快捷栏）时的界面格号 9–35；没有为 −1 */
    public int elytraSlot = -1;
    /** 鞘翅还能用（不是下一次就坏） */
    public boolean elytraUsable;
    /** 胸甲槽现在穿着的东西是不是鞘翅 */
    public boolean wearingElytra;
    /** 背包里（不含身上）第一件能穿在胸甲槽、不是鞘翅的东西：快捷栏格（0–8）或背包界面格号（9–35）；没有为 −1（换回胸甲时找它，不靠记住的原格） */
    public int chestplateHotbar = -1, chestplateSlot = -1;

    /** 走出去的出口：路点（格中心，脚的高度）、出口格中心、落点高度 / 性质 */
    public boolean hasExit;
    public final List<Vec3> path = new ArrayList<>();
    public Vec3 exit = Vec3.ZERO;
    public double exitLandY = Double.NaN;
    /** 落点是整块可站面（水桶放得了水） */
    public boolean exitSolid;
    public boolean exitWater;
    // replay_fix_1121 A3
    public boolean takeoffClear;

    /** 站着扔珍珠的落点（可站面中心）与求好的角度；没有为 hasPearl = false */
    public boolean hasPearl;
    public Vec3 pearlAt = Vec3.ZERO;
    public double pearlYaw, pearlPitch;
    /** 这枚是远投（按弹道推演找的落点，不受档位的站扔射程限制）与预计飞多少 tick（等传送按它，不按固定的 60） */
    public boolean pearlFar;
    public int pearlTicks;

    /**
     * 虚空坠落（AC-END-1，0.8.2 末地）：空中、不在滑翔，按无输入自由落体推演到世界底部以下都没碰到方块；voidTicks = 还有几 tick 到底部
     */
    public boolean voidFall;
    public int voidTicks;
    /** 还有几 tick 掉到死亡高度（原版底部 − 64；虚空珍珠、鞘翅的时间预算按它算）；不是虚空坠落为 −1 */
    public int voidDeadline = -1;
    /** 最近的可站地面（脚会站的点，格中心）；虚空坠落或 Descend 运行时算，没有为 null */
    public Vec3 safeAt;
    /** Current loaded, lower, conservatively glidable alternative after an unpowered upper approach is lost; never a remembered candidate. */
    public Vec3 glideAlternative;
    /** 虚空自救珍珠：探针解出的出手角（带着自己的速度、落在 safeAt 顶面、弹道不被挡、飞得比掉到底部快）；落点那一格（格中心、顶面高度；瞄点是往内侧挪过的） */
    public boolean voidPearl;
    public double voidPearlYaw, voidPearlPitch;
    public Vec3 voidPearlAt = Vec3.ZERO;
    /** 落点窗口的角半径（度）：俯仰上弹道仍落得上去、传送后站得住的半宽，与落点两侧各 1.5 格在偏航上的角半径取小；档 3 瞄准按它当目标大小 */
    public double voidPearlTol = 1;
    /** 按此刻的视角（不转头）扔出去，珍珠的弹道落在某个可站面的顶上、飞得比掉到底部快 */
    public boolean voidPearlNow;
    /** 快捷栏烟花数与那一组的飞行时长（物品提示看得见）；身上挂着一枚正在推的烟花 */
    public int fireworks, fireworkFlight = 1, fireworkSlot = -1;
    public boolean rocketBoost;
    /** safeAt 来自记得的落脚点（24 格扫描没找到，design/end_campaign.md §2.3） */
    public boolean safeMemory;
    /**
     * 鞘翅回程（§2.3）：自己（不是 Descend）在滑翔、脚下 64 格内没有地面、不放烟花滑不到最近的落脚点、身上没有正在推的烟花，
     * 且剩下的烟花只够飞回去（≤ 要的发数 + 1）或已不比落脚点高出 4 格
     */
    public boolean glideVoid;
    /**
     * 龙来时站返回门基岩碗内侧（§2.4）：龙在栖息 / 扫射阶段且离自己 &lt; 20 格、自己在返回门附近时，碗内要站的格（脚会站的点，格中心）；不需要为 null
     */
    public Vec3 bowlSpot;

    public void clearExit() {
        hasExit = false;
        path.clear();
        exit = Vec3.ZERO;
        exitLandY = Double.NaN;
        exitSolid = exitWater = false;
    }
}
