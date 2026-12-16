package io.github.noncontextual.playerecho.brain.skill.idle;

import io.github.noncontextual.playerecho.brain.assign.UnitDraw;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class EraFidgetsTest {
    @Test void resolvedProfilesScaleEveryIdleRateWithoutRedrawingOtherHabits() throws Exception {
        var reg = ContentRegistry.load(ContentRegistry.classpath());
        var params = IdleCompose.Params.of(reg.skill("idle").json.getAsJsonObject("compose"));
        assertSame(params, params.scaled(1), "Spoke 直接复用原参数");
        for (String rank : List.of("soldier", "general", "commander", "slicee", "wraith")) for (int seed = 0; seed < 16; seed++) {
            var rng = Rng.seeded(seed);
            var legacy = UnitDraw.draw(reg, "null", rank, rng, seed);
            long next = rng.nextLong();
            rng = Rng.seeded(seed);
            var spoke = UnitDraw.draw(reg, "null", rank, "spoke", rng, seed);
            assertEquals(next, rng.nextLong(), "Spoke 战斗流不变");
            assertEquals(legacy.drawn(), spoke.drawn());
            assertEquals(legacy.labels(), spoke.labels());
            assertEquals(legacy.profile().habitTree(), spoke.profile().habitTree());
            var jamato = UnitDraw.draw(reg, "null", rank, "jamato", Rng.seeded(seed), seed);
            assertEquals(0.1, jamato.profile().num("idle.fidgetScale", -1));
            var q = params.scaled(jamato.profile().num("idle.fidgetScale", -1));
            double[][] before = {params.walk(), params.jump(), params.sneak(), params.hotbar(), params.swing()};
            double[][] after = {q.walk(), q.jump(), q.sneak(), q.hotbar(), q.swing()};
            for (int i = 0; i < before.length; i++) for (int e = 0; e < 3; e++) assertEquals(before[i][e] / 10, after[i][e], 1e-12);
            for (int e = 0; e < 3; e++) assertEquals(params.gazeGap()[e].sample(Rng.seeded(seed)) * 10,
                    q.gazeGap()[e].sample(Rng.seeded(seed)), 1e-9);
            assertEquals(params.eat(), q.eat());
            for (String key : List.of("idle.shieldLove", "home.relocate.stand", "home.relocate.lookAround", "home.relocate.walk", "home.relocate.fidget"))
                assertEquals(spoke.profile().num(key, -1) / 10, jamato.profile().num(key, -1), 1e-12, key);
            Idle a = new Idle(), b = new Idle();
            a.drawHabits(spoke.profile(), Rng.seeded(seed)); b.drawHabits(jamato.profile(), Rng.seeded(seed));
            assertEquals(a.punchRate() / 10, b.punchRate(), 1e-12);
            for (var entry : spoke.drawn().entrySet()) if (!entry.getKey().equals("idle.shieldLove"))
                assertEquals(entry.getValue(), jamato.drawn().get(entry.getKey()), entry.getKey());
            // 新一名 Spoke 兵的解析不会热改已经抽好的 JamatoP 兵。
            assertEquals(1, UnitDraw.draw(reg, "null", rank, "spoke", Rng.seeded(seed), seed).profile().num("idle.fidgetScale", -1));
            assertEquals(0.1, jamato.profile().num("idle.fidgetScale", -1));
        }
    }
}
