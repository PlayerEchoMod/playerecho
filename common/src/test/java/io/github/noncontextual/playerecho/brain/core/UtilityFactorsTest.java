package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 共享效用因子（BurstThreat、ItemValue）与统一食物效用（HealingFood）数学不变量与经典局面验收 */
class UtilityFactorsTest {
    private static Snapshot baseSnap() {
        Snapshot s = new Snapshot();
        s.self.pos = Vec3.ZERO;
        s.self.hp = 20f;
        s.self.maxHp = 20f;
        s.self.absorption = 0f;
        s.self.food = 20;
        s.self.resistance = -1;
        return s;
    }

    @Test
    void burstThreatRespondsToPopLowHpMaceAndExplosives() {
        Snapshot s = baseSnap();
        assertEquals(0.0, BurstThreat.level(s), 1e-9);

        s.self.hp = 5f;
        double lowHp = BurstThreat.level(s);
        assertTrue(lowHp > 0.65, "hp <= 6 should raise burst threat: " + lowHp);

        Snapshot maceSnap = baseSnap();
        Snapshot.EnemyView mace = new Snapshot.EnemyView();
        mace.visible = true;
        mace.mainHandClass = "mace";
        mace.dist = 8.0;
        maceSnap.targets.add(mace);
        double maceBurst = BurstThreat.level(maceSnap);
        assertTrue(maceBurst > 0.65, "visible mace enemy should raise burst threat: " + maceBurst);

        Snapshot.BlastView.Explosive cart = new Snapshot.BlastView.Explosive();
        cart.pos = new Vec3(4, 0, 0);
        maceSnap.blast.list.add(cart);
        assertTrue(BurstThreat.level(maceSnap) > maceBurst, "mace + explosive must compound higher");

        Snapshot popped = baseSnap();
        popped.self.justPopped = true;
        assertEquals(1.0, BurstThreat.level(popped), 1e-9);
    }

    @Test
    void itemValueIsMonotonicAndOrdersCriticalItemsAboveJunk() {
        assertTrue(ItemValue.marginal("totem", 0) > ItemValue.marginal("pearl", 0));
        assertTrue(ItemValue.marginal("enchanted_apple", 0) > ItemValue.marginal("golden_apple", 0));
        assertTrue(ItemValue.marginal("blocks", 0) > ItemValue.marginal("other", 0));
        assertTrue(ItemValue.marginal("pearl", 0) > ItemValue.marginal("pearl", 16));
        assertTrue(ItemValue.consumeCost("enchanted_apple", 1) > ItemValue.consumeCost("enchanted_apple", 16));
        assertEquals(ItemValue.pickupGain("pearl", 4, 4), ItemValue.dropLoss("pearl", 8, 4), 1e-9);
    }

    /** HEALONE1212：只带附魔金苹果时 #heal 和它在同一格，按附魔的回血与吸收算，不按普通的 */
    @Test
    void onlyEnchantedAppleIsPricedAsEnchanted() {
        Snapshot s = baseSnap();
        s.self.hp = 10f;
        s.inv.counts.put(ItemIds.ENCHANTED_APPLE, 4);
        s.inv.slots.put(ItemIds.HEAL, 1);
        s.inv.slots.put(ItemIds.HEAL_ENCHANTED, 1);
        assertFalse(HealingFood.plain(s));
        assertEquals(10 + 16, HealingFood.healGain(s), 1e-9);
        assertEquals(Double.NEGATIVE_INFINITY, HealingFood.foodUtility(s, HealingFood.Kind.GOLDEN_APPLE, 0));
        s.inv.counts.put(ItemIds.GOLDEN_APPLE, 3);
        s.inv.slots.put(ItemIds.HEAL, 0);
        assertTrue(HealingFood.plain(s));
        assertEquals(4 + 4, HealingFood.healGain(s), 1e-9);
    }

    /** The apple's saturation heals through a full stomach, and adds nothing when the stomach is full of it already */
    @Test
    void appleCountsWhatItsSaturationHeals() {
        Snapshot s = baseSnap();
        s.self.hp = 6f;
        s.self.food = 20;
        s.inv.counts.put(ItemIds.GOLDEN_APPLE, 8);
        s.inv.slots.put(ItemIds.HEAL, 0);
        double unknown = HealingFood.healGain(s);
        s.self.saturation = 0;
        assertEquals(unknown + 9.6 * 2 / 3, HealingFood.healGain(s), 1e-9);
        s.self.saturation = 20;
        s.self.hp = 14f;
        assertEquals(4, HealingFood.healGain(s), 1e-9, "a full stomach heals the six points by itself, only absorption is left");
        s.self.food = 10;
        assertEquals(unknown, HealingFood.healGain(s), 1e-9);
        assertEquals(0, HealingFood.fed(17, 5, 1000), 1e-9);
        assertEquals(4, HealingFood.fed(20, 20, 40), 1e-9);
    }

    @Test
    void foodUtilityPrefersPlainAppleNormallyAndEnchantedUnderBurstWithoutChainEating() {
        // 1) 普通掉血（14/20 HP，无爆发威胁）：普通金苹果优于附魔金苹果
        Snapshot normal = baseSnap();
        normal.self.hp = 14f;
        normal.inv.counts.put(ItemIds.GOLDEN_APPLE, 16);
        normal.inv.counts.put(ItemIds.ENCHANTED_APPLE, 4);
        normal.inv.slots.put(ItemIds.HEAL, 0);
        normal.inv.slots.put(ItemIds.HEAL_ENCHANTED, 1);
        double uPlain = HealingFood.foodUtility(normal, HealingFood.Kind.GOLDEN_APPLE, 0);
        double uEnch = HealingFood.foodUtility(normal, HealingFood.Kind.ENCHANTED_APPLE, 0);
        assertTrue(uPlain > uEnch, "normal chip damage should prefer golden apple: plain=" + uPlain + " ench=" + uEnch);
        assertFalse(HealingFood.preferEnchanted(normal, "emergency", 0));

        // 2) 高爆发（≤3 心或刚爆图腾或重锤/爆炸物）且无抗性：附魔金苹果胜出
        Snapshot crisis = baseSnap();
        crisis.self.hp = 5f;
        crisis.self.justPopped = true;
        crisis.inv.counts.put(ItemIds.GOLDEN_APPLE, 16);
        crisis.inv.counts.put(ItemIds.ENCHANTED_APPLE, 4);
        crisis.inv.slots.put(ItemIds.HEAL, 0);
        crisis.inv.slots.put(ItemIds.HEAL_ENCHANTED, 1);
        assertTrue(HealingFood.preferEnchanted(crisis, "emergency", 0), "crisis without resistance should prefer enchanted apple");
        // 尊重 save 习惯：不强行切附魔金
        assertFalse(HealingFood.preferEnchanted(crisis, "save", 0), "save habit must be respected");

        // 3) 防连吃：已带抗性 + 高吸收，即使只剩附魔金苹果也不再连吃
        Snapshot buffed = baseSnap();
        buffed.self.hp = 18f;
        buffed.self.absorption = 14f;
        buffed.self.resistance = 0;
        buffed.inv.counts.put(ItemIds.ENCHANTED_APPLE, 4);
        buffed.inv.slots.put(ItemIds.HEAL_ENCHANTED, 1);
        assertFalse(HealingFood.healPays(buffed), "must not chain-eat enchanted apples when resistance & high absorption are active");

        // 4) 暴露风险负项：被围殴时进食效用显著下降
        assertTrue(HealingFood.foodUtility(normal, HealingFood.Kind.GOLDEN_APPLE, 1.0)
                < HealingFood.foodUtility(normal, HealingFood.Kind.GOLDEN_APPLE, 0.0));
    }

    @Test
    void uppercaseSnapshotKindsMapToDedicatedItemValuesAndDeduplicateBurstEnemy() {
        // P0-1：SnapshotBuilder 大写类别能命中专用曲线，丢普通方块换单件附魔金/图腾/重锤净收益严格 > 0
        double enchGain = ItemValue.pickupGain("ENCHANTED_APPLE", 0, 1);
        double totemGain = ItemValue.pickupGain("TOTEM", 0, 1);
        double maceGain = ItemValue.pickupGain("MACE", 0, 1);
        double otherLoss = ItemValue.dropLoss("OTHER", 1, 1);
        assertTrue(enchGain > 10.0 && totemGain > 10.0 && maceGain > 8.0,
                "大写类别应命中高价值曲线: " + enchGain + "/" + totemGain + "/" + maceGain);
        assertTrue(enchGain - otherLoss > 10.0, "满包丢杂物换附魔金应明显划算");

        // P1-3：同一名重锤手同时出现在 groundThreats 和 targets 时按实体 ID 去重
        Snapshot single = baseSnap();
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.id = 42;
        e.visible = true;
        e.dist = 4.0;
        e.mainHandClass = "mace";
        single.targets.add(e);
        double bTargetOnly = BurstThreat.level(single);

        Snapshot.ThreatView gt = new Snapshot.ThreatView();
        gt.id = 42;
        gt.visible = true;
        gt.pos = new Vec3(4, 64, 0);
        single.groundThreats.add(gt);
        double bBoth = BurstThreat.level(single);
        assertEquals(bTargetOnly, bBoth, 1e-9, "同一实体 ID 不应被重复叠加");
    }
}
