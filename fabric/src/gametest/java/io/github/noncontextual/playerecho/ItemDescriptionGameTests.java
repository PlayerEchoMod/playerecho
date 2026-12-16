package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.ui.DevTools;
import io.github.noncontextual.playerecho.ui.SpecialItemText;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.army.HornControl;
import io.github.noncontextual.playerecho.deploy.PearlRodStorage;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.SpokeSupplies;
import io.github.noncontextual.playerecho.world.SupplyMarks;
import io.github.noncontextual.playerecho.world.ConfigurationScope;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.component.ItemLore;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class ItemDescriptionGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_item_descriptions",structure="fakesoldiers-gametest:arena",maxTicks=250)
    public void actualDevTogglePersistsAndRollsBackWithoutChangingSpecialItemIdentity(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx,"gt_item_lore",(player,tick)->{
            if(tick<3)return false;
            var server=ctx.getLevel().getServer();var entry=new NameAndId(player.getGameProfile());
            server.getPlayerList().op(entry,java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.OWNER),java.util.Optional.empty());
            try {
                ctx.assertTrue(DevTools.itemDescriptions,"missing setting defaults to showing descriptions");
                var supplies=defaults();var custom=new ItemLore(List.of(Component.literal("user lore sentinel")));
                player.getInventory().setItem(12,supplies.get(29).copy());player.getInventory().setItem(13,supplies.get(30).copy());player.getInventory().setItem(14,supplies.get(31).copy());
                var ordinary=new ItemStack(Items.FISHING_ROD);ordinary.set(DataComponents.LORE,custom);player.getInventory().setItem(15,ordinary.copy());
                var annotated=supplies.get(29).copy();var notes=new ArrayList<>(LoreAsserts.raw(annotated).lines());notes.addAll(custom.lines());annotated.set(DataComponents.LORE,new ItemLore(notes));player.getInventory().setItem(16,annotated);
                var children=new ArrayList<ItemStack>();children.add(player.getMainHandItem().copy());children.add(supplies.get(29).copy());children.add(supplies.get(30).copy());children.add(supplies.get(31).copy());children.add(new ItemStack(Items.DIAMOND,9));
                for(var child:children)legacy(child);
                var oldTotem=player.getMainHandItem().copy();legacy(oldTotem);
                oldTotem.set(DataComponents.LORE,new ItemLore(List.of(Component.literal("主手右键打开打击面板"))));
                player.getInventory().setItem(18,oldTotem.copy());
                children.set(0,oldTotem.copy());
                var userTotem=oldTotem.copy();userTotem.set(DataComponents.LORE,custom);player.getInventory().setItem(19,userTotem.copy());
                var mixedTotem=oldTotem.copy();var mixedLore=new ItemLore(List.of(Component.literal("主手右键打开打击面板"),Component.literal("user totem sentinel")));
                mixedTotem.set(DataComponents.LORE,mixedLore);player.getInventory().setItem(20,mixedTotem.copy());
                var ordinaryTotem=new ItemStack(Items.TOTEM_OF_UNDYING);ordinaryTotem.set(DataComponents.LORE,LoreAsserts.raw(oldTotem));
                player.getInventory().setItem(21,ordinaryTotem.copy());
                children.get(3).set(DataComponents.LORE,new ItemLore(List.of(gray("放出后可离水生存"),gray("仍会受伤，可被击杀"))));
                var box=new ItemStack(Items.BLUE_SHULKER_BOX);box.set(DataComponents.CUSTOM_NAME,Component.literal("box sentinel"));
                var marker=new net.minecraft.nbt.CompoundTag();marker.putString("fixture","keep outer data");box.set(DataComponents.CUSTOM_DATA,CustomData.of(marker));
                box.set(DataComponents.CONTAINER,ItemContainerContents.fromItems(children));var ops=Kits.ops(server);
                box=ItemStack.CODEC.parse(ops,ItemStack.CODEC.encodeStart(ops,box).getOrThrow()).getOrThrow();
                // Compare preservation against the decoded stack actually installed in storage, not the pre-codec factory objects.
                var persistedChildren=SupplyMarks.boxContentsCopy(box);
                var sourceInstrument=children.get(2).get(DataComponents.INSTRUMENT);
                var persistedInstrument=persistedChildren.get(2).get(DataComponents.INSTRUMENT);
                ctx.assertTrue(sourceInstrument.instrument().key().orElseThrow().equals(net.minecraft.world.item.Instruments.DREAM_GOAT_HORN)
                        &&persistedInstrument.instrument().key().orElseThrow().equals(net.minecraft.world.item.Instruments.DREAM_GOAT_HORN),"native codec retains the DREAM instrument key across lazy-key/registry-entry representations");
                SoldierGameTests.log("AC-ITEM-LORE native codec instrument before=%s after=%s",sourceInstrument,persistedInstrument);
                player.getInventory().setItem(17,box.copy());player.getEnderChestInventory().setItem(2,box.copy());
                // panel_rules 守则 2：开关格右键 = 切到另一个值（原来右键无反应），这里只走左键这一路，不再验「右键不动」
                StrikePanel.openDev(player);
                var before=snapshot(player);var oldSettings=WorldState.root().get("devSettings");oldSettings=oldSettings==null?null:oldSettings.deepCopy();
                LeaderPanelGameTests.rejectWorldWrites(ctx,()->tap(player,0));
                ctx.assertTrue(DevTools.itemDescriptions&&same(player,before),"failed hide must retain the flag and every displayed item component");
                ctx.assertTrue(java.util.Objects.equals(oldSettings,WorldState.root().get("devSettings")),"failed hide restores the persisted settings object");
                tap(player,0);ctx.assertTrue(!DevTools.itemDescriptions&&!WorldState.root().getAsJsonObject("devSettings").get("itemDescriptions").getAsBoolean(),"real Dev left click persists hidden state");
                var persisted=new com.google.gson.Gson().fromJson(java.nio.file.Files.readString(server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve(WorldState.FILE)),JsonObject.class);
                ctx.assertTrue(!persisted.getAsJsonObject("devSettings").get("itemDescriptions").getAsBoolean(),"hidden preference must reach the native world file");
                // 作者 11-17「我看二元开关不应该设置成两个呀」：开关一律「开 / 关」+ 开着发光（panel_rules 守则 14），原来写「显示 / 隐藏」
                var button=player.containerMenu.getSlot(PanelFixtures.slot(StrikePanel.View.DEV,StrikePanel.Control.ITEM_DESCRIPTIONS)).getItem();
                ctx.assertTrue(button.getHoverName().getString().equals("道具说明")&&"关".equals(LoreAsserts.current(button))&&!button.hasFoil()&&LoreAsserts.left(button)!=null&&LoreAsserts.left(button).contains("切换"),"panel title/hint remain usable while item descriptions are hidden: "+LoreAsserts.dump(button));
                for(int slot:new int[]{0,12,13,14,18})ctx.assertTrue(LoreAsserts.raw(player.getInventory().getItem(slot))==null,"old marked loose item should lose only our explanation");
                ctx.assertTrue(LoreAsserts.raw(player.getInventory().getItem(16)).equals(custom)&&ItemStack.matches(player.getInventory().getItem(15),ordinary),"unowned custom lore on marked and ordinary rods survives");
                ctx.assertTrue(ArmyFixtures.isValid(player.getMainHandItem())&&player.getMainHandItem().hasFoil(),"NULL identity and real curse remain effective");
                ctx.assertTrue(ItemStack.matches(withoutText(player.getInventory().getItem(18)),withoutText(oldTotem)),"exact oldest NULL lore removal preserves ID/name/curse and all non-lore components");
                ctx.assertTrue(LoreAsserts.raw(player.getInventory().getItem(19)).equals(custom)
                        &&LoreAsserts.raw(player.getInventory().getItem(20)).equals(mixedLore)
                        &&ItemStack.matches(player.getInventory().getItem(21),ordinaryTotem),"unknown, mixed no-provenance and unmarked vanilla totem lore must remain untouched");
                for(var actual:new ItemStack[]{player.getInventory().getItem(17),player.getEnderChestInventory().getItem(2)}) {
                    var outer=actual.copy();outer.remove(DataComponents.CONTAINER);var expectedOuter=box.copy();expectedOuter.remove(DataComponents.CONTAINER);
                    ctx.assertTrue(ItemStack.matches(outer,expectedOuter),"box outer name/data/count remain identical");
                    var items=SupplyMarks.boxContentsCopy(actual);
                    for(int i=0;i<4;i++)ctx.assertTrue(LoreAsserts.raw(items.get(i))==null&&ItemStack.matches(withoutText(items.get(i)),withoutText(persistedChildren.get(i))),"old boxed special item keeps all non-description components: "+i);
                    ctx.assertTrue(java.util.Objects.equals(items.get(2).get(DataComponents.INSTRUMENT),persistedInstrument),"hiding descriptions must preserve the exact stored instrument component");
                    ctx.assertTrue(ItemStack.matches(items.get(4),persistedChildren.get(4)),"ordinary boxed item stays identical");
                }
                for(var item:defaults()) {
                    if(SpecialItemText.marked(item))ctx.assertTrue(LoreAsserts.raw(item)==null,"new special supplies obey hidden state");
                    if(SupplyMarks.box(item))for(var child:SupplyMarks.boxContentsCopy(item))if(SpecialItemText.marked(child))ctx.assertTrue(LoreAsserts.raw(child)==null,"new boxed reserve rods obey hidden state");
                }
                var rebound=supplies.get(29).copy();SpecialItemText.boundRod(rebound,3);ctx.assertTrue(LoreAsserts.raw(rebound)==null,"binding text cannot reinsert explanations while hidden");
                var fish=SpokeSupplies.fish();SpecialItemText.fish(fish);ctx.assertTrue(LoreAsserts.raw(fish)==null,"bucket text refresh cannot reinsert explanations while hidden");
                var hidden=snapshot(player);HornControl.refresh(player);ctx.assertTrue(same(player,hidden),"repeated hidden refresh is component-idempotent");
                LeaderPanelGameTests.rejectWorldWrites(ctx,()->tap(player,0));ctx.assertTrue(!DevTools.itemDescriptions&&same(player,hidden),"failed show must not alter hidden items");
                tap(player,0);ctx.assertTrue(DevTools.itemDescriptions&&LoreAsserts.raw(player.getMainHandItem())!=null,"show restores current descriptions");
                ctx.assertTrue(LoreAsserts.raw(player.getInventory().getItem(16)).lines().containsAll(custom.lines()),"restoring our descriptions preserves the user's additional text");
                var shown=snapshot(player);HornControl.refresh(player);ctx.assertTrue(same(player,shown),"repeated shown refresh does not duplicate descriptions or rewrite containers");
                return true;
            } catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
            // 中途失败会停在隐藏态且已写盘，后续测试的新物品就不写说明：恢复显示并写回（R6-1，同 SpecialItemsGameTests 的 finally）
            finally {server.getPlayerList().deop(entry);if(!DevTools.itemDescriptions){DevTools.itemDescriptions=true;WorldState.save();}}
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_item_descriptions",structure="fakesoldiers-gametest:arena_open",maxTicks=40)
    public void descriptionPreferenceUsesExistingSharedProjectionWithTemporaryFiles(GameTestHelper ctx) {
        java.nio.file.Path dir=null;
        try {
            dir=java.nio.file.Files.createTempDirectory("pe-item-lore-");var profile=dir.resolve("profile.json");var worldFile=dir.resolve("world-a.json");
            var world=new JsonObject();var dev=new JsonObject();dev.addProperty("itemDescriptions",true);dev.addProperty("unknownSentinel","retain");world.add("devSettings",dev);
            var scope=new ConfigurationScope(profile,world);ctx.assertTrue(!scope.shared(),"new temporary profile defaults to isolated");
            var shared=scope.toggle(world,worldFile);shared.getAsJsonObject("devSettings").addProperty("itemDescriptions",false);scope.persist(shared,worldFile);
            var other=world.deepCopy();new ConfigurationScope(profile,other);
            ctx.assertTrue(!other.getAsJsonObject("devSettings").get("itemDescriptions").getAsBoolean(),"another world loads the shared hidden setting");
            var isolated=scope.toggle(shared,worldFile);
            ctx.assertTrue(isolated.getAsJsonObject("devSettings").get("itemDescriptions").getAsBoolean()&&isolated.getAsJsonObject("devSettings").get("unknownSentinel").getAsString().equals("retain"),"isolation restores the original local description preference and unrelated settings");
            ctx.succeed();
        } catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
        finally {if(dir!=null)try {java.nio.file.Files.deleteIfExists(dir.resolve("profile.json"));java.nio.file.Files.deleteIfExists(dir.resolve("world-a.json"));java.nio.file.Files.deleteIfExists(dir);}catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}}
    }
    private static ArrayList<ItemStack> defaults(){var items=new ArrayList<ItemStack>(Collections.nCopies(54,ItemStack.EMPTY));GtGear.inventory(items);return items;}
    private static Component gray(String line){return Component.literal(line).withStyle(style->style.withItalic(false).withColor(ChatFormatting.GRAY));}
    private static void legacy(ItemStack stack){var data=stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();data.remove("playerecho_item_lore");if(data.isEmpty())stack.remove(DataComponents.CUSTOM_DATA);else stack.set(DataComponents.CUSTOM_DATA,CustomData.of(data));}
    private static ItemStack withoutText(ItemStack stack){var copy=stack.copy();copy.remove(DataComponents.LORE);legacy(copy);return copy;}
    private static void tap(ServerPlayer player,int button){player.containerMenu.clicked(PanelFixtures.slot(StrikePanel.View.DEV,StrikePanel.Control.ITEM_DESCRIPTIONS),button,ClickType.PICKUP,player);}
    private static List<ItemStack> snapshot(ServerPlayer player){var items=new ArrayList<ItemStack>();for(boolean ender:new boolean[]{false,true}){var inv=PearlRodStorage.inventory(player,ender);for(int i=0;i<inv.getContainerSize();i++)items.add(inv.getItem(i).copy());}return items;}
    private static boolean same(ServerPlayer player,List<ItemStack> expected){var actual=snapshot(player);for(int i=0;i<actual.size();i++)if(!ItemStack.matches(actual.get(i),expected.get(i)))return false;return true;}
}
