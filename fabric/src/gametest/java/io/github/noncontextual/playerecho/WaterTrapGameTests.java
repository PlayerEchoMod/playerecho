package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.brain.perception.ItemFacts;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.Swim;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/**
 * 水里的陷阱（docs/design/water_exit.md，录像 2026-11-14T15_22_21：48 名兵在睡莲 / 淹没的废墟天花板下溺水 7261 次、运河里挖墙 5908 下）：
 * 兵掉进水里、首领在岸上或高处，量溺水伤害、顶着天花板的 tick、泡在水里的 tick、漂在水里时挖掉的方块。
 * 判：溺水 0、漂着挖块 0（dig 场景每兵至多挖开缺口的 2 格）、场地快照里被挖掉的固体 0（dig 场景不判）、每名兵碰水后按期上岸、结束时没有兵又泡在水里。
 * 场景：lily = 部分盖着睡莲的池子（兵在睡莲下面的水里）；ceiling = 淹到顶的石板天花板，一个 3 × 3 的洞通到岸边（兵在天花板下、气不满）；
 * canal_bank / canal_high = 6 宽 6 深、水面以上 4 格墙的运河，24 格外有台阶出口，首领在岸上 / 30 格高的柱顶，兵从 10 格高处掉进去。
 */
public class WaterTrapGameTests {
    // ---------------- 量：每兵溺水、漂着挖块（全服事件，按 UUID 记） ----------------

    static final Map<UUID, int[]> DROWN = new HashMap<>();
    /** [0] 全部挖掉的块，[1] 碰着水且脚不着地时挖掉的块 */
    static final Map<UUID, int[]> BROKE = new HashMap<>();
    private static boolean registered;

    static synchronized void register() {
        if (registered) return;
        registered = true;
        ServerLivingEntityEvents.AFTER_DAMAGE.register((e, src, base, taken, blocked) -> {
            if (e instanceof ServerPlayer p && src.is(DamageTypes.DROWN)) DROWN.computeIfAbsent(p.getUUID(), k -> new int[1])[0]++;
        });
        PlayerBlockBreakEvents.AFTER.register((w, player, pos, state, be) -> {
            int[] c = BROKE.computeIfAbsent(player.getUUID(), k -> new int[2]);
            c[0]++;
            if (player.isInWater() && !player.onGround()) c[1]++;
        });
    }


    /** 不能飞出去：拿走鞘翅、烟花、珍珠、风弹；方块与镐留着（录像里的兵都带着） */
    static void noFlight(ServerPlayer p, boolean blocks) {
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (ItemCaps.glider(s) || ItemCaps.flightFirework(s) || s.is(Items.FIREWORK_ROCKET) || s.is(Items.ENDER_PEARL) || s.is(Items.WIND_CHARGE)
                    || !blocks && s.getItem() instanceof BlockItem) inv.setItem(i, ItemStack.EMPTY);
        }
        if (ItemCaps.glider(p.getItemBySlot(EquipmentSlot.CHEST))) p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
    }

    /**
     * 一名兵：出生点、档、开场的气、按场地几何量的到最近出口的格数（水平曼哈顿 + 往上）。上岸期限 = max(场景的期限, 60 + 1.2 × 格数 × 这一档的每格 tick)：
     * 漂着划（档 0）每格 10.2 tick、疾跑游泳 5.6 tick（swimming.md §1.3），24 格外的出口漂着划要 245 tick，固定 200 tick 对它在物理上做不到
     */
    record Spec(Vec3 at, int tier, int air, int exit, int extra) {
        Spec(Vec3 at, int tier, int air, int exit) {
            this(at, tier, air, exit, 0);
        }

        /** extra = 出口本身要花的 tick（dig 场景：漂着挖开缺口的两格） */
        int deadline(int base) {
            return (int) Math.max(base, 60 + 1.2 * exit * (tier >= 1 ? Swim.SPRINT_SWIM : Moves.SWIM)) + extra;
        }
    }

    /** 下合金镐漂着挖一格石头：原版 5 tick × 脚不着地 5 = 25 tick，加对准 / 挖完的冷却约 5 tick */
    static final int NOTCH_TICKS = 2 * 30;

    /** 一名兵的记录 */
    static final class Rec {
        final Spec spec;
        UUID id;
        long wetAt = -1, dryAt = -1;
        int wetTicks, pinned, maxPinRun, pinRun, drown0, broke0, brokeAfloat0, wetRun, reWetMax, reWets;
        String tag = "?";

        Rec(Spec s) {
            spec = s;
        }
    }

    // ---------------- 场景 ----------------

    /** 池 x 28..51、z 28..51，水 y 1..5（水面那格 y 5），四周岸 y 1..5（脚高 6）；(x + z) % 3 ≠ 0 的格水面上一格放睡莲（约 2 / 3 盖住）。兵在 y 2 的水里 */
    @GameTest(environment = "fakesoldiers-gametest:ac_water_trap_lily", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_water_trap_lily(GameTestHelper ctx) {
        reset(ctx, 31101);
        arena(ctx, 20);
        GtFixtures.fillQuiet(ctx, 20, 1, 20, 59, 5, 59, Blocks.STONE.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 28, 1, 28, 51, 5, 51, Blocks.WATER.defaultBlockState());
        for (int x = 28; x <= 51; x++) for (int z = 28; z <= 51; z++)
            if ((x + z) % 3 != 0) ctx.getLevel().setBlock(ctx.absolutePos(new BlockPos(x, 6, z)), Blocks.LILY_PAD.defaultBlockState(), Block.UPDATE_CLIENTS);
        List<Spec> s = new ArrayList<>();
        int[][] at = {{34, 34}, {39, 40}, {44, 36}, {36, 45}, {46, 46}, {31, 40}, {41, 31}, {48, 40}};
        for (int i = 0; i < at.length; i++) {
            int x = at[i][0], z = at[i][1];
            s.add(new Spec(new Vec3(x + 0.5, 2, z + 0.5), i % 4, 300, 1 + Math.min(Math.min(x - 28, 51 - x), Math.min(z - 28, 51 - z))));
        }
        run(ctx, "AC-WATER-TRAP lily", "gt_m_wtl", new Vec3(56.5, 6, 39.5), s, 200, 700, new int[]{26, 0, 26, 53, 7, 53}, true, 0);
    }

    /**
     * 池 x 28..51、z 28..51，水 y 1..4，y 5 整片石板天花板（淹到顶：水面贴着天花板），只在 x 49..51、z 38..40 留 3 × 3 的洞（洞里水到 y 5、上面是空气），
     * 洞东边就是岸（x ≥ 52，脚高 6）。兵在天花板下 y 2 的水里，离洞 5–19 格、开场的气 80–300（够真人游到洞口）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_water_trap_ceiling", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_water_trap_ceiling(GameTestHelper ctx) {
        reset(ctx, 31102);
        arena(ctx, 20);
        GtFixtures.fillQuiet(ctx, 20, 1, 20, 59, 5, 59, Blocks.STONE.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 28, 1, 28, 51, 4, 51, Blocks.WATER.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 49, 5, 38, 51, 5, 40, Blocks.WATER.defaultBlockState());
        int[][] at = {{44, 39, 0, 80}, {44, 35, 3, 120}, {40, 42, 2, 120}, {38, 34, 1, 200}, {34, 39, 3, 300}, {32, 30, 0, 300}, {36, 46, 3, 200}, {42, 30, 2, 160}};
        List<Spec> s = new ArrayList<>();
        // 到洞的格数：到 x 49..51、z 38..40 的曼哈顿距离 + 浮上洞口 1 格 + 上岸 1 格
        for (int[] a : at) s.add(new Spec(new Vec3(a[0] + 0.5, 2, a[1] + 0.5), a[2], a[3], Math.max(0, 49 - a[0]) + Math.max(0, Math.max(38 - a[1], a[1] - 40)) + 2));
        run(ctx, "AC-WATER-TRAP ceiling", "gt_m_wtc", new Vec3(56.5, 6, 39.5), s, 200, 700, new int[]{26, 0, 26, 53, 7, 53}, true, 0);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_water_trap_canal_bank", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_water_trap_canal_bank(GameTestHelper ctx) {
        canal(ctx, "bank", new Vec3(30.5, 11, 28.5));
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_water_trap_canal_high", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_water_trap_canal_high(GameTestHelper ctx) {
        canal(ctx, "high", new Vec3(29.5, 41, 28.5));
    }

    /** 同 high，台阶挪到 z 64..68（离落水处 32–44 格） */
    @GameTest(environment = "fakesoldiers-gametest:ac_water_trap_canal_far", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_water_trap_canal_far(GameTestHelper ctx) {
        canal(ctx, "far", new Vec3(29.5, 41, 28.5));
    }

    /** 同 high，没有台阶（墙一路到头）：出口只有贴墙放一块踩上去（兵带着方块） */
    @GameTest(environment = "fakesoldiers-gametest:ac_water_trap_canal_noexit", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_water_trap_canal_noexit(GameTestHelper ctx) {
        canal(ctx, "noexit", new Vec3(29.5, 41, 28.5));
    }

    /**
     * 同 noexit，兵身上没有方块（搭完路、垫完柱子以后常见）：没有岸、放不了块，出口只有对着墙挖一个两格高的缺口站进去（复核 11-15：改前出水找不到出口、
     * Moves 又不许漂着挖，兵一直漂着）。漂着挖块每兵至多 2 格（缺口）；上岸以后爬墙归爬升（不判）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_water_trap_canal_dig", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_water_trap_canal_dig(GameTestHelper ctx) {
        canal(ctx, "dig", new Vec3(29.5, 41, 28.5));
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_water_trap_canal_dig_salt1", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_water_trap_canal_dig_salt1(GameTestHelper ctx) {
        canal(ctx, "dig", new Vec3(29.5, 41, 28.5), 1);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_water_trap_canal_dig_salt2", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_water_trap_canal_dig_salt2(GameTestHelper ctx) {
        canal(ctx, "dig", new Vec3(29.5, 41, 28.5), 2);
    }

    /**
     * 运河：水 x 36..41（6 宽）、z 4..51、y 1..6（水面那格 y 6），两岸石头 y 1..10（脚高 11：水面以上 4 格墙）；北头 z 52..56 是 x 36..37 两格宽的台阶
     * （每格高 1，脚高 7 → 11），z 57 起是实心岸。兵从 y 16 掉进 z 24..32 那一段（离台阶 20–28 格）。high：首领站在 (29, 11..40, 28) 一根 1 × 1 柱顶
     */
    private void canal(GameTestHelper ctx, String variant, Vec3 lead) {
        canal(ctx, variant, lead, SEED_SALT);
    }

    private void canal(GameTestHelper ctx, String variant, Vec3 lead, long salt) {
        reset(ctx, 31103 + variant.hashCode(), salt);
        arena(ctx, 44);
        boolean walled = variant.equals("noexit") || variant.equals("dig");
        int stair = variant.equals("far") ? 64 : walled ? 72 : 52;
        GtFixtures.fillQuiet(ctx, 20, 1, 3, 57, 10, 78, Blocks.STONE.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 36, 1, 4, 41, 6, stair - 1, Blocks.WATER.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 36, 7, 4, 41, 10, stair + 4, Blocks.AIR.defaultBlockState());
        GtFixtures.fillQuiet(ctx, 38, 1, stair, 41, 6, stair + 4, Blocks.WATER.defaultBlockState());
        if (!walled) for (int k = 0; k <= 4; k++) GtFixtures.fillQuiet(ctx, 36, 1, stair + k, 37, 6 + k, stair + k, Blocks.STONE.defaultBlockState());
        else GtFixtures.fillQuiet(ctx, 36, 1, stair, 37, 6, stair + 4, Blocks.WATER.defaultBlockState());
        if (!variant.equals("bank")) GtFixtures.fillQuiet(ctx, 29, 11, 28, 29, 40, 28, Blocks.STONE.defaultBlockState());
        List<Spec> s = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            double x = i % 2 == 0 ? 37.5 : 40.5;
            // 到台阶第一级（x 36..37、z = stair）的格数；没有台阶时贴墙放一块就在旁边
            int exit = walled ? 2 : stair - (24 + i) + (int) Math.max(0, x - 37.5);
            s.add(new Spec(new Vec3(x, 16, 24.5 + i), i % 4, 300, exit, variant.equals("dig") ? NOTCH_TICKS : 0));
        }
        boolean dig = variant.equals("dig");
        String tag = "AC-WATER-TRAP canal " + variant + (dig ? " salt=" + salt : "");
        run(ctx, tag, "gt_m_wt" + variant.charAt(0), lead, s, 200, 700, new int[]{33, 0, 3, 44, 11, 77}, !dig, dig ? 2 : 0);
    }

    // ---------------- 跑与判 ----------------

    /** 全部上岸以后再看多久：期间又下水的（掉回去、走下去游别的路）每一趟都要按期出来 */
    static final int AFTER = 200;

    /**
     * 首领钉在 lead；兵按 specs 出生（档、开场的气在登记那一 tick 设）。每 tick 记：碰水的 tick、第一次上岸（着地、不碰水）、溺水、顶着天花板（眼睛在水下、
     * 碰撞箱往上 0.06 格就碰到方块）、挖块。全部上岸后再看 AFTER tick 或到 limit 结束，打一行 RESULT 再判。
     * blocks = 兵带着方块（false = 拿走方块、给一把镐）；afloatMax = 每兵许漂着挖开几格（0 = 一格也不许；dig 场景 2 = 缺口）。带着方块的场景出口都是岸 / 放块，
     * 场地里被挖掉的固体必须是 0（漂着 / 踩在河底对墙挖的都算：挖块事件按「碰水且不着地」分类，踩着运河底挖墙分不出来，快照分得出）
     */
    private void run(GameTestHelper ctx, String tag, String name, Vec3 lead, List<Spec> specs, int dryWithin, int limit, int[] region, boolean blocks, int afloatMax) {
        register();
        // 场地里的固体（不含睡莲）开场时的快照：结束时数被挖成空气 / 水的格，与挖块事件互相核对
        Map<BlockPos, BlockState> solid0 = new HashMap<>();
        var w = ctx.getLevel();
        for (int x = region[0]; x <= region[3]; x++) for (int y = region[1]; y <= region[4]; y++) for (int z = region[2]; z <= region[5]; z++) {
            BlockPos at = ctx.absolutePos(new BlockPos(x, y, z));
            BlockState b = w.getBlockState(at);
            if (!b.isAir() && b.getFluidState().isEmpty() && !b.is(Blocks.LILY_PAD)) solid0.put(at, b);
        }
        int n = specs.size();
        Rec[] recs = new Rec[n];
        for (int i = 0; i < n; i++) recs[i] = new Rec(specs.get(i));
        Vec3 m0 = ctx.absoluteVec(lead);
        MinecraftServer server = ctx.getLevel().getServer();
        GtBots.spawn(server, name, m0, 0, 0, ctx.getLevel().dimension().identifier());
        long[] st = {0, -1, -1};
        ctx.failIfEver(() -> {
            if (st[0] == 3) return;
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) {
                if (st[0] > 0) {
                    st[0] = 3;
                    throw error(ctx, "%s: leader left", tag);
                }
                return;
            }
            if (m.position().distanceToSqr(m0) > 1e-4) m.snapTo(m0);
            if (st[0] == 0) {
                for (Rec r : recs) spawn(ctx, r.spec.at, -90f, TroopFixture.SOLDIER, m.getUUID());
                st[0] = 1;
                return;
            }
            List<ServerPlayer> us = units(ctx);
            if (st[0] == 1) {
                if (us.size() < n) return;
                // 出生点最近的那名兵对应这一份 spec
                List<ServerPlayer> left = new ArrayList<>(us);
                for (Rec r : recs) {
                    ServerPlayer best = null;
                    double bd = Double.MAX_VALUE;
                    Vec3 want = ctx.absoluteVec(r.spec.at);
                    for (ServerPlayer q : left) {
                        double d = q.position().distanceToSqr(want.x, q.getY(), want.z);
                        if (d < bd) {
                            bd = d;
                            best = q;
                        }
                    }
                    left.remove(best);
                    r.id = best.getUUID();
                    r.tag = best.getName().getString();
                    noFlight(best, blocks);
                    if (!blocks) {
                        // AG1128 R16, AC-KIT-1
                        DigGameTests.noPickaxe(best);
                        ctx.assertTrue(best.getInventory().add(DigGameTests.pickaxe(ctx)), "the dig fixture must equip a pickaxe");
                    }
                    NullArmy.unitOf(best).nav().swim.tier(r.spec.tier);
                    best.setAirSupply(r.spec.air);
                    r.drown0 = DROWN.getOrDefault(r.id, new int[1])[0];
                    int[] b = BROKE.getOrDefault(r.id, new int[2]);
                    r.broke0 = b[0];
                    r.brokeAfloat0 = b[1];
                }
                st[0] = 2;
                st[1] = ctx.getTick();
                return;
            }
            long t = ctx.getTick() - st[1];
            boolean allDry = true;
            for (Rec r : recs) {
                ServerPlayer q = null;
                for (ServerPlayer u : us) if (u.getUUID().equals(r.id)) q = u;
                if (q == null) continue;
                if (!blocks && r.dryAt < 0) ctx.assertTrue(ItemFacts.blockCount(q) == 0, "the dig fixture must stay without building blocks until dry");
                if (q.isInWater()) {
                    r.wetTicks++;
                    if (r.wetAt < 0) r.wetAt = t;
                    // 上过岸以后又进水：这一趟泡了多久（每一趟都要按期出来）
                    if (r.dryAt >= 0) {
                        if (r.wetRun++ == 0) r.reWets++;
                        r.reWetMax = Math.max(r.reWetMax, r.wetRun);
                    }
                } else r.wetRun = 0;
                if (r.dryAt < 0 && r.wetAt >= 0 && q.onGround() && !q.isInWater()) r.dryAt = t;
                if (r.dryAt < 0) allDry = false;
                boolean pin = q.isUnderWater() && !q.level().noCollision(q, q.getBoundingBox().move(0, 0.06, 0));
                if (pin) {
                    r.pinned++;
                    r.maxPinRun = Math.max(r.maxPinRun, ++r.pinRun);
                } else r.pinRun = 0;
                if (t % 50 == 0) log("%s t=%d %s tier=%d pos=%s air=%d wet=%s sub=%s swimPose=%s ground=%s pin=%d step=%s kind=%s", tag, t, r.tag, r.spec.tier,
                        fmt(ctx.relativeVec(q.position())), q.getAirSupply(), q.isInWater(), q.isUnderWater(), q.isVisuallySwimming(), q.onGround(), r.pinned,
                        NullArmy.unitOf(q).nav().stepDebug(), NullArmy.unitOf(q).nav().pathKind() + " exit=" + NullArmy.unitOf(q).nav().exitDebug() + " climb=" + NullArmy.unitOf(q).nav().climbDebug());
            }
            if (allDry && st[2] < 0) st[2] = t;
            if (t >= limit || st[2] >= 0 && t - st[2] >= AFTER) {
                st[0] = 3;
                int drown = 0, brokeAll = 0, brokeAfloat = 0, dry = 0, late = 0, pinned = 0, wet = 0, overDug = 0, backIn = 0, lateAgain = 0;
                long worst = 0;
                StringBuilder per = new StringBuilder();
                for (Rec r : recs) {
                    int d = DROWN.getOrDefault(r.id, new int[1])[0] - r.drown0;
                    int[] b = BROKE.getOrDefault(r.id, new int[2]);
                    int ba = b[0] - r.broke0, bf = b[1] - r.brokeAfloat0;
                    drown += d;
                    brokeAll += ba;
                    brokeAfloat += bf;
                    pinned += r.pinned;
                    wet += r.wetTicks;
                    long took = r.dryAt < 0 ? -1 : r.dryAt - r.wetAt;
                    if (r.dryAt >= 0) dry++;
                    if (r.dryAt < 0 || took > r.spec.deadline(dryWithin)) late++;
                    if (bf > afloatMax) overDug++;
                    // 上过岸、结束时又在水里（站上放下的块以后掉回去、爬到一半掉下去）
                    ServerPlayer q = null;
                    for (ServerPlayer u : units(ctx)) if (u.getUUID().equals(r.id)) q = u;
                    boolean wetNow = q != null && q.isInWater();
                    if (r.dryAt >= 0 && wetNow) backIn++;
                    // 上岸以后又掉回去 / 又下水：那一趟也要按同一个期限出来（站上放下的块以后掉回去、一直漂着的就红）
                    if (r.reWetMax > r.spec.deadline(dryWithin)) lateAgain++;
                    worst = Math.max(worst, r.dryAt < 0 ? t - Math.max(0, r.wetAt) : took);
                    log("%s SOLDIER %s", tag, String.format(Locale.ROOT, "%s tier%d air%d exit%d: wet@%d dry@%d (%d / %d) wetTicks %d pinned %d (run %d) drown %d broke %d afloat %d reWets %d (longest %d)%s",
                            r.tag, r.spec.tier, r.spec.air, r.spec.exit, r.wetAt, r.dryAt, took, r.spec.deadline(dryWithin), r.wetTicks, r.pinned, r.maxPinRun, d, ba, bf, r.reWets, r.reWetMax,
                            wetNow ? " WET AT END " + (q == null ? "" : fmt(ctx.relativeVec(q.position())) + " exit=" + NullArmy.unitOf(q).nav().exitDebug()) : ""));
                    per.append(String.format(Locale.ROOT, " | %s tier%d air%d exit%d: wet@%d dry@%d (%d / %d) wetTicks %d pinned %d (run %d) drown %d broke %d afloat %d reWets %d (longest %d)%s",
                            r.tag, r.spec.tier, r.spec.air, r.spec.exit, r.wetAt, r.dryAt, took, r.spec.deadline(dryWithin), r.wetTicks, r.pinned, r.maxPinRun, d, ba, bf, r.reWets, r.reWetMax,
                            wetNow ? " WET AT END " + (q == null ? "" : fmt(ctx.relativeVec(q.position())) + " exit=" + NullArmy.unitOf(q).nav().exitDebug()) : ""));
                }
                int dug = 0;
                for (var e : solid0.entrySet()) {
                    BlockState now = w.getBlockState(e.getKey());
                    if (now.isAir() || !now.getFluidState().isEmpty() && !now.is(e.getValue().getBlock())) dug++;
                }
                log("%s RESULT t=%d soldiers=%d dry=%d late(>%d)=%d worstToDry=%d drownEvents=%d pinnedTicks=%d wetTicks=%d brokenAfloat=%d brokenAll=%d solidsGone=%d backInWater=%d%s",
                        tag, t, n, dry, dryWithin, late, worst, drown, pinned, wet, brokeAfloat, brokeAll, dug, backIn, per);
                GtBots.kill(server, name);
                StringBuilder bad = new StringBuilder();
                if (!blocks && brokeAfloat == 0) bad.append(" no blocks dug while afloat");
                if (drown > 0) bad.append(" drowning damage ").append(drown);
                if (overDug > 0) bad.append(" soldiers that broke more than ").append(afloatMax).append(" blocks while afloat ").append(overDug).append(" (total ").append(brokeAfloat).append(')');
                if (blocks && dug > 0) bad.append(" solids gone from the scene ").append(dug);
                if (lateAgain > 0) bad.append(" back in the water after drying and not out again in time ").append(lateAgain).append('/').append(n);
                if (late > 0) bad.append(" not dry in time (max(").append(dryWithin).append(", distance-based)): ").append(late).append('/').append(n);
                if (!bad.isEmpty()) throw error(ctx, "%s:%s", tag, bad);
                finish(ctx);
            }
        });
    }

    private static String fmt(Vec3 v) {
        return String.format(Locale.ROOT, "(%.1f,%.2f,%.1f)", v.x, v.y, v.z);
    }
}
