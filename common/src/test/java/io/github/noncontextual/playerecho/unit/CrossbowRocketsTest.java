package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.mech.ItemCaps;
import it.unimi.dsi.fastutil.ints.IntList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.FireworkExplosion;
import net.minecraft.world.item.component.Fireworks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** F23: an unstarred flight rocket is not crossbow ammunition, so it must not claim the offhand from the totem. */
class CrossbowRocketsTest {
    @BeforeAll
    static void boot() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    static ItemStack starred() {
        var s = new ItemStack(Items.FIREWORK_ROCKET);
        s.set(DataComponents.FIREWORKS, new Fireworks(1, List.of(new FireworkExplosion(FireworkExplosion.Shape.LARGE_BALL, IntList.of(0), IntList.of(), false, false))));
        return s;
    }

    static ItemStack plain() {
        var s = new ItemStack(Items.FIREWORK_ROCKET);
        s.set(DataComponents.FIREWORKS, new Fireworks(3, List.of()));
        return s;
    }

    @Test
    void onlyStarredRocketsAreAmmunition() {
        var bare = new ItemStack(Items.FIREWORK_ROCKET);
        bare.remove(DataComponents.FIREWORKS);
        assertTrue(ItemCaps.combatFirework(starred()));
        assertFalse(ItemCaps.combatFirework(plain()));
        assertFalse(ItemCaps.combatFirework(bare));
        assertFalse(ItemCaps.combatFirework(new ItemStack(Items.ARROW)));
        assertFalse(ItemCaps.flightFirework(starred()));
        assertTrue(ItemCaps.flightFirework(plain()) && ItemCaps.flightFirework(bare));
    }

    @Test
    void flightRocketsAnywhereAreNoRockets() throws ReflectiveOperationException {
        for (int at : new int[] {2, 20, -1}) {
            assertFalse(SoldierHands.hasRockets(holding(at, plain())), "flight rocket at " + at);
            assertTrue(SoldierHands.hasRockets(holding(at, starred())), "combat rocket at " + at);
        }
    }

    /** A player shell with only an inventory: slot −1 is the offhand. */
    static ServerPlayer holding(int slot, ItemStack stack) throws ReflectiveOperationException {
        var unsafe = Unsafe.class.getDeclaredField("theUnsafe");
        unsafe.setAccessible(true);
        ServerPlayer p = (ServerPlayer) ((Unsafe) unsafe.get(null)).allocateInstance(ServerPlayer.class);
        var equipment = new EntityEquipment();
        var e = LivingEntity.class.getDeclaredField("equipment");
        e.setAccessible(true);
        e.set(p, equipment);
        var inv = Player.class.getDeclaredField("inventory");
        inv.setAccessible(true);
        inv.set(p, new Inventory(p, equipment));
        if (slot < 0) equipment.set(EquipmentSlot.OFFHAND, stack);
        else p.getInventory().setItem(slot, stack);
        return p;
    }
}
