package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 激流三叉戟斜向上拉升追击适合度（Batch C）与摔死兜底验证 */
class RiptideLiftTest {
    private static HabitView tier3() {
        Map<String, Double> m = Map.of("tier.maceSmash", 3.0, "tier.quickSwap", 3.0);
        return new HabitView() {
            @Override
            public double num(String path, double fallback) {
                return m.getOrDefault(path, fallback);
            }

            @Override
            public String str(String path, String fallback) {
                return fallback;
            }
        };
    }

    private static Snapshot baseSnap(double dist, double speed, float hp) {
        Snapshot s = new Snapshot();
        s.tick = 200;
        s.self.pos = new Vec3(0, 64, 0);
        s.self.eye = new Vec3(0, 65.62, 0);
        s.self.onGround = true;
        s.self.hp = hp;
        s.mace.riptideSlot = 1;
        s.mace.riptideWet = true;
        s.mace.riptideStrength = 3.0;
        s.mace.headroom = 20;
        s.mace.protection = 16;

        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.id = 1;
        e.pos = new Vec3(dist, 64, 0);
        e.eye = new Vec3(dist, 65.62, 0);
        e.dist = dist;
        e.visible = true;
        e.estVel = new Vec3(speed, 0, 0);
        s.targets.add(e);
        return s;
    }

    @Test
    void diagonalUpwardChaseAgainstMovingMidRangeTargetStaysAttractive() {
        Snapshot s = baseSnap(12.0, 0.28, 20f);
        SkillContext c = new SkillContext(s, null, null, tier3(), null, Rng.seeded(1));
        double suit = RiptideLift.suitability(c);
        assertTrue(suit >= 0.45, "12 格移动目标的激流斜上追击 suitability 应保持有竞争力: " + suit);
    }

    @Test
    void fatalFallWithoutTotemReturnsZero() {
        Snapshot s = baseSnap(8.0, 0.0, 2f);
        s.mace.protection = 0;
        s.inv.offhand = null;
        SkillContext c = new SkillContext(s, null, null, tier3(), null, Rng.seeded(1));
        assertEquals(0.0, RiptideLift.suitability(c), 1e-9, "残血无副手图腾且会摔死时禁止激流拉升");

        // 副手有图腾则可放行
        s.inv.offhand = ItemIds.TOTEM;
        assertTrue(RiptideLift.suitability(c) > 0, "副手有图腾兜底时允许激流拉升");
    }

    /** 副手戟 + 主手锤的蓄力也带 chargedItem：输入层据此把它当受管蓄力，没人要时换手收掉，而不是松右键沿当前视线放出去 */
    @Test
    void offhandChargeIsAManagedDraw() {
        Snapshot s = baseSnap(10.0, 0.0, 20f);
        s.mace.riptideSlot = Fetch.OFFHAND;
        s.mace.mace = 0;
        s.inv.selected = 0;
        SkillContext c = new SkillContext(s, null, null, tier3(), null, Rng.seeded(1));
        RiptideLift lift = new RiptideLift();
        lift.start(c);
        List<Intent> out = new ArrayList<>();
        assertEquals(RiptideLift.Result.RUNNING, lift.tick(new SkillRun(null, null, io.github.noncontextual.playerecho.brain.core.Band.MAIN, 0, s.tick, null), c, out::add));
        Intent hold = out.stream().filter(i -> i.get(Channel.MOUSE_R) == Button.HOLD).findFirst().orElseThrow(() -> new AssertionError(out + " " + lift.why()));
        assertEquals(ItemIds.TRIDENT, hold.chargedItem);
        assertEquals(new HotbarSlot(0), hold.get(Channel.HOTBAR));
    }
}
