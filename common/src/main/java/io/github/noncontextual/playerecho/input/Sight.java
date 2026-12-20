package io.github.noncontextual.playerecho.input;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.component.AttackRange;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** 准星：看向哪、准星下是什么、够不够得着、挡在前面的能不能先清掉 */
public final class Sight {
    private Sight() {}

    /** 从眼睛看向 at 的 yaw / pitch（原版约定） */
    public static float[] rotationTo(ServerPlayer p, Vec3 at) {
        Vec3 d = at.subtract(p.getEyePosition());
        double h = Math.sqrt(d.x * d.x + d.z * d.z);
        return new float[]{(float) Ballistics.yawTo(d.x, d.z), Mth.clamp((float) -Math.toDegrees(Math.atan2(d.y, h)), -90f, 90f)};
    }

    /** 朝向换成 (yaw, pitch) 时的准星；判定完恢复原朝向。准星射线用 getRotationVec(1)，LivingEntity 取的是 headYaw，所以一起换 */
    public static HitResult crosshairAt(ServerPlayer p, float yaw, float pitch) {
        return crosshairAt(p, yaw, pitch, p.getActiveItem().get(DataComponents.ATTACK_RANGE));
    }

    static HitResult crosshairAt(ServerPlayer p, float yaw, float pitch, AttackRange range) {
        float y0 = p.getYRot(), h0 = p.getYHeadRot(), x0 = p.getXRot();
        p.setYRot(yaw);
        p.setYHeadRot(yaw);
        p.setXRot(pitch);
        try {
            return crosshair(p, range);
        } finally {
            p.setYRot(y0);
            p.setYHeadRot(h0);
            p.setXRot(x0);
        }
    }

    /**
     * 容器守卫（first_principles_1104 S2-3，A12）：这个方块右键会被它自己吃掉（MenuGuard）或在本兵的意外界面屏蔽期内。
     * 不是本 mod 的兵（真人旁路）不管
     */
    static boolean menuGuarded(ServerPlayer p, BotInput in, BlockPos pos, long now) {
        return BotInput.host.unit(p) != null && (MenuGuard.banned(p, pos, now) || MenuGuard.interactive(p.level(), pos));
    }

    /** 感知用（Snapshot.self.crosshairInteractive）：此刻准星在方块触及内落在受守卫的方块上；只射方块，不扫实体 */
    public static boolean crosshairInteractive(ServerPlayer p) {
        return io.github.noncontextual.playerecho.brain.mt.MtWorld.raycast(p, p.blockInteractionRange(), false) instanceof BlockHitResult hit
                && crosshairInteractive(p, hit);
    }

    static boolean crosshairInteractive(ServerPlayer p, BlockHitResult hit) {
        if (hit.getType() != HitResult.Type.BLOCK) return false;
        BotInput in = BotInput.INPUTS.get(p.getUUID());
        return in != null && menuGuarded(p, in, hit.getBlockPos(), p.level().getServer().getTickCount());
    }

    /** 当前朝向的准星正落在 target 上（动作在转头之前执行，所以这就是下一 tick 出手时的准星） */
    public static boolean aimsAt(ServerPlayer p, Entity target) {
        return owns(crosshair(p), target);
    }

    /** aimsAt 的判据拆出来：准星结果 hit 落在 target（按 Crosshair.hitOwner 归属）上 */
    public static boolean owns(HitResult hit, Entity target) {
        return hit instanceof EntityHitResult eh && Crosshair.hitOwner(eh.getEntity()) == target;
    }

    /**
     * 准星结果 hit 停在一格可先清除的方块（{@link #clearTicks}：草 / 花 / 持剑时的蛛网）上，视线越过它、在实体触及内落在 target 画出来的碰撞箱上：原版左键先打到这一格
     * （作者 11-19「先把草劈掉再打」「敌人躲在两格的蜘蛛网里，要会用剑剪掉其中一格，然后砍」）。返回清掉它要几 tick，没有为 0。
     * 只读已算好的准星结果、一次方块状态与 target 的碰撞箱，不另做方块射线
     */
    public static int clearBefore(ServerPlayer p, HitResult hit, Entity target) {
        if (!(hit instanceof BlockHitResult b) || hit.getType() != HitResult.Type.BLOCK) return 0;
        int ticks = clearTicks(p, b.getBlockPos());
        if (ticks <= 0) return 0;
        // 已经按住在剪这一格：接着剪，不再要求射线越过它落到人身上（瞄点跟着人晃，射线擦着碰撞箱边断一 tick，松手进度就清零）
        BotInput in = BotInput.INPUTS.get(p.getUUID());
        if (in != null && in.mining.breakingAt(b.getBlockPos())) return ticks;
        Vec3 eye = p.getEyePosition(1f), end = eye.add(p.getViewVector(1f).scale(p.entityInteractionRange()));
        for (AABB box : CROSSHAIR.hitBoxes(p, target)) if (box.contains(eye) || box.clip(eye, end).isPresent()) return ticks;
        return 0;
    }

    /** 草花一下清掉；蛛网按当前主手和姿态判断，落地后重评。换工具仍由近战技能决定。 */
    public static int clearTicks(ServerPlayer p, BlockPos at) {
        net.minecraft.world.level.Level w = p.level();
        net.minecraft.world.level.BlockGetter v = io.github.noncontextual.playerecho.brain.core.MtGuard.onWorker() ? io.github.noncontextual.playerecho.brain.mt.ChunkView.of(w) : w;
        net.minecraft.world.level.block.state.BlockState s = v.getBlockState(at);
        if (McBlockGrid.cuttable(s)) return 1;
        if (!s.is(net.minecraft.world.level.block.Blocks.COBWEB) || p.isCreative()) return 0;
        BotInput in = BotInput.INPUTS.get(p.getUUID());
        if (in != null && in.standLock || !BotInput.host.digAllowed(p)) return 0;
        int ticks = io.github.noncontextual.playerecho.brain.control.nav.BreakSpeed.holdTicks(s.getDestroyProgress(p, v, at));
        return ticks <= io.github.noncontextual.playerecho.brain.core.WebView.QUICK_TICKS ? ticks : 0;
    }

    /** 左键一下就劈掉的植物（高草、矮草、花、蕨、枯灌木……）：PlantBlock、硬度 0、不挡路、不含水；原版生存模式 START_DESTROY_BLOCK 当场破坏 */
    static boolean cuttable(net.minecraft.world.level.Level w, BlockPos at) {
        return McBlockGrid.cuttable(io.github.noncontextual.playerecho.brain.core.MtGuard.onWorker()
                ? io.github.noncontextual.playerecho.brain.mt.ChunkView.of(w).getBlockState(at) : w.getBlockState(at));
    }

    /** S5（snapshot_on_demand.md）：同一次建快照里同一个兵的 crosshair(p) 只算一次（-Dplayerecho.snapXhairOnce，默认开） */
    /** 调试开关：false = 准星按实体当前碰撞箱判定（B1a 之前的写法，对照用；/playerecho dev seenbox） */
    public static boolean seenHitboxes = true;
    static final Crosshair CROSSHAIR = new Crosshair(p -> BotInput.active(p) != null && seenHitboxes, (player, eye, end, maxSq, reach) -> BotInput.host.traceCrosshair(player, eye, end, maxSq, reach));
    public static final boolean XHAIR_ONCE = !"false".equalsIgnoreCase(SwitchRegistry.property("playerecho.snapXhairOnce"));
    /** 当前物品的客户端准星；点击用 inputCrosshair 保存的切格前结果（docs/SKILLS.md §2.1）。 */
    public static HitResult crosshair(ServerPlayer p) {
        return crosshair(p, p.getActiveItem().get(DataComponents.ATTACK_RANGE));
    }

    public static HitResult crosshairFromOutline(ServerPlayer p, BlockHitResult blockDraft) {
        return CROSSHAIR.pick(p, p.getActiveItem().get(DataComponents.ATTACK_RANGE), blockDraft);
    }

    static HitResult inputCrosshair(ServerPlayer p) {
        BotInput in = BotInput.INPUTS.get(p.getUUID());
        return in != null && in.handlingInputs && in.tickCrosshair != null ? in.tickCrosshair : crosshair(p);
    }

    static HitResult crosshair(ServerPlayer p, AttackRange range) {
        return CROSSHAIR.pick(p, range);
    }

    public static boolean aimsAt(ServerPlayer p, Entity target, Vec3 shift) {
        return CROSSHAIR.aimsAt(p, target, shift);
    }

    public static Crosshair.ReachRead prepareReach(ServerPlayer p, LivingEntity target, double reach) {
        return CROSSHAIR.prepareReach(p, target, reach);
    }

    public static boolean inReachSeen(ServerPlayer p, Entity target, double reach) {
        return CROSSHAIR.inReachSeen(p, target, reach);
    }

    public static boolean seenBoxQuiet(ServerPlayer p, Entity e) {
        return CROSSHAIR.seenBoxQuiet(p, e);
    }

    public static AABB seenBox(ServerPlayer p, Entity e) {
        return CROSSHAIR.seenBox(p, e);
    }
}
