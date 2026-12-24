package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.deploy.EntryRides.Rider;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.platform.Hooks;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 吊丝入场（design/cave_kingdom_1220.md）：每人挂在一根蛛丝上，从洞顶或半空一顿一顿地垂下来，落地后丝收回去。
 * 蛛丝是方块展示实体，乘客坐在它上面；途中不决策（{@link EntryRides#riding}）
 */
public final class SilkDrop {
    private static final String TAG = "playerecho_silk";
    /** 乘客坐姿的脚底比载具低这么多（原版玩家的乘坐点） */
    private static final double SEAT = 0.6;
    private static final double SPREAD = 5, SWAY = 0.2, REEL = 0.8, OPEN_SKY = 32, SPURT = 5;
    private static final float THICK = 0.04f;
    private static final int MIN_DROP = 4, MAX_WAIT = 40, REEL_TICKS = 40, SLOW_FALL_TICKS = 100;

    private static final class Line {
        final Display.BlockDisplay silk;
        final Rider rider;
        final double drop, phase;
        final float yaw;
        final int wait, spurts, length;
        int age, spurt = -1, reeling = -1;

        Line(Display.BlockDisplay silk, Rider rider, double drop, float yaw, int wait, double speed, double phase) {
            this.silk = silk;
            this.rider = rider;
            this.drop = drop;
            this.yaw = yaw;
            this.wait = wait;
            this.phase = phase;
            this.spurts = Math.max(1, (int) Math.round(drop / SPURT));
            this.length = Math.max(1, (int) Math.ceil(drop / speed));
        }
    }

    private static final List<Line> LINES = new ArrayList<>();
    private static final Set<UUID> LIVE = new HashSet<>();

    private SilkDrop() {}

    public static void register() {
        Hooks.TICK_END.register(SilkDrop::tick);
        Hooks.ENTITY_LOAD.register((entity, world) -> {
            if (entity instanceof Display.BlockDisplay silk && silk.getTags().contains(TAG) && !LIVE.contains(silk.getUUID())) silk.discard();
        });
    }

    static boolean riding(ServerPlayer player) {
        return player.getVehicle() instanceof Display.BlockDisplay silk && LIVE.contains(silk.getUUID());
    }

    static int send(ServerLevel world, Vec3 facing, List<Rider> riders, FactionDefs.SilkRide ride) {
        int sent = 0;
        for (Rider r : riders) if (hang(world, facing, r, ride, riders.size() > 1)) sent++;
        return sent;
    }

    /** 头顶有洞顶就从洞顶垂下，丝正好够到洞顶；露天从半空垂下，丝往上伸出视野。洞太矮的直接落地 */
    private static boolean hang(ServerLevel world, Vec3 facing, Rider r, FactionDefs.SilkRide ride, boolean crowd) {
        Vec3 ground = r.ground();
        float yaw = (float) Ballistics.yawTo(facing.x - ground.x, facing.z - ground.z, Ballistics.YawFormat.TELEPORT);
        var random = GlobalRng.INSTANCE;
        int height = (int) Math.round(ride.height() + random.nextDouble() * SPREAD);
        double drop = StealthDeployment.safeDropY(world, ground, height) - ground.y;
        boolean roof = drop < height - 1;
        var silk = drop < MIN_DROP ? null : spawn(world, ground.add(0, drop + SEAT, 0), drop + (roof ? 2 - SEAT : OPEN_SKY));
        if (!EntryActions.relocate(r.player(), world, silk == null ? ground : ground.add(0, drop, 0), yaw)) {
            if (silk != null) discard(silk);
            return false;
        }
        EntryActions.conceal(r.player(), r.unit(), 0);
        EntryActions.leaveStaging(r.player(), r.unit());
        if (silk == null) return true;
        if (r.player().startRiding(silk, true, false))
            LINES.add(new Line(silk, r, drop, yaw, crowd ? random.nextInt(MAX_WAIT) : 0, ride.speed(), random.nextDouble() * Mth.TWO_PI));
        else {
            discard(silk);
            EntryRides.place(r, ground, yaw);
        }
        return true;
    }

    private static Display.BlockDisplay spawn(ServerLevel world, Vec3 at, double length) {
        var silk = new Display.BlockDisplay(EntityType.BLOCK_DISPLAY, world);
        // 展示实体的设置方法不公开，只能按存档格式读进去；读会重置坐标，所以先读后摆位
        var tag = new CompoundTag();
        tag.put("block_state", NbtUtils.writeBlockState(Blocks.WHITE_WOOL.defaultBlockState()));
        var shape = new CompoundTag();
        shape.put("translation", floats(-THICK / 2, 0, -THICK / 2));
        shape.put("scale", floats(THICK, (float) length, THICK));
        shape.put("left_rotation", floats(0, 0, 0, 1));
        shape.put("right_rotation", floats(0, 0, 0, 1));
        tag.put(Display.TAG_TRANSFORMATION, shape);
        tag.putInt(Display.TAG_POS_ROT_INTERPOLATION_DURATION, 2);
        silk.load(TagValueInput.create(ProblemReporter.DISCARDING, world.registryAccess(), tag));
        silk.snapTo(at, 0, 0);
        silk.addTag(TAG);
        LIVE.add(silk.getUUID());
        if (world.addFreshEntity(silk)) return silk;
        LIVE.remove(silk.getUUID());
        return null;
    }

    private static ListTag floats(float... values) {
        var out = new ListTag();
        for (float v : values) out.add(FloatTag.valueOf(v));
        return out;
    }

    private static void tick(MinecraftServer server) {
        LINES.removeIf(SilkDrop::advance);
    }

    /** 返回 true = 这根丝收完了 */
    private static boolean advance(Line l) {
        var silk = l.silk;
        if (silk.isRemoved()) {
            if (l.reeling < 0 && l.rider.player().isAlive()) l.rider.player().addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, SLOW_FALL_TICKS));
            LIVE.remove(silk.getUUID());
            return true;
        }
        if (l.reeling >= 0) {
            if (++l.reeling > REEL_TICKS) {
                discard(silk);
                return true;
            }
            silk.setPos(silk.position().add(0, REEL, 0));
            return false;
        }
        if (!EntryRides.aboard(l.rider, silk)) {
            l.reeling = 0;
            return false;
        }
        double p = Mth.clamp((double) (++l.age - l.wait) / l.length, 0, 1);
        if (p >= 1) {
            land(l);
            l.reeling = 0;
            return false;
        }
        int spurt = p <= 0 ? -1 : (int) (p * l.spurts);
        if (spurt != l.spurt) {
            l.spurt = spurt;
            silk.level().playSound(null, silk.getX(), silk.getY(), silk.getZ(), SoundEvents.SPIDER_STEP, SoundSource.HOSTILE, 0.6f, 1);
        }
        // 速度 = 1 − cos：每一段从停住开始、到停住结束，最后一段正好停在地上
        double turn = Mth.TWO_PI * l.spurts, fallen = p - Math.sin(turn * p) / turn, sway = SWAY * (1 - p);
        Vec3 ground = l.rider.ground();
        EntryRides.move(silk, new Vec3(ground.x + sway * Math.sin(l.age * 0.13 + l.phase),
                ground.y + SEAT + l.drop * (1 - fallen), ground.z + sway * Math.cos(l.age * 0.09 + l.phase)), 0);
        return false;
    }

    private static void land(Line l) {
        l.rider.player().stopRiding();
        EntryRides.place(l.rider, l.rider.ground(), l.yaw);
    }

    private static void discard(Display.BlockDisplay silk) {
        silk.ejectPassengers();
        silk.discard();
        LIVE.remove(silk.getUUID());
    }

    /** 停服前放下乘客、收掉蛛丝 */
    public static void runtimeStopping(MinecraftServer server) {
        for (Line l : LINES) {
            if (l.reeling < 0 && EntryRides.aboard(l.rider, l.silk)) land(l);
            discard(l.silk);
        }
        LINES.clear();
        LIVE.clear();
    }
}
