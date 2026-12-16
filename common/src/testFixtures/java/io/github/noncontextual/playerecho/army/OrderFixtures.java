package io.github.noncontextual.playerecho.army;

import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.brain.core.Ceremony;
import io.github.noncontextual.playerecho.world.WorldState;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

public final class OrderFixtures {
    private OrderFixtures() {}

    public static void setFor(ServerPlayer p, Hostility.Kind kind, String key, Hostility.Level to, String name) {
        for (LeaderArmy a : Hostility.armiesOf(p)) Hostility.set(a, kind, key, to, name);
        WorldState.save();
    }

    public static boolean automation(LeaderArmy subject) {
        return subject.automation || ArmyBossFacts.current().army().test(subject.faction);
    }

    public static void clearHostile(LeaderArmy subject) {
        subject.hostile.clear();
        LeaderArmy.hostileChanged();
    }

    public static int force(LeaderArmy subject, Ceremony.Forced kind, SquadScope scope, java.util.Set<String> online) {
        Map<String, io.github.noncontextual.playerecho.brain.core.SplashClusters.Member> here = new java.util.TreeMap<>();
        for (String n : online) here.put(n, new io.github.noncontextual.playerecho.brain.core.SplashClusters.Member(n, n, 0, 0, 0, true));
        return subject.force(kind, scope, here);
    }

    public static String parent(LeaderArmy subject) { return subject.parent; }

    public static boolean terrainAllowed(ServerPlayer player) {
        return LeaderArmy.digAllowed(player) || LeaderArmy.placeAllowed(player);
    }

    public static boolean terrainAllowed(String name) {
        return LeaderArmy.digAllowed(name) || LeaderArmy.placeAllowed(name);
    }

    public static boolean terrainAllowed(LeaderArmy subject, int n) {
        return subject.digAllowed(n) || subject.placeAllowed(n);
    }

    public static LeaderClick.Pick pick(ServerPlayer p) {
        return LeaderClick.PICKS.get(p.getUUID());
    }

    public static List<String> equipArgs(SquadScope mask, Ceremony.Equip e, Ceremony keys) {
        List<String> a = new ArrayList<>(List.of("equip", LeaderDispatcher.squadsToken(mask)));
        a.addAll(e.args());
        a.addAll(keys.keyArgs());
        return a;
    }

    public static List<String> lookArgs(SquadScope mask, Ceremony k) {
        List<String> a = new ArrayList<>(List.of("look", LeaderDispatcher.squadsToken(mask)));
        a.addAll(k.lookArgs());
        return a;
    }

    public static List<String> postureArgs(SquadScope mask, Ceremony.Equip e, Ceremony k) {
        List<String> a = new ArrayList<>(List.of("posture", LeaderDispatcher.squadsToken(mask)));
        a.addAll(e.args());
        a.addAll(k.keyArgs());
        a.addAll(k.lookArgs());
        return a;
    }

    public static void restoreGroup(ServerPlayer p, LeaderDispatcher.Group g) {
        LeaderDispatcher.LAST.put(p.getUUID(), g);
    }

    public static String diagnostic() {
        return LeaderGreeting.cache == null ? "observer=none" : "observerTick=" + LeaderGreeting.cache.tick + " valid=" + LeaderGreeting.cache.valid + " down=" + LeaderGreeting.cache.down
                + " selected=" + LeaderGreeting.cache.selected + " event=" + LeaderGreeting.cache.event;
    }

    public static String merge(List<String> parts) {
        return LeaderNotify.mergeMessages(parts.stream().<Component>map(Component::literal).toList()).getString();
    }

    public static void install(JsonObject json) {
        LeaderOrderSpec.current = LeaderOrderSpec.parse(json);
    }

    public static void reset() {
        LeaderOrderSpec.current = null;
    }
}
