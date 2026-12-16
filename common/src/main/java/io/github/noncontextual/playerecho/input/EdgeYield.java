package io.github.noncontextual.playerecho.input;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.mech.Lean;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import java.util.ArrayList;

/** BotInput HEAD 移动段的沿边潜行习惯与搭路让位（自 BotInput 原样搬出；anyBuildAt 由 BotInput.clear 经 clear() 复位） */
final class EdgeYield {
    private EdgeYield() {}

    static void clear() {
        anyBuildAt = Long.MIN_VALUE / 2;
    }

    /**
     * 靠边潜行习惯（AC-EDGE-2，原版潜行键）：站在会摔伤（落差 &gt; maxFall 3 格）的边上（身体中心离格边 ≤ 0.35），
     * 或按着方向键、这组键再走 0.9 格碰撞箱就会悬在这样的边外时（≤ 3 格的坎照常走下去，不卡在边上），
     * 习惯"一直按"的这一 tick 按住，习惯"点一下"的刚到边时按 4 tick。这是拟真的习惯；保命的潜行（悬在悬崖列上、被挤在悬崖边）在 LedgeGuard.posture，
     * 起跳在 LedgeGuard.jumpGate。搭路的执行器自己按；计划内从支撑上走出去（leavesSupport）不替它按（潜行会被原版卡在边上下不去）；上台阶跳照常
     */
    static void edgeSneak(ServerPlayer p, BotInput in, int fwd, int str) {
        if (in.leg == LedgeGuard.Leg.EDGE_WORK || in.leavesSupport()) {
            in.edgeDiag = 30 + in.leg.ordinal();
            return;
        }
        io.github.noncontextual.playerecho.brain.mech.McBlockGrid g = probeGrid(p);
        try {
            edgeSneak(p, in, fwd, str, g);
        } finally {
            if (Lean.INPUT) g.memoClose();
        }
    }

    /**
     * 输入层地形探针的网格（tick_profile.md §15 B）：inputLean 时打开共享几何记忆（standable / standY / 碰撞查询与寻路同一份，方块变化即失效），
     * 调用方在 finally 里 memoClose；关着时同改前的新网格
     */
    static io.github.noncontextual.playerecho.brain.mech.McBlockGrid probeGrid(ServerPlayer p) {
        var g = new io.github.noncontextual.playerecho.brain.mech.McBlockGrid(p, pos -> false, false);
        return Lean.INPUT ? g.memoOpen() : g;
    }

    /** probeGrid 上跑一次只读探针 */
    static boolean probe(ServerPlayer p, java.util.function.Predicate<io.github.noncontextual.playerecho.brain.mech.McBlockGrid> q) {
        var g = probeGrid(p);
        try {
            return q.test(g);
        } finally {
            if (Lean.INPUT) g.memoClose();
        }
    }

    private static void edgeSneak(ServerPlayer p, BotInput in, int fwd, int str, io.github.noncontextual.playerecho.brain.mech.McBlockGrid g) {
        var nav = io.github.noncontextual.playerecho.brain.data.NullTuning.get().nav;
        int y = Mth.floor(p.getY() + 0.01);
        boolean edge = false;
        // 没有习惯，或按着方向键走过、这名兵走过时不按（edgePass）：不判边、不探地形；停下（松开方向键）时再判，点按的兵停在边上照点
        if (in.edgeSneak == 0 || !in.edgePass && (fwd != 0 || str != 0)) {
            in.edgeDiag = in.edgeSneak == 0 ? 5 : 8;
        // 脚下（碰撞箱四角任一列）没有紧贴的方块：站在别的实体头上（锤兵砸完落在人身上），不是站在边上；潜行会改碰撞箱高度、被实体顶开（GameTest ac_m3_crowd 审计）
        } else if (!LedgeGuard.onBlocks(g, p.getX(), y, p.getZ(), nav.maxFallWater())) {
            in.edgeDiag = 4;
            return;
        } else {
            // 站在边上（身体中心离落差 > 1 格的那条格边 ≤ 0.35）或按着方向键朝这样的边走、再走 0.9 格碰撞箱就悬出去
            edge = io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.nearEdge(g, p.getX(), y, p.getZ(), 0.35, nav.maxFall(), nav.maxFallWater());
            if (!edge && (fwd != 0 || str != 0)) {
                float rad = in.aimYaw(p) * Mth.DEG_TO_RAD;
                double fx = -Mth.sin(rad), fz = Mth.cos(rad);
                double dx = fwd * fx + str * fz, dz = fwd * fz - str * fx, len = Math.hypot(dx, dz);
                edge = io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.cliffAhead(g, p.getX(), y, p.getZ(), dx / len, dz / len,
                        io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.AHEAD, nav.maxFall(), nav.maxFallWater());
            }
            in.edgeDiag = edge ? 7 : 6;
        }
        if (edge && in.edgeSneak == 2) {
            in.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SNEAK, "edgeHabit", true);
            in.edgeSneakBy = 1;
        } else if (edge && in.edgeSneak == 1 && !in.edgeWas) {
            in.edgeTapLeft = 4;
        }
        in.edgeWas = edge;
        if (in.edgeTapLeft > 0) {
            in.edgeTapLeft--;
            in.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SNEAK, "edgeHabit", true);
            in.edgeSneakBy = 1;
        }
    }

    /**
     * 让位放行（AC-BRIDGE-6 防互等：柱顶上一名在搭上去格、旁边一名要进自己的格，一直让后者永远到不了）：这一 tick 让完连续让了 run tick，超过 YIELD_MAX
     * 就放行 YIELD_REST tick。地面上下一步是计划跳坑的不放行（TODO 4zbh，11-11 桥头坠落：放行那一刻对方还在桥头搭最后几块，
     * 跳坑起跳不过悬崖判定、撞上搭路人或跳短掉进坑里）——对方停止搭路时让位条件自己就不成立，不会互等
     */
    public static boolean yieldReleases(int run, boolean groundedLeap) {
        return run > BotInput.YIELD_MAX && !groundedLeap;
    }

    /** 让位间距（每兵习惯 buildYield.gap，AC-BRIDGE-13）；不是本 mod 的兵按 1.6 */
    private static double yieldGap(ServerPlayer p) {
        InputHost.Unit u = BotInput.host.unit(p);
        return u == null ? 1.6 : u.inputHabits().required("buildYield.gap");
    }

    /**
     * P4c #4（-Dplayerecho.perfYieldIdle，默认开；false = 每次遍历全部玩家，改前）：anyBuildAt = 全部 BotInput 写过的 buildAt 的最大值
     * （buildAt 只有三处写：初值与 relocated 的 MIN_VALUE / 2、搭路时的 nowTick，后者同时更新它）。now − anyBuildAt > 1 时每名玩家的
     * now − buildAt ≥ now − anyBuildAt > 1（不溢出：buildAt ≥ MIN_VALUE / 2），下面的循环每人都在 buildAt 那条 continue、返回 false，
     * 也走不到 yieldGap / enemyOf / nearDrop，所以直接返回 false 逐位相同
     */
    static boolean yieldIdle = !"false".equalsIgnoreCase(SwitchRegistry.property("playerecho.perfYieldIdle"));
    static long anyBuildAt = Long.MIN_VALUE / 2;

    /** 这组键的移动方向朝着一名正在搭（这一 / 上一 tick）的自己人、水平距离 < 让位间距、高差 < 1.5（AC-BRIDGE-13） */
    static boolean yieldToBuilder(ServerPlayer p, int fwd, int str, long now) {
        if (yieldIdle && now - anyBuildAt > 1) return false;
        float rad = p.getYRot() * Mth.DEG_TO_RAD;
        double fx = -Mth.sin(rad), fz = Mth.cos(rad);
        double mx = fwd * fx + str * fz, mz = fwd * fz - str * fx, ml = Math.hypot(mx, mz);
        if (ml < 1e-6) return false;
        double gap = yieldGap(p);
        // 只看本 tick 玩家网格里让位间距内的人（PlayerIndex，全服每 tick 建一次；网格坐标是建索引时的，多查 0.5 格容下之后的位移），不逐个遍历全世界玩家
        java.util.List<ServerPlayer> near = new ArrayList<>(4);
        io.github.noncontextual.playerecho.brain.perception.PlayerIndex.queryHorizontal((ServerLevel) p.level(), p.getX(), p.getY(), p.getZ(), gap + 0.5, 2,
                e -> { if (e.ref() instanceof ServerPlayer o && o != p) near.add(o); });
        for (ServerPlayer o : near) {
            if (o.isSpectator() || Math.abs(o.getY() - p.getY()) >= 1.5) continue;
            BotInput oi = BotInput.INPUTS.get(o.getUUID());
            if (oi == null || now - oi.buildAt > 1) continue;
            double dx = o.getX() - p.getX(), dz = o.getZ() - p.getZ(), d = Math.hypot(dx, dz);
            if (d >= gap || d < 1e-6) continue;
            if ((dx * mx + dz * mz) / (d * ml) < 0.3) continue;
            if (BotInput.host.enemy(p, o)) continue;
            // 只在会摔的地方让（自己 1.6 格内有会摔伤的边：桥上、台边、柱顶）：平地上挨着搭的人走过去最多碰一下，不会把它推下去；
            // 平地也让时，空闲走向站位的兵在搭路兵旁边一站 30 tick，AC-HOME-1 / AC-5B-5 / AC-IDLE-10 都被拖坏（0.8.1 整套 T2）
            if (nearDrop(o) || nearDrop(p)) return true;
        }
        return false;
    }

    /** 1.6 格内有会摔超过安全高度的边 */
    private static boolean nearDrop(ServerPlayer p) {
        var nav = io.github.noncontextual.playerecho.brain.data.NullTuning.get().nav;
        int y = Mth.floor(p.getY() + 0.01);
        return probe(p, g -> {
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}})
                if (io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.cliffAhead(g, p.getX(), y, p.getZ(), d[0], d[1], 1.6, nav.maxFall(), nav.maxFallWater())) return true;
            return false;
        });
    }
}
