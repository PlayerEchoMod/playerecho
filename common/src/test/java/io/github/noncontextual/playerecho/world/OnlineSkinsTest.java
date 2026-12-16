package io.github.noncontextual.playerecho.world;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import io.github.noncontextual.playerecho.army.BotProfiles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OnlineSkinsTest {
    @AfterEach
    void tearDown() {
        OnlineSkins.clearForTests();
    }

    @Test
    void pendingTextureAppliesOnceInBotProfilesDressAndPreservesOtherProps() {
        Property tex = new Property("textures", "e30=", "sig123");
        OnlineSkins.attachPending("Dream", tex);
        GameProfile base = new GameProfile(UUID.randomUUID(), "Dream");
        GameProfile dressed = BotProfiles.dress(base, SkinCards.Look.NONE, true);
        var props = dressed.properties().get("textures");
        assertEquals(1, props.size());
        assertEquals("e30=", props.iterator().next().value());
        assertEquals("sig123", props.iterator().next().signature());
        assertNull(OnlineSkins.takePending("Dream"), "pending texture should be consumed once");

        GameProfile next = BotProfiles.dress(base, SkinCards.Look.NONE, true);
        assertTrue(next.properties().get("textures").isEmpty(), "subsequent dress without pending falls back to vanilla");
    }
}
