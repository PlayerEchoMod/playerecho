package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Situation;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Sustain：回血开吃（被选为主技能才吃）、空档、lowFallback、feed、结果后的重选（AC-C6-2、3、6、9、12；v3_contracts §6 M5-A） */
class SustainTest {
    private static final String BEEF = "minecraft:cooked_beef", CROSSBOW = "minecraft:crossbow", SHIELD = "minecraft:shield";

    private final EatFix f = new EatFix();
    private final List<String> events = new ArrayList<>();
    private final Sustain sustain = new Sustain(new Sustain.Listener() {
        @Override
        public void started(Purpose p, float health, double dist) {
            events.add("start " + p);
        }

        @Override
        public void ended(Purpose p, Eat.Outcome o, float health, int left, int k, double dist) {
            events.add("end " + o);
        }

        @Override
        public void held(boolean moved) {}

        private boolean in;

        @Override
        public void heal(boolean inHeal, float health, float absorption, int apples) {
            if (inHeal != in) events.add(inHeal ? "heal in" : "heal out");
            in = inHeal;
        }
    });
    private final SkillRun mount = new SkillRun(sustain, null, Band.MAIN, 3, 0, null);

    private boolean tick() {
        sustain.tick(mount, new SkillContext(f.snap, null, EatFix.EAT_L, f.habits, null, f.rng, 3), f);
        return sustain.active();
    }

    /** AC-C6-3（UTIL1211 改）：被选为回血主技能就开吃，对手贴身也吃（选不选它由候选集按期望血量差定，不再在这里要空档） */
    @Test
    void healChosenEatsEvenWithoutGap() {
        f.snap.situation = Situation.HEAL;
        f.snap.primary = "sustain";
        f.enemy(3.0);
        assertTrue(tick(), "chosen: eats with the enemy 3 blocks away");
        assertEquals(ItemIds.HEAL, f.get(Channel.HOTBAR));
        assertEquals(List.of("heal in", "start HEAL"), events);
        Sustain fresh = new Sustain(Sustain.SILENT);
        f.next();
        f.enemy(6.5);
        fresh.tick(mount, new SkillContext(f.snap, null, EatFix.EAT_L, f.habits, null, f.rng, 3), f);
        assertTrue(fresh.active(), "6 格外");
    }

    /** N3 §2.2：在吃时承诺 = commit.eat × 进度系数（开吃 0.5、吃过一半 1）；没在吃为 0；承诺被超过时 suspend 放下这一口 */
    @Test
    void commitmentGrowsWhileEatingAndSuspendDropsTheBite() {
        f.habits.nums.put("commit.eat", 0.8);
        // 打断线设 0：先测承诺曲线本身；末尾再测进打断线后的终锁（AC-C6-16，11-05 夜）
        f.habits.nums.put("eatInterrupt.k.golden_apple", 0.0);
        f.snap.primary = "sustain";
        f.enemy(6.5);
        SkillContext c = new SkillContext(f.snap, null, EatFix.EAT_L, f.habits, null, f.rng, 3);
        assertEquals(0, sustain.commitment(c), 1e-9, "not eating");
        assertTrue(sustain.feasible(c), "apple in the hotbar, enemy beyond the far gap gate: HEAL is feasible");
        assertTrue(tick());
        f.eating(ItemIds.GOLDEN_APPLE, 32);
        f.snap.self.useTicks = 0;
        assertEquals(0.4, sustain.commitment(c), 1e-9, "just started: half");
        f.eating(ItemIds.GOLDEN_APPLE, 16);
        f.snap.self.useTicks = 16;
        assertEquals(0.8, sustain.commitment(c), 1e-9, "past half: full");
        // 生效打断线 = k × commit.eat（D3）：k 16 × 0.8 = 12.8，剩 16 还在线外；k 20 × 0.8 = 16，剩 16 进线终锁
        f.habits.nums.put("eatInterrupt.k.golden_apple", 16.0);
        assertEquals(0.8, sustain.commitment(c), 1e-9, "left 16 above the line k × commit.eat = 12.8: no finish lock");
        f.habits.nums.put("eatInterrupt.k.golden_apple", 20.0);
        assertEquals(Sustain.FINISH_LOCK, sustain.commitment(c), 1e-9, "left within k × commit.eat: finish lock");
        f.habits.nums.put("eatInterrupt.k.golden_apple", 0.0);
        assertTrue(sustain.ownsCarrier(c));
        sustain.suspend(mount, c);
        assertFalse(sustain.ownsCarrier(c), "the bite is dropped");
        assertEquals(0, sustain.commitment(c), 1e-9);
        assertEquals("end INTERRUPTED", events.get(events.size() - 1));
    }

    /** N3 §2.1 / M5-A：可行性 = 此刻能为回血开吃（回血物），不看残血、情境与空档（UTIL1211：贴脸吃的代价在 selectionFactor）；可行但没被选中不吃 */
    @Test
    void feasibleMeansCanEatForHealNow() {
        f.enemy(3.0);
        SkillContext c = new SkillContext(f.snap, null, EatFix.EAT_L, f.habits, null, f.rng, 3);
        assertTrue(sustain.feasible(c), "no gap is no longer a gate");
        f.snap.situation = Situation.ENGAGE;
        f.snap.hpLow = false;
        f.enemy(8);
        assertTrue(sustain.feasible(c), "要不要回血归需要层：这里只看手段");
        f.snap.self.hp = f.snap.self.maxHp;
        assertTrue(sustain.feasible(c), "W5 11-23 B1: full red hp with empty absorption still gains golden-apple absorption");
        f.snap.self.absorption = 4;
        assertFalse(sustain.feasible(c), "full health and full absorption: eating heals nothing (the HEAL need may still be armour-only, which mend serves)");
        f.snap.self.absorption = 0;
        f.snap.self.hp = 6;
        assertFalse(tick(), "feasible but not chosen: no HEAL eat");
        assertTrue(f.out.isEmpty());
    }

    /** 第 5 步：宿主关门（不调 tick）的 tick 之后 active(now) 不再算数，旧值不挡主技能 */
    @Test
    void staleActiveDoesNotBlock() {
        f.snap.primary = "sustain";
        f.enemy(6.5);
        assertTrue(tick());
        long t = f.snap.tick;
        assertTrue(sustain.active(t) && sustain.active(t + 1));
        assertFalse(sustain.active(t + 2), "两 tick 没跑过：不算接管");
        assertTrue(sustain.active(), "旧接口照旧返回上次的值");
    }

    /** AC-C6-2：没有目标、被选为回血主技能 → 直接吃 */
    @Test
    void healsWithoutTarget() {
        f.snap.primary = "sustain";
        f.noEnemy();
        assertTrue(tick());
        assertEquals(Button.HOLD, f.get(Channel.MOUSE_R));
    }

    /** M5-A（取代 AC-C6-6 的 ESCAPE 回落）：回血开吃只看是不是被选中，情境不论；回血下选中的是拉开做法时不吃 */
    @Test
    void healEatOnlyWhenChosen() {
        f.snap.situation = Situation.ESCAPE;
        f.snap.primary = "sustain";
        f.enemy(7);
        assertTrue(tick());
        f.next();
        Sustain fresh = new Sustain(Sustain.SILENT);
        f.snap.primary = "retreatGap";
        fresh.tick(mount, new SkillContext(f.snap, null, EatFix.EAT_L, f.habits, null, f.rng, 3), f);
        assertFalse(fresh.active());
    }

    /** 没被选为回血主技能不吃金苹果：ENGAGE / APPROACH，旧的自触发（HEAL 情境 + hpLow）也不再开吃 */
    @Test
    void noHealOutsideLowBranch() {
        f.snap.situation = Situation.ENGAGE;
        f.enemy(2);
        assertFalse(tick());
        f.snap.situation = Situation.APPROACH;
        f.enemy(10);
        assertFalse(tick());
        f.snap.situation = Situation.HEAL;
        f.snap.hpLow = true;
        assertFalse(tick(), "primary 空：不自己按情境开吃");
    }

    /** R6-7 后续（r6a2）：解饿在等手 = feed 门成立且身上有吃的（只在背包里也算）；门事实 EAT_PENDING 读它，背包普通整理此时不开始 */
    @Test
    void feedPendingCountsFoodAnywhereOnTheBody() {
        var s = new io.github.noncontextual.playerecho.brain.core.Snapshot();
        s.self.hp = 20;
        s.self.food = 13;
        assertFalse(Sustain.feedPending(s, EatFix.EAT_L), "nothing to eat");
        s.inv.packSlots.put(ItemIds.FOOD, 11);
        assertTrue(Sustain.feedPending(s, EatFix.EAT_L), "food only in the pack still counts");
        assertFalse(Sustain.feedPending(s, null), "no eat parameters yet: never blocks");
        s.self.food = 14;
        assertFalse(Sustain.feedPending(s, EatFix.EAT_L), "full health, food 14: not hungry");
        s.self.food = 13;
        var t = new io.github.noncontextual.playerecho.brain.core.Snapshot.EnemyView();
        t.dist = 5;
        s.targets.add(t);
        assertFalse(Sustain.feedPending(s, EatFix.EAT_L), "an enemy within feedEnemyDist: the feed gate is shut");
    }

    /** AC-C6-12：feed 的门控（饥饿、12 格、弩、盾） */
    @Test
    void feedGate() {
        f.snap.situation = Situation.CHASE;
        f.snap.self.hp = 20;
        f.snap.self.food = 15;
        f.enemy(20);
        assertFalse(tick(), "满血、饥饿 15 ≥ 14：不吃");
        f.snap.self.hp = 19;
        assertTrue(tick(), "掉了血、饥饿 15 < 18：吃");
        assertEquals(ItemIds.FOOD, f.get(Channel.HOTBAR));

        Sustain s2 = new Sustain(Sustain.SILENT);
        f.next();
        f.snap.self.food = 10;
        f.enemy(11.9);
        s2.tick(mount, new SkillContext(f.snap, null, EatFix.EAT_L, f.habits, null, f.rng, 3), f);
        assertFalse(s2.active(), "12 格内有敌人");
        f.noEnemy();
        f.snap.situation = Situation.IDLE;
        f.using(CROSSBOW);
        s2.tick(mount, new SkillContext(f.snap, null, EatFix.EAT_L, f.habits, null, f.rng, 3), f);
        assertFalse(s2.active(), "拉弩不打断");
        f.using(SHIELD);
        s2.tick(mount, new SkillContext(f.snap, null, EatFix.EAT_L, f.habits, null, f.rng, 3), f);
        assertTrue(s2.active());
        assertEquals(Button.RELEASE, f.get(Channel.MOUSE_R), "举盾：先松");
    }

    /** 放下那一 tick 不再开吃；之后照常重选 */
    @Test
    void noRestartOnDropTick() {
        f.snap.situation = Situation.IDLE;
        f.snap.self.hp = 20;
        f.snap.self.food = 5;
        f.noEnemy();
        assertTrue(tick());
        f.next();
        f.eating(BEEF, 31);
        assertTrue(tick());
        f.next();
        f.eating(BEEF, 30);
        f.enemy(3.0);
        assertFalse(tick(), "放下：交给近战段");
        assertEquals(Button.RELEASE, f.get(Channel.MOUSE_R));
        assertEquals(1, f.out.size());
        assertNull(sustain.current());
        assertEquals(List.of("start FEED", "end INTERRUPTED"), events);
    }

    /** AC-C6-9：外部中止不进失败冷却（同 tick 重开）；进食卡死按 select.failCooldown 冷却 */
    @Test
    void brokenRestartsStuckCoolsDown() {
        f.snap.situation = Situation.HEAL;
        f.snap.primary = "sustain";
        f.noEnemy();
        f.habits.nums.put("select.failCooldown", 10.0);
        assertTrue(tick());
        f.next();
        f.eating(ItemIds.GOLDEN_APPLE, 31);
        assertTrue(tick());
        f.next();
        f.idle();
        assertTrue(tick(), "切格打断：同 tick 重新按下");
        assertEquals(ItemIds.HEAL, f.get(Channel.HOTBAR));
        f.next();
        assertFalse(tick(), "按下没被接受：卡死，冷却");
        // backoff_audit_1207 §6.7 a9：半衰期 10，回血按血量（6 / 20）降重试代价
        int wait = io.github.noncontextual.playerecho.brain.core.AtomFailMemory.retryIn(1, 10, io.github.noncontextual.playerecho.brain.core.AtomFailMemory.cost(6 / 20.0));
        for (int i = 0; i < wait - 1; i++) {
            f.next();
            assertFalse(tick(), "冷却中 " + i);
        }
        f.next();
        assertTrue(tick(), wait + " tick 后再试");
        assertEquals(List.of("heal in", "start HEAL", "end BROKEN", "start HEAL", "end STUCK", "start HEAL"), events);
    }

    /** 11-05 作者实机：解饿被外部打断 → 40 tick 内不重开（回血不受影响，见上）；补给这一趟在做时不开解饿 */
    @Test
    void brokenFeedCoolsDownAndRestockBlocksFeeding() {
        f.noEnemy();
        f.snap.self.food = 10;
        f.habits.nums.put("select.failCooldown", 10.0);
        assertTrue(tick());
        f.next();
        f.eating(BEEF, 5);
        assertTrue(tick());
        f.next();
        f.idle();
        assertFalse(tick(), "解饿被打断：不在同 tick 重开");
        for (int i = 0; i < 38; i++) {
            f.next();
            assertFalse(tick(), "冷却中 " + i);
        }
        f.next();
        f.next();
        f.snap.primary = "restock";
        assertFalse(tick(), "补给是当前主技能：不开解饿");
        f.snap.primary = null;
        f.next();
        assertTrue(tick(), "补给做完、冷却过了：再吃");
    }

    /**
     * AC-FEED-PACK-1（TODO 4zal，11-07 实机 Wraith）：食物只在背包主区 = 等 Brain 的统一前奏先取上来，不按一口必然按空的（改前每 tick 开吃 → noItem → STUCK）；
     * 取上快捷栏后照常开吃
     */
    @Test
    void foodOnlyInThePackWaitsForTheFetchInsteadOfPressingEmpty() {
        f.noEnemy();
        f.snap.self.food = 10;
        f.snap.inv.slots.remove(ItemIds.FOOD);
        f.snap.inv.packSlots.put(ItemIds.FOOD, 17);
        for (int i = 0; i < 30; i++) {
            assertFalse(tick(), "tick " + i + ": no bite while the food is still in the pack");
            assertNull(sustain.current());
            assertTrue(f.out.isEmpty(), "nothing pressed");
            f.next();
        }
        assertTrue(events.isEmpty(), "no STUCK spin: " + events);
        assertEquals(ItemIds.FOOD, sustain.moveItem(new io.github.noncontextual.playerecho.brain.skill.SkillContext(f.snap, null, EatFix.EAT_L, f.habits, null, f.rng, 3)),
                "it keeps asking the prelude to fetch the food");
        f.snap.inv.packSlots.remove(ItemIds.FOOD);
        f.snap.inv.slots.put(ItemIds.FOOD, 6);
        assertTrue(tick(), "on the hotbar: bites");
        assertEquals(ItemIds.FOOD, f.get(Channel.HOTBAR));
    }

    /** AC-FEED-PACK-1：解饿卡死（按下没被接受）至少隔 40 tick 再试，习惯 select.failCooldown 0（NULL 阵营）也一样；回血照习惯（AC-C6-9） */
    @Test
    void stuckFeedBacksOffEvenWithZeroFailCooldown() {
        f.noEnemy();
        f.snap.self.food = 10;
        f.habits.nums.put("select.failCooldown", 0.0);
        assertTrue(tick());
        f.next();
        assertFalse(tick(), "press not taken: STUCK");
        for (int i = 0; i < 39; i++) {
            f.next();
            assertFalse(tick(), "backing off " + i);
        }
        f.next();
        assertTrue(tick(), "40 ticks later: tries again");
        assertEquals(List.of("start FEED", "end STUCK", "start FEED"), events);
        assertEquals(Sustain.FEED_FAIL_FLOOR, Sustain.stuckCooldown(io.github.noncontextual.playerecho.brain.core.Purpose.FEED, 0));
        assertEquals(0, Sustain.stuckCooldown(io.github.noncontextual.playerecho.brain.core.Purpose.HEAL, 0));
    }

    /** AC-RING-B3（research/idle_ring_1107 §2.3）：回血进行中、身上已经没有能吃上的回血物 → 不可行（需要层落到打 / 避险）；嘴里这一口照算可行 */
    @Test
    void healInProgressNeedsSomethingToEat() {
        f.snap.primary = "sustain";
        f.noEnemy();
        assertTrue(tick(), "bites");
        SkillContext c = new SkillContext(f.snap, null, EatFix.EAT_L, f.habits, null, f.rng, 3);
        assertTrue(sustain.feasible(c), "pressing with an apple on the hotbar");
        f.next();
        f.snap.inv.slots.remove(ItemIds.HEAL);
        assertNotNull(sustain.current(), "the run is still there");
        assertFalse(sustain.feasible(c), "but nothing is left to eat: infeasible (was: in progress = feasible, soldiers stood in HEAL)");
        f.eating(ItemIds.GOLDEN_APPLE, 20);
        assertTrue(sustain.feasible(c), "the bite in the mouth still counts");
    }

    /** AC-RING-B3：只在副手的金苹果按不上（按下只认快捷栏格、取物把副手当已在手边），不算回血手段；只在背包主区的算；快捷栏里在物品冷却的不算 */
    @Test
    void offhandOnlyOrCoolingApplesAreNoMeans() {
        f.noEnemy();
        SkillContext c = new SkillContext(f.snap, null, EatFix.EAT_L, f.habits, null, f.rng, 3);
        f.snap.inv.slots.remove(ItemIds.HEAL);
        f.snap.inv.offhandSelectors.add(ItemIds.HEAL);
        assertFalse(sustain.feasible(c), "offhand only");
        f.snap.primary = "sustain";
        for (int i = 0; i < 5; i++) {
            assertFalse(tick(), "tick " + i + ": no press-and-stick spin");
            f.next();
        }
        assertFalse(events.contains("start HEAL"), "never started: " + events);
        f.snap.inv.packSlots.put(ItemIds.HEAL, 20);
        assertFalse(sustain.feasible(c), "offhand and pack: the fetch treats the offhand one as already in hand, so it is still no means");
        f.snap.inv.offhandSelectors.remove(ItemIds.HEAL);
        assertTrue(sustain.feasible(c), "only in the pack: the prelude fetches it");
        f.snap.inv.packSlots.remove(ItemIds.HEAL);
        f.snap.inv.slots.put(ItemIds.HEAL, 2);
        f.snap.inv.hotbarItems[2] = ItemIds.GOLDEN_APPLE;
        f.snap.self.itemCooldowns.put(ItemIds.GOLDEN_APPLE, 1);
        assertFalse(sustain.feasible(c), "on the hotbar but cooling down");
        f.snap.self.itemCooldowns.clear();
        assertTrue(sustain.feasible(c));
    }

    /** AC-RING-B3：回血连续卡死第 3 口起至少隔 40 tick（前两口照 AC-C6-9 马上再开），冷却期间吃这条回血不可行 */
    @Test
    void repeatedHealStuckBacksOff() {
        f.snap.situation = Situation.HEAL;
        f.snap.primary = "sustain";
        f.noEnemy();
        f.habits.nums.put("select.failCooldown", 0.0);
        assertTrue(tick());
        for (int i = 0; i < 2; i++) {
            f.next();
            assertTrue(tick(), "stuck " + (i + 1) + ": presses again at once");
        }
        f.next();
        assertFalse(tick(), "third stuck in a row: backs off");
        assertFalse(sustain.feasible(new SkillContext(f.snap, null, EatFix.EAT_L, f.habits, null, f.rng, 3)), "backing off: eating to heal is infeasible");
        // backoff_audit_1207 §6.7 a9: the first two stucks (cooldown 0) are not recorded; the third is strike 1, half-life FEED_FAIL_FLOOR, cost lowered by hp 6 / 20
        int wait = io.github.noncontextual.playerecho.brain.core.AtomFailMemory.retryIn(1, Sustain.FEED_FAIL_FLOOR, io.github.noncontextual.playerecho.brain.core.AtomFailMemory.cost(6 / 20.0));
        for (int i = 0; i < wait - 1; i++) {
            f.next();
            assertFalse(tick(), "backing off " + i);
        }
        f.next();
        assertTrue(tick(), wait + " ticks later: tries again");
        assertEquals(Sustain.FEED_FAIL_FLOOR, Sustain.stuckCooldown(io.github.noncontextual.playerecho.brain.core.Purpose.HEAL, 0, Sustain.HEAL_STUCK_STREAK));
        assertEquals(0, Sustain.stuckCooldown(io.github.noncontextual.playerecho.brain.core.Purpose.HEAL, 0, Sustain.HEAL_STUCK_STREAK - 1));
    }

    /** AC-C6-8：换副手序列进行中（slotLock > 0）不开吃，让 F 先生效；锁解除的那一 tick 开吃 */
    @Test
    void waitsForOffhandSwap() {
        f.snap.primary = "sustain";
        f.noEnemy();
        f.snap.inv.slotLock = 1;
        assertFalse(tick());
        assertTrue(f.out.isEmpty());
        f.next();
        f.snap.inv.slotLock = 0;
        assertTrue(tick());
        assertEquals(ItemIds.HEAL, f.get(Channel.HOTBAR));
    }

    /** 吃的过程中血回到退出线以上（情境变成 APPROACH、不再被选为主技能）也吃完这一口 */
    @Test
    void situationChangeDoesNotStopEating() {
        f.snap.situation = Situation.HEAL;
        f.snap.primary = "sustain";
        f.enemy(8);
        assertTrue(tick());
        f.next();
        f.eating(ItemIds.GOLDEN_APPLE, 31);
        f.snap.situation = Situation.APPROACH;
        f.snap.primary = null;
        assertTrue(tick());
        assertEquals(Button.HOLD, f.get(Channel.MOUSE_R));
        assertEquals(List.of("heal in", "start HEAL", "heal out"), events);
    }
}
