package io.github.noncontextual.playerecho.brain.data;

import io.github.noncontextual.playerecho.brain.core.Situations;
import io.github.noncontextual.playerecho.brain.core.Situations.Notice;
import io.github.noncontextual.playerecho.brain.core.Situations.Row;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class SituationRows {
    private SituationRows() {}

    /** situations.json 的 tags 段；表序决定标签位号。 */
    public static List<Row> parse(JsonObject o) {
        JsonObject tags = o.getAsJsonObject("tags");
        if (tags == null || !tags.has("rows")) throw new IllegalArgumentException("situations.json: tags.rows missing");
        List<Row> rows = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (JsonElement e : tags.getAsJsonArray("rows")) {
            JsonObject r = e.getAsJsonObject();
            String id = r.get("id").getAsString(), fn = r.get("fn").getAsString();
            if (!Situations.knowsPredicate(fn)) throw new IllegalArgumentException("situations.json: tags." + id + ": unknown fn " + fn);
            if (!ids.add(id)) throw new IllegalArgumentException("situations.json: tags." + id + ": duplicate id");
            double enter = JsonReq.valueOrDefault(r, "enter", "situationRow.enter").getAsDouble();
            double exit = r.has("exit") ? r.get("exit").getAsDouble() : enter;
            if (exit > enter) throw new IllegalArgumentException("situations.json: tags." + id + ": exit above enter");
            Notice n = Notice.NOW;
            if (r.has("notice")) {
                JsonObject no = r.getAsJsonObject("notice");
                n = new Notice(no.get("median0").getAsDouble(), no.get("median3").getAsDouble());
            }
            int hold = JsonReq.valueOrDefault(r, "hold", "situationRow.hold").getAsInt();
            if (hold < 0) throw new IllegalArgumentException("situations.json: tags." + id + ": negative hold");
            rows.add(new Row(id, fn, enter, exit, n, hold, r.has("source") ? r.get("source").getAsString() : ""));
        }
        if (rows.size() > 64) throw new IllegalArgumentException("situations.json: more than 64 situation tags");
        return List.copyOf(rows);
    }
}
