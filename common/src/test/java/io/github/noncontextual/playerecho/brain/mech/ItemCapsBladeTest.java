package io.github.noncontextual.playerecho.brain.mech;

import io.github.noncontextual.playerecho.brain.core.Mechanics;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 对手手里那件多疼、多快，读的是这种物品自己的出厂属性，不是「剑」「斧」这类名字 */
class ItemCapsBladeTest {
    @BeforeAll
    static void boot() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static void check(Item item, double damage, double ticks) {
        var b = ItemCaps.blade(new ItemStack(item));
        assertEquals(damage, b.damage(), 1e-6, item + " damage");
        assertEquals(ticks, b.ticks(), 0.01, item + " cooldown");
    }

    @Test
    void theMaterialCountsAndNotJustTheKind() {
        check(Items.DIAMOND_SWORD, 7, 12.5);
        check(Items.NETHERITE_SWORD, 8, 12.5);
        check(Items.IRON_SWORD, 6, 12.5);
        check(Items.NETHERITE_AXE, 10, 20);
        check(Items.IRON_AXE, 9, 20 / 0.9);
    }

    /** 没有宿主读数时仍按类别补，钻石剑两条路一样：剑套里的判断不变 */
    @Test
    void aDiamondSwordReadsTheSameEitherWay() {
        var seen = new Snapshot.EnemyView();
        var bare = new Snapshot.EnemyView();
        for (var e : new Snapshot.EnemyView[]{seen, bare}) {
            e.visible = true;
            e.mainHandClass = "sword";
            e.swingInterval = Float.NaN;
        }
        seen.blade = ItemCaps.blade(new ItemStack(Items.DIAMOND_SWORD));
        assertEquals(bare.cooldown(), seen.cooldown(), 1e-4);
        assertEquals(bare.blowTicks(), seen.blowTicks(), 1e-4);
        assertEquals(bare.blowAgainst(new Snapshot.SelfView()), seen.blowAgainst(new Snapshot.SelfView()), 1e-6);
    }
}
