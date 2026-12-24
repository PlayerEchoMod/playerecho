package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.ui.DevToolCommands;
import io.github.noncontextual.playerecho.ui.PlayerEchoCommands;
import io.github.noncontextual.playerecho.dev.DeveloperCommands;
import io.github.noncontextual.playerecho.platform.CommandBuilders;
import io.github.noncontextual.playerecho.access.Perm;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.commands.CommandSourceStack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AC-NAME-1 / 4 / 5：按结构走命令树（不解析、不执行，不需要命令源）：字面量按名字找子节点，占位 &lt;…&gt; 取参数子节点，
 * 当前节点找不到时跟随重定向；走完的节点必须有可执行命令。
 */
class CommandTreeTest {

    private static CommandDispatcher<CommandSourceStack> dispatcher;

    @BeforeAll
    static void build() {
        dispatcher = new CommandDispatcher<>();
        PlayerEchoCommands.register(dispatcher, null, null, () -> DeveloperCommands.node(DevToolCommands.PANEL, DevToolCommands.controls()), server -> {});
    }

    /** 走到的节点；走不通返回 null */
    static CommandNode<CommandSourceStack> walk(CommandNode<CommandSourceStack> root, String path) {
        return walk(root, path, false);
    }

    /** loose = 字面量找不到时，具体的值（config 的键 spokenight）也可落到参数节点上 */
    static CommandNode<CommandSourceStack> walk(CommandNode<CommandSourceStack> root, String path, boolean loose) {
        CommandNode<CommandSourceStack> n = root;
        for (String t : path.trim().split(" +")) {
            CommandNode<CommandSourceStack> next = step(n, t);
            if (next == null && loose) next = step(n, "<" + t + ">");
            if (next == null && n.getRedirect() != null) next = step(n.getRedirect(), t);
            if (next == null) return null;
            n = next;
        }
        return n;
    }

    private static CommandNode<CommandSourceStack> step(CommandNode<CommandSourceStack> n, String t) {
        for (CommandNode<CommandSourceStack> c : n.getChildren()) {
            if (t.contains("<") ? c instanceof ArgumentCommandNode : c instanceof LiteralCommandNode && c.getName().equals(t)) return c;
        }
        return null;
    }

    private static boolean executable(String path) {
        CommandNode<CommandSourceStack> n = walk(dispatcher.getRoot(), path);
        return n != null && n.getCommand() != null;
    }

    @Test
    void acName1AliasRedirects() {
        CommandNode<CommandSourceStack> root = dispatcher.getRoot().getChild("playerecho");
        CommandNode<CommandSourceStack> alias = dispatcher.getRoot().getChild("pecho");
        assertNotNull(root);
        assertNotNull(alias);
        assertSame(root, alias.getRedirect());
        assertNotNull(root.getCommand());
        assertSame(root.getCommand(), alias.getCommand(), "bare aliases share the player menu and console fallback");
    }

    @Test
    void acName4HelpListsEveryGroup() {
        Set<String> groups = new LinkedHashSet<>();
        for (CommandNode<CommandSourceStack> c : dispatcher.getRoot().getChild("playerecho").getChildren()) groups.add(c.getName());
        assertEquals(Set.of("help", "welcome", "language", "army", "squad", "gate", "cannon", "tnt", "config", "give", "summon", "crew", "kit", "unit", "bot", "style", "proficiency", "names", "plan", "faction", "map", "skin", "demo", "reload", "dev"), groups);
        Set<String> listed = new LinkedHashSet<>();
        for (PlayerEchoCommands.HelpEntry e : PlayerEchoCommands.HELP) {
            listed.add(e.group());
            assertTrue(e.usage().startsWith("/playerecho " + e.group()), e.usage());
            assertTrue(e.suggest().startsWith("/playerecho "), e.suggest());
            assertTrue(executable(e.usage().substring(1)), "help entry not reachable: " + e.usage());
        }
        assertEquals(groups, listed);
    }

    @Test
    void currentCommandsAreReachable() {
        for (String removed : List.of("leader", "l", "set", "orbital"))
            assertEquals(null, dispatcher.getRoot().getChild("playerecho").getChild(removed));
        for (String p : List.of("playerecho", "playerecho help", "playerecho unit <u> why", "playerecho unit <u> tier <s> <t>",
                "playerecho config unitcap", "playerecho config unitcap <n>", "playerecho config list", "playerecho config <key>", "playerecho config <key> <value>",
                "playerecho config null <key> <value>", "playerecho config mspt <on>", "playerecho config carpetfall <on>",
                "playerecho reload", "pecho", "playerecho crew leave", "playerecho crew accept <t>", "playerecho crew deny <t>",
                "playerecho give totem", "playerecho give orbital wolf <n>", "playerecho give devtool", "playerecho unit list", "playerecho unit dismiss",
                "playerecho dev debug", "playerecho dev debug <on>", "playerecho dev navcap <on>", "playerecho dev plainnav status"))
            assertTrue(executable(p), p);
    }

    /** CMDV2-1213：VERBS 的每个动词在每个阵营下、dev as 下都能走到，且与不写阵营的同一动词形状相同 */
    @Test
    void everyVerbUnderEveryFactionAndDevAs() {
        for (var v : io.github.noncontextual.playerecho.army.LeaderCommands.VERBS) {
            StringBuilder tail = new StringBuilder(v.verb());
            for (var s : v.slots()) tail.append(" <").append(s.name()).append('>');
            assertTrue(executable("playerecho " + v.noun() + " " + tail), v.noun() + " " + tail);
            for (String f : io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().factionIds()) {
                assertTrue(executable("playerecho " + v.noun() + " " + f + " " + tail), f + " " + v.noun() + " " + tail);
                // dev as 没有上一组，squad new（路径 squad）不挂（同原 dev leader）
                if (v.path().equals("squad")) continue;
                assertTrue(executable("playerecho dev as " + f + " " + v.noun() + " " + tail), "dev as " + f + " " + v.noun() + " " + tail);
                if (v.rest() != null) assertTrue(executable("playerecho dev as " + f + " " + v.noun() + " " + tail + " <args>"), "rest " + v.verb());
            }
        }
        assertTrue(executable("playerecho army null"), "army <faction> opens the panel");
        assertTrue(executable("playerecho dev as null config <key> <value>"));
    }

    /** 作者 11-18「让 /pecho dev 能达到 /pecho dev panel 的效果」：不带子命令的 dev 与 dev panel 是同一个命令对象，两个根都能用，dev panel 保留 */
    @Test
    void bareDevRunsTheDevPanelCommand() {
        var panel = walk(dispatcher.getRoot(), "playerecho dev panel");
        assertNotNull(panel);
        assertSame(DevToolCommands.PANEL, panel.getCommand());
        for (String bare : List.of("playerecho dev", "pecho dev")) {
            var node = walk(dispatcher.getRoot(), bare);
            assertNotNull(node, bare);
            assertSame(DevToolCommands.PANEL, node.getCommand(), bare);
            assertSame(Perm.op(), dispatcher.getRoot().getChild(bare.split(" ")[0]).getRequirement(), bare + ": its root keeps the operator requirement");
        }
    }

    /** CMDDOC1213：/playerecho 下每条两级以内的字面路径（组、组 + 子命令）都写进 docs/COMMANDS.md，代码加了命令不改文档就红 */
    @Test
    void everyCommandPathIsDocumented() throws java.io.IOException {
        String doc = java.nio.file.Files.readString(java.nio.file.Path.of("docs/COMMANDS.md"));
        List<String> missing = new java.util.ArrayList<>();
        List<String> lines = doc.lines().toList();
        for (CommandNode<CommandSourceStack> group : dispatcher.getRoot().getChild("playerecho").getChildren()) {
            if (!(group instanceof LiteralCommandNode)) continue;
            String g = group.getName();
            java.util.regex.Pattern word = java.util.regex.Pattern.compile("(?<![\\w-])" + java.util.regex.Pattern.quote(g) + "(?![\\w-])");
            List<String> mentions = lines.stream().filter(l -> word.matcher(l).find()).toList();
            if (mentions.isEmpty()) missing.add(g);
            for (CommandNode<CommandSourceStack> sub : group.getChildren()) {
                // 名词下的阵营 id 是一族同构的节点，文档写 <名词> [<阵营>]
                if (!(sub instanceof LiteralCommandNode) || io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().factionIds().contains(sub.getName())) continue;
                var w = java.util.regex.Pattern.compile("(?<![\\w-])" + java.util.regex.Pattern.quote(sub.getName()) + "(?![\\w-])");
                if (mentions.stream().noneMatch(l -> w.matcher(l).find())) missing.add(g + " " + sub.getName());
            }
        }
        assertEquals(List.of(), missing, "commands missing from docs/COMMANDS.md");
    }

    /** 作者 11-06 夜：/playerecho、/pecho 只给管理员（四个旧根 CMDV2-1213 删）；本类注册的每个顶层节点都挂 Perm.op()（执行时 Brigadier 照样按它判） */
    @Test
    void everyRootIsOperatorOnly() {
        Set<String> roots = new LinkedHashSet<>();
        for (CommandNode<CommandSourceStack> c : dispatcher.getRoot().getChildren()) {
            roots.add(c.getName());
            assertSame(Perm.op(), c.getRequirement(), "/" + c.getName() + " must require operator");
        }
        assertEquals(Set.of("playerecho", "pecho"), roots);
    }

    /** AG1128 R8.5（COMMANDS.md §1）：只有顶层节点要求管理员，子节点不再重判（默认要求 = 谁都能过） */
    @Test
    void subNodesDoNotRecheckTheRoot() {
        var open = CommandBuilders.literal("x").build().getRequirement();
        List<String> rechecked = new java.util.ArrayList<>();
        for (CommandNode<CommandSourceStack> top : dispatcher.getRoot().getChildren()) sub(top, "/" + top.getName(), open, rechecked, new java.util.HashSet<>());
        assertTrue(rechecked.isEmpty(), "sub-nodes with their own requirement: " + rechecked);
    }

    private static void sub(CommandNode<CommandSourceStack> n, String path, java.util.function.Predicate<CommandSourceStack> open, List<String> out,
                            Set<CommandNode<CommandSourceStack>> seen) {
        if (!seen.add(n)) return;
        for (CommandNode<CommandSourceStack> c : n.getChildren()) {
            if (c.getRequirement() != open) out.add(path + " " + c.getName());
            sub(c, path + " " + c.getName(), open, out, seen);
        }
    }
}
