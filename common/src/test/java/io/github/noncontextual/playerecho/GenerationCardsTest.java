package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.army.RosterFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullIds;
import io.github.noncontextual.playerecho.army.SquadPersons;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.unit.Origin;
import io.github.noncontextual.playerecho.world.SkinBundle;
import io.github.noncontextual.playerecho.world.SkinCards;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** generation_1206 G1.1–G1.3 */
class GenerationCardsTest {
    @BeforeAll
    static void boot() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @AfterEach
    void restore() {
        WorldState.root().remove(LeaderArmy.ERA_KEY);
        LeaderArmy.clearAll();
    }

    @Test void troopSkinFallsBackFromEraToRankToFactionDefault() {
        SkinCards cards = SkinCards.parse(JsonParser.parseString("""
                {"skins":{"a":{"local":"a"},"b":{"local":"b"},"c":{"local":"c"}},
                 "troops":{"f":{"default":"a","ranks":{"r":"b"},"eras":{"e":{"r":"c"}}}},"persons":{}}""").getAsJsonObject());
        assertEquals("c", cards.troop("f", "e", "r").skin(), "(faction, era, rank)");
        assertEquals("b", cards.troop("f", "other", "r").skin(), "→ (faction, rank)");
        assertEquals("a", cards.troop("f", "e", "x").skin(), "→ faction default");
        assertSame(SkinCards.Look.NONE, cards.troop("g", "e", "r"), "no faction entry = vanilla default skin");
    }

    @Test void builtinCardsKeepTodaysSkins() {
        SkinCards cards = SkinCards.get();
        for (String rank : new String[]{"soldier", "general", "commander"})
            for (String era : new String[]{"spoke", "jamato", null})
                assertEquals(SkinCards.NULL, cards.troop("null", era, rank).skin(), "NULL " + rank + " is black whatever the era / entry");
        for (String wraithRank : new String[]{"wraith", "wraith_spear", "wraith_cart"})
            for (String era : new String[]{"spoke", "jamato", null})
                assertEquals("wraith", cards.troop("null", era, wraithRank).skin(), "Wraith " + wraithRank + " uses wraith skin");
        for (String faction : new String[]{"law", "mafia", "nether", "cinder"}) assertSame(SkinCards.Look.NONE, cards.troop(faction, null, "soldier"), faction + ": Q2 pending");
        assertEquals(SkinCards.NULL, cards.person("_________", null).skin());
        assertTrue(SquadPersons.UNDERSCORE.nullSkin() && !SquadPersons.SLICEE.nullSkin());
        assertEquals("law", cards.person("LettuceK", "law:LettuceK").era(), "individual (id, era)");
        assertEquals("cinder", cards.person("lettucek", "person:LettuceK").era());
        var plain = cards.person("LettuceK", "person:LettuceK.lettucehq");
        assertEquals("LettuceK", plain.person(), "→ (id): own account skin");
        assertNull(plain.era());
        assertEquals("law", Kits.skinEra("law:LettuceK"), "skinEra moved into the skin table, still answered by kit");
        assertNull(Kits.skinEra("person:_slicee"));
    }

    @Test void localSkinIsAMarkerAndSignedSkinReplacesTextures() {
        SkinCards cards = SkinCards.get();
        GameProfile body = new GameProfile(UUID.randomUUID(), "Shade");
        GameProfile wraith = cards.apply(body, cards.troop("null", "spoke", "wraith"));
        assertTrue(wraith.properties().get("textures").isEmpty(), "Wraith has no signed skin");
        assertEquals("wraith", cards.local(wraith), "modded clients draw wraith.png from the marker, not the id");
        GameProfile black = cards.apply(body, cards.troop("null", "spoke", "soldier"));
        assertTrue(ArmyFixtures.nullSkin(black) && "null".equals(cards.local(black)) && black.properties().get(SkinCards.MARKER).isEmpty());
        assertSame(body, cards.apply(body, SkinCards.Look.NONE));
        for (SkinCards.Skin s : cards.skins()) if (s.local() != null)
            assertNotNull(getClass().getClassLoader().getResource("assets/playerecho/textures/entity/" + s.local() + ".png"), s.id());
        assertNull(cards.local(body));
        assertFalse(ArmyFixtures.nullSkin(new GameProfile(NullIds.fresh("Ab3x"), "Ab3x")), "the NULL prefix alone carries no skin");
        String named = SkinBundle.get().entries().iterator().next().name();
        GameProfile renamed = cards.apply(new GameProfile(UUID.randomUUID(), "RandomBody1"), cards.person(named, null));
        assertEquals(SkinBundle.get().byName(named).value(), renamed.properties().get("textures").iterator().next().value(),
                "an individual card on a random-named body wears the person's account skin");
    }

    @Test void switchingOffAPositionKeepsItsSelectedBot() {
        var draft = new io.github.noncontextual.playerecho.deploy.StrikeSettings();
        var base = io.github.noncontextual.playerecho.army.Positions.named("slicee");
        var selected = base.choose("preset:null:soldier");
        draft.adjust(selected, 3);
        draft.toggle(base, false);
        assertEquals(selected.count(0), draft.positions.getFirst());
        draft.toggle(base, true);
        assertEquals(selected, draft.positions.getFirst());
    }

    @Test void aPeriodChangeOnlyChangesAnUnselectedTroopRow() {
        var row = io.github.noncontextual.playerecho.unit.Position.troop("soldier", 1);
        var initial = io.github.noncontextual.playerecho.kits.FactionDefs.era("null", "spoke");
        var selected = row.choose(io.github.noncontextual.playerecho.army.Positions.ref(row, initial));
        var before = io.github.noncontextual.playerecho.army.EntryFixtures.preset(selected.value().bot(), "Gtx", null, null, 2);
        LeaderArmy.nul().setEra("jamato");
        Origin jamato = new Origin("null", "jamato");
        var era = LeaderArmy.nullEra();
        assertEquals(selected.value().bot(), io.github.noncontextual.playerecho.army.Positions.ref(selected, era));
        assertNotEquals(before.bot(), io.github.noncontextual.playerecho.army.Positions.ref(row, era));
        assertEquals("null:soldier", before.kit());
        assertEquals(jamato, LeaderArmy.nul().birth(), "new soldiers are born in the army's current era");
    }

    @Test void randomNamesNeverTakeAFixedCardName() {
        assertTrue(SquadPersons.fixedName("_SLICEE") && SquadPersons.fixedName("_________") && SquadPersons.fixedName("LettuceK"));
        assertFalse(SquadPersons.fixedName("Ab3xQ9zz0K"));
        Set<String> taken = new java.util.HashSet<>();
        for (int i = 0; i < 26; i++) {
            String n = RosterFixtures.fresh(taken::contains, "letters", io.github.noncontextual.playerecho.brain.core.GlobalRng.INSTANCE);
            if (n == null) break;
            assertFalse(SquadPersons.fixedName(n), n);
            taken.add(n);
        }
        assertEquals(26, taken.size(), "no individual card holds a commander letter");
        for (int i = 0; i < 200; i++) {
            String n = RosterFixtures.fresh(name -> false, "pool", io.github.noncontextual.playerecho.brain.core.GlobalRng.INSTANCE);
            assertFalse(SquadPersons.fixedName(n), n);
        }
    }
}
