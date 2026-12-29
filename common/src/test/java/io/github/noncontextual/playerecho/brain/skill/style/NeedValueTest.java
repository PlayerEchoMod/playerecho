package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.CommandMode;
import io.github.noncontextual.playerecho.brain.core.CommandParams;
import io.github.noncontextual.playerecho.brain.core.HealingFood;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.NeedLayer;
import io.github.noncontextual.playerecho.brain.core.SituationTags;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.TargetFacts;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** UTIL1211 第 3 步：战斗三需要的期望血量差 */
class NeedValueTest {
    private static double gap(Snapshot s, double exposure, String item, Need need) {
        return new Displacement(exposure, Displacement.SAFE_GAP, item).value(context(s), need);
    }

    private static io.github.noncontextual.playerecho.brain.skill.SkillContext context(Snapshot s) {
        var book = new io.github.noncontextual.playerecho.brain.skill.ActionBook();
        var c = new io.github.noncontextual.playerecho.brain.skill.SkillContext(s, null, null, null, null, 0, null, book);
        new io.github.noncontextual.playerecho.brain.skill.sustain.Sustain(null).registerActions(c);
        var data = io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().skill("buffSplash").json;
        var params = io.github.noncontextual.playerecho.brain.skill.sustain.BuffSplash.Params.of(data);
        new io.github.noncontextual.playerecho.brain.skill.sustain.BuffSplash(() -> true, params).healOnly().registerActions(c);
        book.seal();
        return c;
    }

    private static double gap(Snapshot s, double exposure, String item) {
        return gap(s, exposure, item, Need.HEAL);
    }

    /** 走到第二步（第 4 tick）才吃：那时冷却已过，一点不扣；还没过，按还要等的 tick 少算；等完来不及吃完，等于没有这一口 */
    @Test
    void aCoolingAppleIsWorthOnlyWhatIsLeftAfterTheWait() {
        Snapshot s = scene(8, 1, "sword", 12);
        double none = Composition.afterGap(context(s), 4, 0, 0, null);
        s.inv.slots.put(ItemIds.HEAL, 0);
        s.inv.hotbarItems[0] = ItemIds.GOLDEN_APPLE;
        s.inv.counts.put(ItemIds.GOLDEN_APPLE, 8);
        double now = Composition.afterGap(context(s), 4, 0, 0, null);
        s.self.itemCooldowns.put(ItemIds.GOLDEN_APPLE, 3);
        assertEquals(now, Composition.afterGap(context(s), 4, 0, 0, null), 1e-9);
        s.self.itemCooldowns.put(ItemIds.GOLDEN_APPLE, 7);
        double late = Composition.afterGap(context(s), 4, 0, 0, null);
        assertTrue(none < late && late < now, none + " " + late + " " + now);
        s.self.itemCooldowns.put(ItemIds.GOLDEN_APPLE, 30);
        assertEquals(none, Composition.afterGap(context(s), 4, 0, 0, null), 1e-9);
    }

    private static Snapshot scene(float hp, int enemies, String weapon, double dist) {
        Snapshot s = new Snapshot();
        s.self.pos = Vec3.ZERO;
        s.self.eye = new Vec3(0, 1.62, 0);
        s.self.onGround = true;
        s.self.hp = hp;
        s.self.maxHp = 20;
        s.self.armor = 20;
        s.self.toughness = 8;
        s.inv.heldDamage = s.inv.bestMeleeDmg = 8f;
        s.inv.bestMeleeCd = 12.5f;
        for (int i = 0; i < enemies; i++) {
            Snapshot.EnemyView e = new Snapshot.EnemyView();
            e.id = i + 1;
            e.visible = true;
            e.dist = dist;
            e.reachDist = Math.max(0, dist - 0.3);
            e.inReach = dist <= 3;
            e.pos = new Vec3(dist, 0, i);
            e.eye = new Vec3(dist, 1.62, i);
            e.mainHandClass = weapon;
            e.facingDot = 1;
            e.armor = 20;
            e.toughness = 8;
            s.targets.add(e);
        }
        return s;
    }

    private static Snapshot fed(double hp, double absorption, int apples, double share, int enemies) {
        Snapshot s = scene((float) hp, enemies, "sword", 2.5);
        s.self.protEpf = 16;
        s.self.absorption = (float) absorption;
        s.foeEhp = 20;
        for (var e : s.targets) e.share = share;
        s.inv.slots.put(ItemIds.HEAL, 0);
        s.inv.hotbarItems[0] = ItemIds.GOLDEN_APPLE;
        s.inv.counts.put(ItemIds.GOLDEN_APPLE, apples);
        NeedValue.fill(s);
        return s;
    }

    private static double startsEating(int enemies) {
        for (double hp = 20; hp > 0; hp -= .5) {
            var s = fed(hp, 0, 64, .5, enemies);
            if (Math.max(v(s, Need.HEAL), v(s, Need.AVOID)) > v(s, Need.FIGHT)) return hp;
        }
        return 0;
    }

    /** 苹果带得再多，也不是现在吃就多赚一口：补不满就接着打，补得满了、再换一下又可能来不及，就吃；挨得越快不会吃得越晚 */
    @Test
    void applesInTheBagAreNotAProfitForEatingThemNow() {
        double duel = startsEating(1), crowd = startsEating(3);
        assertTrue(duel > 0 && crowd >= duel && crowd < 18, "three on one starts eating at " + crowd + ", one on one at " + duel);
        for (int apples : new int[]{2, 8, 64}) {
            var scratched = fed(18, 0, apples, .5, 1);
            assertTrue(v(scratched, Need.FIGHT) > Math.max(v(scratched, Need.HEAL), v(scratched, Need.AVOID)), apples + " apples: " + java.util.Arrays.toString(scratched.needValue));
        }
    }

    /** 他只剩一两刀的血、我身上还有很多苹果：冷却走完一刀，值不值得打不能突然翻一大截 */
    @Test
    void theValueOfFightingMovesSmoothlyAcrossTheKillingBlow() {
        double last = Double.NaN, first = Double.NaN;
        for (double foe = 1; foe < 12; foe += .1) {
            Snapshot s = scene(12, 1, "sword", 2.5);
            s.inv.slots.put(ItemIds.HEAL, 0);
            s.inv.counts.put(ItemIds.GOLDEN_APPLE, 16);
            s.foeEhp = foe;
            NeedValue.fill(s);
            if (!Double.isNaN(last)) assertTrue(Math.abs(last - v(s, Need.FIGHT)) < 1, "foe " + foe + ": " + last + " -> " + v(s, Need.FIGHT));
            last = v(s, Need.FIGHT);
            if (Double.isNaN(first)) first = last;
        }
        assertTrue(first > last + 10, "one blow left " + first + ", a dozen points left " + last);
    }

    /** 只自卫往回走、背后有人追：赶路本身就在拉开，满血残血都不为躲开他停下命令；有东西吃又掉了一半血才停 */
    @Test
    void marchingAwayFromTheEnemyIsAlreadyGettingAway() {
        for (double hp : new double[]{20, 10, 4}) assertEquals(Need.COMMAND, marching(hp, -30, 0), "hp " + hp);
        assertEquals(Need.COMMAND, marching(20, -30, 8));
        assertEquals(Need.HEAL, marching(10, -30, 8));
        assertEquals(Need.AVOID, marching(4, 30, 0), "he stands between me and the order");
    }

    private static Need marching(double hp, double anchor, int apples) {
        Snapshot s = scene((float) hp, 1, "sword", 2.5);
        s.self.protEpf = 16;
        s.target().share = .4;
        s.commandMove = true;
        s.command = new CommandParams(CommandMode.REGROUP, new Vec3(anchor, 0, 0), 4, "free", false, false);
        s.targetFacts = new TargetFacts(1, null, true, true, "defendOnly");
        if (apples > 0) {
            s.inv.slots.put(ItemIds.HEAL, 0);
            s.inv.counts.put(ItemIds.GOLDEN_APPLE, apples);
        }
        NeedValue.fill(s);
        return new NeedLayer().update(s, new SituationTags.Context(12, 6, 4, 200), null, 0);
    }

    /** 刀刀踩着冷却的人跑多快都一样；一半时间在追人的，跑快多打、跑慢少打 */
    @Test
    void runningSpeedOnlyChangesTheTimeSpentChasing() {
        Snapshot s = scene(20, 1, "sword", 2);
        assertEquals(AttackUtility.meleeRate(s), AttackUtility.meleeRate(s, .4), 1e-9);
        s.meleePace = 1 / 25f;
        assertEquals(1 / (12.5 + 12.5 / 1.4), AttackUtility.meleeRate(s, .4), 1e-6);
        assertTrue(AttackUtility.meleeRate(s, -.9) < s.meleePace);
    }

    /** 上天和留在地上打比：砸得越疼、越有把握越值；离地前挨得越久越不值 */
    @Test
    void goingUpIsPricedAgainstTheSameTimeOnTheGround() {
        Snapshot s = scene(20, 1, "sword", 2);
        s.foeEhp = 40;
        s.inv.bestMeleeDmg = 16;
        double plain = NeedValue.aloft(s, .6, 20, 8, 30);
        assertTrue(plain > 0);
        assertTrue(NeedValue.aloft(s, .05, 20, 8, 30) < 0, "多半砸空，不如接着打");
        assertTrue(NeedValue.aloft(s, .6, 6, 8, 30) < 0, "砸得不比剑疼");
        assertTrue(NeedValue.aloft(s, .6, 20, 28, 30) < plain);
        assertTrue(NeedValue.aloft(s, .6, 20, 8, 70) < plain, "耗时更久");
        assertTrue(NeedValue.aloft(s, .6, 45, 8, 30) - NeedValue.aloft(s, .6, 25, 8, 30) > 20 * .6, "砸得死再多算一条命");
        s.targets.getFirst().dist = 20;
        s.targets.getFirst().pos = new Vec3(20, 0, 0);
        s.targets.getFirst().inReach = false;
        assertTrue(NeedValue.aloft(s, .05, 20, 8, 30) > 0, "地上够不着他，没把握也值");
    }

    /** 他的锤 5 tick 后砸到：8 tick 才离地的那趟飞不成，3 tick 就离地的照飞 */
    @Test
    void aSmashThatLandsBeforeTakeOffEndsTheLift() {
        Snapshot s = scene(20, 1, "sword", 2);
        s.foeEhp = 40;
        s.inv.bestMeleeDmg = 16;
        double slow = NeedValue.aloft(s, .6, 20, 8, 30);
        s.smashDue = s.tick + 5;
        s.smashDamage = 6;
        assertTrue(slow > 0 && NeedValue.aloft(s, .6, 20, 8, 30) < 0);
        assertTrue(NeedValue.aloft(s, .6, 20, 3, 30) > slow, "躲开了那一锤，更值");
    }

    /** 头顶有个锤手正往下掉：还没判定他冲我来，这时起飞也多半被他砸断；他离得远、来不及或还在滑翔就不打这么多折 */
    @Test
    void aMaceFallingFromAboveMakesTheLiftUnlikely() {
        Snapshot s = scene(20, 1, "sword", 2);
        s.foeEhp = 40;
        s.inv.bestMeleeDmg = 16;
        s.self.onGround = true;
        double free = NeedValue.aloft(s, .8, 25, 8, 40);
        var v = new Snapshot.ThreatView();
        v.visible = true;
        v.mainHandClass = "mace";
        v.vel = new Vec3(0, -1, 0);
        s.threats.add(v);
        v.pos = s.self.pos.add(new Vec3(0, 8, 0));
        double over = NeedValue.aloft(s, .8, 25, 8, 40);
        assertTrue(over < free / 2, free + " -> " + over);
        v.pos = s.self.pos.add(new Vec3(25, 8, 0));
        assertTrue(NeedValue.aloft(s, .8, 25, 8, 40) > .9 * free, "25 格外往下掉，够不着我");
        v.pos = s.self.pos.add(new Vec3(0, 60, 0));
        assertEquals(free, NeedValue.aloft(s, .8, 25, 8, 40), 1e-9, "60 格高，我早走了");
        v.pos = s.self.pos.add(new Vec3(0, 8, 0));
        v.vel = new Vec3(0, -.4, 0);
        v.gliding = true;
        double glider = NeedValue.aloft(s, .8, 25, 8, 40);
        assertTrue(glider > over && glider < free);
    }

    @Test
    void movementOnlyEarnsTimeWhenItChangesContact() {
        Snapshot s = scene(18, 1, "sword", 5);
        double hold = NeedValue.travel(s, s.self.pos, 0, null);
        assertEquals(hold, NeedValue.travel(s, s.self.pos, 8, null), 1e-9);
        assertTrue(NeedValue.travel(s, new Vec3(-6, 0, 0), 8, null) > hold);
        assertEquals(0, NeedValue.separation(s, 4, 20, 40), 1e-9);
        assertEquals(gap(s, 0, null, Need.AVOID), gap(s, 0, null));

        var foe = scene(18, 1, "sword", 2);
        foe.self.protEpf = 16;
        var t = foe.target();
        var change = new Snapshot.Armor(-8, -2, -4);
        double armored = NeedValue.during(foe, Exposure.LOOKAHEAD);
        foe.self.gliding = true;
        foe.self.onGround = false;
        foe.self.eye = new Vec3(0, .4, 0);
        var away = new Vec3(-2, 0, 0);
        assertTrue(Exposure.hurt(foe, t, away, 0, Exposure.LOOKAHEAD, change) < armored);
        assertTrue(Exposure.hurt(foe, t, Vec3.ZERO, 0, Exposure.LOOKAHEAD, change) > armored);
        t.gliding = true;
        t.estVel = away;
        t.eye = t.pos.add(new Vec3(0, .4, 0));
        assertTrue(Exposure.hurt(foe, t, away, 0, Exposure.LOOKAHEAD, change) > armored);
        t.gliding = false;
        t.pos = new Vec3(0, -4, 0);
        t.eye = t.pos.add(new Vec3(0, 1.62, 0));
        t.estVel = new Vec3(0, -.8, 0);
        assertTrue(Exposure.hurt(foe, t, t.estVel, 0, Exposure.LOOKAHEAD, change) > 0);
    }

    private static double v(Snapshot s, Need n) {
        return s.needValue[n.ordinal()];
    }

    @Test
    void fullHealthOneOnOneFightsAndOutnumberedLowHealthDoesNot() {
        Snapshot duel = scene(20, 1, "sword", 2.5);
        NeedValue.fill(duel);
        assertTrue(v(duel, Need.FIGHT) > v(duel, Need.AVOID), "duel fight=" + v(duel, Need.FIGHT) + " avoid=" + v(duel, Need.AVOID));
        // 没东西吃时跑开还是这点血（P-110：残血没食物照打）；有东西吃才先撤
        Snapshot mob = scene(4, 3, "axe", 2.5);
        mob.inv.slots.put(ItemIds.HEAL, 0);
        mob.inv.counts.put(ItemIds.GOLDEN_APPLE, 8);
        NeedValue.fill(mob);
        assertTrue(v(mob, Need.AVOID) > v(mob, Need.FIGHT), "mob fight=" + v(mob, Need.FIGHT) + " avoid=" + v(mob, Need.AVOID));
    }

    /** 拉开再回血只算身上真有的：只有治疗药没有金苹果时不把不存在的附魔金苹果算成收益，拉开再喷不比原地喷多出药以外的回血 */
    @Test
    void gapThenHealCountsOnlyWhatIsCarried() {
        Snapshot s = scene(6, 1, "sword", 2.5);
        s.inv.slots.put(Snapshot.BuffView.HEALING, 3);
        assertEquals(0, HealingFood.windowGain(s, NeedValue.H), 1e-12);
        double gap = gap(s, 6, ItemIds.COBWEB), splash = NeedValue.splashHeal(s);
        assertTrue(gap <= splash, "gap=" + gap + " splash=" + splash);
        Snapshot bare = scene(6, 1, "sword", 2.5);
        assertEquals(gap(bare, 6, ItemIds.COBWEB, Need.AVOID), gap(bare, 6, ItemIds.COBWEB), 1e-9, "nothing to heal with: only the gap's cost");
        Snapshot apple = scene(6, 1, "sword", 2.5);
        apple.inv.slots.put(ItemIds.HEAL, 0);
        apple.inv.counts.put(ItemIds.GOLDEN_APPLE, 8);
        apple.need = Need.HEAL;
        assertTrue(gap(apple, 6, ItemIds.COBWEB) >= gap(bare, 6, ItemIds.COBWEB), "an apple nobody has to eat costs nothing");
        for (int dist : new int[]{9, 13}) {
            Snapshot separated = scene(6, 1, "sword", dist);
            separated.need = Need.HEAL;
            double empty = gap(separated, 2, ItemIds.COBWEB);
            separated.inv.slots.put(ItemIds.HEAL, 0);
            separated.inv.counts.put(ItemIds.GOLDEN_APPLE, 8);
            double carrying = gap(separated, 2, ItemIds.COBWEB);
            if (dist == 9) {
                assertTrue(NeedValue.arrival(separated.target()) < 2 + HealingFood.remaining(separated));
                assertEquals(empty, carrying, 1e-9, "decline a bite that does not pay for its exposure");
            } else {
                assertTrue(NeedValue.arrival(separated.target()) > 2 + HealingFood.remaining(separated));
                assertTrue(carrying > empty, "a carried apple adds value if it can be eaten before contact");
            }
        }
    }

    /** 飞行只占方向：同一条路，手在路上就空出来的，这一口不用等飞到才吃 */
    @Test
    void handsFreeOnTheWayStartTheBiteBeforeArriving() {
        Snapshot s = scene(8, 1, "sword", 12);
        s.inv.slots.put(ItemIds.HEAL, 0);
        s.inv.counts.put(ItemIds.GOLDEN_APPLE, 8);
        double[] value = new double[2];
        for (int i = 0; i < 2; i++) {
            var motion = new Displacement.Motion(new Vec3(-1, 0, 0), 0, Snapshot.Armor.ZERO, 0, 0, 1, i == 0 ? 2 : Double.POSITIVE_INFINITY);
            value[i] = new Displacement(30, 30, null, null, motion).value(context(s), Need.HEAL);
        }
        assertTrue(value[0] > value[1], "free at tick 2: " + value[0] + ", only on arrival: " + value[1]);
    }

    @Test
    void healIsValuedOnlyWithAnAppleAndBeatsFightingWhenNearDeathAndUnpressed() {
        Snapshot none = scene(5, 1, "sword", 12);
        NeedValue.fill(none);
        assertTrue(Double.isNaN(v(none, Need.HEAL)));
        Snapshot apple = scene(5, 1, "sword", 12);
        apple.inv.slots.put(ItemIds.HEAL, 0);
        apple.inv.counts.put(ItemIds.GOLDEN_APPLE, 8);
        NeedValue.fill(apple);
        assertTrue(v(apple, Need.HEAL) > v(apple, Need.FIGHT), "heal=" + v(apple, Need.HEAL) + " fight=" + v(apple, Need.FIGHT));
    }

    @Test void splashCanSaveALifeEvenWhenItAlsoHealsTheEnemy() {
        Snapshot s = scene(3, 1, "sword", 2.5);
        s.inv.slots.put(Snapshot.BuffView.HEALING, 3);
        s.inv.counts.put(Snapshot.BuffView.HEALING, 3);
        s.self.attackProgress = 1;
        double full = NeedValue.splashHeal(s);
        s.foeEhp = 12;
        assertEquals(full - 4, NeedValue.splashHeal(s), 1e-9);
        NeedValue.fill(s);
        assertTrue(v(s, Need.HEAL) > Math.max(v(s, Need.FIGHT), v(s, Need.AVOID)),
                java.util.Arrays.toString(s.needValue));
        var other = scene(3, 1, "sword", 2).target();
        other.id++;
        other.visible = false;
        other.remembered = true;
        s.mace.others.add(other);
        double alone = NeedValue.splashHeal(s), gap = gap(s, 0, null);
        other.foeEhp = 18;
        assertEquals(alone - 2, NeedValue.splashHeal(s), 1e-9);
        assertEquals(gap, gap(s, 0, null), 1e-9);
    }

    @Test
    void farOrUnseenEnemiesThreatenLess() {
        Snapshot near = scene(20, 1, "axe", 2.5), far = scene(20, 1, "axe", 14), hidden = scene(20, 1, "axe", 2.5);
        hidden.targets.get(0).visible = false;
        assertTrue(NeedValue.incoming(near) > NeedValue.incoming(far));
        assertEquals(0, NeedValue.incoming(hidden));
    }

    /** 跑开又没东西可吃、局面没变：剩多少血都不值得跑 */
    @Test
    void backingOffThatChangesNothingNeverBeatsFighting() {
        for (double foe : new double[]{4, 12, 20}) for (float hp = 20; hp > 0; hp--) {
            Snapshot s = scene(hp, 1, "sword", 2.5);
            s.self.protEpf = 16;
            s.target().share = .5;
            s.foeEhp = foe;
            NeedValue.fill(s);
            assertTrue(!(v(s, Need.AVOID) > v(s, Need.FIGHT)), "hp " + hp + ", foe " + foe + ": " + java.util.Arrays.toString(s.needValue));
        }
    }

    /** 一对一：打不会比站着不打还差；满血时他会跟上来，跑开只是推后，多近多远都不跑，除非他两三下就能带走我 */
    @Test
    void fightingIsNeverWorseThanStandingThere() {
        for (double blow : new double[]{2.1, 3.4, 5}) for (double hp : new double[]{20, 17, 14}) for (double dist : new double[]{2.5, 6, 9, 12}) {
            Snapshot s = fed(hp, 0, 64, 1, 1);
            s.target().feltHit = blow;
            s.target().dist = dist;
            s.target().reachDist = dist - .3;
            s.target().inReach = dist <= 3;
            s.target().pos = new Vec3(dist, 0, 0);
            s.target().eye = new Vec3(dist, 1.62, 0);
            NeedValue.fill(s);
            String at = "blow " + blow + ", hp " + hp + ", " + dist + " blocks: " + java.util.Arrays.toString(s.needValue);
            assertTrue(v(s, Need.FIGHT) >= v(s, Need.SUPPLY), at);
            if (hp == 20 && blow < 5) assertTrue(v(s, Need.FIGHT) + 1 > v(s, Need.AVOID), at);
        }
    }

    /** 再挨一下也来得及吃完就接着打，来不及就现在吃：他一下越重，开吃得越早 */
    @Test
    void theHarderHeHitsTheEarlierTheMeal() {
        double[] line = new double[2];
        for (int i = 0; i < 2; i++) for (double hp = 20; hp > 0 && line[i] == 0; hp -= .5) {
            Snapshot s = scene((float) hp, 1, i == 0 ? "sword" : "mace", 2.5);
            s.self.protEpf = 16;
            s.target().share = .5;
            s.inv.slots.put(ItemIds.HEAL, 0);
            s.inv.hotbarItems[0] = ItemIds.GOLDEN_APPLE;
            s.inv.counts.put(ItemIds.GOLDEN_APPLE, 5);
            s.target().feltHit = i == 0 ? 1.5 : 5;
            NeedValue.fill(s);
            if (v(s, Need.HEAL) > v(s, Need.FIGHT) + 1) line[i] = hp;
        }
        assertTrue(line[1] > line[0], "a meal is a life point ahead from " + line[0] + " under light blows, " + line[1] + " under heavy ones");
    }

    /** 打谁：两个一样的不换；从背后砍我的、够得着的、快倒的，都值得转过去 */
    @Test
    void theFoeWorthFightingHurtsMeOrIsInReachOrAlmostDown() {
        Snapshot s = scene(20, 2, "sword", 2.5);
        s.self.yaw = -90;
        s.lift.flightTurnTicks = degrees -> degrees / 30;
        var front = s.targets.get(0);
        var behind = s.targets.get(1);
        front.pos = new Vec3(2.5, 0, 0);
        behind.pos = new Vec3(-2.5, 0, 0);
        front.share = behind.share = 0.5;
        assertEquals(0, pick(s, front, behind));
        assertEquals(0, pick(s, behind, front));
        front.share = 0.1;
        behind.share = 1;
        assertEquals(1, pick(s, front, behind), "he lands every swing on my back");
        front.foeEhp = 4;
        assertEquals(0, pick(s, front, behind), "one more hit puts the front one down");
        front.foeEhp = 20;
        front.share = behind.share = 0.5;
        front.pos = new Vec3(14, 0, 0);
        front.dist = 14;
        assertEquals(1, pick(s, front, behind), "the front one ran");
    }

    @Test
    void onlyBreakMeleeTiesBetweenEligibleFoes() {
        Snapshot s = scene(20, 2, "sword", 2.5);
        s.self.yaw = -90;
        s.lift.flightTurnTicks = degrees -> degrees / 30;
        var a = s.targets.getFirst();
        var b = s.targets.getLast();
        a.share = b.share = 0.5;
        var busy = new FoeChoice.Foe(a, a.dist, 2);
        var free = new FoeChoice.Foe(b, b.dist, 0);
        assertEquals(1, FoeChoice.pick(s, java.util.List.of(busy, free)));
        assertEquals(0, FoeChoice.pick(s, java.util.List.of(busy)));
        assertEquals(0, FoeChoice.pick(s, java.util.List.of(busy, new FoeChoice.Foe(b, b.dist, 2))));
        assertEquals(0, FoeChoice.pick(s, java.util.List.of(new FoeChoice.Foe(a, a.dist), free)));
        assertEquals(0, FoeChoice.pick(s, java.util.List.of(busy, new FoeChoice.Foe(b, b.dist))));
        a.foeEhp = 4;
        assertEquals(0, FoeChoice.pick(s, java.util.List.of(busy, free)));
        assertEquals(1, FoeChoice.pick(s, java.util.List.of(free, busy)));
    }

    private static int pick(Snapshot s, Snapshot.EnemyView fighting, Snapshot.EnemyView other) {
        return FoeChoice.pick(s, java.util.List.of(new FoeChoice.Foe(fighting, fighting.dist), new FoeChoice.Foe(other, other.dist)));
    }

    /** 同样 18 血、同样带着苹果：没人够得到我先吃一口，贴着打、打得过就接着打 */
    @Test
    void theSameHealthEatsAtAGapAndFightsInReach() {
        Snapshot apart = scene(18, 1, "sword", 20), clinch = scene(18, 1, "sword", 2.5);
        for (Snapshot s : new Snapshot[]{apart, clinch}) {
            s.self.protEpf = 16;
            s.inv.slots.put(ItemIds.HEAL, 0);
            s.inv.counts.put(ItemIds.GOLDEN_APPLE, 8);
            NeedValue.fill(s);
        }
        assertTrue(v(apart, Need.HEAL) > Math.max(v(apart, Need.FIGHT), v(apart, Need.SUPPLY)), java.util.Arrays.toString(apart.needValue));
        assertTrue(v(clinch, Need.FIGHT) > Math.max(v(clinch, Need.HEAL), v(clinch, Need.AVOID)), java.util.Arrays.toString(clinch.needValue));
    }

    /** 作者 12-23「pot pvp / 剑斗时低血量怯战」：双方都残血时接着打不再算必输；手里有治疗药时原地扔胜过拉开 */
    @Test
    void lowHealthAgainstAWoundedFoeIsNotALostFight() {
        Snapshot fresh = scene(6, 1, "sword", 2.5), hurt = scene(6, 1, "sword", 2.5), pots = scene(6, 1, "sword", 2.5);
        hurt.foeEhp = 5;
        pots.inv.slots.put(Snapshot.BuffView.HEALING, 3);
        pots.inv.counts.put(Snapshot.BuffView.HEALING, 3);
        for (Snapshot s : new Snapshot[]{fresh, hurt, pots}) NeedValue.fill(s);
        assertTrue(v(hurt, Need.FIGHT) > v(fresh, Need.FIGHT), "hurt=" + v(hurt, Need.FIGHT) + " fresh=" + v(fresh, Need.FIGHT));
        assertTrue(v(pots, Need.HEAL) > v(pots, Need.AVOID), "heal=" + v(pots, Need.HEAL) + " avoid=" + v(pots, Need.AVOID));
    }

    /** UTIL1211 3g：有回血物时，两人贴身拿斧头砍我 → 先拉开再吃（避险）胜过站着吃；对手在 12 格外 → 站着吃胜过拉开 */
    @Test
    void pressedBacksOffToEatUnpressedEatsInPlace() {
        Snapshot pressed = scene(8, 2, "axe", 2.5), calm = scene(8, 1, "sword", 12);
        for (Snapshot s : new Snapshot[]{pressed, calm}) {
            s.inv.slots.put(ItemIds.HEAL, 0);
            s.inv.counts.put(ItemIds.GOLDEN_APPLE, 8);
            NeedValue.fill(s);
        }
        assertTrue(v(pressed, Need.AVOID) > v(pressed, Need.HEAL), "pressed avoid=" + v(pressed, Need.AVOID) + " heal=" + v(pressed, Need.HEAL));
        assertTrue(v(calm, Need.HEAL) > v(calm, Need.AVOID), "calm heal=" + v(calm, Need.HEAL) + " avoid=" + v(calm, Need.AVOID));
    }

    /** 同一时刻的同一口吃的，不管现在在打、在回血还是在避险，值一样多；重锤要砸下来时哪边都是先躲 */
    @Test
    void theSameBiteIsWorthTheSameWhateverTheCurrentNeed() {
        Snapshot fighting = scene(12, 1, "sword", 12), healing = scene(12, 1, "sword", 12);
        for (Snapshot s : new Snapshot[]{fighting, healing}) {
            s.self.absorption = 4;
            s.inv.slots.put(ItemIds.HEAL, 0);
            s.inv.counts.put(ItemIds.GOLDEN_APPLE, 8);
        }
        fighting.need = Need.FIGHT;
        healing.need = Need.HEAL;
        NeedValue.fill(fighting);
        NeedValue.fill(healing);
        for (Need n : new Need[]{Need.FIGHT, Need.HEAL, Need.AVOID}) assertEquals(v(fighting, n), v(healing, n), 1e-9, n + " must not depend on the current need");
        assertEquals(HealingFood.mealValue(fighting, NeedValue.H), HealingFood.mealValue(healing, NeedValue.H), 1e-9);
        // 锤子落下前吃不完、或者吃了也挨不起，就先躲
        for (int due : new int[]{10, 30}) {
            healing.smashDue = healing.tick + due;
            healing.smashDamage = healing.smashGlideDamage = due == 10 ? 6 : 14;
            NeedValue.fill(healing);
            assertTrue(v(healing, Need.AVOID) > v(healing, Need.HEAL), "a smash in " + due + " ticks: avoid=" + v(healing, Need.AVOID) + " heal=" + v(healing, Need.HEAL));
        }
    }

    @Test void regenerationOverlapsOnlyAfterTheRemainingBite() {
        Snapshot s = scene(10, 1, "sword", 12);
        s.inv.slots.put(ItemIds.HEAL, 0);
        s.self.absorption = 4;
        s.buff.regenTicks = 25;
        s.buff.regenRate = 0.04;
        assertEquals(0.32, HealingFood.windowGain(s, NeedValue.H), 1e-9);
        s.self.activeConsumable = true;
        s.self.useLeft = 5;
        assertEquals(0.60, HealingFood.windowGain(s, NeedValue.H), 1e-9);
        assertEquals(3.2, HealingFood.healGain(s), 1e-9);
        assertTrue(NeedValue.finishHeal(s, false));
    }

    @Test
    void durabilityWearRewardsPressuringArmoredOrBlockingTargets() {
        var naked = new Snapshot.EnemyView();
        assertEquals(0.0, NeedValue.durabilityWear(naked, 20.0), 1e-9);
        var armored = new Snapshot.EnemyView();
        armored.armor = 20;
        double armorWear = NeedValue.durabilityWear(armored, 20.0);
        assertTrue(armorWear > 0, "满甲受击应计入护甲耐久磨损收益");
        armored.blocking = true;
        assertTrue(NeedValue.durabilityWear(armored, 20.0) > armorWear, "举盾时应额外计入盾牌耐久磨损收益");
    }

    @Test
    void finishWorthCommitsWhenAlmostDoneAndAbortsUnderHeavyThreat() {
        Snapshot pressed = scene(10, 2, "axe", 2.0);
        assertTrue(NeedValue.finishWorth(pressed, 3, 8.0), "只剩 3 tick 时咬牙做完");
        assertFalse(NeedValue.finishWorth(pressed, 25, 8.0), "还剩 25 tick 且贴脸高压时应立刻放弃");
    }

    @Test void attackProgressIsNotASwingInterval() {
        var e = scene(20, 1, "axe", 2).target();
        for (float progress : new float[]{0, 0.5f, 1}) {
            e.estCooldown = progress;
            assertEquals(NeedValue.H / 20, NeedValue.hits(e), 1e-6);
        }
        e.mainHandClass = "mace";
        assertEquals(NeedValue.H * 0.6 / 20, NeedValue.hits(e), 1e-6);
        e.swingInterval = 17;
        assertEquals(NeedValue.H / 17, NeedValue.hits(e), 1e-6);
    }

    @Test void distantBowThreatPersistsWhileFleeing() {
        var bow = scene(20, 1, "bow", 40);
        var crossbow = scene(20, 1, "crossbow", 40);
        assertTrue(NeedValue.incoming(bow) > 0);
        assertTrue(NeedValue.incoming(crossbow) > 0);
        double left = NeedValue.fleeing(bow) / NeedValue.incoming(bow);
        assertTrue(left > .8 && left < 1, "running only costs him some accuracy: " + left);
    }

    @Test void visibleEnemiesUnifyFlanksByIdWithoutUsingMemoryAsSight() {
        Snapshot s = scene(20, 2, "mace", 2.5);
        var first = s.target();
        var flank = s.targets.removeLast();
        double alone = NeedValue.incoming(s);
        double burst = io.github.noncontextual.playerecho.brain.core.BurstThreat.level(s);
        var duplicate = scene(20, 1, "axe", 2).target();
        s.targets.add(duplicate);
        s.mace.others.add(duplicate);
        s.mace.others.add(flank);
        s.mace.others.add(flank);
        assertEquals(java.util.List.of(first, flank), s.visibleEnemies());
        assertEquals(2 * alone, NeedValue.incoming(s), 1e-9);
        assertTrue(io.github.noncontextual.playerecho.brain.core.BurstThreat.level(s) > burst);
        flank.visible = false;
        flank.remembered = true;
        assertEquals(java.util.List.of(first), s.visibleEnemies());
        flank.mainHandClass = null;
        flank.lastMainClass = "mace";
        assertEquals(java.util.List.of(first, flank), s.locatedEnemies());
        assertEquals(2 * alone, NeedValue.incoming(s), 1e-9, "HUM1223: a remembered enemy still threatens");
        s.targets.clear();
        assertEquals(java.util.List.of(duplicate), s.visibleEnemies());
    }
}
