package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.MacePack;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;

/** B3-1（o11_batch3_interfaces §B3-1）：30 兵飞同一首领，落脚格两两不同 */
public class LandingSpreadGameTests {
    static final int N = 30;
    static final double ARRIVED = 12;
    static final int STAY = 20;

    @GameTest(environment = "fakesoldiers-gametest:ac_landing_spread_30", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2000)
    public void thirtyFlyersLandOnDistinctCells(GameTestHelper ctx) {
        class Run implements LeaderPanelGameTests.Scenario {
            boolean spawned;
            int equipped = -1, shared, settled;
            final Map<UUID, BlockPos> planned = new HashMap<>();
            final java.util.Set<UUID> glided = new HashSet<>();

            public boolean tick(ServerPlayer leader, int tick) {
                var world = ctx.getLevel();
                var server = world.getServer();
                Vec3 at = ctx.absoluteVec(new Vec3(8.5, 1, 8.5));
                if (!spawned) {
                    if (tick < 3) return false;
                    SoldierGameTests.arena(ctx, 36);
                    leader.snapTo(at);
                    for (int i = 0; i < N; i++) {
                        double a = Math.PI / 2 * (i + 0.5) / N, r = 54 + (i % 3) * 4;
                        Vec3 from = ctx.absoluteVec(new Vec3(8.5 + Math.cos(a) * r, 1, 8.5 + Math.sin(a) * r));
                        ctx.assertTrue(GtFixtures.troop(world, from, (float) Math.toDegrees(a) + 90,
                                i % 2 == 0 ? TroopFixture.COMMANDER : TroopFixture.WRAITH, leader.getUUID(), false), "spawn flyer " + i);
                    }
                    spawned = true;
                    return false;
                }
                if (leader.position().distanceToSqr(at) > 1e-4) leader.snapTo(at);
                var units = NullArmy.units().values().stream().filter(u -> leader.getUUID().equals(u.owner)).toList();
                if (units.size() < N && equipped < 0) return false;
                ctx.assertTrue(units.size() == N, "expected " + N + " flyers, got " + units.size());
                if (equipped < 0) {
                    for (var unit : units) {
                        var actor = server.getPlayerList().getPlayer(unit.id);
                        if (actor == null) return false;
                    }
                    for (var unit : units) {
                        var actor = server.getPlayerList().getPlayer(unit.id);
                        GtFixtures.landingFormation(actor);
                        actor.getInventory().clearContent();
                        actor.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.ELYTRA));
                        actor.getInventory().setItem(2, new ItemStack(Items.FIREWORK_ROCKET, 64));
                        for (String atom : new String[]{"glide", "firework", "armorSwap", "quickSwap"}) unit.habits.profile().override("tier." + atom, 3);
                        unit.habits.profile().override("travel.preferFlight", 1000);
                        unit.habits.profile().override("route.ELYTRA", 1000);
                        unit.habits.profile().override("travel.windLaunch", 0);
                        // stand 仍会随机起跳，不能让到达后的空闲动作重置全队的落地计时。
                        unit.habits.profile().override("idle.fidgetScale", 0);
                    }
                    equipped = tick;
                    return false;
                }
                int arrived = 0;
                Map<BlockPos, UUID> flying = new HashMap<>();
                for (var unit : units) {
                    var actor = server.getPlayerList().getPlayer(unit.id);
                    ctx.assertTrue(actor != null, "missing flyer " + unit.id);
                    if (actor.isFallFlying()) glided.add(unit.id);
                    ctx.assertTrue(actor.isAlive(), "flyer survived: " + actor.getName().getString());
                    var mace = BrainProbe.of(unit).legacy("shadow.mace", MacePack.class);
                    if (mace.lift.routing() && !mace.snap.lift.route.isEmpty() && mace.snap.tick >= server.getTickCount() - 1) {
                        var end = mace.snap.lift.route.getLast();
                        BlockPos cell = BlockPos.containing(end.x(), end.y() - 0.001, end.z());
                        planned.put(unit.id, cell);
                        UUID other = flying.put(cell, unit.id);
                        if (other != null && shared++ < 8) SoldierGameTests.log("AC-LANDING-SPREAD shared t=%d now=%d cell=%s %s(hold %s) %s(hold %s)", tick, server.getTickCount(), ctx.relativePos(cell),
                                actor.getName().getString(), held(ctx, unit.id), server.getPlayerList().getPlayer(other).getName().getString(), held(ctx, other));
                    }
                    boolean down = actor.onGround() && !actor.isFallFlying() && !mace.lift.active() && Math.hypot(actor.getX() - at.x, actor.getZ() - at.z) <= ARRIVED;
                    if (down && glided.contains(unit.id) && planned.containsKey(unit.id)) arrived++;
                }
                settled = arrived == N ? settled + 1 : 0;
                if (settled < STAY && tick - equipped < 1800) return false;
                int distinct = new HashSet<>(planned.values()).size();
                SoldierGameTests.log("AC-LANDING-SPREAD flew=%d/%d distinctPlanned=%d arrived=%d shared=%d elapsed=%d settled=%d",
                        glided.size(), N, distinct, arrived, shared, tick - equipped, settled);
                ctx.assertTrue(shared == 0, "flyers in the air share a landing cell: " + shared);
                ctx.assertTrue(planned.size() == N, "every flyer planned a landing: " + planned.size() + "/" + N);
                ctx.assertTrue(distinct == N, "distinct landing plans: " + distinct + "/" + N);
                ctx.assertTrue(glided.size() == N, "every flyer glided: " + glided.size() + "/" + N);
                ctx.assertTrue(settled >= STAY, "stable landing: " + settled + "/" + STAY + " ticks, arrived " + arrived + "/" + N);
                return true;
            }
        }
        LeaderPanelGameTests.run(ctx, "gt_land_30", new Run());
    }

    private static String held(GameTestHelper ctx, UUID who) {
        var r = io.github.noncontextual.playerecho.brain.control.route.Reservations.get();
        var h = r.holdOf(who, io.github.noncontextual.playerecho.brain.control.route.Reservations.Kind.LANDING, ctx.getLevel().getServer().getTickCount());
        if (h == null) return "-";
        long c = h.res.cell();
        return ctx.relativePos(new BlockPos(r.unpackX(c), r.unpackY(c), r.unpackZ(c))) + "@" + h.since;
    }
}
