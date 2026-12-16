package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.bot.BotPlayer;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.injection.At;

/** p2 §3.1：被打的兵不下发击退包、不还原速度，击退留在服务端（Carpet Player_fakePlayersMixin） */
@Mixin(Player.class)
public abstract class PlayerKnockbackBotMixin {
    @ModifyExpressionValue(method = "causeExtraKnockback", at = @At(value = "FIELD", target = "Lnet/minecraft/world/entity/Entity;hurtMarked:Z", opcode = Opcodes.GETFIELD))
    private boolean fakesoldiers$botKeepsKnockback(boolean marked, @Local(argsOnly = true) Entity target) {
        return marked && !(target instanceof BotPlayer);
    }
}
