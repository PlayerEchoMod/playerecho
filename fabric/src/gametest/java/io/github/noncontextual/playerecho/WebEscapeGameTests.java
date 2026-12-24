package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.unit.Soldier;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.brain.skill.escape.WebEscape;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;

/**
 * WebEscape 验收（vexbot_reference §2.4 验收草案，pvp_skills_0806 §6）：兵站在空地上，脚、头两格（单数回合只脚格）落网，三套 kit（只剑 / 剑 + 水桶 / 剑 + 珍珠）
 * 多回合，按真实结果判：网格不再是网、兵出了网、水桶回到背包、珍珠少一颗且人跳出原地。[推] 两条原版机制在这里核：水桶对着网（或在网里低头）倒下的水
 * 会冲掉网（WATER 专项每回合都要靠水脱网）；珍珠从网里扔得出去（PEARL 专项每回合都要靠珍珠脱网）。下界那一套核"水会蒸发的维度从不倒水"。
 * 旧代码上（只有 WebCut）：WATER / PEARL 一次都不会选，专项红
 */
public class WebEscapeGameTests {
    /** PEARL_ONLY：只带珍珠、不带剑（有剑时平地日常砍网，珍珠抽不到，design/web_play.md §1.7） */
    static final int SWORD = 0, BUCKET = 1, PEARL = 2, PEARL_ONLY = 3;
    static final String[] KIT = {"sword", "sword+bucket", "sword+pearl", "pearl"};
    /** 停滞上限：还在网里、这么久网数没变、人没动 0.5 格就算停滞（验收：无 &gt; 40 tick 停滞） */
    static final int STALL = 40;
    static final int ROUND_MAX = 240, SETTLE = 10, SETUP_MAX = 200;

    record Round(int kit, boolean head, WebEscape.Branch first, boolean escaped, int ticks, int maxStill, boolean poured, boolean collected,
                 boolean pearlUsed, double moved, int[] done, int[] failed, int waterChosen) {}

    @FunctionalInterface
    interface Verdict {
        void check(List<Round> rounds);
    }

    /** 场地：世界、兵的站位（绝对坐标，脚底中心）、找兵的范围 */
    record Site(ServerLevel world, Vec3 home, AABB box) {}

    /** 三套 kit 各若干回合（交错），剑 + 水桶的 CUT / WATER 分布与习惯权重一致（二项检验 p ≥ 0.01），剑 + 珍珠只砍不扔（没危险时珍珠不值得，design/web_play.md §1.7）、收水率 ≥ 90%、无 &gt; 40 tick 停滞 */
    @GameTest(environment = "fakesoldiers-gametest:ac_web_escape", structure = "fakesoldiers-gametest:arena_open", maxTicks = 6000)
    public void ac_web_escape_kits(GameTestHelper ctx) {
        reset(ctx, 8601);
        bestBot();
        arena(ctx, 8);
        int[] kits = new int[30];
        for (int i = 0; i < kits.length; i++) kits[i] = i % 5 == 0 ? SWORD : i % 5 == 1 || i % 5 == 3 ? BUCKET : PEARL;
        run(ctx, overworld(ctx), "WEB-ESCAPE kits", kits, Map.of(), rounds -> {
            int[][] by = new int[3][WebEscape.Branch.values().length];
            for (Round r : rounds) {
                if (!r.escaped()) throw error(ctx, "WEB-ESCAPE kits: %s round did not get out of the web (%s)", KIT[r.kit()], r);
                if (r.maxStill() > STALL) throw error(ctx, "WEB-ESCAPE kits: stalled %d ticks (%s)", r.maxStill(), r);
                if (r.first() != null) by[r.kit()][r.first().ordinal()]++;
            }
            // 期望份额按这名兵实际的习惯权重算
            double[] w = weights(ctx);
            double pw = w[1] / (w[0] + w[1]);
            int nb = by[BUCKET][0] + by[BUCKET][1] + by[BUCKET][2];
            double pWater = binomTwoSided(by[BUCKET][1], nb, pw);
            log("WEB-ESCAPE kits distribution: sword CUT %d / %d; sword+bucket CUT %d WATER %d PEARL %d (expect WATER %.3f, binomial p %.3f); "
                            + "sword+pearl CUT %d WATER %d PEARL %d (expect PEARL 0)",
                    by[SWORD][0], by[SWORD][0] + by[SWORD][1] + by[SWORD][2], by[BUCKET][0], by[BUCKET][1], by[BUCKET][2], pw, pWater,
                    by[PEARL][0], by[PEARL][1], by[PEARL][2]);
            if (by[SWORD][1] + by[SWORD][2] > 0) throw error(ctx, "WEB-ESCAPE kits: sword-only kit chose WATER / PEARL");
            if (by[BUCKET][2] > 0 || by[PEARL][1] > 0) throw error(ctx, "WEB-ESCAPE kits: chose a method the kit does not carry");
            if (pWater < 0.01) throw error(ctx, "WEB-ESCAPE kits: WATER share %d / %d rejects habit weight %.3f (p %.4f)", by[BUCKET][1], nb, pw, pWater);
            if (by[PEARL][2] > 0) throw error(ctx, "WEB-ESCAPE kits: sword+pearl kit threw %d pearls while the sword could cut", by[PEARL][2]);
            for (Round r : rounds)
                if (r.kit() == PEARL && (r.first() != WebEscape.Branch.CUT || r.pearlUsed() || r.done()[0] != 1))
                    throw error(ctx, "WEB-ESCAPE kits: sword+pearl round did not simply cut out (%s)", r);
            collectRate(ctx, rounds, "WEB-ESCAPE kits");
        }, () -> {});
    }

    /** 只倒水（习惯 CUT / PEARL 置 0）：每回合都靠水脱网（网格不再是网、选的是 WATER、没换做法），水桶收回 ≥ 90% */
    @GameTest(environment = "fakesoldiers-gametest:ac_web_escape", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2000)
    public void ac_web_escape_water(GameTestHelper ctx) {
        reset(ctx, 8602);
        bestBot();
        arena(ctx, 8);
        run(ctx, overworld(ctx), "WEB-ESCAPE water", new int[]{BUCKET, BUCKET, BUCKET, BUCKET, BUCKET, BUCKET},
                Map.of("webEscape.cut", 0.0, "webEscape.pearl", 0.0), rounds -> {
                    for (Round r : rounds) {
                        if (r.first() != WebEscape.Branch.WATER || !r.escaped() || r.done()[1] != 1 || r.failed()[1] != 0 || !r.poured())
                            throw error(ctx, "WEB-ESCAPE water: %s web did not wash away by water (%s)", r.head() ? "feet+head" : "feet", r);
                        if (r.maxStill() > STALL) throw error(ctx, "WEB-ESCAPE water: stalled %d ticks (%s)", r.maxStill(), r);
                    }
                    collectRate(ctx, rounds, "WEB-ESCAPE water");
                }, () -> {});
    }

    /**
     * 墙缝里的网、没有剑 / 剪刀（O11 阶段 C #13 no_tools，作者录像 11-20：对着头格那张网的侧面倒水，水从旁边一格冲进两张网）：网头顶是石砖、
     * 左右两侧是墙，只有前后两格空着。水桶照样是候选（倒水格改为头格那张网旁边的空格），每回合靠水出网、收回水桶。
     * 改前倒水格只认最上面那张网的正上方一格：头顶是石砖时 WATER 不是候选，没有剑、不扔珍珠就一直困在网里
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_web_escape", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2000)
    public void ac_web_escape_water_gap(GameTestHelper ctx) {
        reset(ctx, 8607);
        bestBot();
        arena(ctx, 8);
        Site site = overworld(ctx);
        run(ctx, site, "WEB-ESCAPE water gap", new int[]{BUCKET, BUCKET, BUCKET, BUCKET},
                Map.of("webEscape.cut", 0.0, "webEscape.pearl", 0.0), r -> r != 1, new Hook() {
                    @Override
                    public void trapped(ServerPlayer p) {
                        p.getInventory().setItem(0, ItemStack.EMPTY);
                        ServerLevel w = site.world();
                        BlockPos feet = p.blockPosition();
                        for (int y = 0; y <= 1; y++) {
                            w.setBlockAndUpdate(feet.offset(0, y, 1), Blocks.STONE_BRICKS.defaultBlockState());
                            w.setBlockAndUpdate(feet.offset(0, y, -1), Blocks.STONE_BRICKS.defaultBlockState());
                        }
                        w.setBlockAndUpdate(feet.above(2), Blocks.STONE_BRICKS.defaultBlockState());
                    }
                }, rounds -> {
                    for (Round r : rounds) {
                        if (r.first() != WebEscape.Branch.WATER || !r.escaped() || r.done()[1] != 1 || r.failed()[1] != 0 || !r.poured())
                            throw error(ctx, "WEB-ESCAPE water gap: %s web did not wash away by water (%s)", r.head() ? "feet+head" : "feet", r);
                        if (r.maxStill() > STALL) throw error(ctx, "WEB-ESCAPE water gap: stalled %d ticks (%s)", r.maxStill(), r);
                    }
                    collectRate(ctx, rounds, "WEB-ESCAPE water gap");
                }, () -> {});
    }

    /**
     * 头脚都在网里、只扔珍珠（design/web_play.md §2，0.8.6 关掉珍珠分支的那种情形）：6 回合每回合脚、头两格都落网，每回合都靠珍珠出网
     * （选的是 PEARL、没换做法、珍珠少一颗、人跳出原地 ≥ 1.5 格），无 &gt; 40 tick 停滞
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_web_escape_pearl_headfeet", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void ac_web_escape_pearl_headfeet(GameTestHelper ctx) {
        reset(ctx, 86050000L);
        bestBot();
        arena(ctx, 8);
        run(ctx, overworld(ctx), "WEB-ESCAPE pearl head+feet", new int[]{PEARL_ONLY, PEARL_ONLY, PEARL_ONLY, PEARL_ONLY, PEARL_ONLY, PEARL_ONLY},
                Map.of(), r -> true, new Hook() {
                    @Override
                    public void tick(ServerPlayer p, long tick) {
                        // 珍珠逐 tick 轨迹（design/web_play.md §2 追查）：位置、速度、所在格方块、年龄
                        for (var pe : p.getEnderPearls())
                            if (pe.tickCount <= 40) log("WEB-ESCAPE pearl trace t%d age %d pos %s vel %s block %s removed %s", tick, pe.tickCount, pe.position(), pe.getDeltaMovement(),
                                    pe.level().getBlockState(pe.blockPosition()).getBlock(), pe.isRemoved());
                    }
                }, rounds -> {
                    for (Round r : rounds) {
                        if (!r.head() || r.first() != WebEscape.Branch.PEARL || !r.escaped() || !r.pearlUsed() || r.moved() < 1.5 || r.done()[2] != 1 || r.failed()[2] != 0)
                            throw error(ctx, "WEB-ESCAPE pearl head+feet: did not pearl out of the web (%s)", r);
                        if (r.maxStill() > STALL) throw error(ctx, "WEB-ESCAPE pearl head+feet: stalled %d ticks (%s)", r.maxStill(), r);
                    }
                }, () -> {});
    }

    /**
     * 珍珠在飞时没了（0.8.6 那次失败的机制：同批另一项测试收尾时清掉了全服的末影珍珠）：扔出后第 2 tick 把这名兵的珍珠拿掉。兵要当场判珍珠失败
     * （pearlGone，不等 25 tick 的 flight）、换砍网出来；5 回合都出网，无 &gt; 40 tick 停滞。没剑时珍珠才划算（design/web_play.md §1.7）：第 0、4 回合被困时先收走剑，
     * 珍珠没了再还剑；第 1–3 回合有剑直接砍。第 4 回合在同一格、没有剑和水，只能靠珍珠：退避期内不许扔，退避过后要扔得出来（珍珠没有被永久禁用）。
     * 失败记忆按 backoff_audit_1207 §6.1 / §6.3 H5：同一格、同前提下第 k 次失败后成功率乘 odds = 1 − 2^(−Δt / (RETRY_HALF_PEARL × k))，
     * odds 不到 1/2（Δt &lt; RETRY_HALF_PEARL × k）时不许重扔，之后可以再试
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_web_escape_pearl_lost", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void ac_web_escape_pearl_lost(GameTestHelper ctx) {
        reset(ctx, 86060000L);
        bestBot();
        arena(ctx, 8);
        long[] seenAt = {-1}, lostAt = {-1};
        int[] strikes = {0};
        List<String> early = new ArrayList<>();
        ItemStack[] sword = {ItemStack.EMPTY};
        int[] trappedRounds = {0}, swordAt = {-1};
        run(ctx, overworld(ctx), "WEB-ESCAPE pearl lost", new int[]{PEARL, PEARL, PEARL, PEARL, PEARL},
                Map.of("webEscape.cut", 0.001, "webEscape.water", 0.0, "webEscape.pearl", 1.0), r -> true, new Hook() {
                    @Override
                    public void trapped(ServerPlayer p) {
                        int n = trappedRounds[0]++;
                        if (n != 0 && n != 4) return;
                        swordAt[0] = -1;
                        var inv = p.getInventory();
                        for (int i = 0; i < inv.getContainerSize() && swordAt[0] < 0; i++)
                            if (inv.getItem(i).is(Items.DIAMOND_SWORD)) {
                                swordAt[0] = i;
                                sword[0] = inv.getItem(i).copy();
                                inv.setItem(i, ItemStack.EMPTY);
                            }
                    }

                    @Override
                    public void tick(ServerPlayer p, long tick) {
                        if (p.getEnderPearls().isEmpty()) {
                            seenAt[0] = -1;
                            return;
                        }
                        if (seenAt[0] < 0) {
                            seenAt[0] = tick;
                            if (lostAt[0] >= 0) {
                                // 失败记忆 odds 到 1/2 之前珍珠的效用过不了「交给寻路」那条线（design/web_play.md §1.7），这是不许重扔的下界
                                int need = io.github.noncontextual.playerecho.brain.control.route.Primitives.RETRY_HALF_PEARL * strikes[0];
                                if (tick - 1 - lostAt[0] < need) early.add("threw " + (tick - 1 - lostAt[0]) + " ticks after loss #" + strikes[0] + " (needs " + need + ")");
                            }
                        }
                        if (tick - seenAt[0] >= 2) {
                            for (var pe : new ArrayList<>(p.getEnderPearls())) pe.discard();
                            lostAt[0] = tick;
                            strikes[0]++;
                            if (!sword[0].isEmpty()) {
                                p.getInventory().setItem(swordAt[0], sword[0]);
                                sword[0] = ItemStack.EMPTY;
                            }
                        }
                    }
                }, rounds -> {
                    Round r0 = rounds.get(0);
                    if (r0.first() != WebEscape.Branch.PEARL || r0.failed()[2] != 1 || r0.done()[0] != 1 || !r0.escaped())
                        throw error(ctx, "WEB-ESCAPE pearl lost: did not fall back to cutting after the pearl vanished (%s)", r0);
                    if (!early.isEmpty()) throw error(ctx, "WEB-ESCAPE pearl lost: threw again while the pearl was in failure memory: %s", early);
                    for (int i = 1; i <= 3; i++)
                        if (rounds.get(i).first() != WebEscape.Branch.CUT || rounds.get(i).pearlUsed())
                            throw error(ctx, "WEB-ESCAPE pearl lost: round %d had a sword but did not simply cut (%s)", i, rounds.get(i));
                    Round r4 = rounds.get(4);
                    if (r4.first() != WebEscape.Branch.PEARL || !r4.pearlUsed() || r4.failed()[2] != 1)
                        throw error(ctx, "WEB-ESCAPE pearl lost: with only pearls left the back-off never ended (%s)", r4);
                    for (Round r : rounds) {
                        if (!r.escaped() || r.done()[0] != 1) throw error(ctx, "WEB-ESCAPE pearl lost: did not cut out (%s)", r);
                        if (r.maxStill() > STALL) throw error(ctx, "WEB-ESCAPE pearl lost: stalled %d ticks (%s)", r.maxStill(), r);
                    }
                }, () -> {});
    }

    /**
     * 珍珠在冷却（被困那一刻刚扔过）：PEARL 习惯拉满也不是候选，当场选砍网（VexBot 有珍珠在冷却时整 tick 空转，vexbot_reference §2.1 问题 2），
     * 4 回合第一个做法都是 CUT、没扔珍珠
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_web_escape_pearl_cooldown", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void ac_web_escape_pearl_cooldown(GameTestHelper ctx) {
        reset(ctx, 86070000L);
        bestBot();
        arena(ctx, 8);
        run(ctx, overworld(ctx), "WEB-ESCAPE pearl cooldown", new int[]{PEARL, PEARL, PEARL, PEARL},
                Map.of("webEscape.cut", 0.6, "webEscape.water", 0.0, "webEscape.pearl", 100.0), r -> r % 2 == 0, new Hook() {
                    @Override
                    public void trapped(ServerPlayer p) {
                        p.getCooldowns().addCooldown(new ItemStack(Items.ENDER_PEARL), 100);
                    }
                }, rounds -> {
                    for (Round r : rounds) {
                        if (r.first() != WebEscape.Branch.CUT || !r.escaped() || r.done()[0] != 1 || r.pearlUsed())
                            throw error(ctx, "WEB-ESCAPE pearl cooldown: did not cut while the pearl was cooling (%s)", r);
                        if (r.maxStill() > STALL) throw error(ctx, "WEB-ESCAPE pearl cooldown: stalled %d ticks (%s)", r.maxStill(), r);
                    }
                }, () -> {});
    }

    /**
     * 首回合开始砍头顶网后施加挖掘疲劳 II，要求换水。第二回合脚下网没有失败记忆，提前疲劳应直接用水。
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_web_escape_cut_switch", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void ac_web_escape_cut_switch(GameTestHelper ctx) {
        reset(ctx, 86080000L);
        bestBot();
        arena(ctx, 8);
        run(ctx, overworld(ctx), "WEB-ESCAPE cut switch", new int[]{BUCKET, BUCKET, BUCKET, BUCKET},
                Map.of("webEscape.cut", 100.0, "webEscape.water", 0.25, "webEscape.pearl", 0.0), r -> r % 2 == 0, new Hook() {
                    int round;

                    @Override
                    public void trapped(ServerPlayer p) {
                        if (++round > 1) fatigue(p);
                    }

                    @Override
                    public void tick(ServerPlayer p, long tick) {
                        if (round != 1) return;
                        WebEscape we = BrainProbe.of(NullArmy.unitOf(p)).legacy("shadow.webEscape", WebEscape.class);
                        if (we.branch() == WebEscape.Branch.CUT && !p.hasEffect(net.minecraft.world.effect.MobEffects.MINING_FATIGUE)) fatigue(p);
                    }

                    private void fatigue(ServerPlayer p) {
                        p.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.MINING_FATIGUE, 400, 1));
                    }
                }, rounds -> {
                    // 砍过失败的格在失败记忆里（(DIG, 格) 200 tick）：同一格的后几回合直接倒水，也算对
                    Round r0 = rounds.get(0);
                    if (r0.first() != WebEscape.Branch.CUT || r0.failed()[0] < 1)
                        throw error(ctx, "WEB-ESCAPE cut switch: first round did not try and fail cutting (%s)", r0);
                    Round r1 = rounds.get(1);
                    if (r1.first() != WebEscape.Branch.WATER || r1.failed()[0] != 0)
                        throw error(ctx, "WEB-ESCAPE cut switch: known slow cut should go straight to water (%s)", r1);
                    for (Round r : rounds) {
                        if (r.done()[1] != 1 || !r.escaped()) throw error(ctx, "WEB-ESCAPE cut switch: did not get out by water (%s)", r);
                        if (r.maxStill() > STALL) throw error(ctx, "WEB-ESCAPE cut switch: stalled %d ticks (%s)", r.maxStill(), r);
                    }
                    collectRate(ctx, rounds, "WEB-ESCAPE cut switch");
                }, () -> {});
    }

    /** 回合里的额外动作（GameTest 自己做的扰动）：每 tick（落网之后）与落网那一刻 */
    interface Hook {
        default void tick(ServerPlayer p, long tick) {}

        default void trapped(ServerPlayer p) {}

        Hook NONE = new Hook() {};
    }

    /** 测试框里这名兵的三个做法权重（webEscape.cut / water / pearl） */
    static double[] weights(GameTestHelper ctx) {
        AABB box = ctx.getBounds().inflate(4);
        for (ServerPlayer q : ctx.getLevel().players())
            if (NullArmy.isUnit(q.getName().getString()) && box.contains(q.position())) {
                var h = NullArmy.unitOf(q).habits.profile();
                return new double[]{h.num("webEscape.cut", 0.6), h.num("webEscape.water", 0.25), h.num("webEscape.pearl", 0)};
            }
        throw error(ctx, "WEB-ESCAPE kits: soldier gone before the verdict");
    }

    /**
     * 只带珍珠（没有剑、没有水桶）：每回合都靠珍珠从网里出去（珍珠少一颗、人跳出原地 ≥ 1.5 格、选的是 PEARL、没换做法）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_web_escape", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2000)
    public void ac_web_escape_pearl(GameTestHelper ctx) {
        reset(ctx, 8603);
        bestBot();
        arena(ctx, 8);
        run(ctx, overworld(ctx), "WEB-ESCAPE pearl", new int[]{PEARL_ONLY, PEARL_ONLY, PEARL_ONLY, PEARL_ONLY, PEARL_ONLY}, Map.of(), rounds -> {
            for (Round r : rounds) {
                if (r.first() != WebEscape.Branch.PEARL || !r.escaped() || !r.pearlUsed() || r.moved() < 1.5 || r.done()[2] != 1 || r.failed()[2] != 0)
                    throw error(ctx, "WEB-ESCAPE pearl: %s did not pearl out of the web (%s)", r.head() ? "feet+head" : "feet", r);
                if (r.maxStill() > STALL) throw error(ctx, "WEB-ESCAPE pearl: stalled %d ticks (%s)", r.maxStill(), r);
            }
        }, () -> {});
    }

    /** 下界（水会蒸发）：剑 + 水桶、习惯把 WATER 拉到 100 倍，WATER 选中次数仍 = 0，靠砍网出来 */
    @GameTest(environment = "fakesoldiers-gametest:ac_web_escape", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void ac_web_escape_nether_no_water(GameTestHelper ctx) {
        reset(ctx, 8604);
        bestBot();
        MinecraftServer server = ctx.getLevel().getServer();
        ServerLevel nether = server.getLevel(net.minecraft.world.level.Level.NETHER);
        ctx.assertTrue(nether != null, "nether world is required");
        // 下界里一块封闭的平台：石头地面、玻璃围墙、上方 6 格空气（远离别的测试）
        BlockPos o = new BlockPos(7016 + (ctx.absolutePos(BlockPos.ZERO).getX() & 0x3F0), 96, 7016);
        net.minecraft.world.level.ChunkPos chunk = new net.minecraft.world.level.ChunkPos(o);
        nether.setChunkForced(chunk.x, chunk.z, true);
        for (int x = -7; x <= 7; x++) for (int z = -7; z <= 7; z++) for (int y = -1; y <= 7; y++) {
            boolean wall = Math.abs(x) == 7 || Math.abs(z) == 7;
            nether.setBlockAndUpdate(o.offset(x, y, z), y == -1 || y == 7 ? Blocks.STONE.defaultBlockState() : wall ? Blocks.GLASS.defaultBlockState() : Blocks.AIR.defaultBlockState());
        }
        Site site = new Site(nether, Vec3.atBottomCenterOf(o), new AABB(o).inflate(8));
        Runnable cleanup = () -> {
            Dismissal.dismissWhere(server, q -> q.level() == nether && site.box().contains(q.position()));
            nether.setChunkForced(chunk.x, chunk.z, false);
        };
        run(ctx, site, "WEB-ESCAPE nether", new int[]{BUCKET, BUCKET, BUCKET, BUCKET, BUCKET, BUCKET}, Map.of("webEscape.water", 100.0), rounds -> {
            int water = 0;
            for (Round r : rounds) {
                water += r.waterChosen();
                if (!r.escaped()) throw error(ctx, "WEB-ESCAPE nether: did not get out of the web (%s)", r);
            }
            log("WEB-ESCAPE nether: WATER chosen %d times in %d rounds", water, rounds.size());
            if (water != 0) throw error(ctx, "WEB-ESCAPE nether: WATER chosen %d times", water);
        }, cleanup);
    }

    static Site overworld(GameTestHelper ctx) {
        Vec3 home = ctx.absoluteVec(new Vec3(40.5, 1, 40.5));
        return new Site(ctx.getLevel(), home, ctx.getBounds().inflate(4));
    }

    /**
     * 回合循环：站到 home、清掉身边的网与水、按 kit 重发物品与习惯 → 站稳 SETTLE tick → 脚、头两格落网（单数回合只脚格）→ 等兵出网且 WebEscape 收完尾
     * （收水、等珍珠）→ 记一回合。珍珠在冷却 / 还在飞时不开下一回合（冷却中的珍珠不是候选，会把分布带偏）
     */
    static void run(GameTestHelper ctx, Site site, String tag, int[] kits, Map<String, Double> habits, Verdict verdict, Runnable cleanup) {
        run(ctx, site, tag, kits, habits, r -> r % 2 == 0, Hook.NONE, verdict, cleanup);
    }

    /** head = 第 r 回合头格也落网；hook = 回合里的额外动作 */
    static void run(GameTestHelper ctx, Site site, String tag, int[] kits, Map<String, Double> habits, java.util.function.IntPredicate headRound, Hook hook,
                    Verdict verdict, Runnable cleanup) {
        // 场地可能在测试框外（下界里的测试平台）：同批别的测试的清理不碰它（LiveTests）
        LiveTests.claim(ctx, site.world(), site.box());
        MinecraftServer server = ctx.getLevel().getServer();
        ServerLevel w = site.world();
        boolean[] spawned = {false};
        ServerPlayer[] bot = {null};
        int[] round = {0}, stage = {0}, webs = {0}, still = {0}, pearls = {0};
        long[] at = {0}, progress = {0};
        int[][] base = new int[3][];
        int[] baseWater = {0}, basePoured = {0};
        BlockPos[] feet = {null}, head = {null};
        Vec3[] start = {null}, last = {null};
        List<Round> rounds = new ArrayList<>();
        ctx.failIfEver(() -> {
            try {
                if (round[0] >= kits.length) return;
                if (!spawned[0]) {
                    forgetCachedIds(server);
                    // 「最好的兵」按登记那一刻的开关抽（BotSpawning.Pending.best）：同批别的测试开场的 reset 可能已把全局开关关掉，出兵这一刻重新打开
                    //（11-21 o11/reds：r4 / r5 本批的兵按随机档抽，pearl 第 0 回合失手、water 第 1 回合没收水）
                    bestBot();
                    if (!GtFixtures.troop(w, site.home(), -90f, TroopFixture.SOLDIER, null, false)) throw error(ctx, "%s: spawn refused", tag);
                    spawned[0] = true;
                    return;
                }
                if (bot[0] == null) {
                    for (ServerPlayer q : w.players())
                        if (NullArmy.isUnit(q.getName().getString()) && site.box().contains(q.position())) bot[0] = q;
                    if (bot[0] == null) return;
                    dropSavedPearls(bot[0]);
                }
                ServerPlayer p = bot[0];
                BotUnit u = NullArmy.unitOf(p);
                if (u == null || BrainProbe.of(u).legacy("shadow",Soldier.class) == null || BrainProbe.of(u).legacy("shadow.webEscape",io.github.noncontextual.playerecho.brain.skill.escape.WebEscape.class) == null) return;
                WebEscape we = BrainProbe.of(u).legacy("shadow.webEscape",io.github.noncontextual.playerecho.brain.skill.escape.WebEscape.class);
                long tick = ctx.getTick();
                int kit = kits[round[0]];
                boolean withHead = headRound.test(round[0]);
                switch (stage[0]) {
                    case 0 -> {
                        // 上一回合的尾巴（收水、珍珠在飞 / 冷却）做完才开下一回合
                        if (we.busy() || !p.getEnderPearls().isEmpty() || p.getCooldowns().isOnCooldown(new ItemStack(Items.ENDER_PEARL))) {
                            if (tick - at[0] > SETUP_MAX && at[0] > 0) throw error(ctx, "%s: round %d could not start (busy %s)", tag, round[0], we.busy());
                            return;
                        }
                        BlockPos h0 = BlockPos.containing(site.home());
                        for (int x = -5; x <= 5; x++) for (int z = -5; z <= 5; z++) for (int y = 0; y <= 4; y++) {
                            BlockPos q = h0.offset(x, y, z);
                            if (!w.getBlockState(q).isAir() && (w.getBlockState(q).is(Blocks.COBWEB) || !w.getFluidState(q).isEmpty()))
                                w.setBlockAndUpdate(q, Blocks.AIR.defaultBlockState());
                        }
                        var inv = p.getInventory();
                        inv.clearContent();
                        if (kit != PEARL_ONLY) inv.setItem(0, new ItemStack(Items.DIAMOND_SWORD));
                        if (kit == BUCKET) inv.setItem(1, new ItemStack(Items.WATER_BUCKET));
                        if (kit == PEARL || kit == PEARL_ONLY) inv.setItem(2, new ItemStack(Items.ENDER_PEARL, 16));
                        inv.setSelectedSlot(0);
                        p.removeAllEffects();
                        habits.forEach((k, v) -> u.habits.profile().override(k, v));
                        // 传送回同一格 = 兵眼里「又走回扔珍珠出来的那片网」（design/web_play.md §1.7 不连扔）：带珍珠的回合隔一回合挪开 2 格
                        double dx = (kit == PEARL || kit == PEARL_ONLY) && round[0] % 2 == 1 ? 2 : 0;
                        p.snapTo(site.home().x + dx, site.home().y, site.home().z, -90f, 0f);
                        p.setDeltaMovement(Vec3.ZERO);
                        p.setHealth(p.getMaxHealth());
                        p.getFoodData().setFoodLevel(20);
                        at[0] = tick;
                        stage[0] = 1;
                    }
                    case 1 -> {
                        if (tick - at[0] < SETTLE || !p.onGround()) {
                            if (tick - at[0] > SETUP_MAX) throw error(ctx, "%s: round %d never settled at %s", tag, round[0], p.position());
                            return;
                        }
                        feet[0] = p.blockPosition();
                        head[0] = BlockPos.containing(p.getX(), p.getEyeY(), p.getZ());
                        w.setBlockAndUpdate(feet[0], Blocks.COBWEB.defaultBlockState());
                        if (withHead) w.setBlockAndUpdate(head[0], Blocks.COBWEB.defaultBlockState());
                        hook.trapped(p);
                        start[0] = last[0] = p.position();
                        pearls[0] = count(p, s -> s.is(Items.ENDER_PEARL));
                        base[0] = we.done.clone();
                        base[1] = we.failed.clone();
                        base[2] = we.chosen.clone();
                        baseWater[0] = we.collected;
                        basePoured[0] = we.poured;
                        webs[0] = webs(w, feet[0], head[0]);
                        at[0] = progress[0] = tick;
                        still[0] = 0;
                        stage[0] = 2;
                    }
                    default -> {
                        hook.tick(p, tick);
                        boolean inWeb = w.getBlockState(p.blockPosition()).is(Blocks.COBWEB)
                                || w.getBlockState(BlockPos.containing(p.getX(), p.getEyeY(), p.getZ())).is(Blocks.COBWEB);
                        int left = webs(w, feet[0], head[0]);
                        if (left != webs[0] || p.position().distanceTo(last[0]) >= 0.5) {
                            webs[0] = left;
                            last[0] = p.position();
                            progress[0] = tick;
                        }
                        if (inWeb) still[0] = Math.max(still[0], (int) (tick - progress[0]));
                        // 珍珠出手即释放双手，传送后再等飞行结果结算。
                        boolean end = !inWeb && !we.busy() && we.branch() == null, timeout = tick - at[0] > ROUND_MAX;
                        if (!end && !timeout) return;
                        int[] d = new int[WebEscape.Branch.values().length], f = new int[WebEscape.Branch.values().length];
                        for (int i = 0; i < d.length; i++) {
                            d[i] = we.done[i] - base[0][i];
                            f[i] = we.failed[i] - base[1][i];
                        }
                        boolean poured = we.poured > basePoured[0];
                        boolean collected = poured && count(p, s -> s.is(Items.WATER_BUCKET)) >= 1 && we.collected > baseWater[0];
                        Round r = new Round(kit, withHead, we.firstChoice, end, (int) (tick - at[0]), still[0], poured, collected,
                                count(p, s -> s.is(Items.ENDER_PEARL)) < pearls[0], p.position().distanceTo(start[0]), d, f,
                                we.chosen[1] - base[2][1]);
                        rounds.add(r);
                        log("%s round %d kit %s web %s: first %s escaped %s in %d ticks, maxStill %d, poured %s collected %s pearl %s moved %.1f done %s failed %s",
                                tag, round[0], KIT[kit], withHead ? "feet+head" : "feet", r.first(), r.escaped(), r.ticks(), r.maxStill(), r.poured(),
                                r.collected(), r.pearlUsed(), r.moved(), java.util.Arrays.toString(d), java.util.Arrays.toString(f));
                        round[0]++;
                        stage[0] = 0;
                        at[0] = tick;
                        if (round[0] >= kits.length) {
                            verdict.check(rounds);
                            cleanup.run();
                            finish(ctx);
                        }
                    }
                }
            } catch (RuntimeException e) {
                cleanup.run();
                round[0] = kits.length;
                throw e;
            }
        });
    }

    static int webs(ServerLevel w, BlockPos feet, BlockPos head) {
        return (w.getBlockState(feet).is(Blocks.COBWEB) ? 1 : 0) + (!head.equals(feet) && w.getBlockState(head).is(Blocks.COBWEB) ? 1 : 0);
    }

    /** 倒了水的回合里水桶收回的比例 ≥ 90%（档 3） */
    static void collectRate(GameTestHelper ctx, List<Round> rounds, String tag) {
        int poured = 0, collected = 0;
        for (Round r : rounds) {
            if (!r.poured()) continue;
            poured++;
            if (r.collected()) collected++;
        }
        log("%s: water collected %d / %d", tag, collected, poured);
        if (collected < lineNeed(0.9, poured)) throw error(ctx, "%s: water collected %d / %d < 90%%", tag, collected, poured);
    }

    /** 双侧精确二项检验：概率不超过观测值那一项的所有结果的概率和 */
    static double binomTwoSided(int k, int n, double p) {
        if (n == 0) return 1;
        double[] pmf = new double[n + 1];
        for (int i = 0; i <= n; i++) {
            double c = 1;
            for (int j = 1; j <= i; j++) c = c * (n - i + j) / j;
            pmf[i] = c * Math.pow(p, i) * Math.pow(1 - p, n - i);
        }
        double sum = 0;
        for (int i = 0; i <= n; i++) if (pmf[i] <= pmf[k] * (1 + 1e-9)) sum += pmf[i];
        return Math.min(1, sum);
    }

    /**
     * AC-WEB-LOOP-1（fix/d1-air 报告：#13 no_tools 加盐 1 那名兵）：#13 蜘蛛网地形（墙上 1 格宽的口子里两格高的网，绕墙头多走约 10 格），
     * 没剑没水桶、有珍珠。修前：扔珍珠出网后路又穿回同一张网，再困再扔，5 颗珍珠后摔死（298 tick）。修后：回到扔珍珠出来的那片网时珍珠的成功率按「又回来了」打折，交回寻路走过去，到首领身边、只扔 1 颗
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_web_escape", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_web_pearl_no_loop(GameTestHelper ctx) {
        long salt1 = 0x9E3779B97F4A7C15L;
        // no_tools 仍带风弹、鞘翅和水桶，风弹也计入 projectiles。此处只发珍珠。
        TerrainRunGameTests.run(ctx, 2002482208L * 31 + salt1, (long) "ac_terrain_ko_t13_no_tools".hashCode() * 31 + salt1, "ac_web_pearl_no_loop", 13, "no_tools", true, true, "minecraft:ender_pearl", r -> {
            log("AC-WEB-LOOP-1 outcome=%s ticks=%d projectiles=%d", r.outcome(), r.ticks(), r.projectiles());
            ctx.assertTrue("arrived".equals(r.outcome()), "AC-WEB-LOOP-1: " + r.outcome() + " after " + r.ticks() + " ticks, " + r.projectiles() + " pearls");
            ctx.assertTrue(r.projectiles() == 1, "AC-WEB-LOOP-1: threw " + r.projectiles() + " pearls (web loop)");
        });
    }
}
