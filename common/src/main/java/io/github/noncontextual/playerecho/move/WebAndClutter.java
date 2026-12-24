package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** 被蛛网或杂物困住时脱身 */
public final class WebAndClutter {
    private final Navigator nav;

    WebAndClutter(Navigator nav) {
        this.nav = nav;
        webCutter = new WebCutter(now -> nav.editTick = nav.mineTick = now, nav.host, () -> nav.atomFails);
        unsticker = createUnsticker();
    }

    /** 被网住先砍网（WEB 块，arch_split_0806 §2.4 第 2 步）：砍的那一 tick 记改地形 / 挖的进度时间戳 */
    final WebCutter webCutter;
    /** 卡住脱困（DIG 的 digOut / 脱困部分，arch_split_0806 §2.4 第 2 步）：作废路径、写进度时间戳、砍网与失败记忆经 Host 回到本类 */
    final Unstick unsticker;
    Unstick createUnsticker() {
        return new Unstick(new Unstick.Host() {
            @Override
            public boolean cutWeb(ServerPlayer p, McBlockGrid g, int now) {
                return WebAndClutter.this.cutWeb(p, g, now);
            }

            @Override
            public boolean clearAbsentWeb(int now) {
                return webCutter.clearAbsent(now);
            }

            @Override
            public void abandonPath() {
                nav.plan.invalidate(PlanState.Reason.UNSTICK);
            }

            @Override
            public void edited(int now) {
                nav.editTick = nav.mineTick = now;
            }

            @Override
            public io.github.noncontextual.playerecho.brain.core.AtomFailMemory atomFails() {
                return nav.atomFails;
            }
        }, nav.host);
    }

    /**
     * 卡住脱困（AC-STUCK-2，Unstick.unstick）：碰撞箱卡进方块超过 WALL_TICKS 挖掉重叠的方块；四面封死超过 BOX_TICKS 朝 toward 挖开再走进去。
     * 返回 true = 这一 tick 在脱困（调用方不再走路）
     */
    public boolean unstick(ServerPlayer p, Vec3 toward) {
        return unsticker.unstick(p, toward);
    }

    public boolean commitClearUnstick(ServerPlayer p) {
        return unsticker.commitClear(p);
    }

    public boolean trapped(ServerPlayer p) {
        return unsticker.trapped(p);
    }

    /** 被网困住三选一 WebEscape 经 Navigator.webCut 调用：本 tick 在砍网（WebCutter.webCut） */
    public boolean webCut(ServerPlayer p) {
        return webCutter.webCut(p);
    }

    /** 此刻会不会动手砍这张网（WebCutter.cuttable） */
    public boolean webCuttable(ServerPlayer p, int ticks) {
        return webCutter.cuttable(p, ticks);
    }

    /**
     * 被网困住（宿主 WebProbe：脚格或头格是网）：脚、头两格记进失败记忆，failEdgeTicks 内规划不走进去（只在那一格还是网时算，砍掉 / 冲掉的不管）。
     * 没剑的兵扔珍珠出网后，路又穿回同一张网、再困再扔，直到摔死（#13 no_tools，fix/d1-air 报告）。新记上时丢掉接回用的旧路，下一次重找绕开
     */
    public void webTrapped(ServerPlayer p, int now) {
        BlockPos b = p.blockPosition();
        int until = now + Navigator.TUNE().failEdgeTicks;
        boolean fresh = nav.plan.fails.avoidCell(Moves.pack(b.getX(), b.getY(), b.getZ()), until);
        fresh |= nav.plan.fails.avoidCell(Moves.pack(b.getX(), b.getY() + 1, b.getZ()), until);
        if (!fresh) return;
        nav.rejoin.forget();
        nav.plan.replan = true;
        if (Navigator.trace.enabled()) Navigator.trace.event(p, now, "W webTrapped");
    }

    private java.util.function.BooleanSupplier keepWeb = () -> false;

    public void keepWeb(java.util.function.BooleanSupplier keepWeb) {
        this.keepWeb = keepWeb;
    }

    boolean cutWeb(ServerPlayer p, McBlockGrid g, int now) {
        return !keepWeb.getAsBoolean() && webCutter.cut(p, g, now);
    }
}
