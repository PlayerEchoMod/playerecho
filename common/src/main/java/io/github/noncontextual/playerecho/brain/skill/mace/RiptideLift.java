package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;

import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.core.ItemValue;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.Proficiency;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import java.util.function.BiPredicate;

public final class RiptideLift {
    static final String ID = "riptideMace";

    enum Result { RUNNING, AIRBORNE, FAILED }

    private long next, beganAt, releasedAt, armedAt, seenAt, pourAt, collectFrom, collectBy;
    private int target, chargeTicks, bucketsLeft;
    private ProfParams params;
    private Fetch fetch, bucketFetch;
    private Intent releaseRequest;
    /** 目标最后看见的位置与速度（A0：短暂看不见时按记得的继续，同 MaceKit.RECALL_TICKS） */
    private Vec3 seenPos, seenVel;
    /** 自己倒水的那格（脚下；水桶自湿，riptide_1207 §7），收回之前非 null */
    private Vec3 pourCell;
    /** 给 [lift] 诊断的事件（MaceAir 读后清） */
    private String note;
    private double timing;
    private String why = "";
    private BiPredicate<Vec3, Vec3> clear = (a, b) -> true;

    private java.util.function.BooleanSupplier admission;
    private long order = Long.MIN_VALUE;
    private boolean travelling, finished;

    RiptideLift() {}

    public RiptideLift(java.util.function.BooleanSupplier admission, BiPredicate<Vec3, Vec3> clear) {
        this.admission = admission;
        this.clear = clear;
    }

    public boolean travel(long until, SkillRun run, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        if (order != until) {
            order = until;
            travelling = finished = false;
            pourCell = null;
        }
        if (finished) return false;
        if (!travelling) {
            Vec3 dest = s.command.anchor();
            if (!s.self.onGround || s.self.usingItem || !ready(c) || fatal(s, dest, true)) return false;
            if (travelSaving(c, dest) <= 0) return false;
            start(c, -1, dest, new Vec3(0, 0, 0));
            travelling = true;
        }
        Result result = tick(run, c, out);
        finished = result != Result.RUNNING;
        return !finished || result == Result.FAILED && ItemIds.TRIDENT.equals(s.self.activeItem);
    }

    private static double travelSaving(SkillContext c, Vec3 dest) {
        Snapshot s = c.snap;
        double dist = Vec3.horizontalDistance(s.self.pos, dest);
        double speed = s.mace.riptideStrength;
        double pitch = Math.toRadians(-travelPitch(s, dist));
        int flight = Ballistics.ticksToLand(Ballistics.RIPTIDE_GROUND_LIFT + Math.max(0, s.self.pos.y() - dest.y()), speed * Math.sin(pitch));
        double advance = speed * Math.cos(pitch) * Ballistics.airDrift(flight);
        double saved = (dist - Math.abs(dist - advance)) * Primitives.SPRINT;
        double wet = s.mace.riptideWet ? 1 : params(c.habit).need("bucketWet");
        double bucket = wet > 0 ? -Math.log(wet) * Primitives.RIPTIDE_POUR : Double.POSITIVE_INFINITY;
        return saved - flight - exposure(s) - bucket;
    }

    void clear(BiPredicate<Vec3, Vec3> check) {
        clear = check;
    }

    /** 倒水后等身上湿的 tick；落地收水耐心（先保湿蓄力激流，落地后再由 collect() 兜底收水） */
    static final int POUR_GRACE = 3, COLLECT_PATIENCE = 12;
    /** 收水（riptide_1207 §7）：够得着的距离；走回去的速度（格 / tick，走路）；收回一桶的值（与 Fetch.standCost × 秒数比，AI 助手定：这桶水是下一次自湿的本钱，且水不能留在场上） */
    static final double COLLECT_REACH = 4.5, WALK_SPEED = 0.216;

    /** 激流这一招身上的条件：戟（任何一格，背包的先取）、湿或能用水桶把自己弄湿、头顶净空、不在滑翔 / 载具 / 缓降 */
    static boolean stocked(Snapshot s) {
        return !s.mace.spinOwned && s.mace.riptideSlot >= 0 && (s.mace.riptideWet || wettable(s)) && s.mace.headroom > Ballistics.SMASH_MIN_FALL
                && !s.self.gliding && !s.self.vehicle && !s.self.slowFalling;
    }

    /** 水桶自湿（riptide_1207 §7）：干着、站在地上、身上有水桶（倒在脚下那格） */
    static boolean wettable(Snapshot s) {
        return !s.mace.riptideWet && s.self.onGround && !s.self.inWater && s.inv.where(ItemIds.WATER_BUCKET).has();
    }

    boolean ready(SkillContext c) {
        return c.snap.tick >= next && stocked(c.snap) && Proficiency.optionTier(c.habit, ID) > 0;
    }

    static double preference(HabitView h) {
        double bias = h.num("mace.riptideBias", Double.NaN);
        return params(h).need("weight") * (Double.isNaN(bias) ? 1 : Math.max(0.1, bias));
    }

    static Range range(Snapshot s) {
        return new Range(0, s.mace.riptideStrength / (1 - Ballistics.AIR_DRAG));
    }

    /** 选招时的适合度（效用项全在这里；蓄力中不再重判，A0）。干着要先倒水时乘本档的 bucketWet（档 3 会、档 2 偶尔、档 1 不会） */
    static double suitability(SkillContext c) {
        Snapshot s = c.snap;
        Snapshot.EnemyView t = c.target();
        if (t == null || !t.visible) return 0;
        double dist = Vec3.horizontalDistance(s.self.pos, t.pos);
        double max = range(s).hi();
        double rise = Ballistics.RIPTIDE_GROUND_LIFT + Ballistics.rise(s.mace.riptideStrength * vertical(dist, max));
        if (rise + s.self.pos.y() - t.pos.y() <= Ballistics.SMASH_MIN_FALL) return 0;
        if (fatal(s, t.pos)) return 0;
        ProfParams p = params(c.habit);
        // 斜向上激流自带高速水平突进：对移动目标的惩罚折半，并用平滑平方根距离衰减避免中远距追击过早归零
        double stationary = 1 / (1 + t.estVel.horizontalLength() * p.need("motionCost") * 0.5);
        double distFactor = Math.sqrt(Math.max(0, 1 - dist / max));
        double wet = s.mace.riptideWet ? 1 : p.need("bucketWet");
        return wet * stationary * distFactor * (t.inReach ? p.need("inReachFactor") : 1);
    }

    /** 落地会摔死（没有副手图腾）：选招与蓄力中共用这一处（C4） */
    static boolean fatal(Snapshot s, Vec3 at) {
        return fatal(s, at, false);
    }

    private static double travelPitch(Snapshot s, double dist) {
        double speed = s.mace.riptideStrength;
        return -Math.toDegrees(0.5 * Math.asin(Math.min(0.8, Ballistics.GLIDE_GRAVITY * dist / (speed * speed))));
    }

    private static boolean fatal(Snapshot s, Vec3 at, boolean travel) {
        double dist = Vec3.horizontalDistance(s.self.pos, at);
        double up = travel ? Math.sin(Math.toRadians(-travelPitch(s, dist))) : vertical(dist, range(s).hi());
        double rise = Ballistics.RIPTIDE_GROUND_LIFT + Ballistics.rise(s.mace.riptideStrength * up);
        double possibleFall = rise + Math.max(0, s.self.pos.y() - at.y());
        return Ballistics.protectedFallDamage(possibleFall, s.mace.protection) >= s.self.hp + s.self.absorption && !ItemIds.TOTEM.equals(s.inv.offhand);
    }

    /** 副手激流三叉戟 + 主手重锤：重锤无右键动作，原版右键直接触发副手激流蓄力且起飞后主手已在重锤格 */
    static boolean directOffhand(Snapshot s) {
        return s.mace.riptideSlot == Fetch.OFFHAND && s.mace.mace >= 0;
    }

    /** 开场到离地还要站多少 tick（A1 OpenRisk 的窗口）：实测中位 + 现场要做的倒水、取物（按快照现算） */
    static int exposure(Snapshot s) {
        int t = io.github.noncontextual.playerecho.brain.control.route.Primitives.RIPTIDE_LIFT_EXPOSE;
        if (!s.mace.riptideWet) t += io.github.noncontextual.playerecho.brain.control.route.Primitives.RIPTIDE_POUR;
        if (s.mace.riptideSlot >= 9 && !directOffhand(s)) t += 1;
        if (!s.mace.riptideWet && s.inv.where(ItemIds.WATER_BUCKET).pack()) t += 1;
        return t;
    }

    private static ProfParams params(HabitView h) {
        return ContentRegistry.get().skill(ID).tier(Integer.toString(Math.max(1, Proficiency.optionTier(h, ID))));
    }

    static double vertical(double dist, double max) {
        double fraction = Math.min(1, dist / max);
        return Math.sqrt(1 - fraction * fraction);
    }

    void start(SkillContext c) {
        start(c, c.target().id, c.target().pos, c.target().estVel);
    }

    private void start(SkillContext c, int id, Vec3 pos, Vec3 velocity) {
        params = params(c.habit);
        if (timing == 0) timing = params.dist("timing").sample(c.rng);
        beganAt = c.snap.tick;
        releasedAt = Long.MIN_VALUE;
        releaseRequest = null;
        armedAt = pourAt = Long.MIN_VALUE;
        target = id;
        seenPos = pos;
        seenVel = velocity;
        seenAt = beganAt;
        chargeTicks = Ballistics.TRIDENT_MIN_USE + (int) Math.round(timing * params.dist("chargeExtra").sample(c.rng));
        next = beganAt + Math.round(timing * params.dist("cooldown").sample(c.rng));
        fetch = bucketFetch = null;
        why = "";
    }

    /** 最近一次 FAILED 的原因（只给 [lift] 诊断读，DebugCat.LIFT；riptide_1207 §1.3） */
    String why() {
        return why;
    }

    /** 放手那一 tick（没放为 Long.MIN_VALUE；[lift] 诊断） */
    long releasedAt() {
        return releasedAt;
    }

    /** 诊断事件（倒水、收水），读后清 */
    String takeNote() {
        String n = note;
        note = null;
        return n;
    }

    boolean interruptible() {
        return releasedAt == Long.MIN_VALUE;
    }

    /**
     * 对准容差（riptide_1207 A0，物理量）：落点允许误差 = 整段飞行里空中 WASD 能修回的横移（Ballistics.airSteer），除以预计水平飞行距离。
     * 飞行 tick = 按这个俯仰起飞升到顶 + 从顶落回目标高度
     */
    static double tolerance(Snapshot s, double pitch, double dist, double dy) {
        double vy = s.mace.riptideStrength * Math.sin(Math.toRadians(-pitch)), h = Ballistics.RIPTIDE_GROUND_LIFT;
        int up = 0;
        for (; vy > 0 && up < 200; vy = Ballistics.nextFallVy(vy), up++) h += vy;
        int down = Ballistics.ticksToLand(h + dy, 0);
        double steer = Ballistics.airSteer(up + Math.min(down, 200), false);
        return Math.toDegrees(Math.atan2(steer, Math.max(1, dist)));
    }

    private void cancelCharge(SkillRun run, Snapshot s, IntentSink out) {
        int slot = s.mace.mace >= 0 ? s.mace.mace : travelling ? s.mace.sword : -1;
        if (slot >= 0 && slot < 9)
            out.submit(UseAtom.release(run).select(slot));
    }

    Result tick(SkillRun run, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        if (releasedAt != Long.MIN_VALUE) {
            if (s.tick <= releasedAt) return Result.RUNNING;
            if (releaseRequest != null && releaseRequest.deniedUse()) {
                why = "denied";
                if (ItemIds.TRIDENT.equals(s.self.activeItem)) cancelCharge(run, s, out);
                return Result.FAILED;
            }
            releaseRequest = null;
            if (!s.self.onGround && s.self.vel.y() > 0) return Result.AIRBORNE;
            if (!s.self.usingItem || s.tick - releasedAt > params.need("releaseGrace")) {
                why = "grace";
                return Result.FAILED;
            }
            return Result.RUNNING;
        }
        var t = travelling ? null : c.target();
        if (t != null && t.id == target && t.visible) {
            seenPos = t.pos;
            seenVel = t.estVel;
            seenAt = s.tick;
        }
        boolean recall = travelling || s.tick - seenAt <= MaceKit.RECALL_TICKS;
        boolean waitingWet = pourAt != Long.MIN_VALUE && s.tick - pourAt <= POUR_GRACE;
        int slot = s.mace.riptideSlot;
        // 蓄力中只退「做不到 / 会死」（A0）：戟 / 湿 / 净空、换了目标或看不见超过记忆、上了手之后超时、落地会摔死
        String fail = !stocked(s) && !waitingWet ? (s.mace.riptideWet || pourAt == Long.MIN_VALUE ? "stock" : "dry")
                : t != null && t.id != target ? "target"
                : travelling && s.tick - beganAt > params.need("timeout") ? "timeout.travel"
                : !recall ? "invisible"
                : armedAt != Long.MIN_VALUE && s.tick - armedAt > params.need("timeout") ? (s.self.useTicks >= chargeTicks ? "timeout.align" : "timeout.charge")
                : fatal(s, seenPos, travelling) ? "unsuit.fall" : null;
        if (fail != null) {
            why = fail;
            if (ItemIds.TRIDENT.equals(s.self.activeItem)) cancelCharge(run, s, out);
            return Result.FAILED;
        }
        if (!s.mace.riptideWet) return pour(run, c, out, waitingWet);
        boolean offhandUse = directOffhand(s);
        if (slot >= 9 && !offhandUse) {
            if (fetch == null) fetch = Fetch.toHotbar(s, slot, ID, c.habit, null);
            if (fetch == null || fetch.finished()) {
                why = fetch == null ? "fetch.none" : "fetch." + fetch.result();
                return Result.FAILED;
            }
            out.submit(fetch.intent(run));
            return Result.RUNNING;
        }
        int holdSlot = offhandUse ? s.mace.mace : slot;
        if (armedAt == Long.MIN_VALUE) armedAt = s.tick;
        // 瞄松手那一刻目标的位置（A0）：记得的位置 + 速度 × 剩下的蓄力 tick
        int left = ItemUse.remaining(s, holdSlot, ItemIds.TRIDENT, chargeTicks);
        Vec3 at = seenPos.add(seenVel.scale(left));
        double dist = Vec3.horizontalDistance(s.self.pos, at);
        double pitch = travelling ? travelPitch(s, dist) : -Math.toDegrees(Math.asin(vertical(dist, range(s).hi())));
        double yaw = Ballistics.yawTo(at.x() - s.self.pos.x(), at.z() - s.self.pos.z());
        double tolerance = tolerance(s, pitch, dist, s.self.pos.y() - at.y());
        var direction = Ballistics.direction(yaw, pitch);
        var aim = new Aim(s.self.eye.add(direction.scale(Ballistics.REACH)), tolerance, true);
        boolean aligned = Math.abs(Angles.wrap(s.self.yaw - yaw)) < tolerance && Math.abs(Angles.wrap(s.self.pitch - pitch)) < tolerance;
        boolean release = aligned && left == 0;
        if (release && travelling && !admission.getAsBoolean()) release = false;
        if (release && !clear.test(s.self.eye, s.self.eye.add(direction.scale(2 * s.mace.riptideStrength)))) {
            cancelCharge(run, s, out);
            why = "blocked";
            return Result.FAILED;
        }
        var input = Intent.of(run).put(Channel.MOVE_PLANAR, Move.NONE).put(Channel.SPRINT, false)
                .put(Channel.LOOK, aim).select(holdSlot).put(Channel.MOUSE_L, Button.RELEASE);
        out.submit(ItemUse.releaseWhen(input, ItemIds.TRIDENT, release));
        if (release) {
            releasedAt = s.tick;
            releaseRequest = input;
        }
        return Result.RUNNING;
    }

    /** 水桶自湿的前奏：水桶在背包先取；低头看脚下那格的顶面，右键倒水；倒了之后等身上湿 */
    private Result pour(SkillRun run, SkillContext c, IntentSink out, boolean waitingWet) {
        Snapshot s = c.snap;
        if (waitingWet) {
            out.submit(UseAtom.release(run).put(Channel.MOVE_PLANAR, Move.NONE).put(Channel.SPRINT, false).put(Channel.MOUSE_L, Button.RELEASE));
            return Result.RUNNING;
        }
        var w = s.inv.where(ItemIds.WATER_BUCKET);
        if (w.pack()) {
            if (bucketFetch == null) bucketFetch = Fetch.toHotbar(s, ItemIds.WATER_BUCKET, c.habit, null);
            if (bucketFetch == null || bucketFetch.finished()) {
                why = bucketFetch == null ? "pour.fetch.none" : "pour.fetch." + bucketFetch.result();
                return Result.FAILED;
            }
            out.submit(bucketFetch.intent(run));
            return Result.RUNNING;
        }
        Vec3 feet = new Vec3(Math.floor(s.self.pos.x()) + 0.5, Math.floor(s.self.pos.y()) - 0.5, Math.floor(s.self.pos.z()) + 0.5);
        boolean held = ItemIds.WATER_BUCKET.equals(s.inv.selected >= 0 && s.inv.selected < 9 ? s.inv.hotbarItems[s.inv.selected] : null);
        boolean click = held && s.self.pitch > 75 && s.self.onGround;
        out.submit(ItemUse.tapWhen(Intent.of(run).put(Channel.MOVE_PLANAR, Move.NONE).put(Channel.SPRINT, false).put(Channel.HOTBAR, ItemIds.WATER_BUCKET)
                .put(Channel.LOOK, new Aim(feet, 10, true)).put(Channel.MOUSE_L, Button.RELEASE), click));
        if (click) {
            pourAt = s.tick;
            pourCell = new Vec3(Math.floor(s.self.pos.x()), Math.floor(s.self.pos.y()), Math.floor(s.self.pos.z()));
            bucketsLeft = s.inv.count(ItemIds.WATER_BUCKET) - 1;
            collectFrom = Long.MIN_VALUE;
            note = "rt-pour ago=" + (s.tick - beganAt);
        } else if (s.tick - beganAt > params.need("timeout")) {
            why = "pour.aim";
            return Result.FAILED;
        }
        return Result.RUNNING;
    }

    /**
     * 倒的水放完收回（riptide_1207 §7）：落地后身上有空桶，够不着就看着那格走回去，够得着就看着它右键收。走回去亏的血，
     * 比一桶水值得多才不收；落地那一 tick 起 走路 tick + COLLECT_PATIENCE 内收不上就算了。
     * 返回 true = 这一 tick 在收
     */
    boolean collect(SkillRun run, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        if (pourCell == null || !s.self.onGround || releasedAt == Long.MIN_VALUE) return false;
        Vec3 center = pourCell.add(new Vec3(0.5, 0.5, 0.5));
        double walk = Math.max(0, Vec3.horizontalDistance(s.self.eye, center) - COLLECT_REACH + 1) / WALK_SPEED;
        if (collectFrom == Long.MIN_VALUE) {
            collectFrom = s.tick;
            collectBy = s.tick + (long) Math.ceil(walk) + COLLECT_PATIENCE;
        }
        boolean reach = center.sub(s.self.eye).length() <= COLLECT_REACH;
        String end = s.inv.count(ItemIds.WATER_BUCKET) > bucketsLeft ? "collected"
                : !s.inv.where(ItemIds.BUCKET).ready() ? "noBucket"
                : !reach && io.github.noncontextual.playerecho.brain.skill.style.NeedValue.price(s, walk) > ItemValue.marginal(ItemIds.WATER_BUCKET, bucketsLeft) ? "far"
                : s.tick > collectBy ? "patience" : null;
        if (end != null) {
            note = "rt-collect " + end + " after=" + (s.tick - collectFrom);
            pourCell = null;
            return false;
        }
        double yaw = Ballistics.yawTo(center.x() - s.self.eye.x(), center.z() - s.self.eye.z());
        double pitch = Ballistics.pitchTo(center.y() - s.self.eye.y(), Vec3.horizontalDistance(s.self.eye, center));
        boolean held = ItemIds.BUCKET.equals(s.inv.selected >= 0 && s.inv.selected < 9 ? s.inv.hotbarItems[s.inv.selected] : null);
        boolean yawOk = pitch > 80 || Math.abs(Angles.wrap(s.self.yaw - yaw)) < 8;
        boolean click = held && reach && yawOk && Math.abs(s.self.pitch - pitch) < 8 && (s.tick - collectFrom) % 2 == 0;
        out.submit(ItemUse.tapWhen(Intent.of(run).put(Channel.MOVE_PLANAR, reach ? Move.NONE : new Move(1, 0)).put(Channel.SPRINT, false).put(Channel.HOTBAR, ItemIds.BUCKET)
                .put(Channel.LOOK, Aim.steady(center)).put(Channel.MOUSE_L, Button.RELEASE), click));
        return true;
    }
}
