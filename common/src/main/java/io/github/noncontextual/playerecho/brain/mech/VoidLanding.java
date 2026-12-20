package io.github.noncontextual.playerecho.brain.mech;

import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.DescendView;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** 虚空里的落点：珍珠够得着的、滑翔够得着的 */
public final class VoidLanding {
    private final DescendProbe probe;

    VoidLanding(DescendProbe probe) {
        this.probe = probe;
    }

    /** 宿主每 tick 给（Descend.solverWanted）：落点解法（safeAt / 珍珠解）有没有人读；为假时只有虚空坠落才解 */
    public boolean solve = true;
    public static volatile java.util.function.Consumer<DescendProbe.VoidLandScan> VOID_LAND_SCAN;
    long voidTraceAt = Long.MIN_VALUE / 2;
    static DescendProbe.VoidLandCandidate candidate(DescendProbe.Land land, ServerPlayer p, DescendView d) {
        net.minecraft.world.phys.Vec3 velocity=p.getDeltaMovement();
        double dx=land.x()+.5-p.getX(),dz=land.z()+.5-p.getZ(),distance=Math.hypot(dx,dz);
        double away=distance>1e-6?-(velocity.x*dx+velocity.z*dz)/distance:0,climb=land.y()+1-p.getY();
        boolean reach=Ballistics.glideReach(distance+Ballistics.driftAway(away,DescendProbe.EQUIP_DRIFT),climb,d.fireworks,d.fireworkFlight);
        return new DescendProbe.VoidLandCandidate(new Vec3(land.x()+.5,land.y(),land.z()+.5),land.score(),distance,climb,away,reach);
    }

    void traceVoidLands(List<DescendProbe.Land> lands, ServerPlayer p, DescendView d, double bottom, long tick) {
        var trace=VOID_LAND_SCAN;
        if(trace==null||tick>=voidTraceAt&&tick-voidTraceAt<5)return;
        voidTraceAt=tick;
        DescendProbe.VoidLandCandidate first=null,lower=null,reachable=null;int lows=0,reaches=0;
        for(DescendProbe.Land land:lands){
            var candidate=candidate(land,p,d);
            if(first==null)first=candidate;
            if(land.y()<p.getY()-2){lows++;if(lower==null)lower=candidate;}
            if(candidate.inventoryReach()){reaches++;if(reachable==null)reachable=candidate;}
        }
        trace.accept(new DescendProbe.VoidLandScan(p.getUUID(),tick,DescendProbe.vec(p.position()),DescendProbe.vec(p.getDeltaMovement()),bottom,d.fireworks,d.rocketBoost,d.safeMemory,
                lands.size(),lows,reaches,first,lower,reachable));
    }

    /**
     * 最近的可站地面与虚空珍珠（AC-END-2）：半径 24 格内每一列的最高可站面（MOTION_BLOCKING_NO_LEAVES 高度图，没加载的区块不看、底部以下不算），
     * 分数 = 水平距离 + 0.6 × 比自己高出的格数 + 2（四邻有一格不在同一高度 = 边上，珍珠 / 落地容易擦边）。safeAt = 分数最低的；
     * 珍珠按分数从低往高试 8 个：带着自己的 getMovement 解出手角、逐 tick 查弹道，第一次撞到的是落点那一格的顶面、飞行 tick 比掉到底部少 1 以上
     */
    BlockPos pearlTarget;
    /**
     * @param back 失足摔伤够重、落点不是虚空（design/fall_rescue.md §2）：落点按"回到起跳的那一层（高度 ≥ 起跳脚高 − 1）在前、其余照分数"排，
     *             回得去就扔回去（保住高度），回不去才往下扔；珍珠的飞行时间要比身体着地早 1 tick 以上
     */
    void voidTargets(DescendView d, McBlockGrid g, ServerPlayer p, boolean pearls, boolean back) {
        ServerLevel w = p.level();
        d.safeAt = null;
        d.safeMemory = false;
        d.voidPearl = d.voidPearlNow = false;
        int x0 = p.getBlockX(), z0 = p.getBlockZ();
        double bottom = VoidZones.bottom(w, p.getX(), p.getZ());
        List<DescendProbe.Land> lands = new ArrayList<>();
        int n = 2 * DescendProbe.VOID_RADIUS + 1;
        int[] stand = new int[n * n];
        java.util.Arrays.fill(stand, Integer.MIN_VALUE);
        int y0 = Mth.floor(p.getY());
        long t0 = System.nanoTime(), now = w.getServer().getTickCount(), tc = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        // 地形列缓存（VOID_COLUMN_TTL tick 内、同一世界与底部）：按绝对坐标存每列的可站高度 c、扫过的窗口下沿 low 与高度图的顶 hm。
        // standY 取窗口 [y0 − 79, min(hm, y0 + 24)] 里最高的可站格；y0 只降不升时 c 落在新窗口里就仍是新窗口的最高（更高的会先在旧窗口里被找到）；
        // 旧值为空时只补扫窗口新露出来的下面那一段 [y0 − 79, low − 1]（高度图低于它就不用碰区块）；c 高出了窗口顶才整列重扫。每列的结果都写回缓存。
        // 原来只有整扫时写缓存、空列一往下掉就整列重扫：下落中每 tick 1800 列全重扫（天路逐 tick 一次 1.6 ms）。地形这几 tick 不变时结果与每 tick 全扫逐列相同
        boolean reuse = probe.colStand != null && probe.colWorld == w && probe.colBottom == bottom && now - probe.colTick <= DescendProbe.VOID_COLUMN_TTL && y0 <= probe.colRef;
        if (!reuse) {
            probe.colWorld = w;
            probe.colBottom = bottom;
            probe.colTick = now;
            probe.colRef = y0;
            probe.colX0 = x0;
            probe.colZ0 = z0;
            if (probe.colStand == null) {
                probe.colStand = new int[n * n];
                probe.colLow = new int[n * n];
                probe.colHm = new int[n * n];
            }
            java.util.Arrays.fill(probe.colStand, DescendProbe.COL_UNKNOWN);
        }
        probe.colRef = Math.min(probe.colRef, y0);
        for (int dx = -DescendProbe.VOID_RADIUS; dx <= DescendProbe.VOID_RADIUS; dx++) for (int dz = -DescendProbe.VOID_RADIUS; dz <= DescendProbe.VOID_RADIUS; dz++) {
            if (dx * dx + dz * dz > DescendProbe.VOID_RADIUS * DescendProbe.VOID_RADIUS) continue;
            int x = x0 + dx, z = z0 + dz, cx = x - probe.colX0 + DescendProbe.VOID_RADIUS, cz = z - probe.colZ0 + DescendProbe.VOID_RADIUS, v;
            int k = cx >= 0 && cx < n && cz >= 0 && cz < n ? cx * n + cz : -1;
            int c = k >= 0 ? probe.colStand[k] : DescendProbe.COL_UNKNOWN, lo = y0 - 79;
            if (c != DescendProbe.COL_UNKNOWN && c != Integer.MIN_VALUE && c <= y0 + 24 && c >= lo) v = c;
            else if (c == Integer.MIN_VALUE && probe.colHm[k] != Integer.MIN_VALUE && lo >= probe.colLow[k]) v = c;
            else if (c == Integer.MIN_VALUE && probe.colHm[k] != Integer.MIN_VALUE) {
                int hm = probe.colHm[k], top = Math.min(Math.min(hm, y0 + 24), probe.colLow[k] - 1);
                v = top < lo || hm - 1 < bottom ? Integer.MIN_VALUE : DescendProbe.standIn(w, g, x, z, top, lo, bottom);
            } else {
                var chunk = w.getChunkSource().getChunkNow(x >> 4, z >> 4);
                int hm = chunk == null ? Integer.MIN_VALUE : chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x & 15, z & 15) + 1;
                v = hm == Integer.MIN_VALUE || hm - 1 < bottom ? Integer.MIN_VALUE : DescendProbe.standIn(w, g, x, z, Math.min(hm, y0 + 24), lo, bottom);
                if (k >= 0) probe.colHm[k] = hm;
            }
            if (k >= 0) {
                probe.colStand[k] = v;
                probe.colLow[k] = lo;
            }
            stand[(dx + DescendProbe.VOID_RADIUS) * n + dz + DescendProbe.VOID_RADIUS] = v;
        }
        if (DescendProbe.VOID_TIMING != null) DescendProbe.VOID_TIMING.add(System.nanoTime() - t0);
        io.github.noncontextual.playerecho.brain.core.Prof.lap("dp:solve:cols", tc);
        for (int dx = -DescendProbe.VOID_RADIUS; dx <= DescendProbe.VOID_RADIUS; dx++) for (int dz = -DescendProbe.VOID_RADIUS; dz <= DescendProbe.VOID_RADIUS; dz++) {
            int top = stand[(dx + DescendProbe.VOID_RADIUS) * n + dz + DescendProbe.VOID_RADIUS];
            if (top == Integer.MIN_VALUE) continue;
            // 离边多远（3 格内最近一列不在同一高度的切比雪夫距离）：落点误差（瞄准、原版散布）约 1 格，往里挑
            int depth = 3;
            for (int ax = dx - 2; ax <= dx + 2 && depth > 0; ax++) for (int az = dz - 2; az <= dz + 2; az++) {
                int dd = Math.max(Math.abs(ax - dx), Math.abs(az - dz));
                if (dd == 0 || dd >= depth) continue;
                if (Math.abs(ax) > DescendProbe.VOID_RADIUS || Math.abs(az) > DescendProbe.VOID_RADIUS || stand[(ax + DescendProbe.VOID_RADIUS) * n + az + DescendProbe.VOID_RADIUS] != top) depth = dd;
            }
            double edge = 1.5 * (3 - depth);
            int x = x0 + dx, z = z0 + dz;
            double hx = x + 0.5 - p.getX(), hz = z + 0.5 - p.getZ();
            lands.add(new DescendProbe.Land(x, top, z, Math.hypot(hx, hz) + 0.6 * Math.max(0, top - p.getY()) + edge));
        }
        // 24 格内没有可站面：用记得的落脚点（§2.3），珍珠也照样试这几个
        if (lands.isEmpty()) d.safeMemory = probe.memoryLands(d, g, p, w, bottom, lands);
        if (lands.isEmpty()) { traceVoidLands(lands,p,d,bottom,now); return; }
        if (back && !Double.isNaN(d.takeoffY)) {
            double rise = d.takeoffY - 1;
            lands.sort(Comparator.comparing((DescendProbe.Land l) -> l.y() < rise).thenComparingDouble(DescendProbe.Land::score));
        } else lands.sort(Comparator.comparingDouble(DescendProbe.Land::score));
        traceVoidLands(lands,p,d,bottom,now);
        DescendProbe.Land best = lands.get(0);
        d.safeAt = new Vec3(best.x() + 0.5, best.y(), best.z() + 0.5);
        // Keep the original safeAt/pearl ordering. This capability is only for the spent glide body's retry.
        if(!d.safeMemory&&p.isFallFlying()&&d.elytraUsable&&!d.rocketBoost&&d.fireworks==0&&p.getY()<best.y()&&!DescendProbe.hasFlightRocket(p)){
            for(DescendProbe.Land land:lands){
                if(land.y()>=p.getY())continue;
                var alternative=candidate(land,p,d);
                if(alternative.inventoryReach()){d.glideAlternative=alternative.at();break;}
            }
            if(d.glideAlternative==null)d.glideAlternative=DescendProbe.farGlideAlternative(d,g,p,bottom);
        }
        if (!pearls || !DescendProbe.hasPearl(p)) return;
        net.minecraft.world.phys.Vec3 eye0 = p.getEyePosition().subtract(0, Ballistics.PEARL_EYE_DROP, 0);
        net.minecraft.world.phys.Vec3 mv0 = p.getKnownMovement().lengthSqr() > 1e-8 ? p.getKnownMovement() : p.getDeltaMovement();
        int limit0 = d.voidFall ? Math.max(d.voidTicks, d.voidDeadline) - 1 : d.landTicks > 0 ? d.landTicks - 1 : Integer.MAX_VALUE;
        d.voidPearlNow = DescendProbe.arcLands(w, g, p, eye0, p.getYRot(), p.getXRot(), mv0, bottom, limit0);
        // 瞄的解按 VOID_AIM_AHEAD tick 后的自己算（无输入下落推演，非整数 tick 在前后两 tick 的状态间线性插值）；出手与否仍只看此刻视角（voidPearlNow）
        int lo = (int) Math.floor(DescendProbe.VOID_AIM_AHEAD);
        double f = DescendProbe.VOID_AIM_AHEAD - lo;
        Vec3 here = new Vec3(p.getX(), p.getY(), p.getZ()), v0 = new Vec3(mv0.x, mv0.y, mv0.z);
        Vec3[] a0 = io.github.noncontextual.playerecho.brain.core.VoidPredict.after(here, v0, lo), a1 = io.github.noncontextual.playerecho.brain.core.VoidPredict.after(here, v0, lo + 1);
        Vec3 aheadPos = a0[0].add(a1[0].sub(a0[0]).scale(f)), aheadVel = a0[1].add(a1[1].sub(a0[1]).scale(f));
        net.minecraft.world.phys.Vec3 start = eye0.add(aheadPos.x() - p.getX(), aheadPos.y() - p.getY(), aheadPos.z() - p.getZ());
        net.minecraft.world.phys.Vec3 mv = new net.minecraft.world.phys.Vec3(aheadVel.x(), aheadVel.y(), aheadVel.z());
        int limit = limit0 - (int) Math.ceil(DescendProbe.VOID_AIM_AHEAD);
        // 上一 tick 瞄的那个落点还解得出就先试它：落点每 tick 换来换去，转头一直在追（GameTest 首版误差停在 20° 上下）
        if (pearlTarget != null) for (int i = 0; i < lands.size(); i++) {
            DescendProbe.Land l = lands.get(i);
            if (l.x() == pearlTarget.getX() && l.y() == pearlTarget.getY() && l.z() == pearlTarget.getZ()) {
                lands.remove(i);
                lands.add(0, l);
                break;
            }
        }
        // 扔回去的落点排在前面时两类各试一半：天路这种整片都是"回去"的落点，16 个名额全给它们，往下的落点一个都轮不到（GameTest ac_fall_sky_road 首版逐 tick）
        double up = back && !Double.isNaN(d.takeoffY) ? d.takeoffY - 1 : Double.NaN;
        int backTries = 0, downTries = 0, cap = Double.isNaN(up) ? DescendProbe.VOID_PEARL_TRIES : DescendProbe.VOID_PEARL_TRIES / 2;
        // 转得过去才算解得出（design/fall_rescue.md §2）：从此刻视角转到这条弹道要 AimModel 估计的 need tick；比瞄准提前量长时，need tick 后的自己也要还打得到这一格
        //（飞行时间预算扣掉这几 tick）。逐条弹道判、在算落点窗口之前判（窗口一条要再走最多 32 条弹道，判不过的白算）。只在有落点的失足里判（回去 / 往下二选一靠它）；
        // 虚空照旧（截止高度远、AC-END 各组按原来的提前量调过，加这道门 ac_end_1 珍珠组 29 / 30 → 27 / 30）。瞄的仍是提前量那一 tick 的解（转的途中解一直在收拢；
        // 改瞄 need tick 后的解时目标随 need 跳，ac_end_1 珍珠组 29 / 30 → 21 / 30）。只按此刻视角判"来不来得及"会把朝上看着首领时的慢珍珠判成来不及、
        // 不等转头就扔（录像 15_22_21 的 12 次摔死）
        boolean gate = probe.turn != null && !Double.isNaN(up);
        int[] needAt = {Integer.MIN_VALUE};
        net.minecraft.world.phys.Vec3[] after = new net.minecraft.world.phys.Vec3[2];
        for (int i = 0; i < lands.size() && backTries + downTries < DescendProbe.VOID_PEARL_TRIES; i++) {
            DescendProbe.Land l = lands.get(i);
            if (probe.missed(l)) continue;
            if (!Double.isNaN(up) && l.y() >= up ? backTries++ >= cap : downTries++ >= cap) continue;
            // 瞄点按落点误差往落脚区域内侧挪（end_campaign §2.6）：窄桥 / 环外沿的格，挪向周围同高可站格的重心
            Vec3 c0 = new Vec3(l.x() + 0.5, l.y(), l.z() + 0.5);
            Vec3 in = io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan.inset(c0, DescendProbe.centroid(g, l.x(), l.y(), l.z()),
                    io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan.landingError(Math.hypot(c0.x() - start.x, c0.z() - start.z)));
            net.minecraft.world.phys.Vec3 t = new net.minecraft.world.phys.Vec3(in.x(), in.y(), in.z());
            java.util.function.Predicate<double[]> turnable = !gate ? null : a -> {
                int need = probe.turn.applyAsInt((int) Math.ceil(DescendProbe.viewAngle(p.getYRot(), p.getXRot(), a[0], a[1])));
                if (need <= Math.ceil(DescendProbe.VOID_AIM_AHEAD)) return true;
                if (needAt[0] != need) {
                    // need tick 后的自己（同一 need 的各落点共用一次推演）
                    needAt[0] = need;
                    Vec3[] an = io.github.noncontextual.playerecho.brain.core.VoidPredict.after(here, v0, need);
                    after[0] = eye0.add(an[0].x() - p.getX(), an[0].y() - p.getY(), an[0].z() - p.getZ());
                    after[1] = new net.minecraft.world.phys.Vec3(an[1].x(), an[1].y(), an[1].z());
                }
                return DescendProbe.reachable(w, g, p, t, after[0], after[1], bottom, limit0 - need);
            };
            double[][] sol = solve(w, g, p, t, start, mv, bottom, limit, turnable);
            if (sol != null) {
                double[] pick = sol[0], ext = sol[1];
                double hd = Math.hypot(t.x - start.x, t.z - start.z);
                d.voidPearl = true;
                d.voidPearlYaw = pick[0];
                d.voidPearlPitch = pick[1] + (ext[0] - ext[1]) / 2;
                d.voidPearlAt = new Vec3(l.x() + 0.5, l.y(), l.z() + 0.5);
                d.voidPearlTol = Math.max(0.5, Math.min((ext[0] + ext[1]) / 2, Aim.angularRadius(1.5, hd)));
                pearlTarget = new BlockPos(l.x(), l.y(), l.z());
                return;
            }
        }
        pearlTarget = null;
    }

    /**
     * 打 t 的几条弹道（从 start 带着自己的速度 mv 扔）里，飞行 tick < limit、整条落得上去的，取落点窗口最宽的：{解 {yaw, pitch, 飞行 tick}, 窗口 {往 +, 往 −}}；没有为 null。
     * 从陡往平排（窗口一样宽时取陡的）：平的那条随自己下落变得很快，高抛的那条俯仰几乎不变。几条解里取落点窗口（俯仰上弹道仍落得上去、传送后站得住的那一段）最宽的，
     * 瞄窗口正中：解对着格中心，常在窗口一边（flake 专项逐 tick：高抛那条在最后两 tick 的窗口宽 15°，按格中心解出的角落在其中只宽 4.75° 的上半段边上）
     */
    static double[][] solve(ServerLevel w, McBlockGrid g, ServerPlayer p, net.minecraft.world.phys.Vec3 t, net.minecraft.world.phys.Vec3 start, net.minecraft.world.phys.Vec3 mv, double bottom, int limit,
                                    java.util.function.Predicate<double[]> turnable) {
        if (limit <= 0) return null;
        List<double[]> sols = new ArrayList<>(Ballistics.pearlAims(t.x - start.x, t.y - start.y, t.z - start.z, mv.x, mv.y, mv.z, 3));
        java.util.Collections.reverse(sols);
        double[] pick = null, ext = null;
        for (double[] a : sols) {
            // 弹道只推到飞行时间预算（limit）：之后才落到哪儿都晚了（人先落地 / 掉出世界），原来推满 200 tick
            if (a[2] >= limit || !DescendProbe.arcLands(w, g, p, start, a[0], a[1], mv, bottom, limit)) continue;
            if (turnable != null && !turnable.test(a)) continue;
            double[] e = DescendProbe.pitchWindow(w, g, p, start, a[0], a[1], mv, bottom, limit);
            if (ext == null || e[0] + e[1] > ext[0] + ext[1]) {
                pick = a;
                ext = e;
            }
        }
        return pick == null ? null : new double[][]{pick, ext};
    }
}
