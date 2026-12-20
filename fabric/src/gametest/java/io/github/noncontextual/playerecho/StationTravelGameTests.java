package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.brain.perception.PearlTeleports;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.Locale;

/** W3-1：驻扎终点经 M0（I9），跨不过去的沟由打分选珍珠 */
public class StationTravelGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_w3_station_pearl", structure="fakesoldiers-gametest:arena_open", maxTicks=700)
    public void stationOverAnOpenGapWithOnePearl(GameTestHelper ctx) {
        class Run implements LeaderPanelGameTests.Scenario {
            boolean spawned, equipped, arrived, m0Pearl;
            int initialTeleports, initialPearls, at;

            void bank(int from, int to) {
                for (int x = from; x <= to; x++) for (int z = 33; z <= 47; z++)
                    ctx.setBlock(new BlockPos(x, 9, z), Blocks.OBSIDIAN);
            }

            @Override public boolean tick(ServerPlayer leader, int tick) {
                var server = ctx.getLevel().getServer();
                var start = ctx.absoluteVec(new Vec3(17.5, 10, 40.5));
                var post = ctx.absoluteVec(new Vec3(42.5, 10, 40.5));
                if (!spawned) {
                    if (tick < 3) return false;
                    SoldierGameTests.arena(ctx, 32);
                    bank(8, 19);
                    bank(33, 58);
                    leader.snapTo(ctx.absoluteVec(new Vec3(10.5, 10, 40.5)));
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), start, -90,
                            TroopFixture.COMMANDER, leader.getUUID(), false), "spawn station soldier");
                    spawned = true;
                    return false;
                }
                var unit = NullArmy.units().values().stream().filter(u -> leader.getUUID().equals(u.owner)).findFirst().orElse(null);
                var actor = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
                if (actor == null) return false;
                if (!equipped) {
                    actor.getInventory().clearContent();
                    actor.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
                    actor.getInventory().setItem(2, new ItemStack(Items.ENDER_PEARL));
                    for (String atom : new String[]{"pearlThrow", "aim", "quickSwap"})
                        unit.habits.profile().override("tier." + atom, 3);
                    initialTeleports = PearlTeleports.count(unit.id);
                    initialPearls = actor.getStats().getValue(Stats.ITEM_USED.get(Items.ENDER_PEARL));
                    LeaderOrderGameTests.say(leader, String.format(Locale.ROOT, "playerecho army order area %.1f %.1f %.1f @all", post.x, post.y, post.z));
                    equipped = true;
                    at = tick;
                }
                int pearls = actor.getStats().getValue(Stats.ITEM_USED.get(Items.ENDER_PEARL)) - initialPearls;
                int teleports = PearlTeleports.count(unit.id) - initialTeleports;
                var goal = io.github.noncontextual.playerecho.brain.control.route.Goals.goalOf(unit);
                arrived |= actor.onGround() && actor.getX() > post.x - 6 && Math.abs(actor.getY() - post.y) < .25;
                var m0 = BrainProbe.of(unit).legacy("shadow.flightIntake.travel.intent", io.github.noncontextual.playerecho.brain.control.route.MoveIntent.class);
                m0Pearl |= m0.ring().stream().anyMatch(e -> e.by() == null && e.chosen() != null && e.chosen().startsWith("PEARL@"));
                if (arrived || tick == at + 560) {
                    String evidence = "goal=" + (goal == null ? null : goal.source()) + " m0Pearl=" + m0Pearl + " pearls=" + pearls + " teleports=" + teleports + " arrived=" + arrived
                            + " x=" + String.format(Locale.ROOT, "%.1f", actor.getX() - post.x) + " alive=" + actor.isAlive();
                    SoldierGameTests.log("AC-W3-STATION-PEARL %s", evidence);
                    ctx.assertTrue(m0Pearl && arrived && pearls == 1 && teleports == 1 && actor.isAlive(), evidence);
                    return true;
                }
                return false;
            }
        }
        LeaderPanelGameTests.run(ctx, "gt_stationpearl", new Run());
    }
}
