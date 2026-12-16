package io.github.noncontextual.playerecho.brain.core;

import java.util.List;

/**
 * 栖息的龙打头站位（design/end_campaign.md §2.7）：原版 EnderDragonEntity.launchLivingEntities 只推翅膀推飞区里的实体（径向往外、4 / d 格 / tick），
 * 推飞区 = 翅膀部件碰撞箱水平外扩 LAUNCH_XZ、竖直外扩 LAUNCH_Y 再整体下移 LAUNCH_DROP（tickMovement 里的 expand(4, 2, 4).offset(0, -2, 0)，EndTrial 同一口径；
 * 只按部件箱算时站在翅膀下方地面上的兵也会被推，AC-END-17 首跑实测）。头 / 脖子不在推飞区里，头在身体正前方约 6 格。
 * 近战者站在龙身体正前方的扇区（与龙朝向夹角 ≤ HALF_DEG）、不进推飞区（再外扩 WING_PAD）；头 / 脖子箱外扩 1 格会咬人带击退（damageLivingEntities），
 * 站位也不进这一圈（再外扩 BITE_PAD），脚下要是宽地（AC-END-17 第二跑：头前的 1 宽桥上掉了 7 次）。
 * 朝向取身体中心 → 头中心的水平方向（龙模型的 yaw 与飞行方向相反，不用它）。纯计算，世界经 {@link Ground} 读
 */
public final class DragonFront {
    public static final double HALF_DEG = 35, WING_PAD = 1, LAUNCH_XZ = 4, LAUNCH_Y = 2, LAUNCH_DROP = 2, BITE_PAD = 0.3;
    /** 候选站位：离身体中心的水平距离（格）与相对朝向的偏角（度），先近头的 */
    static final double[] RADII = {4.5, 5, 5.5, 6, 6.5, 7, 7.5, 8, 8.5, 9, 9.5};
    static final double[] ANGLES = {0, -8, 8, -16, 16, -24, 24, -32, 32};
    /** 玩家碰撞箱半宽、高 */
    static final double HALF = 0.3, HEIGHT = 1.8, EYE = 1.62;

    public record Box(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        public Box expand(double d) {
            return new Box(minX - d, minY - d, minZ - d, maxX + d, maxY + d, maxZ + d);
        }

        public boolean hits(Box o) {
            return minX < o.maxX && maxX > o.minX && minY < o.maxY && maxY > o.minY && minZ < o.maxZ && maxZ > o.minZ;
        }

        public Vec3 centre() {
            return new Vec3((minX + maxX) / 2, (minY + maxY) / 2, (minZ + maxZ) / 2);
        }

        /** 脚在 (x, y, z) 的玩家碰撞箱 */
        public static Box player(double x, double y, double z) {
            return new Box(x - HALF, y, z - HALF, x + HALF, y + HEIGHT, z + HALF);
        }
    }

    /** (x, z) 那一列在 nearY 附近能站的脚高；没有为 NaN */
    @FunctionalInterface
    public interface Ground {
        double standY(double x, double z, double nearY);
    }

    private DragonFront() {}

    /** (x, z) 在龙身体正前方的扇区里：身体中心 → (x, z) 与身体中心 → 头中心的水平夹角 ≤ HALF_DEG */
    public static boolean inFront(Vec3 body, Vec3 head, double x, double z) {
        double fx = head.x() - body.x(), fz = head.z() - body.z(), px = x - body.x(), pz = z - body.z();
        double lf = Math.hypot(fx, fz), lp = Math.hypot(px, pz);
        if (lf < 1e-6 || lp < 1e-6) return false;
        return (fx * px + fz * pz) / (lf * lp) >= Math.cos(Math.toRadians(HALF_DEG));
    }

    /** 翅膀部件箱 → 推飞区（再外扩 WING_PAD） */
    public static Box launchZone(Box wing) {
        double xz = LAUNCH_XZ + WING_PAD, y = LAUNCH_Y + WING_PAD;
        return new Box(wing.minX - xz, wing.minY - y - LAUNCH_DROP, wing.minZ - xz, wing.maxX + xz, wing.maxY + y - LAUNCH_DROP, wing.maxZ + xz);
    }

    /** 碰撞箱 me 进了任一翅膀的推飞区（外扩 WING_PAD）；wings 是翅膀部件箱 */
    public static boolean inWing(List<Box> wings, Box me) {
        for (Box w : wings) if (launchZone(w).hits(me)) return true;
        return false;
    }

    /** 碰撞箱 me 进了头 / 脖子的咬伤区（原版 damageLivingEntities 按部件箱外扩 1 格咬人、带击退，再加 BITE_PAD） */
    public static boolean inBite(List<Box> bites, Box me) {
        for (Box b : bites) if (b.expand(1 + BITE_PAD).hits(me)) return true;
        return false;
    }

    /** 点 (x, y, z) 到箱子最近一点的距离 */
    static double toBox(Box b, double x, double y, double z) {
        double dx = Math.max(0, Math.max(b.minX - x, x - b.maxX)), dy = Math.max(0, Math.max(b.minY - y, y - b.maxY)), dz = Math.max(0, Math.max(b.minZ - z, z - b.maxZ));
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /**
     * 打头的站位：扇区里按 RADII × ANGLES 的候选，脚下是宽地（Ground 判，窄桥 / 窄边给 NaN）、碰撞箱不进推飞区也不进咬伤区的；
     * 分数 = 离自己的水平距离 + 4 × 眼睛到最近的头 / 脖子部件箱超出 reach 的部分，取最小。没有为 null
     */
    public static Vec3 spot(Vec3 body, Box head, List<Box> bites, List<Box> wings, Ground g, Vec3 self, double reach) {
        Vec3 hc = head.centre();
        double fx = hc.x() - body.x(), fz = hc.z() - body.z(), lf = Math.hypot(fx, fz);
        if (lf < 1e-6) return null;
        double base = Math.atan2(fz, fx);
        Vec3 best = null;
        double bestS = Double.POSITIVE_INFINITY;
        for (double r : RADII) for (double a : ANGLES) {
            double ang = base + Math.toRadians(a), x = body.x() + Math.cos(ang) * r, z = body.z() + Math.sin(ang) * r;
            double y = g.standY(x, z, self.y());
            if (Double.isNaN(y)) continue;
            Box me = Box.player(x, y, z);
            if (inWing(wings, me) || inBite(bites, me)) continue;
            double reachTo = toBox(head, x, y + EYE, z);
            for (Box b : bites) reachTo = Math.min(reachTo, toBox(b, x, y + EYE, z));
            double s = Math.hypot(x - self.x(), z - self.z()) + 4 * Math.max(0, reachTo - reach);
            if (s < bestS) {
                bestS = s;
                best = new Vec3(x, y, z);
            }
        }
        return best;
    }
}
