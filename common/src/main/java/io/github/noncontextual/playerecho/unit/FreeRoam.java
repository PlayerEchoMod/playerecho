package io.github.noncontextual.playerecho.unit;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * 自由活动的漫步目的地（leader_commands §4.1，作者 10-31 Q13「驻扎和自由活动我感觉差不多，毕竟自由活动没几个人跑到远处（建议增加）」）：
 * 每兵在中心周围自己的 free.roamRadius 以内取一处，走过去，到了待一会（空闲组合照常接手：小动作、互动），再取下一处。
 * 一部分目的地取在队友身边（给互动机会）；挂机（AFK）的兵到了就不再取。数值 AI 助手代定。随机源是每兵的命令流（不进决策记录的抽取计数）
 */
public final class FreeRoam {
    static final double TEAMMATE_SHARE = 0.3, ARRIVE = 3, MATE_NEAR_LO = 1.5, MATE_NEAR_HI = 3.5;
    static final double LINGER_MEDIAN = 200, LINGER_SIGMA = 0.6;
    static final int LINGER_MIN = 60, LINGER_MAX = 1200, GIVE_UP = 400, TRIES = 8;

    private UnitOrders.Pt centre, at;
    private long since, lingerUntil = -1;
    private UnitOrders.Pt soloCentre;
    private int searchedFor = -1;
    private boolean engaged, settling;

    /**
     * 独立 Bot 的漫步中心：在搜的人 = 它看不见时的估计位置（TargetMemory），只在搜的人换了时改；没有目标了 = 之后头一次落地时的脚下；从没交过手 = home。
     * target = 当前目标编号（没有为 −1），searchedAt = 它此刻看不见时的估计位置（看得见或不知道为 null），standing = 站在地上时的脚下（悬空为 null）
     */
    public UnitOrders.Pt soloCentre(int target, UnitOrders.Pt searchedAt, Supplier<UnitOrders.Pt> standing, UnitOrders.Pt home) {
        if (target < 0) {
            settling |= engaged;
            engaged = false;
            searchedFor = -1;
            UnitOrders.Pt at = settling ? standing.get() : null;
            if (at != null) {
                soloCentre = at;
                settling = false;
            }
        } else {
            engaged = true;
            settling = false;
            if (searchedAt != null && target != searchedFor) {
                searchedFor = target;
                soloCentre = searchedAt;
            }
        }
        return soloCentre != null && soloCentre.world().equals(home.world()) ? soloCentre : home;
    }

    /** 本 tick 的目的地；中心换了从头取。mates = 同编队、同维度的队友（只在取新目的地那一 tick 求） */
    public UnitOrders.Pt next(ServerPlayer p, double radius, UnitOrders.Pt c, long now, boolean afk, Supplier<List<ServerPlayer>> mates, SplittableRandom r) {
        if (!c.equals(centre)) {
            centre = c;
            at = null;
        }
        if (at == null) return fresh(p, radius, mates, now, r);
        if (lingerUntil < 0 && horiz(p, at) <= ARRIVE)
            lingerUntil = now + Math.round(Math.max(LINGER_MIN, Math.min(LINGER_MAX, LINGER_MEDIAN * Math.exp(LINGER_SIGMA * r.nextGaussian()))));
        if (afk) return at;
        if (lingerUntil >= 0 ? now >= lingerUntil : now - since > GIVE_UP) return fresh(p, radius, mates, now, r);
        return at;
    }

    /** 测试读：当前目的地 */
    UnitOrders.Pt target() {
        return at;
    }

    private UnitOrders.Pt fresh(ServerPlayer p, double radius, Supplier<List<ServerPlayer>> mates, long now, SplittableRandom r) {
        at = pick(p, radius, mates.get(), r);
        since = now;
        lingerUntil = -1;
        return at;
    }

    private UnitOrders.Pt pick(ServerPlayer p, double radius, List<ServerPlayer> mates, SplittableRandom r) {
        ServerLevel w = p.level();
        List<ServerPlayer> near = new ArrayList<>();
        for (ServerPlayer m : mates) if (m != p && dist(m.getX(), m.getZ(), centre) <= radius) near.add(m);
        for (int i = 0; i < TRIES; i++) {
            double x, z;
            if (!near.isEmpty() && r.nextDouble() < TEAMMATE_SHARE) {
                ServerPlayer m = near.get(r.nextInt(near.size()));
                double a = r.nextDouble() * 2 * Math.PI, d = MATE_NEAR_LO + r.nextDouble() * (MATE_NEAR_HI - MATE_NEAR_LO);
                x = m.getX() + d * Math.cos(a);
                z = m.getZ() + d * Math.sin(a);
                if (dist(x, z, centre) > radius) continue;
            } else {
                // 圆内按面积均匀：离中心 = R·√U
                double a = r.nextDouble() * 2 * Math.PI, d = radius * Math.sqrt(r.nextDouble());
                x = centre.x() + d * Math.cos(a);
                z = centre.z() + d * Math.sin(a);
            }
            Integer y = ground(w, x, z, (int) Math.floor(centre.y()));
            if (y != null) return new UnitOrders.Pt(centre.world(), x, y, z, centre.yaw());
        }
        // 中心也没有落脚处（首领在虚空上方离开了本维度）：留在自己脚下，不往那里走
        return ground(w, centre.x(), centre.z(), (int) Math.floor(centre.y())) != null ? centre : UnitOrders.Pt.at(p, p.getYRot());
    }

    /** 中心高度往上 4、往下 8 格内能站的一格（脚下实心、身体两格可通过、不是液体），先往上找高的那格；没有为 null */
    static Integer ground(ServerLevel w, double x, double z, int cy) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        for (int y = cy + 4; y >= cy - 8; y--) {
            BlockPos feet = new BlockPos(bx, y, bz);
            if (!w.getBlockState(feet.below()).isRedstoneConductor(w, feet.below())) continue;
            if (!w.getBlockState(feet).getCollisionShape(w, feet).isEmpty() || !w.getBlockState(feet.above()).getCollisionShape(w, feet.above()).isEmpty()) continue;
            if (!w.getFluidState(feet).isEmpty() || !w.getFluidState(feet.below()).isEmpty()) continue;
            return y;
        }
        return null;
    }

    private static double dist(double x, double z, UnitOrders.Pt c) {
        return Math.hypot(x - c.x(), z - c.z());
    }

    private static double horiz(ServerPlayer p, UnitOrders.Pt c) {
        return dist(p.getX(), p.getZ(), c);
    }
}
