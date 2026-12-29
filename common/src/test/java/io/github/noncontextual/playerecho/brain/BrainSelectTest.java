package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.MountRole;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.SituationLayer;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.style.Approach;
import io.github.noncontextual.playerecho.brain.skill.style.AttackRoster;
import io.github.noncontextual.playerecho.brain.skill.style.CritStyle;
import io.github.noncontextual.playerecho.brain.skill.style.CrossbowStyle;
import io.github.noncontextual.playerecho.brain.skill.style.DragonWaitStyle;
import io.github.noncontextual.playerecho.brain.skill.style.FightStyle.Motion;
import io.github.noncontextual.playerecho.brain.skill.style.KnockStyle;
import io.github.noncontextual.playerecho.brain.skill.style.SkirmishStyle;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * v3 选择接进大脑（-Dplayerecho.v3Select，v3.1 §2.5–2.6、§6 (a)(d)）：声明过的候选只有主技能跑，没声明的照 N2；续做（载体 / 承诺 / 维持）跑到释放；
 * 承诺锁决定吃完还是先逃；锤兵俯冲致死且目标不可击中时撤销接管。开关关着时与 N2 相同
 */
class BrainSelectTest {
    static class F implements Skill {
        final String id;
        final Need serves;
        /** 也进这个需要的候选集（拉开做法 = 避险 + 回血「拉开再吃」，M5-A）与它在那个需要下的兜底层 */
        Need also;
        int alsoLayer;
        boolean ready = true, carrier, maintain;
        double commit;
        int ticks, suspends, forceEnds;
        long first = -1, last = -1;
        /** 每 tick 被跑时的附加动作（进食的读条等） */
        Consumer<SkillContext> body = c -> {};
        Runnable onSuspend = () -> {};

        F(String id, Need serves) {
            this.id = id;
            this.serves = serves;
        }

        public String id() { return id; }
        public boolean ready(SkillContext c) { return ready; }
        public SkillRun start(SkillContext c) { throw new UnsupportedOperationException(); }
        public Status tick(SkillRun r, SkillContext c, IntentSink out) {
            ticks++;
            if (first < 0) first = c.snap.tick;
            last = c.snap.tick;
            body.accept(c);
            return Status.RUNNING;
        }

        public Need serves() { return serves; }
        public boolean servesNeed(Need n) { return n != null && (n == serves || n == also); }
        public int fallback(Need n) { return n != null && n == also ? alsoLayer : 0; }
        public boolean ownsCarrier(SkillContext c) { return carrier; }
        public boolean maintains(SkillContext c) { return maintain; }
        public double commitment(SkillContext c) { return commit; }
        public void suspend(SkillRun r, SkillContext c) {
            suspends++;
            onSuspend.run();
        }
        public void forceEnd(Snapshot s) { forceEnds++; carrier = false; }
    }

    /** 拉开做法的宿主（同 EscapeSlot）：自己不声明，做法各自进候选；记下被放行时看到的 Snapshot.primary */
    static final class Slot extends F {
        final List<Skill> techniques;
        final List<String> seen = new ArrayList<>();

        Slot(Skill... techniques) {
            super("slot", null);
            this.techniques = List.of(techniques);
            body = c -> seen.add(c.snap.primary);
        }

        public List<Skill> techniques() { return techniques; }
    }

    private static final SituationLayer.Thresholds TH = new SituationLayer.Thresholds(6, 14, 8, 14, 4, 3.0,
            new SituationLayer.Geometry(20, 22, 0.5, 1.5, 1.5));

    private static final class Host implements BrainHost {
        final List<Mount> mounts = new ArrayList<>();
        Consumer<Snapshot> scene = s -> {};

        public String name() { return "select"; }
        public Prep prepare() { return Prep.DECIDE; }
        public void fail(RuntimeException ex) { throw ex; }
        public List<Mount> skills() { return mounts; }

        public void snapshot(Snapshot s, long tick) {
            s.tick = tick;
            s.targets.clear();
            s.self.hp = 20;
            s.self.onGround = true;
            s.self.usingItem = s.self.activeConsumable = false;
            s.descend.falling = false;
            s.descend.fallDamage = 0;
            scene.accept(s);
        }

        public SituationLayer.Thresholds thresholds() { return TH; }
        public void flush(IntentSink out) {}
        List<Intent> granted = List.of();
        public void write(List<Intent> granted) { this.granted = List.copyOf(granted); }
        public boolean far() { return false; }
        public void backfill() {}

        Host mount(Skill s, MountRole role) {
            return mount(s, role, Band.MAIN);
        }

        Host mount(Skill s, MountRole role, Band band) {
            mounts.add(new Mount(s, band, null, null, Rng.seeded(1)).as(role));
            return this;
        }
    }

    private static Snapshot.EnemyView enemy(Snapshot s, Vec3 at, boolean reach) {
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.id = 7;
        e.visible = true;
        e.inReach = reach;
        e.pos = at;
        e.dist = at.sub(s.self.pos).length();
        // UTIL1211 第 3 步：需要层按期望血量差排战斗需要，夹具的敌人是拿剑朝着我的
        e.mainHandClass = "sword";
        e.facingDot = 1;
        s.targets.add(e);
        return e;
    }

    /** 两边都是全套下界合金甲和剑，自己带 4 个金苹果 */
    private static void armed(Snapshot s) {
        s.inv.slots.put(ItemIds.HEAL, 4);
        s.inv.counts.put(ItemIds.GOLDEN_APPLE, 4);
        s.inv.heldDamage = s.inv.bestMeleeDmg = 8;
        s.inv.bestMeleeCd = 12.5f;
        s.self.armor = 20;
        s.self.toughness = 8;
        for (Snapshot.EnemyView e : s.targets) {
            e.armor = 20;
            e.toughness = 8;
        }
    }

    private static Brain brain(Host h) {
        return new Brain(h);
    }

    private static void run(Brain b, long from, long to) {
        for (long t = from; t <= to; t++) b.tick(t, new long[5], false);
    }

    @Test void passengerOnlyRunsMountedFireAndGroundSkillsResumeOnLanding() {
        var reg = io.github.noncontextual.playerecho.brain.data.ContentRegistry.get();
        var bow = new io.github.noncontextual.playerecho.brain.skill.ranged.BowShot(t -> reg.skill("bowShot").tier(String.valueOf(t)));
        var habits = new io.github.noncontextual.playerecho.brain.data.HabitView() {
            public double num(String key, double fallback) { return fallback; }
            public String str(String key, String fallback) { return fallback; }
        };
        var melee = new F("melee", Need.FIGHT);
        var jump = new F("jump", null);
        var walk = new F("walk", null);
        Host h = new Host().mount(melee, MountRole.need(Need.FIGHT)).mount(jump, MountRole.REFLEX).mount(walk, MountRole.BACKGROUND);
        h.mounts.add(new BrainHost.Mount(bow, Band.MAIN, null, habits, Rng.seeded(1)).as(MountRole.need(Need.FIGHT)));
        h.scene = s -> {
            s.self.onGround = s.tick > 3;
            s.self.vehicle = s.self.mountedFire = !s.self.onGround;
            s.self.eye = new Vec3(0, 1.62, 0);
            s.inv.bowSlot = 2;
            s.inv.arrows = s.self.vehicle ? 32 : 0;
            var e = enemy(s, new Vec3(15, 0, 0), false);
            e.eye = e.pos.add(s.self.eye);
        };
        Brain br = brain(h);
        run(br, 1, 3);
        assertSame(bow, br.primary);
        assertEquals(0, jump.ticks + walk.ticks + melee.ticks);
        var channels = java.util.EnumSet.noneOf(Channel.class);
        for (var it : h.granted) channels.addAll(it.channels());
        assertEquals(Set.of(Channel.LOOK, Channel.HOTBAR, Channel.MOUSE_R), channels);
        run(br, 4, 4);
        assertSame(melee, br.primary);
        assertEquals(3, jump.ticks + walk.ticks + melee.ticks);
    }

    @Test
    void onlyThePrimaryOfDeclaredCandidatesRunsAndUndeclaredFollowN2() {
        F a = new F("a", Need.FIGHT), b2 = new F("b", Need.FIGHT), legacy = new F("legacy", null), heal = new F("heal", Need.HEAL),
                lane = new F("lane", null);
        b2.ready = false;
        Host h = new Host().mount(a, MountRole.need(Need.FIGHT)).mount(b2, MountRole.need(Need.FIGHT)).mount(legacy, MountRole.need(Need.FIGHT))
                .mount(heal, MountRole.need(Need.HEAL)).mount(lane, MountRole.CARRIER);
        h.scene = s -> enemy(s, new Vec3(1, 0, 0), true);
        Brain br = brain(h);
        run(br, 1, 5);
        assertEquals(Need.FIGHT, br.snap.need);
        assertSame(a, br.primary);
        assertEquals(5, a.ticks);
        assertEquals(0, b2.ticks, "infeasible declared candidate does not run");
        assertEquals(5, legacy.ticks, "undeclared FIGHT mount keeps the N2 rule");
        assertEquals(5, lane.ticks);
        assertEquals(0, heal.ticks);
        run(br, 6, 10);
        assertSame(a, br.primary, "nothing changed: the main skill is kept, no redraw");
        assertEquals(10, a.ticks);
        b2.ready = true;
        run(br, 11, 20);
        assertEquals(20, a.ticks + b2.ticks, "a declared candidate that is not the main skill may not start");
        assertTrue(b2.suspends > 0);
    }

    // ---- 打法挂载（s2_design S2b）：FightSlot 的五个打法是 FIGHT 候选 ----

    /** 脚本的宿主走法：近战分支按 step 回，记调用次数 */
    static final class Port implements io.github.noncontextual.playerecho.brain.skill.style.FightPort {
        Step step = Step.walk(Snapshot.FightView.Phase.APPROACH);
        int melee, crossbow, dragon;

        public boolean unstick(io.github.noncontextual.playerecho.brain.core.IntentOwner o) { return false; }
        public boolean ring(io.github.noncontextual.playerecho.brain.core.IntentOwner o) { return false; }
        public Step dragonWait(IntentOwner o, Motion motion) { dragon++; return Step.stand(null); }
        public Step melee(IntentOwner o, Motion motion, boolean skirmish, boolean wasEngaged) { melee++; return step; }
        public Step crossbow(IntentOwner o, Motion motion, boolean wasEngaged) { crossbow++; return Step.stand(null); }
        public void retreatKeys(io.github.noncontextual.playerecho.brain.core.IntentOwner o) {}
        public boolean bridging() { return false; }
        public boolean working() { return false; }
        public boolean chaseCrit() { return false; }
    }

    static io.github.noncontextual.playerecho.brain.skill.style.FightSlot fightSlot(Port port) {
        return new AttackRoster().add(new CrossbowStyle()).add(new DragonWaitStyle()).add(new SkirmishStyle())
                .add(new KnockStyle()).add(new CritStyle()).mount(new Approach(port)).fight();
    }

    /**
     * 4(b)：改前 FIGHT 的可行性来自未声明的 engage 挂载（MainSlot.ready 恒真）。声明打法以后，FIGHT 仍在「有目标、不是只自卫」时可行——
     * 打法挂载的门关着（腿被别的技能占着）、打法一次也没跑过（Snapshot.fight 是建快照时的清零值）也一样；只自卫或没有目标时不可行
     */
    @Test
    void fightIsFeasibleWheneverThereIsAFightableTargetNotOnlyAfterAStyleRan() {
        Port port = new Port();
        var slot = fightSlot(port);
        boolean[] open = {false}, defend = {false}, target = {true};
        Host h = new Host();
        h.mounts.add(new BrainHost.Mount(slot, Band.MAIN, null, null, Rng.seeded(1)).gated(() -> open[0]).as(MountRole.need(Need.FIGHT)));
        h.scene = s -> {
            if (target[0]) enemy(s, new Vec3(6, 0, 0), false);
            s.combatDefendOnly = defend[0];
        };
        Brain br = brain(h);
        run(br, 1, 3);
        assertNull(br.snap.fight.phase, "no style ran (gate closed)");
        assertNull(br.infeasible(Need.FIGHT), "gate closed: the style gate only gates starting (gateOnlyStarts), FIGHT stays feasible");
        assertEquals(0, port.melee);
        open[0] = true;
        run(br, 4, 4);
        assertNull(br.infeasible(Need.FIGHT));
        assertNull(br.snap.primary, "candidates read last tick's mount gate (same as the command skills): one tick before a style is chosen");
        run(br, 5, 5);
        assertTrue(java.util.List.of("knockStyle", "critStyle").contains(br.snap.primary), String.valueOf(br.snap.primary));
        assertEquals(1, port.melee, "chosen and the gate open: the melee style ran this tick");
        defend[0] = true;
        run(br, 6, 6);
        assertNotNull(br.infeasible(Need.FIGHT), "only self-defence: no style is feasible");
        defend[0] = false;
        target[0] = false;
        run(br, 7, 7);
        assertNotNull(br.infeasible(Need.FIGHT), "no target: no style is feasible");
    }

    /** 近战各招估挨一刀，用的是需要层算命价的那一条 */
    @Test
    void theBrainHandsMeleeTheSharedPriceOfABlow() {
        Host h = new Host();
        h.scene = s -> {};
        Brain br = brain(h);
        run(br, 1, 1);
        assertEquals(io.github.noncontextual.playerecho.brain.skill.style.NeedValue.beaten(4, 5), br.snap.blowWorth.applyAsDouble(4, 5));
    }

    /** 裁决 1：击退流 / 暴击流同层按权重抽，选了有承诺——局面变了（够不着 → 触及内、血少）不重抽；更低兜底层的弩可行时照换，弩不可行时回到近战族 */
    @Test
    void meleeStylesHoldTheirPickWhileTheCrossbowLayerPreempts() {
        Port port = new Port();
        var slot = fightSlot(port);
        boolean[] reach = {true}, armed = {false};
        float[] hp = {20};
        Host h = new Host();
        h.mounts.add(new BrainHost.Mount(slot, Band.MAIN, null, null, Rng.seeded(1)).as(MountRole.need(Need.FIGHT)));
        h.scene = s -> {
            enemy(s, new Vec3(reach[0] ? 2 : 8, 0, 0), reach[0]);
            s.host.shooterTicks = armed[0] ? 0 : Integer.MAX_VALUE;
            s.self.hp = hp[0];
        };
        Brain br = brain(h);
        run(br, 1, 2);
        String first = br.snap.primary;
        assertNotEquals("crossbowStyle", first);
        run(br, 3, 4);
        assertEquals(first, br.snap.primary, "the pick is held");
        hp[0] = 6;
        run(br, 5, 6);
        assertEquals(first, br.snap.primary, "weights changed (low health): the pick is held");
        hp[0] = 20;
        reach[0] = false;
        armed[0] = true;
        run(br, 7, 7);
        assertEquals("crossbowStyle", br.snap.primary, "a lower fallback layer became feasible: switch (the hold is within a layer)");
        assertTrue(port.crossbow > 0);
        assertTrue(br.snap.usesRocketCrossbow);
        armed[0] = false;
        reach[0] = true;
        run(br, 8, 8);
        assertFalse(br.snap.usesRocketCrossbow);
        String back = br.snap.primary;
        assertNotEquals("crossbowStyle", back, "crossbow infeasible (close latch): a melee style is drawn again");
    }

    /** 裁决 2 + L-104：换到回血时上一 tick 还在接近的打法维持类续做；目标没了（没活）就交还，不再动腿 */
    @Test
    void theApproachContinuesIntoHealOnlyWhileItStillHasATarget() {
        Port port = new Port();
        var slot = fightSlot(port);
        F heal = new F("heal", Need.HEAL);
        boolean[] target = {true};
        float[] hp = {20};
        Host h = new Host();
        h.mounts.add(new BrainHost.Mount(slot, Band.MAIN, null, null, Rng.seeded(1)).as(MountRole.need(Need.FIGHT)));
        h.mount(heal, MountRole.need(Need.HEAL));
        h.scene = s -> {
            if (target[0]) enemy(s, new Vec3(8, 0, 0), false);
            s.self.hp = hp[0];
            armed(s);
        };
        Brain br = brain(h);
        run(br, 1, 15);
        assertEquals(Need.FIGHT, br.snap.need);
        int before = port.melee;
        hp[0] = 3;
        long t = 16;
        while (br.snap.need != Need.HEAL && t < 60) run(br, t, t++);
        assertEquals(Need.HEAL, br.snap.need, "low health outranks the fight");
        int atSwitch = port.melee;
        assertTrue(atSwitch > before, "the switch tick: the approach kept moving (transition continuation)");
        run(br, t, t + 2);
        assertTrue(port.melee > atSwitch, "still a target and moved last tick: MAINTAIN");
        target[0] = false;
        run(br, t + 3, t + 3);
        int gone = port.melee;
        run(br, t + 4, t + 8);
        assertEquals(gone, port.melee, "no target: the style has no work, the continuation ends");
    }

    /** M5-A：Skill.techniques() 挂载的各做法各自进候选；服务避险 + 回血的做法两个需要下都是候选，Snapshot.primary 只写被选中做法的 id，宿主挂载随之放行 */
    @Test
    void hostedTechniquesAreCandidatesOfEveryNeedTheyServeAndOnlyTheChosenIdIsPrimary() {
        F p = new F("p", Need.AVOID), q = new F("q", Need.AVOID);
        p.also = q.also = Need.HEAL;
        q.ready = false;
        Slot slot = new Slot(p, q);
        Host h = new Host().mount(slot, MountRole.need(Need.AVOID, Need.HEAL));
        boolean[] near = {false};
        h.scene = s -> {
            s.self.hp = 5;
            s.inv.slots.put(ItemIds.HEAL, 4);
            if (near[0]) enemy(s, new Vec3(1, 0, 0), true);
        };
        Brain br = brain(h);
        run(br, 1, 20);
        assertEquals(Need.HEAL, br.snap.need);
        assertSame(p, br.primary, "pull-away technique is a HEAL candidate");
        assertEquals("p", br.snap.primary);
        near[0] = true;
        run(br, 21, 40);
        assertEquals(Need.AVOID, br.snap.need);
        assertSame(p, br.primary, "and an AVOID candidate");
        assertEquals("p", br.snap.primary);
        p.ready = false;
        q.ready = true;
        run(br, 41, 42);
        assertSame(q, br.primary, "the running one became infeasible: redrawn among the host's techniques");
        assertEquals("q", br.snap.primary);
        assertTrue(slot.ticks > 0, "the host mount runs while one of its techniques is the main skill");
        assertEquals(Set.of("p", "q"), new java.util.HashSet<>(slot.seen), "the host only ever sees a technique id as primary, never its own");
    }

    /** 兜底层（M5-A）：回血下拉开做法比吃高一层——吃得了只选吃，吃不了才选拉开；吃又可行 = 局面变了，换回吃（拉开没报承诺） */
    @Test
    void aFallbackLayerTechniqueIsChosenOnlyWhileTheLayerZeroOneIsInfeasible() {
        F eat = new F("eat", Need.HEAL), gap = new F("gap", Need.AVOID);
        gap.also = Need.HEAL;
        gap.alsoLayer = 1;
        Slot slot = new Slot(gap);
        Host h = new Host().mount(eat, MountRole.need(Need.HEAL)).mount(slot, MountRole.need(Need.AVOID, Need.HEAL));
        h.scene = s -> {
            s.self.hp = 5;
            s.inv.slots.put(ItemIds.HEAL, 4);
        };
        Brain br = brain(h);
        run(br, 1, 3);
        for (long t = 4; t <= 20; t++) {
            run(br, t, t);
            assertEquals(Need.HEAL, br.snap.need, "tick " + t);
            assertSame(eat, br.primary, "tick " + t + ": layer 0 feasible, the fallback is not drawn");
        }
        assertEquals(List.of(), slot.seen);
        eat.ready = false;
        run(br, 21, 22);
        assertSame(gap, br.primary, "eating infeasible: the layer-1 pull-away is chosen");
        assertEquals("gap", br.snap.primary);
        eat.ready = true;
        run(br, 23, 23);
        assertSame(eat, br.primary, "layer 0 feasible again counts as a changed situation");
        assertEquals("eat", br.snap.primary);
        assertEquals(List.of("gap", "gap"), slot.seen, "the host ran only while its technique was chosen");
    }

    /**
     * C5（11-05 夜）：做法按被问的需要答可行性（Skill.feasible(c, n)）。拉开做法服务回血要有直接回血手段；没有时它对避险可行、对回血不可行：
     * 需要层问回血得「不可行」（不按当前需要答），回血不会只靠拉开成为当前需要，拉开也不会被选成回血的主技能
     */
    @Test
    void aTechniqueAnswersFeasibilityForTheNeedItIsAskedAbout() {
        F eat = new F("eat", Need.HEAL), gap = new F("gap", Need.AVOID) {
            @Override
            public boolean feasible(SkillContext c, Need n) {
                return ready && n != Need.HEAL;
            }
        };
        gap.also = Need.HEAL;
        gap.alsoLayer = 1;
        eat.ready = false;
        Slot slot = new Slot(gap);
        Host h = new Host().mount(eat, MountRole.need(Need.HEAL)).mount(slot, MountRole.need(Need.AVOID, Need.HEAL));
        h.scene = s -> {
            s.self.hp = 5;
            s.inv.slots.put(ItemIds.HEAL, 4);
        };
        Brain br = brain(h);
        run(br, 1, 3);
        br.snap.need = Need.AVOID;
        assertNull(br.infeasible(Need.AVOID), "asked about AVOID: the pull-away is feasible");
        assertEquals("noFeasibleMount", br.infeasible(Need.HEAL), "asked about HEAL while the current need is AVOID: answered for HEAL");
        for (long t = 4; t <= 30; t++) {
            run(br, t, t);
            assertNotEquals(Need.HEAL, br.snap.need, "tick " + t + ": nothing to eat, HEAL is infeasible");
            assertTrue(br.primary != gap || br.snap.need == Need.AVOID, "tick " + t + ": the pull-away is a main skill only for AVOID, never for HEAL");
        }
        // 拉开在避险下照跑（slot.seen 非空是对的）；它从没当过回血的主技能由上面逐 tick 断言保证
    }

    /**
     * R6-5：锤兵空中逃生是避险 / 回血的正式做法（真 MaceAirEscape，挂法同锤列：一个宿主实例挂打与逃生位两处；宿主报「空战宏在空中、此刻会转去逃」，
     * 判据同 AirEscape.needed）。空中残血、敌人看得见不贴身 → 回血可行、主技能 escape:maceAir；敌人贴身（pressed）→ 避险可行、主技能 escape:maceAir；
     * 落地（没有空战宏在空中，s21 指挥官那种）→ 避险 / 回血都不可行，回到打（R5-7c 的目的不丢）
     */
    @Test
    void maceAirEscapeIsTheAvoidAndHealTechniqueOnlyWhileTheMacroIsAirborne() {
        boolean[] airborne = {true}, near = {false};
        F style = new F("style", Need.FIGHT);
        var esc = new io.github.noncontextual.playerecho.brain.skill.mace.MaceAirEscape(new io.github.noncontextual.playerecho.brain.skill.mace.MaceAirEscape.Macro() {
            public boolean escaping() { return false; }
            public boolean escapes(SkillContext c, Need n) { return airborne[0] && io.github.noncontextual.playerecho.brain.skill.escape.AirEscape.needed(c.snap, n); }
        });
        Slot slot = new Slot(style, esc);
        Host h = new Host().mount(slot, MountRole.need(Need.AVOID, Need.HEAL)).mount(slot, MountRole.need(Need.FIGHT));
        h.scene = s -> {
            s.self.hp = 5;
            enemy(s, near[0] ? new Vec3(1, 0, 0) : new Vec3(12, 0, 0), near[0]);
            armed(s);
        };
        Brain br = brain(h);
        run(br, 1, 30);
        assertEquals(Need.HEAL, br.snap.need, "low and the enemy visible but not close: HEAL");
        assertSame(esc, br.primary, "the airborne macro pulls away and eats: escape:maceAir is the HEAL main skill");
        assertEquals(io.github.noncontextual.playerecho.brain.skill.mace.MaceAirEscape.ID, br.snap.primary);
        near[0] = true;
        run(br, 31, 60);
        assertNotEquals(Need.FIGHT, br.snap.need, "pressed: still getting away");
        assertSame(esc, br.primary, "whichever need asks for it, it is the same way out");
        airborne[0] = false;
        run(br, 61, 120);
        assertNotEquals(Need.AVOID, br.snap.need, "on the ground there is no airborne macro: AVOID is infeasible");
        assertNotEquals(Need.HEAL, br.snap.need, "and so is HEAL");
        assertSame(style, br.primary, "back to the fight");
        assertEquals("noFeasibleMount", br.infeasible(Need.AVOID));
        assertEquals("noFeasibleMount", br.infeasible(Need.HEAL));
    }

    /**
     * R6-5 复验（ac_m3_aesc_glide / ac_aireat_1）：宿主还给出挂载角色之外的需要的做法（锤打法服务打、挂在逃生位）时，不算同需要会被放下的对手——
     * 它的占用是空战宏的，换主技能不放下；改前直飞等避险候选的开始门把它当放下，锤宏持有载体时也判可行、被抽成主技能
     */
    @Test
    void aHostThatAlsoServesAnotherNeedIsNotADroppableRival() {
        F style = new F("style", Need.FIGHT), flight = new F("flight", Need.AVOID);
        var esc = new io.github.noncontextual.playerecho.brain.skill.mace.MaceAirEscape(new io.github.noncontextual.playerecho.brain.skill.mace.MaceAirEscape.Macro() {
            public boolean escaping() { return false; }
            public boolean escapes(SkillContext c, Need n) { return false; }
        });
        Slot slot = new Slot(style, esc);
        boolean[] sawSlot = {false};
        Host h = new Host().mount(slot, MountRole.need(Need.AVOID, Need.HEAL)).mount(slot, MountRole.need(Need.FIGHT));
        h.mounts.add(new BrainHost.Mount(flight, Band.MAIN, null, null, Rng.seeded(1)).as(MountRole.need(Need.AVOID)).start(set -> {
            sawSlot[0] |= set.contains(slot);
            return true;
        }));
        // 包里有吃的才值得先撤：没有的话跑开还是这点血
        h.scene = s -> {
            s.self.hp = 5;
            s.inv.slots.put(ItemIds.HEAL, 4);
            enemy(s, new Vec3(1, 0, 0), true);
        };
        Brain br = brain(h);
        run(br, 1, 30);
        assertEquals(Need.AVOID, br.snap.need);
        assertSame(flight, br.primary);
        assertFalse(sawSlot[0], "the mace host's hold is never treated as dropped by an AVOID start gate");
    }

    /**
     * R4-7：需要层可行性与抽签同一判据（CandidateSets.viable）——不会出现「需要可行、主技能空」的空转。
     * 作者 12-16 起回血 / 避险下偏好只破平手：唯一的做法偏好为 0 照样可行、照样被选中做（原来偏好 0 = 这个需要不可行，兵不回血）；档 0 仍不进候选
     */
    @Test
    void aZeroPreferenceOptionStillActsWhenItIsTheOnlyOneButTierZeroDoesNot() {
        double[] pref = {0};
        int[] tier = {3};
        F eat = new F("eat", Need.HEAL) {
            @Override
            public double preference(io.github.noncontextual.playerecho.brain.data.HabitView h) {
                return pref[0];
            }

            @Override
            public int tier(io.github.noncontextual.playerecho.brain.data.HabitView h) {
                return tier[0];
            }
        };
        Host h = new Host().mount(eat, MountRole.need(Need.HEAL));
        h.scene = s -> {
            s.self.hp = 5;
            s.inv.slots.put(ItemIds.HEAL, 4);
        };
        Brain br = brain(h);
        tier[0] = 0;
        run(br, 1, 5);
        assertEquals("noFeasibleMount", br.infeasible(Need.HEAL), "tier 0: not a candidate, the need is infeasible");
        assertNotEquals(Need.HEAL, br.snap.need);
        assertEquals(0, eat.ticks);
        tier[0] = 3;
        assertNull(br.infeasible(Need.HEAL), "preference 0 no longer vetoes: the need is feasible");
        run(br, 6, 40);
        assertEquals(Need.HEAL, br.snap.need);
        assertSame(eat, br.primary, "a feasible need always yields a main skill, preference 0 included");
        assertTrue(eat.ticks > 0, "the zero-preference soldier actually heals");
    }

    /** 续做规则：目标没了（打 → 闲置，前提失效），声明载体 / 承诺 / 维持的继续跑，什么都没声明的挂起 */
    @Test
    void continuationKeepsCarrierCommitmentAndMaintenanceRunning() {
        F carrier = new F("carrier", Need.FIGHT), commit = new F("commit", Need.FIGHT), maintain = new F("maintain", Need.FIGHT),
                plain = new F("plain", Need.FIGHT);
        Host h = new Host().mount(carrier, MountRole.need(Need.FIGHT)).mount(commit, MountRole.need(Need.FIGHT)).mount(maintain, MountRole.need(Need.FIGHT))
                .mount(plain, MountRole.need(Need.FIGHT));
        boolean[] target = {true};
        h.scene = s -> {
            if (target[0]) enemy(s, new Vec3(1, 0, 0), true);
        };
        Brain br = brain(h);
        run(br, 1, 2);
        carrier.carrier = true;
        commit.commit = 0.3;
        maintain.maintain = true;
        int[] before = {carrier.ticks, commit.ticks, maintain.ticks, plain.ticks};
        target[0] = false;
        run(br, 3, 6);
        assertEquals(Need.IDLE, br.snap.need);
        assertEquals(before[0] + 4, carrier.ticks, "holding the carrier: runs to release");
        assertEquals(before[1] + 4, commit.ticks, "commitment not overcome (the need was satisfied): runs to release");
        assertEquals(before[2] + 4, maintain.ticks, "maintenance runs alongside");
        assertEquals(before[3], plain.ticks, "no continuation: suspended");
        carrier.carrier = false;
        commit.commit = 0;
        run(br, 7, 8);
        assertEquals(before[0] + 4, carrier.ticks, "released: no longer runs");
        assertEquals(before[1] + 4, commit.ticks);
    }

    /**
     * 场景 (a)（v3.1 §6）开关开：残血（5，开吃线 8、逃逸线 6）先开吃，t20 敌人贴身（避险 1.2 对 回血 0.9 + 在吃 0.1）。承诺强（0.5）吃完这口才扔珍珠，
     * 承诺弱（0）当 tick 放下先逃；两种都不出现「吃 → 珍珠 → 再吃」
     */
    @Test
    void scenarioAEatOrFleeIsDecidedByCommitment() {
        for (double strength : new double[]{0.5, 0}) {
            F eat = new F("eat", Need.HEAL), pearl = new F("pearl", Need.AVOID);
            int[] bites = {0}, eaten = {0};
            long[] eating = {-1}, done = {-1};
            eat.body = c -> {
                if (eating[0] < 0) {
                    eating[0] = c.snap.tick;
                    bites[0]++;
                    eat.commit = strength;
                }
                if (c.snap.tick - eating[0] >= 32) {
                    eating[0] = -1;
                    eaten[0]++;
                    done[0] = c.snap.tick;
                    eat.commit = 0;
                }
            };
            // 挂起 = 放下这一口（同 Sustain.suspend）
            eat.onSuspend = () -> {
                eating[0] = -1;
                eat.commit = 0;
            };
            Host h = new Host().mount(eat, MountRole.need(Need.HEAL)).mount(pearl, MountRole.need(Need.AVOID));
            h.scene = s -> {
                s.self.hp = 5;
                s.inv.slots.put(ItemIds.HEAL, 4);
                s.self.usingItem = s.self.activeConsumable = eating[0] >= 0;
                s.self.useLeft = eating[0] < 0 ? 0 : (int) (32 - (s.tick - eating[0]));
                // 刚咬下去人就到了：剩下的比跑开挨得久
                if (s.tick >= 3) enemy(s, new Vec3(1, 0, 0), true);
            };
            Brain br = brain(h);
            run(br, 1, 80);
            assertEquals(Need.AVOID, br.snap.need, "commit " + strength);
            if (strength > 0) {
                assertEquals(1, eaten[0], "strong commitment finishes the apple");
                assertTrue(pearl.first > done[0], "pearl only after the bite is done");
            } else {
                assertEquals(0, eaten[0], "weak commitment drops the bite");
                assertEquals(3, pearl.first, "and flees on the same tick");
            }
            assertEquals(1, bites[0], "commit " + strength + ": no eat -> pearl -> eat loop");
            assertTrue(eat.last < pearl.first, "eating does not resume once fleeing");
        }
    }

    /** 场景 (d)：锤兵俯冲（服务打、持有载体）中摔落致死、目标在 30 格外 → 撤销一次、不再放行，载体车道照跑；目标贴身可击中时不撤销 */
    @Test
    void scenarioDLethalDiveWithUnhittableTargetIsRevoked() {
        F dive = new F("dive", Need.FIGHT), rescue = new F("rescue", null);
        dive.carrier = true;
        Host h = new Host().mount(dive, MountRole.need(Need.FIGHT)).mount(rescue, MountRole.CARRIER);
        boolean[] near = {false};
        h.scene = s -> {
            s.self.onGround = false;
            s.self.pos = new Vec3(0, 40, 0);
            s.self.vel = new Vec3(0, -1, 0);
            s.descend.falling = true;
            s.descend.fallDamage = 30;
            enemy(s, near[0] ? new Vec3(0, 0, 0) : new Vec3(30, 0, 0), near[0]);
        };
        Brain br = brain(h);
        run(br, 1, 3);
        assertTrue(Brain.lethal(br.snap));
        assertFalse(Brain.hittable(br.snap));
        assertEquals(1, dive.forceEnds, "revoked once");
        assertEquals(0, dive.ticks, "the dive does not run while lethal and unhittable");
        assertEquals(3, rescue.ticks, "the carrier lane acts");
        near[0] = true;
        dive.carrier = true;
        run(br, 4, 5);
        assertTrue(Brain.hittable(br.snap));
        assertEquals(1, dive.forceEnds, "a hittable target keeps the takeover");
        assertEquals(2, dive.ticks);
    }

    /**
     * R4-3：锤列平时位（打）与逃生位（避险 + 回血）同一实例。致死 ∧ 目标不可击中时，撤销只在当前需要为打时生效——回血下逃生位起的空中载体不被
     * 平时位条目撤掉（按交接协议交出）；同一场景血回满、需要回到打时照撤一次。避险由逃生位的前提判不可行，回血有吃的可行
     */
    private static Brain revokeScene(F dive, double[] hp) {
        F eat = new F("eat", Need.HEAL), rescue = new F("rescue", null);
        Host h = new Host().mount(dive, MountRole.need(Need.FIGHT));
        h.mounts.add(new BrainHost.Mount(dive, Band.MAIN, null, null, Rng.seeded(1)).as(MountRole.need(Need.AVOID, Need.HEAL)).feasible(s -> false));
        h.mount(eat, MountRole.need(Need.HEAL)).mount(rescue, MountRole.CARRIER);
        h.scene = s -> {
            s.self.hp = (float) hp[0];
            s.self.onGround = false;
            s.self.pos = new Vec3(0, 40, 0);
            s.self.vel = new Vec3(0, -1, 0);
            s.descend.falling = true;
            s.descend.fallDamage = 30;
            enemy(s, new Vec3(30, 0, 0), false);
            armed(s);
            // 满血时吸收也是满的，没什么可吃
            if (hp[0] >= 20) s.self.absorption = 4;
        };
        dive.carrier = true;
        return brain(h);
    }

    @Test
    void healingEscapeCarrierIsNotRevokedByTheFightMountOfTheSameInstance() {
        F dive = new F("dive", Need.FIGHT);
        double[] hp = {5};
        Brain br = revokeScene(dive, hp);
        run(br, 1, 5);
        assertEquals(Need.HEAL, br.snap.need);
        assertTrue(Brain.lethal(br.snap));
        assertFalse(Brain.hittable(br.snap));
        assertEquals(0, dive.forceEnds, "HEAL: the escape mount's carrier is handed over by the takeover protocol, not revoked");
        assertTrue(dive.carrier);
        int before = dive.ticks;
        run(br, 6, 6);
        assertTrue(dive.ticks > before, "the carrier keeps running under HEAL");
    }

    @Test
    void fightDiveOfTheSharedInstanceIsStillRevoked() {
        F dive = new F("dive", Need.FIGHT);
        double[] hp = {20};
        Brain br = revokeScene(dive, hp);
        run(br, 1, 3);
        assertEquals(Need.FIGHT, br.snap.need);
        assertTrue(Brain.lethal(br.snap));
        assertFalse(Brain.hittable(br.snap));
        assertEquals(1, dive.forceEnds, "FIGHT: the lethal dive is revoked once");
        assertEquals(0, dive.ticks, "neither mount of the revoked instance runs");
    }

    @Test
    void hittableNeedsAVisibleTargetInReachOrUnderTheFall() {
        Snapshot s = new Snapshot();
        assertFalse(Brain.hittable(s), "no target");
        s.self.pos = new Vec3(0, 10, 0);
        s.self.vel = new Vec3(0, -1, 0);
        Snapshot.EnemyView e = enemy(s, new Vec3(0, 0, 0), false);
        e.onGround = true;
        assertTrue(Brain.hittable(s), "falling straight onto it");
        e.visible = false;
        assertFalse(Brain.hittable(s), "unseen target is not hittable");
        e.visible = true;
        e.pos = new Vec3(25, 0, 0);
        assertFalse(Brain.hittable(s), "the fall lands far away");
        e.inReach = true;
        assertTrue(Brain.hittable(s));
    }

    /** 换需要到闲置后仍在滑翔的载体（MAIN 挂载）对闲置（COMMAND）的视角与潜行：在空中整捆拿到，落地后照原档让 */
    @Test
    void airborneCarrierKeepsItsBundleAgainstCommandLanes() {
        F glide = new F("glide", Need.FIGHT) {
            public Status tick(SkillRun r, SkillContext c, IntentSink out) {
                out.submit(Intent.of(r).put(Channel.LOOK, "glide").put(Channel.MOVE_PLANAR, Move.NONE).put(Channel.JUMP, true).put(Channel.SNEAK, false));
                return super.tick(r, c, out);
            }
        };
        F idle = new F("idle", null) {
            public Status tick(SkillRun r, SkillContext c, IntentSink out) {
                out.submit(Intent.of(r).subPriority(6).put(Channel.LOOK, "idle"));
                out.submit(Intent.of(r).put(Channel.SNEAK, true));
                return super.tick(r, c, out);
            }
        };
        Host h = new Host().mount(glide, MountRole.need(Need.FIGHT)).mount(idle, MountRole.BACKGROUND, Band.COMMAND);
        boolean[] target = {true}, air = {false}, save = {false};
        h.scene = s -> {
            if (target[0]) enemy(s, new Vec3(1, 0, 0), true);
            s.self.onGround = !air[0];
        };
        Brain br = brain(h);
        run(br, 1, 2);
        glide.carrier = true;
        target[0] = false;
        air[0] = true;
        run(br, 3, 4);
        assertEquals(Need.IDLE, br.snap.need);
        assertTrue(h.granted.stream().anyMatch(it -> "glide".equals(it.get(Channel.LOOK))), "airborne: the carrier keeps LOOK " + h.granted);
        assertTrue(h.granted.stream().anyMatch(it -> Boolean.TRUE.equals(it.get(Channel.JUMP))), "airborne: idle SNEAK does not drop the carrier's JUMP");
        air[0] = false;
        run(br, 5, 5);
        assertTrue(h.granted.stream().anyMatch(it -> "idle".equals(it.get(Channel.LOOK))), "grounded: the mounted band orders as before " + h.granted);
        assertTrue(h.granted.stream().noneMatch(it -> Boolean.TRUE.equals(it.get(Channel.JUMP))));
        air[0] = true;
        F rescue = new F("rescue", null) {
            public Status tick(SkillRun r, SkillContext c, IntentSink out) {
                if (save[0]) out.submit(Intent.of(r).put(Channel.LOOK, "rescue"));
                return super.tick(r, c, out);
            }
        };
        h.mount(rescue, MountRole.CARRIER, Band.ESCAPE);
        Brain br2 = brain(h);
        glide.carrier = false;
        target[0] = true;
        air[0] = false;
        run(br2, 1, 2);
        glide.carrier = true;
        target[0] = false;
        air[0] = save[0] = true;
        run(br2, 3, 4);
        assertTrue(h.granted.stream().anyMatch(it -> "rescue".equals(it.get(Channel.LOOK))), "ESCAPE still beats the carrier " + h.granted);
        for (Intent it : h.granted) assertEquals("rescue".equals(it.get(Channel.LOOK)), it.band().value >= Band.ESCAPE.value,
                "bands stay as mounted, so the ESCAPE flags read the same bundles " + h.granted);
    }
}
