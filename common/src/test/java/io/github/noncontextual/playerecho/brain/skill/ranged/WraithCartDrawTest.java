package io.github.noncontextual.playerecho.brain.skill.ranged;

import io.github.noncontextual.playerecho.brain.assign.UnitDraw;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.skill.Proficiency;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Wraith 矿车手抽出来的兵：矿车偏好与瞄准档能进主技能候选（Skill.weight > 0） */
class WraithCartDrawTest {
    @Test
    void wraithCartDrawsACartPreferenceAndAnAimTier() throws Exception {
        var reg = ContentRegistry.load(ContentRegistry.classpath());
        var tiers = (io.github.noncontextual.playerecho.brain.skill.TierTable) t -> reg.skill("tntCart").tier(String.valueOf(t));
        var cart = new TntCart(tiers, null);
        StringBuilder out = new StringBuilder();
        int zero = 0;
        for (int seed = 0; seed < 32; seed++) {
            var h = UnitDraw.draw(reg, "null", "wraith_cart", "spoke", Rng.seeded(seed), seed).profile();
            double pref = cart.preference(h);
            int tier = cart.tier(h);
            if (seed < 4) out.append(String.format("seed %d pref %.2f tier %d aim %.2f; ", seed, pref, tier, h.num("tier.aim", -1)));
            if (pref <= 0 || tier <= 0) zero++;
        }
        System.out.println("[wraith_cart] " + out);
        assertEquals(0, zero, "wraith_cart 抽出来进不了矿车候选的兵数 / 32：" + out);
    }
}
