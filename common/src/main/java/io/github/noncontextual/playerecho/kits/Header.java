package io.github.noncontextual.playerecho.kits;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.kits.KitProtocol.Diagnostic;
import io.github.noncontextual.playerecho.world.WorldState;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 每种定义文件共用的抬头（HEADER1219）：name（一个字符串，或 {"zh_cn": …, "en_us": …}）、icon（物品 id）、group（同组折成一格）、
 * era（重名时写在名字后面）。只管显示，不影响行为
 */
public record Header(Map<String, String> names, String icon, String group, String era) {
    public static final Header NONE = new Header(Map.of(), null, null, null);
    private static final String DEFAULT = "en_us";
    private static final Pattern LANGUAGE = Pattern.compile("[a-z0-9_]{2,16}");

    public Header {
        names = Collections.unmodifiableMap(new LinkedHashMap<>(names));
    }

    /** kit 的 icon 是一件物品，由 kit 自己解，不在这里 */
    static Header kit(JsonObject root) {
        return new Header(names(root), null, text(root, "group"), text(root, "era"));
    }

    /** 读出抬头并从 root 里取走 icon、group、era，name 换成默认语言的那个：正文照只有一个名字时解 */
    public static Header take(JsonObject root) {
        Header h = new Header(names(root), text(root, "icon"), text(root, "group"), text(root, "era"));
        root.addProperty("name", h.name(null));
        root.remove("group");
        root.remove("era");
        return h;
    }

    /** language 没有就用 en_us，再没有就用写在最前面的 */
    public String name(String language) {
        String own = language == null ? null : names.get(language);
        return own != null ? own : names.containsKey(DEFAULT) ? names.get(DEFAULT) : names.values().stream().findFirst().orElse(null);
    }

    /** 玩家客户端的语言；不在线或没有玩家为 null */
    public static String language(UUID player) {
        var server = player == null ? null : WorldState.server();
        var online = server == null ? null : server.getPlayerList().getPlayer(player);
        return online == null ? null : online.clientInformation().language();
    }

    private static Map<String, String> names(JsonObject root) {
        if (!(root.get("name") instanceof JsonObject byLanguage)) return Map.of("", check(root.get("name"), "$.name"));
        if (byLanguage.isEmpty()) throw new Diagnostic("FORMAT", "$.name", "至少写一种语言的名字");
        Map<String, String> out = new LinkedHashMap<>();
        for (var e : byLanguage.entrySet()) {
            String path = "$.name." + e.getKey();
            if (!LANGUAGE.matcher(e.getKey()).matches()) throw new Diagnostic("FORMAT", path, "语言写成 zh_cn、en_us 这样");
            out.put(e.getKey(), check(e.getValue(), path));
        }
        return out;
    }

    private static String check(com.google.gson.JsonElement value, String path) {
        if (!(value instanceof JsonPrimitive p) || !p.isString()) throw new Diagnostic("FORMAT", path, "name 须为字符串，或按语言写的对象");
        String name = p.getAsString();
        if (name.isBlank() || name.codePointCount(0, name.length()) > 50 || name.indexOf('§') >= 0 || name.chars().anyMatch(Character::isISOControl))
            throw new Diagnostic("FORMAT", path, "name 须为 1–50 非空白字符且不含控制字符或 §");
        return name;
    }

    private static String text(JsonObject root, String key) {
        return root.has(key) ? KitProtocol.string(root.get(key), "$." + key) : null;
    }

}
