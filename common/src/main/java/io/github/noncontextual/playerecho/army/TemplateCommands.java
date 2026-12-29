package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.platform.CommandResult;
import java.util.Optional;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** 编队模板、新建、补员、分配、合并、解散 */
public final class TemplateCommands {
    private TemplateCommands() {}

    /** 模板与补兵命令作用的那一支军队：写了阵营或名下只有一支；几支时要写阵营 */
    static String oneArmy(List<String> armies) {
        return armies.size() == 1 ? armies.get(0) : null;
    }

    /** leader template list | set | rename | delete */
    static CommandResult template(LeaderDispatcher.Issuer is, List<String> args, List<String> armies) {
        String use = LeaderCommands.use("squad", "template");
        if (args.isEmpty()) return CommandResult.no(use);
        UUID owner = is.uuid();
        if (owner == null) return CommandResult.no("模板是每名玩家的，要在游戏里执行");
        String f = oneArmy(armies);
        if (f == null) return CommandResult.no("名下有几支军队，模板命令要写阵营");
        LeaderArmy army = LeaderArmy.of(f);
        switch (args.get(0)) {
            case "list" -> {
                List<SquadTemplates.Template> l = SquadTemplates.of(owner, f);
                StringBuilder b = new StringBuilder("模板（" + f + "，" + l.size() + "/" + SquadTemplates.MAX_PER + "）");
                for (SquadTemplates.Template t : l) {
                    List<Integer> bound = bound(army, owner, t.name());
                    b.append("\n").append(t.name()).append("：").append(t.summary(f));
                    if (!bound.isEmpty()) b.append("（绑定 ").append(String.join("、", bound.stream().map(SquadOps::label).toList())).append("）");
                }
                if (l.isEmpty()) b.append("\n无（/pecho squad template set <名> <positions JSON>）");
                return new CommandResult(true, b.toString(), true);
            }
            case "set" -> {
                SquadTemplates.Template t;
                if (args.size() < 3) return CommandResult.no(use);
                try {
                    var rows = com.google.gson.JsonParser.parseString(String.join(" ", args.subList(2, args.size()))).getAsJsonArray();
                    t = new SquadTemplates.Template(args.get(1), io.github.noncontextual.playerecho.unit.Position.read(rows, true));
                } catch (RuntimeException invalid) {
                    return CommandResult.no("位置无效：" + invalid.getMessage());
                }
                SquadTemplates.Template old = SquadTemplates.find(owner, f, t.name());
                if (t.equals(old)) return CommandResult.ok("已经是 模板 " + t.name() + "：" + t.summary(f));
                String err = SquadTemplates.put(owner, f, t);
                if (err != null) return CommandResult.no(err);
                List<Integer> bound = bound(army, owner, t.name());
                for (int b : bound) army.squads[b].template = new Squad.Binding(owner, t);
                return CommandResult.ok("模板 " + t.name() + "：" + t.summary(f) + (bound.isEmpty() ? "" : "（已同步 " + String.join("、", bound.stream().map(SquadOps::label).toList()) + "）"));
            }
            case "rename" -> {
                if (args.size() != 3) return CommandResult.no(use);
                if (args.get(1).equals(args.get(2))) return CommandResult.ok("已经是 " + args.get(2));
                String err = SquadTemplates.rename(owner, f, args.get(1), args.get(2));
                if (err != null) return CommandResult.no(err);
                for (int b : bound(army, owner, args.get(1)))
                    army.squads[b].template = new Squad.Binding(owner, army.squads[b].template.tpl().named(args.get(2)));
                return CommandResult.ok("模板 " + args.get(1) + " 改名为 " + args.get(2));
            }
            case "delete" -> {
                if (args.size() != 2) return CommandResult.no(use);
                if (SquadTemplates.find(owner, f, args.get(1)) == null) return CommandResult.no("没有模板 " + args.get(1));
                List<Integer> bound = bound(army, owner, args.get(1));
                if (!bound.isEmpty()) return CommandResult.no(args.get(1) + " 仍绑定 " + SquadOps.label(bound.get(0)) + "，先解散那一队");
                SquadTemplates.remove(owner, f, args.get(1));
                return CommandResult.ok("已删除模板 " + args.get(1));
            }
            default -> {
                return CommandResult.no(use);
            }
        }
    }

    /** 绑定 owner 名下模板 name 的编队号 */
    public static List<Integer> bound(LeaderArmy army, UUID owner, String name) {
        List<Integer> out = new ArrayList<>();
        for (Squad sq : army.squads)
            if (sq.template != null && owner.equals(sq.template.owner()) && sq.template.tpl().name().equals(name)) out.add(sq.no);
        return out;
    }

    /** leader squad new &lt;模板&gt; [1–27]（§4） */
    static CommandResult squadNew(LeaderDispatcher.Issuer is, List<String> args, List<String> armies) {
        if (args.size() < 2 || args.size() > 3) return CommandResult.no(LeaderCommands.use("squad", "new"));
        UUID owner = is.uuid();
        if (owner == null) return CommandResult.no("从模板建队要在游戏里执行");
        String f = oneArmy(armies);
        if (f == null) return CommandResult.no("名下有几支军队，要写阵营");
        SquadTemplates.Template t = SquadTemplates.find(owner, f, args.get(1));
        if (t == null) return CommandResult.no("没有模板 " + args.get(1) + "（/pecho squad template list）");
        int n = 0;
        if (args.size() == 3) {
            try {
                n = Integer.parseInt(args.get(2));
            } catch (NumberFormatException e) {
                n = -1;
            }
            if (n < 1 || n > Squad.NUMBERED) return CommandResult.no("编队号要在 1–27 之间：" + args.get(2));
        }
        SquadOps.Outcome o = SquadOps.newSquad(is.player(), LeaderArmy.of(f), owner, t, n);
        return o.ok() ? CommandResult.ok(o.text()) : CommandResult.no(o.text());
    }

    /** leader reinforce [@n[,m…]]（§5.2）：不改上一组；编队命令只从池里调、不生成（作者 11-08），生成用 leader faction stage fill */
    static CommandResult reinforce(LeaderDispatcher.Issuer is, LeaderDispatcher.Action a, List<String> armies) {
        if (!a.args().isEmpty()) return CommandResult.no(LeaderCommands.use("army", "reinforce"));
        String f = oneArmy(armies);
        if (f == null) return CommandResult.no("名下有几支军队，要写阵营");
        java.util.Set<Integer> only = null;
        if (a.selector() != null && !a.selector().equals("all")) {
            only = templateSquads(a.selector()).orElse(null);
            if (only == null) return CommandResult.no("编队写法：@<1–27>[,<n>…] 或 @all：@" + a.selector());
        }
        SquadOps.Outcome o = SquadOps.reinforce(is.player(), LeaderArmy.of(f), only, false);
        return o.ok() ? CommandResult.ok(o.text()) : CommandResult.no(o.text());
    }

    /** 自己读选择器的命令（select / reinforce / returnstage） */
    static final List<String> READS_SELECTOR = List.of("stance", "order", "target", "status", "reinforce", "autofill", "withdraw", "returnstage");
    /**
     * 命令解析把末尾的 @… 拿成了选择器；按位置收编队的命令（deploy、stage fill、ceremony cancel / posture）把它放回参数末尾，
     * 别的命令写了编队返回 null（拒绝，不悄悄当成全部编队，CMDV2 §2）
     */
    static List<String> scopedArgs(LeaderDispatcher.Action a) {
        List<String> args = a.args();
        if (a.selector() == null || READS_SELECTOR.contains(a.path())) return args;
        boolean positional = switch (a.path()) {
            case "faction" -> args.equals(List.of(LeaderDispatcher.DEPLOY_COMMAND)) || args.equals(List.of("stage", "fill"))
                    || args.size() == 5 && args.subList(0, 3).equals(List.of("gate", "dest", "track")) && args.get(4).equals("attack");
            case "ceremony" -> args.equals(List.of("cancel")) || args.equals(List.of("posture")) || args.size() == 2 && args.get(0).equals("action");
            default -> false;
        };
        if (!positional) return null;
        List<String> out = new ArrayList<>(args);
        out.add(a.selector());
        return out;
    }

    /** 「1,3,7」→ 编队号；写错为 null */
    static Optional<java.util.Set<Integer>> templateSquads(String sel) {
        java.util.Set<Integer> only = new java.util.HashSet<>();
        for (String t : sel.split(",")) {
            try {
                only.add(Integer.parseInt(t.trim()));
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        }
        return Optional.of(only);
    }

    /** leader faction stage fill [<编队>]：生成命令里的填入缺额，按模板缺额先调未编队、仍缺才生成待命（同生成页「填入缺额」，不写编队 = 全部模板队） */
    static CommandResult stageFill(LeaderDispatcher.Issuer is, List<String> args, String f) {
        if (args.size() > 1) return CommandResult.no(LeaderCommands.use("army", "stage"));
        java.util.Set<Integer> only = args.isEmpty() || args.get(0).equals("all") ? null : templateSquads(args.get(0).replace("@", "")).orElse(null);
        if (!args.isEmpty() && !args.get(0).equals("all") && only == null) return CommandResult.no("编队写法：1,3,7 或 all：" + args.get(0));
        SquadOps.Outcome o = SquadOps.reinforce(is.player(), LeaderArmy.of(f), only, true);
        return o.ok() ? CommandResult.ok(o.text()) : CommandResult.no(o.text());
    }

    /** leader assign &lt;兵名或人物名&gt; &lt;0–27&gt; */
    static CommandResult assign(List<String> args, List<String> armies) {
        if (args.size() != 2) return CommandResult.no(LeaderCommands.use("squad", "assign"));
        String f = oneArmy(armies);
        if (f == null) return CommandResult.no("名下有几支军队，要写阵营");
        int n;
        try {
            n = Integer.parseInt(args.get(1));
        } catch (NumberFormatException e) {
            n = -1;
        }
        if (n < 0 || n > Squad.NUMBERED) return CommandResult.no("编队号要在 0–27 之间（0 = 放回它自己种类的未编队池）：" + args.get(1));
        SquadOps.Outcome o = SquadOps.assign(LeaderArmy.of(f), args.get(0), n);
        return o.ok() ? CommandResult.ok(o.text()) : CommandResult.no(o.text());
    }

    /** leader disband &lt;n&gt;[,&lt;m&gt;…]（squad_templates §8，rev3 提前）：第 1–27 队的成员各回自己种类的池，编队重置为默认、绑定清掉 */
    static CommandResult disband(List<String> args, List<String> armies) {
        if (args.size() != 1) return CommandResult.no(LeaderCommands.use("squad", "disband"));
        String f = oneArmy(armies);
        if (f == null) return CommandResult.no("名下有几支军队，要写阵营");
        List<Integer> l = new ArrayList<>();
        for (String t : args.get(0).split(",")) {
            int[] n = LeaderDispatcher.parseSquad(f, t.trim());
            if (n.length != 1 || n[0] < 1 || n[0] > Squad.NUMBERED) return CommandResult.no("只能解散第 1–27 队：" + t);
            if (!l.contains(n[0])) l.add(n[0]);
        }
        SquadOps.Outcome o = SquadOps.disband(LeaderArmy.of(f), l);
        return o.ok() ? CommandResult.ok(o.text()) : CommandResult.no(o.text());
    }

    /** leader merge &lt;n&gt;,&lt;n&gt;[,…]（§2.1）：写法同编队（0 = 四池，0s 等 = 单个池）；至少两项、至少一个第 1–27 队（池不当目标） */
    static CommandResult merge(List<String> args, List<String> armies) {
        if (args.size() != 1) return CommandResult.no(LeaderCommands.use("squad", "merge"));
        String f = oneArmy(armies);
        if (f == null) return CommandResult.no("名下有几支军队，要写阵营");
        List<Integer> l = new ArrayList<>();
        for (String t : args.get(0).split(",")) {
            for (int n : LeaderDispatcher.parseSquad(f, t.trim())) {
                if (n < 0) return CommandResult.no("编队写法：<0–27>[,<n>…]（0 = 全部未编队；0p = 全部人物队）：" + t);
                if (!l.contains(n)) l.add(n);
            }
        }
        if (l.size() < 2) return CommandResult.no("合并至少选两个编队");
        int target = Squad.mergeTarget(l);
        if (target < 0) return CommandResult.no("合并要有一个第 1–27 队（未编队不当目标）");
        SquadOps.Outcome o = SquadOps.merge(LeaderArmy.of(f), target, l);
        return o.ok() ? CommandResult.ok(o.text()) : CommandResult.no(o.text());
    }
}
