package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.EntryStore;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.army.Proficiencies;
import io.github.noncontextual.playerecho.ui.HomeModel;
import io.github.noncontextual.playerecho.ui.PanelEditor;
import io.github.noncontextual.playerecho.ui.PanelList;
import io.github.noncontextual.playerecho.ui.ProficiencyPanel;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AnvilMenu;

import static io.github.noncontextual.playerecho.PechoStyleGameTests.asOp;
import static io.github.noncontextual.playerecho.PechoStyleGameTests.entry;
import static io.github.noncontextual.playerecho.PechoStyleGameTests.field;
import static io.github.noncontextual.playerecho.PechoStyleGameTests.named;
import static io.github.noncontextual.playerecho.ui.GtDev.tr;

/** pecho_ui_1214 §13 B 批：自建熟练度的复制、基础档与修正，全程从真实 /pecho 点按 */
public class PechoProficiencyGameTests {
    private static void clear(ServerPlayer p) {
        for (var row : EntryStore.list(p.getUUID(), EntryStore.PROFICIENCIES)) EntryStore.delete(p.getUUID(), EntryStore.PROFICIENCIES, row.no());
    }

    private static List<String> slotLore(ServerPlayer p, int slot) {
        return LoreAsserts.lines(p.containerMenu.getSlot(slot).getItem());
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_name_2", structure = "fakesoldiers-gametest:arena", maxTicks = 100)
    public void proficiencyEditorPinsAndClamps(GameTestHelper ctx) {
        asOp(ctx, "GtProfEdit", p -> {
            clear(p);
            try {
                GtFixtures.click(p, HomeModel.Dest.ADVANCED.slot);
                GtFixtures.click(p, HomeModel.Dest.PROFICIENCY.slot);
                ctx.assertTrue(p.containerMenu instanceof ProficiencyPanel, "14 opens the proficiency list");
                GtFixtures.click(p, PanelList.CREATE);
                ctx.assertTrue(p.containerMenu instanceof ProficiencyPanel, "47 opens the preset picker");
                GtFixtures.click(p, entry(ctx, p, "preset:person:LettuceK"));
                ctx.assertTrue(p.containerMenu instanceof AnvilMenu, "choosing a preset asks for a name");
                ((AnvilMenu) p.containerMenu).setItemName("锤手熟练度");
                GtFixtures.click(p, AnvilMenu.RESULT_SLOT);
                var rows = EntryStore.list(p.getUUID(), EntryStore.PROFICIENCIES);
                ctx.assertTrue(rows.size() == 1, "naming copies the preset into one custom row: " + rows.size());
                int no = rows.getFirst().no();
                Proficiencies.Proficiency preset = PresetCatalog.proficiencies().get("preset:person:LettuceK"), copied = rows.getFirst().value();
                ctx.assertTrue(copied.base().equals(preset.base()) && copied.all() == preset.all() && copied.skills().equals(preset.skills()),
                        "the copy carries the expanded base, all and skills: " + copied);
                ctx.assertTrue(p.containerMenu instanceof PanelEditor<?>, "the copy opens in its editor");

                GtFixtures.click(p, named(ctx, p, "level.base"));
                int draw = named(ctx, p, "level.draw");
                GtFixtures.click(p, draw, 1);
                GtFixtures.click(p, named(ctx, p, "fn.level", "1"));
                GtFixtures.click(p, PanelEditor.SAVE);
                ctx.assertTrue(slotLore(p, draw).contains(tr("edit.selected")), "the edited distribution is selected on the base page");
                int two = named(ctx, p, "level.fixed", Proficiencies.label(2));
                GtFixtures.click(p, two);
                ctx.assertTrue(slotLore(p, two).contains(tr("edit.selected")) && !slotLore(p, draw).contains(tr("edit.selected")), "fixed level 2 replaces the distribution");
                GtFixtures.click(p, PanelEditor.SAVE);

                GtFixtures.click(p, named(ctx, p, "level.bonus"));
                String skill = Proficiencies.tierKeys().stream().filter(k -> !copied.skills().containsKey(k)).findFirst().orElseThrow();
                int cell = GtFixtures.menuSlot(p, tr("skill." + skill));
                ctx.assertTrue(cell > 0, "the editable bonus page lists every skill, unmodified ones too");
                GtFixtures.click(p, cell);
                GtFixtures.click(p, cell);
                ctx.assertTrue(tr("profb.weaker", 2).equals(field(p.containerMenu.getSlot(cell).getItem(), tr("level.skill"))), "two left clicks make the skill 2 levels weaker");
                ctx.assertTrue(slotLore(p, cell).contains(tr("edit.changed")), "a non-zero skill is marked");
                GtFixtures.click(p, cell, 1);
                GtFixtures.click(p, cell, 1);
                ctx.assertTrue(!slotLore(p, cell).contains(tr("edit.changed")), "back at zero the skill is unmarked");
                GtFixtures.click(p, ProficiencyPanel.MODIFIER_ALL);
                int all = Math.min(Proficiencies.MAX_ADD, copied.all() + 1);
                for (int i = 0; i < Math.abs(all); i++) GtFixtures.click(p, cell, all > 0 ? 1 : 0);
                GtFixtures.click(p, PanelEditor.SAVE);

                GtFixtures.click(p, named(ctx, p, "level.preview"));
                int shown = GtFixtures.menuSlot(p, tr("skill." + skill));
                ctx.assertTrue(slotLore(p, shown).contains(tr("level.probability", Proficiencies.label(2), "100")), "fixed 2 with overall and skill cancelling out gives level 2");
                GtFixtures.click(p, PanelEditor.BACK);
                GtFixtures.click(p, PanelEditor.SAVE);
                ctx.assertTrue(p.containerMenu instanceof ProficiencyPanel, "saving returns to the list");

                var saved = EntryStore.list(p.getUUID(), EntryStore.PROFICIENCIES).getFirst().value();
                ctx.assertTrue(saved.base().getAsInt() == 2 && saved.all() == all && saved.skills().getOrDefault(skill, 0) == -all, "saved as shown: " + saved);
                GtFixtures.click(p, entry(ctx, p, PresetCatalog.CUSTOM + no), 1);
                ctx.assertTrue(slotLore(p, named(ctx, p, "level.base")).contains(tr("level.fixed", Proficiencies.label(2))), "reopening shows fixed level 2");
            } finally {
                clear(p);
            }
        });
    }
}
