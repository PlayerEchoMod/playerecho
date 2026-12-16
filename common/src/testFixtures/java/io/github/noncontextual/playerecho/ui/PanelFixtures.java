package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.kits.Kits;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

public final class PanelFixtures {
    private PanelFixtures() {}

    public static String kitAt(KitEraPage subject, int slot) { return slot >= 0 && slot < subject.visible.size() ? subject.visible.get(slot) : null; }

    public static Kits.Category categoryAt(KitPanel subject, int slot) {
        var row = subject.shownAt(slot);
        return row == null || row.entry() == null ? null : row.entry().category();
    }

    public static int kitAt(KitPanel subject, int slot) {
        return kitAt(subject, slot, Kits.list(subject.viewer.level().getServer(), subject.viewer.getUUID()));
    }

    public static int kitAt(KitPanel subject, int slot, List<Kits.Kit> kits) {
        var row = subject.shownAt(slot);
        return row == null ? -1 : Kits.indexOf(kits, row.kit());
    }

    /** Kit 目录按 45 条一页切开（只用页数与每页下标） */
    public static List<int[]> layout(List<Kits.Kit> kits, List<Integer> order) {
        List<int[]> out = new ArrayList<>();
        for (int start = 0; start == 0 || start < order.size(); start += KitPanel.PER_PAGE)
            out.add(order.subList(start, Math.min(order.size(), start + KitPanel.PER_PAGE)).stream().mapToInt(Integer::intValue).toArray());
        return out;
    }

    public static int rows(LeaderChoices subject) { return subject.rows; }

    public static String text(PanelCell.Line subject) {
        return subject.label() == null ? subject.value() : subject.label() + "：" + subject.value();
    }

    public static List<String> cycle() {
        return hints(PanelClick.Kind.STATE, "下一个", "上一个");
    }

    public static PanelFlow.Flow flow(String name) {
        for (PanelFlow.Flow f : PanelFlow.FLOWS) if (f.name().equals(name)) return f;
        throw new IllegalArgumentException(name);
    }

    public static String hint(StrikePanel.Control c, PanelSpec.Ctx ctx) {
        String[] lr = PanelSpec.leftRight(c, ctx);
        return lr == null ? null : String.join("\n", hints(StrikePanel.kind(c), lr[0], lr[1]));
    }

    public static PanelSpec.Spec of(StrikePanel.Control c) {
        PanelSpec.Spec s = PanelSpec.LEADER.get(c);
        return s != null ? s : PanelSpec.DEV.get(c);
    }

    public static int count(SpecialItemsPanel subject){return subject.entries.size();}

    public static int crewCellIndex(SquadPanel subject, UUID id) {
        for (int i = 0; i < SquadPanel.HEADS; i++) if (id.equals(subject.crewAt[i])) return i;
        return -1;
    }

    public static String head(SquadPanel subject, int i) { return i >= 0 && i < SquadPanel.HEADS ? subject.heads[i] : null; }

    public static SquadPanel.Mode mode(SquadPanel subject) { return subject.mode; }

    public static int squadCellIndex(SquadPanel subject, int n) {
        for (int i = 0; i < SquadPanel.HEADS; i++) if (subject.cells[i] == n) return i;
        return -1;
    }

    public static SquadPanel.View view(SquadPanel subject) { return subject.view; }

    public static String change(StanceFlow subject, StanceFlow.Field f) {
        if (!subject.d.touched.contains(f)) return null;
        String now = subject.base.value(f), to = subject.d.value(f);
        return java.util.Objects.equals(now, to) ? null : now + " → " + to;
    }

    public static boolean single(StanceFlow.Top subject) {
        return subject != StanceFlow.Top.POSTURE;
    }

    public static List<PanelCell.Line> auxiliaryLines(String id) {
        List<PanelCell.Line> out = new ArrayList<>(List.of(PanelCell.Line.kv("阵营", Kits.builtinLabel(id).faction())));
        String t = Kits.periodText(id);
        if (t != null) out.add(PanelCell.Line.kv("时期", t));
        return out;
    }

    public static StrikePanel.Control[] cells(StrikePanel subject) {
        return subject.cells.clone();
    }

    public static StrikePanel.View home(StrikePanel.Control c) {
        for (StrikePanel.View v : StrikePanel.View.values()) if (!v.dev() && Arrays.asList(layout(v)).contains(c)) return v;
        return null;
    }

    public static StrikePanel.Control movementControl(String id) {
        for (StrikePanel.Control control : StrikePanel.MOVEMENT_CONTROLS) if (id.equals(StrikePanel.movementId(control))) return control;
        throw new IllegalArgumentException("Unknown movement: " + id);
    }

    public static List<LeaderArmy> panelArmies(StrikePanel subject) {
        return subject.armies;
    }

    public static int slot(StrikePanel.View v, StrikePanel.Control c) {
        return StrikePanel.slot(StrikePanel.layoutOf(v), c);
    }

    public static StrikePanel.Control[] layout(StrikePanel.View view) {
        return StrikePanel.layoutOf(view).clone();
    }

    public static List<String> hints(PanelClick.Kind kind, String left, String right) {
        return PanelClick.hints(PanelCell.text(), kind, left, right).lines().stream().map(line -> line.getString()).toList();
    }
}
