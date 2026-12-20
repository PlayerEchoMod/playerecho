package io.github.noncontextual.playerecho.brain.skill.mobility;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.skill.flight.Recovery;
import io.github.noncontextual.playerecho.brain.core.ItemValue;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.skill.Proficiency;
import io.github.noncontextual.playerecho.brain.core.TierPick;
import io.github.noncontextual.playerecho.brain.control.route.ItemCounts;
import io.github.noncontextual.playerecho.brain.core.DescendView;
import io.github.noncontextual.playerecho.brain.core.FallRescue;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;

/** 摔落途中的自救：挑水桶、珍珠、鞘翅 */
public final class RescueMove {
    private final Descend descend;

    RescueMove(Descend descend) {
        this.descend = descend;
    }

    /** 这次下落让给空中恢复的做法（等它接手）、让出的 tick；它做不了的做法这次下落不再选 */
    private Descend.Method airPick;
    private long airPickAt;
    private final java.util.EnumSet<Descend.Method> airRefused = java.util.EnumSet.noneOf(Descend.Method.class);
    /** 这次下落里每种做法失败了几次（按 Method.ordinal；到 RESCUE_RESELECT_MAX 这次下落不再选那一种） */
    private final int[] rescueFails = new int[Descend.Method.values().length];
    /** 放块自救这次要放的那种（按效用选，rescueValue） */
    String rescueBlock;
    /** 各做法的效用（日志用） */
    final double[] rescueU = new double[Descend.RESCUE.length];
    /** 一次下落里同一种做法最多失败几次；到了这次下落不再选那一种，别的照选 */
    static final int RESCUE_RESELECT_MAX = 4;
    /** 让给空中恢复后等它接手的 tick；过了还没接就自己做 */
    static final int AIR_HANDOFF = 2;

    /** 落地 / 入水：一次下落的记账清零 */
    void landed() {
        java.util.Arrays.fill(rescueFails, 0);
        airPick = null;
        airRefused.clear();
    }

    void failed(Descend.Method m, Snapshot s) {
        if (++rescueFails[m.ordinal()] >= RESCUE_RESELECT_MAX) descend.listener.event("rescue " + m.key() + " failed " + RESCUE_RESELECT_MAX + " times: not picked again this fall", s);
    }

    void yieldToAir(Descend.Method m, Snapshot s) {
        airPick = m;
        airPickAt = s.tick;
        descend.listener.event("rescue yield " + m.key() + " to airRecovery", s);
    }

    /** 让出后空中恢复迟迟没接：它已经在做就交给它，否则自己做 */
    void airTimeout(SkillContext c) {
        if (airPick == null || c.snap.tick - airPickAt <= AIR_HANDOFF) return;
        Descend.Method m = airPick;
        airPick = null;
        boolean running = descend.airRecoveryRunning.getAsBoolean();
        descend.listener.event("rescue " + m.key() + (running ? ": airRecovery already running, leaving it" : " not taken by airRecovery, doing it"), c.snap);
        if (!running) beginRescue(m, c);
    }

    /**
     * 失足自救选做法（design/fall_rescue.md §5）：用得上（rescueUsable）、没被 fallRescue.disabled 关掉、这次下落空中恢复没拒过的各算效用（rescueValue），
     * 去掉比最好的差 fallRescue.band 以上的，剩下的按选招三步破平手（只留最高整数档、同档按每兵 fallRescue.unit.* / 基础 fallRescue.w.* 抽；权重 0 = 平手时不选它）；
     * 空集为 null。各做法的效用写进 rescueU（日志用）；放块写进要放的那种（rescueBlock）
     */
    Descend.Method rescueChoice(SkillContext c) {
        boolean[] ok = new boolean[Descend.RESCUE.length];
        int[] tier = new int[Descend.RESCUE.length];
        String off = "," + c.habit.str("fallRescue.disabled", "") + ",";
        java.util.Arrays.fill(rescueU, Double.NaN);
        for (int i = 0; i < ok.length; i++) {
            ok[i] = !off.contains("," + Descend.RESCUE_KEYS[i] + ",") && !airRefused.contains(Descend.RESCUE[i]) && rescueFails[Descend.RESCUE[i].ordinal()] < RESCUE_RESELECT_MAX
                    && rescueUsable(Descend.RESCUE[i], c);
            if (ok[i]) rescueU[i] = rescueValue(Descend.RESCUE[i], c);
            tier[i] = Descend.selTier(Descend.RESCUE[i], c);
        }
        boolean[] keep = RescueUtility.nearBest(rescueU, ok, c.habit.required("fallRescue.band"));
        int k = TierPick.pick(RescueUtility.tieWeights(Descend.rescueWeights(c.habit), keep), keep, tier,
                Proficiency.k(c.habit), c.rng);
        return k < 0 ? null : Descend.RESCUE[k];
    }

    /**
     * 一种做法此刻的效用（生命点）：没成 = 照预测摔伤（fallDamage）落地；成的概率按执行方的误差模型——水桶 / 放块 / 风弹看出手时机落不落在窗口里，
     * 珍珠看瞄准落不落在落点窗口里，鞘翅看穿上 + 展开赶不赶得在落地前（elytraOdds），拐进水里按可用即成。放块对快捷栏里每一种减伤方块各算一次
     * （剩下的伤按 FallModel.damage 与落点修正，FallRescue.clutchDamage），取最好的那种记进 rescueBlock
     */
    double rescueValue(Descend.Method m, SkillContext c) {
        Snapshot s = c.snap;
        DescendView d = s.descend;
        double ehp = s.self.hp + s.self.absorption, h = Descend.height(s), vy = s.self.vel.y(), fail = RescueUtility.loss(d.fallDamage, ehp);
        ProfParams pp = descend.params(m, c);
        return switch (m) {
            case STEER -> RescueUtility.value(1, 0, fail, ehp, 0);
            case ELYTRA -> RescueUtility.value(elytraOdds(c, Ballistics.ticksToLand(h, vy), h, vy), 0, fail, ehp, 0);
            case WATER -> RescueUtility.value(RescueUtility.timing(Ballistics.waterWindow(h, vy), pp.need("water.timingSd")), 0, fail, ehp, 0);
            case BLOCK -> {
                double pb = RescueUtility.timing(Ballistics.waterWindow(h, vy), pp.need("wind.timingSd")), best = Double.NEGATIVE_INFINITY;
                rescueBlock = null;
                for (String b : FallRescue.CLUTCH_BLOCKS) {
                    if (s.inv.slotOf(b) < 0) continue;
                    double u = RescueUtility.value(pb, FallRescue.clutchDamage(d, b), fail, ehp, NeedValue.cost(s, b));
                    if (u > best) {
                        best = u;
                        rescueBlock = b;
                    }
                }
                yield best;
            }
            case WIND -> RescueUtility.value(RescueUtility.timing(Ballistics.windWindow(h, vy), pp.need("wind.timingSd")), 0, fail, ehp,
                    NeedValue.cost(s, ItemIds.WIND));
            case PEARL -> RescueUtility.value(pearlOdds(c), Descend.pearlDamage(d), fail, ehp, NeedValue.cost(s, ItemIds.PEARL));
        };
    }

    /**
     * 虚空自救选鞘翅还是珍珠（0 / 1；空集 −1；design/fall_rescue.md §5）：用得上（ok）且没被 voidRescue.disabled 关掉的各算效用写进 u（用不了为 NaN），
     * 去掉比最好的差 fallRescue.band 以上的，剩下的按选招三步破平手（档 = tier.glide / tier.pearlThrow，同档按 voidRescue 权重 × 每兵倍数；权重 0 = 平手时不选它）
     */
    int voidChoice(SkillContext c, boolean[] ok, double[] u) {
        Snapshot s = c.snap;
        DescendView d = s.descend;
        String off = "," + c.habit.str("voidRescue.disabled", "") + ",";
        boolean[] use = new boolean[2];
        double ehp = s.self.hp + s.self.absorption, fail = RescueUtility.voidLoss(ehp);
        java.util.Arrays.fill(u, Double.NaN);
        if (use[0] = ok[0] && !off.contains(",elytra,")) {
            int left = d.glideVoid && s.self.gliding && d.wearingElytra ? Integer.MAX_VALUE : Math.max(d.voidTicks, d.voidDeadline);
            u[0] = RescueUtility.value(elytraOdds(c, left, Double.NaN, 0), 0, fail, ehp, voidRocketCost(s));
        }
        if (use[1] = ok[1] && !off.contains(",pearl,"))
            u[1] = RescueUtility.value(pearlOdds(c), Descend.pearlDamage(d), fail, ehp, NeedValue.cost(s, ItemIds.PEARL));
        boolean[] keep = RescueUtility.nearBest(u, use, c.habit.required("fallRescue.band"));
        return TierPick.pick(RescueUtility.tieWeights(Descend.voidWeights(c.habit), keep), keep,
                new int[]{Descend.selTier(Descend.Method.ELYTRA, c), Descend.selTier(Descend.Method.PEARL, c)}, Proficiency.k(c.habit), c.rng);
    }

    /**
     * 本兵穿鞘翅救得成的概率。穿上要的 tick：已穿 0；快捷栏右键 1 + 看到穿上 1；背包取物 inv.fetchTicks + 看到 1。之后离地等 glide.openDelay（按档的分布）按空格、下一 tick 进入滑翔。
     * 失足（h 有值）：进入滑翔后落地前要拉平到 vy &gt; GLIDE_SAFE_VY（Ballistics.glideLevelsOff），否则照摔；虚空（h = NaN）：进入滑翔要早于 left tick（掉到底部）
     */
    double elytraOdds(SkillContext c, int left, double h, double vy) {
        if (left == Integer.MAX_VALUE) return 1;
        Snapshot s = c.snap;
        DescendView d = s.descend;
        int equip = d.wearingElytra ? 0 : s.inv.slotOf(ItemIds.ELYTRA) >= 0 ? 2 : Fetch.ticks(c.habit) + 1;
        ProfParams pp = descend.params(Descend.Method.ELYTRA, c);
        Dist open;
        try {
            open = pp == null ? null : pp.dist("glide.openDelay");
        } catch (IllegalArgumentException e) {
            open = null;
        }
        // 最多能等几 tick 才按空格还来得及
        double budget;
        if (Double.isNaN(h)) budget = left - 1 - equip - 1;
        else {
            int o = -1;
            while (o < 60 && Ballistics.glideLevelsOff(h, vy, equip + o + 2)) o++;
            budget = o;
        }
        return open == null ? (budget >= 1 ? 1 : 0) : RescueUtility.atMost(open, budget);
    }

    /** 飞回落点要烧的烟花的边际价（ItemValue）：不放烟花滑得过去为 0 */
    static double voidRocketCost(Snapshot s) {
        DescendView d = s.descend;
        if (d.safeAt == null) return 0;
        Vec3 pos = s.self.pos;
        double dist = Math.hypot(d.safeAt.x() - pos.x(), d.safeAt.z() - pos.z()), climb = d.safeAt.y() + 1 - pos.y();
        if (Ballistics.glideReach(dist, climb, 0, d.fireworkFlight)) return 0;
        return ItemValue.dropLoss(ItemIds.ROCKET, d.fireworks, Ballistics.rocketsNeeded(dist, climb, d.fireworkFlight));
    }

    /** 这一扔落得上去的概率（RescueUtility.aim：本兵 pearlThrow 档与瞄准误差，落点窗口角半径 voidPearlTol） */
    double pearlOdds(SkillContext c) {
        ProfParams pp = descend.params(Descend.Method.PEARL, c);
        return RescueUtility.aim(descend.atomTier(Descend.Method.PEARL, c), c.snap.descend.voidPearlTol, pp == null ? 0 : pp.need("pearlThrow.aimSd"));
    }

    /**
     * 选定的按时机出手的做法还没出手就用不上了（物品没了、冷却、风弹窗口过了、要放的那种方块用完了）：算这次没成，交回 rescueChoice 按此刻重选
     * （design/fall_rescue.md §5）
     */
    boolean rescueStale(SkillContext c) {
        if (!descend.rescue || descend.voidMode || descend.phase != Descend.Phase.FALL || descend.clicked) return false;
        return switch (descend.method) {
            case WATER, WIND -> !rescueUsable(descend.method, c);
            case BLOCK -> !rescueUsable(descend.method, c) || descend.clutchItem == null || c.snap.inv.slotOf(descend.clutchItem) < 0;
            default -> false;
        };
    }

    /** 效用选中的鞘翅 / 风弹由空中恢复执行（它挂着、且手上正是它能用的那件：鞘翅在快捷栏或已穿、风弹在快捷栏） */
    boolean yieldsToAir(Descend.Method m, Snapshot s) {
        if (!descend.airRecoveryHasGear.test(s)) return false;
        return switch (m) {
            case ELYTRA -> (s.mace.elytraHotbar >= 0 || s.mace.wearingElytra) && s.mace.elytraUsable;
            case WIND -> s.mace.wind >= 0;
            default -> false;
        };
    }

    /**
     * 空中恢复开始前问（宿主接到 AirRecovery.handoff）：null = 不归失足自救管，照它自己的顺序；NONE = 失足自救在选 / 在做，别开始；ELYTRA / WIND = 效用选中、只做这一种
     */
    public Recovery.Method airCall(Snapshot s) {
        if (airPick != null) return airPick == Descend.Method.ELYTRA ? Recovery.Method.ELYTRA
                : Recovery.Method.WIND;
        if (descend.phase != Descend.Phase.IDLE) return Recovery.Method.NONE;
        if (!descend.rescueEnabled.getAsBoolean() || descend.rescueDecided || descend.rescueNone || !rescuePending(s)) return null;
        return Recovery.Method.NONE;
    }

    /**
     * 失足自救这次下落会不会选（空中恢复先等它）：探针已判失足（已摔 ≥ 1.3 格）就按 rescueNeeded；还没判的前几 tick 按离地高度预测的摔伤
     * （Recovery.expectedDamage，空中恢复自己的开始条件也用它）到没到自救线
     */
    static boolean rescuePending(Snapshot s) {
        DescendView d = s.descend;
        if (d.falling) return Descend.rescueNeeded(s);
        return !s.self.onGround && s.self.vel.y() < 0 && !s.self.gliding && !s.self.inWater && !s.self.vehicle && !d.explosionLift && !d.voidFall
                && Recovery.expectedDamage(s) >= Descend.RESCUE_FRAC * s.self.hp;
    }

    /** 空中恢复对 airCall 的回答：接了（这次下落不再选）；做不了（这种这次下落不再选，下一 tick 重选） */
    public void airAnswer(Snapshot s, boolean took) {
        if (airPick == null) return;
        descend.listener.event("airRecovery " + (took ? "took " : "declined ") + airPick.key(), s);
        if (!took) {
            airRefused.add(airPick);
            descend.rescueDecided = false;
        }
        airPick = null;
    }

    /** 物理 / 物品窗口走 FallRescue（情境层同一份，R1126 A3）；这里只叠每兵参数。让给空中恢复不在这里判：照样比效用，选中了再交（yieldsToAir） */
    boolean rescueUsable(Descend.Method m, SkillContext c) {
        return descend.params(m, c) != null && FallRescue.usable(Descend.way(m), c.snap);
    }

    void beginRescue(Descend.Method m, SkillContext c) {
        Snapshot s = c.snap;
        descend.begin(m, c);
        descend.rescue = true;
        descend.standing = false;
        descend.airDelay = 0;
        // 每一次尝试从头记"解丢了几 tick"、从头找解（虚空与失足都从这里进）
        descend.pearlLost = 0;
        descend.voidYaw = Double.NaN;
        descend.clutchItem = m == Descend.Method.BLOCK && rescueBlock != null ? rescueBlock : Descend.clutch(s);
        Vec3 v = s.self.vel;
        double hv = Math.hypot(v.x(), v.z()), yaw = Math.toRadians(s.self.yaw);
        double gx = hv > 0.05 ? v.x() / hv : -Math.sin(yaw), gz = hv > 0.05 ? v.z() / hv : Math.cos(yaw);
        descend.glideGoal = new Vec3(s.self.pos.x() + gx * 16, Double.isNaN(s.descend.groundY) ? s.self.pos.y() : s.descend.groundY, s.self.pos.z() + gz * 16);
        descend.enter(m == Descend.Method.ELYTRA && !s.descend.wearingElytra ? Descend.Phase.EQUIP : Descend.Phase.FALL, s);
    }

    boolean usable(Descend.Method m, SkillContext c) {
        Snapshot s = c.snap;
        DescendView d = s.descend;
        if (!d.probed) return false;
        if (m == Descend.Method.STEER || m == Descend.Method.BLOCK) return false;
        ProfParams tp = descend.params(m, c);
        if (tp == null) return false;
        return switch (m) {
            // 扔了会不会死是唯一的血量可行性（RouteParams.pearlSurvives，作者 11-20）；留多少血归选路风险项（Descents 的落地伤害折 tick）
            case PEARL -> Descend.ready(s, ItemCounts.Item.PEARL)
                    && io.github.noncontextual.playerecho.brain.control.route.RouteParams.pearlSurvives(s.self.hp + s.self.absorption, Descend.pearlDamage(d))
                    && (Descend.standThrow(s, tp) || d.hasExit);
            case WIND -> Descend.ready(s, ItemCounts.Item.WIND) && d.hasExit;
            case WATER -> ItemCounts.of(s).inHotbar(ItemCounts.Item.WATER_BUCKET) && d.waterAllowed && d.hasExit && d.exitSolid && !d.exitWater;
            case ELYTRA -> (s.inv.slotOf(ItemIds.ELYTRA) >= 0 || d.elytraSlot >= 0 || d.wearingElytra) && d.elytraUsable && (d.hasExit || Descend.takeoffReady(s));
            case STEER, BLOCK -> false;
        };
    }
}
