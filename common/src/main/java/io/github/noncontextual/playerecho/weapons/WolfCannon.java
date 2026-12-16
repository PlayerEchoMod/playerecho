package io.github.noncontextual.playerecho.weapons;

import io.github.noncontextual.playerecho.world.TargetMode;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

import java.util.function.BiConsumer;
import java.util.function.BiPredicate;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import java.util.Comparator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.animal.wolf.Wolf;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** FlameFrags 狼炮（design/orbital_wolf_cannon_1124.md §1、§3）：原版狼，驯服、狼铠、原版 Buff */
public final class WolfCannon {
    public static final String KEY = "playerecho_wolf_cannon", COUNT_KEY = "playerecho_wolf_count";
    public static final String NAME = "Wolf Cannon";
    public static final String TAG = "playerecho.wolf_cannon";
    public static final int DEFAULT_COUNT = 40, MAX_COUNT = 120, BUFF_TICKS = 2400, RANGE = 128, STAND_SEARCH = 6;
    public static final double RING_MIN = 2.0, RING_MAX = 5.5, SEEK = 24;

    private WolfCannon() {}

    /** WOLFCLEAN1213 */
    public static void register() {
        io.github.noncontextual.playerecho.platform.Hooks.AFTER_DEATH.register((dead, source) -> {
            if (dead instanceof ServerPlayer owner) dismiss(owner);
        });
    }

    /** WOLFCLEAN1213 */
    static int dismiss(ServerPlayer owner) {
        int n = 0;
        for (ServerLevel level : owner.level().getServer().getAllLevels())
            for (Wolf wolf : level.getEntities(net.minecraft.world.level.entity.EntityTypeTest.forClass(Wolf.class),
                    w -> w.getTags().contains(TAG) && owner.getUUID().equals(w.getOwnerReference() == null ? null : w.getOwnerReference().getUUID()))) {
                wolf.discard();
                n++;
            }
        if (n > 0) ModLog.LOG.info("[wolf-cannon] {} died, {} wolves dismissed", owner.getName().getString(), n);
        return n;
    }

    public static boolean isRod(ItemStack stack) {
        return stack.is(Items.FISHING_ROD) && stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getBooleanOr(KEY, false);
    }

    static int clamp(int count) {
        return Math.max(1, Math.min(MAX_COUNT, count));
    }

    public static int count(ItemStack stack) {
        return clamp(stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getIntOr(COUNT_KEY, DEFAULT_COUNT));
    }

    public static ItemStack rod(int count) {
        int n = clamp(count);
        ItemStack rod = new ItemStack(Items.FISHING_ROD);
        rod.set(DataComponents.MAX_DAMAGE, 64);
        rod.setDamageValue(60);
        CompoundTag data = new CompoundTag();
        data.putBoolean(KEY, true);
        data.putInt(COUNT_KEY, n);
        rod.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
        OrbitalCannon.appearance(rod, NAME);
        ItemCaps.writeMarkedLore.accept(rod, lore(n));
        return rod;
    }

    public static String[] lore(int count) {
        return new String[]{"狼群 ×" + count + "（狼铠 · 力量II / 速度II / 抗火）", "主手右键方块 投放", "一次性 成功投放后损坏"};
    }

    public static void use(ServerPlayer player, ItemStack rod, BiPredicate<LivingEntity, LivingEntity> allied, BiConsumer<ServerPlayer, String> notice) {
        OrbitalCannon.appearance(rod, NAME);
        if (!(player.pick(RANGE, 0, false) instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
            notice.accept(player, OrbitalCannon.AIM_HINT);
            return;
        }
        int n = count(rod), spawned = launch(player.level(), player, hit.getBlockPos(), n, allied);
        if (spawned == 0) return;
        OrbitalCannon.consume(player, rod);
        ModLog.LOG.info("[wolf-cannon] {} dropped {} / {} wolves at {}", player.getName().getString(), spawned, n, hit.getBlockPos());
    }

    /** AutoSkills.ABILITIES 与钓竿共用；target = 被瞄准的方块；返回生成数 */
    public static int launch(ServerLevel world, LivingEntity shooter, BlockPos target, int count, BiPredicate<LivingEntity, LivingEntity> allied) {
        int n = clamp(count), spawned = 0;
        double cx = target.getX() + 0.5, cz = target.getZ() + 0.5;
        LivingEntity enemy = enemy(world, shooter, new Vec3(cx, target.getY() + 1, cz), allied);
        for (int i = 0; i < n; i++) {
            double r = RING_MIN + (RING_MAX - RING_MIN) * (n == 1 ? 0 : (double) i / (n - 1));
            double a = i * 2.399963229728653;
            double x = cx + r * Math.cos(a), z = cz + r * Math.sin(a);
            Wolf wolf = EntityType.WOLF.create(world, EntitySpawnReason.MOB_SUMMONED);
            if (wolf == null) continue;
            wolf.snapTo(x, standY(world, BlockPos.containing(x, target.getY() + 1, z)), z, (float) Math.toDegrees(a), 0);
            if (shooter instanceof Player player) {
                wolf.setOwner(player);
                wolf.setTame(true, true);
                wolf.setHealth(wolf.getMaxHealth());
            }
            wolf.setBodyArmorItem(new ItemStack(Items.WOLF_ARMOR));
            wolf.addEffect(new MobEffectInstance(MobEffects.STRENGTH, BUFF_TICKS, 1));
            wolf.addEffect(new MobEffectInstance(MobEffects.SPEED, BUFF_TICKS, 1));
            wolf.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, BUFF_TICKS, 0));
            wolf.addTag(TAG);
            if (!world.addFreshEntity(wolf)) { wolf.discard(); continue; }
            if (enemy != null) wolf.setTarget(enemy);
            spawned++;
        }
        return spawned;
    }

    /** 从落点那一格上下找脚下有碰撞、身体两格无碰撞的高度；都没有用原高度 */
    static double standY(ServerLevel world, BlockPos at) {
        for (int d = 0; d <= STAND_SEARCH * 2; d++) {
            int dy = (d + 1) / 2 * (d % 2 == 0 ? -1 : 1);
            BlockPos feet = at.above(dy);
            if (clear(world, feet) && clear(world, feet.above()) && !clear(world, feet.below())) return feet.getY();
        }
        return at.getY();
    }

    private static boolean clear(ServerLevel world, BlockPos pos) {
        return world.getBlockState(pos).getCollisionShape(world, pos).isEmpty();
    }

    /** §3 立即索敌：落点 SEEK 格内最近的合法敌人 */
    static LivingEntity enemy(ServerLevel world, LivingEntity shooter, Vec3 centre, BiPredicate<LivingEntity, LivingEntity> allied) {
        return world.getEntitiesOfClass(LivingEntity.class, new AABB(centre, centre).inflate(SEEK), e -> legal(shooter, e, allied) && e.distanceToSqr(centre) <= SEEK * SEEK)
                .stream().min(Comparator.comparingDouble(e -> e.distanceToSqr(centre))).orElse(null);
    }

    static boolean legal(LivingEntity shooter, LivingEntity e, BiPredicate<LivingEntity, LivingEntity> allied) {
        if (e == shooter || !e.isAlive() || e.getTags().contains(TAG)) return false;
        if (shooter != null && allied.test(shooter, e)) return false;
        if (e instanceof TamableAnimal pet && shooter != null && pet.isOwnedBy(shooter)) return false;
        if (e instanceof Player p) return TargetMode.permitsCombat(p);
        return e instanceof Enemy;
    }
}
