package io.github.noncontextual.playerecho.boot.fabric;

import io.github.noncontextual.playerecho.platform.client.MistView;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

public final class FabricMistClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(MistPacket.TYPE, (packet, ctx) ->
                MistView.set(ctx.client().level, packet.active()));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> MistView.clear());
    }
}
