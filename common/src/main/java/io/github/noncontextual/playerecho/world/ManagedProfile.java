package io.github.noncontextual.playerecho.world;

import com.google.common.collect.ImmutableMultimap;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;

public final class ManagedProfile {
    private static final String MARKER = "playerecho:managed";
    private static final String FAMILY = "playerecho:family";

    private ManagedProfile() {}

    public static boolean marked(GameProfile profile) {
        if (profile == null) return false;
        for (var property : profile.properties().get(MARKER))
            if (MARKER.equals(property.name()) && "1".equals(property.value())) return true;
        return false;
    }

    /** Mark a managed profile before vanilla player-list publication. */
    public static GameProfile mark(GameProfile profile) {
        if (marked(profile)) return profile;
        var properties = ImmutableMultimap.<String,Property>builder();
        properties.putAll(profile.properties());
        properties.put(MARKER, new Property(MARKER, "1"));
        return new GameProfile(profile.id(),profile.name(),new PropertyMap(properties.build()));
    }

    public static String familyName(GameProfile profile) {
        for (var property : profile.properties().get(FAMILY)) return property.value();
        return profile.name();
    }

    public static GameProfile withPlayerName(GameProfile profile, String playerName) {
        if (profile.name().equals(playerName)) return profile;
        var properties = ImmutableMultimap.<String, Property>builder();
        properties.putAll(profile.properties());
        properties.put(FAMILY, new Property(FAMILY, profile.name()));
        return new GameProfile(profile.id(), playerName, new PropertyMap(properties.build()));
    }
}
