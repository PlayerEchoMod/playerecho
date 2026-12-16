package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AC-CMD-42 ③④（单元）：领袖命令相关类（含出兵任务 StrikeJob 的进度回执，审计 #11）里不直接往聊天栏发提示（sendMessage(…, false) / sendFeedback / 全服 broadcast），只经 LeaderNotify.actionBar；
 * 例外只有设计 §9.1 列出的三类入口（status / help 等主动查询、多行加载错误、键入命令的 sendError）。同一 tick 多条合并成一条
 */
class NotifyRouteTest {
    static final Path SRC = Path.of("common/src/main/java/io/github/noncontextual/playerecho");
    /** 要查的方法范围：整个类，或类里的几个方法（领袖路径）；值为 null = 整个类 */
    static final Map<String, Set<String>> SCOPE = Map.of(
            "army/LeaderDispatcher.java", Set.of(), "army/LeaderClick.java", Set.of(), "army/LeaderCommands.java", Set.of(), "army/LeaderArmy.java", Set.of(), "deploy/StrikeJob.java", Set.of(),
            "ui/SquadPanel.java", Set.of(), "ui/StrikePanel.java", Set.of(), "ui/StrikeInteractions.java", Set.of("onUseItem", "onAttackEntity", "airSwing", "rightClick", "register"),
            "ui/KitEditor.java", Set.of(), "ui/DevTools.java", Set.of());
    /** 允许的入口（方法名）：reply 的 status / 控制台分支、notify 的 status 分支、dev stab（开发者工具） */
    static final Set<String> ALLOWED = Set.of("reply", "notify", "stabNode");

    @Test
    void leaderPathsUseActionBar() throws IOException {
        Pattern bad = Pattern.compile("sendMessage\\([^;]*,\\s*false\\)|sendFeedback\\(|broadcast\\(");
        List<String> hits = new ArrayList<>();
        for (Map.Entry<String, Set<String>> e : SCOPE.entrySet()) {
            List<String> lines = Files.readAllLines(SRC.resolve(e.getKey()), StandardCharsets.UTF_8);
            String method = "";
            Pattern decl = Pattern.compile("^    (?! )(?:public |private |protected )?(?:static )?[\\w<>\\[\\], .]+ (\\w+)\\(.*\\{\\s*$");
            for (int i = 0; i < lines.size(); i++) {
                Matcher d = decl.matcher(lines.get(i));
                if (d.find()) method = d.group(1);
                if (!e.getValue().isEmpty() && !e.getValue().contains(method)) continue;
                if (bad.matcher(lines.get(i)).find() && !ALLOWED.contains(method)) hits.add(e.getKey() + ":" + (i + 1) + " " + method + ": " + lines.get(i).trim());
            }
        }
        assertTrue(hits.isEmpty(), "chat messages on leader paths:\n" + String.join("\n", hits));
    }

    @Test
    void actionBarKeepsIndependentResultColorsWhenCombinedOrTruncated() {
        var normal = net.minecraft.network.chat.Component.literal("详情");
        var success = LeaderNotify.resultText(true, "已应用");
        var failure = LeaderNotify.resultText(false, "装备冲突");
        var merged = LeaderNotify.mergeMessages(List.of(normal, success, failure));
        assertEquals("详情；已应用；装备冲突", merged.getString());
        var parts = merged.getSiblings();
        assertEquals(null, parts.get(0).getStyle().getColor());
        assertEquals(null, parts.get(1).getStyle().getColor());
        assertEquals(net.minecraft.network.chat.TextColor.fromLegacyFormat(net.minecraft.ChatFormatting.AQUA), parts.get(2).getStyle().getColor());
        assertEquals(net.minecraft.network.chat.TextColor.fromLegacyFormat(net.minecraft.ChatFormatting.GOLD), parts.get(4).getStyle().getColor());
        assertEquals(failure, LeaderNotify.mergeMessages(List.of(net.minecraft.network.chat.Component.literal("x".repeat(LeaderNotify.MAX_CHARS)), failure)));
    }

    @Test
    void sameTickMerge() {
        assertEquals("第1队：驻扎；第2队：跟随我", OrderFixtures.merge(List.of("第1队：驻扎", "第2队：跟随我")));
        String a = "第1队已空，第2队改为跟随你", b = "第3队已空，第4队改为跟随你，这一条故意写得很长很长很长很长很长";
        assertEquals(b, OrderFixtures.merge(List.of(a, b)));
        assertEquals("x", OrderFixtures.merge(List.of("x")));
    }
}
