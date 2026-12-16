package io.github.noncontextual.playerecho.platform.fabric;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.platform.MixinGate;
import net.fabricmc.loader.api.FabricLoader;

/** MixinGatePlugin 的环境（neoforge_port_p3_multiloader §2.3）：META-INF/services 登记，插件阶段用 */
public final class FabricMixinEnv implements MixinGate.Env {
    @Override
    public boolean dev() {
        return FabricLoader.getInstance().isDevelopmentEnvironment();
    }

    @Override
    public boolean modLoaded(String id) {
        return FabricLoader.getInstance().isModLoaded(id);
    }

    @Override
    public String property(String key) {
        return SwitchRegistry.property(key);
    }
}
