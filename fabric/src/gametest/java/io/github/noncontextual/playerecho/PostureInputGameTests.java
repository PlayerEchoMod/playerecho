package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InputTick;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.brain.core.Ceremony;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public class PostureInputGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_posture_off_inputs", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void explicitOffGatesFinalPacketsAndDefaultRestoresKeys(GameTestHelper ctx) {
        var army = LeaderArmy.nul();
        var old = army.ceremoniesCopy();
        var oldState = army.squads[Squad.POOL_SOLDIER].state;
        int[] phase = {0};
        List<String> names = new ArrayList<>();
        List<BotUnit> units = new ArrayList<>();
        Runnable restore = () -> {
            army.ceremonies(old);
            army.squads[Squad.POOL_SOLDIER].state = oldState;
            WorldState.save();
        };
        LeaderPanelGameTests.run(ctx, "gt_posture_input", (owner, tick) -> {
            try {
                ctx.assertTrue(tick < 280, "posture input phase " + phase[0] + " must finish");
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    names.addAll(CeremonyOwnerRulingsGameTests.spawn(ctx, owner, 1));
                    phase[0] = 1;
                    return false;
                }
                var actors = CeremonyOwnerRulingsGameTests.actors(ctx, names, units);
                if (actors == null || tick < 60) return false;
                var p = actors.getFirst();
                var unit = units.getFirst();
                var input = BotInput.of(p);
                if (phase[0] == 1) {
                    for (int x = 21; x <= 24; x++) for (int z = 24; z <= 27; z++) for (int y = 1; y <= 5; y++)
                        ctx.setBlock(new BlockPos(x, y, z), Blocks.WATER);
                    var at = ctx.absoluteVec(new Vec3(22.5, 1, 25.5));
                    p.teleportTo(ctx.getLevel(), at.x, at.y, at.z, Set.of(), 0, 0, false);
                    p.setDeltaMovement(Vec3.ZERO);
                    army.squads[Squad.POOL_SOLDIER].state = new UnitOrders.State("ceasefire", new UnitOrders.Order("stand", null, null, 0), null);
                    CeremonyOwnerRulingsGameTests.ceremony(ctx, owner, "posture", Squad.token(LeaderArmy.ROOT_KEYED, Squad.POOL_SOLDIER), "jump", "off", "crouch", "off");
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    if (!p.isUnderWater() || unit.posture().jump() != Ceremony.Jump.OFF || unit.posture().crouch() != Ceremony.Crouch.OFF) return false;
                    input.release(p);
                    int before = input.surfaceJumps;
                    InputTick.beforeTick(p); InputTick.afterTick(p);
                    ctx.assertTrue(input.surfaceJumps > before, "actual underwater auto-surface glue must have attempted a jump");
                    ctx.assertTrue(!p.getLastClientInput().jump() && !p.getLastClientInput().shift() && !p.isShiftKeyDown(), "OFF must constrain final vanilla movement packets, including automatic swim jumps");
                    phase[0] = 3;
                    return false;
                }
                if (phase[0] == 3) {
                    input.release(p);
                    input.jump = input.sneak = true;
                    InputTick.beforeTick(p); InputTick.afterTick(p);
                    ctx.assertTrue(!p.getLastClientInput().jump() && !p.getLastClientInput().shift(), "explicit input requests cannot override OFF");
                    CeremonyOwnerRulingsGameTests.ceremony(ctx, owner, "posture", Squad.token(LeaderArmy.ROOT_KEYED, Squad.POOL_SOLDIER), "jump", "default", "crouch", "default");
                    phase[0] = 4;
                    return false;
                }
                if (phase[0] == 4) {
                    if (unit.posture().jump() != Ceremony.Jump.DEFAULT || unit.posture().crouch() != Ceremony.Crouch.DEFAULT || !p.isUnderWater()) return false;
                    input.release(p);
                    InputTick.beforeTick(p); InputTick.afterTick(p);
                    ctx.assertTrue(p.getLastClientInput().jump(), "default restores automatic surfacing");
                    phase[0] = 5;
                    return false;
                }
                input.release(p);
                input.sneak = true;
                InputTick.beforeTick(p); InputTick.afterTick(p);
                ctx.assertTrue(p.getLastClientInput().shift() && p.isShiftKeyDown(), "default restores ordinary sneak input");
                restore.run();
                return true;
            } catch (RuntimeException | Error e) {
                restore.run();
                throw e;
            }
        });
    }
}
