package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.skill.sustain.BuffSplash.Kind;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** pvp_skills_0806 §1 BuffSplash：触发优先级、前提（只等不计失败）、效果确认与失败记忆、不浪费 */
class BuffSplashTest {
    static final BuffSplash.Params P;

    static {
        try {
            P = BuffSplash.Params.of(ContentRegistry.load(ContentRegistry.classpath()).skill("buffSplash").json);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    final Snapshot snap = new Snapshot();
    final List<Intent> out = new ArrayList<>();
    final IntentSink sink = out::add;
    final AtomFailMemory fails = new AtomFailMemory();
    boolean hands = true;
    final BuffSplash skill = new BuffSplash(() -> hands, P);
    final SkillRun run = new SkillRun(skill, null, Band.COMMAND, 0, 0, Situation.IDLE);

    BuffSplashTest() {
        snap.tick = 1000;
        snap.self.hp = 20;
        snap.self.maxHp = 20;
        snap.self.onGround = true;
        snap.self.pitch = 90;
        snap.self.pos = new Vec3(0, 64, 0);
        snap.inv.selected = 0;
        snap.inv.slots.put(Snapshot.BuffView.HEALING, 4);
        snap.inv.slots.put(Snapshot.BuffView.FIRE_RES, 5);
        snap.inv.slots.put(Snapshot.BuffView.STRENGTH, 6);
        snap.inv.slots.put(Snapshot.BuffView.SWIFTNESS, 7);
    }

    List<Intent> tick() {
        out.clear();
        skill.tick(run, new SkillContext(snap, null, null, null, null, Rng.seeded(1), 0, fails), sink);
        snap.tick++;
        return List.copyOf(out);
    }

    Kind pick() {
        return BuffSplash.pick(snap, P, Long.MIN_VALUE / 2, fails);
    }

    static boolean throwsPotion(List<Intent> intents) {
        return intents.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.CLICK);
    }

    static Object hotbar(List<Intent> intents) {
        return intents.stream().map(i -> i.get(Channel.HOTBAR)).filter(v -> v != null).findFirst().orElse(null);
    }

    Snapshot.EnemyView enemy(double dist, boolean visible) {
        var e = new Snapshot.EnemyView();
        e.dist = dist;
        e.visible = visible;
        snap.targets.add(e);
        return e;
    }

    // ---- 神龟（DEP1206 第 3 轮：离人远、入场前） ----

    /** 只带神龟：别的种类不抢 */
    void turtleOnly() {
        snap.inv.slots.clear();
        snap.inv.slots.put(Snapshot.BuffView.TURTLE, 4);
    }

    @Test void turtleRightAfterDeployWithTheEnemyFarAway() {
        turtleOnly();
        enemy(20, true);
        assertEquals(Kind.TURTLE, pick());
    }

    @Test void noTurtleFaceToFace() {
        turtleOnly();
        enemy(3, true);
        assertNull(pick());
    }

    @Test void noTurtleWhileChasingAfterContact() {
        turtleOnly();
        enemy(20, true);
        assertNull(BuffSplash.pick(snap, P, Long.MIN_VALUE / 2, snap.tick - 10, fails), "just broke contact: chasing");
    }

    @Test void noTurtleWhileAvoiding() {
        turtleOnly();
        enemy(20, true);
        snap.need = Need.AVOID;
        assertNull(pick());
    }

    @Test void turtleWaitsWhileResistanceLasts() {
        turtleOnly();
        enemy(20, true);
        snap.buff.resistanceTicks = 600;
        assertNull(pick());
        snap.buff.resistanceTicks = 0;
        assertEquals(Kind.TURTLE, pick());
    }

    // ---- 触发 ----

    @Test void priorityHealThenFireThenStrengthThenSwiftness() {
        snap.self.hp = 6;
        enemy(5, true);
        snap.buff.onFire = true;
        assertEquals(Kind.HEAL, pick(), "血 ≤ 8 且敌人在 8 格内：治疗最先");
        snap.self.hp = 9;
        assertEquals(Kind.FIRE, pick());
        snap.buff.onFire = false;
        assertEquals(Kind.STRENGTH, pick());
        snap.buff.strengthTicks = 1800;
        assertNull(pick(), "目标在 12 格内不触发迅捷");
        snap.targets.get(0).dist = 15;
        assertEquals(Kind.SWIFTNESS, pick());
    }

    /** 逃生情境先逃（P2-34）X1 第 5 步起由手门判（buff 的 when + 打断表 escape → buff），见 SkillGatesTest.escapeSituationThrowsNothing；pick 不再看情境 */
    @Test void pickLeavesTheEscapeSituationToTheGate() {
        snap.self.hp = 6;
        enemy(3, true);
        assertEquals(Kind.HEAL, pick(), "残血、敌人贴身：本该丢治疗");
        snap.situation = io.github.noncontextual.playerecho.brain.core.Situation.ESCAPE;
        assertEquals(Kind.HEAL, pick(), "情境由门判，pick 只管该不该丢、有没有药");
    }

    @Test void healNeedsThreatOrRecentHit() {
        snap.self.hp = 6;
        snap.buff.strengthTicks = 1800;
        assertNull(pick(), "没敌人也没挨打：不丢治疗");
        enemy(10, true);
        assertNull(pick(), "敌人在 8 格外");
        snap.targets.get(0).dist = 7;
        snap.targets.get(0).visible = false;
        assertNull(pick(), "看不见的不算");
        snap.targets.clear();
        assertEquals(Kind.HEAL, BuffSplash.pick(snap, P, snap.tick - 40, fails), "40 tick 内挨过打");
        assertNull(BuffSplash.pick(snap, P, snap.tick - 41, fails));
        snap.self.hp = 8.5f;
        assertNull(BuffSplash.pick(snap, P, snap.tick, fails), "血 > 8");
    }

    @Test void fireResistanceTriggersAndRenewLine() {
        assertNull(pick());
        snap.buff.inLava = true;
        assertEquals(Kind.FIRE, pick());
        snap.buff.inLava = false;
        snap.buff.nether = true;
        assertNull(pick(), "下界但附近没有看得见的岩浆");
        snap.buff.lavaNear = true;
        assertEquals(Kind.FIRE, pick());
        snap.buff.fireResTicks = 201;
        assertNull(pick(), "效果还剩 > 200 tick 不再丢");
        snap.buff.fireResTicks = 200;
        assertEquals(Kind.FIRE, pick());
    }

    /** HUM1223：入场前喝，贴着脸不喝；身上还有不喝 */
    @Test void strengthBeforeEngagingAndNoEffect() {
        enemy(12, true);
        assertEquals(Kind.STRENGTH, pick());
        snap.targets.get(0).dist = 40.5;
        assertNotEquals(Kind.STRENGTH, pick());
        snap.targets.get(0).dist = 1.5;
        assertNotEquals(Kind.STRENGTH, pick());
        snap.targets.get(0).dist = 6;
        snap.buff.strengthTicks = 1;
        assertNull(pick(), "身上还有力量");
    }

    @Test void swiftnessForChaseOrFarLeader() {
        snap.commandMove = true;
        snap.buff.leaderDist = 20;
        assertNull(pick());
        snap.buff.leaderDist = 30;
        assertEquals(Kind.SWIFTNESS, pick(), "跟随 / 归队离首领 > 24 格");
        snap.commandMove = false;
        assertNull(pick(), "不在走（驻扎）不丢");
        enemy(13, false);
        assertEquals(Kind.SWIFTNESS, pick(), "目标在 12 格外仍在追");
        snap.buff.speedTicks = 100;
        assertNull(pick());
    }

    @Test void missingPotionFallsThroughToNextKind() {
        snap.self.hp = 6;
        enemy(5, true);
        snap.inv.slots.remove(Snapshot.BuffView.HEALING);
        assertEquals(Kind.STRENGTH, pick());
        snap.buff.mainSlot[Kind.HEAL.ordinal()] = 20;
        assertEquals(Kind.HEAL, pick(), "主背包里有也算有");
    }

    // ---- 不浪费 ----

    @Test void calmFullHealthNearLeaderNeverThrows() {
        snap.commandMove = true;
        snap.buff.leaderDist = 3;
        for (int i = 0; i < 400; i++) {
            List<Intent> it = tick();
            assertFalse(throwsPotion(it), "t=" + i);
            assertNull(hotbar(it), "也不切格、不开背包 t=" + i);
        }
    }

    // ---- 前提 ----

    @Test void premisesWaitWithoutCountingFailure() {
        enemy(6, true);
        snap.self.onGround = false;
        snap.self.fallDistance = 2;
        assertTrue(tick().isEmpty(), "fallDistance > 1.5");
        assertEquals("falling", skill.blockedBy());
        snap.self.fallDistance = 0;
        snap.self.gliding = true;
        assertTrue(tick().isEmpty());
        snap.self.gliding = false;
        snap.self.usingItem = true;
        assertTrue(tick().isEmpty(), "在吃东西");
        snap.self.usingItem = false;
        snap.descend.screenOpen = true;
        assertTrue(tick().isEmpty(), "开着别的界面");
        snap.descend.screenOpen = false;
        hands = false;
        assertTrue(tick().isEmpty(), "手被别的技能占着");
        hands = true;
        assertEquals(0, skill.failures());
        assertEquals(0, fails.size(AtomFailMemory.Kind.USE, (int) snap.tick));
        snap.self.vel = new Vec3(0, -0.1, 0);
        snap.inv.selected = 6;
        assertTrue(throwsPotion(tick()), "离地但 vy > -0.3 且 fallDistance ≤ 1.5：照扔（档 3 不等）");
    }

    // ---- 执行 ----

    @Test void hotbarPotionSelectedAimedDownThenThrown() {
        enemy(6, true);
        snap.self.pitch = 30;
        List<Intent> first = tick();
        assertFalse(throwsPotion(first), "没低头不扔");
        assertEquals(HotbarSlot.locked(6), hotbar(first));
        assertTrue(first.stream().anyMatch(i -> i.get(Channel.LOOK) != null), "经 LOOK 低头（AimModel）");
        assertTrue(skill.active(snap.tick));
        snap.self.pitch = 85;
        assertFalse(throwsPotion(tick()), "还没选中药格");
        snap.inv.selected = 6;
        assertTrue(throwsPotion(tick()));
    }

    @Test void inventoryFetchIsOneTransaction() {
        enemy(6, true);
        snap.inv.slots.remove(Snapshot.BuffView.STRENGTH);
        snap.buff.mainSlot[Kind.STRENGTH.ordinal()] = 22;
        InvTxn t = (InvTxn) hotbar(tick());
        assertNotNull(t);
        // hotbar_v2 §2 取物原子：一笔 SWAP 换到 LoadoutPlan.target（快照没填种类 = 快捷栏满，最右一格 8，选中格 0 不动）；原来是 拿起 → 点 44 → 点回
        assertEquals(List.of(InvOp.swapPlayer(22, 8)), t.clicks());
        assertFalse(throwsPotion(tick()));
        t.finish(AtomResult.DONE);
        snap.inv.slots.put(Snapshot.BuffView.STRENGTH, 8);
        snap.buff.mainSlot[Kind.STRENGTH.ordinal()] = -1;
        assertFalse(throwsPotion(tick()));
        snap.inv.selected = 8;
        assertTrue(throwsPotion(tick()));
    }

    // ---- 效果 ----

    @Test void effectSeenIsDoneAndNotThrownAgain() {
        enemy(6, true);
        snap.inv.selected = 6;
        assertTrue(throwsPotion(tick()));
        snap.self.splashUses++;
        tick();
        snap.buff.strengthTicks = 1800;
        for (int i = 0; i < 100; i++) assertFalse(throwsPotion(tick()));
        assertEquals(1, skill.thrown(Kind.STRENGTH));
        assertEquals(0, skill.failures());
    }

    @Test void healConfirmedByHealthRise() {
        snap.self.hp = 6;
        enemy(4, true);
        snap.inv.selected = 4;
        assertTrue(throwsPotion(tick()));
        snap.self.splashUses++;
        snap.self.hp = 14;
        tick();
        assertEquals(1, skill.thrown(Kind.HEAL));
    }

    @Test void noEffectWritesFailMemoryAndDoesNotRepeatSamePotion() {
        enemy(15, true);
        snap.buff.strengthTicks = 1800;
        snap.buff.speedTicks = 0;
        snap.inv.selected = 7;
        assertTrue(throwsPotion(tick()));
        snap.self.splashUses++;
        for (int i = 0; i < 10; i++) assertFalse(throwsPotion(tick()));
        assertEquals(1, skill.failures());
        assertEquals(0, skill.thrown(Kind.SWIFTNESS));
        long until = snap.tick + 60;
        int thrown = 0;
        while (snap.tick < until - 12) if (throwsPotion(tick())) thrown++;
        assertEquals(0, thrown, "同一种药 60 tick 内不原样再扔");
        snap.targets.get(0).dist = 6;
        snap.buff.strengthTicks = 0;
        snap.buff.speedTicks = 0;
        snap.inv.selected = 6;
        assertTrue(throwsPotion(tick()), "别的种类照常");
    }

    @Test void failMemoryExpiresAfterSixtyTicks() {
        fails.record(AtomFailMemory.Kind.USE, Snapshot.BuffView.STRENGTH.hashCode(), BuffSplash.land(snap), (int) snap.tick, 60);
        enemy(6, true);
        assertNull(pick());
        snap.tick += 60;
        assertEquals(Kind.STRENGTH, pick());
    }

    @Test void healPendingOnlyWhileHealIsUnderWay() {
        snap.self.hp = 6;
        enemy(4, true);
        tick();
        assertTrue(skill.healPending(snap.tick - 1), "要丢治疗：Sustain 让开");
        snap.self.onGround = false;
        snap.self.fallDistance = 2;
        tick();
        assertFalse(skill.healPending(snap.tick - 1), "前提不成立在等：不挡 Eat");
    }

    // ---- 回血做法那一份（R2-5，11-05 夜） ----

    final BuffSplash heal = new BuffSplash(() -> hands, P).healOnly();
    final SkillRun healRun = new SkillRun(heal, null, Band.COMMAND, 0, 0, Situation.IDLE);

    SkillContext ctx() {
        return new SkillContext(snap, null, null, null, null, Rng.seeded(1), 0, fails);
    }

    List<Intent> tickHeal() {
        out.clear();
        heal.tick(healRun, ctx(), sink);
        snap.tick++;
        return List.copyOf(out);
    }

    /** 残血、敌人贴身、喷治疗被选中 */
    void healChosen() {
        snap.self.hp = 6;
        enemy(3, true);
        snap.primary = heal.id();
    }

    /** (1) 取药 / 瞄准时报终锁（同吃到打断线以内），扔出后、没被选中时为 0 */
    @Test void healSplashInHandHoldsTheFinishLockUntilThrown() {
        healChosen();
        assertEquals(0, heal.commitment(ctx()), "还没开始");
        assertFalse(throwsPotion(tickHeal()), "药格没选中：先切格");
        assertEquals(Sustain.FINISH_LOCK, heal.commitment(ctx()), "瞄准中");
        assertEquals(Continuation.COMMITMENT, heal.continues(ctx()));
        snap.primary = null;
        assertEquals(0, heal.commitment(ctx()), "不是主技能不锁");
        snap.primary = heal.id();
        snap.inv.selected = 4;
        assertTrue(throwsPotion(tickHeal()));
        assertEquals(0, heal.commitment(ctx()), "扔出去了");
    }

    @Test void healSplashFetchingFromTheBackpackHoldsTheLockToo() {
        healChosen();
        snap.inv.slots.remove(Snapshot.BuffView.HEALING);
        snap.buff.mainSlot[Kind.HEAL.ordinal()] = 20;
        assertInstanceOf(InvTxn.class, hotbar(tickHeal()));
        assertEquals(Sustain.FINISH_LOCK, heal.commitment(ctx()), "取药中");
    }

    @Test void posturePotionsNeverLock() {
        enemy(6, true);
        tick();
        assertTrue(skill.active(snap.tick - 1), "姿态那一份在瞄准力量药");
        assertEquals(0, skill.commitment(ctx()));
    }

    /** (2) 单击被仲裁拒：药没离手，算放下——不写失败记忆，仍被选中下一 tick 重扔 */
    @Test void aDeniedClickIsPutDownWithoutFailMemory() {
        healChosen();
        snap.inv.selected = 4;
        List<Intent> first = tickHeal();
        Intent click = first.stream().filter(i -> i.get(Channel.MOUSE_R) == Button.CLICK).findFirst().orElseThrow();
        heal.denied(healRun, click);
        assertEquals(0, heal.commitment(ctx()), "放下了：这一 tick 放开承诺锁");
        assertEquals(0, heal.failures());
        assertEquals(0, fails.size(AtomFailMemory.Kind.USE, (int) snap.tick));
        assertTrue(throwsPotion(tickHeal()), "仍被选中：重扔");
        snap.self.splashUses++;
        snap.self.hp = 14;
        tickHeal();
        assertEquals(1, heal.thrown(Kind.HEAL));
    }

    /** (2) 不再被选中、还在瞄准：回 IDLE 不占手，不写失败记忆 */
    @Test void noLongerChosenWhileAimingPutsThePotionDown() {
        healChosen();
        assertFalse(throwsPotion(tickHeal()));
        assertTrue(heal.active(snap.tick - 1), "瞄准中占手");
        snap.primary = "gap:sprintKnockback";
        assertTrue(tickHeal().isEmpty(), "放下：不切格、不低头、不停腿");
        assertFalse(heal.active(snap.tick - 1));
        assertFalse(heal.maintains(ctx()));
        assertEquals(0, heal.failures());
        assertEquals(0, fails.size(AtomFailMemory.Kind.USE, (int) snap.tick));
        snap.primary = heal.id();
        snap.inv.selected = 4;
        assertTrue(throwsPotion(tickHeal()), "回到回血、又被选中：照扔，没有失败记忆挡着");
    }

    @Test void suspendedWhileAimingPutsThePotionDown() {
        healChosen();
        tickHeal();
        heal.suspend(healRun, ctx());
        assertFalse(heal.maintains(ctx()));
        assertEquals(0, heal.commitment(ctx()));
        assertEquals(0, fails.size(AtomFailMemory.Kind.USE, (int) snap.tick));
    }

    /** (2) 单击后没扔出去（noThrow）时已不是主技能：算放下；仍是主技能照旧写失败记忆 */
    @Test void noThrowWhileNotChosenIsNotAFailure() {
        healChosen();
        snap.inv.selected = 4;
        assertTrue(throwsPotion(tickHeal()));
        snap.primary = null;
        for (int i = 0; i < 12; i++) tickHeal();
        assertEquals(0, heal.failures());
        assertEquals(0, fails.size(AtomFailMemory.Kind.USE, (int) snap.tick));

        snap.primary = heal.id();
        assertTrue(throwsPotion(tickHeal()));
        for (int i = 0; i < 12; i++) tickHeal();
        assertEquals(1, heal.failures(), "被选中时扔不出去照旧算失败");
    }

    @Test void healFailuresAndPutDownsLeaveADebugLine() {
        List<String> lines = new ArrayList<>();
        BuffSplash.debug = lines::add;
        try {
            healChosen();
            tickHeal();
            snap.primary = null;
            tickHeal();
            assertEquals(1, lines.size(), lines.toString());
            assertTrue(lines.get(0).startsWith("heal putDown phase=AIM reason=notChosen t"), lines.get(0));
        } finally {
            BuffSplash.debug = null;
        }
    }

    // ---- 喷不喝（作者 11-08「kit 药水都换成喷的，不要喝的」）与仪态锁死手上（作者 11-08） ----

    /** 残血、手边一瓶喷溅治疗：回血做法可行、被选中就低头对着自己脚下单击扔出（不是右键按住喝），血量上升算一次 */
    @Test void lowHpWithASplashHealThrowsItAtTheFeetInsteadOfDrinking() {
        healChosen();
        assertTrue(heal.feasible(ctx()), "喷治疗是回血的手段");
        snap.inv.selected = 4;
        List<Intent> first = tickHeal();
        Intent click = first.stream().filter(i -> i.get(Channel.MOUSE_R) == Button.CLICK).findFirst().orElseThrow(() -> new AssertionError("扔出：" + first));
        assertTrue(first.stream().noneMatch(i -> i.get(Channel.MOUSE_R) == Button.HOLD), "单击扔，不按住（按住 = 喝 / 吃）");
        Aim look = (Aim) click.get(Channel.LOOK);
        assertEquals(snap.self.pos.x(), look.at().x(), 1e-9);
        assertEquals(snap.self.pos.z(), look.at().z(), 1e-9);
        assertTrue(look.at().y() - snap.self.pos.y() < 0.1, "瞄自己脚下：" + look.at());
        snap.self.splashUses++;
        snap.self.hp = 14;
        tickHeal();
        assertEquals(1, heal.thrown(Kind.HEAL));
    }

    /** 仪态把主手锁在剑（快捷栏 0）上：治疗药在快捷栏 4 = 不切格、不低头、不扔，回血做法不可行，诊断 postureHand */
    @Test void aLockedMainHandNeverSwitchesToThrow() {
        healChosen();
        snap.ceremony.main = Ceremony.Hold.SWORD;
        snap.ceremony.pinMask = 1;
        assertFalse(heal.feasible(ctx()), "锁住的手换不到药格：喷治疗不可行");
        for (int i = 0; i < 40; i++) {
            List<Intent> t = tickHeal();
            assertFalse(throwsPotion(t), "tick " + i);
            assertNull(hotbar(t), "不切格、不取药 tick " + i);
            assertTrue(t.stream().noneMatch(x -> x.get(Channel.LOOK) != null), "不低头 tick " + i);
        }
        assertEquals("postureHand", heal.blockedBy());
        assertEquals(0, heal.failures());
        // 姿态那一份同样：迅捷药只在背包
        snap.inv.slots.remove(Snapshot.BuffView.SWIFTNESS);
        snap.buff.mainSlot[Kind.SWIFTNESS.ordinal()] = 22;
        enemy(15, true);
        for (int i = 0; i < 20; i++) {
            List<Intent> t = tick();
            assertFalse(throwsPotion(t));
            assertNull(hotbar(t), "锁住时不开背包取药");
        }
    }

    /** 已经在瞄准时仪态锁上：放弃（不扔），手上能用的格（仪态主手 = 药水、药在 pinMask 里）照扔 */
    @Test void aLockArrivingWhileAimingAbortsAndAnAllowedSlotStillThrows() {
        healChosen();
        assertFalse(throwsPotion(tickHeal()));
        assertTrue(heal.active(snap.tick - 1), "瞄准中");
        snap.ceremony.main = Ceremony.Hold.SWORD;
        snap.ceremony.pinMask = 1;
        snap.inv.selected = 0;
        assertFalse(throwsPotion(tickHeal()));
        assertFalse(heal.active(snap.tick - 1), "锁上了：放下");
        assertEquals("postureHand", heal.blockedBy());
        snap.ceremony.main = Ceremony.Hold.POTION;
        snap.ceremony.pinMask = 1 << 4;
        snap.tick += P.retryTicks();
        assertTrue(heal.feasible(ctx()), "仪态主手就是药水：药格在手上能用的格里");
        assertFalse(throwsPotion(tickHeal()));
        snap.inv.selected = 4;
        assertTrue(throwsPotion(tickHeal()));
    }

    @Test void jsonParamsMatchSpec() {
        assertEquals(8, P.healHp());
        assertEquals(40, P.healHurtWindow());
        assertEquals(200, P.fireRenewBelow());
        assertEquals(40, P.strength().range());
        assertEquals(24, P.leaderBeyond());
        assertEquals(80, P.minPitch());
        assertEquals(10, P.effectWindow());
        assertEquals(60, P.failTicks());
        assertEquals(0, P.settle(), "档 3 不额外等待");
    }

    @Test void rejectedCloseExpiresAndReleasesHands() {
        enemy(6, true);
        snap.inv.slots.remove(Snapshot.BuffView.STRENGTH);
        snap.buff.mainSlot[Kind.STRENGTH.ordinal()] = 22;
        assertInstanceOf(InvTxn.class, hotbar(tick()));
        hands = false;
        snap.descend.screenOpen = true;
        for (int i = 0; i < 3; i++) assertEquals(InvOp.CLOSE, hotbar(tick()));
        var c = new SkillContext(snap, null, null, null, null, Rng.seeded(1), 0, fails);
        assertEquals(Status.FAILURE, skill.tick(run, c, i -> fail("claimed after timeout")));
        assertNull(hotbar(tick()));
    }
}
