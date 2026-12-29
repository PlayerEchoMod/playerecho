package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.DecisionRng;
import io.github.noncontextual.playerecho.brain.core.Contact;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.MeleeArm;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.WeaponProfile;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.data.SkillDef;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.melee.Footwork;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** §7.2 J 预判模型：准 / 早 / 晚按对手出手节奏起跳；看不见不预判；比不出高下时使用率 0 的兵不卸力；总体卸力率（ENGINEERING AC-C5-5a 的模拟部分） */
class JumpResetTest {
    private record Params(Map<String, Double> nums) implements ProfParams {
        @Override
        public int tier() {
            return -1;
        }

        @Override
        public String method() {
            return "predictive";
        }

        @Override
        public Dist dist(String key) {
            throw new IllegalArgumentException(key);
        }

        @Override
        public double num(String key, double fallback) {
            return nums.getOrDefault(key, fallback);
        }
    }

    private static ProfParams prof(double pAccurate, double earlyShare) {
        return new Params(Map.of("pAccurate", pAccurate, "earlyShare", earlyShare, "maxDist", 3.5, "selfFaceDot", 0.5,
                "earlyTicksMin", 1.0, "earlyTicksMax", 2.0, "anticipateFull", 0.9, "anticipateCooldown", 0.75, "anticipateFaceDot", 0.5));
    }

    private static HabitView use(double u) {
        return new HabitView() {
            @Override
            public double num(String path, double fallback) {
                if (path.equals("cooldownTarget")) return .9;
                return path.equals("jumpReset.use") ? u : fallback;
            }

            @Override
            public String str(String path, String fallback) {
                return fallback;
            }
        };
    }

    private final Snapshot snap = new Snapshot();
    private JumpReset jr = new JumpReset();
    private final SkillRun run = new SkillRun(jr, null, Band.REFLEX, 0, 0, null);

    {
        snap.self.onGround = true;
        snap.self.sprinting = true;
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.id = 7;
        e.dist = 2.5;
        e.pos = new Vec3(0, 0, 2.5);
        e.facingDot = 1;
        e.visible = true;
        snap.targets.add(e);
    }

    private boolean step(float est, boolean hit, ProfParams p, HabitView h, Rng rng) {
        return step(est < 1 ? Math.round(est * 12.5f) : 1 << 20, est, hit, p, h, rng);
    }

    private boolean step(int swingAgo, float est, boolean hit, ProfParams p, HabitView h, Rng rng) {
        snap.target().swingAgo = swingAgo;
        snap.target().estCooldown = est;
        snap.self.freshHit = hit;
        List<Intent> out = new ArrayList<>();
        jr.tick(run, new SkillContext(snap, null, p, h, null, rng), out::add);
        snap.tick++;
        return out.stream().anyMatch(i -> Boolean.TRUE.equals(i.get(Channel.JUMP)));
    }

    /**
     * 对手每 cycle tick 挥一次剑（满冷却 12.5 tick）：挥手那一 tick 推算冷却 0，之后每 tick 涨 1/12.5；第 cycle tick 挥下一剑、挨打。
     * 返回落在挨打那一 tick 的起跳次数（前一 tick END 决定的空格）
     */
    private int fight(int hits, int cycle, ProfParams p, HabitView h, Rng rng) {
        return fight(hits, cycle, p, h, rng, null);
    }

    /** jumpsAt != null 时按"挨打 tick − 起跳 tick"（0..cycle−1）累计全部起跳 */
    private int fight(int hits, int cycle, ProfParams p, HabitView h, Rng rng, int[] jumpsAt) {
        int reset = 0;
        boolean jumped = false;
        for (int i = 0; i < hits; i++) {
            for (int k = 1; k < cycle; k++) {
                jumped = step(k, Math.min(1f, k / 12.5f), false, p, h, rng);
                // 这一 tick END 决定、下一 tick（距挥手 k + 1）HEAD 起跳
                if (jumped && jumpsAt != null) jumpsAt[cycle - (k + 1)]++;
            }
            if (jumped) reset++;
            step(0, 0f, true, p, h, rng);
        }
        return reset;
    }

    /** 对手的挥手节奏已看到（≥ 2 个间隔），间隔 = cycle */
    private void rhythm(int cycle) {
        snap.target().swingIntervals = 5;
        snap.target().swingInterval = cycle;
    }

    private SkillContext exchange(double z, double y, float pitch) {
        rhythm(16);
        var t = snap.target();
        t.swingAgo = 15;
        t.estCooldown = 1;
        t.onGround = true;
        t.pos = new Vec3(0, y, z);
        t.eye = t.pos.add(new Vec3(0, Ballistics.EYE, 0));
        t.headYaw = 180;
        t.dist = t.pos.length();
        snap.self.eye = new Vec3(0, Ballistics.EYE, 0);
        snap.self.pitch = pitch;
        snap.self.vel = new Vec3(0, Ballistics.nextFallVy(0), Primitives.RUN_V);
        snap.self.attackProgress = .68f;
        t.reachDist = DiveForecast.eyeToBox(0, Ballistics.EYE, 0, 0, y, z);
        t.inReach = t.reachDist <= Range.MELEE_REACH;
        Vec3 ray = Ballistics.direction(0, pitch).scale(Range.MELEE_REACH);
        t.crosshair = Double.isFinite(Contact.enter(0, Ballistics.EYE - y, -z, 0, ray.y(), ray.z(), t.height(), 0));
        assertTrue(t.inReach && t.crosshair);
        snap.fight.set("knock", Snapshot.FightView.Phase.ENGAGE);
        snap.compose.melee = true;
        snap.compose.plannedAttack = snap.tick + 4;
        snap.mace.column = true;
        snap.mace.headroom = 30;
        t.mainHandClass = snap.self.mainHandClass = "sword";
        int slot = snap.inv.selected;
        snap.inv.arms = new MeleeArm[snap.inv.hotbarItems.length];
        snap.inv.arms[slot] = new MeleeArm(slot, "sword", "diamond_sword", 7, 12.5, 0, 0);
        snap.inv.hotbarItems[slot] = "diamond_sword";
        snap.mace.strikes = List.of(new WeaponProfile(slot, 0, 0, 3, 0, 7, 12.5, 0, 0, false, false, null));
        return new SkillContext(snap, null, prof(1, .5), use(1), null, DecisionRng.seeded(9));
    }

    @Test void runningJumpPreservesAnEdgeHit() {
        var c = exchange(3.1, 0, 20);
        assertTrue(Footwork.compareImpactJump(c) > 0);
        var out = new ArrayList<Intent>();
        jr.tick(run, c, out::add);
        assertEquals(1, out.size());
        assertEquals(Intent.Motor.IMPACT_JUMP, out.getFirst().motor());
        assertEquals(Boolean.TRUE, out.getFirst().get(Channel.JUMP));
    }

    @Test void theBetterJumpNeedsNoHabitForIt() {
        exchange(3.1, 0, 20);
        var c = new SkillContext(snap, null, prof(1, .5), use(0), null, DecisionRng.seeded(9));
        assertTrue(Footwork.compareImpactJump(c) > 0);
        var out = new ArrayList<Intent>();
        jr.tick(run, c, out::add);
        assertEquals(1, out.size());
    }

    @Test void risingTooFarAboveTheTargetLosesTheLaterSwing() {
        var c = exchange(1.07, -2, 68);
        snap.compose.plannedAttack--;
        assertEquals(0, Footwork.compareImpactJump(c));
        int[] calls = new int[2];
        jr.listener(new JumpReset.Listener() {
            public void drawn(JumpReset.Outcome o) { calls[0]++; }
            public void triggered(long tick, JumpReset.Outcome o) { calls[1]++; }
        });
        var draft = jr.draft(run, c);
        snap.compose.plannedAttack++;
        assertTrue(Footwork.compareImpactJump(c) < 0);
        var out = new ArrayList<Intent>();
        assertTrue(draft.commit(out::add));
        assertEquals(JumpReset.Outcome.ACCURATE, jr.pending());
        snap.compose.plannedAttack--;
        jr.tick(run, c, out::add);
        assertTrue(out.isEmpty());
        assertArrayEquals(new int[]{1, 0}, calls);
    }

    @Test void noIndependentCounterstrikeEvidenceKeepsTheUsualPrediction() {
        var c = exchange(1.07, -2, 68);
        snap.target().crosshair = false;
        assertEquals(0, Footwork.compareImpactJump(c));
        snap.target().crosshair = true;
        snap.compose.plannedAttack = snap.tick;
        assertEquals(0, Footwork.compareImpactJump(c));
        snap.compose.plannedAttack = snap.tick + 4;
        snap.self.hurtTime = 1;
        assertEquals(0, Footwork.compareImpactJump(c));
        snap.self.hurtTime = 0;
        snap.mace.column = false;
        assertEquals(0, Footwork.compareImpactJump(c));
        snap.mace.column = true;
        snap.compose.escape = true;
        assertEquals(0, Footwork.compareImpactJump(c));
        snap.compose.escape = false;
        var held = snap.mace.strikes;
        snap.mace.strikes = List.of(new WeaponProfile(snap.inv.selected, 0, 2, 4.5, .125, 5, 12.5, 0, 0, true, true, null));
        assertEquals(0, Footwork.compareImpactJump(c));
        snap.mace.strikes = held;
        snap.compose.plannedAttack = IntentOwner.NO_PLAN;
        var out = new ArrayList<Intent>();
        jr.tick(run, c, out::add);
        assertEquals(1, out.size());
    }

    @Test
    void staleDraftLeavesStateAndIntentsForSerialRecompute() {
        Rng live = DecisionRng.seeded(9);
        Rng reference = Rng.seeded(9);
        var c = new SkillContext(snap, null, prof(0.4, 0.4), use(1), null, live);
        var draft = jr.draft(run, c);
        var out = new ArrayList<Intent>();
        assertEquals(reference.nextLong(), live.nextLong());
        assertFalse(draft.commit(out::add));
        assertNull(jr.pending());
        assertTrue(out.isEmpty());

        jr.tick(run, c, out::add);
        var serial = new JumpReset();
        serial.tick(run, new SkillContext(snap, null, c.prof, c.habit, null, reference), i -> {});
        assertEquals(serial.pending(), jr.pending());
        assertEquals(reference.nextLong(), live.nextLong());
    }

    @Test
    void zeroUseNeverJumps() {
        assertEquals(0, fight(500, 12, prof(1, 0.5), use(0), Rng.seeded(1)));
    }

    @Test
    void accurateJumpsOnTheTickTheEnemyCooldownFills() {
        Rng rng = Rng.seeded(2);
        ProfParams p = prof(1, 0.5);
        assertFalse(step(9 / 12.5f, false, p, use(1), rng));
        assertEquals(JumpReset.Outcome.ACCURATE, jr.pending());
        assertFalse(step(10 / 12.5f, false, p, use(1), rng), "下一 tick 才 0.88：不跳");
        assertTrue(step(11 / 12.5f, false, p, use(1), rng), "下一 tick 到 0.96 ≥ 0.9：下一 tick 就是对手出手 tick");
        assertFalse(step(12 / 12.5f, false, p, use(1), rng), "这一轮已用掉");
        assertFalse(step(1f, false, p, use(1), rng), "对手没挥手（一直满）不外推");
        assertEquals(200, fight(200, 12, p, use(1), rng), "use 1、准确率 1：每次都落在挨打那一 tick");
        snap.self.onGround = false;
        assertEquals(0, fight(20, 12, p, use(1), rng), "空中不跳");
        snap.self.onGround = true;
        snap.target().facingDot = 0;
        assertEquals(0, fight(20, 12, p, use(1), rng), "对手没看着我不预判");
        snap.target().facingDot = 1;
        snap.target().visible = false;
        assertEquals(0, fight(20, 12, p, use(1), rng), "目标看不见");
    }

    /** 作者 Q4（S2a）：不再等旧近战段跑——只自卫还手（执行命令下旧段门关）时，看得见的贴身对手照样预判起跳 */
    @Test
    void defendOnlyVisibleTargetStillJumpsWithoutTheMeleeGate() {
        snap.fight.reset();
        snap.combatDefendOnly = true;
        assertEquals(200, fight(200, 12, prof(1, 0.5), use(1), Rng.seeded(2)), "use 1、准确率 1：每次都落在挨打那一 tick");
        snap.targets.clear();
        List<Intent> out = new ArrayList<>();
        for (int i = 0; i < 40; i++) jr.tick(run, new SkillContext(snap, null, prof(1, 0.5), use(1), null, Rng.seeded(2)), out::add);
        assertTrue(out.isEmpty(), "没有目标不跳");
    }

    /** REALISM §2：墙后的对手不预判（推算冷却在 SnapshotBuilder 里也只由看得见的挥手更新） */
    @Test
    void unseenEnemyIsNotAnticipated() {
        snap.target().visible = false;
        assertEquals(0, fight(200, 12, prof(1, 0.5), use(1), Rng.seeded(8)));
        snap.target().visible = true;
        assertEquals(50, fight(50, 12, prof(1, 0.5), use(1), Rng.seeded(8)), "看得见了照常");
    }

    /** 看到节奏后按节奏预判：对手每 16 tick 一剑（比剑的满冷却慢），准落在挨打 tick，早提前 1–2 tick */
    @Test
    void predictsFromTheObservedRhythm() {
        rhythm(16);
        int[] at = new int[16];
        assertEquals(200, fight(200, 16, prof(1, 0.5), use(1), Rng.seeded(11), at), "准：全部落在挨打那一 tick");
        assertEquals(200, at[0]);
        jr = new JumpReset();
        at = new int[16];
        assertEquals(0, fight(400, 16, prof(0, 1), use(1), Rng.seeded(12), at), "早：落不到挨打那一 tick");
        assertTrue(at[1] > 150 && at[2] > 150 && at[1] + at[2] == 400, "早 1 / 2 tick 各约一半：" + at[1] + " / " + at[2]);
        jr = new JumpReset();
        snap.target().swingIntervals = 1;
        snap.target().swingInterval = Float.NaN;
        assertEquals(0, fight(100, 16, prof(1, 0.5), use(1), Rng.seeded(13)), "间隔不足 2 个：退回武器冷却，0.9 在第 12 tick，比 16 早");
    }

    /** 每次受击 / 看到新挥手都重抽，受击 tick 结束时已被击飞离地也一样（否则攻击方先更新时"晚"一直不换） */
    @Test
    void redrawsEveryCycleEvenWhenAirborneAfterTheHit() {
        int[] draws = {0};
        jr = new JumpReset().listener(new JumpReset.Listener() {
            @Override
            public void drawn(JumpReset.Outcome o) {
                draws[0]++;
            }

            @Override
            public void triggered(long tick, JumpReset.Outcome o) {}
        });
        rhythm(14);
        for (int i = 0; i < 20; i++) {
            for (int k = 1; k < 14; k++) step(k, Math.min(1f, k / 12.5f), false, prof(0, 0), use(1), Rng.seeded(i));
            snap.self.onGround = false;
            step(0, 0f, true, prof(0, 0), use(1), Rng.seeded(i));
            snap.self.onGround = true;
        }
        assertEquals(21, draws[0], "开头 1 次 + 每轮 1 次");
    }

    /** 原版 jump 只在疾跑时沿朝向加 0.2：不疾跑、没面朝对手时不尝试 */
    @Test
    void attemptsOnlyWhileSprintingTowardTheAttacker() {
        rhythm(14);
        snap.self.sprinting = false;
        assertEquals(0, fight(100, 14, prof(1, 0.5), use(1), Rng.seeded(14)), "没在疾跑");
        snap.self.sprinting = true;
        snap.self.yaw = 180;
        assertEquals(0, fight(100, 14, prof(1, 0.5), use(1), Rng.seeded(14)), "背对对手");
        snap.self.yaw = 30;
        assertEquals(100, fight(100, 14, prof(1, 0.5), use(1), Rng.seeded(14)), "偏 30° 仍算面朝");
        snap.target().dist = 3.6;
        assertEquals(0, fight(50, 14, prof(1, 0.5), use(1), Rng.seeded(14)), "对手在触及外");
    }

    @Test
    void earlyJumpsAboutTwoTicksBeforeAndLateNever() {
        Rng rng = Rng.seeded(3);
        int jumpK = -1;
        for (int k = 1; k <= 12 && jumpK < 0; k++) if (step(Math.min(1f, k / 12.5f), false, prof(0, 1), use(1), rng)) jumpK = k;
        assertEquals(9, jumpK, "第 9 tick 决定（下一 tick 0.8 ≥ 0.75），比第 12 tick 的出手早 2 tick");
        jr = new JumpReset();
        assertEquals(0, fight(300, 12, prof(0, 1), use(1), Rng.seeded(4)), "早：落不到挨打那一 tick");
        jr = new JumpReset();
        Rng late = Rng.seeded(5);
        int jumps = 0;
        for (int i = 0; i < 200; i++) for (int k = 0; k < 12; k++) if (step(Math.min(1f, k / 12.5f), k == 0, prof(0, 0), use(1), late)) jumps++;
        assertEquals(0, jumps, "晚：不起跳");
    }

    @Test
    void perHitRateIsUseTimesAccuracy() {
        int n = 20_000;
        double rate = fight(n, 12, prof(0.45, 0.5), use(0.5), Rng.seeded(6)) / (double) n;
        assertEquals(0.5 * 0.45, rate, 0.012);
    }

    /**
     * AC-C5-5a 模拟部分：1000 名兵各 50 次着地受击（对手每 16 tick 一剑、节奏已看到、兵在疾跑且面朝对手），用 legacy 档案抽的使用率和 L 档准确率。
     * 按技能自己的触发记录（Listener.triggered）计：
     * 总体每次受击的技能起跳率在 [0.5%, 6%]，至少 70% 的兵使用率为 0，使用率为 0 的兵 0 次起跳；落在受击 tick 的另报
     */
    @Test
    void populationFromLegacyProfile() throws Exception {
        ContentRegistry reg = ContentRegistry.load(ContentRegistry.classpath());
        ResolvedProfile legacy = reg.unit("null", null);
        // 原 L 档与档 2 逐键相同（准 0.45、早 0.5）
        ProfParams l = reg.skill("jumpReset").tier("2");
        Rng rng = Rng.seeded(7);
        int bots = 1000, hits = 50, zero = 0, resets = 0, zeroTriggers = 0;
        int[] triggers = new int[1];
        for (int b = 0; b < bots; b++) {
            ResolvedProfile p = HabitDraw.draw(legacy, rng).profile();
            boolean none = p.num("jumpReset.use", -1) == 0;
            if (none) zero++;
            int before = triggers[0];
            jr = new JumpReset().listener(new JumpReset.Listener() {
                @Override
                public void drawn(JumpReset.Outcome o) {}

                @Override
                public void triggered(long tick, JumpReset.Outcome o) {
                    triggers[0]++;
                }
            });
            rhythm(16);
            resets += fight(hits, 16, l, p, rng);
            if (none) zeroTriggers += triggers[0] - before;
        }
        double rate = triggers[0] / (double) (bots * hits), onHit = resets / (double) (bots * hits);
        assertTrue(zero >= 0.7 * bots, "使用率为 0 的兵 " + zero + "/" + bots);
        assertEquals(0, zeroTriggers, "使用率 0 的兵不起跳");
        assertTrue(rate >= 0.005 && rate <= 0.06, "总体技能起跳率 " + rate);
        assertEquals(0.021 * (0.45 + 0.55 * 0.5), rate, 0.004, "均值 0.021 × 起跳的份额（准 0.45 + 早 0.275）");
        assertEquals(0.021 * 0.45, onHit, 0.004, "落在受击 tick 的：均值 0.021 × 准确率 0.45");
        System.out.printf("AC-C5-5a simulation: bots=%d hits=%d use0=%d triggersPerHit=%.4f onHitTick=%.4f%n", bots, bots * hits, zero, rate, onHit);
    }
}
