package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Blast;
import io.github.noncontextual.playerecho.brain.core.TrialGround;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.mech.StandShape;
import io.github.noncontextual.playerecho.brain.mt.MtWorld;
import io.github.noncontextual.playerecho.brain.skill.ranged.TntCart;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.move.FlightPlanAdmission;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.vehicle.minecart.MinecartTNT;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RailBlock;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.List;
import java.util.function.Supplier;
import java.util.function.ToDoubleFunction;

final class CartProbe implements TntCart.Port {
    private final Supplier<ServerPlayer> body;
    private final BotUnit unit;
    private final WebPlaceProbe placement;
    private final FlightPlanAdmission admission = new FlightPlanAdmission();
    private MinecartTNT cart;

    CartProbe(Supplier<ServerPlayer> body, BotUnit unit, WebPlaceProbe placement) {
        this.body = body;
        this.unit = unit;
        this.placement = placement;
    }

    @Override public boolean admit(long tick) {
        ServerPlayer p = body.get();
        return p != null && admission.grant(p.level(), tick);
    }

    @Override public TntCart.Plan plan(Snapshot s, boolean crossbow, ToDoubleFunction<Vec3> worth, double power) {
        ServerPlayer p = body.get();
        if (p == null || !s.canSetCart()) return null;
        // 这两条否决原来不留日志：12-12 util3k Wraith 被选中出车 28 次、零条矿车日志
        if (!placement.placeAllowed()) { event("no plan: placing blocks not allowed"); return null; }
        if (!p.level().getGameRules().get(GameRules.TNT_EXPLODES)) { event("no plan: tnt does not explode"); return null; }
        cart = null;
        var enemy = s.target();
        Direction towardPlayer = Direction.getApproximateNearest(s.self.pos.x() - enemy.pos.x(), 0, s.self.pos.z() - enemy.pos.z());
        if (towardPlayer.getAxis().isVertical()) towardPlayer = Direction.NORTH;
        BlockPos feet = block(enemy.pos);
        Direction side = towardPlayer.getClockWise();
        Direction behind = towardPlayer.getOpposite();
        BlockPos[] nearby = {feet, feet.relative(towardPlayer), feet.relative(side), feet.relative(side.getOpposite()),
                feet.relative(behind), feet.relative(behind).relative(side), feet.relative(behind).relative(side.getOpposite()),
                feet.relative(towardPlayer, 2), feet.relative(towardPlayer).relative(side), feet.relative(towardPlayer).relative(side.getOpposite())};
        // CARTWORTH1226
        Vec3 front = new Vec3(towardPlayer.getStepX() * 0.35, 0.05, towardPlayer.getStepZ() * 0.35);
        AABB hull = AABB.ofSize(nativeVec(enemy.pos).add(0, 0.9, 0), 0.6, 1.8, 0.6);
        java.util.Map<BlockPos, Double> order = new java.util.HashMap<>();
        for (BlockPos b : nearby) order.put(b, worth.applyAsDouble(top(b))
                - (hull.clip(nativeVec(s.self.eye), nativeVec(top(b).add(front))).isPresent() ? BLOCKED : 0));
        java.util.Arrays.sort(nearby, java.util.Comparator.comparingDouble(b -> -order.get(b)));
        var origin = nativeVec(top(feet));
        double reach = Blast.radius(power);
        var region = new AABB(origin, origin).inflate(reach + TntCart.STEP_KILL, reach + 2, reach + TntCart.STEP_KILL);
        List<ServerPlayer> allies = allies(p, region);
        int none = 0, unsafe = 0, tries = 0;
        // 先找自己前方高 1 格的台阶：车放台面上，台阶挡住爆心到自己脚
        for (int[] c : TntCart.stepCells(s.self.pos, enemy.pos, crossbow)) {
            if (tries++ >= STEP_TRIES) break;
            var candidate = candidate(p, s, new BlockPos(c[0], c[1], c[2]), towardPlayer, crossbow, true);
            if (candidate != null && safeLocation(candidate, power, allies)) return candidate;
            if (candidate == null) none++; else unsafe++;
        }
        // CARTSTEP1212：弩车不后撤，只用台阶站位
        if (crossbow) {
            event("no plan: crossbow needs a step, rejected " + none + " cells, " + unsafe + " near allies, dist " + String.format(java.util.Locale.ROOT, "%.1f", enemy.dist));
            return null;
        }
        for (BlockPos location : nearby) {
            for (int dy : new int[]{0, -1, 1}) {
                BlockPos loc = dy == 0 ? location : location.above(dy);
                var candidate = candidate(p, s, loc, towardPlayer, crossbow, false);
                if (candidate != null && safeLocation(candidate, power, allies)) return candidate;
                if (candidate == null) none++; else unsafe++;
            }
        }
        // 够不到敌人脚下时，在迎面接敌的路上布伏击轨。
        if (enemy.dist > 4.2 && enemy.dist <= TntCart.TRAP_RANGE) {
            double dx = enemy.pos.x() - s.self.pos.x(), dz = enemy.pos.z() - s.self.pos.z();
            double h = Math.max(0.1, Math.hypot(dx, dz));
            BlockPos trap = block(new Vec3(s.self.pos.x() + dx / h * TntCart.TRAP_DISTANCE, s.self.pos.y(), s.self.pos.z() + dz / h * TntCart.TRAP_DISTANCE));
            for (int dy : new int[]{0, -1, 1}) {
                BlockPos loc = dy == 0 ? trap : trap.above(dy);
                var candidate = candidate(p, s, loc, towardPlayer, crossbow, false);
                if (candidate != null && safeLocation(candidate, power, allies)) return candidate;
                if (candidate == null) none++; else unsafe++;
            }
        }
        event("no plan: rejected " + none + " cells, " + unsafe + " near allies (" + allies.size() + " in region), dist " + String.format(java.util.Locale.ROOT, "%.1f", enemy.dist));
        return null;
    }

    @Override public boolean railFrom(Vec3 feet, Vec3 enemy, boolean crossbow) {
        ServerPlayer p = body.get();
        if (p == null || !placement.placeAllowed() || !p.level().getGameRules().get(GameRules.TNT_EXPLODES)) return false;
        Vec3 eye = feet.add(new Vec3(0, p.getEyeHeight(), 0));
        if (crossbow) {
            Direction toward = Direction.getApproximateNearest(feet.x() - enemy.x(), 0, feet.z() - enemy.z());
            int tries = 0;
            for (int[] c : TntCart.stepCells(feet, enemy, true)) {
                if (tries++ >= STEP_TRIES) break;
                BlockPos rail = new BlockPos(c[0], c[1], c[2]);
                if (railFace(p, rail, eye) && cover(p, rail, feet) != TrialGround.EMPTY && pickFireCell(p, rail, toward, feet) != null) return true;
            }
            return false;
        }
        Vec3 delta = enemy.sub(feet);
        if (delta.horizontalLength() < TntCart.TRAP_DISTANCE) return false;
        BlockPos trap = block(feet.add(new Vec3(delta.x(), 0, delta.z()).scale(TntCart.TRAP_DISTANCE / delta.horizontalLength())));
        return top(trap).sub(enemy).length() <= TntCart.STEP_KILL && railFace(p, trap, eye);
    }

    private static boolean dryCell(Level world, BlockPos cell) {
        return world.hasChunkAt(cell) && world.getFluidState(cell).isEmpty() && !world.isRainingAt(cell);
    }

    private static boolean dryPlan(Level world, TntCart.Plan plan) {
        return dryCell(world, block(plan.rail())) && (plan.fire() == null || dryCell(world, block(plan.fire())));
    }

    private boolean railFace(ServerPlayer p, BlockPos rail, Vec3 eye) {
        var world = p.level();
        if (!dryCell(world, rail) || !world.mayInteract(p, rail)
                || top(rail).sub(eye).length() > p.blockInteractionRange() - 0.1
                || !StandShape.sturdyFloor(world, rail) || placement.cell(rail.getX(), rail.getY(), rail.getZ()) != 0) return false;
        Vec3 face = placement.face(rail.getX(), rail.getY(), rail.getZ(), eye);
        return face != null && face.y() == rail.getY();
    }

    @Override public TntCart.Plan adopt(Snapshot s, int cartId) {
        ServerPlayer p = body.get();
        if (p == null || !s.canFireFlameArrow() || !p.level().getGameRules().get(GameRules.TNT_EXPLODES)) return null;
        // 实体 id 来自 ExplosiveIndex 的 dormant 表（tnt_friendly_avoid_1210 §4），不另扫世界
        if (!(p.level().getEntity(cartId) instanceof MinecartTNT c) || !c.isAlive() || c.isPrimed()) { event("no detonate: cart " + cartId + " gone"); return null; }
        if (c.isInWaterOrRain()) return null;
        cart = c;
        Vec3 at = vector(c.position());
        return new TntCart.Plan(at, at, at, null, s.self.pos);
    }

    /** CARTUNIFY1212 / CARTU1212b（pvp_riptide_mace_cart.md）：这一炸会不会炸死这名自己人（不偷看队友私密血量/药水，按满血 20 与可见护甲估算） */
    private static boolean lethal(ServerPlayer ally, net.minecraft.world.phys.Vec3 origin, double power) {
        double d = ally.position().distanceTo(origin), hp = 20.0;
        int diff = ally.level().getDifficulty().getId();
        double armor = ally.getArmorValue(), tough = ally.getAttributeValue(Attributes.ARMOR_TOUGHNESS);
        if (Blast.damage(d, power, 1, diff, armor, tough, 0, -1) < hp) return false;
        var level = (net.minecraft.server.level.ServerLevel) ally.level();
        double epf = net.minecraft.world.item.enchantment.EnchantmentHelper.getDamageProtection(level, ally, ally.damageSources().explosion(null, null));
        double seen = net.minecraft.world.level.ServerExplosion.getSeenPercent(origin, ally);
        return Blast.damage(d, power, seen, diff, armor, tough, epf, -1) >= hp;
    }

    private static boolean safeLocation(TntCart.Plan plan, double power, List<ServerPlayer> allies) {
        var origin = nativeVec(plan.rail());
        return allies.stream().noneMatch(e -> lethal(e, origin, power));
    }

    private TntCart.Plan candidate(ServerPlayer p, Snapshot s, BlockPos rail, Direction towardPlayer, boolean crossbow, boolean step) {
        var world = p.level();
        Vec3 at = top(rail);
        if (at.sub(s.self.eye).length() > p.blockInteractionRange() - 0.1 || Vec3.horizontalDistance(at, s.self.pos) < 1.5) return null;
        if (!dryCell(world, rail) || !world.mayInteract(p, rail)) return null;
        Vec3 railAim = at;
        if (!plainRail(p, rail)) {
            if (!StandShape.sturdyFloor(world, rail) || placement.cell(rail.getX(), rail.getY(), rail.getZ()) != 0) return null;
            railAim = step ? stepTopAim(p, rail, at, s.self.pos) : placement.face(rail.getX(), rail.getY(), rail.getZ(), s.self.eye);
            if (railAim == null || railAim.y() != at.y()) return null;
        }
        TrialGround cover = step ? cover(p, rail, s.self.pos) : TrialGround.EMPTY;
        if (step && cover == TrialGround.EMPTY) return null;
        if (step && !crossbow && !arrowClears(p, rail)) return null;
        Vec3 cartAim = at.add(new Vec3(towardPlayer.getStepX() * 0.35, 0.05, towardPlayer.getStepZ() * 0.35));
        Vec3 fire = null;
        if (crossbow) {
            BlockPos fireCell = pickFireCell(p, rail, towardPlayer, s.self.pos);
            if (fireCell == null) return null;
            fire = top(fireCell);
        }
        return new TntCart.Plan(at, railAim, cartAim, fire, s.self.pos, step, cover);
    }

    private static final double BLOCKED = 1000;
    /** 一次规划最多验几格台阶（每格一条射线） */
    private static final int STEP_TRIES = 8;
    private long stepTick = Long.MIN_VALUE;
    private boolean stepHit;

    @Override public boolean shieldStep(Snapshot s, boolean crossbow) {
        ServerPlayer p = body.get();
        var enemy = s.target();
        if (p == null || enemy == null || !placement.placeAllowed()) return false;
        if (stepTick == s.tick) return stepHit;
        stepTick = s.tick;
        stepHit = false;
        var world = p.level();
        int tries = 0;
        for (int[] c : TntCart.stepCells(s.self.pos, enemy.pos, crossbow)) {
            if (tries++ >= STEP_TRIES) break;
            BlockPos rail = new BlockPos(c[0], c[1], c[2]);
            if (top(rail).sub(s.self.eye).length() > p.blockInteractionRange() - 0.1 || !dryCell(world, rail)) continue;
            boolean placeable = plainRail(p, rail) || StandShape.sturdyFloor(world, rail) && placement.cell(rail.getX(), rail.getY(), rail.getZ()) == 0;
            if (placeable && cover(p, rail, s.self.pos) != TrialGround.EMPTY) return stepHit = true;
        }
        return false;
    }

    /** 爆心（轨面上 0.1 格）到自己脚的连线被方块挡住 */
    private static TrialGround cover(ServerPlayer p, BlockPos rail, Vec3 feet) {
        var from = new net.minecraft.world.phys.Vec3(rail.getX() + 0.5, rail.getY() + 0.1, rail.getZ() + 0.5);
        var to = new net.minecraft.world.phys.Vec3(feet.x(), feet.y() + 0.1, feet.z());
        var hit = MtWorld.raycast(p.level(), new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        if (hit.getType() != HitResult.Type.BLOCK) return TrialGround.EMPTY;
        var cell = hit.getBlockPos();
        return TrialGround.EMPTY.block(cell.getX(), cell.getY(), cell.getZ());
    }

    /** 台阶放轨瞄点：顶面靠自己一侧、顶面中心，只认射线真打在 rail.below() 的 UP 面上的那个；侧面/墙角挡住返回 null */
    private static Vec3 stepTopAim(ServerPlayer p, BlockPos rail, Vec3 at, Vec3 feet) {
        Vec3 back = feet.sub(at);
        double h = Math.max(0.1, back.horizontalLength());
        var eye = p.getEyePosition();
        BlockPos floor = rail.below();
        for (Vec3 aim : new Vec3[]{at.add(new Vec3(back.x() / h * 0.25, 0, back.z() / h * 0.25)), at}) {
            var target = nativeVec(aim);
            // 终点正落在面上会被判 MISS，沿视线多探 0.05 格
            var end = target.add(target.subtract(eye).normalize().scale(0.05));
            var hit = MtWorld.raycast(p.level(), new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
            if (hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(floor) && hit.getDirection() == Direction.UP) return aim;
        }
        return null;
    }

    /** 低打高火矢：箭口到车碰撞箱正中（轨上 0.45 格）的直线不擦 rail.below() 前棱 */
    private static boolean arrowClears(ServerPlayer p, BlockPos rail) {
        var from = p.getEyePosition().add(0, -Ballistics.ARROW_EYE_DROP, 0);
        var to = new net.minecraft.world.phys.Vec3(rail.getX() + 0.5, rail.getY() + 0.45, rail.getZ() + 0.5);
        return MtWorld.raycast(p.level(), new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p)).getType() == HitResult.Type.MISS;
    }

    /** 弩 + 打火石：优先沿玩家方向选可用火格（空或已着火），斜向被挡时尝试次优轴向，保证 stand -> fire -> rail 共线 */
    private static BlockPos pickFireCell(ServerPlayer p, BlockPos rail, Direction primary, Vec3 selfPos) {
        var world = p.level();
        double dx = selfPos.x() - (rail.getX() + 0.5), dz = selfPos.z() - (rail.getZ() + 0.5);
        Direction secondary = primary.getAxis() == Direction.Axis.X
                ? (dz >= 0 ? Direction.SOUTH : Direction.NORTH)
                : (dx >= 0 ? Direction.EAST : Direction.WEST);
        for (Direction d : new Direction[]{primary, secondary}) {
            BlockPos cell = rail.relative(d);
            if (!dryCell(world, cell) || !world.mayInteract(p, cell) || !StandShape.sturdyFloor(world, cell)) continue;
            var state = world.getBlockState(cell);
            if (!(state.isAir() || state.canBeReplaced() || state.is(BlockTags.FIRE))) continue;
            var eye = nativeVec(selfPos).add(0, p.getEyeHeight(), 0);
            if (ignitionShot(p, eye, plannedCart(rail), cell, Ballistics.CROSSBOW_ARROW_SPEED) != null) return cell;
        }
        return null;
    }

    @Override public TntCart.Click place(TntCart.Plan plan, TntCart.Stage stage, boolean observeCart) {
        ServerPlayer p = body.get();
        if (p == null || !placement.placeAllowed()) { event("place " + stage + " refused: not allowed"); return null; }
        Vec3 at = stage == TntCart.Stage.FIRE ? plan.fire() : plan.rail();
        BlockPos block = block(at);
        var world = p.level();
        if (!observeCart && (p.isInWaterOrRain() || !dryPlan(world, plan))) return null;
        if (!world.hasChunkAt(block) || !world.mayInteract(p, block)) { event("place " + stage + " refused: chunk/interact"); return null; }
        if (stage == TntCart.Stage.RAIL && plainRail(p, block)) return new TntCart.Click(at, false, true);
        if (!observeCart && stage != TntCart.Stage.RAIL) {
            BlockPos rail = block(plan.rail());
            if (!plainRail(p, rail)) return null;
            if (plan.fire() != null) {
                BlockPos fire = block(plan.fire());
                if (stage == TntCart.Stage.CART && !world.getBlockState(fire).is(BlockTags.FIRE)) return null;
                if (ignitionShot(p, p.getEyePosition(), plannedCart(rail), fire, Ballistics.CROSSBOW_ARROW_SPEED) == null) return null;
            }
        }
        if (stage == TntCart.Stage.FIRE && world.getBlockState(block).is(BlockTags.FIRE)) return new TntCart.Click(at, false, true);
        if (stage == TntCart.Stage.CART) {
            if (observeCart) {
                // gate_network_1210 §11.4：刚落的车常被挤偏、旁边还可能停着别的车；框放宽、取离轨心最近的一辆
                var centre = net.minecraft.world.phys.Vec3.atBottomCenterOf(block);
                var found = world.getEntitiesOfClass(MinecartTNT.class, new AABB(block).inflate(0.5), e -> !e.isPrimed());
                if (found.isEmpty()) return null;
                cart = java.util.Collections.min(found, java.util.Comparator.comparingDouble(e -> e.distanceToSqr(centre)));
                return new TntCart.Click(at, false, true);
            }
            var hit = Sight.crosshair(p);
            boolean aligned = hit instanceof BlockHitResult result && hit.getType() == HitResult.Type.BLOCK && result.getBlockPos().equals(block);
            return new TntCart.Click(plan.cartAim(), aligned, false);
        }
        if (!StandShape.sturdyFloor(world, block) || placement.cell(block.getX(), block.getY(), block.getZ()) != 0) {
            event("place " + stage + " refused: floor=" + StandShape.sturdyFloor(world, block) + " cell=" + placement.cell(block.getX(), block.getY(), block.getZ()) + " state=" + world.getBlockState(block));
            return null;
        }
        boolean aligned = placement.placesNow(block.getX(), block.getY(), block.getZ());
        return new TntCart.Click(stage == TntCart.Stage.RAIL ? plan.railAim() : at, aligned, false);
    }

    @Override public boolean safe(TntCart.Plan plan, double power) {
        ServerPlayer p = body.get();
        if (p == null) return false;
        var origin = nativeVec(plan.rail());
        if (cart != null && !liveCartAt(origin)) return false;
        var area = new AABB(origin, origin).inflate(Blast.radius(power) + 1.0);
        return allies(p, area).stream().noneMatch(e -> lethal(e, origin, power));
    }

    /** 我的爆炸伤得到的自己人 = 队友或本军（Relations.friendly，CARTU1212），且原版允许我伤他（CARTU1212b） */
    private List<ServerPlayer> allies(ServerPlayer p, AABB area) {
        return p.level().getEntitiesOfClass(ServerPlayer.class, area, e -> e != p && !e.isSpectator()
                && e.isAlive() && BotUnit.relations.friendly(p, unit, e) && p.canHarmPlayer(e));
    }

    @Override public boolean cartAlive(TntCart.Plan plan) {
        return body.get() != null && liveCartAt(nativeVec(plan.rail()));
    }

    @Override public int chargeTicks(int slot) {
        ServerPlayer p = body.get();
        return p == null ? 25 : net.minecraft.world.item.CrossbowItem.getChargeDuration(p.getInventory().getItem(slot), p);
    }

    private static AABB plannedCart(BlockPos rail) {
        return EntityType.TNT_MINECART.getDimensions().makeBoundingBox(net.minecraft.world.phys.Vec3.atBottomCenterOf(rail).add(0, 0.0625, 0));
    }

    @Override public boolean preshot(TntCart.Plan plan, double speed) {
        ServerPlayer p = body.get();
        if (p == null || p.isInWaterOrRain() || !dryPlan(p.level(), plan) || !plainRail(p, block(plan.rail()))) return false;
        var muzzle = p.getEyePosition().add(0, -Ballistics.ARROW_EYE_DROP, 0);
        return ignites(p, muzzle, p.getLookAngle().scale(speed).add(BowSight.launch(p)), plannedCart(block(plan.rail())), null);
    }

    @Override public Vec3 shot(TntCart.Plan plan, boolean crossbow, double speed) {
        ServerPlayer p = body.get();
        if (p == null || p.isInWaterOrRain() || !liveCartAt(nativeVec(plan.rail())) || cart.isInWaterOrRain() || !dryPlan(p.level(), plan)) return null;
        BlockPos fire = crossbow ? block(plan.fire()) : null;
        if (fire != null && !p.level().getBlockState(fire).is(BlockTags.FIRE)) return null;
        return ignitionShot(p, p.getEyePosition(), cart.getBoundingBox(), fire, speed, crossbow ? net.minecraft.world.phys.Vec3.ZERO : BowSight.launch(p));
    }

    private static Vec3 ignitionShot(ServerPlayer p, net.minecraft.world.phys.Vec3 eye, AABB box, BlockPos fire, double speed) {
        return ignitionShot(p, eye, box, fire, speed, net.minecraft.world.phys.Vec3.ZERO);
    }

    private static Vec3 ignitionShot(ServerPlayer p, net.minecraft.world.phys.Vec3 eye, AABB box, BlockPos fire, double speed, net.minecraft.world.phys.Vec3 mv) {
        var muzzle = eye.add(0, -Ballistics.ARROW_EYE_DROP, 0);
        var delta = box.getCenter().subtract(muzzle);
        double[] at = Ballistics.arrowAim(delta.x, delta.y, delta.z, -mv.x, -mv.y, -mv.z, 0, speed);
        if (at == null) return null;
        var aim = nativeVec(Ballistics.direction(at[0], at[1]));
        return ignites(p, muzzle, aim.scale(speed).add(mv), box, fire) ? vector(eye.add(aim.scale(delta.length()))) : null;
    }

    private static boolean ignites(ServerPlayer p, net.minecraft.world.phys.Vec3 from, net.minecraft.world.phys.Vec3 velocity,
                                   AABB box, BlockPos fireCell) {
        var world = p.level();
        // 原版箭实体碰撞箱为 0.5×0.5，对火格做 0.2 格包络匹配原版箭穿过火格点燃的判定
        AABB fire = fireCell == null ? null : new AABB(fireCell).inflate(0.2);
        boolean burning = fire == null;
        int steps = Math.max(12, (int) Math.ceil(from.distanceTo(box.getCenter()) / 2) + 4);
        for (int i = 0; i < steps; i++) {
            var to = from.add(velocity);
            var hit = box.clip(from, to);
            if (hit.isPresent()) to = hit.get();
            if (MtWorld.raycast(world, new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, p)).getType() != HitResult.Type.MISS) return false;
            if (world.isRaining() && BlockGetter.traverseBlocks(from, to, world,
                    (w, pos) -> w.isRainingAt(pos) ? Boolean.TRUE : null, w -> false)) return false;
            if (fire != null && (fire.contains(from) || fire.clip(from, to).isPresent())) burning = true;
            if (hit.isPresent()) return burning;
            from = to;
            velocity = velocity.scale(Ballistics.ARROW_DRAG).add(0, -Ballistics.ARROW_GRAVITY, 0);
        }
        return false;
    }

    @Override public void detonated(Vec3 at, double value) {
        ServerPlayer p = body.get();
        if (p != null) ModLog.LOG.info(String.format(java.util.Locale.ROOT, "[detonate] %s fires at TNT cart %.1f %.1f %.1f (value %.1f, dist %.1f)",
                p.getScoreboardName(), at.x(), at.y(), at.z(), value, Math.sqrt(p.distanceToSqr(at.x(), at.y(), at.z()))));
    }

    @Override public void stall(String message) {
        ServerPlayer p = body.get();
        if (p == null) return;
        var hit = Sight.crosshair(p);
        String on = hit instanceof net.minecraft.world.phys.EntityHitResult e ? e.getEntity().getType().toShortString()
                : hit instanceof BlockHitResult b && hit.getType() == HitResult.Type.BLOCK ? p.level().getBlockState(b.getBlockPos()).getBlock().getDescriptionId() : "nothing";
        ModLog.LOG.info("[tntCart] {} {} aiming at {}", p.getScoreboardName(), message, on);
        BotUnit.observer.note(p, "tntCart.stall", message + " aiming at " + on);
    }

    @Override public void event(String message) {
        ServerPlayer p = body.get();
        if (p == null) return;
        if (InputSession.debug) ModLog.LOG.info("[tntCart] {} {}", p.getScoreboardName(), message);
        BotUnit.observer.note(p, "tntCart", message);
    }

    private static boolean plainRail(ServerPlayer p, BlockPos at) {
        var state = p.level().getBlockState(at);
        return state.is(Blocks.RAIL) && !state.getValue(RailBlock.SHAPE).isSlope();
    }

    /** 绑定的车被挤离轨心这么远以内仍算同一辆、照样瞄它的碰撞箱（§11.4，原 0.5 格一挤就流产） */
    static final double CART_DRIFT = 1.5;

    private boolean liveCartAt(net.minecraft.world.phys.Vec3 origin) {
        return cart != null && cart.isAlive() && !cart.isPrimed() && cart.distanceToSqr(origin) <= CART_DRIFT * CART_DRIFT;
    }

    private static Vec3 top(BlockPos at) {
        return new Vec3(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
    }

    private static BlockPos block(Vec3 pos) { return BlockPos.containing(pos.x(), pos.y(), pos.z()); }
    private static net.minecraft.world.phys.Vec3 nativeVec(Vec3 v) { return new net.minecraft.world.phys.Vec3(v.x(), v.y(), v.z()); }
    private static Vec3 vector(net.minecraft.world.phys.Vec3 v) { return new Vec3(v.x, v.y, v.z); }
}
