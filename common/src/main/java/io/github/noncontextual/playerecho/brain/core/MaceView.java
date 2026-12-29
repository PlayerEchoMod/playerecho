package io.github.noncontextual.playerecho.brain.core;

/**
 * 锤兵的感知（docs/MACE.md §10，Snapshot.mace）：宿主的 MaceProbe 每 tick 写。只有自身状态与看得见的地形：
 * 快捷栏各物品的格号与数量、身上穿的、锤的附魔等级（自己的物品，看得见）、头顶开阔高度、脚下地面。格号 −1 = 没有。
 */
public final class MaceView {
    public boolean carries;

    // EFFECT1227
    public double smash(Snapshot.EnemyView target, double fall) {
        return smash(target, fall, 1, true);
    }

    // CONTACT1228
    public double smashAt(Snapshot.SelfView me, Snapshot.EnemyView target, double fall, double delay, boolean stopSprint, int maceAt) {
        double charge = maceAt > 0 ? Math.clamp((delay - maceAt + 0.5) / Mechanics.attackCooldownTicks("mace"), 0, 1)
                : Math.min(1, me.attackProgress + delay / Math.max(1.0, me.attackPerTick));
        boolean mayCrit = (!me.sprinting || stopSprint && delay > 0) && !me.climbing && !me.vehicle && !me.blind && !me.inWater;
        return smash(target, fall, charge, mayCrit);
    }

    private double smash(Snapshot.EnemyView target, double fall, double charge, boolean mayCrit) {
        double main = damage(target, fall, density, maceBreach < 0 ? breach : 0, charge, mayCrit);
        return maceBreach < 0 ? main : Math.max(main, damage(target, fall, 0, breach, charge, mayCrit));
    }

    public int strikeSlot(Snapshot.EnemyView target, double fall, double chain) {
        if (mace < 0 || maceBreach < 0 || target == null) return mace;
        double follow = windBurst > 0 ? chain * damage(target, Ballistics.WIND_BURST_RISE * windBurst, density, 0) : 0;
        return damage(target, fall, 0, breach) > damage(target, fall, density, 0) + follow ? maceBreach : mace;
    }

    private static double damage(Snapshot.EnemyView t, double fall, int density, int breach) {
        return damage(t, fall, density, breach, 1, true);
    }

    private static double damage(Snapshot.EnemyView t, double fall, int density, int breach, double charge, boolean mayCrit) {
        double raw = Ballistics.smashRaw(fall, density, charge, mayCrit);
        if (t == null) return Ballistics.afterNetherite(raw, breach);
        return DiveForecast.afterArmor(raw, t.armor, t.toughness, breach, t.estimatedProtection(), -1);
    }

    /** W3 R3 L3：战斗俯冲 / 冲锋的直线计划（宿主按事件排，见 DiveLine）；没在战斗飞行为 null */
    public DiveLine dive;

    /** 这一 tick 写过（锤兵宿主才写；士兵恒 false） */
    public boolean probed;
    /** 这一 tick 也做了柱扫描（头顶 / 脚下 / 摔落保护）：有锤、残血或珍珠拉开在跑时（S5 起 probed 对所有单位都真，S4 及以前 probed 的意思是这一项） */
    public boolean column;
    /** 主锤（有密度的优先，没有就第一把锤）与第二把锤（破甲，和主锤不是同一格）；斧、剑、长矛、风弹、烟花、珍珠 */
    public int mace = -1, maceBreach = -1, axe = -1, sword = -1, spear = -1, wind = -1, firework = -1, pearl = -1;
    /** 快捷栏里的鞘翅、能穿在胸甲槽的胸甲（不是鞘翅）、第一格空格 */
    public int elytraHotbar = -1, chestHotbar = -1, emptySlot = -1;
    /** 鞘翅只在背包里时的界面格号 9–35 */
    public int elytraInv = -1;
    public boolean inventoryBusy;
    public int spearInv = -1;
    public int riptideSlot = -1;
    public int throwTridentSlot = -1;
    public boolean tridentReturns;
    public double riptideStrength;
    public boolean riptideWet, spinDive, spinOwned;
    public int maceBreachInv = -1, foodInv = -1;
    /** 胸甲槽穿着鞘翅；鞘翅还能用（不是下一次就坏） */
    public boolean wearingElytra, elytraUsable;
    public Snapshot.Armor glideChange = Snapshot.Armor.ZERO;
    /** 那件鞘翅剩下的耐久比例（0–1；没有为 1）：跟随航线低于 FollowLift.ELYTRA_LOW 提前降落 */
    public double elytraDurability = 1;
    public boolean airSkillActive;
    /** 主锤的风爆、密度等级，第二把锤的破甲等级；长矛的突进等级 */
    public int windBurst, density, breach, lunge, spearUses;
    /** 快捷栏里的数量 */
    public int winds, fireworks, pearls;
    /** All clean propulsion rockets in main inventory, hotbar and offhand; boxed/ender stock is excluded. */
    public int rocketStock;
    /** 烟花格那组烟花的飞行时长（物品提示里写着，看得见；没有 fireworks 组件的原版默认 1） */
    public int fireworkFlight = 1;
    /** 快捷栏里飞行时长最短的那组推进烟花的格与时长（短程跳只推几 tick 就换甲，作者 11-17 录像场景 1 用一级）；没有为 −1 / 1 */
    public int fireworkLow = -1, fireworkLowFlight = 1;

    /** W4-E：起飞爬升用的烟花级；快捷栏和背包都没有为 −1 */
    public int climbFlight() {
        return firework >= 0 || rocketStock > 0 ? fireworkFlight : -1;
    }
    /** 眼睛往上开阔的格数（封顶 HEADROOM_OPEN）；脚下那一列第一个可站面的高度（64 格内没有为 NaN） */
    public double headroom = HEADROOM_OPEN, groundY = Double.NaN;

    /** REACH1226 */
    public record Stance(Vec3 feet, double clearance, double waitTicks) {}
    public Stance adjacent;
    public double pillarWait;
    /** 头顶柱扫描的封顶：扫满 = 露天 */
    public static final double HEADROOM_OPEN = 30;

    /** wemmbu_1207 §6：附近的起飞格（宿主读世界、按格共享缓存）；没接宿主为 null（只看脚下这一格） */
    public TakeoffSites sites;

    /** wemmbu_1207 §6 */
    public interface TakeoffSites {
        /** 水平 reach 格内、走得到、站得上、开得了翼、滑翔时脚能升到 need 格的起飞格；离得最近的那一环里最近的一格，没有为 null */
        Spot near(double need, int reach);
    }

    /** 起飞格的脚底中心与从脚下走过去的步数（ReachCache） */
    public record Spot(Vec3 feet, int steps) {}
    /** 目标（看到的位置）脚下那一列第一个可站面的高度（64 格内没有 / 虚空为 NaN）：鞘翅俯冲的终点在不在可站地面（end_campaign §2.0）；鞘翅用得上时才写 */
    public double targetGroundY = Double.NaN;
    /** 摔落伤害的保护点数（保护 + 摔落保护附魔，未封顶） */
    public double protection;
    /** 长矛的攻击射程（attack_range 组件，max / min）；没有长矛为 0 */
    public java.util.List<WeaponProfile> weapons = java.util.List.of(), strikes = java.util.List.of();

    public WeaponProfile weapon(int slot) {
        for (int i = 0; i < weapons.size(); i++) if (weapons.get(i).slot() == slot) return weapons.get(i);
        return null;
    }

    public Vec3 velocity = Vec3.ZERO;
    public double spearReach, spearMinReach;
    /** 这一 tick 开头手上那件（切格前）的攻击射程：带 attack_range 的取它的 max，否则 3.0（BotInput 的准星按它判，MACE.md §4.10） */
    public double heldReach = 3.0;
    /** 当前目标在这一 tick 的准星上（准星按手上那件的 attack_range 判：手上是长矛时 = 长矛射程 1.875–4.625 格 + 移动外推；只有手上就是长矛时有意义）；没有目标为 false */
    public boolean spearCrosshair;
    public boolean spearAllyAhead;
    public double weaponWall = Double.POSITIVE_INFINITY;
    public int blockedWeapons;
    public boolean blocked(int slot) {
        return slot >= 0 && ((blockedWeapons & 1 << slot) != 0 || slot == spear && spearAllyAhead);
    }
    /** Own un-interpolated attack meter; STAB's client gate uses tick delta zero. */
    public float attackCharge;
    /** 饥饿值 &gt; 6（疾跑、突进的门槛） */
    public boolean fed = true;
    /**
     * 目标以外、此刻看得见的敌人（16 格内，延迟视图的位置；inReach / crosshair 同目标的口径）：锤击段按"落下去碰得到谁"挑砸谁，
     * 逃生按敌群定方向（作者 10-27「砸下面碰得到的任何敌人」）。宿主每 tick 写
     */
    public final java.util.List<Snapshot.EnemyView> others = new java.util.ArrayList<>();
    /** 看得见的自己人（24 格内）的脚下位置：空中逃生往自己人那边飞。读的一方经 {@link #allies()}（宿主可能按需才填） */
    public final java.util.List<Vec3> allies = new java.util.ArrayList<>();
    /** perf P3a #2：宿主留下的按需填法；null = 已填好（或测试直接写的 allies） */
    private Runnable alliesFill;

    /** 宿主：allies 等有人读时再算 */
    public void alliesLater(Runnable fill) {
        alliesFill = fill;
    }

    /** 读 allies：宿主留了按需填法就先填（每次快照最多一次） */
    public java.util.List<Vec3> allies() {
        Runnable f = alliesFill;
        if (f != null) {
            alliesFill = null;
            f.run();
        }
        return allies;
    }

    /** 贴身（TOUCH 格内）所有活着的玩家的脚下位置，不论敌友、看不看得见（PT1210：扔珍珠时抬头瞄远处，贴着自己的人不在视线判定里，原版珍珠撞上谁都停）。读经 {@link #touching()} */
    public final java.util.List<Vec3> touching = new java.util.ArrayList<>();
    private Runnable touchingFill;

    public void touchingLater(Runnable fill) {
        touchingFill = fill;
    }

    public java.util.List<Vec3> touching() {
        Runnable f = touchingFill;
        if (f != null) {
            touchingFill = null;
            f.run();
        }
        return touching;
    }

    public void reset() {
        probed = false;
        column = false;
        carries = false;
        mace = maceBreach = axe = sword = spear = wind = firework = pearl = -1;
        elytraHotbar = chestHotbar = emptySlot = elytraInv = -1;
        inventoryBusy = false;
        spearInv = -1;
        riptideSlot = -1;
        throwTridentSlot = -1;
        tridentReturns = false;
        riptideStrength = 0;
        riptideWet = spinDive = spinOwned = false;
        maceBreachInv = foodInv = -1;
        wearingElytra = elytraUsable = false;
        glideChange = Snapshot.Armor.ZERO;
        elytraDurability = 1;
        airSkillActive = false;
        windBurst = density = breach = lunge = spearUses = 0;
        winds = fireworks = pearls = rocketStock = 0;
        fireworkFlight = 1;
        fireworkLow = -1; fireworkLowFlight = 1;
        headroom = HEADROOM_OPEN;
        adjacent = null;
        pillarWait = 0;
        sites = null;
        groundY = Double.NaN;
        targetGroundY = Double.NaN;
        protection = 0;
        strikes = weapons = java.util.List.of();
        velocity = Vec3.ZERO;
        spearReach = spearMinReach = 0;
        heldReach = 3.0;
        spearCrosshair = false;
        spearAllyAhead = false;
        weaponWall = Double.POSITIVE_INFINITY;
        blockedWeapons = 0;
        attackCharge = 0;
        fed = true;
        others.clear();
        allies.clear();
        alliesFill = null;
        touching.clear();
        touchingFill = null;
    }

    /** 鞘翅在快捷栏，或背包里有且快捷栏有空格可整理（MACE.md §4.5.1） */
    /** 推进烟花 / 鞘翅的选择器（inv.where 口径，ItemFacts.selectors；hotbar_v2 §1：只在背包主区的由统一前奏当场取） */

    public boolean elytraReachable() {
        return elytraUsable && (elytraHotbar >= 0 || wearingElytra || elytraInv >= 0 && emptySlot >= 0);
    }

    /** 离地多高（不知道地面为 NaN） */
    public double height(double feetY) {
        return Double.isNaN(groundY) ? Double.NaN : feetY - groundY;
    }
}
