package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.StrikeStore;

import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Items;
import java.util.List;

abstract class StrikeOrdnancePage extends StrikePanel {
    StrikeOrdnancePage(int id, Inventory inv, ServerPlayer viewer, View view, int page) {
        super(id, inv, viewer, view, page);
    }

    abstract boolean applyOrdnance(StrikeSettings draft);

    private String family() {
        return view == View.CANNON ? "cannon" : "tnt";
    }

    final boolean fireDraft() {
        var d = StrikeDrafts.draftSettings(viewer);
        if (!applyOrdnance(d)) return false;
        var result = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(viewer),
                LeaderDispatcher.Action.of(army.faction,"faction",family(),"fire"));
        LeaderDispatcher.notify(viewer,result);
        if (!result.ok()) return false;
        openView(viewer,View.MAIN);
        return true;
    }

    private com.google.gson.JsonObject ordnanceValues(StrikeSettings d) {
        return view == View.CANNON ? StrikeStore.cannonJson(d.cannon) : StrikeStore.tntJson(d.tnt);
    }

    final void clickOrdnancePreset(int n, boolean save) {
        if (!Tokens.carries(viewer,army.faction)) {
            LeaderNotify.result(viewer,false,"需要这支军队的领袖信物");
            return;
        }
        String family = family();
        var d = StrikeDrafts.draftSettings(viewer);
        if (save) {
            boolean ok = PanelPresets.save(viewer.getUUID(),army.faction,family,n,ordnanceValues(d));
            LeaderNotify.result(viewer,ok,ok ? "已保存预设 "+n : "预设保存失败");
        } else {
            var values = PanelPresets.read(viewer.getUUID(),army.faction,family,n);
            if (values == null) { LeaderNotify.result(viewer,false,"预设 "+n+" 尚未保存"); return; }
            if (view == View.CANNON) StrikeStore.readCannon(values,d.cannon);
            else StrikeStore.readTnt(values,d.tnt);
            d.selectedOrdnancePreset=n;
            LeaderNotify.result(viewer,true,"已载入预设 "+n+PanelClick.UNCONFIRMED);
        }
    }

    final void renderOrdnancePresets() {
        var d = StrikeDrafts.draftSettings(viewer);
        String family = family();
        for (int n=1; n<=PanelPresets.SLOTS; n++) {
            var values = PanelPresets.read(viewer.getUUID(),army.faction,family,n);
            boolean selected = values != null && n == d.selectedOrdnancePreset;
            var color = selected ? ChatFormatting.GREEN : values == null ? ChatFormatting.GRAY : ChatFormatting.AQUA;
            List<PanelCell.Line> details = values == null ? List.of() : view == View.CANNON ? PresetDetails.cannon(values) : PresetDetails.tnt(values);
            put(26+n,presetCell(cell(values == null ? Items.GRAY_DYE : Items.FILLED_MAP,(selected ? "✔ " : "")+"预设 "+n,color).count(n).glint(selected),
                    details,selected && !values.equals(ordnanceValues(d))));
        }
    }
}
