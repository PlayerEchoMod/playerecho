package io.github.noncontextual.playerecho.ui;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.contents.PlainTextContents;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundCommandSuggestionsPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetCursorItemPacket;
import net.minecraft.network.protocol.game.ClientboundSetPlayerInventoryPacket;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

/**
 * 英文界面（docs/i18n/README.md）：代码和数据里只写中文，包发给不用中文的玩家之前在这里换成英文，服务端逻辑看不到英文。
 * 对照表 fakesoldiers/i18n/en.json：键 = 中文原句（拼进去的值写 %s）或翻译键，值 = 英文（%s 按顺序，%2$s 按序号）。
 */
public final class English {
    private English() {}

    /** 玩家自己选的语言，存成玩家标签；没有标签按客户端的游戏语言 */
    public static final String ZH = "playerecho.lang.zh", EN = "playerecho.lang.en";

    private static final int CACHE = 8192;
    private static final Pattern SLOT = Pattern.compile("%(?:(\\d+)\\$)?s"), SPLIT = Pattern.compile("(?<=[：，。；（）「」｜·、→ \\n])|(?=[：，。；（）「」｜·、→ \\n])");
    private static final Pattern COUNTED = Pattern.compile("([+\\-]?\\d[\\d./%]*) ?(\\D.*)");
    private static final Map<String, String> PUNCTUATION = Map.ofEntries(Map.entry("：", ": "), Map.entry("，", ", "), Map.entry("。", ". "), Map.entry("；", "; "),
            Map.entry("（", " ("), Map.entry("）", ") "), Map.entry("「", "\""), Map.entry("」", "\""), Map.entry("、", ", "));
    private static final Map<String, String> TABLE = load();
    private static final Map<String, List<Template>> TEMPLATES = templates();
    private static final Map<String, String> SEEN = new ConcurrentHashMap<>();

    /** order[i] = 第 i 个捕获组是第几个参数 */
    private record Template(Pattern pattern, int[] order, int weight, String english) {}

    public static boolean wants(ServerPlayer p) {
        var tags = p.getTags();
        return !tags.contains(ZH) && (tags.contains(EN) || !p.clientInformation().language().startsWith("zh"));
    }

    /** 装在 Hooks.outgoing 上 */
    public static Packet<?> outgoing(ServerPlayer p, Packet<?> packet) {
        return wants(p) ? packet(p, packet) : packet;
    }

    private static Packet<?> packet(ServerPlayer p, Packet<?> packet) {
        return switch (packet) {
            case ClientboundSystemChatPacket c -> new ClientboundSystemChatPacket(text(c.content()), c.overlay());
            case ClientboundSetActionBarTextPacket c -> new ClientboundSetActionBarTextPacket(text(c.text()));
            case ClientboundSetTitleTextPacket c -> new ClientboundSetTitleTextPacket(text(c.text()));
            case ClientboundSetSubtitleTextPacket c -> new ClientboundSetSubtitleTextPacket(text(c.text()));
            case ClientboundOpenScreenPacket c -> new ClientboundOpenScreenPacket(c.getContainerId(), c.getType(), text(c.getTitle()));
            case ClientboundCommandSuggestionsPacket c -> new ClientboundCommandSuggestionsPacket(c.id(), c.start(), c.length(),
                    c.suggestions().stream().map(e -> new ClientboundCommandSuggestionsPacket.Entry(e.text(), e.tooltip().map(English::text))).toList());
            case ClientboundContainerSetContentPacket c -> new ClientboundContainerSetContentPacket(c.containerId(), c.stateId(),
                    java.util.stream.IntStream.range(0, c.items().size()).mapToObj(i -> shows(p, c.containerId(), i) ? item(c.items().get(i)) : c.items().get(i)).toList(),
                    p.isCreative() ? c.carriedItem() : item(c.carriedItem()));
            case ClientboundContainerSetSlotPacket c when shows(p, c.getContainerId(), c.getSlot()) ->
                    new ClientboundContainerSetSlotPacket(c.getContainerId(), c.getStateId(), c.getSlot(), item(c.getItem()));
            case ClientboundSetPlayerInventoryPacket c when !p.isCreative() -> new ClientboundSetPlayerInventoryPacket(c.slot(), item(c.contents()));
            case ClientboundSetCursorItemPacket c when !p.isCreative() -> new ClientboundSetCursorItemPacket(item(c.contents()));
            case ClientboundGameEventPacket c when c.getEvent() == ClientboundGameEventPacket.CHANGE_GAME_MODE && p.isCreative() -> {
                // 进创造之前把背包里的物品换回原样，见 shows
                p.inventoryMenu.sendAllDataToRemote();
                yield packet;
            }
            default -> packet;
        };
    }

    /**
     * 这一格只给玩家看，换了不会写回服务器：创造模式的客户端会把自己背包里的物品整个交回来，铁砧会把物品名当成玩家输入交回来，这两处不换
     */
    private static boolean shows(ServerPlayer p, int container, int slot) {
        if (container == 0) return !p.isCreative();
        if (p.containerMenu instanceof AnvilMenu) return false;
        return !p.isCreative() || slot < p.containerMenu.slots.size() - Inventory.INVENTORY_SIZE;
    }

    static ItemStack item(ItemStack stack) {
        Component name = stack.get(DataComponents.CUSTOM_NAME);
        ItemLore lore = stack.get(DataComponents.LORE);
        boolean named = name != null && chinese(name), told = lore != null && lore.lines().stream().anyMatch(English::chinese);
        if (!named && !told) return stack;
        ItemStack out = stack.copy();
        if (named) out.set(DataComponents.CUSTOM_NAME, text(name));
        if (told) {
            List<Component> lines = new ArrayList<>();
            List<Component> zh = lore.lines();
            for (int from = 0, to; from < zh.size(); from = to) {
                // 中文按宽度拆开的续行并回整句再换
                for (to = from + 1; to < zh.size() && PanelLore.WRAPPED.equals(zh.get(to).getStyle().getInsertion()); ) to++;
                Component whole = PanelLore.whole(zh.get(from));
                lines.addAll(PanelLore.wrap(text(whole != null ? whole : joined(zh.subList(from, to)))));
            }
            out.set(DataComponents.LORE, new ItemLore(lines.size() > ItemLore.MAX_LINES ? lines.subList(0, ItemLore.MAX_LINES) : lines));
        }
        return out;
    }

    /** 存过档的物品只剩拆开的几行：同一样式的相邻段接回一段 */
    private static Component joined(List<Component> rows) {
        if (rows.size() == 1) return rows.getFirst();
        MutableComponent out = Component.empty();
        StringBuilder run = new StringBuilder();
        Style style = null;
        for (Component row : rows) for (Component part : row.toFlatList()) {
            Style s = part.getStyle().withInsertion(null);
            if (style != null && !style.equals(s)) {
                out.append(Component.literal(run.toString()).setStyle(style));
                run.setLength(0);
            }
            style = s;
            run.append(part.getString());
        }
        return style == null ? out : out.append(Component.literal(run.toString()).setStyle(style));
    }

    public static Component text(Component c) {
        if (!chinese(c)) return c;
        MutableComponent out = switch (c.getContents()) {
            case PlainTextContents t -> Component.literal(text(t.text()));
            case TranslatableContents t -> translated(t);
            default -> MutableComponent.create(c.getContents());
        };
        out.setStyle(c.getStyle());
        if (c.getStyle().getHoverEvent() instanceof HoverEvent.ShowText h) out.withStyle(s -> s.withHoverEvent(new HoverEvent.ShowText(text(h.value()))));
        for (Component s : c.getSiblings()) out.append(text(s));
        return out;
    }

    private static MutableComponent translated(TranslatableContents t) {
        Object[] args = java.util.Arrays.stream(t.getArgs()).map(a -> a instanceof Component x ? text(x) : a instanceof String s ? text(s) : a).toArray();
        String fallback = t.getFallback();
        String english = TABLE.get(t.getKey());
        if (english == null && fallback != null) english = TABLE.getOrDefault(fallback.strip(), fallback);
        // 客户端的中文语言文件里也有这个键：选了英文的人要看到英文，所以换一个它查不到的键
        return english == null ? Component.translatable(t.getKey(), args) : Component.translatableWithFallback(t.getKey() + ".english", english, args);
    }

    static String text(String zh) {
        if (!chinese(zh)) return zh;
        String known = SEEN.get(zh);
        if (known != null) return known;
        String out = find(zh);
        if (out == null) {
            StringBuilder b = new StringBuilder();
            String[] parts = SPLIT.split(zh);
            for (int i = 0, to; i < parts.length; i = to) {
                // 从这里起对得上的最长一段
                String english = null;
                for (to = parts.length; to > i + 1; to--) {
                    String span = String.join("", java.util.Arrays.asList(parts).subList(i, to));
                    if (PUNCTUATION.containsKey(parts[i]) || !chinese(span)) continue;
                    if ((english = find(span)) != null) break;
                }
                if (english == null) {
                    String mark = PUNCTUATION.get(parts[i]);
                    english = mark != null ? mark : chinese(parts[i]) ? find(parts[i]) : parts[i];
                }
                b.append(english == null ? parts[i] : english);
            }
            out = b.toString().replace("  ", " ").replace(") .", ").").replace(") ,", "),").stripTrailing();
        }
        if (SEEN.size() >= CACHE) SEEN.clear();
        SEEN.put(zh, out);
        return out;
    }

    /** 整句在表里，或对得上一句带值的；对不上为 null */
    private static String find(String raw) {
        String zh = raw.strip();
        int from = raw.indexOf(zh);
        String out = TABLE.get(zh);
        if (out == null) {
            Template best = null;
            Matcher match = null;
            for (int i = 0; i + 1 < zh.length(); i++) {
                for (Template t : TEMPLATES.getOrDefault(zh.substring(i, i + 2), List.of())) {
                    if (best != null && t.weight <= best.weight) continue;
                    Matcher m = t.pattern.matcher(zh);
                    if (!m.matches()) continue;
                    best = t;
                    match = m;
                }
            }
            if (best == null) {
                // 「3 个 Bot」一类：数字是前面拼上去的
                Matcher n = COUNTED.matcher(zh);
                String rest = n.matches() ? TABLE.get(n.group(2)) : null;
                return rest == null ? null : raw.substring(0, from) + n.group(1) + " " + rest.strip() + raw.substring(from + zh.length());
            }
            String[] args = new String[best.order.length];
            for (int i = 0; i < args.length; i++) args[best.order[i]] = text(match.group(i + 1));
            out = fill(best.english, args);
        }
        return raw.substring(0, from) + out + raw.substring(from + zh.length());
    }

    private static String fill(String english, String[] args) {
        StringBuilder out = new StringBuilder();
        Matcher m = SLOT.matcher(english);
        int next = 0, from = 0;
        while (m.find()) {
            out.append(english, from, from = m.start());
            int at = m.group(1) == null ? next++ : Integer.parseInt(m.group(1)) - 1;
            String arg = at < args.length ? args[at] : "";
            // 中文词之间没有空格，译成英文要补
            if (!arg.isEmpty() && !out.isEmpty() && Character.isLetter(out.charAt(out.length() - 1)) && Character.isLetter(arg.charAt(0))) out.append(' ');
            out.append(arg);
            from = m.end();
            if (!arg.isEmpty() && from < english.length() && Character.isLetter(arg.charAt(arg.length() - 1)) && Character.isLetter(english.charAt(from))) out.append(' ');
        }
        return out.append(english.substring(from)).toString();
    }

    private static boolean chinese(Component c) {
        if (switch (c.getContents()) {
            case PlainTextContents t -> chinese(t.text());
            case TranslatableContents t -> t.getKey().startsWith("playerecho.") || t.getFallback() != null && chinese(t.getFallback())
                    || java.util.Arrays.stream(t.getArgs()).anyMatch(a -> a instanceof Component x ? chinese(x) : a instanceof String s && chinese(s));
            default -> false;
        }) return true;
        if (c.getStyle().getHoverEvent() instanceof HoverEvent.ShowText h && chinese(h.value())) return true;
        for (Component s : c.getSiblings()) if (chinese(s)) return true;
        return false;
    }

    static boolean chinese(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '\u4e00' && c <= '\u9fff' || c == '：' || c == '，' || c == '（' || c == '）') return true;
        }
        return false;
    }

    private static Map<String, List<Template>> templates() {
        Map<String, List<Template>> out = new HashMap<>();
        TABLE.forEach((zh, english) -> {
            Matcher m = SLOT.matcher(zh);
            StringBuilder regex = new StringBuilder();
            List<Integer> order = new ArrayList<>();
            String longest = "";
            int from = 0, weight = 0;
            while (true) {
                boolean more = m.find();
                String fixed = zh.substring(from, more ? m.start() : zh.length());
                regex.append(Pattern.quote(fixed));
                weight += fixed.length();
                if (fixed.length() > longest.length()) longest = fixed;
                if (!more) break;
                order.add(m.group(1) == null ? order.size() : Integer.parseInt(m.group(1)) - 1);
                regex.append("(.*?)");
                from = m.end();
            }
            if (order.isEmpty() || longest.length() < 2 || !chinese(zh)) return;
            out.computeIfAbsent(longest.substring(0, 2), k -> new ArrayList<>())
                    .add(new Template(Pattern.compile(regex.toString(), Pattern.DOTALL), order.stream().mapToInt(Integer::intValue).toArray(), weight, english));
        });
        return out;
    }

    static Map<String, String> load() {
        var in = English.class.getResourceAsStream("/fakesoldiers/i18n/en.json");
        if (in == null) throw new IllegalStateException("缺少 fakesoldiers/i18n/en.json");
        try (var reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            Map<String, String> out = new HashMap<>();
            JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
            for (var e : root.entrySet()) out.put(e.getKey(), e.getValue().getAsString());
            // SPLIT 会把句首中文标点与外层括号拆成独立段；为这类条目补齐去标点后的裸键（如「，末影箱已替换」→「末影箱已替换」）
            Map<String, String> bare = new HashMap<>();
            out.forEach((k, v) -> registerBare(bare, out, k, v));
            out.putAll(bare);
            return Map.copyOf(out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void registerBare(Map<String, String> bare, Map<String, String> all, String k, String v) {
        if (k.length() < 2) return;
        String zk = null, ev = null;
        char first = k.charAt(0);
        if (first == '（' && k.endsWith("）")) {
            zk = k.substring(1, k.length() - 1).strip();
            String vs = v.strip();
            ev = vs.startsWith("(") && vs.endsWith(")") ? vs.substring(1, vs.length() - 1).strip() : vs;
        } else if (first == '「' && k.endsWith("」")) {
            zk = k.substring(1, k.length() - 1).strip();
            String vs = v.strip();
            ev = vs.startsWith("\"") && vs.endsWith("\"") ? vs.substring(1, vs.length() - 1).strip() : vs;
        } else if ("，。；：·".indexOf(first) >= 0) {
            zk = k.substring(1).strip();
            String vs = v.strip();
            ev = !vs.isEmpty() && ",.;:·".indexOf(vs.charAt(0)) >= 0 ? vs.substring(1).strip() : vs;
        }
        if (zk != null && !zk.isEmpty() && !ev.isEmpty() && !all.containsKey(zk)) bare.putIfAbsent(zk, ev);
    }
}
