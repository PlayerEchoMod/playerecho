package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InputTick;
import io.github.noncontextual.playerecho.input.InputTable;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;

/**
 * mixin_audit_1120 (1) 第 5 条：FireworkRocketEntityMixin 对每个被自己烟花推着飞的玩家调 InputTick.rocketed。原来用 of() 取输入，
 * 真人用烟花鞘翅飞也被建一份 BotInput 常驻在表里；只该记受控兵（active，不建条目）
 */
public class ElytraRocketInputGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_elytra_rocket_input", structure = "fakesoldiers-gametest:arena", maxTicks = 20)
    public void elytraRocketOnAnUncontrolledPlayerCreatesNoBotInput(GameTestHelper ctx) {
        var player = ctx.makeMockServerPlayerInLevel();
        BotInput.remove(player.getUUID());
        InputTick.rocketed(player);
        boolean created;
        try {
            var f = BotInput.class.getDeclaredField("INPUTS");
            f.setAccessible(true);
            created = ((InputTable<?>) f.get(null)).containsKey(player.getUUID());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        BotInput.remove(player.getUUID());
        ctx.assertTrue(!created, "a rocket boosting a player the mod does not control must not create a BotInput entry for it");
        ctx.succeed();
    }
}
