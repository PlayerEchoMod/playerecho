package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.control.CrossbowAmmo;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/** CrossbowAmmo 与原版 Player.getProjectile 装同一支；缓降箭换到第一支之后原版就装它 */
class SlowFallLoadTest {
    @BeforeAll
    static void boot() throws ReflectiveOperationException {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        // 单测里没有数据包，物品标签没绑：给三种箭绑上 #arrows（原版弩与 SoldierHands.ammo 都按它认箭）
        var bind = net.minecraft.core.Holder.Reference.class.getDeclaredMethod("bindTags", java.util.Collection.class);
        bind.setAccessible(true);
        for (var item : List.of(Items.ARROW, Items.TIPPED_ARROW, Items.SPECTRAL_ARROW))
            bind.invoke(item.builtInRegistryHolder(), List.of(ItemTags.ARROWS));
    }

    private static ItemStack slowFall() {
        var s = new ItemStack(Items.TIPPED_ARROW, 8);
        s.set(DataComponents.POTION_CONTENTS, new PotionContents(Potions.SLOW_FALLING));
        return s;
    }

    private static ServerPlayer kit() throws ReflectiveOperationException {
        ServerPlayer p = CrossbowRocketsTest.holding(0, new ItemStack(Items.CROSSBOW));
        p.getInventory().setSelectedSlot(0);
        p.getInventory().setItem(3, CrossbowRocketsTest.starred());
        p.getInventory().setItem(5, new ItemStack(Items.ARROW, 16));
        p.getInventory().setItem(22, slowFall());
        p.getInventory().setItem(30, new ItemStack(Items.SPECTRAL_ARROW, 4));
        return p;
    }

    private static ItemStack at(ServerPlayer p, int slot) {
        return slot == CrossbowAmmo.OFFHAND ? p.getOffhandItem() : p.getInventory().getItem(slot);
    }

    private static int next(ServerPlayer p) {
        var slots = new CrossbowAmmo.Ammo[36];
        for (int i = 0; i < 36; i++) slots[i] = SoldierHands.ammo(p.getInventory().getItem(i));
        return CrossbowAmmo.next(slots, SoldierHands.ammo(p.getOffhandItem()), p.getInventory().getSelectedSlot());
    }

    @Test
    void sameArrowAsVanilla() throws ReflectiveOperationException {
        ServerPlayer p = kit();
        ItemStack bow = p.getInventory().getItem(0);
        assertSame(p.getProjectile(bow), at(p, next(p)), "hotbar arrow first, rocket in the hotbar skipped");
        p.getInventory().setItem(5, ItemStack.EMPTY);
        assertSame(p.getProjectile(bow), at(p, next(p)), "slow-fall in the main inventory");
        p.getInventory().setItem(CrossbowAmmo.OFFHAND, CrossbowRocketsTest.plain());
        assertSame(p.getProjectile(bow), at(p, next(p)), "any rocket in the offhand");
        assertEquals(CrossbowAmmo.OFFHAND, next(p));
    }

    /** 副手星烟花、没有图腾 / 盾：按 F 把它换到空的快捷栏格，之后原版装的就是缓降箭 */
    @Test
    void offhandRocketWithoutTotemIsSwappedToTheHotbar() throws ReflectiveOperationException {
        ServerPlayer p = kit();
        var inv = p.getInventory();
        inv.setItem(5, ItemStack.EMPTY);
        inv.setItem(CrossbowAmmo.OFFHAND, CrossbowRocketsTest.starred());
        assertEquals(CrossbowAmmo.Load.HANDS, SoldierHands.slowFallLoad(p, 0).load());
        var slots = new CrossbowAmmo.Ammo[9];
        boolean[] empty = new boolean[9];
        for (int h = 0; h < 9; h++) {
            slots[h] = SoldierHands.ammo(inv.getItem(h));
            empty[h] = inv.getItem(h).isEmpty();
        }
        int to = CrossbowAmmo.clearTo(slots, empty, 0);
        assertEquals(1, to, "first empty hotbar slot");
        ItemStack rocket = p.getOffhandItem();
        inv.setItem(CrossbowAmmo.OFFHAND, inv.getItem(to));
        inv.setItem(to, rocket);
        assertEquals(CrossbowAmmo.Load.READY, SoldierHands.slowFallLoad(p, 0).load());
        assertSame(inv.getItem(22), p.getProjectile(inv.getItem(0)));
    }

    @Test
    void oneSwapMakesTheSlowFallArrowFirst() throws ReflectiveOperationException {
        ServerPlayer p = kit();
        var plan = SoldierHands.slowFallLoad(p, 0);
        assertEquals(new CrossbowAmmo.Plan(CrossbowAmmo.Load.MOVE, 22, 5), plan);
        var inv = p.getInventory();
        ItemStack a = inv.getItem(plan.from());
        inv.setItem(plan.from(), inv.getItem(plan.to()));
        inv.setItem(plan.to(), a);
        assertEquals(CrossbowAmmo.Load.READY, SoldierHands.slowFallLoad(p, 0).load());
        assertSame(a, p.getProjectile(inv.getItem(0)), "vanilla now loads the slow-fall arrow");
    }
}
