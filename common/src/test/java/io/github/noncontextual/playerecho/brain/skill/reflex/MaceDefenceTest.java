package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.Arbiter;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.GroundSpot;
import io.github.noncontextual.playerecho.brain.core.MaceWatch;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.assign.ChoiceDraw;
import io.github.noncontextual.playerecho.brain.assign.DefenceDraw;
import io.github.noncontextual.playerecho.brain.assign.DescendDraw;
import io.github.noncontextual.playerecho.brain.assign.GaitDraw;
import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.DiveSim;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.data.SkillDef;
import io.github.noncontextual.playerecho.brain.data.TierDistribution;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 防锤决策（design/mace_defence_drift_design.md A3–A5）：AC-MDEF-6 / 7 / 9 / 11 的单元部分与可行性筛选 */
class MaceDefenceTest {
    @Test
    void fallingDefenderTracksHammerBelowFeet() {
        var prof = soldier(3);
        pin(prof, 1, 0, 3);
        Snapshot s = self(20, 12, 16);
        s.self.onGround = false;
        s.self.pos = new Vec3(0, 40, 0);
        s.self.eye = new Vec3(0, 41.62, 0);
        s.self.vel = new Vec3(0, -1, 0);
        s.mace.groundY = 0;
        var v = new Snapshot.ThreatView();
        v.id = 5;
        v.visible = true;
        v.mainHandClass = "mace";
        v.pos = new Vec3(1, 36, 0);
        v.vel = new Vec3(0, -1, 0);
        s.threats.add(v);
        var log = new Out();
        var defence = skill(prof, new Dist.Fixed(2), log);
        var run = new SkillRun(defence, null, Band.REFLEX, 0, 0, null);
        defence.tick(run, new SkillContext(s, null, null, prof, null, Rng.seeded(3)), i -> {});
        assertEquals(s.tick, log.latched);
        assertNotNull(io.github.noncontextual.playerecho.brain.core.BurstThreat.smash(s, v, s.self.pos, s.self.vel, false));
    }

    static ResolvedProfile soldier(long seed) {
        ContentRegistry reg = ContentRegistry.get();
        var spec = TierDistribution.skillSpec(reg);
        HabitDraw.Result r = ChoiceDraw.draw(DefenceDraw.apply(GaitDraw.draw(DescendDraw.draw(HabitDraw.draw(reg.unit("null", null), Rng.seeded(seed), spec, seed),
                Rng.seeded(seed ^ DescendDraw.SEED)), Rng.seeded(seed ^ GaitDraw.SEED))), seed);
        return r.profile();
    }

    /** 一段俯冲的结果 */
    static final class Out implements MaceDefence.Listener {
        long latched = -1, decided = -1, acted = -1, frame = -1;
        int r;
        MaceDefence.Choice choice, lastChoice;
        boolean totem;
        double damage;
        final List<String> trace = new ArrayList<>();
        final List<Intent> intents = new ArrayList<>();

        @Override
        public void latched(long tick, int r, long frame) {
            if (latched < 0) {
                latched = tick;
                this.r = r;
                this.frame = frame;
            }
        }

        @Override
        public void decided(long tick, MaceDefence.Choice c, boolean totem, double damage, int eta) {
            if (decided < 0) {
                decided = tick;
                choice = c;
                this.totem = totem;
                this.damage = damage;
            }
        }

        @Override
        public void acted(long tick, MaceDefence.Choice c) {
            if (acted < 0) acted = tick;
        }
    }

    /** 我站在原点（满血、给定护甲）、副手盾、快捷栏 3 号格有图腾 */
    static Snapshot self(double armor, double toughness, double epf) {
        Snapshot s = new Snapshot();
        s.self.pos = Vec3.ZERO;
        s.self.eye = new Vec3(0, 1.62, 0);
        s.self.onGround = true;
        s.self.hp = 20;
        s.self.armor = (float) armor;
        s.self.toughness = (float) toughness;
        s.self.protEpf = (float) epf;
        s.inv.offhand = ItemIds.SHIELD;
        s.inv.slots.put(ItemIds.TOTEM, 3);
        s.inv.selected = 0;
        return s;
    }

    /** 身边有一名正在对打的对手（地面、触及内）：应对锤的那几 tick 少打出的伤害才有分量（UTIL1211） */
    static Snapshot engaged(Snapshot s) {
        s.inv.heldDamage = s.inv.bestMeleeDmg = 8f;
        s.inv.bestMeleeCd = 12.5f;
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.id = 900;
        e.visible = e.inReach = true;
        e.dist = 2.5;
        e.reachDist = 2.2;
        e.pos = new Vec3(2.5, 0, 0);
        e.eye = new Vec3(2.5, 1.62, 0);
        e.onGround = true;
        s.targets.add(e);
        return s;
    }

    static MaceDefence skill(ResolvedProfile prof, Dist judge, Out out) {
        SkillDef d = ContentRegistry.get().skill("maceDefence");
        return new MaceDefence(judge, a -> Math.max(1, (int) Math.round(a / 30.0)), t -> d.tier(String.valueOf(t)), prof, out);
    }

    /** 跑一段：每 tick 把 sim 的视图放进快照；before 可以在每 tick 改视图（模拟切斧等） */
    static Out dive(ResolvedProfile prof, Snapshot s, DiveSim sim, Dist judge, Rng rng, java.util.function.BiConsumer<Integer, Snapshot.ThreatView> before) {
        Out out = new Out();
        MaceDefence md = skill(prof, judge, out);
        SkillRun run = new SkillRun(md, null, Band.REFLEX, 0, 0, null);
        SkillContext c = new SkillContext(s, null, null, prof, null, rng);
        for (int t = sim.delay; t - sim.delay < sim.frames() + 6; t++) {
            s.tick = t;
            s.threats.clear();
            Snapshot.ThreatView v = sim.view(t);
            if (v != null) {
                if (before != null) before.accept(t, v);
                s.threats.add(v);
            }
            List<Intent> tickIntents = new ArrayList<>();
            md.tick(run, c, tickIntents::add);
            out.intents.addAll(tickIntents);
            for (Intent i : tickIntents) out.trace.add(t + ":" + i.band() + "/" + i.subPriority() + i.channels() + values(i));
            if (md.choice() != MaceDefence.Choice.NONE) out.lastChoice = md.choice();
        }
        return out;
    }

    private static String values(Intent i) {
        StringBuilder b = new StringBuilder();
        for (Channel ch : i.channels()) b.append(ch).append('=').append(i.get(ch)).append(';');
        return b.toString();
    }

    static void pin(ResolvedProfile p, double shield, double sidestep, int tier) {
        p.override("maceDef.response.shield", shield);
        p.override("maceDef.response.sidestep", sidestep);
        p.override("tier.maceDefence", tier);
        p.override("maceDef.mainTotemUse", 0);
    }

    /** 从 dist 格外起跳、落向原点的弹道（有接触） */
    static DiveSim lob(double dist, double vy) {
        for (double vh = 0.05; vh < 1.2; vh += 0.01) {
            DiveSim sim = DiveSim.ballistic(dist, 0, -vh, vy, 0);
            if (sim.contact >= 0 && Math.abs(sim.states.get(sim.contact).x()) < 1.2) return sim;
        }
        throw new AssertionError("no lob for dist " + dist);
    }

    /** AC-MDEF-6：首个动作 − 威胁首次成立 = 本次 r_judge；首个动作 − 威胁所在视图帧 ≥ 3（≤ 2 的次数 = 0）；n = 120 */
    @Test
    void ac_mdef_6_reactionNotInstant() {
        Dist judge = ContentRegistry.get().skill("reaction").tier("3").dist("judge");
        int n = 0, exact = 0, instant = 0;
        for (long seed = 0; seed < 120; seed++) {
            ResolvedProfile p = soldier(seed);
            pin(p, 1, 0, 3);
            Out o = dive(p, self(15, 2, 4), lob(4 + seed % 4, 1.4), judge, Rng.seeded(seed), null);
            if (o.acted < 0) continue;
            n++;
            if (o.acted - o.latched == o.r) exact++;
            if (o.acted - o.frame <= 2) instant++;
        }
        System.out.printf("AC-MDEF-6 responses=%d exact=%d instant=%d%n", n, exact, instant);
        assertTrue(n >= 100, "responses " + n);
        assertEquals(n, exact, "first action - latch == r_judge");
        assertEquals(0, instant, "first action within 2 ticks of the observed frame");
    }

    /**
     * AC-MDEF-7 单元部分：①同一快照序列（快照里本来没有对方的真实 fallDistance、附魔种类、背包、血量）→ 1,000 个种子 trace 逐项相同；
     * ②看不见（隔墙 / 仅名牌）的持锤者 → 响应 0（20 次）；③首次看见已在下落中途 → fallEst &lt; 真值（DiveForecastTest 同测）
     */
    @Test
    void ac_mdef_7_noLeak() {
        Dist judge = ContentRegistry.get().skill("reaction").tier("2").dist("judge");
        ResolvedProfile p = soldier(7);
        p.override("tier.maceDefence", 3);
        for (long seed = 0; seed < 1000; seed++) {
            DiveSim sim = lob(3 + seed % 5, 1.2 + (seed % 7) * 0.1);
            Out a = dive(p, self(15, 2, 4), sim, judge, Rng.seeded(seed), null);
            Out b = dive(p, self(15, 2, 4), sim, judge, Rng.seeded(seed), null);
            assertEquals(a.trace, b.trace, "seed " + seed);
        }
        for (long seed = 0; seed < 20; seed++) {
            DiveSim sim = lob(4, 1.4);
            sim.visibleFrom = 1 << 20;
            Out o = dive(p, self(15, 2, 4), sim, judge, Rng.seeded(seed), null);
            assertTrue(o.intents.isEmpty(), "unseen diver produced " + o.trace);
            assertEquals(-1, o.latched);
        }
    }

    /**
     * AC-MDEF-9 单元部分：身边有对手时，Ê（含致死风险）不多于应对那几 tick 少打出的伤害 → ignore、不提交任何 Intent（UTIL1211 取代 ignoreFrac）；
     * 密度 V 致死高度 → 提交 REFLEX / ESCAPE 捆。
     * 原文前提"满下界合金保护 IV、无附魔 6 格 Ê &lt; 0.15·hp"按 A2 公式不成立（Ê ≈ 6.3 HP &gt; 3），见 AC.md AC-MDEF-9；
     * 这里同甲加抗性 III（×0.4）使前提成立后测规则本身
     */
    @Test
    void ac_mdef_9_ignoreLight() {
        Dist judge = ContentRegistry.get().skill("reaction").tier("3").dist("judge");
        // 原文场景（part 8 更正前提）：满下界合金保护 IV、无附魔、约 6 格下落的弹道；Ê 照报并要求落在 [6, 7)（原文前提的量级，< 0.35 × 20）
        DiveSim six = null;
        for (double vy = 0.6; vy < 2.0 && six == null; vy += 0.01) {
            DiveSim sim = lob(4, vy);
            double fall = sim.fallAtContact();
            if (fall >= 5.9 && fall <= 6.3) six = sim;
        }
        assertNotNull(six, "no ~6-block lob");
        double e6 = io.github.noncontextual.playerecho.brain.core.DiveForecast.maceDamage(six.fallAtContact(), 0, 0, 20, 12, 16, -1);
        System.out.printf("AC-MDEF-9 premise: plain mace fall=%.2f vs full netherite prot IV = %.2f HP (0.35 x 20 = 7; old 0.15 x 20 = 3)%n", six.fallAtContact(), e6);
        assertTrue(e6 >= 6 && e6 < 7, "premise " + e6);
        int light = 0, defended = 0;
        for (long seed = 0; seed < 30; seed++) {
            ResolvedProfile p = soldier(seed);
            pin(p, 0.35, 0.5, 3);
            // 一下 6 点多的血、身边正有人可打：换血比停手举盾划算
            Out o = dive(p, engaged(self(20, 12, 16)), six, judge, Rng.seeded(seed), null);
            if (o.lastChoice != MaceDefence.Choice.IGNORE && !o.intents.isEmpty()) light++;
            DiveSim heavy = lob(5, 2.0);
            heavy.glint = true;
            Out h = dive(p, engaged(self(20, 12, 16)), heavy, judge, Rng.seeded(seed), null);
            boolean bundle = h.intents.stream().anyMatch(i -> i.band() == Band.REFLEX || i.band() == Band.ESCAPE);
            if (h.choice != MaceDefence.Choice.IGNORE && bundle) defended++;
        }
        System.out.printf("AC-MDEF-9 light defended=%d/30 heavy defended=%d/30%n", light, defended);
        assertEquals(0, light);
        assertEquals(30, defended);
    }

    /** ATTN1211：屏幕上别的看得见的敌人越多，认出锤手越慢（约 0.5 tick / 项）；锤手自己与看不见的不算 */
    @Test
    void crowdSlowsNoticingTheDiver() {
        Snapshot s = self(20, 12, 16);
        assertEquals(0, MaceDefence.search(s, 1));
        for (int i = 0; i < 6; i++) {
            Snapshot.EnemyView e = new Snapshot.EnemyView();
            e.id = 10 + i;
            e.visible = i < 4;
            s.targets.add(e);
        }
        Snapshot.EnemyView diver = new Snapshot.EnemyView();
        diver.id = 1;
        diver.visible = true;
        s.targets.add(diver);
        assertEquals(2, MaceDefence.search(s, 1));
    }

    /**
     * AC-MDEF-11 单元部分：300 tick 前看见他拿斧：档 3 把破盾的比例折进去照样选盾；档 2（200）选盾（盾钉成唯一）。
     * 已举盾的档 3 兵看到他切出斧：r_judge 后转侧闪或松盾，1,000 次中 ≥ 0.8
     */
    @Test
    void ac_mdef_11_axeMemory() {
        Dist judge = ContentRegistry.get().skill("reaction").tier("3").dist("judge");
        int t3shield = 0, t2shield = 0, n = 40;
        for (long seed = 0; seed < n; seed++) {
            for (int tier = 2; tier <= 3; tier++) {
                ResolvedProfile p = soldier(seed);
                pin(p, 1, 0.0001, tier);
                Out out = new Out();
                MaceDefence md = skill(p, judge, out);
                Snapshot s = self(15, 2, 4);
                SkillRun run = new SkillRun(md, null, Band.REFLEX, 0, 0, null);
                SkillContext c = new SkillContext(s, null, null, p, null, Rng.seeded(seed));
                DiveSim sim = lob(4, 1.4);
                // 先在地上被看见拿斧（t = 0），300 tick 后起跳
                Snapshot.ThreatView axe = sim.view(sim.delay);
                axe.mainHandClass = "axe";
                axe.onGround = true;
                s.tick = 0;
                s.threats.add(axe);
                md.tick(run, c, i -> {});
                for (int t = sim.delay; t - sim.delay < sim.frames() + 4; t++) {
                    s.tick = t + 300;
                    s.threats.clear();
                    Snapshot.ThreatView v = sim.view(t);
                    if (v == null) continue;
                    v.frame += 300;
                    s.threats.add(v);
                    md.tick(run, c, i -> {});
                }
                if (out.choice == MaceDefence.Choice.SHIELD) {
                    if (tier == 3) t3shield++;
                    else t2shield++;
                }
            }
        }
        System.out.printf("AC-MDEF-11 shield after axe 300 ticks ago: tier3=%d/%d tier2=%d/%d%n", t3shield, n, t2shield, n);
        assertTrue(t3shield >= 0.8 * n, "tier 3 weighs the broken-shield share and still shields " + t3shield);
        assertTrue(t2shield >= 0.8 * n, "tier 2 still shields " + t2shield);
        int switched = 0, shielded = 0;
        for (long seed = 0; seed < 1000; seed++) {
            ResolvedProfile p = soldier(seed % 50);
            pin(p, 1, 0.0001, 3);
            DiveSim sim = lob(5, 1.6);
            long[] decideAt = {-1};
            Out o = dive(p, self(15, 2, 4), sim, judge, Rng.seeded(seed), (t, v) -> {
                if (decideAt[0] >= 0 && t >= decideAt[0] + 1) v.mainHandClass = "axe";
            });
            // 第二遍：知道决策 tick 后从下一 tick 起切斧
            if (o.choice != MaceDefence.Choice.SHIELD) continue;
            decideAt[0] = o.decided;
            Out q = dive(p, self(15, 2, 4), sim, judge, Rng.seeded(seed), (t, v) -> {
                if (t >= decideAt[0] + 1) v.mainHandClass = "axe";
            });
            shielded++;
            boolean released = q.intents.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == io.github.noncontextual.playerecho.brain.core.Button.RELEASE);
            if (q.lastChoice != MaceDefence.Choice.SHIELD || released) switched++;
        }
        System.out.printf("AC-MDEF-11 axe mid-dive: switched/released %d/%d%n", switched, shielded);
        assertTrue(shielded >= 500, "shield chosen " + shielded);
        assertTrue(switched >= 0.8 * shielded, "switched " + switched + "/" + shielded);
    }

    /** part 9：7 格外、14 格高悬停 hover 帧后以 vx −0.76（AC-MDEF-3 / 4 GameTest 的弹道）落向原点 */
    static DiveSim hoverDive(int hover) { return hoverDive(hover, 7, 14, -0.76); }

    static DiveSim hoverDive(int hover, double away, double up, double speed) {
        DiveSim sim = new DiveSim();
        DiveForecast.Body b = new DiveForecast.Body(away, up, 0, 0, 0, 0);
        for (int k = 0; k < hover; k++) {
            sim.states.add(b);
            sim.gliding.add(false);
            sim.fall.add(0.0);
        }
        b = b.withVel(speed, 0, 0);
        double f = 0;
        for (int k = 1; k <= 60; k++) {
            DiveForecast.Body n = DiveForecast.ballisticStep(b);
            if (n.y() < b.y()) f += b.y() - n.y();
            b = n;
            sim.states.add(b);
            sim.gliding.add(false);
            sim.fall.add(f);
            if (b.y() <= 0) break;
            if (sim.contact < 0 && f > DiveForecast.MIN_FALL && DiveForecast.eyeToBox(b.x(), b.y() + DiveForecast.EYE, b.z(), 0, 0, 0) <= DiveForecast.REACH)
                sim.contact = sim.states.size() - 1;
        }
        return sim;
    }

    /**
     * AC-MDEF-3 / 4 单元部分（part 9 读起手）：悬停的持锤者，档 3 在开始下落之前就决策（盾 / 侧闪钉成唯一时都选上），
     * 盾在真实接触帧之前 ≥ BLOCK_DELAY tick 按下；档 2 在看到下落之前不认威胁。n = 40 种子 / 项
     */
    @Test
    void ac_mdef_3_4_setupBeforeDrop() {
        int hover = 30, n = 40;
        int t3shield = 0, t3early = 0, t3raised = 0, t3side = 0, t2late = 0;
        for (long seed = 0; seed < n; seed++) {
            Dist judge = ContentRegistry.get().skill("reaction").tier("3").dist("judge");
            DiveSim sim = hoverDive(hover);
            int releaseSeen = hover + sim.delay;
            ResolvedProfile p = soldier(seed);
            pin(p, 1, 0, 3);
            Out o = dive(p, self(15, 2, 4), sim, judge, Rng.seeded(seed), null);
            if (o.choice == MaceDefence.Choice.SHIELD) t3shield++;
            if (o.decided >= 0 && o.decided < releaseSeen) t3early++;
            int firstHold = -1;
            for (String tr : o.trace)
                if (tr.contains("MOUSE_R=HOLD")) {
                    firstHold = Integer.parseInt(tr.substring(0, tr.indexOf(':')));
                    break;
                }
            if (firstHold >= 0 && firstHold + MaceDefence.BLOCK_DELAY <= sim.contact) t3raised++;
            ResolvedProfile q = soldier(seed);
            pin(q, 0, 1, 3);
            Out side = dive(q, self(15, 2, 4), hoverDive(hover, 3, 14, 0), judge, Rng.seeded(seed), null);
            if (side.choice == MaceDefence.Choice.SIDESTEP && side.decided < releaseSeen) t3side++;
            ResolvedProfile r2 = soldier(seed);
            pin(r2, 1, 0, 2);
            Out t2 = dive(r2, self(15, 2, 4), hoverDive(hover), ContentRegistry.get().skill("reaction").tier("2").dist("judge"), Rng.seeded(seed), null);
            if (t2.latched < 0 || t2.latched >= releaseSeen) t2late++;
        }
        System.out.printf("AC-MDEF-3/4 setup: tier3 shield=%d decided-before-drop=%d raised-in-time=%d sidestep-before-drop=%d; tier2 not-before-drop=%d (n=%d)%n",
                t3shield, t3early, t3raised, t3side, t2late, n);
        assertEquals(n, t3shield);
        assertEquals(n, t3early);
        assertEquals(n, t3raised);
        assertEquals(n, t3side);
        assertEquals(n, t2late);
    }

    @Test
    void theSameDropChoosesTheReadyShieldOrTheRescueSlot() {
        ResolvedProfile p = soldier(12);
        pin(p, 1, 0, 3);
        p.override("maceShield.use", 2);
        p.override("maceDef.mainTotemUse", 1);
        DiveSim sim = MaceShieldTest.drop(0.6, 20);
        sim.glint = true;
        Snapshot s = self(0, 0, 0);
        s.idle.spots = (x, y, z) -> false;
        s.inv.offhand = null;
        s.inv.slots.put(ItemIds.SHIELD, MaceShieldTest.SLOT);
        var ready = MaceShieldTest.run(p, s, sim, new Dist.Fixed(2), 12, null);
        assertTrue(ready.firstHold >= 0 && ready.firstHold + MaceDefence.BLOCK_DELAY <= sim.contact);
        for (var tick : ready.ticks) {
            if (tick.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.HOLD))
                assertFalse(tick.stream().anyMatch(i -> new HotbarSlot(3).equals(i.get(Channel.HOTBAR))));
        }
        s.inv.selected = 0;
        s.self.itemCooldowns.put(ItemIds.SHIELD, 20);
        var broken = MaceShieldTest.run(p, s, sim, new Dist.Fixed(2), 12, null);
        assertTrue(broken.out.totem);
        assertEquals(-1, broken.firstHold);
        assertTrue(broken.ticks.get((int) broken.out.decided).stream()
                .anyMatch(i -> i.urgentHand && new HotbarSlot(3).equals(i.get(Channel.HOTBAR))));
        s.inv.selected = 0;
        s.inv.slots.remove(ItemIds.TOTEM);
        s.inv.packSlots.put(ItemIds.TOTEM, 12);
        var packed = MaceShieldTest.run(p, s, sim, new Dist.Fixed(2), 12, null);
        assertFalse(packed.out.totem);
        assertTrue(packed.ticks.stream().flatMap(List::stream).noneMatch(i -> i.urgentHand));
    }

    @Test
    void onlyResidualDamageCanPayForGivingUpTheWeapon() {
        Snapshot s = self(0, 0, 0);
        ResolvedProfile p = soldier(12);
        p.override("maceDef.mainTotemUse", 1);
        double damage = s.self.hp;
        var e = new MaceDefence.Eval(new MaceWatch(5), new Snapshot.ThreatView(), DiveForecast.Forecast.NONE, 0);
        var hand = DefenceHands.main(s, p, e, damage, 1, 0, 1);
        double bare = DefenceHands.hit(s, damage, 1);
        assertTrue(DefenceHands.hit(s, damage * 4, 1) <= damage + NeedValue.DEATH);
        double saved = (NeedValue.death(damage, damage) - NeedValue.death(0, damage))
                * (NeedValue.DEATH - NeedValue.cost(s, ItemIds.TOTEM));
        assertEquals(saved, hand.saved(), 1e-9);
        var cost = new java.util.HashMap<String, Double>();
        cost.put("shield", bare);
        assertFalse(hand.offer(cost, "shield", 0, 0));
        assertFalse(hand.offer(cost, "shield", 1 / saved, 0));
        assertEquals(bare, cost.get("shield"), 1e-9);
        assertTrue(hand.offer(cost, "shield", 2 / saved, 0));
        assertEquals(bare - 1, cost.get("shield"), 1e-9);
        s.inv.offhand = ItemIds.TOTEM;
        assertEquals(bare - saved, DefenceHands.hit(s, damage, 1), 1e-9);
        assertFalse(DefenceHands.main(s, p, e, damage, 1, 0, 0).offer(cost, "shield", 1, 0));
        s.inv.offhand = ItemIds.SHIELD;
        s.self.absorption = 20;
        assertFalse(DefenceHands.main(s, p, e, damage, 1, 0, 1).offer(cost, "shield", 1, 0));

        // LATEGUARD1228
        engaged(s);
        s.self.absorption = 0;
        s.target().inReach = false;
        int held = e.totemTicks(8);
        var late = DefenceHands.main(s, p, e, damage, 1, held, 1);
        assertEquals(held + 1, late.occupied(), 1e-9);
        assertFalse(late.offer(cost, "shield", 4 / saved, 0));
        for (var move : List.of("shield", "sidestep")) {
            cost.put(move, bare + 8);
            assertTrue(late.offer(cost, move, 4 / saved, 8));
            assertEquals(bare + late.occupied() - 4, cost.get(move), 1e-9);
        }
    }

    @Test
    void takingOverAnAlreadyRaisedShieldKeepsUsingItBeforeContact() {
        var p = soldier(12);
        pin(p, 1, 0, 3);
        var s = self(0, 0, 0);
        s.idle.spots = (x, y, z) -> false;
        s.mace.carries = true;
        s.self.yaw = -90;
        s.self.usingItem = true;
        s.self.activeItem = ItemIds.SHIELD;
        s.self.useTicks = Arbiter.SHIELD_HOLD;
        var sim = MaceShieldTest.drop(0.6, 20);
        sim.glint = true;
        var md = skill(p, new Dist.Fixed(2), new Out());
        var c = new SkillContext(s, null, null, p, null, Rng.seeded(12));
        var run = md.start(c);
        var arbiter = new Arbiter();
        var intents = new ArrayList<Intent>();
        for (int t = sim.delay; t < sim.contact; t++) {
            s.tick = t;
            s.threats.clear();
            s.threats.add(sim.view(t));
            intents.clear();
            md.tick(run, c, intents::add);
            if (md.choice() != MaceDefence.Choice.SHIELD) continue;
            arbiter.resolve(t, intents, List.of(), true);
            assertEquals(Button.HOLD, arbiter.get(Channel.MOUSE_R));
            assertNotNull(arbiter.get(Channel.LOOK));
            return;
        }
        fail("no shield decision before contact");
    }

    @Test
    void offhandShieldAndMainTotemCanBothWinAndTheSlotIsRechecked() {
        ResolvedProfile p = soldier(12);
        pin(p, 1, 0, 3);
        p.override("maceDef.mainTotemUse", 1);
        Snapshot s = self(0, 0, 0);
        s.idle.spots = (x, y, z) -> false;
        DiveSim sim = MaceShieldTest.drop(0.6, 20);
        sim.glint = true;
        var log = new Out();
        var md = skill(p, new Dist.Fixed(2), log);
        var run = new SkillRun(md, null, Band.REFLEX, 0, 0, null);
        var c = new SkillContext(s, null, null, p, null, Rng.seeded(12));
        var history = new MaceWatch(sim.id);
        var prior = sim.view(sim.delay);
        for (int i = 0; i < 2; i++) {
            prior.onGround = false;
            prior.mainHandClass = "mace";
            history.update(prior, -6 + i * 3, true);
            if (i == 0) prior.mainHandClass = "axe";
            history.update(prior, -5 + i * 3, true);
            prior.onGround = true;
            history.update(prior, -4 + i * 3, true);
        }
        assertEquals(0.5, history.breakRisk());
        md.watches.put(sim.id, history);
        var arbiter = new Arbiter();
        var intents = new ArrayList<Intent>();
        for (int t = sim.delay; t <= sim.contact; t++) {
            s.tick = t;
            s.threats.clear();
            s.threats.add(sim.view(t));
            intents.clear();
            md.tick(run, c, intents::add);
            arbiter.resolve(t, intents, List.of());
            if (arbiter.get(Channel.MOUSE_R) == Button.HOLD) break;
        }
        assertEquals(Button.HOLD, arbiter.get(Channel.MOUSE_R));
        assertEquals(new HotbarSlot(3), arbiter.get(Channel.HOTBAR));
        assertTrue(md.totem);
        s.inv.selected = 3;
        s.inv.hotbarItems[3] = ItemIds.TOTEM;
        arbiter.hotbar(3, key -> key instanceof HotbarSlot h ? h.slot() : OffhandSwap.F.equals(key) ? Arbiter.HOTBAR_F : -1);
        s.tick++;
        intents.clear();
        var swap = new OffhandSwap(new Dist.Fixed(0));
        var panic = new TotemSwap(swap);
        swap.step(c, ItemIds.TOTEM, 3, panic.start(c), Band.REFLEX, true, intents::add);
        var request = intents.getFirst();
        assertEquals(OffhandSwap.F, request.get(Channel.HOTBAR));
        md.actions.act(null, s, md.params(p), run, intents::add, s.tick);
        arbiter.resolve(s.tick, intents, List.of());
        assertEquals("hotbar", request.denyReason);
        assertEquals(Button.HOLD, arbiter.get(Channel.MOUSE_R));
        assertEquals(new HotbarSlot(3), arbiter.get(Channel.HOTBAR));
        md.choice = MaceDefence.Choice.SIDESTEP;
        md.shortStep = new MaceEvade.Step(new GroundSpot(Vec3.ZERO, 2), 0, 0.5, 0);
        intents.clear();
        md.actions.act(null, s, md.params(p), run, intents::add, ++s.tick);
        arbiter.resolve(s.tick, intents, List.of());
        assertEquals(new HotbarSlot(3), arbiter.get(Channel.HOTBAR));
        assertTrue(intents.stream().anyMatch(i -> i.has(Channel.MOVE_PLANAR)));
        s.inv.slots.remove(ItemIds.TOTEM);
        s.inv.hotbarItems[3] = null;
        intents.clear();
        md.actions.act(null, s, md.params(p), run, intents::add, ++s.tick);
        assertFalse(md.totem);
        assertTrue(intents.stream().noneMatch(i -> i.has(Channel.HOTBAR)));
    }

    /** 可行性：副手没盾 → 从不选盾；脚下不安全 → 从不侧闪；致死 + mainTotemUse = 1 → 交 REFLEX 的图腾格捆 */
    @Test
    void feasibilityAndTotemLayer() {
        Dist judge = new Dist.Fixed(2);
        for (long seed = 0; seed < 50; seed++) {
            ResolvedProfile p = soldier(seed);
            pin(p, 0.35, 0.5, 3);
            Snapshot noShield = self(15, 2, 4);
            noShield.inv.offhand = null;
            Out o = dive(p, noShield, lob(4, 1.4), judge, Rng.seeded(seed), null);
            assertNotEquals(MaceDefence.Choice.SHIELD, o.choice);
            Snapshot cliff = self(15, 2, 4);
            cliff.idle.spots = (x, y, z) -> false;
            Out q = dive(p, cliff, lob(4, 1.4), judge, Rng.seeded(seed), null);
            assertNotEquals(MaceDefence.Choice.SIDESTEP, q.choice);
            p.override("maceDef.mainTotemUse", 1);
            DiveSim lethal = lob(5, 2.0);
            lethal.glint = true;
            Snapshot exposed = self(0, 0, 0);
            exposed.inv.offhand = null;
            exposed.idle.spots = (x, y, z) -> false;
            Out t = dive(p, exposed, lethal, judge, Rng.seeded(seed), null);
            assertTrue(t.totem, "lethal dive did not open the main-hand totem, damage " + t.damage);
            assertTrue(t.intents.stream().anyMatch(i -> i.get(Channel.HOTBAR) instanceof HotbarSlot h && h.slot() == 3 && i.band() == Band.REFLEX));
        }
    }
}
