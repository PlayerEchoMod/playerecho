package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.ui.DevTools;
import io.github.noncontextual.playerecho.ui.KitPanel;
import io.github.noncontextual.playerecho.ui.SpecialItemsCatalog;
import io.github.noncontextual.playerecho.ui.SpecialItemsPanel;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.kits.KitStore;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.access.Perm;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

public class AllSpecialItemsGameTests {
    private static final Set<String> NAMES=Set.of("Gladius Ferreus","How did you die to me","The Flame","🔥","Incendiary","Carbonizer","Inferno","Resolve","Pyromania","Cremator","Treasure","Karma","🐱","Manespear","ManeMask","PearPlate","PearPants","ManeSpeed","Knightfall","Knightfang","PrinceBlade","Alt","Nightrider","Crucible","Gambit","Executioner","Chaos","Incinerator","Eternity","Sword of Spoke","Vengeance");
    private static SpecialItemsPanel open(GameTestHelper ctx,ServerPlayer player) {
        // /pecho 只给管理员（作者 11-06 夜）：以管理员权限执行，看列表的仍是非管理员本人
        player.level().getServer().getCommands().performPrefixedCommand(CommandGameTests.asOp(player).withSuppressedOutput(), "pecho kit");
        ctx.assertTrue(player.containerMenu instanceof KitPanel, "real command opens kit list");
        player.containerMenu.clicked(KitPanel.SPECIAL,0,ClickType.PICKUP,player);
        ctx.assertTrue(player.containerMenu instanceof io.github.noncontextual.playerecho.ui.PanelOptions,"real entry opens the category page");
        player.containerMenu.clicked(io.github.noncontextual.playerecho.ui.PanelClick.cell(0),0,ClickType.PICKUP,player);
        ctx.assertTrue(player.containerMenu instanceof SpecialItemsPanel,"real entry opens full catalog");
        return (SpecialItemsPanel)player.containerMenu;
    }
    private static List<ItemStack> snapshot(Container inventory) {
        var result=new ArrayList<ItemStack>();for(int i=0;i<inventory.getContainerSize();i++)result.add(inventory.getItem(i).copy());return result;
    }
    private static void same(GameTestHelper ctx,Container inventory,List<ItemStack> before,String label) {
        for(int i=0;i<before.size();i++)ctx.assertTrue(ItemStack.matches(before.get(i),inventory.getItem(i)),label+" slot="+i);
    }
    private static String tokenId() {var root=new JsonObject();Tokens.store(root);return root.get("totemId").getAsString();}

    @GameTest(environment="fakesoldiers-gametest:ac_all_special_items",structure="fakesoldiers-gametest:arena",maxTicks=200)
    public void completeResourceCatalogDeduplicatesAndRealPageClicksCopyDefaultComponents(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx,"gt_all_items",(player,tick)->{
            if(tick<3)return false;
            var server=ctx.getLevel().getServer();var root=WorldState.root();
            JsonElement original=root.has(KitStore.KEY)?root.get(KitStore.KEY).deepCopy():null;
            try {
                // A customized user Kit must not become the source of supposedly default special gear.
                var fake=new ArrayList<JsonElement>();for(int i=0;i<Kits.SIZE;i++)fake.add(JsonNull.INSTANCE);
                fake.set(0,ItemStack.CODEC.encodeStart(Kits.ops(server),new ItemStack(Items.WOODEN_HOE)).getOrThrow());
                KitStore.putOverride(root,"person:SpokeIsHere.null_leader",fake);
                JsonElement overrides=root.get(KitStore.KEY).deepCopy();
                var entries=SpecialItemsCatalog.build(server);
                // 功能项 12 个：NULL 的六个 + 两支轨道炮与狼炮（11-24）+ LAW 的信物与沉思号角（design/army_model.md S5.4）+ 下界王国的信物（S6.4；它没有号角）
                // OR1126 H4
                int functional=(int)entries.stream().filter(e->!e.note().contains(" · 来自 ")).count();
                var named=entries.subList(functional,entries.size());
                var names=named.stream().map(e->e.icon().getHoverName().getString()).collect(Collectors.toSet());
                // 11-28 起导入人物时期（kit_eras.json）后具名物品是几百件：这里只钉住手写 kit 的 31 个身份必须在
                var missing=new java.util.TreeSet<>(NAMES);missing.removeAll(names);
                ctx.assertTrue(missing.isEmpty(),"all 31 hand-written named identities (Gladius Ferreus: owner 11-24 22:12Z) must be present, missing="+missing);
                // OR1126 H4
                ctx.assertTrue(functional<=SpecialItemsPanel.PER_PAGE&&named.size()>=NAMES.size(),"all functional items fit page 1 and named templates cover the pinned identities, actual named="+named.size()+" functional="+functional);
                ctx.assertTrue(named.stream().filter(e->e.icon().getHoverName().getString().equals("Treasure")).count()==1
                        &&named.stream().filter(e->e.icon().getHoverName().getString().equals("🔥")).count()>=7,"equal components deduplicate while all seven hand-written distinct flame items remain");
                ctx.assertTrue(named.stream().anyMatch(e->e.icon().getHoverName().getString().equals("Karma")),"default ender-chest-only Karma must be included");
                for(int i=0;i<named.size();i++)for(int j=0;j<i;j++)ctx.assertTrue(!ItemStack.isSameItemSameComponents(named.get(i).icon(),named.get(j).icon()),"no duplicate default components");
                // 特殊物品只有管理员能领（作者 11-06 夜）
                SpecialItemsGameTests.asOperator(ctx,player,()->{
                var panel=open(ctx,player);String id=tokenId();
                ctx.assertTrue(panel.pages()==(entries.size()+SpecialItemsPanel.PER_PAGE-1)/SpecialItemsPanel.PER_PAGE&&PanelFixtures.count(panel)==entries.size(),"actual menu pages hold all "+entries.size()+" entries (6 rows, 11-05): pages="+panel.pages()+" count="+PanelFixtures.count(panel));
                for(int index=functional;index<entries.size();index++) {
                    int page=index/SpecialItemsPanel.PER_PAGE;
                    while(panel.page()<page)panel.clicked(SpecialItemsPanel.NEXT,0,ClickType.PICKUP,player);
                    int slot=io.github.noncontextual.playerecho.ui.PanelClick.cell(index%SpecialItemsPanel.PER_PAGE);
                    var expected=entries.get(index).icon().copy();
                    int at=SpecialItemsGameTests.target(player);
                    panel.clicked(slot,0,index%2==0?ClickType.QUICK_MOVE:ClickType.PICKUP,player);
                    var received=player.getInventory().getItem(at);
                    ctx.assertTrue(ItemStack.matches(received,entries.get(index).icon())&&received.getCount()==1,"page click copies all original name/style/enchantment/trim/components index="+index+" name="+entries.get(index).icon().getHoverName().getString());
                    ctx.assertTrue(player.containerMenu==panel&&panel.getCarried().isEmpty(),"repeat claims stay on same page and never take preview icons");
                    received.setDamageValue(Math.min(received.getMaxDamage(),1));
                    ctx.assertTrue(ItemStack.matches(entries.get(index).icon(),expected),"issued stack mutation cannot alter independent defaults");
                    player.getInventory().setItem(at,ItemStack.EMPTY);
                }
                for(int back=panel.page();back>0;back--)panel.clicked(SpecialItemsPanel.PREV,0,ClickType.PICKUP,player);
                ctx.assertTrue(panel.page()==0,"one PREV per page returns to page 0, actual "+panel.page());
                panel.clicked(SpecialItemsPanel.PREV,0,ClickType.PICKUP,player);
                ctx.assertTrue(panel.page()==panel.pages()-1,"PREV wraps to last page");
                panel.clicked(SpecialItemsPanel.NEXT,0,ClickType.PICKUP,player);
                ctx.assertTrue(panel.page()==0,"NEXT wraps to first page");
                ctx.assertTrue(tokenId().equals(id),"page navigation/catalog/render leave NULL identity untouched: "+id+" -> "+tokenId());
                ctx.assertTrue(root.get(KitStore.KEY).equals(overrides),"page navigation/catalog/render leave custom Kit untouched");
                panel.clicked(SpecialItemsPanel.BACK,0,ClickType.PICKUP,player);
                ctx.assertTrue(player.containerMenu instanceof io.github.noncontextual.playerecho.ui.PanelOptions,"return leads to the category page");
                });
                SoldierGameTests.log("AC-ALL-SPECIAL "+named.size()+" distinct named component templates +"+functional+" functional ="+entries.size()+"; every page real PICKUP/QUICK_MOVE preserves all default components including Karma; user overrides untouched");
                return true;
            }finally {if(original==null)root.remove(KitStore.KEY);else root.add(KitStore.KEY,original);WorldState.save();}
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_all_special_items_dev",structure="fakesoldiers-gametest:arena",maxTicks=180)
    public void newDevFactoryHonorsHiddenTextAndNonOperatorGateAndFullMenuRefusesAllItems(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx,"gt_all_items_dev",(player,tick)->{
            if(tick<3)return false;
            boolean shown=DevTools.itemDescriptions;
            try {
                DevTools.itemDescriptions=false;
                // 非 op 只能看：没有领取提示，点了不发东西也不提示（作者 11-06 夜）；领取本身用 op 做
                var view=SpecialItemsGameTests.afterDeop(ctx,player);
                ctx.assertTrue(!SpecialItemsGameTests.loreHas(view.getSlot(SpecialSlots.dev()).getItem(),"领取 1 个"),"non-op viewer sees the Dev entry without a claim hint");
                var viewed=snapshot(player.getInventory());var pending=List.copyOf(LeaderNotify.pending(player));
                view.clicked(SpecialSlots.dev(),0,ClickType.PICKUP,player);
                view.clicked(SpecialSlots.dev(),0,ClickType.QUICK_MOVE,player);
                same(ctx,player.getInventory(),viewed,"non-op click issues no Dev tool");
                ctx.assertTrue(LeaderNotify.pending(player).equals(pending)&&player.containerMenu==view&&view.getCarried().isEmpty(),"non-op click is silent and keeps the panel");
                int at=SpecialItemsGameTests.target(player);
                SpecialItemsGameTests.asOperator(ctx,player,()->view.clicked(SpecialSlots.dev(),0,ClickType.PICKUP,player));
                var tool=player.getInventory().getItem(at);
                ctx.assertTrue(DevTools.isTool(tool)&&tool.getCount()==1&&LoreAsserts.raw(tool)==null,"single marked Dev tool respects hidden mod description");
                player.getInventory().setItem(at,ItemStack.EMPTY);player.getInventory().setItem(1,tool);
                ctx.assertTrue(tool.getHoverName().getString().equals(DevTools.TOOL_NAME)&&tool.hasFoil(),"existing tool identity/name/vanilla properties retained");
                player.closeContainer();player.getInventory().setSelectedSlot(1);var screen=player.containerMenu;
                DevTools.onUseItem(player,player.level(),InteractionHand.MAIN_HAND);
                ctx.assertTrue(player.containerMenu==screen,"a claimed Dev tool cannot bypass its existing non-op use gate");
                player.getInventory().setSelectedSlot(0);
                SpecialItemsGameTests.asOperator(ctx,player,()->{
                for(int i=2;i<36;i++)player.getInventory().setItem(i,new ItemStack(Items.DIRT,64));
                // 作者 11-16：背包满了而副手空着时放副手——「全满」要连副手一起塞上
                player.getInventory().setItem(40,new ItemStack(Items.DIRT,64));
                var before=snapshot(player.getInventory());var ender=snapshot(player.getEnderChestInventory());String id=tokenId();
                var panel=open(ctx,player);
                for(int page=0;page<panel.pages();page++) {
                    for(int slot=0;slot<io.github.noncontextual.playerecho.ui.PanelClick.LIST;slot++) {
                        panel.clicked(slot,0,ClickType.PICKUP,player);
                        panel.clicked(slot,0,ClickType.QUICK_MOVE,player);
                        panel.clicked(slot,1,ClickType.PICKUP,player);
                        for(var action:new ClickType[]{ClickType.SWAP,ClickType.THROW,ClickType.QUICK_CRAFT,ClickType.CLONE,ClickType.PICKUP_ALL})panel.clicked(slot,0,action,player);
                    }
                    panel.clicked(SpecialItemsPanel.NEXT,0,ClickType.PICKUP,player);
                }
                // OR1126 H5
                for(int i=1;i<before.size();i++)ctx.assertTrue(ItemStack.matches(before.get(i),player.getInventory().getItem(i)),"full bag/rejected operation preserves inventory slot="+i);
                same(ctx,player.getEnderChestInventory(),ender,"full bag preserves ender");
                ctx.assertTrue(ArmyFixtures.isValid(player.getInventory().getItem(0))&&panel.getCarried().isEmpty(),"the held NULL token stays a valid one and no preview is transferred on forbidden operations: "+player.getInventory().getItem(0));
                var after=snapshot(player.getInventory());
                player.closeContainer();same(ctx,player.getInventory(),after,"close leaks no catalog preview");
                // 副手空出来：背包仍满，领一件（第一页第一格）落进副手
                player.getInventory().setItem(40,ItemStack.EMPTY);
                var again=open(ctx,player);
                again.clicked(SpecialItemsPanel.TOTEM,0,ClickType.PICKUP,player);
                ctx.assertTrue(ArmyFixtures.isValid(player.getMainHandItem()),"the new token replaces the void one in the main hand");
                player.closeContainer();
                });
                return true;
            }finally {DevTools.itemDescriptions=shown;}
        });
    }
}
