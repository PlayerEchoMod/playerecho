package io.github.noncontextual.playerecho.mixin;

import net.minecraft.world.entity.monster.Creeper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 防爆（design/blast_defence.md §3）：膨胀进度与威力（膨胀是看得见的动画；getLerpedFuseTime 是渲染用的，不在服务端读） */
@Mixin(Creeper.class)
public interface CreeperEntityAccessor {
    @Accessor("swell")
    int playerecho$currentFuseTime();

    @Accessor("maxSwell")
    int playerecho$fuseTime();

    @Accessor("explosionRadius")
    int playerecho$explosionRadius();
}
