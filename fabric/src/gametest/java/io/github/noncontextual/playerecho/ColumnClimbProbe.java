package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.NullArmy;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * GameTest：同时在垫的两根柱子挨着。按世界里的方块和兵的真实位置判，不读列的认领表（复核 F9：原来比的是认领表里的列，认领本身就保证不挨着，只能查出认领表的错）：
 * 一名兵「站在柱子上」= 着地、相对脚高在 minY..maxY 之间、身体中心正下方那一格和再下一格都有方块（只用碰撞箱边沿搭在别人柱顶上的不算它的柱子）。
 * 两名站在柱子上的兵、高差 &lt; 3、各自脚下那一格切比雪夫距离 &lt; 2 = 两根柱子挨着。返回这一对，没有为 null
 */
final class ColumnClimbProbe {
    private ColumnClimbProbe() {}

    static String touching(GameTestHelper ctx, List<ServerPlayer> us, double minY, double maxY) {
        for (int i = 0; i < us.size(); i++) {
            BlockPos a = onPillar(ctx, us.get(i), minY, maxY);
            if (a == null) continue;
            for (int j = i + 1; j < us.size(); j++) {
                BlockPos b = onPillar(ctx, us.get(j), minY, maxY);
                if (b == null || Math.abs(a.getY() - b.getY()) >= 3) continue;
                if (Math.max(Math.abs(a.getX() - b.getX()), Math.abs(a.getZ() - b.getZ())) < 2)
                    return String.format(java.util.Locale.ROOT, "%s on the pillar at %s [%s] touches %s on the pillar at %s [%s]", us.get(i).getName().getString(), a.toShortString(), state(us.get(i)),
                            us.get(j).getName().getString(), b.toShortString(), state(us.get(j)));
            }
        }
        return null;
    }

    private static String state(ServerPlayer q) {
        var u = NullArmy.unitOf(q);
        return u == null ? "-" : u.nav().columnDebug() + " path=" + u.nav().pathKind() + " skill=" + BrainProbe.of(q).primarySkill();
    }

    /** 站着的那根柱子顶上一格（相对坐标）；不站在柱子上为 null */
    private static BlockPos onPillar(GameTestHelper ctx, ServerPlayer q, double minY, double maxY) {
        Vec3 r = ctx.relativeVec(q.position());
        if (!q.onGround() || r.y < minY || r.y >= maxY) return null;
        BlockPos top = new BlockPos(Mth.floor(r.x), Mth.floor(r.y + 0.01) - 1, Mth.floor(r.z));
        if (ctx.getBlockState(top).isAir() || ctx.getBlockState(top.below()).isAir()) return null;
        return top;
    }
}
