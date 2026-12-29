package io.github.noncontextual.playerecho.brain.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 每兵一份的感知快照（docs/SKILLS.md §3.1），对象复用。决策代码只读它。
 * 故意没有名字、军衔、势力字段；也没有对手血量、对手冷却真值（原版客户端看不到）。
 */
public final class Snapshot {
    public enum AttackKind { CRIT, SPRINT, PLAIN, NONE }

    public enum Outcome { NONE, EXECUTED, DROPPED_USING, DROPPED_OTHER }

    /** A body seen by this observer; no entity or world reference enters the decision layer. */
    public record BodyBox(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {}

    /** launchMovement is the native shooter's getMovement; null retains self.vel for older pure fixtures. */
    public record BowView(boolean known, BodyBox target, List<BodyBox> allies, Vec3 launchMovement) {
        public BowView(boolean known, BodyBox target, List<BodyBox> allies) { this(known, target, allies, null); }
        public static final BowView EMPTY = new BowView(true, null, List.of());
        public static final BowView STALE = new BowView(false, null, List.of());
    }

    public record Bolt(int slot, boolean rocket, int flight, ArrowProfile profile) {
        public Bolt(int slot, boolean rocket, int flight) { this(slot, rocket, flight, null); }
        public boolean damaging() { return !rocket || flight >= 0; }
    }

    public record Flight(double yaw, double pitch, double ticks, double chance, Vec3 centre) {}

    @FunctionalInterface
    public interface ShotPredictor {
        Flight predict(Snapshot s, EnemyView foe, double wait, ArrowProfile weapon, boolean rocket);
    }

    public Thrown.Terrain projectileTerrain;
    /** Native motion inherited by an arrow; sampled during the actual draw without querying allies. */
    public Vec3 bowLaunchMovement = Vec3.ZERO;
    public java.util.function.DoubleFunction<BowView> bowSight = range -> BowView.EMPTY;

    /** WINDOW1227 */
    public record Armor(double points, double toughness, double protection) {
        public static final Armor ZERO = new Armor(0, 0, 0);

        public Armor minus(Armor other) {
            return new Armor(points - other.points, toughness - other.toughness, protection - other.protection);
        }
    }

    /** 自身状态：服务端当前值 */
    public static final class SelfView {
        public Vec3 pos = Vec3.ZERO, vel = Vec3.ZERO;
        /** W4-F：执行层上一 tick 发布的 MotionFact.glideStalled（滑翔卡住），只读 */
        public boolean glideStalled;
        /** Last actual displacement inherited by native thrown projectiles. */
        public Vec3 projectileMotion = Vec3.ZERO;
        /** 上一 tick 到这一 tick 自己的水平位移（格；上一 tick 没记或一 tick 超过 1 格时为 0）：瞄准按它前置自己的移动（F6b） */
        public Vec3 lastMove = Vec3.ZERO;
        /** 上次突然换位置（一 tick 水平移动超过 3 格：珍珠、传送门；滑翔和激流不算）的 tick；没有为 Long.MIN_VALUE */
        public long suddenAt = Long.MIN_VALUE;
        public float yaw, pitch;
        public boolean onGround, sprinting, usingItem, inWater, spinning, gliding, climbing, vehicle, mountedFire;
        public boolean firingFromSeat() { return vehicle && mountedFire; }
        public boolean rain;
        /** Host-proven full, flat, clear ground around a moving soldier; false by default. */
        public boolean travelGazeSafe;
        /**
         * 准星（方块触及内）落在右键会被方块自己吃掉的方块上：有界面（箱子、漏斗……）、会切换状态（门、拉杆……），或本兵意外打开过界面、
         * 还在屏蔽期（first_principles_1104 S2-3）。输入层对这种右键自动按潜行；技能据此知道"现在右键会碰到方块"
         */
        public boolean crosshairInteractive;
        public double fallDistance;
        /** 身上有缓降（被缓降箭射中、自己喝的）：锤从高处砸不出高度伤害（作者 11-15「原本想用重锤的也应该换成别的战斗方式」） */
        public boolean slowFalling;
        public float hp, absorption, maxHp = 20f;
        public int food;
        /** Saturation, which the client is told together with food; NaN = unknown, or hunger heals nobody in this world */
        public double saturation = Double.NaN;
        public String activeItem;
        /** useLeft = 正在用的物品还要几 tick 用完（没在用为 0）；activeConsumable = 主手在用、且是可食用的物品（在吃） */
        public int useTicks, useLeft, hurtTime;
        public int immunity;
        public boolean usingOff;
        public boolean activeConsumable;
        /** 本 tick 吃完的物品 id（原版 finishConsumption 给这件物品的 USED 统计 +1；只看上一 tick 正在吃的那件），没有为 null */
        public String ate;
        public boolean freshHit;
        public float maxHit;
        public float attackProgress;
        /** 满冷却要几 tick（getAttackCooldownProgressPerTick） */
        public float attackPerTick = 12.5f;
        /** 距上次挥手或主手换了物品的 tick 数（这一 tick 挥手 = 0）；下一 tick HEAD 出手时的 k = sinceSwing + 1 */
        public int sinceSwing = 1 << 20;
        public Vec3 eye = Vec3.ZERO;
        public boolean blind;
        /** 原版能疾跑：饥饿值 > 6 且没失明 */
        public boolean canSprint = true;
        /** 按物品 id 记录原版冷却组剩余 tick，只存正数。 */
        public final Map<String, Integer> itemCooldowns = new HashMap<>();

        public int cooldownTicks(String id) {
            return itemCooldowns.getOrDefault(id, 0);
        }
        public String chestSlot, mainHandClass, kitClass;
        public int hitsInRow, fireworkBoostLeft;
        /** 自对战 A/B 的 A 边（AbSide；开发用，没打开时恒 false） */
        public boolean abSide;
        /** 自己扔出、还在飞的末影珍珠数（扔的人看得见；原版 getEnderPearls） */
        public int ownPearls;
        /** CATCH1227 */
        public record OwnPearl(Vec3 from, Vec3 speed, long thrown) {
            public int flown(long now) { return (int) (now - thrown) - 1; }
        }
        public OwnPearl ownPearl;
        /** 自己的珍珠把自己传送过去的累计次数（原版传送成功后才调 onLanding；EnderPearlEntityMixin 记）：比扔的那一 tick 多了 = 这发送到了 */
        public int pearlTeleports;
        public AttackKind prevAttack = AttackKind.NONE;
        public boolean justPopped;
        public int invisibilityTicks, totemUses, splashUses;
        /** 0.8.0 part 7 防锤的伤害估计用：自己的护甲值、韧性、对普通攻击的保护 EPF、抗性提升等级（没有为 −1）——都是自己知道的 */
        public float armor, toughness, protEpf;
        public int resistance = -1;
        // ---- 0.8.6 撞墙松键（pvp_skills_0806.md §4 WallGuard）----
        /** 按此刻朝向前方 wallGuard.probe 格处，脚格与头格都有碰撞形状（自己身边的方块，看得见） */
        public boolean wallAhead;
    }

    /** 对手：连续量读 t − d 帧，举盾动画读 t − 2 帧（B1a，docs/SKILLS.md §3.7.2） */
    public static final class EnemyView implements Cloneable {
        /** NETLAND1226 */
        public EnemyView landed(Vec3 feet, Vec3 from) {
            try {
                var v = (EnemyView) clone();
                v.pos = feet;
                v.estVel = Vec3.ZERO;
                v.dist = feet.sub(from).length();
                v.dy = feet.y() - from.y();
                v.onGround = true;
                v.gliding = false;
                return v;
            } catch (CloneNotSupportedException e) {
                throw new AssertionError(e);
            }
        }

        public int id;
        /** 可辨认的末影龙外形（DragonWait 用，每 tick 都写）；dragonStrike 只在空中网击需要时才有，不能当身份判断。 */
        public boolean dragon;
        /** Last body-visible dragon geometry, never refreshed by labels or target memory. */
        public DragonStrikeView dragonStrike;
        /** 本 tick 视图的延迟 d（tick）；外推瞄准按 d + leadTicks 外推 */
        public int viewDelay;
        /** Timestamp of the visible shield animation, independent of the position view delay. */
        public long shieldFrame = Long.MIN_VALUE;
        public double observedY;
        public TargetMemory.Flight pearlFlight;

        public EnemyView afterPearl(long now, int reaction) {
            if (pearlFlight == null || now >= pearlFlight.arrival() || now - pearlFlight.seen() < reaction) return null;
            EnemyView projected = new EnemyView();
            projected.pos = pearlFlight.at();
            projected.pearlFlight = pearlFlight;
            projected.onGround = true;
            return projected;
        }
        /** 看得见对手的举盾动画，以及连续看见的 tick 数。 */
        public boolean raising, carriesGuard;
        public int raiseTicks;
        public Vec3 pos = Vec3.ZERO, estVel = Vec3.ZERO, eye = Vec3.ZERO;
        // DRIFT1228
        public double usualSpeed, motionError = Double.NaN, usualAloft, usualHeight, takeoffRate;
        public double dist, dy;
        public boolean blocking;
        public int blockingTicks;
        /**
         * 这名对手的盾"举着却挡不住"的连续次数（AC-VEX-1）：我在它正面、它举满 5 tick、我挥手后看见它受伤记一次，看见挡住清零。
         * 是兵记住的反馈，看不见时也保留；{@link #shieldHolds} 用它折算这面盾挡得住的把握
         */
        public int shieldLeaks;

        /** 连着漏了 n 次之后，下一次挡得住的把握（一次「盾会挡」的先验 + n 次没挡） */
        public double shieldHolds() {
            return 1.0 / (1 + shieldLeaks);
        }

        public String mainHandClass;
        public int swingAgo;
        public float estCooldown;

        /** 3 格内、看得见、推算冷却将满：它的下一剑马上要来（冷却早已满着、一直不挥的不算） */
        public boolean swingDue() {
            return visible && dist < 3 && estCooldown >= 0.9f && estCooldown < 1f;
        }

        /**
         * 看得见的挥手节奏：相邻两次看到的挥手间隔（tick）的指数平均与平均绝对偏差、计入的间隔数。
         * 少于 2 个间隔时 swingInterval 为 NaN（没节奏可看，用 estCooldown）
         */
        public float swingInterval = Float.NaN, swingSpread;
        public int swingIntervals;
        /** 对手视线方向与"对手眼 → 我眼"的点积；"朝向我"的阈值是档案习惯 shield.faceDot，不在快照里定 */
        public double facingDot;
        /** 头朝向（度，原版 yaw 约定）：盾挡不挡看攻击者相对它的水平夹角（1b Backstab） */
        public float headYaw;
        public boolean onGround, gliding, visible, wet, riding, continuous;
        public Fluid fluid, heldFluid;
        public boolean burning, fireProtected;
        /** SEEN1213：看不见但知道在哪（名牌 / 目标记忆 / OthersView 记得） */
        public boolean remembered;
        /** HUM1223：最后一次看得见时手上的武器类别（mainHandClass 在看不见时清空） */
        public String lastMainClass;
        /** 他手里那件打在盾上让盾冷却几 tick，0 = 破不了，−1 = 没有宿主读数（按类别补） */
        public int breaks = -1, lastBreaks = -1;
        /** 他手里那件的原版属性，按看得见的种类和材质（附魔和改过的属性看不见，不读）；null = 没有宿主读数（按类别补） */
        public Mechanics.Blade blade, lastBlade;
        /** ARMORSEEN1226 */
        public float lastArmor, lastToughness;

        /** SEEN1213：威胁与躲避方向读它，身体线索读 visible */
        public boolean located() {
            return visible || remembered;
        }
        /**
         * 看到的那一帧它脚所在的格 / 头所在的格（眼睛那一格）是蛛网（design/web_play.md §6：方块看得见，位置按视图延迟那一帧）；只在看得见时写，否则 false。
         * 网的轮廓是整格：准星射线先碰到网，网里那一截身体打不到；击退在网里被吃掉
         */
        public boolean webFeet, webHead;
        public WebWindow.Tool webMain = WebWindow.Tool.NONE, webOff = WebWindow.Tool.NONE;
        public WebWindow.Timing webTiming;
        public int webElapsed;
        /**
         * P-115：眼睛到眼睛的线被挡、只有身体某一处看得见时是哪一处（BODY_TOP / BODY_MID / BODY_LOW，见 bodyPoint），眼睛线通或看不见为 BODY_NONE。
         * 瞄准点改瞄这一处（boxPoint），准星才不会落在挡住眼睛的方块上
         */
        public int exposed = BODY_NONE;
        /** 大型目标（碰撞箱宽 > 2 格：末影龙这类）：鞘翅俯冲前拉得更高（MACE §4.4.9） */
        public boolean large;
        public int hurtTime;
        public double foeEhp = StyleDrift.FULL_HP;
        /** 0.8.0 part 7（风格漂移 Ĥ）：主手附魔光效、视线俯仰、看得见的护甲值 / 韧性、在吃东西；只在看得见时更新 */
        public boolean glint, eating, knownMace;
        public int eatingTicks, drawTicks, loadTicks;
        public double observedShieldDuration;
        public boolean chargedCrossbow;
        public boolean frameSeen;
        public double arrowAt = Double.NaN;
        public float pitch, armor, toughness;
        public int glintPieces, lastGlintPieces;
        private static final double PROTECTION_PER_GLINT = 4;
        private static final double RANGED_DAMAGE = 9, UNKNOWN_DAMAGE = 2;
        public double feltHit;
        /** 他出手打中我的份额：1 = 每隔 Mechanics.blowTicks 打中我一下。近战由 StyleDrift 边打边量，NaN = 没量过 */
        public double share = Double.NaN;
        /** 我够得到他时每 tick 打中他几刀；0 = 没打过人 */
        public double pace;

        public double minReach() {
            return "spear".equals(weaponClass()) ? WeaponProfile.SPEAR.lo() : 0;
        }

        public double maxReach() {
            return "spear".equals(weaponClass()) ? WeaponProfile.SPEAR.hi() : Range.MELEE_REACH;
        }

        public String weaponClass() {
            return visible ? mainHandClass : lastMainClass;
        }

        private Mechanics.Blade held() {
            var b = visible ? blade : lastBlade;
            return b != null ? b : Mechanics.Blade.of(weaponClass());
        }

        /** 他手里那件两下之间的冷却 */
        public float cooldown() {
            return held().ticks();
        }

        /** 他最快几 tick 再打进来一下：他的冷却，和原版受击后同样重的一下打不进来的 10 tick，取长的 */
        public double blowTicks() {
            return Math.max(10, cooldown());
        }

        /** 他多久挥一次：看到了节奏就照看到的，没看到照手里那件的冷却 */
        public double swingPeriod() {
            return Float.isFinite(swingInterval) && swingInterval > 0 ? swingInterval : cooldown();
        }

        public boolean breaksShield() {
            int ticks = visible ? breaks : lastBreaks;
            return ticks < 0 ? "axe".equals(weaponClass()) : ticks > 0;
        }

        public double blowAgainst(SelfView me) {
            return feltHit > 0 ? feltHit : blowAgainst(me, Armor.ZERO);
        }

        private double rawBlow() {
            String cls = weaponClass();
            return Mechanics.ranged(cls) ? RANGED_DAMAGE : Math.max(UNKNOWN_DAMAGE, held().damage());
        }

        public double extraDamage(SelfView me, double bonus) {
            double raw = rawBlow();
            return DiveForecast.afterArmor(raw + bonus, me.armor, me.toughness, 0, me.protEpf, me.resistance)
                    - DiveForecast.afterArmor(raw, me.armor, me.toughness, 0, me.protEpf, me.resistance);
        }

        public double blowAgainst(SelfView me, Armor change) {
            double raw = rawBlow();
            if (change == Armor.ZERO) return feltHit > 0 ? feltHit
                    : DiveForecast.afterArmor(raw, me.armor, me.toughness, 0, me.protEpf, me.resistance);
            double projected = DiveForecast.afterArmor(raw, Math.max(0, me.armor + change.points),
                    Math.max(0, me.toughness + change.toughness), 0, me.protEpf + change.protection, me.resistance);
            if (feltHit <= 0) return projected;
            double baseline = DiveForecast.afterArmor(raw, me.armor, me.toughness, 0, me.protEpf, me.resistance);
            return baseline > 0 ? feltHit * projected / baseline : projected;
        }

        // WINDOW1227
        public double estimatedProtection() {
            return PROTECTION_PER_GLINT * glintPieces;
        }

        public double meleeTaken(double raw, int breach) {
            return DiveForecast.afterArmor(raw, armor, toughness, breach, estimatedProtection(), -1);
        }
        /** 0.8.0 part 8（AC-DRIFT-4 ②）：看得见的这一帧离它最近一次爆图腾 ≤ 40 tick（图腾动画还在屏幕上）时 = 爆图腾的 tick，否则 Long.MIN_VALUE */
        public long totemPopAt = Long.MIN_VALUE;
        /** 当前朝向的准星落在它（兵的客户端画出来的碰撞箱）身上（原版准星规则，方块挡住无效）；只在 inReach 时算，否则 false。F6e 起不再要求再按 lead() 走一 tick 也还在 */
        public boolean crosshair;
        /** 眼睛到它碰撞箱的最近距离 ≤ 3.0 */
        public boolean inReach;
        /** 沿 兵→它 的水平方向到第一列会摔 / 虚空 / 岩浆的距离（格，含半宽）与那一列的落差（虚空 / 岩浆 = +∞）；没有 = +∞（chase_utility §5，宿主每 4 tick 刷） */
        public double pushWall = Double.POSITIVE_INFINITY, lastFloor = Double.NaN;
        public double pushEdge = Double.POSITIVE_INFINITY, pushDrop = Double.POSITIVE_INFINITY;
        /**
         * R4-10：眼睛到它碰撞箱的最近距离（与 inReach 同一口径；inReach 按客户端插值的碰撞箱判，这里按延迟视图的位置），击退流控距的边缘距离读它；
         * 看不见（只记得）或没算为 NaN
         */
        public double reachDist = Double.NaN;

        /** 点 eye 到轴对齐盒的最近距离 */
        public static double boxDistance(Vec3 eye, double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
            double dx = Math.max(0, Math.max(minX - eye.x(), eye.x() - maxX)), dy = Math.max(0, Math.max(minY - eye.y(), eye.y() - maxY)),
                    dz = Math.max(0, Math.max(minZ - eye.z(), eye.z() - maxZ));
            return Math.sqrt(dx * dx + dy * dy + dz * dz);
        }

        /** 点 eye 到脚下 feet、半宽 halfWidth、高 height 的碰撞箱的最近距离 */
        public static double boxDistance(Vec3 eye, Vec3 feet, double halfWidth, double height) {
            return boxDistance(eye, feet.x() - halfWidth, feet.y(), feet.z() - halfWidth, feet.x() + halfWidth, feet.y() + height, feet.z() + halfWidth);
        }
        /**
         * 0.6.0：兵的客户端准星（插值碰撞箱，§3.7.2）此刻落在一个不是敌人的活体上（队友、首领、中立生物），挡在目标前面。
         * 真人看得见准星下是自己人；只在 inReach 时算，否则 false
         */
        public boolean allyInCrosshair;

        /**
         * 11-07（P-82 Q3，first_principles_1104 C8'）：本目标在触及内、服务端准星不在它身上，而落在另一名允许打的敌人身上（crosshairEnemyId，没有为 −1）。
         * 原版左键打到准星下那名，出手门与攻击原子把它当作对上了；只在 inReach 时算
         */
        public boolean enemyInCrosshair;
        public int crosshairEnemyId = -1;

        /**
         * 准星前可先清除的方块：本目标在触及内、准星不在它身上，而停在挡在它前面的一格可先清除的方块上（Sight.clearBefore）——清掉它要几 tick，没有为 0。
         * 草 / 花 1 tick（作者 11-19「士兵在高草丛 / 花丛不劈开杂草后攻击」）；持剑时的蛛网约 9 tick（作者 11-19「敌人躲在两格的蜘蛛网里，要会用剑剪掉其中一格，然后砍」）。
         * 原版左键先打到这一格、把它清掉，出手门与攻击原子把它当作对上了（ItemAttack.aimed），多 tick 的按住左键（ItemAttack.click）；只在 inReach 时算
         */
        public int clearTicks;

        /**
         * 瞄准点（B1b 先验，外部研究 BV1meRvBEEDi）：看到的碰撞箱上离自己眼睛最近的点，往里收 INSET 格：斜对对手时瞄靠近自己的那条边，
         * 同高时俯仰接近 0。碰撞箱半宽按玩家 0.3，高度按眼高 / 0.9 估。
         * 外推到兵的客户端画出来的位置（b1fix）：延迟视图是 t − viewDelay 帧的服务端位置，客户端画的约是 t − CLIENT_LAG 帧，
         * 所以外推 viewDelay − CLIENT_LAG + leadTicks。准星按画出来的碰撞箱判（§3.7.2），真人瞄的也是屏幕上的人；
         * 原先外推到 t + leadTicks（服务端位置），对横移的对手瞄在画出来的碰撞箱前面约 4.5 tick 的位移，准星落不上去
         */
        public Vec3 nearestPoint(Vec3 from, double leadTicks) {
            return boxPoint(from, pos.add(lead().scale(Math.max(0, viewDelay - CLIENT_LAG + leadTicks))));
        }

        /** 脚下在 c 的碰撞箱上离 from 最近的点（内缩 INSET） */
        public Vec3 boxPoint(Vec3 from, Vec3 c) {
            return exposed != BODY_NONE ? bodyPoint(from, c, height(), exposed) : boxPoint(from, c, height(), webFeet, webHead);
        }

        public static final int BODY_NONE = 0, BODY_TOP = 1, BODY_MID = 2, BODY_LOW = 3;
        /** 身体点离碰撞箱上沿 / 下沿的距离：坑沿、门楣只露出很窄一条（design/p115_body_los.md §2） */
        private static final double BODY_INSET = 0.03;

        /**
         * 眼睛线被挡时补查、补瞄的身体点（design/p115_body_los.md §2）：头顶取碰撞箱中轴（坑里露出的是头顶），腰与脚取离 from 最近的那一面
         * （门楣、矮檐下露出的是靠近自己那一侧）。c = 脚下，h = 碰撞箱高
         */
        public static Vec3 bodyPoint(Vec3 from, Vec3 c, double h, int part) {
            if (part == BODY_TOP) return new Vec3(c.x(), c.y() + h - BODY_INSET, c.z());
            double w = HALF_WIDTH - BODY_INSET;
            return new Vec3(clamp(from.x(), c.x() - w, c.x() + w), c.y() + (part == BODY_MID ? h / 2 : BODY_INSET), clamp(from.z(), c.z() - w, c.z() + w));
        }

        public double height() {
            return gliding ? DiveForecast.GLIDE_HEIGHT : Math.max(0.5, (eye.y() - pos.y()) / 0.9);
        }

        public static Vec3 boxPoint(Vec3 from, Vec3 c, double h, boolean webFeet, boolean webHead) {
            double w = HALF_WIDTH - INSET;
            // 网里那一截打不到（准星先碰到网的整格轮廓，design/web_play.md §1）：脚在网里瞄脚格之上、头在网里瞄头格之下；两格都是网时照旧（打哪都是网）
            double lo = c.y() + INSET, hi = c.y() + h - INSET;
            if (webFeet != webHead) {
                double cut = Math.floor(c.y() + 0.01) + 1;
                if (webFeet) lo = Math.max(lo, Math.min(hi, cut + INSET));
                else hi = Math.min(hi, Math.max(lo, cut - INSET));
            }
            return new Vec3(clamp(from.x(), c.x() - w, c.x() + w), clamp(from.y(), lo, hi), clamp(from.z(), c.z() - w, c.z() + w));
        }

        private static final double HALF_WIDTH = 0.3, INSET = 0.1;
        /**
         * 客户端画出来的位置落后服务端多少 tick（匀速时）：位置包下一 tick 到（1）、玩家每 2 tick 发一次（平均再晚 0.5）、
         * PositionInterpolator 收到后分 3 tick 走完（平均约 1.5），合计约 3。WorldTape.clientPos 按同一规则逐 tick 模拟
         */
        public static final double CLIENT_LAG = 3;

        public int displayDelay() {
            return Math.max(0, viewDelay - (int) CLIENT_LAG);
        }

        private static double clamp(double v, double lo, double hi) {
            return v < lo ? lo : Math.min(v, hi);
        }

        /** CONTACT1227 */
        public Vec3 lead() {
            double horizontal = estVel.x() * estVel.x() + estVel.z() * estVel.z();
            double limit = gliding || !onGround && estVel.y() < 0 && (horizontal <= 1 || continuous) ? MaceWatch.TELEPORT : 1;
            return horizontal + estVel.y() * estVel.y() > limit * limit ? Vec3.ZERO : estVel;
        }
    }

    /**
     * 0.8.0 part 7 防锤（design/mace_defence_drift_design.md A1）：看得见的、可能砸下来的人（当前目标与附近敌对玩家，主手锤或在滑翔）。
     * 位置读 t − d 帧（同目标的视图延迟），速度为相邻两帧差分与三帧最小二乘；不含对方 fallDistance、附魔种类、背包、血量
     */
    public static final class ThreatView {
        public int id;
        /** 这一帧的 tick（t − d） */
        public long frame;
        public Vec3 pos = Vec3.ZERO, vel = Vec3.ZERO, vel3 = Vec3.ZERO;
        public double eyeHeight = 1.62;
        public double observedFall;
        public float armor, toughness;
        public int glintPieces;
        public boolean riding;
        public double meleeTaken(double raw) {
            return DiveForecast.afterArmor(raw, armor, toughness, 0, EnemyView.PROTECTION_PER_GLINT * glintPieces, -1);
        }
        public float yaw, pitch;
        public boolean visible, onGround, gliding, glint;
        /** 在往下落，见过他的锤，或者他是展着翅膀扑下来的 */
        public boolean mayMace;
        public double maceChance = 1;
        public String mainHandClass;
        /** 同 EnemyView.breaks */
        public int breaks = -1;

        public boolean breaksShield() {
            return breaks < 0 ? "axe".equals(mainHandClass) : breaks > 0;
        }
    }

    /** 声音、受击与旧观测只提供搜寻方向，不能充当可出手的身体。 */
    public record SearchCue(Vec3 pos, int sourceId) {
        public boolean windBurst() { return sourceId < 0; }
    }
    public final List<SearchCue> searchCues = new ArrayList<>();

    /** 本兵看见的空中威胁（宿主没扫时为空） */
    public final List<ThreatView> threats = new ArrayList<>();
    /**
     * first_principles_1104 S3-2 D5：看得见的、离我水平 GROUND_RADIUS 格内、主手是锤、比我高不到 2 格的敌对玩家（地面锤手 / 风弹小跳刚起步），
     * 与 threats 分开放（不挤占俯冲威胁的名额、不改读 threats 的技能）；字段口径同 ThreatView
     */
    public final List<ThreatView> groundThreats = new ArrayList<>();

    /** 看得见的掉落物（first_principles_1104 S3-2 D6）：宿主按"真人看得见"——眼睛到物品有视线、距离 ≤ 宿主的可见距离——填，没有目标时才扫 */
    public static final class ItemView {
        public int id;
        public Vec3 pos = Vec3.ZERO;
        /** 物品种类（与 InventoryView.mainKinds 同一套名字：HotbarLayout.Cat 名，推进用烟花单列 FLIGHT_FIREWORK，鞘翅 GLIDER、护甲见 design/item_categories.md、潜影盒 BOX、药水 POTION） */
        public String kind;
        public String item;
        public int count;
        /** 这一组此刻能塞进我背包多少个（空格 + 同物品同组件的未满格；自己背包是自己看得见的） */
        public int room;
        /** 其中不占新格的：同物品同组件的未满格（含副手）能补进的个数（PickupNeeded） */
        public int stackRoom;
        /** 原版捡起延迟还没过（刚被扔出来） */
        public boolean pickupDelay;
        /** SA1210 §4：潜影盒掉落物里装着的物品种类（同 kind 口径）；别的物品为空 */
        public java.util.Set<String> contents = java.util.Set.of();
    }

    public final List<ItemView> items = new ArrayList<>();
    /** 0.8.0 part 7 战中风格漂移（Brain 每 tick 在建快照后写）：s ∈ [−1, 1]、本兵 k；k = 0 时一切逐位不变 */
    public double driftS, driftK;
    /** 打过、挨过的每个对手的记录 */
    public StyleDrift foes;
    /** 当前目标还剩多少血的估计（StyleDrift.foeEhp，只用看得见的线索） */
    public double foeEhp = StyleDrift.FULL_HP;
    /** （还剩多少血，这一下打掉多少）→ 这一下值多少血；大脑接上需要层算命价的那一条 */
    public java.util.function.DoubleBinaryOperator blowWorth = (hp, damage) -> damage;
    public Aim frameAim;

    /**
     * P-115（design/p115_body_los.md）：当前目标 id 眼睛线被挡、看得见的是触及内的一截身体（EnemyView.exposed）。宿主的近战触及门
     * （BotUnit.melee）据此算够得着、瞄那一截打，不再按原版眼睛线判「隔墙够不着」往前挤；读的是兵自己的快照，工作线程上读也安全
     */
    public boolean bodyExposed(int id) {
        EnemyView t = target();
        return t != null && t.id == id && t.visible && t.exposed != EnemyView.BODY_NONE;
    }

    /**
     * 一件东西在身上哪里（hotbar_v2 §1）：HOTBAR(格 0–8)、OFFHAND、PACK(格 9–35)、NONE。可行（feasible）= 不是 NONE；
     * 能出手（ready）= HOTBAR 或 OFFHAND；PACK 要先取物（brain/control/Fetch）
     */
    public record Where(Loc loc, int slot) {
        public enum Loc { HOTBAR, OFFHAND, PACK, NONE }

        public static final Where NONE = new Where(Loc.NONE, -1);
        public static final Where OFFHAND = new Where(Loc.OFFHAND, 40);

        /** 身上有（可行） */
        public boolean has() {
            return loc != Loc.NONE;
        }

        /** 在快捷栏或副手（能出手） */
        public boolean ready() {
            return loc == Loc.HOTBAR || loc == Loc.OFFHAND;
        }

        /** 只在背包主区（要先取物） */
        public boolean pack() {
            return loc == Loc.PACK;
        }
    }

    /** 背包摘要：按物品选择器（#axe、minecraft:ender_pearl）查快捷栏格号；{@link #where} 查整个背包（36 格 + 副手） */
    public record Use(int block, ArrowProfile arrow, boolean consumes, int cooldown, double spin) {
        public Use(int block, ArrowProfile arrow, boolean consumes, int cooldown) {
            this(block, arrow, consumes, cooldown, 0);
        }

        public static Use trident(boolean breaks, double strength, boolean wet, int cooldown, ArrowProfile cast) {
            boolean spin = strength > 0;
            return new Use(-1, breaks || spin ? null : cast, !breaks && spin && wet, cooldown,
                    !breaks && wet ? strength : 0);
        }

        public boolean accepts() {
            return cooldown == 0 && (block >= 0 || arrow != null || consumes);
        }

        // The reader supplies an arrow profile only for a loaded shot or matching ammunition.
        public static boolean available(Snapshot.Use[] uses, int bar) {
            for (int i = 0; i <= bar; i++) {
                var use = uses[i == bar ? uses.length - 1 : i];
                if (use != null && use.cooldown() == 0 && (use.block() >= 0 || use.arrow() != null || use.spin() > 0)) return true;
            }
            return false;
        }
    }

    public static final class InventoryView {
        public Use[] uses;
        public int fetchTicks = 1;
        public String healSelector;
        public final Map<String, Integer> slots = new HashMap<>();
        /** 同 slots 的选择器口径，背包主区（9–35）里第一格；只在快捷栏没有时才有意义，where 先查快捷栏 */
        public final Map<String, Integer> packSlots = new HashMap<>();
        /** 副手那一件命中的选择器（物品 id、#类别、#splashInvisibility、喷溅药选择器） */
        public final java.util.Set<String> offhandSelectors = new java.util.HashSet<>();
        /** 整个背包（36 格 + 副手）里每种物品 id 的总数（hotbar_v2 §1；11-06 前只数快捷栏 + 副手） */
        public final Map<String, Integer> counts = new HashMap<>();
        public String offhand;
        /** Hands permit an idle shield attempt; the host rechecks the interaction ray at execution. */
        public boolean idleShieldSafe;
        /** 当前选中的快捷栏格 */
        public int selected;
        /** 举副手盾前要先切到的快捷栏格；−1 = 不用切，主手那件不会抢右键 */
        public int shieldHand = -1;
        public final String[] hotbarItems = new String[9];
        /** 主背包每格能左键打人的那件，别的为 null；整个数组为 null = 没有宿主读过（合成快照） */
        public MeleeArm[] arms;
        /** 主背包每格拿在手里的全部攻击属性，空格按空手算；整个数组为 null = 没有宿主读过 */
        public WeaponProfile[] weapons;
        /** 这一份快照选好的武器（Arms），没人问过为 null */
        public MeleeArm.Choice choice;
        public final Bolt[] bolts = new Bolt[9];
        public int armedSlots;
        public Bolt loaded() {
            if (armedSlots == 0) return null;
            return selected >= 0 && selected < bolts.length && bolts[selected] != null ? bolts[selected]
                    : bolts[Integer.numberOfTrailingZeros(armedSlots)];
        }
        /** Main inventory only; boxed reserves are not immediately usable. */
        public int invisibilityInv = -1;

        public boolean hasInvisibility() {
            return slotOf(ItemIds.SPLASH_INVIS) >= 0 || invisibilityInv >= 0;
        }
        public boolean cursorEmpty = true, cursorInvisibility;
        /** 背包变化计数，门控缓存以它失效 */
        public int version;
        /** 换副手按键序列（选格 → 下一 tick F）进行中的剩余 tick：这期间不开吃，免得按下捆抢掉 F（C6，同旧 startEating） */
        public int slotLock, lungePack;
        public float lungePeriod;
        /**
         * 背包 36 格（0–8 快捷栏、9–35 背包，PlayerInventory 下标）每格的物品种类与数量（S3-2 D6 丢 / 捡）；空格 kind 为 null、数量 0。
         * 副手的种类 / 数量单列
         */
        public final String[] mainKinds = new String[36];
        public final int[] mainCounts = new int[36];
        /**
         * SA1210 §9：长效隐身喷溅（种类 INVIS_POTION）对本兵的边际值参数，宿主按习惯填：续隐身的兵（invisibility.renew &gt; 0）
         * invisValue = supply.invisValue、invisKeep = supply.invisKeep；不续的 0 / 0（ItemValue 按普通药水算，不算缺）
         */
        public double invisValue;
        public int invisKeep;
        public String offhandKind;
        public int offhandCount;
        /**
         * 0.8.6 弓（BowShot，design/pvp_skills_0806.md §5）：快捷栏第一把弓的格号（没有 −1）；快捷栏没有弓时背包 9–35 里第一把弓的格号（否则 −1）；
         * 背包 36 格 + 副手里的箭总数（普通箭、光灵箭、药箭）；弓的 USED 统计（原版射出一箭 +1，射出的确认用）
         */
        public boolean canLoadCartArrow;
        public long tridents;
        public WeaponProfile otherWeapon;
        public int bowSlot = -1, bowInv = -1, arrows, bowUses, crossbowUses, crossbowBroken, tridentUses;
        /**
         * 统一进攻效用（docs/design/unified_attack_utility_1209.md）：背包最优近战武器单次伤害 / 满冷却 tick，以及最优弓满拉平均箭伤；
         * 0 表示未由宿主填充（单测合成快照走默认基准值）
         */
        public float bestMeleeDmg, bestMeleeCd, bowPowerDmg;
        public boolean freeArrow;
        public double heldBase, heldDamage;
        /** 身上的效果给每一下加了多少，上面几个伤害里已经含了 */
        public double might;

        /**
         * 背包主区（0–35）常驻留空 1 格（2026-12-09：平时不再硬空 5 格浪费背包，让双修兵种装得下全套武器；
         * 仪态脱甲 / 隐身行军时若空格不足，由 CeremonyPosture + DropAtom 避开身边队友现场按价值腾格）
         */
        public static final int RESERVE = ItemCategories.get().reserveFree();

        /** 背包主区 36 格里的空格数 */
        public int freeMain() {
            int n = 0;
            for (String k : mainKinds) if (k == null) n++;
            return n;
        }

        /** 背包（36 格 + 副手）里这一种类的总数 */
        public int kindCount(String kind) {
            int n = kind != null && kind.equals(offhandKind) ? offhandCount : 0;
            for (int i = 0; i < 36; i++) if (kind != null && kind.equals(mainKinds[i])) n += mainCounts[i];
            return n;
        }

        /** 快捷栏格号，没有为 −1 */
        public int slotOf(String selector) {
            return slots.getOrDefault(selector, -1);
        }

        /** 选择器 selector 的那件在哪：快捷栏优先，其次副手，再次背包主区（hotbar_v2 §1，可行性看这里，出手看 slotOf / 副手） */
        public Where where(String selector) {
            if (selector == null) return Where.NONE;
            int h = slotOf(selector);
            if (h >= 0) return new Where(Where.Loc.HOTBAR, h);
            if (offhandMatches(selector)) return Where.OFFHAND;
            Integer p = packSlots.get(selector);
            return p == null ? Where.NONE : new Where(Where.Loc.PACK, p);
        }

        /** 身上任何地方有（可行） */
        private boolean offhandMatches(String selector) {
            return offhandSelectors.contains(selector) || selector.equals(offhand);
        }

        public boolean has(String selector) {
            return ready(selector) || selector != null && packSlots.get(selector) != null;
        }

        private boolean flameBow() {
            return arrows > 0 && (slots.containsKey(ItemIds.FLAME_BOW) || packSlots.containsKey(ItemIds.FLAME_BOW));
        }

        private boolean hasTntCartKit() {
            boolean rail = slots.containsKey(ItemIds.RAIL) || packSlots.containsKey(ItemIds.RAIL);
            boolean cart = slots.containsKey(ItemIds.TNT_CART) || packSlots.containsKey(ItemIds.TNT_CART);
            if (!rail || !cart) return false;
            if (flameBow()) return true;
            boolean flint = slots.containsKey(ItemIds.FLINT) || packSlots.containsKey(ItemIds.FLINT);
            boolean loaded = slots.containsKey(ItemIds.LOADED_CART_CROSSBOW) || packSlots.containsKey(ItemIds.LOADED_CART_CROSSBOW);
            return flint && (loaded || canLoadCartArrow);
        }

        /** 在快捷栏或副手（能出手） */
        public boolean ready(String selector) {
            return selector != null && (slotOf(selector) >= 0 || offhandMatches(selector));
        }

        public int count(String selector) {
            return counts.getOrDefault(selector, 0);
        }
    }

    /** 上一 tick 每个动作的执行结果（§3.6） */
    public static final class ActionReport {
        public Outcome attack = Outcome.NONE, use = Outcome.NONE, select = Outcome.NONE;
        public int selectedSlot = -1;
        public String selectedItem;
        public boolean swung;
        /** 执行的左键落在实体上（hitsInRow 清零用） */
        public boolean hitEntity, stab;
        public boolean sprintImpact;
        /** 左键落在哪个实体上（实体 id，没有为 −1）：打中的不一定是选择器的目标（准星扫到挡在中间的人，0.6.0） */
        public int hitId = -1;
        /** 上一次打中的人、那一下带没带疾跑、过了几 tick */
        private int lastHit = -1, sinceHit;
        private boolean lastSprint;
        public String consumed;
        public int useTicks;
        /** Observed native Lunge impulse on ourselves after the previous input. */
        public double lungeImpulse;

        /** 打中这个人到现在几 tick：0 = 就是这一 tick 的回报，没打中过 = 很大 */
        public int sinceHit(int id) {
            return hitEntity && hitId == id ? 0 : lastHit == id ? sinceHit : Integer.MAX_VALUE;
        }

        public boolean sprinted() {
            return hitEntity ? sprintImpact : lastSprint;
        }

        public void reset() {
            if (hitEntity) {
                lastHit = hitId;
                lastSprint = sprintImpact;
                sinceHit = 0;
            }
            sinceHit++;
            attack = use = select = Outcome.NONE;
            selectedSlot = -1;
            selectedItem = null;
            swung = hitEntity = stab = sprintImpact = false;
            hitId = -1;
            consumed = null;
            useTicks = 0;
            lungeImpulse = 0;
        }

        public void copyFrom(ActionReport o) {
            attack = o.attack;
            use = o.use;
            select = o.select;
            selectedSlot = o.selectedSlot;
            selectedItem = o.selectedItem;
            swung = o.swung;
            hitEntity = o.hitEntity;
            stab = o.stab;
            sprintImpact = o.sprintImpact;
            hitId = o.hitId;
            lastHit = o.lastHit;
            lastSprint = o.lastSprint;
            sinceHit = o.sinceHit;
            consumed = o.consumed;
            useTicks = o.useTicks;
            lungeImpulse = o.lungeImpulse;
        }
    }

    /**
     * 打法阶段（s2_design S2b，取代迁移期的 LegacyGates）：本 tick 跑了共用接近原子的那个打法（技能 id）与它此刻的阶段，由在跑的打法在自己 tick 里写，
     * 宿主建快照时清零。读者（出手、贴身间距、卡距离、疾跑尾段、侧移、瞄准、持盾、见斧放盾）注册在打法之后。phase = null：没有打法跑接近原子，
     * 或跑了却不在近战阶段（脱困、门边平台、等高空龙、弩的远程分支）
     */
    public static final class FightView {
        /** APPROACH 接近（够不着、栖龙站位）；ENGAGE 触及内且看得见；RETREAT 游击后撤窗口；SEEK 看不见时去找 */
        public enum Phase { APPROACH, ENGAGE, RETREAT, SEEK }

        public String style;
        public Phase phase;

        public void set(String style, Phase phase) {
            this.style = style;
            this.phase = phase;
        }

        /** 近战族打法在近战阶段 */
        public boolean melee() {
            return phase != null;
        }

        /** 交战阶段：触及内、看得见、不在后撤 */
        public boolean engage() {
            return phase == Phase.ENGAGE;
        }

        /** 游击后撤阶段 */
        public boolean retreat() {
            return phase == Phase.RETREAT;
        }

        public void reset() {
            style = null;
            phase = null;
        }
    }

    /**
     * 宿主事实（legacy_migration S0，原 LegacyGates 里不属于旧段的几项）：宿主每 tick 清零后在原写入点写——副手几项在建快照时，
     * chaseCrit 建快照时写一次、接近原子跑完后再按本 tick 寻路器状态写，opening 在建快照时，marching / navLookFree / navYaw 在命令段跑完后
     */
    public static final class HostFacts {
        /** 宿主要副手不放弩的弹药（缓降箭从背包上弦，input/Hands.clearOffhand）时换手的档；没有为 null。OffhandHome 读 */
        public Band offhandClear;
        /** 首领玩家本人（副手恒图腾，design/threat_1201.md §6） */
        public boolean boss;
        /** 雨天 / 涉水、偏好副手激流戟且带着锤和激流戟（SoldierHands.wantsOffhandRiptide） */
        public boolean riptideOffhand;
        /** 快捷栏第一把弩已上弦 */
        public boolean volleyReady;
        /** 追击的最后一跳松了疾跑、还在空中（docs/NAVIGATION.md §5.1）：桶变量 chaseCrit，偏好表据此选跳劈 */
        public boolean chaseCrit;
        /** 这一 tick 在朝目标挖路（导航 20 tick 内挖过，目标在墙 / 栏杆后）：KeepRange 不卡边距（TODO 4x：卡边距的横移把挖路的兵带着沿栏杆走）。只管挖、不管搭 / 垫：搭 / 垫也算时 AC-BRIDGE-1 峡谷场景整套里 3 / 3 多放 1 块（18，线 < 18） */
        public boolean opening;
        /** 命令层让兵赶路去阵位（FOLLOW / REGROUP 且要走过去、没有目标）：ComposeDrive 行军段（AC-COMP-1） */
        public boolean marching;
        /** 寻路器这一 tick 不需要精确朝向（直路、平走、离站位还远，design/compose_4w_design.md §7 第 2 条）；navYaw = 看路的偏航（不清零，只在 navLookFree 时写） */
        public boolean navLookFree;
        public float navYaw;
        /** 弩的取物和装填时间，已上弦且在手边为 0，无弩、缺弹或贴身时为 MAX_VALUE。 */
        public int shooterTicks = Integer.MAX_VALUE;
        public ShotPredictor shots;
        public java.util.function.BiConsumer<IntentOwner, Vec3> fightPath;
        public ArrowProfile bow, crossbow;
        public Bolt bolt;
        /** W4-B：弩贴身滞回的进入距离（crossbowVolley.closeEnter） */
        public double closeEnter = Double.NaN;
        /** 身上着火（建快照时写）：着火时不站着等高空龙（同改前 act 的等龙条件） */
        public boolean onFire;
        /** 8 格内有看得见、活着的自己人（同队 / 首领 / 所属玩家，同 IdleView.mates 的判据，有目标时也写）：避险拉开之后有人接手（sword_092 D1） */
        public boolean mateNear;
        public final List<Contact.Body> friends = new ArrayList<>();

        public void reset() {
            friends.clear();
            chaseCrit = opening = marching = navLookFree = onFire = mateNear = false;
            shooterTicks = Integer.MAX_VALUE;
            shots = null;
            fightPath = null;
            bow = crossbow = null;
            bolt = null;
            closeEnter = Double.NaN;
            offhandClear = null;
            boss = riptideOffhand = volleyReady = false;
        }
    }

    /**
     * 包抄事实（docs/COLLAB.md §11–12）：包抄停用期间宿主占位写恒假；S2 按作者 11-06 裁决 4「恢复包抄」由打法内走位写（legacy_migration S2）
     */
    public static final class EncircleView {
        /** 人多时包围（TODO 4l，docs/COLLAB.md §12）：正在绕向 / 守着自己的方位。KeepRange 卡边距、Crowd 外圈横移这时不接管移动 */
        public boolean encircling;
        /** 这一段在占包围方位（AC-ENC-6）：Crowd 外圈等待 / 横移不接管 */
        public boolean flanking;

        public void reset() {
            encircling = flanking = false;
        }
    }

    /**
     * 空闲时看得到 / 感觉得到的东西（docs/SKILLS.md §4.7 Idle，宿主适配器写；有目标时清空）：附近看得见的自己人（含首领）、
     * 快捷栏哪些格有东西、这一 tick 谁空手捶了我（看得见对方对着我挥空手；友伤关着时没有伤害）、附近有没有敌人
     */
    public static final class IdleView {
        /**
         * 停顿（legacy_migration S1，修 B4）：宿主建快照时按命令参数写（Pause.of 一处判据），技能跑之前就定了。on = 在阵位附近闲着或原地只环顾；
         * lookOnly = 只环顾不走（起步延迟、归队前的停顿）；spot = 闲着的中心（只环顾时 = 当前位置，否则 = 命令锚点）；radius = 命令参数的站位半径
         * （驻扎站格上是更小的闲逛半径，leader_commands §4.12）
         */
        public boolean on, lookOnly;
        public Vec3 spot;
        public double radius = Double.NaN;
        /** 空闲走动 / 站位落点的安全检查（宿主适配器给，查方块）：落点上或旁边有危险格、脚下会摔超过安全高度、贴着边缘都不安全（4o②） */
        public interface Spots {
            default List<GroundSpot> nearby(Vec3 pos) { return List.of(); }

            boolean safe(double x, double y, double z);

            /**
             * 首领站立格（x, y, z 所在格）旁边第 k 个"放块后能站"的格的中心（脚高 = y 所在格），按离首领从里往外、同圈先正交后斜角排，
             * 跳过脚 / 头被挡的格；没有返回 null（AC-BRIDGE-4）
             */
            default Vec3 climb(double x, double y, double z, int k) {
                return null;
            }

            /** BF1127 G3：站位列 (x, z) 在首领站格（ring 圈、高差 ±1）的相连集合里；宿主没给时当作相连 */
            default boolean spotJoined(double x, double z, double lx, double ly, double lz, int ring) {
                return true;
            }

            /** LW1207：站位列 (x, z) 在首领相连集合里离首领站格几步，不相连为 -1；宿主没给时相连的按 4 邻直走步数 */
            default int spotSteps(double x, double z, double lx, double ly, double lz, int ring) {
                return spotJoined(x, z, lx, ly, lz, ring) ? Math.abs((int) Math.floor(x) - (int) Math.floor(lx)) + Math.abs((int) Math.floor(z) - (int) Math.floor(lz)) : -1;
            }

            /** 兵（脚在 x, y, z）站在首领（脚在 lx, ly, lz）那一层、脚下有一格与首领站立格经同层可站的格 4 邻相连（AC-BRIDGE-6 0.8.1）；宿主没给时当作相连 */
            default boolean joined(double x, double y, double z, double lx, double ly, double lz) {
                return true;
            }

            /**
             * 站位 (x, y, z) 在平台外、要搭出去站（AC-HOME-3）：兵有方块、改地形开着、站位格搭得出去时返回站位格中心（脚高 = y 所在格），否则 null。
             * 宿主没给时 null（照旧换方位 / 往里收）
             */
            default Vec3 buildOut(double x, double y, double z) {
                return null;
            }

            /** 首领（脚在 x, y, z）站的是平台：同层与首领站立格 4 邻相连、现在就站得住的格在 3 格内 ≥ 9 格（AC-HOME-3 只在平台上用；柱顶一小簇不算）；宿主没给时 false */
            /** 站位所在列在 y 往下 1 格内有可站格（不是低 2 格以上的别人柱顶 / 坑底）；首领在平台上时站位要满足它（AC-BRIDGE-14） */
            default boolean level(double x, double y, double z) {
                return true;
            }

            default boolean platform(double x, double y, double z) {
                return false;
            }

            /** 站在 (x, y, z) 所在格的顶上、四邻每一列都会摔超过安全高度（1 × 1 柱顶）：空闲不发移动键（AC-EDGE-1） */
            default boolean perched(double x, double y, double z) {
                return false;
            }

            /**
             * 往自己脚下扔喷溅药（N35，AC-SPLASH-EDGE-1）：脚在 (x, y, z)、瓶子水平漂 (dx, dz) 格时，身体中心那一列与落点那一列脚下 1 格内都有地面 = 落得到脚下，
             * 返回 null；否则返回该往哪一列挪（碰撞箱压着的、有地面的那一列中心，脚高 = y 所在格；都没有也 null）。宿主没给时 null（照旧扔）
             */
            default Vec3 splashStep(double x, double y, double z, double dx, double dz) {
                return null;
            }

            default boolean splashInReach(boolean up, long tick, Vec3 pos) { return false; }
        }

        /** 本兵的落点检查；宿主没给时 null（一律当安全） */
        public Spots spots;

        public boolean safe(Vec3 at) {
            return spots == null || spots.safe(at.x(), at.y(), at.z());
        }

        public boolean perched(Vec3 at) {
            return spots != null && spots.perched(at.x(), at.y(), at.z());
        }

        public static final class Mate {
            public int id;
            public Vec3 eye = Vec3.ZERO;
            public double dist;
            /** 看起来闲着（没在打人、站着或慢走）；leader = 首领；inReach / crosshair = 在我的触及内、准星落在它身上 */
            public boolean idle, leader, inReach, crosshair;
            /** 同队且队伍关着友伤：捶他没有伤害（只作感知；主动打闹不再挑这一条，作者 10-29，AC-IDLE-18） */
            public boolean noFriendlyFire;
        }

        public final List<Mate> mates = new ArrayList<>();
        /** 快捷栏有东西的格（位掩码）与第一格空格（没有为 −1） */
        public int hotbarUsed, emptySlot = -1;
        /** 这一 tick 空手捶我的自己人 / 首领（实体 id，没有为 −1） */
        public int hitBy = -1;
        public boolean hitByLeader;
        /** 有敌人（看得见、有目标，或 100 tick 内跟敌人交过手） */
        public boolean enemyNear;
        public int greetingLeader = -1;
        public long greetingSequence = -1, greetingAt = Long.MIN_VALUE;
        public boolean greetingSelected, greetingSafe;

        public Mate mate(int id) {
            for (Mate m : mates) if (m.id == id) return m;
            return null;
        }

        public void reset() {
            on = lookOnly = false;
            spot = null;
            radius = Double.NaN;
            mates.clear();
            hotbarUsed = 0;
            emptySlot = hitBy = -1;
            hitByLeader = enemyNear = false;
            greetingLeader = -1;
            greetingSequence = -1;
            greetingAt = Long.MIN_VALUE;
            greetingSelected = greetingSafe = false;
        }
    }

    public long tick;
    /** 预判档（AC-PRED-1，0.8.0 part 5）：MacePack 按 tier.maceSmash 填；缺省 2 = 原写法（匀速外推，最多 10 tick） */
    public int predictTier = 2;
    /** 情境层本 tick 的分类（§6.1，Brain 在建快照之后写）与 hpBand 桶；宿主没有情境层时恒为 IDLE / false */
    public Situation situation = Situation.IDLE;
    /** Available escape skill range, ignoring cooldown; NaN when the kit cannot escape. */
    public double escapeReach = Double.NaN;
    public boolean hpLow;
    // MC1223
    public long smashDue = Long.MIN_VALUE;
    public double smashDamage, smashGlideDamage, smashCovered, smashChance = 1;
    /** 逃逸线的滞回桶（retreatHp.enter 进、retreatHp.exit 出，生命 + 吸收；Brain.classify 写，情境 lowHp 读）；宿主没有情境层时恒为 false */
    public boolean escapeLow;
    /**
     * 需要层 N1（brain_model §9，只观察）：Brain 在情境层之后写。need = 当前需要；needUrgency 按 Need.ordinal，前提不成立为 -∞；
     * needTags = SituationTags 位集。没有挂需要层的路径恒为 IDLE
     */
    public Need need = Need.IDLE;
    /** 本 tick 当前需要的主技能 id（v3.1 §2.5，Brain 选完后写；没有为 null）：做法读它决定开不开始（Skill.chosen） */
    public String primary, parallel;
    public boolean steeringOnly;
    public boolean primaryControlsUse, usesRocketCrossbow;
    public boolean handAssigned() { return primaryControlsUse || parallel != null; }
    public List<String> reservedItems = List.of();
    public ItemDemand demand;
    public boolean standardMelee() { return !mace.carries && !self.firingFromSeat(); }
    public boolean canIgnite() {
        EnemyView t = target();
        return !self.inWater && !self.rain && !(t != null && t.visible && t.wet);
    }
    public boolean canFireFlameArrow() { return canIgnite() && inv.flameBow(); }
    public boolean canSetCart() { return canIgnite() && inv.hasTntCartKit(); }
    /** v3 契约 §1.1：交战目标（FIGHT 的需要来源）；C0 由 BotUnit.contractFacts 从现行选目标结果填，M2 换成真来源 */
    public TargetFacts targetFacts = TargetFacts.NONE;
    /** v3 契约 §1.2：本 tick 的情境标签（situations.json tags.rows 的位集，带滞回与注意延迟），Situations.eval 写；needTags 是需要层抄的同一份 */
    public long tags;
    /** 每兵情境状态（滞回、注意延迟计时、宿主绑的习惯）：随快照（= 随大脑）新建，跨 tick 保留 */
    public final Situations situationState = new Situations();
    /** 情境事实（v3.1 §2.3，宿主 BotUnit.situationFacts 写）：身体四周脚与头两格都挡着的水平方向数（0–4）；跟随的首领在别的维度 */
    public int walledSides;
    public int wallMask;

    public static int side(int x, int z) {
        return x != 0 ? (x > 0 ? 1 : 2) : (z > 0 ? 4 : 8);
    }
    public boolean leaderElsewhere;
    /** 情境事实（v3_contracts §7，宿主写）：本 tick 跟随视距圈 / 牵引区挡掉过已知在外线外的敌人，或自己在圈 / 区外（情境 outOfScope） */
    public boolean outOfScope;
    /** 情境事实（宿主写，BotUnit.struckBy）：快照目标（target()）上次打中我离现在几 tick；没打中过 / 超出受击记录窗口 / 没有目标为 Integer.MAX_VALUE（情境 targetAttacking） */
    public int targetHitAgo = Integer.MAX_VALUE;
    public double directDrop, meleePace, shotEvery;
    /** 这一 tick 亲手打中我的是谁，没有为 -1 */
    public int struckBy = -1;
    /**
     * 编队的交战姿态与移动命令（stance_v3 §2 §3，宿主每 tick 写）：ceasefire = 交战姿态停火（不躲不撤：避险只在致死 / 被困时成立）；
     * stand = 移动命令坚守原地（不逃、不补给，吃喝照常）；standAway = 坚守原地且被推离了站点（这时只走回去，不打）
     */
    public boolean ceasefire, stand, standAway;
    /** 牵引区的区心（驻扎点 / 巡逻路线上离本兵最近的点 / 活动点，宿主写）；没有牵引区为 null。需要层开归队那一 tick 的 REGROUP 锚点用它（§7 缺口） */
    public Vec3 leashCentre;
    /**
     * 归队（v3_contracts §7）：每兵一份的 ReturnCommitment，宿主绑命令层那一份（BotUnit.contractFacts）；需要层换到执行命令时开（Brain），
     * 命令层据此给 REGROUP，跟随视距圈的只自卫读它。单测手搭的快照用自己这一份
     */
    public ReturnCommitment ret = new ReturnCommitment();
    /** v3 契约 §1.3：指令参数（COMMAND 的需要来源）；C0 由现行 CommandLayer.Order 近似填，M4 换成真来源 */
    public CommandParams command = CommandParams.NONE;
    public final double[] needUrgency = new double[Need.values().length];
    /** UTIL1211 第 3 步：战斗三需要（打 / 回血 / 避险）窗口 H 内的期望血量差（生命点，NeedValue.fill 写）；不估值为 NaN */
    public final double[] needValue = nanNeeds();
    public long needTags;

    private static double[] nanNeeds() {
        double[] v = new double[Need.values().length];
        java.util.Arrays.fill(v, Double.NaN);
        return v;
    }
    /** 命令层本 tick 要不要走（CommandLayer.Order.move，宿主建快照时抄；没有命令层恒假） */
    public boolean commandMove;
    /** Current FOLLOW return commitment permits physical defense, not renewed pursuit or air-combat entry. */
    public boolean combatDefendOnly;
    // ROUTEREACH1228
    public double routeWalk = Double.NaN, routeEta = Double.NaN;
    /** ATTN1211 本兵的串行注意队列（宿主每 tick 挂上；单测可为 null = 不排队） */
    public AttentionQueue attention;
    /** 在门边作战平台的范围里、有改地形权限和方块（end_campaign §2.6）：龙高飞够不着时去补环格，不原地等（DragonWait 让给它） */
    public boolean ringWork;
    public final SelfView self = new SelfView();
    public static final class CrowdView {
        public int sideStep, sideTicks;
        public boolean ringWait;
        public double ringRadius;

        public boolean moving() {
            return sideTicks > 0;
        }
    }

    public final CrowdView crowd = new CrowdView();
    public final List<EnemyView> targets = new ArrayList<>();
    private final List<EnemyView> visible = new ArrayList<>();

    private final List<EnemyView> known = new ArrayList<>();

    /** 只读借用本帧的身体视图。主目标优先，同一实体在侧翼表重复出现时只算一次。 */
    public List<EnemyView> visibleEnemies() {
        return enemies(visible, false);
    }

    /** HUM1223：同上，连同看不见但记得在哪的（{@link EnemyView#located}） */
    public List<EnemyView> locatedEnemies() {
        return enemies(known, true);
    }

    private List<EnemyView> enemies(List<EnemyView> out, boolean remembered) {
        int n = targets.size();
        if (n <= 1 && mace.others.isEmpty()) return n == 1 && (target().visible || remembered && target().remembered) ? targets : List.of();
        int count = 0;
        outer: for (int i = 0; i < n + mace.others.size(); i++) {
            EnemyView e = i < n ? targets.get(i) : mace.others.get(i - n);
            if (!e.visible && !(remembered && e.remembered)) continue;
            for (int j = 0; j < count; j++) if (out.get(j).id == e.id) continue outer;
            if (count == out.size()) out.add(e);
            else out.set(count, e);
            count++;
        }
        while (out.size() > count) out.removeLast();
        return out;
    }

    /** 背包与界面都空闲：没有背包事务、光标空、选格没锁、没开界面 */
    public boolean handsFree() {
        return !mace.inventoryBusy && inv.cursorEmpty && inv.slotLock <= 0 && !descend.screenOpen;
    }

    public final InventoryView inv = new InventoryView();
    public final ActionReport report = new ActionReport();
    public final FightView fight = new FightView();
    public final HostFacts host = new HostFacts();

    /** 寻路给技能层的事实（R1126 I1，建快照时写） */
    public static final class NavView {
        /** 寻路占着快捷栏 / 主手：剩余路步有放块 / 挖掘、出水放块 / 挖缺口还没办完、卡住挖出进行中（BotInput.navHandBusy，晚一 tick） */
        public boolean handBusy;
    }

    public final NavView nav = new NavView();
    public final EncircleView encircle = new EncircleView();
    public final ComposeView compose = new ComposeView();

    /**
     * 上一 tick 仲裁的摘要（Brain 在每 tick 开头写，ComposeDrive 判间隙用，design/compose_4w_design.md §7 第 3 条）：
     * 最早的确定出手时刻、上一 tick MOVE_PLANAR 是否归 COMMAND 以上（游击后撤、逃生、下高处这类在挪位置；MAIN 的横移 / 靠近不算，
     * 设计稿 §2.2 要的"W+A 横移中点 Shift"就在 MAIN 的横移里）、是否有 ESCAPE 以上的捆被授予
     */
    public static final class ComposeView {
        public long plannedAttack = IntentOwner.NO_PLAN;
        public boolean moveHigh, escape;
        /** EM1128-T1（BF1128.md「EM1128-T1」）：上一 tick 打法在近战段（fight.melee()）：这时快捷栏归打法（holdWeapon），间隙不开滚格串 */
        public boolean melee;
    }
    public final IdleView idle = new IdleView();

    /**
     * 编队的仪态（design/stance_v3.md §4、§5）：本兵所在编队此刻的按键 / 朝向设置（宿主每 tick 从首领军队读）、仪态的主 / 副手与盔甲，
     * 和手 / 护甲的物品事实。格号口径同 InventoryView.mainKinds（0–8 快捷栏、9–35 背包主区），没有为 −1。设了一直生效、打起来也照设定（作者 11-07）；
     * 只有隐身投送那一层（stealth）开打时让回兵自己拔武器
     */
    public static final class CeremonyView {
        public Ceremony settings = Ceremony.DEFAULT;
        /** 仪态的主手 / 副手（照常 = 兵自己的行为）；隐身投送这一层压在编队设置之上时为 空手 / 空手 */
        public Ceremony.Hold main = Ceremony.Hold.DEFAULT, off = Ceremony.Hold.DEFAULT;
        /** 这份装备是隐身投送那一层（BotUnit.stealthStance）：开打时照常拔武器（ceremony_v2 隐身投送的仪态） */
        public boolean stealth;
        /** 主手此刻拿着合主手类别的东西 / 空着；第一件合主手类别的快捷栏格、背包主区格；副手正拿着合主手类别的东西 */
        public boolean mainMatch, mainEmpty, mainInOff;
        public int mainHotbar = -1, mainPack = -1;
        /** 副手此刻合 / 空着；第一件合副手类别、又不是主手要用的那件的格（0–35） */
        public boolean offMatch, offEmpty;
        public int offFrom = -1;
        /** 第一个空的快捷栏格 / 背包主区格 */
        public int emptyHotbar = -1, emptyPack = -1;
        /** 哪只手拿着盾 */
        public boolean shieldMain, shieldOff;
        /**
         * 主手钉住时其他技能还能选的快捷栏格（位 0–8）：空手 = 空格，某类物品 = 合这一类的格；吃喝、图腾不例外（作者 11-08「不能，仪态锁死手上」）；0 = 主手没钉住（Arbiter.pin）
         */
        public int pinMask;
        /** 护甲四格（头、胸、腿、脚 = 界面格 5–8）穿没穿；背包里能穿进这一格的第一件（0–35；胸甲格先找不是鞘翅的） */
        public final boolean[] armorWorn = new boolean[4];
        public final int[] armorFrom = {-1, -1, -1, -1};
        /** 本兵此刻跟的首领 / 朝某玩家的那名玩家在同一维度（朝首领 / 背对首领 / 与首领同向 / 朝某玩家用）：眼睛位置、首领的 yaw */
        public boolean leaderHere, playerHere;
        public Vec3 leaderEye = Vec3.ZERO, playerEye = Vec3.ZERO;
        public double leaderYaw;
        /** 待做的即时指令与它的单号、喷隐身里这名兵的角色（stance_v3 §5 合用一瓶）；没有为 null / −1 */
        public Ceremony.Forced forced;
        public long forcedId = -1;
        public SplashClusters.Role forcedRole = SplashClusters.Role.SOLO;
        /** 仪态的盔甲脱 */
        public boolean armorOff;
        /** 背包里的盔甲要按「穿甲」那一段穿上（装备设回穿、隐身投送显装后；宿主记，姿态车道穿完报 wearDone） */
        public boolean wearArmour;

        public void reset() {
            armorOff = wearArmour = stealth = false;
            forced = null;
            forcedId = -1;
            forcedRole = SplashClusters.Role.SOLO;
            leaderHere = playerHere = false;
            leaderEye = playerEye = Vec3.ZERO;
            leaderYaw = 0;
            settings = Ceremony.DEFAULT;
            main = off = Ceremony.Hold.DEFAULT;
            mainMatch = mainEmpty = mainInOff = offMatch = offEmpty = shieldMain = shieldOff = false;
            mainHotbar = mainPack = offFrom = emptyHotbar = emptyPack = -1;
            pinMask = 0;
            java.util.Arrays.fill(armorWorn, false);
            java.util.Arrays.fill(armorFrom, -1);
        }

        /** 旧写法：两只手都空手（单测用） */
        public void handsEmpty(boolean v) {
            main = off = v ? Ceremony.Hold.EMPTY : Ceremony.Hold.DEFAULT;
        }

        /** 主手实际要的：拿某类而身上（主手、快捷栏、背包主区、副手）都没有 → 空手 */
        public Ceremony.Hold effectiveMain(Ceremony.Hold h) {
            return h.item() && !mainMatch && mainHotbar < 0 && mainPack < 0 && !mainInOff ? Ceremony.Hold.EMPTY : h;
        }

        /**
         * 副手实际要的：主手要的那件只在副手里 → 副手空手（先收进背包，主手再拿，stance_v3 §4「主手优先」）；要某类而身上没有（主手要用的那件不算）→ 空手
         */
        public Ceremony.Hold effectiveOff(Ceremony.Hold h, Ceremony.Hold main) {
            if (main.item() && mainInOff && !mainMatch && mainHotbar < 0 && mainPack < 0) return Ceremony.Hold.EMPTY;
            return h.item() && !offMatch && offFrom < 0 ? Ceremony.Hold.EMPTY : h;
        }

        /** 主手照 h（实际要的）摆好了：空手 = 空着或没地方放（姿态车道摆不了）；物品 = 拿着；照常恒真 */
        boolean mainSettled(Ceremony.Hold h) {
            Ceremony.Hold e = effectiveMain(h);
            if (e == Ceremony.Hold.DEFAULT) return true;
            if (e == Ceremony.Hold.EMPTY) return mainEmpty || emptyHotbar < 0 && emptyPack < 0;
            return mainMatch;
        }

        /** 副手照 h 摆好了（同 mainSettled；main = 主手要的，主手优先） */
        boolean offSettled(Ceremony.Hold h, Ceremony.Hold main) {
            Ceremony.Hold e = effectiveOff(h, main);
            if (e == Ceremony.Hold.DEFAULT) return true;
            if (e == Ceremony.Hold.EMPTY) return offEmpty || emptyHotbar < 0 && emptyPack < 0;
            return offMatch || offFrom < 0;
        }
    }

    public final CeremonyView ceremony = new CeremonyView();

    /** 本 tick 主手照仪态拿什么（照常 = 不管）：设了就一直按它，打起来也是；只有隐身投送那一层开打时让回兵自己拔武器 */
    public Ceremony.Hold postureMain() {
        return ceremony.stealth && target() != null ? Ceremony.Hold.DEFAULT : ceremony.main;
    }

    /** 本 tick 副手照仪态拿什么（同 postureMain） */
    public Ceremony.Hold postureOff() {
        return ceremony.stealth && target() != null ? Ceremony.Hold.DEFAULT : ceremony.off;
    }

    /** 主手归仪态管：主武器不变量让路 */
    public boolean mainHeld() {
        return postureMain() != Ceremony.Hold.DEFAULT;
    }

    /** 副手归仪态管：副手 / 图腾不变量、垫图腾都让路（作者 11-07「不留」；11-08「仪态高于保命」：图腾留在背包，只有「照常」时保命规则才动副手） */
    public boolean offHeld() {
        return postureOff() != Ceremony.Hold.DEFAULT;
    }

    /**
     * 姿态车道此刻要主手拿什么：有要扔的喷隐身（团里扔的那名 / 单独的兵、身上有药）= 隐身喷溅药（CeremonyItems 这时按它填主手的事实）；否则 = postureMain。
     * 不是照常时主手归姿态车道：背包整理不往选中格放东西、不从选中格拿东西（作者 11-08「仪态高于保命」，0.9.1-test.1 实机：空手的选中格被整理塞回图腾 / 斧、
     * 姿态车道再收走，102 名兵来回 9308 次；喷隐身拿上快捷栏的药被整理换回背包，2 名兵来回 158 次）
     */
    public Ceremony.Hold handMain() {
        return throwing() ? Ceremony.Hold.INVISIBILITY : postureMain();
    }

    public int heldSlot() {
        return handMain() == Ceremony.Hold.DEFAULT ? -1 : inv.selected;
    }

    /** 有要这名兵扔的喷隐身、身上有药（姿态车道这时只摆主手，副手照常） */
    private boolean throwing() {
        CeremonyView v = ceremony;
        return v.forced != null && v.forced.splash() && v.forcedRole != SplashClusters.Role.SKIP
                && v.effectiveMain(Ceremony.Hold.INVISIBILITY) != Ceremony.Hold.EMPTY;
    }

    /**
     * 姿态车道的手还没摆好（主手照 handMain、没有即时指令时副手照 postureOff）：这期间背包整理一笔都不开——姿态车道挑的空格 / 来源格是按这一 tick 的背包算的，
     * 整理插进来挪格就又得重摆。摆不了的（没地方放）算摆好了
     */
    public boolean handsSettling() {
        if (throwing()) return !ceremony.mainSettled(Ceremony.Hold.INVISIBILITY);
        Ceremony.Hold main = postureMain();
        return !ceremony.mainSettled(main) || !ceremony.offSettled(postureOff(), main);
    }

    /**
     * 护甲补位（SKILLS.md §5.6 护甲一条，11-07）：四格（头 / 胸 / 腿 / 脚，下标 0–3 = 界面格 5–8）哪格空着该补，背包 36 格里每件能补哪格、按什么比。
     * 宿主 ArmorProbe 每 tick 写；没有空格要补时候选全为 −1、不扫背包
     */
    public static final class WearView {
        /** 这一格空着且该补：动作「脱甲」/「一键预设」脱下的不算（ceremony_v2 定稿：脱了就一直脱着，直到「穿甲」动作或下一条命 / 新 kit 穿上），装备托管中不算 */
        public final boolean[] open = new boolean[4];
        /** 背包 36 格（PlayerInventory 下标）每格能补进哪一格（0–3）；不是护甲、鞘翅、没有护甲值、带绑定诅咒为 −1 */
        public final int[] fits = new int[36];
        /** 同下标：护甲值、盔甲韧性（两者合起来 = 材质档）、保护附魔等级、剩余耐久（不会损坏为 Integer.MAX_VALUE） */
        public final double[] points = new double[36], toughness = new double[36];
        public final int[] protection = new int[36], durability = new int[36];

        public WearView() {
            reset();
        }

        public void reset() {
            java.util.Arrays.fill(open, false);
            java.util.Arrays.fill(fits, -1);
        }
    }

    public final WearView wear = new WearView();
    /** 下高处的感知（docs/DESCEND.md §6），宿主的 DescendProbe 写 */
    public final DescendView descend = new DescendView();
    /** 锤兵的感知（docs/MACE.md §10），锤兵宿主的 MaceProbe 写；士兵恒为未写 */
    public final MaceView mace = new MaceView();

    /**
     * 防爆的感知（design/blast_defence.md §3、§7）：宿主（ExplosiveIndex.perceive）按本兵的视图延迟那一帧填看得见（视线通）的爆炸物，
     * 最多 MAX 个、在看的方向里的优先、再按水平距离近到远（同距按 id）；全服没有危险爆炸物时为空。zone* = 本军首领下令的 TNT 矿车轰炸区（本军知道，§5）
     */
    public static final class BlastView {
        public static final int MAX = 8;

        public static final class Explosive {
            public int id;
            public Blast.Kind kind;
            /** 读的是哪一 tick 的帧 */
            public long frame;
            /** 实体的脚（盾的角度按它判，§1.1 第 4 条）、帧速度（格 / tick）、宿主推的爆心（矿车的落点、飞行物的撞点；其余 = pos） */
            public Vec3 pos = Vec3.ZERO, vel = Vec3.ZERO, centre = Vec3.ZERO;
            /** 帧时刻起还剩几 tick 炸（引信 / 推算落地 / 撞点）；−1 = 没有时钟（末影水晶：被打才炸） */
            public int ticks = -1;
            public double power;
            /** 烟花的星数 */
            public int stars;
            /** 这一帧在本兵的视野里（屏幕上）；不在视野里但视线通的也收（档内记忆，技能判） */
            public boolean inView;
        }

        public final List<Explosive> list = new ArrayList<>();

        /** 停着、没点燃的 TNT 矿车（tnt_friendly_avoid_1210 §4：火矢能当场引爆）；宿主只在有目标时填，最近的 DORMANT_MAX 辆 */
        public record Dormant(int id, Vec3 pos) {}

        public static final int DORMANT_MAX = 4;
        public final List<Dormant> dormant = new ArrayList<>();

        /** 宿主给的暴露度：身体站在 feet、对爆心 centre 没被方块挡住的比例（3 点射线近似原版 45 点，§3） */
        public interface Exposure {
            double at(Vec3 centre, Vec3 feet);
        }

        public Exposure exposure;
        /** 世界难度（0 和平 … 3 困难）、自己对爆炸的保护 EPF（含爆炸保护）、爆炸击退抗性 */
        public int difficulty = 2;
        public float epf;
        public double kbResist;
        /** 本军轰炸区：zone = 有；centre = 目标点、scatter = 落点散布半径、power = 最大威力；firing = 还在喷（结束后矿车在飞时为假） */
        public boolean zone, zoneFiring;
        public Vec3 zoneCentre = Vec3.ZERO;
        public double zoneScatter, zonePower;

        public double exposure(Vec3 centre, Vec3 feet) {
            return exposure == null ? 1 : exposure.at(centre, feet);
        }
    }

    public final BlastView blast = new BlastView();
    // ---- WebEscape（0.8.6 第 6 项，vexbot_reference §2.4）新增字段 起 ----
    /** 被蛛网困住的感知，宿主的 WebProbe 写；士兵以外的宿主恒为未写（trapped = false） */
    public final WebView web = new WebView();
    // ---- WebEscape 新增字段 止 ----
    /** 随身补给候选与本次实体盒的可观察状态。 */
    public static final class RestockView {
        public record Source(int slot, int destination, int resource) {}
        public List<Source> sources = List.of();
        public int menuId = -1, takeSlot = -1, tool = -1;
        /** 敲盒的工具在主背包（9–35）时那一格（M5-S，ShulkerProbe.tools；换进哪一格由取物原子问 LoadoutPlan.target）；快捷栏里已有最快的为 −1 */
        public int toolFrom = -1;
        public Vec3 candidate, supportAim, boxAim;
        public boolean available = true;
        public boolean prepared = true;
        public boolean allowed, near, sourceValid, boxReady, ownedBox, menuOwned, otherMenu, looseResource, recovered, canPlace, canTouch, attackLocked;
        /** 放盒格与自己的碰撞箱相交（原版拒绝放置）：盒子还没放下时为真 */
        public boolean siteBlocked;
        /**
         * 下一次扫描（找盒 / 落点）的 tick：扫描每 20 tick 一次、之间 sources / candidate 为空；补给没在做时由 ShulkerProbe 填，不知道为 −1。
         * ShulkerRestock.feasibleAgainAt 按它报「何时再问」，需要层的不可行缓存才不会和扫描错开相位
         */
        public long nextScan = -1;
        /** 补给技能这一趟正在进行（阶段 ≠ IDLE）；需要层 supplyDue 标签用，免得开始干活后标签消失、需要被切走（N2 A/B 补给 0/4） */
        public boolean working;
        /**
         * 补给被近敌挡住、步行后撤正在为它拉开（RetreatGap 服务 SUPPLY，上一 tick 还在做）；supplyDue 用：扫描之间 sources 为空，
         * 不靠它拉开途中补给需要会被切走、拉开立刻被放下
         */
        public boolean clearing;
        /** 本兵到本次盒位的距离；跟随（FOLLOW / REGROUP）中最近看到的首领到盒位的距离，不在跟随或没看到首领为 NaN（S2-5 回收前提） */
        public double boxDistance = Double.NaN, leaderToBox = Double.NaN;
        /**
         * 这一趟放的是末影箱（restock_gates_auto_1115 §一）：开箱那一下按 takes 一次取几组（四类各补到 kit 数为止，宿主按自己的末影箱算好）；
         * 掉落的箱子按物品 id 认（不是 BOX 种类）
         */
        public boolean ender;
        public List<InvOp> takes = List.of();
        /**
         * 地图里现成的潜影盒 / 末影箱（restock_gates_auto_1115 §四，扫描 tick 才有）：最近一个能用的箱子格、走过去站的格（格心）、补的资源号、
         * 是不是末影箱、离 Bot 多远；没有为 null / −1 / NaN。mapGone = 这一趟的箱子没了（被挖 / 换掉）
         */
        public Vec3 mapSite, mapStand;
        public int mapResource = -1;
        public boolean mapEnder, mapGone;
        public double mapDistance = Double.NaN;
        /** SA1210 §1：这一趟要开的容器（自己的末影箱库存 / 放下或现成的潜影盒）还有几格空；不知道为 −1 */
        public int containerRoom = -1;
        /** SA1210 §4：存放一趟开箱时要存的背包格（多出 kit 数的组，宿主按容器空格截断）；别的趟为空 */
        public List<Integer> deposits = List.of();
        /** SA1210 §4：能把东西存进末影箱（身上末影箱 + 精准采集镐、或附近有现成末影箱，且自己末影箱有空格；补给扫描 tick 更新，之间沿用） */
        public boolean stashable;
    }
    public final RestockView restock = new RestockView();

    /** 喷溅药（pvp_skills_0806 §1）读的自身信息：身上的效果、着火 / 岩浆、带着的每种喷溅药；宿主补首领距离 */
    public static final class BuffView {
        /** 能瞬间治疗的那瓶的选择器（进 InventoryView.slots / packSlots） */
        public static final String HEALING = "#splashHealing";
        /** 一瓶喷溅药是什么：只有属性，没有药名。ticks = 持续效果里最短的一种 */
        public record Dose(int ticks, double healing, double regen, double damage, double run, double cover, boolean fire) {
            public int duration(double strength) {
                int t = (int) (ticks * strength + .5);
                return t > 20 ? t : 0;
            }
        }
        /** 属性一样的算同一种，选择器相同 */
        public record Bottle(String selector, Dose dose) {
            public static Bottle of(Dose d) { return new Bottle(d.healing() > 0 ? HEALING : "#splash" + d, d); }
        }
        public static double regeneration(int amp) {
            return 1.0 / Math.max(1, 50 >> Math.min(5, amp));
        }
        /** 背包里的喷溅药，每种一瓶，快捷栏的在前 */
        public final List<Bottle> bottles = new ArrayList<>();
        public Dose invisibility;
        /** 效果剩余 tick（没有为 0，无限为 Integer.MAX_VALUE） */
        public int strengthTicks, speedTicks, fireResTicks, resistanceTicks, regenTicks;
        /** 身上的再生每 tick 回多少血（没有为 0） */
        public double regenRate;
        /** 自己扔的治疗药在路上，还没看到加血（BuffSplash.healInFlight） */
        public boolean healInFlight;
        public final SplashPath path = new SplashPath();
        public SplashPath.Hit pendingImpact;
        public int impactAge;
        public double healPower = StyleDrift.SPLASH_HEAL, pendingPower = StyleDrift.SPLASH_HEAL;
        /** 身上的火还要烧多少 tick */
        public int fireTicks;
        public boolean onFire, inLava, nether;
        /** 滑翔中、脚下这一列往下第一块有东西的格是岩浆（LAVA_BELOW_SCAN 格内；不滑翔时恒假）：避险鞘翅不在这里压坡降落 */
        public boolean lavaBelow;
        /** 没有这种药为 null */
        public Bottle bottle(String selector) {
            for (int i = 0; i < bottles.size(); i++) if (bottles.get(i).selector().equals(selector)) return bottles.get(i);
            return null;
        }

        /** 这瓶药给的持续效果，身上还剩几 tick（几种取最短；没有持续效果为 Integer.MAX_VALUE） */
        public int left(Dose d) {
            int t = Integer.MAX_VALUE;
            if (d.fire()) t = Math.min(t, fireResTicks);
            if (d.damage() > 0) t = Math.min(t, strengthTicks);
            if (d.run() > 0) t = Math.min(t, speedTicks);
            if (d.cover() > 0) t = Math.min(t, resistanceTicks);
            if (d.regen() > 0) t = Math.min(t, regenTicks);
            return t;
        }

        public boolean available(InventoryView inv) {
            return !bottles.isEmpty() || hasHealing(inv) || inv.hasInvisibility();
        }

        public boolean hasHealing(InventoryView inv) {
            return carried(inv, HEALING);
        }

        /** 在快捷栏或背包主区（副手的不算：扔药要换到主手） */
        public static boolean carried(InventoryView inv, String selector) {
            return inv.slotOf(selector) >= 0 || inv.packSlots.containsKey(selector);
        }
        /** 到首领的距离（看不到 / 不同维度为 NaN） */
        public double leaderDist = Double.NaN;
    }

    public final BuffView buff = new BuffView();

    public final LiftView lift = new LiftView();

    public static final class LiftView {
        /** Command layer's delayed return retry generation, shared with ordinary navigation. */
        public int returnRetries;
        /** Command travel can continue on foot while a failed flight waits for another launch. */
        public boolean retryAllowed = true;
        /** Read-only duration estimate from the actual motor profile; no planning or RNG draws. */
        public java.util.function.IntUnaryOperator flightTurnTicks;
        /** 转这么多度、过几 tick 还差几度，同一个转头模型算 */
        public Ballistics.TurnLeft turnLeft;
        /** Opaque current task and life/world context, compared only for continuation validity. */
        public Object taskKey, contextKey, lifeKey;
        // ROUTELUNGE1228
        public record Dash(Vec3 start, Vec3 touch, Vec3 end, Vec3 stop, double yaw, int slot, int level, int setup,
                           int ticks, boolean swap, boolean jump, double cost) {
            public boolean equipped(MaceView m) { return m.spear == slot && m.lunge == level; }
        }
        public Dash dash;
        public PearlLanding crossing;
        /** 珍珠的做法（直扔 / 风弹跳后空中扔）：选路 M0 选中的候选种类（登记表 #43）；crossing 为 null 时无意义 */
        public PearlLanding.Method crossingVariant;
        public boolean crossingAdmission;
        /** 选路 M0 选了风弹跳（登记表 #42）：它的落点；没选为 null（FollowLift.pick 只在这时用风弹） */
        public Vec3 windJump;
        /** Navigator's checked climb, cruise and landing corridor; empty retains the close-platform method. */
        public List<Vec3> route = List.of();
        /** W3 I7：route 的计划（净空走廊、有效期）；航线不是排航线时出的（召来入场、续飞）为 null */
        public FlightPlan plan;
        /** W3-8：此刻对 plan 的偏离事实；没在按航线飞或没有计划为 null */
        public FlightPlan.Fact planFact;
        public boolean routeClear = true;
        public boolean airEntry;
        /** Live same-world command anchor. Long travel keeps its owner's identity through a moving approach. */
        public java.util.UUID followLeader;
        public boolean longFollow;
        public Vec3 safety;
        /** 命令层要飞上去（站位高 ≥ 3.5 格、走不上去、带锤） */
        public boolean wanted;
        /** 这次要飞是搭路改飞（作者 2026-11-17，AC-FLIGHT-BRIDGE-1；BridgeFlight）：地面赶路的搭桥承诺锁不挡起飞 */
        public boolean overBridge;
        /** 航线是短程跳（FlightRoutes.hop，作者 2026-11-17「短程滑翔」）：FollowLift 用 GlideHop 前推控制，不走长航线的爬升 / 巡航 / 刹车 */
        public boolean hop;
        /** 短程跳是纯滑翔、身上没有能用的烟花：鞘翅能用就能起飞（FollowLift.method） */
        public boolean glideOnly;
        /**
         * 选路 M0 选了风弹起跳纯滑翔（WIND_GLIDE「wind」，作者 11-20 赶路手段）：航线是 FlightRoutes.windGlide 排的 [开翼点, 进场点, 落点]，
         * FollowLift 风弹升空、开翼、按短程控制滑过去，不放烟花。起不起风弹只由它定（旧的 travel.windLaunch 抽签作废，登记表 #42）
         */
        public boolean windGlide;
        /** 上一 tick 起一次短程跳照计划在飞（FollowLift.hopOnPlan）：走下坑沿、往下滑是计划内的，下高处的虚空自救不接管 */
        public boolean hopOnPlan;
        /** 落点（站立格脚底中心）与首领脚底；没有为 null */
        public Vec3 goal, leader;
        /** B3-2：这次赶路的终点是追敌目标（Goals HUNT / ATTACK），M0 用途 = CHASE */
        public boolean chase;
        /** 自己头顶通天到落点上方 7 格（身体四周各宽 1 格的柱子里没有碰撞） */
        public boolean clear = true;
        /** B3-2b：选中鞘翅族时打分验过的起飞格（Goals.takeoffNear，脚底中心）；不在 clear 处时 FollowLift 先走过去。没有为 null */
        public Vec3 takeoff;
    }
    /** kit 中最长近战武器的触及，分配时固定 [T2] */
    public double kitReach;

    // ---- MendRepair（pvp_skills_0806 §3）：自己身上的护甲耐久与经验瓶，都是自己看得到的 ----
    public static final class MendView {
        // MEND1228 选瓶时原主手已收起，只有已穿和实际副手能留在身上。
        public static final int OFFHAND = 4;
        public final float[] armor = {1, 1, 1, 1, 1};
        public final boolean[] mending = new boolean[armor.length];
        public final int[] maximum = new int[armor.length], stack = new int[armor.length];
        public int pickupDelay;
        /** 受损的修补工具或盾也可能分走经验，但不算修甲收益。 */
        public boolean otherReceiver;

        public float worst() {
            float low = 1;
            for (int i = 0; i < armor.length; i++) if (mending[i]) low = Math.min(low, armor[i]);
            return low;
        }

        /** 背包 36 格 + 副手的经验瓶总数 */
        public int bottles;
        /** 主背包（9–35，PlayerInventory 下标）里第一格经验瓶，没有为 −1；快捷栏里的按 inv.slotOf 查 */
        public int bottleInv = -1;
        /** 原版 USED 统计：扔出的经验瓶累计（use 原子的投掷确认） */
        public int uses;
    }

    public final MendView mend = new MendView();
    // ---- MendRepair 结束 ----

    /** 定向动作必须仍在看见起手时的同一目标。 */
    public boolean sightedTarget(int id) {
        EnemyView t = target();
        return id >= 0 && t != null && t.id == id && t.visible;
    }

    public EnemyView target() {
        return targets.isEmpty() ? null : targets.get(0);
    }
}
