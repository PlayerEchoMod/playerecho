package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.CandidateSets;
import io.github.noncontextual.playerecho.brain.assign.UnitDraw;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.skill.ranged.BowShot;
import io.github.noncontextual.playerecho.brain.skill.style.*;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** 「打」的各招按同一种分选（docs/design/utility_unify_1211.md「打的十二个做法」）：改局面，招自己换；多一招，不用登记 */
public class FightValueTest {
    static ContentRegistry reg;

    @BeforeAll
    static void load() throws Exception {
        reg = ContentRegistry.load(ContentRegistry.classpath());
    }

    /** 两个人平地面对面：都是满套保护 IV 下界合金，我有剑、弓和 64 支箭；mace = 另带锤、风弹、烟花、鞘翅 */
    public static Snapshot duel(double dist, boolean shield, double hp, boolean mace) {
        Snapshot s = new Snapshot();
        s.self.pos = Vec3.ZERO;
        s.self.eye = new Vec3(0, 1.62, 0);
        s.self.onGround = s.self.canSprint = true;
        s.self.attackProgress = 1f;
        s.self.attackPerTick = 12.5f;
        s.self.hp = (float) hp;
        s.self.armor = 20;
        s.self.toughness = 12;
        s.self.protEpf = 16;
        s.self.mainHandClass = "sword";
        s.inv.heldDamage = s.inv.bestMeleeDmg = 11f;
        s.inv.bestMeleeCd = 12.5f;
        s.inv.bowPowerDmg = 19f;
        s.inv.bowSlot = 2;
        s.inv.arrows = 64;
        s.inv.slots.put(ItemIds.BOW, 2);
        s.mace.probed = s.mace.column = true;
        s.mace.headroom = 40;
        s.mace.sword = 0;
        if (mace) {
            s.mace.carries = true;
            s.mace.mace = 1;
            s.mace.density = 5;
            s.mace.wind = 3;
            s.mace.winds = 32;
            s.inv.slots.put(ItemIds.WIND, 3);
            s.mace.firework = 4;
            s.mace.fireworks = s.mace.rocketStock = 64;
            s.mace.fireworkFlight = 1;
            s.inv.slots.put(ItemIds.ROCKET, 4);
            s.inv.counts.put(ItemIds.ROCKET, 64);
            s.mace.elytraUsable = true;
            s.mace.elytraHotbar = 5;
        }
        var e = new Snapshot.EnemyView();
        e.id = 1;
        e.visible = e.onGround = true;
        e.armor = 20;
        e.toughness = 12;
        e.glintPieces = 4;
        e.mainHandClass = "sword";
        e.facingDot = 1;
        e.headYaw = 90;
        e.blocking = e.raising = shield;
        s.targets.add(e);
        at(s, dist);
        return s;
    }

    static void at(Snapshot s, double dist) {
        var e = s.target();
        e.dist = dist;
        e.reachDist = dist - 0.3;
        e.inReach = dist < 3;
        e.pos = new Vec3(dist, 0, 0);
        e.eye = new Vec3(dist, 1.62, 0);
    }

    public static EngageSlot mace(HabitView h) {
        var air = new MaceAir(t -> reg().skill("mace").tier(String.valueOf(t)));
        var lifts = new ArrayList<EngageSlot.Candidate>();
        for (var lift : MaceAir.Lift.values()) lifts.add(new EngageSlot.Candidate(lift.key, air.entry(lift), lift.weightKey));
        return new EngageSlot(lifts, air, null, (ResolvedProfile) h);
    }

    private static ContentRegistry reg() {
        return reg == null ? ContentRegistry.get() : reg;
    }

    /** 一名抽出来的兵和他的全部候选；同一批对象可以跨局面用 */
    static final class Bot {
        final HabitView h;
        final List<Skill> skills = new ArrayList<>();
        final BowShot bow = new BowShot(t -> reg.skill("bowShot").tier(String.valueOf(t)));
        final long seed;
        Snapshot s;

        Bot(String rank, long seed, boolean mace, Skill... more) {
            this.seed = seed;
            h = UnitDraw.unit(reg, rank, Rng.seeded(seed), seed).profile();
            skills.addAll(List.of(bow, new KnockStyle(), new CritStyle()));
            if (mace) skills.add(mace(h));
            skills.addAll(List.of(more));
        }

        SkillContext see(Snapshot s) {
            this.s = s;
            long from = s.tick;
            for (int i = 0; i < 80; i++) {
                s.tick = from + i;
                bow.observe(s, h);
            }
            return context();
        }

        SkillContext context() {
            return new SkillContext(s, null, null, h, Purpose.ATTACK, Rng.seeded(seed));
        }

        CandidateSets sets() {
            var entries = new ArrayList<CandidateSets.Entry>();
            for (Skill k : skills) entries.add(new CandidateSets.Entry(k, h, () -> k.feasible(context(), Need.FIGHT),
                    () -> k.commitment(context()), () -> k.holdsSelection(context()), () -> k.value(context())));
            return new CandidateSets(entries);
        }

        Skill pick(Snapshot s) {
            see(s);
            return sets().choose(Need.FIGHT, s, h, CandidateSets.stream(seed), null);
        }
    }

    /** 没有名字、偏好和档的登记，只会报分数 */
    private static Skill unheard(double[] score) {
        return new Skill() {
            @Override public String id() { return "never registered anywhere"; }
            @Override public boolean ready(SkillContext c) { return true; }
            @Override public Need serves() { return Need.FIGHT; }
            @Override public double value(SkillContext c) { return score[0]; }
            @Override public SkillRun start(SkillContext c) { throw new UnsupportedOperationException(); }
            @Override public Status tick(SkillRun r, SkillContext c, IntentSink out) { return Status.RUNNING; }
        };
    }

    @Test
    void anAttackNobodyRegisteredIsChosenOnItsScoreAlone() {
        double[] score = {0};
        var odd = unheard(score);
        for (boolean mace : new boolean[]{false, true})
            for (double dist : new double[]{2, 4, 12, 25})
                for (long seed = 0; seed < 12; seed++) {
                    var bot = new Bot(mace ? "commander" : "soldier", seed, mace, odd);
                    var s = duel(dist, false, 20, mace);
                    var c = bot.see(s);
                    double best = Double.NEGATIVE_INFINITY, worst = Double.POSITIVE_INFINITY;
                    for (Skill k : bot.skills) if (k != odd && k.feasible(c, Need.FIGHT)) {
                        best = Math.max(best, k.value(c));
                        worst = Math.min(worst, k.value(c));
                    }
                    score[0] = best + 5;
                    assertSame(odd, bot.sets().choose(Need.FIGHT, s, bot.h, CandidateSets.stream(seed), null), "best score, " + dist);
                    score[0] = worst - 5;
                    assertNotSame(odd, bot.sets().choose(Need.FIGHT, s, bot.h, CandidateSets.stream(seed), null), "worst score, " + dist);
                }
    }

    /** 选招的代码里没有任何一招的名字：不看 id，也不看是哪个类 */
    @Test
    void theChooserKnowsNoAttackByName() throws Exception {
        var names = new TreeSet<String>();
        for (Skill k : new Bot("commander", 0, true).skills) {
            names.add('"' + k.id() + '"');
            names.add(k.getClass().getSimpleName());
        }
        for (var decl : List.of(StyleDecl.KNOCK, StyleDecl.CRIT, StyleDecl.SKIRMISH, StyleDecl.BOW, StyleDecl.CROSSBOW, StyleDecl.MACE, StyleDecl.DRAGON_WAIT))
            names.add('"' + decl.prefKey() + '"');
        names.addAll(List.of("TntCart", "\"tntCart\"", "TridentThrow", "\"tridentThrow\"", "Pour", "\"pour\"", "HeightPlay", "\"heightPlay\"",
                "CrossbowStyle", "\"crossbowStyle\"", "SkirmishStyle", "\"skirmishStyle\"", "DragonWaitStyle", "\"dragonWaitStyle\"", ".id().equals"));
        Path src = Path.of("src/main/java/io/github/noncontextual/playerecho/brain");
        if (!Files.exists(src)) src = Path.of("common").resolve(src);
        for (String file : List.of("CandidateSets.java", "core/WeightedChoice.java")) {
            String text = Files.readString(src.resolve(file));
            for (String name : names) assertFalse(text.contains(name), file + " mentions " + name);
        }
    }

    /** 每名兵装备不变，只挪对手、只让他举盾：弓、走过去砍、上天砸，各在自己最值的局面里出来 */
    @Test
    void theSameKitPicksDifferentAttacksAsDistanceAndShieldChange() {
        int swapped = 0, shielded = 0, n = 24;
        for (long seed = 0; seed < n; seed++) {
            var bot = new Bot("soldier", seed, false);
            var near = duel(2.5, false, 20, false);
            var far = duel(30, false, 20, false);
            var guard = duel(30, true, 20, false);
            // 甲薄的对手，箭和剑都打得进去，差距看得清
            for (var s : List.of(near, far, guard)) {
                s.target().armor = s.target().toughness = s.target().glintPieces = 0;
                s.target().estVel = new Vec3(0.1, 0, 0);
            }
            assertNotSame(bot.bow, bot.pick(near), "贴着脸不掏弓");
            var c = bot.see(far);
            double open = bot.bow.value(c), walk = AttackUtility.ground(far);
            assertTrue(open > walk, "追不上的人，箭比腿值: " + open + " / " + walk);
            c = bot.see(guard);
            assertTrue(bot.bow.value(c) < open, "箭射在盾上");
            if (bot.pick(far) == bot.bow) swapped++;
            if (bot.bow.value(c) - AttackUtility.ground(guard) < open - walk) shielded++;
        }
        assertTrue(swapped > n / 2, "够不着时多半改用弓: " + swapped);
        assertEquals(n, shielded, "举盾以后弓领先得少了");
    }

    /** 锤兵同一套装备：第一次被问就要算上天值不值；对手远到砸不到时，上天那份自己消失 */
    @Test
    void goingUpCountsFromTheFirstQuestionAndFadesWithDistance() {
        int up = 0, n = 24;
        for (long seed = 0; seed < n; seed++) {
            var bot = new Bot("commander", seed, true);
            var slot = (EngageSlot) bot.skills.getLast();
            var close = duel(8, false, 20, true);
            double lead = slot.value(bot.see(close)) - AttackUtility.ground(close);
            assertTrue(lead >= 0);
            if (lead > 0) up++;
            var far = new Bot("commander", seed, true);
            var away = duel(30, false, 20, true);
            double gone = ((EngageSlot) far.skills.getLast()).value(far.see(away)) - AttackUtility.ground(away);
            assertTrue(gone <= lead, "30 格外不会比 8 格更值得上天: " + gone + " / " + lead);
        }
        assertTrue(up > n / 2, String.valueOf(up));
    }

    /** 对手在几格里来回晃、剑一下一下蓄着：分数每 tick 都在动，选中的招不能跟着跳 */
    @Test
    void aJitteringTargetDoesNotFlipTheAttackEveryFewTicks() {
        for (boolean mace : new boolean[]{false, true})
            for (double dist : new double[]{4, 9, 14, 25}) {
                int flips = 0, n = 12, ticks = 200;
                for (long seed = 0; seed < n; seed++) {
                    var bot = new Bot(mace ? "commander" : "soldier", seed, mace);
                    var s = duel(dist, false, 20, mace);
                    bot.see(s);
                    var sets = bot.sets();
                    var rng = CandidateSets.stream(seed);
                    var wobble = Rng.seeded(seed);
                    Skill running = null;
                    for (int i = 0; i < ticks; i++) {
                        s.tick++;
                        at(s, dist + 0.8 * Math.sin(i / 7.0) + 0.3 * wobble.nextDouble());
                        s.self.attackProgress = Math.min(1f, (i % 13) / 12.5f);
                        s.target().raising = s.target().blocking = i % 50 < 12;
                        bot.bow.observe(s, bot.h);
                        var next = sets.choose(Need.FIGHT, s, bot.h, rng, running);
                        if (running != null && next != running) flips++;
                        running = next;
                    }
                }
                double every = flips == 0 ? ticks : (double) n * ticks / flips;
                System.out.printf(Locale.ROOT, "[fight-hold] mace=%s dist=%.0f one change per %.0f ticks%n", mace, dist, every);
                assertTrue(every > 40, "mace=" + mace + " dist=" + dist + " changes every " + every);
            }
    }
}
