package io.github.noncontextual.playerecho.brain.skill.web;

import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.HealingFood;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.PlaceProbe;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.WaterFlow;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.Proficiency;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.escape.GapTechnique;
import io.github.noncontextual.playerecho.brain.skill.style.Opening;

import java.util.Set;

/** ROOM1226 */
public final class WebGap extends GapTechnique {
    static final double RANGE = 5.5;
    static final int PLACE_TICKS = Opening.PLACE;

    private final PlaceProbe probe;
    private final TierTable tiers;
    private final WebPlacer placer = new WebPlacer();
    private java.util.function.BooleanSupplier defence = () -> false;

    public void defence(java.util.function.BooleanSupplier defence) {
        this.defence = defence;
    }

    private boolean interrupted(Snapshot s) {
        return s.web.trapped || defence.getAsBoolean();
    }
    private WebPlay.Listener listener = WebPlay.Listener.NONE;
    private int foeId = -1;
    /** 这一 tick 找到的格（means 每 tick 可能问几次，只找一次） */
    private long pickedAt = Long.MIN_VALUE / 2;
    private Opening.Bid picked;
    private Need pickedFor;
    private java.util.function.Consumer<String> trace = m -> {};

    public void trace(java.util.function.Consumer<String> trace) { this.trace = trace; }
    void report(Opening.Bid bid) { trace.accept(bid.report()); }
    private int pickedFoe = -1;
    /** 在网追兵的头格（第二张） */
    private boolean enclosing;
    /** 冷却到哪一 tick（放下过一张之后） */
    private long nextAt = Long.MIN_VALUE / 2;
    private Vec3 pickedFrom = Vec3.ZERO;
    /** 诊断计数：开始、放下 */
    public int started, placed;

    public WebGap(PlaceProbe probe, TierTable tiers) {
        super(WEB_EXPOSURE, ItemIds.COBWEB);
        this.probe = probe;
        this.tiers = tiers;
    }

    public WebGap listener(WebPlay.Listener l) {
        listener = l == null ? WebPlay.Listener.NONE : l;
        return this;
    }

    @Override
    public String id() {
        return "gap:web";
    }

    @Override
    public Set<Purpose> purposes() {
        return Set.of(Purpose.ESCAPE);
    }

    /** 本兵整数档的档表行（tier.webPlace） */
    ProfParams row(HabitView h) {
        return tiers.at(h == null ? 3 : Proficiency.tier(h, "webPlace"));
    }

    @Override
    public int tier(HabitView h) {
        ProfParams p = row(h);
        return p != null && p.need("gap") >= 0.5 ? (h == null ? 3 : Proficiency.tier(h, "webPlace")) : 0;
    }

    @Override
    public double preference(HabitView h) {
        ProfParams p = row(h);
        double scale = p == null ? 1 : p.need("use");
        return h == null ? scale : Math.max(0, h.num("webPlay.use", 0) * h.required("webPlay.gap") * scale);
    }

    /** 追兵：目标层的目标在 RANGE 内看得见就是它，否则最近的看得见的敌人 */
    static Snapshot.EnemyView foe(Snapshot s) {
        Snapshot.EnemyView t = s.target();
        if (t != null && t.visible && flat(s, t) <= RANGE) return t;
        Snapshot.EnemyView best = null;
        for (Snapshot.EnemyView e : s.targets) if (e.visible && flat(s, e) <= RANGE && (best == null || e.dist < best.dist)) best = e;
        return best;
    }

    static double flat(Snapshot s, Snapshot.EnemyView e) {
        return Math.hypot(e.pos.x() - s.self.pos.x(), e.pos.z() - s.self.pos.z());
    }

    @Override
    protected boolean means(SkillContext c) {
        Snapshot s = c.snap;
        if (!s.self.onGround || !s.inv.has(ItemIds.COBWEB)) return false;
        Snapshot.EnemyView f = foe(s);
        if (f == null || f.webFeet || f.webHead || !probe.placeAllowed()) return false;
        return pick(s, f, c.habit) != null;
    }

    /**
     * 放过一张后每兵 webPlay.cooldown tick 内不再用网拉开（同打中之后网落点的冷却）：对镜里不加冷却时一名兵一局放了 14 张（成功只歇 10 tick，
     * 每次避险都先放一张），最长无伤段拉长（design §11.5）
     */
    @Override
    public boolean feasible(SkillContext c) {
        if (interrupted(c.snap)) return false;
        if (!running() && (c.snap.tick < nextAt || tier(c.habit) <= 0)) return false;
        return super.feasible(c);
    }

    /** 回血下另要 heal（档 2 起）：档 1 只会应急网 */
    @Override
    public boolean feasible(SkillContext c, Need n) {
        if (!super.feasible(c, n)) return false;
        if (running() || n != Need.HEAL) return true;
        return canCover(c.habit);
    }

    @Override
    public double value(SkillContext c) {
        var s = c.snap;
        double retreat = super.value(c);
        if (s.need != Need.HEAL || running() || picked == null || !HealingFood.healPays(s)) return retreat;
        var f = foe(s);
        if (f == null || f.id != pickedFoe) return retreat;
        var offer = pickedAt == s.tick && pickedFor == s.need ? picked
                : new Opening(s, f).web(picked.cell(), delay(s, c.habit), c.habit);
        return offer.gain() > 0 ? Math.max(retreat, NeedValue.eatHere(s) + offer.gain()) : retreat;
    }

    /** WEBSHARE1227 */
    @Override
    protected io.github.noncontextual.playerecho.brain.skill.style.Displacement displacement(Snapshot s) {
        var f = s.target();
        boolean current = picked != null && f != null && f.id == pickedFoe && s.tick - pickedAt < 3;
        double left = running() || !current ? 1
                : io.github.noncontextual.playerecho.brain.core.WebWindow.remaining(s, picked.cell().x(), picked.cell().y(), picked.cell().z());
        return new io.github.noncontextual.playerecho.brain.skill.style.Displacement(WEB_EXPOSURE, io.github.noncontextual.playerecho.brain.skill.style.Displacement.SAFE_GAP * left, ItemIds.COBWEB);
    }

    static long reuseAt(Snapshot s, HabitView habit) {
        return s.tick + (long) Math.max(0, habit == null ? 140 : habit.required("webPlay.cooldown"));
    }

    public boolean busy() {
        return running() || placer.busy();
    }

    boolean canCover(HabitView habit) {
        ProfParams p = row(habit);
        return p != null && p.need("heal") >= 0.5;
    }

    private static int[] coordinates(Vec3 cell) {
        return new int[]{(int) cell.x(), (int) cell.y(), (int) cell.z()};
    }

    int[] pick(Snapshot s, Snapshot.EnemyView f, HabitView h) {
        if (pickedAt != s.tick && (s.tick - pickedAt >= 3 || f.id != pickedFoe || f.pos.sub(pickedFrom).horizontalLength() >= 0.5)) {
            pickedAt = s.tick;
            pickedFoe = f.id;
            pickedFor = s.need;
            pickedFrom = f.pos;
            picked = find(s, f, h, 0, 0);
        }
        return picked == null ? null : coordinates(picked.cell());
    }

    private int delay(Snapshot s, HabitView h) {
        var profile = row(h);
        return PLACE_TICKS + (s.inv.where(ItemIds.COBWEB).pack() ? Fetch.ticks(h) : 0)
                + (profile == null ? 0 : (int) profile.need("react"));
    }

    private Opening.Bid find(Snapshot s, Snapshot.EnemyView f, HabitView h, double nx, double nz) {
        var window = new Opening(s, f);
        int delay = delay(s, h);
        var bids = new java.util.ArrayList<Opening.Bid>(4);
        var feet = WaterFlow.cell(s.self.pos);
        for (var cell : window.cells(delay, nx, nz)) {
            if (!cell.equals(feet)) bids.add(window.web(cell, delay, h));
        }
        bids.sort((a, b) -> Double.compare(b.gain(), a.gain()));
        for (var bid : bids) if (usable(s, coordinates(bid.cell()))) return bid;
        return null;
    }

    private boolean usable(Snapshot s, int[] cell) {
        // 不放进自己身上那一格
        int sx = (int) Math.floor(s.self.pos.x()), sy = (int) Math.floor(s.self.pos.y() + 0.01), sz = (int) Math.floor(s.self.pos.z());
        if (cell[0] == sx && cell[2] == sz && Math.abs(cell[1] - sy) <= 1) return false;
        return probe.cell(cell[0], cell[1], cell[2]) == PlaceProbe.EMPTY && probe.cell(cell[0], cell[1] - 1, cell[2]) == PlaceProbe.BLOCKED
                && probe.face(cell[0], cell[1], cell[2], s.self.eye) != null;
    }

    @Override
    public String moveItem(SkillContext c) {
        return interrupted(c.snap) ? null : placer.moveItem(c.snap);
    }

    @Override
    public SkillRun start(SkillContext c) {
        Snapshot s = c.snap;
        Snapshot.EnemyView f = foe(s);
        foeId = f == null ? -1 : f.id;
        ProfParams row = row(c.habit);
        double sd = row == null ? 0 : row.need("noise");
        double nx = sd > 0 ? c.rng.nextGaussian() * sd : 0, nz = sd > 0 ? c.rng.nextGaussian() * sd : 0;
        boolean fresh = pickedAt == s.tick && pickedFoe == foeId && pickedFor == s.need && sd == 0;
        var active = f == null || f.webFeet || f.webHead ? null : fresh ? picked : find(s, f, c.habit, nx, nz);
        pickedAt = Long.MIN_VALUE / 2;
        int[] cell = active == null ? null : coordinates(active.cell());
        placer.reset();
        enclosing = false;
        if (cell != null) {
            ProfParams p = row(c.habit);
            report(active);
            started++;
            placer.start(s, cell[0], cell[1], cell[2], false, 0, p == null ? 20 : (int) Math.round(p.need("aimPatience")), c.fails,
                    p == null ? 100 : (int) p.need("failTicks"));
            listener.started(s.tick, s.need == Need.HEAL ? "heal" : "gap", cell[0], cell[1], cell[2], 0);
        }
        return new SkillRun(this, Purpose.ESCAPE, Band.ESCAPE, c.regOrder, s.tick, s.situation);
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        if (placer.state() == WebPlacer.State.IDLE) return Status.FAILURE;
        if (interrupted(s)) {
            boolean done = enclosing || placer.placed();
            if (done) nextAt = reuseAt(s, c.habit);
            forceEnd(s);
            return done ? Status.SUCCESS : Status.FAILURE;
        }
        if (placer.aiming()) {
            boolean seen = false;
            for (Snapshot.EnemyView e : s.targets) if (e.id == foeId && e.visible) seen = true;
            if (!seen) placer.cancel(s.tick, "foeGone");
        }
        placer.tick(s, r, out, probe);
        // 档表 enclose（档 3）：追兵脚格网上了、它还站在那一格、头格空着 → 接着点脚格那张网的顶面把头格也网上（§1.3：网的轮廓整格、能点）。
        // 两格都在网里的人打不到人（眼睛在网里，§1.4）、走不了、要砍两张网才出来；只网脚格时它在触及内照打、离开触及砍一张（8 tick）就追上来
        if (!enclosing && placer.state() == WebPlacer.State.RESTORE && placer.placed()) {
            ProfParams p = row(c.habit);
            Snapshot.EnemyView f = null;
            for (Snapshot.EnemyView e : s.targets) if (e.id == foeId && e.visible) f = e;
            int x = placer.x(), y = placer.y(), z = placer.z();
            if (p != null && p.need("enclose") >= 0.5 && f != null && (int) Math.floor(f.pos.x()) == x && (int) Math.floor(f.pos.y() + 0.01) == y
                    && (int) Math.floor(f.pos.z()) == z && probe.cell(x, y + 1, z) == PlaceProbe.EMPTY) {
                enclosing = true;
                placed++;
                listener.ended(s.tick, s.need == Need.HEAL ? "heal" : "gap", true, "placed", x, y, z);
                placer.again(s, x, y + 1, z, (int) Math.round(p.need("aimPatience") / 2), c.fails, (int) p.need("failTicks"));
                listener.started(s.tick, "enclose", x, y + 1, z, 0);
                placer.tick(s, r, out, probe);
                return Status.RUNNING;
            }
        }
        if (placer.busy()) return Status.RUNNING;
        boolean ok = placer.placed();
        if (ok) placed++;
        listener.ended(s.tick, enclosing ? "enclose" : s.need == Need.HEAL ? "heal" : "gap", ok, placer.why(), placer.x(), placer.y(), placer.z());
        placer.reset();
        // 头格那张没放上不算这次失败：脚格已经网住了
        boolean done = ok || enclosing;
        enclosing = false;
        if (done) nextAt = reuseAt(s, c.habit);
        return done ? Status.SUCCESS : Status.FAILURE;
    }

    /** 被放下（换了主技能、门控挂起、卡死）：不算成功也不记失败，执行器清掉（快捷栏不切回：接手的做法自己选格） */
    @Override
    public void forceEnd(Snapshot s) {
        placer.reset();
        enclosing = false;
    }
}
