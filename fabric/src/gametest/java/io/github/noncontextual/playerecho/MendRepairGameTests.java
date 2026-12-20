package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.brain.skill.sustain.MendRepair;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;

/**
 * pvp_skills_0806 §3 MendRepair 的验收：
 * ①兵穿带经验修补的钻石甲（胸甲耐久打到 10%）、主背包 64 经验瓶、无敌人 → 400 tick 内全部 &gt; 90% 且经验瓶减少（真投掷、原版经验球修）；
 * ②同样的甲和瓶、敌人贴身（每 tick 跟到 2 格内）→ 200 tick 内一瓶不扔。
 * 只打坏胸甲一件：4 件钻石甲全从 10% 修到 90% 要约 1450 点耐久，经验瓶平均 7 经验 × 2 = 14 点 / 瓶，64 瓶不够（约 104 瓶）；胸甲一件约 30 瓶
 */
public class MendRepairGameTests {
    static final int LIMIT = 400, HOLD = 200;
    static final EquipmentSlot[] SLOTS = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
    static final Item[] DIAMOND = {Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS};

    @GameTest(environment = "fakesoldiers-gametest:ac_mend_repair", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void ac_mend_repairs_worn_armor(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 80631);
        SoldierGameTests.arena(ctx, 6);
        Vec3 at = new Vec3(20.5, 1, 30.5);
        SoldierGameTests.spawnHeld(ctx, at, -90, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] start = {-1};
        int[] bottles = {0};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                ServerPlayer p = SoldierGameTests.unit(ctx);
                if (p == null) return;
                bot[0] = p;
                start[0] = ctx.getTick();
                gear(ctx, p, 0.10f);
                bottles[0] = bottles(p);
                return;
            }
            ServerPlayer p = bot[0];
            long t = ctx.getTick() - start[0];
            var mend = BrainProbe.of(NullArmy.unitOf(p)).legacy("shadow.mend",io.github.noncontextual.playerecho.brain.skill.sustain.MendRepair.class);
            if (t % 40 == 0) SoldierGameTests.log("MEND t=%d armor=%s bottles=%d thrown=%d repairs=%d failures=%d blocked=%s",
                    t, fractions(p), bottles(p), mend.thrown(), mend.repairs(), mend.failures(), mend.blockedBy());
            if (min(p) > 0.90 && bottles(p) < bottles[0]) {
                SoldierGameTests.log("MEND repaired in %d ticks with %d bottles", t, bottles[0] - bottles(p));
                SoldierGameTests.finish(ctx);
                return;
            }
            ctx.assertTrue(t <= LIMIT, "MEND: not repaired within " + LIMIT + " ticks: armor=" + fractions(p) + " bottles " + bottles[0] + " -> " + bottles(p)
                    + " thrown=" + mend.thrown() + " failures=" + mend.failures() + " blocked=" + mend.blockedBy() + " last=" + mend.lastResult());
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_mend_repair", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void ac_mend_holds_with_enemy_close(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 80632);
        SoldierGameTests.arena(ctx, 6);
        Vec3 at = new Vec3(20.5, 1, 30.5);
        Husk husk = SoldierGameTests.dummy(ctx, at.add(2, 0, 0));
        husk.setSilent(true);
        husk.setInvulnerable(true);
        SoldierGameTests.spawnHeld(ctx, at, -90, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] start = {-1};
        int[] bottles = {0}, used = {0}, engaged = {0};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                ServerPlayer p = SoldierGameTests.unit(ctx);
                if (p == null) return;
                bot[0] = p;
                start[0] = ctx.getTick();
                gear(ctx, p, 0.10f);
                bottles[0] = bottles(p);
                used[0] = p.getStats().getValue(Stats.ITEM_USED.get(Items.EXPERIENCE_BOTTLE));
                return;
            }
            ServerPlayer p = bot[0];
            long t = ctx.getTick() - start[0];
            // 敌人贴身：每 tick 跟到兵 2 格内（兵往哪走都跟上）
            Vec3 bp = p.position(), hp = husk.position();
            Vec3 d = new Vec3(hp.x - bp.x, 0, hp.z - bp.z);
            if (d.horizontalDistance() > 2.2) {
                Vec3 to = bp.add(d.normalize().scale(2));
                husk.snapTo(to.x, bp.y, to.z, husk.getYRot(), husk.getXRot());
            }
            var unit = NullArmy.unitOf(p);
            if (unit.target != null && p.distanceTo(husk) <= 6 && p.hasLineOfSight(husk)) engaged[0]++;
            int now = p.getStats().getValue(Stats.ITEM_USED.get(Items.EXPERIENCE_BOTTLE));
            ctx.assertTrue(now == used[0], "MEND: threw an experience bottle with the enemy " + p.distanceTo(husk) + " blocks away at t=" + t
                    + " blocked=" + BrainProbe.of(unit).legacy("shadow.mend.blockedBy()",String.class));
            if (t < HOLD) return;
            ctx.assertTrue(engaged[0] >= HOLD / 2, "MEND: fixture must keep a perceived enemy within 6 blocks: engagedTicks=" + engaged[0]);
            ctx.assertTrue(bottles(p) == bottles[0], "MEND: bottles " + bottles[0] + " -> " + bottles(p) + " with the enemy close");
            SoldierGameTests.log("MEND hold: engaged %d ticks, blocked=%s, armor=%s", engaged[0], BrainProbe.of(unit).legacy("shadow.mend.blockedBy()",String.class), fractions(p));
            husk.discard();
            SoldierGameTests.finish(ctx);
        });
    }

    // ---------------- AC-MEND-KITE-1（design/pvp_092b.md E2）：跑着修与站着修每瓶修回的耐久 ----------------

    /** 追兵每 tick 朝兵走的格数、开追时离兵的格数；场地 arena_open 80 格，兵从 x = 25 朝 +x 跑 */
    static final double KITE_CHASE = 0.25, KITE_START = 20;
    static final int KITE_LIMIT = 500;

    /** 对照：同样的甲和瓶、场上没有敌人，站着修 */
    @GameTest(environment = "fakesoldiers-gametest:ac_mend_kite", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void mend_kite_1_standing_control(GameTestHelper ctx) {
        kite(ctx, 80641, false, null, Double.NaN);
    }

    /** 验收：敌人在 20 格处追，抽到跑跳的兵 */
    @GameTest(environment = "fakesoldiers-gametest:ac_mend_kite", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void mend_kite_1_run_jump(GameTestHelper ctx) {
        kite(ctx, 80642, true, "true", Double.NaN);
    }

    /** 验收：敌人在 20 格处追，没抽到跑跳的兵（只疾跑） */
    @GameTest(environment = "fakesoldiers-gametest:ac_mend_kite", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void mend_kite_1_run_sprint(GameTestHelper ctx) {
        kite(ctx, 80643, true, "false", Double.NaN);
    }

    /** 量法（作者 11-11「经验瓶投掷角度可以不一样」）：跑跳着扔，俯仰扫 20 / 35 / 50 / 65 / 80°，只量不判（evidence 见 mendRepair.json pitchKite） */
    @GameTest(environment = "fakesoldiers-gametest:ac_mend_kite_sweep", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void mend_kite_sweep_20(GameTestHelper ctx) {
        kite(ctx, 80651, true, "true", 20);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_mend_kite_sweep", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void mend_kite_sweep_35(GameTestHelper ctx) {
        kite(ctx, 80652, true, "true", 35);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_mend_kite_sweep", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void mend_kite_sweep_50(GameTestHelper ctx) {
        kite(ctx, 80653, true, "true", 50);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_mend_kite_sweep", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void mend_kite_sweep_65(GameTestHelper ctx) {
        kite(ctx, 80654, true, "true", 65);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_mend_kite_sweep", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void mend_kite_sweep_80(GameTestHelper ctx) {
        kite(ctx, 80655, true, "true", 80);
    }

    /**
     * 胸甲 10%、主背包 64 瓶；chased 时兵扔出第一瓶那一 tick 在它身后（−x）KITE_START 格放敌对尸壳，之后每 tick 朝兵走 KITE_CHASE 格（停在 noRepairRange 外 1 格）。
     * 修到全部 &gt; stopAbove 为止：记瓶数、胸甲修回的耐久点 / 瓶、修甲期间（第一瓶到修好）水平速度中位、与敌人的距离（第一瓶时 → 修好时）。
     * jump = 钉 mend.kiteJump；pitch 不是 NaN 时用反射把这名兵的 pitchKite 换掉（量法用，正式值在 mendRepair.json）
     */
    private static void kite(GameTestHelper ctx, long seed, boolean chased, String jump, double pitch) {
        SoldierGameTests.reset(ctx, seed);
        SoldierGameTests.arena(ctx, 6);
        if (!Double.isNaN(pitch)) SoldierGameTests.bestBot();
        Vec3 at = new Vec3(25.5, 1, 40.5);
        Husk[] foe = {null};
        double groundY = ctx.absoluteVec(at).y;
        SoldierGameTests.spawnHeld(ctx, at, -90, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] start = {-1}, first = {-1};
        int[] bottles = {0}, damage = {0};
        double[] dist = {Double.NaN, Double.NaN};
        Vec3[] prev = {null};
        List<Double> speeds = new ArrayList<>();
        String label = chased ? "run jump=" + jump + (Double.isNaN(pitch) ? "" : " pitch=" + pitch) : "standing";
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                ServerPlayer p = SoldierGameTests.unit(ctx);
                if (p == null) return;
                bot[0] = p;
                start[0] = ctx.getTick();
                GtFixtures.clearBuffSupplies(p);
                gear(ctx, p, 0.10f);
                bottles[0] = bottles(p);
                damage[0] = p.getItemBySlot(EquipmentSlot.CHEST).getDamageValue();
                if (jump != null) NullArmy.unitOf(p).habits.profile().override("mend.kiteJump", jump);
                if (!Double.isNaN(pitch)) pitchKite(BrainProbe.of(NullArmy.unitOf(p)).legacy("shadow.mend", MendRepair.class), pitch);
                return;
            }
            ServerPlayer p = bot[0];
            long t = ctx.getTick() - start[0];
            Vec3 bp = p.position();
            if (first[0] < 0 && bottles(p) < bottles[0]) {
                first[0] = t;
                // 看得见的敌人压过 armorLow 的回血（needs.json armorLowStatus：有敌人先打），所以等这一轮修起来了才放追兵（修到一半由维持类修完）
                if (chased) {
                    foe[0] = SoldierGameTests.dummy(ctx, ctx.relativeVec(bp).add(-KITE_START, 0, 0));
                    foe[0].setSilent(true);
                    foe[0].setInvulnerable(true);
                    dist[0] = KITE_START;
                }
            }
            if (first[0] >= 0) {
                if (prev[0] != null) speeds.add(Math.hypot(bp.x - prev[0].x, bp.z - prev[0].z));
                Husk husk = foe[0];
                if (husk != null) {
                    Vec3 d = new Vec3(bp.x - husk.getX(), 0, bp.z - husk.getZ());
                    double len = d.horizontalDistance(), keep = MendRepair.Params.of(io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().skill("mendRepair").json).noRepairRange() + 1;
                    if (len > keep) {
                        Vec3 to = husk.position().add(d.normalize().scale(Math.min(KITE_CHASE, len - keep)));
                        husk.snapTo(to.x, groundY, to.z, husk.getYRot(), husk.getXRot());
                    }
                }
                prev[0] = bp;
            }
            var mend = BrainProbe.of(NullArmy.unitOf(p)).legacy("shadow.mend", MendRepair.class);
            if (t % 40 == 0) SoldierGameTests.log("MEND-KITE %s t=%d armor=%s bottles=%d thrown=%d failures=%d blocked=%s",
                    label, t, fractions(p), bottles(p), mend.thrown(), mend.failures(), mend.blockedBy());
            boolean done = min(p) > MendRepair.Params.of(io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().skill("mendRepair").json).stopAbove() && first[0] >= 0;
            if (!done && t <= KITE_LIMIT) return;
            int used = bottles[0] - bottles(p), points = damage[0] - p.getItemBySlot(EquipmentSlot.CHEST).getDamageValue();
            if (foe[0] != null) dist[1] = Math.hypot(foe[0].getX() - bp.x, foe[0].getZ() - bp.z);
            double median = SoldierGameTests.median(speeds);
            SoldierGameTests.log("AC-MEND-KITE-1 %s done=%s in %d ticks: bottles=%d chest points=%d per bottle=%.2f speed median=%.3f distance %.1f -> %.1f failures=%d",
                    label, done, t, used, points, used == 0 ? 0 : points / (double) used, median, dist[0], dist[1], mend.failures());
            if (foe[0] != null) foe[0].discard();
            ctx.assertTrue(done, "AC-MEND-KITE-1 " + label + ": not repaired within " + KITE_LIMIT + " ticks: " + fractions(p) + " bottles used " + used);
            if (chased && Double.isNaN(pitch)) {
                ctx.assertTrue(median >= 0.2, "AC-MEND-KITE-1 " + label + ": median horizontal speed while repairing " + median + " < 0.2");
                ctx.assertTrue(dist[1] >= dist[0] - 0.5, "AC-MEND-KITE-1 " + label + ": distance to the chaser " + dist[0] + " -> " + dist[1]);
                ctx.assertTrue(used <= Math.ceil(1.3 * STANDING_BOTTLES), "AC-MEND-KITE-1 " + label + ": " + used + " bottles, standing " + STANDING_BOTTLES + " (limit 1.3x)");
            }
            SoldierGameTests.finish(ctx);
        });
    }

    /** 站着修到 stopAbove 的瓶数（同夹具 mend_kite_1_standing_control 11-11 实测；ac_mend_repairs_worn_armor 42） */
    static final int STANDING_BOTTLES = 41;

    /** 换掉这名兵 MendRepair 的 pitchKite（Params 是 record，按分量重建） */
    static void pitchKite(MendRepair mend, double pitch) {
        try {
            var f = MendRepair.class.getDeclaredField("prm");
            f.setAccessible(true);
            var old = (MendRepair.Params) f.get(mend);
            var comps = MendRepair.Params.class.getRecordComponents();
            Object[] args = new Object[comps.length];
            Class<?>[] types = new Class<?>[comps.length];
            for (int i = 0; i < comps.length; i++) {
                types[i] = comps[i].getType();
                args[i] = comps[i].getName().equals("pitchKite") ? pitch : comps[i].getAccessor().invoke(old);
            }
            f.set(mend, MendRepair.Params.class.getDeclaredConstructor(types).newInstance(args));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 穿上 4 件带经验修补的钻石甲（胸甲耐久打到 chest，其余满耐久），背包里原有的经验瓶清掉，主背包格 20 放 64 瓶（走取瓶事务） */
    static void gear(GameTestHelper ctx, ServerPlayer p, float chest) {
        var mending = ctx.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.MENDING);
        for (int i = 0; i < 4; i++) {
            ItemStack st = new ItemStack(DIAMOND[i]);
            st.enchant(mending, 1);
            if (SLOTS[i] == EquipmentSlot.CHEST) st.setDamageValue(Math.round(st.getMaxDamage() * (1 - chest)));
            p.setItemSlot(SLOTS[i], st);
        }
        for (int i = 0; i < 36; i++) if (p.getInventory().getItem(i).is(Items.EXPERIENCE_BOTTLE)) p.getInventory().setItem(i, ItemStack.EMPTY);
        p.getInventory().setItem(20, new ItemStack(Items.EXPERIENCE_BOTTLE, 64));
    }

    static int bottles(ServerPlayer p) {
        return SoldierGameTests.count(p, s -> s.is(Items.EXPERIENCE_BOTTLE));
    }

    static double fraction(ItemStack st) {
        return st.isEmpty() || !st.isDamageableItem() ? 1 : 1 - (double) st.getDamageValue() / st.getMaxDamage();
    }

    static double min(ServerPlayer p) {
        double m = 1;
        for (EquipmentSlot s : SLOTS) m = Math.min(m, fraction(p.getItemBySlot(s)));
        return m;
    }

    static String fractions(ServerPlayer p) {
        StringBuilder b = new StringBuilder();
        for (EquipmentSlot s : SLOTS) b.append(String.format("%.2f ", fraction(p.getItemBySlot(s))));
        return b.toString().trim();
    }
}
