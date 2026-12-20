package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 防锤的地面锤手一层（first_principles_1104 S3-2 D5）：站地上持锤 / 风弹小跳砸 → 后撤或举盾；档 &lt; 1 也后撤；关掉不动 */
class MaceDefenceGroundTest {
    static Snapshot.ThreatView holder(Vec3 at, Vec3 vel, boolean ground) {
        Snapshot.ThreatView v = new Snapshot.ThreatView();
        v.id = 77;
        v.pos = at;
        v.vel = vel;
        v.vel3 = vel;
        v.onGround = ground;
        v.visible = true;
        v.mainHandClass = "mace";
        return v;
    }

    /** 他先在 3 格外站 ground tick，再按原版弹道小跳（竖直初速 vy，水平朝我 0.25）；返回每 tick 的意图 */
    static List<List<Intent>> run(ResolvedProfile prof, Snapshot s, int ground, double vy, long seed) {
        MaceDefenceTest.Out out = new MaceDefenceTest.Out();
        MaceDefence md = MaceDefenceTest.skill(prof, ContentRegistry.get().skill("reaction").tier("3").dist("judge"), out);
        SkillRun run = new SkillRun(md, null, Band.REFLEX, 0, 0, null);
        SkillContext c = new SkillContext(s, null, null, prof, null, Rng.seeded(seed));
        List<List<Intent>> all = new ArrayList<>();
        io.github.noncontextual.playerecho.brain.core.DiveForecast.Body b = new io.github.noncontextual.playerecho.brain.core.DiveForecast.Body(3, 0, 0, -0.25, vy, 0);
        for (int t = 0; t < ground + 30; t++) {
            s.tick = t;
            s.threats.clear();
            s.groundThreats.clear();
            Snapshot.ThreatView v;
            if (t < ground) v = holder(new Vec3(3, 0, 0), Vec3.ZERO, true);
            else {
                var n = io.github.noncontextual.playerecho.brain.core.DiveForecast.ballisticStep(b);
                v = holder(new Vec3(n.x(), Math.max(0, n.y()), n.z()), new Vec3(n.x() - b.x(), n.y() - b.y(), n.z() - b.z()), n.y() <= 0);
                b = n;
            }
            (v.pos.y() - s.self.pos.y() >= 2 ? s.threats : s.groundThreats).add(v);
            List<Intent> tick = new ArrayList<>();
            md.tick(run, c, tick::add);
            all.add(tick);
        }
        return all;
    }

    static boolean backs(List<Intent> tick) {
        // 走位：站地上时后退加横移（Move(-1, ±1)），起跳后朝他身后疾跑（Move(1, 0) + 疾跑）——作者 11-04
        return tick.stream().anyMatch(i -> i.band() == Band.ESCAPE && i.get(Channel.MOVE_PLANAR) instanceof Move m
                && (m.forward() == -1 && m.strafe() != 0 || m.forward() == 1 && Boolean.TRUE.equals(i.get(Channel.SPRINT))));
    }

    static boolean shields(List<Intent> tick) {
        return tick.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.HOLD);
    }

    @Test
    void tierZeroStillBacksOffFromAGroundMace() {
        ResolvedProfile p = MaceDefenceTest.soldier(3);
        p.override("tier.maceDefence", 0);
        Snapshot s = MaceDefenceTest.self(15, 2, 4);
        List<List<Intent>> ticks = run(p, s, 20, 0.9, 3);
        assertTrue(ticks.subList(0, 20).stream().anyMatch(MaceDefenceGroundTest::backs), "档 0 看到 3 格外地上持锤的人会后撤（旧代码档 < 1 无任何防御）");
        assertTrue(ticks.stream().noneMatch(MaceDefenceGroundTest::shields), "档 0 不举盾");
        assertFalse(backs(ticks.get(0)), "不是瞬间反应：先过 r_judge");
    }

    @Test
    void hopSmashIsAnsweredByHabit() {
        // 习惯钉成后撤：小跳下落段在退；钉成举盾：举盾
        ResolvedProfile back = MaceDefenceTest.soldier(4);
        MaceDefenceTest.pin(back, 0, 1, 3);
        back.override("maceDef.height", 6);
        List<List<Intent>> b = run(back, MaceDefenceTest.self(15, 2, 4), 70, 0.9, 4);
        assertTrue(b.subList(70, 90).stream().anyMatch(MaceDefenceGroundTest::backs), "小跳砸下来（冷却期里）照样后撤");
        ResolvedProfile shield = MaceDefenceTest.soldier(5);
        MaceDefenceTest.pin(shield, 1, 0, 3);
        shield.override("maceDef.height", 6);
        List<List<Intent>> sh = run(shield, MaceDefenceTest.self(15, 2, 4), 70, 0.9, 5);
        assertTrue(sh.subList(70, 90).stream().anyMatch(MaceDefenceGroundTest::shields), "钉成举盾的举盾");
    }

    @Test
    void offMeansNothing() {
        ResolvedProfile p = MaceDefenceTest.soldier(6);
        MaceDefenceTest.pin(p, 0, 1, 3);
        p.set("maceDef.off", 1);
        List<List<Intent>> ticks = run(p, MaceDefenceTest.self(15, 2, 4), 20, 0.9, 6);
        assertTrue(ticks.stream().allMatch(List::isEmpty), "maceDef.off：地面这一层也不动");
    }

    @Test
    void highHopBelongsToTheDiveLayer() {
        // 顶点到得了俯冲那一层的门（pin 把门设成 3）：地面这一层在他起跳后不另起反应
        ResolvedProfile p = MaceDefenceTest.soldier(8);
        MaceDefenceTest.pin(p, 0, 1, 3);
        Snapshot s = MaceDefenceTest.self(15, 2, 4);
        MaceDefence md = MaceDefenceTest.skill(p, new Dist.Fixed(2), new MaceDefenceTest.Out());
        assertFalse(md.groundDefence.hop(holder(new Vec3(3, 0.8, 0), new Vec3(-0.25, 1.2, 0), false), s, 3), "上冲、顶点 > 3：不是小跳");
        assertTrue(md.groundDefence.hop(holder(new Vec3(3, 0.5, 0), new Vec3(-0.25, 0.5, 0), false), s, 3), "上冲、顶点 < 3：小跳");
        assertTrue(md.groundDefence.hop(holder(new Vec3(1, 2, 0), new Vec3(-0.1, -0.3, 0), false), s, 3), "高差 ≥ 1.5 在下落：小跳砸");
        assertFalse(md.groundDefence.hop(holder(new Vec3(1, 1, 0), new Vec3(-0.1, -0.3, 0), false), s, 3), "高差 < 1.5：还不算");
    }
}
