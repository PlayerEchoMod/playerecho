package io.github.noncontextual.playerecho.bot;

import com.mojang.authlib.GameProfile;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.portal.TeleportTransition;

/**
 * 本模组的兵（docs/design/neoforge_port_p2_botplayer.md §3.1）：没有客户端的 ServerPlayer，只由 BotSpawner 造。
 * 行为照 Carpet 1.4.194 的 EntityPlayerMPFake（同文 §2），不用 Carpet 的动作包与 shadow
 */
public class BotPlayer extends ServerPlayer {
    private final String displayName;

    public BotPlayer(MinecraftServer server, ServerLevel level, GameProfile profile, ClientInformation info) {
        this(server, level, profile, info, null);
    }

    BotPlayer(MinecraftServer server, ServerLevel level, GameProfile profile, ClientInformation info, String displayName) {
        super(server, level, profile, info);
        this.displayName = displayName;
    }

    /** PlayerList.respawn 换掉的那次构造（PlayerListBotMixin） */
    public BotPlayer respawn(MinecraftServer server, ServerLevel level, GameProfile profile, ClientInformation info) {
        return new BotPlayer(server, level, profile, info, displayName);
    }

    @Override
    public Component getName() {
        return displayName == null ? super.getName() : Component.literal(displayName);
    }

    @Override
    public Component getTabListDisplayName() {
        return displayName == null ? super.getTabListDisplayName() : Component.literal(displayName);
    }

    @Override
    public void tick() {
        zza = 0;
        xxa = 0;
        if (level().getServer().getTickCount() % 10 == 0) {
            connection.resetPosition();
            level().getChunkSource().move(this);
        }
        super.tick();
        doTick();
    }

    /** 下线：延到 tick 间隙（duplicate_login 除外），同 Carpet 的 kill(Component) */
    public void despawn(Component reason) {
        shakeOff();
        if (reason.getContents() instanceof TranslatableContents t && "multiplayer.disconnect.duplicate_login".equals(t.getKey())) {
            connection.onDisconnect(new DisconnectionDetails(reason));
            return;
        }
        MinecraftServer server = level().getServer();
        server.schedule(new TickTask(server.getTickCount(), () -> {
            // 补血要等到这时：原版在 die 之后才用剩余血量算击杀者的「造成伤害」，提前补满会让他倒扣 20 点
            if (isDeadOrDying()) setHealth(20);
            connection.onDisconnect(new DisconnectionDetails(reason));
        }));
    }

    @Override
    public void kill(ServerLevel level) {
        fell = true;
        despawn(Component.literal("Killed"));
    }

    @Override
    protected void onBelowWorld() {
        if (isAlive()) hurtServer(level(), damageSources().fellOutOfWorld(), Float.MAX_VALUE);
    }

    /** 死了（含 /kill），或信物触发坠虚空后送走：退出行按阵亡算（BotJoinLines.quietLeft） */
    public boolean fell;

    @Override
    public void die(DamageSource cause) {
        fell = true;
        shakeOff();
        super.die(cause);
        foodData = new FoodData();
        despawn(getCombatTracker().getDeathMessage());
    }

    @Override
    public net.minecraft.world.entity.item.ItemEntity drop(net.minecraft.world.item.ItemStack stack, boolean scatter, boolean traceItem) {
        var item = super.drop(stack, scatter, traceItem);
        if (item instanceof BotDrop drop) drop.fakesoldiers$botDrop();
        return item;
    }

    private void shakeOff() {
        if (getVehicle() instanceof Player) stopRiding();
        for (Entity passenger : getIndirectPassengers()) if (passenger instanceof Player) passenger.stopRiding();
    }

    @Override
    public ServerPlayer teleport(TeleportTransition transition) {
        super.teleport(transition);
        if (wonGame) connection.handleClientCommand(new ServerboundClientCommandPacket(ServerboundClientCommandPacket.Action.PERFORM_RESPAWN));
        if (connection.player.isChangingDimension()) connection.player.hasChangedDimension();
        return connection.player;
    }

    @Override
    public String getIpAddress() {
        return "127.0.0.1";
    }

    @Override
    public boolean allowsListing() {
        return false;
    }

    @Override
    public void onEquipItem(EquipmentSlot slot, ItemStack from, ItemStack to) {
        if (!isUsingItem()) super.onEquipItem(slot, from, to);
    }

    @Override
    public boolean startRiding(Entity vehicle, boolean force, boolean sendEvent) {
        if (!super.startRiding(vehicle, force, sendEvent)) return false;
        if (vehicle instanceof AbstractBoat) {
            yRotO = vehicle.getYRot();
            setYRot(vehicle.getYRot());
            setYHeadRot(vehicle.getYRot());
        }
        return true;
    }

    /** 玩家列表里的模型部件全开（Carpet 上线后写 0x7f）；BotSpawner 在 placeNewPlayer 前后各写一次，ADD_PLAYER 就带着帽子层 */
    void showAllModelParts() {
        entityData.set(DATA_PLAYER_MODE_CUSTOMISATION, (byte) 0x7f);
    }

    /** Carpet createFake 上线后那一串里要用 protected 成员的一步 */
    void revive() {
        setHealth(20);
        unsetRemoved();
    }
}
