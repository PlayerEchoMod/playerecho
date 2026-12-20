package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.core.Ceremony;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.Set;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/**
 * R1126 H3 / H4：烟花弩齐射按支算爆点（命中目标 / 第一块方块 / 寿命到），自己人按开火时速度外推，射手本人进风险。真将军、原版装填与发射；
 * 将军钉在原地（只量开不开火），容忍度 allyRisk 钉 0（有任何风险就不射），首领当那名「自己人」。
 * 每项先量「有风险时不射」（200 tick 里不开火且看到过风险暂停），再撤掉风险、要求真打出一发（证明暂停是风险造成的）
 */
public class VolleyBurstGameTests {
    enum Mode { WALL, RUNNER, SELF }

    /** H3 场景一（13:25 份 01:36）：侧支没中目标，撞在目标后 10 格的墙上炸；墙边站着自己人（离目标 > 5 格，旧算法只看目标后 5 格） */
    @GameTest(environment = "fakesoldiers-gametest:ac_volley_burst_wall", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void sideRocketBurstAtTheWallBehindTheTargetHoldsFire(GameTestHelper ctx) {
        run(ctx, Mode.WALL);
    }

    /** H3 场景二（13:40 份 01:01）：自己人开火时离目标 5.1–7.8 格、正冲向目标，爆炸那一 tick 已在 5 格内 */
    @GameTest(environment = "fakesoldiers-gametest:ac_volley_burst_runner", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void allyRunningIntoTheTargetBlastHoldsFire(GameTestHelper ctx) {
        run(ctx, Mode.RUNNER);
    }

    /** H4（13:25 份 01:07 / 01:28 / 01:31）：射手前 1.5 格一排下半砖（低于视线、高于烟花出膛点），出膛就炸 */
    @GameTest(environment = "fakesoldiers-gametest:ac_volley_burst_self", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void blockInFrontOfTheMuzzleHoldsFire(GameTestHelper ctx) {
        run(ctx, Mode.SELF);
    }

    static final double Z = 16.5, HOME_X = 8.5, FOE_X = 24.5, WALL_X = 35;

    private static void run(GameTestHelper ctx, Mode mode) {
        var army = LeaderArmy.nul();
        var original = army.ceremoniesCopy();
        String[] name = {null};
        int[] phase = {0}, since = {0}, usedBase = {0}, holds = {0}, run = {0};
        Husk[] target = {null};
        LeaderPanelGameTests.run(ctx, "gt_vb_" + mode.name().toLowerCase(java.util.Locale.ROOT), (leader, tick) -> {
            try {
                var world = ctx.getLevel();
                var server = world.getServer();
                ctx.assertTrue(tick < 1300, "volley burst fixture did not finish: mode=" + mode + " phase=" + phase[0]);
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    for (int x = 0; x < 48; x++)
                        for (int z = 0; z < 32; z++) {
                            ctx.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
                            for (int y = 1; y < 7; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.AIR);
                        }
                    java.util.Arrays.fill(army.ceremonies, Ceremony.DEFAULT);
                    ctx.assertTrue(GtFixtures.troop(world, ctx.absoluteVec(new Vec3(HOME_X, 1, Z)), -90,
                            TroopFixture.GENERAL, leader.getUUID(), false), "spawn a real General");
                    name[0] = BotSpawning.lastSpawned;
                    phase[0] = 1;
                    return false;
                }
                var unit = NullArmy.units().get(name[0]);
                var actor = server.getPlayerList().getPlayerByName(name[0]);
                if (phase[0] == 1 && (unit == null || actor == null || actor.tickCount < 3)) return false;
                ctx.assertTrue(unit != null && actor != null && actor.isAlive(), "keep the same General alive");
                Vec3 home = ctx.absoluteVec(new Vec3(HOME_X, 1, Z));
                if (phase[0] == 1) {
                    actor.releaseUsingItem();
                    actor.getInventory().clearContent();
                    unit.habits.profile().set("tier.crossbowVolley", 3);
                    actor.getInventory().setItem(0, GtGear.crossbow(server));
                    actor.getInventory().setItem(1, GtGear.sword(server));
                    actor.getInventory().setItem(7, GtGear.blackRockets(16));
                    actor.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                    actor.getInventory().setSelectedSlot(0);
                    unit.habits.profile().override("idle.style", "stand");
                    BrainProbe.of(unit).refuseVolleyRisk();
                    // WALL：靶子站在 1 格台上，瞄准线略朝上，两侧那两支飞到墙上（不先扎进地面）
                    if (mode == Mode.WALL) ctx.setBlock(new BlockPos((int) FOE_X, 1, (int) Z), Blocks.STONE);
                    target[0] = SoldierGameTests.dummy(ctx, new Vec3(FOE_X, foeY(mode), Z));
                    target[0].setSilent(true);
                    target[0].setCustomName(Component.literal("volley burst target"));
                    if (mode == Mode.WALL) for (int z = 2; z < 31; z++) for (int y = 1; y < 7; y++) ctx.setBlock(new BlockPos((int) WALL_X, y, z), Blocks.STONE);
                    if (mode == Mode.SELF) slabs(ctx, true);
                    leader.setNoGravity(true);
                    leader.setInvulnerable(false);
                    var reply = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "order", "attack", target[0].getStringUUID()).at("0g"));
                    ctx.assertTrue(reply.ok(), "attack order: " + reply.text());
                    phase[0] = 2;
                    since[0] = tick;
                    return false;
                }
                // 将军钉在原地、靶子钉在原地：只量开不开火
                actor.setPos(home);
                actor.setDeltaMovement(Vec3.ZERO);
                Vec3 foe = ctx.absoluteVec(new Vec3(FOE_X, foeY(mode), Z));
                target[0].setPos(foe);
                target[0].setDeltaMovement(Vec3.ZERO);
                // 准星钉在靶子中心：原版开火窗口容许约 5° 的偏差，偏了中间那支就不中、整个场景变了；这里只量风险判断
                actor.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, target[0].getBoundingBox().getCenter());
                boolean risky = phase[0] == 2;
                placeAlly(ctx, leader, mode, risky, run);
                if (phase[0] == 2) {
                    if (!CrossbowItem.isCharged(bow(actor))) {
                        ctx.assertTrue(tick - since[0] < 400, "fixture: the General never loaded a real rocket");
                        return false;
                    }
                    if (usedBase[0] == 0) {
                        usedBase[0] = used(actor) + 1;
                        since[0] = tick;
                    }
                    ctx.assertTrue(used(actor) == usedBase[0] - 1, mode + ": fired with " + riskName(mode) + " (risk weight was 0 before R1126 H3/H4); "
                            + "checks=" + num(unit, "volley.volleyChecks") + " rays=" + num(unit, "volley.volleyRays") + " cells=" + num(unit, "volley.volleyCells") + " last=" + str(unit, "volley.volleyLast")
                            + " ally=" + leader.position() + " foe=" + target[0].position() + " usedBase=" + usedBase[0] + " used=" + used(actor));
                    if (holdFire(unit) > 0) holds[0]++;
                    if (tick - since[0] < 200) return false;
                    ctx.assertTrue(holds[0] > 0, "fixture: no risk refusal observed, the General never reached a shot window");
                    SoldierGameTests.log("VOLLEY-BURST %s held 200 ticks (risk holds %d); C2: checks %d, rays %d, cells %d (%.1f rays / check, %.1f cells / ray)",
                            mode, holds[0], num(unit, "volley.volleyChecks"), num(unit, "volley.volleyRays"), num(unit, "volley.volleyCells"),
                            num(unit, "volley.volleyChecks") == 0 ? 0.0 : num(unit, "volley.volleyRays") / (double) num(unit, "volley.volleyChecks"), num(unit, "volley.volleyRays") == 0 ? 0.0 : num(unit, "volley.volleyCells") / (double) num(unit, "volley.volleyRays"));
                    if (mode == Mode.SELF) slabs(ctx, false);
                    usedBase[0] = used(actor);
                    phase[0] = 3;
                    since[0] = tick;
                    return false;
                }
                var mine = world.getEntitiesOfClass(FireworkRocketEntity.class, actor.getBoundingBox().inflate(60), e -> e.getOwner() == actor);
                ctx.assertTrue(tick - since[0] < 240, mode + ": risk removed but the General did not fire again (the hold was not the risk)");
                if (used(actor) <= usedBase[0] && mine.isEmpty()) return false;
                SoldierGameTests.log("VOLLEY-BURST %s risk removed, fired after %d ticks; C2 totals: checks %d, rays %d, cells %d", mode, tick - since[0],
                        num(unit, "volley.volleyChecks"), num(unit, "volley.volleyRays"), num(unit, "volley.volleyCells"));
                army.ceremonies(original);
                return true;
            } catch (RuntimeException | Error failure) {
                army.ceremonies(original);
                throw failure;
            }
        });
    }

    static double foeY(Mode m) {
        return m == Mode.WALL ? 2 : 1;
    }

    static String riskName(Mode m) {
        return switch (m) {
            case WALL -> "an ally next to where a side rocket hits the wall";
            case RUNNER -> "an ally running into the target's blast circle";
            case SELF -> "a block right in front of the muzzle";
        };
    }

    /** 自己人（首领）：WALL 站在侧支撞墙的点旁；RUNNER 在目标侧面 7.8 → 5.1 格来回冲向目标（真速度，靠原版移动）；风险撤掉后站到远处 */
    static void placeAlly(GameTestHelper ctx, ServerPlayer leader, Mode mode, boolean risky, int[] run) {
        if (!risky || mode == Mode.SELF) {
            pin(ctx, leader, new Vec3(4.5, 1, 30.5));
            return;
        }
        if (mode == Mode.WALL) {
            // 侧支：发射点 x 8.5、偏 10°，撞 x = 35 的墙面时横偏 26.5 × tan 10° ≈ 4.7 格；两侧各一支，首领站 +z 那一侧
            pin(ctx, leader, new Vec3(WALL_X - 0.8, 1, Z + 4.8));
            return;
        }
        double off = 7.8 - 0.33 * run[0];
        if (run[0] == 0 || off < 5.1) {
            run[0] = 0;
            off = 7.8;
            pin(ctx, leader, new Vec3(FOE_X, 1, Z + off));
            // 传送把上一 tick 位置也设成了这里：补成「上一 tick 从外侧 0.33 格跑过来」，免得刚传送那一 tick 看着像站着
            leader.zo = leader.getZ() + 0.33;
        }
        run[0]++;
        leader.setDeltaMovement(0, 0, -0.33);
    }

    static void pin(GameTestHelper ctx, ServerPlayer p, Vec3 rel) {
        Vec3 at = ctx.absoluteVec(rel);
        p.teleportTo(ctx.getLevel(), at.x, at.y, at.z, Set.of(), -90, 0, false);
        p.setDeltaMovement(Vec3.ZERO);
    }

    /** 将军前 1.5 格、y 2 一排下半砖（2.0–2.5）：视线（眼高 2.62）从上面过，烟花出膛点（眼高 − 0.15 = 2.47）撞上 */
    static void slabs(GameTestHelper ctx, boolean on) {
        for (int z = 12; z < 22; z++)
            ctx.setBlock(new BlockPos((int) HOME_X + 2, 2, z), on ? Blocks.STONE_SLAB.defaultBlockState() : Blocks.AIR.defaultBlockState());
    }

    private static ItemStack bow(ServerPlayer p) {
        int slot = BotInput.hotbar(p, ItemCaps::crossbow);
        return slot < 0 ? ItemStack.EMPTY : p.getInventory().getItem(slot);
    }

    private static int used(ServerPlayer p) {
        return p.getStats().getValue(Stats.ITEM_USED.get(Items.CROSSBOW));
    }

    /** C2 齐射诊断计数。 */
    private static int num(BotUnit u, String field) {
        return BrainProbe.of(u).legacy(field, Integer.class);
    }

    private static String str(BotUnit u, String field) {
        return BrainProbe.of(u).legacy(field, String.class);
    }

    private static int holdFire(BotUnit u) {
        return BrainProbe.of(u).legacy("volley.holdFire", Integer.class);
    }
}
