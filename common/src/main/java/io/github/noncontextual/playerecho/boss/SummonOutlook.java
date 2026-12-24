package io.github.noncontextual.playerecho.boss;

import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.army.GenerationDraft;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import net.minecraft.server.level.ServerPlayer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

/** 召唤前的预览：能出几个、为什么少 */
public final class SummonOutlook {
    private SummonOutlook() {}

    /** WCTARGET1213：在场首领（含友方、独立召唤角色）的身份 */
    public static List<UUID> leaderIds() {
        List<UUID> out = new ArrayList<>();
        for (BossSummons.Instance inst : BossSummons.ACTIVE.values()) if (!inst.over() && inst.spec.spawnLeader() && inst.id != null) out.add(inst.id);
        return out;
    }

    public record Preview(FactionTemplate template, int available, String problem) {}

    public static Preview inspect(FactionTemplate raw, LeaderArmy army, UUID owner, ServerPlayer custom) {
        var template = raw.effective(owner);
        String problem = custom == null ? null : SummonRequests.templateProblem(custom, template, template.id(), owner);
        var receiver = army == null ? LeaderArmy.byId(template.army()) : army;
        int personal = receiver == null ? NullArmy.MAX_FIGHTERS : BotSpawning.personalRoom(receiver);
        var counts = preview(template, army, owner, BotSpawning.regularRoom(), personal, army == null ? template.id() : null);
        return new Preview(template, counts.total(), problem);
    }

    public static GenerationDraft.Preview devPreview(ServerPlayer player, LeaderArmy army, FactionTemplate template, int room, int personal) {
        template = template.effective(player.getUUID());
        if (SummonRequests.devProblem(player, army, template) != null) return new GenerationDraft.Preview(0, 0);
        var owner = player.getUUID();
        return BossSummons.allocate(template, SummonRequests.groups(template, owner, template.id() + "@" + owner, false), owner,
                new LinkedHashMap<>(), room, personal, true).counts();
    }

    static GenerationDraft.Preview preview(FactionTemplate template, LeaderArmy army, UUID owner,
                                             int capacity, int personal, String root) {
        var groups = SummonRequests.groups(template, owner, root == null ? template.id() : root, root == null);
        var members = army == null ? new LinkedHashMap<String, NullArmy.SummonMember>() : NullArmy.summonMembers(army, null);
        return BossSummons.allocate(template, groups, owner, members, capacity, personal, false).counts();
    }

    public enum Cap { LEADER, REGULAR, PERSONAL }

    /** 逐行明细：需求 = 行人数，抵扣 = 残部或本实例已有，新增 = 本次生成，room = 本行所受上限打开时的余量 */
    public record Line(int squad, Position row, String bot, int credit, int added, Cap cap, int room) {
        public int need() { return row.count(); }
        public int gap() { return Math.max(0, need() - credit - added); }
    }

    public record Outlook(FactionTemplate template, List<Line> lines, int added) {}

    /** 目录汇总、操作预览和逐行预览共用：与 submit 同一组实例键、接收军队和 allocate，不抽样、不占名 */
    public static Outlook outlook(FactionTemplate raw, ServerPlayer player, boolean join) {
        UUID owner = player.getUUID();
        var template = raw.effective(owner);
        boolean builtin = !join && !FactionDefs.customArmy(template.army()) && FactionTemplateLoader.builtin(template.id()) != null;
        LeaderArmy receiver = join ? LeaderArmy.byId(FactionDefs.personalArmy(owner)) : LeaderArmy.byId(template.army());
        var groups = SummonRequests.groups(template, owner, template.id() + (join ? "@" + owner : ""), builtin);
        var members = builtin && receiver != null ? NullArmy.summonMembers(receiver, null)
                : new LinkedHashMap<String, NullArmy.SummonMember>();
        int regular = BotSpawning.regularRoom(), personal = receiver == null ? NullArmy.MAX_FIGHTERS : BotSpawning.personalRoom(receiver);
        var plan = BossSummons.allocate(template, groups, owner, members, regular, personal, join);
        var lines = new ArrayList<Line>();
        int added = plan.counts().total();
        for (var group : groups) {
            var allocated = plan.assignments().stream().filter(a -> a.group() == group).findFirst().map(Assignment::slots).orElse(null);
            var slots = allocated == null ? null : SummonRequests.skipTaken(player.level().getServer(), owner, allocated);
            if (allocated != null) added -= allocated.size() - slots.size();
            var squad = group.squad();
            var leader = squad.commander();
            if (leader != null) lines.add(new Line(group.number(), leader, leader.bot(), group.active() == null ? 0 : 1,
                    group.active() == null && slots != null ? 1 : 0, Cap.LEADER, regular));
            for (boolean reserve : List.of(false, true))
                for (var row : squad.positions()) {
                    if (row.leads() || row.reserveOnly() != reserve || row.count() == 0) continue;
                    var mine = slots == null ? List.<SummonLedger.Slot>of() : slots.stream().filter(s -> s.row().id().equals(row.id())).toList();
                    int reused = (int) mine.stream().filter(s -> s.remnant() != null).count();
                    int held = group.active() == null ? 0 : group.active().ledger.held(row.id());
                    boolean aux = row.aux() != null;
                    lines.add(new Line(group.number(), row, row.bot(), reused + held, mine.size() - reused,
                            aux ? Cap.PERSONAL : Cap.REGULAR, aux ? personal : regular));
                }
        }
        return new Outlook(template, List.copyOf(lines), added);
    }

    record Assignment(SummonRequests.Group group, List<SummonLedger.Slot> slots) {}

    record Plan(List<Assignment> assignments, GenerationDraft.Preview counts) {}
}
