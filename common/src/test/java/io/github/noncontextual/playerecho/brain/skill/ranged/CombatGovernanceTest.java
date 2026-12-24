package io.github.noncontextual.playerecho.brain.skill.ranged;

import io.github.noncontextual.playerecho.brain.core.BurstThreat;
import io.github.noncontextual.playerecho.brain.core.HealingFood;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 战斗治理验证：弓手多敌切近战、TNT 矿车聚团价值、多敌 OpenRisk 单人受击归因、附魔金存量敏感代价 */
class CombatGovernanceTest {
    private static Snapshot.EnemyView enemy(int id, double x, double z, double dist) {
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.id = id;
        e.visible = true;
        e.pos = new Vec3(x, 0, z);
        e.dist = dist;
        e.reachDist = dist;
        e.estVel = Vec3.ZERO;
        e.estCooldown = 1.0f;
        e.swingAgo = 20;
        e.mainHandClass = "sword";
        return e;
    }

    private static HabitView habit(Map<String, Double> map) {
        return new HabitView() {
            @Override public double num(String path, double fallback) { return map.getOrDefault(path, fallback); }
            @Override public String str(String path, String fallback) { return fallback; }
        };
    }

    @Test
    void bowSwitchesToMeleeWhenFlankEnemyClosesIn() throws Exception {
        var reg = ContentRegistry.load(ContentRegistry.classpath());
        TierTable tiers = t -> reg.skill("bowShot").tier(String.valueOf(t));
        BowShot bow = new BowShot(tiers);
        Snapshot s = new Snapshot();
        s.tick = 100;
        s.self.pos = Vec3.ZERO;
        s.self.eye = new Vec3(0, 1.62, 0);
        s.inv.bowSlot = 1;
        s.inv.arrows = 32;

        // 主目标在 14 格（正常 STAND 射程），但侧翼另一名敌人在 4 格贴脸
        Snapshot.EnemyView far = enemy(1, 14, 0, 14);
        Snapshot.EnemyView flank = enemy(2, 0, 4, 4);
        s.targets.add(far);
        s.mace.others.add(flank);

        HabitView h = habit(Map.of("bow.meleeWithin", 6.0, "tier.bowShot", 3.0));
        SkillContext ctx = new SkillContext(s, null, null, h, null, null, 0, null);
        assertEquals(BowShot.Zone.MELEE, bow.meleeZone(ctx, far, tiers.at(3)), "侧翼敌人贴近切近战线时应立即切近战");
    }

    @Test
    void tntCartRecognizesMultiEnemyCluster() throws Exception {
        var reg = ContentRegistry.load(ContentRegistry.classpath());
        TierTable tiers = t -> reg.skill("tntCart").tier(String.valueOf(t));
        TntCart cart = new TntCart(tiers, null);
        Snapshot s = new Snapshot();
        s.tick = 100;
        s.self.pos = Vec3.ZERO;
        s.self.onGround = true;
        s.inv.slots.put(ItemIds.RAIL, 2);
        s.inv.slots.put(ItemIds.TNT_CART, 3);
        s.inv.slots.put(ItemIds.FLAME_BOW, 4);
        s.inv.arrows = 16;

        Snapshot.EnemyView t1 = enemy(1, 5, 0, 5);
        t1.estVel = new Vec3(0.3, 0, 0);
        Snapshot.EnemyView t2 = enemy(2, 6.5, 1.0, 6.6);
        s.targets.add(t1);
        s.mace.others.add(t2);

        HabitView h = habit(Map.of("tier.aim", 3.0));
        SkillContext ctx = new SkillContext(s, null, null, h, null, null, 0, null);
        assertEquals(1.0, cart.suitability(ctx), 1e-6, "目标 3.5 格内聚团 >= 2 敌时应给出满分出车价值");
    }

    @Test
    void multiEnemyOpenRiskCreditsHurtTimeOnlyToClosestAttacker() {
        Snapshot s = new Snapshot();
        s.self.pos = Vec3.ZERO;
        s.self.hurtTime = 9; // 刚挨了 1 tick 前的一下

        Snapshot.EnemyView hitter = enemy(1, 2.0, 0, 2.0);
        Snapshot.EnemyView charged = enemy(2, -2.5, 0, 2.5);
        s.targets.add(hitter);
        s.targets.add(charged);

        // 仅 1 名敌人在场且刚命中我 -> 冷却被 hurtTime 重置，短窗口暴露风险低
        Snapshot solo = new Snapshot();
        solo.self.pos = Vec3.ZERO;
        solo.self.hurtTime = 9;
        solo.targets.add(hitter);

        double rSolo = BurstThreat.openRisk(solo, 4, 0, 10);
        double rTwo = BurstThreat.openRisk(s, 4, 0, 10);
        assertTrue(rTwo > rSolo + 0.5, "A 刚打中我不应把满蓄力的 B 也重置冷却: solo=" + rSolo + " two=" + rTwo);
    }

    @Test
    void enchantedAppleCostRespondsToInventoryStock() {
        Snapshot scarce = new Snapshot();
        scarce.self.hp = 8;
        scarce.self.maxHp = 20;
        scarce.inv.slots.put(ItemIds.HEAL_ENCHANTED, 5);
        scarce.inv.counts.put(ItemIds.ENCHANTED_APPLE, 1);

        Snapshot rich = new Snapshot();
        rich.self.hp = 8;
        rich.self.maxHp = 20;
        rich.inv.slots.put(ItemIds.HEAL_ENCHANTED, 5);
        rich.inv.counts.put(ItemIds.ENCHANTED_APPLE, 32);

        double uScarce = HealingFood.foodUtility(scarce, HealingFood.Kind.ENCHANTED_APPLE, 0);
        double uRich = HealingFood.foodUtility(rich, HealingFood.Kind.ENCHANTED_APPLE, 0);
        assertTrue(uRich > uScarce + 5.0, "附魔金库存充足时边际代价应明显低于仅剩 1 枚: scarce=" + uScarce + " rich=" + uRich);
    }

    @Test
    void crossbowAndFlintEquipsTntCartWithoutFlameBow() {
        Snapshot s = new Snapshot();
        s.inv.slots.put(ItemIds.RAIL, 2);
        s.inv.slots.put(ItemIds.TNT_CART, 3);
        s.inv.slots.put(ItemIds.FLINT, 4);
        s.inv.slots.put(ItemIds.LOADED_CART_CROSSBOW, 5);
        assertTrue(TntCart.equipped(s), "已装填弩 + 打火石 + 铁轨 + 矿车应可触发 TNT 矿车");

        Snapshot unloaded = new Snapshot();
        unloaded.inv.slots.put(ItemIds.RAIL, 2);
        unloaded.inv.slots.put(ItemIds.TNT_CART, 3);
        unloaded.inv.slots.put(ItemIds.FLINT, 4);
        unloaded.inv.slots.put(ItemIds.CART_CROSSBOW, 5);
        unloaded.inv.arrows = 8;
        assertFalse(TntCart.equipped(unloaded), "副手烟花优先时有箭也不能装箭");
        unloaded.inv.canLoadCartArrow = true;
        assertTrue(TntCart.equipped(unloaded), "未装填弩 + 箭 + 打火石 + 铁轨 + 矿车应可触发 TNT 矿车");
    }
}
