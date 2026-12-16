package io.github.noncontextual.playerecho.brain.core;

/**
 * 俯冲中收翅直落（作者 11-14 录像 2026-11-14T05_07_21 教的落法）：不一路滑到脚碰地——朝落点俯冲，在离落点还有几格高、几格远时把胸甲换回身上，
 * 滑翔一断人按抛物线掉下去，正好落在点上，吃一点摔伤。录像里 4 次：换胸甲时高出落点 3.3 / 6.8 / 8.0 / 9.9 格、水平还差 2.4 / 7.3 / 7.6 / 8.3 格、
 * 水平速度 0.32–0.94、下落速度 0.48–0.94，换完 7–12 tick 落地。
 * 两种飞行共用这一处（作者 11-15「我看他不提前换甲」：掉落救援的鞘翅原来只在落地后才开背包换回胸甲，进场快时落地就滑出台边）：
 * 锤兵跟随飞行（FollowLift）和掉落救援（ElytraNet）。纯算术，每次调用至多 60 步
 */
public final class DiveCut {
    private DiveCut() {}

    /** 观察过的碰撞盒顶面，全部是世界坐标，不把部分形状补成整格。 */
    public record Top(double minX, double maxX, double minZ, double maxZ, double y) {}
    public record Support(String world, java.util.List<Top> tops) {
        public static final Support UNKNOWN = new Support(null, java.util.List.of());
        public Support { tops = java.util.List.copyOf(tops); }
        public Support in(String dim) { return world != null && world.equals(dim) ? this : UNKNOWN; }
        public boolean touches(Vec3 feet, double plane) {
            if (world == null) return false;
            for (Top t : tops) if (Math.abs(t.y - plane) < 1e-6 && feet.x() - .3 < t.maxX && feet.x() + .3 > t.minX
                    && feet.z() - .3 < t.maxZ && feet.z() + .3 > t.minZ) return true;
            return false;
        }
    }
    public record Footing(boolean safe, Support support) {
        public static final Footing UNKNOWN = new Footing(false, Support.UNKNOWN);
    }
    /** 原生先Y后XZ：首次下穿平面时水平移动前的身体位置，以及该tick移动后的旧预测终点。 */
    public record Contact(Vec3 beforeHorizontal, Vec3 land, int tick) {}
    public static Contact contact(Vec3 pos, Vec3 vel, double plane, double lead, int limit) {
        double x = pos.x() + vel.x() * lead, y = pos.y() + vel.y() * lead, z = pos.z() + vel.z() * lead;
        double vx = vel.x(), vy = vel.y(), vz = vel.z();
        for (int t = 1; t <= limit; t++) {
            double oldX = x, oldZ = z, oldY = y;
            x += vx; y += vy; z += vz;
            if (oldY >= plane && y <= plane && vy < 0)
                return new Contact(new Vec3(oldX, plane, oldZ), new Vec3(x, plane, z), t);
            vx *= Ballistics.AIR_DRAG; vz *= Ballistics.AIR_DRAG; vy = Ballistics.nextFallVy(vy);
        }
        return null;
    }
    public static boolean supported(Contact contact, Support support, double plane) {
        return contact != null && support.touches(contact.beforeHorizontal(), plane) && support.touches(contact.land(), plane);
    }
    public static boolean missed(boolean onGround, Vec3 pos, Vec3 goal) {
        return !onGround && goal != null && pos.y() < goal.y() - 1e-6;
    }

    public static final double DIVE_MAX = 9, DIVE_HP = 14, DIVE_XZ = 0.9;
    /**
     * 换甲后按当前速度还滑几 tick。作者录像里真客户端换甲后 2–3 tick 滑翔标志才落下（网络往返），兵是假人：ElytraNet 在 BotInput.head 里按胸甲格、
     * 大脑的按键下一 tick 在 playerTick 开头执行，同一 tick 的 tickGliding 就清掉滑翔标志（zoneLanding 注释），所以是 0。
     * 11-17 对账（diag/dive-lead，每次换甲记推演落点、落地记实际落点）：掉落救援换甲后不按键纯自由落体，按 0 推演的落点与实际落点 33/33 次误差 0.00 格、
     * 落地 tick 数 33/33 次相同；按 2 推演误差中位 0.74–0.87 格、tick 数 8/33 次相同。掉落救援 dive cut 落地离落点中位 0 → 0.58 格（n = 19）、2 → 1.25（n = 14）；
     * AC-END-19 掉进虚空 0：4 / 11 / 10，2：16 / 14 / 21。-Dplayerecho.diveLead=2 回到旧值
     */
    public static final double DIVE_LEAD = Double.parseDouble(SwitchRegistry.property("playerecho.diveLead", "0"));

    /**
     * 诊断（11-17 DIVE_LEAD 对账）：换甲后先按快照速度再滑 lead tick，再按 travelMidAir（先移动、再竖直 (vy − 0.08) × 0.98、水平 × 0.91）自由落体，
     * 脚到 goalY 那一层那一 tick 的 {x, z, tick 数}；80 tick 内到不了为 null
     */
    public static double[] fallTo(Vec3 pos, Vec3 vel, double goalY, int lead) {
        double x = pos.x() + vel.x() * lead, y = pos.y() + vel.y() * lead - goalY, z = pos.z() + vel.z() * lead, vx = vel.x(), vy = vel.y(), vz = vel.z();
        for (int t = 1; t <= 80; t++) {
            x += vx; y += vy; z += vz;
            if (y <= 0) return new double[]{x, z, t + lead};
            vx *= Ballistics.AIR_DRAG; vz *= Ballistics.AIR_DRAG; vy = Ballistics.nextFallVy(vy);
        }
        return null;
    }

    /** 诊断：cut() 自己推演的落点 {x, z}（与 cut 同一算式） */
    public static double[] cutPoint(Vec3 pos, Vec3 vel, Vec3 goal) {
        double h = pos.y() - goal.y() + vel.y() * DIVE_LEAD, hv = vel.horizontalLength();
        double k = (hv > 1e-6 ? dropDrift(hv, vel.y(), h) / hv : 0) + DIVE_LEAD;
        return new double[]{pos.x() + vel.x() * k, pos.z() + vel.z() * k};
    }

    /** 诊断：落地时对账一行（预测为 null 的记 NaN） */
    public static String audit(double[] p0, double[] p2, double[] pc, double ax, double az, long ticks) {
        return String.format(java.util.Locale.ROOT, "err0 %.2f (t%s) err2 %.2f (t%s) errCut %.2f actualTicks %d",
                p0 == null ? Double.NaN : Math.hypot(ax - p0[0], az - p0[1]), p0 == null ? "?" : String.valueOf((int) p0[2]),
                p2 == null ? Double.NaN : Math.hypot(ax - p2[0], az - p2[1]), p2 == null ? "?" : String.valueOf((int) p2[2]),
                pc == null ? Double.NaN : Math.hypot(ax - pc[0], az - pc[1]), ticks);
    }

    /** 换胸甲后自由下落 height 格期间的水平漂移：先按本 tick 速度移动，再水平 × 0.91、竖直 (vy − 0.08) × 0.98。 */
    public static double dropDrift(double hv, double vy, double height) {
        double fallen = 0, drift = 0;
        for (int t = 0; t < 60 && fallen < height; t++) {
            drift += hv; fallen -= vy;
            hv *= Ballistics.AIR_DRAG; vy = Ballistics.nextFallVy(vy);
        }
        return drift;
    }

    /**
     * 现在换回胸甲，掉下去会不会落在 goal（脚要站的那一层）水平 DIVE_XZ 格内。高度上限：血够（≥ DIVE_HP）时 DIVE_MAX 格，否则 safeDrop 格（不掉血）。
     * 调用方自己挡：身上不是鞘翅、快捷栏没有胸甲、烟花还在推、刚换过
     */
    public static boolean cut(Vec3 pos, Vec3 vel, Vec3 goal, double hp, double safeDrop) {
        return cut(pos, vel, goal, hp, safeDrop, Support.UNKNOWN);
    }

    public static boolean cut(Vec3 pos, Vec3 vel, Vec3 goal, double hp, double safeDrop, Support support) {
        return cutWindow(pos, vel, goal, hp, safeDrop)
                && supported(contact(pos, vel, goal.y(), DIVE_LEAD, 60), support, goal.y());
    }

    /** 仅原来的高度 / 终点窗口，不能单独授权换甲。 */
    public static boolean cutWindow(Vec3 pos, Vec3 vel, Vec3 goal, double hp, double safeDrop) {
        double above = pos.y() - goal.y(), hv = vel.horizontalLength();
        if (vel.y() > 0.15 || above < 0.6 || above > (hp >= DIVE_HP ? DIVE_MAX : safeDrop)) return false;
        // 换完胸甲后照当前速度再滑 DIVE_LEAD tick（兵 0，见 DIVE_LEAD）
        double h = above + vel.y() * DIVE_LEAD;
        if (h < 0.3) return false;
        double drift = dropDrift(hv, vel.y(), h), k = (hv > 1e-6 ? drift / hv : 0) + DIVE_LEAD;
        double lx = pos.x() + vel.x() * k, lz = pos.z() + vel.z() * k;
        return Math.hypot(lx - goal.x(), lz - goal.z()) <= DIVE_XZ;
    }

    /**
     * 落脚区用（FollowLift.zoneCut，作者 11-17）：现在换回胸甲按原版掉下去落在哪（脚到 goal 那一层那一 tick 的水平位置）；不在可换的高度（往上飞、离那一层不到 0.6 格或超过上限）为 null。
     * 不加 DIVE_LEAD：兵是 BotPlayer，tick() 里先 ServerPlayerEntity.tick 再 playerTick，BotInput 在 playerTick 开头按下胸甲格，
     * 紧接着同一 tick 的 LivingEntity.tickMovement → tickGliding 里 canGlide() 为假、清掉滑翔标志，再 travel 就是 travelMidAir；
     * 兵先于自己放的烟花进实体表，同一 tick 烟花后 tick，FireworkRocketEntity.tick 只在 shooter.isGliding() 时推，这一 tick 起就不推了。
     * 所以从快照速度（已含上一 tick 的推力）直接逐 tick 自由落体：先按速度移动，再竖直 (vy − 0.08) × 0.98、水平 × 0.91（travelMidAir 的顺序）。
     * DIVE_LEAD 的 2–3 tick 是作者录像里真客户端的网络往返，假人没有
     */
    public static Vec3 zoneLanding(Vec3 pos, Vec3 vel, Vec3 goal, double hp, double safeDrop) {
        Drop d = zoneDrop(pos, vel, goal, hp, safeDrop, false);
        return d == null ? null : d.land();
    }

    /** 换甲后的一段自由落体：落到 goal 那一层时的位置（y = goal.y）与路上的最高点 */
    public record Drop(Vec3 land, Vec3 top, Contact contact) {}

    /**
     * rising = 短程跳（FollowLift.hopFly，作者 11-17 录像场景 1）：上升中也可换（7/7 次第一次换甲在竖直 −0.04…+0.75），高度按最高点算——
     * 最高点高出那一层不到 0.6 格或超过上限都不换。不是短程跳的照旧：竖直 &gt; 0.15 不换，高度按现在的位置算
     */
    public static Drop zoneDrop(Vec3 pos, Vec3 vel, Vec3 goal, double hp, double safeDrop, boolean rising) {
        double y = pos.y() - goal.y(), cap = hp >= DIVE_HP ? DIVE_MAX : safeDrop;
        if (!rising && (vel.y() > 0.15 || y < 0.6 || y > cap)) return null;
        double x = pos.x(), z = pos.z(), vx = vel.x(), vy = vel.y(), vz = vel.z();
        Vec3 top = pos;
        for (int t = 0; t < 80; t++) {
            double oldX = x, oldZ = z;
            x += vx; y += vy; z += vz;
            if (y + goal.y() > top.y()) top = new Vec3(x, y + goal.y(), z);
            if (y <= 0) {
                double peak = top.y() - goal.y();
                return rising && (peak < 0.6 || peak > cap) ? null : new Drop(new Vec3(x, goal.y(), z), top,
                        new Contact(new Vec3(oldX, goal.y(), oldZ), new Vec3(x, goal.y(), z), t + 1));
            }
            vx *= Ballistics.AIR_DRAG; vz *= Ballistics.AIR_DRAG; vy = Ballistics.nextFallVy(vy);
        }
        return null;
    }
}
