package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.ShieldFront;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** C4 反射的 L 档逐 tick 行为，对照旧 Survival.offhand、BotUnit.melee 的跳跃卸力、guard() 的见斧放盾 */
class ReflexTest {
    @Test
    void inventoryTransactionMustNotBeStarvedByEmptyOffhandNormalization() {
        var view = new Snapshot(); view.inv.offhand = null; view.inv.slots.put(ItemIds.TOTEM, 2); view.inv.selected = 0;
        var normalizer = new EquipmentNormalizer(new OffhandSwap(new Dist.Fixed(0)));
        var run = new SkillRun(normalizer, null, Band.BASELINE, 0, 0, null);
        var context = new SkillContext(view, null, null, HABIT, null, Rng.of(new java.util.Random(1)));
        var intents = new ArrayList<Intent>();
        view.descend.screenOpen = true; view.inv.cursorEmpty = false;
        normalizer.tick(run, context, intents::add);
        normalizer.tick(run, context, intents::add);
        assertTrue(intents.isEmpty(), "numbers/F cannot execute in a menu and must not starve the cursor return/close operation");
        view.descend.screenOpen = false;
        normalizer.tick(run, context, intents::add);
        assertTrue(intents.isEmpty(), "an unsettled cursor still belongs to the inventory transaction");
        view.inv.cursorEmpty = true;
        normalizer.tick(run, context, intents::add);
        assertEquals(ItemIds.TOTEM, only(intents).get(Channel.HOTBAR), "after closing, the original immediate offhand repair must resume");
    }

    @Test
    void inventoryClosureReleasesTheEmergencyTotemSwapWithoutExtraDelay() {
        var view = new Snapshot(); view.self.hp = view.self.maxHit = 5; view.inv.slots.put(ItemIds.TOTEM, 2); view.inv.selected = 2;
        var totem = new TotemSwap(new OffhandSwap(new Dist.Fixed(0)));
        var run = new SkillRun(totem, null, Band.REFLEX, 0, 0, null);
        var context = new SkillContext(view, null, null, HABIT, null, Rng.of(new java.util.Random(1)));
        var intents = new ArrayList<Intent>(); view.descend.screenOpen = true;
        totem.tick(run, context, intents::add);
        totem.tick(run, context, intents::add);
        assertTrue(intents.isEmpty(), "emergency F cannot be sent while a menu is open");
        view.descend.screenOpen = false;
        totem.tick(run, context, intents::add);
        assertEquals(OffhandSwap.F, only(intents).get(Channel.HOTBAR), "the first usable frame must keep the existing zero-delay reaction");
    }

    private static final String SHIELD = "minecraft:shield";
    private static final String FIREWORK = "minecraft:firework_rocket";

    private record Params(Map<String, Double> nums) implements ProfParams {
        @Override
        public int tier() {
            return -1;
        }

        @Override
        public String method() {
            return "legacy";
        }

        @Override
        public Dist dist(String key) {
            throw new IllegalArgumentException(key);
        }

        @Override
        public double num(String key, double fallback) {
            return nums.getOrDefault(key, fallback);
        }
    }

    private static final ProfParams SHIELD_L = new Params(Map.of());
    private static final HabitView HABIT = new HabitView() {
        @Override
        public double num(String path, double fallback) {
            return path.equals("jumpReset.use") ? 1.0 : fallback;
        }

        @Override
        public String str(String path, String fallback) {
            return fallback;
        }
    };

    /** nextInt 依次返回 ints；记下抽了几次 */
    private static final class Script implements Rng {
        final int[] ints;
        int calls;

        Script(int... ints) {
            this.ints = ints;
        }

        @Override
        public int nextInt(int bound) {
            int v = ints[calls++];
            assertTrue(v < bound);
            return v;
        }

        @Override
        public double nextDouble() {
            throw new AssertionError("reflexes draw only the reaction");
        }

        @Override
        public float nextFloat() {
            throw new AssertionError();
        }

        @Override
        public long nextLong() {
            throw new AssertionError();
        }

        @Override
        public boolean nextBoolean() {
            throw new AssertionError();
        }

        @Override
        public double nextGaussian() {
            throw new AssertionError();
        }
    }

    private final Snapshot snap = new Snapshot();
    private final Script rng = new Script(0, 0, 0, 0);
    private final OffhandSwap swap = new OffhandSwap(new Dist.Uniform(2, 4, true));
    private final Skill totem = new TotemSwap(swap), normalizer = new EquipmentNormalizer(swap);
    private final SkillRun totemRun = new SkillRun(totem, null, Band.REFLEX, 0, 0, null);
    private final SkillRun normRun = new SkillRun(normalizer, null, Band.BASELINE, 1, 0, null);

    {
        snap.self.hp = 20;
        snap.self.maxHit = 4;
        snap.inv.slots.put(ItemIds.TOTEM, 3);
        snap.inv.slots.put(SHIELD, 5);
        snap.inv.slots.put(FIREWORK, 6);
        snap.inv.offhand = SHIELD;
    }

    /** 让 OffhandHome 要 item：FIREWORK = 弩战的星烟花（快捷栏 6），TOTEM = 首领，null = 回到习惯（盾） */
    private void want(String item) {
        snap.host.boss = ItemIds.TOTEM.equals(item);
        boolean rockets = FIREWORK.equals(item);
        snap.usesRocketCrossbow = rockets;
        snap.targets.clear();
        if (rockets) snap.targets.add(new Snapshot.EnemyView());
        if (rockets) snap.inv.slots.put(ItemIds.STAR_ROCKET, 6);
        else snap.inv.slots.remove(ItemIds.STAR_ROCKET);
    }

    /** 两条副手反射按注册顺序跑一 tick（TotemSwap 先） */
    private List<Intent> offhandTick() {
        List<Intent> out = new ArrayList<>();
        totem.tick(totemRun, new SkillContext(snap, null, null, HABIT, null, rng), out::add);
        normalizer.tick(normRun, new SkillContext(snap, null, null, HABIT, null, rng), out::add);
        return out;
    }

    private static Intent only(List<Intent> out) {
        assertEquals(1, out.size(), out.toString());
        return out.get(0);
    }

    @Test
    void lowHpReactsThenSelectsThenPressesF() {
        snap.self.hp = 5;
        assertTrue(offhandTick().isEmpty(), "reaction drawn: 2 + nextInt(3) = 2");
        assertTrue(offhandTick().isEmpty());
        Intent sel = only(offhandTick());
        assertEquals(ItemIds.TOTEM, sel.get(Channel.HOTBAR));
        assertEquals(Band.REFLEX, sel.band());
        snap.inv.selected = 3;
        assertEquals(OffhandSwap.F, only(offhandTick()).get(Channel.HOTBAR));
        snap.inv.offhand = ItemIds.TOTEM;
        assertTrue(offhandTick().isEmpty());
        assertEquals(1, rng.calls);
    }

    @Test
    void deniedFIsRetriedWithoutNewReaction() {
        snap.self.hp = 5;
        for (int i = 0; i < 2; i++) offhandTick();
        only(offhandTick());
        snap.inv.selected = 3;
        Intent f = only(offhandTick());
        assertEquals(OffhandSwap.F, f.get(Channel.HOTBAR));
        totemRun.denied(f);
        assertEquals(1, totemRun.deniedTicks);
        assertEquals(OffhandSwap.F, only(offhandTick()).get(Channel.HOTBAR), "F retried next tick");
        assertEquals(1, rng.calls);
    }

    @Test
    void absorptionCountsAndLethalFollowsMaxHit() {
        snap.self.hp = 5;
        snap.self.absorption = 6;
        assertTrue(offhandTick().isEmpty());
        assertEquals(0, rng.calls, "another 4 leaves 7");
        snap.self.maxHit = 9;
        offhandTick();
        assertEquals(1, rng.calls, "another 9 leaves 2");
    }

    @Test
    void totemInOffhandIsKeptUntilSafe() {
        snap.inv.offhand = ItemIds.TOTEM;
        snap.self.hp = 11.5f;
        assertTrue(offhandTick().isEmpty(), "another 4 leaves plenty: back to home");
        assertEquals(1, rng.calls);
        snap.self.hp = 8.5f;
        assertTrue(offhandTick().isEmpty(), "too low to give it up: keep the totem, countdown reset");
        snap.self.hp = 11.5f;
        offhandTick();
        assertEquals(2, rng.calls, "reset countdown draws again");
    }

    @Test
    void homeCountdownCarriesOverWhenTotemTakesTheHand() {
        snap.inv.offhand = null;
        assertTrue(offhandTick().isEmpty());
        assertTrue(offhandTick().isEmpty());
        snap.self.hp = 5;
        assertEquals(ItemIds.TOTEM, only(offhandTick()).get(Channel.HOTBAR));
        assertEquals(1, rng.calls, "one shared countdown, no second reaction");
    }

    @Test
    void normalizerUsesHomeAndBandByOffhand() {
        snap.inv.offhand = null;
        for (int i = 0; i < 2; i++) assertTrue(offhandTick().isEmpty());
        Intent empty = only(offhandTick());
        assertEquals(SHIELD, empty.get(Channel.HOTBAR));
        assertEquals(Band.REFLEX, empty.band());

        snap.inv.offhand = SHIELD;
        assertTrue(offhandTick().isEmpty(), "home in place: countdown reset");
        want(FIREWORK);
        for (int i = 0; i < 2; i++) assertTrue(offhandTick().isEmpty());
        Intent wrong = only(offhandTick());
        // R1126 H1：常态副手开背包换物（快捷栏 6 = 界面格 42 与副手互换），不再选格按 F
        var swapTxn = assertInstanceOf(io.github.noncontextual.playerecho.brain.core.InvTxn.class, wrong.get(Channel.HOTBAR));
        assertEquals(List.of(io.github.noncontextual.playerecho.brain.core.InvOp.swapPlayer(42, io.github.noncontextual.playerecho.brain.control.Fetch.OFFHAND)), swapTxn.clicks());
        assertEquals(Band.BASELINE, wrong.band());
        swapTxn.finish(io.github.noncontextual.playerecho.brain.core.AtomResult.DONE);

        want(null);
        assertTrue(offhandTick().isEmpty());
        want(FIREWORK);
        snap.inv.slots.remove(ItemIds.STAR_ROCKET);
        assertTrue(offhandTick().isEmpty());
        assertEquals(2, rng.calls);
    }

    /** replay_2026-12-14 #4：图腾爆了、home 是盾，正在吃 → 不切盾打断进食；只有补图腾照换 */
    @Test
    void eatingWithEmptyOffhandOnlyLetsTheTotemThrough() {
        snap.inv.offhand = null;
        snap.self.usingItem = true;
        for (int i = 0; i < 4; i++) assertTrue(offhandTick().isEmpty(), "home shield waits for the meal");
        snap.inv.slots.remove(SHIELD);
        for (int i = 0; i < 2; i++) assertTrue(offhandTick().isEmpty());
        Intent sel = only(offhandTick());
        assertEquals(ItemIds.TOTEM, sel.get(Channel.HOTBAR));
        assertEquals(Band.REFLEX, sel.band());
    }

    @Test
    void noTotemLeftFallsBackToHome() {
        snap.self.hp = 5;
        snap.inv.slots.remove(ItemIds.TOTEM);
        snap.inv.offhand = null;
        for (int i = 0; i < 2; i++) assertTrue(offhandTick().isEmpty());
        assertEquals(SHIELD, only(offhandTick()).get(Channel.HOTBAR));
    }

    @Test
    void emptyOffhandWithoutHomeTakesSpareTotem() {
        snap.inv.offhand = null;
        snap.inv.slots.remove(SHIELD);
        for (int i = 0; i < 2; i++) assertTrue(offhandTick().isEmpty());
        Intent sel = only(offhandTick());
        assertEquals(ItemIds.TOTEM, sel.get(Channel.HOTBAR));
        assertEquals(Band.REFLEX, sel.band());
        snap.inv.slots.remove(ItemIds.TOTEM);
        assertTrue(offhandTick().isEmpty(), "nothing to put there: stay empty");
    }

    /** R6-6（hotbar_v2 §1）：常态副手物只在背包主区 → 同样的反应数完后取物直接进副手，不因为不在快捷栏就不换 */
    @Test
    void homeOnlyInThePackIsFetchedIntoTheOffhand() {
        snap.inv.offhand = ItemIds.TOTEM;
        snap.inv.slots.remove(SHIELD);
        snap.inv.packSlots.put(SHIELD, 17);
        for (int i = 0; i < 2; i++) assertTrue(offhandTick().isEmpty(), "same reaction as a hotbar home");
        Intent fetch = only(offhandTick());
        var txn = (io.github.noncontextual.playerecho.brain.core.InvTxn) fetch.get(Channel.HOTBAR);
        assertEquals(List.of(io.github.noncontextual.playerecho.brain.core.InvOp.swapPlayer(17, io.github.noncontextual.playerecho.brain.control.Fetch.OFFHAND)), txn.clicks());
        assertEquals(Band.BASELINE, fetch.band(), "occupied offhand: posture band");
        txn.finish(io.github.noncontextual.playerecho.brain.core.AtomResult.DONE);
        snap.inv.packSlots.remove(SHIELD);
        snap.inv.packSlots.put(ItemIds.TOTEM, 17);
        snap.inv.offhand = SHIELD;
        assertTrue(offhandTick().isEmpty(), "home in the offhand: done");
        assertEquals(1, rng.calls);
    }

    /** hotbar_v2 §2（作者 11-06「图腾在背包里也能放副手」）：快捷栏没有、背包主区有 → 反应数完后取物直接进副手（一笔 SWAP button 40） */
    @Test
    void aTotemOnlyInThePackGoesStraightIntoTheOffhandAfterTheReaction() {
        snap.self.hp = 5;
        snap.inv.slots.remove(ItemIds.TOTEM);
        snap.inv.packSlots.put(ItemIds.TOTEM, 24);
        for (int i = 0; i < 2; i++) assertTrue(offhandTick().isEmpty(), "same reaction as a hotbar totem");
        Intent fetch = only(offhandTick());
        assertTrue(fetch.get(Channel.HOTBAR) instanceof io.github.noncontextual.playerecho.brain.core.InvTxn, "a fetch transaction, not a slot key");
        var txn = (io.github.noncontextual.playerecho.brain.core.InvTxn) fetch.get(Channel.HOTBAR);
        assertEquals(List.of(io.github.noncontextual.playerecho.brain.core.InvOp.swapPlayer(24, io.github.noncontextual.playerecho.brain.control.Fetch.OFFHAND)), txn.clicks());
        assertEquals(Band.REFLEX, fetch.band());
        assertSame(txn, only(offhandTick()).get(Channel.HOTBAR), "resubmitted until it ends");
        txn.finish(io.github.noncontextual.playerecho.brain.core.AtomResult.DONE);
        snap.inv.packSlots.remove(ItemIds.TOTEM);
        snap.inv.offhand = ItemIds.TOTEM;
        assertTrue(offhandTick().isEmpty(), "totem in the offhand: done");
        assertEquals(1, rng.calls);
    }

    /** 仪态高于保命（作者 11-08）：仪态设了副手（空手），血再低、背包 / 快捷栏有图腾也不垫，副手常态物也不补 */
    @Test
    void anOffhandPostureKeepsTheTotemInThePackEvenAtLethalHealth() {
        snap.self.hp = 1;
        snap.inv.offhand = null;
        snap.inv.packSlots.put(ItemIds.TOTEM, 24);
        snap.ceremony.off = io.github.noncontextual.playerecho.brain.core.Ceremony.Hold.EMPTY;
        for (int i = 0; i < 40; i++) assertTrue(offhandTick().isEmpty(), "tick " + i);
        assertEquals(0, rng.calls, "no reaction drawn at all");
    }

    /**
     * 仪态高于保命（作者 11-08）：主手归仪态（空手）、副手照常：图腾照垫，但不按数字键选中图腾格（会换掉手上的东西）、不按 F（会把副手原来那件塞进主手）——
     * 开背包在快捷栏 3 那格上按 F（一笔 SWAP button 40），选中格不动
     */
    @Test
    void aMainHandPostureMovesTheTotemWithoutTouchingTheHand() {
        snap.self.hp = 5;
        snap.inv.selected = 1;
        snap.ceremony.main = io.github.noncontextual.playerecho.brain.core.Ceremony.Hold.EMPTY;
        for (int i = 0; i < 2; i++) assertTrue(offhandTick().isEmpty(), "same reaction");
        Intent fetch = only(offhandTick());
        var txn = assertInstanceOf(io.github.noncontextual.playerecho.brain.core.InvTxn.class, fetch.get(Channel.HOTBAR), "a transaction, not a slot key or F");
        assertEquals(List.of(io.github.noncontextual.playerecho.brain.core.InvOp.swapPlayer(39, io.github.noncontextual.playerecho.brain.control.Fetch.OFFHAND)), txn.clicks());
        txn.finish(io.github.noncontextual.playerecho.brain.core.AtomResult.DONE);
        snap.inv.slots.remove(ItemIds.TOTEM);
        snap.inv.slots.put(SHIELD, 3);
        snap.inv.offhand = ItemIds.TOTEM;
        assertTrue(offhandTick().isEmpty(), "totem in the offhand, the hand never changed");
    }

    private List<Intent> run(Skill s, ProfParams prof) {
        List<Intent> out = new ArrayList<>();
        s.tick(new SkillRun(s, null, Band.REFLEX, 0, 0, null), new SkillContext(snap, null, prof, HABIT, null, rng), out::add);
        return out;
    }

    private void target(double dist, String hand) {
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.visible = true;
        e.dist = dist;
        e.mainHandClass = hand;
        snap.targets.clear();
        snap.targets.add(e);
    }

    @Test
    void shieldReactDropsShieldWhenAxeComesOut() {
        ShieldReact sr = new ShieldReact();
        snap.self.usingItem = true;
        snap.self.activeItem = SHIELD;
        target(3, "axe");
        assertTrue(run(sr, SHIELD_L).isEmpty(), "gate closed");
        visibleEnemy(3, "axe").facingDot = 1;
        assertEquals(Button.RELEASE, only(run(sr, SHIELD_L)).get(Channel.MOUSE_R));
        visibleEnemy(3.6, "axe").facingDot = 1;
        assertTrue(run(sr, SHIELD_L).isEmpty(), "standing out of reach");
        snap.target().estVel = new Vec3(0, 0, -.2);
        assertEquals(Button.RELEASE, only(run(sr, SHIELD_L)).get(Channel.MOUSE_R), "the same axe closing in");
        target(2, "sword");
        assertTrue(run(sr, SHIELD_L).isEmpty());
        target(2, "axe");
        snap.self.activeItem = "minecraft:golden_apple";
        assertTrue(run(sr, SHIELD_L).isEmpty());
    }

    private SkillContext shieldContext() {
        HabitView habit = new HabitView() {
            @Override public double num(String key, double fallback) {
                return switch (key) {
                    case "shield.maxHold" -> 40;
                    case "tier.shieldUse" -> 3;
                    default -> fallback;
                };
            }
            @Override public String str(String key, String fallback) { return fallback; }
        };
        return new SkillContext(snap, null, SHIELD_L, habit, null, Rng.seeded(1));
    }

    private Snapshot.EnemyView visibleEnemy(double dist, String hand) {
        snap.fight.set("test", Snapshot.FightView.Phase.ENGAGE);
        snap.self.onGround = true;
        target(dist, hand);
        var e = snap.target();
        e.id = 1;
        e.pos = new Vec3(0, 0, dist);
        e.eye = new Vec3(0, DiveForecast.EYE, dist);
        e.onGround = true;
        e.headYaw = 180;
        e.viewDelay = (int) Snapshot.EnemyView.CLIENT_LAG;
        return e;
    }

    private Snapshot.EnemyView timedEnemy(double dist, String hand, int until) {
        var e = visibleEnemy(dist, hand);
        e.facingDot = 1;
        e.feltHit = 8;
        e.swingInterval = 16;
        e.swingIntervals = 2;
        e.swingAgo = (int) e.swingInterval - until - 1;
        return e;
    }

    private List<Intent> guard() {
        var use = new ShieldUse();
        var c = shieldContext();
        var out = new ArrayList<Intent>();
        use.tick(use.start(c), c, out::add);
        return out;
    }

    @Test
    void timedSwordClosesFromOutsideTheHabitOrMovesAway() {
        var e = timedEnemy(4.6, "sword", 7);
        e.estVel = new Vec3(0, 0, -.18);
        var raised = only(guard());
        assertEquals(Button.HOLD, raised.get(Channel.MOUSE_R));
        assertEquals(Band.REFLEX, raised.band());
        e.estVel = new Vec3(0, 0, .18);
        assertTrue(guard().isEmpty());
    }

    @Test
    void aFreshShieldNeedsTimeToBlockThePredictedSwing() {
        int lead = ShieldFront.lead(snap, 0);
        var e = timedEnemy(2.5, "sword", lead - 1);
        assertTrue(guard().isEmpty());
        e.swingAgo--;
        assertEquals(Button.HOLD, only(guard()).get(Channel.MOUSE_R));
        snap.self.yaw = 180;
        assertTrue(guard().isEmpty());
    }

    /** 同一下将到的刀：自己的剑刚挥过就挡，剑先转好又来得及就先砍，对手只剩一口气就不缩回去 */
    @Test
    void theShieldCompetesWithOurOwnSwing() {
        timedEnemy(2.5, "sword", 9);
        assertEquals(Button.HOLD, only(guard()).get(Channel.MOUSE_R));
        snap.self.attackProgress = 1;
        assertTrue(guard().isEmpty(), "swing first, then raise");
        timedEnemy(2.5, "sword", 6);
        assertEquals(Button.HOLD, only(guard()).get(Channel.MOUSE_R), "no time left to swing first");
        snap.foeEhp = 1;
        snap.inv.bestMeleeDmg = 8;
        assertTrue(guard().isEmpty(), "the next hit ends it");
    }

    @Test
    void secondaryAxeCanBreakTheShieldOnlyIfItConnects() {
        var e = visibleEnemy(4.2, "axe");
        e.breaks = 100;
        e.estVel = new Vec3(0, 0, -.2);
        snap.mace.others.add(e);
        target(2, "sword");
        snap.target().raising = true;
        snap.self.usingItem = true;
        snap.self.activeItem = SHIELD;
        snap.self.useTicks = 5;
        var react = new ShieldReact();
        assertEquals(Button.RELEASE, only(run(react, SHIELD_L)).get(Channel.MOUSE_R));
        assertTrue(guard().isEmpty());
        e.estVel = new Vec3(0, 0, .2);
        assertTrue(run(react, SHIELD_L).isEmpty());
        e.estVel = new Vec3(0, 0, -.2);
        e.remembered = true;
        e.visible = false;
        assertTrue(run(react, SHIELD_L).isEmpty());
    }

    @Test
    void guardCanCoverASecondOpponentWhileTheTargetIsBusy() {
        var e = visibleEnemy(2.8, "sword");
        snap.mace.others.add(e);
        target(5, "sword");
        snap.target().eating = true;
        var raise = only(guard());
        assertEquals(Button.HOLD, raise.get(Channel.MOUSE_R));
        assertEquals(Band.PARALLEL, raise.band());
        e.estVel = new Vec3(0, 0, .2);
        assertTrue(guard().isEmpty());
    }

    @Test
    void axeExchangeKeepsALethalBlockAndReleasesForLongDisable() {
        var use = new ShieldUse();
        var react = new ShieldReact(use);
        snap.fight.set("test", Snapshot.FightView.Phase.ENGAGE);
        snap.self.usingItem = true;
        snap.self.activeItem = SHIELD;
        snap.self.useTicks = 5;
        target(2, "axe");
        var axe = snap.target();
        axe.pos = new io.github.noncontextual.playerecho.brain.core.Vec3(0, 0, 2);
        axe.facingDot = 1;
        axe.breaks = 100;
        axe.feltHit = 8;
        axe.swingInterval = 16;
        axe.swingIntervals = 2;
        axe.swingAgo = 14;
        var c = shieldContext();
        var mount = new SkillRun(use, null, Band.PARALLEL, 0, 0, null);
        var out = new ArrayList<Intent>();
        assertEquals(Button.RELEASE, only(run(react, SHIELD_L)).get(Channel.MOUSE_R));
        use.tick(mount, c, out::add);
        assertTrue(out.isEmpty(), "holding must not fight the release");
        axe.breaks = 1;
        assertTrue(use.axeExchange(c) > 0, "one tick of disable leaves the later hits covered");
        axe.breaks = 100;
        snap.self.hp = 4;
        assertTrue(run(react, SHIELD_L).isEmpty());
        use.tick(mount, c, out::add);
        assertEquals(Button.HOLD, only(out).get(Channel.MOUSE_R));
        snap.self.yaw = 180;
        assertEquals(0, use.axeExchange(c), 1e-9, "an attack behind us cannot be blocked or disable the shield");
        snap.self.yaw = 0;
        snap.self.useTicks = 1;
        assertEquals(0, use.axeExchange(c), 1e-9, "not ready when the swing arrives");
    }

    /** AC-B1-7：换图腾只看自己 HUD 的血量与感知得到的危险；offhand.totemAt 低的只是更不愿意换 */
    @Test
    void totemCueIsHudHealthAndRememberedHit() {
        HabitView late = new HabitView() {
            @Override
            public double num(String path, double fallback) {
                return path.equals("offhand.totemAt") ? 5.0 : fallback;
            }

            @Override
            public String str(String path, String fallback) {
                return fallback;
            }
        };
        List<Intent> out = new ArrayList<>();
        snap.self.hp = 20;
        snap.self.maxHit = 4;
        for (int t = 0; t < 10; t++) totem.tick(totemRun, new SkillContext(snap, null, null, late, null, rng), out::add);
        assertTrue(out.isEmpty(), "满血：快照里没有\"下一下会致命\"这种信息，不换");
        snap.self.hp = 8;
        totem.tick(totemRun, new SkillContext(snap, null, null, late, null, rng), out::add);
        assertEquals(0, rng.calls);
        totem.tick(totemRun, new SkillContext(snap, null, null, HABIT, null, rng), out::add);
        assertEquals(1, rng.calls, "开始反应倒计时");
        assertTrue(out.isEmpty(), "反应还没走完");
    }

    /** 修复（2026-10-26）：吃完东西手上还是食物、没在用物品，就切回剑；在吃、在换副手序列、指挥官（不开这一条）都不动 */
    @Test
    void normalizerReturnsToSwordAfterEating() {
        EquipmentNormalizer soldier = new EquipmentNormalizer(new OffhandSwap(new Dist.Fixed(2)));
        SkillRun run = new SkillRun(soldier, null, Band.BASELINE, 1, 0, null);
        snap.inv.slots.put("#sword", 0);
        snap.inv.slots.put("#food", 8);
        snap.inv.selected = 8;
        List<Intent> out = new ArrayList<>();
        soldier.tick(run, new SkillContext(snap, null, null, HABIT, null, rng), out::add);
        assertEquals("#sword", only(out).get(Channel.HOTBAR));
        out.clear();
        snap.self.usingItem = true;
        soldier.tick(run, new SkillContext(snap, null, null, HABIT, null, rng), out::add);
        assertTrue(out.isEmpty(), "还在吃");
        snap.self.usingItem = false;
        snap.inv.slotLock = 1;
        soldier.tick(run, new SkillContext(snap, null, null, HABIT, null, rng), out::add);
        assertTrue(out.isEmpty(), "换副手序列中");
    }

    /** B1a：OffhandSwap 的 judge 计时——线索那一 tick 是第 0 tick，第 r tick 选格 */
    @Test
    void judgeReactionSelectsOnTickR() {
        OffhandSwap judge = new OffhandSwap(new Dist.Fixed(2));
        Skill t = new TotemSwap(judge);
        SkillRun run = new SkillRun(t, null, Band.REFLEX, 0, 0, null);
        snap.self.hp = 5;
        List<Intent> out = new ArrayList<>();
        t.tick(run, new SkillContext(snap, null, null, HABIT, null, rng), out::add);
        assertTrue(out.isEmpty(), "第 0 tick：看到线索");
        t.tick(run, new SkillContext(snap, null, null, HABIT, null, rng), out::add);
        assertTrue(out.isEmpty(), "第 1 tick");
        t.tick(run, new SkillContext(snap, null, null, HABIT, null, rng), out::add);
        assertEquals(ItemIds.TOTEM, only(out).get(Channel.HOTBAR), "第 2 tick = r 选格");
    }

    // ---------------- R1126 H1：常态副手开背包换物 ----------------

    /** R1126 H1：常态副手（BASELINE）开背包把快捷栏那格换进副手，选中格从头到尾不动、不出数字键 / F */
    @Test
    void baselineHomeSwapNeverTouchesTheSelection() {
        want(ItemIds.TOTEM);
        snap.inv.selected = 0;
        for (int i = 0; i < 2; i++) assertTrue(offhandTick().isEmpty(), "same reaction");
        Intent fetch = only(offhandTick());
        assertEquals(Band.BASELINE, fetch.band());
        var txn = assertInstanceOf(io.github.noncontextual.playerecho.brain.core.InvTxn.class, fetch.get(Channel.HOTBAR), "inventory swap, not a slot key or F");
        assertEquals(List.of(io.github.noncontextual.playerecho.brain.core.InvOp.swapPlayer(39, io.github.noncontextual.playerecho.brain.control.Fetch.OFFHAND)), txn.clicks());
        assertSame(txn, only(offhandTick()).get(Channel.HOTBAR), "resubmitted until it ends");
        txn.finish(io.github.noncontextual.playerecho.brain.core.AtomResult.DONE);
        snap.inv.offhand = ItemIds.TOTEM;
        snap.inv.slots.remove(ItemIds.TOTEM);
        snap.inv.slots.put(SHIELD, 3);
        assertTrue(offhandTick().isEmpty(), "home in place");
        assertEquals(1, rng.calls);
    }

    /**
     * 常态换装被拒留下的时限不算到保命头上：t2 常态那笔被拒（时限 t8），t5 残血接管，t7 选中图腾格，t8 就按 F，
     * 不再因继承的时限进 20 tick 冷却、图腾拿在主手不按 F
     */
    @Test
    void emergencyTotemGetsItsOwnAttemptWindowAfterADeniedRoutineSwap() {
        want(ItemIds.TOTEM);
        rng.ints[1] = 2;
        for (snap.tick = 0; snap.tick <= 8; snap.tick++) {
            if (snap.tick == 5) snap.self.hp = 5;
            List<Intent> sent = offhandTick();
            if (snap.tick == 2) normRun.denied(only(sent));
            if (snap.tick == 7) {
                Intent sel = only(sent);
                assertEquals(ItemIds.TOTEM, sel.get(Channel.HOTBAR));
                assertTrue(sel.urgentHand);
                snap.inv.selected = 3;
            }
            if (snap.tick == 8) {
                Intent f = only(sent);
                assertEquals(OffhandSwap.F, f.get(Channel.HOTBAR), "F right after the selection");
                assertTrue(f.urgentHand);
            }
        }
    }

    /**
     * 紧急资格只有一个：残血换图腾。满血空副手补图腾（REFLEX）不算紧急（不越过快捷栏持有、不占紧急窗口）；它被拒几 tick 后残血接管，
     * 选中图腾格的下一 tick 就按 F
     */
    @Test
    void aSecondEmergencyGetsAFullWindowAfterTheNeedPassed() {
        var a = new EquipAttempt();
        a.escalate();
        a.start(0, true);
        a.calm();
        assertTrue(a.cooling(6), "the routine step still pays for the failed window");
        a.escalate();
        assertFalse(a.cooling(7), "low on health again: no leftover cooldown");
    }

    @Test
    void refillDoesNotUseUpTheEmergencyWindow() {
        want(ItemIds.TOTEM);
        snap.inv.offhand = null;
        Intent refill = null;
        for (snap.tick = 0; snap.tick < 7; snap.tick++) {
            for (Intent it : offhandTick()) {
                refill = it;
                assertEquals(Band.REFLEX, it.band());
                assertFalse(it.urgentHand, "a full-HP refill is not urgent");
                normRun.denied(it);
            }
        }
        assertNotNull(refill, "the refill was tried and denied");
        snap.self.hp = 5;
        Intent sel = only(offhandTick());
        assertEquals(ItemIds.TOTEM, sel.get(Channel.HOTBAR));
        assertTrue(sel.urgentHand);
        snap.inv.selected = 3;
        snap.tick++;
        Intent f = only(offhandTick());
        assertEquals(OffhandSwap.F, f.get(Channel.HOTBAR), "F right after the selection");
        assertTrue(f.urgentHand);
    }

    @Test void aFreshReflexFetchDeniedBeforeOpeningMustNotOutlastTheThreat() {
        snap.inv.slots.remove(ItemIds.TOTEM);
        snap.inv.packSlots.put(ItemIds.TOTEM, 17);
        snap.smashDamage = 30;
        snap.smashDue = 6;
        for (snap.tick = 0; snap.tick < 2; snap.tick++) assertTrue(offhandTick().isEmpty());
        Intent first = only(offhandTick());
        assertEquals(Band.REFLEX, first.band());
        assertNotNull(swap.fetching());
        totemRun.denied(first);
        assertNull(swap.fetching());
        snap.tick++;
        snap.smashDue = Long.MIN_VALUE;
        assertTrue(offhandTick().isEmpty());
        assertEquals(1, rng.calls);
    }

    /** R1126 H1：常态副手的换物第一次交就被更高档拒掉 → 丢掉、按反应分布重抽，不下一 tick 立刻再交 */
    @Test
    void deniedBaselineSwapRedrawsTheReaction() {
        want(ItemIds.TOTEM);
        for (int i = 0; i < 2; i++) offhandTick();
        Intent fetch = only(offhandTick());
        normRun.denied(fetch);
        assertNull(swap.fetching(), "a transaction never granted is dropped");
        assertTrue(offhandTick().isEmpty(), "new reaction, no immediate retry");
        assertEquals(2, rng.calls);
    }

    /** R1126 H1 r4：常态副手那笔在途时要补图腾 → 以 REFLEX 把旧那笔做完，做完当 tick 接着选图腾格，不重抽反应 */
    @Test
    void inFlightHomeSwapFinishesThenTheTotemFollowsWithoutNewReaction() {
        snap.inv.offhand = FIREWORK;
        snap.inv.slots.remove(FIREWORK);
        for (int i = 0; i < 2; i++) offhandTick();
        Intent home = only(offhandTick());
        assertEquals(Band.BASELINE, home.band());
        var txn = assertInstanceOf(io.github.noncontextual.playerecho.brain.core.InvTxn.class, home.get(Channel.HOTBAR));
        snap.self.hp = 5;
        Intent carried = only(offhandTick());
        assertSame(txn, carried.get(Channel.HOTBAR), "the in-flight transaction is finished, not dropped");
        assertEquals(Band.REFLEX, carried.band());
        txn.finish(io.github.noncontextual.playerecho.brain.core.AtomResult.DONE);
        snap.inv.offhand = SHIELD;
        snap.inv.slots.remove(SHIELD);
        snap.inv.slots.put(FIREWORK, 5);
        Intent sel = only(offhandTick());
        assertEquals(ItemIds.TOTEM, sel.get(Channel.HOTBAR), "chained straight into the totem");
        assertEquals(Band.REFLEX, sel.band());
        assertEquals(1, rng.calls, "no second reaction");
    }

    // ---------------- R1126 H2：手上不是主武器就切回 ----------------

    private EquipmentNormalizer armed() {
        snap.inv.slots.put("#sword", 0);
        return new EquipmentNormalizer(new OffhandSwap(new Dist.Fixed(2)));
    }

    private List<Intent> armedTick(EquipmentNormalizer n) {
        List<Intent> out = new ArrayList<>();
        n.tick(new SkillRun(n, null, Band.BASELINE, 1, 0, null), new SkillContext(snap, null, null, HABIT, null, rng), out::add);
        return out;
    }

    /** 扔完喷溅药水那格空了 / 搭完块手上是方块：选中格不是主武器，静置后切回剑 */
    @Test
    void anyNonWeaponSelectionReturnsToTheMainWeapon() {
        EquipmentNormalizer n = armed();
        snap.inv.selected = 4;
        Intent back = only(armedTick(n));
        assertEquals("#sword", back.get(Channel.HOTBAR));
        assertEquals(Band.BASELINE, back.band());
        snap.inv.selected = 0;
        assertTrue(armedTick(n).isEmpty(), "already on the weapon");
    }

    @Test
    void placingWithTheSameBlockSlotIsNotAnIdleSelection() {
        EquipmentNormalizer n = armed();
        snap.inv.selected = 4;
        snap.inv.slots.put(ItemIds.BLOCK, 4);
        snap.nav.handBusy = true;
        for (snap.tick = 20; snap.tick <= 32; snap.tick++) assertTrue(armedTick(n).isEmpty());
        snap.nav.handBusy = false;
        for (; snap.tick < 32 + EquipmentNormalizer.SETTLE; snap.tick++)
            assertTrue(armedTick(n).isEmpty(), "between two placements at " + snap.tick);
        assertEquals(ItemIds.SWORD, only(armedTick(n)).get(Channel.HOTBAR));
    }

    @Test
    void pinnedOffhandStillLetsARecentBuildSelectionSettle() {
        EquipmentNormalizer normalizer = armed();
        snap.ceremony.off = io.github.noncontextual.playerecho.brain.core.Ceremony.Hold.TOTEM;
        snap.inv.selected = snap.inv.slotOf(ItemIds.SWORD);
        assertTrue(armedTick(normalizer).isEmpty());
        snap.tick = 20;
        snap.inv.selected = 4;
        assertTrue(armedTick(normalizer).isEmpty(), "build hand retains the same settle period with the offhand pinned");
        snap.tick += EquipmentNormalizer.SETTLE - 1;
        assertTrue(armedTick(normalizer).isEmpty());
        snap.tick++;
        assertEquals(ItemIds.SWORD, only(armedTick(normalizer)).get(Channel.HOTBAR));
    }

    /** 寻路占手（R1126 I1）、空战 / 下降占手、滑翔、仪态管主手时不切 */
    @Test
    void busyHandsKeepTheirItem() {
        EquipmentNormalizer n = armed();
        snap.inv.selected = 4;
        snap.nav.handBusy = true;
        assertTrue(armedTick(n).isEmpty(), "pathing places / digs");
        snap.nav.handBusy = false;
        snap.mace.airSkillActive = true;
        assertTrue(armedTick(n).isEmpty(), "air skill");
        snap.mace.airSkillActive = false;
        snap.self.gliding = true;
        assertTrue(armedTick(n).isEmpty(), "gliding");
        snap.self.gliding = false;
        snap.ceremony.main = io.github.noncontextual.playerecho.brain.core.Ceremony.Hold.TOTEM;
        assertTrue(armedTick(n).isEmpty(), "posture holds the main hand");
        snap.ceremony.main = io.github.noncontextual.playerecho.brain.core.Ceremony.Hold.DEFAULT;
        assertEquals("#sword", only(armedTick(n)).get(Channel.HOTBAR));
    }

    /** 只有选中弩打法且有目标时才恢复弩 */
    @Test
    void theMainWeaponFollowsTheCurrentStyle() {
        EquipmentNormalizer n = armed();
        snap.inv.slots.put(ItemIds.CROSSBOW, 1);
        snap.inv.selected = 4;
        snap.usesRocketCrossbow = true;
        target(12, "sword");
        assertEquals(ItemIds.CROSSBOW, only(armedTick(n)).get(Channel.HOTBAR));
        snap.targets.clear();
        assertEquals("#sword", only(armedTick(n)).get(Channel.HOTBAR), "no target: melee weapon");
        target(12, "sword");
        snap.usesRocketCrossbow = false;
        assertEquals("#sword", only(armedTick(n)).get(Channel.HOTBAR), "melee selected despite a hotbar crossbow: sword");
    }

    /** 常态副手换物数反应的那几 tick 主武器这一条照做（将军主手留图腾）；换物那一 tick 只交换物 */
    @Test
    void weaponReturnsWhileTheHomeSwapCountsDown() {
        EquipmentNormalizer n = armed();
        snap.inv.offhand = FIREWORK;
        snap.inv.slots.remove(FIREWORK);
        snap.inv.selected = 3;
        Intent back = only(armedTick(n));
        assertEquals("#sword", back.get(Channel.HOTBAR), "totem in the hand while the shield swap waits");
        snap.inv.selected = 0;
        assertTrue(armedTick(n).isEmpty());
        assertInstanceOf(io.github.noncontextual.playerecho.brain.core.InvTxn.class, only(armedTick(n)).get(Channel.HOTBAR), "the swap tick carries only the swap");
    }

    /** R1126 fix1：手上已是近战组的另一件（锤兵手上的锤、拿着斧）不切；弩只在弩打法下算 */
    @Test
    void anyMeleeWeaponInHandCountsAsTheWeaponGroup() {
        EquipmentNormalizer n = armed();
        snap.inv.selected = 2;
        snap.self.mainHandClass = "mace";
        assertTrue(armedTick(n).isEmpty(), "mace in hand");
        snap.self.mainHandClass = "axe";
        assertTrue(armedTick(n).isEmpty(), "axe in hand");
        snap.self.mainHandClass = "crossbow";
        assertEquals("#sword", only(armedTick(n)).get(Channel.HOTBAR), "crossbow outside the crossbow style");
    }

    @Test void failedEmergencySelectionYieldsTheTotemClaim() {
        snap.self.hp = 5;
        for (snap.tick = 0; snap.tick < 8; snap.tick++) offhandTick();
        assertTrue(((TotemSwap) totem).swapping(7));
        for (; snap.tick < 28; snap.tick++) {
            assertTrue(offhandTick().isEmpty());
            assertFalse(((TotemSwap) totem).swapping(snap.tick));
        }
        offhandTick();
        assertTrue(((TotemSwap) totem).swapping(28));
    }
}
