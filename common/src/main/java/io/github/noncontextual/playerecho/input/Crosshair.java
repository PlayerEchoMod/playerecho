package io.github.noncontextual.playerecho.input;

import io.github.noncontextual.playerecho.brain.mt.Mt;
import io.github.noncontextual.playerecho.brain.mt.MtWorld;
import io.github.noncontextual.playerecho.brain.perception.Pickables;
import io.github.noncontextual.playerecho.brain.perception.WorldTape;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragonPart;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.component.AttackRange;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Crosshair ray tests and the entity boxes used by those tests. */
public final class Crosshair {
    @FunctionalInterface
    public interface Trace {
        void check(ServerPlayer player, Vec3 eye, Vec3 end, double maxSq, double reach);
    }

    private final Predicate<ServerPlayer> interpolates;
    private final Trace trace;

    public Crosshair(Predicate<ServerPlayer> interpolates, Trace trace) {
        this.interpolates = interpolates;
        this.trace = trace;
    }

    /** 末影龙的部件 → 龙本体；别的实体原样 */
    public static Entity hitOwner(Entity e) {
        return e instanceof EnderDragonPart part ? part.parentMob : e;
    }

    /** 准星方向 range 格内第一个活体（方块挡着就停在方块前；碰撞箱按原版拾取的外扩），没有返回 null */
    public static Entity sightTarget(ServerPlayer p, double range) {
        Vec3 eye = p.getEyePosition(), look = p.getViewVector(1f);
        var block = p.pick(range, 1f, false);
        double reach = block.getType() == HitResult.Type.MISS ? range : block.getLocation().distanceTo(eye);
        Vec3 end = eye.add(look.scale(reach));
        AABB box = p.getBoundingBox().expandTowards(look.scale(reach)).inflate(1);
        var hit = ProjectileUtil.getEntityHitResult(p, eye, end, box,
                e -> !e.isSpectator() && e.isPickable() && hitOwner(e) instanceof LivingEntity, reach * reach);
        return hit == null ? null : hitOwner(hit.getEntity());
    }

    public static boolean aimsAtNothing(ServerPlayer p) {
        Vec3 eye = p.getEyePosition(), look = p.getViewVector(1f);
        double reach = p.entityInteractionRange();
        if (p.pick(p.blockInteractionRange(), 1f, false).getType() != HitResult.Type.MISS) return false;
        Vec3 end = eye.add(look.scale(reach));
        AABB box = p.getBoundingBox().expandTowards(look.scale(reach)).inflate(1);
        return ProjectileUtil.getEntityHitResult(p, eye, end, box, e -> !e.isSpectator() && e.isPickable(), reach * reach) == null;
    }

    /** snapVerify：两次准星结果相同（类型、命中实体、命中点） */
    public static boolean sameHit(HitResult a, HitResult b) {
        if (a == b) return true;
        if (a == null || b == null || a.getType() != b.getType() || !a.getLocation().equals(b.getLocation())) return false;
        if (a instanceof EntityHitResult ea && b instanceof EntityHitResult eb) return ea.getEntity() == eb.getEntity();
        if (a instanceof BlockHitResult ba && b instanceof BlockHitResult bb) return ba.getBlockPos().equals(bb.getBlockPos()) && ba.getDirection() == bb.getDirection();
        return true;
    }

    /**
     * 打得到的碰撞箱：末影龙本体 canHit = false、准星只落在部件上（AC-END-7，javap），龙按头 / 脖子 / 身体三个部件的当前碰撞箱；
     * 别的实体就是它自己（seenBox）
     */
    public java.util.List<AABB> hitBoxes(ServerPlayer p, Entity e) {
        if (e instanceof net.minecraft.world.entity.boss.enderdragon.EnderDragon dragon) {
            java.util.List<AABB> out = new java.util.ArrayList<>(3);
            for (var part : dragon.getSubEntities())
                if (part.name.equals("head") || part.name.equals("neck") || part.name.equals("body")) out.add(part.getBoundingBox());
            return out;
        }
        return java.util.List.of(seenBox(p, e));
    }

    /** 拟人统计：当前朝向的射线落在 target 的真实（服务端）碰撞箱上（不看方块、不看别的实体） */
    public static boolean aimsAtReal(ServerPlayer p, Entity target) {
        Vec3 eye = p.getEyePosition(1f);
        AABB box = target.getBoundingBox().inflate(target.getPickRadius());
        return box.contains(eye) || box.clip(eye, eye.add(p.getViewVector(1f).scale(p.entityInteractionRange()))).isPresent();
    }

    /**
     * 目标碰撞箱平移 shift 之后，当前朝向的准星还会落在它上面：照 crosshair 的判定（含瞄准余量、实体 3.0、方块在前就挡住），
     * 但不考虑别的实体挡在中间。用来在出手前确认"对手再走一 tick 也还在准星上"。
     */
    public boolean aimsAt(ServerPlayer p, Entity target, Vec3 shift) {
        Vec3 eye = p.getEyePosition(1f);
        double range = p.entityInteractionRange();
        Vec3 hit = null;
        for (AABB b : hitBoxes(p, target)) {
            AABB box = b.move(shift).inflate(target.getPickRadius());
            Vec3 h = box.contains(eye) ? eye : box.clip(eye, eye.add(p.getViewVector(1f).scale(range))).orElse(null);
            if (h != null && (hit == null || h.distanceToSqr(eye) < hit.distanceToSqr(eye))) hit = h;
        }
        if (hit == null) return false;
        HitResult block = MtWorld.raycast(p, Math.max(p.blockInteractionRange(), range), false);
        return block.getType() == HitResult.Type.MISS || block.getLocation().distanceToSqr(eye) > hit.distanceToSqr(eye);
    }

    public HitResult pick(ServerPlayer p, AttackRange range) {
        return pick(p, range, null);
    }

    HitResult pick(ServerPlayer p, AttackRange range, BlockHitResult blockDraft) {
        if (range != null) {
            HitResult hit = !interpolates.test(p) ? range.getClosesetHit(p, 1f, EntitySelector.CAN_BE_PICKED)
                    : seenRangeHit(p, range);
            if (hit instanceof BlockHitResult) hit = inRange(hit, p.getEyePosition(1f), p.blockInteractionRange());
            if (hit.getType() != HitResult.Type.MISS) return hit;
        }
        double blockRange = p.blockInteractionRange(), entityRange = p.entityInteractionRange();
        double reach = Math.max(blockRange, entityRange);
        double sq = reach * reach;
        Vec3 eye = p.getEyePosition(1f);
        HitResult block = blockDraft != null && reach == blockRange ? blockDraft : MtWorld.raycast(p, reach, false);
        if (block.getType() != HitResult.Type.MISS) {
            sq = block.getLocation().distanceToSqr(eye);
            reach = Math.sqrt(sq);
        }
        Vec3 rot = p.getViewVector(1f);
        Vec3 end = eye.add(rot.x * reach, rot.y * reach, rot.z * reach);
        AABB box = p.getBoundingBox().expandTowards(rot.scale(reach)).inflate(1.0, 1.0, 1.0);
        EntityHitResult entity = !interpolates.test(p) ? ProjectileUtil.getEntityHitResult(p, eye, end, box, EntitySelector.CAN_BE_PICKED, sq)
                : seenRaycast(p, eye, end, box.inflate(SEEN_SLACK), sq, reach);
        if (entity != null && entity.getLocation().distanceToSqr(eye) < sq) return inRange(entity, eye, entityRange);
        return inRange(block, eye, blockRange);
    }

    /** ProjectileUtil.collectPiercingCollisions 的 OUTLINE 路径，只把实体箱换成 B1 插值箱。 */
    private HitResult seenRangeHit(ServerPlayer p, AttackRange range) {
        Vec3 eye = p.getEyePosition(), look = p.getHeadLookAngle();
        Vec3 from = eye.add(look.scale(range.effectiveMinRange(p)));
        Vec3 to = eye.add(look.scale(range.effectiveMaxRange(p) + Math.max(0, p.getKnownMovement().dot(look))));
        BlockHitResult block = outline(p, eye, to);
        if (block.getType() != HitResult.Type.MISS) {
            to = block.getLocation();
            if (eye.distanceToSqr(to) < eye.distanceToSqr(from)) return block;
        }
        double margin = range.hitboxMargin();
        AABB search = AABB.ofSize(from, margin, margin, margin).expandTowards(to.subtract(from)).inflate(1.0 + SEEN_SLACK);
        EntityHitResult best = null;
        double bestSq = Double.MAX_VALUE;
        for (Entity e : Pickables.in(p.level(), p, search)) {
            AABB box = seenBox(p, e);
            Vec3 pos = box.contains(from) ? from : box.clip(from, to).orElse(null);
            if (pos == null && margin > 0) {
                Vec3 expanded = box.inflate(margin).clip(from, to).orElse(null);
                if (expanded != null) {
                    Vec3 center = box.getCenter();
                    BlockHitResult obstruction = outline(p, expanded, center);
                    if (obstruction.getType() != HitResult.Type.MISS) center = obstruction.getLocation();
                    pos = box.clip(expanded, center).orElse(null);
                }
            }
            if (pos != null && eye.distanceToSqr(pos) < bestSq) {
                best = new EntityHitResult(e, pos);
                bestSq = eye.distanceToSqr(pos);
            }
        }
        return best == null ? block : best;
    }

    private static BlockHitResult outline(ServerPlayer p, Vec3 from, Vec3 to) {
        return p.level().clipIncludingBorder(new ClipContext(from, to,
                ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
    }

    /** 插值位置离真实位置最多差几格（击退约 1 格 / tick，插值落后 2–3 tick）：实体搜索框外扩这么多 */
    private static final double SEEN_SLACK = 3.0;

    /**
     * 客户端准星对实体的判定（B1a，docs/SKILLS.md §3.7.2）：照 ProjectileUtil.raycast，但每个实体用"兵的客户端画出来的"碰撞箱：
     * 真实碰撞箱平移到插值位置（WorldTape.clientPos，上一 tick 末）。方块照旧按当前状态。
     */
    private EntityHitResult seenRaycast(ServerPlayer p, Vec3 eye, Vec3 end, AABB search, double maxSq, double reach) {
        if (Mt.on) trace.check(p, eye, end, maxSq, reach);
        Entity best = null;
        Vec3 bestPos = null;
        double bestSq = maxSq;
        for (Entity e : Pickables.in(p.level(), p, search)) {
            AABB b = seenBox(p, e).inflate(e.getPickRadius());
            if (b.contains(eye)) return new EntityHitResult(e, eye);
            java.util.Optional<Vec3> hit = b.clip(eye, end);
            // 原版 ProjectileUtil.raycast：和自己同一载具的实体不算普通命中
            if (hit.isEmpty() || e.getRootVehicle() == p.getRootVehicle()) continue;
            double d = eye.distanceToSqr(hit.get());
            if (d < bestSq) {
                best = e;
                bestPos = hit.get();
                bestSq = d;
            }
        }
        return best == null ? null : new EntityHitResult(best, bestPos);
    }

    /** 眼睛到 target 在兵的客户端上的碰撞箱 ≤ reach（客户端准星的实体触及就是按它判的） */
    public boolean inReachSeen(ServerPlayer p, Entity target, double reach) {
        Vec3 eye = p.getEyePosition();
        for (AABB b : hitBoxes(p, target)) if (reaches(eye, b, reach)) return true;
        return false;
    }

    private static boolean reaches(Vec3 eye, AABB box, double reach) {
        double dx = Math.max(0, Math.max(box.minX - eye.x, eye.x - box.maxX)), dy = Math.max(0, Math.max(box.minY - eye.y, eye.y - box.maxY)),
                dz = Math.max(0, Math.max(box.minZ - eye.z, eye.z - box.maxZ));
        return dx * dx + dy * dy + dz * dz <= reach * reach;
    }

    public ReachRead prepareReach(ServerPlayer player, LivingEntity target, double reach) {
        if (target == null || target instanceof net.minecraft.world.entity.boss.enderdragon.EnderDragon) return null;
        boolean interpolate = interpolates.test(player) && WorldTape.latest() != Long.MIN_VALUE;
        WorldTape.Interpolation tape = interpolate ? WorldTape.prepareInterpolation(target) : null;
        return interpolate && tape == null ? null : new ReachRead(player, target, reach, tape);
    }

    public static final class ReachRead {
        private final LivingEntity target;
        private final Vec3 eye, position;
        private final AABB box;
        private final double reach;
        private final WorldTape.Interpolation tape;
        private boolean inReach;

        private ReachRead(ServerPlayer player, LivingEntity target, double reach, WorldTape.Interpolation tape) {
            this.target = target;
            eye = player.getEyePosition();
            position = target.position();
            box = target.getBoundingBox();
            this.reach = reach;
            this.tape = tape;
        }

        public void compute() {
            AABB hitbox = tape == null ? box : box.move(tape.compute().subtract(position));
            inReach = reaches(eye, hitbox, reach);
        }

        public Boolean read(ServerPlayer player, LivingEntity current) {
            return current == target && eye.equals(player.getEyePosition()) && box.equals(target.getBoundingBox())
                    && (tape == null || position.equals(target.position()) && tape.valid(target)) ? inReach : null;
        }
    }

    /** e 在兵的客户端上的碰撞箱：活体按插值位置平移，其余实体用当前碰撞箱 */
    /** S4：seenBox(p, e) 此刻不登记、不续期任何录像带（不走录像带，或 e 的录像带本 tick 已读、已记） */
    public boolean seenBoxQuiet(ServerPlayer p, Entity e) {
        if (!(e instanceof LivingEntity le) || !interpolates.test(p)) return true;
        long tick = WorldTape.latest();
        return tick == Long.MIN_VALUE || WorldTape.quiet(le, tick);
    }

    public AABB seenBox(ServerPlayer p, Entity e) {
        if (!(e instanceof LivingEntity le) || !interpolates.test(p)) return e.getBoundingBox();
        // END 判 aimsAt 与下一 tick HEAD 执行 click 读同一帧（最近记下的那一 tick），技能的准星判断与实际出手一致
        long tick = WorldTape.latest();
        if (tick == Long.MIN_VALUE) return e.getBoundingBox();
        Vec3 at = WorldTape.clientPos(le, tick);
        return e.getBoundingBox().move(at.subtract(e.position()));
    }

    private static HitResult inRange(HitResult hit, Vec3 eye, double range) {
        Vec3 pos = hit.getLocation();
        if (pos.closerThan(eye, range)) return hit;
        return BlockHitResult.miss(pos, Direction.getApproximateNearest(pos.x - eye.x, pos.y - eye.y, pos.z - eye.z), BlockPos.containing(pos));
    }

    public static boolean inReach(ServerPlayer p, Entity target, double reach) {
        AABB b = target.getBoundingBox();
        Vec3 eye = p.getEyePosition();
        double cx = Mth.clamp(eye.x, b.minX, b.maxX);
        double cy = Mth.clamp(eye.y, b.minY, b.maxY);
        double cz = Mth.clamp(eye.z, b.minZ, b.maxZ);
        return eye.distanceToSqr(cx, cy, cz) <= reach * reach;
    }
}
