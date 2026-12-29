package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 从地上起跳的锤：和从高处俯冲的同一条路，只看这一跳砸不砸得到 */
class MaceDefenceGroundTest {
    private static final int GROUND = 20;

    /** 他先在 3 格外站着，再按原版弹道跳起来朝我落（竖直初速 vy）；返回每 tick 的意图 */
    private static List<List<Intent>> run(ResolvedProfile prof, double vy) {
        Snapshot s = MaceDefenceTest.self(15, 2, 4);
        MaceDefence md = MaceDefenceTest.skill(prof, new Dist.Fixed(2), new MaceDefenceTest.Out());
        SkillRun run = new SkillRun(md, null, Band.REFLEX, 0, 0, null);
        SkillContext c = new SkillContext(s, null, null, prof, null, Rng.seeded(5));
        List<List<Intent>> all = new ArrayList<>();
        DiveForecast.Body b = new DiveForecast.Body(3, 0, 0, -0.25, vy, 0);
        for (int t = 0; t < GROUND + 30; t++) {
            s.tick = t;
            s.threats.clear();
            s.groundThreats.clear();
            Snapshot.ThreatView v = new Snapshot.ThreatView();
            v.id = 77;
            v.frame = t;
            v.visible = true;
            v.mainHandClass = "mace";
            v.pos = new Vec3(b.x(), b.y(), b.z());
            v.onGround = true;
            if (t >= GROUND) {
                DiveForecast.Body n = DiveForecast.ballisticStep(b);
                v.onGround = n.y() <= 0;
                v.pos = new Vec3(n.x(), Math.max(0, n.y()), n.z());
                v.vel = v.vel3 = new Vec3(n.x() - b.x(), n.y() - b.y(), n.z() - b.z());
                b = v.onGround ? new DiveForecast.Body(n.x(), 0, n.z(), 0, 0, 0) : n;
            }
            (v.pos.y() >= 2 ? s.threats : s.groundThreats).add(v);
            List<Intent> tick = new ArrayList<>();
            md.tick(run, c, tick::add);
            all.add(tick);
        }
        return all;
    }

    private static boolean shields(List<List<Intent>> ticks) {
        return ticks.stream().flatMap(List::stream).anyMatch(i -> i.get(Channel.MOUSE_R) == Button.HOLD);
    }

    private static ResolvedProfile fond(int tier) {
        ResolvedProfile p = MaceDefenceTest.soldier(5);
        MaceDefenceTest.pin(p, 1, 0, tier);
        return p;
    }

    @Test
    void onlyAJumpThatCanSmashIsGuarded() {
        List<List<Intent>> high = run(fond(3), 0.9);
        assertTrue(high.subList(0, GROUND).stream().allMatch(List::isEmpty), "standing there is an ordinary fight");
        assertTrue(shields(high));
        assertFalse(shields(run(fond(3), 0.42)), "a plain jump falls too short to smash");
    }

    @Test
    void tierZeroAndOffDoNothing() {
        assertTrue(run(fond(0), 0.9).stream().allMatch(List::isEmpty));
        ResolvedProfile off = fond(3);
        off.set("maceDef.off", 1);
        assertTrue(run(off, 0.9).stream().allMatch(List::isEmpty));
    }
}
