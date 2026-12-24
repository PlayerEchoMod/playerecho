package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.TokenBanners;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.ui.DevTools;
import io.github.noncontextual.playerecho.ui.LeaderChoices;
import io.github.noncontextual.playerecho.ui.PanelClick;
import io.github.noncontextual.playerecho.ui.TokenBannerPage;
import io.github.noncontextual.playerecho.ui.KitPanel;
import io.github.noncontextual.playerecho.ui.PearlRodPanel;
import io.github.noncontextual.playerecho.ui.SpecialItemsPanel;
import io.github.noncontextual.playerecho.ui.SquadPanel;
import io.github.noncontextual.playerecho.army.GenerationDraft;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.DeploymentClaims;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.kits.KitStore;
import io.github.noncontextual.playerecho.kits.SpokeSupplies;
import io.github.noncontextual.playerecho.world.DeploymentRod;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.access.Perm;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Style;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.animal.fish.Salmon;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Instruments;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public class SpecialItemsGameTests {
    private static SpecialItemsPanel open(GameTestHelper ctx, ServerPlayer player, boolean shift) {
        // /pecho 只给管理员（作者 11-06 夜）：以管理员权限执行，看列表的是玩家本人（是否 op 由各测试自己定）
        player.level().getServer().getCommands().performPrefixedCommand(CommandGameTests.asOp(player).withSuppressedOutput(), "pecho kit");
        ctx.assertTrue(player.containerMenu instanceof KitPanel, "real command opens kit list");
        player.containerMenu.clicked(KitPanel.SPECIAL, 0, shift ? ClickType.QUICK_MOVE : ClickType.PICKUP, player);
        player.containerMenu.clicked(PanelClick.cell(0), 0, ClickType.PICKUP, player);
        ctx.assertTrue(player.containerMenu instanceof SpecialItemsPanel, "kit entry opens the special item panel");
        return (SpecialItemsPanel) player.containerMenu;
    }

    /** 领 NULL 信物没有可调参数（R4′，作者 11-08）：点了直接领，留在特殊物品页；返回领到的那一格 */
    private static ItemStack claimToken(GameTestHelper ctx, ServerPlayer player, SpecialItemsPanel panel) {
        int empty=target(player);
        int before=occupied(player);
        panel.clicked(SpecialItemsPanel.TOTEM,0,ClickType.PICKUP,player);
        ctx.assertTrue(player.containerMenu==panel&&occupied(player)==before+1,"a click issues exactly one token and stays on the special items page");
        ctx.assertTrue(!player.getInventory().getItem(empty).is(Items.TOTEM_OF_UNDYING)||Tokens.opensPanel(player.getMainHandItem(),false),"the claimed token is in the main hand, so right click opens its panel");
        return player.getInventory().getItem(empty);
    }

    /** 特殊物品只有管理员能领（作者 11-06 夜）：领取类夹具在 body 期间是 op，结束（含失败）撤销 */
    static void asOperator(GameTestHelper ctx, ServerPlayer player, Runnable body) {
        var players=player.level().getServer().getPlayerList();
        var entry=new NameAndId(player.getGameProfile());
        players.op(entry,Optional.of(LevelBasedPermissionSet.OWNER),Optional.empty());
        try {
            ctx.assertTrue(Perm.op(player),"fixture: player is an operator after addToOperators");
            body.run();
        } finally {players.deop(entry);}
    }
    static SpecialItemsPanel afterDeop(GameTestHelper ctx, ServerPlayer player) {
        asOperator(ctx,player,()->open(ctx,player,false));
        ctx.assertTrue(!Perm.op(player),"operator access revoked with the menu still open");
        var panel=(SpecialItemsPanel)player.containerMenu;
        panel.refresh();
        return panel;
    }
    static boolean loreHas(ItemStack stack, String text) {
        var lore=LoreAsserts.raw(stack);
        return lore!=null&&lore.lines().stream().anyMatch(t->t.getString().contains(text));
    }
    private static List<ItemStack> snapshot(Container inventory) {
        List<ItemStack> copy = new ArrayList<>();
        for (int i=0;i<inventory.getContainerSize();i++) copy.add(inventory.getItem(i).copy());
        return copy;
    }
    private static void unchanged(GameTestHelper ctx, Container inventory, List<ItemStack> before, boolean occupiedOnly, String label) {
        for (int i=0;i<before.size();i++) if (!occupiedOnly || !before.get(i).isEmpty())
            ctx.assertTrue(ItemStack.matches(before.get(i), inventory.getItem(i)), label+" slot="+i);
    }
    private static JsonElement saved(String key) {
        JsonElement value=WorldState.root().get(key);
        return value==null?JsonNull.INSTANCE:value.deepCopy();
    }
    private static String tokenId() {
        JsonObject root=new JsonObject();Tokens.store(root);
        return root.has("totemId")?root.get("totemId").getAsString():"";
    }
    private static int occupied(ServerPlayer player) {
        int count=player.getOffhandItem().isEmpty()?0:1;for(int i=0;i<36;i++)if(!player.getInventory().getItem(i).isEmpty())count++;
        return count;
    }
    /** OR1126 H5 */
    static int target(ServerPlayer player) {
        if(player.getMainHandItem().isEmpty()||player.getInventory().getFreeSlot()>=0)return player.getInventory().getSelectedSlot();
        if(player.getOffhandItem().isEmpty())return 40;
        for(int i=0;i<36;i++)if(player.getInventory().getItem(i).isEmpty())return i;
        return -1;
    }
    private static ItemStack claim(GameTestHelper ctx, ServerPlayer player, SpecialItemsPanel panel, int slot, boolean shift) {
        int empty=target(player);
        int before=occupied(player);
        panel.clicked(slot,0,shift?ClickType.QUICK_MOVE:ClickType.PICKUP,player);
        ctx.assertTrue(player.containerMenu==panel && occupied(player)==before+1, "one click issues exactly one stack without closing the panel");
        ItemStack item=player.getInventory().getItem(empty);
        ctx.assertTrue(item.getCount()==1 && panel.getCarried().isEmpty(), "issued count is one and no display icon enters cursor");
        return item;
    }
    private static void item(GameTestHelper ctx, ItemStack stack, int slot) {
        if(slot==SpecialSlots.orbital()) {
            ctx.assertTrue(stack.is(Items.FISHING_ROD)&&DeploymentRod.marked(stack)&&DeploymentRod.binding(stack).isEmpty(), "new unbound actual Orbital");
            ctx.assertTrue(stack.getMaxDamage()==64&&stack.getDamageValue()==60&&!stack.hasFoil()
                    &&!stack.has(DataComponents.ENCHANTMENT_GLINT_OVERRIDE)
                    &&stack.getOrDefault(DataComponents.ENCHANTMENTS,ItemEnchantments.EMPTY).isEmpty(), "Orbital is 4/64 without enchantments or glint");
            ctx.assertTrue(stack.getHoverName().getString().equals(SpokeSupplies.ORBITAL_NAME)
                    &&stack.getHoverName().getStyle().applyTo(Style.EMPTY.withItalic(true)).isItalic(), "Orbital keeps its italic story name (anvil-renamed rod)");
        } else if(slot==SpecialSlots.horn()) {
            ctx.assertTrue(stack.is(Items.GOAT_HORN)&&SpokeSupplies.markedHorn(stack)
                    &&stack.get(DataComponents.INSTRUMENT).instrument().key().orElseThrow().equals(Instruments.DREAM_GOAT_HORN), "actual marked Dream horn");
        } else if(slot==SpecialSlots.fish()) {
            var data=stack.getOrDefault(DataComponents.BUCKET_ENTITY_DATA,CustomData.EMPTY).copyTag();
            ctx.assertTrue(stack.is(Items.SALMON_BUCKET)&&stack.get(DataComponents.SALMON_SIZE)==Salmon.Variant.MEDIUM
                    &&data.getBooleanOr(SpokeSupplies.DRY_FISH,false)&&data.getBooleanOr("Invulnerable",false)
                    &&stack.get(DataComponents.CUSTOM_NAME)==null, "unnamed adult dry-immune actual salmon bucket");
        } else ctx.assertTrue(ArmyFixtures.isValid(stack), "actual current unique NULL token");
    }

    @GameTest(environment="fakesoldiers-gametest:ac_special_items_preserve",structure="fakesoldiers-gametest:arena",maxTicks=350)
    public void actualClicksKeepKitEquipmentEnderAndExistingBinding(GameTestHelper ctx) {
        int[] phase={0};
        LeaderPanelGameTests.run(ctx,"gt_special_keep",(player,tick)->{
            if(tick<3)return false;
            if(phase[0]==0) {
                NullStrike.settings(player).setCount(TroopFixture.SOLDIER.bot, 1);
                ctx.assertTrue(GenerationDraft.stage(player).startsWith("已生成 1 名"),"real waiting soldier for existing binding");
                phase[0]=1;return false;
            }
            if(NullArmy.units().values().stream().noneMatch(unit->player.getUUID().equals(unit.owner))
                    ||StagedBots.stagedIn(LeaderArmy.nul(), Set.of(Squad.POOL_SOLDIER)).isEmpty())return false;
            player.getInventory().setItem(9,SpokeSupplies.rod());
            PearlRodPanel.openRods(player);
            player.containerMenu.clicked(GtFixtures.choice(player, 0),0,ClickType.PICKUP,player);
            ctx.assertTrue(player.containerMenu instanceof SquadPanel,"real rod selection reaches waiting squads");
            var squads=(SquadPanel)player.containerMenu;
            squads.clicked(PanelFixtures.squadCellIndex(squads, Squad.POOL_SOLDIER),0,ClickType.PICKUP,player);
            squads.clicked(SquadPanel.CONFIRM,0,ClickType.PICKUP,player);
            ctx.assertTrue(!DeploymentRod.binding(player.getInventory().getItem(9)).isEmpty(),"existing real reservation is bound");
            player.setItemSlot(EquipmentSlot.CHEST,new ItemStack(Items.DIAMOND_CHESTPLATE));
            player.setItemSlot(EquipmentSlot.OFFHAND,new ItemStack(Items.SHIELD));
            ItemStack box=new ItemStack(Items.BLUE_SHULKER_BOX);
            box.set(DataComponents.CONTAINER,ItemContainerContents.fromItems(List.of(new ItemStack(Items.DIAMOND,7))));
            player.getEnderChestInventory().setItem(2,box);
            asOperator(ctx,player,()->{
            var panel=open(ctx,player,false);
            var before=snapshot(player.getInventory());var ender=snapshot(player.getEnderChestInventory());
            JsonElement bindings=saved(DeploymentClaims.PEARL_KEY),kits=saved(KitStore.KEY);
            String id=tokenId();
            for(int slot:new int[]{SpecialSlots.orbital(),SpecialSlots.horn(),SpecialSlots.fish(),SpecialSlots.orbital()})
                item(ctx,claim(ctx,player,panel,slot,slot==SpecialSlots.horn()),slot);
            // 领到的东西占主手，手里原有的挪进空格（TOKHAND1219）
            ItemStack held=before.set(player.getInventory().getSelectedSlot(),ItemStack.EMPTY);
            ctx.assertTrue(snapshot(player.getInventory()).stream().anyMatch(s->ItemStack.matches(s,held)),"the held item is moved, not lost");
            unchanged(ctx,player.getInventory(),before,true,"occupied inventory/equipment unchanged");
            unchanged(ctx,player.getEnderChestInventory(),ender,false,"ender contents unchanged");
            ctx.assertTrue(saved(DeploymentClaims.PEARL_KEY).equals(bindings)&&saved(KitStore.KEY).equals(kits)&&tokenId().equals(id),"granting supplies preserves existing binding, Kit overrides and unique token");
            var issued=snapshot(player.getInventory());
            int drops=player.level().getEntitiesOfClass(ItemEntity.class,player.getBoundingBox().inflate(8),e->true).size();
            for(int slot:new int[]{SpecialItemsPanel.TOTEM,SpecialSlots.orbital(),SpecialSlots.horn(),SpecialSlots.fish()}) {
                for(ClickType action:new ClickType[]{ClickType.SWAP,ClickType.CLONE,ClickType.THROW,ClickType.QUICK_CRAFT,ClickType.PICKUP_ALL})
                    for(int button:new int[]{0,1,2,8})panel.clicked(slot,button,action,player);
                panel.clicked(slot,1,ClickType.PICKUP,player);
                panel.clicked(slot,1,ClickType.QUICK_MOVE,player);
                ctx.assertTrue(panel.quickMoveStack(player,slot).isEmpty(),"quickMove cannot transfer preview");
            }
            panel.clicked(SpecialItemsPanel.PREV,0,ClickType.PICKUP,player);
            panel.clicked(-999,0,ClickType.PICKUP,player);
            unchanged(ctx,player.getInventory(),issued,false,"forbidden operations cannot take or issue previews");
            ctx.assertTrue(tokenId().equals(id)&&panel.getCarried().isEmpty(),"forbidden token clicks/render never issue identity");
            panel.clicked(SpecialItemsPanel.BACK,0,ClickType.PICKUP,player);
            ctx.assertTrue(player.containerMenu instanceof io.github.noncontextual.playerecho.ui.PanelOptions,"return goes to the category page");
            player.closeContainer();
            unchanged(ctx,player.getInventory(),issued,false,"closing leaks no preview stack");
            ctx.assertTrue(player.level().getEntitiesOfClass(ItemEntity.class,player.getBoundingBox().inflate(8),e->true).size()==drops,"no preview is dropped on close");
            });
            return true;
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_special_items_full",structure="fakesoldiers-gametest:arena",maxTicks=150)
    public void fullInventoryDoesNotRotateNullIdentityThenEmptySlotIssuesOnce(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx,"gt_special_full",(player,tick)->{
            if(tick<3)return false;
            asOperator(ctx,player,()->{
            ItemStack old=player.getMainHandItem().copy();
            for(int i=1;i<36;i++)player.getInventory().setItem(i,new ItemStack(Items.DIRT,64));
            // 作者 11-16：背包满了而副手空着时放副手——「全满」连副手一起塞上
            player.getInventory().setItem(40,new ItemStack(Items.DIRT,64));
            player.getEnderChestInventory().setItem(0,old.copy());
            var panel=open(ctx,player,true);String id=tokenId();
            var before=snapshot(player.getInventory());var ender=snapshot(player.getEnderChestInventory());
            JsonElement bindings=saved(DeploymentClaims.PEARL_KEY),kits=saved(KitStore.KEY);
            ctx.assertTrue(LoreAsserts.raw(panel.getSlot(SpecialItemsPanel.TOTEM).getItem()).lines().stream().anyMatch(t->t.getString().contains("旧信物作废")),"the current claim warns that the existing token will be invalidated");
            // OR1126 H5
            int drops=player.level().getEntitiesOfClass(ItemEntity.class,player.getBoundingBox().inflate(8),e->true).size();
            for(int slot:new int[]{SpecialSlots.orbital(),SpecialSlots.horn(),SpecialSlots.fish()})
                for(ClickType action:new ClickType[]{ClickType.PICKUP,ClickType.QUICK_MOVE})panel.clicked(slot,0,action,player);
            var dropped=player.level().getEntitiesOfClass(ItemEntity.class,player.getBoundingBox().inflate(8),e->true);
            ctx.assertTrue(player.containerMenu==panel&&dropped.size()==drops+6
                    &&dropped.stream().filter(e->DeploymentRod.marked(e.getItem())).count()==2
                    &&dropped.stream().filter(e->SpokeSupplies.markedHorn(e.getItem())).count()==2
                    &&dropped.stream().filter(e->e.getItem().is(Items.SALMON_BUCKET)).count()==2,"full bag: each claim drops one item at the feet and stays on the page: "+dropped.stream().map(e->e.getItem().toString()).toList());
            unchanged(ctx,player.getInventory(),before,false,"full inventory unchanged while items drop");
            unchanged(ctx,player.getEnderChestInventory(),ender,false,"full drop preserves ender");
            ctx.assertTrue(tokenId().equals(id)&&ArmyFixtures.isValid(old)&&panel.getCarried().isEmpty()
                    &&saved(DeploymentClaims.PEARL_KEY).equals(bindings)&&saved(KitStore.KEY).equals(kits),"dropping supplies cannot rotate ID or affect stored state");
            dropped.forEach(e->{if(!e.getItem().is(Items.DIRT))e.discard();});
            player.getInventory().setItem(35,ItemStack.EMPTY);
            panel.clicked(SpecialItemsPanel.TOTEM,0,ClickType.QUICK_MOVE,player);
            // OR1126 H5
            ctx.assertTrue(player.containerMenu==panel&&ArmyFixtures.isValid(player.getInventory().getItem(0))&&player.getInventory().getItem(35).isEmpty()
                    &&!tokenId().equals(id)&&!ArmyFixtures.isValid(old),"one click issues actual new token and existing canonical purge invalidates old token: slot0="+player.getInventory().getItem(0)+" slot35="+player.getInventory().getItem(35));
            for(int i=1;i<35;i++)ctx.assertTrue(ItemStack.matches(before.get(i),player.getInventory().getItem(i)),"token issue preserves unrelated inventory "+i);
            unchanged(ctx,player.getEnderChestInventory(),ender,false,"existing ender token stays physically intact but becomes invalid");
            });
            return true;
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_special_items_hidden",structure="fakesoldiers-gametest:arena",maxTicks=150)
    public void ordinaryNonLeaderClaimsHonorHiddenItemDescriptions(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx,"gt_special_hide",(player,tick)->{
            if(tick<3)return false;
            // 「普通」= 非首领（背包清空、手里没有 NULL 信物）；领取本身要 op（作者 11-06 夜）
            player.getInventory().clearContent();
            boolean previous=DevTools.itemDescriptions;
            try {
                DevTools.itemDescriptions=false;
                asOperator(ctx,player,()->{
                var panel=open(ctx,player,false);
                ctx.assertTrue(LoreAsserts.raw(panel.getSlot(SpecialSlots.orbital()).getItem())!=null,"panel operation hints remain visible");
                for(int slot:new int[]{SpecialSlots.orbital(),SpecialSlots.horn(),SpecialSlots.fish(),SpecialItemsPanel.TOTEM}) {
                    ItemStack stack=slot==SpecialItemsPanel.TOTEM?claimToken(ctx,player,panel):claim(ctx,player,panel,slot,false);item(ctx,stack,slot);
                    var lore=LoreAsserts.raw(stack);
                    ctx.assertTrue(lore==null||lore.lines().isEmpty(),"new actual item honors hidden descriptions slot="+slot);
                }
                ctx.assertTrue(player.containerMenu==panel,"claiming a token as a nonleader stays on the special items page, not closing it");

                });
            } finally {DevTools.itemDescriptions=previous;}
            return true;
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_special_items_nonop",structure="fakesoldiers-gametest:arena",maxTicks=150)
    public void nonOperatorCannotClaimSpecialItemsAndSeesNoHint(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx,"gt_special_nonop",(player,tick)->{
            if(tick<3)return false;
            ctx.assertTrue(!Perm.op(player),"non-operator fixture");
            var commands=player.level().getServer().getCommands();
            // kit 列表只给管理员（作者 11-06 夜）：非管理员自己打 /pecho kit 解析失败、列表不开
            CommandGameTests.assertRootDenied(ctx,player,"pecho kit");
            ctx.assertTrue(!(player.containerMenu instanceof KitPanel),"non-op /pecho kit must not open the kit list");
            // 命令来源可打开 Kit 列表，但管理页每次点击仍按查看者的权限判断。
            commands.performPrefixedCommand(CommandGameTests.asOp(player).withSuppressedOutput(),"pecho kit");
            ctx.assertTrue(player.containerMenu instanceof KitPanel,"an operator-run /execute as opens the list for the non-op viewer");
            var special=player.containerMenu.getSlot(KitPanel.SPECIAL).getItem();
            ctx.assertTrue(LoreAsserts.left(special)==null && loreHas(special,Perm.OPS_ONLY),"a blocked entry shows the same reason as its click");
            player.containerMenu.clicked(KitPanel.SPECIAL,0,ClickType.PICKUP,player);
            ctx.assertTrue(player.containerMenu instanceof KitPanel,"operator command does not grant the viewer menu permissions");
            var panel=afterDeop(ctx,player);
            int shown=Math.min(PanelFixtures.count(panel),SpecialItemsPanel.PER_PAGE);
            for(int slot:java.util.stream.IntStream.range(0,shown).map(PanelClick::cell).toArray())
                ctx.assertTrue(!loreHas(panel.getSlot(slot).getItem(),"领取 1 个"),"non-op entry has no claim hint slot="+slot);
            var before=snapshot(player.getInventory());var ender=snapshot(player.getEnderChestInventory());
            String id=tokenId();var pending=List.copyOf(LeaderNotify.pending(player));
            MessageLog.track(player.getName().getString());
            try {
                for(int slot:java.util.stream.IntStream.range(0,shown).map(PanelClick::cell).toArray())
                    for(ClickType action:new ClickType[]{ClickType.PICKUP,ClickType.QUICK_MOVE})panel.clicked(slot,0,action,player);
                ctx.assertTrue(MessageLog.MSGS.isEmpty()&&LeaderNotify.pending(player).equals(pending),"non-op click sends no message or action bar");
            } finally {MessageLog.stop();}
            unchanged(ctx,player.getInventory(),before,false,"non-op click issues nothing");
            unchanged(ctx,player.getEnderChestInventory(),ender,false,"non-op click leaves ender untouched");
            ctx.assertTrue(tokenId().equals(id)&&panel.getCarried().isEmpty()&&player.containerMenu==panel,"non-op click never rotates NULL identity, takes previews or closes the panel");
            asOperator(ctx,player,()->{
                commands.performPrefixedCommand(player.createCommandSourceStack().withSuppressedOutput(),"pecho kit");
                ctx.assertTrue(player.containerMenu instanceof KitPanel&&loreHas(player.containerMenu.getSlot(KitPanel.SPECIAL).getItem(),"可领"),"op special button shows the claim hint");
                player.containerMenu.clicked(KitPanel.SPECIAL,0,ClickType.PICKUP,player);
                ctx.assertTrue(player.containerMenu instanceof SpecialItemsPanel,"op opens the special item panel");
                var opPanel=(SpecialItemsPanel)player.containerMenu;
                ctx.assertTrue(loreHas(opPanel.getSlot(SpecialSlots.orbital()).getItem(),"领取 1 个"),"op entry shows the claim hint");

                item(ctx,claim(ctx,player,opPanel,SpecialSlots.orbital(),false),SpecialSlots.orbital());
            });
            return true;
        });
    }

    // ---------------- TOKBANNER1213（design/token_banner_1213.md §6） ----------------

    /** 箱子里名字是 name（单选页选中的带「✔ 」）的格；找不到为 −1 */
    static int named(net.minecraft.world.inventory.AbstractContainerMenu menu, String name) {
        for (int i = 0; i < PanelClick.SIZE && i < menu.slots.size(); i++) {
            String t = LoreAsserts.title(menu.getSlot(i).getItem());
            if (t.equals(name) || t.equals("✔ " + name)) return i;
        }
        return -1;
    }

    /** 选择图案页里最上面一层是 pattern 的那一格 */
    static int patternCell(net.minecraft.world.inventory.AbstractContainerMenu menu, String pattern) {
        for (int i = 0; i < PanelClick.LIST; i++) {
            var layers = menu.getSlot(i).getItem().get(DataComponents.BANNER_PATTERNS);
            if (layers != null && !layers.layers().isEmpty()
                    && layers.layers().getLast().pattern().unwrapKey().map(k -> k.identifier().toString()).orElse("").equals(pattern)) return i;
        }
        return -1;
    }

    static void tapNamed(GameTestHelper ctx, ServerPlayer player, String name, String what) {
        int slot = named(player.containerMenu, name);
        ctx.assertTrue(slot >= 0, what + ": cell " + name + " is on the page");
        player.containerMenu.clicked(slot, 0, ClickType.PICKUP, player);
    }

    static ItemStack carried(ServerPlayer player, String army) {
        for (int i = 0; i < player.getInventory().getContainerSize(); i++)
            if (army.equals(Tokens.validArmy(player.getInventory().getItem(i)))) return player.getInventory().getItem(i);
        return ItemStack.EMPTY;
    }

    static boolean wears(ItemStack token, TokenBanners.Look look) {
        return token.get(DataComponents.BASE_COLOR) == look.base() && look.layers().equals(token.get(DataComponents.BANNER_PATTERNS));
    }

    @GameTest(environment="fakesoldiers-gametest:ac_token_banner_edit",structure="fakesoldiers-gametest:arena",maxTicks=200)
    public void operatorEditsTheShieldTokenBannerAndEveryTokenFollows(GameTestHelper ctx) {
        final String law="law";
        int[] phase={0},at={0};
        var server=ctx.getLevel().getServer();
        LeaderPanelGameTests.run(ctx,"gt_tokbanner",(player,tick)->{
            if(tick<3||tick-at[0]<3)return false;
            try {
                switch(phase[0]) {
                    case 0 -> asOperator(ctx,player,()->{
                        ctx.assertTrue(!TokenBanners.custom(server,law),"fixture: LAW starts with the faction banner");
                        var panel=open(ctx,player,false);
                        int slot=SpecialSlots.token(law);
                        ctx.assertTrue("编辑盾牌图案".equals(LoreAsserts.right(panel.getSlot(slot).getItem())),"the LAW shield cell names its right click");
                        panel.clicked(slot,1,ClickType.PICKUP,player);
                        ctx.assertTrue(player.containerMenu instanceof LeaderChoices,"right click opens the banner editor");
                        tapNamed(ctx,player,TokenBannerPage.BASE,"editor");
                        tapNamed(ctx,player,"红色","base colour picker");
                        var spec=TokenBanners.spec(server,law);
                        ctx.assertTrue("red".equals(spec.base())&&TokenBanners.custom(server,law)
                                &&"red".equals(WorldState.root().getAsJsonObject(TokenBanners.KEY).getAsJsonObject(law).get("base").getAsString()),"base colour saved: "+saved(TokenBanners.KEY));
                        tapNamed(ctx,player,TokenBannerPage.ADD,"editor");
                        tapNamed(ctx,player,"黄色","layer colour picker");
                        int border=patternCell(player.containerMenu,"minecraft:border");
                        ctx.assertTrue(border>=0,"the pattern picker previews each pattern on the shield");
                        player.containerMenu.clicked(border,0,ClickType.PICKUP,player);
                        spec=TokenBanners.spec(server,law);
                        ctx.assertTrue(spec.layers().size()==2&&spec.layers().getLast().equals(new FactionDefs.BannerLayer("minecraft:border","yellow")),"layer added: "+spec);
                        int preview=-1;
                        for(int i=0;i<PanelClick.LIST&&preview<0;i++)if(LoreAsserts.title(player.containerMenu.getSlot(i).getItem()).endsWith(TokenBannerPage.PREVIEW))preview=i;
                        var lines=LoreAsserts.lines(player.containerMenu.getSlot(preview).getItem());
                        ctx.assertTrue(LoreAsserts.hasKv(lines,"层数","2 / "+TokenBanners.MAX_LAYERS)&&LoreAsserts.hasKv(lines,"底色","红色")
                                &&LoreAsserts.kv(lines,"第 2 层").contains("黄色"),"preview lists the layers with Chinese colour names: "+lines);
                        player.containerMenu.clicked(((LeaderChoices)player.containerMenu).backSlot(),0,ClickType.PICKUP,player);
                        ctx.assertTrue(player.containerMenu instanceof SpecialItemsPanel,"back returns to the special items page");
                        var again=(SpecialItemsPanel)player.containerMenu;
                        ctx.assertTrue(wears(again.getSlot(slot).getItem(),TokenBanners.of(server,law)),"the special items icon shows the custom banner");
                        again.clicked(slot,0,ClickType.PICKUP,player);
                        ItemStack token=carried(player,law);
                        ctx.assertTrue(!token.isEmpty()&&token.get(DataComponents.BASE_COLOR)==DyeColor.RED&&token.get(DataComponents.BANNER_PATTERNS).layers().size()==2
                                &&wears(token,TokenBanners.of(server,law)),"the issued LAW token carries the custom banner: "+token.getComponents());
                        again.clicked(slot,1,ClickType.PICKUP,player);
                        tapNamed(ctx,player,TokenBannerPage.REMOVE,"editor");
                        ctx.assertTrue(TokenBanners.spec(server,law).layers().size()==1,"last layer removed");
                        player.closeContainer();
                        phase[0]=1;at[0]=tick;
                    });
                    case 1 -> asOperator(ctx,player,()->{
                        ItemStack token=carried(player,law);
                        ctx.assertTrue(token.get(DataComponents.BANNER_PATTERNS).layers().size()==1&&wears(token,TokenBanners.of(server,law)),"the carried token follows the edit after a sweep: "+token.getComponents());
                        var panel=open(ctx,player,false);
                        panel.clicked(SpecialSlots.token(law),1,ClickType.PICKUP,player);
                        tapNamed(ctx,player,TokenBannerPage.RESET,"editor footer");
                        ctx.assertTrue(!TokenBanners.custom(server,law)&&!WorldState.root().has(TokenBanners.KEY)
                                &&TokenBanners.spec(server,law).equals(TokenBanners.defaults(law)),"reset drops the saved entry: "+saved(TokenBanners.KEY));
                        player.closeContainer();
                        phase[0]=2;at[0]=tick;
                    });
                    default -> {
                        var faction=TokenBanners.look(server,TokenBanners.defaults(law));
                        ctx.assertTrue(wears(carried(player,law),faction)&&wears(Tokens.preview(server,law),faction)
                                &&carried(player,law).get(DataComponents.BASE_COLOR)==DyeColor.BLACK,"after reset the carried token and the preview are the faction default again");
                        TokenStateGameTests.end(ctx,List.of(),List.of(law),List.of(player.getUUID()));
                        return true;
                    }
                }
                return false;
            } catch(RuntimeException failed) {
                TokenBanners.save(server,law,null);
                TokenStateGameTests.end(ctx,List.of(),List.of(law),List.of(player.getUUID()));
                throw failed;
            }
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_token_banner_nonop",structure="fakesoldiers-gametest:arena",maxTicks=150)
    public void nonOperatorCannotOpenOrUseTheBannerEditor(GameTestHelper ctx) {
        final String law="law";
        var server=ctx.getLevel().getServer();
        LeaderPanelGameTests.run(ctx,"gt_tokbanner_no",(player,tick)->{
            if(tick<3)return false;
            try {
                ctx.assertTrue(!Perm.op(player),"non-operator fixture");
                var panel=afterDeop(ctx,player);
                int slot=SpecialSlots.token(law);
                ctx.assertTrue(LoreAsserts.right(panel.getSlot(slot).getItem())==null,"non-op sees no edit hint");
                JsonElement before=saved(TokenBanners.KEY);
                var pending=List.copyOf(LeaderNotify.pending(player));
                MessageLog.track(player.getName().getString());
                try {
                    for(ClickType action:new ClickType[]{ClickType.PICKUP,ClickType.QUICK_MOVE})panel.clicked(slot,1,action,player);
                    ctx.assertTrue(player.containerMenu==panel&&MessageLog.MSGS.isEmpty()&&LeaderNotify.pending(player).equals(pending),"non-op right click opens nothing and says nothing");
                } finally {MessageLog.stop();}
                asOperator(ctx,player,()->{
                    var opPanel=open(ctx,player,false);
                    opPanel.clicked(slot,1,ClickType.PICKUP,player);
                    ctx.assertTrue(player.containerMenu instanceof LeaderChoices,"fixture: an operator opens the editor");
                    var editor=player.containerMenu;
                    server.getPlayerList().deop(new NameAndId(player.getGameProfile()));
                    tapNamed(ctx,player,TokenBannerPage.BASE,"editor after deop");
                    ctx.assertTrue(player.containerMenu==editor,"a viewer who lost operator cannot go on editing");
                });
                ctx.assertTrue(saved(TokenBanners.KEY).equals(before)&&!TokenBanners.custom(server,law),"the save is untouched");
                player.closeContainer();
                return true;
            } catch(RuntimeException failed) {
                TokenBanners.save(server,law,null);
                throw failed;
            }
        });
    }
}
