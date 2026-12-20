package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * PearlPlan 的两条珍珠规矩（pvp_skills_0806 §6）：①所有用途的候选落点排除岩浆（落点格或其下一格）；②顶点出手射程大于地面出手、逃命珍珠不等顶点。
 * 另：网里逃生（WEB_ESCAPE）的落点不落进网、背离墙。旧代码上 ① 会挑到岩浆里的落点（红），② 的接口不存在
 */
class PearlWebApexTest {
    private static final PearlPlan.WebParams WEB = io.github.noncontextual.playerecho.brain.skill.escape.WebEscape.Params.of(
            io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().skill("webEscape").json).web();
    /** 方块地形 + 岩浆格 + 蛛网格（岩浆、蛛网都没有碰撞形状，不挡珍珠） */
    static final class World implements PearlPlan.Terrain {
        final PearlLandingTerrainTest.Voxels v = PearlLandingTerrainTest.floor();
        final Set<Long> lava = new HashSet<>(), web = new HashSet<>();

        static long key(int x, int y, int z) {
            return PearlLandingTerrainTest.Voxels.key(x, y, z);
        }

        static int f(double d) {
            return (int) Math.floor(d);
        }

        @Override
        public PearlPlan.Hit raycast(Vec3 a, Vec3 b) {
            return v.raycast(a, b);
        }

        @Override
        public boolean standable(Vec3 feet) {
            return v.standable(feet);
        }

        @Override
        public boolean lava(Vec3 feet) {
            return lava.contains(key(f(feet.x()), f(feet.y()), f(feet.z()))) || lava.contains(key(f(feet.x()), f(feet.y()) - 1, f(feet.z())));
        }

        @Override
        public boolean web(Vec3 feet) {
            return web.contains(key(f(feet.x()), f(feet.y()), f(feet.z()))) || web.contains(key(f(feet.x()), f(feet.y()) + 1, f(feet.z())));
        }
    }

    /** 没有岩浆概念的同一地形（旧代码的视角）：说明场景成立 */
    static PearlPlan.Terrain blind(World w) {
        return new PearlPlan.Terrain() {
            public PearlPlan.Hit raycast(Vec3 a, Vec3 b) {
                return w.raycast(a, b);
            }

            public boolean standable(Vec3 feet) {
                return w.standable(feet);
            }
        };
    }

    @Test
    void lavaLandingsAreDroppedForEveryUse() {
        World w = new World();
        // 脚那一层 x ∈ [3, 30] 的整片地面上是一层岩浆（地面照旧能托住人：岩浆没有碰撞形状，standable 照样成立）
        for (int x = 3; x <= 30; x++) for (int z = -30; z <= 30; z++) w.lava.add(World.key(x, 0, z));
        Snapshot s = PearlLandingTerrainTest.at(new Vec3(0.5, 0, 0.5), -90, new Vec3(-1.5, 0, 0.5));
        int oldLava = 0;
        for (PearlPlan.Pick p : PearlPlan.bestPerYaw(s, 0, 8, 16, blind(w))) if (p != null && w.lava(p.landing())) oldLava++;
        assertTrue(oldLava > 0, "不认岩浆时有扔向落在岩浆里（说明场景成立）");
        int n = 0;
        for (PearlPlan.Pick p : PearlPlan.bestPerYaw(s, 0, 8, 16, w)) {
            if (p == null) continue;
            n++;
            assertFalse(w.lava(p.landing()), "落点不在岩浆里：" + p);
        }
        assertTrue(n > 0, "还有不落岩浆的扔法");
        PearlPlan.Pick c = PearlPlan.choose(s, 0, 8, 16, w);
        assertNotNull(c);
        assertFalse(w.lava(c.landing()), "choose 同样排除：" + c);
        PearlPlan.Pick blindWeb = PearlPlan.webEscape(s, blind(w), WEB);
        assertNotNull(blindWeb);
        assertTrue(w.lava(blindWeb.landing()), "不认岩浆时网里逃生背离敌人落进岩浆（说明场景成立）：" + blindWeb);
        PearlPlan.Pick web = PearlPlan.webEscape(s, w, WEB);
        assertNotNull(web);
        assertFalse(w.lava(web.landing()), "网里逃生同样排除：" + web);
    }

    @Test
    void webEscapeLeavesTheWebAndTurnsAwayFromTheWall() {
        World w = new World();
        // 东边（+x）贴身一堵墙，脚边四周 1 格都是网
        w.v.fill(2, 0, -40, 2, 3, 40);
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) for (int y = 0; y <= 1; y++) w.web.add(World.key(x, y, z));
        Snapshot s = PearlLandingTerrainTest.at(new Vec3(0.5, 0, 0.5), 0);
        PearlPlan.Pick p = PearlPlan.webEscape(s, w, WEB);
        assertNotNull(p, "没有敌人也给得出网外落点");
        assertTrue(w.standable(p.landing()), "能站：" + p);
        assertFalse(w.web(p.landing()), "不落进网：" + p);
        assertTrue(Math.hypot(p.landing().x() - 0.5, p.landing().z() - 0.5) >= 1.5, "离开原地：" + p);
        assertTrue(p.landing().x() < 0.5, "背离墙（朝 −x）：" + p);
        Vec3 away = PearlPlan.wallAway(s.self.pos, s.self.eye, w);
        assertTrue(away.x() < -0.5, "背离墙的方向朝 −x: " + away);
        // 地形看不见时不扔
        assertNull(PearlPlan.webEscape(s, null, WEB));
    }
}
