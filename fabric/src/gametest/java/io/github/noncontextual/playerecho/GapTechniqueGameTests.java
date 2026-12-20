package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.brain.core.Need;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.UUID;

/**
 * 拉开 / 回血族迁到新架构（v3_contracts §6 M5-A）：拉开的做法被需要层 + 候选集选中才做，做完交回需要层。
 * 夹具同 N3NeedGameTests（血 7.5：逃逸线 8 以下、回血线 10 以下；快捷栏剑 + 金苹果，没有珍珠 / 鞘翅 / 风弹）；敌人是敌对队伍里的村民（不还手，回满血不死）
 */
public class GapTechniqueGameTests {
    /** 敌对村民：1024 血、不会走开（移速 0，击退照样吃）；ai = false 时完全不动 */
    static Villager foe(GameTestHelper ctx, Vec3 at, String team, boolean ai) {
        var server = ctx.getLevel().getServer();
        var board = server.getScoreboard();
        var t = board.getPlayerTeam(team);
        if (t == null) t = board.addPlayerTeam(team);
        Villager v = ctx.spawn(EntityType.VILLAGER, at);
        v.setNoAi(!ai);
        v.setSilent(true);
        v.setPersistenceRequired();
        v.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
        v.setHealth(1024f);
        v.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
        board.addPlayerToTeam(v.getScoreboardName(), t);
        GtFixtures.enemyTeam(team, true);
        return v;
    }

    static double flat(ServerPlayer p, Villager v) {
        return Math.hypot(p.getX() - v.getX(), p.getZ() - v.getZ());
    }

    /**
     * AC-M5A-1（brain_v3_target §9 验收）：没有任何逃生道具、残血、敌人贴身（1.8 格）→ 避险选疾跑击退：一次疾跑攻击（出手时在疾跑）把对手击退（8 tick 内被推开 ≥ 0.5 格），
     * 本兵转身跑跳把距离拉开 ≥ 5 格，随后开吃；开吃前只出手这一次
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_m5a_knock_gap", structure = "fakesoldiers-gametest:arena_open", maxTicks = 700)
    public void m5a_sprint_knockback_gap_then_eat(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 51001);
        SoldierGameTests.arena(ctx, 6);
        Vec3 at = new Vec3(20.5, 1, 30.5);
        String team = "gt_m5a_knock";
        Villager v = foe(ctx, at.add(1.8, 0, 0), team, true);
        SoldierGameTests.spawnHeld(ctx, at, -90, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] start = {-1}, hitAt = {-1}, eatAt = {-1};
        double[] d0 = {0}, best = {0}, kb = {0};
        Vec3[] foeAtHit = {null};
        boolean[] sprintAtHit = {false}, chosen = {false};
        int[] swingsBeforeEat = {0};
        java.util.concurrent.atomic.AtomicReference<java.util.function.BiConsumer<UUID, String>> probe = new java.util.concurrent.atomic.AtomicReference<>();
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                ServerPlayer p = SoldierGameTests.unit(ctx);
                if (p == null) return;
                bot[0] = p;
                start[0] = ctx.getTick();
                N3NeedGameTests.kit(p, false);
                N3NeedGameTests.lowHp(p);
                d0[0] = best[0] = flat(p, v);
                UUID me = p.getUUID();
                probe.set((id, owner) -> {
                    if (!id.equals(me) || eatAt[0] >= 0) return;
                    swingsBeforeEat[0]++;
                    if (hitAt[0] < 0) {
                        hitAt[0] = ctx.getTick() - start[0];
                        sprintAtHit[0] = p.isSprinting();
                        foeAtHit[0] = v.position();
                    }
                });
                GtInput.clickProbes.add(probe.get());
                return;
            }
            ServerPlayer p = bot[0];
            long t = ctx.getTick() - start[0];
            if ("gap:sprintKnockback".equals(BrainProbe.of(p).primarySkill())) chosen[0] = true;
            if (hitAt[0] >= 0 && t - hitAt[0] <= 8) kb[0] = Math.max(kb[0], Math.hypot(v.getX() - foeAtHit[0].x, v.getZ() - foeAtHit[0].z));
            if (eatAt[0] < 0) {
                best[0] = Math.max(best[0], flat(p, v));
                if (N3NeedGameTests.eating(p)) eatAt[0] = t;
            }
            if (v.getHealth() < 1000) v.setHealth(1024f);
            if (eatAt[0] < 0 && t < 400) return;
            GtInput.clickProbes.remove(probe.get());
            GtFixtures.enemyTeam(team, false);
            SoldierGameTests.log("AC-M5A-1 chosen=%s hit@%d sprint=%s knockback=%.2f d0=%.2f best=%.2f eat@%d swingsBeforeEat=%d need=%s",
                    chosen[0], hitAt[0], sprintAtHit[0], kb[0], d0[0], best[0], eatAt[0], swingsBeforeEat[0], N3NeedGameTests.need(p));
            ctx.assertTrue(chosen[0], "AC-M5A-1: sprint knockback was never the main skill (need " + N3NeedGameTests.need(p) + ")");
            ctx.assertTrue(hitAt[0] >= 0 && sprintAtHit[0], "AC-M5A-1: no sprinting hit (hit@" + hitAt[0] + ", sprinting " + sprintAtHit[0] + ")");
            ctx.assertTrue(kb[0] >= 0.5, "AC-M5A-1: the opponent was not knocked back (moved " + kb[0] + " within 8 ticks of the hit)");
            ctx.assertTrue(best[0] - d0[0] >= 5, "AC-M5A-1: gap " + d0[0] + " -> " + best[0] + " before eating (want ≥ 5 more)");
            ctx.assertTrue(eatAt[0] >= 0, "AC-M5A-1: did not start eating within 400 ticks (need " + N3NeedGameTests.need(p) + ")");
            ctx.assertTrue(swingsBeforeEat[0] == 1, "AC-M5A-1: " + swingsBeforeEat[0] + " swings before eating (want exactly one)");
            v.discard();
            SoldierGameTests.finish(ctx);
        });
    }

    /** AC-M5A-2 夹具：出兵后至少等这么多 tick、且站在地上才放网（同 WebEscapeGameTests.SETTLE / SETUP_MAX） */
    static final int WEB_SETTLE = 10, WEB_SETUP_MAX = 200;

    /**
     * AC-M5A-2（v3.1 §6 场景 (e)）：脚、头两格是蛛网，残血、只有剑与金苹果、敌人贴身（1.5 格，不动）→ 当前需要是避险、主技能是脱网（不选拉开再吃，
     * 网没破之前不出手、不开吃、主技能不是任何拉开做法）；脱网后再回状态，500 tick 内开吃。
     * 夹具（11-05 夜 D6）：照 WebEscapeGameTests，出兵落地站稳后才在脚、头两格放网，下一 tick 校验兵真在网里（原先出兵那一 tick 就放，兵还在落，网放在了身体上方，
     * 兵从没进网：v3c free@-1、ate@43）；残血与计时从放网起算
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_m5a_web_first", structure = "fakesoldiers-gametest:arena_open", maxTicks = 800)
    public void m5a_web_low_hp_untraps_first(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 51002);
        SoldierGameTests.arena(ctx, 6);
        Vec3 at = new Vec3(20.5, 1, 30.5);
        String team = "gt_m5a_web";
        Villager v = foe(ctx, at.add(1.5, 0, 0), team, false);
        SoldierGameTests.spawnHeld(ctx, at, -90, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] spawned = {-1}, start = {-1}, freeAt = {-1}, eatAt = {-1};
        BlockPos[] feet = {null}, head = {null};
        boolean[] untrapChosen = {false}, gapWhileTrapped = {false};
        int[] swingsTrapped = {0};
        java.util.concurrent.atomic.AtomicReference<java.util.function.BiConsumer<UUID, String>> probe = new java.util.concurrent.atomic.AtomicReference<>();
        ctx.failIfEver(() -> {
            var w = ctx.getLevel();
            if (bot[0] == null) {
                ServerPlayer p = SoldierGameTests.unit(ctx);
                if (p == null) return;
                bot[0] = p;
                spawned[0] = ctx.getTick();
                N3NeedGameTests.kit(p, false);
                return;
            }
            ServerPlayer p = bot[0];
            if (feet[0] == null) {
                // 落地站稳再放网：出兵那一 tick 兵还在落，放在当时脚下的网在身体上方
                if (ctx.getTick() - spawned[0] < WEB_SETTLE || !p.onGround()) {
                    if (ctx.getTick() - spawned[0] > WEB_SETUP_MAX) throw SoldierGameTests.error(ctx, "AC-M5A-2: soldier never settled on the ground (at %s)", p.position());
                    return;
                }
                feet[0] = p.blockPosition();
                head[0] = BlockPos.containing(p.getX(), p.getEyeY(), p.getZ());
                w.setBlockAndUpdate(feet[0], Blocks.COBWEB.defaultBlockState());
                w.setBlockAndUpdate(head[0], Blocks.COBWEB.defaultBlockState());
                N3NeedGameTests.lowHp(p);
                start[0] = ctx.getTick();
                UUID me = p.getUUID();
                probe.set((id, owner) -> {
                    if (id.equals(me) && freeAt[0] < 0) swingsTrapped[0]++;
                });
                GtInput.clickProbes.add(probe.get());
                return;
            }
            long t = ctx.getTick() - start[0];
            boolean inWeb = w.getBlockState(p.blockPosition()).is(Blocks.COBWEB)
                    || w.getBlockState(BlockPos.containing(p.getX(), p.getEyeY(), p.getZ())).is(Blocks.COBWEB);
            if (t == 1 && !inWeb) throw SoldierGameTests.error(ctx, "AC-M5A-2: fixture: soldier not in the web the tick after placing it (feet %s, at %s)", feet[0], p.position());
            boolean trapped = w.getBlockState(feet[0]).is(Blocks.COBWEB) || w.getBlockState(head[0]).is(Blocks.COBWEB);
            String primary = BrainProbe.of(p).primarySkill();
            if (freeAt[0] < 0) {
                if ("webEscape".equals(primary) && BrainProbe.of(p).need() == Need.AVOID) untrapChosen[0] = true;
                if (primary != null && (primary.startsWith("gap:") || primary.startsWith("escape:") || primary.equals("retreatGap") || primary.equals("sustain")))
                    gapWhileTrapped[0] = true;
                if (N3NeedGameTests.eating(p) && eatAt[0] < 0) eatAt[0] = t;
                if (!trapped) freeAt[0] = t;
            } else if (eatAt[0] < 0 && N3NeedGameTests.eating(p)) eatAt[0] = t;
            if (v.getHealth() < 1000) v.setHealth(1024f);
            if ((freeAt[0] < 0 || eatAt[0] < 0) && t < 500) return;
            GtInput.clickProbes.remove(probe.get());
            GtFixtures.enemyTeam(team, false);
            SoldierGameTests.log("AC-M5A-2 untrapChosen=%s free@%d eat@%d gapWhileTrapped=%s swingsTrapped=%d need=%s",
                    untrapChosen[0], freeAt[0], eatAt[0], gapWhileTrapped[0], swingsTrapped[0], N3NeedGameTests.need(p));
            ctx.assertTrue(untrapChosen[0], "AC-M5A-2: web escape was never AVOID's main skill (need " + N3NeedGameTests.need(p) + ")");
            ctx.assertTrue(freeAt[0] >= 0, "AC-M5A-2: still in the web after 500 ticks");
            ctx.assertTrue(!gapWhileTrapped[0], "AC-M5A-2: a gap / eat technique was chosen while still in the web");
            ctx.assertTrue(eatAt[0] < 0 || eatAt[0] > freeAt[0], "AC-M5A-2: ate (t" + eatAt[0] + ") before leaving the web (t" + freeAt[0] + ")");
            ctx.assertTrue(swingsTrapped[0] == 0, "AC-M5A-2: " + swingsTrapped[0] + " swings while in the web (fought instead of untrapping)");
            ctx.assertTrue(eatAt[0] >= 0, "AC-M5A-2: did not eat within 500 ticks after leaving the web (free@" + freeAt[0] + ")");
            v.discard();
            SoldierGameTests.finish(ctx);
        });
    }

    /** AC-SWORD-D1 两段的长度（tick）：先满血被连击，再残血 */
    static final int D1_COMBO = 800, D1_LOW = 400;

    /**
     * AC-SWORD-D1（design/sword_092.md D1）：剑 kit（只有剑，没有金苹果 / 药 / 珍珠）、身边没有自己人，敌人（不动的尸壳）跟在 3 格；
     * 连续受击触发线钉 0（comboed 恒成立 = 一直算被连打 4 下）满血 800 tick，再压到残血（7.5）400 tick：60 秒里当前需要一 tick 也不是避险，两段都出手
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_sword_d1_no_gap", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1500)
    public void sword_d1_no_heal_no_mate_keeps_fighting(GameTestHelper ctx) {
        comboedSwordKit(ctx, 92101, false);
    }

    /** AC-SWORD-D1 对照：同一夹具快捷栏多一组金苹果 → 被连击时避险照旧出现（夹具确实压得出避险） */
    @GameTest(environment = "fakesoldiers-gametest:ac_sword_d1_apple_gap", structure = "fakesoldiers-gametest:arena_open", maxTicks = 700)
    public void sword_d1_apple_still_avoids(GameTestHelper ctx) {
        comboedSwordKit(ctx, 92102, true);
    }

    private static void comboedSwordKit(GameTestHelper ctx, long seed, boolean apples) {
        SoldierGameTests.reset(ctx, seed);
        SoldierGameTests.arena(ctx, 6);
        Vec3 at = new Vec3(20.5, 1, 30.5);
        var husk = SoldierGameTests.dummy(ctx, at.add(3, 0, 0));
        husk.setSilent(true);
        SoldierGameTests.spawnHeld(ctx, at, -90, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] start = {-1};
        int[] avoid = {0, 0}, swingsAt = {0, 0};
        long[] firstAvoid = {-1};
        N3NeedGameTests.Swings swings = new N3NeedGameTests.Swings();
        String tag = apples ? "AC-SWORD-D1 control (apples)" : "AC-SWORD-D1";
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                ServerPlayer p = SoldierGameTests.unit(ctx);
                if (p == null) return;
                bot[0] = p;
                start[0] = ctx.getTick();
                N3NeedGameTests.kit(p, false);
                if (!apples) p.getInventory().setItem(1, net.minecraft.world.item.ItemStack.EMPTY);
                var h = NullArmy.unitOf(p).habits.profile();
                h.override("escapeExtraTrigger.hitsInRow", 0);
                h.override("retreatHp.enter", 8);
                h.override("retreatHp.exit", 12);
                swings.watch(p.getUUID());
                return;
            }
            ServerPlayer p = bot[0];
            long t = ctx.getTick() - start[0];
            int phase = t < D1_COMBO ? 0 : 1;
            N3NeedGameTests.follow(husk, p, 3);
            husk.setHealth(1024f);
            if (phase == 0) p.setHealth(20);
            else if (p.getHealth() > 7.5f) p.setHealth(7.5f);
            if (N3NeedGameTests.need(p).startsWith("AVOID")) {
                avoid[phase]++;
                if (firstAvoid[0] < 0) firstAvoid[0] = t;
            }
            if (phase == 0) swingsAt[0] = swings.n;
            else swingsAt[1] = swings.n - swingsAt[0];
            boolean done = apples ? firstAvoid[0] >= 0 || t >= 500 : t >= D1_COMBO + D1_LOW;
            if (!done) return;
            swings.restore();
            SoldierGameTests.log("%s avoidTicks combo=%d low=%d firstAvoid@%d swings combo=%d low=%d need=%s",
                    tag, avoid[0], avoid[1], firstAvoid[0], swingsAt[0], swingsAt[1], N3NeedGameTests.need(p));
            if (apples) ctx.assertTrue(firstAvoid[0] >= 0, tag + ": AVOID never came up within 500 ticks (fixture does not press)");
            else {
                ctx.assertTrue(avoid[0] + avoid[1] == 0, tag + ": AVOID for " + avoid[0] + " ticks comboed at full health and " + avoid[1] + " at low health (want 0)");
                ctx.assertTrue(swingsAt[0] > 0 && swingsAt[1] > 0, tag + ": stopped fighting (swings " + swingsAt[0] + " comboed, " + swingsAt[1] + " low)");
            }
            husk.discard();
            SoldierGameTests.finish(ctx);
        });
    }
}
