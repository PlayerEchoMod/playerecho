package io.github.noncontextual.playerecho.ui;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/**
 * 统一的面板悬停 Lore 样式（守则 16 四段式：守则 15「不可用：」行 → 简介 → 空行 → 键值 → 空行 → ▶ 操作）。
 * 所有行严格左对齐无多余缩进；操作箭头避开红绿区分（左键黄、右键青、Shift 紫）。
 */
final class PanelLore {
    private PanelLore() {}

    static final String PREFIX = "playerecho.pecho.";
    private static final Map<String, String> ZH = zh();

    /**
     * pecho_ui_1214 §12 的面板文案：键 = PREFIX + key，回退串取模组自带的 zh_cn.json（原版客户端没有模组语言，看中文）。
     * 服务端 getString 解析成 Fabric 注入的 en_us，服务端逻辑不读回译文；名字、id、数字只作参数。
     */
    static MutableComponent tr(String key, Object... args) {
        String full = PREFIX + key, zh = ZH.get(full);
        if (zh == null) throw new IllegalArgumentException("zh_cn.json 缺键：" + full);
        return Component.translatableWithFallback(full, zh, args);
    }

    private static Map<String, String> zh() {
        var in = PanelLore.class.getResourceAsStream("/assets/playerecho/lang/zh_cn.json");
        if (in == null) throw new IllegalStateException("缺少 assets/playerecho/lang/zh_cn.json");
        try (var reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            Map<String, String> out = new HashMap<>();
            for (var e : JsonParser.parseReader(reader).getAsJsonObject().entrySet()) out.put(e.getKey(), e.getValue().getAsString());
            return Map.copyOf(out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static Component blank() {
        return Component.empty();
    }

    static Component desc(String text) {
        return Component.literal(text).withStyle(s -> s.withItalic(false).withColor(ChatFormatting.GRAY));
    }

    static Component desc(String text, ChatFormatting color) {
        return desc(Component.literal(text), color);
    }

    static Component desc(Component text, ChatFormatting color) {
        return text.copy().withStyle(s -> s.withItalic(false).withColor(color));
    }

    static Component stat(String label, String value, ChatFormatting valueColor) {
        MutableComponent t = Component.literal(label + "：").withStyle(s -> s.withItalic(false).withColor(ChatFormatting.GRAY));
        t.append(Component.literal(value).withStyle(s -> s.withItalic(false).withColor(valueColor)));
        return t;
    }

    /** TOKBANNER1213 */
    static Component stat(String label, Component value, ChatFormatting valueColor) {
        MutableComponent t = Component.literal(label + "：").withStyle(s -> s.withItalic(false).withColor(ChatFormatting.GRAY));
        t.append(value.copy().withStyle(s -> s.withItalic(false).withColor(valueColor)));
        return t;
    }

    /** 翻译的键值行（hint.field）：标签灰、值按 valueColor */
    static Component stat(Component label, Component value, ChatFormatting valueColor) {
        return tr("hint.field", label, value.copy().withStyle(s -> s.withItalic(false).withColor(valueColor)))
                .withStyle(s -> s.withItalic(false).withColor(ChatFormatting.GRAY));
    }

    /** 一行几组键值，「 ｜ 」隔开（深灰） */
    static Component row(Component... parts) {
        MutableComponent t = Component.empty();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) t.append(Component.literal(" ｜ ").withStyle(s -> s.withItalic(false).withColor(ChatFormatting.DARK_GRAY)));
            t.append(parts[i]);
        }
        return t;
    }

    /** 守则 10 */
    static ChatFormatting switchColor(boolean on) {
        return on ? ChatFormatting.WHITE : ChatFormatting.GOLD;
    }

    static Component left(String what) {
        return action(ChatFormatting.YELLOW, "左键点击", what);
    }

    static Component right(String what) {
        return action(ChatFormatting.AQUA, "右键点击", what);
    }

    static Component shiftRight(String what) {
        return action(ChatFormatting.LIGHT_PURPLE, "Shift+右键", what);
    }

    /** 翻译的点法行：hint = left / right / shift_left / shift_right；箭头色同上（左黄、右青、Shift 紫） */
    static Component action(String hint, Component what) {
        ChatFormatting arrow = switch (hint) {
            case "left" -> ChatFormatting.YELLOW;
            case "right" -> ChatFormatting.AQUA;
            default -> ChatFormatting.LIGHT_PURPLE;
        };
        MutableComponent t = Component.literal("▶ ").withStyle(s -> s.withItalic(false).withColor(arrow));
        t.append(tr("hint." + hint, what).withStyle(s -> s.withItalic(false).withColor(ChatFormatting.GRAY)));
        return t;
    }

    static Component action(ChatFormatting arrowColor, String key, String what) {
        MutableComponent t = Component.literal("▶ ").withStyle(s -> s.withItalic(false).withColor(arrowColor));
        t.append(Component.literal(key).withStyle(s -> s.withItalic(false).withColor(ChatFormatting.WHITE)));
        t.append(Component.literal(" - ").withStyle(s -> s.withItalic(false).withColor(ChatFormatting.DARK_GRAY)));
        t.append(Component.literal(what).withStyle(s -> s.withItalic(false).withColor(ChatFormatting.GRAY)));
        return t;
    }
}
