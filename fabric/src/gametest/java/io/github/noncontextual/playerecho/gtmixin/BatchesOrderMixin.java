package io.github.noncontextual.playerecho.gtmixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import io.github.noncontextual.playerecho.GameTestOrder;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import net.minecraft.gametest.framework.GameTestBatch;
import net.minecraft.gametest.framework.GameTestBatchFactory;
import net.minecraft.server.level.ServerLevel;

/**
 * 只在测试服：-Dfakesoldiers.gtOrder=&lt;文件&gt;（每行一个 test environment 路径，如 ac_bridge_6）时只跑列出的 environment、按列出的顺序跑。
 * 原版按 environment 分组用的是 HashMap（键是注册表条目的身份哈希），整套的顺序每次启动都不同；查"只在整套里失败"时按日志里的顺序重放、二分前序。
 * 不给文件时按 environment id 排序（determinism.md §4），整套顺序不再随身份哈希变
 */
@Mixin(GameTestBatchFactory.class)
public abstract class BatchesOrderMixin {
    @Inject(method = "divideIntoBatches", at = @At("RETURN"), cancellable = true)
    private static void fakesoldiers$order(Collection<?> instances, GameTestBatchFactory.TestDecorator decorator, ServerLevel world, CallbackInfoReturnable<List<GameTestBatch>> cir) {
        String file = System.getProperty("fakesoldiers.gtOrder");
        if (file == null) {
            // 没给顺序文件：按 environment id 排（稳定排序，同一 environment 的几批保持原序）。原版的分组表按身份哈希排，
            // 无关的代码改动就会换掉整套的先后、换掉每个测试之前留下的全局状态（docs/design/determinism.md §4）
            List<GameTestBatch> sorted = new ArrayList<>(cir.getReturnValue());
            // 跨 JVM 的分段测试（*_restart_*：prepare 故意留下进行中的闸门日志 / 补给任务 / 隐身记录给下一个进程）排在最后：同一 JVM 的整套里它们留下的
            // 全局状态不再落到排在后面的测试头上（red_ledger 第二轮：ac_gate_restart_prepare 按字母排在 ac_leader_v2_gate_recovery 前，
            // 后者开场「no live gate may own journal records」）。分段脚本给顺序文件，不走这里
            sorted.sort(java.util.Comparator.<GameTestBatch, Boolean>comparing(b -> b.environment().unwrapKey().map(k -> k.identifier().getPath().contains("_restart_")).orElse(false))
                    .thenComparing(b -> b.environment().unwrapKey().map(k -> k.identifier().toString()).orElse("")));
            cir.setReturnValue(sorted);
            return;
        }
        try {
            cir.setReturnValue(GameTestOrder.select(Path.of(file), cir.getReturnValue(),
                    b -> b.environment().unwrapKey().map(k -> k.identifier().getPath()).orElse("")));
        } catch (java.io.IOException e) {
            throw new IllegalStateException("gtOrder " + file, e);
        }
    }
}
