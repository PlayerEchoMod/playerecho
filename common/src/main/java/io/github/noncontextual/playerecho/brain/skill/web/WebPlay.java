package io.github.noncontextual.playerecho.brain.skill.web;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.TrialGround;
import io.github.noncontextual.playerecho.brain.core.WebWindow;
import io.github.noncontextual.playerecho.brain.skill.style.Footing;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.PlaceProbe;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TierLerp;
import io.github.noncontextual.playerecho.brain.skill.TierTable;

import java.util.function.Supplier;

/** WINDOW1226 */
public final class WebPlay implements Skill {
    /** 打中之后多少 tick 内还认这一刀的击退（视图延迟 + 击退显出来的 1–2 tick） */
    static final int HIT_WINDOW = 10;
    /** 被打飞的水平速度（背离我那一分量，格 / tick）至少这么大才算击退（疾跑击退约 0.5–0.9，普通 0.4） */
    static final double MIN_KNOCK = 0.2;
    /** 走近落点时离目标格中心水平这么近就停（不把自己走进网里） */
    static final double STOP = 1.6;
    private static final Range NONE = new Range(0, 0);

    public interface Listener {
        /** 开始一次：用法、目标格、预计落地 tick（从看到的那一帧算）、看见到开始隔了几 tick */
        default void started(long tick, String use, int x, int y, int z, int landTicks) {}

        /** 一次结束：放没放下、原因 */
        default void ended(long tick, String use, boolean placed, String why, int x, int y, int z) {}

        /** WINDOW1226 */
        default void rolled(long tick, boolean go) {}

        Listener NONE = new Listener() {};
    }

    private java.util.function.BooleanSupplier occupied = () -> false;

    public void occupied(java.util.function.BooleanSupplier occupied) {
        this.occupied = occupied;
    }

    private java.util.function.ToDoubleBiFunction<SkillContext, Footing.Scene> followUp = io.github.noncontextual.playerecho.brain.skill.style.Composition::after;
    private java.util.function.Consumer<String> trace;

    public void trace(java.util.function.Consumer<String> trace) { this.trace = trace; }

    void followUp(java.util.function.ToDoubleBiFunction<SkillContext, Footing.Scene> value, java.util.function.Consumer<String> trace) {
        followUp = value;
        this.trace = trace;
    }

    private boolean yieldHands(Snapshot s) {
        return s.need != Need.FIGHT || s.web.trapped || s.self.usingItem || occupied.getAsBoolean();
    }

    private final PlaceProbe probe;
    private final Supplier<BlockGrid> grid;
    private final TierTable tiers;
    private Listener listener;
    private final WebPlacer placer = new WebPlacer();

    private long hitAt = Long.MIN_VALUE / 2, judged = Long.MIN_VALUE / 2, pendingAt = Long.MAX_VALUE;
    private long quoteAt = Long.MIN_VALUE / 2, drainNextAt = Long.MIN_VALUE / 2;
    private int hitId = -1, targetId = -1;
    private double landed, tried;
    private long tallied;
    private final WaterPickup drain;
    private int drainId;
    private double noiseX, noiseZ;
    private String use;
    /** WINDOW1226 */
    public int knocks, rolled, started, placed, drained;

    static final double SELF_CLEARANCE = 1.15;
    static final int QUOTE_GAP = 8, DRAIN_COOLDOWN = 12;

    public WebPlay(PlaceProbe probe, Supplier<BlockGrid> grid, TierTable tiers, Listener listener) {
        this.probe = probe;
        drain = new WaterPickup(probe, Primitives.WATER_TICK);
        this.grid = grid;
        this.tiers = tiers;
        this.listener = listener == null ? Listener.NONE : listener;
    }

    @Override
    public String id() {
        return "webPlay";
    }

    @Override
    public boolean ready(SkillContext c) {
        return true;
    }

    @Override
    public SkillRun start(SkillContext c) {
        return new SkillRun(this, null, Band.ESCAPE, c.regOrder, c.snap.tick, null);
    }

    /** 在放网（瞄准 / 切回原格）：宿主据此每 tick 决策 */
    public boolean active() {
        return placer.busy() || pendingAt != Long.MAX_VALUE;
    }

    /** 招式物品：在瞄准、网只在背包主区 → 统一前奏先取上来 */
    @Override
    public String moveItem(SkillContext c) {
        return yieldHands(c.snap) ? null : placer.moveItem(c.snap);
    }

    /** 本兵档参数（tier.webPlace 插值；缺省档 1） */
    ProfParams params(HabitView h) {
        return TierLerp.at(tiers, TierLerp.x(h, "webPlace", 1, 3));
    }

    /** 本兵会不会这一用法：门控取整数档（float_skill_design §2），档表这一项开着 */
    boolean can(HabitView h, String key) {
        ProfParams p = tiers.at(h == null ? 3 : io.github.noncontextual.playerecho.brain.skill.Proficiency.tier(h, "webPlace"));
        return p != null && p.need(key) >= 0.5;
    }

    @Override
    public void forceEnd(Snapshot s) {
        pendingAt = Long.MAX_VALUE;
        if (drain.active()) finishDrain(s.tick);
        judged = hitAt;
        if (placer.busy()) {
            listener.ended(s.tick, use, placer.placed(), "interrupted", placer.x(), placer.y(), placer.z());
            placer.reset();
            use = null;
        }
    }

    private void finishDrain(long now) {
        drainNextAt = now + DRAIN_COOLDOWN;
        drain.cancel();
    }

    @Override
    public void suspend(SkillRun run, SkillContext c) {
        if (placer.busy() && placer.placed()) end(c.snap);
        forceEnd(c.snap);
    }

    @Override
    public Status tick(SkillRun run, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        long now = s.tick;
        if (yieldHands(s)) {
            suspend(run, c);
            return Status.RUNNING;
        }
        Snapshot.EnemyView t = s.target();
        if (s.report.hitEntity && t != null && s.report.hitId == t.id) {
            hitAt = now;
            hitId = t.id;
        }
        if (drain.active()) {
            boolean wanted = t != null && t.visible && t.id == drainId && (t.webFeet || t.webHead);
            var result = drain.advance(run, s, out, wanted);
            if (result == WaterPickup.Result.ACTIVE) return Status.RUNNING;
            if (result == WaterPickup.Result.FILLED) drained++;
            finishDrain(now);
        }
        if (placer.busy()) {
            if (placer.aiming()) follow(s, t, c);
            advance(s, run, out);
            return Status.RUNNING;
        }
        HabitView h = c.habit;
        if (pendingAt != Long.MAX_VALUE) {
            if (now >= pendingAt) {
                pendingAt = Long.MAX_VALUE;
                begin(s, t, c);
                advance(s, run, out);
            }
            return Status.RUNNING;
        }
        if (judged == hitAt || now - hitAt > HIT_WINDOW || !knocked(s, t)) {
            offer(s, t, run, c, out, now);
            return Status.RUNNING;
        }
        knocks++;
        judged = hitAt;
        ProfParams p = params(h);
        if (!can(h, "hit") || !ok(s) || willingness(h, p) <= 0) return Status.RUNNING;
        double sd = p.need("noise");
        noiseX = sd > 0 ? c.rng.nextGaussian() * sd : 0;
        noiseZ = sd > 0 ? c.rng.nextGaussian() * sd : 0;
        targetId = t.id;
        use = "hit";
        pendingAt = now + Math.max(0, (long) Math.round(p.need("react")));
        if (pendingAt <= now) {
            pendingAt = Long.MAX_VALUE;
            begin(s, t, c);
            advance(s, run, out);
        }
        return Status.RUNNING;
    }

    /** 看得见的目标正被我这一刀打飞：腾空、水平速度背离我 ≥ MIN_KNOCK */
    static boolean knocked(Snapshot s, Snapshot.EnemyView t) {
        if (t == null || !t.visible || t.onGround) return false;
        double dx = t.pos.x() - s.self.pos.x(), dz = t.pos.z() - s.self.pos.z(), d = Math.hypot(dx, dz);
        if (d < 1e-6) return false;
        Vec3 v = t.lead();
        return (v.x() * dx + v.z() * dz) / d >= MIN_KNOCK;
    }

    /** 自己这边做得了：交战、没被网住、在地上、没在用物品、目标还没在网里、身上有网、许放方块 */
    private boolean ok(Snapshot s) {
        Snapshot.EnemyView t = s.target();
        return s.need == Need.FIGHT && !s.web.trapped && s.self.onGround && !s.self.usingItem && t != null && !t.webFeet && !t.webHead
                && s.inv.has(ItemIds.COBWEB) && probe.placeAllowed();
    }

    /** 禁止把网放进自己脚下或贴身 1.15 格内，防止近身搏斗反网住自己 */
    static boolean nearSelf(Snapshot s, int x, int y, int z) {
        double dx = (x + 0.5) - s.self.pos.x(), dz = (z + 0.5) - s.self.pos.z();
        return Math.hypot(dx, dz) < SELF_CLEARANCE && Math.abs(y - Math.floor(s.self.pos.y())) <= 1;
    }

    /** 网的格整个在触及外 */
    private static boolean beyond(Vec3 eye, int x, int y, int z) {
        return eye.sub(new Vec3(Math.clamp(eye.x(), x, x + 1), Math.clamp(eye.y(), y, y + 1), Math.clamp(eye.z(), z, z + 1))).length() > Ballistics.REACH;
    }

    /**
     * 每 QUOTE_GAP tick 问一次：网放得下去的那一刻它在哪一格（脚已在网里就问头那一格），那一格放一张比不放多赚多少。
     * 抽走它倒的水没有报价，残血（≤ offhand.totemAt）不做
     */
    private void offer(Snapshot s, Snapshot.EnemyView t, SkillRun run, SkillContext c, IntentSink out, long now) {
        if (t == null || !t.visible || !s.self.onGround || !probe.placeAllowed()) return;
        HabitView h = c.habit;
        if ((t.webFeet || t.webHead) && now >= drainNextAt && drain.available(s)
                && s.self.hp + s.self.absorption > (h == null ? 6.0 : h.required("offhand.totemAt"))) {
            Vec3 exposed = t.webHead ? t.pos.add(new Vec3(0, 1, 0)) : t.pos;
            Vec3 spot = probe.drainSpot(exposed, s.self.eye);
            if (spot != null) {
                drainId = t.id;
                drain.begin(run, s, out, spot);
                return;
            }
        }
        if (now - quoteAt < QUOTE_GAP || t.webHead || !can(h, "hit") || !s.inv.has(ItemIds.COBWEB)) return;
        quoteAt = now;
        boolean walks = t.onGround && !t.webFeet;
        WebPredict.Landing l = WebPredict.land(walks ? t.pos.add(t.lead().scale(delay(s))) : t.pos, t.lead(), t.onGround || t.webFeet, grid.get());
        if (l == null) return;
        ProfParams p = params(h);
        double sd = p.need("noise");
        int x = (int) Math.floor(l.feet().x() + (sd > 0 ? c.rng.nextGaussian() * sd : 0));
        int z = (int) Math.floor(l.feet().z() + (sd > 0 ? c.rng.nextGaussian() * sd : 0));
        int y = t.webFeet ? l.y() + 1 : l.y();
        if (beyond(s.self.eye, x, y, z) || nearSelf(s, x, y, z) || probe.cell(x, y, z) != PlaceProbe.EMPTY
                || WebPlacer.failedRecently(probe, x, y, z, true, c.fails, now)) return;
        String mode = t.webFeet ? "head" : "path";
        if (!worth(c, mode, x, y, z, l.ticks() > 0 ? l.feet() : null, l.ticks()) || probe.face(x, y, z, s.self.eye) == null) return;
        targetId = t.id;
        use = mode;
        started++;
        placer.start(s, x, y, z, false, STOP, (int) Math.round(p.need("aimPatience")), c.fails, (int) p.need("failTicks"));
        listener.started(now, use, x, y, z, l.ticks());
        advance(s, run, out);
    }

    private static int delay(Snapshot s) {
        return WebGap.PLACE_TICKS + (s.inv.where(ItemIds.COBWEB).pack() ? 1 : 0);
    }

    /** WINDOW1226 */
    private static double willingness(HabitView h, ProfParams p) {
        return h == null ? 1 : h.need("webPlay.use") * h.required("webPlay.hit") * p.need("use");
    }

    private double breakEven;

    private boolean worth(SkillContext c, String mode, int x, int y, int z, Vec3 contact, int at) {
        var s = c.snap;
        var h = c.habit;
        ProfParams p = params(h);
        double use = willingness(h, p);
        if (use <= 0) return false;
        double keep = Math.pow(2, (tallied - s.tick) / p.need("failTicks"));
        landed *= keep;
        tried *= keep;
        tallied = s.tick;
        int delay = delay(s);
        var trial = TrialGround.EMPTY.web(x, y, z, delay);
        double after = followUp.applyAsDouble(c, new Footing.Scene(trial, contact, at, delay));
        if (after <= 0) return false;
        double before = followUp.applyAsDouble(c, new Footing.Scene(TrialGround.EMPTY, contact, at, 0));
        double cost = NeedValue.rate(s) * delay + NeedValue.cost(s, ItemIds.COBWEB) / use;
        // 放不放得成按自己最近放过的算，旧账和失败记忆一样淡掉
        double gain = (after - before) * (landed + 1) / (tried + 1);
        if (gain * WebWindow.remaining(s, x, y, z) <= cost) return false;
        breakEven = cost / gain;
        if (trace != null) trace.accept("quote " + mode + " before=" + before + " after=" + after + " cost=" + cost);
        return true;
    }

    private void advance(Snapshot s, SkillRun run, IntentSink out) {
        if (!placer.busy()) return;
        placer.tick(s, run, out, probe);
        if (!placer.busy()) end(s);
    }

    private void begin(Snapshot s, Snapshot.EnemyView t, SkillContext c) {
        if (t == null || t.id != targetId || !t.visible || !ok(s)) return;
        ProfParams p = params(c.habit);
        WebPredict.Landing l = WebPredict.land(t.pos, t.lead(), t.onGround, grid.get());
        if (l == null) {
            listener.ended(s.tick, use, false, "noLanding", 0, 0, 0);
            return;
        }
        int x = (int) Math.floor(l.feet().x() + noiseX), z = (int) Math.floor(l.feet().z() + noiseZ), y = l.y();
        boolean go = worth(c, use, x, y, z, l.feet(), l.ticks());
        listener.rolled(s.tick, go);
        if (!go) return;
        rolled++;
        if (nearSelf(s, x, y, z) || probe.cell(x, y, z) != PlaceProbe.EMPTY) {
            listener.ended(s.tick, use, false, nearSelf(s, x, y, z) ? "nearSelf" : "landingBlocked", x, y, z);
            return;
        }
        started++;
        placer.start(s, x, y, z, true, STOP, (int) Math.round(p.need("aimPatience")), c.fails, (int) p.need("failTicks"));
        listener.started(s.tick, use, x, y, z, l.ticks());
    }

    /** 目标落了地、没在网里：改成网它此刻脚下那一格（看到的那一帧，且不网自己）；目标看不见 / 换了 / 自己被网住就放弃 */
    private void follow(Snapshot s, Snapshot.EnemyView t, SkillContext c) {
        if (t == null || t.id != targetId || !t.visible || s.web.trapped) {
            placer.cancel(s.tick, t == null || t.id != targetId ? "targetGone" : !t.visible ? "targetHidden" : "selfTrapped");
            return;
        }
        if (!placer.clicked() && WebWindow.remaining(s, placer.x(), placer.y(), placer.z()) <= breakEven) {
            placer.cancel(s.tick, "covered");
            return;
        }
        if (!placer.clicked() && "hit".equals(use) && t.onGround && !t.webFeet) {
            int x = (int) Math.floor(t.pos.x()), y = (int) Math.floor(t.pos.y() + 0.01), z = (int) Math.floor(t.pos.z());
            if (x == placer.x() && y == placer.y() && z == placer.z()) return;
            if (nearSelf(s, x, y, z) || !worth(c, use, x, y, z, null, 0)) {
                placer.cancel(s.tick, "moved");
                return;
            }
            ProfParams p = params(c.habit);
            placer.retarget(x, y, z, c.fails, (int) p.need("failTicks"));
        }
    }

    private void end(Snapshot s) {
        boolean ok = placer.placed();
        tried++;
        if (ok) {
            placed++;
            landed++;
        }
        quoteAt = s.tick;
        if (trace != null) trace.accept("end " + use + " placed=" + ok + " clicked=" + placer.clicked() + " target=" + targetId + " " + placer.why());
        listener.ended(s.tick, use, ok, placer.why(), placer.x(), placer.y(), placer.z());
        placer.reset();
        use = null;
    }
}
