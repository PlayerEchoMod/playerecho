package io.github.noncontextual.playerecho.brain.skill.web;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.BurstThreat;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.ItemValue;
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

/**
 * 交战里的放网（design/web_play.md §5 W-A hit-web）：自己一刀打中目标、看见它被击退腾空飞开，按看到的那一帧的位置与速度推它落在哪一格
 * （WebPredict，原版空中运动），朝那一格走、准星对到那一格脚下方块的顶面、右键放网（WebPlacer）；它落地后改成网它此刻脚下那一格。
 * 放下之后打法照常接上：目标在网里时偏好表的 targetWebbed 一行不选疾跑击退（击退在网里被吃掉，design §1），选跳劈 / 平砍。
 * <ul>
 * <li>只在需要 = 交战时做；自己没被网住、在地上、没在用物品；目标看得见、还没在网里；身上有网、许放方块；档 ≥ 2（tier.webPlace）。</li>
 * <li>每一刀只判一次：每兵习惯 webPlay.use × webPlay.hit 的概率（≥ 1 不抽签），放过一张后 webPlay.cooldown tick 内不再放（VexBot 成功后 140–220）。</li>
 * <li>档：react = 看见击退之后多等几 tick 才开始（判断反应），noise = 落点估计的误差（格，每次一份 N(0, sd)），aimPatience = 多久没点出去算失败。</li>
 * </ul>
 * 反射挂载（REFLEX 角色、ESCAPE band：压过打法的视角 / 快捷栏 / 右键，让给保命层的举盾与防爆）。自己一条随机流（webPlay），只在要判的那一刀抽
 */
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

        /** 一刀符合条件、抽签的结果 */
        default void rolled(long tick, boolean go) {}

        Listener NONE = new Listener() {};
    }

    private java.util.function.BooleanSupplier occupied = () -> false;

    public void occupied(java.util.function.BooleanSupplier occupied) {
        this.occupied = occupied;
    }

    private boolean yieldHands(Snapshot s) {
        return s.need != Need.FIGHT || s.web.trapped || s.self.usingItem || occupied.getAsBoolean();
    }

    private final PlaceProbe probe;
    private final Supplier<BlockGrid> grid;
    private final TierTable tiers;
    private Listener listener;
    private final WebPlacer placer = new WebPlacer();

    private long hitAt = Long.MIN_VALUE / 2, judged = Long.MIN_VALUE / 2, nextAt = Long.MIN_VALUE / 2, pendingAt = Long.MAX_VALUE;
    private long tacticalAt = Long.MIN_VALUE / 2, doubleNextAt = Long.MIN_VALUE / 2, drainNextAt = Long.MIN_VALUE / 2;
    private int hitId = -1, targetId = -1, burstPlaced = 0;
    private Vec3 drainTarget;
    private long drainAt = Long.MIN_VALUE / 2;
    private double noiseX, noiseZ;
    private String use;
    /** 诊断计数：看到的击退刀数、抽中、开始、放下、抽水反制 */
    public int knocks, rolled, started, placed, drained;

    /** 截停冲锋 / 追击封路 / 双层叠网 / 连续铺网（spam） / 抽水反制（WebDrain）参数 */
    static final double MIN_TACTICAL_SPEED = 0.16;
    static final double INTERCEPT_MIN = 2.6, INTERCEPT_MAX = 5.0;
    static final double CHASE_MIN = 2.8, CHASE_MAX = 5.2;
    static final double DOUBLE_MAX = 4.4, SPAM_MIN = 1.8, SPAM_MAX = 4.6;
    static final double SELF_CLEARANCE = 1.15;
    static final int TACTICAL_CHECK_GAP = 8, DOUBLE_COOLDOWN = 40, SPAM_GAP = 14, MAX_SPAM_BURST = 3, DRAIN_COOLDOWN = 12, FAIL_COOLDOWN = 24;

    public WebPlay(PlaceProbe probe, Supplier<BlockGrid> grid, TierTable tiers, Listener listener) {
        this.probe = probe;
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
        drainTarget = null;
        judged = hitAt;
        if (placer.busy()) {
            listener.ended(s.tick, use, placer.placed(), "interrupted", placer.x(), placer.y(), placer.z());
            placer.reset();
            use = null;
        }
    }

    @Override
    public void suspend(SkillRun run, SkillContext c) {
        if (placer.busy() && placer.placed()) end(c.snap, c);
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
        if (drainTarget != null) {
            if (now - drainAt > 4 || !WebPlacer.canDrain(s) || s.web.trapped || t == null || (!t.webFeet && !t.webHead)) {
                if (now - drainAt > 4) drainNextAt = now + DRAIN_COOLDOWN;
                drainTarget = null;
            } else {
                boolean fired = WebPlacer.drain(s, run, drainTarget, now > drainAt, out);
                if (fired) {
                    drained++;
                    drainNextAt = now + DRAIN_COOLDOWN;
                    drainTarget = null;
                }
                return Status.RUNNING;
            }
        }
        if (placer.busy()) {
            if (placer.aiming() && ("hit".equals(use) || "intercept".equals(use) || "chase".equals(use))) follow(s, t, c);
            advance(s, run, c, out);
            return Status.RUNNING;
        }
        HabitView h = c.habit;
        if (pendingAt != Long.MAX_VALUE) {
            if (now >= pendingAt) {
                pendingAt = Long.MAX_VALUE;
                begin(s, t, c);
                advance(s, run, c, out);
            }
            return Status.RUNNING;
        }
        if (judged == hitAt || now - hitAt > HIT_WINDOW || !knocked(s, t)) {
            tactical(s, t, run, c, out, now);
            return Status.RUNNING;
        }
        knocks++;
        judged = hitAt;
        ProfParams p = params(h);
        if (!can(h, "hit") || !ok(s, c, now)) return Status.RUNNING;
        double chance = Math.max(0, h == null ? 1 : h.num("webPlay.use", 1) * h.required("webPlay.hit") * p.need("use"));
        if (chance > 0 && chance < 1) {
            double burst = BurstThreat.level(s);
            double mod = 1.0 + 0.35 * burst;
            int webs = s.inv.count(ItemIds.COBWEB);
            if (webs >= 16) mod *= 1.15;
            else if (webs > 0 && webs <= 2 && burst < 0.5) mod *= Math.max(0.65, 1.0 - 0.08 * ItemValue.consumeCost(ItemIds.COBWEB, webs));
            chance = Math.min(1.0, chance * mod);
        }
        boolean go = chance >= 1 || chance > 0 && c.rng.nextDouble() < chance;
        listener.rolled(now, go);
        if (!go) return Status.RUNNING;
        rolled++;
        double sd = p.need("noise");
        noiseX = sd > 0 ? c.rng.nextGaussian() * sd : 0;
        noiseZ = sd > 0 ? c.rng.nextGaussian() * sd : 0;
        targetId = t.id;
        use = "hit";
        pendingAt = now + Math.max(0, (long) Math.round(p.need("react")));
        if (pendingAt <= now) {
            pendingAt = Long.MAX_VALUE;
            begin(s, t, c);
            advance(s, run, c, out);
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

    /** 自己这边做得了：交战、没被网住、在地上、没在用物品、目标还没在网里、身上有网、许放方块、冷却过了 */
    private boolean ok(Snapshot s, SkillContext c, long now) {
        Snapshot.EnemyView t = s.target();
        return s.need == Need.FIGHT && !s.web.trapped && s.self.onGround && !s.self.usingItem && t != null && !t.webFeet && !t.webHead
                && s.inv.has(ItemIds.COBWEB) && now >= nextAt && probe.placeAllowed();
    }

    /** 禁止把网放进自己脚下或贴身 1.15 格内，防止近身搏斗反网住自己 */
    static boolean nearSelf(Snapshot s, int x, int y, int z) {
        double dx = (x + 0.5) - s.self.pos.x(), dz = (z + 0.5) - s.self.pos.z();
        return Math.hypot(dx, dz) < SELF_CLEARANCE && Math.abs(y - Math.floor(s.self.pos.y())) <= 1;
    }

    /**
     * 战术放网（双层叠头网 double / 连续铺网 spam / 截停冲锋 intercept / 追击封路 chase）：
     * 残血（≤ offhand.totemAt）不做进攻性放网，把位置让给保命/回血
     */
    private void tactical(Snapshot s, Snapshot.EnemyView t, SkillRun run, SkillContext c, IntentSink out, long now) {
        if (t == null || !t.visible) return;
        HabitView h = c.habit;
        if (!can(h, "hit")) return;
        if (s.need != Need.FIGHT || s.web.trapped || !s.self.onGround || s.self.usingItem
                || !s.inv.has(ItemIds.COBWEB) || !probe.placeAllowed()) return;
        double totemAt = h == null ? 6.0 : h.required("offhand.totemAt");
        if (s.self.hp + s.self.absorption <= totemAt) return;
        double dx = t.pos.x() - s.self.pos.x(), dz = t.pos.z() - s.self.pos.z(), d = Math.hypot(dx, dz);

        // 0. 抽水反制（WebDrain）：对手在网里倒水自救 → 拿空桶抢在网被冲掉前把水源收走
        if ((t.webFeet || t.webHead) && d <= 5.0 && now >= drainNextAt && WebPlacer.canDrain(s)) {
            Vec3 spot = probe.drainSpot(t.pos, s.self.eye);
            if (spot != null) {
                drainTarget = spot;
                drainAt = now;
                WebPlacer.drain(s, run, spot, false, out);
                return;
            }
        }

        // 1. 双层叠网（double）：对手脚已经被网住、头格还空着 → 直接补头顶那一层，彻底锁死跳跃和暴击
        if (t.webFeet && !t.webHead && d <= DOUBLE_MAX && now >= doubleNextAt) {
            int hx = (int) Math.floor(t.pos.x());
            int hy = (int) Math.floor(t.pos.y() + 0.01) + 1;
            int hz = (int) Math.floor(t.pos.z());
            if (!nearSelf(s, hx, hy, hz) && probe.cell(hx, hy, hz) == PlaceProbe.EMPTY && probe.face(hx, hy, hz, s.self.eye) != null) {
                doubleNextAt = now + DOUBLE_COOLDOWN;
                ProfParams p = params(h);
                targetId = t.id;
                use = "double";
                started++;
                placer.start(s, hx, hy, hz, false, STOP, (int) Math.round(p.need("aimPatience")), c.fails, (int) p.need("failTicks"));
                listener.started(now, use, hx, hy, hz, 0);
                advance(s, run, c, out);
                return;
            }
        }

        if (now < nextAt || t.webFeet || t.webHead) return;
        if (now - tacticalAt < TACTICAL_CHECK_GAP) return;
        if (d < 2.2 || s.self.hurtTime > 0 && d < 3.0) return;
        Vec3 v = t.lead();
        double radial = d > 1e-6 ? (v.x() * dx + v.z() * dz) / d : 0;
        String mode = null;
        int leadTicks = 0;
        double modeScale = 0;
        if (burstPlaced > 0 && d >= SPAM_MIN && d <= SPAM_MAX) {
            // 连续铺网（spam）：刚放完一张、对手脱网或挪步时立刻再补下一张连网
            mode = "spam";
            leadTicks = 2;
            modeScale = 0.85;
        } else if (d >= INTERCEPT_MIN && d <= INTERCEPT_MAX && -radial >= MIN_TACTICAL_SPEED) {
            mode = "intercept";
            leadTicks = 3;
            modeScale = 0.55;
        } else if (t.onGround && d >= CHASE_MIN && d <= CHASE_MAX && radial >= MIN_TACTICAL_SPEED) {
            mode = "chase";
            leadTicks = 4;
            modeScale = 0.65;
        }
        if (mode == null) return;
        tacticalAt = now;
        ProfParams p = params(h);
        double chance = Math.max(0, h == null ? 1 : h.required("webPlay.use") * h.required("webPlay.hit") * p.need("use")) * modeScale;
        if (chance <= 0 || (chance < 1 && c.rng.nextDouble() >= chance)) return;
        double sd = p.need("noise");
        double nx = sd > 0 ? c.rng.nextGaussian() * sd : 0;
        double nz = sd > 0 ? c.rng.nextGaussian() * sd : 0;
        int x = (int) Math.floor(t.pos.x() + v.x() * leadTicks + nx);
        int z = (int) Math.floor(t.pos.z() + v.z() * leadTicks + nz);
        int y = (int) Math.floor(t.pos.y() + 0.01);
        if (nearSelf(s, x, y, z) || probe.cell(x, y, z) != PlaceProbe.EMPTY || probe.face(x, y, z, s.self.eye) == null) return;
        targetId = t.id;
        use = mode;
        started++;
        placer.start(s, x, y, z, false, STOP, (int) Math.round(p.need("aimPatience")), c.fails, (int) p.need("failTicks"));
        listener.started(now, use, x, y, z, leadTicks);
        advance(s, run, c, out);
    }

    private void advance(Snapshot s, SkillRun run, SkillContext c, IntentSink out) {
        if (!placer.busy()) return;
        placer.tick(s, run, out, probe);
        if (!placer.busy()) end(s, c);
    }

    private void begin(Snapshot s, Snapshot.EnemyView t, SkillContext c) {
        if (t == null || t.id != targetId || !t.visible) return;
        ProfParams p = params(c.habit);
        WebPredict.Landing l = WebPredict.land(t.pos, t.lead(), t.onGround, grid.get());
        if (l == null) {
            listener.ended(s.tick, use, false, "noLanding", 0, 0, 0);
            return;
        }
        int x = (int) Math.floor(l.feet().x() + noiseX), z = (int) Math.floor(l.feet().z() + noiseZ), y = l.y();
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
        if ("hit".equals(use) && t.onGround && !t.webFeet) {
            int x = (int) Math.floor(t.pos.x()), y = (int) Math.floor(t.pos.y() + 0.01), z = (int) Math.floor(t.pos.z());
            if (nearSelf(s, x, y, z)) return;
            ProfParams p = params(c.habit);
            placer.retarget(x, y, z, c.fails, (int) p.need("failTicks"));
        }
    }

    private void end(Snapshot s, SkillContext c) {
        boolean ok = placer.placed();
        if (ok) {
            placed++;
            HabitView h = c.habit;
            if (!"double".equals(use)) {
                int webs = s.inv.count(ItemIds.COBWEB);
                double spamP = webs >= 8 ? 0.65 : webs >= 4 ? 0.40 : 0.0;
                if (burstPlaced + 1 < MAX_SPAM_BURST && spamP > 0 && c.rng.nextDouble() < spamP) {
                    burstPlaced++;
                    nextAt = s.tick + SPAM_GAP;
                } else {
                    burstPlaced = 0;
                    nextAt = WebGap.reuseAt(s, h);
                }
            }
        } else {
            burstPlaced = 0;
            nextAt = s.tick + FAIL_COOLDOWN;
        }
        listener.ended(s.tick, use, ok, placer.why(), placer.x(), placer.y(), placer.z());
        placer.reset();
        use = null;
    }
}
