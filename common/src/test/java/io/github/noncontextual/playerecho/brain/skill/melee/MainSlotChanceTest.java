package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.data.SkillDef;
import io.github.noncontextual.playerecho.brain.data.TierDistribution;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.Triggers;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AC-PARAM-6⑨（10-31 审计 #4，param_layers §4.1）：机会招 pCrit 用实际 MainSlot，也走选招三步——
 * 低于其余可用招的最高整数档时不启动；同档时换的频率 = w_机会 / (w_机会 + 同档其余权重和)；独占最高档时必换
 */
class MainSlotChanceTest {
    private final Fix f = new Fix();
    private final ContentRegistry reg;
    private final SkillRun mount;
    static final double Z = 4.89;

    MainSlotChanceTest() throws Exception {
        reg = ContentRegistry.load(ContentRegistry.classpath());
        mount = new SkillRun(new SprintHit(Fix.AIM), null, Band.MAIN, 7, 0, null);
    }

    private TierTable tiers(String id) {
        SkillDef d = reg.skill(id);
        return t -> d.tier(String.valueOf(t));
    }

    /** n 次机会事件里 pCrit 启动的次数；pCrit 档 tp，跳劈 / 疾跑一击（jumpCrit / sprintReset）档 to */
    private int starts(int n, int tp, int to, long seed) {
        f.rng = Rng.seeded(seed);
        int picked = 0;
        for (int i = 0; i < n; i++) {
            ResolvedProfile p = HabitDraw.draw(reg.unit("null", null), Rng.seeded(seed * 100_000 + i), TierDistribution.skillSpec(reg), seed * 100_000 + i).profile();
            p.override("tier.pCrit", tp);
            p.override("tier.jumpCrit", to);
            p.override("tier.sprintReset", to);
            Triggers log = new Triggers();
            PCrit pc = new PCrit(Fix.AIM, tiers("pCrit"), log, null);
            MainSlot slot = new MainSlot("engage", "engage", List.of(new MainSlot.Candidate("critTiming", new CritTiming(Fix.AIM), Fix.CRIT),
                    new MainSlot.Candidate("sprintHit", new SprintHit(Fix.AIM), Fix.SPRINT),
                    new MainSlot.Candidate("pCrit", pc, null)), p, s -> s.fight.engage(), log);
            // 着地挨打（让 pCrit 记下起跳），下一 tick 被打飞、没有运行中的主技能：一次机会事件
            f.snap.tick = 100;
            f.snap.self.onGround = true;
            f.snap.self.freshHit = true;
            f.snap.self.pos = Vec3.ZERO;
            f.snap.self.vel = Vec3.ZERO;
            f.snap.self.attackProgress = 1;
            f.snap.self.sinceSwing = 0;
            pc.ready(new SkillContext(f.snap, null, null, p, null, f.rng, 7));
            f.snap.tick = 101;
            f.snap.self.onGround = false;
            f.snap.self.freshHit = false;
            f.snap.self.pos = new Vec3(0, 0.4, 0);
            f.snap.self.vel = new Vec3(0, 0.3, 0);
            f.out.clear();
            slot.tick(mount, new SkillContext(f.snap, null, null, p, null, f.rng, 7), f);
            if (slot.current() != null && slot.current().skill.id().equals("pCrit")) picked++;
        }
        return picked;
    }

    @Test
    void lowerTierChanceNeverStarts() {
        assertEquals(0, starts(2000, 2, 3, 1), "pCrit 档 2、其余可用招档 3");
    }

    @Test
    void sameTierChanceByWeight() {
        int n = 2000;
        double rate = starts(n, 3, 3, 2) / (double) n, expect = 0.5 / (0.5 + 0.6 + 0.4);
        System.out.printf(java.util.Locale.ROOT, "AC-PARAM-6⑨ same tier: %.4f vs %.4f, n %d, z %.2f%n", rate, expect, n, (rate - expect) / Math.sqrt(expect * (1 - expect) / n));
        assertEquals(expect, rate, Z * Math.sqrt(expect * (1 - expect) / n), "w_pCrit / (w_pCrit + 同档其余)");
    }

    @Test
    void soleTopTierChanceAlwaysStarts() {
        assertEquals(2000, starts(2000, 3, 2, 3), "pCrit 独占最高档");
    }
}
