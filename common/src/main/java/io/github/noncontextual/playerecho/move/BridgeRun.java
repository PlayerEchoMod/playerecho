package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.brain.control.nav.PathFollow;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * 连续倒退搭路（RUN 块，AC-BRIDGE-5；arch_split_0806 §2.4 第 2 步）：原 Navigator.bridgeRun 与它的每兵状态。Navigator 持一份并委托；
 * 放块原子与放块失败回写仍在 Navigator（经 Placing 接口），开关 BRIDGE_RUN 仍是 Navigator 的 static
 */
final class BridgeRun {
    /** 放块的一侧（Navigator.placeAtom / placeEnded）：每块取同一个放块原子、判放块是否已失败交给重找 */
    interface Placing {
        io.github.noncontextual.playerecho.brain.core.PlaceAtom atom(BlockPos at, ServerPlayer p);

        boolean ended(ServerPlayer p, BlockPos at, io.github.noncontextual.playerecho.brain.core.PlaceAtom a, int now);
    }

    private final Placing place;
    /**
     * 每兵的倒退搭路参数（0.8.0 part 9 档位阶梯，brain/control/nav/BridgeLadder）：技巧、档位（点击节奏 / 抖动 / 潜行时机）、偏好俯仰与偏航；
     * 停在边上没点上时视觉修正的反应时间（本兵 r_judge）；每块抖动的随机流
     */
    private io.github.noncontextual.playerecho.brain.control.nav.BridgeLadder.Params runP =
            io.github.noncontextual.playerecho.brain.control.nav.BridgeLadder.params(io.github.noncontextual.playerecho.brain.control.nav.BridgeLadder.Tech.HOLD, 1, 81.5, 0);
    private io.github.noncontextual.playerecho.brain.core.Dist runJudge;
    private io.github.noncontextual.playerecho.brain.core.Rng runRng;
    /** 当前这段连续搭路：最近一次执行的 tick、方向；当前这一块（要放的格）与它的俯仰 / 偏航抖动、潜行时机误差；停在边上的 tick 数与要等几 tick 才修正 */
    private int runTick = Integer.MIN_VALUE / 2, runUx, runUz, runErr, runStall, runStallNeed, runBeat;
    private BlockPos runAt;
    private double runPitchCur, runYawJ;
    /** 这一段放了几块（按下且准星对着的次数）、按下的 tick、打空的拍子数（GameTest 照报，AC-BRIDGE-9） */
    int runPlaced, runEmptyBeats;
    final java.util.List<Integer> runPressTicks = new java.util.ArrayList<>();
    /**
     * 按住右键档这一段里右键没按住的 tick（AC-BRIDGE-9 照报，11-07 回归修复 C4）：holdPlace 松开（准星对着会放错地方的面、副手盾被原版顶起来的
     * 那一 tick 收回）或朝向没对齐。松开后再按下原版当场用一次（MinecraftClient wasPressed），4 tick 重复从那一下重新起拍
     */
    final java.util.List<Integer> runReleaseTicks = new java.util.ArrayList<>();

    BridgeRun(Placing place) {
        this.place = place;
    }

    void habit(io.github.noncontextual.playerecho.brain.control.nav.BridgeLadder.Params params, io.github.noncontextual.playerecho.brain.core.Dist judge,
               io.github.noncontextual.playerecho.brain.core.Rng rng) {
        runP = params;
        runJudge = judge;
        runRng = rng;
    }

    io.github.noncontextual.playerecho.brain.control.nav.BridgeLadder.Params params() {
        return runP;
    }

    /** 正在连续倒退搭路（2 tick 内执行过）：取代原来散在 Navigator 里的 now - runTick &lt;= 2 模式锁 */
    boolean running(int now) {
        return now - runTick <= 2;
    }

    /** 上一 tick 还在同一方向的连续搭路里（这一串只剩最后一块时也接着倒退，不转身） */
    boolean active(int now, PathFollow.Drive d) {
        return now - runTick <= 2 && d.runDx == runUx && d.runDz == runUz && (d.runDx != 0 || d.runDz != 0);
    }

    /** 最近一次执行的 tick（诊断日志用） */
    int lastTick() {
        return runTick;
    }

    /** 当前这一块（要放的格）；没在搭为 null */
    BlockPos at() {
        return runAt;
    }

    int ux() {
        return runUx;
    }

    int uz() {
        return runUz;
    }

    private double gauss(double sd) {
        return runRng == null || sd <= 0 ? 0 : runRng.nextGaussian() * sd;
    }

    /**
     * 连续倒退搭路（AC-BRIDGE-5，作者 10-29 确认；0.8.0 part 9 按档位阶梯 AC-BRIDGE-7..11）：背对前进方向（偏航 = 前进方向 + 180° + 技巧偏航
     * + 每块抖动），一直按 S（斜向技巧加一个侧移键，steer 按偏航量化出来）。
     * 瞄准是开环的：每块开始时抽一次俯仰（偏好 + N(0, σ_档)），之后不逐 tick 修；身体中心越边 &gt; 0.2 还没点上（停在边上）时，过本兵 r_judge 才把俯仰
     * 收进此刻的窗口（视觉修正）。右键按档：档 1 按住（原版每 4 tick 重复），档 2 / 3 按节拍每 2 / 1 tick 一拍，准星对着才按（不在准星到达的那一 tick 立刻按）。
     * 潜行：按住技巧全程按；ninja 按 BridgeLadder.ninjaSneak（提前量与时机误差按档）。转身没转到位（差 &gt; 30°）先不走。只用原版输入
     */
    void run(ServerPlayer p, int ux, int uz, BlockPos at, int now) {
        var P = runP;
        BotInput in = BotInput.of(p);
        if (now - runTick > 5 || ux != runUx || uz != runUz) {
            runPlaced = 0;
            runEmptyBeats = 0;
            runPressTicks.clear();
            runReleaseTicks.clear();
            runAt = null;
            runBeat = now + (runRng == null || P.clickEvery() <= 1 ? 0 : runRng.nextInt(P.clickEvery()));
        }
        runTick = now;
        runUx = ux;
        runUz = uz;
        if (!at.equals(runAt)) {
            runAt = at.immutable();
            runPitchCur = P.pitch() + gauss(P.aimSd());
            runYawJ = gauss(P.aimSd());
            runErr = runRng == null || P.sneakErr() <= 0 ? 0 : runRng.nextInt(2 * P.sneakErr() + 1) - P.sneakErr();
            runStall = 0;
        }
        // 身体中心越过脚下那块边缘的距离（朝前进方向为正）
        double past = ux > 0 ? p.getX() - at.getX() : ux < 0 ? at.getX() + 1 - p.getX() : uz > 0 ? p.getZ() - at.getZ() : at.getZ() + 1 - p.getZ();
        double h = p.getEyeY() - (at.getY() + 1);
        double yawOff = P.yawOff() + runYawJ;
        if (p.onGround() && past > 0.2) {
            // 停在边上没点上：视觉修正要过一次判断反应（所有档同一规则，档 3 的反应也是人的量级）
            if (runStall == 0) runStallNeed = Math.max(1, runJudge == null ? 6 : (int) runJudge.sample(runRng));
            if (++runStall >= runStallNeed) {
                double[] w = io.github.noncontextual.playerecho.brain.control.nav.BridgeLadder.window(past, h, yawOff);
                if (w != null) runPitchCur = (w[0] + w[1]) / 2 + gauss(P.aimSd() * 0.5);
                runStall = 0;
            }
        } else {
            runStall = 0;
        }
        float pitch = (float) Mth.clamp(runPitchCur, -90, 90);
        float travel = (float) Ballistics.yawTo(ux == 0 ? -0.0 : ux, uz);
        float yaw = Mth.wrapDegrees(travel + 180f + (float) yawOff);
        BotInput.proposeLook(p, "bridgeRun", yaw, pitch);
        // 看的是固定的一个面、不是跟着动的目标：不加跟踪漂移（AimModel steady）。不开视觉修正（aimTol = 0）：每块的瞄准误差已经由
        // runPitchCur / runYawJ 按档抽过（开环，设计稿 §3 仿真同式），容差 1° 的修正每次又按本兵 aim 档的终点底噪（档 1 4°）重抽落点，
        // 落点出了容差 2 tick 后再修，准星在 ±4° 里来回找、一直停不下来，按住右键的 4 tick 重复取样多半落在 4.5° 宽的窗口外
        // （0.8.0 part 12：AC-BRIDGE-8 档 1 间隔 [24, 32, 32, 28, …]、中位 20）。停在边上没点上的视觉修正走上面的 runStall
        in.aimSteady = true;
        in.aimTol = 0;
        boolean aligned = Math.abs(Mth.wrapDegrees(p.getYRot() - yaw)) <= 30;
        Survival.holdBlocks(p);
        var placing = place.atom(at, p);
        if (P.clickEvery() == 0) {
            if (aligned) {
                // 按住右键档：右键一直按着靠原版 4 tick 重复（松开再按会重新起拍），原子只观察效果 / 计耐心，不拦按键
                boolean aimedNow = Survival.holdPlace(p, at);
                placing.tick(Navigator.placeView(p, at), now, () -> aimedNow);
                if (aimedNow) runPressTicks.add(now);
            }
            if (!in.useHeld) runReleaseTicks.add(now);
        } else if (io.github.noncontextual.playerecho.brain.control.nav.BridgeLadder.beat(P, now, runBeat)) {
            if (placing.tick(Navigator.placeView(p, at), now, () -> Survival.placeIfAimed(p, at))) {
                runPlaced++;
                runPressTicks.add(now);
            } else {
                runEmptyBeats++;
            }
        }
        in.bridgeRun = true;
        in.bridgeEdge = true;
        in.edgeWork();
        in.buildWhy = 3;
        in.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SPRINT, "bridgeRun", false);
        Vec3 v = p.getDeltaMovement();
        double along = v.x * ux + v.z * uz;
        boolean sneakNow = !P.tech().ninja || io.github.noncontextual.playerecho.brain.control.nav.BridgeLadder.ninjaSneak(P, past, along, runErr, p.onGround());
        in.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SNEAK, "bridgeRun", sneakNow);
        if (InputSession.debug) ModLog.LOG.info("[run] {} {} t{} at={} past={} along={} sneak={} pose={} ground={} yaw={}/{} pitch={} placed={}", p.getName().getString(),
                P.tech().key, P.tier(), at.toShortString(), String.format(java.util.Locale.ROOT, "%.3f", past), String.format(java.util.Locale.ROOT, "%.3f", along), in.sneak,
                p.isCrouching(), p.onGround(), String.format(java.util.Locale.ROOT, "%.0f", p.getYRot()), String.format(java.util.Locale.ROOT, "%.0f", yaw),
                String.format(java.util.Locale.ROOT, "%.1f", p.getXRot()), runPlaced);
        // 放块失败 / 刚失败过：已交给重找，这一 tick 不再倒退（潜行照按）
        if (place.ended(p, at, placing, now)) return;
        if (!aligned) return;
        // 沿前进方向倒退，横向往这一列的中线收；斜向技巧离中线 ≤ 0.12 格不修（S + 侧移两个键一起按才是斜向的 0.416 输入，
        // 一修就丢一个键、掉到 0.294；仿真 bridge_sim.run 的 lat_tol 同值）
        double perp = ux != 0 ? at.getZ() + 0.5 - p.getZ() : at.getX() + 0.5 - p.getX();
        if (P.tech().diag && Math.abs(perp) <= 0.12) perp = 0;
        double dx = ux + (ux == 0 ? perp * 2 : 0), dz = uz + (uz == 0 ? perp * 2 : 0);
        BotInput.proposeSteer(p, "bridgeRun", new Vec3(dx, 0, dz));
    }
}
