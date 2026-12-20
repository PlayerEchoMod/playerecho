package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * AC-RETREAT-OPEN-1（design/pvp_092b.md E4，作者 11-11「还有现在逃跑后吃金苹果会撞墙吗，尽量走活路」）：7 × 7 的石墙房间（墙高 3，+z 墙中间开 3 格口），
 * 残血、快捷栏金苹果的兵站在房间中央，敌人在 −x −z 的墙角那边：直着远离指向 +x +z 的死角，活路是 +z 的口。
 * 敌人（无 AI 的尸壳，不还手）每 tick 朝兵走 CHASE 格、停在 NEAR 格；吃完一个清掉药水效果，没在吃时血压在 8。回血需要期间记「贴墙」tick：按着移动键、
 * 撞着方块（horizontalCollision）、水平速度 &lt; 0.01；按主技能分开记，判据只看公用选方向管的那部分（疾跑击退的跑向 E4b 起也走它，但这一项各次波动大，只报、合计见 AC-RETREAT-OPEN-1）。夹具同 RetreatWindowGameTests（回血线 10、HP 8、不进逃逸、不珍珠）
 */
public class RetreatOpenGameTests {
    static final double CHASE = 0.15, NEAR = 3;
    static final int WINDOW = 600;
    /** 房间内部 x、z ∈ [37, 43]，墙在 36 / 44 */
    static final int LO = 36, HI = 44;

    @GameTest(environment = "fakesoldiers-gametest:ac_retreat_open", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void retreat_open_1_room_back(GameTestHelper ctx) {
        room(ctx, 92071, "back");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_retreat_open", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void retreat_open_1_room_strafe(GameTestHelper ctx) {
        room(ctx, 92072, "strafe");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_retreat_open", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void retreat_open_1_room_back_b(GameTestHelper ctx) {
        room(ctx, 92073, "back");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_retreat_open", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void retreat_open_1_room_strafe_b(GameTestHelper ctx) {
        room(ctx, 92074, "strafe");
    }

    private static void room(GameTestHelper ctx, long seed, String mode) {
        SoldierGameTests.reset(ctx, seed);
        SoldierGameTests.arena(ctx, 6);
        for (int i = LO; i <= HI; i++) {
            for (int y = 1; y <= 3; y++) {
                ctx.setBlock(new BlockPos(LO, y, i), Blocks.STONE);
                ctx.setBlock(new BlockPos(HI, y, i), Blocks.STONE);
                ctx.setBlock(new BlockPos(i, y, LO), Blocks.STONE);
                if (i < 39 || i > 41) ctx.setBlock(new BlockPos(i, y, HI), Blocks.STONE);
            }
        }
        Vec3 at = new Vec3(40.5, 1, 40.5);
        Husk husk = SoldierGameTests.dummy(ctx, new Vec3(37.5, 1, 37.5));
        husk.setSilent(true);
        // 敌人要吃击退（red_ledger AC-RETREAT-OPEN-1）：原来设成无敌，挨打不掉血也不吃击退；去掉无敌后仍不动——无 AI 的生物原版不吃击退位移
        //（实测打中后距离 2.64 → 2.10 照样缩），疾跑击退拉开（gap:sprintKnockback）在这里永远拉不开、RUN 段 50 tick 后离尸壳仍 3.00 格、跑满 knock.patience。
        // 按原版补上：挨打那一 tick 起水平速度 = 背离兵 ×（0.4 + 兵上一 tick 在疾跑时 0.5），按地面摩擦 0.546 每 tick 衰减，用 move 走（撞墙停）
        double groundY = ctx.absoluteVec(at).y;
        SoldierGameTests.spawnHeld(ctx, at, 0, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] start = {-1};
        int[] eaten = {0}, apples = {-1}, pressed = {0}, picker = {0}, heal = {0}, out = {0};
        java.util.Map<String, Integer> bySkill = new java.util.TreeMap<>();
        Vec3[] prev = {null}, kb = {Vec3.ZERO};
        boolean[] sprinted = {false};
        int[] lastHurt = {0}, knocks = {0};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                ServerPlayer p = SoldierGameTests.unit(ctx);
                if (p == null) return;
                bot[0] = p;
                start[0] = ctx.getTick();
                var h = NullArmy.unitOf(p).habits.profile();
                RetreatWindowGameTests.lowHeal(h);
                h.override("heal.moveWhileEating", mode);
                RetreatWindowGameTests.apples(p);
                p.setHealth(8);
                return;
            }
            ServerPlayer p = bot[0];
            long t = ctx.getTick() - start[0];
            int n = p.getInventory().countItem(Items.GOLDEN_APPLE);
            if (apples[0] >= 0 && n < apples[0]) {
                eaten[0] += apples[0] - n;
                // 吸收与再生会把血顶过回血线：清掉，压回 HP 8 再来一轮
                p.removeAllEffects();
                p.setHealth(8);
            }
            apples[0] = n;
            // 金苹果的饱和度让自然回血很快把血顶过回血线：没在吃时压住 HP 8，整段都在回血需要里
            if (!N3NeedGameTests.eating(p) && p.getHealth() > 8) p.setHealth(8);
            Vec3 bp = p.position(), hp = husk.position();
            Vec3 d = new Vec3(bp.x - hp.x, 0, bp.z - hp.z);
            double len = d.horizontalDistance();
            // 挨打那一 tick：hurtTime 比上一 tick 大（尸壳自己的 tick 可能先把 10 减成 9，不按 == maxHurtTime 认）
            if (husk.hurtTime > lastHurt[0] && len > 1e-6) {
                kb[0] = d.scale(-(0.4 + (sprinted[0] ? 0.5 : 0)) / len);
                knocks[0]++;
            }
            lastHurt[0] = husk.hurtTime;
            sprinted[0] = p.isSprinting();
            if (kb[0].horizontalDistanceSqr() > 1e-6) {
                husk.move(net.minecraft.world.entity.MoverType.SELF, kb[0]);
                kb[0] = kb[0].scale(0.546);
            }
            if (len > NEAR && husk.hurtTime == 0) {
                Vec3 to = hp.add(d.normalize().scale(Math.min(CHASE, len - NEAR)));
                husk.snapTo(to.x, groundY, to.z, husk.getYRot(), husk.getXRot());
            }
            if (prev[0] != null && N3NeedGameTests.need(p).startsWith("HEAL")) {
                heal[0]++;
                boolean held = p.zza != 0 || p.xxa != 0;
                if (held && p.horizontalCollision && Math.hypot(bp.x - prev[0].x, bp.z - prev[0].z) < 0.01) {
                    pressed[0]++;
                    String skill = BrainProbe.of(p).primarySkill();
                    bySkill.merge(String.valueOf(skill), 1, Integer::sum);
                    // 疾跑击退的转身跑跳另记（E4b 起跑向也走公用选方向；各次波动大，只报）
                    if (!"gap:sprintKnockback".equals(skill)) picker[0]++;
                }
            }
            Vec3 rel = ctx.relativeVec(bp);
            if (rel.x < LO || rel.x > HI + 1 || rel.z < LO || rel.z > HI + 1) out[0]++;
            prev[0] = bp;
            if (t < WINDOW) return;
            SoldierGameTests.log("AC-RETREAT-OPEN-1 seed=" + seed + " mode=%s eaten=%d heal ticks=%d wall-pressed=%d (shared picker %d, by skill %s) outside-room ticks=%d knockbacks=%d", mode, eaten[0], heal[0], pressed[0], picker[0], bySkill, out[0], knocks[0]);
            husk.discard();
            ctx.assertTrue(heal[0] > 0, "AC-RETREAT-OPEN-1: never in the heal need");
            // 至少减半；基线只有 1 tick 的（back 改前就从口子出去了）按 1 tick 噪声底放过
            ctx.assertTrue(picker[0] * 2 <= BASE_PRESSED.get(seed) || picker[0] <= 1, "AC-RETREAT-OPEN-1 " + mode + ": wall-pressed ticks outside sprint knockback " + picker[0] + ", base " + BASE_PRESSED.get(seed) + " " + bySkill);
            ctx.assertTrue(eaten[0] >= BASE_EATEN.get(seed), "AC-RETREAT-OPEN-1 " + mode + ": eaten " + eaten[0] + ", base " + BASE_EATEN.get(seed));
            SoldierGameTests.finish(ctx);
        });
    }

    /**
     * 基线（3e66552d：改前的 RetreatDir / 横移）同夹具 11-11 实测；同一份代码几次跑结果不同（并发场次与时序让路径分叉）。
     * 经公用选方向的贴墙各次 ≤ 1 tick（按种子取最大）；吃完取 3e66552d、4d258e5f 各次里最少的。疾跑击退的贴墙（E4b）只报，合计见 AC-RETREAT-OPEN-1
     */
    static final java.util.Map<Long, Integer> BASE_PRESSED = java.util.Map.of(92071L, 0, 92072L, 1, 92073L, 0, 92074L, 0),
            BASE_EATEN = java.util.Map.of(92071L, 1, 92072L, 1, 92073L, 3, 92074L, 1);
}
