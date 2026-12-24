package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.ui.PanelFlow;
import io.github.noncontextual.playerecho.ui.PanelSpec;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 确认格两种、每个流程的走向（作者 11-07）：面板确认格的名字只从 PanelFlow 取；PanelFlow.FLOWS 是唯一来源，COMMANDS.md §10 的表从它生成
 * （编队属性页的跳转另由 StanceFlowTest 跑状态机）
 */
class PanelFlowTest {
    static final Path DOC = Path.of("docs/COMMANDS.md");
    static final String BEGIN = "<!-- 下表由 PanelFlowTest 从 PanelFlow.FLOWS 生成，改流程改 PanelFlow，别手改 -->", END = "<!-- /PanelFlow.FLOWS -->";

    /** COMMANDS.md §10 的表 = FLOWS 生成的样子（AG1128 R7 第 4 项：代码是唯一来源，文档是生成段）；不一致时把今天的表写到 build/arch/panel_flows.md */
    @Test void designTableIsGeneratedFromFlows() throws IOException {
        String doc = Files.readString(DOC, StandardCharsets.UTF_8).replace("\r\n", "\n");
        int a = doc.indexOf(BEGIN), b = doc.indexOf(END);
        assertTrue(a >= 0 && b > a, "COMMANDS.md §10 needs the generated block markers");
        String want = table();
        if (!doc.substring(a + BEGIN.length(), b).strip().equals(want.strip())) {
            Files.createDirectories(Path.of("build/arch"));
            Files.writeString(Path.of("build/arch/panel_flows.md"), want, StandardCharsets.UTF_8);
            fail("COMMANDS.md §10 differs from PanelFlow.FLOWS; paste build/arch/panel_flows.md between the markers");
        }
    }

    static String table() {
        StringBuilder out = new StringBuilder("| 流程 | 页（依次） | 每页的确认格 | 去哪 | 应用了什么 |\n|---|---|---|---|---|\n");
        for (PanelFlow.Flow f : PanelFlow.FLOWS) {
            List<String> pages = new ArrayList<>(), confirms = new ArrayList<>();
            for (PanelFlow.Step s : f.steps()) {
                pages.add(s.page());
                confirms.add(switch (s.kind()) {
                    case SUB, NEXT, ACT -> "「" + s.confirm() + "」";
                    case PICK -> "（点选项 = 下一步）";
                    case CHOICE -> "没有（点了就记）";
                    case DIRECT -> "没有（点格子本身就执行）";
                    case NONE -> "没有";
                });
            }
            out.append("| ").append(f.name()).append(" | ").append(String.join(" → ", pages)).append(" | ").append(String.join(" → ", confirms))
                    .append(" | ").append(f.steps().getLast().to()).append(" | ").append(f.applies()).append(" |\n");
        }
        return out.toString();
    }

    /** 确认格的名字只从 PanelFlow 取：确认格位上不许直接写字面量名字 */
    @Test void confirmCellsTakeTheirNamesFromPanelFlow() throws IOException {
        Pattern literal = Pattern.compile("(CONFIRM|SAVE|run)\\s*,\\s*(StrikePanel\\.)?button\\(Items\\.\\w+\\s*,\\s*\"");
        List<String> bad = new ArrayList<>();
        try (var files = Files.walk(Path.of("common/src/main/java"))) {
            for (Path f : (Iterable<Path>) files.filter(x -> x.toString().endsWith(".java"))::iterator) {
                List<String> lines = Files.readAllLines(f, StandardCharsets.UTF_8);
                for (int i = 0; i < lines.size(); i++) if (literal.matcher(lines.get(i)).find()) bad.add(f.getFileName() + ":" + (i + 1));
            }
        }
        assertEquals(List.of(), bad);
    }

    @Test void countedConfirmNames() {
        assertEquals("生成 3 名", PanelFlow.generate(3));
        assertEquals("送回待命区：3 名", PanelFlow.returnStage(3));
        assertEquals("开启滞留图腾 / 关闭滞留图腾", PanelFlow.totem(true) + " / " + PanelFlow.totem(false));
        assertEquals(PanelFlow.generate(0).replace("0", "N"), PanelFixtures.flow("生成").steps().getLast().confirm());
        assertEquals(PanelFlow.returnStage(0).replace("0", "N"), PanelFixtures.flow("送回待命区").steps().getLast().confirm());
        assertEquals(PanelFlow.withdraw(0).replace("0", "N"), PanelFixtures.flow("遣散").steps().getLast().confirm());
        assertEquals(PanelFlow.assign(0).replace("0", "N"), PanelFixtures.flow("分配号角投送").steps().getLast().confirm());
    }

    /**
     * 确认格不混：多选子属性 =「确定（返回）」回上一级；单选子属性 / 单选页没有确认格（作者 11-08 晚）；下一步 =「下一步：X」；最后一步写真行为（不叫「确认」）
     */
    @Test void confirmKindsNeverMix() {
        for (PanelFlow.Flow f : PanelFlow.FLOWS)
            for (PanelFlow.Step s : f.steps()) {
                String at = f.name() + " / " + s.page();
                switch (s.kind()) {
                    case SUB -> {
                        assertEquals("确定（返回）", s.confirm(), at);
                        assertNotEquals(PanelFlow.MAIN, s.to(), at + ": a sub-property confirm goes one level up, never to the main panel");
                        assertEquals("只记草稿", f.applies(), at + ": a sub-property page applies nothing");
                    }
                    case CHOICE -> {
                        assertNull(s.confirm(), at + ": a single-choice sub-property page has no confirm cell");
                        assertNotEquals(PanelFlow.MAIN, s.to(), at + ": the click records and returns to the settings page");
                        assertFalse(s.to().contains("子属性") || s.to().contains("玩家页") || s.to().contains("中心页"), at + ": returns to the settings page itself, not an intermediate page: " + s.to());
                        assertEquals("只记草稿", f.applies(), at);
                    }
                    case NEXT -> assertTrue(s.confirm().startsWith("下一步："), at + " " + s.confirm());
                    case ACT -> {
                        assertFalse(s.confirm().startsWith("确认") || s.confirm().startsWith("下一步") || s.confirm().equals("确定（返回）"), at + ": the last step names the real action: " + s.confirm());
                        assertTrue(List.of(PanelFlow.MAIN, PanelFlow.KITS, "出兵页", PanelFlow.MEMBERS).contains(s.to()), at + ": scope saves return to deployment editing; other actions return to their main page");
                    }
                    case PICK -> assertNull(s.confirm(), at + ": clicking the item itself is the next step");
                    case DIRECT -> {
                        assertNull(s.confirm(), at + ": R4′ no parameters, the click itself acts");
                        assertTrue(s.page().equals(s.to()) || s.page().equals(PanelFlow.MAIN) && s.to().equals(PanelFlow.WORLD), at + ": direct deployment may close the menu for world control");
                    }
                    case NONE -> fail(at + ": settings pages are not part of a flow");
                }
            }
    }

    /** 每个不是子属性的流程以真执行（或进世界的下一步）结束 */
    @Test void flowsEndInTheRealActionOrTheWorld() {
        for (PanelFlow.Flow f : PanelFlow.FLOWS) {
            PanelFlow.Step last = f.steps().getLast();
            if (last.kind() == PanelFlow.Kind.SUB || last.kind() == PanelFlow.Kind.CHOICE) continue;
            assertTrue(last.kind() == PanelFlow.Kind.ACT || last.kind() == PanelFlow.Kind.DIRECT || last.kind() == PanelFlow.Kind.NEXT && last.to().equals(PanelFlow.WORLD),
                    f.name() + " ends with " + last);
            for (PanelFlow.Step s : f.steps().subList(0, f.steps().size() - 1)) assertNotEquals(PanelFlow.Kind.ACT, s.kind(), f.name() + ": only the last step acts");
        }
    }

    @Test void namedConfirms() {
        assertEquals("应用到编队", PanelFixtures.flow("交战姿态 · 主动 / 被动 / 停火").steps().getLast().confirm());
        assertEquals("应用到编队", PanelFixtures.flow("仪态").steps().getLast().confirm());
        assertEquals("应用到编队", PanelFixtures.flow("预设").steps().getLast().confirm());
        assertEquals("执行", PanelFixtures.flow("即时指令").steps().getLast().confirm(), "即时指令 runs once");
        // 作者 11-08 晚：单选页点选项直接往下走（PICK）；只有仪态与首要目标头像页（多选）还有「下一步：选编队」
        for (String single : List.of("交战姿态 · 主动 / 被动 / 停火", "预设", "即时指令", "搭路方块"))
            assertEquals(List.of(PanelFlow.Kind.PICK, PanelFlow.SQUADS), List.of(PanelFixtures.flow(single).steps().getFirst().kind(), PanelFixtures.flow(single).steps().getFirst().to()),
                    single + ": click an option → squad picker");
        assertEquals(List.of(PanelFlow.Kind.PICK, PanelFlow.Kind.NEXT, PanelFlow.Kind.ACT), PanelFixtures.flow("交战姿态 · 首要目标").steps().stream().map(PanelFlow.Step::kind).toList());
        assertEquals("下一步：选编队", PanelFixtures.flow("交战姿态 · 首要目标").steps().get(1).confirm());
        assertEquals("下一步：选编队", PanelFixtures.flow("仪态").steps().getFirst().confirm());
        assertEquals(List.of(PanelFlow.Kind.PICK, PanelFlow.Kind.PICK, PanelFlow.Kind.PICK, PanelFlow.Kind.ACT),
                PanelFixtures.flow("移动命令 · 跟随").steps().stream().map(PanelFlow.Step::kind).toList(), "跟随 → 跟谁 → (编队 / 玩家) → 选编队页 → 应用");
        assertEquals(List.of(PanelFlow.Kind.PICK, PanelFlow.Kind.PICK, PanelFlow.Kind.NEXT), PanelFixtures.flow("移动命令 · 巡逻").steps().stream().map(PanelFlow.Step::kind).toList(), "巡逻 → 半径 → 选编队页 → 画路线");
        for (String sub : List.of("隐身投送目标", "地狱门子属性", "凋零轨道炮子属性", "仪态子属性"))
            for (PanelFlow.Step s : PanelFixtures.flow(sub).steps()) assertEquals(PanelFlow.Kind.CHOICE, s.kind(), sub + " / " + s.page());
        for (PanelFlow.Step s : PanelFixtures.flow("生物轨道炮子属性").steps()) assertEquals(PanelFlow.SUB_OK, s.confirm(), "multi-select keeps 确定（返回）：" + s.page());
        assertEquals(PanelFlow.WORLD, PanelFixtures.flow("移动命令 · 区域").steps().getLast().to(), "world steps close the panel");
        assertEquals(PanelFlow.KITS, PanelFixtures.flow("编辑 kit").steps().getLast().to(), "KitEditor 保存 returns to the kit list");
        // R4′（作者 11-08）：领 kit、领 NULL 信物没有参数，点了就领
        assertEquals(List.of(PanelFlow.Kind.DIRECT), PanelFixtures.flow("领 kit").steps().stream().map(PanelFlow.Step::kind).toList());
        assertEquals(List.of(PanelFlow.Kind.DIRECT), PanelFixtures.flow("领 NULL 信物").steps().stream().map(PanelFlow.Step::kind).toList());
        // 守则 3：地狱门主格进参数页，右下角只保存；第五行批次格按批开 / 关门；生成、凋零、TNT 主面板左键按已保存参数执行
        assertEquals(PanelFlow.SAVE, PanelFixtures.flow("地狱门").steps().getLast().confirm());
        assertEquals(List.of(new PanelFlow.Step("地狱门页", PanelFlow.Kind.DIRECT, null, "地狱门页")), PanelFixtures.flow("地狱门批次").steps());
        for (String main : List.of("生成（主面板左键）", "凋零轨道炮（主面板左键）", "TNT 矿车轰炸（主面板左键）"))
            assertEquals(List.of(new PanelFlow.Step(PanelFlow.MAIN, PanelFlow.Kind.DIRECT, null, PanelFlow.MAIN)), PanelFixtures.flow(main).steps(), main);
        assertEquals(PanelFlow.totem(true) + " / " + PanelFlow.totem(false), PanelFixtures.flow("滞留图腾").steps().getLast().confirm());
        assertEquals(PanelFlow.MEMBERS, PanelFixtures.flow("本队命令").steps().getLast().to());
        assertEquals(PanelFlow.FIRE, PanelFixtures.flow("凋零轨道炮").steps().getLast().confirm());
        assertEquals("开始轰炸", PanelFlow.BOMBARD);
        assertEquals(PanelFlow.BOMBARD, PanelFixtures.flow("TNT 矿车轰炸").steps().getLast().confirm());
        assertEquals(List.of(new PanelFlow.Step(PanelFlow.MAIN, PanelFlow.Kind.DIRECT, null, PanelFlow.MAIN)), PanelFixtures.flow("TNT 矿车轰炸（轰炸中）").steps());
        assertEquals(PanelFlow.STOP_BOMBARD, PanelFixtures.flow("TNT 矿车轰炸（轰炸中）").applies());
        assertEquals("打开地狱门页（设个人去向、管预设与开关各批）", PanelSpec.GATE_PAGE_HINT);
        assertEquals("0 / 9 批", PanelSpec.gateOpenLine(0, 0), "作者 12-10：没开着的批不写联网");
        assertEquals("3 / 9 批（联网 2 批）", PanelSpec.gateOpenLine(3, 2));
        assertEquals(2, PanelFixtures.flow("预设").steps().size(), "11-08 晚：the list page is back even with one option");
        assertEquals(2, PanelFixtures.flow("即时指令").steps().size());
        assertEquals(java.util.Arrays.asList(null, "应用到编队"), PanelFixtures.flow("搭路方块").steps().stream().map(PanelFlow.Step::confirm).toList(), "搭路方块：click a block → squads");
        assertEquals(PanelFlow.MAIN, PanelFixtures.flow("搭路方块").steps().getLast().to());
        // 地形破坏（11-08 起按编队，同搭路方块）：选择页点允许 / 不允许直接进选编队页（守则 A，没有确认格）→「应用到编队」→ 主面板
        assertEquals(List.of(PanelFlow.Kind.NEXT, PanelFlow.Kind.ACT), PanelFixtures.flow("地形破坏").steps().stream().map(PanelFlow.Step::kind).toList());
        assertEquals(List.of(PanelFlow.NEXT_SQUADS, "应用到编队"), PanelFixtures.flow("地形破坏").steps().stream().map(PanelFlow.Step::confirm).toList(), "地形破坏：click 允许 / 不允许 → squads");
        assertEquals(List.of(PanelFlow.SQUADS, PanelFlow.MAIN), PanelFixtures.flow("地形破坏").steps().stream().map(PanelFlow.Step::to).toList());
        assertEquals("出兵 3 名", PanelFlow.deploy(3));
        assertEquals("分配 3 名", PanelFlow.assign(3));
        assertEquals("遣散 3 名", PanelFlow.withdraw(3));
        assertEquals("下一步：选钓竿", PanelFlow.NEXT_RODS);
        assertEquals("下一步：在世界中点目的地", PanelFlow.NEXT_DEST);
        assertEquals("下一步：在世界中画路线", PanelFlow.NEXT_ROUTE);
        for (String act : List.of(PanelFlow.GENERATE, PanelFlow.FIRE, PanelFlow.BOMBARD, PanelFlow.STOP_BOMBARD, PanelFlow.WRITE, PanelFlow.SAVE,
 PanelFlow.BIND,
                PanelFlow.RECOVER, PanelFlow.RELEASE, PanelFlow.APPLY, PanelFlow.RUN))
            assertFalse(act.contains("确认"), act);
    }
}
