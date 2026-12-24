package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.control.nav.RetreatDir;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Steer;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.NullTuning;

import java.util.Locale;
import java.util.function.Supplier;

/**
 * 边吃边动（docs/SKILLS.md §4.5、§4.7 Eat 习惯项）：Eat 按住右键那一步每 tick 调一次，视角、移动、起跳各交一捆（互不牵连，§5.3）。
 * 移动 heal.moveWhileEating：back = 朝远离对手的方向（旧 Survival.backOff），有网格时经 StepAtom（RetreatDir + 卡住换向）避开身后的墙 / 悬崖 / 危险格，全堵改横移（first_principles_1104 D1）；strafe = 垂直于对手方向横移，按 strafe.reversalTicks 换向；
 * 有网格时横移看地形（pvp_092b E4，作者 11-11「尽量走活路」）：这一侧前方 2 格不可走 / 落崖 / 危险格就立刻换侧（换向计时重来），两侧都堵这一 tick 按 back。
 * 看得见的对手在 heal.strafeBack.within 格内时 strafe 叠后撤分量（pvp_092b E1）；none = 不按，档 3 的兵抽到 none 按 strafe（{@link #mode}）。视角 heal.facing：toward = 对手眼睛（旧 backOff），away = 水平反方向、俯仰水平。heal.jump = true 时对手看得见且着地就按空格（没看见对手不原地蹦），沿本 tick 移动方向的落点不安全（落崖 / 危险格）不跳。
 * 没有目标时什么都不交（旧代码没有敌人时站着吃）。用物品时原版移速 ×0.2，这里不管。状态（横移方向）在实例里，每兵一个。
 */
public final class EatMove {
    public enum Mode { BACK, STRAFE, NONE }

    private int left = -1;
    private int dir;
    /** 每口抽一次视角偏离对手多少（度，HUM1223）：看着他吃也不正对，背对也不是正背 */
    static final Dist TOWARD = new Dist.Uniform(10, 60, false), AWAY = new Dist.Uniform(110, 160, false);
    private double side;
    private long lookTick = Long.MIN_VALUE / 2;
    /** 本 tick 的只读网格（宿主给；null = 不看地形，直线远离） */
    private final Supplier<BlockGrid> grid;
    private final StepAtom step = new StepAtom();
    /** 吃着跳的落点查多远（格）：用物品时水平速度约 0.04 格 / tick，一跳 12 tick 约 0.5 格，留一倍 */
    static final double LAND = 1.0;

    public EatMove() {
        this(null);
    }

    public EatMove(Supplier<BlockGrid> grid) {
        this.grid = grid;
    }

    /** 档 3 的兵（底子 tier.base；士兵的 eat 跑 共用段，没有自己的档键）不站着吃：抽到 none 按 strafe（pvp_092b E1） */
    public static Mode mode(HabitView h) {
        Mode m = Mode.valueOf(h.str("heal.moveWhileEating", "back").toUpperCase(Locale.ROOT));
        return m == Mode.NONE && h.num("tier.base", 0) >= 3 ? Mode.STRAFE : m;
    }

    public static boolean away(HabitView h) {
        return h.str("heal.facing", "toward").equals("away");
    }

    /** @return 本 tick 交了移动申请 */
    public boolean tick(IntentOwner owner, Snapshot s, HabitView h, Mode mode, Rng rng, IntentSink out) {
        Snapshot.EnemyView t = s.target();
        if (t == null) return false;
        Snapshot.SelfView self = s.self;
        boolean away = away(h);
        if (s.tick - lookTick > 1) side = Math.toRadians((away ? AWAY : TOWARD).sample(rng)) * (rng.nextBoolean() ? 1 : -1);
        lookTick = s.tick;
        double ex = t.eye.x() - self.eye.x(), ez = t.eye.z() - self.eye.z(), cos = Math.cos(side), sin = Math.sin(side);
        out.submit(Intent.of(owner).put(Channel.LOOK, new Aim(new Vec3(self.eye.x() + ex * cos - ez * sin, away ? self.eye.y() : t.eye.y(), self.eye.z() + ex * sin + ez * cos))));
        double dx = self.pos.x() - t.pos.x(), dz = self.pos.z() - t.pos.z();
        BlockGrid g = grid == null ? null : grid.get();
        Steer move = switch (mode) {
            case BACK -> back(g, self.pos, dx, dz, s.tick);
            case STRAFE -> strafe(g, h, rng, t, self.pos, dx, dz, s.tick);
            case NONE -> null;
        };
        if (self.inWater || (t.visible && self.onGround && h.str("heal.jump", "false").equals("true") && landing(g, self.pos, move))) {
            out.submit(Intent.of(owner).put(Channel.JUMP, true));
        }
        if (move == null) return false;
        out.submit(Intent.of(owner).put(Channel.MOVE_PLANAR, move));
        return true;
    }

    /** 注入兵的统一失败记忆（backoff_audit_1207 §6.7 a18） */
    public EatMove fails(io.github.noncontextual.playerecho.brain.core.AtomFailMemory f) {
        step.fails(f);
        return this;
    }

    /** 远离方向经 StepAtom；全堵 = 横移（方向沿用本实例的横移方向） */
    private Steer back(BlockGrid g, Vec3 pos, double dx, double dz, long now) {
        return step.away(g, pos, dx, dz, now, dir == 0 ? 1 : dir);
    }

    /**
     * 垂直于对手方向横移，按 strafe.reversalTicks 换向；有网格时这一侧堵了换侧，两侧都堵按 back。
     * 看得见的对手在 heal.strafeBack.within 格内时叠 heal.strafeBack.weight 倍的后撤单位向量（经 StepAtom）再归一（E1）
     */
    private Steer strafe(BlockGrid g, HabitView h, Rng rng, Snapshot.EnemyView t, Vec3 pos, double dx, double dz, long now) {
        if (left < 0) {
            dir = rng.nextBoolean() ? 1 : -1;
            left = reversal(h, rng);
        } else if (--left <= 0) {
            dir = -dir;
            left = reversal(h, rng);
        }
        if (g != null && !open(g, pos, -dz * dir, dx * dir)) {
            dir = -dir;
            left = reversal(h, rng);
            if (!open(g, pos, -dz * dir, dx * dir)) return back(g, pos, dx, dz, now);
        }
        double len = Math.max(1e-9, Math.hypot(dx, dz)), sx = -dz * dir / len, sz = dx * dir / len;
        if (!t.visible || t.dist >= h.required("heal.strafeBack.within")) return new Steer(sx, sz);
        Steer b = back(g, pos, dx, dz, now);
        double bl = Math.max(1e-9, Math.hypot(b.dx(), b.dz())), w = h.required("heal.strafeBack.weight");
        double x = sx + w * b.dx() / bl, z = sz + w * b.dz() / bl, l = Math.max(1e-9, Math.hypot(x, z));
        return new Steer(x / l, z / l);
    }

    private static boolean open(BlockGrid g, Vec3 pos, double x, double z) {
        var nav = NullTuning.get().nav;
        return RetreatDir.open(g, pos.x(), pos.y(), pos.z(), x, z, nav.maxFall(), nav.maxFallWater());
    }

    /** 起跳落点：沿本 tick 移动方向 LAND 格内不落崖、不进危险格；不动或没有网格算安全 */
    private static boolean landing(BlockGrid g, Vec3 pos, Steer move) {
        if (g == null || move == null) return true;
        var nav = NullTuning.get().nav;
        return RetreatDir.landing(g, pos.x(), pos.y(), pos.z(), move.dx(), move.dz(), LAND, nav.maxFall(), nav.maxFallWater());
    }

    private static int reversal(HabitView h, Rng rng) {
        return (int) new Dist.Uniform(h.required("strafe.reversalTicks.0"), h.required("strafe.reversalTicks.1"), true).sample(rng);
    }
}
