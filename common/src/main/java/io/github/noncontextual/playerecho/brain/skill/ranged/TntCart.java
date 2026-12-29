package io.github.noncontextual.playerecho.brain.skill.ranged;

import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.skill.style.AttackUtility;
import io.github.noncontextual.playerecho.brain.skill.style.BlastTrade;
import io.github.noncontextual.playerecho.brain.skill.style.FightStyle;
import io.github.noncontextual.playerecho.brain.skill.style.Footing;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.ToDoubleFunction;

public final class TntCart implements FightStyle.Impact, CartCounter {
    public static final String ID = "tntCart";

    private static final List<String> RESERVED = List.of(ItemIds.RAIL, ItemIds.TNT_CART, ItemIds.FLINT,
            ItemIds.FLAME_BOW, ItemIds.LOADED_CART_CROSSBOW, ItemIds.CART_CROSSBOW);

    private enum Fact { TRACK, FLAME, EXPLOSIVE }

    public enum Stage {
        LOAD, PRESHOT, RAIL(ItemIds.RAIL, Fact.TRACK, true),
        CART(ItemIds.TNT_CART, Fact.EXPLOSIVE, true, Fact.TRACK, Fact.FLAME),
        FIRE(ItemIds.FLINT, Fact.FLAME, false, Fact.TRACK), SHOOT;

        final String selector;
        final Fact supplies;
        final boolean consumed;
        final java.util.Set<Fact> needs;

        Stage() { this(null, null, false); }
        Stage(String selector, Fact supplies, boolean consumed, Fact... needs) {
            this.selector = selector;
            this.supplies = supplies;
            this.consumed = consumed;
            this.needs = java.util.Set.of(needs);
        }
    }

    // EFFECT1227
    private static java.util.List<Stage> placements(boolean flamingProjectile) {
        var have = java.util.EnumSet.noneOf(Fact.class);
        if (flamingProjectile) have.add(Fact.FLAME);
        var order = new java.util.ArrayList<Stage>();
        while (!have.contains(Fact.EXPLOSIVE)) {
            Stage available = null;
            for (Stage op : Stage.values()) {
                if (op.supplies != null && !have.contains(op.supplies) && have.containsAll(op.needs)) {
                    available = op;
                    break;
                }
            }
            if (available == null) throw new IllegalStateException("cart dependencies");
            order.add(available);
            have.add(available.supplies);
        }
        return java.util.List.copyOf(order);
    }

    private static final java.util.List<Stage> FLAME = placements(true), PLAIN = placements(false);
    private java.util.List<Stage> placements() { return crossbow ? PLAIN : FLAME; }

    private int pending() {
        if (phase == Stage.LOAD) return 0;
        if (phase == Stage.SHOOT) return placements().size();
        return placements().indexOf(phase == Stage.PRESHOT ? Stage.CART : phase);
    }
    /** shielded：铁轨落在自己脚面高 1 格的方块顶上，这块方块挡住爆心到自己脚的连线 */
    public record Plan(Vec3 rail, Vec3 railAim, Vec3 cartAim, Vec3 fire, Vec3 stand, boolean shielded, TrialGround cover) {
        public Plan(Vec3 rail, Vec3 railAim, Vec3 cartAim, Vec3 fire, Vec3 stand, boolean shielded) {
            this(rail, railAim, cartAim, fire, stand, shielded, TrialGround.EMPTY);
        }
        public Plan(Vec3 rail, Vec3 railAim, Vec3 cartAim, Vec3 fire, Vec3 stand) { this(rail, railAim, cartAim, fire, stand, false); }
    }
    public record Click(Vec3 aim, boolean aligned, boolean done) {}
    public interface Port {
        /** power = 这一车最弱的爆炸威力（U = 0）：最弱也会炸死自己人的落点不选（CARTUNIFY1212 / CARTU1212） */
        Plan plan(Snapshot s, boolean crossbow, ToDoubleFunction<Vec3> worth, double power);
        boolean admit(long tick);
        /** 珍珠出网前，从预计站位能否在对手附近铺轨。 */
        default boolean railFrom(Vec3 feet, Vec3 enemy, boolean crossbow) { return false; }
        Click place(Plan plan, Stage stage, boolean observeCart);
        boolean preshot(Plan plan, double speed);
        Vec3 shot(Plan plan, boolean crossbow, double speed);
        /** 射爆场上停着的那辆（tnt_friendly_avoid_1210 §4.2）：按实体 id 绑定，计划 = 车的位置；车没了 / 点燃了为 null */
        default Plan adopt(Snapshot s, int cartId) { return null; }
        /** 射爆出手（一行常开日志，实机验收按它数） */
        default void detonated(Vec3 cart, double value) {}
        boolean safe(Plan plan, double power);
        /** 眼前有没有高 1 格的挡爆台阶可放车（选技加分用，只看几何不排计划） */
        default boolean shieldStep(Snapshot s, boolean crossbow) { return false; }
        /** 计划那一格上还有没点燃的 TNT 矿车（射车 / 后撤阶段的收手依据） */
        default boolean cartAlive(Plan plan) { return true; }
        /** 这一格的弩拉满要几 tick（原版 CrossbowItem.getChargeDuration，含快速装填） */
        default int chargeTicks(int slot) { return 25; }
        void event(String message);
        /** 出车链空等收手（常开日志，实机查根因用） */
        default void stall(String message) { event(message); }
    }

    private final TierTable tiers;
    private final Port port;
    private io.github.noncontextual.playerecho.brain.skill.style.Approach approach;

    public TntCart approach(io.github.noncontextual.playerecho.brain.skill.style.Approach a) {
        approach = a;
        return this;
    }
    private long counterUntil = Long.MIN_VALUE;
    private int counterTarget;
    private boolean positioning, counterPlan;
    private int counterCarts;

    public int counterCarts() { return counterCarts; }

    public void positioning(boolean active) { positioning = active; }

    public boolean canCounter(SkillContext c) {
        return phase == null && c.snap.tick >= next && !c.snap.combatDefendOnly
                && preference(c.habit) > 0 && equipped(c.snap) && carried(c.snap, ItemIds.FLINT);
    }

    public double setupRange(SkillContext c) {
        return Math.min(data(c).need("setupRange"), TRAP_RANGE);
    }

    public boolean railFrom(Snapshot s, Vec3 feet, Vec3 enemy) {
        return equipped(s) && (useCrossbow(s) && port.railFrom(feet, enemy, true) || s.canFireFlameArrow() && port.railFrom(feet, enemy, false));
    }

    /** 同刚破图腾的惩罚窗口。仍由攻击效用选技，开工时重验目标、轨位和友伤。 */
    public void counter(SkillContext c, int id) {
        counterTarget = id;
        counterUntil = c.snap.tick + (long) data(c).need("punishTicks");
    }

    private boolean counter(Snapshot s) {
        return s.tick <= counterUntil && s.sightedTarget(counterTarget);
    }

    private Stage phase;
    private ProfParams tuning;
    private Plan plan;
    private long next, after, inspectAt, busyAt;
    private long cooldown;
    private double timing;
    private int targetId, gap, cartCount, drawTicks;
    private boolean crossbow, insta;
    private double farthest;
    /** CARTBEAT1226 */
    private static final int BEAT = 5;
    private ShotReceipt receipt;
    /** 铺了轨的那些次里真炸起来几次 */
    private final Tally went = new Tally();
    private double impactAt = Double.NEGATIVE_INFINITY;
    private double ahead;
    private long aheadAt = Long.MIN_VALUE, shown = Long.MAX_VALUE;
    private static final int FULL_DRAW = 20;
    /** 这一段是射爆场上的车（不出自己的车） */
    private boolean detonate;
    /** CARTLOAD1212：这一段只顺手装弩，装好就收（不出车、不进冷却） */
    private boolean preload;
    private double detonateValue;
    private Vec3 shot;
    private Click click;

    public TntCart(TierTable tiers, Port port) {
        this.tiers = tiers;
        this.port = port;
    }

    @Override public String id() { return ID; }
    @Override public List<String> reservedItems() { return RESERVED; }
    @Override public boolean controlsUse() { return true; }
    @Override public Set<Purpose> purposes() { return Set.of(Purpose.ATTACK); }
    @Override public boolean holdsSelection(SkillContext c) { return phase != null && preload && charging(c.snap) == 0; }
    @Override public boolean maintains(SkillContext c) { return receipt != null; }
    private boolean finishing() { return receipt != null && phase == Stage.SHOOT; }
    /** CARTBEAT1226 */
    @Override public double commitment(SkillContext c) {
        return phase == null || preload || finishing() ? 0 : Math.max(0, ahead(c.snap)) / NeedLayer.VALUE_SCALE;
    }
    @Override public double preference(io.github.noncontextual.playerecho.brain.data.HabitView h) {
        return h.num("style.tntCart", tiers.at(Math.max(1, tier(h))).need("weight"));
    }
    @Override public int tier(io.github.noncontextual.playerecho.brain.data.HabitView h) { return Proficiency.tier(h, "aim"); }
    /** 有看得见的对手，并且自己出车、先装弩、射爆现成的车至少做得成一样 */
    @Override public boolean feasible(SkillContext c) {
        Snapshot s = c.snap;
        return ready(c) && (phase != null || c.target() != null && c.target().visible
                && (s.self.onGround && equipped(s) || preloadSlot(s) >= 0 || AttackUtility.detonation(s) != null));
    }

    @Override public double value(SkillContext c) {
        double lead = lead(c);
        return Double.isNaN(lead) ? lead : AttackUtility.ground(c.snap) + lead;
    }

    @Override public double itemWorth(SkillContext c, double fight) {
        double lead = lead(c);
        return Double.isNaN(lead) ? 0 : Math.max(0, lead);
    }

    /** 出车、射爆现成的车、先把弩装好，三样里最划算的比接着砍多值多少；把握按瞄准档 */
    private double lead(SkillContext c) {
        if (c.target() == null || !feasible(c)) return Double.NaN;
        Snapshot s = c.snap;
        double best = phase != null ? preload ? loadAhead(c) : ahead(s)
                : Math.max(Math.max(setupAhead(c), detonateAhead(s)), loadAhead(c));
        return best > 0 ? best * io.github.noncontextual.playerecho.brain.skill.Skill.tierFactor(tier(c.habit)) : best;
    }

    @Override public double followUp(SkillContext c, Footing.Scene scene) {
        var s = c.snap;
        if (phase != null || !s.self.onGround || !ready(c) || !equipped(s) || !s.canFireFlameArrow()
                || c.target() == null || !c.target().visible || preference(c.habit) <= 0) return 0;
        var p = data(c);
        return CartTiming.opportunity(s, scene, p.need("setupTicks"), p.need("placeReach")) * went.rate(ID, s.tick);
    }

    private double setupAhead(SkillContext c) {
        Snapshot s = c.snap;
        return s.self.onGround && equipped(s) ? fit(c).ahead : Double.NEGATIVE_INFINITY;
    }

    /**
     * CARTLOAD1212 顺手装填：有打火石（装好就走弩，见 begin），身上的矿车弩还空着、有箭。
     * 只装箭，副手烟花优先级由感知层按原版判断
     */
    private int preloadSlot(Snapshot s) {
        if (!equipped(s) || !carried(s, ItemIds.FLINT)) return -1;
        if (!s.inv.canLoadCartArrow || carried(s, ItemIds.LOADED_CART_CROSSBOW)) return -1;
        int hot = s.inv.slotOf(ItemIds.CART_CROSSBOW);
        return hot >= 0 ? hot : s.inv.packSlots.getOrDefault(ItemIds.CART_CROSSBOW, -1);
    }

    private double loadAhead(SkillContext c) {
        int slot = preloadSlot(c.snap);
        if (slot < 0) return Double.NEGATIVE_INFINITY;
        int whole = port.chargeTicks(slot);
        return AttackUtility.loadAhead(c.snap, fit(c).ahead, whole, slot > 8 ? whole : charging(c.snap));
    }

    /** 射爆场上停着的车（tnt_friendly_avoid_1210 §4.2） */
    private static double detonateAhead(Snapshot s) {
        var d = AttackUtility.detonation(s);
        return d == null ? Double.NEGATIVE_INFINITY : d.damage() - AttackUtility.missed(s, AttackUtility.DETONATE_DRAW);
    }

    private ProfParams data(SkillContext c) {
        return tiers.at(Math.max(1, tier(c.habit)));
    }

    /** totemPopAt 缺省 Long.MIN_VALUE，直接相减会溢出成负数、恒判刚破图腾 */
    private static boolean popped(Snapshot s, Snapshot.EnemyView t, ProfParams p) {
        return t.totemPopAt != Long.MIN_VALUE && s.tick - t.totemPopAt <= p.need("punishTicks");
    }

    private static boolean carried(Snapshot s, String selector) {
        return s.inv.slots.containsKey(selector) || s.inv.packSlots.containsKey(selector);
    }

    public static boolean equipped(Snapshot s) {
        return s.canSetCart();
    }

    @Override public boolean ready(SkillContext c) {
        if (positioning || finishing() || !c.snap.canIgnite()) return false;
        if (phase != null) return true;
        Snapshot s = c.snap;
        if (s.tick < next || s.combatDefendOnly || s.self.usingItem
                && !ItemIds.CROSSBOW.equals(s.self.activeItem) && !ItemIds.BOW.equals(s.self.activeItem)) return false;
        var t = c.target();
        if (t != null && t.visible && (s.self.onGround && equipped(s) || !s.blast.dormant.isEmpty() && s.canFireFlameArrow())) return true;
        return preloadSlot(s) >= 0;
    }

    private record Fit(double ahead, boolean walk) {}

    /** CARTONE1227 */
    private Fit fit(SkillContext c) {
        var t = c.target();
        if (t == null || !t.visible) return new Fit(0, false);
        var p = data(c);
        Snapshot s = c.snap;
        boolean arrow = useCrossbow(s), step = port.shieldStep(s, arrow);
        double ticks = p.need("setupTicks"), reach = p.need("placeReach");
        Vec3 me = s.self.pos, feet = Footing.meet(me, t, ticks, TrialGround.EMPTY), to = feet.sub(me);
        double h = to.horizontalLength();
        Vec3 rail = h < 1e-6 ? feet : me.add(new Vec3(to.x(), 0, to.z()).scale(Math.clamp(h, STEP_NEAR, reach) / h)).add(new Vec3(0, to.y(), 0));
        double here = ahead(s, p, rail, feet, me, ticks, 0, arrow, step);
        Vec3 gap = t.pos.sub(me);
        double d = gap.horizontalLength(), walk = AttackUtility.walkIn(s, reach);
        double there = walk <= 0 || walk >= AttackUtility.HORIZON ? Double.NEGATIVE_INFINITY
                : ahead(s, p, t.pos, t.pos, me.add(gap.scale(Math.max(0, d - reach) / Math.max(1e-6, d))), ticks, walk, arrow, step);
        return new Fit(Math.max(here, there), there > here);
    }

    private double ahead(Snapshot s, ProfParams p, Vec3 rail, Vec3 feet, Vec3 stand, double ticks, double walk, boolean arrow, boolean step) {
        double dist = Vec3.horizontalDistance(stand, rail), speed = arrow && step ? Ballistics.CROSSBOW_ARROW_SPEED : Ballistics.bowSpeed(drawFor(dist));
        double left = s.self.hp + s.self.absorption - NeedValue.DEATH_SPREAD, most = Blast.minecartPower(speed, 1);
        if (!step && BlastTrade.self(s, TrialGround.EMPTY, rail, most, stand) >= left) {
            double back = Math.max(0, clear(s, most, left) - dist);
            Vec3 away = stand.sub(rail);
            stand = stand.add(new Vec3(away.x(), 0, away.z()).scale(back / Math.max(1e-6, away.horizontalLength())));
            walk += back * Primitives.USING_ITEM;
        }
        var trade = BlastTrade.estimate(s, TrialGround.EMPTY, rail, Blast.minecartPower(speed, Blast.U_MEAN), stand, ticks, notice(s, p),
                new BlastTrade.Victim(s.target().id, feet));
        if (step) trade = new BlastTrade(trade.enemies(), 0, trade.victim());
        return AttackUtility.blastAhead(s, trade.times(went.rate(ID, s.tick)), ticks + walk) - NeedValue.cost(s, ItemIds.TNT_CART) - NeedValue.cost(s, ItemIds.RAIL);
    }

    private static double clear(Snapshot s, double power, double left) {
        return Blast.safeDistance(power, Math.max(0.5, left), s.blast.difficulty, s.self.armor, s.self.toughness, s.blast.epf, s.self.resistance);
    }

    private static double notice(Snapshot s, ProfParams p) {
        double ticks = p.need("startleTicks");
        return BlastTrade.NOTICE + ticks * surprise(s, ticks);
    }

    private double railWorth(Snapshot s, Vec3 rail) {
        double power = Blast.minecartPower(Ballistics.bowSpeed(drawFor(Vec3.horizontalDistance(s.self.pos, rail))), Blast.U_MEAN);
        return BlastTrade.estimate(s, TrialGround.EMPTY, rail, power, s.self.pos, tuning.need("setupTicks"), notice(s, tuning), null).net();
    }

    /** CARTWORTH1226 */
    @Override public double punish(SkillContext c, int id, Vec3 stand, Vec3 feet, double wait, double held) {
        Snapshot s = c.snap;
        for (var foe : s.visibleEnemies()) if (foe.id == id) {
            boolean ready = s.inv.ready(ItemIds.RAIL) && s.inv.ready(ItemIds.TNT_CART);
            double fetch = ready ? 0 : Fetch.ticks(c.habit), ticks = data(c).need("setupTicks") + fetch;
            double power = Blast.minecartPower(Ballistics.bowSpeed(drawFor(Vec3.horizontalDistance(stand, feet))), Blast.U_MEAN);
            var trade = BlastTrade.estimate(s, TrialGround.EMPTY, feet, power, stand, ticks, Math.max(BlastTrade.NOTICE, held), new BlastTrade.Victim(id, feet, held));
            return Math.max(0, trade.net()) * went.rate(ID, s.tick) * Math.exp(-(wait + ticks) / AttackUtility.HORIZON);
        }
        return 0;
    }

    /** 出其不意：我刚突然换了位置，对手还没反应过来的可能（落地那一 tick 1，startleTicks 后 0）。珍珠进场后自然更爱出车，不写固定连招 */
    static double surprise(Snapshot s, double startleTicks) {
        return s.self.suddenAt == Long.MIN_VALUE ? 0 : Math.clamp(1 - (s.tick - s.self.suddenAt) / startleTicks, 0.0, 1.0);
    }

    @Override public SkillRun start(SkillContext c) {
        return new SkillRun(this, Purpose.ATTACK, Band.MAIN, c.regOrder, c.snap.tick, c.snap.situation);
    }

    /** CARTLOAD1212：有装好的矿车弩 + 打火石就走弩，否则有火矢弓走弓 */
    private boolean useCrossbow(Snapshot s) {
        return !s.canFireFlameArrow() || carried(s, ItemIds.FLINT) && carried(s, ItemIds.LOADED_CART_CROSSBOW);
    }

    private boolean begin(SkillRun r, SkillContext c) {
        Snapshot s = c.snap;
        tuning = data(c);
        targetId = c.target() == null ? -1 : c.target().id;
        var det = io.github.noncontextual.playerecho.brain.skill.style.AttackUtility.detonation(s);
        // 圈外的出车效用含走近，不能拿它直接择址。接近和装填都不用占用规划额度。
        // 远端的效用包含接近。提前择址失败会让重试冷却刚好盖住迎面接敌的窗口。
        boolean far = c.target() != null && !counter(s) && fit(c).walk;
        if ((det != null || !far) && !port.admit(s.tick)) return true;
        if (timing == 0) timing = tuning.dist("timing").sample(c.rng);
        double own = far && det == null ? Double.NEGATIVE_INFINITY : setupAhead(c), shoot = detonateAhead(s);
        if (det != null && shoot >= own) {
            if (beginDetonate(c, det)) return true;
            // CARTLOCK1212：这辆旧车现在射会炸死自己人 → 照常比自己出车 / 预装
            if (own <= 0) {
                next = s.tick + Math.round(timing * tuning.dist("planRetry").sample(c.rng));
                return false;
            }
        }
        double load = loadAhead(c);
        if (far) {
            if (load > 0) return beginPreload(c);
            if (approach != null) approach.melee(r, c, this, false);
            return true;
        }
        if (!counter(s) && load > Math.max(own, shoot)) return beginPreload(c);
        preload = false;
        detonate = false;
        crossbow = useCrossbow(s);
        plan = port.plan(s, crossbow, rail -> railWorth(s, rail), blastPower());
        // CARTSTEP1212：弩车只有「人低车高」台阶一种站位（不后撤），没有台阶而身上有火矢弓就改走弓
        if (plan == null && crossbow && s.canFireFlameArrow()) {
            crossbow = false;
            plan = port.plan(s, false, rail -> railWorth(s, rail), blastPower());
        }
        if (plan == null) {
            next = s.tick + Math.round(timing * tuning.dist("planRetry").sample(c.rng));
            return false;
        }
        startClock(c);
        counterPlan = counter(s);
        phase = crossbow ? Stage.LOAD : placements().getFirst();
        insta = !crossbow;
        drawTicks = drawFor(Vec3.horizontalDistance(s.self.pos, plan.rail()));
        started = s.tick;
        int empty = crossbow ? preloadSlot(s) : -1;
        int charge = empty >= 0 ? port.chargeTicks(empty) : 0;
        deadline = s.tick + Math.round(timing * tuning.need("fallback")) + charge;
        port.event("setup " + phase + (crossbow ? " crossbow" : " bow") + (plan.shielded() ? " step" : " flat"));
        return true;
    }

    /**
     * 拉几 tick：离轨 2–4 格拉 5–6 tick，准星从铁轨只抬约 15 度，箭飞 4–6 tick，够把车放下。
     * 更短的箭慢，要抬头 30–50 度，抬上去再压回来反而更久；更长的箭先到，车还没放
     */
    static int drawFor(double dist) {
        return (int) Math.max(5, Math.min(6, Math.round(3.9 + 0.5 * dist)));
    }

    /** 抽这一车的间隔与冷却，从这一 tick 起计时 */
    private void startClock(SkillContext c) {
        gap = Math.max(1, (int) Math.round(timing * tuning.dist("gap").sample(c.rng)));
        cooldown = Math.round(timing * tuning.dist("cooldown").sample(c.rng));
        after = c.snap.tick;
        busyAt = c.snap.tick;
        inspectAt = c.snap.tick;
        shot = null;
        impactAt = Double.NEGATIVE_INFINITY;
        aheadAt = Long.MIN_VALUE;
        shown = Long.MAX_VALUE;
    }

    /** CARTBEAT1226 */
    private double ahead(Snapshot s) {
        if (aheadAt != s.tick) {
            ahead = Math.max(ahead(s, 0), ahead(s, BEAT));
            aheadAt = s.tick;
        }
        return ahead;
    }

    private double ahead(Snapshot s, int wait) {
        int step = gap + 1;
        int draw = crossbow ? 0 : ItemUse.remaining(s, s.inv.slotOf(ItemIds.FLAME_BOW), ItemIds.BOW, drawTicks);
        double speed = crossbow ? Ballistics.CROSSBOW_ARROW_SPEED : Ballistics.bowSpeed(drawTicks);
        double flight = crossbow ? 0 : Vec3.horizontalDistance(s.self.pos, plan.rail()) / speed, shoot = crossbow ? step : draw + flight;
        double left = wait + (phase == Stage.LOAD ? charging(s) : 0);
        double spend = 0;
        var setup = placements();
        for (int i = pending(); i < setup.size(); i++) {
            Stage op = setup.get(i);
            left += step;
            if (op.consumed) spend += NeedValue.cost(s, op.selector);
        }
        boolean incoming = impactAt - s.tick >= (phase == Stage.CART ? wait + 1 : 0);
        if (incoming) left = Math.max(left, impactAt - s.tick);
        else if (phase == Stage.PRESHOT) left = wait + draw + Math.max(step, flight);
        else left += shoot;
        boolean stays = crossbow || incoming || phase == Stage.PRESHOT;
        Vec3 back = stays ? s.self.pos : CartTiming.back(s, plan, room(s));
        double best = blast(s, speed, back, left + CartTiming.walk(s, back), flight);
        if (phase == Stage.RAIL && !stays) best = Math.max(best, blast(s, speed, s.self.pos, left, flight));
        return best - spend;
    }

    private double blast(Snapshot s, double speed, Vec3 stand, double ticks, double flight) {
        return io.github.noncontextual.playerecho.brain.skill.style.AttackUtility.blastAhead(s, plan.cover(), plan.rail().add(new Vec3(0, 0.1, 0)),
                Blast.minecartPower(speed, Blast.U_MEAN), stand, ticks, tuning.need("setupTicks"),
                detonate ? ticks - flight + notice(s, tuning) : shown == Long.MAX_VALUE ? gap + 1 + notice(s, tuning) : Math.max(0, notice(s, tuning) - (s.tick - shown)));
    }

    private int charging(Snapshot s) {
        int slot = s.inv.slotOf(ItemIds.CART_CROSSBOW);
        return slot < 0 ? 0 : ItemUse.remaining(s, slot, ItemIds.CROSSBOW, port.chargeTicks(slot));
    }

    private boolean beginPreload(SkillContext c) {
        Snapshot s = c.snap;
        preload = true;
        detonate = false;
        crossbow = true;
        insta = false;
        plan = null;
        started = s.tick;
        deadline = started + 40;
        cooldown = 0;
        phase = Stage.LOAD;
        port.event("setup preload");
        return true;
    }

    private boolean beginDetonate(SkillContext c, io.github.noncontextual.playerecho.brain.skill.style.AttackUtility.Detonation det) {
        preload = false;
        Snapshot s = c.snap;
        plan = port.adopt(s, det.id());
        if (plan != null && !port.safe(plan, blastPower())) {
            port.event("no detonate: cart " + det.id() + " would kill an ally");
            plan = null;
        }
        if (plan == null) return false;
        detonate = true;
        detonateValue = det.damage();
        crossbow = false;
        insta = false;
        startClock(c);
        drawTicks = io.github.noncontextual.playerecho.brain.skill.style.AttackUtility.DETONATE_DRAW;
        phase = Stage.SHOOT;
        started = s.tick;
        deadline = started + 80;
        port.event("setup detonate cart " + det.id() + String.format(java.util.Locale.ROOT, " value %.1f", det.damage()));
        return true;
    }

    @Override public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        if (receipt != null) {
            var result = receipt.observe(s);
            if (result == ShotReceipt.State.PENDING) return Status.RUNNING;
            if (result != ShotReceipt.State.FIRED) return stop(s, false);
            if (phase == Stage.SHOOT) return stop(s, true);
            step(s, Stage.CART, receipt.sentAt());
            receipt = null;
        }
        if (!chosen(c)) {
            if (phase == null) return Status.FAILURE;
            port.event("dropped for " + s.primary + " need=" + s.need + (preload ? "" : String.format(java.util.Locale.ROOT, " ahead=%.1f", ahead(s))));
            return stop(s, false);
        }
        if (phase == null) {
            if (!ready(c)) { port.event("not ready: next=" + (next - s.tick) + " ground=" + s.self.onGround + " kit=" + equipped(s)); return Status.FAILURE; }
            if (!begin(r, c)) return Status.FAILURE;
            if (phase == null) return Status.RUNNING;
        }
        var t = c.target();
        // 常规出车的配置值包含最后一 tick，预装与起爆到期即停。
        if (preload || detonate ? s.tick >= deadline : s.tick > deadline) {
            port.event("fallback: setup " + (s.tick - started) + " ticks, phase=" + phase);
            return stop(s, false);
        }
        if (s.combatDefendOnly || !s.canIgnite()) {
            port.event("lost setup: phase=" + phase + " target=" + (t == null ? "none" : t.id + "/" + t.visible) + " defendOnly=" + s.combatDefendOnly);
            return stop(s, false);
        }
        // CARTIDLE1221：铺轨以后这一步没有进展（失视、准星对不上、够不着）超过 stageIdle，放弃这一车重排
        if (!preload && !detonate && phase != Stage.LOAD) {
            if (phase == Stage.PRESHOT && drawing(s) && s.self.useTicks < FULL_DRAW || phase == Stage.SHOOT && shotProgress(s)) busyAt = s.tick;
            if (s.tick - busyAt > tuning.need("stageIdle")) {
                port.stall(phase + " idle " + (s.tick - busyAt) + " ticks: seen=" + s.sightedTarget(targetId) + " cart=" + s.inv.where(ItemIds.TNT_CART).loc()
                        + " bow=" + s.inv.where(ItemIds.FLAME_BOW).loc() + " selected=" + s.inv.selected + " primary=" + s.primary);
                return stop(s, false);
            }
        }
        // 装填与已观察到的静止车独立收尾。其余阶段失视等复见，换人作废，不延长原截止时间。
        if (needsSight(s)) {
            shot = null;
            click = null;
            inspectAt = s.tick;
            if (phase == Stage.SHOOT && retreat(s)) out.submit(Intent.of(r).put(Channel.MOVE_PLANAR, new Move(-1, 0)));
            return t != null && t.id != targetId ? stop(s, false) : Status.RUNNING;
        }
        String item = item(s);
        int slot = s.inv.slotOf(item);
        if (phase.supplies != null) {
            return place(r, c, out, item, slot);
        }
        if (slot < 0) {
            if (!carried(s, item)) { port.event("missing " + item); return stop(s, false); }
            return Status.RUNNING;
        }
        Intent inputs = UseAtom.release(r).select(slot).put(Channel.MOUSE_L, Button.RELEASE);
        // LOAD 阶段只拉弩，不锁腿（允许边走位/游泳上浮边装填）；其余射击/瞬爆阶段稳住身位
        if (phase != Stage.LOAD) {
            inputs.put(Channel.MOVE_PLANAR, Move.NONE).put(Channel.SPRINT, false);
        } else if (s.self.inWater) {
            inputs.put(Channel.JUMP, true);
        }
        switch (phase) {
            case LOAD -> {
                if (loaded(s, slot)) {
                    if (!preload) return next(r, c, out, placements().getFirst());
                    port.event("preloaded");
                    phase = null;
                    return Status.SUCCESS;
                }
                if (!s.inv.canLoadCartArrow) { port.event("cannot load"); return stop(s, false); }
                int charge = port.chargeTicks(slot);
                int remaining = ItemUse.remaining(s, slot, ItemIds.CROSSBOW, charge);
                // 原版在松键时写入弹药；只在下一帧观察到已装箭才转段。
                boolean full = remaining == 0 && ItemUse.active(s, slot, ItemIds.CROSSBOW);
                ItemUse.releaseWhen(inputs, null, full);
                if (s.sightedTarget(targetId)) {
                    inputs.put(Channel.LOOK, Aim.steady(t.eye));
                    if (preload ? fit(c).walk : t.dist > STEP_KILL) inputs.put(Channel.MOVE_PLANAR, new Move(1, 0));
                }
            }
            case PRESHOT -> {
                if (!carried(s, ItemIds.TNT_CART)) { port.event("missing " + ItemIds.TNT_CART); return stop(s, false); }
                if (!s.inv.where(ItemIds.TNT_CART).ready()) break;
                Vec3 targetSpot = CartTiming.centre(plan);
                boolean using = ItemUse.active(s, slot, ItemIds.BOW);
                var aim = CartTiming.lightDraw(s, targetSpot, drawTicks);
                int reqDraw = aim == null ? drawTicks + 1 : aim.draw();
                if (aim != null && using && s.self.useTicks + 1 > reqDraw) {
                    var late = CartTiming.aim(s, targetSpot, s.self.useTicks + 1);
                    if (late != null) aim = late;
                }
                Vec3 spot = aim == null ? targetSpot : aim.spot();
                inputs.put(Channel.LOOK, new Aim(spot, tuning.need("shotTolerance"), true));
                // 边转边拉：剩下的角度在拉满前转得完才开拉；转晚了由上面按实际拉弓时长重瞄
                // 换步那一 tick 先松开铺轨的右键：连着按住要等原版 4 tick 的重复间隔
                boolean defer = !using && (s.tick == busyAt || !within(s, spot, tuning.need("drawEarly")));
                ItemUse.releaseWhen(inputs, ItemIds.BOW, defer);
                if (defer) break;
                // 这一 tick 松手，箭按 useTicks + 1 的初速出去
                boolean drawn = using && s.self.useTicks + 1 >= reqDraw;
                if (drawn && aligned(s, spot)) {
                    // 这一箭碰不到车位：没拉满就接着拉，按新的初速和自己的移动重瞄
                    if (!port.preshot(plan, Ballistics.bowSpeed(s.self.useTicks + 1))) {
                        if (s.self.useTicks >= FULL_DRAW) return stop(s, false);
                        break;
                    }
                    if (!port.safe(plan, blastPower())) {
                        allyHold(s);
                        break;
                    }
                    impactAt = s.tick + (aim != null ? aim.flight()
                            : Vec3.horizontalDistance(s.self.pos, plan.rail()) / Ballistics.bowSpeed(s.self.useTicks + 1));
                    return fire(s, inputs, out);
                }
            }
            case SHOOT -> {
                int shootDraw = drawTicks;
                double shootSpeed = crossbow ? Ballistics.CROSSBOW_ARROW_SPEED
                        : releaseSpeed(s);
                boolean inspected = s.inv.selected == slot && s.tick >= inspectAt && port.admit(s.tick);
                if (inspected) {
                    shot = port.shot(plan, crossbow, shootSpeed);
                    inspectAt = s.tick + Math.max(1, gap);
                }
                // CARTGONE1212（pvp_riptide_mace_cart.md）：车没了算出过车；车还在射不到就接着等
                if (!port.cartAlive(plan)) { port.event("cart gone"); return stop(s, true); }
                // 射爆场上停着的车（detonate）射不到就照旧收，下一 tick 重新挑；自己放的车锁住等
                if (inspected && shot == null && detonate) return stop(s, false);
                if (shot != null) inputs.put(Channel.LOOK, new Aim(shot, tuning.need("shotTolerance"), true));
                double distance = Vec3.horizontalDistance(s.self.pos, plan.rail()), minimum = room(s);
                if (retreat(s)) inputs.put(Channel.MOVE_PLANAR, new Move(-1, 0));
                if (!crossbow) ItemUse.releaseWhen(inputs, ItemIds.BOW, false);
                boolean drawn = crossbow ? loaded(s, slot) : ItemUse.active(s, slot, ItemIds.BOW) && s.self.useTicks >= shootDraw;
                if (inspected && drawn && shot != null && s.tick >= after && aligned(s, shot)) {
                    if (distance < minimum || ahead(s, BEAT) > ahead(s, 0)) {
                        out.submit(inputs);
                        return Status.RUNNING;
                    }
                    // CARTLOCK1212：旧车出手前复查不过就放手重挑，自己放的车锁住等
                    if (!port.safe(plan, blastPower())) return detonate ? stop(s, false) : Status.RUNNING;
                    port.event("release distance=" + distance + " minimum=" + minimum + " epf=" + s.blast.epf);
                    return fire(s, inputs, out);
                }
            }
            default -> throw new IllegalStateException("cart phase " + phase);
        }
        out.submit(inputs);
        return Status.RUNNING;
    }

    private Status fire(Snapshot s, Intent inputs, IntentSink out) {
        if (crossbow) ItemUse.tapWhen(inputs, true);
        else ItemUse.releaseWhen(inputs, ItemIds.BOW, true);
        receipt = (crossbow ? ShotReceipt.CROSSBOW : ShotReceipt.BOW).request(s, inputs);
        out.submit(inputs);
        return Status.RUNNING;
    }

    private static boolean drawing(Snapshot s) {
        return ItemUse.active(s, s.inv.slotOf(ItemIds.FLAME_BOW), ItemIds.BOW);
    }

    private double releaseSpeed(Snapshot s) {
        return Ballistics.bowSpeed(drawing(s) ? Math.max(drawTicks, s.self.useTicks + 1) : drawTicks);
    }

    private boolean shotProgress(Snapshot s) {
        double distance = Vec3.horizontalDistance(s.self.pos, plan.rail());
        boolean farther = distance > farthest + 0.1;
        if (farther) farthest = distance;
        return farther || !crossbow && drawing(s) && s.self.useTicks < drawTicks;
    }

    private boolean needsSight(Snapshot s) {
        return phase != Stage.LOAD && !detonate && !s.sightedTarget(targetId);
    }

    private boolean retreat(Snapshot s) {
        return Vec3.horizontalDistance(s.self.pos, plan.rail()) < room(s);
    }

    private Status place(SkillRun r, SkillContext c, IntentSink out, String item, int slot) {
        Snapshot s = c.snap;
        boolean placedCart = phase == Stage.CART && s.inv.counts.getOrDefault(ItemIds.TNT_CART, 0) < cartCount;
        // 放轨 / 放车只查准星落在哪一格（便宜），不排全世界的规划队列；排队会让 VexBot 一 tick 一动作的速放拖到超时（design/threat_1201.md §4）
        boolean inspected = s.tick >= inspectAt;
        if (inspected) {
            if (placedCart && counterPlan) {
                counterCarts++;
                counterPlan = false;
                counterUntil = Long.MIN_VALUE;
            }
            click = port.place(plan, phase, placedCart);
            inspectAt = s.tick + (insta ? 1 : Math.max(2, gap));
            // CARTGONE1212（pvp_riptide_mace_cart.md）：车已放下又看不见 = 预射那一箭落地同 tick 引爆
            if (placedCart && click == null && !port.cartAlive(plan)) { port.event("cart gone"); return stop(s, true); }
            if (click == null || placedCart && !click.done()) { port.event("place failed " + phase + " click=" + (click != null) + " placedCart=" + placedCart); return stop(s, false); }
            if (click.done()) {
                if (phase == Stage.RAIL) shown = s.tick;
                if (phase == Stage.RAIL) cartCount = s.inv.counts.getOrDefault(ItemIds.TNT_CART, 0);
                int index = pending() + 1;
                Stage nextStage = index == placements().size() ? Stage.SHOOT : placements().get(index);
                if (nextStage == Stage.CART && !crossbow) {
                    nextStage = bowOrder(s);
                    if (nextStage == null) return stop(s, false);
                }
                return next(r, c, out, nextStage);
            }
        }
        if (slot < 0 && inspected) {
            if (carried(s, item)) {
                if (s.tick - waitLog >= 10) { waitLog = s.tick; port.event("wait " + phase + " not on hotbar: " + item + " where=" + s.inv.where(item)); }
                return Status.RUNNING;
            } port.event("missing " + item); return stop(s, false); }
        Intent inputs = UseAtom.release(r).put(Channel.MOVE_PLANAR, Move.NONE).put(Channel.SPRINT, false)
                .put(Channel.MOUSE_L, Button.RELEASE);
        if (slot >= 0) inputs.select(slot);
        if (click != null) inputs.put(Channel.LOOK, phase == Stage.FIRE ? Aim.steady(click.aim()) : railAim(s, click.aim()));
        // 拉弓途中被击退远离原铁轨格：RAIL 阶段直接按当前敌位重算，不再傻走 60 tick 回旧坐标
        double eyeDist = click == null ? 0 : click.aim().sub(s.self.eye).length();
        if (phase == Stage.RAIL && click != null && eyeDist > tuning.need("placeReach") + 1.2) {
            Plan fresh = port.plan(s, crossbow, rail -> railWorth(s, rail), blastPower());
            if (fresh != null) {
                plan = fresh;
                click = null;
                inspectAt = s.tick;
                return Status.RUNNING;
            }
            port.event("rail out of reach dist=" + String.format("%.1f", eyeDist));
            return stop(s, false);
        }
        // CARTEXIT1212（pvp_riptide_mace_cart.md）：轨已铺好却够不着，这一车作废
        if ((phase == Stage.CART || phase == Stage.PRESHOT) && plan != null) {
            if (click != null && eyeDist > tuning.need("placeReach") + 1.2) {
                port.event("rail out of reach dist=" + String.format("%.1f", eyeDist));
                return stop(s, false);
            }
        }
        if (click != null && eyeDist > tuning.need("placeReach")) {
            inputs.put(Channel.MOVE_PLANAR, new Move(1, 0)).put(Channel.SPRINT, true);
        }
        boolean place = inspected && s.tick >= after && s.inv.selected == slot && click.aligned();
        if (place) {
            if (phase == Stage.CART && !port.safe(plan, blastPower())) {
                allyHold(s);
                out.submit(inputs);
                return Status.RUNNING;
            }
            port.event("click " + phase);
            after = s.tick + gap;
        } else if (inspected && (s.tick - waitLog) >= 10) {
            waitLog = s.tick;
            port.event("wait " + phase + " slot=" + slot + " selected=" + s.inv.selected + " aligned=" + (click != null && click.aligned())
                    + " after=" + (after - s.tick) + " eyeDist=" + String.format("%.1f", click == null ? -1 : click.aim().sub(s.self.eye).length()));
        }
        out.submit(ItemUse.tapWhen(inputs, place));
        return Status.RUNNING;
    }

    /** CARTWORTH1226 */
    double room(Snapshot s) {
        if (crossbow) return 0;
        double left = s.self.hp + s.self.absorption - NeedValue.DEATH_SPREAD;
        double power = Blast.minecartPower(releaseSpeed(s), 1);
        if (BlastTrade.self(s, plan.cover(), plan.rail().add(new Vec3(0, 0.1, 0)), power, s.self.pos) < left) return 0;
        return clear(s, power, left);
    }

    /**
     * 挡爆台阶几何：水平 1.5–4.0 格、朝敌 60° 内、敌脚离轨面 ≤ 4.5 格（车的有效杀伤半径）。
     * CARTSTEP1212：弩「人低车高」，轨格 = 脚面 +1（车在面前高 1 格的台面上，平射）；弓「人高车低」，轨格 = 脚面 −1（自己站在台子上，车在台下，往下射）
     */
    public static final double STEP_NEAR = 1.5, STEP_FAR = 4.0;

    /** 台阶候选格（铁轨所在格：弩脚面 +1、弓脚面 −1，挡爆的是两者之间那块），离敌近的在前；方块实不实由宿主查 */
    public static List<int[]> stepCells(Vec3 self, Vec3 enemy, boolean crossbow) {
        double ex = enemy.x() - self.x(), ez = enemy.z() - self.z(), h = Math.hypot(ex, ez);
        if (h < 0.1) return List.of();
        int fx = (int) Math.floor(self.x()), y = (int) Math.floor(self.y()) + (crossbow ? 1 : -1), fz = (int) Math.floor(self.z());
        List<int[]> out = new ArrayList<>();
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                double cx = fx + dx + 0.5 - self.x(), cz = fz + dz + 0.5 - self.z(), d = Math.hypot(cx, cz);
                if (d < STEP_NEAR || d > STEP_FAR || cx * ex + cz * ez < 0.5 * d * h) continue;
                if (stepReach(fx + dx, y, fz + dz, enemy) > STEP_KILL) continue;
                out.add(new int[]{fx + dx, y, fz + dz});
            }
        }
        out.sort(Comparator.comparingDouble(c -> stepReach(c[0], c[1], c[2], enemy)));
        return out;
    }

    private static double stepReach(int x, int y, int z, Vec3 enemy) {
        return new Vec3(x + 0.5, y, z + 0.5).sub(enemy).length();
    }

    private Stage bowOrder(Snapshot s) {
        Vec3 target = CartTiming.centre(plan);
        var aim = CartTiming.lightDraw(s, target, drawTicks);
        if (aim == null) return null;
        drawTicks = aim.draw();
        Stage first = CartTiming.first(s, plan, room(s), drawTicks, aim.flight(), gap, tuning.need("setupTicks"), notice(s, tuning));
        var foe = s.target();
        port.event("order " + first + " flight=" + aim.flight() + " draw=" + drawTicks + " gap=" + gap
                + " web=" + (foe.webFeet || foe.webHead) + " epf=" + s.blast.epf + " rail=" + plan.rail()
                + String.format(java.util.Locale.ROOT, " says=%.1f", railWorth(s, plan.rail())));
        return first;
    }

    private boolean aligned(Snapshot s, Vec3 aim) {
        return within(s, aim, tuning.need("shotTolerance"));
    }

    private static boolean within(Snapshot s, Vec3 aim, double tolerance) {
        var to = aim.sub(s.self.eye);
        return Angles.absDiffWithOffset(s.self.yaw, Ballistics.yawTo(to.x(), to.z())) <= tolerance
                && Math.abs(s.self.pitch - Ballistics.pitchTo(to.x(), to.y(), to.z())) <= tolerance;
    }

    /**
     * CARTAIM1212（pvp_riptide_mace_cart.md）：铺轨和放车瞄准时带上铁轨轮廓（半宽 0.5、高 0.125）在屏幕上的范围，准星甩出轮廓时 AimModel 照常做视觉修正
     */
    private Aim railAim(Snapshot s, Vec3 at) {
        double dist = Vec3.horizontalDistance(s.self.eye, plan.rail());
        return new Aim(at, Aim.angularRadius(0.125, dist), true, Aim.boxAround(s.self.eye, at, plan.rail(), 0.5, 0.125));
    }

    private static boolean loaded(Snapshot s, int slot) {
        return s.inv.slotOf(ItemIds.LOADED_CART_CROSSBOW) == slot;
    }

    /** 出车要的物品只在背包主区时由宿主取到快捷栏（hotbar_v2 §2）：先当前这一步的，再后面要用的铁轨、矿车 */
    @Override
    public String moveItem(SkillContext c) {
        if (!chosen(c) || phase == null || receipt != null) return null;
        Snapshot s = c.snap;
        if (needsSight(s)) return null;
        String cur = io.github.noncontextual.playerecho.brain.control.Fetch.need(s, item(s));
        if (cur != null) return cur;
        if (preload) return null;
        if (!crossbow && phase == Stage.RAIL && io.github.noncontextual.playerecho.brain.control.Fetch.need(s, ItemIds.FLAME_BOW) != null)
            return ItemIds.FLAME_BOW;
        for (int i = pending() + (phase.supplies != null ? 1 : 0); i < placements().size(); i++) {
            String need = io.github.noncontextual.playerecho.brain.control.Fetch.need(s, placements().get(i).selector);
            if (need != null) return need;
        }
        return null;
    }

    private long waitLog = -1_000_000L, started, deadline;

    /** CARTUNIFY1212 / CARTU1212（pvp_riptide_mace_cart.md）：这一车最弱的爆炸威力（U = 0），给 Port 判是不是必定炸死队友 */
    private double blastPower() {
        double speed = detonate ? Ballistics.bowSpeed(io.github.noncontextual.playerecho.brain.skill.style.AttackUtility.DETONATE_DRAW)
                : crossbow ? Ballistics.CROSSBOW_ARROW_SPEED : Ballistics.ARROW_SPEED;
        return io.github.noncontextual.playerecho.brain.core.Blast.minecartPower(speed, 0);
    }

    /** gate_network_1210 §11.4：架好以后队友擦进爆炸圈 = 停手等他走开（出车时限内），不当场流产 */
    private void allyHold(Snapshot s) {
        busyAt = s.tick;
        if (s.tick - waitLog >= 10) { waitLog = s.tick; port.event("ally hold " + phase); }
    }

    private String item(Snapshot s) {
        if (phase.supplies != null) return phase.selector;
        return crossbow ? crossbowItem(s) : ItemIds.FLAME_BOW;
    }

    private static String crossbowItem(Snapshot s) {
        return carried(s, ItemIds.LOADED_CART_CROSSBOW) ? ItemIds.LOADED_CART_CROSSBOW : ItemIds.CART_CROSSBOW;
    }

    /** 换步的同一 tick 就做下一步，不空一 tick 让默认动作把头拽走 */
    private Status next(SkillRun r, SkillContext c, IntentSink out, Stage to) {
        step(c.snap, to, c.snap.tick);
        return tick(r, c, out);
    }

    private void step(Snapshot s, Stage to, long at) {
        phase = to;
        aheadAt = Long.MIN_VALUE;
        busyAt = at;
        farthest = plan == null ? 0 : Vec3.horizontalDistance(s.self.pos, plan.rail());
        click = null;
        boolean fast = gap <= 2 && (to == Stage.PRESHOT || to == Stage.CART || to == Stage.FIRE || to == Stage.SHOOT);
        inspectAt = at;
        after = fast ? at : at + (to.supplies != null ? 1 : gap);
        port.event("step " + to);
    }

    private Status stop(Snapshot s, boolean done) {
        boolean fired = done && finishing();
        if (fired) {
            port.event(detonate ? "fired detonate" : "fired");
            if (detonate) port.detonated(plan.rail(), detonateValue);
        } else if (!done) port.event("abort " + phase);
        if (!preload && !detonate && phase != Stage.RAIL && phase != Stage.LOAD) went.add(ID, done, s.tick);
        long cd = cooldown;
        if (!done) {
            cd = Math.max(4, cooldown / 4);
        } else {
            var t = s.target();
            if (t != null && tuning != null && (t.webFeet || t.eating || t.raising || popped(s, t, tuning))) {
                cd = Math.max(8, cooldown / 2);
            }
        }
        counterPlan = false;
        next = (fired ? receipt.sentAt() : s.tick) + cd;
        receipt = null;
        phase = null;
        return done ? Status.SUCCESS : Status.FAILURE;
    }

    @Override public void suspend(SkillRun r, SkillContext c) {
        if (phase != null) port.event("suspended need=" + c.snap.need + " situation=" + c.snap.situation + " ground=" + c.snap.self.onGround + " using=" + c.snap.self.usingItem);
        if (phase != null) stop(c.snap, finishing() && receipt.observe(c.snap) == ShotReceipt.State.FIRED);
    }
}
