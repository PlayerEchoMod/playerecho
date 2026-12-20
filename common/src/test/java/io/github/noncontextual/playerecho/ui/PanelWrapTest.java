package io.github.noncontextual.playerecho.ui;

import java.util.stream.Collectors;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 说明行自动换行：每行不超宽，拼回去一字不差，短行原样 */
class PanelWrapTest {
    private static int width(String s) {
        return s.codePoints().map(cp -> cp >= 0x2E80 ? 2 : 1).sum();
    }

    @Test void longLinesWrapWithoutLosingText() {
        for (String key : new String[]{"bot.help.skin", "faction.help.list", "fn.formula.normal", "bot.invalid_png"}) {
            Component line = PanelLore.desc(PanelLore.tr(key), ChatFormatting.GRAY);
            var rows = PanelLore.wrap(line);
            assertTrue(rows.size() > 1, key);
            assertEquals(line.getString(), rows.stream().map(Component::getString).collect(Collectors.joining()), key);
            for (int i = 0; i < rows.size(); i++) {
                assertTrue(width(rows.get(i).getString()) <= PanelLore.WIDTH, rows.get(i).getString());
                assertEquals(i > 0, PanelLore.WRAPPED.equals(rows.get(i).getStyle().getInsertion()), key);
            }
        }
        Component path = Component.literal("a".repeat(200));
        assertEquals("a".repeat(200), PanelLore.wrap(path).stream().map(Component::getString).collect(Collectors.joining()));
        Component small = Component.literal("短句");
        assertSame(small, PanelLore.wrap(small).getFirst());
    }
}
