package io.github.noncontextual.playerecho.boot;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.platform.MixinGate;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/** fakesoldiers.mixins.json 与 fakesoldiers.tickprof.mixins.json 的插件：按 MixinGate 跳过普通安装用不上的 mixin，开服日志里列出跳过了哪些 */
public final class MixinGatePlugin implements IMixinConfigPlugin {
    /** 加载器给的环境（META-INF/services）；取不到时按普通安装：非开发环境、没装别的 mod */
    private static final MixinGate.Env ENV = java.util.ServiceLoader.load(MixinGate.Env.class, MixinGatePlugin.class.getClassLoader()).findFirst()
            .orElseGet(() -> new MixinGate.Env() {
                @Override
                public boolean dev() {
                    return false;
                }

                @Override
                public boolean modLoaded(String id) {
                    return false;
                }

                @Override
                public String property(String key) {
                    return SwitchRegistry.property(key);
                }
            });

    private String config;
    /** shouldApplyMixin 按（目标, mixin）对调用：多目标的 mixin 会问多次，按类名去重 */
    private final Set<String> applied = new java.util.LinkedHashSet<>(), skipped = new java.util.LinkedHashSet<>();

    @Override
    public void onLoad(String mixinPackage) {
        config = mixinPackage;
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        boolean on = MixinGate.apply(mixinClassName, ENV);
        if (on) applied.add(mixinClassName);
        else skipped.add(mixinClassName.substring(mixinClassName.lastIndexOf('.') + 1));
        return on;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
        io.github.noncontextual.playerecho.brain.core.ModLog.LOG.info("[mixin] {}: {} classes applied, {} skipped {}", config, applied.size(), skipped.size(), skipped);
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }
}
