package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.deploy.GenerationCommit;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.world.MsptGuard;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/** Filling is read-only until the generation page explicitly commits the draft. */
public final class GenerationDraft {
    private GenerationDraft() {}

    public record Submission(int members, String problem) {}

    @FunctionalInterface
    public interface DevTemplates {
        Submission deploy(ServerPlayer leader, LeaderArmy army, String id);
    }

    private static DevTemplates devTemplates = (leader, army, id) -> new Submission(0, "暂不能按编制生成");

    public static void wireDevTemplates(DevTemplates templates) {
        devTemplates = templates;
    }

    public static String stage(ServerPlayer leader) {
        return stage(leader, LeaderArmy.nul());
    }

    /** 按首领对这支军队的生成设置生成进 army；设置里填的是模板队缺额（fillScope）时先调入再生成 */
    public static String stage(ServerPlayer leader, LeaderArmy army) {
        return stage(leader, army, NullStrike.settings(leader, army)).text();
    }

    public static GenerationCommit.Result stage(ServerPlayer leader, LeaderArmy army, StrikeSettings draft) {
        if (MsptGuard.throttled())
            return new GenerationCommit.Result(false, false, "服务器卡（MSPT 保护），暂停生成；待命与在场的 Bot 照常");
        StrikeSettings live = NullStrike.settings(leader, army);
        draft.clamp();
        return draft.fillScope >= 0 ? GenerationDraft.execute(leader, army, live, draft) : stageNew(leader, live, draft, army);
    }

    public static GenerationCommit.Result stageNew(ServerPlayer leader, StrikeSettings settings, StrikeSettings s, LeaderArmy army) {
        if (s.botTemplates.isEmpty() && requested(s) == 0)
            return new GenerationCommit.Result(false, false, "先设置本次生成数量");
        return GenerationCommit.run(leader, army.faction, settings, s, StagedBots::generationMembers, draft -> generate(leader, draft, army));
    }

    public static GenerationCommit.Outcome generate(ServerPlayer leader, StrikeSettings s, LeaderArmy army) {
        var server = leader.level().getServer();
        var owner = leader.getUUID();
        var names = new java.util.HashSet<String>();
        var rows = Positions.effective(owner, null, 0, s.positions);
        String no = Positions.check(rows, owner, names);
        if (no != null) return new GenerationCommit.Outcome(0, 0, no);
        for (String name : names) if (BotSpawning.nameTaken(server, name))
            return new GenerationCommit.Outcome(0, 0, name + " 已在场或待上线");
        no = Staging.platform(leader);
        if (no != null) return new GenerationCommit.Outcome(0, 0, no);
        int n = 0, squads = 0;
        List<String> notes = new ArrayList<>();
        var instance = java.util.UUID.randomUUID();
        // 先生各行的在场部分（field），再生预备部分（count − field），同 rc.4 先主行后预备行
        for (boolean reserve : new boolean[]{false, true}) for (Position row : rows) {
            int from = reserve ? row.field() : 0, to = reserve ? row.count() : row.field();
            for (int i = from; i < to; i++) {
                var result = BotSpawning.stagePosition(Staging.world(leader.level()), Staging.nextCell(leader), army, owner, row, -1,
                        new io.github.noncontextual.playerecho.unit.Placement.Address(null, instance, 0, row.id(), i), reserve, false);
                if (result.name() == null) {
                    notes.add(Component.translatableWithFallback("playerecho.generation.skipped", "%s 未新增 %s 名（%s）",
                            label(owner, row.id()), to - i, result.message()).getString());
                    break;
                }
                n++;
            }
        }
        for (String id : s.botTemplates) {
            var result = devTemplates.deploy(leader, army, id);
            if (result.problem() == null) {
                squads++;
                n += result.members();
            } else notes.add(result.problem());
        }
        String text = "已生成 " + n + " 名" + (squads > 0 ? "，已召编成 " + squads + " 个" : "")
                + (notes.isEmpty() ? "" : "；" + String.join("；", notes))
                + "，待命共 " + Staging.count() + " 名；点「出兵」送出";
        return new GenerationCommit.Outcome(n, 0, text);
    }

    public static int requested(StrikeSettings settings) {
        return requested(settings, id -> 0);
    }

    public static int requested(StrikeSettings settings, java.util.function.ToIntFunction<String> templateSize) {
        return settings.positions.stream().mapToInt(Position::count).sum() + settings.botTemplates.stream().mapToInt(templateSize).sum();
    }

    private static List<Squad> targets(LeaderArmy army, StrikeSettings s) {
        List<Squad> out = new ArrayList<>();
        for (Squad sq : army.squads)
            if (SquadOps.custom(sq) && (s.fillScope == 0 || s.fillScope == sq.no)) out.add(sq);
        return out;
    }

    private static String signature(Squad squad) {
        return squad.identity + ":" + squad.template.owner() + ":" + squad.template.tpl().json()
                + ":" + Position.json(SquadTemplates.effective(squad));
    }

    /** army = 补齐哪支军队的模板队（面板对着的那一支）；s 是这名玩家对它的那一份设置或草稿 */
    public static String prepare(ServerPlayer player, LeaderArmy army, StrikeSettings s, int scope) {
        s.clearGeneration();
        s.fillScope = scope;
        var squads = targets(army, s);
        for (Squad sq : squads) s.fillTargets.put(sq.no, signature(sq));
        for (var step : Reinforcement.plan(player.level().getServer(), army, squads, false)) {
            if (step.source() != null) continue;
            var bot = Players.bot(step.owner(army), step.row().bot());
            if (bot == null || bot.nick() != null && BotSpawning.nameTaken(player.level().getServer(), bot.nick())) continue;
            var row = step.draft(s.quantity(step.key()) + 1);
            Position.set(s.positions, row);
        }
        s.clamp();
        return s.fillTargets.isEmpty() ? "没有可补齐的模板队" : "已填入缺额；确认后才调入和生成";
    }

    /** An excluded card never enlarges the fill scope. Look up its fixed name at click time. */
    /** 提示里写 Bot 的名字（NULL 士兵），不写引用（preset:troop:null_soldier.spoke）；读不到才写引用 */
    static String label(java.util.UUID owner, String ref) {
        var bot = ref == null ? null : Players.bot(owner, ref);
        return bot == null ? String.valueOf(ref) : bot.name();
    }

    public static Component unavailable(ServerPlayer player, LeaderArmy army, Position row) {
        var bot = Players.bot(player.getUUID(), row.bot());
        if (bot != null && bot.nick() != null && BotSpawning.nameTaken(player.level().getServer(), bot.nick()))
            return occupied(army, bot.nick());
        return Component.translatableWithFallback("playerecho.generation.no_vacancy", "%s 在补齐范围内没有缺额",
                bot == null ? row.id() : bot.nick() == null ? bot.name() : bot.nick());
    }

    static Component occupied(LeaderArmy army, String nick) {
        var owner = StagedBots.armyOf(nick);
        int squad = owner == null ? 0 : NullArmy.assignedSquad(owner, nick);
        if (squad <= 0) return Component.translatableWithFallback("playerecho.generation.taken", "%s 已在场或待上线", nick);
        if (owner == army && !Squad.isPool(squad))
            return Component.translatableWithFallback("playerecho.generation.in_squad", "%s 在第 %s 队", nick, squad);
        String where = (owner == army ? "" : owner.label() + " ") + SquadOps.label(owner, squad);
        return Component.translatableWithFallback("playerecho.generation.location", "%s 在%s", nick, where);
    }

    public static int availableTransfers(ServerPlayer player, LeaderArmy army, StrikeSettings s) {
        if (s.fillScope < 0) return 0;
        var squads = targets(army, s);
        if (!validTargets(army, s, squads)) return 0;
        return (int) Reinforcement.plan(player.level().getServer(), army, squads, false)
                .stream().filter(step -> step.source() != null).count();
    }

    public record Preview(int regular, int named, int sharedNamed) {
        public Preview(int regular, int named) { this(regular, named, named); }
        public int total() { return regular + named; }
    }

    /** 当前可提交的人数。生成时仍以原版上线及队伍校验为准。 */
    public static Preview preview(ServerPlayer player, LeaderArmy army, StrikeSettings s, int regularRoom, int namedRoom, java.util.Set<String> names) {
        record Request(Position row, java.util.UUID owner) {}
        var rows = new ArrayList<Request>();
        if (s.fillScope < 0) {
            for (var row : Positions.effective(player.getUUID(), null, 0, s.positions))
                rows.add(new Request(row, player.getUUID()));
        } else {
            var squads = targets(army, s);
            if (validTargets(army, s, squads)) for (var step : Reinforcement.selected(player, army, squads, s))
                if (step.source() == null) rows.add(new Request(step.row().count(1), step.owner(army)));
        }
        int regular = 0, named = 0;
        for (var request : rows) {
            var row = request.row();
            if (row.count() == 0) continue;
            var bot = Players.bot(request.owner(), row.bot());
            if (bot == null || bot.nick() != null && (row.count() > 1 || BotSpawning.nameTaken(player.level().getServer(), bot.nick())
                    || !names.add(bot.nick().toLowerCase(java.util.Locale.ROOT)))) continue;
            if (row.aux() == null) regular += row.count();
            else named += row.count();
        }
        return new Preview(Math.min(regular, regularRoom), Math.min(named, namedRoom));
    }

    public static GenerationCommit.Result execute(ServerPlayer player, LeaderArmy army, StrikeSettings settings, StrikeSettings s) {
        List<Squad> squads = targets(army, s);
        if (!validTargets(army, s, squads))
            return new GenerationCommit.Result(false, false, "补齐范围已变化，请重新填入缺额");
        return GenerationCommit.run(player, army.faction, settings, s, StagedBots::generationMembers, draft -> fill(player, army, draft, squads));
    }

    private static boolean validTargets(LeaderArmy army, StrikeSettings s, List<Squad> squads) {
        return !s.fillTargets.isEmpty() && squads.size() == s.fillTargets.size()
                && squads.stream().allMatch(sq -> signature(sq).equals(s.fillTargets.get(sq.no)));
    }

    private static GenerationCommit.Outcome fill(ServerPlayer player, LeaderArmy army, StrikeSettings s, List<Squad> squads) {
        var steps = Reinforcement.selected(player, army, squads, s);
        var rows = new StageResult.Rows();
        int pulled = 0;
        List<String> notes = new ArrayList<>();
        for (var selected : s.positions) {
            if (selected.count() == 0 || selected.aux() == null) continue;
            if (squads.stream().flatMap(sq -> SquadTemplates.effective(sq).stream()).noneMatch(p -> selected.aux().equals(p.aux())))
                notes.add(selected.id() + " 没有对应的编队位置");
            else if (steps.stream().noneMatch(step -> selected.aux().equals(step.row().aux())))
                notes.add(selected.id() + " 已满或不可调入");
        }
        var names = new java.util.HashSet<String>();
        for (var step : steps) if (step.source() == null) {
            String error = Positions.check(List.of(step.row().count(1)), step.owner(army), names);
            if (error != null) return new GenerationCommit.Outcome(0, 0, error);
        }
        for (var name : names) if (BotSpawning.nameTaken(player.level().getServer(), name))
            return new GenerationCommit.Outcome(0, 0, occupied(army, name).getString());
        if (steps.stream().anyMatch(step -> step.source() == null)) {
            String no = Staging.platform(player);
            if (no != null) return new GenerationCommit.Outcome(0, 0, no);
        }
        for (var step : steps) {
            if (step.source() != null) {
                if (Reinforcement.pull(army, step)) pulled++;
            } else rows.add(step, step.label(step.owner(army)), Reinforcement.spawn(player, army, step));
        }
        int spawned = rows.spawned();
        notes.addAll(rows.shortages());
        String tail = notes.isEmpty() ? "" : "；" + String.join("；", notes);
        if (spawned + pulled == 0) return new GenerationCommit.Outcome(0, 0, "没有可执行的补齐；请重新填入缺额" + tail);
        return new GenerationCommit.Outcome(spawned, pulled, "已调入 " + pulled + " 名，新增 " + spawned + " 名；剩余缺额可重新填入" + tail);
    }
}
