package io.github.noncontextual.playerecho.mixin;

import net.minecraft.world.entity.projectile.hurtingprojectile.LargeFireball;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 防爆（design/blast_defence.md §3）：恶魂火球的爆炸威力（缺省 1） */
@Mixin(LargeFireball.class)
public interface FireballEntityAccessor {
    @Accessor("explosionPower")
    int playerecho$explosionPower();
}
