package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.data.SkillDef;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.Triggers;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 1b 接进 MainSlot：机会候选（§6.5 E5）、触及外继续（§6.6）、legacy 档案 + 1b 候选的抽中频率（AC-1b-15 选择器集成） */
class MainSlot1bTest {
    private final ContentRegistry reg;
    private final Fix f = new Fix();
    private final SkillRun mount;

    MainSlot1bTest() throws Exception {
        reg = ContentRegistry.load(ContentRegistry.classpath());
        mount = new SkillRun(new SprintHit(Fix.AIM), null, Band.MAIN, 7, 0, null);
    }

    private TierTable tiers(String id) {
        SkillDef d = reg.skill(id);
        return t -> d.tier(String.valueOf(t));
    }

    /** legacy 档案按 BotUnit 的方式抽（含档位），再按需强制 */
    private ResolvedProfile legacy(long seed) {
        return HabitDraw.draw(reg.unit("null", null), Rng.seeded(seed), io.github.noncontextual.playerecho.brain.data.TierDistribution.skillSpec(reg), seed).profile();
    }

    private SkillContext ctx(ResolvedProfile p) {
        return new SkillContext(f.snap, null, null, p, null, f.rng, 7);
    }

    /** 0.9.3 F5c：运行写了 SkillRun.FAIL_COOLDOWN 的 FAILURE 按它进失败冷却（绕背放弃 100），没写的照旧 select.failCooldown；watch 每 tick 都调 */
    @Test
    void backstabAbandonCoolsDownForItsOwnFailCooldown() {
        f.rng = Rng.seeded(5);
        ResolvedProfile p = legacy(3);
        Fix.flatProficiency(p);
        f.target().blocking = true;
        f.target().headYaw = 180;
        f.snap.self.sinceSwing = 12;
        f.snap.self.attackProgress = 1f;
        MainSlot slot = new MainSlot("engage", "engage", List.of(new MainSlot.Candidate("backstab", new Backstab(Fix.AIM, tiers("backstab"), null, null), null)),
                p, s -> s.fight.engage(), null);
        long started = -1;
        for (int k = 0; k < 30 && !slot.selector().cooling("backstab", f.snap.tick); k++) {
            f.out.clear();
            f.snap.tick++;
            slot.tick(mount, ctx(p), f);
            if (started < 0 && slot.current() != null) started = f.snap.tick;
        }
        assertEquals(started + Backstab.ABANDON_TICKS, f.snap.tick, "开始后跟满 16 tick 放弃");
        long failed = f.snap.tick;
        assertTrue(slot.selector().cooling("backstab", failed + Backstab.ABANDON_COOLDOWN - 1));
        assertFalse(slot.selector().cooling("backstab", failed + Backstab.ABANDON_COOLDOWN));
    }

    @Test
    void opportunisticCandidateGetsOneDrawPerOpportunity() {
        f.rng = Rng.seeded(9);
        int n = 2000, switched = 0;
        for (int i = 0; i < n; i++) {
            ResolvedProfile p = legacy(i);
            Fix.flatProficiency(p);
            p.override("tier.pCrit", 3);
            p.overridePref("engage", "sprintHit", 0);
            p.overridePref("engage", "pCrit", 0.6);
            Triggers log = new Triggers();
            MainSlot slot = new MainSlot("engage", "engage", List.of(new MainSlot.Candidate("critTiming", new CritTiming(Fix.AIM), Fix.CRIT),
                    new MainSlot.Candidate("sprintHit", new SprintHit(Fix.AIM), Fix.SPRINT),
                    new MainSlot.Candidate("pCrit", new PCrit(Fix.AIM, tiers("pCrit"), log, null), null)), p, s -> s.fight.engage(), log);
            f.snap.tick = 100;
            f.snap.self.onGround = true;
            f.snap.self.freshHit = true;
            f.snap.self.pos = Vec3.ZERO;
            f.snap.self.vel = Vec3.ZERO;
            f.snap.self.fallDistance = 0;
            f.snap.self.sinceSwing = 0;
            f.snap.self.attackProgress = 1;
            slot.tick(mount, ctx(p), f);
            assertEquals("critTiming", slot.current().skill.id(), "还在地上：只有跳劈可抽");
            f.snap.self.freshHit = false;
            f.snap.self.onGround = false;
            f.snap.self.pos = new Vec3(0, 0.4, 0);
            f.snap.self.vel = new Vec3(0, 0.3, 0);
            for (int t = 0; t < 5; t++) {
                f.next();
                f.out.clear();
                slot.tick(mount, ctx(p), f);
                if (slot.current() != null && slot.current().skill.id().equals("pCrit")) break;
            }
            if (slot.current() != null && slot.current().skill.id().equals("pCrit")) switched++;
            assertTrue(log.get("chance:pCrit") <= 1);
        }
        double rate = switched / (double) n, sd = Math.sqrt(0.25 / n);
        // 一次机会只抽一次：w_pCrit / (w_pCrit + w_crit) = 0.6 / 1.2；每 tick 重抽的话 5 tick 内会到 0.97
        assertEquals(0.5, rate, 3 * sd);
    }

    @Test
    void continuingSkillRunsOutsideReachOthersPause() {
        ResolvedProfile p = legacy(1);
        p.override("tier.hitBait", 1);
        p.overridePref("engage", "critTiming", 0);
        p.overridePref("engage", "sprintHit", 0);
        p.overridePref("engage", "hitBait", 1);
        Triggers log = new Triggers();
        MainSlot slot = new MainSlot("engage", "engage", List.of(new MainSlot.Candidate("critTiming", new CritTiming(Fix.AIM), Fix.CRIT),
                new MainSlot.Candidate("hitBait", new HitBait(Fix.AIM, tiers("hitBait"), log, null), null)), p, s -> s.fight.engage(), log);
        f.snap.self.sinceSwing = 1;
        f.snap.self.attackProgress = 0.1f;
        f.target().inReach = true;
        slot.tick(mount, ctx(p), f);
        assertEquals("hitBait", slot.current().skill.id());
        assertEquals(-1, ((io.github.noncontextual.playerecho.brain.core.Move) f.get(Channel.MOVE_PLANAR)).forward(), "退出触及");
        // 出了触及：engage 门关了，诱刀照常 tick
        f.next();
        f.snap.fight.phase = io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.APPROACH;
        f.target().inReach = false;
        f.target().dist = 3.6;
        f.target().pos = new Vec3(0, 0, 3.6);
        f.target().eye = new Vec3(0, 1.62, 3.6);
        slot.tick(mount, ctx(p), f);
        assertEquals(Button.CLICK, f.with(Channel.MOUSE_L).get(Channel.MOUSE_L), "触及外点空");
        // 看不见了：不在 near 里，暂停
        f.next();
        f.target().visible = false;
        slot.tick(mount, ctx(p), f);
        assertTrue(f.out.isEmpty());
        // 普通技能出了触及照旧暂停
        ResolvedProfile q = legacy(2);
        MainSlot plain = new MainSlot("engage", "engage", List.of(new MainSlot.Candidate("critTiming", new CritTiming(Fix.AIM), Fix.CRIT)), q,
                s -> s.fight.engage(), null);
        f.next();
        f.target().visible = true;
        f.snap.fight.phase = io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.ENGAGE;
        plain.tick(mount, ctx(q), f);
        assertNotNull(plain.current());
        f.next();
        f.snap.fight.phase = io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.APPROACH;
        plain.tick(mount, ctx(q), f);
        assertTrue(f.out.isEmpty(), "跳劈不在触及外运行");
    }

    /** legacy 档案 + 全部 1b 候选：档够时按权重抽（适合度只剔除），档 0 时只剩跳劈 / 疾跑 6 : 4 */
    @Test
    void selectionFrequenciesFollowWeightsAmongTierGatedCandidates() {
        f.rng = Rng.seeded(21);
        f.target().inReach = true;
        f.target().estCooldown = 1f;  // 档 ≥ 2 的诱刀要对手将能出手
        f.snap.self.sinceSwing = 1;
        f.snap.self.attackProgress = 0.1f;
        Map<String, Double> w = Map.of("critTiming", 0.6, "sprintHit", 0.4, "hitSelect", 0.1, "kbDisplacement", 0.05, "hitBait", 0.03);
        double total = w.values().stream().mapToDouble(Double::doubleValue).sum();
        for (int tier : new int[]{3, 0}) {
            Map<String, Integer> picks = new java.util.HashMap<>();
            int n = 20_000;
            for (int i = 0; i < n; i++) {
                ResolvedProfile p = legacy(1000 + i);
                Fix.flatProficiency(p);
                for (String id : new String[]{"hitSelect", "pCrit", "backstab", "kbDisplacement", "hitBait"}) p.override("tier." + id, tier);
                List<MainSlot.Candidate> cands = new ArrayList<>(List.of(new MainSlot.Candidate("critTiming", new CritTiming(Fix.AIM), Fix.CRIT),
                        new MainSlot.Candidate("sprintHit", new SprintHit(Fix.AIM), Fix.SPRINT),
                        new MainSlot.Candidate("plainHit", new PlainHit(Fix.AIM), Fix.NONE),
                        new MainSlot.Candidate("axeBreak", new AxeBreak(Fix.AIM, tiers("axeBreak"), null), Fix.NONE),
                        new MainSlot.Candidate("hitSelect", new HitSelect(Fix.AIM, tiers("hitSelect"), null, null), null),
                        new MainSlot.Candidate("pCrit", new PCrit(Fix.AIM, tiers("pCrit"), null, null), null),
                        new MainSlot.Candidate("backstab", new Backstab(Fix.AIM, tiers("backstab"), null, null), null),
                        new MainSlot.Candidate("kbDisplacement", new KbDisplacement(Fix.AIM, tiers("kbDisplacement"), null, null), null),
                        new MainSlot.Candidate("hitBait", new HitBait(Fix.AIM, tiers("hitBait"), null, null), null)));
                MainSlot slot = new MainSlot("engage", "engage", cands, p, s -> s.fight.engage(), null);
                f.out.clear();
                slot.tick(mount, ctx(p), f);
                picks.merge(slot.current().skill.id(), 1, Integer::sum);
            }
            if (tier == 3) {
                for (Map.Entry<String, Double> e : w.entrySet()) {
                    double expect = e.getValue() / total, sd = Math.sqrt(expect * (1 - expect) / n);
                    assertEquals(expect, picks.getOrDefault(e.getKey(), 0) / (double) n, 3 * sd, e.getKey());
                }
            } else {
                assertEquals(0.6, picks.getOrDefault("critTiming", 0) / (double) n, 3 * Math.sqrt(0.24 / n));
                assertEquals(n, picks.getOrDefault("critTiming", 0) + picks.getOrDefault("sprintHit", 0), "档 0：1b 技巧一次都不抽");
            }
            assertNull(picks.get("pCrit"), "没被打飞：机会候选不在决策点出现");
            assertNull(picks.get("backstab"), "对手没举盾");
        }
    }

    /**
     * 选招三步（作者 10-30「熟练度决定打的好不好且优先使用」，k = 0 作者 10-31 Q8；AC-PARAM-6②⑦、AC-FSK-2 改写稿）：同样的偏好权重，只抽整数档最高的招；
     * 最高档的招用不了（门控为假）时落到下一档，在那一档里按偏好抽
     */
    @Test
    void highestTierTechniqueOnly() {
        f.rng = Rng.seeded(33);
        f.target().inReach = true;
        f.target().estCooldown = 1f;
        f.snap.self.sinceSwing = 1;
        f.snap.self.attackProgress = 0.1f;
        for (int top : new int[]{3, 0}) {
            Map<String, Integer> picks = new java.util.HashMap<>();
            int n = 12_000;
            for (int i = 0; i < n; i++) {
                ResolvedProfile p = legacy(5000 + i);
                p.override("tier.hitSelect", top);
                p.override("tier.kbDisplacement", 1);
                p.override("tier.jumpCrit", 1);
                for (String id : new String[]{"sprintHit", "plainHit", "axeBreak", "pCrit", "backstab", "hitBait"}) p.overridePref("engage", id, 0);
                for (String id : new String[]{"critTiming", "hitSelect", "kbDisplacement"}) p.overridePref("engage", id, 0.3);
                List<MainSlot.Candidate> cands = new ArrayList<>(List.of(new MainSlot.Candidate("critTiming", new CritTiming(Fix.AIM), Fix.CRIT),
                        new MainSlot.Candidate("sprintHit", new SprintHit(Fix.AIM), Fix.SPRINT),
                        new MainSlot.Candidate("hitSelect", new HitSelect(Fix.AIM, tiers("hitSelect"), null, null), null),
                        new MainSlot.Candidate("kbDisplacement", new KbDisplacement(Fix.AIM, tiers("kbDisplacement"), null, null), null)));
                MainSlot slot = new MainSlot("engage", "engage", cands, p, s -> s.fight.engage(), null);
                f.out.clear();
                slot.tick(mount, ctx(p), f);
                picks.merge(slot.current().skill.id(), 1, Integer::sum);
            }
            double hs = picks.getOrDefault("hitSelect", 0) / (double) n, kb = picks.getOrDefault("kbDisplacement", 0) / (double) n;
            if (top == 3) {
                assertEquals(1.0, hs, 0.0, "档 3 独占最高档");
                assertEquals(0.0, kb, 0.0, "档 1 的招不出现");
            } else {
                // hitSelect 档 0 = 不会（门控为假）：剩下 critTiming / kbDisplacement 同为档 1，按 0.3 : 0.3
                assertEquals(0.0, hs, 0.0);
                assertEquals(0.5, kb, 4.89 * Math.sqrt(0.25 / n), "同档按偏好");
            }
        }
    }
}
