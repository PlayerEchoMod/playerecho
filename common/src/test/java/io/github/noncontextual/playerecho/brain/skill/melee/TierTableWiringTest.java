package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.assign.UnitDraw;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.data.SkillDef;
import io.github.noncontextual.playerecho.brain.skill.Proficiency;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.TechniqueMounts;
import io.github.noncontextual.playerecho.brain.skill.TierLerp;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.reflex.JumpReset;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AC-PARAM-14（I6，Q9 A；tier_table_mapping.md 与协调者裁决；第 6 步审计 #9）：五个主力技巧接档表。
 * 挂载走士兵宿主的 TechniqueMounts.of（一套大脑 S5 起只有这一个宿主，见 hostsMountThroughTechniqueMounts），
 * 再把挂上的参数交给真实执行器跑：暴击 start、疾跑重置尾段（下一击真正出手）、跳跃卸力 tick 的抽签、举盾 tick 的斧距门。
 * 负例（misMountIsCaught）把跳跃卸力故意挂回 L 档，同一套检查报错。分布参数按 AC §22.0 分位数规则判
 */
class TierTableWiringTest {
    static final double Z = 4.89;
    static final int N = 1000;
    final ContentRegistry reg;
    final Fix f = new Fix();

    TierTableWiringTest() throws Exception {
        reg = ContentRegistry.load(ContentRegistry.classpath());
    }

    private TierTable table(String id) {
        SkillDef d = reg.skill(id);
        return t -> d.tier(String.valueOf(t));
    }

    private static HabitView habit(Map<String, Double> m) {
        return new HabitView() {
            public double num(String path, double fallback) {
                return m.getOrDefault(path, fallback);
            }

            public String str(String path, String fallback) {
                return fallback;
            }
        };
    }

    /** 五个技巧都在档 x 的兵，经宿主共用的挂载 */
    private Map<String, ProfParams> mounts(double x) {
        Map<String, Double> m = new HashMap<>();
        for (String id : TechniqueMounts.SKILLS) m.put("tier." + Proficiency.atoms(id).get(0), x);
        return TechniqueMounts.of(reg, habit(m));
    }

    private static void medianWithin(double[] s, double m, String what) {
        double[] a = s.clone();
        Arrays.sort(a);
        int lo = (int) Math.max(0, Math.floor(N / 2.0 - Z * Math.sqrt(N / 4.0))), hi = (int) Math.min(N - 1, Math.ceil(N / 2.0 + Z * Math.sqrt(N / 4.0)));
        assertTrue(a[lo] <= m && m <= a[hi], what + ": median " + m + " outside sample ranks [" + a[lo] + ", " + a[hi] + "]");
    }

    private static double median(Dist d) {
        if (d instanceof Dist.Fixed fx) return fx.v();
        if (d instanceof Dist.Quantiles q) return q.at(0.5);
        if (d instanceof Dist.Normal n) return n.integer() ? Math.round(n.mu()) : n.mu();
        if (d instanceof Dist.Uniform u) return (u.lo() + u.hi()) / 2;
        double[] a = new double[20_001];
        Rng r = Rng.seeded(99);
        for (int i = 0; i < a.length; i++) a[i] = d.sample(r);
        Arrays.sort(a);
        return a[a.length / 2];
    }

    /** 宿主挂载接线：两个宿主的这五个技巧都经 TechniqueMounts.of 挂（宿主要游戏实体，单元里起不来；真实宿主的执行由整套 GameTest 覆盖） */
    @Test
    void hostsMountThroughTechniqueMounts() throws Exception {
        Path src = Path.of("common/src/main/java/io/github/noncontextual/playerecho/unit");
        // 一套大脑 S5：只有士兵宿主一处挂（锤战包不挂这五个技巧，地面近战组是宿主那一份）
        String ls = Files.readString(src.resolve("SoldierHost.java")), pack = Files.readString(src.resolve("MacePack.java"));
        assertTrue(ls.contains("TechniqueMounts.of(reg,"), "host mounts the five techniques through TechniqueMounts");
        for (String s : new String[]{ls, pack})
            for (String id : TechniqueMounts.SKILLS)
                assertFalse(s.contains("skill(\"" + id + "\").shared()"), id + " still mounted at L");
        for (String id : new String[]{"critTiming", "sprintHit", "jumpReset", "shieldUse", "strafe"}) assertTrue(ls.contains("tech.get(\"" + id + "\")"), "SoldierHost " + id);
        assertFalse(pack.contains("TechniqueMounts"), "MacePack mounts no melee technique of its own");
    }

    /** ① 每个映射字段都取得到；共用常量段 abortAfter / wtapTicks / axeThreat 在档 1–3、小数档与 L 档都是原值 */
    @Test
    void everyMappedFieldResolves() {
        for (double x : new double[]{1, 2, 3, 2.4}) {
            Map<String, ProfParams> m = mounts(x);
            ProfParams c = m.get("critTiming"), s = m.get("sprintHit"), j = m.get("jumpReset"), sh = m.get("shieldUse");
            assertNotNull(c.dist("jumpLead"), "jumpLead @" + x);
            assertNotNull(c.dist("cooldownDelay"), "cooldownDelay @" + x);
            assertEquals(12, c.num("abortAfter", Double.NaN), "abortAfter @" + x);
            assertEquals(3, s.num("wtapTicks", Double.NaN), "wtapTicks @" + x);
            assertFalse(Double.isNaN(s.num("timingErrTicks", Double.NaN)), "timingErrTicks @" + x);
            if (x < 3) assertFalse(Double.isNaN(s.num("resprintMedianTicks", Double.NaN)), "resprintMedianTicks @" + x);
            for (String k : new String[]{"pAccurate", "earlyShare", "maxDist", "anticipateFaceDot", "selfFaceDot", "anticipateFull", "anticipateCooldown", "earlyTicksMin", "earlyTicksMax"})
                assertFalse(Double.isNaN(j.num(k, Double.NaN)), "jumpReset " + k + " @" + x);
            assertEquals(4, sh.num("axeThreat", Double.NaN), "axeThreat @" + x);
            assertNotNull(m.get("strafe"), "strafe @" + x);
        }
        assertEquals(12, reg.skill("critTiming").shared().num("abortAfter", Double.NaN));
        assertEquals(3, reg.skill("sprintHit").shared().num("wtapTicks", Double.NaN));
        assertEquals(4, reg.skill("shieldUse").shared().num("axeThreat", Double.NaN));
    }

    /** 跳跃卸力：真实 JumpReset.tick 在受击时抽的结果，"准"的份额 = 挂上的 pAccurate（use = 1）；返回实测份额 */
    private double accurateShare(ProfParams p, long seed) {
        f.snap.self.freshHit = true;
        f.target().dist = 2.5;
        f.habits.nums.put("jumpReset.use", 1.0);
        int[] acc = {0, 0};
        JumpReset jr = new JumpReset().listener(new JumpReset.Listener() {
            public void drawn(JumpReset.Outcome o) {
                acc[1]++;
                if (o == JumpReset.Outcome.ACCURATE) acc[0]++;
            }

            public void triggered(long tick, JumpReset.Outcome o) {}
        });
        SkillRun r = new SkillRun(jr, null, Band.REFLEX, 0, 0, null);
        f.rng = Rng.seeded(seed);
        for (int i = 0; i < 4000; i++) {
            f.next();
            jr.tick(r, f.ctx(p), f);
        }
        return acc[0] / (double) acc[1];
    }

    /** 举盾：对手拿斧在 3.5 格（< axeThreat 4）时真实 ShieldUse.tick 不举，拿剑时举 */
    private boolean raisesAgainstAxeAt35(ProfParams p) {
        f.habits.nums.put("shield.faceDot", 0.5);
        f.habits.nums.put("shield.preRaiseDistance", 4.5);
        f.snap.inv.offhand = ItemIds.SHIELD;
        f.target().dist = 3.5;
        f.target().mainHandClass = "axe";
        ShieldUse su = new ShieldUse();
        SkillRun r = new SkillRun(su, null, Band.PARALLEL, 0, 0, null);
        f.next();
        su.tick(r, f.ctx(p), f);
        return f.get(Channel.MOUSE_R) == Button.HOLD;
    }

    /** 检查一份挂载与"档 x 的兵"的档表是否一致（真实执行器读到的东西）；返回问题清单 */
    private List<String> problems(Map<String, ProfParams> m, double x) {
        List<String> out = new ArrayList<>();
        double want = TierLerp.at(table("jumpReset"), x).num("pAccurate", Double.NaN);
        double got = accurateShare(m.get("jumpReset"), 7);
        if (Math.abs(got - want) > Z * Math.sqrt(want * (1 - want) / 4000)) out.add(String.format(Locale.ROOT, "jumpReset accurate share %.3f, tier table %.3f", got, want));
        if (raisesAgainstAxeAt35(m.get("shieldUse"))) out.add("shieldUse raised against an axe inside axeThreat");
        return out;
    }

    /** ② 跳跃卸力 pAccurate、举盾斧距门经真实执行器按档生效 */
    @Test
    void executorsReadTheMountedTier() {
        for (double x : new double[]{1, 2, 3, 2.4}) assertEquals(List.of(), problems(mounts(x), x), "tier " + x);
        assertEquals(0.45 + (2.4 - 2) * (1.0 - 0.45), mounts(2.4).get("jumpReset").num("pAccurate", -1), 0.0);
        f.target().mainHandClass = "sword";
        f.target().dist = 3.5;
        ShieldUse su = new ShieldUse();
        f.next();
        su.tick(new SkillRun(su, null, Band.PARALLEL, 0, 0, null), f.ctx(mounts(3).get("shieldUse")), f);
        assertEquals(Button.HOLD, f.get(Channel.MOUSE_R), "拿剑时照举");
    }

    /** 负例（审计 #9）：把档 3 兵的跳跃卸力故意挂成档 1，同一套检查报出来 */
    @Test
    void misMountIsCaught() {
        Map<String, ProfParams> bad = new HashMap<>(mounts(3));
        bad.put("jumpReset", TierLerp.at(table("jumpReset"), 1));
        List<String> p = problems(bad, 3);
        assertFalse(p.isEmpty(), "mis-mount not caught");
        // 传错基本功（拿 sprintReset 的档去挂跳跃卸力）：档 1 的兵挂到档 3 的参数，同样报
        Map<String, Double> h = new HashMap<>(Map.of("tier.jumpReset", 1.0, "tier.sprintReset", 3.0));
        Map<String, ProfParams> wrongAtom = new HashMap<>(TechniqueMounts.of(reg, habit(h)));
        wrongAtom.put("jumpReset", TierLerp.at(table("jumpReset"), 3));
        assertFalse(problems(wrongAtom, 1).isEmpty(), "wrong atom not caught");
    }

    /** ② 暴击：实际 CritTiming.start 抽出的 delay（k − 满冷却）与起跳提前量，中位按插值后的分布；档 3 恒 0 / 7 */
    @Test
    void critStartDrawsTieredTiming() {
        f.snap.self.attackPerTick = 12.5f;
        f.habits.nums.put("crit.delayScale", 1.0);
        int full = io.github.noncontextual.playerecho.brain.core.Mechanics.ticksToReady(0f, 12.5f, 1f);
        CritTiming crit = new CritTiming(Fix.AIM);
        for (double x : new double[]{1, 2, 3, 2.4}) {
            ProfParams p = mounts(x).get("critTiming");
            Dist lead = p.dist("jumpLead"), delay = p.dist("cooldownDelay");
            double[] k = new double[N], rise = new double[N];
            f.rng = Rng.seeded((long) (x * 10));
            for (int i = 0; i < N; i++) {
                SkillContext ctx = new SkillContext(f.snap, null, p, f.habits, null, f.rng, 7);
                SkillRun r = crit.start(ctx);
                k[i] = crit.critK(r, ctx) - full;
                rise[i] = r.param("rise");
            }
            medianWithin(k, median(delay), "cooldownDelay @" + x);
            medianWithin(rise, Math.max(CritTiming.RISE_MIN, Math.min(CritTiming.RISE_MAX, median(lead))), "jumpLead @" + x);
            if (x == 3) {
                for (double v : k) assertEquals(0, v, 0.0, "档 3 满冷却即出手");
                for (double v : rise) assertEquals(7, v, 0.0);
            }
        }
        Dist d24 = mounts(2.4).get("critTiming").dist("cooldownDelay");
        assertTrue(d24 instanceof Dist.Quantiles q && Math.abs(new Dist.Quantiles(q.p(), q.q(), false).at(0.5) - 0.6) < 1e-12);
        Dist.Quantiles q1 = (Dist.Quantiles) mounts(1).get("critTiming").dist("cooldownDelay"), r1 = new Dist.Quantiles(q1.p(), q1.q(), false);
        assertEquals(4, r1.at(0.5), 1e-12);
        assertEquals(32.6, r1.at(0.75), 1e-9);
    }

    /** 审计 #3：暴击的出手时刻按此刻手上的武器算——开始时拿着斧（满冷却 20 tick），切回剑（12.5 tick、sinceSwing 归零）后按剑的冷却 */
    @Test
    void critKFollowsTheWeaponActuallySwung() {
        f.habits.nums.put("crit.delayScale", 1.0);
        ProfParams p = mounts(3).get("critTiming");
        CritTiming crit = new CritTiming(Fix.AIM);
        f.snap.self.attackPerTick = 20f;
        f.snap.self.sinceSwing = 5;
        SkillContext ctx = new SkillContext(f.snap, null, p, f.habits, null, f.rng, 7);
        SkillRun r = crit.start(ctx);
        assertEquals(20, crit.critK(r, ctx), "斧：满冷却 20、档 3 delay 0");
        f.snap.self.attackPerTick = 12.5f;
        f.snap.self.sinceSwing = 0;
        assertEquals(13, crit.critK(r, ctx), "切回剑：按剑的满冷却");
        assertEquals(13 - 1, crit.due(r, ctx));
    }

    /**
     * 协调者 10-31（矛 / 剑 / 斧 → 锤秒切的原版规则，AirSmash.waitCharge、ac_crit_2）：同 tick 切换（数字键 + 左键同一 tick）按切换前手上的武器结算蓄力——
     * 还没换到手时 critK 按此刻手上（来源）武器的满冷却等，到点时出手捆里同 tick 带切格；先切换的情形见上一条（按新武器、从切换那一 tick 数起）
     */
    @Test
    void critKSameTickSwapUsesSourceWeapon() {
        f.habits.nums.put("crit.delayScale", 1.0);
        ProfParams p = mounts(3).get("critTiming");
        CritTiming crit = new CritTiming(Fix.AIM);
        f.snap.self.attackPerTick = 20f;   // 手上是斧（来源武器），要出手的是剑
        f.snap.self.sinceSwing = 19;
        SkillContext ctx = new SkillContext(f.snap, null, p, f.habits, null, f.rng, 7);
        SkillRun r = crit.start(ctx);
        assertEquals(20, crit.critK(r, ctx), "按来源武器（斧）的满冷却");
        assertEquals(0, crit.due(r, ctx), "斧冷却满了：该出手，同 tick 的切格由服务端按斧结算");
    }

    /**
     * ② 疾跑重置：onset、dur 乘 resprintMedianTicks[档] / habitMedianTicks(8)——档 2 → 4（确定、不消耗随机数），档 1 → 8（加 N(0, 2)），档 3 → 4（不比档 2 慢）；
     * 作者 11-17 裁决（档 2 = 服务器剑斗 3–5 tick），原断言「档 2 恒等、档 1 乘 13 / 8」属规则淘汰。档 3（审计 #4）另把重疾跑截到**真正下一击**之前——
     * 疾跑出手后下一个出手技能（PlainHit，共用 NextHit）真正开始、定下 k，尾段在 k − wtapTicks − 1 之前按回疾跑
     */
    @Test
    void sprintResetTiered() {
        SprintHit s = new SprintHit(Fix.AIM, table("sprintHit"));
        f.snap.self.attackPerTick = 12.5f;
        SprintHit.Plan base = new SprintHit.Plan(false, false, 0, 4, 4);
        f.habits.nums.put("tier.sprintReset", 2.0);
        f.rng = Rng.seeded(5);
        Rng probe = Rng.seeded(5);
        SprintHit.Plan two = s.tiered(base, new SkillContext(f.snap, null, null, f.habits, null, f.rng, 7));
        assertEquals(2, two.onset());
        assertEquals(2, two.dur());
        assertEquals(4, two.resprintAt(), "档 2 resprintAt = 8 × 4 / 8");
        assertEquals(probe.nextDouble(), f.rng.nextDouble(), 0.0, "档 2 不消耗随机数");
        f.habits.nums.put("tier.sprintReset", 1.0);
        double[] d = new double[N];
        f.rng = Rng.seeded(6);
        for (int i = 0; i < N; i++) d[i] = s.tiered(base, new SkillContext(f.snap, null, null, f.habits, null, f.rng, 7)).resprintAt();
        medianWithin(d, 8, "档 1 resprintAt = (onset + dur) × 8 / 8，加 N(0, 2) 散度");
        Arrays.sort(d);
        assertTrue(d[N / 2] > two.resprintAt(), "档 1 慢于档 2");
        f.habits.nums.put("tier.sprintReset", 3.0);
        f.rng = Rng.seeded(9);
        probe = Rng.seeded(9);
        int three = s.tiered(base, new SkillContext(f.snap, null, null, f.habits, null, f.rng, 7)).resprintAt();
        assertEquals(4, three, "档 3 resprintAt = 8 × 4 / 8");
        assertTrue(three <= two.resprintAt(), "档 3 不比档 2 慢");
        assertEquals(probe.nextDouble(), f.rng.nextDouble(), 0.0, "档 3 不消耗随机数");
        SprintHit.Plan shift = new SprintHit.Plan(false, false, 0, 6, 8, SprintHit.Reset.SHIFT);
        f.habits.nums.put("tier.sprintReset", 3.0);
        assertSame(shift, s.tiered(shift, new SkillContext(f.snap, null, null, f.habits, null, Rng.seeded(7), 7)), "潜行 / 举盾重置不调");
        // 档 3：真正的下一击定下 k = 9 后，尾段把 onset 6 + dur 8 = 14 截到 9 − 3 − 1 = 5 之前
        assertEquals(5, SprintHit.capPlan(new SprintHit.Plan(false, false, 0, 6, 8), 9, 3).resprintAt());
        NextHit next = new NextHit();
        s.share(next);
        PlainHit plain = new PlainHit(Fix.AIM);
        plain.share(next);
        f.habits.dists.put("attack.clickK.sword", com.google.gson.JsonParser.parseString("{\"dist\":\"fixed\",\"v\":9}"));
        f.snap.inv.offhand = null;
        // 疾跑中出手，尾段计划（钉一个晚重疾跑的计划）走档 3
        SkillRun tail = s.tail().start(f.ctx(Fix.SPRINT));
        f.snap.self.sprinting = true;
        f.habits.nums.put("tap.noResetRate", 0.0);
        f.habits.dists.put("tap.releaseOnset", com.google.gson.JsonParser.parseString("{\"dist\":\"fixed\",\"v\":6}"));
        f.habits.dists.put("tap.releaseTicks", com.google.gson.JsonParser.parseString("{\"dist\":\"fixed\",\"v\":8}"));
        s.startTail(new SkillContext(f.snap, null, Fix.SPRINT, f.habits, null, Rng.seeded(8), 7));
        long strike = f.snap.tick;
        f.next();
        f.snap.report.attack = io.github.noncontextual.playerecho.brain.core.Snapshot.Outcome.EXECUTED;
        f.snap.report.hitEntity = true;
        s.tail().tick(tail, f.ctx(null), f);
        // 下一击真正开始（MainSlot 在确认后同 tick 重抽）：k = 9
        plain.start(f.ctx(Fix.NONE));
        assertEquals(9, next.k());
        int resprint = -1;
        boolean released = false;
        for (int t = 2; t <= 20 && resprint < 0; t++) {
            f.next();
            f.snap.self.sprinting = !released;
            s.tail().tick(tail, f.ctx(null), f);
            boolean on = Boolean.TRUE.equals(f.get(Channel.SPRINT)) && f.get(Channel.MOVE_PLANAR) != null;
            if (!on) released = true;
            else if (released) resprint = (int) (f.snap.tick - strike);
        }
        assertTrue(resprint >= 0 && resprint <= 9 - 3 - 1, "按回疾跑在 tick " + resprint + "，下一击 k = 9 的 wtap 窗口之前");
    }

    /** ③ 档 2 锚点与作者数据同源 */
    @Test
    void tierTwoAnchorsAreOwnerData() {
        var c2 = reg.skill("critTiming").json.getAsJsonObject("tiers").getAsJsonObject("2").getAsJsonObject("cooldownDelay");
        assertEquals(139, c2.get("n").getAsInt());
        assertEquals(0, c2.get("p25").getAsDouble());
        assertEquals(1, c2.get("p50").getAsDouble());
        assertEquals(12, c2.get("p75").getAsDouble());
        var s2 = reg.skill("sprintHit").json.getAsJsonObject("tiers").getAsJsonObject("2");
        // 作者 11-17 裁决：档 2 = 服务器剑斗 4 tick，陪练中位 8（n = 282）下放档 1、留作缩放基准；原断言「档 2 = 8、evidence 含 282」属规则淘汰
        assertEquals(4, s2.get("resprintMedianTicks").getAsDouble());
        assertEquals(8, s2.get("habitMedianTicks").getAsDouble());
        assertTrue(s2.get("resprintEvidence").getAsString().contains("11-17"));
        var s1 = reg.skill("sprintHit").json.getAsJsonObject("tiers").getAsJsonObject("1");
        assertEquals(8, s1.get("resprintMedianTicks").getAsDouble());
    }

    /** 审计 #8：显式档 0 = 不会，挂载为 null、门控为假（由 tier0Fallback 的 plainHit 顶上），没有档位键时取最高档 */
    @Test
    void tierZeroIsCannotNotLegacy() {
        Map<String, ProfParams> zero = mounts(0);
        for (String id : TechniqueMounts.SKILLS) assertNull(zero.get(id), id + " tier 0");
        assertEquals("plainHit", reg.skill("critTiming").json.get("tier0Fallback").getAsString());
        assertFalse(new CritTiming(Fix.AIM).ready(f.ctx(zero.get("critTiming"))), "档 0 跳劈门控为假");
        assertFalse(new SprintHit(Fix.AIM).ready(f.ctx(zero.get("sprintHit"))));
        assertTrue(new PlainHit(Fix.AIM).ready(f.ctx(Fix.NONE)), "plainHit 顶上");
        Map<String, ProfParams> legacy = TechniqueMounts.of(reg, habit(Map.of()));
        for (String id : TechniqueMounts.SKILLS) assertSame(reg.skill(id).tier(String.valueOf(reg.skill(id).maxTier)), legacy.get(id), id + " no tier key -> top tier");
    }

    @Test
    void mountsUseTheSuppliedRegistryAcrossReload(@org.junit.jupiter.api.io.TempDir Path dir) throws Exception {
        var base = ContentRegistry.classpath();
        var h = habit(Map.of("tier.jumpCrit", 0.0, "tier.swing", 2.0));
        var skill = reg.skill("critTiming").json.deepCopy();
        skill.getAsJsonArray("keyAtoms").set(0, new com.google.gson.JsonPrimitive("swing"));
        Files.createDirectories(dir.resolve("skills"));
        Files.writeString(dir.resolve("skills/critTiming.json"), skill.toString());
        try {
            assertEquals(0, Proficiency.optionTier(h, "critTiming"));
            assertEquals(List.of(), ContentRegistry.reload(ContentRegistry.overlay(dir, base)));
            assertEquals(2, Proficiency.optionTier(h, "critTiming"));
            assertNotNull(TechniqueMounts.mount(ContentRegistry.get(), h, "critTiming"));
            assertNull(TechniqueMounts.mount(reg, h, "critTiming"), "the old table still uses jumpCrit");
        } finally {
            assertEquals(List.of(), ContentRegistry.reload(base));
        }
        assertEquals(0, Proficiency.optionTier(h, "critTiming"));
    }

    /** 审计 #7：选项档读技能文件的 keyAtoms / maxTier；真实兵的挂载用同一个基本功 */
    @Test
    void keyAtomsAndMaxTierComeFromSkillFiles() {
        assertEquals(List.of("jumpCrit"), Proficiency.atoms("critTiming"));
        assertEquals(List.of("swing"), Proficiency.atoms("plainHit"));
        ResolvedProfile p = UnitDraw.unit(reg, "soldier", Rng.seeded(3), 3).profile();
        assertEquals(Math.min(1, Proficiency.tier(p, "swing")), Proficiency.optionTier(p, "plainHit"), "plainHit maxTier 1 读 plainHit.json");
        assertEquals(reg.skill("plainHit").maxTier, 1);
    }
}
