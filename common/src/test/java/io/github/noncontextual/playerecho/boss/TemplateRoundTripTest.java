package io.github.noncontextual.playerecho.boss;

import io.github.noncontextual.playerecho.boss.FactionTemplateLoader;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.ui.PanelCell;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TemplateRoundTripTest {
    @Test void emptyFactionSummonCellOmitsTheUnavailableClick() {
        var lines = PanelCell.text().unavailable("阵营中还没有 Bot").intro("将这份名单召唤到你面前").left((String) null).lines();
        assertEquals("不可用：阵营中还没有 Bot", lines.getFirst().getString());
        assertTrue(lines.stream().noneMatch(line -> line.getString().startsWith("▶")));
    }

    @Test void savesFactionsAndExactBotReferences() {
        var alpha = template("custom:31", 4);
        var beta = template("preset:troop:law_lawman.lettuce", 1);
        for (var t : List.of(alpha, beta))
            assertEquals(t, FactionTemplateLoader.parse(JsonParser.parseString(
                    FactionTemplateLoader.encode(t).toString()).getAsJsonObject()));
    }

    private static io.github.noncontextual.playerecho.boss.FactionTemplate template(String ref, int count) {
        var id = UUID.randomUUID();
        return new io.github.noncontextual.playerecho.boss.FactionTemplate(id.toString(), "混编",
                io.github.noncontextual.playerecho.kits.FactionDefs.customArmy(id), List.of(),
                List.of(FactionTemplateLoader.emptySquad().update(io.github.noncontextual.playerecho.unit.Position.bot(ref, count))), new JsonObject(), null);
    }

}
