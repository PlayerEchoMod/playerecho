package io.github.noncontextual.playerecho;

import static io.github.noncontextual.playerecho.ui.GtDev.tr;

import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.army.EntryStore;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.army.Styles;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.ui.HomeModel;
import io.github.noncontextual.playerecho.ui.EntryPanel;
import io.github.noncontextual.playerecho.ui.PanelClick;
import io.github.noncontextual.playerecho.ui.PanelEditor;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.ui.PanelList;
import io.github.noncontextual.playerecho.ui.ProficiencyPanel;
import io.github.noncontextual.playerecho.ui.StylePanel;
import io.github.noncontextual.playerecho.world.WorldState;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.phys.Vec3;

/** pecho_ui_1214 §13 A 批：打法（13）与熟练度（15）的目录、详情和子页，全程从真实 /pecho 点按 */
public class PechoStyleGameTests {

    /** 当前菜单里名字为 tr(key) 的格 */
    static int named(GameTestHelper ctx, ServerPlayer p, String key, Object... args) {
        int slot = GtFixtures.menuSlot(p, tr(key, args));
        ctx.assertTrue(slot >= 0, "no cell named " + key + " in " + p.containerMenu.getClass().getSimpleName());
        return slot;
    }

    /** 翻译的键值行（hint.field）的值；没有为 null */
    static String field(net.minecraft.world.item.ItemStack stack, String label) {
        String head = tr("hint.field", label, "");
        for (String line : LoreAsserts.lines(stack)) if (line.startsWith(head)) return line.substring(head.length());
        return null;
    }

    /** 目录里说明含 ref 的格；不在当前页就往后翻（自建排在预设后，可能不在首页） */
    static int entry(GameTestHelper ctx, ServerPlayer p, String ref) {
        int found = scan(p, ref::equals, false);
        if (found >= 0) return found;
        // 同族预设在总览里折成一格（代表格是族里的一条）：点开那一组再找
        String family = ref.substring(0, ref.lastIndexOf('.') + 1);
        int fold = scan(p, shown -> shown.startsWith(family), true);
        if (fold >= 0) {
            GtFixtures.click(p, fold);
            found = scan(p, ref::equals, false);
            if (found >= 0) return found;
        }
        ctx.fail("no catalog card for " + ref);
        return -1;
    }

    /** 从当前页起往后翻，找引用满足 match 的条目格（folded = 只找折叠格，否则只找单条）；找到停在那一页 */
    private static int scan(ServerPlayer p, java.util.function.Predicate<String> match, boolean folded) {
        if (!(p.containerMenu instanceof PanelList<?> list)) return -1;
        int pages = list.pages();
        for (int page = 0; page < pages; page++) {
            for (int slot = 0; slot < io.github.noncontextual.playerecho.ui.PanelClick.LIST; slot++)
                if (PanelFixtures.shownRef(list, slot) instanceof String ref && PanelFixtures.folded(list, slot) == folded && match.test(ref)) return slot;
            if (page + 1 < pages) GtFixtures.click(p, PanelClick.NEXT);
        }
        return -1;
    }

    private static void clear(ServerPlayer p) {
        for (var row : EntryStore.list(p.getUUID(), EntryStore.STYLES)) EntryStore.delete(p.getUUID(), EntryStore.STYLES, row.no());
    }

    /** 等玩家上线后以管理员身份跑 body，收尾撤权、清自建打法、下线 */
    static void asOp(GameTestHelper ctx, String name, Consumer<ServerPlayer> body) {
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
                ctx.assertTrue(p.containerMenu instanceof EntryPanel, "/pecho opens the home panel");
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
    public void stylePresetAndHabitOverride(GameTestHelper ctx) {
        asOp(ctx, "GtStyleNew", p -> {
            GtFixtures.click(p, HomeModel.Dest.ADVANCED.slot);
            GtFixtures.click(p, HomeModel.Dest.PREFERENCE.slot);
            ctx.assertTrue(p.containerMenu instanceof StylePanel, "16 opens the preference (style) list");
            GtFixtures.click(p, PanelList.CREATE);
            ctx.assertTrue(p.containerMenu instanceof StylePanel, "47 opens the preset picker");
            GtFixtures.click(p, entry(ctx, p, "preset:troop:null_soldier.spoke"));
            ctx.assertTrue(p.containerMenu instanceof AnvilMenu, "choosing a preset asks for a name");
            var anvil = (AnvilMenu) p.containerMenu;
            anvil.setItemName("续隐身款");
            GtFixtures.click(p, AnvilMenu.RESULT_SLOT);
            ctx.assertTrue(EntryStore.list(p.getUUID(), EntryStore.STYLES).isEmpty(), "naming opens an unsaved draft");
            GtFixtures.click(p, named(ctx, p, "style.habits"));
            int renew = named(ctx, p, "habit.renew");
            GtFixtures.click(p, renew);
            ctx.assertTrue(LoreAsserts.lines(p.containerMenu.getSlot(renew).getItem()).contains(tr("edit.changed")), "the clicked habit is marked as changed");
            GtFixtures.click(p, PanelEditor.SAVE);
            GtFixtures.click(p, PanelEditor.SAVE);
            ctx.assertTrue(p.containerMenu instanceof StylePanel, "saving returns to the list");
            var rows = EntryStore.list(p.getUUID(), EntryStore.STYLES);
            ctx.assertTrue(rows.size() == 1, "exactly one custom style is written: " + rows.size());
            var s = rows.getFirst().value();
            ctx.assertTrue(s.name().equals("续隐身款") && s.base().equals("preset:troop:null_soldier.spoke") && s.prefs().isEmpty() && s.actions().isEmpty()
                    && s.habits().equals(Map.of("invisibility.renew", new JsonPrimitive(1))), "only renew is overridden: " + s);
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_name_2", structure = "fakesoldiers-gametest:arena", maxTicks = 100)
    public void preferencePreviewDoesNotDraw(GameTestHelper ctx) {
        asOp(ctx, "GtStylePref", p -> {
            String before = WorldState.players().read(p.getUUID()).toString();
            GtFixtures.click(p, HomeModel.Dest.ADVANCED.slot);
            GtFixtures.click(p, HomeModel.Dest.PREFERENCE.slot);
            GtFixtures.click(p, entry(ctx, p, "preset:troop:null_soldier.spoke"));
            GtFixtures.click(p, named(ctx, p, "style.prefs"));
            int context = named(ctx, p, "pref.context");
            GtFixtures.click(p, context);
            List<String> results = LoreAsserts.lines(p.containerMenu.getSlot(named(ctx, p, "pref.result")).getItem());
            List<String> weights = LoreAsserts.lines(p.containerMenu.getSlot(named(ctx, p, "pref.weight")).getItem());
            double sum = 0;
            int candidates = 0;
            for (int slot = context + 1; slot < named(ctx, p, "pref.weight"); slot++) {
                var stack = p.containerMenu.getSlot(slot).getItem();
                String cand = stack.getHoverName().getString(), share = field(stack, tr("pref.result"));
                if (share == null) continue;
                candidates++;
                sum += Double.parseDouble(share.replace("%", ""));
                ctx.assertTrue(results.contains(tr("hint.field", cand, share)), cand + " share matches the result column");
                ctx.assertTrue(weights.contains(tr("hint.field", cand, field(stack, tr("pref.weight")))), cand + " weight matches the weight column");
                GtFixtures.click(p, slot);
            }
            ctx.assertTrue(candidates > 0 && Math.abs(sum - 100) < 0.5, "shares of one table add up to 100%: " + sum);
            ctx.assertTrue(WorldState.players().read(p.getUUID()).toString().equals(before), "browsing preferences writes nothing");
        });
    }

    /** 13→47→预设 soldier→铁砧命名，停在新打法详情 */
    private static void newStyle(GameTestHelper ctx, ServerPlayer p, String name) {
        GtFixtures.click(p, HomeModel.Dest.ADVANCED.slot);
        GtFixtures.click(p, HomeModel.Dest.PREFERENCE.slot);
        GtFixtures.click(p, PanelList.CREATE);
        GtFixtures.click(p, entry(ctx, p, "preset:troop:null_soldier.spoke"));
        ((AnvilMenu) p.containerMenu).setItemName(name);
        GtFixtures.click(p, AnvilMenu.RESULT_SLOT);
    }

    /** 函数页：点中参数 param 再用 37 铁砧填 value */
    private static void exact(GameTestHelper ctx, ServerPlayer p, String param, String value) {
        int slot = GtFixtures.menuSlot(p, param);
        ctx.assertTrue(slot >= 0, "the function page lists parameter " + param);
        GtFixtures.click(p, slot);
        GtFixtures.click(p, named(ctx, p, "dist.exact"));
        ctx.assertTrue(p.containerMenu instanceof AnvilMenu, "37 asks for a value");
        ((AnvilMenu) p.containerMenu).setItemName(value);
        GtFixtures.click(p, AnvilMenu.RESULT_SLOT);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_name_2", structure = "fakesoldiers-gametest:arena", maxTicks = 100)
    public void habitFunctionNarrowsShapes(GameTestHelper ctx) {
        asOp(ctx, "GtStyleFn", p -> {
            newStyle(ctx, p, "函数习惯");
            GtFixtures.click(p, named(ctx, p, "style.habits"));
            GtFixtures.click(p, named(ctx, p, "habit.offhand"), 1);
            var uniform = p.containerMenu.getSlot(named(ctx, p, "dist.uniform")).getItem();
            ctx.assertTrue(tr("fn.blocked").equals(field(uniform, tr("edit.unavailable"))), "an enum habit does not open uniform");
            GtFixtures.click(p, named(ctx, p, "dist.fixed"));
            GtFixtures.click(p, PanelEditor.SAVE);
            GtFixtures.click(p, named(ctx, p, "habit.renew"), 1);
            var fixed = p.containerMenu.getSlot(named(ctx, p, "dist.fixed")).getItem();
            ctx.assertTrue(tr("fn.blocked").equals(field(fixed, tr("edit.unavailable"))), "a switch habit only opens bernoulli");
            exact(ctx, p, "p", "0.3");
            GtFixtures.click(p, PanelEditor.SAVE);
            GtFixtures.click(p, PanelEditor.SAVE);
            GtFixtures.click(p, PanelEditor.SAVE);
            var rows = EntryStore.list(p.getUUID(), EntryStore.STYLES);
            ctx.assertTrue(rows.size() == 1, "one custom style is written: " + rows.size());
            var h = rows.getFirst().value().habits();
            ctx.assertTrue(h.keySet().equals(java.util.Set.of("offhand.default", "invisibility.renew")), "only the two edited habits are overridden: " + h);
            ctx.assertTrue(h.get("offhand.default").isJsonPrimitive() && List.of("shield", "totem", "mixed").contains(h.get("offhand.default").getAsString()),
                    "the enum habit is a legal label: " + h);
            var renew = h.get("invisibility.renew").getAsJsonObject();
            ctx.assertTrue(renew.get("dist").getAsString().equals("empirical") && Math.abs(renew.getAsJsonObject("values").get("1").getAsDouble() - 0.3) < 1e-9
                    && Math.abs(renew.getAsJsonObject("values").get("0").getAsDouble() - 0.7) < 1e-9, "bernoulli(0.3) is stored as a 0/1 empirical: " + renew);
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_name_2", structure = "fakesoldiers-gametest:arena", maxTicks = 100)
    public void preferenceEditScopesWhen(GameTestHelper ctx) {
        asOp(ctx, "GtStyleWhen", p -> {
            newStyle(ctx, p, "条件偏好");
            GtFixtures.click(p, named(ctx, p, "style.prefs"));
            int context = named(ctx, p, "pref.context");
            GtFixtures.click(p, context);
            int cell = -1;
            for (int slot = context + 1; slot < named(ctx, p, "pref.weight") && cell < 0; slot++)
                if (field(p.containerMenu.getSlot(slot).getItem(), tr("styleb.own")) != null) cell = slot;
            ctx.assertTrue(cell >= 0, "the selected when table lists candidates");
            String cand = p.containerMenu.getSlot(cell).getItem().getHoverName().getString();
            for (String want : List.of("×2", "×0", "×0.5", "×1")) {
                GtFixtures.click(p, cell);
                String own = field(p.containerMenu.getSlot(cell).getItem(), tr("styleb.own"));
                ctx.assertTrue(want.equals(own), "L cycles the multiplier: want " + want + ", got " + own);
            }
            ctx.assertTrue(!LoreAsserts.lines(p.containerMenu.getSlot(cell).getItem()).contains(tr("edit.changed")), "×1 leaves no override");
            GtFixtures.click(p, cell, 1);
            ctx.assertTrue(GtFixtures.menuSlot(p, tr("dist.exact")) >= 0, "R opens the function page");
            exact(ctx, p, "v", "1.25");
            GtFixtures.click(p, PanelEditor.SAVE);
            ctx.assertTrue("×1.25".equals(field(p.containerMenu.getSlot(cell).getItem(), tr("styleb.own"))), "53 fills the multiplier back");
            GtFixtures.click(p, PanelEditor.SAVE);
            GtFixtures.click(p, PanelEditor.SAVE);
            var rows = EntryStore.list(p.getUUID(), EntryStore.STYLES);
            ctx.assertTrue(rows.size() == 1, "one custom style is written: " + rows.size());
            var s = rows.getFirst().value();
            ctx.assertTrue(s.prefs().size() == 1, "exactly one preference key: " + s.prefs());
            String key = s.prefs().keySet().iterator().next();
            var k = ResolvedProfile.PrefKey.parse(key);
            ctx.assertTrue(k.group().equals("engage") && k.table() != null && k.table().startsWith("when[") && k.candidate().equals(cand)
                    && s.prefs().get(key) == 1.25, "the key targets one when table: " + key);
            var root = PresetCatalog.profile("preset:troop:null_soldier.spoke");
            var plain = root.prefTables("engage");
            var edited = root.withMul(s.prefs()).prefTables("engage");
            ctx.assertTrue(plain.size() == edited.size() && plain.size() > 1, "the group has several tables");
            for (int i = 0; i < plain.size(); i++) {
                double before = plain.get(i).mul().getOrDefault(cand, 1.0), after = edited.get(i).mul().getOrDefault(cand, 1.0);
                boolean target = plain.get(i).hit().equals(k.table());
                ctx.assertTrue(target ? Math.abs(after - before * 1.25) < 1e-9 : after == before,
                        "only the target table changes: " + plain.get(i).hit() + " " + before + " -> " + after);
            }
            var stale = new Styles.Style("失效条件", null, "preset:troop:null_soldier.spoke", Map.of(), Map.of("engage.when[{\"noSuchCondition\":true}]." + cand, 2.0), List.of());
            ctx.assertTrue(EntryStore.create(p.getUUID(), EntryStore.STYLES, stale) == 0, "a key for a table that is not on the chain is refused");
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_name_2", structure = "fakesoldiers-gametest:arena", maxTicks = 100)
    public void proficiencyThreeViewsRespectCaps(GameTestHelper ctx) {
        asOp(ctx, "GtProf", p -> {
            GtFixtures.click(p, HomeModel.Dest.ADVANCED.slot);
            GtFixtures.click(p, HomeModel.Dest.PROFICIENCY.slot);
            ctx.assertTrue(p.containerMenu instanceof ProficiencyPanel, "14 opens the proficiency list");

            GtFixtures.click(p, entry(ctx, p, "preset:person:LettuceK"));
            GtFixtures.click(p, named(ctx, p, "level.base"));
            var fixed = p.containerMenu.getSlot(named(ctx, p, "level.fixed", io.github.noncontextual.playerecho.army.Proficiencies.label(3))).getItem();
            ctx.assertTrue(LoreAsserts.lines(fixed).contains(tr("edit.selected")), "fixed level 3 is marked");
            GtFixtures.click(p, PanelEditor.BACK);
            GtFixtures.click(p, named(ctx, p, "level.preview"));
            for (int slot = 0; slot < io.github.noncontextual.playerecho.ui.PanelClick.LIST; slot++) {
                var stack = p.containerMenu.getSlot(slot).getItem();
                if (field(stack, tr("level.skill")) == null) continue;
                double total = 0;
                for (int level = 1; level <= 7; level++) {
                    String head = tr("level.probability", io.github.noncontextual.playerecho.army.Proficiencies.label(level), "%").replace("%%", "");
                    for (String line : LoreAsserts.lines(stack))
                        if (line.startsWith(head)) total += Double.parseDouble(line.substring(head.length()).replace("%", ""));
                }
                ctx.assertTrue(Math.abs(total - 100) < 0.5, stack.getHoverName().getString() + " level odds add up to 100%: " + total);
            }
            GtFixtures.click(p, PanelEditor.BACK);
            GtFixtures.click(p, PanelEditor.BACK);
            ctx.assertTrue(p.containerMenu instanceof ProficiencyPanel, "back returns to the list");
            GtFixtures.click(p, entry(ctx, p, "preset:person:ClownPierce"));
            GtFixtures.click(p, named(ctx, p, "level.base"));
            var draw = LoreAsserts.lines(p.containerMenu.getSlot(named(ctx, p, "level.draw")).getItem());
            ctx.assertTrue(draw.contains(tr("edit.selected")) && draw.contains(tr("level.raw")) && draw.contains(tr("level.shifted")),
                    "a distribution shows raw shares and the difficulty-shifted odds");
            GtFixtures.click(p, PanelEditor.BACK);
            GtFixtures.click(p, named(ctx, p, "level.bonus"));
            ctx.assertTrue(GtFixtures.menuSlot(p, tr("level.all")) >= 0, "the bonus page shows the overall modifier");
        });
    }
}
