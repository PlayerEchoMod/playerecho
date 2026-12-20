package io.github.noncontextual.playerecho.weapons;

import io.github.noncontextual.playerecho.brain.mech.ItemCaps;
import io.github.noncontextual.playerecho.brain.mt.MtWorld;

import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.data.JsonReq;
import com.google.gson.JsonObject;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import java.util.ArrayList;
import java.util.List;

/** Wemmbu 轨道炮（design/orbital_wolf_cannon_1124.md §1、§2）：Stab Shot / Nuke Shot，全是原版 TNT，手感对齐地图 orbital_strike_improved 数据包 */
public final class OrbitalCannon {
    static final String KEY = "playerecho_orbital_cannon";
    public static final String STAB = "stab", NUKE = "nuke";
    public static final String STAB_NAME = "Stab Shot", NUKE_NAME = "Nuke Shot";
    /** 只作识别（测试数 TNT），不改原版行为 */
    public static final String TAG = "playerecho.orbital_cannon";
    static final String AIM_HINT = "请对准目标方块";
    public static final int RANGE = 200;
    /** §2 Stab：目标列 targetY-100..targetY+10 每格一发，静止、引信 2，同一 tick 生成（地图 orbital_strike_improved 数据包） */
    public static final int STAB_BELOW = 100, STAB_ABOVE = 10, STAB_FUSE = 2;

    /** §2 Nuke，NUKE10_1213：fakesoldiers/orbital_cannon.json nuke */
    public record NukeShape(int height, int fuse, int rings, int perRing, double speedStep, double minOffsetDeg, double maxOffsetDeg) {
        static NukeShape of(JsonObject o) {
            return new NukeShape(JsonReq.exactInteger(o, "height"), JsonReq.exactInteger(o, "fuse"), JsonReq.exactInteger(o, "rings"),
                    JsonReq.exactInteger(o, "perRing"), JsonReq.num(o, "speedStep"),
                    JsonReq.num(o, "minOffsetDeg"), JsonReq.num(o, "maxOffsetDeg"));
        }
    }

    private static final class Data {
        static final NukeShape NUKE = NukeShape.of(JsonReq.object(JsonReq.resource("/fakesoldiers/orbital_cannon.json"), "nuke"));
    }

    public static NukeShape nuke() {
        return Data.NUKE;
    }

    /** BLASTSAFE1213（design §4）：原版 TNT 威力 4，伤害半径 2 × 威力 */
    public static final double TNT_BLAST = 8;
    static final double TNT_GRAVITY = 0.04, TNT_DRAG = 0.98, TNT_GROUND_FRICTION = 0.7;

    /** BLASTSAFE1213 */
    public static int detonationTick(String mode) {
        return NUKE.equals(mode) ? nuke().fuse() : STAB_FUSE;
    }

    /** BLASTSAFE1213：最外环起爆时离中心的水平距离，原版 PrimedTnt 运动、落在目标方块顶面 */
    public static double nukeReach() {
        NukeShape s = nuke();
        double v = s.speedStep() * s.rings(), vy = 0, h = s.height() - 1, x = 0;
        for (int t = 0; t < s.fuse(); t++) {
            vy -= TNT_GRAVITY;
            boolean ground = h + vy <= 0;
            h = Math.max(0, h + vy);
            x += v;
            v *= TNT_DRAG;
            vy *= TNT_DRAG;
            if (ground) { v *= TNT_GROUND_FRICTION; vy = 0; }
        }
        return x;
    }

    /** BLASTSAFE1213：起爆那一 tick 身在何处是否炸不到；dx / dz = 离目标方块中心的水平偏移，dy = 高出目标方块顶面，aboveGround = 高出自己脚下地面 */
    public static boolean clearOf(String mode, double dx, double dy, double dz, double aboveGround) {
        double h = Math.hypot(dx, dz);
        if (NUKE.equals(mode)) return aboveGround > TNT_BLAST || h > nukeReach() + TNT_BLAST;
        return h > TNT_BLAST || dy > STAB_ABOVE + TNT_BLAST;
    }

    private OrbitalCannon() {}

    /** 一次打击：计划发数、已生成发数（测试读） */
    public static final class Strike {
        public final String mode;
        public final int planned;
        public int spawned;

        Strike(String mode, int planned) {
            this.mode = mode;
            this.planned = planned;
        }
    }

    public static Strike last;

    public static void register() {
    }

    public static boolean isRod(ItemStack stack) {
        return stack.is(Items.FISHING_ROD) && stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().contains(KEY);
    }

    public static String mode(ItemStack stack) {
        return normalize(stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getStringOr(KEY, STAB));
    }

    static String normalize(String mode) {
        return NUKE.equals(mode) ? NUKE : STAB;
    }

    static String name(String mode) {
        return NUKE.equals(mode) ? NUKE_NAME : STAB_NAME;
    }

    public static ItemStack rod(String mode) {
        String m = normalize(mode);
        ItemStack rod = new ItemStack(Items.FISHING_ROD);
        rod.set(DataComponents.MAX_DAMAGE, 64);
        rod.setDamageValue(60);
        CompoundTag data = new CompoundTag();
        data.putString(KEY, m);
        rod.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
        appearance(rod);
        ItemCaps.writeMarkedLore.accept(rod, lore(m));
        return rod;
    }

    public static final String KIT_BOX_NAME = "Orbital Strike Cannons";
    public static final int KIT_STAB = 3, KIT_NUKE = 3, BOX_STAB = 14, BOX_NUKE = 13;

    /** 同 MobOrbital.appearance */
    public static boolean appearance(ItemStack rod) {
        return appearance(rod, name(mode(rod)));
    }

    public static boolean appearance(ItemStack rod, String label) {
        boolean changed = false;
        var name = Component.literal(label);
        if (!name.equals(rod.get(DataComponents.CUSTOM_NAME))) { rod.set(DataComponents.CUSTOM_NAME, name); changed = true; }
        if (!rod.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY).isEmpty()) { rod.remove(DataComponents.ENCHANTMENTS); changed = true; }
        if (rod.has(DataComponents.ENCHANTMENT_GLINT_OVERRIDE)) { rod.remove(DataComponents.ENCHANTMENT_GLINT_OVERRIDE); changed = true; }
        return changed;
    }

    public static String[] lore(String mode) {
        return new String[]{NUKE.equals(mode) ? "模式 核爆炮（同心环洗地）" : "模式 穿刺炮（垂直钻地）", "主手右键方块 呼叫打击", "一次性 成功发射后损坏"};
    }

    public static void use(ServerPlayer player, ItemStack rod, java.util.function.BiConsumer<ServerPlayer, String> notice) {
        appearance(rod);
        BlockPos aimed = aimedBlock(player, player.getEyePosition(0), player.getViewVector(0), RANGE);
        if (aimed == null) {
            notice.accept(player, AIM_HINT);
            return;
        }
        Strike s = launch(player.level(), player, aimed, mode(rod));
        consume(player, rod);
        ModLog.LOG.info("[orbital-cannon] {} fired {} at {}", player.getName().getString(), s.mode, aimed);
    }

    /** 钓竿打到的方块（同 Entity.pick 不含流体）：从 eye 沿 dir 射 range 格，没打到方块为 null。真人与 Bot（CannonRods）同一条（C21） */
    public static BlockPos aimedBlock(net.minecraft.world.entity.Entity shooter, net.minecraft.world.phys.Vec3 eye, net.minecraft.world.phys.Vec3 dir, double range) {
        if (dir.lengthSqr() < 1.0E-8) return null;
        BlockHitResult hit = MtWorld.raycast(shooter.level(), new net.minecraft.world.level.ClipContext(eye, eye.add(dir.normalize().scale(range)),
                net.minecraft.world.level.ClipContext.Block.OUTLINE, net.minecraft.world.level.ClipContext.Fluid.NONE, shooter));
        return hit.getType() == HitResult.Type.BLOCK ? hit.getBlockPos() : null;
    }

    /** §1：一次性，非创造模式成功发射后损坏（狼炮共用） */
    static void consume(Player player, ItemStack rod) {
        if (player.isCreative()) return;
        rod.shrink(1);
        var world = player.level();
        world.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.ITEM_BREAK, SoundSource.PLAYERS, 0.8f, 0.8f + world.random.nextFloat() * 0.4f);
    }

    /** §2 Nuke 生成高度 */
    static int launchY(ServerLevel world, BlockPos target) {
        return Math.min(world.getMaxY() - 2, target.getY() + nuke().height());
    }

    /** AutoSkills.ABILITIES 与钓竿共用；target = 被瞄准的方块。两种模式都在本 tick 全部生成 */
    public static Strike launch(ServerLevel world, LivingEntity shooter, BlockPos target, String mode) {
        String m = normalize(mode);
        double cx = target.getX() + 0.5, cz = target.getZ() + 0.5;
        world.playSound(null, cx, target.getY() + 1, cz, SoundEvents.SHIELD_BREAK, SoundSource.MASTER, 1f, 1f);
        Strike s;
        if (NUKE.equals(m)) {
            NukeShape shape = nuke();
            List<double[]> vs = nukeVelocities(shape, world.random);
            s = new Strike(m, vs.size());
            double y = launchY(world, target);
            for (double[] v : vs) spawn(world, shooter, cx, y, cz, v[0], v[1], v[2], shape.fuse(), s);
        } else {
            List<Integer> ys = stabYs(world.getMinY(), world.getMaxY(), target.getY());
            s = new Strike(m, ys.size());
            for (int y : ys) spawn(world, shooter, cx, y, cz, 0, 0, 0, STAB_FUSE, s);
        }
        last = s;
        return s;
    }

    private static void spawn(ServerLevel world, LivingEntity shooter, double x, double y, double z, double vx, double vy, double vz, int fuse, Strike s) {
        PrimedTnt tnt = new PrimedTnt(world, x, y, z, shooter);
        tnt.setDeltaMovement(vx, vy, vz);
        tnt.setFuse(fuse);
        tnt.addTag(TAG);
        if (world.addFreshEntity(tnt)) s.spawned++;
    }

    /** §2 Stab：targetY-100..targetY+10 中严格位于 (bottom, top) 之间的高度，自下而上 */
    public static List<Integer> stabYs(int bottom, int top, int targetY) {
        List<Integer> out = new ArrayList<>();
        for (int dy = -STAB_BELOW; dy <= STAB_ABOVE; dy++) {
            int y = targetY + dy;
            if (y > bottom && y < top) out.add(y);
        }
        return out;
    }

    /** §2 Nuke，NUKE10_1213 */
    static List<double[]> nukeVelocities(NukeShape s, RandomSource random) {
        List<double[]> out = new ArrayList<>(1 + s.rings() * s.perRing());
        out.add(new double[]{0, 0, 0});
        double stepDeg = 360.0 / s.perRing();
        for (int r = 1; r <= s.rings(); r++) {
            double speed = s.speedStep() * r;
            for (int j = 0; j < s.perRing(); j++) {
                double offset = s.minOffsetDeg() + random.nextDouble() * (s.maxOffsetDeg() - s.minOffsetDeg());
                double a = Math.toRadians(stepDeg * j + (random.nextBoolean() ? offset : -offset));
                out.add(new double[]{speed * Math.cos(a), 0, speed * Math.sin(a)});
            }
        }
        return out;
    }

    /** 停服前（STOPPING），RuntimeState 按登记顺序调（AG1128 R6 S-T1） */
    public static void runtimeStopping(net.minecraft.server.MinecraftServer server) {
        last = null;
    }
}
