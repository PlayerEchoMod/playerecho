package io.github.noncontextual.playerecho.boss;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** gate_network_1210 §11.1 首波凋零炮静默、§11.2 记仇与重生续追 */
class AutoSkillsGrudgeTest {
    @Test
    void firstCannonWaitsTwoAndAHalfMinutesAfterEntry() {
        assertEquals(3000, (int) JamatoBoss.data().top().required("cannonQuiet"), "§11.1：入场后 2.5 分钟");
        var d = new AutoSkills.Driver(null, true);
        d.quietUntil = 1080;
        AutoSkills.quietCannon(d, 1000);
        assertEquals(1080, d.quietUntil, "其他技能的静默不动");
        assertTrue(AutoSkills.cannonQuiet(d, 1000));
        assertTrue(AutoSkills.cannonQuiet(d, 3999), "入场 3000 tick 内不放凋零炮");
        assertFalse(AutoSkills.cannonQuiet(d, 4000), "满 3000 tick 后照常放");
    }

    @Test
    void deadTargetStaysOnGrudgeUntilOfflineOrExpiry() {
        var d = new AutoSkills.Driver(null, true);
        UUID owner = UUID.randomUUID(), other = UUID.randomUUID();
        int ttl = (int) JamatoBoss.data().top().required("grudge");
        assertEquals(6000, ttl);
        AutoSkills.remember(d, owner, 100, ttl);
        AutoSkills.remember(d, other, 100, ttl);
        d.group.remove(owner);
        AutoSkills.forget(d, 200, id -> true);
        assertTrue(d.grudge.containsKey(owner), "阵亡（移出锁定组）不清记仇");
        AutoSkills.forget(d, 300, id -> !id.equals(other));
        assertFalse(d.grudge.containsKey(other), "下线清");
        AutoSkills.forget(d, 100 + ttl, id -> true);
        assertTrue(d.grudge.isEmpty(), "到期清");
    }

    @Test
    void respawnedTargetFarAwayIsRelocked() {
        var d = new AutoSkills.Driver(null, true);
        UUID owner = UUID.randomUUID(), dead = UUID.randomUUID();
        AutoSkills.remember(d, owner, 0, 6000);
        AutoSkills.remember(d, dead, 0, 6000);
        Vec3 boss = new Vec3(0, 64, 0), respawn = new Vec3(300, 64, 40);
        Map<UUID, Vec3> at = Map.of(owner, respawn, dead, new Vec3(20, 64, 0));
        Set<UUID> alive = Set.of(owner);
        UUID back = AutoSkills.avenge(d, alive::contains, id -> at.get(id).distanceToSqr(boss));
        assertEquals(owner, back, "96 格外重生的仇人重新锁定；还没重生的不算");
        assertTrue(at.get(back).distanceTo(boss) > 96, "GN1210-v2：Boss 不再翻门指向，按锁定的仇人借全服网络门追（GateNetwork）");
        assertNull(AutoSkills.avenge(d, id -> false, id -> 0), "没有能打的仇人 = 不锁定");
    }
}
