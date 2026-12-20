package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/**
 * 坠落时先换图腾（作者 11-14「小兵搭路摔下去都不换图腾」）：满血的兵从 45 格高掉下来，副手是盾、图腾在背包里，落地前图腾要到副手、落地后活着。
 * 对照：关掉开关时整段下落图腾都不在手上
 */
public class TotemFallGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_totem_fall", structure = "fakesoldiers-gametest:arena", maxTicks = 900)
    public void aFallingSoldierPutsTheTotemInItsOffHandBeforeLanding(GameTestHelper ctx) {
        int[] phase = {0}, at = {0}, round = {0}, held = {0, 0}, used = {0};
        boolean[] alive = {false, false};
        String[] name = {null};
        boolean before = io.github.noncontextual.playerecho.brain.skill.reflex.TotemSwap.ON_FALL;
        LeaderPanelGameTests.run(ctx, "gt_totem_fall", (leader, tick) -> {
            if (tick < 3) return false;
            var world = ctx.getLevel();
            var server = world.getServer();
            try {
                if (phase[0] == 0) {
                    ctx.assertTrue(GtFixtures.troop(world, ctx.absoluteVec(new Vec3(20.5, 1, 20.5)), 0,
                            TroopFixture.SOLDIER, leader.getUUID(), true, 4), "staged spawn");
                    name[0] = BotSpawning.lastSpawned;
                    phase[0] = 1;
                    return false;
                }
                var p = server.getPlayerList().getPlayerByName(name[0]);
                if (phase[0] == 1) {
                    if (p == null || p.tickCount < 5) return false;
                    ctx.assertTrue(BotSpawning.release(server, name[0], world, ctx.absoluteVec(new Vec3(20.5, 1, 20.5)), 0, null), "release");
                    NullArmy.unitOf(p).habits.profile().override("offhand.default", "shield");
                    phase[0] = 2;
                    at[0] = tick;
                    return false;
                }
                if (phase[0] == 2) {
                    if (tick - at[0] < 20) return false;
                    // 一轮：0 = 关着开关（对照），1 = 开着
                    io.github.noncontextual.playerecho.brain.skill.reflex.TotemSwap.ON_FALL = round[0] == 1;
                    p.getInventory().clearContent();
                    p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
                    p.getInventory().setItem(0, new ItemStack(Items.NETHERITE_SWORD));
                    p.getInventory().setItem(20, new ItemStack(Items.TOTEM_OF_UNDYING));
                    p.setHealth(p.getMaxHealth());
                    used[0] = p.getStats().getValue(Stats.ITEM_USED.get(Items.TOTEM_OF_UNDYING));
                    Vec3 top = ctx.absoluteVec(new Vec3(20.5, 46, 20.5));
                    p.teleportTo(world, top.x, top.y, top.z, java.util.Set.of(), 0, 0, false);
                    p.setDeltaMovement(Vec3.ZERO);
                    p.fallDistance = 0;
                    held[round[0]] = 0;
                    at[0] = tick;
                    phase[0] = 3;
                    return false;
                }
                // 下落中：数图腾在副手的 tick；落地（或死了）后记结果
                if (phase[0] == 3) {
                    boolean landed = p == null || !p.isAlive() || p.onGround() && tick - at[0] > 10;
                    if (!landed) {
                        if (p.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) held[round[0]]++;
                        ctx.assertTrue(tick - at[0] < 200, "the soldier never landed");
                        return false;
                    }
                    // 落地那一 tick 伤害还没结算完：等 10 tick 再看死活
                    at[0] = tick;
                    phase[0] = 4;
                    return false;
                }
                if (tick - at[0] < 10) return false;
                alive[round[0]] = p != null && p.isAlive();
                boolean popped = p != null && p.getStats().getValue(Stats.ITEM_USED.get(Items.TOTEM_OF_UNDYING)) > used[0];
                SoldierGameTests.log("TOTEM-FALL round %d switch=%s: totem in the off hand for %d ticks of the fall, popped=%s, alive=%s", round[0], round[0] == 1, held[round[0]], popped, alive[round[0]]);
                if (round[0] == 0) {
                    ctx.assertTrue(held[0] == 0, "control: with the switch off the totem stays in the pack during the fall (held " + held[0] + " ticks)");
                    if (!alive[0]) {
                        // 对照里摔死了：换一名兵跑第二轮
                        ctx.assertTrue(GtFixtures.troop(world, ctx.absoluteVec(new Vec3(20.5, 1, 20.5)), 0,
                                TroopFixture.SOLDIER, leader.getUUID(), true, 4), "second soldier");
                        name[0] = BotSpawning.lastSpawned;
                        round[0] = 1;
                        phase[0] = 1;
                        return false;
                    }
                    round[0] = 1;
                    phase[0] = 2;
                    at[0] = tick;
                    return false;
                }
                ctx.assertTrue(held[1] > 0, "the totem must be in the off hand before landing");
                ctx.assertTrue(popped && alive[1], "the soldier must survive the fall on its totem: popped=" + popped + " alive=" + alive[1]);
                io.github.noncontextual.playerecho.brain.skill.reflex.TotemSwap.ON_FALL = before;
                return true;
            } catch (RuntimeException failed) {
                io.github.noncontextual.playerecho.brain.skill.reflex.TotemSwap.ON_FALL = before;
                throw failed;
            }
        });
    }
}
