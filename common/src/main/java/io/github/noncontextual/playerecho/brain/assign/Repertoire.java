package io.github.noncontextual.playerecho.brain.assign;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** 作者 11-14「不要和完全体混淆」：档位决定熟练度，这一层只限定招式。只在生成时解析，不扫描现役兵。 */
public final class Repertoire {
    public record Option(String id, String label, String note) {}
    private static final JsonObject DATA = read();
    public static final List<Option> OPTIONS = DATA.getAsJsonObject("options").entrySet().stream()
            .map(e -> new Option(e.getKey(), e.getValue().getAsJsonObject().get("label").getAsString(),
                    e.getValue().getAsJsonObject().get("note").getAsString())).toList();
    public static final Option DEFAULT = of("canon");
    private static Option current = DEFAULT;

    private Repertoire() {}

    private static JsonObject read() {
        try (var in = Repertoire.class.getResourceAsStream("/fakesoldiers/repertoires.json")) {
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception ex) { throw new IllegalStateException("repertoires.json", ex); }
    }

    public static Option of(String id) { return OPTIONS.stream().filter(o -> o.id().equals(id)).findFirst().orElse(null); }
    public static Option current() {
        Option forced = of(SwitchRegistry.property("playerecho.repertoire", ""));
        return forced == null ? current : forced;
    }
    public static void set(Option option) { current = option == null ? DEFAULT : option; }
    public static Option stored() { return current; }
    public static Option next() { return OPTIONS.get((OPTIONS.indexOf(stored()) + 1) % OPTIONS.size()); }

    public static ResolvedProfile apply(ResolvedProfile profile, String faction, String rank) {
        return apply(profile, faction, rank, current());
    }

    /**
     * 打法表按阵营分节（factions.&lt;阵营&gt;：受限的兵种 + 每个选项叠的层）；选项名全局一份。阵营没有一节、兵种不在它的 ranks 里、
     * 或这个选项在这一节没有写层：原样返回（LAW 的 elytramacer 在「原剧」下保留烟花锤，靠的就是 LAW 一节不写它）
     */
    public static ResolvedProfile apply(ResolvedProfile profile, String faction, String rank, Option option) {
        JsonObject section = DATA.getAsJsonObject("factions").getAsJsonObject(faction);
        if (section == null || section.getAsJsonArray("ranks").asList().stream().noneMatch(e -> e.getAsString().equals(rank))) return profile;
        return overlay(profile, section, option);
    }

    /** 内置打法写明用哪一节（presets.json styles.&lt;键&gt;.repertoire）：不看兵种名单，叠当前选项的层；section = null 原样 */
    public static ResolvedProfile apply(ResolvedProfile profile, String section) {
        return section == null ? profile : overlay(profile, DATA.getAsJsonObject("factions").getAsJsonObject(section), current());
    }

    public static boolean has(String section) {
        return DATA.getAsJsonObject("factions").has(section);
    }

    private static ResolvedProfile overlay(ResolvedProfile profile, JsonObject section, Option option) {
        JsonObject overlay = section.getAsJsonObject("overlays").getAsJsonObject(option.id());
        return overlay == null || !overlay.has("layer") ? profile : profile.withOverlay(overlay.getAsJsonObject("layer"));
    }
}
