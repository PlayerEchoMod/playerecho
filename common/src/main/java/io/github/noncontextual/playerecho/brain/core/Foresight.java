package io.github.noncontextual.playerecho.brain.core;

/** 过一会儿他在哪、够不够得着（DRIFT1228，docs/design/brain_model.md §18） */
public final class Foresight {
    private Foresight() {}

    public static double drift(Snapshot.EnemyView e) {
        return drift(e, 0);
    }

    // DRIFT1228
    public static double drift(Snapshot.EnemyView e, double wait) {
        double speed = e.lead().horizontalLength();
        double keep = Math.pow(e.onGround ? DiveForecast.GROUND_DECAY : DiveForecast.DRAG_XZ, Math.max(0, wait));
        if (Double.isFinite(e.motionError))
            return e.motionError + keep * Math.abs(speed - e.usualSpeed);
        double step = e.gliding ? Math.hypot(DiveForecast.SPRINT_ACCEL, Ballistics.GLIDE_GRAVITY) : DiveForecast.SPRINT_ACCEL;
        return Math.max(step, keep * speed + (1 - keep) * e.usualSpeed);
    }

    public static double melee(double dx, double dz, double vertical, double steer, double spread) {
        double level = Math.max(0, vertical);
        if (level >= DiveForecast.REACH) return 0;
        double away = Math.hypot(Math.max(0, Math.abs(dx) - DiveForecast.HALF), Math.max(0, Math.abs(dz) - DiveForecast.HALF));
        return odds(Math.sqrt(DiveForecast.REACH * DiveForecast.REACH - level * level) + steer, away, spread);
    }

    public static double climbs(Snapshot.EnemyView e, double z, double ticks) {
        if (e.usualAloft <= 0 || e.usualHeight <= 0 || ticks <= 0) return 0;
        double average = e.usualHeight / e.usualAloft;
        double high = e.usualAloft * Math.exp(-Math.max(0, z) / average);
        double rate = e.takeoffRate > 0 ? e.takeoffRate : 1.0 / Math.max(1, Ballistics.ticksToLand(average, 0));
        return high * -Math.expm1(-ticks * rate);
    }

    /**
     * 伸手能盖住 reach 格、外推位置还差 miss 格、他偏离外推位置的中位数是 spread 格时，真碰得到的概率。
     * 偏离的分布取球面均匀分布的投影：一半落在 spread 以内，尾巴很长（珍珠、风弹、突然转向），圆盘的概率有闭式
     */
    public static double odds(double reach, double miss, double spread) {
        if (reach <= 0) return 0;
        if (spread <= 0) return miss <= reach ? 1 : 0;
        double s = spread, z = miss * miss + s * s - reach * reach;
        return 0.5 * (1 - z / Math.sqrt(z * z + 4 * s * s * reach * reach));
    }
}
