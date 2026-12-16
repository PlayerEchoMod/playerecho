package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.army.PerfNoAdvancements;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.ServerAdvancementManager;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * perf_1106 P3c：兵的进度追踪整个不开。原版 load（构造器末尾与 reload 调用；owner 在构造器里先于 load 赋值）= 读 world/advancements/&lt;uuid&gt;.json
 * + 发空条件成就 + beginTrackingAllAdvancements（把每条未完成成就的每个条件登记进对应 Criterion 的 progressions，含约千条配方成就的 inventory_changed）。
 * 不登记，AbstractCriterion.trigger 查 progressions 得 null 就返回（tick / location / enter_block / inventory_changed 等全部如此）。
 * grant / revoke 另外拦住：revoke 会经 beginTracking 重新登记，grant 会广播「取得进度」。
 */
@Mixin(PlayerAdvancements.class)
public abstract class PlayerAdvancementTrackerMixin {
    @Shadow
    private ServerPlayer player;

    @Inject(method = "load", at = @At("HEAD"), cancellable = true)
    private void fakesoldiers$noLoad(ServerAdvancementManager loader, CallbackInfo ci) {
        if (PerfNoAdvancements.skip(player)) ci.cancel();
    }

    @Inject(method = "save", at = @At("HEAD"), cancellable = true)
    private void fakesoldiers$noSave(CallbackInfo ci) {
        if (PerfNoAdvancements.skip(player)) ci.cancel();
    }

    @Inject(method = "flushDirty", at = @At("HEAD"), cancellable = true)
    private void fakesoldiers$noUpdate(ServerPlayer player, boolean showToast, CallbackInfo ci) {
        if (PerfNoAdvancements.skip(this.player)) ci.cancel();
    }

    @Inject(method = "award", at = @At("HEAD"), cancellable = true)
    private void fakesoldiers$noGrant(AdvancementHolder advancement, String criterion, CallbackInfoReturnable<Boolean> cir) {
        if (PerfNoAdvancements.skip(player)) cir.setReturnValue(false);
    }

    @Inject(method = "revoke", at = @At("HEAD"), cancellable = true)
    private void fakesoldiers$noRevoke(AdvancementHolder advancement, String criterion, CallbackInfoReturnable<Boolean> cir) {
        if (PerfNoAdvancements.skip(player)) cir.setReturnValue(false);
    }
}
