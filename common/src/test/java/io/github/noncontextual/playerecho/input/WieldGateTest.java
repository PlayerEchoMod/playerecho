package io.github.noncontextual.playerecho.input;

import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** P1217e：左键单击执行时主手不是出手捆要的东西就不挥；没写要什么也不拿食物挥 */
class WieldGateTest {
    static final io.github.noncontextual.playerecho.brain.core.IntentOwner OWNER = new io.github.noncontextual.playerecho.brain.core.IntentOwner() {
        public io.github.noncontextual.playerecho.brain.core.Band band() { return io.github.noncontextual.playerecho.brain.core.Band.values()[0]; }
        public int regOrder() { return 0; }
        public void denied(Intent intent) {}
    };

    @BeforeAll
    static void boot() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @Test
    void aMaceBundleNeedsTheMaceInHand() {
        // 剑 / 斧按物品标签判，标签只在世界加载后绑定，这里用不靠标签的重锤；剑的那一下在 GameTest 里看
        var gate = InputWriter.wields(Intent.of(OWNER).put(Channel.MOUSE_L, Button.CLICK).put(Channel.HOTBAR, "#mace"));
        assertTrue(gate.ok().test(new ItemStack(Items.MACE)));
        assertFalse(gate.ok().test(new ItemStack(Items.ENCHANTED_GOLDEN_APPLE)), "still on the apple after eating");
        assertFalse(gate.ok().test(ItemStack.EMPTY));
    }

    @Test
    void aFoodSelectorIsNotAWeaponClass() {
        var gate = InputWriter.wields(Intent.of(OWNER).put(Channel.MOUSE_L, Button.CLICK).put(Channel.HOTBAR, "#heal"));
        assertFalse(gate.ok().test(new ItemStack(Items.GOLDEN_APPLE)));
        assertTrue(gate.ok().test(new ItemStack(Items.MACE)));
    }

    @Test
    void noDeclaredHandStillNeverSwingsFood() {
        var gate = InputWriter.wields(Intent.of(OWNER).put(Channel.MOUSE_L, Button.CLICK));
        assertFalse(gate.ok().test(new ItemStack(Items.ENCHANTED_GOLDEN_APPLE)));
        assertFalse(gate.ok().test(new ItemStack(Items.COOKED_BEEF)));
        assertTrue(gate.ok().test(new ItemStack(Items.MACE)));
        assertTrue(gate.ok().test(ItemStack.EMPTY), "bare fist");
    }
}
