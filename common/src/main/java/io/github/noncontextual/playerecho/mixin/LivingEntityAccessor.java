package io.github.noncontextual.playerecho.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.List;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.world.entity.LivingEntity;

/** Read the same particle list synchronized to a client, without exposing the target's effects. */
@Mixin(LivingEntity.class)
public interface LivingEntityAccessor {
    @Invoker("canGlide") boolean fakesoldiers$canGlide();
    @Invoker("goDownInWater") void fakesoldiers$knockDownwards();

    @Accessor("DATA_EFFECT_PARTICLES")
    static EntityDataAccessor<List<ParticleOptions>> fakesoldiers$potionSwirls() {
        throw new AssertionError();
    }
}
