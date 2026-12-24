package io.github.noncontextual.playerecho.boot.fabric;

import io.github.noncontextual.playerecho.boot.PlayerEcho;
import io.github.noncontextual.playerecho.dev.TickProfEvents;
import io.github.noncontextual.playerecho.platform.fabric.FabricHooks;
import io.github.noncontextual.playerecho.platform.fabric.FabricPlatform;
import io.github.noncontextual.playerecho.world.SpokeNight;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.fabricmc.fabric.api.resource.ResourcePackActivationType;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

public final class FabricEntry implements ModInitializer {
    @Override
    public void onInitialize() {
        FabricHooks.install();
        MistPacket.install();
        TickProfEvents.foreign = () -> {
            try {
                FabricTickProfEvents.wrap();
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        };
        PlayerEcho.init();
        // 光效配色做成内置可选数据包，由 SpokeNight 开关启用 / 停用（0.8.5.1）
        ResourceManagerHelper.registerBuiltinResourcePack(Identifier.fromNamespaceAndPath(FabricPlatform.MOD_ID, SpokeNight.PACK_NAME),
                FabricLoader.getInstance().getModContainer(FabricPlatform.MOD_ID).orElseThrow(),
                Component.literal("PlayerEcho 光效配色"), ResourcePackActivationType.NORMAL);
    }
}
