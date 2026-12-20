package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.deploy.DeploymentFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.ui.LeaderChoices;
import io.github.noncontextual.playerecho.ui.PearlRodPanel;
import io.github.noncontextual.playerecho.ui.SquadPanel;
import io.github.noncontextual.playerecho.army.GenerationDraft;
import io.github.noncontextual.playerecho.army.HornControl;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.deploy.DeploymentClaims;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.SpokeSupplies;
import io.github.noncontextual.playerecho.world.DeploymentRod;
import io.github.noncontextual.playerecho.world.SupplyMarks;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import java.util.ArrayList;
import java.util.Collections;

public class OrbitalAppearanceGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_orbital_appearance",structure="fakesoldiers-gametest:arena",maxTicks=600)
    public void newReboundAndPersistedOrbitalKeepOnlyLoreStateWithAtomicRollback(GameTestHelper ctx) {
        boolean[] staged={false};
        LeaderPanelGameTests.run(ctx,"gt_orbital_style",(player,tick)->{
            var server=ctx.getLevel().getServer();
            if(!staged[0]) {
                if(tick<3)return false;
                NullStrike.settings(player).setCount(TroopFixture.SOLDIER.bot, 1);
                ctx.assertTrue(GenerationDraft.stage(player).startsWith("已生成 1 名"),"binding fixture needs one real staged soldier");
                staged[0]=true;return false;
            }
            if(NullArmy.units().values().stream().noneMatch(unit->player.getUUID().equals(unit.owner)))return false;
            var unbreaking=server.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.UNBREAKING);
            var defaults=new ArrayList<ItemStack>(Collections.nCopies(54,ItemStack.EMPTY));GtGear.inventory(defaults);
            for(var item:defaults) {
                if(DeploymentRod.marked(item))clean(ctx,item,"new default");
                if(SupplyMarks.box(item))for(var child:SupplyMarks.boxContentsCopy(item))if(DeploymentRod.marked(child))clean(ctx,child,"boxed new default");
            }
            var ordinary=new ItemStack(Items.FISHING_ROD);ordinary.setDamageValue(7);ordinary.enchant(unbreaking,3);
            ordinary.set(DataComponents.CUSTOM_NAME,Component.literal("ordinary enchanted rod"));
            var data=new net.minecraft.nbt.CompoundTag();data.putString("fixture-sentinel","retain-me");
            ordinary.set(DataComponents.CUSTOM_DATA,CustomData.of(data));
            player.getInventory().setItem(12,ordinary.copy());
            HornControl.refresh(player);
            ctx.assertTrue(ItemStack.matches(player.getInventory().getItem(12),ordinary),"unconverted ordinary enchanted rod must remain identical");
            select(ctx,player,12);
            var before=records();
            LeaderPanelGameTests.rejectWorldWrites(ctx,()->confirm(player));
            ctx.assertTrue(ItemStack.matches(player.getInventory().getItem(12),ordinary)&&records().equals(before),"failed first binding must restore all original item components and records");
            confirm(player);
            var bound=player.getInventory().getItem(12);clean(ctx,bound,"first binding");
            String firstId=DeploymentRod.binding(bound);
            ctx.assertTrue(!firstId.isEmpty()&&bound.getDamageValue()==60&&bound.getMaxDamage()==64,"conversion retains the one-use 4/64 contract");
            ctx.assertTrue(bound.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag().getStringOr("fixture-sentinel","").equals("retain-me"),"conversion must preserve unrelated rod custom data");
            var first=bound.copy();select(ctx,player,12);var beforeRebind=records();
            LeaderPanelGameTests.rejectWorldWrites(ctx,()->confirm(player));
            ctx.assertTrue(ItemStack.matches(player.getInventory().getItem(12),first)&&records().equals(beforeRebind),"failed rebinding restores previous binding ID, clean presentation and original record");
            confirm(player);bound=player.getInventory().getItem(12);clean(ctx,bound,"successful rebinding");
            ctx.assertTrue(!DeploymentRod.binding(bound).equals(firstId),"rebinding must still replace the reservation identity normally");
            // Round-trip dirty legacy components before refresh, as a pre-update player/container save would contain them.
            var legacy=bound.copy();legacy.setDamageValue(57);legacy.enchant(unbreaking,3);legacy.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE,true);
            legacy=roundTrip(ctx,legacy);var expected=legacy.copy();expected.remove(DataComponents.ENCHANTMENTS);expected.remove(DataComponents.ENCHANTMENT_GLINT_OVERRIDE);
            var box=new ItemStack(Items.BLUE_SHULKER_BOX);box.set(DataComponents.CUSTOM_NAME,Component.literal("container sentinel"));
            box.set(DataComponents.CUSTOM_DATA,ordinary.get(DataComponents.CUSTOM_DATA));
            var contents=new ArrayList<ItemStack>(Collections.nCopies(27,ItemStack.EMPTY));contents.set(0,new ItemStack(Items.DIAMOND,9));contents.set(6,legacy.copy());contents.set(26,new ItemStack(Items.STONE,64));
            box.set(DataComponents.CONTAINER,ItemContainerContents.fromItems(contents));box=roundTrip(ctx,box);
            var outer=box.copy();outer.remove(DataComponents.CONTAINER);
            player.getInventory().setItem(13,legacy.copy());player.getEnderChestInventory().setItem(2,legacy.copy());
            player.getInventory().setItem(14,box.copy());player.getEnderChestInventory().setItem(3,box.copy());
            player.getInventory().setItem(15,ordinary.copy());var token=player.getMainHandItem().copy();
            var horn=defaults.get(30).copy();player.getInventory().setItem(16,horn.copy());
            var durableRecords=records();
            HornControl.refresh(player);
            ctx.assertTrue(records().equals(durableRecords),"legacy appearance refresh must not migrate or rewrite deployment tasks");
            ctx.assertTrue(ItemStack.matches(player.getInventory().getItem(13),expected)&&ItemStack.matches(player.getEnderChestInventory().getItem(2),expected),"legacy loose rods must retain ID/data/lore and existing 7/64 durability");
            for(var actual:new ItemStack[]{player.getInventory().getItem(14),player.getEnderChestInventory().getItem(3)}) {
                var root=actual.copy();root.remove(DataComponents.CONTAINER);var items=SupplyMarks.boxContentsCopy(actual);
                ctx.assertTrue(ItemStack.matches(root,outer)&&ItemStack.matches(items.get(6),expected)&&ItemStack.matches(items.get(0),contents.get(0))&&ItemStack.matches(items.get(26),contents.get(26)),"boxed migration retains outer components, exact child slot and all sibling items");
                ctx.assertTrue(ItemStack.matches(roundTrip(ctx,actual),actual),"normalized boxed components remain codec-persistent");
            }
            ctx.assertTrue(ItemStack.matches(player.getInventory().getItem(15),ordinary)&&ItemStack.matches(player.getMainHandItem(),token),"ordinary fishing enchantments and real NULL totem curse must remain untouched");
            ctx.assertTrue(!DeploymentFixtures.refreshOrbital(player.getInventory().getItem(14)),"already clean boxes must require no component rewrite");
            ctx.assertTrue(java.util.Objects.equals(player.getInventory().getItem(16).get(DataComponents.ENCHANTMENTS),horn.get(DataComponents.ENCHANTMENTS)),"horn enchantment components must remain unchanged");
            return true;
        });
    }
    private static JsonObject records() {
        var value=WorldState.root().get(DeploymentClaims.PEARL_KEY);
        return value instanceof JsonObject object?object.deepCopy():new JsonObject();
    }
    private static ItemStack roundTrip(GameTestHelper ctx,ItemStack stack) {
        var ops=Kits.ops(ctx.getLevel().getServer());
        return ItemStack.CODEC.parse(ops,ItemStack.CODEC.encodeStart(ops,stack).getOrThrow()).getOrThrow();
    }
    private static void select(GameTestHelper ctx,ServerPlayer player,int slot) {
        PearlRodPanel.openRods(player);String location="物品栏第"+(slot+1)+"格"; // 守则 16
        for(int page=0;page<4;page++) {
            var menu=(LeaderChoices)player.containerMenu;
            for(int cell=0;cell<45;cell++) {
                var item=menu.getSlot(cell).getItem();var lore=LoreAsserts.raw(item);
                if(item.is(Items.FISHING_ROD)&&lore!=null&&location.equals(LoreAsserts.kv(item,"位置"))) {
                    ctx.assertTrue(!item.hasFoil()||DeploymentRod.binding(player.getInventory().getItem(slot)).isEmpty(),"bound Orbital choice must not manufacture a selection glint");
                    menu.clicked(cell,0,ClickType.PICKUP,player);
                    var pick=(SquadPanel)player.containerMenu;
                    // 选编队页预选上次确认的选择（panel_rules.md §5）：先全不选再选士兵池，不然第二次点是取消
                    pick.clicked(SquadPanel.CLEAR,0,ClickType.PICKUP,player);
                    pick.clicked(PanelFixtures.squadCellIndex(pick, Squad.POOL_SOLDIER),0,ClickType.PICKUP,player);return;
                }
            }
            int previous=menu.page();menu.clicked(50,0,ClickType.PICKUP,player);if(menu.page()==previous)break; // 守则 7：下一页在最后一行中间（50）
        }
        ctx.assertTrue(false,"missing exact inventory rod choice: "+location);
    }
    private static void confirm(ServerPlayer player) {player.containerMenu.clicked(SquadPanel.CONFIRM,0,ClickType.PICKUP,player);}
    private static void clean(GameTestHelper ctx,ItemStack rod,String label) {
        ctx.assertTrue(!rod.hasFoil()&&!rod.has(DataComponents.ENCHANTMENT_GLINT_OVERRIDE)&&rod.getOrDefault(DataComponents.ENCHANTMENTS,ItemEnchantments.EMPTY).isEmpty(),label+": no real enchantments or override glint");
        ctx.assertTrue(rod.getHoverName().getString().equals(SpokeSupplies.ORBITAL_NAME)&&rod.getHoverName().getStyle().applyTo(net.minecraft.network.chat.Style.EMPTY.withItalic(true)).isItalic(),label+": exact italic story name");
    }
}
