package io.github.noncontextual.playerecho.dev.mixin.tickprof;

import io.github.noncontextual.playerecho.dev.TickProf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.selector.EntitySelector;

/** 整 tick 画像 §2.2：命令里的实体选择器（@a / @e / @p …）求值；命令方块、数据包函数、/execute 里的都算 */
@Mixin(EntitySelector.class)
public abstract class TpSelectorMixin {
    @Inject(method = {"findEntities(Lnet/minecraft/commands/CommandSourceStack;)Ljava/util/List;",
            "findPlayers(Lnet/minecraft/commands/CommandSourceStack;)Ljava/util/List;"}, at = @At("HEAD"))
    private void playerecho$begin(CommandSourceStack source, CallbackInfoReturnable<List<?>> cir) {
        if (TickProf.on) TickProf.beginSelector();
    }

    @Inject(method = {"findEntities(Lnet/minecraft/commands/CommandSourceStack;)Ljava/util/List;",
            "findPlayers(Lnet/minecraft/commands/CommandSourceStack;)Ljava/util/List;"}, at = @At("RETURN"))
    private void playerecho$end(CommandSourceStack source, CallbackInfoReturnable<List<?>> cir) {
        if (TickProf.on) TickProf.endSelector();
    }
}
