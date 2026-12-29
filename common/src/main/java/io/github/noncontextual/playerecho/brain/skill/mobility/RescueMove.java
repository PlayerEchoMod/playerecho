package io.github.noncontextual.playerecho.brain.skill.mobility;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.skill.flight.Landing;
import io.github.noncontextual.playerecho.brain.skill.flight.Recovery;
import io.github.noncontextual.playerecho.brain.core.ItemValue;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.control.route.ItemCounts;
import io.github.noncontextual.playerecho.brain.core.DescendView;
import io.github.noncontextual.playerecho.brain.core.FallRescue;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;

/** 摔落途中的自救：挑水桶、珍珠、鞘翅 */
public final class RescueMove implements Recovery.Chooser {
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
    /** 每种用法里剩血最多的那件物品（rescueValue 写） */
    final java.util.EnumMap<Descend.Method, String> best = new java.util.EnumMap<>(Descend.Method.class);
    /** 上一次比的时候有没有用得上的做法 */
    boolean weighed;
    /** 直接落值多少（日志用） */
    double drop;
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
     * 和直接落同场比（RescueUtility.choose）；都不比直接落强为 null。各做法的效用写进 rescueU（日志用）；手上的东西写进用哪一件（best）
     */
    Descend.Method rescueChoice(SkillContext c) {
        boolean[] ok = new boolean[Descend.RESCUE.length];
        java.util.Arrays.fill(rescueU, Double.NaN);
        weighed = false;
        for (int i = 0; i < ok.length; i++) {
            ok[i] = !off(c, Descend.RESCUE[i]) && !airRefused.contains(Descend.RESCUE[i]) && rescueFails[Descend.RESCUE[i].ordinal()] < RESCUE_RESELECT_MAX
                    && rescueUsable(Descend.RESCUE[i], c);
            weighed |= ok[i];
            if (ok[i]) rescueU[i] = rescueValue(Descend.RESCUE[i], c);
        }
        drop = landing(c).drop;
        int k = RescueUtility.choose(rescueU, ok, Descend.prefs(c.habit, "fallRescue", Descend.RESCUE_KEYS), Descend.centre(c.habit, "fallRescue", Descend.RESCUE_KEYS), drop, c.rng);
        return k < 0 ? null : Descend.RESCUE[k];
    }

    private Landing landing(SkillContext c) {
        Snapshot s = c.snap;
        return new Landing(s, Descend.height(s), s.descend.fallDamage, null, swing(c));
    }

    private java.util.function.Function<SkillContext, Landing.Swing> swing = c -> Landing.Swing.NONE;

    /** 宿主接锤那一侧的估法 */
    public RescueMove swings(java.util.function.Function<SkillContext, Landing.Swing> value) {
        swing = value;
        return this;
    }

    @Override
    public int react(SkillContext c) {
        ProfParams p = descend.params(Descend.Method.PEARL, c);
        return p == null ? 0 : Descend.drawFrom(p, "void.react", 4, c);
    }

    @Override
    public Landing.Swing swing(SkillContext c) {
        return swing.apply(c);
    }

    /**
     * 一种做法此刻的效用（生命点，Landing.value）。成的概率按执行方的误差模型——水桶 / 放块 / 风弹看出手时机落不落在窗口里，
     * 珍珠看瞄准落不落在落点窗口里，鞘翅看穿上 + 展开赶不赶得在落地前（elytraOdds），拐进水里按可用即成；没成 = 直接落。
     * 手上的东西（水桶、方块、风弹）每一件按它自己怎么接住人各算一次，剩血最多的那件记进 best
     */
    double rescueValue(Descend.Method m, SkillContext c) {
        Snapshot s = c.snap;
        DescendView d = s.descend;
        double h = Descend.height(s), vy = s.self.vel.y();
        var land = landing(c);
        ProfParams pp = descend.params(m, c);
        return switch (m) {
            case STEER -> land.value(new Landing.Way(1, FallRescue.damage(d, d.soft), land.down + Landing.after(d.soft, touch(h, vy)), d.softNear, 0));
            case ELYTRA -> {
                var line = land.glide(d.wearingElytra ? FallRescue.OPEN_MIN : FallRescue.elytraFastestTicks(s), (item, cushion, v) -> odds(c, item, cushion, v));
                double odds = elytraOdds(c, land.down, h, vy);
                yield line == null ? land.miss : odds * line.worth() + (1 - odds) * land.miss;
            }
            case WATER, BLOCK, WIND -> {
                double most = Double.NEGATIVE_INFINITY, sd = timingSd(m, pp);
                best.remove(m);
                for (var e : d.cushions.entrySet()) {
                    String item = e.getKey();
                    var cushion = e.getValue();
                    if (by(FallRescue.way(cushion)) != m || !FallRescue.ready(s, item, cushion)) continue;
                    double u = land.value(new Landing.Way(RescueUtility.timing(FallRescue.window(cushion, h, vy), sd), FallRescue.damage(d, cushion),
                            land.down + Landing.after(cushion, touch(h, vy)), null, cushion.back() ? 0 : NeedValue.cost(s, item)));
                    if (u > most) {
                        most = u;
                        best.put(m, item);
                    }
                }
                yield most;
            }
            case PEARL -> land.value(new Landing.Way(pearlOdds(c), Descend.pearlDamage(d), land.down, d.voidPearl ? d.voidPearlAt : null,
                    NeedValue.cost(s, ItemIds.PEARL)));
        };
    }

    private static boolean off(SkillContext c, Descend.Method m) {
        return ("," + c.habit.str("fallRescue.disabled", "") + ",").contains("," + m.key() + ",");
    }

    private static Descend.Method by(FallRescue.Way w) {
        return Descend.Method.valueOf(w.name());
    }

    private static double timingSd(Descend.Method m, ProfParams pp) {
        return pp.need(m == Descend.Method.WATER ? "water.timingSd" : "wind.timingSd");
    }

    /** 直接往下掉，碰地时的竖直速度 */
    private static double touch(double h, double vy) {
        while (h > 0 && vy > -4) {
            h += vy;
            vy = Ballistics.nextFallVy(vy);
        }
        return vy;
    }

    @Override
    public double odds(SkillContext c, String item, io.github.noncontextual.playerecho.brain.core.FallModel.Cushion cushion, double vy) {
        Descend.Method m = by(FallRescue.way(cushion));
        ProfParams pp = descend.params(m, c);
        int[] w = pp == null || vy >= 0 || off(c, m) || !FallRescue.ready(c.snap, item) ? null
                : FallRescue.window(cushion, Landing.LEAD * -vy, vy);
        if (w == null) return 0;
        // 掉得太快时，够得着落点的那一段不到 1 tick
        double brief = cushion.thrown() ? 1 : Math.min(1, (Ballistics.REACH - Ballistics.EYE) / -vy);
        return brief * RescueUtility.timing(w, timingSd(m, pp));
    }

    @Override
    public void take(SkillContext c, String item) {
        Descend.Method m = by(FallRescue.way(c.snap.descend.cushions.get(item)));
        best.put(m, item);
        beginRescue(m, c);
        descend.rescueDecided = true;
        descend.listener.event("rescue " + m.key() + " " + item + " at the end of a glide", c.snap);
    }

    /** 飞完收尾也问这里（Recovery.Chooser）：鞘翅、风弹由空中恢复做，水桶、方块、珍珠、拐进水里回到失足自救做 */
    @Override
    public Recovery.Method best(SkillContext c) {
        if (!Descend.rescueNeeded(c.snap)) return Recovery.Method.NONE;
        Descend.Method m = rescueChoice(c);
        if (m != null && m != Descend.Method.ELYTRA && m != Descend.Method.WIND) descend.rescueDecided = false;
        return m == null ? Recovery.Method.NONE : m == Descend.Method.ELYTRA ? Recovery.Method.ELYTRA
                : m == Descend.Method.WIND ? Recovery.Method.WIND : Recovery.Method.OTHER;
    }

    /**
     * 虚空自救选鞘翅还是珍珠（0 / 1；空集 −1；design/fall_rescue.md §5）：用得上（ok）且没被 voidRescue.disabled 关掉的各算效用写进 u（用不了为 NaN）再比（RescueUtility.choose）。
     * 不动就是死，所以有一种做得了就做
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
        return RescueUtility.choose(u, use, Descend.prefs(c.habit, "voidRescue", Descend.VOID_KEYS), Descend.centre(c.habit, "voidRescue", Descend.VOID_KEYS), Double.NEGATIVE_INFINITY, c.rng);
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
            case WATER, WIND, BLOCK -> !rescueUsable(descend.method, c) || descend.clutchItem == null || c.snap.inv.slotOf(descend.clutchItem) < 0;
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
        return descend.rescueEnabled.getAsBoolean() && !descend.rescueDecided ? Recovery.Method.NONE : null;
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
        descend.clutchItem = best.get(m);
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
