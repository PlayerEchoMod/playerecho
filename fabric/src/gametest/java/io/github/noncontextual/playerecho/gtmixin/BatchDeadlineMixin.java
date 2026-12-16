package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.GameTestLimits;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import net.minecraft.gametest.framework.GameTestBatch;
import net.minecraft.gametest.framework.GameTestBatchListener;
import net.minecraft.gametest.framework.GameTestRunner;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(GameTestServer.class)
public abstract class BatchDeadlineMixin implements GameTestBatchListener {
    @Unique private GameTestBatch playerecho$activeBatch;
    @Unique private long playerecho$batchDeadline;

    @Inject(method = "evaluateTestsToRun", at = @At("HEAD"))
    private void playerecho$validateLimits(ServerLevel world, CallbackInfoReturnable<?> cir) {
        GameTestLimits.validate(world.registryAccess());
    }

    @ModifyExpressionValue(method = "startTests", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/gametest/framework/GameTestRunner$Builder;build()Lnet/minecraft/gametest/framework/GameTestRunner;"))
    private GameTestRunner playerecho$watchBatches(GameTestRunner runner) {
        runner.addListener(this);
        return runner;
    }

    @Override
    public void testBatchStarting(GameTestBatch batch) {
        for (var test : batch.gameTestInfos()) {
            if (test.isDone()) {
                throw new IllegalStateException("Cannot start GameTest batch with already finished test " + test.id());
            }
        }
        playerecho$activeBatch = batch;
        playerecho$batchDeadline = playerecho$serverTick() + GameTestLimits.batchBudget(batch);
    }

    @Override
    public void testBatchFinished(GameTestBatch batch) {
        if (playerecho$activeBatch == batch) playerecho$activeBatch = null;
    }

    @Inject(method = "tickServer", at = @At("HEAD"))
    private void playerecho$checkDeadline(BooleanSupplier hasTime, CallbackInfo ci) {
        GameTestBatch batch = playerecho$activeBatch;
        if (batch == null || playerecho$serverTick() <= playerecho$batchDeadline) return;
        String tests = batch.gameTestInfos().stream()
                .map(test -> test.id() + " (" + GameTestLimits.state(test) + ")")
                .collect(Collectors.joining(", "));
        throw new IllegalStateException("GameTest batch " + batch.environment().getRegisteredName() + " #" + batch.index()
                + " missed its " + GameTestLimits.batchBudget(batch) + "-tick deadline: " + tests);
    }

    @Unique
    private int playerecho$serverTick() {
        return ((GameTestServer) (Object) this).getTickCount();
    }
}
