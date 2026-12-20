package io.github.noncontextual.playerecho.mixin.client;

import io.github.noncontextual.playerecho.world.SkinCards;
import com.mojang.authlib.GameProfile;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.core.ClientAsset;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;

/** Local-only card skins and the fallback of signed table skins (SkinCards.local, G1.1); the UUID path uses what a profile of that id said */
@Mixin(DefaultPlayerSkin.class)
public abstract class DefaultSkinHelperMixin {
    @Unique
    private static final Map<String, PlayerSkin> fakesoldiers$TEXTURES = new ConcurrentHashMap<>();
    @Unique
    private static final Map<UUID, String> fakesoldiers$SEEN = new ConcurrentHashMap<>();

    @Unique
    private static PlayerSkin fakesoldiers$texture(String local) {
        return fakesoldiers$TEXTURES.computeIfAbsent(local, l -> new PlayerSkin(
                new ClientAsset.ResourceTexture(Identifier.fromNamespaceAndPath("playerecho", "entity/" + l)), null, null, PlayerModelType.WIDE, true));
    }

    @Inject(method = "get(Lcom/mojang/authlib/GameProfile;)Lnet/minecraft/world/entity/player/PlayerSkin;", at = @At("HEAD"), cancellable = true)
    private static void fakesoldiers$personSkin(GameProfile profile, CallbackInfoReturnable<PlayerSkin> cir) {
        String local = SkinCards.get().local(profile);
        if (local == null) {
            if (profile.id() != null) fakesoldiers$SEEN.remove(profile.id());
            return;
        }
        if (profile.id() != null) fakesoldiers$SEEN.put(profile.id(), local);
        cir.setReturnValue(fakesoldiers$texture(local));
    }

    @Inject(method = "get(Ljava/util/UUID;)Lnet/minecraft/world/entity/player/PlayerSkin;", at = @At("HEAD"), cancellable = true)
    private static void fakesoldiers$nullSkin(UUID id, CallbackInfoReturnable<PlayerSkin> cir) {
        String local = id == null ? null : fakesoldiers$SEEN.get(id);
        if (local != null) cir.setReturnValue(fakesoldiers$texture(local));
    }
}
