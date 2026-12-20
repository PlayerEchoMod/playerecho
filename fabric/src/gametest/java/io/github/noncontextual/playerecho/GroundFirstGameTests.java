package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.Stance;
import io.github.noncontextual.playerecho.army.TroopFixture;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/**
 * AC-GROUND-FIRST-1（design/ground_first.md）：步兵地面优先。真兵、真选目标；靶子是不动的尸壳，空中靶 = 关掉重力悬在 8 格高处（不着地、脚下 3 格内没有能站的格）。
 * 每个用例自己的环境（同批的测试互相看得见）
 */
public class GroundFirstGameTests {
    private static final double SCOPE = 160;

    private static BotUnit unit(GameTestHelper ctx) {
        ctx.assertTrue(NullArmy.soldiers().size() == 1, "fixture requires exactly one real soldier");
        return NullArmy.soldiers().iterator().next();
    }

    private static ServerPlayer actor(GameTestHelper ctx, BotUnit u) {
        var a = ctx.getLevel().getServer().getPlayerList().getPlayer(u.id);
        ctx.assertTrue(a != null && a.isAlive(), "actual native actor must remain alive");
        return a;
    }

    /** 悬空靶：关重力，速度清零（AI 已关） */
    private static Husk hover(GameTestHelper ctx, Vec3 absolute) {
        var h = SoldierGameTests.dummy(ctx, ctx.relativeVec(absolute));
        h.setSilent(true);
        h.setNoGravity(true);
        h.setDeltaMovement(Vec3.ZERO);
        return h;
    }

    private static Husk ground(GameTestHelper ctx, Vec3 absolute) {
        var h = SoldierGameTests.dummy(ctx, ctx.relativeVec(absolute));
        h.setSilent(true);
        return h;
    }

    private static boolean hurt(Husk h) {
        return h.getHealth() < h.getMaxHealth();
    }

    /** 兵脚下周围 5 × 5、离地 1–10 格有没有兵放的方块（场地这一段本来全是空气） */
    private static int placed(GameTestHelper ctx, BlockPos feet) {
        int n = 0;
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) for (int dy = 0; dy <= 9; dy++)
            if (!ctx.getLevel().getBlockState(feet.offset(dx, dy, dz)).isAir()) n++;
        return n;
    }

    /** (a) 剑兵：空中靶（水平 6、高 8，近）+ 地面靶（12 格，远）→ 打地面那个；第一次考虑之后目标是空中靶的 tick ≈ 0 */
    @GameTest(environment = "fakesoldiers-gametest:ac_ground_first_a", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void acGroundFirstAInfantryPicksTheGroundTarget(GameTestHelper ctx) {
        int[] stage = {0}, mark = {0}, airBefore = {0}, airAfter = {0}, considered = {-1};
        Husk[] air = {null}, gnd = {null};
        String[] firstSource = {null};
        LeaderOrderGameTests.army(ctx, 11120501, "gt_gf_a", 1, (leader, tick) -> {
            var u = unit(ctx);
            var a = actor(ctx, u);
            ctx.assertTrue(tick < 780, "ground-first (a) timeout stage=" + stage[0]);
            if (stage[0] == 0) {
                ctx.assertTrue(GtFixtures.defaultTroop(u, TroopFixture.SOLDIER), "fixture requires the soldier Bot, got " + u.spec.bot());
                GtScope.pin(u, SCOPE);
                air[0] = hover(ctx, a.position().add(6, 8, 0));
                gnd[0] = ground(ctx, a.position().add(-12, 0, 0));
                stage[0] = 1;
                mark[0] = tick.intValue();
                return false;
            }
            int t = tick.intValue() - mark[0];
            ctx.assertTrue(Math.abs(air[0].getY() - (a.position().y + 8)) < 3, "hover dummy must stay up");
            if (considered[0] < 0 && u.target == gnd[0]) {
                considered[0] = t;
                firstSource[0] = String.valueOf(u.targeting.lastAcquiredSource());
            }
            if (u.target == air[0]) {
                if (considered[0] < 0) airBefore[0]++;
                else airAfter[0]++;
            }
            if (considered[0] < 0) {
                ctx.assertTrue(t < 80, "ground target never chosen over the nearer air target");
                return false;
            }
            if (!hurt(gnd[0])) {
                ctx.assertTrue(t < 500, "ground target chosen but never hit");
                return false;
            }
            ctx.assertTrue(airAfter[0] == 0, "after the first ground-first consideration the air target was selected for " + airAfter[0] + " ticks");
            ctx.assertTrue(!hurt(air[0]), "the hovering dummy out of reach cannot have been hit");
            SoldierGameTests.log("AC-GROUND-FIRST-1 (a) ground chosen at t=%d via %s, air-target ticks before=%d after=%d, ground hit at t=%d",
                    considered[0], firstSource[0], airBefore[0], airAfter[0], t);
            air[0].discard();
            gnd[0].discard();
            return true;
        });
    }

    /** (b) 自然地面获取后才抬高：当前受限100tick保持，随后在原扫描相位取最近可交战靶。 */
    @GameTest(environment = "fakesoldiers-gametest:ac_ground_first_b", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void acGroundFirstBRestrictedCurrentExpiresAfterFiveSeconds(GameTestHelper ctx) {
        int[] stage = {0}, lifted = {-1}, restricted = {-1}, held = {0};
        Husk[] old = {null}, next = {null};
        LeaderOrderGameTests.army(ctx, 11120502, "gt_gf_b", 1, (leader, tick) -> {
            var u = unit(ctx);
            var a = actor(ctx, u);
            int now = ctx.getLevel().getServer().getTickCount();
            ctx.assertTrue(tick < 780, "air grace timeout stage=" + stage[0]);
            ctx.assertTrue(GtFixtures.defaultTroop(u, TroopFixture.SOLDIER) && !Stance.ranged(a) && !a.isFallFlying(), "fixture is ordinary infantry without a ranged exemption");
            if (stage[0] == 0) {
                GtScope.pin(u, SCOPE);
                old[0] = ground(ctx, a.position().add(6, 0, 0));
                stage[0] = 1;
                return false;
            }
            ctx.assertTrue(old[0].isAlive(), "the original dummy must not die or be removed");
            if (stage[0] == 1) {
                if (u.target != old[0]) { ctx.assertTrue(tick < 120, "fixture naturally acquires its ground enemy"); return false; }
                var at = old[0].position();
                old[0].setNoGravity(true);
                old[0].teleportTo(at.x, a.getY() + 10, at.z);
                old[0].setOnGround(false);
                old[0].setDeltaMovement(Vec3.ZERO);
                double floor = ctx.absoluteVec(new Vec3(0, 1, 0)).y;
                next[0] = ground(ctx, new Vec3(a.getX() - 4, floor, a.getZ()));
                lifted[0] = now;
                stage[0] = 2;
                return false;
            }
            ctx.assertTrue(next[0].isAlive() && a.hasLineOfSight(old[0]) && a.hasLineOfSight(next[0]), "both living targets remain visible throughout the timing contract");
            if (restricted[0] < 0) {
                ctx.assertTrue(u.target == old[0], "target cannot be lost before its restricted-air classification");
                if (!u.targetPick.targetAirRestricted()) { ctx.assertTrue(now - lifted[0] < 40, "lifted current is classified by the real host"); return false; }
                restricted[0] = now;
                SoldierGameTests.log("AC-AIR-GRACE t0=%d phase=%d target=%d next=%d actor=%s", now, u.phase, old[0].getId(), next[0].getId(), ctx.relativeVec(a.position()));
            }
            int elapsed = now - restricted[0];
            if (elapsed < 100) {
                ctx.assertTrue(u.target == old[0] && u.targetPick.targetAirRestricted(), "valid restricted current is retained through tick99, elapsed=" + elapsed);
                held[0]++;
                if (elapsed == 99) SoldierGameTests.log("AC-AIR-GRACE held99 tick=%d phase=%d hp=%.1f actor=%s", now, u.phase, old[0].getHealth(), ctx.relativeVec(a.position()));
                return false;
            }
            ctx.assertTrue(held[0] == 100, "all100 consecutive callback ticks exercised the actual host retention");
            ctx.assertTrue(u.target != old[0], "restricted current is no longer retained at tick100, elapsed=" + elapsed);
            ctx.assertTrue(elapsed <= 104, "the next existing nearby scan acquires the fightable enemy within4ticks");
            if (u.target != next[0]) return false;
            ctx.assertTrue(!u.targetPick.targetAirRestricted(), "replacement is actually fightable");
            SoldierGameTests.log("AC-AIR-GRACE PASS t0=%d chosen=%d elapsed=%d phase=%d acquired=%d", restricted[0], now, elapsed, u.phase, u.targeting.lastAcquiredTick());
            old[0].discard(); next[0].discard();
            return true;
        });
    }

    /** (c) 弩将军在 (a) 的夹具里：可以打空中靶（远程例外） */
    @GameTest(environment = "fakesoldiers-gametest:ac_ground_first_c", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1300)
    public void acGroundFirstCCrossbowGeneralMayShootTheAirTarget(GameTestHelper ctx) {
        int[] stage = {0}, mark = {0}, airTicks = {0}, rockets = {0};
        Husk[] air = {null}, gnd = {null};
        var seen = new java.util.HashSet<java.util.UUID>();
        LeaderOrderGameTests.army(ctx, 11120503, "gt_gf_c", new TroopFixture[]{TroopFixture.GENERAL}, (leader, tick) -> {
            var u = unit(ctx);
            var a = actor(ctx, u);
            ctx.assertTrue(tick < 1200, "ground-first (c) timeout stage=" + stage[0] + " airTicks=" + airTicks[0] + " rockets=" + rockets[0]);
            if (stage[0] == 0) {
                // 夹具：将军 kit 的弩（0）、剑（1）与七星烟花（7），同 GeneralCrossbowGameTests
                var server = ctx.getLevel().getServer();
                a.releaseUsingItem();
                a.getInventory().clearContent();
                a.getInventory().setItem(0, GtGear.crossbow(server));
                a.getInventory().setItem(1, GtGear.sword(server));
                a.getInventory().setItem(7, GtGear.blackRockets(16));
                a.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                a.getInventory().setSelectedSlot(0);
                GtScope.pin(u, SCOPE);
                stage[0] = 1;
                mark[0] = tick.intValue();
                return false;
            }
            int t = tick.intValue() - mark[0];
            if (stage[0] == 1) {
                if (t < 10) return false;
                air[0] = hover(ctx, a.position().add(6, 8, 0));
                gnd[0] = ground(ctx, a.position().add(-12, 0, 0));
                stage[0] = 2;
                mark[0] = tick.intValue();
                return false;
            }
            if (u.target == air[0]) airTicks[0]++;
            for (var r : ctx.getLevel().getEntitiesOfClass(FireworkRocketEntity.class, a.getBoundingBox().inflate(48), e -> e.getOwner() == a))
                if (seen.add(r.getUUID())) rockets[0]++;
            if (!hurt(air[0])) return false;
            ctx.assertTrue(airTicks[0] > 0, "air dummy was hurt without being the general's target");
            SoldierGameTests.log("AC-GROUND-FIRST-1 (c) crossbow general: air dummy targeted %d ticks, rockets=%d, air dummy hit at t=%d (hp %.1f)",
                    airTicks[0], rockets[0], t, air[0].getHealth());
            air[0].discard();
            gnd[0].discard();
            return true;
        });
    }

    /** (d) 已自然获取的目标短暂悬空后落回触及，重新造成实际Bot伤害。 */
    @GameTest(environment = "fakesoldiers-gametest:ac_ground_first_d", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void acGroundFirstDAirTargetLandingInReachIsHit(GameTestHelper ctx) {
        int[] stage = {0}, mark = {0}, dropped = {-1}, restricted = {-1};
        float[] hpAtDrop = {0};
        Husk[] air = {null};
        LeaderOrderGameTests.army(ctx, 11120504, "gt_gf_d", 1, (leader, tick) -> {
            var u = unit(ctx);
            var a = actor(ctx, u);
            ctx.assertTrue(tick < 780, "ground-first (d) timeout stage=" + stage[0]);
            if (stage[0] == 0) {
                GtScope.pin(u, SCOPE);
                stage[0] = 1;
                mark[0] = tick.intValue();
                return false;
            }
            int t = tick.intValue() - mark[0];
            if (stage[0] == 1) {
                if (t < 60) return false;
                air[0] = ground(ctx, a.position().add(6, 0, 0));
                stage[0] = 2;
                mark[0] = tick.intValue();
                return false;
            }
            if (stage[0] == 2) {
                if (u.target != air[0]) { ctx.assertTrue(t < 120, "fixture naturally acquires its ground enemy"); return false; }
                var at = air[0].position();
                air[0].setNoGravity(true);
                air[0].teleportTo(at.x, a.getY() + 10, at.z);
                air[0].setOnGround(false);
                air[0].setDeltaMovement(Vec3.ZERO);
                stage[0] = 3;
                mark[0] = tick.intValue();
                return false;
            }
            if (stage[0] == 3) {
                ctx.assertTrue(u.target == air[0] && air[0].isAlive() && a.hasLineOfSight(air[0]), "the living visible current stays selected before recovery");
                if (restricted[0] < 0) {
                    if (!u.targetPick.targetAirRestricted()) { ctx.assertTrue(t < 40, "lifted current becomes restricted"); return false; }
                    restricted[0] = t;
                }
                if (t - restricted[0] < 60) return false;
                var at = a.position().add(1.6, 3, 0);
                air[0].setNoGravity(false);
                air[0].teleportTo(at.x, at.y, at.z);
                air[0].setDeltaMovement(Vec3.ZERO);
                hpAtDrop[0] = air[0].getHealth();
                stage[0] = 4;
                dropped[0] = t;
                return false;
            }
            if (air[0].getHealth() >= hpAtDrop[0] || air[0].getLastDamageSource() == null || air[0].getLastDamageSource().getEntity() != a) {
                ctx.assertTrue(t - dropped[0] < 120, "air target that landed within reach was not hit (target=" + (u.target == air[0]) + " air=" + u.targets.facts().air() + ")");
                return false;
            }
            ctx.assertTrue(u.target == air[0] && !u.targetPick.targetAirRestricted(), "recovered current is retained and no longer restricted");
            SoldierGameTests.log("AC-GROUND-FIRST-1 (d) landed dummy hit %d ticks after the drop; air flag now %s", t - dropped[0], u.targets.facts().air());
            air[0].discard();
            return true;
        });
    }
}
