package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.input.BotInput;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import static io.github.noncontextual.playerecho.SoldierGameTests.*;

public class NullTotemStyleGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_null_totem_style",structure="fakesoldiers-gametest:arena",maxTicks=250)
    public void actualVanishingUsesVanillaRenamedTooltipAndMaintainsExistingTokenIdentity(GameTestHelper ctx){
        reset(ctx,110326);boolean[] audited={false};ItemStack[] newlyIssued={null};
        LeaderPanelGameTests.run(ctx,"gt_totem_style",(player,tick)->{
            var server=ctx.getLevel().getServer();
            var ench=server.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
            var vanish=ench.getOrThrow(Enchantments.VANISHING_CURSE);var unbreaking=ench.getOrThrow(Enchantments.UNBREAKING);
            if(!audited[0]){
                if(tick<3)return false;
                newlyIssued[0]=player.getMainHandItem();
                ctx.assertTrue(player.getUUID().equals(Tokens.holder(LeaderArmy.ROOT_KEYED)), "the actual carrier owns the issued token");
                ItemStack vanilla=new ItemStack(Items.TOTEM_OF_UNDYING);
                ctx.assertTrue(vanilla.has(DataComponents.ENCHANTMENTS),"ordinary vanilla totem inherits an empty enchantment component");
                vanilla.remove(DataComponents.ENCHANTMENTS);
                vanilla.enchant(vanish,1);
                ctx.assertTrue(!vanilla.has(DataComponents.ENCHANTMENTS)&&EnchantmentHelper.getItemEnchantmentLevel(vanish,vanilla)==0&&!vanilla.hasFoil(),"vanilla addEnchantment does not recreate an explicitly removed component");
                assertTotem(ctx,player,newlyIssued[0],"issued");
                // 作者 11-15 晚「所有 null 图腾都要有消失诅咒」
                ctx.assertTrue(EnchantmentHelper.getItemEnchantmentLevel(vanish,newlyIssued[0])==1,"a newly issued token carries Vanishing Curse I");
                ctx.assertTrue(LoreAsserts.raw(newlyIssued[0]).lines().size()==4&&LoreAsserts.raw(newlyIssued[0]).lines().get(0).getString().startsWith("领袖 "),"the token's lore is its army's leader line plus the three lines from the faction file");
                var ownershipBefore=new JsonObject();Tokens.store(ownershipBefore);
                ItemStack legacy=newlyIssued[0].copy();legacy.set(DataComponents.ENCHANTMENTS,ItemEnchantments.EMPTY);
                legacy.enchant(unbreaking,3);legacy.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE,true);
                legacy.set(DataComponents.CUSTOM_NAME,Component.literal(Tokens.NAME).withStyle(s->s.withColor(ChatFormatting.RED).withItalic(false)));
                legacy.set(DataComponents.MAX_STACK_SIZE,16);legacy.setCount(2);
                var data=legacy.get(DataComponents.CUSTOM_DATA).copyTag();data.putString("style_test_extension","keep");
                legacy.set(DataComponents.CUSTOM_DATA,CustomData.of(data));
                ItemStack unenchantedLegacy=newlyIssued[0].copy();unenchantedLegacy.remove(DataComponents.ENCHANTMENTS);
                unenchantedLegacy.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE,true);
                ItemStack ordinary=new ItemStack(Items.TOTEM_OF_UNDYING);ItemStack ordinaryBefore=ordinary.copy();
                ItemStack invalid=new ItemStack(Items.TOTEM_OF_UNDYING);
                invalid.set(DataComponents.CUSTOM_NAME,Component.literal(Tokens.NAME));
                var invalidData=data.copy();invalidData.putString("null_totem","not-the-current-token");
                invalid.set(DataComponents.CUSTOM_DATA,CustomData.of(invalidData));
                var supplies=Kits.empty();GtGear.inventory(supplies);
                ItemStack rod=supplies.get(29),horn=supplies.get(30),fish=supplies.get(31);
                var otherBefore=List.of(rod.copy(),horn.copy(),fish.copy());
                var inventory=player.getInventory();inventory.clearContent();
                inventory.setItem(0,legacy);inventory.setItem(6,unenchantedLegacy);inventory.setItem(7,ordinary);inventory.setItem(8,invalid);
                inventory.setItem(20,rod);inventory.setItem(21,horn);inventory.setItem(22,fish);BotInput.selectSlot(player,0);
                ItemStack legacyBefore=legacy.copy();
                ctx.assertTrue(Tokens.carries(player, LeaderArmy.ROOT_KEYED)&&ItemStack.matches(legacyBefore,legacy),"validity getters must not mutate the old presentation");
                int dirtyBefore=inventory.getTimesChanged();
                ctx.assertTrue(Tokens.purgeInvalid(player)==1,"presentation upgrades must not inflate the actual invalid-removal count");
                ctx.assertTrue(inventory.getTimesChanged()>dirtyBefore,"maintenance changes must mark the actual player inventory dirty");
                assertTotem(ctx,player,legacy,"legacy-with-enchantment");assertTotem(ctx,player,unenchantedLegacy,"legacy-no-component");
                ctx.assertTrue(EnchantmentHelper.getItemEnchantmentLevel(vanish,legacy)==1&&EnchantmentHelper.getItemEnchantmentLevel(unbreaking,legacy)==3,"maintenance adds the curse and preserves other enchantments");
                ItemStack cursed=newlyIssued[0].copy();cursed.enchant(vanish,1);cursed.enchant(unbreaking,2);inventory.setItem(9,cursed);
                ctx.assertTrue(EnchantmentHelper.getItemEnchantmentLevel(vanish,cursed)==1&&Tokens.purgeInvalid(player)==0,"fixture: a cursed token");
                ctx.assertTrue(EnchantmentHelper.getItemEnchantmentLevel(vanish,cursed)==1&&EnchantmentHelper.getItemEnchantmentLevel(unbreaking,cursed)==2,"maintenance keeps the curse and the other enchantments");
                assertTotem(ctx,player,cursed,"old-cursed");inventory.setItem(9,ItemStack.EMPTY);
                ctx.assertTrue(legacy.getCount()==2&&legacy.get(DataComponents.MAX_STACK_SIZE)==16
                        &&legacy.get(DataComponents.CUSTOM_DATA).copyTag().equals(data),"old valid token count, ID and extension data must remain unchanged");
                ctx.assertTrue(java.util.Objects.equals(LoreAsserts.raw(legacyBefore),LoreAsserts.raw(legacy)),"old totem lore component must remain unchanged");
                ctx.assertTrue(ItemStack.matches(withoutPresentation(legacyBefore),withoutPresentation(legacy)),"all other components and stack quantity must be preserved");
                var ownershipAfter=new JsonObject();Tokens.store(ownershipAfter);
                ctx.assertTrue(ownershipBefore.equals(ownershipAfter),"presentation maintenance must not issue a new ID or change holder/Kit ownership");
                ctx.assertTrue(ItemStack.matches(ordinaryBefore,inventory.getItem(7))&&!ArmyFixtures.isValid(ordinary),"ordinary totems are not upgraded or granted NULL authority");
                ctx.assertTrue(inventory.getItem(8).isEmpty()&&!ArmyFixtures.isValid(invalid)
                        &&EnchantmentHelper.getItemEnchantmentLevel(vanish,invalid)==0,"invalid tokens are removed, not upgraded into valid ones");
                for(int i=0;i<3;i++){
                    ItemStack actual=inventory.getItem(20+i);
                    ctx.assertTrue(ItemStack.matches(otherBefore.get(i),actual),"other special item components must remain unchanged");
                    // 珍珠炮是剧情里铁砧改名的钓竿，名字斜体（作者 11-05）；号角 / 鱼桶无自定义名，照原版不斜体
                    var styles=nameStyles(ctx,player,actual,"spoke-"+i);
                    ctx.assertTrue(i==0?styles.stream().allMatch(Style::isItalic):styles.stream().noneMatch(Style::isItalic),"rod italic, horn/fish vanilla non-italic: slot "+i);
                }
                ctx.assertTrue(fish.get(DataComponents.CUSTOM_NAME)==null,"the unnamed salmon bucket must stay unnamed");
                ItemStack once=legacy.copy(),plainOnce=unenchantedLegacy.copy();int afterFirst=inventory.getTimesChanged();
                ctx.assertTrue(Tokens.purgeInvalid(player)==0&&ItemStack.matches(once,legacy)&&ItemStack.matches(plainOnce,unenchantedLegacy)
                        &&inventory.getTimesChanged()==afterFirst,"repeating maintenance must be fully idempotent");
                inventory.clearContent();player.setItemInHand(InteractionHand.MAIN_HAND,newlyIssued[0]);player.setItemInHand(InteractionHand.OFF_HAND,ItemStack.EMPTY);
                audited[0]=true;return false;
            }
            if(tick<70||!player.connection.hasClientLoaded())return false;
            int used=player.getStats().getValue(Stats.ITEM_USED.get(Items.TOTEM_OF_UNDYING));
            player.hurtServer(ctx.getLevel(),ctx.getLevel().damageSources().generic(),100f);
            ctx.assertTrue(player.isAlive()&&player.getHealth()>0&&player.getMainHandItem().isEmpty(),"the token must still be consumed by actual vanilla death protection");
            ctx.assertTrue(player.getStats().getValue(Stats.ITEM_USED.get(Items.TOTEM_OF_UNDYING))==used+1,"native totem-use statistics must record the rescue");
            log("AC-NULL-TOTEM-STYLE real curse I, vanilla AQUA italic tooltip, identity-preserving/idempotent migration and native rescue consumption passed");
            return true;
        });
    }

    private static void assertTotem(GameTestHelper ctx,ServerPlayer player,ItemStack token,String context){
        ctx.assertTrue(ArmyFixtures.isValid(token),context+": style changes must retain the valid NULL token NBT");
        var curse=ctx.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.VANISHING_CURSE);
        int level=EnchantmentHelper.getItemEnchantmentLevel(curse,token);
        ctx.assertTrue(level==1,context+": the token carries Vanishing Curse I; level="+level);
        ctx.assertTrue(Component.literal(Tokens.NAME).equals(token.get(DataComponents.CUSTOM_NAME)),context+": the raw name component must remain an ordinary unstyled rename");
        ctx.assertTrue(Boolean.TRUE.equals(token.get(DataComponents.ENCHANTMENT_GLINT_OVERRIDE))&&token.hasFoil(),context+": glint comes from the token definition's override, not from an enchantment");
        ctx.assertTrue(token.getRarity().color()==ChatFormatting.AQUA,context+": the token definition's rarity must supply the same blue name color as before");
        var styles=nameStyles(ctx,player,token,context);var aqua=TextColor.fromLegacyFormat(ChatFormatting.AQUA);
        ctx.assertTrue(styles.stream().allMatch(s->s.isItalic()&&aqua.equals(s.getColor())),context+": the actual vanilla tooltip name must resolve to blue italics");
    }

    private static ItemStack withoutPresentation(ItemStack stack){
        ItemStack copy=stack.copy();copy.remove(DataComponents.CUSTOM_NAME);copy.remove(DataComponents.ENCHANTMENTS);
        copy.remove(DataComponents.ENCHANTMENT_GLINT_OVERRIDE);copy.remove(DataComponents.RARITY);return copy;
    }

    private static List<Style> nameStyles(GameTestHelper ctx,ServerPlayer player,ItemStack stack,String context){
        List<Component> tooltip=stack.getTooltipLines(Item.TooltipContext.of(ctx.getLevel()),player,TooltipFlag.NORMAL);
        ctx.assertTrue(!tooltip.isEmpty(),context+": actual vanilla tooltip must contain a name");List<Style> styles=new ArrayList<>();
        tooltip.getFirst().visit((style,part)->{if(!part.isEmpty())styles.add(style);return Optional.empty();},Style.EMPTY);
        ctx.assertTrue(!styles.isEmpty(),context+": actual formatted name must have visible text segments");return styles;
    }
}
