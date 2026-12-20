package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.kits.KitIcons;
import io.github.noncontextual.playerecho.world.SkinBundle;
import com.google.common.collect.ImmutableMultimap;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.PropertyMap;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** AC-SKIN-BUNDLE-2: on a modded client the owner-supplied override wins over the signed property the server sends for that name. */
public final class SkinOverrideClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        SkinBundle bundle = SkinBundle.get();
        SkinBundle.LocalSkin local = bundle.override("_slicee");
        SkinBundle.Entry signed = bundle.byName("_slicee");
        if (local == null || signed == null) throw new AssertionError("skins.json must carry both the signed skin and the override of " + "_slicee");
        UUID offline = UUID.nameUUIDFromBytes(("OfflinePlayer:" + "_slicee").getBytes(StandardCharsets.UTF_8));
        // exactly what the server hands every client for the _slicee body
        GameProfile body = ArmyFixtures.personProfile(new GameProfile(offline, "_slicee", new PropertyMap(ImmutableMultimap.of())));
        if (body.properties().get("textures").isEmpty()) throw new AssertionError("server profile lost its signed textures");
        PlayerSkin overridden = fetch(context, body);
        require(overridden, "skins/override/" + local.texture(), local.slim() ? PlayerModelType.SLIM : PlayerModelType.WIDE);
        // the account's signed property under a name without an override still draws the bundled signed PNG (the body now carries the override's MineSkin signature)
        GameProfile other = new GameProfile(UUID.randomUUID(), "NoOverride_1", new PropertyMap(ImmutableMultimap.of("textures", signed.property())));
        require(fetch(context, other), "skins/bundled/" + signed.textureHash(), signed.slim() ? PlayerModelType.SLIM : PlayerModelType.WIDE);

        GameProfile lettuce = KitIcons.headProfile("LettuceK").partialProfile();
        for (String era : new String[]{"law", "cinder", "law"}) {
            SkinBundle.LocalSkin period = bundle.override("LettuceK", era);
            if (period == null) throw new AssertionError("missing LettuceK@" + era);
            require(fetch(context, SkinBundle.withEra(lettuce, era)), "skins/override/" + period.texture(),
                    period.slim() ? PlayerModelType.SLIM : PlayerModelType.WIDE);
        }
        SkinBundle.Entry lettuceSigned = bundle.byName("LettuceK");
        if (lettuceSigned == null) throw new AssertionError("missing signed LettuceK fallback");
        String fallback = "skins/bundled/" + lettuceSigned.textureHash();
        PlayerModelType model = lettuceSigned.slim() ? PlayerModelType.SLIM : PlayerModelType.WIDE;
        require(fetch(context, lettuce), fallback, model);
        require(fetch(context, SkinBundle.withEra(lettuce, "unknown-test-era")), fallback, model);
    }

    private static PlayerSkin fetch(ClientGameTestContext context, GameProfile profile) {
        CompletableFuture<Optional<PlayerSkin>> f = context.computeOnClient(c -> c.getSkinManager().get(profile));
        context.waitFor(c -> f.isDone(), 200);
        return f.join().orElseThrow(() -> new AssertionError("no skin for " + profile.name()));
    }

    private static void require(PlayerSkin t, String path, PlayerModelType model) {
        String got = t.body().texturePath().getPath();
        if (!got.contains(path) || t.model() != model || !t.secure())
            throw new AssertionError("expected " + path + " " + model + " secure, got " + got + " " + t.model() + " secure=" + t.secure());
    }
}
