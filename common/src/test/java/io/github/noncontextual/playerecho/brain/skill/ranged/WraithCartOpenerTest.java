package io.github.noncontextual.playerecho.brain.skill.ranged;

import io.github.noncontextual.playerecho.brain.assign.Repertoire;
import io.github.noncontextual.playerecho.brain.assign.UnitDraw;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.Difficulty;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.style.AttackUtility;
import io.github.noncontextual.playerecho.brain.skill.style.StyleDecl;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** WCART1213（docs/design/role_mix_1213.md）：矛锤 Wraith 平地单挑开局，矿车在 FIGHT 抽签里的份额 */
class WraithCartOpenerTest {
    static final double[] DISTS = {6, 9, 12, 16};

    static Snapshot duel(double dist) {
        Snapshot s = new Snapshot();
        s.self.pos = Vec3.ZERO;
        s.self.eye = new Vec3(0, 1.62, 0);
        s.self.onGround = true;
        s.self.attackProgress = 1f;
        s.inv.bestMeleeDmg = 11f;
        s.inv.bestMeleeCd = 12.5f;
        s.inv.slots.put(ItemIds.RAIL, 2);
        s.inv.slots.put(ItemIds.TNT_CART, 3);
        s.inv.slots.put(ItemIds.FLAME_BOW, 4);
        s.inv.arrows = 64;
        s.mace.carries = true;
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.id = 1;
        e.visible = true;
        e.dist = dist;
        e.reachDist = dist - 0.3;
        e.pos = new Vec3(dist, 0, 0);
        e.eye = new Vec3(dist, 1.62, 0);
        e.estVel = Vec3.ZERO;
        s.targets.add(e);
        return s;
    }

    static TntCart cart(ContentRegistry reg) {
        TierTable tiers = t -> reg.skill("tntCart").tier(String.valueOf(t));
        return new TntCart(tiers, new NoStep());
    }

    /** 矿车在 FIGHT 抽签里对锤的平均份额（EngageSlot 的权重 = StyleDecl.MACE × engageFactor，同 CandidateSets）；eating = 目标在吃东西（出车条令） */
    static double[] cartShare(ContentRegistry reg, String rank, Difficulty.Preset preset, int n, boolean eating) {
        var prevD = Difficulty.current();
        var prevR = Repertoire.stored();
        double[] share = new double[DISTS.length];
        try {
            Difficulty.set(preset);
            Repertoire.set(Repertoire.of("full"));
            TntCart cart = cart(reg);
            for (long seed = 0; seed < n; seed++) {
                HabitView h = UnitDraw.unit(reg, rank, Rng.seeded(seed), seed).profile();
                for (int i = 0; i < DISTS.length; i++) {
                    Snapshot s = duel(DISTS[i]);
                    s.targets.getFirst().eating = eating;
                    var c = new SkillContext(s, null, null, h, null, Rng.seeded(seed));
                    double wc = Skill.weight(cart, h, 0) * cart.selectionFactor(c);
                    double we = StyleDecl.MACE.preference(h) * Skill.tierFactor(StyleDecl.MACE.tier(h)) * AttackUtility.engageFactor(s);
                    share[i] += wc / (wc + we) / n;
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

    /** WCART1213：平地、目标站着、6–16 格，锤占多数（难度 2 与 5） */
    @Test
    void maceWraithsOpenWithTheMaceNotTheCart() throws Exception {
        var reg = ContentRegistry.load(ContentRegistry.classpath());
        StringBuilder out = new StringBuilder();
        boolean bad = false;
        for (String rank : new String[]{"wraith", "wraith_spear"})
            for (var preset : new Difficulty.Preset[]{Difficulty.Preset.VETERAN, Difficulty.Preset.PERFECT}) {
                double[] sh = cartShare(reg, rank, preset, 64, false);
                out.append(rank).append(' ').append(preset.id).append(':').append(show(sh)).append("; ");
                for (double v : sh) bad |= v >= 0.5;
            }
        System.out.println("[WCART1213] open-field cart share " + out);
        assertFalse(bad, "cart share >= 0.5: " + out);
    }

    /** 矿车仍是情境招：目标在吃东西（出车条令）时 6–9 格照样常出车 */
    @Test
    void theCartStaysASituationalToolForMaceWraiths() throws Exception {
        var reg = ContentRegistry.load(ContentRegistry.classpath());
        double[] sh = cartShare(reg, "wraith_spear", Difficulty.Preset.PERFECT, 64, true);
        System.out.println("[WCART1213] eating-target cart share wraith_spear perfect:" + show(sh));
        assertTrue(sh[0] > 0.2 && sh[1] > 0.2, show(sh));
    }

    /** 矿车手自己那一层的偏好不跟着锤 Wraith 走 */
    @Test
    void theCartWraithKeepsItsOwnCartPreference() throws Exception {
        var reg = ContentRegistry.load(ContentRegistry.classpath());
        TntCart cart = cart(reg);
        for (long seed = 0; seed < 8; seed++)
            assertEquals(4.5, cart.preference(UnitDraw.unit(reg, "wraith_cart", Rng.seeded(seed), seed).profile()), 1e-9);
    }

    /** 平地：没有挡爆台阶 */
    static final class NoStep implements TntCart.Port {
        public TntCart.Plan plan(Snapshot s, boolean crossbow, double distance, double power) { return null; }
        public boolean admit(long tick) { return true; }
        public TntCart.Click place(TntCart.Plan plan, TntCart.Stage stage, boolean observeCart) { return null; }
        public boolean preshot(TntCart.Plan plan, double speed) { return true; }
        public Vec3 shot(TntCart.Plan plan, boolean crossbow, double speed) { return null; }
        public boolean safe(TntCart.Plan plan, double power) { return true; }
        public void event(String message) {}
    }
}
