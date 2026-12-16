package io.github.noncontextual.playerecho;

import static io.github.noncontextual.playerecho.ui.GtDev.tr;

import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.ui.KitEditor;
import io.github.noncontextual.playerecho.ui.KitEraPage;
import io.github.noncontextual.playerecho.ui.KitPanel;
import io.github.noncontextual.playerecho.ui.PanelClick;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.kits.KitStore;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitFill;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.WorldState;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import com.google.gson.JsonObject;
import net.minecraft.server.level.ServerPlayer;
import java.util.List;

public class KitBoundaryGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_kit_pack", structure = "fakesoldiers-gametest:arena_open", maxTicks = 40)
    public void dataPackKitUsesRulesAndCopiesStacks(GameTestHelper ctx) {
        var server = ctx.getLevel().getServer();
        String id = "pe_test:fruit";
        ctx.assertTrue(Kits.builtinIds(server).contains(id), "kit missing from registry");
        for (String key : Kits.builtinIds(server))
            ctx.assertTrue(Kits.builtinDefault(server, key) != null, "special item catalog cannot read " + key);
        ctx.assertTrue(Kits.builtinEnder(server, id).get(0).getCount() == 8, "default ender missing from catalog");
        var card = Kits.builtinEntry(server, id, new JsonObject());
        ctx.assertTrue(card != null && card.items().get(0).getCount() == 3, "included lock lost");
        ctx.assertTrue(card.items().get(1).getCount() == 7 && card.items().get(1).is(Items.CARROT), "local patch lost");
        ctx.assertTrue(card.ender().get(0).getCount() == 8, "ender must stay untouched");
        var frozen = Kits.roll(server, null, id, Kits.effective(server, id), io.github.noncontextual.playerecho.brain.core.Rng.seeded(4));
        card.items().get(0).shrink(1);
        Kits.reloadPacks(server);
        ctx.assertTrue(frozen.get(0).getCount() == 3 && frozen.get(1).getCount() == 7, "preview or reload changed frozen kit");
        ctx.assertTrue(Kits.effective(server, id).get(0).getCount() == 3, "preview changed template");
        ctx.succeed();
    }

    /** 箱子菜单里玩家背包第 i 格（9–35）是 POCKET + i */
    private static final int POCKET = PanelClick.SIZE - 9;

    /** 补给恢复（NullArmy.resumeSupply）不重发 kit：kitClass 按实际背包恢复，锤 kit 恢复后是锤（player_layer_1213 §5 第 1 条） */
    @GameTest(environment = "fakesoldiers-gametest:ac_kit_feedback", structure = "fakesoldiers-gametest:arena_open", maxTicks = 60)
    public void resumedMaceBodyKeepsMaceClass(GameTestHelper ctx) {
        var server = ctx.getLevel().getServer();
        var held = new GtFixtures.Held();
        boolean[] done = {false};
        ctx.onEachTick(() -> {
            if (done[0]) return;
            var unit = held.poll(ctx, null, new net.minecraft.world.phys.Vec3(4.5, 2, 4.5));
            if (unit == null) return;
            var player = server.getPlayerList().getPlayer(unit.id);
            if (player == null || player.tickCount < 2) return;
            try {
                ctx.assertTrue("mace".equals(Kits.kitClass(io.github.noncontextual.playerecho.unit.SoldierEquipment.kitItems(server, KitFill.WRAITH, null, player.getUUID()))),
                        "fixture kit null:wraith carries a hotbar mace");
                var life = unit.incarnation;
                var placement = unit.spec.placement();
                player.getInventory().setItem(0, new ItemStack(Items.MACE));
                player.addTag("pe.kit.null:soldier");
                ctx.assertTrue("sword".equals(unit.equipment.kitClass()), "a reattached unit starts unclassified");
                unit.equipment.resume(player);
                ctx.assertTrue("mace".equals(unit.equipment.kitClass()), "resume restores the mace class from the worn kit, got " + unit.equipment.kitClass());
                ctx.assertTrue(GtFixtures.defaultTroop(unit, NullArmy.Rank.SOLDIER) && placement.equals(unit.spec.placement())
                        && life.equals(NullArmy.life(unit.spec.name())) && KitFind.slot(player.getInventory(), item -> item.is(Items.MACE)) == 0,
                        "resume keeps the soldier and the actual inventory");
                done[0] = true;
            } finally {
                NullArmy.sendOff(server, unit.spec.name());
            }
            ctx.succeed();
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_kit_feedback", structure = "fakesoldiers-gametest:arena_open", maxTicks = 40)
    public void troopIconsSkipPlainShields(GameTestHelper ctx) {
        var server = ctx.getLevel().getServer();
        for (String rank : List.of("untrimmed", "copper", "iron", "gold", "diamond")) {
            ItemStack icon = Kits.unitIcon(server, rank, FactionDefs.era("mafia", null));
            var trim = icon.get(DataComponents.TRIM);
            ctx.assertTrue(icon.is(Items.NETHERITE_CHESTPLATE) && (trim == null) == rank.equals("untrimmed"),
                    rank + " uses the troop chestplate and its configured trim");
        }
        ItemStack law = Kits.unitIcon(server, "lawman", FactionDefs.era("law", "lettuce"));
        ctx.assertTrue(law != null && law.is(Items.SHIELD) && law.get(DataComponents.BANNER_PATTERNS) != null, "emblem shields stay the troop icon");
        ctx.succeed();
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_kit_corrupt_custom", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void corruptCustomRowStaysOnDiskUntilExplicitDeletion(GameTestHelper ctx) {
        isolated(ctx, "gt_kit_corrupt", player -> {
            var server = ctx.getLevel().getServer();
            var ops = server.getPlayerList();
            var admin = new net.minecraft.server.players.NameAndId(player.getGameProfile());
            ops.op(admin, java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.OWNER), java.util.Optional.empty());
            try {
                var rows = com.google.gson.JsonParser.parseString("""
                        [{"no":7020,"name":"broken","items":[{"id":"playerecho:missing_item"}],"opaque":{"keep":true}},
                         false, {"no":7021,"name":"valid","items":[]}]
                        """).getAsJsonArray();
                var broken = rows.get(0).deepCopy();
                ctx.assertTrue(WorldState.players().edit(player.getUUID(), root -> {
                    root.add("kits", rows);
                    return true;
                }), "save corrupt fixture in player document");
                var listing = Kits.listing(server, player.getUUID(), id -> false);
                ctx.assertTrue(listing.kits().size() == 1 && listing.corrupt().size() == 2, "only the valid row can load");
                ctx.assertTrue(Kits.spawnKit(server, "custom:7020", player.getUUID()) == null, "the corrupt row cannot spawn equipment");
                int good = Kits.indexOf(Kits.list(server, player.getUUID()), listing.kits().getFirst());
                ctx.assertTrue(Kits.rename(server, player.getUUID(), good, "valid edited") && kitState(player).getAsJsonArray("kits").get(0).equals(broken)
                        && !kitState(player).getAsJsonArray("kits").get(1).getAsBoolean(), "unrelated writes preserve both opaque rows and their positions");

                KitPanel.open(player);
                var panel = (KitPanel) player.containerMenu;
                GtFixtures.click(panel, player, KitPanel.FILTER, 1);
                // §4.1 目录损坏行：屏障「无法读取 Kit」，说明里带原编号
                int slot = java.util.stream.IntStream.range(0, KitPanel.PER_PAGE).filter(i -> {
                    ItemStack icon = panel.getSlot(i).getItem();
                    return icon.is(Items.BARRIER) && "kits.7020".equals(LoreAsserts.kv(icon, "原编号"));
                }).findFirst().orElseThrow(() -> new IllegalStateException("corrupt row kits.7020 is not listed under the custom filter"));
                var inventoryBefore = Kits.snapshotAll(player);
                GtFixtures.click(panel, player, slot);
                ctx.assertTrue(player.containerMenu == panel && java.util.stream.IntStream.range(0, inventoryBefore.size())
                        .allMatch(i -> ItemStack.matches(inventoryBefore.get(i), Kits.snapshotAll(player).get(i))), "the gray cell cannot claim or edit a kit");
                GtFixtures.click(panel, player, slot, 1);
                ctx.assertTrue(kitState(player).getAsJsonArray("kits").get(0).equals(broken), "first right click only requests confirmation");
                LeaderPanelGameTests.rejectPlayerWrites(player, () -> GtFixtures.click(panel, player, slot, 1));
                ctx.assertTrue(kitState(player).getAsJsonArray("kits").get(0).equals(broken), "failed deletion restores the original row");
                GtFixtures.click(panel, player, slot, 1);
                GtFixtures.click(panel, player, slot, 1);
                var after = Kits.listing(server, player.getUUID(), id -> false);
                ctx.assertTrue(after.corrupt().size() == 1 && after.kits().getFirst().name().equals("valid edited")
                        && kitState(player).getAsJsonArray("kits").size() == 2, "confirmed deletion removes only the selected corrupt row");
            } finally {
                player.closeContainer();
                ops.deop(admin);
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_kit_write_fault", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void failedClosePreservesStoredKitAndPlayerItems(GameTestHelper ctx) { boundary(ctx, 0); }

    @GameTest(environment = "fakesoldiers-gametest:ac_kit_stale_identity", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void deletedKitMustNotOverwriteTheNextKit(GameTestHelper ctx) { boundary(ctx, 1); }

    @GameTest(environment = "fakesoldiers-gametest:ac_kit_conflict", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void concurrentEquipmentChangeMustNotBeOverwritten(GameTestHelper ctx) { boundary(ctx, 2); }

    @GameTest(environment = "fakesoldiers-gametest:ac_kit_merge", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void otherSectionAndUnknownMetadataSurviveEquipmentSave(GameTestHelper ctx) { boundary(ctx, 3); }

    private static void boundary(GameTestHelper ctx, int mode) {
        var server = ctx.getLevel().getServer();
        var saved = new JsonObject[1];
        int[] stage = {0}, index = {-1}, no = {-1};
        LeaderPanelGameTests.run(ctx, "gt_kit_bound_" + mode, (player, tick) -> {
            Runnable cleanup = () -> {
                MessageLog.stop(); player.closeContainer();
                restore(player.getUUID(), saved[0]);
                LeaderNotify.clear();
                CommandGameTests.op(player, false);
            };
            try {
                if (tick < 3) return false;
                if (stage[0] == 0) {
                    saved[0] = kitState(player);
                    // pecho_ui_1214 §1：/pecho 的 Kit 页只给管理员
                    CommandGameTests.op(player, true);
                    MessageLog.track(player.getName().getString());
                    index[0] = GtFixtures.newKit(server, player.getUUID()); no[0] = Kits.list(server, player.getUUID()).get(index[0]).no();
                    var own = new ItemStack(Items.EMERALD, 3); own.set(DataComponents.CUSTOM_NAME, Component.literal("original player supply"));
                    player.getInventory().setItem(20, own);
                    var beforeInventory = Kits.snapshotAll(player);
                    int next = -1;
                    if (mode == 1) {
                        next = GtFixtures.newKit(server, player.getUUID());
                        var contents = Kits.empty(); contents.set(0, new ItemStack(Items.DIAMOND, 2)); Kits.set(server, player.getUUID(), next, contents);
                    }
                    if (mode == 3) {
                        var ender = new java.util.ArrayList<ItemStack>();
                        for (int i = 0; i < Kits.ENDER_SIZE; i++) ender.add(ItemStack.EMPTY);
                        ender.set(2, new ItemStack(Items.GOLD_INGOT, 7));
                        ctx.assertTrue(Kits.setEnder(server, player.getUUID(), index[0], ender), "the other section holds saved contents before the editor opens");
                    }
                    KitEditor.open(player, index[0]);
                    var editor = (KitEditor) player.containerMenu;
                    if (mode == 0) {
                        ctx.assertTrue(ItemStack.matches(editor.getSlot(POCKET + 20).getItem(), own), "fixture must address the actual player inventory slot");
                        editor.clicked(POCKET + 20, 0, ClickType.PICKUP, player);
                        editor.clicked(0, 0, ClickType.PICKUP, player);
                        ctx.assertTrue(player.getInventory().getItem(20).isEmpty() && editor.getCarried().isEmpty(), "move original player items into the real editor");
                        var before = kitState(player).get("kits").deepCopy();
                        // §2.1：写入失败保留草稿、原件和编号，编辑页留着；只有 45 / Esc 放弃时才退物
                        LeaderPanelGameTests.rejectPlayerWrites(player, () -> save(editor, player));
                        ctx.assertTrue(kitState(player).get("kits").equals(before), "failed write must not publish modified kit state");
                        ctx.assertTrue(player.containerMenu == editor && ItemStack.matches(editor.getSlot(0).getItem(), beforeInventory.get(20)), "a failed save keeps the draft open with the deposited items");
                        GtFixtures.click(editor, player, KitEditor.BACK);
                        var afterInventory = Kits.snapshotAll(player);
                        ctx.assertTrue(java.util.stream.IntStream.range(0, beforeInventory.size()).allMatch(i -> ItemStack.matches(beforeInventory.get(i), afterInventory.get(i))),
                                "failed close must return the original player items and components");
                    } else {
                        editor.getSlot(0).setByPlayer(new ItemStack(Items.EMERALD, 7));
                        if (mode == 1) Kits.delete(server, player.getUUID(), index[0]);
                        if (mode == 2) { var changed = Kits.empty(); changed.set(0, new ItemStack(Items.DIAMOND, 2)); Kits.set(server, player.getUUID(), index[0], changed); }
                        if (mode == 3) ctx.assertTrue(WorldState.players().edit(player.getUUID(), root -> {
                            row(root, no[0]).addProperty("futureKitFlag", "keep");
                            return true;
                        }), "save future kit metadata");
                        var beforeClose = kitState(player).get("kits").deepCopy();
                        save(editor, player);
                        if (mode == 1 || mode == 2) ctx.assertTrue(kitState(player).get("kits").equals(beforeClose), "stale editor must not overwrite a deleted kit or another administrator's change");
                        else {
                            var current = Kits.list(server, player.getUUID()).get(index[0]);
                            ctx.assertTrue(current.items().get(0).getCount() == 7 && current.items().get(0).is(Items.EMERALD)
                                    && current.ender().get(2).is(Items.GOLD_INGOT) && current.ender().get(2).getCount() == 7,
                                    "an equipment save must keep the saved ender section");
                            ctx.assertTrue(row(kitState(player), no[0]).has("futureKitFlag") && row(kitState(player), no[0]).get("futureKitFlag").getAsString().equals("keep"), "untouched kit metadata must survive");
                        }
                    }
                    stage[0] = 1; return false;
                }
                if (tick < 7) return false;
                String savedText = tr("edit.saved", "自建 Kit"), failed = mode == 0 ? "未保存" : tr("edit.stale");
                if (mode != 3) ctx.assertTrue(MessageLog.MSGS.stream().noneMatch(m -> m.text().contains(savedText)), "failure/conflict must not claim success: " + MessageLog.MSGS);
                ctx.assertTrue(MessageLog.MSGS.stream().anyMatch(m -> m.overlay() && m.text().contains(mode == 3 ? savedText : failed)), "the real result must reach the action bar: " + MessageLog.MSGS);
                if (mode == 0) {
                    KitEditor.open(player, index[0]); player.containerMenu.getSlot(0).setByPlayer(new ItemStack(Items.DIAMOND, 7)); save((KitEditor) player.containerMenu, player);
                    ctx.assertTrue(Kits.list(server, player.getUUID()).get(index[0]).items().get(0).is(Items.DIAMOND) && Kits.list(server, player.getUUID()).get(index[0]).items().get(0).getCount() == 7,
                            "a later successful retry must save exactly the new draft");
                }
                ModLog.LOG.info("[kit-boundary] mode={} messages={}", mode, MessageLog.MSGS);
                cleanup.run(); return true;
            } catch (RuntimeException failure) { cleanup.run(); throw failure; }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_kit_operations", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void mutationFailuresAndResetButtonsKeepTheSavedState(GameTestHelper ctx) {
        isolated(ctx, "gt_kit_operations", player -> {
            var server = ctx.getLevel().getServer();
            CommandGameTests.op(player, true);
            int custom = GtFixtures.newKit(server, player.getUUID());
            var content = Kits.empty(); content.set(0, new ItemStack(Items.DIAMOND, 2));
            int builtin = java.util.stream.IntStream.range(0, Kits.list(server, player.getUUID()).size()).filter(i -> "null:soldier".equals(Kits.list(server, player.getUUID()).get(i).builtin())).findFirst().orElseThrow();
            ctx.assertTrue(Kits.set(server, player.getUUID(), builtin, content), "fixture must save a real builtin override");
            ctx.assertTrue(WorldState.players().edit(player.getUUID(), root -> {
                root.getAsJsonObject(KitStore.KEY).getAsJsonObject("null:soldier").addProperty("futureFlag", "keep");
                return true;
            }), "save future override metadata");
            var before = kitState(player);
            LeaderPanelGameTests.rejectPlayerWrites(player, () -> {
                ctx.assertTrue(GtFixtures.newKit(server, player.getUUID()) == -1, "failed creation must report failure without consuming a number");
                ctx.assertTrue(!Kits.rename(server, player.getUUID(), custom, "rejected") && !Kits.delete(server, player.getUUID(), custom), "failed rename and deletion must report failure");
                ctx.assertTrue(!Kits.set(server, player.getUUID(), custom, content) && !Kits.setEnder(server, player.getUUID(), custom, content), "both sections must reject failed writes");
                ctx.assertTrue(!Kits.restoreDefault(server, player.getUUID(), builtin), "failed builtin reset must report failure");
            });
            ctx.assertTrue(kitState(player).equals(before), "all failed mutations must restore Kit-owned fields");
            for (int index : new int[]{custom, builtin}) {
                KitEditor.open(player, index); var editor = (KitEditor) player.containerMenu;
                LeaderPanelGameTests.rejectPlayerWrites(player, () -> { GtFixtures.click(editor, player, KitEditor.DELETE); GtFixtures.click(editor, player, KitEditor.DELETE); });
                ctx.assertTrue(player.containerMenu == editor && kitState(player).equals(before), "failed delete/reset button must keep the draft open and the saved state intact");
                GtFixtures.click(editor, player, KitEditor.BACK);
            }
            KitEditor.open(player, builtin); GtFixtures.click((KitEditor) player.containerMenu, player, KitEditor.DELETE); GtFixtures.click((KitEditor) player.containerMenu, player, KitEditor.DELETE);
            var current = kitState(player);
            ctx.assertTrue(KitStore.override(current, "null:soldier", Kits.SIZE) == null
                    && current.getAsJsonObject(KitStore.KEY).getAsJsonObject("null:soldier").get("futureFlag").getAsString().equals("keep"), "successful reset must preserve unknown builtin metadata");
            KitEditor.open(player, custom); GtFixtures.click((KitEditor) player.containerMenu, player, KitEditor.DELETE); GtFixtures.click((KitEditor) player.containerMenu, player, KitEditor.DELETE);
            ctx.assertTrue(Kits.list(server, player.getUUID()).size() == custom, "successful retry must actually delete the custom kit");
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_kit_inventory", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void failedSaveRefundsShiftDepositsWithoutErasingNewItemsOrDuplicatingDrops(GameTestHelper ctx) {
        isolated(ctx, "gt_kit_inventory", player -> {
            CommandGameTests.op(player, true);
            int custom = GtFixtures.newKit(ctx.getLevel().getServer(), player.getUUID());
            var original = new ItemStack(Items.EMERALD, 3); original.set(DataComponents.CUSTOM_NAME, Component.literal("keep components"));
            player.getInventory().setItem(20, original.copy()); player.getInventory().setItem(21, new ItemStack(Items.GOLD_INGOT, 4));
            KitEditor.open(player, custom); var editor = (KitEditor) player.containerMenu;
            editor.clicked(POCKET + 20, 0, ClickType.QUICK_MOVE, player);
            ctx.assertTrue(player.getInventory().getItem(20).isEmpty() && ItemStack.matches(editor.getSlot(0).getItem(), original), "shift click must physically deposit the original items");
            player.getInventory().setItem(20, new ItemStack(Items.DIAMOND, 2));
            editor.clicked(POCKET + 21, 1, ClickType.THROW, player);
            LeaderPanelGameTests.rejectPlayerWrites(player, () -> save(editor, player));
            // §2.1：写入失败留在编辑页，Esc 放弃时才退物
            ctx.assertTrue(player.containerMenu == editor, "a failed save keeps the editor open");
            player.closeContainer();
            ctx.assertTrue(player.getInventory().getItem(20).is(Items.DIAMOND) && player.getInventory().getItem(20).getCount() == 2, "failed save must preserve items acquired after opening");
            var inventory = Kits.snapshotAll(player);
            ctx.assertTrue(inventory.stream().filter(it -> ItemStack.isSameItemSameComponents(it, original)).mapToInt(ItemStack::getCount).sum() == 3, "net deposits must return once with their components");
            ctx.assertTrue(inventory.stream().filter(it -> it.is(Items.GOLD_INGOT)).mapToInt(ItemStack::getCount).sum() == 4, "Q in the kit editor throws nothing into the world");
            var drops = ctx.getLevel().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, player.getBoundingBox().inflate(8), e -> e.getItem().is(Items.GOLD_INGOT));
            ctx.assertTrue(drops.isEmpty(), "no thrown stack exists");
            drops.forEach(net.minecraft.world.entity.Entity::discard);
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_kit_identity_merge", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void shiftedIdentityAndIndependentEquipmentChangesSurviveEnderSave(GameTestHelper ctx) {
        isolated(ctx, "gt_kit_identity", player -> {
            var server = ctx.getLevel().getServer();
            CommandGameTests.op(player, true);
            int preceding = GtFixtures.newKit(server, player.getUUID()), target = GtFixtures.newKit(server, player.getUUID());
            int no = Kits.list(server, player.getUUID()).get(target).no();
            KitEditor.open(player, target, true); var editor = (KitEditor) player.containerMenu;
            editor.getSlot(0).setByPlayer(new ItemStack(Items.GOLD_INGOT, 7));
            ctx.assertTrue(Kits.delete(server, player.getUUID(), preceding), "delete preceding kit fixture");
            save(editor, player);
            var current = Kits.list(server, player.getUUID()).get(preceding);
            ctx.assertTrue(current.no() == no && current.ender().get(0).is(Items.GOLD_INGOT) && current.ender().get(0).getCount() == 7 && current.items().get(0).isEmpty(),
                    "the ender save follows the stable identity despite a shifted list index");
            // pecho_ui_1214 §1：按身份与打开时内容复验；同一条的名字或另一区在编辑期间被改 = 过期，只刷新不写
            KitEditor.open(player, preceding, true); editor = (KitEditor) player.containerMenu;
            editor.getSlot(0).setByPlayer(new ItemStack(Items.EMERALD, 8));
            var contents = Kits.empty(); contents.set(0, new ItemStack(Items.DIAMOND, 2));
            ctx.assertTrue(Kits.set(server, player.getUUID(), preceding, contents) && Kits.rename(server, player.getUUID(), preceding, "renamed while editing"), "change only the other section and name");
            save(editor, player);
            current = Kits.list(server, player.getUUID()).get(preceding);
            ctx.assertTrue(current.no() == no && current.name().equals("renamed while editing") && current.items().get(0).is(Items.DIAMOND)
                    && current.ender().get(0).is(Items.GOLD_INGOT) && current.ender().get(0).getCount() == 7,
                    "a stale ender draft must not overwrite the concurrent rename, equipment or its own section");
            KitEditor.open(player, preceding, true); editor = (KitEditor) player.containerMenu;
            editor.getSlot(0).setByPlayer(new ItemStack(Items.EMERALD, 8));
            var ender = new java.util.ArrayList<ItemStack>(current.ender()); ender.set(0, new ItemStack(Items.IRON_INGOT, 9));
            ctx.assertTrue(Kits.setEnder(server, player.getUUID(), preceding, ender), "concurrent ender fixture");
            save(editor, player);
            ctx.assertTrue(Kits.list(server, player.getUUID()).get(preceding).ender().get(0).is(Items.IRON_INGOT), "concurrent same-section ender edits must not be overwritten");
            KitEditor.open(player, preceding, true);
            player.containerMenu.getSlot(0).setByPlayer(new ItemStack(Items.COPPER_INGOT, 11));
            save((KitEditor) player.containerMenu, player);
            KitEditor.open(player, preceding, true);
            ctx.assertTrue(player.containerMenu.getSlot(0).getItem().is(Items.COPPER_INGOT)
                    && player.containerMenu.getSlot(0).getItem().getCount() == 11, "reopening must read the preceding editor's completed save");
            player.closeContainer();
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_kit_full_inventory", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void fullInventoryRefundUsesOneNativeDropAndCloseIsIdempotent(GameTestHelper ctx) {
        isolated(ctx, "gt_kit_full", player -> {
            CommandGameTests.op(player, true);
            int custom = GtFixtures.newKit(ctx.getLevel().getServer(), player.getUUID());
            var original = new ItemStack(Items.EMERALD, 3); original.set(DataComponents.CUSTOM_NAME, Component.literal("full inventory refund"));
            player.getInventory().setItem(20, original.copy());
            KitEditor.open(player, custom); var editor = (KitEditor) player.containerMenu;
            editor.clicked(POCKET + 20, 0, ClickType.QUICK_MOVE, player);
            for (int i = 1; i < 36; i++) player.getInventory().setItem(i, new ItemStack(Items.COBBLESTONE, 64));
            LeaderPanelGameTests.rejectPlayerWrites(player, () -> save(editor, player));
            ctx.assertTrue(player.containerMenu == editor, "a failed save keeps the editor open");
            editor.removed(player);
            ctx.assertTrue(java.util.stream.IntStream.range(1, 36).allMatch(i -> player.getInventory().getItem(i).is(Items.COBBLESTONE)
                    && player.getInventory().getItem(i).getCount() == 64), "refund must not overwrite a full inventory");
            var drops = ctx.getLevel().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, player.getBoundingBox().inflate(8), e -> ItemStack.isSameItemSameComponents(e.getItem(), original));
            ctx.assertTrue(drops.stream().mapToInt(e -> e.getItem().getCount()).sum() == 3, "full inventory must receive exactly one native refund with original components");
            drops.forEach(net.minecraft.world.entity.Entity::discard);
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_kit_list_deleted", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void deletedListEntryMustNotClaimItsSuccessor(GameTestHelper ctx) { listBoundary(ctx, 0); }

    @GameTest(environment = "fakesoldiers-gametest:ac_kit_list_shifted", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void precedingDeletionMustNotChangeTheClaimedIdentity(GameTestHelper ctx) { listBoundary(ctx, 1); }

    @GameTest(environment = "fakesoldiers-gametest:ac_kit_list_edit_deleted", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void deletedListEntryMustNotOpenAnotherEditor(GameTestHelper ctx) { listBoundary(ctx, 2); }

    @GameTest(environment = "fakesoldiers-gametest:ac_kit_list_changed", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void changedListContentsRequireARefreshedClickBeforeReplacingInventory(GameTestHelper ctx) { listBoundary(ctx, 3); }

    private static void listBoundary(GameTestHelper ctx, int mode) {
        isolated(ctx, "gt_kit_list_" + mode, player -> {
            var server = ctx.getLevel().getServer();
            var entry = new net.minecraft.server.players.NameAndId(player.getGameProfile());
            server.getPlayerList().op(entry, java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.OWNER), java.util.Optional.empty());
            try {
                int a = GtFixtures.newKit(server, player.getUUID()), b = GtFixtures.newKit(server, player.getUUID());
                var first = Kits.empty(); first.set(0, new ItemStack(Items.DIAMOND, 2));
                var second = Kits.empty(); second.set(0, new ItemStack(Items.EMERALD, 3));
                ctx.assertTrue(Kits.set(server, player.getUUID(), a, first) && Kits.set(server, player.getUUID(), b, second), "save distinct Kit fixtures");
                player.getInventory().setItem(20, new ItemStack(Items.IRON_INGOT, 4));
                var before = Kits.snapshotAll(player);
                MessageLog.track(player.getName().getString());
                KitPanel.open(player); int slot = listSlot(player, mode == 0 || mode == 2 ? a : b);
                var panel = (KitPanel) player.containerMenu;
                if (mode < 3) ctx.assertTrue(Kits.delete(server, player.getUUID(), a), "concurrent deletion fixture");
                else { var changed = Kits.empty(); changed.set(0, new ItemStack(Items.GOLD_INGOT, 7)); ctx.assertTrue(Kits.set(server, player.getUUID(), b, changed), "concurrent content fixture"); }
                // R4′（作者 11-08 回到 0.8.9）：kit 格左键直接领取（领取没有参数，不进页）
                panel.clicked(slot, mode == 2 ? 1 : 0, ClickType.PICKUP, player);
                if (mode == 1) {
                    ctx.assertTrue(player.containerMenu == panel, "claiming stays on the kit list");
                    ctx.assertTrue(player.getInventory().getItem(0).is(Items.EMERALD) && player.getInventory().getItem(0).getCount() == 3,
                            "clicking an unchanged displayed Kit must follow its stable identity after a preceding deletion");
                } else {
                    ctx.assertTrue(player.containerMenu == panel, "deleted or changed entry must refresh the list instead of opening another Kit");
                    var after = Kits.snapshotAll(player);
                    ctx.assertTrue(java.util.stream.IntStream.range(0, before.size()).allMatch(i -> ItemStack.matches(before.get(i), after.get(i))),
                            "deleted or unseen changed Kit must not replace the player's inventory");
                    if (mode == 3) {
                        slot = listSlot(player, b);
                        panel.clicked(slot, 0, ClickType.PICKUP, player);
                        ctx.assertTrue(player.getInventory().getItem(0).is(Items.GOLD_INGOT) && player.getInventory().getItem(0).getCount() == 7,
                                "after refresh an explicit second click must claim the newly displayed contents");
                    }
                }
            } finally { player.closeContainer(); server.getPlayerList().deop(entry); }
        }, player -> {
            ctx.assertTrue(!MessageLog.MSGS.isEmpty() && MessageLog.MSGS.stream().allMatch(MessageLog.Msg::overlay), "list results must actually reach the action bar: " + MessageLog.MSGS);
            if (mode == 0 || mode == 2) ctx.assertTrue(MessageLog.MSGS.stream().anyMatch(m -> m.text().contains(tr("edit.stale"))), "deleted entry must give an actual refresh notice");
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_kit_list_ender_shift", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void shiftedListEntryOpensItsOwnEnderEditor(GameTestHelper ctx) { listEditorBoundary(ctx, 0); }

    @GameTest(environment = "fakesoldiers-gametest:ac_kit_list_ender_changed", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void changedEnderContentsRefreshBeforeOpeningTheEditor(GameTestHelper ctx) { listEditorBoundary(ctx, 1); }

    @GameTest(environment = "fakesoldiers-gametest:ac_kit_list_permission", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void listEditingUsesCurrentOperatorPermissions(GameTestHelper ctx) { listEditorBoundary(ctx, 2); }

    private static void listEditorBoundary(GameTestHelper ctx, int mode) {
        isolated(ctx, "gt_kit_ender_" + mode, player -> {
            var server = ctx.getLevel().getServer();
            var entry = new net.minecraft.server.players.NameAndId(player.getGameProfile());
            server.getPlayerList().op(entry, java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.OWNER), java.util.Optional.empty());
            try {
                int a = GtFixtures.newKit(server, player.getUUID()), b = GtFixtures.newKit(server, player.getUUID()); int no = Kits.list(server, player.getUUID()).get(b).no();
                var equipment = Kits.empty(); equipment.set(0, new ItemStack(Items.EMERALD, 3));
                var ender = new java.util.ArrayList<ItemStack>(java.util.Collections.nCopies(Kits.ENDER_SIZE, ItemStack.EMPTY)); ender.set(0, new ItemStack(Items.GOLD_INGOT, 7));
                ctx.assertTrue(Kits.set(server, player.getUUID(), b, equipment) && Kits.setEnder(server, player.getUUID(), b, ender), "save distinct equipment and ender fixtures");
                KitPanel.open(player); int slot = listSlot(player, b); var panel = (KitPanel) player.containerMenu;
                if (mode == 0) ctx.assertTrue(Kits.delete(server, player.getUUID(), a), "shift the selected Kit's index");
                panel.clicked(slot, 1, ClickType.PICKUP, player);
                ctx.assertTrue(player.containerMenu instanceof KitEraPage, "the stable list identity opens its era page");
                var eras = (KitEraPage) player.containerMenu;
                int eraSlot = GtFixtures.eraSlot(ctx, eras, "");
                if (mode == 1) { ender.set(0, new ItemStack(Items.GOLD_INGOT, 8)); ctx.assertTrue(Kits.setEnder(server, player.getUUID(), b, ender), "change the visible Kit's ender section"); }
                if (mode == 2) server.getPlayerList().deop(entry);
                eras.clicked(eraSlot, 1, ClickType.QUICK_MOVE, player);
                if (mode == 1) {
                    ctx.assertTrue(player.containerMenu == eras, "changed contents must not open an editor");
                    ctx.assertTrue(LeaderNotify.pending(player).stream().anyMatch(m -> m.contains("已更新")), "give the actual reason for refusing the old click");
                    eras.clicked(eraSlot, 1, ClickType.QUICK_MOVE, player);
                }
                if (mode == 2) {
                    ctx.assertTrue(player.containerMenu == eras, "revoked permissions must not enter an editor");
                    ctx.assertTrue(LeaderNotify.pending(player).stream().anyMatch(m -> m.contains("管理员")), "give the actual reason for refusing the old click");
                    eras.clicked(PanelClick.BACK, 0, ClickType.PICKUP, player);
                    panel = (KitPanel) player.containerMenu;
                    var before = kitState(player); panel.clicked(KitPanel.CREATE, 0, ClickType.PICKUP, player);
                    ctx.assertTrue(kitState(player).equals(before), "an old create button must not bypass current permissions");
                    server.getPlayerList().op(entry, java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.OWNER), java.util.Optional.empty());
                    slot = listSlot(player, b);
                    panel.clicked(slot, 1, ClickType.PICKUP, player);
                    eras = (KitEraPage) player.containerMenu;
                    eras.clicked(GtFixtures.eraSlot(ctx, eras, ""), 1, ClickType.QUICK_MOVE, player);
                }
                ctx.assertTrue(player.containerMenu instanceof KitEditor, "Shift + right-click on the kit must open the selected ender editor");

                var editor = (KitEditor) player.containerMenu;
                ctx.assertTrue(editor.getSlot(0).getItem().is(Items.GOLD_INGOT) && editor.getSlot(0).getItem().getCount() == (mode == 1 ? 8 : 7), "editor must display the selected Kit's current ender contents");
                editor.getSlot(0).setByPlayer(new ItemStack(Items.IRON_INGOT, 9)); save(editor, player);
                var current = Kits.list(server, player.getUUID()).stream().filter(k -> !k.isBuiltin() && k.no() == no).findFirst().orElseThrow();
                ctx.assertTrue(current.ender().get(0).is(Items.IRON_INGOT) && current.items().get(0).is(Items.EMERALD), "editing must save to the same identity and leave its other section intact");
            } finally { player.closeContainer(); server.getPlayerList().deop(entry); }
        });
    }

    private static int listSlot(net.minecraft.server.level.ServerPlayer player, int index) {
        var panel = (KitPanel) player.containerMenu;
        for (int page = 0; page < panel.pages(); page++) {
            for (int slot = 0; slot < KitPanel.PER_PAGE; slot++) if (PanelFixtures.kitAt(panel, slot) == index) return slot;
            panel.clicked(KitPanel.NEXT, 0, ClickType.PICKUP, player);
        }
        throw new IllegalStateException("Kit must be visible in the list: " + index);
    }

    /** E0 53 保存：存盘并回上一层（pecho_ui_1214 §1.2） */
    private static void save(KitEditor editor, net.minecraft.server.level.ServerPlayer player) {
        GtFixtures.click(editor, player, KitEditor.SAVE);
    }

    static JsonObject kitState(ServerPlayer player) {
        return WorldState.players().read(player.getUUID());
    }

    static void restore(java.util.UUID owner, JsonObject before) {
        if (before == null) return;
        if (!WorldState.players().edit(owner, root -> {
            for (String key : List.of("kits", KitStore.KEY, KitStore.NEXT_NO, "kitRandom", "kitPlans", io.github.noncontextual.playerecho.kits.KitRandom.CELLS)) {
                if (before.has(key)) root.add(key, before.get(key).deepCopy());
                else root.remove(key);
            }
            return true;
        })) throw new IllegalStateException("could not restore kit fixture");
    }

    private static void isolated(GameTestHelper ctx, String name, java.util.function.Consumer<net.minecraft.server.level.ServerPlayer> scenario) {
        isolated(ctx, name, scenario, player -> {});
    }

    private static void isolated(GameTestHelper ctx, String name, java.util.function.Consumer<net.minecraft.server.level.ServerPlayer> scenario,
                                 java.util.function.Consumer<net.minecraft.server.level.ServerPlayer> verify) {
        var before = new JsonObject[1];
        LeaderPanelGameTests.run(ctx, name, (player, tick) -> {
            Runnable cleanup = () -> {
                MessageLog.stop(); player.closeContainer();
                restore(player.getUUID(), before[0]);
                LeaderNotify.clear();
                CommandGameTests.op(player, false);
            };
            try {
                if (tick < 3) return false;
                if (before[0] == null) { before[0] = kitState(player); scenario.accept(player); }
                if (tick < 8) return false;
                verify.accept(player);
                cleanup.run(); return true;
            } catch (RuntimeException ex) { cleanup.run(); throw ex; }
        });
    }

    private static com.google.gson.JsonObject row(JsonObject root, int no) {
        for (var entry : root.getAsJsonArray("kits")) if (entry.getAsJsonObject().get(KitStore.NO).getAsInt() == no) return entry.getAsJsonObject();
        throw new IllegalStateException("kit number disappeared: " + no);
    }
}
