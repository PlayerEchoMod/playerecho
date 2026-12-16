package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.HealingFood;
import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;

import java.util.function.BiPredicate;
import java.util.function.ToDoubleFunction;

/**
 * 空中逃生（docs/MACE.md §4.9，作者 10-27「风爆弹起已经有高度了，残血就用这个高度逃，不接着砸」）：
 * <ul>
 * <li>GLIDE：选鞘翅右键穿上 → 下一 tick 起空格边沿展开 → 背向看得见的敌人重心、偏向看得见的自己人（没有就只背向敌人）浅滑，
 *     有烟花且档位会时先放一发拉开，然后选金苹果按住右键边滑边吃。原版滑翔不看是否在用物品（LivingEntity.canGlide：不在地上、没骑、
 *     没有漂浮、胸甲槽能滑翔；1.21.11 字节码），吃东西不打断滑翔。落地或吃完交回。空中走廊被挡时在技能内重选方向 / 爬升（steer），候选全挡才失败。</li>
 * <li>PEARL：到顶点（vy ≤ 0.1）按 PearlPlan 挑落点（看得见的敌人 ≥ 8 格、视线不被方块挡），转到位右键珍珠，确认出手后按住吃，
 *     挨打不松（同 WindPearlEscape.eat）。挑不到落点就不扔、改滑翔或交回。</li>
 * </ul>
 * 选哪种看物品与冷却（鞘翅能穿、珍珠没冷却且有落点），两种都行时按每兵习惯 airEscape.glide / airEscape.pearl × 档位（glide / pearlThrow）抽。
 * 两种都不行返回 false，调用方照旧（接着砸或地面逃生连招）。物品格与地形由宿主给，可复用。
 */
public final class AirEscape {
    public enum Method { NONE, GLIDE, PEARL }

    public enum Out { RUNNING, DONE, FAILED }

    /** 宿主给的物品格（没有 −1）与查询 */
    public record Kit(java.util.function.ToIntFunction<Snapshot> elytra, java.util.function.ToIntFunction<Snapshot> firework,
                      java.util.function.ToIntFunction<Snapshot> pearl, java.util.function.Predicate<Snapshot> wearingElytra,
                      ToDoubleFunction<Snapshot> groundY, BiPredicate<Vec3, Vec3> clear) {}


    private final Kit kit;
    private EscapeCoursePlanner planner;
    private boolean expert, departing;
    private double previousSide, threatDistance;
    private long lastPlan;
    private Vec3 planOrigin;

    public AirEscape planning(EscapeCoursePlanner value) { planner = value; return this; }
    private EscapeCoursePlanner planner() {
        if (planner == null) planner = EscapeCoursePlanner.withoutWorld((a,b) -> flightClear.test(a,b));
        return planner;
    }
    private boolean expert(Snapshot s, io.github.noncontextual.playerecho.brain.data.HabitView habit) {
        return habit.num("tier.glide",0) >= 3;
    }
    private boolean chooseCourse(SkillContext c, boolean ground, boolean avoidOldSide) {
        Snapshot s = c.snap;
        var options = planner().options(s,c.habit,ground,avoidOldSide ? previousSide : 0);
        if (options.isEmpty() && ground) options = planner().urgentStraight(s);
        if (options.isEmpty()) return false;
        var selected = options.getFirst();
        double total = 0;
        for (var option : options) {
            double weight = Math.exp(2*(option.score()-options.getFirst().score()));
            total += weight;
            if (c.rng.nextDouble()*total < weight) selected = option;
        }
        yaw = selected.yaw();
        climb = selected.pitch() == CRUISE ? Double.NaN : selected.pitch();
        previousSide = Math.signum(Angles.wrapWithOffset(yaw-planner().basis()));
        planOrigin = s.self.pos;
        threatDistance = nearestThreat(s);
        lastPlan = s.tick;
        return true;
    }
    private static double nearestThreat(Snapshot s) {
        double closest = Double.POSITIVE_INFINITY;
        for (var e : PearlPlan.visibleEnemies(s)) if (e.located() && e.pos != null)
            closest = Math.min(closest,e.pos.sub(s.self.pos).horizontalLength());
        return closest;
    }
    private BiPredicate<Vec3, Vec3> flightClear = (from, to) -> false;

    /** Body corridor, distinct from Kit.clear's projectile line of sight. */
    public AirEscape flightClear(BiPredicate<Vec3, Vec3> clear) { flightClear = clear; if (planner != null) planner.invalidate(); return this; }

    public static boolean enabled(io.github.noncontextual.playerecho.brain.data.HabitView habit) {
        return habit.required("airEscape.glide") > 0 && habit.required("airEat.glide") > 0;
    }
    private Method method = Method.NONE;
    private long started, phaseAt, pearlAt, eatAt = Long.MIN_VALUE;
    private int pearlsBefore, teleportsBefore, flyingBefore;
    private int step;
    private boolean jumpHeld, rocket, pearlThrown, ate;
    private boolean direct, airborne, equipped, gliding;
    private long jumpRequestAt = Long.MIN_VALUE / 2;
    private double yaw, pitch;
    /** 走廊被挡时重选出的抬头角（NaN = 照常的巡航俯仰）；平飞走廊重新通了就放下 */
    private double climb = Double.NaN;
    private Vec3 escapeStart;
    private long rocketConfirmedAt = Long.MIN_VALUE / 2;
    private io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest firework = new io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest();

    /** Preserve the previous phase's unresolved native click instead of resetting and spending again. */
    public io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest fireworkRequest() { return firework; }

    public AirEscape firework(io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest request) {
        this.firework = request;
        return this;
    }

    public static AirEscape flight(BiPredicate<Vec3, Vec3> clear) {
        return new AirEscape(new Kit(q -> q.mace.elytraUsable ? q.mace.elytraHotbar : -1, q -> q.mace.firework,
                q -> q.mace.pearl, q -> q.mace.wearingElytra, q -> q.mace.groundY, clear));
    }

    /**
     * 载体技能（锤兵空战、跟随起飞）在空中转去逃的时机（v3_contracts §6 M5-A）：只读需要层的结论——敌压逃生（避险 ∧ 情境 pressed，SituationTags.pressedAvoid，
     * fix-designs C3：致死下落撑起的避险归载体车道），或是回血且有敌压、或已到逃逸血线仍看得见目标。
     * 飞行中的技能续做时目的地按当前需要给（v3.1 §2.6），这里是同一条
     */
    public static boolean needed(Snapshot s) {
        return needed(s, s.need);
    }

    /** 同一条，需要按 n 算（锤兵空中逃生做法 escape:maceAir 的可行性按被问的需要问，fix-designs R6-5） */
    public static boolean needed(Snapshot s, io.github.noncontextual.playerecho.brain.core.Need n) {
        if (io.github.noncontextual.playerecho.brain.core.SituationTags.pressedAvoid(s, n)) return true;
        if (n != io.github.noncontextual.playerecho.brain.core.Need.HEAL || !HealingFood.healPays(s)) return false;
        Snapshot.EnemyView target = s.target();
        return s.escapeLow && target != null && target.located() || pressured(s);
    }

    /**
     * 按地面起飞处理的离地高度上限（格，fix-designs C2；编码子代理取值）：原地跳 / 疾跑跳 / 暴击跳的顶点约 1.25 格，留余量到 2。
     * 离地、没在滑翔、离地面不超过这么高 = 一次小跳，先落地再按地面起飞，不对下落中的身体跑走廊预测
     */
    static final double HOP_HEIGHT = 2.0;

    /** 按地面起飞：站在地上，或离地没滑翔、贴近地面（一次小跳；地面高度未知时不算） */
    public static boolean takeoffFromGround(Snapshot s, double groundY) {
        if (s.self.onGround) return true;
        return !s.self.gliding && (!s.self.inWater || riptideLaunchable(s)) && Double.isFinite(groundY) && s.self.pos.y() - groundY <= HOP_HEIGHT;
    }

    private static boolean handsReady(Snapshot s) {
        return !s.mace.inventoryBusy && s.inv.cursorEmpty && s.inv.slotLock <= 0 && !s.descend.screenOpen;
    }

    /** A resource/geometry gate; no weapon, rank or healing-item requirement. */
    public boolean flightReady(SkillContext c) { return flightReady(c.snap, c.habit); }

    /** 这一刻按地面起飞（宿主地面高度）：直飞逃生的可行性按它分地面 / 空中两种 */
    public boolean fromGround(Snapshot s) { return takeoffFromGround(s, kit.groundY().applyAsDouble(s)); }

    public boolean flightReady(Snapshot s, io.github.noncontextual.playerecho.brain.data.HabitView habit) {
        if (!enabled(habit) || !s.mace.probed || !s.mace.elytraUsable || !(kit.elytra().applyAsInt(s) >= 0 || kit.wearingElytra().test(s)) || habit.num("tier.glide", 0) < 1 || habit.required("tier.firework") < 1
                || (kit.firework().applyAsInt(s) < 0 || s.mace.rocketStock < 1) && !firework.pending() && s.self.fireworkBoostLeft <= 0 || s.self.inWater && !riptideLaunchable(s) || s.self.climbing || s.self.vehicle) return false;
        boolean ground = takeoffFromGround(s, kit.groundY().applyAsDouble(s));
        if (ground && (!handsReady(s) || s.self.usingItem || s.mace.headroom < 4 || !Double.isFinite(kit.groundY().applyAsDouble(s)))) return false;
        // 激流升空是竖直的：头顶净空（上一行 headroom ≥ 4）够就能起，地面起跳的水平走廊不适用；升空后照常按空中走廊选向
        if (ground && riptideLaunchable(s)) return true;
        if (expert(s,habit)) {
            return !planner().options(s,habit,ground,0).isEmpty() || ground && !planner().urgentStraight(s).isEmpty();
        }
        if (ground) return takeoffClear(s, kit.groundY().applyAsDouble(s));
        return corridor(s, s.self.yaw, s.self.pitch, false) && corridor(s, escapeYaw(s), -10, true);
    }

    /** 起飞走廊查到的水平距离（格，fix-designs R4-7 AI 助手定）：爬升弧线一路查到前方这么远，封闭场地不可行 */
    static final double TAKEOFF_REACH = 16;
    /** 起跳顶点（格，原地跳约 1.25）；展开后到对准、放烟花前按 10° 低头滑的 tick（glide：离地后 look 10，滑起来再转 -10 放烟花） */
    static final double TAKEOFF_APEX = 1.25;
    static final int TAKEOFF_DEPLOY = 2;
    /** 推演上限（tick）：烟花推进下水平 16 格约 14 tick，到不了按不通算 */
    static final int TAKEOFF_TICKS = 40;

    /**
     * 地面起飞的走廊（R4-7；直飞逃生的可行性、锤兵 / 跟随起飞转逃共用这一处）：脚下起跳到顶点，按实际起飞弧线——展开后 10° 低头滑 TAKEOFF_DEPLOY tick，
     * 再朝逃离方向 -10° 带烟花推进（最短推进寿命）——逐 tick 查身体扫过的段，直到水平离起点 TAKEOFF_REACH 格。小跳（C2）从落脚点算
     */
    private boolean takeoffClear(Snapshot s, double groundY) {
        Vec3 foot = s.self.onGround ? s.self.pos : new Vec3(s.self.pos.x(), groundY, s.self.pos.z()), at = foot.add(new Vec3(0, TAKEOFF_APEX, 0));
        if (!flightClear.test(foot, at)) return false;
        double yaw = escapeYaw(s);
        Vec3 look = Ballistics.direction(yaw, -10);
        double[] v = {0, 0, 0};
        for (int t = 0; t < TAKEOFF_TICKS; t++) {
            Ballistics.glideStep(v, yaw, t < TAKEOFF_DEPLOY ? 10 : -10);
            Vec3 next = at.add(new Vec3(v[0], v[1], v[2]));
            if (!flightClear.test(at, next)) return false;
            at = next;
            if (at.sub(foot).horizontalLength() >= TAKEOFF_REACH) return true;
            if (t >= TAKEOFF_DEPLOY && t < TAKEOFF_DEPLOY + Ballistics.FIREWORK_LIFE_MIN) Ballistics.fireworkStep(v, look);
        }
        return false;
    }

    private boolean corridor(Snapshot s, double yaw, double pitch, boolean powered) {
        Vec3[] previous = {s.self.pos};
        // The native snapshot reports attached-rocket presence, not its randomized remaining lifetime.
        int boost = powered || s.self.fireworkBoostLeft>0 ? io.github.noncontextual.playerecho.brain.core.NetFlightSafety.TICKS : 0;
        return io.github.noncontextual.playerecho.brain.core.NetFlightSafety.forecast(s.self.pos, s.self.vel, yaw, pitch, boost, at -> {
            boolean clear = flightClear.test(previous[0], at); previous[0] = at;
            return clear ? io.github.noncontextual.playerecho.brain.core.NetFlightSafety.Cell.CLEAR : io.github.noncontextual.playerecho.brain.core.NetFlightSafety.Cell.BLOCK;
        }).clear();
    }

    public boolean beginFlight(SkillContext c) {
        if (!flightReady(c)) return false;
        begin(c, Method.GLIDE, true);
        return true;
    }

    private void begin(SkillContext c, Method method, boolean direct) {
        Snapshot s = c.snap;
        this.method = method; this.direct = direct;
        started = phaseAt = s.tick;
        step = 0; jumpHeld = rocket = pearlThrown = ate = false; jumpRequestAt = Long.MIN_VALUE / 2; riptideReleasedAt = Long.MIN_VALUE; riptideFetch = null;
        airborne = !takeoffFromGround(s, kit.groundY().applyAsDouble(s)); equipped = kit.wearingElytra().test(s); gliding = false;
        pearlAt = Long.MIN_VALUE; eatAt = Long.MIN_VALUE;
        escapeStart = s.self.pos; rocketConfirmedAt = Long.MIN_VALUE / 2;
        yaw = escapeYaw(s); climb = Double.NaN;
        previousSide = 0; planOrigin = null; lastPlan = s.tick; threatDistance = Double.POSITIVE_INFINITY;
        expert = method == Method.GLIDE && expert(s,c.habit);
        departing = expert && !airborne;
        if (expert) chooseCourse(c,departing,false);
    }

    public AirEscape(Kit kit) {
        this.kit = kit;
    }

    public Method method() {
        return method;
    }

    /** 这一刻能用的方法：鞘翅（快捷栏有或已穿）/ 珍珠（没冷却、挑得到 ≥ 8 格的落点） */
    boolean glideOk(Snapshot s, SkillContext c) {
        return (kit.elytra().applyAsInt(s) >= 0 || kit.wearingElytra().test(s)) && tier(c, "glide") >= 1;
    }

    private boolean canThrow(Snapshot s) {
        return kit.pearl().applyAsInt(s) >= 0 && !s.self.itemCooldowns.containsKey(ItemIds.PEARL)
                && PearlPlan.survivable(s);
    }

    boolean pearlOk(Snapshot s) {
        return canThrow(s) && PearlPlan.choose(s, kit.groundY().applyAsDouble(s), PearlPlan.MIN_AWAY, kit.clear()) != null;
    }

    private static int tier(SkillContext c, String atom) {
        return (int) Math.max(0, Math.min(3, c.habit.num("tier." + atom, 0)));
    }

    /**
     * 选滑翔还是珍珠（0 / 1；空集 −1）。选招三步（param_layers §4.1）：权重 = airEscape.*（每兵倍数已在习惯里）；去掉不可用的，只留整数档高的一档（tier.glide / tier.pearlThrow），
     * 同档按权重（I5：原来的档位乘数 (1 + 档) / 4 删除）。AC-AIREAT-1：有每兵 airEat.glide 习惯时权重再乘它（作者偏好边滑边吃）；没有（未经 GaitDraw 的档案）只用 airEscape.*
     */
    static int choose(SkillContext c, boolean glide, boolean pearl) {
        double eat = c.habit.num("airEat.glide", Double.NaN);
        double[] w = !Double.isNaN(eat) ? new double[]{c.habit.required("airEscape.glide") * eat, c.habit.required("airEscape.pearl") * (1 - eat)}
                : new double[]{c.habit.required("airEscape.glide"), c.habit.required("airEscape.pearl")};
        return io.github.noncontextual.playerecho.brain.core.TierPick.pick(w, new boolean[]{glide, pearl}, new int[]{tier(c, "glide"), tier(c, "pearlThrow")},
                io.github.noncontextual.playerecho.brain.skill.Proficiency.k(c.habit), c.rng);
    }

    /** 选方法并开始；都不行返回 false */
    public boolean begin(SkillContext c) {
        Snapshot s = c.snap;
        if (s.inv.slotOf(ItemIds.HEAL) < 0 && s.inv.slotOf(ItemIds.HEAL_ENCHANTED) < 0) return false;
        int k = choose(c, glideOk(s, c), pearlOk(s));
        if (k < 0) return false;
        if (k == 0 && expert(s,c.habit) && !flightReady(c)) { if (!pearlOk(s)) return false; k=1; }
        begin(c, k == 0 ? Method.GLIDE : Method.PEARL, false);
        return true;
    }

    /** 滑走的方向：背向看得见的敌人重心，有看得见的自己人时往自己人那边偏一半 */
    static double escapeYaw(Snapshot s) {
        double ex = 0, ez = 0;
        int n = 0;
        for (Snapshot.EnemyView e : PearlPlan.visibleEnemies(s)) {
            if (!e.located()) continue;
            ex += e.pos.x() - s.self.pos.x();
            ez += e.pos.z() - s.self.pos.z();
            n++;
        }
        double ax = n == 0 ? -Math.sin(Math.toRadians(s.self.yaw)) : -ex / n, az = n == 0 ? Math.cos(Math.toRadians(s.self.yaw)) : -ez / n;
        double len = Math.max(1e-6, Math.hypot(ax, az));
        ax /= len;
        az /= len;
        if (io.github.noncontextual.playerecho.brain.core.Prof.profile) io.github.noncontextual.playerecho.brain.core.Prof.count("b1:alliesRead", 1);
        java.util.List<Vec3> allies = s.mace.allies();
        if (!allies.isEmpty()) {
            double fx = 0, fz = 0;
            for (Vec3 a : allies) {
                fx += a.x() - s.self.pos.x();
                fz += a.z() - s.self.pos.z();
            }
            double fl = Math.hypot(fx, fz);
            // 自己人在敌人那一侧（往那边飞要穿过敌群）就不偏
            if (fl > 1e-6 && (fx * ax + fz * az) / fl > -0.2) {
                ax = ax + fx / fl * 0.5;
                az = az + fz / fl * 0.5;
            }
        }
        return Ballistics.yawTo(ax, az);
    }

    public Out tick(IntentOwner r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        long now = s.tick;
        if (expert) planner().observeInput(now);
        boolean confirmed = firework.observe(now, s.mace.rocketStock, ItemIds.ROCKET.equals(s.report.consumed), s.self.fireworkBoostLeft > 0);
        if (confirmed || ItemIds.ROCKET.equals(s.report.consumed)) { rocket = true; rocketConfirmedAt = now; }
        else if (!firework.pending() && s.self.fireworkBoostLeft > 0) rocket = true;
        if (eatAt != Long.MIN_VALUE && (ItemIds.GOLDEN_APPLE.equals(s.self.ate) || ItemIds.ENCHANTED_APPLE.equals(s.self.ate))) ate = true;
        if (firework.expired(now)) firework.reset();
        if (now - started > MAX_ESCAPE_TICKS) return Out.FAILED;
        // C2：开始时贴着地面的小跳还没落地（还没按过起跳）：按地面起飞等落地，不对下落中的身体跑走廊预测
        if (method == Method.GLIDE && !s.self.onGround && !s.self.inWater && !hopping(s)) {
            if (expert) {
                boolean blocked = !planner().arc(s,new EscapeCoursePlanner.Course(yaw,cruise(CRUISE),0),false,new io.github.noncontextual.playerecho.brain.core.FlightEnvelope.Budget());
                double nearest = nearestThreat(s);
                // The selected ground course certifies the first powered leg. A stationary pre-boost glide
                // cannot substitute its six-tick unpowered horizon for the 16-block departure corridor.
                if (departing && s.self.pos.sub(escapeStart).horizontalLength() >= TAKEOFF_REACH) departing=false;
                boolean flank = !departing && EscapeCoursePlanner.gain(s,yaw) < -.25;
                boolean stalled = !departing && now-lastPlan >= 10 && nearest+1 < threatDistance
                        && planOrigin != null && s.self.pos.sub(planOrigin).length()>2;
                if (blocked && departing) return Out.FAILED;
                if ((blocked || (flank || stalled) && now-lastPlan >= 4) && !chooseCourse(c,false,true) && blocked) return Out.FAILED;
            } else {
            if (!Double.isNaN(climb) && corridor(s, yaw, CRUISE, false)) climb = Double.NaN;
            // R5-7：眼前走廊被挡先在技能内重选方向 / 爬升，候选全挡才交回（原来直接 FAILED，惯性撞墙）
            if (!corridor(s, s.self.yaw, s.self.pitch, false) && !steer(s, false)) return Out.FAILED;
            }
        }
        return method == Method.PEARL ? pearl(r, c, out) : glide(r, c, out);
    }

    /** 直飞按地面起飞开始、还没按过起跳，身体还在开始时那一次小跳里（离地、贴近地面） */
    private boolean hopping(Snapshot s) {
        return direct && !airborne && jumpRequestAt < started && !s.self.onGround && takeoffFromGround(s, kit.groundY().applyAsDouble(s));
    }

    private Out glide(IntentOwner r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap; long now = s.tick;
        boolean wearing = kit.wearingElytra().test(s);
        if (direct && !airborne) {
            boolean hop = hopping(s);
            if (!s.self.onGround && !hop) {
                airborne = true; phaseAt = now;
                if (now - jumpRequestAt < 2) { look(r, out, s, yaw, 10); keys(r, out, false); return Out.RUNNING; }
                // An intervening native frame already released JUMP; do not waste another LOD decision.
            } else {
                // 激流起飞自己出视线和快捷栏：先于地面起飞的看向，免得同一帧两个 LOOK
                if (wearing && !hop && riptideLaunch(r, out, s, c.habit)) { equipped = true; return Out.RUNNING; }
                look(r, out, s, yaw, -25);
                if (s.self.inWater && !riptideLaunchable(s) || expert && s.mace.headroom < 4 || now - phaseAt > 30) return Out.FAILED;
                if (!wearing) {
                    keys(r, out, false);
                    if (handsReady(s) && (now - phaseAt) % 3 == 0) use(r, out, kit.elytra().applyAsInt(s));
                    return Out.RUNNING;
                }
                if (!equipped) { equipped = true; phaseAt = now; }
                // 小跳里先不按起跳：落地后按地面起飞
                boolean aligned = !expert || Math.abs(Angles.wrapWithOffset(s.self.yaw-yaw)) <= 12;
                keys(r, out, aligned && !hop && jump(now));
                return Out.RUNNING;
            }
        }
        if (s.self.onGround || s.self.inWater) return Out.DONE;
        if (!s.self.gliding) {
            look(r, out, s, yaw, 10);
            if (!wearing) {
                keys(r, out, false);
                int slot = kit.elytra().applyAsInt(s);
                if (slot < 0 || !s.mace.elytraUsable) return Out.FAILED;
                if (handsReady(s) && (now - phaseAt) % 3 == 0) use(r, out, slot);
                return now - phaseAt > 12 ? Out.FAILED : Out.RUNNING;
            }
            keys(r, out, jump(now));
            return now - phaseAt > 30 ? Out.FAILED : Out.RUNNING;
        }
        if (!gliding) { gliding = true; phaseAt = now; }
        keys(r, out, false);
        if (firework.pending()) {
            look(r, out, s, yaw, cruise(CRUISE));
            if (s.self.usingItem) out.submit(Intent.of(r).put(Channel.MOUSE_R, Button.RELEASE));
            return Out.RUNNING;
        }
        if (!direct && (kit.firework().applyAsInt(s) < 0 || tier(c, "firework") < 1) && !firework.pending()) rocket = true;
        double awayDist = escapeStart == null ? 0 : s.self.pos.sub(escapeStart).horizontalLength();
        if (rocket && pressured(s) && awayDist < MAX_ESCAPE_DIST && s.self.fireworkBoostLeft <= 0 && now - rocketConfirmedAt >= 6
                && kit.firework().applyAsInt(s) >= 0 && s.mace.rocketStock > 0 && tier(c, "firework") >= 1) {
            rocket = false; phaseAt = now;
        }
        if (!rocket) {
            look(r, out, s, yaw, cruise(CRUISE));
            if (s.self.usingItem) {
                out.submit(Intent.of(r).put(Channel.MOUSE_R, Button.RELEASE));
                return Out.RUNNING;
            }
            if (firework.pending()) return Out.RUNNING;
            if (now - phaseAt > 40 || kit.firework().applyAsInt(s) < 0 || s.mace.rocketStock < 1) return Out.FAILED;
            double angle = Angles.wrapWithOffset(s.self.yaw - yaw);
            if (handsReady(s) && Math.abs(angle) <= 12 && Math.abs(s.self.pitch - cruise(CRUISE)) < 8) {
                // 带推进的走廊被挡：同样先重选方向 / 爬升，转到位后下一次再放
                if (expert && !planner().arc(s,new EscapeCoursePlanner.Course(yaw,cruise(CRUISE),0),true,new io.github.noncontextual.playerecho.brain.core.FlightEnvelope.Budget()))
                    return !departing && chooseCourse(c,false,true) ? Out.RUNNING : Out.FAILED;
                if (!expert && !corridor(s, yaw, cruise(CRUISE), true)) return steer(s, true) ? Out.RUNNING : Out.FAILED;
                if (expert) out.submit(Intent.of(r).put(Channel.HOTBAR,new HotbarSlot(kit.firework().applyAsInt(s)))
                        .put(Channel.MOUSE_R,Button.CLICK).plan(io.github.noncontextual.playerecho.brain.core.MoveGuard.Plan.flight("airEscapeRocket")));
                else use(r, out, kit.firework().applyAsInt(s));
                firework.submit(now, s.mace.rocketStock, s.mace.fireworkFlight, s.self.fireworkBoostLeft > 0);
            }
            return Out.RUNNING;
        }
        boolean boosting = s.self.fireworkBoostLeft > 0;
        boolean canRocket = kit.firework().applyAsInt(s) >= 0 && s.mace.rocketStock > 0 && tier(c, "firework") >= 1;
        boolean canPearl = !pearlThrown && canThrow(s);
        PearlPlan.Pick pearlPick = !boosting && canPearl && (awayDist >= PearlPlan.MIN_AWAY || s.self.pos.y() - (escapeStart == null ? s.self.pos.y() : escapeStart.y()) >= 10)
                ? PearlPlan.choose(s, kit.groundY().applyAsDouble(s), PearlPlan.MIN_AWAY, kit.clear()) : null;
        double climbBias = c.habit == null ? 1.0 : Math.clamp(c.habit.required("escapeCourse.climb"), 0, 2);
        var directive = AirEscapeUtility.evaluate(s, escapeStart, yaw, previousSide, now - started,
                pressured(s), boosting, canRocket, ate, canPearl, pearlPick != null, climbBias);
        if (directive.mode() == AirEscapeUtility.Maneuver.AERIAL_PEARL && pearlPick != null) {
            climb = Double.NaN;
            method = Method.PEARL;
            yaw = pearlPick.yaw();
            pitch = pearlPick.pitch();
            step = 1;
            phaseAt = now;
            return pearl(r, c, out);
        }
        if (directive.mode() == AirEscapeUtility.Maneuver.SPIRAL_LAND) {
            climb = Double.NaN;
            look(r, out, s, directive.yaw(), directive.pitch());
            if (pressured(s)) return Out.RUNNING;
            return eat(r, s, out);
        }
        if (directive.mode() == AirEscapeUtility.Maneuver.CLIMB_RESET) {
            look(r, out, s, directive.yaw(), directive.pitch());
        } else {
            look(r, out, s, directive.yaw(), cruise(directive.pitch()));
        }
        if (awayDist < PearlPlan.MIN_AWAY || pressured(s)) return Out.RUNNING;
        return eat(r, s, out);
    }

    public static boolean pressured(Snapshot s) {
        return pressured(s, s.targets) || pressured(s, s.mace.others);
    }

    private static boolean pressured(Snapshot s, java.util.List<Snapshot.EnemyView> enemies) {
        for (Snapshot.EnemyView enemy : enemies)
            if (enemy.located() && enemy.pos.sub(s.self.pos).horizontalLength() < PearlPlan.MIN_AWAY) return true;
        return false;
    }

    /** 平飞放烟花的俯仰（抬头 10°）；最大水平逃逸距离（防窜太远拉新区块卡服）；爬升转降落/珍珠的高度阈值；受控降落俯仰 */
    static final double CRUISE = -10;
    static final double MAX_ESCAPE_DIST = 48.0;
    static final double CLIMB_PEAK_DY = 18.0;
    static final double LAND_PITCH = 32.0;
    static final int MAX_ESCAPE_TICKS = 140;
    /** 重选的候选：离当前逃离方向的水平偏角（近的先、左右交替）× 抬头角（平飞 → 爬升）；同一方向先试爬升再转向，尽量不偏离逃离方向 */
    static final double[] STEER_YAW = {0, 30, -30, 60, -60, 90, -90, 135, -135, 180};
    static final double[] STEER_PITCH = {CRUISE, -35, -60};

    /**
     * 走廊被挡时在本技能内重选（R5-7，同一技能的执行，不交别处）：按候选顺序找第一条走廊通的（偏角, 抬头角），改逃离方向与俯仰；
     * 抬头角取巡航值时放下爬升。全挡返回 false（调用方 FAILED）
     */
    private boolean steer(Snapshot s, boolean powered) {
        for (double dy : STEER_YAW)
            for (double p : STEER_PITCH) {
                double y = Angles.wrapWithOffset(yaw + dy);
                if (!corridor(s, y, p, powered)) continue;
                yaw = y;
                climb = p == CRUISE ? Double.NaN : p;
                return true;
            }
        return false;
    }

    /** 这一刻的俯仰：在爬升就按爬升角，否则按这一段原来的俯仰 */
    private double cruise(double ordinary) {
        return Double.isNaN(climb) ? ordinary : climb;
    }

    private boolean jump(long now) {
        boolean press = now - jumpRequestAt >= 2;
        if (press) jumpRequestAt = now;
        jumpHeld = press;
        return press;
    }

    /** pvp_riptide_mace_cart §激流起飞：戟在身上任何一格（背包里的先取上来，1 tick，hotbar_lru_1207 §4） */
    public static boolean riptideLaunchable(Snapshot s) {
        return s.mace.riptideSlot >= 0 && s.mace.riptideWet && s.mace.headroom >= 4
                && !s.self.gliding && !s.self.vehicle;
    }

    private long riptideReleasedAt = Long.MIN_VALUE;
    private io.github.noncontextual.playerecho.brain.control.Fetch riptideFetch;

    private boolean riptideLaunch(IntentOwner r, IntentSink out, Snapshot s, io.github.noncontextual.playerecho.brain.data.HabitView h) {
        if (riptideReleasedAt != Long.MIN_VALUE) return s.tick - riptideReleasedAt < 3;
        if (!riptideLaunchable(s)) return false;
        int slot = s.mace.riptideSlot;
        if (slot >= 9) {
            if (riptideFetch == null || riptideFetch.finished()) riptideFetch = io.github.noncontextual.playerecho.brain.control.Fetch.toHotbar(s, slot, "riptide", h, null);
            if (riptideFetch == null) return false;
            out.submit(riptideFetch.intent(r));
            return true;
        }
        double pitch = RIPTIDE_PITCH;
        boolean aligned = Math.abs(Angles.wrapWithOffset(s.self.yaw - yaw)) <= 12 && Math.abs(s.self.pitch - pitch) <= 12;
        boolean release = aligned && s.inv.selected == slot && ItemIds.TRIDENT.equals(s.self.activeItem) && s.self.useTicks >= Ballistics.TRIDENT_MIN_USE;
        var input = Intent.of(r).put(Channel.MOVE_PLANAR, new Move(0, 0)).put(Channel.SPRINT, false).put(Channel.JUMP, false)
                .put(Channel.LOOK, new Aim(s.self.eye.add(Ballistics.direction(yaw, pitch).scale(Ballistics.REACH)), 12, true))
                .put(Channel.HOTBAR, new HotbarSlot(slot)).put(Channel.MOUSE_R, release ? Button.RELEASE : Button.HOLD);
        input.chargedItem = ItemIds.TRIDENT;
        out.submit(input);
        if (release) riptideReleasedAt = s.tick;
        return true;
    }

    static final double RIPTIDE_PITCH = -50;

    private void use(IntentOwner r, IntentSink out, int slot) {
        if (slot >= 0 && !firework.pending()) out.submit(Intent.of(r).put(Channel.HOTBAR, new HotbarSlot(slot)).put(Channel.MOUSE_R, Button.CLICK));
    }

    private Out pearl(IntentOwner r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        long now = s.tick;
        if (!pearlThrown && pearlAt != Long.MIN_VALUE) {
            if (now - pearlAt >= 6) return Out.FAILED;
            boolean confirmed = s.inv.count(ItemIds.PEARL) < pearlsBefore || ItemIds.PEARL.equals(s.report.consumed)
                    || s.self.itemCooldowns.containsKey(ItemIds.PEARL) || s.self.pearlTeleports > teleportsBefore
                    || s.self.ownPearls > flyingBefore;
            if (now == pearlAt || !confirmed) return Out.RUNNING;
            pearlThrown = true;
            eatAt = now;
        }
        if (!pearlThrown && !canThrow(s)) return Out.FAILED;
        keys(r, out, false);
        if (firework.pending()) {
            look(r,out,s,yaw,10);
            if (s.self.usingItem) out.submit(Intent.of(r).put(Channel.MOUSE_R,Button.RELEASE));
            return Out.RUNNING;
        }
        if (pearlThrown) return eat(r, s, out);
        // 到顶点再挑（之前位置还在变）；之后每 4 tick 按新位置重挑
        if (s.self.vel.y() > 0.1 && !s.self.onGround) {
            out.submit(Intent.of(r).subPriority(-1).put(Channel.HOTBAR, new HotbarSlot(kit.pearl().applyAsInt(s))).put(Channel.MOUSE_R, Button.RELEASE));
            return Out.RUNNING;
        }
        if (step == 0 || (now - phaseAt) % 4 == 0) {
            // 空中逃生允许对准后按基础距离出手，提前扔时仍要留余量。
            // （扔出那一 tick 的速度和规划时差一 tick 重力），原来只按 8 格挑，套件里约 1/3 次落在最近敌人 7.2–8 格
            PearlPlan.Pick pick = PearlPlan.choose(s, kit.groundY().applyAsDouble(s), PearlPlan.PREFERRED_AWAY, kit.clear());
            if (pick == null) pick = PearlPlan.choose(s, kit.groundY().applyAsDouble(s), PearlPlan.MIN_AWAY, kit.clear());
            if (pick == null) return s.self.onGround ? Out.FAILED : Out.RUNNING;
            yaw = pick.yaw();
            pitch = pick.pitch();
            step = 1;
        }
        look(r, out, s, yaw, pitch);
        out.submit(Intent.of(r).subPriority(-1).put(Channel.HOTBAR, new HotbarSlot(kit.pearl().applyAsInt(s))).put(Channel.MOUSE_R, Button.RELEASE));
        double dy = Angles.wrapWithOffset(s.self.yaw - yaw), dp = s.self.pitch - pitch;
        double off = Math.hypot(dy * Math.cos(Math.toRadians(s.self.pitch)), dp);
        if (off < 5 || off < 30 && PearlPlan.safeNow(s, kit.groundY().applyAsDouble(s), PearlPlan.RELEASE_AWAY, kit.clear())) {
            pearlsBefore = s.inv.count(ItemIds.PEARL);
            teleportsBefore = s.self.pearlTeleports;
            flyingBefore = s.self.ownPearls;
            out.submit(Intent.of(r).put(Channel.HOTBAR, new HotbarSlot(kit.pearl().applyAsInt(s))).put(Channel.MOUSE_R, Button.CLICK));
            pearlAt = now;
        }
        if (s.self.onGround && now - started > 10) return Out.FAILED;
        return Out.RUNNING;
    }

    public static int mealSlot(Snapshot s) {
        int slot = s.inv.slotOf(ItemIds.HEAL);
        return slot >= 0 ? slot : s.inv.slotOf(ItemIds.HEAL_ENCHANTED);
    }

    /** Only native self.ate confirms a meal; interruption retries and attempt exhaustion asks the owner for recovery. */
    private Out eat(IntentOwner r, Snapshot s, IntentSink out) {
        if (firework.pending()) {
            if (s.self.usingItem) out.submit(Intent.of(r).put(Channel.MOUSE_R,Button.RELEASE));
            return Out.RUNNING;
        }
        if (ate) return direct && pressured(s) ? Out.RUNNING : Out.DONE;
        int slot = mealSlot(s);
        if (slot < 0) return direct && pressured(s) ? Out.RUNNING : Out.DONE;
        if (eatAt == Long.MIN_VALUE) eatAt = s.tick;
        if (s.tick - eatAt > 60) return Out.FAILED;
        if (!handsReady(s)) return Out.RUNNING;
        boolean eating = s.self.activeConsumable && (ItemIds.GOLDEN_APPLE.equals(s.self.activeItem) || ItemIds.ENCHANTED_APPLE.equals(s.self.activeItem));
        if (s.self.usingItem && !eating) {
            out.submit(Intent.of(r).put(Channel.MOUSE_R, Button.RELEASE));
            return Out.RUNNING;
        }
        out.submit(Intent.of(r).put(Channel.HOTBAR, new HotbarSlot(slot)).put(Channel.MOUSE_R, eating ? Button.HOLD : Button.CLICK));
        return Out.RUNNING;
    }

    private void look(IntentOwner r, IntentSink out, Snapshot s, double yaw, double pitch) {
        Vec3 at = s.self.eye.add(Ballistics.direction(yaw, Math.max(-89.5, Math.min(89.5, pitch))).scale(8));
        var look = Intent.of(r).put(Channel.LOOK, Aim.track(at, 2));
        if (expert) look.plan(io.github.noncontextual.playerecho.brain.core.MoveGuard.Plan.flight("airEscapeCourse"));
        out.submit(look);
    }

    private void keys(IntentOwner r, IntentSink out, boolean jump) {
        out.submit(Intent.of(r).put(Channel.MOVE_PLANAR, new Move(0, 0)).put(Channel.JUMP, jump).put(Channel.SPRINT, false).put(Channel.SNEAK, false).plan(io.github.noncontextual.playerecho.brain.core.MoveGuard.Plan.flight("airEscape")));
    }
}
