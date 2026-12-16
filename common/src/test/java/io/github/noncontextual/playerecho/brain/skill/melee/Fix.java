package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.DistJson;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import com.google.gson.JsonElement;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 近战技能测试的共用桩：快照、档位参数、习惯、收集 Intent */
final class Fix implements IntentSink {
    record Params(Map<String, Double> nums) implements ProfParams {
        @Override
        public int tier() {
            return -1;
        }

        @Override
        public String method() {
            return "legacy";
        }

        @Override
        public Dist dist(String key) {
            throw new IllegalArgumentException(key);
        }

        @Override
        public double num(String key, double fallback) {
            return nums.getOrDefault(key, fallback);
        }
    }

    static final class Habits implements HabitView {
        final Map<String, Double> nums = new HashMap<>();
        final Map<String, JsonElement> dists = new HashMap<>();

        @Override
        public double num(String path, double fallback) {
            return nums.getOrDefault(path, fallback);
        }

        @Override
        public String str(String path, String fallback) {
            return fallback;
        }

        @Override
        public Dist dist(String path) {
            JsonElement e = dists.get(path);
            return e == null ? null : DistJson.parse(e);
        }
    }

    static final ProfParams AIM = new Params(Map.of("leadTicks", 1.5));
    static final ProfParams CRIT = new Params(Map.of("riseTicks", 7.0, "abortAfter", 12.0));
    static final ProfParams SPRINT = new Params(Map.of("wtapTicks", 3.0));
    static final ProfParams NONE = new Params(Map.of());
    static final ProfParams SHIELD = new Params(Map.of("axeThreat", 4.0));

    final Snapshot snap = new Snapshot();
    final Habits habits = new Habits();
    final List<Intent> out = new ArrayList<>();
    Rng rng = Rng.seeded(1);

    Fix() {
        habits.nums.put("cooldownTarget", 0.9);
        snap.self.onGround = true;
        snap.self.attackPerTick = 12.5f;
        snap.self.attackProgress = 1f;
        snap.inv.slots.put("#sword", 0);
        snap.inv.slots.put("#axe", 1);
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.dist = 2.5;
        e.pos = new Vec3(0, 0, 2.5);
        e.eye = new Vec3(0, 1.62, 2.5);
        e.facingDot = 1;
        e.headYaw = 180;  // 面朝 −z，正对着在原点的我
        e.inReach = true;
        e.visible = true;
        snap.targets.add(e);
        snap.fight.set("test", io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.ENGAGE);
    }

    Snapshot.EnemyView target() {
        return snap.target();
    }

    SkillContext ctx(ProfParams prof) {
        return new SkillContext(snap, null, prof, habits, null, rng);
    }

    /** 同一技能同一 tick 的两捆不能共用通道：后一捆会被仲裁器整捆拒掉（C5 首版 SprintHit 的出手捆就是这样丢的） */
    @Override
    public void submit(Intent intent) {
        for (Intent prev : out) {
            if (prev.owner() != intent.owner()) continue;
            for (Channel ch : intent.channels()) {
                if (prev.has(ch)) throw new AssertionError("same owner claims " + ch + " twice: " + prev + " / " + intent);
            }
        }
        out.add(intent);
    }

    /** 本 tick 某通道的申请值（同通道多条取第一条）；没有为 null */
    Object get(Channel c) {
        for (Intent i : out) if (i.has(c)) return i.get(c);
        return null;
    }

    Intent with(Channel c) {
        for (Intent i : out) if (i.has(c)) return i;
        return null;
    }

    void next() {
        out.clear();
        snap.tick++;
    }

    /** 近战各招的关键原子钉在同一整数档 3（0.8.3 第 6 步起选招只留最高档：要测同档内的偏好份额就先把档拉平；plainHit maxTier 1 照旧在档 1） */
    static void flatProficiency(io.github.noncontextual.playerecho.brain.data.ResolvedProfile p) {
        for (String a : new String[]{"jumpCrit", "sprintReset", "swing", "axeBreak", "hitSelect", "pCrit", "backstab", "kbDisplacement", "hitBait"})
            p.override("tier." + a, 3);
    }
}
