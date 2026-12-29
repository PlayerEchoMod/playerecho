package io.github.noncontextual.playerecho.brain.skill.sustain;

import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.brain.control.BucketUse;
import io.github.noncontextual.playerecho.brain.control.BucketReturn;
import io.github.noncontextual.playerecho.brain.skill.style.BodyPlay;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import java.util.function.BooleanSupplier;

import static io.github.noncontextual.playerecho.brain.data.JsonReq.integer;
import static io.github.noncontextual.playerecho.brain.data.JsonReq.num;

/**
 * 着火时往脚下倒水灭火，灭了把水收回（SITUATIONS S20；触发条件与节奏参考 VexBot FireEscapeController，水是真右键倒的）。
 * 值不值得倒：不倒还要掉的血，比站住倒水、收水的代价（NeedValue.price）多才倒。被网困住、岩浆里还有珍珠可扔时归 WebEscape。
 * 收：BucketReturn 里记着的每一桶都从这里收，不分是谁倒的
 */
public final class Douse implements Skill {
    public record Params(int spend, double minPitch, int aimPatience, int pickupPatience, int clickGap, int retryTicks) {
        /** skills/douse.json */
        public static Params of(JsonObject o) {
            return new Params(integer(o, "spend"), num(o, "minPitch"),
                    integer(o, "aimPatience"), integer(o, "pickupPatience"), integer(o, "clickGap"), integer(o, "retryTicks"));
        }
    }

    private enum Phase { IDLE, POUR, COLLECT }

    private final BooleanSupplier handsFree;
    private final Params p;
    private final BucketReturn pickup;
    private double plannedGain;
    private Phase phase = Phase.IDLE;
    private long since, lastClick = Long.MIN_VALUE / 2, next = Long.MIN_VALUE / 2;
    private int buckets, previous = -1;

    public Douse(BooleanSupplier handsFree, Params p, BucketReturn pickup) {
        this.pickup = pickup;
        this.handsFree = handsFree;
        this.p = p;
    }

    @Override
    public String id() { return "douse"; }

    @Override
    public SkillRun start(SkillContext c) { throw new UnsupportedOperationException("mounted"); }

    @Override
    public boolean ready(SkillContext c) { return busy() || previous >= 0 || collects(c.snap) || wanted(c.snap); }

    /** 倒的时候打算好的那次照收；以前没收成的，桶值得低头站这几 tick 才收 */
    private boolean collects(Snapshot s) {
        var f = pickup.ready(s);
        return f != null && (pickup.outstanding(s)
                || ItemValue.marginal(f.bucket, s.inv.count(f.bucket)) + Contact.self(s).spill(f) > NeedValue.price(s, 2 * p.clickGap));
    }

    /** 正在倒水或收自己刚倒的水（占手、腿、视角） */
    public boolean busy() { return phase != Phase.IDLE; }

    @Override
    public void registerActions(SkillContext c) {
        BodyPlay.add(c, this, (ctx, mine, his) -> !busy() && possible(ctx.snap) ? Math.max(0, gain(ctx.snap, p, mine.contact())) : 0);
    }

    /** 不管这把火还要掉的血，减去倒水、收水站住的代价；≤ 0 不倒 */
    static double gain(Snapshot s, Params p) {
        return gain(s, p, Contact.self(s));
    }

    private static double gain(Snapshot s, Params p, Contact mine) {
        int h = Contact.burning(s);
        double wet = p.spend / 2.0;
        return mine.trappedIn(s, h, Contact.out(s), h) - mine.trappedIn(s, h, wet, wet) - NeedValue.price(s, p.spend);
    }

    private boolean wanted(Snapshot s) {
        return possible(s) && gain(s, p) > 0;
    }

    private static boolean possible(Snapshot s) {
        var b = s.buff;
        return (b.onFire || b.inLava) && !(b.nether && Fluid.WATER.evaporates) && !s.web.trapped && s.self.onGround && !s.self.inWater && !s.self.gliding
                && !s.self.usingItem && s.inv.slotOf(ItemIds.WATER_BUCKET) >= 0 && s.inv.slotLock == 0 && !s.descend.screenOpen;
    }

    @Override
    public Status tick(SkillRun run, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        long now = s.tick;
        pickup.outstanding(s);
        if (phase == Phase.IDLE) {
            if (!handsFree.getAsBoolean()) {
                previous = -1;
                return Status.RUNNING;
            }
            if (now < next || !wanted(s)) {
                if (collects(s)) {
                    if (previous < 0) previous = s.inv.selected;
                    if (pickup.tick(s, run, out)) return Status.RUNNING;
                }
                putBack(run, out);
                return Status.RUNNING;
            }
            plannedGain = gain(s, p);
            buckets = s.inv.count(ItemIds.WATER_BUCKET);
            if (previous < 0) previous = s.inv.selected;
            enter(Phase.POUR, now);
        }
        // 打断表挂起（回血、逃生、下高处、后撤）：当场放手，水还记在 pickup 里
        if (!handsFree.getAsBoolean()) {
            phase = Phase.IDLE;
            next = now + p.retryTicks;
            return Status.RUNNING;
        }
        boolean burning = s.buff.onFire || s.buff.inLava;
        int left = s.inv.count(ItemIds.WATER_BUCKET);
        if (phase == Phase.POUR) {
            if (left < buckets) enter(Phase.COLLECT, now);
            else if (!burning || now - since > p.aimPatience) return done(run, s, out);
        }
        if (phase == Phase.COLLECT) {
            if (pickup.tick(s, run, out)) return Status.RUNNING;
            if (!pickup.outstanding(s) || s.inv.slotOf(ItemIds.BUCKET) < 0) return done(run, s, out);
        }
        Intent it;
        if (phase == Phase.POUR) {
            Vec3 feet = s.self.pos, cell = WaterFlow.cell(feet);
            boolean aimed = s.self.pitch > p.minPitch && BucketUse.aligned(s, cell);
            boolean click = aimed && s.self.onGround && BucketUse.held(s, ItemIds.WATER_BUCKET) && now - lastClick >= p.clickGap;
            if (click) {
                lastClick = now;
                double gain = plannedGain;
                pickup.watch(s, Fluid.WATER, cell, p.clickGap, () -> "douse gain=" + gain);
            }
            it = BucketUse.pour(run, feet, click);
        } else {
            it = Intent.of(run).put(Channel.HOTBAR, ItemIds.BUCKET).put(Channel.MOUSE_R, Button.RELEASE);
        }
        it.put(Channel.MOVE_PLANAR, Move.NONE).put(Channel.SPRINT, false);
        out.submit(it);
        return Status.RUNNING;
    }

    private void enter(Phase to, long now) {
        phase = to;
        since = now;
    }

    private Status done(SkillRun run, Snapshot s, IntentSink out) {
        phase = Phase.IDLE;
        next = s.tick + p.retryTicks;
        putBack(run, out);
        return Status.RUNNING;
    }

    private void putBack(SkillRun run, IntentSink out) {
        if (previous >= 0 && previous < 9) out.submit(Intent.of(run).put(Channel.HOTBAR, new HotbarSlot(previous)).put(Channel.MOUSE_R, Button.RELEASE));
        previous = -1;
    }
}
