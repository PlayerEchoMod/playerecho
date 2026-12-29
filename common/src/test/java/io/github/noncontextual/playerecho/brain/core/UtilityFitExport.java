package io.github.noncontextual.playerecho.brain.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Test-side export of the need scorer's inputs for UT1206 U4. */
final class UtilityFitExport {
    record Parameter(List<String> path, double prior) {}
    record Header(String needsSha256, List<String> needs, List<Parameter> parameters) {}
    record Option(double baseline, List<Integer> active) {}
    record Decision(String bout, long tick, String chosen, Map<String, Option> alternatives) {}
    private record Term(Parameter parameter, Need need, long tag) {}

    private static final Gson JSON = new GsonBuilder().serializeNulls().create();
    private final NeedLayer.Table table;
    private final List<Term> terms = new ArrayList<>();
    private final Header header;

    UtilityFitExport() throws IOException, NoSuchAlgorithmException {
        String text;
        try (var in = NeedLayer.class.getResourceAsStream("/fakesoldiers/needs.json")) {
            if (in == null) throw new IOException("fakesoldiers/needs.json missing");
            text = new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
        var source = JsonParser.parseString(text).getAsJsonObject();
        table = NeedLayer.Table.parse(source);
        for (Need n : Need.values()) {
            var base = source.getAsJsonObject("needs").getAsJsonObject(n.key()).get("base");
            terms.add(new Term(parameter(base, "needs", n.key(), "base"), n, 0));
        }
        for (var row : source.getAsJsonObject("weights").entrySet()) {
            long tag = 1L << SituationTags.index(row.getKey());
            for (var cell : row.getValue().getAsJsonObject().entrySet()) {
                JsonElement value = cell.getValue();
                if (value.isJsonObject() && value.getAsJsonObject().has("curve")) continue;
                terms.add(new Term(parameter(value, "weights", row.getKey(), cell.getKey()), Need.of(cell.getKey()), tag));
            }
        }
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        header = new Header(digest, Arrays.stream(Need.values()).map(Need::key).toList(), terms.stream().map(Term::parameter).toList());
    }

    private static Parameter parameter(JsonElement cell, String... keys) {
        List<String> path = new ArrayList<>(List.of(keys));
        if (cell.isJsonObject()) {
            path.add("value");
            cell = cell.getAsJsonObject().get("value");
        }
        return new Parameter(List.copyOf(path), cell.getAsDouble());
    }

    String headerJson() {
        return JSON.toJson(header);
    }

    String json(Decision decision) {
        return JSON.toJson(decision);
    }

    Decision sample(String bout, Snapshot s, SituationTags.Context context, HabitNumbers h, Need current, Need observed) {
        long tags = SituationTags.eval(s, context);
        double[] baseline = new double[Need.values().length];
        NeedLayer.score(table, NeedTransitions.get(), current, tags, s.situationState.values(), s.needValue,
                s.ceasefire, s.stand, s.standAway, h, null, baseline);
        NeedLayer.rank(s.needValue, tags, baseline);
        Map<String, Option> alternatives = new LinkedHashMap<>();
        for (Need need : Need.values()) {
            double urgency = baseline[need.ordinal()];
            if (urgency == Double.NEGATIVE_INFINITY) {
                alternatives.put(need.key(), null);
                continue;
            }
            List<Integer> active = new ArrayList<>();
            for (int i = 0; i < terms.size(); i++) {
                Term term = terms.get(i);
                if (term.need() == need && (term.tag() == 0 || (tags & term.tag()) != 0)) active.add(i);
            }
            alternatives.put(need.key(), new Option(urgency, active));
        }
        if (alternatives.get(observed.key()) == null) {
            throw new IllegalArgumentException(bout + " tick " + s.tick + ": " + observed.key() + " is outside the need scorer's choice set");
        }
        return new Decision(bout, s.tick, observed.key(), alternatives);
    }
}
