package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** UTIL1211 第 3 步：战斗三需要的期望血量差 */
class NeedValueTest {
    private static Snapshot scene(float hp, int enemies, String weapon, double dist) {
        Snapshot s = new Snapshot();
        s.self.pos = Vec3.ZERO;
        s.self.eye = new Vec3(0, 1.62, 0);
        s.self.onGround = true;
        s.self.hp = hp;
        s.self.maxHp = 20;
        s.self.armor = 20;
        s.self.toughness = 8;
        s.inv.bestMeleeDmg = 8f;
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

    private static double v(Snapshot s, Need n) {
        return s.needValue[n.ordinal()];
    }

    @Test
    void fullHealthOneOnOneFightsAndOutnumberedLowHealthDoesNot() {
        Snapshot duel = scene(20, 1, "sword", 2.5);
        NeedValue.fill(duel);
        assertTrue(v(duel, Need.FIGHT) > v(duel, Need.AVOID), "duel fight=" + v(duel, Need.FIGHT) + " avoid=" + v(duel, Need.AVOID));
        Snapshot mob = scene(4, 3, "axe", 2.5);
        NeedValue.fill(mob);
        assertTrue(v(mob, Need.AVOID) > v(mob, Need.FIGHT), "mob fight=" + v(mob, Need.FIGHT) + " avoid=" + v(mob, Need.AVOID));
    }

    /** 拉开再回血只算身上真有的：只有治疗药没有金苹果时不把不存在的附魔金苹果算成收益，拉开再喷不比原地喷多出药以外的回血 */
    @Test
    void gapThenHealCountsOnlyWhatIsCarried() {
        Snapshot s = scene(6, 1, "sword", 2.5);
        s.inv.slots.put(Snapshot.BuffView.HEALING, 3);
        assertEquals(0, io.github.noncontextual.playerecho.brain.core.HealingFood.windowGain(s, NeedValue.H), 1e-12);
        double gap = NeedValue.gapThenEat(s, 6, ItemIds.COBWEB), splash = NeedValue.splashHeal(s);
        assertTrue(gap <= splash, "gap=" + gap + " splash=" + splash);
        Snapshot bare = scene(6, 1, "sword", 2.5);
        assertEquals(NeedValue.escape(bare, 6, ItemIds.COBWEB), NeedValue.gapThenEat(bare, 6, ItemIds.COBWEB), 1e-9, "nothing to heal with: only the gap's cost");
        Snapshot apple = scene(6, 1, "sword", 2.5);
        apple.inv.slots.put(ItemIds.HEAL, 0);
        apple.inv.counts.put(ItemIds.GOLDEN_APPLE, 8);
        assertTrue(NeedValue.gapThenEat(apple, 6, ItemIds.COBWEB) > NeedValue.gapThenEat(bare, 6, ItemIds.COBWEB), "an apple on hand adds its gain");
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

    @Test
    void farOrUnseenEnemiesThreatenLess() {
        Snapshot near = scene(20, 1, "axe", 2.5), far = scene(20, 1, "axe", 14), hidden = scene(20, 1, "axe", 2.5);
        hidden.targets.get(0).visible = false;
        assertTrue(NeedValue.incoming(near) > NeedValue.incoming(far));
        assertEquals(0, NeedValue.incoming(hidden));
    }

    /** UTIL1211 3e：一直打下去先倒的概率按双方各自还撑多久；势均力敌 0.5，血少一半时更可能先倒；没人打我不会输；打不动对手必输 */
    @Test
    void loseComparesTimeToFall() {
        assertEquals(0.5, NeedValue.lose(20, 10, 10, 20), 1e-9);
        assertEquals(2.0 / 3, NeedValue.lose(10, 10, 10, 20), 1e-9);
        assertTrue(NeedValue.lose(20, 10, 20, 20) < 0.5, "hitting twice as hard");
        assertEquals(0, NeedValue.lose(5, 0, 10, 20));
        assertEquals(1, NeedValue.lose(20, 10, 0, 20));
    }

    /** 作者 12-23「pot pvp / 剑斗时低血量怯战」：双方都残血时接着打不再算必输；手里有治疗药时原地扔胜过拉开 */
    @Test
    void lowHealthAgainstAWoundedFoeIsNotALostFight() {
        Snapshot fresh = scene(6, 1, "sword", 2.5), hurt = scene(6, 1, "sword", 2.5), pots = scene(6, 1, "sword", 2.5);
        hurt.foeEhp = 5;
        pots.inv.slots.put(Snapshot.BuffView.HEALING, 3);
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

    /** HEALHYST1212：同一时刻（刚吃完一口、吸收满、12 血），已经在回血的接着回，还在打的不为这点血停下 */
    @Test
    void healingKeepsHealingWhileFightingDoesNotStartAtTheSameHealth() {
        Snapshot fighting = scene(12, 1, "sword", 5), healing = scene(12, 1, "sword", 5);
        for (Snapshot s : new Snapshot[]{fighting, healing}) {
            s.self.absorption = 4;
            s.inv.slots.put(ItemIds.HEAL, 0);
            s.inv.counts.put(ItemIds.GOLDEN_APPLE, 8);
        }
        fighting.need = Need.FIGHT;
        healing.need = Need.HEAL;
        NeedValue.fill(fighting);
        NeedValue.fill(healing);
        String msg = "fighting fight=" + v(fighting, Need.FIGHT) + " heal=" + v(fighting, Need.HEAL) + " | healing fight=" + v(healing, Need.FIGHT) + " heal=" + v(healing, Need.HEAL);
        System.out.println("[healhyst] " + msg);
        assertTrue(v(fighting, Need.FIGHT) > v(fighting, Need.HEAL), msg);
        assertTrue(v(healing, Need.HEAL) > v(healing, Need.FIGHT), msg);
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
        assertEquals(NeedValue.incoming(crossbow), NeedValue.incoming(bow));
        assertEquals(NeedValue.incoming(bow) * NeedValue.LEAK, NeedValue.fleeing(bow), 1e-6);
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
