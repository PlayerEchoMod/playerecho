package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;

/**
 * 载体目的地（brain_v3_target §2.6，v3_contracts §1.5；M3）：续做中的飞行技能不再自己读首领锚点 / 残血，按当前需要问这里。
 * COMMAND（与 HEAL / SUPPLY / IDLE：回首领身边）→ 指令锚点（Snapshot.command.anchor），没有时首领脚下（lift.leader）；
 * FIGHT → 目标层的当前目标（targetFacts.id 在 targets 里的位置；看不到为 null）；AVOID → 安全点（背离看得见的敌人、朝首领，SAFE_DIST 格外）。
 * 只读快照，不抽签；null = 没有目的地（就地保命）
 */
public final class NeedDestination implements DestinationProvider {
    public static final NeedDestination INSTANCE = new NeedDestination();
    /** 安全点离自己的水平距离（格）：出敌人贴身圈（enemyNear 6 格）再留一倍 */
    public static final double SAFE_DIST = 16;

    private NeedDestination() {}

    @Override
    public Vec3 destination(Snapshot s) {
        return switch (s.need == null ? Need.IDLE : s.need) {
            case FIGHT -> target(s);
            case AVOID -> safe(s);
            default -> leader(s);
        };
    }

    /** 指令锚点，没有时首领脚下 */
    static Vec3 leader(Snapshot s) {
        return s.command != null && s.command.anchor() != null ? s.command.anchor() : s.lift.leader;
    }

    /** 目标层的当前目标（v3_contracts §1.1）：只认 targetFacts 给的 id，快照里没有它（看不到）为 null */
    static Vec3 target(Snapshot s) {
        int id = s.targetFacts == null ? -1 : s.targetFacts.id();
        if (id < 0) return null;
        for (Snapshot.EnemyView e : s.targets) if (e.id == id) return e.pos;
        return null;
    }

    /**
     * 安全点：水平方向 = 各看得见敌人指向自己的单位向量按 1 / 距离加权之和 + 指向首领的单位向量，归一后走 SAFE_DIST 格；高度取首领的（没有取自己的）。
     * 没有看得见的敌人时就是首领；两样都没有为 null
     */
    static Vec3 safe(Snapshot s) {
        Vec3 self = s.self.pos, lead = leader(s);
        double ax = 0, az = 0;
        boolean seen = false;
        for (Snapshot.EnemyView e : s.targets) {
            if (!e.visible) continue;
            double dx = self.x() - e.pos.x(), dz = self.z() - e.pos.z(), d = Math.hypot(dx, dz);
            if (d < 1e-6) continue;
            ax += dx / (d * d);
            az += dz / (d * d);
            seen = true;
        }
        if (!seen) return lead;
        double an = Math.hypot(ax, az);
        if (an < 1e-9) return lead;
        double ux = ax / an, uz = az / an, x = ux, z = uz;
        if (lead != null) {
            double lx = lead.x() - self.x(), lz = lead.z() - self.z(), ln = Math.hypot(lx, lz);
            if (ln > 1e-6) {
                x += lx / ln;
                z += lz / ln;
            }
        }
        double n = Math.hypot(x, z);
        // 首领正在敌人身后（两向量相消）：只背离
        if (n < 1e-6) {
            x = ux;
            z = uz;
            n = 1;
        }
        return new Vec3(self.x() + x / n * SAFE_DIST, lead != null ? lead.y() : self.y(), self.z() + z / n * SAFE_DIST);
    }
}
