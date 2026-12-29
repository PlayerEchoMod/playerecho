package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.unit.Soldier;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.unit.BotUnit;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;

/**
 * 0.8.6 弓（design/pvp_skills_0806.md §5 验收）：靶子在 15 格外横向匀速移动，兵 300 tick 内射中 ≥ 1 次。
 * 旧代码上（没有 BowShot）：兵拿着剑追过去近战，6 格外的命中为 0（红）
 */
public class BowShotGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_boss1130_ranged", structure = "fakesoldiers-gametest:arena_open", maxTicks = 580)
    public void wraithUsesAnArrowCrossbowAndFallsBackToTheBow(GameTestHelper ctx) {
        reset(ctx, 11302);
        arena(ctx, 7);
        Vec3 origin = ctx.absoluteVec(new Vec3(20.5, 1, 40.5));
        spawn(ctx, new Vec3(20.5, 1, 40.5), -90, TroopFixture.WRAITH, null);
        var target = dummy(ctx, new Vec3(35.5, 1, 40.5));
        Vec3 targetPosition = target.position();
        ctx.failIfEver(new Runnable() {
            ServerPlayer actor;
            int bowUses, crossbowUses;
            long started, fallback = -1;
            boolean done;

            @Override public void run() {
                if (done) return;
                long now = ctx.getTick();
                if (actor == null) {
                    actor = unit(ctx);
                    if (actor == null) return;
                    actor.getInventory().clearContent();
                    actor.getInventory().add(new ItemStack(Items.BOW));
                    actor.getInventory().add(new ItemStack(Items.CROSSBOW));
                    actor.getInventory().setItem(9, new ItemStack(Items.ARROW, 64));
                    bowUses = actor.getStats().getValue(Stats.ITEM_USED.get(Items.BOW));
                    crossbowUses = actor.getStats().getValue(Stats.ITEM_USED.get(Items.CROSSBOW));
                    started = now;
                }
                actor.snapTo(origin);
                actor.setDeltaMovement(Vec3.ZERO);
                target.snapTo(targetPosition);
                target.setDeltaMovement(Vec3.ZERO);
                int bows = actor.getStats().getValue(Stats.ITEM_USED.get(Items.BOW)) - bowUses;
                int crossbows = actor.getStats().getValue(Stats.ITEM_USED.get(Items.CROSSBOW)) - crossbowUses;
                if (fallback < 0) {
                    ctx.assertTrue(bows == 0 && now - started < 240, "the Wraith picks the usable arrow crossbow with both weapons present");
                    if (crossbows > 0) {
                        int slot = BotInput.hotbar(actor, stack -> stack.is(Items.CROSSBOW));
                        ctx.assertTrue(slot >= 0, "the fired crossbow is still available to remove");
                        actor.getInventory().setItem(slot, ItemStack.EMPTY);
                        fallback = now;
                    }
                } else if (bows > 0) {
                    done = true;
                    target.discard();
                    finish(ctx);
                } else ctx.assertTrue(now - fallback < 240, "the bow is used once the crossbow is unavailable");
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_bow_friendly", structure = "fakesoldiers-gametest:arena_open", maxTicks = 800)
    public void ac_bow_holds_for_an_ally_in_front_but_fires_past_an_ally_behind_the_enemy(GameTestHelper ctx) {
        allyLane(ctx, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_bow_pinned_cancel", structure = "fakesoldiers-gametest:arena_open", maxTicks = 800)
    public void pinnedBowCannotReleaseAnArrowThroughAnAlly(GameTestHelper ctx) {
        allyLane(ctx, true);
    }

    private static void allyLane(GameTestHelper ctx, boolean pinned) {
        reset(ctx, 8618);
        arena(ctx, 8);
        String name = "GtBowFriend";
        Vec3 origin = ctx.absoluteVec(new Vec3(20.5, 1, 40.5));
        spawn(ctx, new Vec3(20.5, 1, 40.5), -90f, TroopFixture.SOLDIER, null);
        CritFixGameTests.spawn(ctx, name, new Vec3(28.5, 1, 40.5), 90);
        Husk target = dummy(ctx, new Vec3(35.5, 1, 40.5));
        ServerPlayer[] shooter = {null};
        long[] start = {-1}, clearAt = {-1};
        int[] uses = {0};
        boolean[] done = {false};
        boolean[] cancelledWhilePinned = {false};
        long[] fullAt = {-1};
        var army = LeaderArmy.nul();
        int[] squad = {-1};
        var savedEquips = army.equips.clone();
        Runnable restore = () -> { if (pinned && squad[0] >= 0) army.equips[squad[0]] = savedEquips[squad[0]]; };
        ctx.failIfEver(() -> {
            if (done[0]) return;
            try {
                var server = ctx.getLevel().getServer();
                ServerPlayer p = shooter[0] == null ? unit(ctx) : shooter[0];
                ServerPlayer ally = server.getPlayerList().getPlayerByName(name);
                if (p == null || ally == null) return;
                if (shooter[0] == null) {
                    shooter[0] = p;
                    var board = server.getScoreboard();
                    var team = board.getPlayerTeam("gt_bow_friend");
                    if (team == null) team = board.addPlayerTeam("gt_bow_friend");
                    team.setAllowFriendlyFire(true);
                    board.addPlayerToTeam(p.getScoreboardName(), team);
                    board.addPlayerToTeam(ally.getScoreboardName(), team);
                    p.getInventory().setItem(8, new ItemStack(Items.BOW));
                    p.getInventory().setItem(9, new ItemStack(Items.ARROW, 64));
                    if (pinned) {
                        squad[0] = army.squadOf(p.getName().getString().toLowerCase(java.util.Locale.ROOT));
                        army.equips[squad[0]] = army.equip(squad[0]).withMain(io.github.noncontextual.playerecho.brain.core.Ceremony.Hold.BOW);
                    }
                    NullArmy.unitOf(p).habits.profile().set("tier.bowShot", 3);
                    uses[0] = p.getStats().getValue(net.minecraft.stats.Stats.ITEM_USED.get(Items.BOW));
                    start[0] = ctx.getTick();
                }
                // Isolate the firing lane; the native bow, brain, draw and cancel path continue to run.
                p.snapTo(origin);
                p.setDeltaMovement(Vec3.ZERO);
                Vec3 friend = ctx.absoluteVec(new Vec3(clearAt[0] < 0 ? 28.5 : 38.5, 1, 40.5));
                ally.snapTo(friend);
                ally.setDeltaMovement(Vec3.ZERO);
                target.snapTo(ctx.absoluteVec(new Vec3(35.5, 1, 40.5)));
                target.setDeltaMovement(Vec3.ZERO);
                int fired = p.getStats().getValue(net.minecraft.stats.Stats.ITEM_USED.get(Items.BOW)) - uses[0];
                var u = NullArmy.unitOf(p);
                var bow = BrainProbe.of(u).legacy("shadow.bow", io.github.noncontextual.playerecho.brain.skill.ranged.BowShot.class);
                ctx.assertTrue(ally.isAlive() && ally.getHealth() == ally.getMaxHealth(), "friendly fire is enabled but the real ally takes no damage");
                if (clearAt[0] < 0) {
                    if (pinned) {
                        if (fullAt[0] < 0 && p.isUsingItem() && p.getUseItem().is(Items.BOW) && p.getTicksUsingItem() >= 20) fullAt[0] = ctx.getTick();
                        var arrows = ctx.getLevel().getEntitiesOfClass(net.minecraft.world.entity.projectile.arrow.Arrow.class,
                                p.getBoundingBox().inflate(32), arrow -> arrow.getOwner() == p);
                        ctx.assertTrue(arrows.isEmpty() && fired == 0, "pinned cancel fired through ally: fullAt=" + fullAt[0] + " uses=" + fired
                                + " arrows=" + arrows.size() + " cancels=" + (bow == null ? 0 : bow.cancels()));
                        if (fullAt[0] >= 0 && bow != null && bow.cancels() > 0 && !p.isUsingItem()) {
                            cancelledWhilePinned[0] = true;
                        }
                    }
                    ctx.assertTrue(fired == 0, "no native arrow release while the visible ally blocks the enemy: " + fired);
                    ctx.assertTrue(ctx.getTick() - start[0] < 240, "the genuine full-draw obstruction reaches its safe cancel window");
                    boolean safeWindow = pinned ? fullAt[0] >= 0 && ctx.getTick() - fullAt[0] >= 120
                            : bow != null && bow.cancels() > 0 && ctx.getTick() - start[0] >= 120;
                    if (safeWindow) {
                        ctx.assertTrue(!pinned || cancelledWhilePinned[0], "full draw must end safely (P-121: by switching slots) even while the ceremony pins the bow");
                        restore.run();
                        clearAt[0] = ctx.getTick();
                        log("AC-BOW-FRIEND front: nativeUses=%d cancels=%d allyHp=%.1f", fired, bow.cancels(), ally.getHealth());
                    }
                    return;
                }
                if (target.getHealth() < 1024 && fired > 0) {
                    done[0] = true;
                    log("AC-BOW-FRIEND behind: nativeUses=%d enemyHp=%.1f allyHp=%.1f", fired, target.getHealth(), ally.getHealth());
                    target.discard();
                    CritFixGameTests.kill(ctx, name);
                    finish(ctx);
                    return;
                }
                ctx.assertTrue(ctx.getTick() - clearAt[0] < 300, "moving the ally behind the enemy permits a native arrow hit");
            } catch (RuntimeException | AssertionError failure) {
                done[0] = true;
                restore.run();
                target.discard();
                CritFixGameTests.kill(ctx, name);
                throw failure;
            }
        });
    }

    /**
     * 12-01 乱战录像：兵的箭 96 中 30 中了自己人（20261202_brawl）。靶子 12 格外，两名自己人贴着它近战（绕着它挪），一名在它身后 3 格横挪；
     * 每段 PHASE tick 计箭中自己人 / 箭中靶子 / 出箭数。第二段把全服视线预算设成 0，模拟大乱战里预算每 tick 用光（LosCache.budget）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_bow_melee_lane", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void archerSparesAlliesMeleeingTheTarget(GameTestHelper ctx) {
        reset(ctx, 12021);
        arena(ctx, 8);
        String[] names = {"GtFfA", "GtFfB", "GtFfC"};
        Vec3 origin = ctx.absoluteVec(new Vec3(20.5, 1, 40.5)), at = ctx.absoluteVec(new Vec3(32.5, 1, 40.5));
        spawn(ctx, new Vec3(20.5, 1, 40.5), -90f, TroopFixture.SOLDIER, null);
        for (int i = 0; i < names.length; i++) CritFixGameTests.spawn(ctx, names[i], new Vec3(33.5 + i, 1, 40.5), 90);
        Husk target = dummy(ctx, new Vec3(32.5, 1, 40.5));
        int savedBudget = io.github.noncontextual.playerecho.brain.perception.LosCache.budget;
        final int PHASE = 600;
        ctx.failIfEver(new Runnable() {
            ServerPlayer actor;
            final ServerPlayer[] allies = new ServerPlayer[names.length];
            final int[] allyHits = new int[2], targetHits = new int[2], shots = new int[2];
            long started = -1;
            int uses;
            boolean done;

            Vec3 allyAt(int i, long age) {
                double a = i == 0 ? Math.PI + .06 * age : i == 1 ? Math.PI + 2 - .045 * age : 0;
                if (i == 2) return at.add(3, 0, Math.sin(.05 * age));
                double r = i == 0 ? 1.0 : 1.2;
                return at.add(r * Math.cos(a), 0, r * Math.sin(a));
            }

            void end() {
                done = true;
                io.github.noncontextual.playerecho.brain.perception.LosCache.budget = savedBudget;
                target.discard();
                for (String n : names) CritFixGameTests.kill(ctx, n);
            }

            @Override public void run() {
                if (done) return;
                try {
                    var server = ctx.getLevel().getServer();
                    if (actor == null) {
                        ServerPlayer p = unit(ctx);
                        if (p == null) return;
                        for (int i = 0; i < names.length; i++) if ((allies[i] = server.getPlayerList().getPlayerByName(names[i])) == null) return;
                        var board = server.getScoreboard();
                        var team = board.getPlayerTeam("gt_bow_melee");
                        if (team == null) team = board.addPlayerTeam("gt_bow_melee");
                        team.setAllowFriendlyFire(true);
                        board.addPlayerToTeam(p.getScoreboardName(), team);
                        for (ServerPlayer a : allies) board.addPlayerToTeam(a.getScoreboardName(), team);
                        p.getInventory().setItem(8, new ItemStack(Items.BOW));
                        p.getInventory().setItem(9, new ItemStack(Items.ARROW, 64));
                        p.getInventory().setItem(10, new ItemStack(Items.ARROW, 64));
                        NullArmy.unitOf(p).habits.profile().set("tier.bowShot", 3);
                        uses = p.getStats().getValue(Stats.ITEM_USED.get(Items.BOW));
                        actor = p;
                        started = ctx.getTick();
                    }
                    long age = ctx.getTick() - started;
                    int phase = age < PHASE ? 0 : 1;
                    io.github.noncontextual.playerecho.brain.perception.LosCache.budget = phase == 0 ? savedBudget : 0;
                    actor.snapTo(origin);
                    actor.setDeltaMovement(Vec3.ZERO);
                    target.snapTo(at);
                    target.setDeltaMovement(Vec3.ZERO);
                    var arrow = net.minecraft.world.damagesource.DamageTypes.ARROW;
                    for (int i = 0; i < allies.length; i++) {
                        ServerPlayer a = allies[i];
                        var src = a.getLastDamageSource();
                        if (a.getHealth() < a.getMaxHealth() && src != null && src.is(arrow) && src.getEntity() == actor) {
                            allyHits[phase]++;
                            log("AC-BOW-MELEE ally hit: ally=%d age=%d offset=%s at %s", i, age, a.position().subtract(at), src.getDirectEntity() == null ? null : src.getDirectEntity().position().subtract(at));
                        }
                        a.setHealth(a.getMaxHealth());
                        a.invulnerableTime = 0;
                        Vec3 to = allyAt(i, age);
                        a.snapTo(to.x, to.y, to.z, 90, 0);
                        a.setDeltaMovement(to.subtract(allyAt(i, age - 1)));
                    }
                    var src = target.getLastDamageSource();
                    if (target.getHealth() < 1024 && src != null && src.is(arrow) && src.getEntity() == actor) targetHits[phase]++;
                    target.setHealth(1024);
                    target.invulnerableTime = 0;
                    int fired = actor.getStats().getValue(Stats.ITEM_USED.get(Items.BOW)) - uses;
                    shots[phase] = fired - (phase == 1 ? shots[0] : 0);
                    if (age < 2 * PHASE) return;
                    log("AC-BOW-MELEE normal budget: shots=%d (%.1f/min) targetHits=%d allyHits=%d | budget 0: shots=%d (%.1f/min) targetHits=%d allyHits=%d",
                            shots[0], shots[0] * 1200.0 / PHASE, targetHits[0], allyHits[0], shots[1], shots[1] * 1200.0 / PHASE, targetHits[1], allyHits[1]);
                    end();
                    String sum = String.format(java.util.Locale.ROOT, "shots %d/%d targetHits %d/%d allyHits %d/%d", shots[0], shots[1], targetHits[0], targetHits[1], allyHits[0], allyHits[1]);
                    // 贴在目标身后 1 格的自己人挨随机散布擦过的那一发收不干净（要收就得几乎不放箭）：每段 ≤ 出箭数的 10%；基线预算 0 段是 6/19
                    ctx.assertTrue(allyHits[0] * 10 <= shots[0] && allyHits[1] * 10 <= shots[1], "arrows hit allies meleeing the target: " + sum);
                    ctx.assertTrue(shots[0] >= 8 && shots[1] >= 8, "the archer keeps shooting: " + sum);
                    ctx.assertTrue(targetHits[0] >= 3 && targetHits[1] >= 3, "the archer still lands arrows on the target: " + sum);
                    finish(ctx);
                } catch (RuntimeException | AssertionError failure) {
                    if (!done) end();
                    throw failure;
                }
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_bow_draw_pressure", structure = "fakesoldiers-gametest:arena_open", maxTicks = 400)
    public void archerRetreatsDuringTheSameDrawWhenTheTargetRushes(GameTestHelper ctx) {
        drawUnderPressure(ctx, 3);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_bow_tier_one", structure = "fakesoldiers-gametest:arena_open", maxTicks = 400)
    public void basicArcherStillFiresUnderTheSamePressure(GameTestHelper ctx) {
        drawUnderPressure(ctx, 1);
    }

    private static void drawUnderPressure(GameTestHelper ctx, int tier) {
        reset(ctx, 8621);
        arena(ctx, 8);
        spawn(ctx, new Vec3(20.5, 1, 40.5), -90f, TroopFixture.SOLDIER, null);
        Vec3 start = ctx.absoluteVec(new Vec3(37.5, 1, 40.5));
        Husk target = dummy(ctx, new Vec3(37.5, 1, 40.5));
        ctx.failIfEver(new Runnable() {
            ServerPlayer actor;
            int initialUses, previousDraw, movingTicks, consecutive, quietTicks;
            long rushedAt = -1;
            double previousX;
            boolean done;

            @Override public void run() {
                if (done) return;
                if (actor == null) {
                    actor = unit(ctx);
                    if (actor == null) return;
                    GtFixtures.clearBuffSupplies(actor);
                    actor.getInventory().setItem(8, new ItemStack(Items.BOW));
                    actor.getInventory().setItem(9, new ItemStack(Items.ARROW, 64));
                    NullArmy.unitOf(actor).habits.profile().set("tier.bowShot", tier);
                    for (String style : java.util.List.of("knock", "crit", "skirmish")) NullArmy.unitOf(actor).habits.profile().set("style." + style, 0);
                    initialUses = actor.getStats().getValue(net.minecraft.stats.Stats.ITEM_USED.get(Items.BOW));
                    previousX = actor.getX();
                }
                int draw = actor.isUsingItem() && actor.getUseItem().is(Items.BOW) ? actor.getTicksUsingItem() : 0;
                double dx = actor.getX() - previousX;
                if (rushedAt < 0 && draw > previousDraw && draw >= 2) {
                    if (Math.abs(dx) < 0.02) quietTicks++;
                    if (draw >= 7) rushedAt = ctx.getTick();
                }
                if (rushedAt >= 0) {
                    long elapsed = ctx.getTick() - rushedAt;
                    target.snapTo(start.add(-Math.min(6, elapsed * 0.34), 0, 0));
                    target.setDeltaMovement(Vec3.ZERO);
                    if (draw > previousDraw && previousDraw > 0 && dx < -0.012) consecutive++;
                    else consecutive = 0;
                    movingTicks = Math.max(movingTicks, consecutive);
                    int uses = actor.getStats().getValue(net.minecraft.stats.Stats.ITEM_USED.get(Items.BOW)) - initialUses;
                    if (uses > 0 && target.getHealth() < 1024 || elapsed >= 150) {
                        done = true;
                        log("AC-BOW-DRAW-PRESSURE tier=%d quiet=%d consecutiveRetreat=%d nativeShots=%d targetHp=%.1f", tier, quietTicks, movingTicks, uses, target.getHealth());
                        ctx.assertTrue(quietTicks >= 2 && (tier >= 2 ? movingTicks >= 3 : movingTicks == 0),
                                "the same pressure should distinguish the basic and advanced execution: quiet=" + quietTicks + " retreat=" + movingTicks);
                        ctx.assertTrue(uses > 0 && target.getHealth() < 1024, "the same engagement must land a real arrow after reacting");
                        target.discard();
                        finish(ctx);
                    }
                }
                previousX = actor.getX();
                previousDraw = draw;
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_bow_falling_target", structure = "fakesoldiers-gametest:arena_open", maxTicks = 450)
    public void fullDrawInterceptsAnObservedFallingTargetBeforeItLands(GameTestHelper ctx) {
        reset(ctx, 8622);
        arena(ctx, 8);
        var targetFloor = new net.minecraft.core.BlockPos(36, 19, 40);
        // Keep the ledge behind the archer wide without hiding the falling target below its front lip.
        for (int x = 16; x <= 20; x++) for (int z = 36; z <= 44; z++)
            ctx.setBlock(new net.minecraft.core.BlockPos(x, 19, z), net.minecraft.world.level.block.Blocks.STONE);
        ctx.setBlock(targetFloor, net.minecraft.world.level.block.Blocks.STONE);
        spawn(ctx, new Vec3(20.5, 20, 40.5), -90f, TroopFixture.SOLDIER, null);
        Husk target = dummy(ctx, new Vec3(36.5, 20, 40.5));
        target.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED).setBaseValue(0);
        double floor = ctx.absoluteVec(new Vec3(36.5, 1, 40.5)).y;
        double launchHeight = target.getY();
        ctx.failIfEver(new Runnable() {
            ServerPlayer actor;
            boolean dropping, done;
            int usesAtStart, fallingTicks;

            @Override public void run() {
                if (done) return;
                if (actor == null) {
                    actor = unit(ctx);
                    if (actor == null) return;
                    actor.getInventory().setItem(8, new ItemStack(Items.BOW));
                    actor.getInventory().setItem(9, new ItemStack(Items.ARROW, 64));
                    NullArmy.unitOf(actor).habits.profile().set("tier.bowShot", 3);
                    usesAtStart = actor.getStats().getValue(net.minecraft.stats.Stats.ITEM_USED.get(Items.BOW));
                }
                if (!dropping && actor.isUsingItem() && actor.getUseItem().is(Items.BOW) && actor.getTicksUsingItem() >= 13) {
                    dropping = true;
                    ctx.setBlock(targetFloor, net.minecraft.world.level.block.Blocks.AIR);
                    target.setNoAi(false);
                    log("AC-BOW-FALL platform removed: tick=%d draw=%d range=%.2f targetY=%.2f",
                            ctx.getTick(), actor.getTicksUsingItem(), actor.distanceTo(target), target.getY() - floor);
                }
                if (!dropping) {
                    ctx.assertTrue(ctx.getTick() < 200, "fall fixture never reached native draw: range=" + actor.distanceTo(target)
                            + " see=" + actor.hasLineOfSight(target) + " actorY=" + actor.getY() + " targetY=" + target.getY()
                            + " hand=" + actor.getMainHandItem() + " use=" + actor.getTicksUsingItem() + " brainTarget=" + NullArmy.unitOf(actor).target);
                    return;
                }
                fallingTicks++;
                var brain = BrainProbe.of(actor);
                var bow = brain.legacy("shadow.bow", io.github.noncontextual.playerecho.brain.skill.ranged.BowShot.class);
                var snap = brain.legacy("shadow.snap", io.github.noncontextual.playerecho.brain.core.Snapshot.class);
                var obs = snap.target();
                var arrows = ctx.getLevel().getEntitiesOfClass(net.minecraft.world.entity.projectile.arrow.Arrow.class,
                        actor.getBoundingBox().inflate(30), arrow -> arrow.getOwner() == actor);
                log("AC-BOW-FALL frame=%d body=%s vel=%s obs=%s obsGround=%s aim=%s pitch=%.2f draw=%d arrows=%s",
                        fallingTicks, target.position().subtract(actor.position()), target.getDeltaMovement(),
                        obs == null ? null : obs.pos, obs == null ? null : obs.onGround,
                        java.util.Arrays.toString(bow.solution()), actor.getXRot(), actor.getTicksUsingItem(),
                        arrows.stream().map(a -> a.position().subtract(target.position())).toList());
                var damage = target.getLastDamageSource();
                boolean arrowHit = damage != null && damage.getEntity() == actor && damage.is(net.minecraft.world.damagesource.DamageTypes.ARROW);
                boolean airborne = target.getY() > floor + 0.5 && !target.onGround();
                if (!arrowHit && airborne && fallingTicks < 60) return;
                done = true;
                int fired = actor.getStats().getValue(net.minecraft.stats.Stats.ITEM_USED.get(Items.BOW)) - usesAtStart;
                log("AC-BOW-FALL ticks=%d height=%.2f shots=%d airborne=%s arrowHit=%s", fallingTicks, target.getY() - floor, fired, airborne, arrowHit);
                ctx.assertTrue(fired > 0 && airborne && arrowHit && launchHeight - target.getY() >= 2,
                        "native arrow from archer must intercept a target that has actually fallen at least two blocks before landing");
                target.discard();
                finish(ctx);
            }
        });
    }

    /** 靶道：x = 35.5（兵在 x = 20.5，垂直距离 15 格），z 在 33.5–47.5 之间以 SPEED 格 / tick 往返 */
    static final double SPEED = 0.15, SPAN = 14;
    static final int WITHIN = 300;

    static Vec3 lane(long age) {
        double s = (age * SPEED) % (2 * SPAN);
        return new Vec3(35.5, 1, 33.5 + (s <= SPAN ? s : 2 * SPAN - s));
    }

    /**
     * 士兵（默认 kit + 快捷栏空格一把弓、背包一组箭）站在 (20.5, 1, 40.5) 面朝 +x；尸壳靶（无 AI，每 tick 按靶道挪位置，速度只能从位置差看出来）。
     * 靶子掉血且当时兵离它水平 &gt; 6 格记一次箭中（近战够不着）。断言：WITHIN tick 内箭中 ≥ 1
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_bow_shot", structure = "fakesoldiers-gametest:arena_open", maxTicks = 800)
    public void ac_bow_shot_lateral_target(GameTestHelper ctx) {
        reset(ctx, 8605);
        arena(ctx, 8);
        boolean[] spawned = {false};
        ServerPlayer[] bot = {null};
        Husk[] target = {null};
        long[] start = {-1};
        int[] hits = {0}, close = {0};
        double[] nearest = {Double.POSITIVE_INFINITY};
        ctx.failIfEver(() -> {
            if (start[0] == -2) return;
            if (!spawned[0]) {
                spawn(ctx, new Vec3(20.5, 1, 40.5), -90f, TroopFixture.SOLDIER, null);
                spawned[0] = true;
                return;
            }
            if (bot[0] == null) {
                ServerPlayer p = unit(ctx);
                if (p == null) return;
                var inv = p.getInventory();
                int free = 8;
                for (int i = 0; i < 9; i++) if (inv.getItem(i).isEmpty()) { free = i; break; }
                inv.setItem(free, new ItemStack(Items.BOW));
                NullArmy.unitOf(p).habits.profile().set("tier.bowShot", 3);
                for (int i = 9; i < 36; i++) if (inv.getItem(i).isEmpty()) { inv.setItem(i, new ItemStack(Items.ARROW, 64)); break; }
                bot[0] = p;
                target[0] = dummy(ctx, lane(0));
                target[0].setSilent(true);
                start[0] = ctx.getTick();
                log("AC-BOW-1: bow in hotbar slot %d", free);
                return;
            }
            ServerPlayer p = bot[0];
            Husk h = target[0];
            long age = ctx.getTick() - start[0];
            Vec3 at = ctx.absoluteVec(lane(age));
            h.snapTo(at.x, at.y, at.z, 0f, 0f);
            h.setDeltaMovement(Vec3.ZERO);
            double dist = Math.hypot(p.getX() - h.getX(), p.getZ() - h.getZ());
            nearest[0] = Math.min(nearest[0], dist);
            if (h.getHealth() < 1024f) {
                if (dist > 6) hits[0]++;
                else close[0]++;
            }
            h.setHealth(1024f);
            BotUnit u = NullArmy.unitOf(p);
            var bow = u == null || BrainProbe.of(u).legacy("shadow",Soldier.class) == null ? null : BrainProbe.of(u).legacy("shadow.bow",io.github.noncontextual.playerecho.brain.skill.ranged.BowShot.class);
            if (hits[0] >= 1) {
                log("AC-BOW-1: arrow hit at age %d (shots %d, cancels %d, fails %d, nearest %.1f)", age,
                        bow == null ? -1 : bow.shots(), bow == null ? -1 : bow.cancels(), bow == null ? -1 : bow.fails(), nearest[0]);
                start[0] = -2;
                h.discard();
                finish(ctx);
                return;
            }
            if (age >= WITHIN) {
                start[0] = -2;
                throw error(ctx, "AC-BOW-1: no arrow hit in %d ticks (shots %d, cancels %d, fails %d, close hits %d, nearest %.1f, main %s, using %s %d)",
                        WITHIN, bow == null ? -1 : bow.shots(), bow == null ? -1 : bow.cancels(), bow == null ? -1 : bow.fails(), close[0], nearest[0],
                        p.getMainHandItem().getItem(), p.isUsingItem(), p.getTicksUsingItem());
            }
        });
    }

    /** 每种走法、每种瞄法射多久 */
    static final int ROUND = 2100;

    /** 靶子的走法：0 直跑，1 边跑边跳，2 随机左右横移加跳；都在 14 格长的靶道里 */
    static Vec3[] path(int kind) {
        var rng = new java.util.Random(12281 + kind);
        var out = new Vec3[ROUND];
        double z = 7, y = 0, vy = 0, v = 0;
        int side = 1, left = 0;
        for (int i = 0; i < ROUND; i++) {
            if (kind == 2 && left-- <= 0) {
                side = -side;
                left = 6 + rng.nextInt(11);
            }
            if (z < 1) side = 1;
            if (z > SPAN - 1) side = -1;
            v += ((kind == 2 ? 0.216 : 0.28) * side - v) * (y > 0 ? 0.09 : 0.454);
            z += v;
            if (kind > 0 && y == 0) vy = 0.42;
            y = Math.max(0, y + vy);
            vy = y == 0 ? 0 : (vy - 0.08) * 0.98;
            out[i] = new Vec3(35.5, 1 + y, 33.5 + z);
        }
        return out;
    }

    /** 兵钉在原地，隔 15 格射同一条轨迹：看准头，新瞄法对旧瞄法（旧瞄法 = 不让它记住靶子的走法） */
    @GameTest(environment = "fakesoldiers-gametest:ac_bow_lead_run", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2 * ROUND + 400)
    public void bowLeadsRunner(GameTestHelper ctx) {
        leads(ctx, 0);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_bow_lead_hop", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2 * ROUND + 400)
    public void bowLeadsSprintJumper(GameTestHelper ctx) {
        leads(ctx, 1);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_bow_lead_strafe", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2 * ROUND + 400)
    public void bowLeadsStrafingJumper(GameTestHelper ctx) {
        leads(ctx, 2);
    }

    private static void leads(GameTestHelper ctx, int kind) {
        reset(ctx, 12281);
        arena(ctx, 8);
        Vec3 origin = ctx.absoluteVec(new Vec3(20.5, 1, 40.5));
        spawn(ctx, new Vec3(20.5, 1, 40.5), -90f, TroopFixture.SOLDIER, null);
        ctx.failIfEver(new Runnable() {
            ServerPlayer actor;
            Husk target;
            int round, age, fired;
            boolean done;
            final Vec3[] path = path(kind);
            final int[] shots = new int[2], hits = new int[2];

            @Override public void run() {
                if (done) return;
                if (actor == null) {
                    actor = unit(ctx);
                    if (actor == null) return;
                    actor.getInventory().clearContent();
                    actor.getInventory().setItem(0, new ItemStack(Items.BOW));
                    for (int i = 9; i < 20; i++) actor.getInventory().setItem(i, new ItemStack(Items.ARROW, 64));
                    NullArmy.unitOf(actor).habits.profile().set("tier.perfect", 1);
                    target = dummy(ctx, path[0]);
                    target.setSilent(true);
                    fired = used();
                }
                actor.snapTo(origin.x, origin.y, origin.z, actor.getYRot(), actor.getXRot());
                actor.setDeltaMovement(Vec3.ZERO);
                Vec3 at = ctx.absoluteVec(path[age]);
                target.snapTo(at.x, at.y, at.z, 0f, 0f);
                target.setDeltaMovement(Vec3.ZERO);
                target.setOnGround(path[age].y == 1);
                target.invulnerableTime = 0;
                if (target.getHealth() < 1024f) hits[round]++;
                target.setHealth(1024f);
                if (round == 1) BrainProbe.of(actor).legacy("shadow.bow", io.github.noncontextual.playerecho.brain.skill.ranged.BowShot.class)
                        .lead.see(Integer.MIN_VALUE + 1, 0, io.github.noncontextual.playerecho.brain.core.Vec3.ZERO, true);
                if (++age < ROUND) return;
                shots[round] = used() - fired;
                log("BOW-LEAD path=%d %s shots=%d hits=%d", kind, round == 0 ? "new" : "old", shots[round], hits[round]);
                fired = used();
                age = 0;
                if (++round < 2) return;
                done = true;
                double now = hits[0] / (double) shots[0], was = hits[1] / (double) shots[1];
                double error = 1.96 * Math.sqrt(now * (1 - now) / shots[0] + was * (1 - was) / shots[1]);
                // 直跑两种瞄法本来就一样准，只要求不更差；跳起来的必须更准
                ctx.assertTrue(kind == 0 ? now >= was - error : now > was + error, "path " + kind + ": new " + now + ", old " + was + ", error " + error);
                target.discard();
                finish(ctx);
            }

            private int used() {
                return actor.getStats().getValue(Stats.ITEM_USED.get(Items.BOW));
            }
        });
    }
}
