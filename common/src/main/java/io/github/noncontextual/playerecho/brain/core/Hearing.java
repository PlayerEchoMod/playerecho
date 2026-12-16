package io.github.noncontextual.playerecho.brain.core;

/**
 * 听觉（4c，docs/SKILLS.md §3.8.3），纯计算。原版客户端听到的声音只给方位与远近：声音包带精确坐标，但人耳只能从立体声左右声道的
 * 音量差和整体响度估一个大致方向和距离。这里按原版的线性衰减算响度，响度够才可能注意到；注意到的给一个带误差的位置：
 * 方位误差随距离变大，距离按响度估（对数正态误差），原版默认没有 HRTF，前后分不清（按 frontBack 的概率把方位镜像到另一侧）。
 * 送达决策要再加一次判断性反应（由宿主排队）。从不给精确坐标。
 */
public final class Hearing {
    private Hearing() {}

    /**
     * 一次声音：tick、发出者（实体 id，宿主按声源归属；只用来对上"是谁"，兵拿到的位置是下面加了误差的）、位置、音量、传播距离
     * （原版 SoundEvent.getDistanceToTravel：固定距离或 16 × max(1, 音量)）
     */
    public record Sound(long tick, int emitter, double x, double y, double z, float volume, float range) {}

    /** 听到的结果：发出者、估计位置、听到（可观测）的 tick、送达决策的 tick */
    public record Heard(int emitter, Vec3 at, long tick, long due) {}

    /**
     * @param minGain       响度下限：低于它听不到
     * @param sureGain      响度到这里一定注意到；minGain 到 sureGain 之间注意到的概率 = 响度 / sureGain
     * @param bearingSd     方位误差标准差（度）的常数部分
     * @param bearingPerBlock 方位误差每格距离增加多少（度）
     * @param distSigma     距离估计的对数正态 σ
     * @param frontBack     前后镜像的概率
     */
    public record Params(double minGain, double sureGain, double bearingSd, double bearingPerBlock, double distSigma, double frontBack) {}

    /** 原版线性衰减：传播距离内响度从 min(1, 音量) 线性降到 0 */
    public static double gain(double dist, float volume, float range) {
        if (range <= 0 || dist >= range) return 0;
        return Math.min(1.0, volume) * (1 - dist / range);
    }

    /**
     * 响度够不够注意到（perceive 第一步、抽随机数之前的同一判断，算式逐字相同）：false 时 perceive 必返回 null 且不抽随机数，
     * 宿主可以先用它粗筛、再查发出者与敌我（P3a #4）
     */
    public static boolean audible(Sound s, Vec3 ear, Params p) {
        double dx = s.x() - ear.x(), dy = s.y() - ear.y(), dz = s.z() - ear.z();
        double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
        return !(gain(d, s.volume(), s.range()) < p.minGain());
    }

    /**
     * ear 处、面朝 yawDeg 的兵对 s 的感知；没注意到为 null。reaction = 这次的判断性反应（tick），送达 = 下一 tick（声音包）+ reaction
     */
    public static Heard perceive(Sound s, Vec3 ear, float yawDeg, int reaction, Params p, Rng rng) {
        double dx = s.x() - ear.x(), dy = s.y() - ear.y(), dz = s.z() - ear.z();
        double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double g = gain(d, s.volume(), s.range());
        if (g < p.minGain()) return null;
        if (rng.nextDouble() >= Math.min(1.0, g / p.sureGain())) return null;
        double h = Math.hypot(dx, dz);
        double bearing = Ballistics.yawTo(dx, dz);
        double rel = Angles.wrap(bearing - yawDeg);
        // 原版默认立体声：只有左右声道的音量差，正前与正后听起来一样
        if (rng.nextDouble() < p.frontBack()) rel = Angles.wrap(180 - rel);
        double est = yawDeg + rel + rng.nextGaussian() * (p.bearingSd() + p.bearingPerBlock() * d);
        double dist = h * Math.exp(rng.nextGaussian() * p.distSigma());
        double r = Math.toRadians(est);
        // 立体声没有高低线索：高度只按"大概在上面 / 下面多少"估，误差 1 格起、随高差变大（0.6.0 一审 #11）
        double y = s.y() + rng.nextGaussian() * (1 + 0.3 * Math.abs(dy));
        Vec3 at = new Vec3(ear.x() - Math.sin(r) * dist, y, ear.z() + Math.cos(r) * dist);
        return new Heard(s.emitter(), at, s.tick(), s.tick() + 1 + Math.max(0, reaction));
    }
}
