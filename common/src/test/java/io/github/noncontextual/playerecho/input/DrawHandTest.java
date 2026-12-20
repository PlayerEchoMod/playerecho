package io.github.noncontextual.playerecho.input;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import net.minecraft.world.InteractionHand;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** P-121 的受管蓄力认手：副手激流（主手锤）也算受管，没人要时换手收掉，不松右键放出去 */
class DrawHandTest {
    @Test
    void offhandRiptideUnderAMaceIsManaged() {
        assertEquals(InteractionHand.OFF_HAND, BotInput.drawHand(ItemIds.TRIDENT, "minecraft:mace", ItemIds.TRIDENT));
    }

    @Test
    void mainHandWinsWhenBothHandsHoldIt() {
        assertEquals(InteractionHand.MAIN_HAND, BotInput.drawHand(ItemIds.TRIDENT, ItemIds.TRIDENT, ItemIds.TRIDENT));
        assertEquals(InteractionHand.MAIN_HAND, BotInput.drawHand(ItemIds.BOW, ItemIds.BOW, null));
    }

    @Test
    void noRequestOrNeitherHandIsUnmanaged() {
        assertNull(BotInput.drawHand(null, ItemIds.BOW, null));
        assertNull(BotInput.drawHand(ItemIds.TRIDENT, "minecraft:mace", ItemIds.TOTEM));
    }
}
