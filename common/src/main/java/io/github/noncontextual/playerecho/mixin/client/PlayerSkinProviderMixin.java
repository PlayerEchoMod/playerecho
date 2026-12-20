package io.github.noncontextual.playerecho.mixin.client;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.platform.Platform;
import io.github.noncontextual.playerecho.world.SkinBundle;
import io.github.noncontextual.playerecho.world.SignedSkins;
import io.github.noncontextual.playerecho.world.SkinLibrary;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.authlib.GameProfile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.SkinTextureDownloader;
import net.minecraft.util.Util;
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

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bundled and library skins (docs/design/skins_bundle.md). A profile marked with a SkinLibrary skin is drawn from this client's own
 * config/playerecho/skins/<name>.png (SkinLibrary.png check fails = fall through), decoded off the render thread; a changed file gets a new key and
 * the old texture is released. A profile marked with a datapack PNG (SignedSkins.REF) is drawn the same way from config/playerecho/pack_skins/<sha256>.png,
 * which only exists where the server runs in the same game (single player / LAN host); elsewhere it falls through to its signed textures. Otherwise first, a profile name listed in skins.json "overrides" (owner-supplied PNG from
 * tools/skins/overrides; "name@era" first when the profile carries SkinBundle.ERA_PROPERTY) is drawn from that PNG whatever textures the profile carries, with the override's own model; this is the only
 * place the override PNG is drawn; vanilla clients get the override's MineSkin signature from the server when it has one. Otherwise a textures hash that is in
 * skins.json is drawn from its PNG inside the jar. Either way the downloader's local-file branch reads it (same remap as a downloaded skin:
 * legacy 64x32 conversion, alpha strip), so nothing is fetched and the signature is not checked; secure = true so the entity / tab path's
 * requireSecure filter keeps it. Bodies, tab list and heads all come through here.
 */
@Mixin(SkinManager.class)
public abstract class PlayerSkinProviderMixin {
    @Shadow @Final SkinTextureDownloader skinTextureDownloader;

    @Unique
    private final Map<String, CompletableFuture<Optional<PlayerSkin>>> fakesoldiers$bundled = new ConcurrentHashMap<>();
    @Unique
    private final Map<String, String> fakesoldiers$libraryKeys = new ConcurrentHashMap<>();

    @Inject(method = "get(Lcom/mojang/authlib/GameProfile;)Ljava/util/concurrent/CompletableFuture;", at = @At("HEAD"), cancellable = true)
    private void fakesoldiers$bundledSkin(GameProfile profile, CallbackInfoReturnable<CompletableFuture<Optional<PlayerSkin>>> cir) {
        String library = SkinLibrary.marked(profile);
        Path libraryPng = library == null ? null : SkinLibrary.png(SkinLibrary.dir(), library);
        if (libraryPng != null) {
            cir.setReturnValue(fakesoldiers$library(library, libraryPng));
            return;
        }
        String packed = SignedSkins.marked(profile);
        Path packedPng = packed == null ? null : SignedSkins.usablePackPng(packed);
        if (packedPng != null) {
            cir.setReturnValue(fakesoldiers$library(SignedSkins.REF + packed, packedPng));
            return;
        }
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
    private CompletableFuture<Optional<PlayerSkin>> fakesoldiers$library(String name, Path png) {
        BasicFileAttributes attrs;
        try {
            attrs = Files.readAttributes(png, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (IOException bad) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        String key = "library/" + UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)) + "_" + Long.toHexString(attrs.lastModifiedTime().toMillis()) + "_" + Long.toHexString(attrs.size());
        String old = fakesoldiers$libraryKeys.put(name, key);
        if (old != null && !old.equals(key) && fakesoldiers$bundled.remove(old) != null) {
            Identifier stale = Identifier.fromNamespaceAndPath("playerecho", "skins/" + old);
            Minecraft.getInstance().execute(() -> Minecraft.getInstance().getTextureManager().release(stale));
        }
        return fakesoldiers$bundled.computeIfAbsent(key, k -> CompletableFuture.supplyAsync(() -> fakesoldiers$slim(png), Util.backgroundExecutor())
                .thenCompose(slim -> fakesoldiers$register(key, png, png.toUri().toString(), slim ? PlayerModelType.SLIM : PlayerModelType.WIDE))
                .exceptionally(t -> {
                    ModLog.LOG.warn("library skin {} failed to load", png, t);
                    return Optional.empty();
                })
                .thenApply(skin -> {
                    if (skin.isEmpty()) fakesoldiers$bundled.remove(key);
                    return skin;
                }));
    }

    @Unique
    private static boolean fakesoldiers$slim(Path png) {
        try (InputStream in = Files.newInputStream(png, LinkOption.NOFOLLOW_LINKS); NativeImage image = NativeImage.read(in)) {
            return SkinLibrary.slim(image.getWidth(), image.getHeight(), image::getPixel);
        } catch (IOException bad) {
            throw new UncheckedIOException(bad);
        }
    }

    @Unique
    private CompletableFuture<Optional<PlayerSkin>> fakesoldiers$load(String key, Path png, String url, boolean slim) {
        PlayerModelType model = slim ? PlayerModelType.SLIM : PlayerModelType.WIDE;
        return fakesoldiers$bundled.computeIfAbsent(key + "/" + model.getSerializedName(), k -> fakesoldiers$register(key, png, url, model));
    }

    @Unique
    private CompletableFuture<Optional<PlayerSkin>> fakesoldiers$register(String key, Path png, String url, PlayerModelType model) {
        return skinTextureDownloader.downloadAndRegisterSkin(Identifier.fromNamespaceAndPath("playerecho", "skins/" + key), png, url, true)
                        .thenApply(body -> Optional.of(new PlayerSkin(body, null, null, model, true)))
                        .exceptionally(t -> {
                            ModLog.LOG.warn("bundled skin {} failed to load", key, t);
                            return Optional.empty();
                        });
    }
}
