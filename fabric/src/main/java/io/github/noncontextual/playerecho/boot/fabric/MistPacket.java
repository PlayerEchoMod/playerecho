package io.github.noncontextual.playerecho.boot.fabric;

import io.github.noncontextual.playerecho.deploy.EntryScene;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

record MistPacket(boolean active) implements CustomPacketPayload {
    static final Type<MistPacket> TYPE = new Type<>(Identifier.fromNamespaceAndPath("playerecho", "mist"));
    static final StreamCodec<RegistryFriendlyByteBuf, MistPacket> CODEC =
            StreamCodec.composite(ByteBufCodecs.BOOL, MistPacket::active, MistPacket::new);

    public Type<MistPacket> type() { return TYPE; }

    static void install() {
        PayloadTypeRegistry.playS2C().register(TYPE, CODEC);
        EntryScene.sender((player, active) -> {
            if (ServerPlayNetworking.canSend(player, TYPE)) ServerPlayNetworking.send(player, new MistPacket(active));
        });
    }
}
