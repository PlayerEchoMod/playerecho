package io.github.noncontextual.playerecho.brain.skill;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.data.SkillDef;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** AC-FSK-2：浮点档在相邻两档之间插值；整数档返回原对象，门控（method / null）取整数档 */
class TierLerpTest {
    static final String[] TABLES = {"aim", "reaction", "axeBreak", "hitSelect", "pCrit", "keepRange", "kbDisplacement", "mace", "descend"};

    static TierTable table(SkillDef d) {
        return t -> d.tier(String.valueOf(t));
    }

    static double mid(double a, double b) {
        return (a + b) / 2;
    }

    @Test
    void integerTiersReturnTheSameObject() {
        ContentRegistry reg = ContentRegistry.get();
        for (String id : TABLES) {
            SkillDef d = reg.skill(id);
            TierTable t = table(d);
            for (int k = 0; k <= d.maxTier; k++) assertSame(t.at(k), TierLerp.at(t, k), id + " tier " + k);
            assertSame(t.at(d.maxTier), TierLerp.at(t, d.maxTier + 0.7), id + " above max tier");
        }
    }

    @Test
    void halfTierIsTheMidpoint() {
        ContentRegistry reg = ContentRegistry.get();
        int checked = 0, mixes = 0;
        for (String id : TABLES) {
            SkillDef d = reg.skill(id);
            TierTable t = table(d);
            JsonObject tiers = d.json.getAsJsonObject("tiers");
            for (int k = 0; k < d.maxTier; k++) {
                ProfParams lo = t.at(k), hi = t.at(k + 1), p = TierLerp.at(t, k + 0.5);
                if (lo == null) {
                    assertNull(p, id + " " + k + ".5: lower tier cannot -> cannot");
                    continue;
                }
                assertEquals(lo.method(), p.method(), id + " method gated by the integer tier");
                if (hi == null) {
                    assertSame(lo, p);
                    continue;
                }
                for (Map.Entry<String, JsonElement> e : tiers.getAsJsonObject(String.valueOf(k)).entrySet()) {
                    String key = e.getKey();
                    JsonElement v = e.getValue();
                    boolean number = v.isJsonPrimitive() && v.getAsJsonPrimitive().isNumber();
                    boolean dist = v.isJsonObject() && v.getAsJsonObject().has("dist");
                    if (!number && !dist) continue;
                    double hn = hi.num(key, Double.NaN);
                    if (number) {
                        double expect = Double.isNaN(hn) ? v.getAsDouble() : mid(v.getAsDouble(), hn);
                        assertEquals(expect, p.num(key, Double.NaN), 1e-9, id + " " + k + ".5 " + key);
                        checked++;
                        continue;
                    }
                    Dist a = lo.dist(key), b;
                    try {
                        b = hi.dist(key);
                    } catch (IllegalArgumentException ex) {
                        assertEquals(a, p.dist(key), id + " " + key + " missing above -> lower value");
                        continue;
                    }
                    Dist m = p.dist(key);
                    checked++;
                    if (m instanceof TierLerp.Mix) {
                        mixes++;
                        continue;
                    }
                    if (a instanceof Dist.Fixed fa && b instanceof Dist.Fixed fb) assertEquals(mid(fa.v(), fb.v()), ((Dist.Fixed) m).v(), 1e-9, id + key);
                    else if (m instanceof Dist.Uniform um) {
                        double alo = a instanceof Dist.Uniform ua ? ua.lo() : ((Dist.Fixed) a).v(), ahi = a instanceof Dist.Uniform ua ? ua.hi() : ((Dist.Fixed) a).v();
                        double blo = b instanceof Dist.Uniform ub ? ub.lo() : ((Dist.Fixed) b).v(), bhi = b instanceof Dist.Uniform ub ? ub.hi() : ((Dist.Fixed) b).v();
                        double elo = mid(alo, blo), ehi = mid(ahi, bhi);
                        if (um.integer()) {
                            elo = Math.round(elo);
                            ehi = Math.max(elo, Math.round(ehi));
                        }
                        assertEquals(elo, um.lo(), 1e-9, id + " " + key + " lo");
                        assertEquals(ehi, um.hi(), 1e-9, id + " " + key + " hi");
                    } else if (m instanceof Dist.ExGaussian em) {
                        var ea = (Dist.ExGaussian) a;
                        var eb = (Dist.ExGaussian) b;
                        assertEquals(mid(ea.mu(), eb.mu()), em.mu(), 1e-9);
                        assertEquals(mid(ea.sigma(), eb.sigma()), em.sigma(), 1e-9);
                        assertEquals(mid(ea.tau(), eb.tau()), em.tau(), 1e-9);
                    } else if (m instanceof Dist.Bernoulli bm) {
                        double pa = a instanceof Dist.Bernoulli ba ? ba.p() : ((Dist.Fixed) a).v(), pb = b instanceof Dist.Bernoulli bb ? bb.p() : ((Dist.Fixed) b).v();
                        assertEquals(mid(pa, pb), bm.p(), 1e-9, id + " " + key);
                    } else if (m instanceof Dist.Normal nm) {
                        var na = (Dist.Normal) a;
                        assertEquals(mid(na.mu(), b instanceof Dist.Normal nb ? nb.mu() : ((Dist.Fixed) b).v()), nm.mu(), 1e-9);
                    } else fail(id + " " + key + ": unexpected interpolated dist " + m);
                }
            }
        }
        System.out.printf("AC-FSK-2: %d interpolated params checked, %d mixtures%n", checked, mixes);
        assertTrue(checked > 50);
    }

    /** 不同族按 u 混合：mace axeBreak.g 档 2 是 empirical {2..5}、档 3 是机制下限 fixed 1，2.5 时抽到 1 的份额 = 0.5 */
    @Test
    void mixtureShare() {
        TierTable t = table(ContentRegistry.get().skill("mace"));
        Dist m = TierLerp.at(t, 2.5).dist("axeBreak.g");
        assertInstanceOf(TierLerp.Mix.class, m);
        Rng rng = Rng.seeded(9);
        int n = 20000, hi = 0;
        for (int i = 0; i < n; i++) {
            double v = m.sample(rng);
            assertTrue(v >= 1 && v <= 5, "support " + v);
            if (v == 1) hi++;
        }
        assertEquals(0.5, hi / (double) n, 4 * Math.sqrt(0.25 / n), "share from the upper tier " + hi + "/" + n);
    }

    /** 低档不会 → 不会（hitSelect 1.7）；高档缺键 → 低档的值 */
    @Test
    void gatesAndMissingKeys() {
        TierTable hs = table(ContentRegistry.get().skill("hitSelect"));
        assertNull(TierLerp.at(hs, 1.7));
        assertNotNull(TierLerp.at(hs, 2.0));
        ProfParams lo = stub(1, Map.of("a", 1.0, "only", 7.0)), hi = stub(2, Map.of("a", 3.0));
        TierTable t = k -> k == 0 ? lo : k == 1 ? hi : null;
        ProfParams p = TierLerp.at(t, 0.25);
        assertEquals(1.5, p.num("a", -1), 1e-9);
        assertEquals(7.0, p.num("only", -1), 1e-9);
        assertEquals(-1, p.num("none", -1), 1e-9);
        assertSame(hi, TierLerp.at(t, 1.5), "no tier 2 -> tier 1 as is");
    }

    /** AC-FSK-2 改写稿（I5）/ AC-PARAM-6 ④⑥⑩：选招只看整数档，x = 2.1 与 2.9 同档；多关键原子取最低；选项档 = min(maxTier, 原子档) */
    @Test
    void optionTierIntegerOnly() {
        Map<String, Double> v = new java.util.HashMap<>(Map.of("tier.jumpCrit", 2.1, "tier.sprintReset", 2.9, "tier.swing", 3.0,
                "tier.windThrow", 3.0, "tier.maceSmash", 2.4));
        HabitView h = new HabitView() {
            public double num(String path, double fallback) {
                return v.getOrDefault(path, fallback);
            }

            public String str(String path, String fallback) {
                return fallback;
            }
        };
        assertEquals(2, Proficiency.optionTier(h, "critTiming"));
        assertEquals(2, Proficiency.optionTier(h, "sprintHit"));
        assertEquals(1, Proficiency.optionTier(h, "plainHit"), "plainHit maxTier 1");
        assertEquals(3, Proficiency.optionTier(h, "groundMelee"), "groundMelee = swing");
        assertEquals(2, Proficiency.optionTier(h, "windJumpSmash:height"), "min(windThrow 3, maceSmash 2)");
        v.put("tier.pursuit", 3.0);
        assertEquals(3, Proficiency.optionTier(h, "pursue"), "the execution table has no keyAtoms");
        v.put("tier.pearlThrow", 1.8);
        assertEquals(1, Proficiency.optionTier(h, "pearlWind:height"));
        v.put("tier.swing", 1.0);
        assertEquals(1, Proficiency.optionTier(h, "plainHit"));
        assertEquals(1, Proficiency.optionTier(h, "groundMelee"));
        assertEquals(2.4, TierLerp.num(new double[]{0.5, 1, 1.8, 3}, 2.5), 1e-9);
    }

    static ProfParams stub(int tier, Map<String, Double> m) {
        return new ProfParams() {
            public int tier() {
                return tier;
            }

            public String method() {
                return null;
            }

            public Dist dist(String key) {
                if (!m.containsKey(key)) throw new IllegalArgumentException(key);
                return new Dist.Fixed(m.get(key));
            }

            public double num(String key, double fallback) {
                return m.getOrDefault(key, fallback);
            }
        };
    }
}
