package io.github.noncontextual.playerecho.platform.fabric;

import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

/**
 * 客户端右键物品的结果：Fabric 的 UseItemCallback 只在 SUCCESS（会挥手）时把这一下发给服务端，CONSUME（不挥手）不发，
 * 这里补发。右键方块、实体不走这里，Fabric 照发
 */
final class ClientUse {
    private ClientUse() {}

    static InteractionResult sent(Player player, Level world, InteractionHand hand, InteractionResult result) {
        if (world.isClientSide() && result == InteractionResult.CONSUME) Link.send(player, hand);
        return result;
    }

    /** 只在客户端加载 */
    private static final class Link {
        static void send(Player player, InteractionHand hand) {
            var connection = Minecraft.getInstance().getConnection();
            if (connection != null) connection.send(new ServerboundUseItemPacket(hand, 0, player.getYRot(), player.getXRot()));
        }
    }
}
