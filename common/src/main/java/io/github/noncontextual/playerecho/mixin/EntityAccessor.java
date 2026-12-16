package io.github.noncontextual.playerecho.mixin;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * 实体标志字节（着火、潜行、疾跑、游泳、隐身、发光、滑翔），输入层用来判断服务端会不会把疾跑标志同步回客户端；
 * checkWaterState：输入层照 LivingEntity.fall 结算落地前先查一次碰没碰到水（docs/DESCEND.md §2 落地水）
 */
@Mixin(Entity.class)
public interface EntityAccessor {
    @Accessor("stuckSpeedMultiplier")
    net.minecraft.world.phys.Vec3 fakesoldiers$stuckSpeed();

    @Accessor("DATA_SHARED_FLAGS_ID")
    static EntityDataAccessor<Byte> fakesoldiers$flags() {
        throw new AssertionError();
    }

    @Invoker("updateInWaterStateAndDoWaterCurrentPushing")
    void fakesoldiers$checkWaterState();
}
