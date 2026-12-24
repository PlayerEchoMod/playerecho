package io.github.noncontextual.playerecho;

import static io.github.noncontextual.playerecho.ui.GtDev.tr;

import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.boss.CustomFactions;
import io.github.noncontextual.playerecho.boss.FactionTemplateLoader;
import io.github.noncontextual.playerecho.ui.HomeModel;
import io.github.noncontextual.playerecho.ui.BotPanel;
import io.github.noncontextual.playerecho.ui.FactionPanel;
import io.github.noncontextual.playerecho.ui.PanelClick;
import io.github.noncontextual.playerecho.ui.PanelEditor;
import io.github.noncontextual.playerecho.ui.PanelList;
import io.github.noncontextual.playerecho.world.WorldState;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.phys.Vec3;

/** pecho_ui_1214 §13 A 批：阵营（31）的预设覆盖与自建编队，全程从真实 /pecho 点按 */
public class FactionPanelGameTests {

    private static int named(GameTestHelper ctx, ServerPlayer p, String title) {
        int slot = GtFixtures.menuSlot(p, title);
        ctx.assertTrue(slot >= 0, "no cell named " + title + " in " + p.containerMenu.getClass().getSimpleName());
        return slot;
    }

    /** 当前页说明里有这一行的格 */
    private static int withLine(GameTestHelper ctx, ServerPlayer p, String line) {
        for (int slot = 0; slot < io.github.noncontextual.playerecho.ui.PanelClick.LIST; slot++)
            if (LoreAsserts.lines(p.containerMenu.getSlot(slot).getItem()).contains(line)) return slot;
        throw new AssertionError("no cell with " + line);
    }

    /** 翻页找说明里有这一行的条目（选择器的目录不一定在第一页） */
    private static int find(GameTestHelper ctx, ServerPlayer p, String line) {
        for (int page = 0; page < 10; page++) {
            for (int slot = 0; slot < io.github.noncontextual.playerecho.ui.PanelClick.LIST; slot++)
                if (LoreAsserts.lines(p.containerMenu.getSlot(slot).getItem()).contains(line)) return slot;
            GtFixtures.click(p, PanelClick.NEXT);
        }
        throw new AssertionError("no catalog card with " + line);
    }

    private static JsonObject overrides(ServerPlayer p) {
        var root = WorldState.players().read(p.getUUID());
        return root.get("factionOverrides") instanceof JsonObject o ? o : new JsonObject();
    }

    private static void clear(ServerPlayer p) {
        WorldState.players().edit(p.getUUID(), root -> {
            root.remove("factionOverrides");
            root.remove("factionTemplates");
            return true;
        });
    }

    private static void asOp(GameTestHelper ctx, String name, Consumer<ServerPlayer> body) {
        GtFixtures.master(ctx, name, new Vec3(4.5, 1, 4.5));
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            ServerPlayer p = ctx.getLevel().getServer().getPlayerList().getPlayerByName(name);
            if (p == null || p.tickCount < 2) return;
            done[0] = true;
            CommandGameTests.op(p, true);
            try {
                clear(p);
                CommandGameTests.run(p.createCommandSourceStack(), "pecho");
                GtFixtures.click(p, HomeModel.Dest.ADVANCED.slot);
                GtFixtures.click(p, HomeModel.Dest.ARMIES.slot);
                ctx.assertTrue(p.containerMenu instanceof FactionPanel, "40 opens the army list");
                body.accept(p);
            } finally {
                clear(p);
                CommandGameTests.op(p, false);
                GtFixtures.killMaster(ctx, name);
            }
            ctx.succeed();
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_name_2", structure = "fakesoldiers-gametest:arena", maxTicks = 100)
    public void factionOverrideClearsIndependently(GameTestHelper ctx) {
        asOp(ctx, "GtFactionOv", p -> {
            var preset = FactionTemplateLoader.builtin("ashswagg");
            String row = preset.squads().getFirst().positions().getFirst().id();
            int base = preset.squads().getFirst().positions().getFirst().count();
            String idLine = tr("hint.field", tr("position.id"), row);
            GtFixtures.click(p, named(ctx, p, io.github.noncontextual.playerecho.ui.SummonPanel.cardTitle(preset)));
            GtFixtures.click(p, named(ctx, p, tr("faction.squad", 1)));
            GtFixtures.click(p, withLine(ctx, p, idLine));
            GtFixtures.click(p, withLine(ctx, p, idLine));
            ctx.assertTrue(p.containerMenu instanceof BotPanel, "12 opens the shared Bot picker");
            GtFixtures.click(p, find(ctx, p, tr("edit.selected")));
            int count = named(ctx, p, tr("position.count"));
            GtFixtures.click(p, count);
            GtFixtures.click(p, count);
            GtFixtures.click(p, PanelEditor.SAVE);
            GtFixtures.click(p, PanelEditor.SAVE);
            GtFixtures.click(p, named(ctx, p, tr("faction.replace")));
            GtFixtures.click(p, withLine(ctx, p, tr("position.affects", 1)), 1);
            GtFixtures.click(p, PanelEditor.SAVE);
            GtFixtures.click(p, PanelEditor.SAVE);
            ctx.assertTrue(p.containerMenu instanceof FactionPanel, "saving the override returns to the list");
            var saved = overrides(p);
            var patch = CustomFactions.edit(p.getUUID(), preset.id());
            ctx.assertTrue(patch.row(0, row) != null && patch.row(0, row).has("bot") && patch.row(0, row).get("count").getAsInt() == base + 2,
                    "the row keeps an explicit Bot equal to the default and a count override: " + saved);
            ctx.assertTrue(saved.has("factions"), "the troop replacement is saved per faction: " + saved);
            ctx.assertTrue(FactionTemplateLoader.builtin("ashswagg").equals(preset), "the preset itself is unchanged");

            GtFixtures.click(p, named(ctx, p, io.github.noncontextual.playerecho.ui.SummonPanel.cardTitle(preset)));
            GtFixtures.click(p, named(ctx, p, tr("faction.squad", 1)));
            GtFixtures.click(p, withLine(ctx, p, idLine));
            GtFixtures.click(p, withLine(ctx, p, idLine), 1);
            GtFixtures.click(p, PanelEditor.SAVE);
            GtFixtures.click(p, PanelEditor.SAVE);
            GtFixtures.click(p, PanelEditor.SAVE);
            var cleared = CustomFactions.edit(p.getUUID(), preset.id()).row(0, row);
            ctx.assertTrue(cleared != null && !cleared.has("bot") && cleared.get("count").getAsInt() == base + 2,
                    "clearing the Bot keeps the count override: " + cleared);
            GtFixtures.click(p, named(ctx, p, io.github.noncontextual.playerecho.ui.SummonPanel.cardTitle(preset)));
            GtFixtures.click(p, named(ctx, p, tr("faction.squad", 1)));
            GtFixtures.click(p, withLine(ctx, p, idLine));
            GtFixtures.click(p, named(ctx, p, tr("position.reset")));
            GtFixtures.click(p, PanelEditor.SAVE);
            GtFixtures.click(p, PanelEditor.SAVE);
            GtFixtures.click(p, PanelEditor.SAVE);
            ctx.assertTrue(CustomFactions.edit(p.getUUID(), preset.id()).row(0, row) == null && overrides(p).has("factions"),
                    "clearing the count drops the row patch and leaves the faction replacement");
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_name_2", structure = "fakesoldiers-gametest:arena", maxTicks = 100)
    public void factionEditsStablePositions(GameTestHelper ctx) {
        asOp(ctx, "GtFactionNew", p -> {
            GtFixtures.click(p, PanelList.CREATE, 1);
            ctx.assertTrue(p.containerMenu instanceof AnvilMenu, "47 R asks for a name");
            ((AnvilMenu) p.containerMenu).setItemName("面板编队");
            GtFixtures.click(p, AnvilMenu.RESULT_SLOT);
            ctx.assertTrue(CustomFactions.list(p.getUUID()).isEmpty(), "naming opens an unsaved draft");
            GtFixtures.click(p, named(ctx, p, tr("faction.squad", 1)));
            GtFixtures.click(p, named(ctx, p, tr("position.add")));
            ctx.assertTrue(p.containerMenu instanceof BotPanel, "47 picks the row's Bot first");
            GtFixtures.click(p, PechoStyleGameTests.entry(ctx, p, "preset:troop:mafia_untrimmed.ashswagg"));
            int count = named(ctx, p, tr("position.count"));
            p.containerMenu.clicked(count, 0, ClickType.QUICK_MOVE, p);
            GtFixtures.click(p, named(ctx, p, tr("position.reserve")));
            GtFixtures.click(p, PanelEditor.SAVE);
            GtFixtures.click(p, PanelEditor.SAVE);
            GtFixtures.click(p, PanelEditor.SAVE);
            var saved = CustomFactions.list(p.getUUID());
            ctx.assertTrue(saved.size() == 1 && saved.getFirst().name().equals("面板编队"), "one custom faction is written");
            var rows = saved.getFirst().squads().getFirst().positions();
            ctx.assertTrue(rows.size() == 1 && rows.getFirst().id().equals("p1") && rows.getFirst().count() == 11 && rows.getFirst().reserveOnly(),
                    "the new row is p1 with 11 reserves: " + rows);
        });
    }
}
