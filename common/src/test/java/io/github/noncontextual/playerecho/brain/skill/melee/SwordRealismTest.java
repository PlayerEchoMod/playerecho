package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.PatchedRegistry;
import io.github.noncontextual.playerecho.brain.data.SkillDef;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** design/sword_realism.md：R5 命中后起跳（判断只在 Footwork.postHitJump，疾跑一击之后由尾段执行）与 R3 不等疾跑续上的档表 */
class SwordRealismTest {
    private final Fix f = new Fix();
    private final Footwork fw = new Footwork(Rng.seeded(5));

    @Test
    void knockJumpShareKeepsTotalNearP() {
        Fix.Habits h = new Fix.Habits();
        assertEquals(0, Footwork.knockJumpP(h), 0.0, "没有习惯（未经抽签）：疾跑一击之后不跳 = 改前");
        h.nums.put("postHitJump.p", 0.57);
        h.nums.put("knockShare", 0.7);
        assertEquals((0.57 - 0.3) / 0.7, Footwork.knockJumpP(h), 1e-12, "跳劈每次都跳：总份额 0.3 + 0.7 q = 0.57");
        h.nums.put("knockShare", 0.2);
        assertEquals(0, Footwork.knockJumpP(h), 0.0, "暴击型：跳劈已经超过 p，疾跑一击之后不再加跳");
        h.nums.put("postHitJump.p", 0.0);
        h.nums.put("knockShare", 1.0);
        assertEquals(0, Footwork.knockJumpP(h), 0.0, "最好的兵 p = 0");
    }

    @Test
    void delayCentresOnTheSoldier() {
        Fix.Habits h = new Fix.Habits();
        assertEquals(CritTiming.jFrom(0.3), Footwork.jumpDelay(h, 0.3), "没有习惯 = E3 原先的 N(3.5, 1)");
        h.nums.put("postHitJump.mu", 2.6);
        h.nums.put("postHitJump.sd", 1.0);
        assertEquals(3, Footwork.jumpDelay(h, 0.0));
        assertEquals(1, Footwork.jumpDelay(h, -5), "截到 1");
        assertEquals(7, Footwork.jumpDelay(h, 9), "截到 7");
    }

    /** 同一 tick 只定一次；q = 0 时疾跑一击之后不跳、不抽随机数；跳劈（E3）照跳并只抽一个正态（与改前同） */
    @Test
    void oneDecisionPerHitAndNoDrawsForTheBestBot() {
        f.habits.nums.put("postHitJump.p", 0.0);
        f.habits.nums.put("knockShare", 0.7);
        f.habits.nums.put("postHitJump.mu", 3.5);
        f.habits.nums.put("postHitJump.sd", 1.0);
        f.rng = Rng.seeded(11);
        Rng probe = Rng.seeded(11);
        SkillContext c = f.ctx(Fix.SPRINT);
        assertEquals(-1, fw.postHitJump(c, false));
        int j = fw.postHitJump(c, true);
        assertEquals(CritTiming.jFrom(probe.nextGaussian()), j, "E3 照跳，抽一个正态，同改前的 drawJ");
        assertEquals(j, fw.postHitJump(c, true), "同一 tick 同一个答案，不再抽");
        assertEquals(probe.nextDouble(), f.rng.nextDouble(), 0.0, "战斗流只用掉一个正态");
    }

    /** 疾跑一击确认命中后，尾段在挥手后 sinceSwing + 1 = J 那一 tick 交 JUMP（subPriority 1），只一次；q = 0 不跳 */
    @Test
    void tailJumpsAfterAConfirmedSwordHit() {
        assertEquals(3, jumpAt(1.0), "p = 1、knockShare = 1、mu = 3、sd = 0：挥手后第 3 tick（sinceSwing 2）起跳");
        assertEquals(-1, jumpAt(0.0), "p = 0：不跳");
    }

    /** 返回尾段交 JUMP = true 的 sinceSwing + 1（没有为 −1） */
    private int jumpAt(double p) {
        Fix g = new Fix();
        Footwork w = new Footwork(Rng.seeded(5));
        g.habits.nums.put("postHitJump.p", p);
        g.habits.nums.put("knockShare", 1.0);
        g.habits.nums.put("postHitJump.mu", 3.0);
        g.habits.nums.put("postHitJump.sd", 0.0);
        g.snap.self.mainHandClass = "sword";
        SprintHit s = (SprintHit) new SprintHit(Fix.AIM).footwork(w);
        SkillContext c = g.ctx(Fix.SPRINT);
        s.start(c);
        SkillRun tail = new SkillRun(s.tail(), null, Band.MAIN, 5, 0, null);
        g.snap.self.sprinting = true;
        s.startTail(c);
        int found = -1;
        for (int since = 0; since < 10; since++) {
            g.next();
            g.snap.self.sinceSwing = since;
            g.snap.report.attack = since == 0 ? Snapshot.Outcome.EXECUTED : Snapshot.Outcome.NONE;
            g.snap.report.hitEntity = since == 0;
            s.tail().tick(tail, c, g);
            for (Intent i : g.out)
                if (i.owner() == tail && Boolean.TRUE.equals(i.get(Channel.JUMP))) {
                    assertEquals(-1, found, "只跳一次");
                    assertEquals(1, i.subPriority());
                    found = since + 1;
                }
        }
        return found;
    }

    private static TierTable sprintTable(ContentRegistry reg) {
        SkillDef d = reg.skill("sprintHit");
        return tier -> d.tier(String.valueOf(tier));
    }

    // R3 的非零概率只用于复验插值和实际出手，发布配置保持关闭。
    private static TierTable experimental() throws Exception {
        return sprintTable(PatchedRegistry.load("skills/sprintHit.json", json -> {
            var tiers = json.getAsJsonObject("tiers");
            tiers.getAsJsonObject("1").addProperty("noResprint", 0.6);
            tiers.getAsJsonObject("2").addProperty("noResprint", 0.35);
        }));
    }

    @Test
    void shippedTiersWaitForSprint() {
        TierTable table = sprintTable(ContentRegistry.get());
        for (int tier = 1; tier <= 3; tier++) {
            assertEquals(0, table.at(tier).need("noResprint"));
            var tick = firstTick(table, tier, 0);
            assertEquals(Boolean.TRUE, tick.get(Channel.SPRINT));
            assertNull(tick.get(Channel.MOUSE_L));
        }
    }

    @Test
    void noResprintTable() throws Exception {
        SprintHit s = new SprintHit(Fix.AIM, experimental());
        f.habits.nums.put("tier.sprintReset", 3.0);
        assertEquals(0, s.noResprintP(f.ctx(Fix.SPRINT)), 0.0);
        f.habits.nums.put("tier.sprintReset", 2.0);
        assertEquals(0.35, s.noResprintP(f.ctx(Fix.SPRINT)), 1e-12);
        f.habits.nums.put("tier.sprintReset", 1.0);
        assertEquals(0.6, s.noResprintP(f.ctx(Fix.SPRINT)), 1e-12);
        f.habits.nums.put("tier.sprintReset", 2.5);
        assertEquals(0.175, s.noResprintP(f.ctx(Fix.SPRINT)), 1e-12);
        assertEquals(0, new SprintHit(Fix.AIM).noResprintP(f.ctx(Fix.SPRINT)), 0.0, "夹具没有档表");
    }

    @Test
    void lowTierStrikesWithoutResprint() throws Exception {
        TierTable t = experimental();
        assertEquals(Boolean.TRUE, firstTick(t, 3.0, 0).get(Channel.SPRINT), "档 3：先续疾跑");
        int struck = 0;
        for (int i = 0; i < 200; i++) {
            var tick = firstTick(t, 1.0, i);
            if (tick.get(Channel.SPRINT) == null) {
                assertEquals(Button.CLICK, tick.get(Channel.MOUSE_L), "seed " + i);
                struck++;
            }
        }
        assertEquals(0.6, struck / 200.0, 0.1, "档 1 约六成这一下不等疾跑");
    }

    private Fix firstTick(TierTable t, double tier, long seed) {
        Fix g = new Fix();
        g.rng = Rng.seeded(seed);
        g.habits.nums.put("tier.sprintReset", tier);
        g.snap.self.sprinting = false;
        g.snap.self.canSprint = true;
        g.snap.self.sinceSwing = 20;
        g.target().crosshair = true;
        SprintHit s = new SprintHit(Fix.AIM, t);
        SkillContext c = g.ctx(Fix.SPRINT);
        SkillRun r = s.start(c);
        g.next();
        s.tick(r, c, g);
        return g;
    }
}
