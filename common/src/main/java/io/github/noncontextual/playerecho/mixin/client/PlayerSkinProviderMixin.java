package io.github.noncontextual.playerecho.mixin.client;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.platform.Platform;
import io.github.noncontextual.playerecho.world.SkinBundle;
import com.mojang.authlib.GameProfile;
import net.minecraft.client.renderer.texture.SkinTextureDownloader;
import net.minecraft.client.resources.SkinManager;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bundled skins (docs/design/skins_bundle.md). First, a profile name listed in skins.json "overrides" (owner-supplied PNG from
 * tools/skins/overrides; "name@era" first when the profile carries SkinBundle.ERA_PROPERTY) is drawn from that PNG whatever textures the profile carries, with the override's own model; this is the only
 * place an override takes effect, so vanilla clients keep the signed real-account skin the server sends. Otherwise a textures hash that is in
 * skins.json is drawn from its PNG inside the jar. Either way the downloader's local-file branch reads it (same remap as a downloaded skin:
 * legacy 64x32 conversion, alpha strip), so nothing is fetched and the signature is not checked; secure = true so the entity / tab path's
 * requireSecure filter keeps it. Bodies, tab list and heads all come through here.
 */
@Mixin(SkinManager.class)
public abstract class PlayerSkinProviderMixin {
    @Shadow @Final SkinTextureDownloader skinTextureDownloader;

    @Unique
    private final Map<String, CompletableFuture<Optional<PlayerSkin>>> fakesoldiers$bundled = new ConcurrentHashMap<>();

    @Inject(method = "get(Lcom/mojang/authlib/GameProfile;)Ljava/util/concurrent/CompletableFuture;", at = @At("HEAD"), cancellable = true)
    private void fakesoldiers$bundledSkin(GameProfile profile, CallbackInfoReturnable<CompletableFuture<Optional<PlayerSkin>>> cir) {
        SkinBundle.LocalSkin local = SkinBundle.get().profileOverride(profile);
        if (local != null) {
            Path png = fakesoldiers$jarPng(local.png());
            if (png != null) {
                cir.setReturnValue(fakesoldiers$load("override/" + local.texture(), png, png.toUri().toString(), local.slim()));
                return;
            }
        }
        SkinBundle.Skin skin = SkinBundle.skinOf(profile);
        if (skin == null || SkinBundle.get().byHash(skin.textureHash()) == null) return;
        Path png = fakesoldiers$jarPng(SkinBundle.PNG_DIR + skin.textureHash() + ".png");
        if (png == null) return;
        cir.setReturnValue(fakesoldiers$load("bundled/" + skin.textureHash(), png, skin.url(), skin.slim()));
    }

    @Unique
    private static Path fakesoldiers$jarPng(String path) {
        return Platform.I.modFile(path).filter(Files::isRegularFile).orElse(null);
    }

    @Unique
    private CompletableFuture<Optional<PlayerSkin>> fakesoldiers$load(String key, Path png, String url, boolean slim) {
        PlayerModelType model = slim ? PlayerModelType.SLIM : PlayerModelType.WIDE;
        return fakesoldiers$bundled.computeIfAbsent(key + "/" + model.getSerializedName(), k ->
                skinTextureDownloader.downloadAndRegisterSkin(Identifier.fromNamespaceAndPath("playerecho", "skins/" + key), png, url, true)
                        .thenApply(body -> Optional.of(new PlayerSkin(body, null, null, model, true)))
                        .exceptionally(t -> {
                            ModLog.LOG.warn("bundled skin {} failed to load", key, t);
                            return Optional.empty();
                        }));
    }
}
