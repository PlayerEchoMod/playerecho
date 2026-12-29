package io.github.noncontextual.playerecho.brain.perception;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.Notice;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.mixin.LivingEntityAccessor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.StainedGlassBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import java.util.Map;
import java.util.WeakHashMap;

/** Human-client visual inputs; rule table and bytecode citations: docs/SKILLS.md §3.10. */
public final class Visibility {
    private static final EquipmentSlot[] GEAR = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
    private static final Map<LivingEntity, Adaptation> FOG = new WeakHashMap<>();

    private static final class Adaptation {
        long tick = Long.MIN_VALUE;
        int ticks;
        float darkness;
    }

    private Visibility() {}

    /** Keep the observer's client fog history advancing even when decisions use LOD. */
    public static void tick() {
        FOG.forEach(Visibility::adapt);
    }

    public static void clear() {
        FOG.clear();
    }

    public static void observe(LivingEntity observer) {
        adapt(observer, FOG.computeIfAbsent(observer, k -> new Adaptation()));
    }

    private static void adapt(LivingEntity observer, Adaptation adaptation) {
        long tick = observer.level().getGameTime();
        if (adaptation.tick == tick) return;
        BlockPos pos = BlockPos.containing(observer.getEyePosition());
        var world = observer.level();
        FluidState fluid = world.getFluidState(pos);
        boolean water = fluid.is(FluidTags.WATER) && observer.getEyeY() < pos.getY() + fluid.getHeight(world, pos);
        adaptation.ticks = Mth.clamp(adaptation.ticks + (water ? 1 : -10), 0, 600);
        var effect = MobEffects.DARKNESS.value();
        MobEffectInstance dark = observer.getEffect(MobEffects.DARKNESS);
        boolean fadeIn = dark != null && !dark.endsWithin(effect.getBlendOutAdvanceTicks());
        int duration = fadeIn ? effect.getBlendInDurationTicks() : effect.getBlendOutDurationTicks();
        float goal = fadeIn ? 1 : 0;
        float step = duration == 0 ? 1 : 1f / duration;
        adaptation.darkness += Mth.clamp(goal - adaptation.darkness, -step, step);
        adaptation.tick = tick;
    }

    /** Flags precede distances, fog, equipment and cached geometry, including budget fallback. */
    public static boolean eligible(LivingEntity observer, LivingEntity target) {
        return observer != null && target != null && observer != target && observer.isAlive() && !observer.isRemoved()
                && !observer.isSpectator() && target.isAlive() && !target.isRemoved() && !target.isSpectator()
                && WorldScope.same(observer, target);
    }

    public static boolean inRange(LivingEntity observer, LivingEntity target) {
        if (!eligible(observer, target)) return false;
        if (observer.level() instanceof ServerLevel world) {
            int chunks = target.getType().clientTrackingRange();
            if (target.isVehicle()) for (Entity passenger : target.getIndirectPassengers()) chunks = Math.max(chunks, passenger.getType().clientTrackingRange());
            double tracking = Math.min(world.getServer().getScaledTrackingDistance(chunks * 16), viewChunks(observer, world) * 16);
            double dx = observer.getX() - target.getX(), dz = observer.getZ() - target.getZ();
            if (dx * dx + dz * dz > tracking * tracking) return false;
        }
        double range = Math.min(128, fogRange(observer));
        return observer.getEyePosition().distanceToSqr(target.getEyePosition()) < range * range;
    }

    /**
     * Server view distance, capped by a real client's own setting (AC-VCASE-8). A bot or Carpet fake player has no client: its synced
     * options are the placeholder default (2 chunks), so it is capped by the server view distance, which is also the range
     * its chunk tickets load (AC-VIS-7). Setting the option instead would only make the server send it chunk packets.
     */
    /** 没有真人客户端的玩家（宿主装 Bots.serverSide：本 mod 的兵与 Carpet 假人） */
    public static java.util.function.Predicate<net.minecraft.world.entity.Entity> clientless = e -> false;

    public static int viewChunks(LivingEntity observer, ServerLevel world) {
        int view = Mth.clamp(world.getServer().getPlayerList().getViewDistance(), 2, 32);
        if (observer instanceof ServerPlayer player && !clientless.test(player))
            view = Math.min(view, Math.max(2, player.requestedViewDistance()));
        return view;
    }

    public static boolean detectable(LivingEntity observer, LivingEntity target) {
        if (!inRange(observer, target)) return false;
        if (!hidden(observer, target)) return true;
        double habit = (observer.getUUID().hashCode() & 0xffff) / 65535.0;
        boolean gear = hasGear(target);
        double range = gear ? Math.min(128, fogRange(observer)) * (0.20 + 0.15 * habit) : 3 + 2 * habit;
        if (!gear && !hasParticles(target)) return false;
        return observer.getEyePosition().distanceToSqr(target.getEyePosition()) <= range * range;
    }

    public static boolean body(LivingEntity observer, LivingEntity target, int ttl, boolean priority) {
        return eligible(observer, target) && !particleOnly(observer, target) && LosCache.canSee(observer, target, ttl, priority);
    }

    public static boolean particleOnly(LivingEntity observer, LivingEntity target) {
        return hidden(observer, target) && !hasGear(target);
    }

    public static boolean hidden(LivingEntity observer, LivingEntity target) {
        return observer instanceof Player player ? target.isInvisibleTo(player) : target.isInvisible();
    }

    private static boolean hasGear(LivingEntity target) {
        if (!target.getMainHandItem().isEmpty() || !target.getOffhandItem().isEmpty()) return true;
        for (EquipmentSlot slot : GEAR) {
            var stack = target.getItemBySlot(slot);
            var equipped = stack.get(DataComponents.EQUIPPABLE);
            if (!stack.isEmpty() && (slot == EquipmentSlot.HEAD || equipped != null && equipped.slot() == slot && equipped.assetId().isPresent())) return true;
        }
        return false;
    }

    /** Only the particles synced to the client carry this clue. Ambient particles have different alpha. */
    public static boolean slowFallParticles(LivingEntity target) {
        return particles(target, MobEffects.SLOW_FALLING.value().getColor());
    }

    static boolean particles(LivingEntity target, int color) {
        for (var particle : target.getEntityData().get(LivingEntityAccessor.fakesoldiers$potionSwirls())) {
            if (particle instanceof net.minecraft.core.particles.ColorParticleOption c
                    && Math.round(c.getRed() * 255) == (color >> 16 & 255)
                    && Math.round(c.getGreen() * 255) == (color >> 8 & 255)
                    && Math.round(c.getBlue() * 255) == (color & 255)) return true;
        }
        return false;
    }

    private static boolean hasParticles(LivingEntity target) {
        return !target.getEntityData().get(LivingEntityAccessor.fakesoldiers$potionSwirls()).isEmpty();
    }

    /** Position without body cues: glowing outline or through-wall nametag; neither costs a ray. */
    public static boolean position(LivingEntity observer, LivingEntity target, double horizontalHalf, double verticalHalf) {
        if (!inRange(observer, target)) return false;
        if (target.isCurrentlyGlowing() && onScreen(observer, target.getEyePosition(), horizontalHalf, verticalHalf)) return true;
        if (target.isDiscrete() || !target.shouldShowName() || hidden(observer, target)
                || target.position().distanceToSqr(observer.getEyePosition()) >= 64 * 64) return false;
        var team = target.getTeam();
        var mine = observer.getTeam();
        if (team == null) {
            if (target.isVehicle()) return false;
        } else if (!switch (team.getNameTagVisibility()) {
            case ALWAYS -> true;
            case NEVER -> false;
            case HIDE_FOR_OTHER_TEAMS -> mine == null || team.isAlliedTo(mine);
            case HIDE_FOR_OWN_TEAM -> mine == null || !team.isAlliedTo(mine);
        }) return false;
        return onScreen(observer, target.position().add(0, target.getBbHeight() + 0.5, 0), horizontalHalf, verticalHalf);
    }

    static boolean onScreen(LivingEntity observer, net.minecraft.world.phys.Vec3 at, double horizontalHalf, double verticalHalf) {
        net.minecraft.world.phys.Vec3 eye = observer.getEyePosition();
        return Notice.onScreen(new Vec3(eye.x, eye.y, eye.z), observer.getYRot(), observer.getXRot(),
                new Vec3(at.x, at.y, at.z), horizontalHalf, verticalHalf);
    }

    /**
     * tick_profile.md §15 C（brainLean）：一次决策里同一观察者反复问雾的视距（每次视线判定都经 inRange / detectable），结果只由下面这些输入决定：
     * 世界与 world tick、眼位（精确）、眼位那格的流体与方块（方块版本 Mt.blocks 没变 = 世界里没有改过方块）、致盲（时长 / 无限）、黑暗与抗火在不在、
     * 适应度（adapt 每 world tick 只走一次，本次已走过）。这些都相同就用上一次的值；只在大脑决策期间缓存（BrainSystem 逐兵 decisionBegin / End），
     * 实体 tick 里的调用照旧现算
     */
    private static boolean deciding;
    private static long decision;
    private static LivingEntity fogObs;
    private static long fogDecision = -1, fogTime, fogBlocks;
    private static Object fogWorld;
    private static double fogX, fogY, fogZ, fogValue;
    private static int fogBlind;
    private static boolean fogDark, fogFire;

    /** 剖析计数（BrainSystem 每 tick 末交给 fog:hit / fog:miss） */
    public static long fogHits, fogMisses;

    public static void decisionBegin() {
        deciding = true;
        decision++;
    }

    public static void decisionEnd() {
        deciding = false;
    }

    /** First matching modifier, as in FogRenderer; only the observer's own status is read. */
    public static double fogRange(LivingEntity observer) {
        if (!deciding || io.github.noncontextual.playerecho.brain.mt.Mt.on) return fogRangeLive(observer);
        var world = observer.level();
        long time = world.getGameTime(), blocks = io.github.noncontextual.playerecho.brain.mt.Mt.blocks;
        double x = observer.getX(), y = observer.getEyeY(), z = observer.getZ();
        MobEffectInstance blind = observer.getEffect(MobEffects.BLINDNESS);
        int blindKey = blind == null ? Integer.MIN_VALUE : blind.isInfiniteDuration() ? -1 : blind.getDuration();
        boolean dark = observer.hasEffect(MobEffects.DARKNESS), fire = observer.hasEffect(MobEffects.FIRE_RESISTANCE);
        if (observer == fogObs && decision == fogDecision && time == fogTime && blocks == fogBlocks && world == fogWorld
                && Double.compare(x, fogX) == 0 && Double.compare(y, fogY) == 0 && Double.compare(z, fogZ) == 0
                && blindKey == fogBlind && dark == fogDark && fire == fogFire) {
            fogHits++;
            return fogValue;
        }
        double v = fogRangeLive(observer);
        fogMisses++;
        fogObs = observer;
        fogDecision = decision;
        fogTime = time;
        fogBlocks = blocks;
        fogWorld = world;
        fogX = x;
        fogY = y;
        fogZ = z;
        fogBlind = blindKey;
        fogDark = dark;
        fogFire = fire;
        fogValue = v;
        return v;
    }

    private static double fogRangeLive(LivingEntity observer) {
        var world = observer.level();
        net.minecraft.world.phys.Vec3 eye = observer.getEyePosition();
        BlockPos pos = BlockPos.containing(eye);
        FluidState fluid = world.getFluidState(pos);
        boolean submerged = eye.y < pos.getY() + fluid.getHeight(world, pos);
        boolean water = submerged && fluid.is(FluidTags.WATER);
        Adaptation adaptation = FOG.computeIfAbsent(observer, k -> new Adaptation());
        adapt(observer, adaptation);
        if (submerged && fluid.is(FluidTags.LAVA)) return observer.hasEffect(MobEffects.FIRE_RESISTANCE) ? 5 : 1;
        if (world.getBlockState(pos).is(Blocks.POWDER_SNOW)) return 2;
        double view = world instanceof ServerLevel server ? viewChunks(observer, server) * 16.0 : 128;
        MobEffectInstance blind = observer.getEffect(MobEffects.BLINDNESS);
        if (blind != null) return blind.isInfiniteDuration() ? 5 : Mth.lerp(Math.min(1, blind.getDuration() / 20.0), view, 5);
        MobEffectInstance dark = observer.getEffect(MobEffects.DARKNESS);
        if (dark != null) return Mth.lerp(adaptation.darkness, view, 15);
        if (water) {
            double visibility = 0.6 * Math.min(1, adaptation.ticks / 100.0) + 0.4 * Mth.clamp((adaptation.ticks - 100) / 500.0, 0, 1);
            return world.environmentAttributes().getValue(EnvironmentAttributes.WATER_FOG_END_DISTANCE, eye) * Math.max(0.25, visibility);
        }
        return view;
    }

    static boolean raycast(LivingEntity observer, LivingEntity target) {
        return sight(observer, target, bodyCap) != BLOCKED;
    }

    /** sight 的结果：看不见；眼睛线通（EYE）；否则是看得见的那一处身体点（Snapshot.EnemyView.BODY_*） */
    public static final int BLOCKED = -1, EYE = Snapshot.EnemyView.BODY_NONE;
    /** P-115：眼睛线不通时每次判断最多补射几条到身体点的线（头顶、腰、脚，design/p115_body_los.md）；0 = 关（基准对照用） */
    public static int bodyCap = 3;
    private static final int[] PARTS = {Snapshot.EnemyView.BODY_TOP, Snapshot.EnemyView.BODY_MID, Snapshot.EnemyView.BODY_LOW};
    /** 累计补射的身体线（剖析与基准读） */
    public static long bodyRays;

    /**
     * 先射眼睛到眼睛；被挡且对方身体在本兵触及内时，再按头顶、腰、脚的顺序射到身体点，至多 maxBody 条，第一条通就停（P-115：坑沿、门楣挡住了眼睛，
     * 真人照样能瞄露出来的那截打）。只查触及内的点：触及外露出一截不补射，远处仍只按眼睛线
     */
    static int sight(LivingEntity observer, LivingEntity target, int maxBody) {
        net.minecraft.world.phys.Vec3 eye = observer.getEyePosition();
        if (clear(observer, eye, target.getEyePosition())) return EYE;
        if (maxBody <= 0) return BLOCKED;
        double reach = observer instanceof Player player ? player.entityInteractionRange() : 3.0;
        Vec3 from = new Vec3(eye.x, eye.y, eye.z), feet = new Vec3(target.getX(), target.getY(), target.getZ());
        double h = target.getBbHeight();
        int cast = 0;
        for (int part : PARTS) {
            Vec3 at = Snapshot.EnemyView.bodyPoint(from, feet, h, part);
            net.minecraft.world.phys.Vec3 to = new net.minecraft.world.phys.Vec3(at.x(), at.y(), at.z());
            if (to.distanceToSqr(eye) > reach * reach) continue;
            bodyRays++;
            if (clear(observer, eye, to)) return part;
            if (++cast >= maxBody) break;
        }
        return BLOCKED;
    }

    /** One traversal; filtering transparent blocks never starts a second ray. */
    static boolean clear(LivingEntity observer, net.minecraft.world.phys.Vec3 start, net.minecraft.world.phys.Vec3 end) {
        BlockPos startPos = BlockPos.containing(start);
        ClipContext ray = new ClipContext(start, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.ANY, observer) {
            @Override
            public VoxelShape getBlockShape(BlockState state, BlockGetter world, BlockPos pos) {
                net.minecraft.world.level.block.Block block = state.getBlock();
                // 蛛网是镂空贴图，真人隔网看得见（S3-1 GameTest 发现：整格轮廓挡视线 → 网后的靶子看不见、不追）
                if (state.is(Blocks.COBWEB) || state.is(Blocks.GLASS) || block instanceof StainedGlassBlock || state.is(Blocks.TINTED_GLASS)
                        || block instanceof IronBarsBlock || state.is(BlockTags.FENCES) || state.is(BlockTags.LEAVES)
                        || block instanceof FenceGateBlock || block instanceof TrapDoorBlock && state.getValue(TrapDoorBlock.OPEN)) return Shapes.empty();
                // 高草、花、蕨同是镂空贴图，真人隔着草丛看得见人（11-19 GameTest：两人站在高草里互相「看不见」，兵走到对方身上也不出手、随后丢目标）
                if (io.github.noncontextual.playerecho.brain.mech.McBlockGrid.cuttable(state)) return Shapes.empty();
                // The camera can look out of its own lava/snow cell; fog limits that view.
                if (pos.equals(startPos) && state.is(Blocks.POWDER_SNOW)) return Shapes.empty();
                return super.getBlockShape(state, world, pos);
            }

            @Override
            public VoxelShape getFluidShape(FluidState state, BlockGetter world, BlockPos pos) {
                if (!state.is(FluidTags.LAVA)) return Shapes.empty();
                if (pos.equals(startPos) && start.y < pos.getY() + state.getHeight(world, pos)) return Shapes.empty();
                return state.getShape(world, pos);
            }
        };
        return io.github.noncontextual.playerecho.brain.mt.MtWorld.raycast(observer.level(), ray).getType() == HitResult.Type.MISS;
    }
}
