package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.kits.KitStore;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.world.WorldState;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.equipment.trim.TrimMaterials;
import net.minecraft.world.item.equipment.trim.TrimPatterns;
import java.util.List;
import java.util.Map;

/** Default gear and actual spawn only; no assertion about fall survival or overall mace combat. */
public class WraithFallGearGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_wraith_fall_gear",structure="fakesoldiers-gametest:arena",maxTicks=300)
    public void defaultSpokeWraithActuallyWearsFeatherFallingWithoutLosingItsGear(GameTestHelper ctx) {
        var root=WorldState.root();
        var oldEra=root.has(LeaderArmy.PRESET_KEY)?root.get(LeaderArmy.PRESET_KEY).deepCopy():null;
        var oldOverrides=root.has(KitStore.KEY)?root.get(KitStore.KEY).deepCopy():null;
        Runnable restore=()->{
            if(oldEra==null)root.remove(LeaderArmy.PRESET_KEY);else root.add(LeaderArmy.PRESET_KEY,oldEra.deepCopy());
            if(oldOverrides==null)root.remove(KitStore.KEY);else root.add(KitStore.KEY,oldOverrides.deepCopy());
        };
        boolean[] spawned={false};
        @SuppressWarnings("unchecked") List<ItemStack>[] defaults=new List[]{null};
        LeaderPanelGameTests.run(ctx,"gt_wr_fall_gear",(leader,tick)->{
            var server=ctx.getLevel().getServer();
            try {
                if(!spawned[0]) {
                    if(tick<3)return false;
                    // This scenario explicitly tests a new life using default Spoke-era equipment.
                    root.addProperty(LeaderArmy.PRESET_KEY,"spokeishere");
                    KitStore.removeOverride(root,"troop:null_wraith.spoke");
                    ctx.assertTrue(LeaderArmy.nullPreset().id().equals("spokeishere") && TroopFixture.inEra(TroopFixture.WRAITH, LeaderArmy.nullPreset())
                            && KitStore.override(root,"troop:null_wraith.spoke",Kits.SIZE)==null,"fixture must use builtin troop:null_wraith.spoke of the SpokeIsHere squad rather than a saved custom kit");
                    defaults[0]=Kits.builtinDefault(server,"troop:null_wraith.spoke");
                    checkBoots(ctx,defaults[0].get(39));
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),leader.position().add(2,0,0),0,
                            TroopFixture.WRAITH,leader.getUUID(),true,4),"spawn an actual staged Wraith through the normal army lifecycle");
                    spawned[0]=true;return false;
                }
                var row=NullArmy.units().entrySet().stream().filter(e->leader.getUUID().equals(e.getValue().owner)
                        && GtFixtures.defaultTroop(e.getValue(), TroopFixture.WRAITH)).findFirst().orElse(null);
                if(row==null)return false;
                var unit=row.getValue();
                var body=server.getPlayerList().getPlayer(unit.id);
                if(body==null || body.tickCount<3)return false;
                ctx.assertTrue(unit.spec.placement().troop() && BrainProbe.of(unit).legacy("command.held()",Boolean.class) && !unit.incarnation.isEmpty()
                        && LeaderArmy.nul().squadOf(row.getKey())==4,"verify the new generic Wraith life is fully initialized and held before AI can alter equipment");
                var boots=body.getItemBySlot(EquipmentSlot.FEET);
                checkBoots(ctx,boots);
                ctx.assertTrue(ItemStack.matches(boots,defaults[0].get(39)),"actual spawn must wear the complete parsed default boots, not a manually constructed replacement");
                var armor=Map.of(EquipmentSlot.HEAD,36,EquipmentSlot.CHEST,37,EquipmentSlot.LEGS,38);
                for(var piece:armor.entrySet())
                    ctx.assertTrue(ItemStack.matches(body.getItemBySlot(piece.getKey()),defaults[0].get(piece.getValue())),
                            "adding Feather Falling must preserve the other default armor components and counts: "+piece.getKey());
                restore.run();return true;
            } catch(RuntimeException failure) {
                restore.run();throw failure;
            }
        });
    }

    private static void checkBoots(GameTestHelper ctx,ItemStack boots) {
        ctx.assertTrue(boots.is(Items.NETHERITE_BOOTS) && boots.getCount()==1,"Wraith must retain exactly one pair of netherite boots");
        var registry=ctx.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        var levels=Map.of(Enchantments.PROTECTION,4,Enchantments.UNBREAKING,3,Enchantments.MENDING,1,
                Enchantments.DEPTH_STRIDER,3,Enchantments.SOUL_SPEED,3,Enchantments.VANISHING_CURSE,1,Enchantments.FEATHER_FALLING,4);
        for(var enchantment:levels.entrySet())
            ctx.assertTrue(boots.getEnchantments().getLevel(registry.getOrThrow(enchantment.getKey()))==enchantment.getValue(),
                    "Wraith boots must retain each old enchantment and gain Feather Falling IV: "+enchantment.getKey().identifier());
        var trim=boots.get(DataComponents.TRIM);
        ctx.assertTrue(trim!=null && trim.material().is(TrimMaterials.EMERALD) && trim.pattern().is(TrimPatterns.RIB),
                "Wraith boots must keep their emerald rib trim");
    }
}
