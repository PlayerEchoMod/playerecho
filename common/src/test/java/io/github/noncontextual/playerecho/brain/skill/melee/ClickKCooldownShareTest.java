package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import io.github.noncontextual.playerecho.brain.assign.MaceDraw;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 作者 11-06 夜：提前挥刀（满冷却前出手）压到 10%。每种武器 20,000 名兵 × 50 次，按生产的抽签链（HabitDraw，锤兵再过 MaceDraw）
 * 与 MeleeSkill.start 的取整抽 k。出手那 tick 的 lastAttackedTicks = k（挥手 tick 的包先清零、同 tick 玩家 tick 再 +1；
 * AirSmash.java 注释：出手蓄力 = 上一 tick 快照读数），蓄力 = (k + 0.5) / 满冷却 tick，&lt; 1 算提前。
 * 满冷却 tick = 20 / 攻速（原版 1.21.11：剑 1.6、钻石 / 下界合金斧 1.0、重锤 0.6；kit 里只有这几种）。
 * 切格后的第一击 lastAttackedTicks = k − 1（玩家 tick 末尾清零），另报这个口径的份额，不设门槛。
 */
class ClickKCooldownShareTest {
    static final int UNITS = 20_000, DRAWS = 50;

    @Test
    void earlyShareIsTenPercentPerWeapon() throws Exception {
        ContentRegistry reg = ContentRegistry.load(ContentRegistry.classpath());
        ResolvedProfile soldier = reg.unit("null", "soldier"), commander = reg.unit("null", "commander");
        check("sword", 1.6, soldier, false);
        check("axe", 1.0, soldier, false);
        check("mace", 0.6, commander, true);
    }

    private static void check(String weapon, double attackSpeed, ResolvedProfile base, boolean mace) {
        float perTick = (float) (1.0 / attackSpeed * 20.0);
        int[] ks = new int[UNITS * DRAWS];
        long early = 0, earlySwitch = 0;
        int n = 0;
        for (int u = 0; u < UNITS; u++) {
            long seed = 0x9E3779B97F4A7C15L * (u + 1);
            HabitDraw.Result h = HabitDraw.draw(base, Rng.seeded(seed));
            if (mace) h = MaceDraw.draw(h, Rng.seeded(seed ^ MaceDraw.SEED));
            var k = h.profile().dist("attack.clickK." + weapon);
            Rng rng = Rng.seeded(seed ^ 0x434C4B4BL);
            for (int d = 0; d < DRAWS; d++) {
                int v = (int) Math.max(1, Math.round(k.sample(rng)));
                ks[n++] = v;
                if ((v + 0.5f) / perTick < 1f) early++;
                if ((v - 0.5f) / perTick < 1f) earlySwitch++;
            }
        }
        Arrays.sort(ks);
        double share = early / (double) n;
        System.out.printf(Locale.ROOT, "clickK.%s full=%.2f ticks early=%.4f (after slot switch %.4f) median k=%d p10=%d p90=%d%n",
                weapon, perTick, share, earlySwitch / (double) n, ks[n / 2], ks[n / 10], ks[n * 9 / 10]);
        assertEquals(0.10, share, 0.01, "clickK." + weapon + " early share");
    }
}
