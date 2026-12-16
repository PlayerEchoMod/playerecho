package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.platform.Hooks;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 持信物左键的输入层（leader_commands §5.4）：挥手包在 TAIL 处已回到主线程（HEAD 在网络线程上会被 forceMainThread 重排）；
 * 右键交互包（物品、方块、实体的 interact 类）在主线程上的那一遍 HEAD 记"刚右键"，之后本 tick / 下一 tick 的挥手包不当左键
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerHandSwingMixin {
    @Shadow public ServerPlayer player;

    @Inject(method = "handleAnimate", at = @At("TAIL"))
    private void fakesoldiers$airSwing(ServerboundSwingPacket packet, CallbackInfo ci) {
        if (packet.getHand() == InteractionHand.MAIN_HAND) Hooks.AIR_SWING.forEach(Hooks.Phase.DEFAULT, handler -> handler.accept(player));
    }

    @Inject(method = "handleUseItem", at = @At("HEAD"))
    private void fakesoldiers$rightItem(ServerboundUseItemPacket packet, CallbackInfo ci) {
        if (player.level().getServer().isSameThread()) Hooks.RIGHT_CLICK.forEach(Hooks.Phase.DEFAULT, handler -> handler.accept(player));
    }

    @Inject(method = "handleUseItemOn", at = @At("HEAD"))
    private void fakesoldiers$rightBlock(ServerboundUseItemOnPacket packet, CallbackInfo ci) {
        if (player.level().getServer().isSameThread()) Hooks.RIGHT_CLICK.forEach(Hooks.Phase.DEFAULT, handler -> handler.accept(player));
    }

    @Inject(method = "handleInteract", at = @At("HEAD"))
    private void fakesoldiers$rightEntity(ServerboundInteractPacket packet, CallbackInfo ci) {
        if (!player.level().getServer().isSameThread()) return;
        packet.dispatch(new ServerboundInteractPacket.Handler() {
            @Override
            public void onInteraction(InteractionHand hand) {
                Hooks.RIGHT_CLICK.forEach(Hooks.Phase.DEFAULT, handler -> handler.accept(player));
            }

            @Override
            public void onInteraction(InteractionHand hand, Vec3 pos) {
                Hooks.RIGHT_CLICK.forEach(Hooks.Phase.DEFAULT, handler -> handler.accept(player));
            }

            @Override
            public void onAttack() {
            }
        });
    }
}
