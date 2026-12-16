package io.github.noncontextual.playerecho.mixin;

import net.minecraft.server.level.ServerPlayerGameMode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 服务端挖掘状态：START 之后、完成或放弃之前为真，对应客户端 ClientPlayerInteractionManager.isBreakingBlock */
@Mixin(ServerPlayerGameMode.class)
public interface ServerPlayerInteractionManagerAccessor {
    @Accessor("isDestroyingBlock")
    boolean fakesoldiers$mining();
}
