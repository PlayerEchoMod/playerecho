package io.github.noncontextual.playerecho.army;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.kits.PlayerNames;

/**
 * 别的阵营士兵的随机昵称（兵种行 naming = "smp"，数据 fakesoldiers/names_smp.json，作者 11-15 晚给的原片截图）：
 * coreParts 段（names_smp.json 按权重抽，现为 2；作者 11-20：三段太容易超 16 字符，一段太常见）完整的英文词或造名字片段，再按长度余量加可选装饰；按 camel / lower / upper 写，最长 16 个字符（原版玩家名上限）。
 * 只用 [A-Za-z0-9_]
 */
public final class SmpNames {
    private SmpNames() {}

    private static JsonObject data;

    public static synchronized JsonObject data() {
        if (data == null) {
            try (var in = SmpNames.class.getResourceAsStream("/fakesoldiers/names_smp.json")) {
                data = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            } catch (Exception e) {
                throw new IllegalStateException("names_smp.json", e);
            }
        }
        return data;
    }

    public static String next(Rng rng) {
        return next(rng, Integer.parseInt(pick(weights(data().getAsJsonObject("coreParts")), rng)));
    }

    public static String next(Rng rng, int coreParts) {
        JsonObject d = data();
        for (int attempt = 0; attempt < 50; attempt++) {
            String name = once(d, rng, coreParts);
            if (name.length() >= 3 && PlayerNames.encodable(name)) return name;
        }
        List<String> shortWords = new ArrayList<>();
        for (var word : d.getAsJsonArray("words")) {
            String part = word.getAsString().toLowerCase(Locale.ROOT);
            if (part.length() <= 4) shortWords.add(part);
        }
        StringBuilder fallback = new StringBuilder();
        for (int i = 0; i < coreParts; i++) fallback.append(cased(shortWords.get(rng.nextInt(shortWords.size())), "camel"));
        return fallback.toString();
    }

    private static String once(JsonObject d, Rng rng, int coreParts) {
        String style = pick(weights(d.getAsJsonObject("case")), rng);
        List<String> parts = new ArrayList<>();
        double word = d.getAsJsonObject("parts").get("word").getAsDouble();
        var words = d.getAsJsonArray("words");
        for (int i = 0; i < coreParts; i++)
            parts.add(rng.nextDouble() < word ? words.get(rng.nextInt(words.size())).getAsString().toLowerCase(Locale.ROOT) : syllables(d.getAsJsonObject("syllable"), rng));
        StringBuilder core = new StringBuilder();
        for (String part : parts) core.append(cased(part, style));
        int max = PlayerNames.MAX_LENGTH;
        if (core.length() > max) return "";
        JsonObject pre = d.getAsJsonObject("prefix");
        boolean prefixed = rng.nextDouble() < pre.get("p").getAsDouble();
        String prefix = prefixed ? pick(weights(pre.getAsJsonObject("pick")), rng) : "";
        String before = style.equals("upper") ? prefix.toUpperCase(Locale.ROOT) : style.equals("lower") ? prefix.toLowerCase(Locale.ROOT) : prefix;
        boolean xx = prefix.equals("xX");
        JsonObject suf = d.getAsJsonObject("suffix");
        // xX…Xx：前缀 xX 配同样的收尾
        if (xx) {
            String after = style.equals("upper") ? "XX" : style.equals("lower") ? "xx" : "Xx";
            return before.length() + core.length() + after.length() <= max ? before + core + after : core.toString();
        }
        StringBuilder b = new StringBuilder(core);
        if (before.length() + b.length() <= max) b.insert(0, before);
        if (rng.nextDouble() < suf.get("p").getAsDouble()) {
            StringBuilder tail = new StringBuilder();
            switch (pick(weights(suf.getAsJsonObject("pick")), rng)) {
                case "digits" -> tail.append(digits(d, rng));
                case "underscoreDigits" -> tail.append('_').append(digits(d, rng));
                case "underscoreTag" -> {
                    tail.append('_');
                    int len = 2 + rng.nextInt(2);
                    for (int i = 0; i < len; i++) tail.append(TAG.charAt(rng.nextInt(TAG.length())));
                }
                case "underscore" -> tail.append('_');
                case "tagWord" -> {
                    var tags = d.getAsJsonArray("tagWords");
                    tail.append('_').append(tags.get(rng.nextInt(tags.size())).getAsString());
                }
                default -> tail.append("gg");
            }
            if (b.length() + tail.length() <= max) b.append(tail);
        }
        return b.toString();
    }

    private static final String TAG = "abcdefghijklmnopqrstuvwxyz0123456789";

    private static String cased(String part, String style) {
        return switch (style) {
            case "upper" -> part.toUpperCase(Locale.ROOT);
            case "lower" -> part;
            default -> Character.toUpperCase(part.charAt(0)) + part.substring(1);
        };
    }

    private static String syllables(JsonObject s, Rng rng) {
        var on = s.getAsJsonArray("onset");
        var vo = s.getAsJsonArray("vowel");
        var close = s.getAsJsonArray("close");
        var fin = s.getAsJsonArray("final");
        int count = Integer.parseInt(pick(weights(s.getAsJsonObject("count")), rng));
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < count - 1; i++) {
            b.append(on.get(rng.nextInt(on.size())).getAsString()).append(vo.get(rng.nextInt(vo.size())).getAsString());
            if (i == 0 && rng.nextDouble() < 0.25) b.append(close.get(rng.nextInt(close.size())).getAsString());
        }
        b.append(fin.get(rng.nextInt(fin.size())).getAsString());
        return b.toString();
    }

    private static String digits(JsonObject d, Rng rng) {
        int len = Integer.parseInt(pick(weights(d.getAsJsonObject("digits")), rng));
        StringBuilder b = new StringBuilder();
        b.append(1 + rng.nextInt(9));
        for (int i = 1; i < len; i++) b.append(rng.nextInt(10));
        return b.toString();
    }

    private static Map<String, Double> weights(JsonObject o) {
        Map<String, Double> w = new LinkedHashMap<>();
        for (var e : o.entrySet()) w.put(e.getKey(), e.getValue().getAsDouble());
        return w;
    }

    private static String pick(Map<String, Double> w, Rng rng) {
        double total = 0;
        for (double v : w.values()) total += v;
        double x = rng.nextDouble() * total;
        for (var e : w.entrySet()) {
            x -= e.getValue();
            if (x < 0) return e.getKey();
        }
        return w.keySet().iterator().next();
    }
}
