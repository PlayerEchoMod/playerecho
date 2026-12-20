package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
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

/**
 * W4T-L7b（W4T-L2 删掉「开翼点 = windPeak(1) − 1.5」上限后 MeansTest.glidesNeedWingsAndEdgeGlideCostsNoCharge 的那一条）：
 * 风弹档 3 的锤指挥官带鞘翅 + 风弹（没有烟花、方块、珍珠），跟随站在水平 5 格外、高出 dy 格台面上的首领（台壁在起点前 2.5 格、整面竖直，别的路上不去）。
 * 只量不判：记上没上台、用时、实际最高点、风弹 / 开翼次数与 Primitives.windGlideLine 的预测；判据只有跑完
 */
public class W4TWindUpGameTests {
    static final int BOUND = 500;
    static final Vec3 START = new Vec3(20.5, 1, 40.5);
    static final int WALL_X = 23, SPAN = 5;

    @GameTest(environment = "fakesoldiers-gametest:ac_w4t_wind_up_08", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void windUp08(GameTestHelper ctx) { run(ctx, 8); }

    @GameTest(environment = "fakesoldiers-gametest:ac_w4t_wind_up_10", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void windUp10(GameTestHelper ctx) { run(ctx, 10); }

    @GameTest(environment = "fakesoldiers-gametest:ac_w4t_wind_up_12", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void windUp12(GameTestHelper ctx) { run(ctx, 12); }

    @GameTest(environment = "fakesoldiers-gametest:ac_w4t_wind_up_14", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void windUp14(GameTestHelper ctx) { run(ctx, 14); }

    private static void run(GameTestHelper ctx, int dy) {
        class Run implements LeaderPanelGameTests.Scenario {
            int phase, start = -1, upAt = -1, stable, opens, wind0, winds;
            double peak = Double.NEGATIVE_INFINITY;
            boolean wasGliding, oldTerrain = LeaderArmy.nul().terrain;

            public boolean tick(ServerPlayer leader, int tick) {
                var world = ctx.getLevel();
                var server = world.getServer();
                if (phase == 0) {
                    if (tick < 3) return false;
                    SoldierGameTests.arena(ctx, 42);
                    for (int x = WALL_X; x <= WALL_X + 12; x++) for (int z = 30; z <= 50; z++) for (int y = 1; y <= dy; y++)
                        ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE);
                    LeaderArmy.nul().terrain = false;
                    leader.snapTo(ctx.absoluteVec(new Vec3(START.x + SPAN, START.y + dy, START.z)));
                    ctx.assertTrue(GtFixtures.troop(world, ctx.absoluteVec(START), -90,
                            TroopFixture.COMMANDER, leader.getUUID(), false), "spawn commander");
                    phase = 1;
                    return false;
                }
                var unit = NullArmy.units().values().stream().filter(u -> leader.getUUID().equals(u.owner)).findFirst().orElse(null);
                var p = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
                if (p == null && start >= 0) {
                    SoldierGameTests.log("W4T-WINDUP RESULT dy=%d salt=%d up=false gone=true t%d peak=%.2f", dy, SoldierGameTests.SEED_SALT, tick - start, peak);
                    LeaderArmy.nul().terrain = oldTerrain;
                    return true;
                }
                if (p == null || p.tickCount < 3) return false;
                Vec3 s = ctx.absoluteVec(START), goal = ctx.absoluteVec(new Vec3(START.x + SPAN, START.y + dy, START.z));
                if (leader.position().distanceToSqr(goal) > .0001) leader.snapTo(goal);
                if (phase == 1) {
                    var inv = p.getInventory();
                    inv.clearContent();
                    p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
                    inv.setItem(0, new ItemStack(Items.MACE));
                    inv.setItem(2, new ItemStack(Items.ELYTRA));
                    inv.setItem(4, new ItemStack(Items.WIND_CHARGE, 64));
                    p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                    for (String atom : new String[]{"glide", "firework", "quickSwap", "armorSwap", "windThrow", "aim"})
                        unit.habits.profile().override("tier." + atom, 3);
                    unit.habits.profile().override("idle.style", "stand");
                    // 量的是滑翔能不能上去，不是选不选：鞘翅族偏好压到 1000（FlightTravelGameTests.travel 同口径）
                    unit.habits.profile().override("travel.preferFlight", 1000);
                    unit.habits.profile().override("route.ELYTRA", 1000);
                    p.snapTo(s);
                    p.setYRot(-90);
                    double[] line = Primitives.windGlideLine(SPAN, dy, 3);
                    double linePeak = Double.NEGATIVE_INFINITY;
                    if (line != null) for (double v : line) linePeak = Math.max(linePeak, v);
                    SoldierGameTests.log("W4T-WINDUP table dy=%d salt=%d span=%d ticks=%s linePeak=%s line=%s", dy, SoldierGameTests.SEED_SALT, SPAN,
                            Primitives.windGlideTicks(SPAN, dy, 3), line == null ? "-" : String.format(Locale.ROOT, "%.2f", linePeak), line == null ? "null" : fmt(line));
                    wind0 = p.getStats().getValue(Stats.ITEM_USED.get(Items.WIND_CHARGE));
                    start = tick;
                    phase = 2;
                    return false;
                }
                int age = tick - start;
                Vec3 at = p.position(), rel = ctx.relativeVec(at);
                peak = Math.max(peak, at.y - s.y);
                winds = p.getStats().getValue(Stats.ITEM_USED.get(Items.WIND_CHARGE)) - wind0;
                boolean gl = p.isFallFlying();
                if (gl && !wasGliding) {
                    opens++;
                    SoldierGameTests.log("W4T-WINDUP open dy=%d t%d rel=%s vy=%.2f pitch=%.1f winds=%d", dy, age, fmtV(rel), p.getDeltaMovement().y, p.getXRot(), winds);
                }
                if (!gl && wasGliding) SoldierGameTests.log("W4T-WINDUP close dy=%d t%d rel=%s vy=%.2f", dy, age, fmtV(rel), p.getDeltaMovement().y);
                wasGliding = gl;
                Object why = io.github.noncontextual.playerecho.brain.BrainSystem.why(unit.id);
                if (age % 10 == 0 || !gl && !p.onGround() && age % 2 == 0)
                    SoldierGameTests.log("W4T-WINDUP dy=%d t%d rel=%s vel=%s pitch=%.1f ground=%s glide=%s winds=%d lift=%s route=%s primary=%s why=%s", dy, age, fmtV(rel), fmtV(p.getDeltaMovement()),
                            p.getXRot(), p.onGround(), gl, winds, BrainProbe.of(unit).legacy("shadow.mace.lift.state()", String.class), unit.nav().flightPlanWhy(), BrainProbe.of(unit).primarySkill(), why);
                boolean onTop = p.onGround() && !gl && rel.x >= WALL_X && at.y - s.y >= dy - 0.1;
                if (onTop && upAt < 0) upAt = age;
                stable = onTop ? stable + 1 : 0;
                boolean dead = !p.isAlive();
                if (stable >= 10 || dead || age >= BOUND) {
                    SoldierGameTests.log("W4T-WINDUP RESULT dy=%d salt=%d up=%s ticks=%d peak=%.2f winds=%d opens=%d dead=%s end=%s tableTicks=%s",
                            dy, SoldierGameTests.SEED_SALT, upAt >= 0, upAt, peak, winds, opens, dead, fmtV(rel), Primitives.windGlideTicks(SPAN, dy, 3));
                    LeaderArmy.nul().terrain = oldTerrain;
                    return true;
                }
                return false;
            }
        }
        LeaderPanelGameTests.run(ctx, "gt_w4t_windup" + dy, new Run());
    }

    private static String fmt(double[] a) {
        StringBuilder b = new StringBuilder();
        for (double v : a) b.append(b.isEmpty() ? "" : ",").append(String.format(Locale.ROOT, "%.2f", v));
        return b.toString();
    }

    private static String fmtV(Vec3 v) {
        return String.format(Locale.ROOT, "(%.2f,%.2f,%.2f)", v.x, v.y, v.z);
    }
}
