package io.github.noncontextual.playerecho.boss;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.deploy.GateSkills;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.world.WorldState;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ontology §9.4 真人首领自动化的维持在场数：行取 SummonRequests.automationSpec 的编制，人数存在 LeaderArmy.maintain；
 * 维持待命数不让填，按 GateSkills.stagedTarget（剩余无限、在场满员）算出来只读显示。
 * 一行都没设过时沿用编制的维持数（等于套用过一次），设过任何一行后只按设过的行补
 */
public final class HumanMaintain {
    private HumanMaintain() {}

    public static final int MAX = io.github.noncontextual.playerecho.army.PackArmies.MAX_MEMBERS;

    /** preset = 编制写的维持在场数；field = 生效的维持在场数（null = 这一行不参与）；staged = 由 field 算出的待命目标 */
    public record Row(String id, String bot, int preset, Integer field, int staged) {}

    public static List<Row> rows(LeaderArmy army) {
        var defs = defs(army);
        Map<String, Integer> on = effective(army, defs);
        List<Row> out = new ArrayList<>();
        for (Position p : positions(army)) {
            Integer f = on.get(p.id());
            out.add(new Row(p.id(), p.bot(), p.field(), f, f == null ? 0 : staged(f)));
        }
        return out;
    }

    /** 在场满员时的待命目标：min(∞ − m, ⌈1.5m⌉ − m) */
    public static int staged(int field) {
        return GateSkills.stagedTarget(GateSkills.INFINITE, field, field, null);
    }

    /** 自动化真正用的表：行 → 维持在场数 */
    static Map<String, Integer> effective(LeaderArmy army, List<GateSkills.RowDef> defs) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (var d : defs) {
            if (army.maintain.isEmpty()) {
                if (d.field() > 0) out.put(d.id(), d.field());
            } else if (army.maintain.get(d.id()) instanceof Integer m) out.put(d.id(), m);
        }
        return out;
    }

    /** 设一行（0 = 不补）；第一次设时先把其余行按编制填好，免得一改就让别的行停补 */
    public static void set(LeaderArmy army, String row, int field) {
        if (army.maintain.isEmpty()) army.maintain.putAll(effective(army, defs(army)));
        army.maintain.put(row, Math.clamp(field, 0, MAX));
        changed(army);
    }

    /** 套用（§9.5）：各行维持在场数按编制写一遍；返回写了几行 */
    public static int apply(LeaderArmy army) {
        army.maintain.clear();
        for (Position p : positions(army)) army.maintain.put(p.id(), p.field());
        changed(army);
        return army.maintain.size();
    }

    /** 面板上选了哪张领袖卡就套哪份（领袖与编制都按它，不按军队当前领袖）；之后自动化也按这份编制补 */
    public static int apply(LeaderArmy army, FactionTemplate template) {
        army.maintainPlan = template.id();
        army.maintain.clear();
        army.maintain.putAll(table(template));
        changed(army);
        return army.maintain.size();
    }

    /** 召唤计划首队（领袖所在的那队）各行的维持在场数 */
    static Map<String, Integer> table(FactionTemplate template) {
        Map<String, Integer> out = new LinkedHashMap<>();
        if (template.squads().isEmpty()) return out;
        for (Position p : template.squads().getFirst().positions()) if (!p.leads() && p.count() > 0) out.put(p.id(), p.field());
        return out;
    }

    private static void changed(LeaderArmy army) {
        WorldState.markDirty();
        GateSkillRunner.maintainChanged(army);
    }

    private static List<Position> positions(LeaderArmy army) {
        var spec = SummonRequests.automationSpec(army);
        if (spec == null) return List.of();
        return spec.plan().positions().stream().filter(p -> !p.leads() && p.count() > 0).toList();
    }

    private static List<GateSkills.RowDef> defs(LeaderArmy army) {
        var spec = SummonRequests.automationSpec(army);
        return spec == null ? List.of() : GateSkillRunner.rowDefs(spec.plan());
    }
}
