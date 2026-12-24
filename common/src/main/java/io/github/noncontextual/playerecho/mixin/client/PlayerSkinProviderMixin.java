package io.github.noncontextual.playerecho.mixin.client;

import io.github.noncontextual.playerecho.brain.core.ModLog;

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
 * Library and datapack local PNG skins (docs/design/skins_bundle.md). Bundled account and override skins are no longer
 * packaged as PNGs inside the jar: the server attaches their signed Mojang / MineSkin textures property from skins.json
 * and vanilla SkinManager downloads + caches them from textures.minecraft.net.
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
        }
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
    private CompletableFuture<Optional<PlayerSkin>> fakesoldiers$register(String key, Path png, String url, PlayerModelType model) {
        return skinTextureDownloader.downloadAndRegisterSkin(Identifier.fromNamespaceAndPath("playerecho", "skins/" + key), png, url, true)
                        .thenApply(body -> Optional.of(new PlayerSkin(body, null, null, model, true)))
                        .exceptionally(t -> {
                            ModLog.LOG.warn("bundled skin {} failed to load", key, t);
                            return Optional.empty();
                        });
    }
}
