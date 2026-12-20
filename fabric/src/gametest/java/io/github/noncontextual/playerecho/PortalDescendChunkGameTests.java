package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.PortalFollow;
import io.github.noncontextual.playerecho.brain.core.DescendView;
import io.github.noncontextual.playerecho.brain.mech.DescendProbe;
import io.github.noncontextual.playerecho.brain.mech.PearlLanding;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import java.lang.reflect.Method;

/**
 * 一兵复现（server_lag_audit_1120 追加节）：在没加载的区块上读方块会当场同步加载（PortalFollow.touching 1307 ms、DescendProbe.fall 387 ms）。
 * 把替身玩家直接挪到从没加载过的远处（setPosition 不挂票、不加载），逐个调这些探针，调完那个区块必须仍没加载
 */
public class PortalDescendChunkGameTests {
    private static Object call(Class<?> owner, String name, Class<?>[] types, Object... args) {
        try {
            Method m = owner.getDeclaredMethod(name, types);
            m.setAccessible(true);
            return m.invoke(null, args);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(owner.getSimpleName() + "." + name, e);
        }
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_unloaded_reads", structure = "fakesoldiers-gametest:arena", maxTicks = 40)
    public void portalAndDescendProbesDoNotLoadChunks(GameTestHelper ctx) {
        ServerLevel w = ctx.getLevel();
        ServerPlayer p = ctx.makeMockServerPlayerInLevel();
        Vec3 home = p.position();
        // 每轮换一片（同一个测试世界跑过的那片可能已在盘上；这里量的是加载，不是生成）
        int cx = 180_000 + (int) (System.nanoTime() & 0x3ff) * 4, cz = -180_000;
        Vec3 far = new Vec3(cx * 16 + 8.5, 100, cz * 16 + 8.5);
        ctx.assertTrue(!w.getChunkSource().hasChunk(cx, cz), "fixture: the far chunk starts unloaded");
        StringBuilder loaded = new StringBuilder();
        try {
            p.setPos(far.x, far.y, far.z);
            call(PortalFollow.class, "touching", new Class<?>[]{ServerPlayer.class}, p);
            if (w.getChunkSource().hasChunk(cx, cz)) loaded.append(" PortalFollow.touching");
            call(PortalFollow.class, "near", new Class<?>[]{ServerLevel.class, Vec3.class}, w, far);
            if (w.getChunkSource().hasChunk(cx, cz)) loaded.append(" PortalFollow.near");
            DescendView d = new DescendView();
            d.groundY = far.y - 20;
            call(DescendProbe.class, "fall", new Class<?>[]{DescendView.class, ServerPlayer.class}, d, p);
            if (w.getChunkSource().hasChunk(cx, cz)) loaded.append(" DescendProbe.fall");
            call(DescendProbe.class, "solid", new Class<?>[]{ServerLevel.class, BlockPos.class}, w, BlockPos.containing(far));
            if (w.getChunkSource().hasChunk(cx, cz)) loaded.append(" DescendProbe.solid");
            call(DescendProbe.class, "crossesPortal", new Class<?>[]{ServerLevel.class, Vec3.class, Vec3.class}, w, far, far.add(1, 0, 1));
            if (w.getChunkSource().hasChunk(cx, cz)) loaded.append(" PearlLanding.crossesPortal");
        } finally {
            p.setPos(home.x, home.y, home.z);
        }
        SoldierGameTests.log("UNLOADED-READS chunk %d,%d loaded by:%s", cx, cz, loaded.length() == 0 ? " none" : loaded);
        ctx.assertTrue(loaded.length() == 0, "reading blocks in an unloaded chunk loaded it synchronously:" + loaded);
        ctx.succeed();
    }
}
