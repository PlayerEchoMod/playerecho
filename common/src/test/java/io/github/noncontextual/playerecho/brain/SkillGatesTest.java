package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.SkillClaims.Fact;
import io.github.noncontextual.playerecho.brain.SkillClaims.Fate;
import io.github.noncontextual.playerecho.brain.SkillClaims.Interrupt;
import io.github.noncontextual.playerecho.brain.skill.Skill.Resource;
import org.junit.jupiter.api.Test;

import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * X1 第 3+5 步（design/x1_registry_n3.md §8）：门的运行时执行器 SkillGates 与打断表 interrupts.json。事实用一个可改的集合模拟宿主读数，
 * 一次 open() = 宿主问一次门（挂载门每 tick 问、手门在技能 tick 里问）。
 */
class SkillGatesTest {
    private final EnumSet<Fact> on = EnumSet.noneOf(Fact.class);
    private final SkillGates gates = new SkillGates(on::contains).check();

    private boolean open(String id) {
        return gates.open(id);
    }

    /** 原 BuffSplashTest.escapeSituationThrowsNothing：逃生情境先逃，脱身后再丢（P2-34）——改由 buff 的 when 与打断表 escape → buff 承担 */
    @Test
    void escapeSituationThrowsNothing() {
        assertTrue(open("buff"), "calm: the potion may start");
        on.add(Fact.ESCAPE_SIT);
        assertFalse(open("buff"), "escape situation: no new throw (when = !ESCAPE_SIT)");
        on.remove(Fact.ESCAPE_SIT);
        on.add(Fact.BUFF);
        assertTrue(open("buff"));
        on.add(Fact.ESCAPE_SIT);
        assertTrue(open("buff"), "a throw already under way is not re-gated by the situation (the old check was in pick, i.e. at start only)");
        // 逃生开始（珍珠逃生的占用由无到有）：丢药挂起；逃生放手后接着做
        on.add(Fact.PEARL);
        assertFalse(open("buff"), "escape started while the potion was under way: suspended");
        assertTrue(gates.suspended("buff"));
        on.remove(Fact.PEARL);
        on.remove(Fact.ESCAPE_SIT);
        assertTrue(open("buff"), "escape released: the potion resumes");
        // 有锤时的逃生同一行
        assertTrue(open("buff"));
        on.add(Fact.ESCAPE);
        assertFalse(open("buff"));
        assertTrue(gates.open("escape#mace"), "the escape itself is running and not gated by the potion's hold");
    }

    /**
     * fix-designs C4：锤列两个 Engage 挂载按 SLOT_SIT 分流（续做中保留开始时的值，FlightMountGate.Sit），不再直接读 ESCAPE_SIT——
     * 砸已起手（锤宏在跑、持有载体）时需要换成避险，平时位照开、逃生位不开，砸完弹起再逃；增益药仍读 ESCAPE_SIT
     */
    @Test
    void engageMountsSplitOnTheHeldSlotKeyNotOnTheCurrentNeed() {
        for (String id : new String[]{"engageSlot", "engageSlotEscape"}) {
            SkillClaims.Decl d = SkillClaims.of(id);
            for (SkillClaims.Expr e : new SkillClaims.Expr[]{d.when(), d.always()}) {
                assertTrue(e.facts().contains(Fact.SLOT_SIT), id + " reads the held key: " + e);
                assertFalse(e.facts().contains(Fact.ESCAPE_SIT), id + " no longer reads the current need directly: " + e);
            }
        }
        assertTrue(SkillClaims.of("buff").when().facts().contains(Fact.ESCAPE_SIT), "the potion still reads the current escape situation");
        on.add(Fact.SLOT);
        on.add(Fact.ESCAPE_SIT);
        assertTrue(open("engageSlot"), "smash under way (key held from its start): the ordinary mount keeps it");
        assertFalse(open("engageSlotEscape"), "and the escape mount does not take the same instance");
        on.add(Fact.SLOT_SIT);
        assertFalse(open("engageSlot"));
        assertTrue(open("engageSlotEscape"), "a run that started as an escape stays on the escape mount");
    }

    /** FlightMountGate.Sit：没在续做时跟着此刻的敌压逃生走；续做中保留开始时的值；续做结束当 tick 跟回 */
    @Test
    void slotKeyIsHeldWhileContinuing() {
        var sit = new io.github.noncontextual.playerecho.brain.skill.mace.FlightMountGate.Sit();
        assertTrue(sit.of(true, true), "first read takes the value now");
        assertFalse(sit.of(false, false));
        assertFalse(sit.of(true, true), "continuing: the need turned to escape, the key stays");
        assertFalse(sit.of(true, true));
        assertTrue(sit.of(false, true), "continuation over: follows the current value again");
        assertTrue(sit.of(true, false));
        assertFalse(io.github.noncontextual.playerecho.brain.skill.mace.FlightMountGate.continuing(null, false));
        assertTrue(io.github.noncontextual.playerecho.brain.skill.mace.FlightMountGate.continuing(null, true));
    }

    /**
     * fix-designs R6-2：跟随续做（起飞的接续在飞）中，锤打法的开始门反事实把可让位的起飞当作放下（yield lift engageSlot CONT_FOLLOW）——
     * 占用与续做一并记假，engageSlot 判得出开始得了（需要层据此判打可行）；真门照旧关着，由接续自己交接
     */
    @Test
    void followContinuationYieldsToTheMaceStyleOnlyInTheFeasibilityCounterfactual() {
        var start = gates.start("engageSlot");
        Collections.addAll(on, Fact.LIFT, Fact.CONT_ACTIVE, Fact.CONT_FOLLOW);
        assertTrue(start.test(Set.of()), "the follow flight yields: the mace style could start");
        assertFalse(open("engageSlot"), "the real gate is unchanged while the follow continuation flies");
        on.add(Fact.SLOT_SIT);
        assertFalse(gates.start("engageSlotEscape").test(Set.of()), "the lift yields to the ordinary mount only");
        on.remove(Fact.SLOT_SIT);
        on.add(Fact.LEDGER);
        assertFalse(start.test(Set.of()), "an unresolved rocket click is not the lift's to drop");
        on.remove(Fact.LEDGER);
        // 起飞本体在飞（还没接续）：同一条让位，载体的占用照样不挡
        on.removeAll(EnumSet.of(Fact.CONT_ACTIVE, Fact.CONT_FOLLOW));
        assertTrue(start.test(Set.of()), "the lift's own flight yields as well");
        // 无可让位载体：直飞逃生的接续（escape 占着载体）照旧挡
        on.clear();
        Collections.addAll(on, Fact.ESCAPE, Fact.CONT_ACTIVE, Fact.CONT_DIRECT);
        assertFalse(start.test(Set.of()), "no yielding carrier: the gate is unchanged");
        on.clear();
        Collections.addAll(on, Fact.CONT_ACTIVE, Fact.CONT_FOLLOW);
        assertTrue(SkillClaims.yielded(SkillClaims.of("engageSlot"), on::contains).isEmpty(), "the lift is not running: nothing to drop");
        assertEquals(java.util.List.of(new SkillClaims.Yield("lift", "engageSlot", Fact.CONT_FOLLOW)), SkillClaims.yields());
    }

    /**
     * W5R-D1（play3 6 名锤兵站桩）：engageSlot 在跑时起飞开始 → 挂起；之后 engageSlot 挂载冻住、不再问门（Brain 选不中它就不 tick），
     * 起飞结束（含推进契约硬结束）后开始门必须放开，不能等它自己被问门才清挂起位
     */
    @Test
    void suspensionEndsWithThePreemptorEvenIfTheFrozenHolderIsNeverAskedAgain() {
        on.clear();
        SkillGates g = new SkillGates(on::contains).check();
        var start = g.start("engageSlot");
        assertTrue(start.test(Set.of()), "calm: the mace style can start");
        on.add(Fact.SLOT);
        assertTrue(g.open("engageSlot"));
        on.add(Fact.LIFT);
        assertFalse(g.open("engageSlot"), "lift started while the slot ran: suspended");
        assertTrue(g.suspended("engageSlot"));
        on.remove(Fact.SLOT);
        assertFalse(start.test(Set.of()), "still suspended while the lift flies");
        assertTrue(g.suspended("engageSlot"));
        on.remove(Fact.LIFT);
        assertFalse(g.suspended("engageSlot"), "lift gone: no longer suspended, without asking the slot's gate");
        assertTrue(start.test(Set.of()), "lift gone: the mace style can be chosen again");
        assertTrue(g.peek(SkillClaims.of("engageSlot")));
        assertTrue(g.open("engageSlot"), "chosen and ticked: the gate opens and the row resets");
        on.add(Fact.LIFT);
        assertFalse(g.suspended("engageSlot"), "a new lift while the slot is not running does not suspend it");
    }

    /**
     * W5R-D2（play3 Umbra 330 s）：逃生滑翔中（锤宏在跑）起飞接回航线 —— engageSlot ← lift 挂起锤宏、lift ← engageSlotEscape 挂起起飞，
     * 两边冻住都不放下占用、推进契约又豁免挂起的技能。被挂起的抢占方不再算在做：锤宏放开，起飞等它
     */
    @Test
    void mutualSuspensionBetweenTheSlotAndTheLiftResolvesToTheSlot() {
        on.clear();
        SkillGates g = new SkillGates(on::contains).check();
        on.add(Fact.SLOT);
        assertTrue(g.open("engageSlot"));
        on.add(Fact.LIFT);
        for (int t = 0; t < 100; t++) {
            g.open("engageSlot");
            g.open("lift");
        }
        assertTrue(g.suspended("lift"), "the lift waits for the running slot");
        assertFalse(g.suspended("engageSlot"), "a suspended lift suspends nobody");
        assertTrue(g.open("engageSlot"), "the slot runs on and can finish");
        on.remove(Fact.SLOT);
        assertFalse(g.suspended("lift"), "slot done: the lift resumes");
        assertTrue(g.open("lift"));
    }

    @Test
    void preemptingEntryIgnoresTheHolderAndTheHolderWaits() {
        // T1：弓在拉（弓问门时看不见自己在跑：selfblind，每 tick 都判），进食开始不看弓的占用；弓的门因进食占着手而关（= 改前 bowGate 读进食）
        on.add(Fact.BOW);
        assertTrue(open("sustain"), "sustain preempts bow");
        on.add(Fact.SUSTAIN);
        assertFalse(open("bow"));
        on.remove(Fact.SUSTAIN);
        assertTrue(open("bow"));
        // 反方向没有行：弓开始不了（进食占着手）
        on.clear();
        on.add(Fact.SUSTAIN);
        assertFalse(open("bow"));
    }

    @Test
    void potionMayStartDuringRetreatButRetreatStartingSuspendsIt() {
        // T1 裁定：后撤抢占药；丢药可在后撤中开始（ignore buff RETREAT）
        on.add(Fact.RETREAT);
        assertTrue(open("buff"), "throwing while backing off is allowed");
        on.add(Fact.BUFF);
        assertTrue(open("buff"), "retreat was already on when the throw started: no edge, no suspension");
        on.remove(Fact.RETREAT);
        assertTrue(open("buff"));
        on.add(Fact.RETREAT);
        assertFalse(open("buff"), "retreat started while the throw was under way: suspended");
    }

    /** B13「首领在面前时不喷」：跟随一直在走（FOLLOWING 持腿 / 视角）时补隐身照样开始，开始即挂起跟随，丢完跟随接着走 */
    @Test
    void invisibilityStartsWhileFollowingAndSuspendsTheFollow() {
        for (Fact moving : new Fact[]{Fact.FOLLOWING, Fact.MOVING_TO, Fact.REGROUPING}) {
            on.clear();
            String travel = moving == Fact.FOLLOWING ? "follow" : moving == Fact.MOVING_TO ? "moveTo" : "regroup";
            on.add(moving);
            assertTrue(open(travel));
            assertTrue(open("invisibility"), "the renewal must not wait for the travel to stop: " + travel);
            on.add(Fact.INVIS);
            assertFalse(open(travel), "renewal started while travelling: the travel is suspended");
            assertTrue(open("invisibility"), "the renewal itself keeps running");
            on.remove(Fact.INVIS);
            assertTrue(open(travel), "renewal released: the travel resumes");
        }
    }

    @Test
    void webEscapeYieldsToTotemSwapEvent() {
        // T2 例外：换图腾（没有占用来源，用 event）开始时挂起正在脱网的那一趟
        on.add(Fact.WEB);
        assertTrue(open("webEscape"));
        on.add(Fact.TOTEM);
        assertFalse(open("webEscape"));
        on.remove(Fact.TOTEM);
        assertTrue(open("webEscape"));
        // 脱网占着手 / 腿 / 视角：别的开始不了（T2 采用推导）
        assertFalse(open("restock"));
        assertTrue(open("sustain"), "sustain preempts webEscape");
    }

    @Test
    void safetySkillsSuspendRunningEntriesButClaimedPreemptorsStillWait() {
        // N3 第 4 步：逃生 → 进食这一行删了——正在吃时换不换去避险是需要层的事（门控 + 承诺锁），技能层的门不再因逃生开始而暂停进食（T4：门只管开始）
        on.add(Fact.SUSTAIN);
        assertTrue(open("sustain"));
        on.add(Fact.ESCAPE);
        assertTrue(open("sustain"), "no escape -> sustain row since N3: a running eat is not re-gated by the escape");
        on.remove(Fact.ESCAPE);
        assertTrue(open("sustain"));
        // 起飞 → 进食这一行 ignoreHolder = false：起飞开始时照旧等进食（改前 liftGate 读进食）
        on.add(Fact.SUSTAIN);
        assertFalse(open("lift"), "lift still waits for a running eat when it starts");
        on.clear();
        // 同一次飞行的交接不是抢占：接手待定时起飞不看下高处，下高处在做也不挂起起飞（T3 ignore）
        on.addAll(EnumSet.of(Fact.LIFT, Fact.CONT_ACTIVE, Fact.CONT_FOLLOW, Fact.TAKEOVER));
        assertTrue(open("lift"));
        on.add(Fact.DESCEND);
        assertTrue(open("lift"), "descend receiving the takeover does not suspend the lift");
        on.remove(Fact.TAKEOVER);
        // 接手没在待定：下高处开始 → 起飞暂停
        assertFalse(open("lift"));
    }

    @Test
    void runningEntryIsNotGatedAgainWithoutARow() {
        // T4 剩下的：有锤时丢药在跑，空中恢复（没有 claims，when 里是原条件）开始——打断表里没有 recovery → buff，丢药不暂停
        on.add(Fact.BUFF);
        assertTrue(open("buff"));
        on.add(Fact.RECOVERY);
        assertTrue(open("buff"), "no interrupt row: the running throw continues; the channel arbiter decides who presses what");
        // 没在跑时，空中恢复占着手：丢药开始不了
        on.remove(Fact.BUFF);
        assertFalse(open("buff"));
    }

    @Test
    void crossbowUsesFreeHandsWhileSteeringAndYieldsToRecovery() {
        var s = new Snapshot();
        s.steeringOnly = true;
        var bow = new io.github.noncontextual.playerecho.brain.skill.ranged.CrossbowHold();
        var gate = new SkillGates(on::contains, () -> s).skills(java.util.Map.of("crossbow", bow)).start("crossbow");
        var declared = SkillClaims.of("crossbow").claims();
        assertEquals(Set.of(Resource.HANDS), bow.requested(declared, s));
        on.add(Fact.FOLLOWING);
        assertTrue(gate.test(Set.of()));
        on.add(Fact.RECOVERY);
        assertFalse(gate.test(Set.of()));
        on.remove(Fact.RECOVERY);
        assertTrue(gate.test(Set.of()));
        assertThrows(IllegalArgumentException.class,
                () -> SkillClaims.plan("crossbow").derived(on::contains, Set.of(Resource.LOOK)));
    }

    @Test
    void anyHoldsAnswersExternalReadBacks() {
        assertFalse(gates.anyHolds(Resource.HANDS));
        on.add(Fact.RESTOCK);
        assertTrue(gates.anyHolds(Resource.HANDS));
        assertTrue(gates.anyHolds(Resource.INVENTORY));
        assertFalse(gates.anyHolds(Resource.HANDS, "restock"), "the excepted skill does not count");
        on.clear();
        on.add(Fact.BACKPACK);
        assertTrue(gates.anyHolds(Resource.INVENTORY), "the backpack transaction is a host fact holding INVENTORY");
        assertFalse(gates.anyHolds(Resource.HANDS));
        on.clear();
        on.add(Fact.SLOT);
        assertTrue(gates.anyHolds(Resource.CARRIER));
        assertFalse(gates.anyHolds(Resource.CARRIER, "slot", null), "null excepts nothing");
    }

    @Test
    void onlyMountGatesRunTheirPreparationsInOrder() {
        List<String> calls = new ArrayList<>();
        SkillGates g = new SkillGates(on::contains)
                .prepare("escape", () -> calls.add("flight")).prepare("escape", () -> calls.add("void"));
        g.open("escape");
        g.start("escape").test(Set.of());
        assertTrue(calls.isEmpty());
        g.gate("escape").getAsBoolean();
        assertEquals(List.of("flight", "void"), calls);
    }

    @Test
    void extraFlightPreparationIsInertWithoutAContinuation() {
        var continuation = new io.github.noncontextual.playerecho.brain.skill.mace.FlightContinuation(null, null, s -> null);
        var snapshot = new Snapshot();
        snapshot.descend.voidFall = true;
        long draws = io.github.noncontextual.playerecho.brain.core.Rng.DRAWS[0];
        continuation.prepareTakeover(null, snapshot);
        continuation.prepareTakeover(null, snapshot);
        assertFalse(continuation.takeoverPending());
        assertFalse(continuation.ledgerPending());
        assertEquals(draws, io.github.noncontextual.playerecho.brain.core.Rng.DRAWS[0]);
    }

    @Test
    void interruptTableHasExactlyTheRuledRows() {
        Set<String> rows = new HashSet<>();
        for (Interrupt r : SkillClaims.interrupts()) {
            assertEquals(Fate.SUSPEND, r.fate(), r.holder() + " <- " + r.preempting());
            assertTrue(rows.add(r.holder() + "<-" + r.preempting()), "duplicate row " + r);
        }
        // EMERGE1226
        assertEquals(Set.of("bow<-sustain", "buff<-sustain", "invisibility<-sustain", "mend<-sustain", "pickup<-sustain", "retreat<-sustain", "restock<-sustain",
                "bow<-retreat", "buff<-retreat", "invisibility<-retreat", "mend<-retreat", "pickup<-retreat", "restock<-retreat",
                "webEscape<-sustain", "webEscape<-escape", "webEscape<-descend", "webEscape<-totem",
                "buff<-escape", "invisibility<-escape", "mend<-escape", "pickup<-escape", "restock<-escape",
                "buff<-engageSlotEscape", "invisibility<-engageSlotEscape", "mend<-engageSlotEscape", "pickup<-engageSlotEscape", "restock<-engageSlotEscape",
                "pickup<-engageSlot",
                "douse<-sustain", "douse<-escape", "douse<-descend", "douse<-retreat", "douse<-engageSlotEscape",
                // AI 助手 11-05 对 §8.3 第 1 条：逃生 / 下高处 / 空中恢复 / 起飞 / 逃生情境 Engage 开始时暂停正在跑的（改前它们的门读抢占方）；
                // N3 第 4 步删去逃生 → 进食 / 后撤 / 拉弓三行（避险对回血归需要层：门控 + 承诺锁）
                "lift<-escape",
                "sustain<-descend", "buff<-descend", "invisibility<-descend", "lift<-descend", "engageSlot<-descend", "engageSlotEscape<-descend", "loadout<-descend",
                "lift<-recovery", "loadout<-recovery", "sustain<-recovery", "engageSlot<-recovery",
                "sustain<-lift", "buff<-lift", "invisibility<-lift", "loadout<-lift", "engageSlot<-lift",
                "sustain<-engageSlotEscape", "lift<-engageSlotEscape", "loadout<-engageSlotEscape",
                // legacy_migration S1：命令赶路是腿的正式持有者，回血 / 补给 / 喝药 / 修甲 / 捡东西（AI 助手定）与后撤 / 逃生（裁决 2 过渡续做）开始即挂起它
                "follow<-sustain", "follow<-restock", "follow<-buff", "follow<-mend", "follow<-pickup", "follow<-retreat", "follow<-escape",
                "moveTo<-sustain", "moveTo<-restock", "moveTo<-buff", "moveTo<-mend", "moveTo<-pickup", "moveTo<-retreat", "moveTo<-escape",
                "regroup<-sustain", "regroup<-restock", "regroup<-buff", "regroup<-mend", "regroup<-pickup", "regroup<-retreat", "regroup<-escape",
                // B13（11-07）：补隐身同样挂起命令赶路（S1 漏了这一组）
                "follow<-invisibility", "moveTo<-invisibility", "regroup<-invisibility",
                // 作者 11-06「战斗中也当场取」、11-08 确认（接受短暂停打）：补隐身挂起交战的 Engage 平时位
                "engageSlot<-invisibility"), rows);
        // 抢占方自己有 claims 的（逃生、起飞、逃生情境 Engage）开始时照旧等被抢方（N3 第 4 步删掉了逃生对进食 / 后撤 / 拉弓"立即抢占"的三行）
        for (Interrupt r : SkillClaims.interrupts())
            if (Set.of("escape", "lift", "engageSlotEscape").contains(r.preempting()) && !Set.of("buff", "invisibility", "mend", "pickup", "restock", "webEscape", "douse", "follow", "moveTo", "regroup").contains(r.holder()))
                assertFalse(r.ignoreHolder(), r.holder() + " <- " + r.preempting());
    }

    @Test
    void abandonRowsNeedAnAbort() {
        // 现在没有 abandon 行；check() 对没有中止的 abandon 行抛（宿主建脑时调）
        assertDoesNotThrow(() -> new SkillGates(on::contains).check());
    }

    // ---- 推进契约（X1 第 4 步，design §4.4、AC-X1-7）----

    /** 桩技能：forceEnd 记次数并按 release 放下自己的占用事实；STEP 由测试改 */
    private final class Stub implements io.github.noncontextual.playerecho.brain.skill.Skill {
        final Fact fact;
        final boolean release;
        int ended;
        long step;

        Stub(Fact fact, boolean release) {
            this.fact = fact;
            this.release = release;
        }

        public String id() { return "stub:" + fact; }
        public Set<io.github.noncontextual.playerecho.brain.core.Purpose> purposes() { return Set.of(); }
        public boolean ready(io.github.noncontextual.playerecho.brain.skill.SkillContext c) { return true; }
        public double suitability(io.github.noncontextual.playerecho.brain.skill.SkillContext c) { return 1; }
        public io.github.noncontextual.playerecho.brain.skill.SkillRun start(io.github.noncontextual.playerecho.brain.skill.SkillContext c) { throw new UnsupportedOperationException(); }
        public io.github.noncontextual.playerecho.brain.skill.Status tick(io.github.noncontextual.playerecho.brain.skill.SkillRun r, io.github.noncontextual.playerecho.brain.skill.SkillContext c,
                                                               io.github.noncontextual.playerecho.brain.core.IntentSink out) { return io.github.noncontextual.playerecho.brain.skill.Status.RUNNING; }
        public io.github.noncontextual.playerecho.brain.skill.Interruptibility interruptibility(io.github.noncontextual.playerecho.brain.skill.SkillRun r) { return io.github.noncontextual.playerecho.brain.skill.Interruptibility.ANY; }
        @Override public void forceEnd(Snapshot s) { ended++; if (release) on.remove(fact); }
        @Override public long progress() { return step; }
    }

    private final Snapshot snap = new Snapshot();

    private SkillGates.Watched at(long tick) {
        snap.tick = tick;
        return gates.watch(snap);
    }

    /** 11-05 实机实例 B：载体持有者原地不动 → 飞行一族 60 tick 判卡死：硬结束、放下资源、原地停挂，离开那一格解除 */
    @Test
    void carrierHolderWithoutProgressIsForceEndedAndBenchedInPlace() {
        var lift = new Stub(Fact.LIFT, true);
        gates.skills(java.util.Map.of("lift", lift));
        snap.self.pos = new Vec3(0.5, 70, 0.5);
        on.add(Fact.LIFT);
        int limit = SkillClaims.progress().get("lift").limit();
        assertEquals(60, limit, "flight family limit");
        for (long t = 0; t < limit; t++) assertTrue(at(t).stalls().isEmpty(), "tick " + t);
        var w = at(limit);
        assertEquals(1, w.stalls().size());
        var st = w.stalls().get(0);
        assertEquals("lift", st.skill());
        assertTrue(st.resources().containsAll(EnumSet.of(Resource.LEGS, Resource.CARRIER)));
        assertEquals(limit, st.ticks());
        assertEquals(1, lift.ended);
        assertFalse(on.contains(Fact.LIFT), "forceEnd released the hold");
        assertEquals(1, gates.stalls("lift"));
        assertTrue(gates.benched("lift", snap), "benched where it stalled");
        for (long t = limit + 1; t <= limit + SkillGates.ESCALATE; t++) assertNull(at(t).stuck(), "released: no rebuild");
        snap.self.pos = new Vec3(3.5, 70, 0.5);
        assertFalse(gates.benched("lift", snap), "leaving the cell lifts the bench");
    }

    @Test
    void holderThatDoesNotReleaseAfterForceEndAsksForARebuild() {
        var lift = new Stub(Fact.LIFT, false);
        gates.skills(java.util.Map.of("lift", lift));
        snap.self.pos = new Vec3(0.5, 70, 0.5);
        on.add(Fact.LIFT);
        int limit = SkillClaims.progress().get("lift").limit();
        for (long t = 0; t <= limit; t++) at(t);
        assertEquals(1, lift.ended);
        for (long t = limit + 1; t < limit + SkillGates.ESCALATE; t++) assertNull(at(t).stuck());
        assertEquals("lift", at(limit + SkillGates.ESCALATE).stuck());
    }

    /** 11-05 实机（Umbra 解饿进食重按循环 4 分钟）：每 tick 重按右键、读条在 0 / 1 之间跳不算推进，满 limit 判卡死 */
    @Test
    void repressingUseEveryTickIsNotProgress() {
        snap.self.pos = new Vec3(0.5, 70, 0.5);
        on.add(Fact.SUSTAIN);
        snap.self.usingItem = true;
        int limit = SkillClaims.progress().get("sustain").limit();
        snap.self.useTicks = 1;
        at(0);
        for (long t = 1; t < limit; t++) {
            snap.self.useTicks = (int) (t % 2);
            assertTrue(at(t).stalls().isEmpty(), "tick " + t);
        }
        snap.self.useTicks = 0;
        assertEquals("sustain", at(limit).stalls().get(0).skill());
    }

    /** 每个信号单独都算推进：慢慢挪（累计过 0.1 格）、读条在走、背包在变、技能自报一步；不动、读条停了才计 */
    @Test
    void anyDeclaredSignalCountsAsProgress() {
        snap.self.pos = new Vec3(0.5, 70, 0.5);
        on.add(Fact.LIFT);
        for (long t = 0; t < 300; t++) {
            snap.self.pos = new Vec3(0.5 + 0.04 * t, 70, 0.5);
            assertTrue(at(t).stalls().isEmpty(), "slow drift is movement");
        }
        on.clear();
        on.add(Fact.SUSTAIN);
        snap.self.usingItem = true;
        for (long t = 300; t < 600; t++) {
            snap.self.useTicks = (int) (t - 300);
            assertTrue(at(t).stalls().isEmpty(), "eating: the use timer advances");
        }
        snap.self.usingItem = false;
        int limit = SkillClaims.progress().get("sustain").limit();
        assertEquals(100, limit, "default limit");
        // 最后一次推进在 599（读条走到 299）：之后读条停了、人没动，满 limit tick 判卡死
        long last = 599;
        for (long t = last + 1; t < last + limit; t++) assertTrue(at(t).stalls().isEmpty(), "tick " + t);
        assertEquals("sustain", at(last + limit).stalls().get(0).skill());
        // 补给：站着开盒，背包在变或自报阶段在走就不算卡
        on.clear();
        on.add(Fact.RESTOCK);
        var restock = new Stub(Fact.RESTOCK, true);
        gates.skills(java.util.Map.of("restock", restock));
        snap.self.pos = new Vec3(20.5, 70, 0.5);
        for (long t = 1000; t < 1300; t++) {
            if (t % 50 == 0) restock.step++;
            if (t % 70 == 0) snap.inv.version++;
            assertTrue(at(t).stalls().isEmpty(), "restock reports its own steps");
        }
        assertEquals(0, restock.ended);
    }

    /** 打断表挂起着的持有者不归它管身体：不计；抢占方自己（没有推进）照常判 */
    @Test
    void suspendedHolderIsNotWatched() {
        snap.self.pos = new Vec3(0.5, 70, 0.5);
        on.add(Fact.LIFT);
        assertTrue(open("lift"));
        on.add(Fact.DESCEND);
        assertFalse(open("lift"), "descend started while lift was running: lift suspended");
        var descend = new Stub(Fact.DESCEND, true);
        gates.skills(java.util.Map.of("descend", descend));
        int limit = SkillClaims.progress().get("descend").limit();
        for (long t = 0; t <= limit; t++) at(t);
        assertEquals(0, gates.stalls("lift"), "the suspended lift is not responsible for the body");
        assertEquals(1, gates.stalls("descend"));
    }

    /**
     * 作者 11-20 录像 D：原地连跳（每 12 tick 一跳、顶点高 1.25）不算推进，满 limit 判卡死；垫柱往上、挖井往下（只有竖直位移）照旧算推进
     */
    @Test
    void jumpingInPlaceIsNotProgressButPillaringAndDiggingDownAre() {
        double[] hop = {0, 0.42, 0.75, 1.0, 1.17, 1.25, 1.17, 1.0, 0.75, 0.42, 0, 0};
        on.add(Fact.LIFT);
        int limit = SkillClaims.progress().get("lift").limit();
        long stalledAt = -1;
        for (long t = 0; t < 400 && stalledAt < 0; t++) {
            snap.self.pos = new Vec3(0.5, 68.12 + hop[(int) (t % hop.length)], 0.5);
            if (!at(t).stalls().isEmpty()) stalledAt = t;
        }
        assertTrue(stalledAt >= limit && stalledAt <= limit + hop.length, "hopping in place stalls after the limit, got " + stalledAt);
        on.clear();
        on.add(Fact.DESCEND);
        var descend = new Stub(Fact.DESCEND, true);
        gates.skills(java.util.Map.of("descend", descend));
        for (long t = 1000; t < 1400; t++) {
            snap.self.pos = new Vec3(5.5, 60 - (t - 1000) / 10, 0.5);
            assertTrue(at(t).stalls().isEmpty(), "digging straight down is progress, tick " + t);
        }
        on.clear();
        on.add(Fact.LIFT);
        for (long t = 2000; t < 2400; t++) {
            snap.self.pos = new Vec3(9.5, 60 + (t - 2000) / 10 + hop[(int) (t % hop.length)], 0.5);
            assertTrue(at(t).stalls().isEmpty(), "pillaring up is progress, tick " + t);
        }
        assertEquals(0, descend.ended);
    }
}
