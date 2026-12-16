package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.input.CritFixCompat;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * PlayerEntity.attack 的暴击布尔（第 3 个 boolean 局部变量 bl3 = bl && isCriticalHit(target)）：Crit Fix（priority 1100）在同一个 STORE 后改写它。
 * 同一 STORE 后的注入按应用顺序依次接在后面（带 jar 运行 -Dmixin.debug.export 导出的字节码核对：priority 1000 时本回调排在它前面、被它盖掉），
 * 所以取比它高的 priority，最后一个跑（AC-ENV-3）。
 */
@Mixin(value = Player.class, priority = 1200)
public abstract class CritFixAttackMixin {
    @Shadow
    private boolean canCriticalAttack(Entity target) {
        throw new AssertionError();
    }

    @ModifyVariable(method = "attack", at = @At("STORE"), ordinal = 2)
    private boolean fakesoldiers$vanillaCrit(boolean crit, Entity target, @Local(ordinal = 0) boolean charged) {
        return CritFixCompat.undoTarget((Player) (Object) this) ? charged && canCriticalAttack(target) : crit;
    }
}
