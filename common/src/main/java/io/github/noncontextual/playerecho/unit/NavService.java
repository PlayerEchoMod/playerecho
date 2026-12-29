package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.move.Navigator;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.Prof;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.mt.ChunkView;
import io.github.noncontextual.playerecho.brain.mt.Mt;
import io.github.noncontextual.playerecho.brain.mt.MtAbort;
import io.github.noncontextual.playerecho.brain.skill.command.NavPort;
import io.github.noncontextual.playerecho.brain.skill.command.Pause;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.style.FightStyle;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;

/**
 * 指令技能的寻路服务（brain_v3_target §2.8，v3_contracts §2 WS-D）：把 X2 组件（Navigator 的行程 / 足迹 / 接力 / 脱困 / 走位，PortalFollow、EndRing）
 * 包成 NavPort，技能不碰 Navigator 内部。宿主零件是 BotUnit 的跟随零件（旧 follow() 同一份）；按键经 SoldierHost.segment 交成 owner 的意图。
 * 每兵一份（BotUnit.commands）；宿主每 tick 建完快照后 bind 一次身体、segment 与赶路收尾（行军看路）。
 * 指令技能、补给盒回程、捡东西都经它走。打法与共用接近原子经它的 FightPort 一侧走（s2_design S2b）：只经 segment 交意图，不带 travel 的行军收尾
 */
final class NavService implements NavPort, io.github.noncontextual.playerecho.brain.skill.style.FightPort {
    private final BotUnit u;
    private ServerPlayer p;
    private BiConsumer<Runnable, IntentOwner> segment;
    /** 赶路之后对 owner 这一 tick 的意图做的收尾（宿主的行军看路 / 只自卫保住赶路方向） */
    private java.util.function.Consumer<IntentOwner> finish = o -> {};
    /** 战斗接近纯走路时对寻路 LOOK 降档（挖块/放块/搭桥时 navLookFree 为假不降档） */
    private java.util.function.Consumer<IntentOwner> fightLook = o -> {};
    /** 这一 tick 登记的首领足迹（赶路时挂） */
    private io.github.noncontextual.playerecho.brain.control.nav.LeaderTrail trail;

    NavService(BotUnit u) {
        this.u = u;
    }

    void bind(ServerPlayer p, BiConsumer<Runnable, IntentOwner> segment, java.util.function.Consumer<IntentOwner> finish,
              java.util.function.Consumer<IntentOwner> fightLook) {
        this.p = p;
        this.segment = segment;
        this.finish = finish;
        this.fightLook = fightLook;
        this.trail = null;
    }

    @Override
    public void lowerShield(IntentOwner o) {
        segment.accept(() -> SoldierHands.lowerShield(p), o);
    }

    @Override
    public void footprints() {
        trail = u.buildSites.footprints(p);
    }

    @Override
    public Vec3 callout() {
        return u.calloutAnswer.calloutAt();
    }

    @Override
    public Vec3 calloutRun() {
        return u.calloutAnswer.calloutRun();
    }

    @Override
    public void run(IntentOwner o, Vec3 dest) {
        segment.accept(() -> u.calloutAnswer.runToCall(p, vec(dest)), o);
        finish.accept(o);
    }

    @Override
    public void face(IntentOwner o, Vec3 at) {
        segment.accept(() -> u.calloutAnswer.faceCallout(p, at), o);
    }

    @Override
    public boolean unstick(IntentOwner o, Vec3 toward) {
        boolean[] stuck = {false};
        segment.accept(() -> stuck[0] = u.nav().clutter.unstick(p, toward == null ? null : vec(toward)), o);
        return stuck[0];
    }

    @Override
    public boolean trapped() {
        return u.nav().clutter.trapped(p);
    }

    @Override
    public Vec3 portalGate() {
        net.minecraft.world.phys.Vec3 g = u.portalGate(p);
        return g == null ? null : new Vec3(g.x, g.y, g.z);
    }

    @Override
    public boolean insidePortal() {
        return PortalFollow.inside(p);
    }

    @Override
    public void enterPortal(IntentOwner o, Vec3 gate) {
        segment.accept(() -> u.enterPortal(p, vec(gate)), o);
        finish.accept(o);
    }

    @Override
    public void travel(IntentOwner o, Vec3 dest, boolean sprint) {
        var t = trail != null ? trail : u.buildSites.footprints(p);
        if (Navigator.trace.enabled()) u.nav().traceOwner = o instanceof io.github.noncontextual.playerecho.brain.skill.SkillRun r ? r.skill.id() : o.getClass().getName();
        segment.accept(() -> u.travel(p, vec(dest), sprint, t), o);
        finish.accept(o);
    }

    @Override
    public void walk(IntentOwner o, Vec3 dest) {
        if (Navigator.trace.enabled()) u.nav().traceOwner = o instanceof io.github.noncontextual.playerecho.brain.skill.SkillRun r ? r.skill.id() : o.getClass().getName();
        segment.accept(() -> u.navTo(p, BotUnit.goal(p, io.github.noncontextual.playerecho.brain.control.route.Goals.Source.ERRAND, vec(dest), 0, true, false), false, null, null, false), o);
    }

    @Override
    public boolean waiting() {
        int now = p.level().getServer().getTickCount();
        // 等搭上去名额和桥头排队一样算「故意等」（N4，nav_backoff.md §6）：跟随技能的推进契约照记，不让别的技能把等的兵换下去、停止请求名额。
        // 爬回去这一段故意站着（PROBE、选列、台下等 / 排队、柱上等头顶让开，各有出口）也算；寻路器别的没路原地等不算（真停滞照报 [stall]，docs/design/climb_back.md §3）
        return u.nav().queued(now) || u.nav().waiting(now) || u.nav().climbQueued(now) || u.nav().deliberateWait(now);
    }

    @Override
    public boolean pathSpent() {
        return p != null && io.github.noncontextual.playerecho.move.NavFacts.pathSpent(u.nav(), p.level().getServer().getTickCount());
    }

    @Override
    public boolean leavingPortal() {
        return p != null && u.leavingPortal(p.level().getServer().getTickCount());
    }

    @Override
    public boolean bridging() {
        return p != null && u.nav().bridging(p.level().getServer().getTickCount());
    }

    /** 上一次 ringJob 给的是首领台面的缝（LeaderDeck），不是末地门边的环格：buildTo 按它选放法 */
    private boolean deckJob;

    @Override
    public boolean ringSite(Vec3 dest) {
        return u.buildSites.ringSite(p, dest);
    }

    @Override
    public Vec3 ringEntry() {
        net.minecraft.world.phys.Vec3 at = u.buildSites.ringEntry(p);
        return at == null ? null : new Vec3(at.x, at.y, at.z);
    }

    @Override
    public void walkRingEntry(IntentOwner o, Vec3 entry) {
        segment.accept(() -> u.buildSites.ringWalk(p, vec(entry)), o);
    }

    @Override
    public Vec3 ringJob() {
        BlockPos c = u.buildSites.ringJob(p);
        deckJob = c == null;
        if (c == null) c = u.buildSites.deckJob(p);
        return c == null ? null : new Vec3(c.getX(), c.getY(), c.getZ());
    }

    @Override
    public int ringStall() {
        return u.buildSites.ringStall();
    }

    @Override
    public void ringBan(Vec3 cell) {
        u.buildSites.banBuildCell(p, block(cell), deckJob);
    }

    @Override
    public void buildTo(IntentOwner o, Vec3 cell) {
        if (deckJob) segment.accept(() -> u.buildSites.deckBuild(p, block(cell)), o);
        else segment.accept(() -> u.buildSites.ringBuild(p, block(cell)), o);
    }

    @Override
    public void pause(Pause pause, String why) {
        u.followPause(pause, why);
    }

    private static net.minecraft.world.phys.Vec3 vec(Vec3 v) {
        return new net.minecraft.world.phys.Vec3(v.x(), v.y(), v.z());
    }

    private static BlockPos block(Vec3 v) {
        return BlockPos.containing(v.x(), v.y(), v.z());
    }

    // ---- FightPort（打法 / 共用接近原子，s2_design S2b）：不带行军收尾，打法的瞄准 LOOK 不降档 ----

    private ChunkView fightChunks;
    private long fightTick;
    private FightGeometry activeFight;
    private MeleeKeys.FightMotion fightMotion;

    Runnable publishFight(ServerPlayer player, LivingEntity target, long tick, io.github.noncontextual.playerecho.brain.core.Snapshot snapshot) {
        fightTick = tick;
        fightChunks = null;
        fightMotion = null;
        if (Mt.threads == 0 || target == null || target instanceof EnderDragon) return null;
        var chunks = ChunkView.of(player.level());
        var box = player.getBoundingBox().inflate(1.0000001);
        var eye = player.getEyePosition();
        var end = target.getEyePosition();
        if (eye.distanceToSqr(end) <= 64) box = box.minmax(new AABB(eye, end).inflate(1.0E-7));
        for (int x = Mth.floor(box.minX) >> 4; x <= Mth.floor(box.maxX) >> 4; x++)
            for (int z = Mth.floor(box.minZ) >> 4; z <= Mth.floor(box.maxZ) >> 4; z++) chunks.prefetch(x, z);
        fightChunks = chunks;
        var motion = u.meleeKeys.prepareFightMotion(player, target, snapshot);
        return () -> fightMotion = motion.get();
    }

    net.minecraft.world.phys.Vec3 fightDestination() {
        return fightMotion == null ? null : fightMotion.meleePoint();
    }

    private record FightGeometry(ServerLevel level, LivingEntity target, long blocks, AABB body, boolean grounded,
                                 boolean noPhysics, net.minecraft.world.phys.Vec3 eye, net.minecraft.world.phys.Vec3 targetEye,
                                 boolean clearUnstick, Boolean clearRay, MeleeKeys.FightMotion motion, SoldierHands.FightWeapon weapon) {
        boolean valid(ServerPlayer p, LivingEntity current) {
            return Mt.blocks == blocks && WorldScope.same(p, level) && target == current && WorldScope.same(target, level)
                    && grounded == p.onGround() && noPhysics == p.noPhysics && body.equals(p.getBoundingBox())
                    && eye.equals(p.getEyePosition()) && targetEye.equals(target.getEyePosition());
        }
    }

    @Override
    public Draft draft(SkillContext context) {
        var target = u.target;
        if (fightChunks == null || fightTick != context.snap.tick || target == null || target instanceof EnderDragon
                || context.snap.target() == null || context.snap.target().id != target.getId()) return null;
        var view = fightChunks.ordinaryCollision();
        var body = p.getBoundingBox();
        boolean grounded = p.onGround(), noPhysics = p.noPhysics;
        var eye = p.getEyePosition();
        var targetEye = target.getEyePosition();
        boolean clearUnstick = false;
        Boolean ray = null;
        try {
            var overhead = p.blockPosition().atY(Mth.floor(p.getY() + 0.01) + 2);
            var eyeBlock = BlockPos.containing(eye);
            clearUnstick = (!grounded || view.getBlockState(overhead).isAir())
                    && !view.getBlockState(eyeBlock).is(Blocks.COBWEB) && !view.getBlockState(p.blockPosition()).is(Blocks.COBWEB)
                    && (noPhysics || !view.collidesWithSuffocatingBlock(p, body.deflate(1.0E-7)));
        } catch (MtAbort ignored) {
            // The original unstick still runs at its mount when this geometry is unavailable.
            clearUnstick = false;
        }
        if (context.snap.target().inReach && eye.distanceToSqr(targetEye) <= 64) {
            try {
                ray = view.clip(new ClipContext(eye, targetEye, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p))
                        .getType() == HitResult.Type.MISS;
            } catch (MtAbort ignored) {
                // Context-sensitive shapes remain in the original reach check.
                ray = null;
            }
        }
        var geometry = new FightGeometry(p.level(), target, Mt.blocks, body, grounded, noPhysics, eye, targetEye,
                clearUnstick, ray, fightMotion, SoldierHands.draftFightWeapon(context.snap, p, u.habits.profile()));
        return apply -> {
            if (!geometry.valid(p, u.target)) return false;
            activeFight = geometry;
            try {
                apply.run();
            } finally {
                activeFight = null;
            }
            return true;
        };
    }

    /** 宿主交给打法的意图 band 提档：游击后撤按键压过同 tick 的近战零件（原命令段 COMMAND band，A31） */
    private java.util.function.BiConsumer<IntentOwner, io.github.noncontextual.playerecho.brain.core.Band> raise = (o, b) -> {};

    void raise(java.util.function.BiConsumer<IntentOwner, io.github.noncontextual.playerecho.brain.core.Band> r) {
        raise = r;
    }

    @Override
    public boolean unstick(IntentOwner o) {
        if (activeFight != null && activeFight.clearUnstick && !BotInput.of(p).useHeld && u.nav().clutter.commitClearUnstick(p)) {
            if (Prof.profile) Prof.count("fight:unstickDraftCommit", 1);
            return false;
        }
        boolean[] r = {false};
        segment.accept(() -> r[0] = u.fightUnstick(p), o);
        return r[0];
    }

    @Override
    public boolean ring(IntentOwner o) {
        if (!(u.target instanceof EnderDragon) && !BotInput.of(p).useHeld) return false;
        boolean[] r = {false};
        segment.accept(() -> r[0] = u.fightRing(p), o);
        return r[0];
    }

    @Override
    public Step dragonWait(IntentOwner o, FightStyle.Motion motionKind) {
        Step[] r = {Step.NONE};
        segment.accept(() -> r[0] = u.dragonWaitStep(p, motionKind == FightStyle.Motion.MACE), o);
        return r[0];
    }

    /** Keep the same chase input and goal while a different owner has the hands and look. */
    void fightFeet(IntentOwner owner, Vec3 seen) {
        if (u.target == null) return;
        segment.accept(() -> {
            u.meleeKeys.chaseInput(p, u.target);
            u.meleeKeys.approach(p, u.target, vec(seen));
        }, owner);
    }

    @Override
    public Step melee(IntentOwner o, FightStyle.Motion motionKind, boolean skirmish, boolean wasEngaged) {
        Step[] r = {Step.NONE};
        Boolean ray = activeFight != null && activeFight.valid(p, u.target) ? activeFight.clearRay : null;
        var motion = activeFight == null || !u.meleeKeys.validFightMotion(p, u.target, activeFight.motion) ? null : activeFight.motion;
        var weapon = activeFight == null ? null : activeFight.weapon.resolve(p);
        long start = Prof.t0();
        segment.accept(() -> r[0] = u.meleeStep(p, skirmish, wasEngaged, motionKind == FightStyle.Motion.MELEE, motionKind == FightStyle.Motion.MACE, ray, motion, weapon), o);
        approachLook(o, r[0]);
        Prof.lap("fight:meleeSegment", start);
        if (Prof.profile && activeFight != null) Prof.count(motion != null ? "fight:motionCommit" : "fight:motionConflict", 1);
        return r[0];
    }

    @Override
    public Step crossbow(IntentOwner o, FightStyle.Motion motionKind, boolean wasEngaged) {
        Step[] r = {Step.NONE};
        var motion = activeFight == null || !u.meleeKeys.validFightMotion(p, u.target, activeFight.motion) ? null : activeFight.motion;
        var weapon = activeFight == null ? null : activeFight.weapon.resolve(p);
        segment.accept(() -> r[0] = u.rangedStep(p, wasEngaged, motionKind == FightStyle.Motion.MACE, motion, weapon), o);
        approachLook(o, r[0]);
        return r[0];
    }

    private void approachLook(IntentOwner owner, Step step) {
        if (step.walk() && (step.phase() == io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.APPROACH
                || step.phase() == io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.SEEK)) {
            fightLook.accept(owner);
        }
    }

    @Override
    public void retreatKeys(IntentOwner o) {
        segment.accept(() -> u.retreatStep(p), o);
        raise.accept(o, io.github.noncontextual.playerecho.brain.core.Band.COMMAND);
    }

    @Override
    public boolean working() {
        return p != null && u.buildSites.navWorking(p);
    }

    @Override
    public boolean chaseCrit() {
        return p != null && u.meleeKeys.chaseCritGate(p);
    }
}
