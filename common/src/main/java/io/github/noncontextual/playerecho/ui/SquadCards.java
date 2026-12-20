package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderOrderSpec;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadOps;
import io.github.noncontextual.playerecho.army.SquadTemplates;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.world.WorldState;
import java.util.ArrayList;
import java.util.List;

public final class SquadCards {
    private SquadCards() {}

    // ---------------- 说明行（状态格 §7.3、leader status） ----------------

    /** stance_v3 §7 */
    record Card(String name, List<PanelCell.Line> rows) {}

    static Card card(LeaderArmy army, Squad sq, SquadTemplates.Roster r) {
        int members = r.members(sq.no);
        boolean pool = Squad.isPool(sq.no);
        if (members == 0 && sq.template == null) return null;
        List<PanelCell.Line> out = new ArrayList<>();
        if (!pool) out.add(PanelCell.Line.kv("模板", sq.template != null ? sq.template.tpl().name() : "手动")); // 守则 4、16
        out.add(PanelCell.Line.kv("人数", sq.template != null ? SquadTemplates.ratio(sq, r) : String.valueOf(members)));
        for (var note : SquadTemplates.notes(sq, r))
            out.add(note.label() == null ? PanelCell.Line.intro(note.value()) : PanelCell.Line.kv(note.label(), note.value(), PanelCell.Tone.VALUE));
        out.addAll(stateLines(army, sq));
        return new Card(pool ? Squad.poolName(army.faction, sq.no) : sq.displayName(), out);
    }

    /** 一个编队的状态：交战姿态、首要目标、移动命令、仪态（改过的子属性一项一行）、搭路方块、地形破坏 */
    public static List<PanelCell.Line> stateLines(LeaderArmy army, Squad sq) {
        List<PanelCell.Line> out = new ArrayList<>();
        LeaderOrderSpec spec = LeaderOrderSpec.get();
        UnitOrders.State st = sq.state;
        out.add(PanelCell.Line.kv("交战姿态", spec.label(st.stance())));
        out.add(primaryLine(army, sq));
        UnitOrders.Order order = st.standing();
        String label = SquadOps.orderLabel(order);
        if (st.temp() != null) {
            out.add(PanelCell.Line.kv("移动命令", "攻击 " + st.temp().name()));
            out.add(PanelCell.Line.kv("攻击结束后", label));
        } else out.add(PanelCell.Line.kv("移动命令", label));
        if (order.dest() != null) out.add(PanelCell.Line.kv(st.temp() == null ? "目的地" : "恢复后的目的地", order.dest().coords()));
        if (order.route() != null) out.add(PanelCell.Line.kv("巡逻路点", String.valueOf(order.route().pts().size())));
        out.addAll(postureRows(army.equip(sq.no), army.ceremony(sq.no)));
        out.add(PanelCell.Line.kv("搭路方块", BlockPreferencePage.squadBlockLabel(army, sq.no)));
        out.add(PanelCell.Line.kv("地形破坏", StrikePanel.squadTerrainLabel(army, sq.no)));
        out.add(PanelCell.Line.kv("滞留图腾", SquadOrders.recallLabel(sq.totemRecall), PanelCell.Tone.of(sq.totemRecall)));
        return out;
    }

    /** 仪态里不是默认的子属性，聊天用一项一段「仪态 主手物品 剑」（装备 · 朝向 · 动作的顺序，同仪态页）；全是默认 =「仪态 默认」 */
    static List<String> postureLines(io.github.noncontextual.playerecho.brain.core.Ceremony.Equip e, io.github.noncontextual.playerecho.brain.core.Ceremony k) {
        return postureRows(e, k).stream().map(l -> l.label() + " " + l.value()).toList();
    }

    private static List<PanelCell.Line> postureRows(io.github.noncontextual.playerecho.brain.core.Ceremony.Equip e, io.github.noncontextual.playerecho.brain.core.Ceremony k) {
        List<PanelCell.Line> out = new ArrayList<>();
        var D = io.github.noncontextual.playerecho.brain.core.Ceremony.DEFAULT;
        if (e.main() != io.github.noncontextual.playerecho.brain.core.Ceremony.Hold.DEFAULT) out.add(PanelCell.Line.kv("仪态 主手物品", e.main().label()));
        if (e.off() != io.github.noncontextual.playerecho.brain.core.Ceremony.Hold.DEFAULT) out.add(PanelCell.Line.kv("仪态 副手物品", e.off().label()));
        if (k.left() != D.left()) out.add(PanelCell.Line.kv("仪态 左键动作", k.left().label()));
        if (k.right() != D.right()) out.add(PanelCell.Line.kv("仪态 右键动作", k.right().label()));
        if (e.armorOff()) out.add(PanelCell.Line.kv("仪态 盔甲", "脱"));
        if (k.facing() != D.facing()) out.add(PanelCell.Line.kv("仪态 水平", k.facingLabel()));
        if (k.pitch() != D.pitch()) out.add(PanelCell.Line.kv("仪态 俯仰", io.github.noncontextual.playerecho.brain.core.Ceremony.pitchLabel(k.pitch())));
        if (k.jump() != D.jump()) out.add(PanelCell.Line.kv("仪态 跳", k.jump().label()));
        if (k.crouch() != D.crouch()) out.add(PanelCell.Line.kv("仪态 蹲", k.crouch().label()));
        if (out.isEmpty()) out.add(PanelCell.Line.kv("仪态", "默认"));
        return out;
    }

    /** 首要目标的状态行；没有目标时显示「首要目标：无」。 */
    static PanelCell.Line primaryLine(LeaderArmy army, Squad sq) {
        var ids = army.primaryPick.primary(sq.no);
        if (ids.isEmpty()) return PanelCell.Line.kv("首要目标", "无");
        List<String> l = new ArrayList<>();
        for (var id : ids) l.add(army.primaryPick.primaryName(WorldState.server(), id));
        return PanelCell.Line.kv("首要目标", String.join("、", l));
    }
}
