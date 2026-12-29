package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.data.SkillDef;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Eat / Sustain 测试的共用桩：快照、eat 的 L 档（真数据）、钉成现行值的习惯、收集 Intent */
final class EatFix implements IntentSink {
    static final ProfParams EAT_L;

    static {
        try {
            EAT_L = ContentRegistry.load(ContentRegistry.classpath()).skill("eat").shared();
        } catch (IOException | ContentRegistry.ContentException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 习惯钉成现行值（AC-C6 的"现行值"） */
    static final class Habits implements HabitView {
        final Map<String, Double> nums = new HashMap<>();
        final Map<String, String> strs = new HashMap<>();

        Habits() {
            nums.put("eatInterrupt.k.golden_apple", 32.0);
            nums.put("eatInterrupt.k.enchanted_golden_apple", 32.0);
            nums.put("retreatHp.enter", 8.0);
            nums.put("eatInterrupt.k.food", 16.0);
            // 生效打断线 = k × commit.eat（D3）：钉 1 = 打断线就是上面的 k（AC-C6 的现行值）
            nums.put("commit.eat", 1.0);
            nums.put("select.failCooldown", 0.0);
            nums.put("strafe.reversalTicks.0", 8.0);
            nums.put("strafe.reversalTicks.1", 20.0);
            strs.put("heal.moveWhileEating", "back");
            strs.put("heal.facing", "toward");
            strs.put("heal.jump", "false");
            strs.put("heal.enchantedApple", "save");
        }

        @Override
        public double num(String path, double fallback) {
            return nums.getOrDefault(path, fallback);
        }

        @Override
        public String str(String path, String fallback) {
            return strs.getOrDefault(path, fallback);
        }
    }

    final Snapshot snap = new Snapshot();
    final Habits habits = new Habits();
    final List<Intent> out = new ArrayList<>();
    Rng rng = Rng.seeded(1);

    EatFix() {
        snap.self.hp = 6;
        snap.self.maxHp = 20;
        snap.self.food = 20;
        snap.self.onGround = true;
        snap.self.pos = new Vec3(0, 64, 0);
        snap.self.eye = new Vec3(0, 65.62, 0);
        snap.inv.slots.put(ItemIds.HEAL, 2);
        snap.inv.slots.put(ItemIds.FOOD, 8);
        snap.inv.counts.put(ItemIds.GOLDEN_APPLE, 8);
        enemy(8);
    }

    /** 目标在 +z 方向 d 格 */
    Snapshot.EnemyView enemy(double d) {
        snap.targets.clear();
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.id = 7;
        e.dist = d;
        e.pos = new Vec3(0, 64, d);
        e.eye = new Vec3(0, 65.62, d);
        snap.targets.add(e);
        return e;
    }

    static Snapshot.EnemyView swordsman(double d) {
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.id = 7;
        e.visible = true;
        e.onGround = true;
        e.mainHandClass = "sword";
        e.dist = d;
        e.reachDist = Math.max(0, d - 0.3);
        e.inReach = d <= 3;
        e.facingDot = 1;
        e.pos = new Vec3(0, 64, d);
        e.eye = new Vec3(0, 65.62, d);
        return e;
    }

    void noEnemy() {
        snap.targets.clear();
    }

    /** 在吃这件物品，还剩 left tick */
    void eating(String item, int left) {
        snap.self.usingItem = true;
        snap.self.activeConsumable = true;
        snap.self.activeItem = item;
        snap.self.useLeft = left;
    }

    void using(String item) {
        snap.self.usingItem = true;
        snap.self.activeConsumable = false;
        snap.self.activeItem = item;
        snap.self.useLeft = 0;
    }

    void idle() {
        snap.self.usingItem = false;
        snap.self.activeConsumable = false;
        snap.self.activeItem = null;
        snap.self.useLeft = 0;
    }

    SkillContext ctx(Purpose p) {
        return new SkillContext(snap, null, EAT_L, habits, p, rng);
    }

    @Override
    public void submit(Intent intent) {
        out.add(intent);
    }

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
        snap.self.ate = null;
    }
}
