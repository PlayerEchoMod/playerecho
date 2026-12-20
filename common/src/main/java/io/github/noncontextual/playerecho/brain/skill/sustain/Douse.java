package io.github.noncontextual.playerecho.brain.skill.sustain;

import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import java.util.function.BooleanSupplier;

import static io.github.noncontextual.playerecho.brain.data.JsonReq.integer;
import static io.github.noncontextual.playerecho.brain.data.JsonReq.num;

/**
 * 着火时往脚下倒水灭火，灭了把水收回（SITUATIONS S20；触发条件与节奏参考 VexBot FireEscapeController，水是真右键倒的）。
 * 值不值得倒：不倒还要掉的血，比站住倒水、收水的代价（Fetch.standCost × 秒数）多才倒。被网困住、岩浆里还有珍珠可扔时归 WebEscape
 */
public final class Douse implements Skill {
    public record Params(int spend, double burnPerSecond, double lavaPerSecond, int lavaTicks, double minPitch, int aimPatience, int wetPatience,
                         int pickupPatience, int clickGap, int retryTicks) {
        /** skills/douse.json */
        public static Params of(JsonObject o) {
            return new Params(integer(o, "spend"), num(o, "burnPerSecond"), num(o, "lavaPerSecond"), integer(o, "lavaTicks"), num(o, "minPitch"),
                    integer(o, "aimPatience"), integer(o, "wetPatience"), integer(o, "pickupPatience"), integer(o, "clickGap"), integer(o, "retryTicks"));
        }
    }

    private enum Phase { IDLE, POUR, WET, PICKUP }

    private final BooleanSupplier handsFree;
    private final Params p;
    private Phase phase = Phase.IDLE;
    private long since, lastClick = Long.MIN_VALUE / 2, next = Long.MIN_VALUE / 2;
    private int buckets, previous;

    public Douse(BooleanSupplier handsFree, Params p) {
        this.handsFree = handsFree;
        this.p = p;
    }

    @Override
    public String id() { return "douse"; }

    @Override
    public SkillRun start(SkillContext c) { throw new UnsupportedOperationException("mounted"); }

    @Override
    public boolean ready(SkillContext c) { return busy() || wanted(c.snap); }

    /** 正在倒水或收水（占手、腿、视角；宿主据此算收水的准星） */
    public boolean busy() { return phase != Phase.IDLE; }

    /** 不管这把火还要掉的血，减去倒水、收水站住的代价；≤ 0 不倒 */
    static double gain(Snapshot s, Params p) {
        var b = s.buff;
        double loss = b.inLava ? p.lavaPerSecond * p.lavaTicks / 20 : p.burnPerSecond * Math.max(0, b.fireTicks - p.spend / 2.0) / 20;
        return loss - Fetch.standCost(s) * p.spend / 20;
    }

    private boolean wanted(Snapshot s) {
        var b = s.buff;
        return (b.onFire || b.inLava) && b.fireResTicks <= 0 && !b.nether && !s.web.trapped && s.self.onGround && !s.self.inWater && !s.self.gliding
                && !s.self.usingItem && s.inv.slotOf(ItemIds.WATER_BUCKET) >= 0 && s.inv.slotLock == 0 && !s.descend.screenOpen && gain(s, p) > 0;
    }

    @Override
    public Status tick(SkillRun run, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        long now = s.tick;
        if (phase == Phase.IDLE) {
            if (now < next || !wanted(s) || !handsFree.getAsBoolean()) return Status.RUNNING;
            buckets = s.inv.count(ItemIds.WATER_BUCKET);
            previous = s.inv.selected;
            enter(Phase.POUR, now);
        }
        // 打断表挂起（回血、逃生、下高处、后撤）：当场放手，没收回的水留在原地
        if (!handsFree.getAsBoolean()) {
            phase = Phase.IDLE;
            next = now + p.retryTicks;
            return Status.RUNNING;
        }
        boolean burning = s.buff.onFire || s.buff.inLava;
        int left = s.inv.count(ItemIds.WATER_BUCKET);
        if (phase == Phase.POUR) {
            if (left < buckets) enter(Phase.WET, now);
            else if (!burning || now - since > p.aimPatience) return done(run, s, out);
        }
        if (phase == Phase.WET && (!burning || now - since > p.wetPatience)) enter(Phase.PICKUP, now);
        if (phase == Phase.PICKUP && (left >= buckets || now - since > p.pickupPatience
                || now - since > 2 && (s.web.source == null || s.inv.slotOf(ItemIds.BUCKET) < 0))) return done(run, s, out);
        Vec3 at = phase == Phase.PICKUP && s.web.source != null ? s.web.source.add(new Vec3(0.5, 0.5, 0.5))
                : new Vec3(Math.floor(s.self.pos.x()) + 0.5, Math.floor(s.self.pos.y()) - 0.5, Math.floor(s.self.pos.z()) + 0.5);
        String item = phase == Phase.POUR ? ItemIds.WATER_BUCKET : ItemIds.BUCKET;
        boolean held = s.inv.selected >= 0 && s.inv.selected < 9 && item.equals(s.inv.hotbarItems[s.inv.selected]);
        boolean click = held && now - lastClick >= p.clickGap
                && (phase == Phase.POUR ? s.self.pitch > p.minPitch && s.self.onGround : phase == Phase.PICKUP && s.web.drainAimed);
        if (click) lastClick = now;
        Intent it = Intent.of(run).put(Channel.MOVE_PLANAR, Move.NONE).put(Channel.SPRINT, false)
                .put(Channel.LOOK, Aim.steady(at)).put(Channel.MOUSE_L, Button.RELEASE).put(Channel.MOUSE_R, click ? Button.CLICK : Button.RELEASE);
        if (s.inv.slotOf(item) >= 0) it.put(Channel.HOTBAR, item);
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
        if (previous >= 0 && previous < 9) out.submit(Intent.of(run).put(Channel.HOTBAR, new HotbarSlot(previous)).put(Channel.MOUSE_R, Button.RELEASE));
        return Status.RUNNING;
    }
}
