package io.github.noncontextual.playerecho.ui;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.army.BotEntries;
import io.github.noncontextual.playerecho.army.EntryFixtures;
import io.github.noncontextual.playerecho.army.EntryStore;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LibrarySkinBotTest {
    private static BotEntries.Bot base() {
        return new BotEntries.Bot("库皮", null, "preset:alnum", new JsonPrimitive("preset:troop:null_soldier.spoke"), new JsonPrimitive("preset:vanilla"), "preset:troop:null_soldier.spoke", "preset:troop:null_soldier");
    }

    @Test
    void editorPicksLibrarySkinAndSaveRoundTrips() {
        var edited = BotEditor.skin(base(), new JsonPrimitive("library:Alex"));
        assertEquals("library:Alex", edited.skin().getAsString());
        assertEquals("library:Alex", edited.previewSkin());

        JsonObject root = new JsonObject();
        assertEquals(1, EntryStore.add(root, EntryStore.BOTS, edited));
        JsonObject reread = JsonParser.parseString(new Gson().toJson(root)).getAsJsonObject();
        assertEquals(edited, EntryFixtures.get(reread, EntryStore.BOTS, 1));

        var weighted = BotEditor.skin(base(), BotEntries.combo("skin", List.of(
                new io.github.noncontextual.playerecho.kits.PresetDefs.Candidate("library:Alex", 2), new io.github.noncontextual.playerecho.kits.PresetDefs.Candidate("preset:vanilla", 1))));
        assertEquals(2, EntryStore.add(root, EntryStore.BOTS, weighted));
        assertEquals(weighted, EntryFixtures.get(JsonParser.parseString(new Gson().toJson(root)).getAsJsonObject(), EntryStore.BOTS, 2));
    }

    @Test
    void malformedLibraryRefsAreRejected() {
        var base = base();
        for (String bad : List.of("library:", "library:a b", "library:../x", "library:.x", "library:a\u0000b"))
            assertThrows(IllegalArgumentException.class, () -> BotEditor.skin(base, new JsonPrimitive(bad)), bad);
    }
}
