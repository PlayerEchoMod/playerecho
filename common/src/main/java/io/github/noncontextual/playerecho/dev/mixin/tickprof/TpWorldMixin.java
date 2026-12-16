package io.github.noncontextual.playerecho.dev.mixin.tickprof;

import io.github.noncontextual.playerecho.dev.TickProf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.BooleanSupplier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;

/** 整 tick 画像 §2.2：一个世界的 tick 与其中的计划刻、实体循环（逐实体按类别）、方块实体、实体管理、方块事件、刷怪器 */
@Mixin(ServerLevel.class)
public abstract class TpWorldMixin {
    @Inject(method = "tick", at = @At("HEAD"))
    private void playerecho$worldBegin(BooleanSupplier keepTicking, CallbackInfo ci) {
        if (!TickProf.on) return;
        TickProf.begin(TickProf.WORLD);
        TickProf.begin(TickProf.dimCol((ServerLevel) (Object) this));
    }

    @Inject(method = "tick", at = @At("RETURN"))
    private void playerecho$worldEnd(BooleanSupplier keepTicking, CallbackInfo ci) {
        if (!TickProf.on) return;
        TickProf.end(TickProf.dimCol((ServerLevel) (Object) this));
        TickProf.end(TickProf.WORLD);
    }

    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/ticks/LevelTicks;tick(JILjava/util/function/BiConsumer;)V"))
    private void playerecho$schedBegin(BooleanSupplier keepTicking, CallbackInfo ci) {
        if (TickProf.on) TickProf.begin(TickProf.SCHED);
    }

    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/ticks/LevelTicks;tick(JILjava/util/function/BiConsumer;)V", shift = At.Shift.AFTER))
    private void playerecho$schedEnd(BooleanSupplier keepTicking, CallbackInfo ci) {
        if (TickProf.on) TickProf.end(TickProf.SCHED);
    }

    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/entity/EntityTickList;forEach(Ljava/util/function/Consumer;)V"))
    private void playerecho$entitiesBegin(BooleanSupplier keepTicking, CallbackInfo ci) {
        if (TickProf.on) TickProf.begin(TickProf.ENTITIES);
    }

    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/entity/EntityTickList;forEach(Ljava/util/function/Consumer;)V", shift = At.Shift.AFTER))
    private void playerecho$entitiesEnd(BooleanSupplier keepTicking, CallbackInfo ci) {
        if (TickProf.on) TickProf.end(TickProf.ENTITIES);
    }

    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;tickBlockEntities()V"))
    private void playerecho$beBegin(BooleanSupplier keepTicking, CallbackInfo ci) {
        if (TickProf.on) TickProf.begin(TickProf.BLOCKENTITIES);
    }

    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;tickBlockEntities()V", shift = At.Shift.AFTER))
    private void playerecho$beEnd(BooleanSupplier keepTicking, CallbackInfo ci) {
        if (TickProf.on) TickProf.end(TickProf.BLOCKENTITIES);
    }

    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/entity/PersistentEntitySectionManager;tick()V"))
    private void playerecho$emBegin(BooleanSupplier keepTicking, CallbackInfo ci) {
        if (TickProf.on) TickProf.begin(TickProf.ENTITYMGR);
    }

    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/entity/PersistentEntitySectionManager;tick()V", shift = At.Shift.AFTER))
    private void playerecho$emEnd(BooleanSupplier keepTicking, CallbackInfo ci) {
        if (TickProf.on) TickProf.end(TickProf.ENTITYMGR);
    }

    @Inject(method = "tickNonPassenger", at = @At("HEAD"))
    private void playerecho$entityBegin(Entity e, CallbackInfo ci) {
        if (TickProf.on) TickProf.beginEntity(e);
    }

    @Inject(method = "tickNonPassenger", at = @At("RETURN"))
    private void playerecho$entityEnd(Entity e, CallbackInfo ci) {
        if (TickProf.on) TickProf.endEntity();
    }

    @Inject(method = "runBlockEvents", at = @At("HEAD"))
    private void playerecho$blockEventsBegin(CallbackInfo ci) {
        if (TickProf.on) TickProf.begin(TickProf.BLOCKEVENTS);
    }

    @Inject(method = "runBlockEvents", at = @At("RETURN"))
    private void playerecho$blockEventsEnd(CallbackInfo ci) {
        if (TickProf.on) TickProf.end(TickProf.BLOCKEVENTS);
    }

    @Inject(method = "tickCustomSpawners", at = @At("HEAD"))
    private void playerecho$spawnersBegin(boolean spawnMonsters, CallbackInfo ci) {
        if (TickProf.on) TickProf.begin(TickProf.SPAWNERS);
    }

    @Inject(method = "tickCustomSpawners", at = @At("RETURN"))
    private void playerecho$spawnersEnd(boolean spawnMonsters, CallbackInfo ci) {
        if (TickProf.on) TickProf.end(TickProf.SPAWNERS);
    }
}
