package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.ShulkerProbe;
import io.github.noncontextual.playerecho.kits.EnderSupply;
import io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 末影箱补给的件数规则（restock_gates_auto_1115 §一，作者 11-15「低于 kit 数的 1/4」） */
class EnderSupplyTest {
    @Test void belowAQuarterOfTheKitAmountOnly() {
        assertTrue(EnderSupply.low(EnderSupply.PEARL, 3, 16),"3 of 16 pearls < 4");
        assertFalse(EnderSupply.low(EnderSupply.PEARL, 4, 16),"exactly a quarter is not below it");
        assertTrue(EnderSupply.low(ShulkerRestock.ENDER_POTION, 0, 2),"two turtle potions, none left");
        assertFalse(EnderSupply.low(ShulkerRestock.ENDER_POTION, 1, 2),"one of two potions left is half");
        assertTrue(EnderSupply.low(EnderSupply.PEARL, 0, 1));
        assertFalse(EnderSupply.low(EnderSupply.PEARL, 0, 0),"a category the kit does not carry is never restocked");
        assertFalse(EnderSupply.low(EnderSupply.PEARL, 5, 0));
    }
    /** 作者 11-17「1. ok」：图腾、烟花、风弹也从末影箱取；附魔金苹果与金苹果分开算 */
    @Test void totemsRocketsAndWindChargesAreRestockedBelowAQuarter() {
        int[] kit=new int[ShulkerProbe.KINDS];
        kit[EnderSupply.TOTEM]=3; kit[EnderSupply.FIREWORK]=192; kit[EnderSupply.WIND_CHARGE]=128;
        int[] have=new int[ShulkerProbe.KINDS];
        have[EnderSupply.TOTEM]=1; have[EnderSupply.FIREWORK]=48; have[EnderSupply.WIND_CHARGE]=32;
        assertEquals(-1,EnderSupply.due(kit,k->have[k],k->true),"1 of 3 totems, 48 of 192 rockets, 32 of 128 wind charges: none below a quarter");
        have[EnderSupply.WIND_CHARGE]=31;
        assertEquals(EnderSupply.WIND_CHARGE,EnderSupply.due(kit,k->have[k],k->true));
        have[EnderSupply.FIREWORK]=47;
        assertEquals(EnderSupply.FIREWORK,EnderSupply.due(kit,k->have[k],k->true),"rockets come before wind charges");
        have[EnderSupply.TOTEM]=0;
        assertEquals(EnderSupply.TOTEM,EnderSupply.due(kit,k->have[k],k->true),"totems come before rockets");
        assertEquals(EnderSupply.FIREWORK,EnderSupply.due(kit,k->have[k],k->k!=EnderSupply.TOTEM),"no totem in the ender chest: the next low kind");
        assertEquals(-1,EnderSupply.due(kit,k->have[k],k->false),"nothing stored, no trip");
        int[] none=new int[ShulkerProbe.KINDS];
        assertEquals(-1,EnderSupply.due(none,k->0,k->true),"a kit without these kinds never restocks them");
        int[] chest=new int[27]; chest[0]=64; chest[1]=64; chest[2]=64; chest[3]=64;
        assertEquals(3,EnderSupply.takes(0,192,chest,10),"rockets back to the kit amount, the fourth stack stays in the chest");
        int[] totems=new int[27]; for(int i=0;i<5;i++) totems[i]=1;
        assertEquals(3,EnderSupply.takes(0,3,totems,10),"totems one click each, the rest stay in the chest");
    }
    @Test void enchantedAndPlainGoldenApplesAreCountedApart() {
        int[] kit=new int[ShulkerProbe.KINDS];
        kit[ShulkerProbe.ENDER_GAPPLE]=48; kit[ShulkerProbe.ENDER_GOLDEN]=128;
        int[] have=new int[ShulkerProbe.KINDS];
        have[ShulkerProbe.ENDER_GOLDEN]=128;
        assertEquals(ShulkerProbe.ENDER_GAPPLE,EnderSupply.due(kit,k->have[k],k->true),"plenty of golden apples does not cover enchanted ones");
        have[ShulkerProbe.ENDER_GAPPLE]=12; have[ShulkerProbe.ENDER_GOLDEN]=31;
        assertEquals(ShulkerProbe.ENDER_GOLDEN,EnderSupply.due(kit,k->have[k],k->true));
        for(int kind:new int[]{ShulkerProbe.ENDER_GAPPLE,ShulkerProbe.ENDER_GOLDEN,EnderSupply.TOTEM,ShulkerProbe.ENDER_POTION,4,EnderSupply.FIREWORK,EnderSupply.WIND_CHARGE,7})
            assertTrue(java.util.Arrays.stream(EnderSupply.KINDS).anyMatch(k->k==kind),"ender kinds include "+kind);
    }
    @Test void anImportedReserveBoxCanBeTakenAsItsOwnKind() {
        int[] kit = new int[ShulkerProbe.KINDS];
        int box = EnderSupply.RESERVE_BOX;
        kit[box] = 1;
        assertEquals(box, EnderSupply.due(kit, kind -> 0, kind -> kind == box));
        assertEquals(-1, EnderSupply.due(kit, kind -> 0, kind -> kind == EnderSupply.BLOCK));
        assertEquals(-1, EnderSupply.due(kit, kind -> kind == box ? 1 : 0, kind -> kind == box));
        assertEquals(1, EnderSupply.takes(0, kit[box], new int[]{1, 1}, 1));
    }

    @Test void takesWholeStacksInSlotOrderUntilTheKitAmount() {
        int[] chest=new int[27]; chest[0]=16; chest[3]=16; chest[7]=16;
        assertEquals(1,EnderSupply.takes(2,16,chest,10),"2 + 16 reaches 16: one stack, one over at most");
        assertEquals(2,EnderSupply.takes(0,32,chest,10));
        assertEquals(3,EnderSupply.takes(0,64,chest,10),"the chest runs out first: take what is there");
        assertEquals(0,EnderSupply.takes(16,16,chest,10),"already at the kit amount");
        assertEquals(1,EnderSupply.takes(0,64,chest,1),"no more stacks than the room left");
        assertEquals(0,EnderSupply.takes(0,64,new int[27],10),"nothing of this kind stored");
        int[] potions=new int[27]; for(int i=0;i<6;i++) potions[i]=1;
        assertEquals(4,EnderSupply.takes(0,4,potions,10),"unstackable potions: one click each");
    }
}
