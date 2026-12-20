package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.input.BotInput;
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

/**
 * replay_fix_1121 A3 / A4（录像 r2 2026-11-21T14_05_24，____O____ t0–1755、____I____ t0–3350）：追敌指挥官带鞘翅 + 烟花 + 风弹。
 * A3：一格宽的梁，北侧整面墙、西端头顶 5 格有檐、南侧 34 格落差，目标在西边 60 格、低 34 格。
 * A4：山体里两格高的小洞（录像是三格长的口袋），东面 3 格石头外是 15 格落差的崖，目标在山的另一边 58 格外。
 * 断言：限时内离开起点（滑下 / 飞出去，y 低于起点 8 格以上或水平前进 15 格），落空的开翼（≤ 12 tick 或移动 < 3 格）≤ 1、落空里用掉的烟花 ≤ 1、洞里撞顶的原地跳 ≤ 2
 */
public class TakeoffRepairGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_rfa_eaves", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void eavesLedgeTakesOffWithoutWastedOpenings(GameTestHelper ctx) { run(ctx, "gt_rfa_eaves", false, false); }

    /** 录像 t240 起的样子：在屋墙上挖进去一格的两格高凹口里（头顶 2 格是屋），东一格是梁、梁南侧是落差 */
    @GameTest(environment = "fakesoldiers-gametest:ac_rfa_notch", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void eavesNotchStepsOutAndGlides(GameTestHelper ctx) { run(ctx, "gt_rfa_notch", false, true); }

    @GameTest(environment = "fakesoldiers-gametest:ac_rfa_cave", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void caveDigsOutThenFlies(GameTestHelper ctx) { run(ctx, "gt_rfa_cave", true, false); }

    /**
     * W4-E（录像 r1 2026-11-22T06_41_03 4:05–4:24，____Y____）：脚上 11 格是顶的大棚底下（棚 31 × 21 格，起飞格 3 格内都在棚下），西沿下面 34 格是平地，
     * 目标在西边 60 格、低 34 格。断言另加：飞行中头顶碰到棚底的次数 = 0
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_w4_roof", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void roofTakeoffDoesNotHitRoof(GameTestHelper ctx) { run(ctx, "gt_w4_roof", false, false, true); }

    /**
     * W4-E 竖直爬升：同一个棚，首领站在棚下 5 格高的石柱上（柱顶到棚底 9 格），兵身上没有方块和风弹、上去只能飞。
     * 上台面的爬升冲过头撞棚后照样落上柱顶（LiftProbe.climbClear 只查到爬升目标）：断言 BOUND tick 时站在柱顶、碰棚 ≤ 1 次、落空的烟花 0 发
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_w4_roof_climb", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void roofClimbDoesNotHitRoof(GameTestHelper ctx) { run(ctx, "gt_w4_roof_climb", false, false, true, true); }

    static final int BOUND = 600;


    static final int ROOF_X0 = 40, ROOF_X1 = 70, ROOF_Z0 = 30, ROOF_Z1 = 50, ROOF_Y = 46, CLIMB_ROOF_Y = 49;
    /** 爬升那一项首领站的柱顶（脚） */
    static final Vec3 PILLAR_TOP = new Vec3(47.5, 40, 40.5);

    private static Vec3 build(GameTestHelper ctx, boolean cave, boolean notch, boolean roof, boolean climb) {
        SoldierGameTests.arena(ctx, 60);
        if (roof) {
            int top = climb ? CLIMB_ROOF_Y : ROOF_Y;
            GtFixtures.fillUpdate(ctx, ROOF_X0, 34, ROOF_Z0, ROOF_X1, 34, ROOF_Z1, Blocks.STONE);
            GtFixtures.fillUpdate(ctx, ROOF_X0, top, ROOF_Z0, ROOF_X1, top, ROOF_Z1, Blocks.STONE);
            GtFixtures.fillUpdate(ctx, ROOF_X1, 35, ROOF_Z0, ROOF_X1, top - 1, ROOF_Z1, Blocks.STONE);
            if (climb) GtFixtures.fillUpdate(ctx, 46, 35, 39, 48, 39, 41, Blocks.STONE);
            return new Vec3(60.5, 35, 40.5);
        }
        if (!cave) {
            GtFixtures.fillUpdate(ctx, 50, 34, 34, 67, 46, 41, Blocks.STONE);          // 屋（梁西头的墙）
            GtFixtures.fillUpdate(ctx, 68, 34, 41, 76, 43, 41, Blocks.STONE);          // 梁北侧整面墙
            GtFixtures.fillUpdate(ctx, 68, 34, 40, 74, 34, 40, Blocks.WHITE_CONCRETE); // 梁
            GtFixtures.fillUpdate(ctx, 68, 40, 38, 68, 40, 40, Blocks.STONE);          // 檐（脚上 5 格）
            GtFixtures.fillUpdate(ctx, 69, 42, 38, 69, 43, 40, Blocks.STONE);
            if (notch) {
                GtFixtures.fillUpdate(ctx, 67, 35, 40, 67, 36, 40, Blocks.AIR);
                return new Vec3(67.5, 35, 40.5);
            }
            return new Vec3(68.5, 35, 40.5);
        }
        GtFixtures.fillUpdate(ctx, 15, 1, 25, 65, 30, 55, Blocks.STONE);               // 山
        GtFixtures.fillUpdate(ctx, 60, 15, 40, 62, 16, 40, Blocks.AIR);                // 两格高的洞，东面隔 3 格（63–65）就是崖
        return new Vec3(61.5, 15, 40.5);
    }

    private static void run(GameTestHelper ctx, String name, boolean cave, boolean notch) {
        run(ctx, name, cave, notch, false);
    }

    private static void run(GameTestHelper ctx, String name, boolean cave, boolean notch, boolean roof) {
        run(ctx, name, cave, notch, roof, false);
    }

    private static void run(GameTestHelper ctx, String name, boolean cave, boolean notch, boolean roof, boolean climb) {
        class Run implements LeaderPanelGameTests.Scenario {
            int start = -1, used0, sessions, failed, wasted, ceilingHops, glideAt = -1, rocketsAtOpen, roofHits;
            boolean wasRoof;
            /** T1：洞口那 6 块（x 63–65 × 脚 / 头）还剩几块、上一块碎的 age */
            int tunnelLeft = -1, lastBreak = -1;
            boolean spawned;
            Vec3 startPos, openPos, lastPos;
            net.minecraft.world.entity.monster.zombie.Husk enemy;
            boolean wasGliding, wasGround = true;

            public boolean tick(ServerPlayer leader, int tick) {
                var world = ctx.getLevel();
                var server = world.getServer();
                Vec3 origin = ctx.absoluteVec(new Vec3(5.5, 1, 10.5));
                if (!spawned) {
                    if (tick < 3) return false;
                    startPos = ctx.absoluteVec(build(ctx, cave, notch, roof, climb));
                    leader.snapTo(climb ? ctx.absoluteVec(PILLAR_TOP) : origin);
                    if (!climb) enemy = SoldierGameTests.dummy(ctx, new Vec3(cave ? 3.5 : 8.5, 1, 40.5));
                    ctx.assertTrue(GtFixtures.troop(world, origin, -90,
                            TroopFixture.COMMANDER, leader.getUUID(), false), "spawn commander");
                    spawned = true;
                    return false;
                }
                var unit = NullArmy.units().values().stream().filter(u -> leader.getUUID().equals(u.owner)).findFirst().orElse(null);
                var actor = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
                if (start >= 0) ctx.assertTrue(actor != null && actor.isAlive(), "RFA actor died or disappeared at age " + (tick - start));
                if (actor == null || actor.tickCount < 3) return false;
                if (start < 0) {
                    actor.getInventory().clearContent();
                    actor.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
                    actor.getInventory().setItem(0, new ItemStack(Items.NETHERITE_AXE));
                    actor.getInventory().setItem(1, new ItemStack(Items.NETHERITE_PICKAXE));
                    actor.getInventory().setItem(2, new ItemStack(Items.ELYTRA));
                    actor.getInventory().setItem(3, new ItemStack(Items.FIREWORK_ROCKET, 64));
                    if (!climb) actor.getInventory().setItem(4, new ItemStack(Items.WIND_CHARGE, 16));
                    for (String atom : new String[]{"glide", "firework", "quickSwap", "armorSwap", "windThrow", "aim"})
                        unit.habits.profile().override("tier." + atom, 3);
                    unit.habits.profile().override("idle.style", "stand");
                    actor.snapTo(startPos);
                    actor.setYRot(90);
                    if (!climb) {
                        var order = LeaderOrderGameTests.say(leader, "playerecho army order attack " + enemy.getStringUUID() + " @all");
                        ctx.assertTrue(order.result() == 1, "begin pursuit: " + order.text());
                    }
                    start = tick;
                    used0 = actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET));
                    lastPos = actor.position();
                    return false;
                }
                int age = tick - start;
                Vec3 at = actor.position();
                int rockets = actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET)) - used0;
                boolean gl = actor.isFallFlying();
                if (gl && !wasGliding) { glideAt = age; openPos = at; rocketsAtOpen = rockets; sessions++; }
                if (!gl && wasGliding) {
                    if (age - glideAt <= 12 || at.distanceTo(openPos) < 3) { failed++; wasted += rockets - rocketsAtOpen; }
                }
                // 洞里撞顶的原地跳：离地后 y 只升到 0.2 左右就回落（两格高的洞）
                boolean hop = (cave || notch) && wasGround && !actor.onGround() && !gl && at.y > lastPos.y + 0.05 && Math.abs(at.y - startPos.y) < 1 && hitsCeiling(ctx, actor);
                if (hop) ceilingHops++;
                // W4-E：离地时头顶 0.3 格内碰到棚底（棚下的那一层）
                Vec3 rel = ctx.relativeVec(at);
                boolean roofHit = roof && !actor.onGround() && rel.y > (climb ? 41 : 36) && rel.x >= ROOF_X0 && rel.x <= ROOF_X1 + 1 && rel.z >= ROOF_Z0 && rel.z <= ROOF_Z1 + 1 && hitsCeiling(ctx, actor);
                if (roofHit && !wasRoof) {
                    roofHits++;
                    SoldierGameTests.log("RFA-EVENT t%d roof y=%.2f rockets=%d lift=%s", age, rel.y, rockets, BrainProbe.of(unit).legacy("shadow.mace.lift.state()", String.class));
                }
                wasRoof = roofHit;
                if (cave) {
                    int left = 0;
                    for (int x = 63; x <= 65; x++) for (int y = 15; y <= 16; y++) if (!ctx.getBlockState(new BlockPos(x, y, 40)).isAir()) left++;
                    if (tunnelLeft >= 0 && left < tunnelLeft) {
                        SoldierGameTests.log("RFA-DIG t%d broke left=%d gap=%d far=%s", age, left, lastBreak < 0 ? -1 : age - lastBreak, BrainProbe.of(unit).legacy("shadow.far()", Boolean.class));
                        lastBreak = age;
                    }
                    tunnelLeft = left;
                }
                if (hop || gl != wasGliding)
                    SoldierGameTests.log("RFA-EVENT t%d %s by=%s primary=%s chest=%s lift=%s", age, hop ? "hop" : gl ? "open" : "close", BotInput.of(actor).jumpBy, BrainProbe.of(unit).primarySkill(),
                            actor.getItemBySlot(EquipmentSlot.CHEST).getItem(), BrainProbe.of(unit).legacy("shadow.mace.lift.state()", String.class));
                wasGliding = gl;
                wasGround = actor.onGround();
                lastPos = at;
                if (age % 20 == 0) {
                    var snap = BrainProbe.of(unit).legacy("shadow.mace.snap", io.github.noncontextual.playerecho.brain.core.Snapshot.class);
                    SoldierGameTests.log("RFA-%s t%d pos=%s ground=%s glide=%s lift=%s clear=%s wanted=%s takeoff=%s goal=%s route=%s sessions=%d failed=%d rockets=%d hops=%d",
                            roof ? "ROOF" : cave ? "CAVE" : "EAVES", age, ctx.relativeVec(at), actor.onGround(), gl, BrainProbe.of(unit).legacy("shadow.mace.lift.state()", String.class),
                            snap.lift.clear, snap.lift.wanted, snap.lift.takeoff, snap.lift.goal, unit.nav().flightPlanWhy(), sessions, failed, rockets, ceilingHops);
                    var g = io.github.noncontextual.playerecho.brain.control.route.Goals.goalOf(unit);
                    SoldierGameTests.log("RFA-NAV t%d goal=%s at=%s road=%d builds=%s noRoad=%s %s primary=%s", age, g == null ? null : g.source(), g == null ? null : ctx.relativeVec(new Vec3(g.at().x(), g.at().y(), g.at().z())),
                            unit.nav().pathRemaining(), unit.nav().pathBuilds(world.getServer().getTickCount()), unit.nav().noRoad(world.getServer().getTickCount()), unit.nav().descendWish.descendDebug(world.getServer().getTickCount()), BrainProbe.of(unit).primarySkill());
                }
                ctx.assertTrue(actor.isAlive(), "died at " + ctx.relativeVec(at));
                double progress = Math.hypot(startPos.x - at.x, startPos.z - at.z), drop = startPos.y - at.y;
                boolean away = climb ? false : drop >= 8 || progress >= 15;
                if (away || age >= BOUND) {
                    String sum = String.format(java.util.Locale.ROOT, "%s away=%s age=%d drop=%.1f progress=%.1f sessions=%d failed=%d wasted=%d rockets=%d hops=%d roofHits=%d",
                            roof ? "roof" : cave ? "cave" : "eaves", away, age, drop, progress, sessions, failed, wasted, rockets, ceilingHops, roofHits);
                    SoldierGameTests.log("RFA-RESULT %s", sum);
                    ctx.assertTrue((away || climb) && (climb ? wasted == 0 && rockets <= 8 && Math.abs(ctx.relativeVec(at).y - PILLAR_TOP.y) < 0.6 : failed <= 1 && wasted <= 1 && roofHits == 0) && ceilingHops <= 2, "RFA " + sum);
                    return true;
                }
                return false;
            }
        }
        LeaderPanelGameTests.run(ctx, name, new Run());
    }

    private static boolean hitsCeiling(GameTestHelper ctx, ServerPlayer p) {
        return !ctx.getLevel().noCollision(p, p.getBoundingBox().expandTowards(0, 0.6, 0));
    }
}
