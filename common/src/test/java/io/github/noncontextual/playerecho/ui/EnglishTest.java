package io.github.noncontextual.playerecho.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import com.google.gson.JsonParser;
import net.minecraft.ChatFormatting;
import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class EnglishTest {
    private static final Pattern SLOT = Pattern.compile("%(?:\\d+\\$)?s");

    @BeforeAll
    static void boot() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    /** 英文里没有中文，拼进去的值不比中文多 */
    @Test
    void everyEntryIsEnglish() {
        List<String> bad = new ArrayList<>();
        English.load().forEach((zh, english) -> {
            if (english.isBlank() || English.chinese(english)) bad.add(zh + " = " + english);
            if (English.chinese(zh) && SLOT.matcher(english).results().count() > SLOT.matcher(zh).results().count()) bad.add("slots: " + zh + " = " + english);
        });
        assertEquals(List.of(), bad);
        for (String line : List.of("Wemmbu（隐身骑士（S2））", "时期：Zam 帝国首领（S2）", "迷雾文明", "海盗船员", "直径", "敌军波次"))
            assertFalse(English.chinese(English.text(line)), line);
    }

    /** 语言文件里的每一句都有英文 */
    @Test
    void everyPanelKeyIsTranslated() throws IOException {
        Map<String, String> table = English.load();
        var zh = JsonParser.parseString(Files.readString(Path.of("common/src/main/resources/assets/playerecho/lang/zh_cn.json"), StandardCharsets.UTF_8)).getAsJsonObject();
        List<String> missing = new ArrayList<>();
        for (var e : zh.entrySet()) {
            String s = e.getValue().getAsString();
            if (English.chinese(s) && !table.containsKey(s.strip())) missing.add(e.getKey());
        }
        assertEquals(List.of(), missing);
    }

    @Test
    void welcomeTranslatesBeforeSplittingLinksAndFillingValues() {
        var zh = JoinNotice.shortcuts(false);
        var en = JoinNotice.shortcuts(true);
        assertEquals(List.of("/pecho  主面板", "/pecho dev  开发者面板"), zh.stream().map(Component::getString).toList());
        assertEquals(List.of("/pecho  Main menu", "/pecho dev  Developer menu"), en.stream().map(Component::getString).toList());
        for (var lines : List.of(zh, en)) {
            for (Component line : lines) {
                var link = line.getSiblings().getFirst();
                assertEquals(new net.minecraft.network.chat.ClickEvent.SuggestCommand(link.getString()), link.getStyle().getClickEvent());
            }
        }
        for (Component line : JoinNotice.lines(true, true, "test", List.of("person:Arachn1d.player"))) {
            String text = line.getString();
            assertFalse(English.chinese(text) || text.contains("%") || text.contains("{"), text);
        }
    }

    @Test
    void textWithoutChineseIsUntouched() {
        Component c = Component.literal("NULL").withStyle(ChatFormatting.RED);
        assertTrue(English.text(c) == c);
        ItemStack stack = new ItemStack(Items.STONE);
        assertTrue(English.item(stack) == stack);
    }

    /** 面板文案整条换掉，样式留着；键也换，客户端的中文语言文件盖不回去 */
    @Test
    void panelTextKeepsStyleAndDropsTheChineseKey() {
        Component out = English.text(PanelLore.tr("special.shield").withStyle(ChatFormatting.AQUA));
        assertFalse(English.chinese(out.getString()), out.getString());
        assertEquals(ChatFormatting.AQUA.getColor(), out.getStyle().getColor().getValue());
        assertTrue(out.toString().contains("special.shield.english"), out.toString());
    }

    /** 箭头拼接的出兵方式列表、带空格的面板标题、信物说明与号角投送文案在英文下不漏中文 */
    @Test
    void arrowJoinedDeployCycleAndHornLabelsTranslateCleanly() {
        String cycle = English.text("换出兵方式（地狱门 → 珍珠投送 → 隐身投送）");
        assertFalse(English.chinese(cycle), cycle);
        assertEquals("Change deployment method (Nether portal → Pearl deployment → Stealth deployment)", cycle);
        for (String sample : List.of(
                "NULL SpokeIsHere 首领面板",
                "洞穴王国 首领面板",
                "灵魂守护者 首领面板",
                "NULL SpokeIsHere 出兵",
                "主手 潜行 + 右键 首领面板",
                "主手 潜行 + 右键 打开首领面板",
                "主手右键 首领面板",
                "主手潜行 + 右键己方 Bot 查看信息",
                "主手右键己方 Bot 查看信息",
                "左键 执行已选命令",
                "钩中一名己方黑手党 Bot 时，该 Bot 坠入虚空",
                "自动化",
                "号角投送",
                "号角投送目标",
                "右键 号角投送（4 名）",
                "号角待命：4 名",
                "右键 号角投送：未分配",
                "已领取 NULL 士兵，末影箱已替换",
                "T1（最强）",
                "NULL · SpokeIsHere 的首领信物，按 SpokeIsHere 开能力、出编制。重新领取后，现有的 NULL 军会解散，原来的信物失效")) {
            String out = English.text(sample);
            assertFalse(English.chinese(out), sample + " -> " + out);
        }
    }

    /** 拆成几行的说明按整句换，原来的物品不动；存过档、只剩几行的也一样 */
    @Test
    void wrappedLoreIsTranslatedAsOneSentence() {
        Component whole = PanelLore.desc(PanelLore.tr("special.help"), ChatFormatting.GRAY);
        List<Component> rows = PanelLore.wrap(whole);
        assertTrue(rows.size() > 1);
        ItemStack stack = new ItemStack(Items.STONE);
        stack.set(DataComponents.LORE, new ItemLore(rows));
        String first = told(English.item(stack));
        assertFalse(English.chinese(first), first);
        assertEquals(rows, stack.get(DataComponents.LORE).lines());

        List<Component> loaded = rows.stream().map(r -> (Component) r.copy()).toList();
        ItemStack saved = new ItemStack(Items.STONE);
        saved.set(DataComponents.LORE, new ItemLore(loaded));
        assertEquals(first, told(English.item(saved)));
    }

    private static String told(ItemStack stack) {
        return String.join("", stack.get(DataComponents.LORE).lines().stream().map(Component::getString).toList());
    }
}
