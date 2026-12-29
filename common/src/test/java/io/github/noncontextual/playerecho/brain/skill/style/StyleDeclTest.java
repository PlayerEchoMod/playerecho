package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.skill.melee.AimTrack;
import io.github.noncontextual.playerecho.brain.skill.melee.Strafe;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.mace.EngageSlot;
import io.github.noncontextual.playerecho.brain.skill.ranged.BowShot;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 打法声明（v3_contracts §1.4 / §1.6，M3a）：每个打法服务 FIGHT、偏好读 style.&lt;name&gt;、档读现有档键（0 不进候选）；
 * 零件（侧移、瞄准）不声明服务（它们不是候选）
 */
class StyleDeclTest {
    static final List<StyleDecl> ALL = List.of(StyleDecl.KNOCK, StyleDecl.CRIT, StyleDecl.SKIRMISH, StyleDecl.BOW, StyleDecl.CROSSBOW, StyleDecl.MACE, StyleDecl.DRAGON_WAIT);

    static HabitView habits(Map<String, Double> m) {
        return new HabitView() {
            public double num(String path, double fallback) { return m.getOrDefault(path, fallback); }

            public String str(String path, String fallback) { return fallback; }
        };
    }

    @Test
    void everyStyleServesFightAndPartsDoNot() {
        assertEquals(Need.FIGHT, new BowShot(t -> null).serves());
        assertEquals(Need.FIGHT, new EngageSlot(List.of(), null, null, null).serves());
        assertEquals(Need.FIGHT, new DragonWaitStyle().serves());
        assertEquals(Need.FIGHT, new CrossbowStyle().serves());
        assertEquals(Need.FIGHT, new KnockStyle().serves());
        assertEquals(Need.FIGHT, new CritStyle().serves());
        assertEquals(Need.FIGHT, new SkirmishStyle().serves());
        assertNull(new AttackRoster().add(new CritStyle()).mount(new Approach(null)).fight().serves(), "the fight mount hosts the styles, it is not a candidate itself");
        assertNull(new Strafe().serves(), "parts are not candidates");
        assertNull(new AimTrack().serves(), "parts are not candidates");
    }

    /** 统一进攻层：弓、弩、近战族同在层 0 按期望伤害效用竞争，等高空龙在层 1 兜底。 */
    @Test
    void rangedWeaponsShareALayerAheadOfDragonWaitingAndMelee() {
        assertEquals(FightStyle.ATTACK, new BowShot(t -> null).fallback(Need.FIGHT));
        assertEquals(FightStyle.ATTACK, new CrossbowStyle().fallback(Need.FIGHT));
        assertEquals(new BowShot(t -> null).fallback(Need.FIGHT), new CrossbowStyle().fallback(Need.FIGHT));
        assertEquals(FightStyle.DRAGON, new DragonWaitStyle().fallback(Need.FIGHT));
        for (var k : List.of(new KnockStyle(), new CritStyle(), new SkirmishStyle())) assertEquals(FightStyle.ATTACK, k.fallback(Need.FIGHT), k.id());
        assertTrue(FightStyle.ATTACK < FightStyle.DRAGON);
        var roster = new AttackRoster().add(new KnockStyle()).add(new CrossbowStyle());
        assertEquals(List.of("knockStyle", "crossbowStyle"),
                roster.mount(new Approach(null)).fight().techniques().stream().map(k -> k.id()).toList());
        assertThrows(IllegalArgumentException.class, () -> roster.add(new KnockStyle()));
    }

    @Test
    void preferenceChangesTheActualChoiceAndNeverEnablesAnUnlearnedWeapon() {
        var bow = new BowShot(t -> null);
        var crossbow = new CrossbowStyle();
        var options = new io.github.noncontextual.playerecho.brain.CandidateSets(List.of(
                new io.github.noncontextual.playerecho.brain.CandidateSets.Entry(bow, null, () -> true, () -> 0),
                new io.github.noncontextual.playerecho.brain.CandidateSets.Entry(crossbow, null, () -> true, () -> 0)));
        var snap = new io.github.noncontextual.playerecho.brain.core.Snapshot();
        int bowPreferred = 0;
        int crossbowPreferred = 0;
        for (int seed = 0; seed < 100; seed++) {
            var towardsBow = habits(Map.of("style.bow", 4.0, "style.crossbow", 1.0));
            var towardsCrossbow = habits(Map.of("style.bow", 1.0, "style.crossbow", 4.0));
            if (options.choose(Need.FIGHT, snap, towardsBow, io.github.noncontextual.playerecho.brain.CandidateSets.stream(seed), null) == bow)
                bowPreferred++;
            if (options.choose(Need.FIGHT, snap, towardsCrossbow, io.github.noncontextual.playerecho.brain.CandidateSets.stream(seed), null) == crossbow)
                crossbowPreferred++;
        }
        assertTrue(bowPreferred > 65 && crossbowPreferred > 65);
        assertSame(bow, options.choose(Need.FIGHT, snap, habits(Map.of("style.crossbow", 100.0, "tier.crossbowVolley", 0.0)),
                io.github.noncontextual.playerecho.brain.CandidateSets.stream(0), null));
    }

    @Test
    void preferenceReadsTheStyleHabitWithDefaultOne() {
        HabitView h = habits(Map.of("style.bow", 2.5, "style.knock", -1.0));
        assertEquals(2.5, StyleDecl.BOW.preference(h));
        assertEquals(0, StyleDecl.KNOCK.preference(h), "negative clamps to 0");
        assertEquals(1, StyleDecl.MACE.preference(h), "missing = 1");
        assertEquals(1, StyleDecl.CROSSBOW.preference(null));
        for (StyleDecl d : ALL) assertEquals("style." + d.name(), d.prefKey());
    }

    @Test
    void defaultsDeclareIndependentRangedPreferenceDistributions() throws Exception {
        JsonObject root;
        try (var r = new InputStreamReader(StyleDeclTest.class.getResourceAsStream("/fakesoldiers/defaults.json"), StandardCharsets.UTF_8)) {
            root = JsonParser.parseReader(r).getAsJsonObject();
        }
        JsonObject style = root.getAsJsonObject("habits").getAsJsonObject("style");
        for (StyleDecl d : ALL) {
            JsonObject leaf = style.getAsJsonObject(d.name());
            assertNotNull(leaf, d.name());
            if (d == StyleDecl.BOW || d == StyleDecl.CROSSBOW) {
                var distribution = leaf.getAsJsonObject("perUnit");
                assertEquals("lognormal", distribution.get("dist").getAsString());
                assertEquals(d == StyleDecl.BOW ? 0.3 : 1.0, distribution.get("median").getAsDouble(), d.name());
                assertTrue(distribution.get("sigma").getAsDouble() > 0);
            } else {
                assertEquals(1.0, leaf.get("value").getAsDouble(), d.name());
                assertFalse(leaf.has("perUnit") || leaf.has("dist"), d.name());
            }
        }
    }

    @Test
    void tiersComeFromExistingKeys() {
        // 近战 / 游击：挥手档，下限 1（没有每兵档时按 tier.base，缺省 1）
        assertEquals(1, StyleDecl.KNOCK.tier(habits(Map.of("tier.swing", 0.0))));
        assertEquals(2, StyleDecl.CRIT.tier(habits(Map.of("tier.swing", 2.7))));
        assertEquals(1, StyleDecl.SKIRMISH.tier(habits(Map.of())));
        // 弓：tier.bowShot，缺省 3；整数档
        assertEquals(3, StyleDecl.BOW.tier(habits(Map.of())));
        assertEquals(0, StyleDecl.BOW.tier(habits(Map.of("tier.bowShot", 0.6))));
        assertEquals(2, StyleDecl.BOW.tier(habits(Map.of("tier.bowShot", 2.4))));
        // 锤：组内最好一项（空战 maceSmash、地面挥手档下限 1）
        assertEquals(3, StyleDecl.MACE.tier(habits(Map.of("tier.maceSmash", 3.0, "tier.swing", 1.0))));
        assertEquals(1, StyleDecl.MACE.tier(habits(Map.of("tier.maceSmash", 0.0, "tier.swing", 0.0))));
        assertEquals(2, StyleDecl.MACE.tier(habits(Map.of("tier.maceSmash", 1.0, "tier.swing", 2.0))));
        // 没有档键的恒 3；没有习惯视图按最好的一版
        assertEquals(3, StyleDecl.CROSSBOW.tier(habits(Map.of())));
        assertEquals(0, StyleDecl.CROSSBOW.tier(habits(Map.of("tier.crossbowVolley", 0.0, "tier.bowShot", 3.0))));
        assertEquals(2, StyleDecl.CROSSBOW.tier(habits(Map.of("tier.crossbowVolley", 2.4, "tier.bowShot", 0.0))));
        assertEquals(3, StyleDecl.DRAGON_WAIT.tier(habits(Map.of())));
        for (StyleDecl d : ALL) assertEquals(3, d.tier(null), d.name());
    }
}
