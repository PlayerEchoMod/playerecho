package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.control.nav.RetreatDir;
import io.github.noncontextual.playerecho.brain.core.AtomResult;
import io.github.noncontextual.playerecho.brain.core.Steer;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.NullTuning;

/**
 * 原子 step（atoms_framework §2 / §3，迁移第 3 步）：朝远离方向移动一段（后退 / 斜退 / 横移）。
 * <ul>
 * <li>通道：只给 MOVE_PLANAR 的值（Steer），由调用方装进自己的申请捆（视角、疾跑等照旧由调用方决定）。</li>
 * <li>前提：方向经 {@link RetreatDir}（前方 2 格可走、不落崖、不进危险格），并排除被封方向（夹角 &lt; 30°）；全堵改横移，横移方向被封则翻向。
 *   没有网格 = 直线远离，不做确认（没有别的方向可换）。</li>
 * <li>效果：位移发生。连续 PATIENCE 次调用（相邻调用间隔超过 1 tick 就重新起算）水平位移 &lt; MIN_MOVE 且给出的方向都在当前方向 45° 内
 *   → FAILED(blocked)，当前方向记进失败记忆（前提 = 脚格，BAN 作半衰期，backoff_audit_1207 §6.7 a18），重新起算。</li>
 * <li>失败：记在 {@link #lastResult()} 与通用失败记忆，不中断调用方（下一次调用自动换方向）。</li>
 * </ul>
 * 有状态：一个兵、一处用法一个实例。
 */
public final class StepAtom {
    /** MIN_MOVE 依据：用物品时原版移动 ×0.2，后退约 0.04 格 / tick，10 tick 约 0.4 格 */
    static final int PATIENCE = 10, BAN = 40;
    static final double MIN_MOVE = 0.2;
    static final double BAN_COS = Math.cos(Math.toRadians(30)), SAME_COS = Math.cos(Math.toRadians(45));

    /** 方向分区数：45° 一区，夹角 < 30° 至多碰到相邻的两区 */
    static final int SECTORS = 8;

    /** 被挡的方向记进兵的统一失败记忆（backoff_audit_1207 §6.7 a18，键 = 方向分区，前提 = 脚格，BAN 作半衰期）；没注入时用自带的一份（单测） */
    private io.github.noncontextual.playerecho.brain.core.AtomFailMemory fails = new io.github.noncontextual.playerecho.brain.core.AtomFailMemory();
    private long feet;
    private final double[] banX = new double[SECTORS], banZ = new double[SECTORS];
    /** 最近 PATIENCE 次调用的位置与单位方向（环形） */
    private final double[] px = new double[PATIENCE], pz = new double[PATIENCE], ux = new double[PATIENCE], uz = new double[PATIENCE];
    private int head, n;
    private long lastNow;
    private int side = 1;
    private AtomResult last;

    public Steer away(BlockGrid g, Vec3 pos, double awayX, double awayZ, long now) {
        return away(g, pos, awayX, awayZ, now, 1);
    }

    /** sign = 调用方自己的横移方向（±1），与本实例的 side 相乘；首次全堵时横移 = (−awayZ, awayX) × sign，同迁移前 */
    public Steer away(BlockGrid g, Vec3 pos, double awayX, double awayZ, long now, int sign) {
        if (g == null) {
            n = 0;
            return new Steer(awayX, awayZ);
        }
        feet = io.github.noncontextual.playerecho.brain.core.AtomFailMemory.cell(pos);
        this.now = now;
        var nav = NullTuning.get().nav;
        RetreatDir.Dir d = RetreatDir.pick(g, pos.x(), pos.y(), pos.z(), awayX, awayZ, nav.maxFall(), nav.maxFallWater(), this::open);
        Steer out;
        if (d != null) {
            out = new Steer(d.x(), d.z());
        } else {
            out = lateral(awayX, awayZ, sign);
            if (!open(out.dx(), out.dz())) {
                side = -side;
                out = lateral(awayX, awayZ, sign);
            }
        }
        confirm(pos, out, now);
        return out;
    }

    /** 最近一次失败；没有为 null */
    public AtomResult lastResult() {
        return last;
    }

    /** 注入兵的统一失败记忆（C4） */
    public StepAtom fails(io.github.noncontextual.playerecho.brain.core.AtomFailMemory f) {
        if (f != null) fails = f;
        return this;
    }

    private long now;

    private static int sector(double x, double z) {
        return Math.floorMod((int) Math.round(Math.atan2(z, x) / (2 * Math.PI / SECTORS)), SECTORS);
    }

    /** 键 = 方向分区：同一格往同一方向被挡是一件事，兵身上各处 StepAtom 共用（C4） */
    private static long key(int sector) {
        return sector;
    }

    private Steer lateral(double awayX, double awayZ, int sign) {
        int s = side * sign;
        return new Steer(-awayZ * s, awayX * s);
    }

    private boolean open(RetreatDir.Dir d) {
        return open(d.x(), d.z());
    }

    private boolean open(double x, double z) {
        double len = Math.hypot(x, z);
        if (len < 1e-9) return true;
        for (int i = 0; i < SECTORS; i++) {
            if ((x * banX[i] + z * banZ[i]) / len <= BAN_COS) continue;
            if (!fails.worth(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.STEP, key(i), feet, (int) now, io.github.noncontextual.playerecho.brain.core.AtomFailMemory.RETRY_COST)) return false;
        }
        return true;
    }

    private void confirm(Vec3 pos, Steer out, long now) {
        double len = Math.hypot(out.dx(), out.dz());
        if (n > 0 && (now - lastNow > 1 || now < lastNow)) n = 0;
        lastNow = now;
        if (len < 1e-9) {
            n = 0;
            return;
        }
        double x = out.dx() / len, z = out.dz() / len;
        int i = (head + n) % PATIENCE;
        if (n == PATIENCE) {
            head = (head + 1) % PATIENCE;
        } else {
            n++;
        }
        px[i] = pos.x();
        pz[i] = pos.z();
        ux[i] = x;
        uz[i] = z;
        if (n < PATIENCE) return;
        if (Math.hypot(pos.x() - px[head], pos.z() - pz[head]) >= MIN_MOVE) return;
        for (int k = 0; k < PATIENCE; k++) if (ux[k] * x + uz[k] * z < SAME_COS) return;
        last = AtomResult.failed("blocked");
        int k = sector(x, z);
        banX[k] = x;
        banZ[k] = z;
        fails.record(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.STEP, key(k), feet, (int) now, BAN);
        n = head = 0;
    }
}
