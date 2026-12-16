package io.github.noncontextual.playerecho.mixin;

import net.minecraft.world.level.portal.TeleportTransition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Yarn gives the record flag getter and the passenger builder the same Java name. */
@Mixin(TeleportTransition.class)
public interface TeleportTargetAccessor {
    @Accessor("asPassenger")
    boolean playerecho$asPassengerFlag();
}
