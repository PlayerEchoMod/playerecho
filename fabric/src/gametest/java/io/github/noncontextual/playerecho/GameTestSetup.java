package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.GtArmies;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.world.level.gamerules.GameRules;

/** 仅测试服：environment teardown 会把规则重置为默认值，空环境也须保持不刷怪。 */
public final class GameTestSetup implements ModInitializer {
    @Override
    public void onInitialize() {
        GateRestartGameTests.register();
        GlideRestartGameTests.register();
        WorldHandoffGameTests.register();
        StandbyDeploymentReproGameTests.register();
        // 按整数档写的夹具：不加档内小数、mistake.scale = 0（AC-FSK-7，float_skill_design §5）；看失误的测试出兵后自己 override
        io.github.noncontextual.playerecho.brain.assign.TierFrac.testMode = true;
        // 同一批出的兵在同一 tick 一起接管（假人上线 tick 取决于后台线程时序，见 GtArmies.syncJoin）
        GtArmies.syncJoin = true;
        ServerTickEvents.START_SERVER_TICK.register(server -> {
            var rules = server.overworld().getGameRules();
            if (rules.get(GameRules.SPAWN_MOBS)) rules.set(GameRules.SPAWN_MOBS, false, server);
            if (rules.get(GameRules.SPAWN_MONSTERS)) rules.set(GameRules.SPAWN_MONSTERS, false, server);
        });
    }
}
