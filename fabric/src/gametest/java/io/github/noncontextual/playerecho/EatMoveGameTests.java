package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;

/**
 * AC-EAT-MOVE-1（design/pvp_092b.md E1）：残血、快捷栏金苹果的兵被一名敌人追着吃。夹具同 RetreatWindowGameTests（回血线 10、HP 8、不进逃逸、不珍珠）：
 * 没在吃时对手放回 REST 格外（兵 → 对手方向，有开吃空档）；吃的期间对手每 tick 朝兵走 CHASE 格、停在 NEAR 格（放下线 3.5 外）；吃完一个压回 HP 8 再吃。
 * 量吃东西的 tick 里的腾空占比与水平速度中位、吃完的个数与用时；判据：腾空 ≥ 0.4、吃完不少于基线、用时不长于基线，速度只报。背身进食用 F5 看身后，追赶者从身后入镜。每轮清掉上颗苹果的吸收与再生，保持相同的回血需求。
 */
public class EatMoveGameTests {
    static final double REST = 9, NEAR = 5, CHASE = 0.2;
    static final int WINDOW = 600, APPLES = 6;
    /** 基线（0114adac，同夹具钉 back、不跳）：600 tick 内吃满 6 个、用 232 tick；E1 后跳着横移的兵吃完的不比它少、用时不比它长 */
    static final int BASE_EATEN = 6, BASE_TICKS = 232;

    @GameTest(environment = "fakesoldiers-gametest:ac_eat_move", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void eat_move_1_strafe_jump_chased(GameTestHelper ctx) {
        chased(ctx, 92061, "strafe", true);
    }

    /** 对照：改前最常见的兵（back、不跳），只量不判走位 */
    @GameTest(environment = "fakesoldiers-gametest:ac_eat_move", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void eat_move_1_back_still_chased(GameTestHelper ctx) {
        chased(ctx, 92062, "back", false);
    }

    private static void chased(GameTestHelper ctx, long seed, String mode, boolean jump) {
        SoldierGameTests.reset(ctx, seed);
        SoldierGameTests.arena(ctx, 6);
        Vec3 at = new Vec3(40.5, 1, 40.5), centre = ctx.absoluteVec(at);
        Husk husk = SoldierGameTests.dummy(ctx, at.add(REST, 0, 0));
        husk.setSilent(true);
        husk.setInvulnerable(true);
        // 追赶者穿甲，避免无甲靶让残血 Bot 在下一轮改选进攻。
        husk.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, Items.DIAMOND_CHESTPLATE.getDefaultInstance());
        double groundY = centre.y;
        SoldierGameTests.spawnHeld(ctx, at, 90, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] start = {-1};
        int[] eaten = {0}, apples = {-1}, air = {0};
        boolean[] was = {false}, seen = {false};
        Vec3[] prev = {null};
        List<Double> speeds = new ArrayList<>();
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                ServerPlayer p = SoldierGameTests.unit(ctx);
                if (p == null) return;
                bot[0] = p;
                start[0] = ctx.getTick();
                var h = NullArmy.unitOf(p).habits.profile();
                RetreatWindowGameTests.lowHeal(h);
                h.override("heal.moveWhileEating", mode);
                h.override("tier.base", 3);
                h.override("heal.jump", String.valueOf(jump));
                h.override("heal.facing", "away");
                N3NeedGameTests.kit(p, false);
                p.setHealth(8);
                return;
            }
            ServerPlayer p = bot[0];
            long t = ctx.getTick() - start[0];
            int n = p.getInventory().countItem(Items.GOLDEN_APPLE);
            if (apples[0] >= 0 && n < apples[0]) {
                eaten[0] += apples[0] - n;
                p.removeEffect(net.minecraft.world.effect.MobEffects.REGENERATION);
                p.removeEffect(net.minecraft.world.effect.MobEffects.ABSORPTION);
                p.setHealth(8);
            }
            apples[0] = n;
            Vec3 bp = p.position(), hp = husk.position();
            Vec3 d = new Vec3(hp.x - bp.x, 0, hp.z - bp.z);
            boolean eating = N3NeedGameTests.eating(p);
            if (eating) {
                var u = NullArmy.unitOf(p);
                seen[0] |= u.memory.id() == husk.getId() && u.targetSeen();
                if (was[0] && prev[0] != null) {
                    speeds.add(Math.hypot(bp.x - prev[0].x, bp.z - prev[0].z));
                    if (!p.onGround()) air[0]++;
                }
                double len = d.horizontalDistance();
                if (len > NEAR) {
                    Vec3 to = hp.subtract(d.normalize().scale(Math.min(CHASE, len - NEAR)));
                    husk.snapTo(to.x, groundY, to.z, husk.getYRot(), husk.getXRot());
                }
            } else {
                // 沿原方向退回 REST，避免 Bot 一移动就把追赶者传到镜头另一侧
                Vec3 u = d.normalize();
                if (d.horizontalDistance() < REST - 0.5) husk.snapTo(bp.x + u.x * REST, groundY, bp.z + u.z * REST, husk.getYRot(), husk.getXRot());
            }
            was[0] = eating;
            prev[0] = bp;
            if (t < WINDOW && eaten[0] < APPLES) return;
            double share = speeds.isEmpty() ? 0 : air[0] / (double) speeds.size(), median = SoldierGameTests.median(speeds);
            SoldierGameTests.log("AC-EAT-MOVE-1 mode=%s jump=%s seen=%s eaten=%d in %d ticks, eating ticks=%d airborne=%.3f speed median=%.4f mean=%.4f",
                    mode, jump, seen[0], eaten[0], t, speeds.size(), share, median, speeds.stream().mapToDouble(Double::doubleValue).average().orElse(0));
            husk.discard();
            ctx.assertTrue(seen[0], "AC-EAT-MOVE-1: never saw the pursuer while eating");
            ctx.assertTrue(eaten[0] >= 1, "AC-EAT-MOVE-1: never finished an apple (mode " + mode + ")");
            if (jump) {
                ctx.assertTrue(share >= 0.4, "AC-EAT-MOVE-1: airborne share while eating " + share + " < 0.4");
                // 水平速度只报不判：用物品时原版移动输入 ×0.2（地面、空中都是），吃着不能疾跑，没有吃前带进来的余速到不了 0.08
                ctx.assertTrue(eaten[0] >= BASE_EATEN, "AC-EAT-MOVE-1: finished " + eaten[0] + " apples, baseline " + BASE_EATEN);
                ctx.assertTrue(t <= BASE_TICKS, "AC-EAT-MOVE-1: " + t + " ticks to finish " + eaten[0] + ", baseline " + BASE_TICKS);
            }
            SoldierGameTests.finish(ctx);
        });
    }
}
