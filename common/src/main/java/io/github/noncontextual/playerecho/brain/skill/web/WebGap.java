package io.github.noncontextual.playerecho.brain.skill.web;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.PlaceProbe;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.Proficiency;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.escape.GapTechnique;

import java.util.Set;

/**
 * 用网拉开（design/web_play.md §5 W-B）：避险（残血被贴身的应急网）与回血（拉开再吃）的一种做法，兜底层 0（同珍珠这类道具做法）。
 * 网放在追我的那个人网出现时会踩到的那一格（作者 11-13：看到的那一帧的位置 + 速度 ×（视图延迟 + 本档反应 + 放网用时）；它朝我跑来时这一格就在我和它之间；
 * 档表 noise 给预判点加每次一抽的偏差，档 3 为 0）；它站着就放脚下；预判的格放不了再试它此刻的脚格，再不行放在我和它之间那条线上离我 1.5–2.5 格的地面上；
 * 放下就算做完（成功歇 10 tick），交回需要层：对手在网里出不来，回血下一次选择选到吃或步行后撤（Sustain.gap 把「对手在网里、在近门外」算作开吃空档）。
 * <ul>
 * <li>可行（只看手段）：总开关开、身上有网、许放方块、在地上、没被网住（GapTechnique）、看得见的追兵在 RANGE 格内、它还没在网里、
 *   至少有一格放得进去且从眼睛看得到点击面。</li>
 * <li>档（tier.webPlace 整数档）：避险 gap ≥ 1（档 1 起会应急网）；回血另要 heal（档 2 起）。</li>
 * <li>偏好：每兵习惯 webPlay.use × webPlay.gap × 档表 use（全局倍数）。</li>
 * </ul>
 * 执行用共用的放网执行器（WebPlacer，不朝目标格走：放网是为了拉开，不往人跟前凑）；只在开始时为预判偏差抽两次随机数（档表 noise &gt; 0 的档）
 */
public final class WebGap extends GapTechnique {
    /** 追兵离我多远以内才用网（水平，格；方块触及 4.5 + 它一步） */
    static final double RANGE = 5.5;
    /** 放一张网从决定到网出现约几 tick（切格、转头、右键；不含本档的反应 react） */
    static final int PLACE_TICKS = 4;
    /** 追兵在走动时先找它那时会踩的格（作者 11-13「预判对面走位点」）：相对预判 tick 的偏移，依次试；都不行再试它此刻的脚格 */
    static final int[] LEAD_STEPS = {0, 3, -2};
    /** 走得比这慢（格 / tick）算站着：直接放它脚下 */
    static final double MOVING = 0.05;
    /** 线上找格：离我这么远（格） */
    static final double[] LINE = {2.5, 1.5};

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
    private int[] picked;
    private int pickedFoe = -1;
    /** 在网追兵的头格（第二张） */
    private boolean enclosing;
    /** 冷却到哪一 tick（放下过一张之后） */
    private long nextAt = Long.MIN_VALUE / 2;
    private Vec3 pickedFrom = Vec3.ZERO;
    /** 诊断计数：开始、放下 */
    public int started, placed;

    public WebGap(PlaceProbe probe, TierTable tiers) {
        super(WEB_EXPOSURE, io.github.noncontextual.playerecho.brain.core.ItemIds.COBWEB);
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

    /** 放网的格（可行性用：不带偏差） */
    int[] pick(Snapshot s, Snapshot.EnemyView f, HabitView h) {
        // 同一追兵、它没挪出半格：3 tick 内不重找（找一次要几十条射线）
        if (pickedAt == s.tick || s.tick - pickedAt < 3 && f.id == pickedFoe && f.pos.sub(pickedFrom).horizontalLength() < 0.5) return picked;
        pickedAt = s.tick;
        pickedFoe = f.id;
        pickedFrom = f.pos;
        return picked = find(s, f, h, 0, 0);
    }

    /**
     * 放网的格：追兵在走动 → 网出现时它会踩的格（预判 tick = 视图延迟 + 本档 react + PLACE_TICKS，再试 LEAD_STEPS 的偏移），加偏差 (nx, nz)；
     * 再它此刻的脚格；再我和它之间的线上。要空、脚下有地（打对手脚下就是点它脚下方块的顶面）、看得到点击面
     */
    int[] find(Snapshot s, Snapshot.EnemyView f, HabitView h, double nx, double nz) {
        Vec3 v = f.lead();
        int y = (int) Math.floor(f.pos.y() + 0.01);
        if (v.horizontalLength() >= MOVING) {
            ProfParams p = row(h);
            double lead = f.viewDelay + (p == null ? 0 : p.need("react")) + PLACE_TICKS;
            for (int d : LEAD_STEPS) {
                double k = lead + d;
                if (k < 1) continue;
                int[] cell = {(int) Math.floor(f.pos.x() + v.x() * k + nx), y, (int) Math.floor(f.pos.z() + v.z() * k + nz)};
                if (usable(s, cell)) return cell;
            }
        }
        int[] feet = {(int) Math.floor(f.pos.x() + nx), y, (int) Math.floor(f.pos.z() + nz)};
        if (usable(s, feet)) return feet;
        double dx = f.pos.x() - s.self.pos.x(), dz = f.pos.z() - s.self.pos.z(), d = Math.hypot(dx, dz);
        if (d < 1e-6) return null;
        for (double r : LINE) {
            if (r >= d) continue;
            int[] cell = {(int) Math.floor(s.self.pos.x() + dx / d * r), (int) Math.floor(s.self.pos.y() + 0.01), (int) Math.floor(s.self.pos.z() + dz / d * r)};
            if (usable(s, cell)) return cell;
        }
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
        // 缓存的格这几 tick 里可能已经有网（刚放下、对手刚被网住）：开始时重找
        // 预判偏差每次开始抽一次（档表 noise；档 3 为 0，不抽）
        pickedAt = Long.MIN_VALUE / 2;
        ProfParams row = row(c.habit);
        double sd = row == null ? 0 : row.need("noise");
        double nx = sd > 0 ? c.rng.nextGaussian() * sd : 0, nz = sd > 0 ? c.rng.nextGaussian() * sd : 0;
        int[] cell = f == null || f.webFeet || f.webHead ? null : find(s, f, c.habit, nx, nz);
        placer.reset();
        enclosing = false;
        if (cell != null) {
            ProfParams p = row(c.habit);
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
