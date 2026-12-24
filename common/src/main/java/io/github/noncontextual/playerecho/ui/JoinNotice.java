package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.kits.KitStore;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.world.JoinNoticeStore;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.platform.Hooks;
import io.github.noncontextual.playerecho.platform.Platform;
import io.github.noncontextual.playerecho.bot.Bots;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 进入世界提示（docs/design/join_notice_1117.md，作者 11-17）：每名真人每个 mod 版本第一次进这个世界时在聊天栏发一次，Carpet 假人不发；
 * /pecho welcome 随时再看。取代 LeaderUpdateNotice 与内置 kit 升级的动作栏提示。文字在 fakesoldiers/join_notice.json，这里只拼装
 */
public final class JoinNotice {
    public static final String RESOURCE = "/fakesoldiers/join_notice.json";
    /** 开发者面板「进入世界提示」（默认开），存 devSettings.joinNotice */
    public static boolean enabled = true;
    private static JsonObject text;

    private JoinNotice() {}

    public static void register() {
        Hooks.JOIN.register(p -> {
            if (Bots.serverSide(p)) return;
            for (Component t : onJoin(p)) p.displayClientMessage(t, false);
        });
    }

    /** 进世界时：开着、他这一版没看过 → 记下已看过、存盘，返回要发的行；否则空表（GameTest 直接调：Carpet 假人不经 JOIN 的这一步） */
    public static List<Component> onJoin(ServerPlayer p) {
        if (!enabled || !Perm.op(p)) return List.of();
        var root = WorldState.root();
        String uuid = p.getStringUUID(), mod = Platform.I.modVersion();
        if (!JoinNoticeStore.due(root, uuid, mod)) return List.of();
        var current = Kits.builtinVersions(p.level().getServer());
        JoinNoticeStore.markSeen(root, uuid, mod, current);
        WorldState.markDirty();
        return shortcuts(English.wants(p));
    }

    static List<Component> shortcuts(boolean english) {
        return List.of("entry", "dev").stream()
                .<Component>map(key -> render(template(text().getAsJsonObject(key).get("text"), english))).toList();
    }

    /** /pecho welcome：不看开关、不记已看过；kit 那行列这个 mod 版本里升过的 */
    public static List<Component> welcome(ServerPlayer p) {
        String mod = Platform.I.modVersion();
        return lines(Perm.op(p), English.wants(p), mod, JoinNoticeStore.bumpedIn(WorldState.root(), Kits.builtinVersions(p.level().getServer()), mod));
    }

    /** 拼装：管理员全部行，非管理员只有 ops = false 的行；kit 那行只在 bumped 非空时出 */
    static List<Component> lines(boolean op, boolean english, String mod, List<String> bumped) {
        List<Component> out = new ArrayList<>();
        for (var e : text().entrySet()) {
            if (!(e.getValue() instanceof JsonObject line) || !line.has("text")) continue;
            if (!op && line.has("ops") && line.get("ops").getAsBoolean()) continue;
            String s = template(line.get("text"), english);
            if (e.getKey().equals("header")) {
                out.add(Component.literal(s.replace("%s", mod)).withStyle(ChatFormatting.AQUA));
                continue;
            }
            if (e.getKey().equals("kitUpdate")) {
                if (bumped.isEmpty()) continue;
                s = s.replace("%s", kitParts(line, bumped, english));
            }
            out.add(render(s));
        }
        return out;
    }

    /** 翻译表按整句匹配。填参数或拆开可点击的指令后，原句就匹配不到了。 */
    private static String template(com.google.gson.JsonElement value, boolean english) {
        String raw = value.getAsString();
        return english ? English.text(raw) : raw;
    }

    private static String kitParts(JsonObject line, List<String> bumped, boolean english) {
        var root = WorldState.root();
        var split = JoinNoticeStore.split(bumped, id -> KitStore.hasOverride(root, id));
        List<String> parts = new ArrayList<>();
        if (!split.fresh().isEmpty()) parts.add(template(line.get("fresh"), english).replace("%s", names(split.fresh(), english)));
        if (!split.kept().isEmpty()) parts.add(template(line.get("kept"), english).replace("%s", names(split.kept(), english)));
        return String.join(english ? " " : line.get("sep").getAsString(), parts);
    }

    private static String names(List<String> ids, boolean english) {
        return String.join(english ? ", " : "、", ids.stream().map(id -> Kits.builtinName(id, english ? "en_us" : "zh_cn"))
                .map(name -> english ? English.text(name) : name).distinct().toList());
    }

    /** {…} 里的是指令：青色、可点（填进输入框，不执行）；{https://…} 是网址，点了打开；其余灰色 */
    static MutableComponent render(String s) {
        s = fill(s);
        MutableComponent out = Component.empty();
        int i = 0;
        while (i < s.length()) {
            int a = s.indexOf('{', i), b = a < 0 ? -1 : s.indexOf('}', a);
            if (a < 0 || b < 0) {
                out.append(Component.literal(s.substring(i)).withStyle(ChatFormatting.GRAY));
                break;
            }
            if (a > i) out.append(Component.literal(s.substring(i, a)).withStyle(ChatFormatting.GRAY));
            String cmd = s.substring(a + 1, b);
            boolean url = cmd.startsWith("https://");
            out.append(Component.literal(cmd).withStyle(st -> st.withColor(ChatFormatting.AQUA)
                    .withClickEvent(url ? new ClickEvent.OpenUrl(java.net.URI.create(cmd)) : new ClickEvent.SuggestCommand(cmd))
                    .withHoverEvent(new HoverEvent.ShowText(Component.literal(url ? "点一下打开网页" : "点一下填进聊天栏")))));
            i = b + 1;
        }
        return out;
    }

    /** 文字里写死会和代码分家的数，运行时按代码填 */
    public static String fill(String s) {
        return s.replace("%kits%", String.join(" / ", io.github.noncontextual.playerecho.kits.McTiers.KITS))
                .replace("%levelMin%", String.valueOf(io.github.noncontextual.playerecho.army.Proficiencies.MIN_LEVEL))
                .replace("%levelMax%", String.valueOf(io.github.noncontextual.playerecho.army.Proficiencies.MAX_LEVEL))
                .replace("%unitcapNow%", String.valueOf(io.github.noncontextual.playerecho.unit.UnitCap.get()))
                .replace("%unitcap%", String.valueOf(io.github.noncontextual.playerecho.unit.UnitCap.MAX));
    }

    public static JsonObject text() {
        if (text == null) {
            try (InputStream in = JoinNotice.class.getResourceAsStream(RESOURCE)) {
                text = in == null ? new JsonObject() : JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            } catch (Exception ex) {
                ModLog.LOG.warn("进入世界提示读不了：{}", ex.toString());
                text = new JsonObject();
            }
        }
        return text;
    }

    /** 开发者面板的开关：切换并存盘，存不了就退回 */
    static String toggle() {
        boolean previous = enabled;
        if (!WorldState.saveEdit(DevTools.SAVE_KEY, () -> enabled = !previous, () -> enabled = previous)) {
            return "保存失败，进入世界提示未切换";
        }
        return "进入世界提示：" + (enabled ? "开" : "关");
    }
}
