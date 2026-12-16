package io.github.noncontextual.playerecho.brain.mech;

import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/** Shares the fake player's body with client travel; the handler still owns movement acceptance and fall effects. */
public final class ClientMotion {
    private Vec3 before;
    private boolean grounded;
    private Vec3 lastPosition;
    private float lastYaw, lastPitch;
    private boolean lastGround, lastCollision;
    private int positionTicks;
    private static ServerPlayer replaying;
    private static Vec3 travelled;
    /** 定位栏更新推迟窗口里的兵（EntityWaypointMixin）与窗口里位置动过没有 */
    private static Entity deferring;
    private static boolean deferredMove;

    public static void clearRuntime() {
        replaying = null;
        travelled = null;
        deferring = null;
        deferredMove = false;
    }

    public void begin(ServerPlayer player) {
        before = player.position();
        grounded = player.onGround();
        if (lastPosition == null) lastPosition = before;
        // travel 的 setPos 与 send 里退回 tick 开头的 setPos 都不更新定位栏：终点由移动包那一次（或 endDefer）更新
        deferring = player;
        deferredMove = false;
    }

    /** EntityWaypointMixin：这次 setPos 的定位栏更新要不要推迟（推迟时记下"动过"） */
    public static boolean deferred(Entity e) {
        if (e != deferring) return false;
        deferredMove = true;
        return true;
    }

    /**
     * 结束推迟窗口（playerTick TAIL；send 发包前也会结束）：窗口里动过、之后又没有一次正常的 setPos，按现在的位置补一次更新
     *（Entity.setPos 末尾的同一组条件与调用）
     */
    public static void endDefer(ServerPlayer player) {
        if (deferring != player) return;
        deferring = null;
        if (!deferredMove) return;
        deferredMove = false;
        if (player.isRemoved() || !(player.level() instanceof ServerLevel w)) return;
        if (player.isTransmittingWaypoint()) w.getWaypointManager().updateWaypoint(player);
        if (player.isReceivingWaypoints() && player.connection != null) w.getWaypointManager().updatePlayer(player);
    }

    public void send(ServerPlayer player) {
        if (before == null || player.isPassenger() || !player.isAlive()) return;
        Vec3 after = player.position();
        // Dimension changes / teleports are server corrections, not a client movement prediction.
        if (after.distanceToSqr(before) > 100 || player.isChangingDimension()) return;
        if (!player.connection.hasClientLoaded()) return;
        boolean onGround = player.onGround();
        // ClientPlayerEntity.sendMovementPackets 66–361: threshold, heartbeat, then the four packet forms.
        boolean moved = after.distanceToSqr(lastPosition) > 2.0e-4 * 2.0e-4 || ++positionTicks >= 20;
        boolean turned = player.getYRot() != lastYaw || player.getXRot() != lastPitch;
        boolean collision = player.horizontalCollision;
        ServerboundMovePlayerPacket packet;
        if (moved && turned) packet = new ServerboundMovePlayerPacket.PosRot(after, player.getYRot(), player.getXRot(), onGround, collision);
        else if (moved) packet = new ServerboundMovePlayerPacket.Pos(after, onGround, collision);
        else if (turned) packet = new ServerboundMovePlayerPacket.Rot(player.getYRot(), player.getXRot(), onGround, collision);
        else if (onGround != lastGround || collision != lastCollision) packet = new ServerboundMovePlayerPacket.StatusOnly(onGround, collision);
        else return;
        if (moved) { lastPosition = after; positionTicks = 0; }
        if (turned) { lastYaw = player.getYRot(); lastPitch = player.getXRot(); }
        lastGround = onGround;
        lastCollision = collision;
        player.setPos(before);
        player.setOnGround(grounded);
        player.connection.resetPosition();
        // 从这里起位置变化照原版更新定位栏（reuseTravel 走到终点那一次）；onPlayerMove 半路退出、没走回终点时，定位栏停在 tick 开头的位置 = 兵的实际位置
        deferring = null;
        deferredMove = false;
        replaying = player;
        travelled = after;
        try {
            player.connection.handleMovePlayer(packet);
        } finally {
            replaying = null;
            travelled = null;
        }
    }

    public static boolean replaying(ServerPlayer player) {
        return replaying == player;
    }

    /** travel has already run collisions once. Reuse its endpoint when onPlayerMove reaches its move call. */
    public static boolean reuseTravel(ServerPlayer player) {
        if (!replaying(player)) return false;
        player.setPos(travelled);
        return true;
    }
}
