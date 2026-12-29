package io.github.noncontextual.playerecho.brain.skill.ranged;

import io.github.noncontextual.playerecho.brain.CandidateSets;
import io.github.noncontextual.playerecho.brain.assign.Repertoire;
import io.github.noncontextual.playerecho.brain.assign.UnitDraw;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.Difficulty;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.mace.FightValueTest;
import io.github.noncontextual.playerecho.brain.skill.style.CritStyle;
import io.github.noncontextual.playerecho.brain.skill.style.KnockStyle;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** WCART1213（docs/design/role_mix_1213.md）：三种 Wraith 都带矿车，谁拿它开局由分数定 */
class WraithCartOpenerTest {
    static final double[] DISTS = {6, 9, 12, 16};
    static ContentRegistry reg;

    @BeforeAll
    static void load() throws Exception {
        reg = ContentRegistry.load(ContentRegistry.classpath());
    }

    /** foes 名对手并排站在 dist 格外；eating = 他们在吃东西，跑不快 */
    static Snapshot duel(double dist, boolean mace, int foes, boolean eating) {
        Snapshot s = FightValueTest.duel(dist, false, 20, mace);
        s.blast.epf = 16;
        s.inv.slots.put(ItemIds.RAIL, 6);
        s.inv.slots.put(ItemIds.TNT_CART, 7);
        s.inv.slots.put(ItemIds.FLAME_BOW, 2);
        for (int i = 1; i < foes; i++) {
            var e = FightValueTest.duel(dist, false, 20, mace).target();
            e.id = 1 + i;
            e.pos = new Vec3(dist, 0, i);
            e.eye = new Vec3(dist, 1.62, i);
            e.dist = e.pos.length();
            e.reachDist = e.dist - 0.3;
            e.inReach = e.dist < 3;
            s.targets.add(e);
        }
        for (var e : s.targets) e.eating = eating;
        return s;
    }

    static TntCart cart() {
        TierTable tiers = t -> reg.skill("tntCart").tier(String.valueOf(t));
        return new TntCart(tiers, new NoStep());
    }

    /** 每个距离上选中矿车的份额：真的候选、真的选法 */
    static double[] cartShare(String rank, Difficulty.Preset preset, int foes, boolean eating) {
        var prevD = Difficulty.current();
        var prevR = Repertoire.stored();
        double[] share = new double[DISTS.length];
        boolean mace = !rank.equals("wraith_cart");
        int n = 32, draws = 4;
        try {
            Difficulty.set(preset);
            Repertoire.set(Repertoire.of("full"));
            for (long seed = 0; seed < n; seed++) {
                HabitView h = UnitDraw.unit(reg, rank, Rng.seeded(seed), seed).profile();
                for (int i = 0; i < DISTS.length; i++) {
                    var s = duel(DISTS[i], mace, foes, eating);
                    var c = new SkillContext(s, null, null, h, null, Rng.seeded(seed));
                    var cart = cart();
                    var skills = new ArrayList<Skill>(List.of(cart, new KnockStyle(), new CritStyle()));
                    if (mace) skills.add(FightValueTest.mace(h));
                    var entries = new ArrayList<CandidateSets.Entry>();
                    for (Skill k : skills) entries.add(new CandidateSets.Entry(k, h, () -> k.feasible(c, Need.FIGHT), () -> 0, () -> false, () -> k.value(c)));
                    for (int k = 0; k < draws; k++)
                        if (new CandidateSets(entries).choose(Need.FIGHT, s, h, CandidateSets.stream(seed * draws + k), null) == cart) share[i] += 1.0 / n / draws;
                }
            }
        } finally {
            Difficulty.set(prevD);
            Repertoire.set(prevR);
        }
        return share;
    }

    static String show(double[] sh) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < DISTS.length; i++) b.append(String.format(java.util.Locale.ROOT, " %.0fm=%.2f", DISTS[i], sh[i]));
        return b.toString();
    }

    /** 平地单挑、目标站着、6–16 格：带锤的 Wraith 用锤开局（难度 2 与 5） */
    @Test
    void maceWraithsOpenWithTheMaceNotTheCart() {
        for (String rank : new String[]{"wraith", "wraith_spear"})
            for (var preset : new Difficulty.Preset[]{Difficulty.Preset.VETERAN, Difficulty.Preset.PERFECT}) {
                double[] sh = cartShare(rank, preset, 1, false);
                System.out.println("[WCART1213] " + rank + ' ' + preset.id + show(sh));
                for (double v : sh) assertTrue(v <= 0.35, rank + ' ' + preset.id + show(sh));
            }
    }

    /** 对手扎堆时一车炸一片：没有锤的矿车手改用矿车，带锤的同门照样用锤 */
    @Test
    void theWraithWithoutAMaceIsTheOneWhoCartsACrowd() {
        for (var preset : new Difficulty.Preset[]{Difficulty.Preset.VETERAN, Difficulty.Preset.PERFECT}) {
            double[] carter = cartShare("wraith_cart", preset, 3, false), smasher = cartShare("wraith_spear", preset, 3, false);
            double[] alone = cartShare("wraith_cart", preset, 1, false);
            System.out.println("[WCART1213] crowd " + preset.id + " cart" + show(carter) + " spear" + show(smasher) + " cart alone" + show(alone));
            for (int i = 0; i < 2; i++) {
                assertTrue(carter[i] > 0.5, show(carter));
                assertTrue(carter[i] > smasher[i], show(carter) + " / " + show(smasher));
                assertTrue(carter[i] > alone[i], show(carter) + " / " + show(alone));
            }
        }
    }

    /** 目标在吃东西、跑不快时，6–9 格出车比平时值（CARTONE1227） */
    @Test
    void aCartIsWorthMoreAgainstSomeoneEating() {
        HabitView h = UnitDraw.unit(reg, "wraith_cart", Rng.seeded(1), 1).profile();
        for (int i = 0; i < 2; i++) {
            var busy = new SkillContext(duel(DISTS[i], false, 1, true), null, null, h, null, Rng.seeded(1));
            var free = new SkillContext(duel(DISTS[i], false, 1, false), null, null, h, null, Rng.seeded(1));
            assertTrue(cart().value(busy) > cart().value(free));
        }
    }

    /** 矿车手自己那一层的偏好不跟着锤 Wraith 走 */
    @Test
    void theCartWraithKeepsItsOwnCartPreference() {
        TntCart cart = cart();
        for (long seed = 0; seed < 8; seed++)
            assertEquals(4.5, cart.preference(UnitDraw.unit(reg, "wraith_cart", Rng.seeded(seed), seed).profile()), 1e-9);
    }

    /** 平地：没有挡爆台阶 */
    static final class NoStep implements TntCart.Port {
        public TntCart.Plan plan(Snapshot s, boolean crossbow, java.util.function.ToDoubleFunction<Vec3> worth, double power) { return null; }
        public boolean admit(long tick) { return true; }
        public TntCart.Click place(TntCart.Plan plan, TntCart.Stage stage, boolean observeCart) { return null; }
        public boolean preshot(TntCart.Plan plan, double speed) { return true; }
        public Vec3 shot(TntCart.Plan plan, boolean crossbow, double speed) { return null; }
        public boolean safe(TntCart.Plan plan, double power) { return true; }
        public void event(String message) {}
    }
}
