package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.List;

/** 守则 15、16；OR1126 测试口径（C19）。GameTest 里读物品说明只走这里（TestHygieneGuardTest.loreReadsOnlyInLoreAsserts） */
final class LoreAsserts {
    private LoreAsserts() {}

    static final String LEFT = "左键点击", RIGHT = "右键点击", SHIFT_RIGHT = "Shift+右键";

    static String title(ItemStack s) {
        return s.getHoverName().getString();
    }

    /** 说明组件本身（没有 = null）：查「有没有说明」、「用户写的说明原样留着」用 */
    static ItemLore raw(ItemStack s) {
        ItemLore lore = s.get(DataComponents.LORE);
        if (lore == null || lore.lines().stream().noneMatch(LoreAsserts::wrapped)) return lore;
        // 自动换行的续行拼回原句（PanelLore.wrap）
        List<Component> out = new ArrayList<>();
        for (Component line : lore.lines()) {
            if (wrapped(line) && !out.isEmpty()) out.add(out.removeLast().copy().append(line));
            else out.add(line);
        }
        return new ItemLore(out);
    }

    private static boolean wrapped(Component line) {
        return "playerecho:wrapped".equals(line.getStyle().getInsertion());
    }

    static List<Component> components(ItemStack s) {
        var l = raw(s);
        return l == null ? List.of() : l.lines();
    }

    static List<String> lines(ItemStack s) {
        return components(s).stream().map(Component::getString).toList();
    }

    static String kv(ItemStack s, String label) {
        return kv(lines(s), label);
    }

    static String kv(List<String> lines, String label) {
        for (String line : lines) {
            if (line.startsWith(StrikePanel.UNAVAILABLE) || line.startsWith("▶ ")) continue;
            for (String seg : line.split("｜")) {
                seg = seg.trim();
                if (seg.startsWith(label + "：")) return seg.substring(label.length() + 1);
            }
        }
        return null;
    }

    static boolean hasKv(List<String> lines, String label, String value) {
        return value.equals(kv(lines, label));
    }

    static boolean hasKv(List<String> lines, String label) {
        return kv(lines, label) != null;
    }

    /** 守则 4 */
    static String current(ItemStack s) {
        return kv(s, "当前");
    }

    static String action(ItemStack s, String key) {
        return action(lines(s), key);
    }

    static String action(List<String> lines, String key) {
        String head = "▶ " + key + " - ";
        for (String line : lines) if (line.startsWith(head)) return line.substring(head.length());
        return null;
    }

    static List<String> actions(List<String> lines) {
        return lines.stream().filter(l -> l.startsWith("▶ ")).toList();
    }

    /** 守则 16 */
    static boolean actionsLast(List<String> lines) {
        List<String> last = new ArrayList<>();
        for (String l : lines) {
            if (l.isEmpty()) last = new ArrayList<>();
            else last.add(l);
        }
        return !last.isEmpty() && last.stream().allMatch(l -> l.startsWith("▶ ")) && actions(lines).size() == last.size();
    }

    static boolean hasLeft(List<String> lines, String what) {
        return what.equals(action(lines, LEFT));
    }

    static boolean hasRight(List<String> lines, String what) {
        return what.equals(action(lines, RIGHT));
    }

    static String left(ItemStack s) {
        return action(s, LEFT);
    }

    static String right(ItemStack s) {
        return action(s, RIGHT);
    }

    /** 守则 16 */
    static List<String> intro(ItemStack s) {
        List<String> out = new ArrayList<>();
        for (String line : lines(s)) {
            if (line.startsWith(StrikePanel.UNAVAILABLE)) continue;
            if (line.isEmpty() || line.startsWith("▶ ")) break;
            out.add(line);
        }
        return out;
    }

    /** 守则 15 */
    static String unavailable(ItemStack s) {
        List<Component> l = components(s);
        return l.isEmpty() || !unavailableStyled(l.get(0)) ? null : l.get(0).getString().substring(StrikePanel.UNAVAILABLE.length());
    }

    static boolean unavailableStyled(Component line) {
        return line.getString().startsWith(StrikePanel.UNAVAILABLE)
                && TextColor.fromLegacyFormat(ChatFormatting.GRAY).equals(line.getStyle().getColor())
                && !line.getSiblings().isEmpty()
                && TextColor.fromLegacyFormat(ChatFormatting.YELLOW).equals(line.getSiblings().getFirst().getStyle().getColor());
    }

    static TextColor leadColor(Component line) {
        if (line.plainCopy().getString().isEmpty() && !line.getSiblings().isEmpty()) return leadColor(line.getSiblings().getFirst());
        return line.getStyle().getColor();
    }

    static boolean periodStyled(Component line) {
        var aqua = TextColor.fromLegacyFormat(ChatFormatting.AQUA);
        if (!line.plainCopy().getString().equals("时期：")) return aqua.equals(leadColor(line));
        return TextColor.fromLegacyFormat(ChatFormatting.GRAY).equals(leadColor(line))
                && line.getSiblings().size() == 1 && aqua.equals(leadColor(line.getSiblings().getFirst()));
    }

    static TextColor kvColor(ItemStack s, String label) {
        for (Component c : components(s)) {
            if (!c.getString().startsWith(label + "：") || c.getSiblings().isEmpty()) continue;
            return c.getSiblings().getFirst().getStyle().getColor();
        }
        return null;
    }

    /** 旧测试的拍平写法（每行后接换行）；C19：新断言按段（kv / action / intro / lines）查，别在拍平串上 contains */
    static String text(ItemStack s) {
        StringBuilder b = new StringBuilder();
        for (String l : lines(s)) b.append(l).append('\n');
        return b.toString();
    }

    static String text(StrikePanel h, StrikePanel.Control c) {
        return text(h.getSlot(PanelFixtures.slot(h.view(), c)).getItem());
    }

    static String dump(ItemStack s) {
        return title(s) + " | " + String.join(" | ", lines(s));
    }
}
