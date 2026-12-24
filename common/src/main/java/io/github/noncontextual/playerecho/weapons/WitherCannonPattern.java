package io.github.noncontextual.playerecho.weapons;

import io.github.noncontextual.playerecho.world.TargetKind;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 凋灵炮的纯计算部分（不碰 Minecraft 类型，单测直接用）：图样几何（独立弹头数 / 高度抬升 / 圆盘直径）、
 * 单波与多波连发模板（Template）、恒速加速度、以及每名玩家的设置。
 */
public final class WitherCannonPattern {
    private WitherCannonPattern() {}

    static final double GOLDEN_ANGLE = Math.PI * (3 - Math.sqrt(5));
    /** 弹头速度（格/tick）；原版蓝头颅阻力（WitherSkullEntity.getDrag，charged = 0.73f） */
    static final double SPEED = 1.6, DRAG_CHARGED = 0.73f;
    /** 没落地的弹头最多留多久 */
    static final int MAX_FLIGHT_TICKS = 400;
    /** 可编辑范围 */
    public static final int MIN_COUNT = 1, MAX_COUNT = 20000, COUNT_STEP = 100;
    public static final int MIN_HEIGHT_OFFSET = 0, MAX_HEIGHT_OFFSET = 128, HEIGHT_STEP = 8;
    public static final int MIN_DIAMETER = 4, MAX_DIAMETER = 128, DIAMETER_STEP = 4;
    public static final int MAX_WAVES = 8, MIN_DELAY = 0, MAX_DELAY = 200, DELAY_STEP = 5;

    /** 随机散布：每颗沿自己的飞行方向往回错开 0–SCATTER_DEPTH 格，落点不变，先后落地 */
    static final double SCATTER_DEPTH = 3;
    static final double DISC_RADIUS = 24;
    static final double HEMI_SHELL = 15, HEMI_MAX_POLAR = Math.toRadians(45);
    public static final int[] MULTI_LAYERS = {0, 10, 20, 29, 41};
    static final int MULTI_RINGS = 10;
    static final double MULTI_RING_GAP = 3.2;

    public enum Pattern {
        DISC("disc", "圆盘密集", 1400, 48),
        HEMISPHERE("hemisphere", "半球散射", 1296, 0),
        MULTIROUND("multiround", "多轮", 6250, 64);

        public final String id, label;
        public final int defaultCount, defaultDiameter;

        Pattern(String id, String label, int defaultCount, int defaultDiameter) {
            this.id = id;
            this.label = label;
            this.defaultCount = defaultCount;
            this.defaultDiameter = defaultDiameter;
        }

        /** 半球散射由发射高度决定落点范围，不显示也不使用圆盘直径 */
        public boolean hasDiameter() {
            return defaultDiameter > 0;
        }

        public static Pattern byId(String id) {
            for (Pattern p : values()) if (p.id.equals(id)) return p;
            return null;
        }
    }

    /** 多波连发时的锚点模式 */
    public enum Tracking {
        LOCK_FIRST("lock_first", "锁定首发坐标"),
        RETRACK("retrack", "每波追踪目标");

        public final String id, label;

        Tracking(String id, String label) {
            this.id = id;
            this.label = label;
        }

        public static Tracking byId(String id) {
            for (Tracking t : values()) if (t.id.equals(id)) return t;
            return LOCK_FIRST;
        }
    }

    /** 一颗弹头：出发点（相对中心、投送高度）与飞行方向（单位向量） */
    public record Shot(double x, double y, double z, double dx, double dy, double dz) {}

    /** 单波规格：独立弹头数、只升不降的高度抬升、独立直径（半球忽略）、相对上一波的延迟 tick */
    public record Wave(Pattern pattern, int count, int heightOffset, int diameter, int delayTicks) {
        public Wave {
            pattern = pattern == null ? Pattern.DISC : pattern;
            count = Math.clamp(count, MIN_COUNT, MAX_COUNT);
            heightOffset = Math.clamp(heightOffset, MIN_HEIGHT_OFFSET, MAX_HEIGHT_OFFSET);
            diameter = pattern.hasDiameter() ? Math.clamp(diameter <= 0 ? pattern.defaultDiameter : diameter, MIN_DIAMETER, MAX_DIAMETER) : 0;
            delayTicks = Math.clamp(delayTicks, MIN_DELAY, MAX_DELAY);
        }

        public static Wave of(Pattern pattern, int count) {
            Pattern p = pattern == null ? Pattern.DISC : pattern;
            return new Wave(p, count, 0, p.defaultDiameter, 0);
        }

        public List<Shot> shots() {
            return WitherCannonPattern.shots(pattern, count, diameter);
        }
    }

    /** 凋零炮模板：1 波即单发，2–8 波即连续波次 */
    public record Template(String id, String name, Tracking tracking, List<Wave> waves) {
        public Template {
            tracking = tracking == null ? Tracking.LOCK_FIRST : tracking;
            waves = waves == null || waves.isEmpty() ? List.of(Wave.of(Pattern.DISC, Pattern.DISC.defaultCount))
                    : List.copyOf(waves.subList(0, Math.min(MAX_WAVES, waves.size())));
        }

        public int totalShots() {
            int sum = 0;
            for (Wave w : waves) sum += w.count();
            return sum;
        }
    }

    /** 内置模板（仅保留超高空六波半球弹幕：4800 发 × 抬高 48 格 × 间隔 10s × 6 波） */
    public static final List<Template> BUILTIN_TEMPLATES = List.of(
            new Template("salvo_sky_barrage", "超高空六波半球弹幕", Tracking.RETRACK,
                    List.of(new Wave(Pattern.HEMISPHERE, 4800, 48, 0, 0),
                            new Wave(Pattern.HEMISPHERE, 4800, 48, 0, 200),
                            new Wave(Pattern.HEMISPHERE, 4800, 48, 0, 200),
                            new Wave(Pattern.HEMISPHERE, 4800, 48, 0, 200),
                            new Wave(Pattern.HEMISPHERE, 4800, 48, 0, 200),
                            new Wave(Pattern.HEMISPHERE, 4800, 48, 0, 200)))
    );

    public static Template builtinTemplate(String id) {
        if (id == null) return null;
        for (Template t : BUILTIN_TEMPLATES) if (t.id().equals(id)) return t;
        return null;
    }

    /** 多轮每圈的权重：默认数下即每圈颗数 62, 76, …, 188 */
    static int ringWeight(int ring) {
        return 62 + 14 * ring;
    }

    static List<Shot> shots(Pattern pattern, int count) {
        return shots(pattern, count, pattern == null ? Pattern.DISC.defaultDiameter : pattern.defaultDiameter);
    }

    static List<Shot> shots(Pattern pattern, int count, int diameter) {
        int n = Math.max(0, count);
        List<Shot> out = new ArrayList<>(n);
        switch (pattern) {
            case DISC -> {
                double radius = Math.clamp(diameter <= 0 ? Pattern.DISC.defaultDiameter : diameter, MIN_DIAMETER, MAX_DIAMETER) / 2.0;
                for (int i = 0; i < n; i++) {
                    double r = radius * Math.sqrt((i + 0.5) / n), a = i * GOLDEN_ANGLE;
                    out.add(new Shot(r * Math.cos(a), 0, r * Math.sin(a), 0, -1, 0));
                }
            }
            case HEMISPHERE -> {
                double cosMax = Math.cos(HEMI_MAX_POLAR);
                for (int i = 0; i < n; i++) {
                    double cos = 1 - (1 - cosMax) * (i + 0.5) / n, sin = Math.sqrt(1 - cos * cos), a = i * GOLDEN_ANGLE;
                    double hx = Math.cos(a), hz = Math.sin(a);
                    out.add(new Shot(hx * HEMI_SHELL * sin, 0, hz * HEMI_SHELL * sin, hx * sin, -cos, hz * sin));
                }
            }
            case MULTIROUND -> {
                double radius = Math.clamp(diameter <= 0 ? Pattern.MULTIROUND.defaultDiameter : diameter, MIN_DIAMETER, MAX_DIAMETER) / 2.0;
                double ringGap = radius / MULTI_RINGS;
                int[] layers = apportion(n, ones(MULTI_LAYERS.length));
                int[] weights = new int[MULTI_RINGS];
                for (int k = 0; k < MULTI_RINGS; k++) weights[k] = ringWeight(k);
                for (int l = 0; l < MULTI_LAYERS.length; l++) {
                    int[] rings = apportion(layers[l], weights);
                    for (int k = 0; k < MULTI_RINGS; k++) {
                        double r = ringGap * (k + 1);
                        for (int j = 0; j < rings[k]; j++) {
                            double a = 2 * Math.PI * j / rings[k] + l * GOLDEN_ANGLE + k * 0.5;
                            out.add(new Shot(r * Math.cos(a), MULTI_LAYERS[l], r * Math.sin(a), 0, -1, 0));
                        }
                    }
                }
            }
        }
        return out;
    }

    /** 开火用：颗数、覆盖范围与图样相同，每颗的位置（半球是方向）重新均匀随机 */
    static List<Shot> scattered(Wave w, java.util.random.RandomGenerator random) {
        double radius = w.diameter() / 2.0, cosMax = Math.cos(HEMI_MAX_POLAR);
        List<Shot> out = new ArrayList<>(w.count());
        for (Shot s : w.shots()) {
            double a = random.nextDouble() * 2 * Math.PI, ux = Math.cos(a), uz = Math.sin(a), back = random.nextDouble() * SCATTER_DEPTH;
            if (w.pattern() == Pattern.HEMISPHERE) {
                double cos = 1 - (1 - cosMax) * random.nextDouble(), sin = Math.sqrt(1 - cos * cos), r = (HEMI_SHELL - back) * sin;
                out.add(new Shot(ux * r, back * cos, uz * r, ux * sin, -cos, uz * sin));
            } else {
                double r = radius * Math.sqrt(random.nextDouble());
                out.add(new Shot(ux * r, s.y() + back, uz * r, 0, -1, 0));
            }
        }
        return out;
    }

    /** 平地上（地面在投送高度下 height 格）的最大落点水平半径 */
    public static double landingRadius(Pattern pattern, double height) {
        return landingRadius(pattern, height, pattern == null ? Pattern.DISC.defaultDiameter : pattern.defaultDiameter);
    }

    public static double landingRadius(Pattern pattern, double height, int diameter) {
        return switch (pattern) {
            case DISC -> Math.clamp(diameter <= 0 ? Pattern.DISC.defaultDiameter : diameter, MIN_DIAMETER, MAX_DIAMETER) / 2.0;
            case HEMISPHERE -> HEMI_SHELL * Math.sin(HEMI_MAX_POLAR) + height * Math.tan(HEMI_MAX_POLAR);
            case MULTIROUND -> Math.clamp(diameter <= 0 ? Pattern.MULTIROUND.defaultDiameter : diameter, MIN_DIAMETER, MAX_DIAMETER) / 2.0;
        };
    }

    /** 半球散射在当前发射高度（基准 + 抬升）下的预计平地覆盖直径（格） */
    public static int hemisphereCoverageDiameter(int dropHeight, int heightOffset) {
        return (int) Math.round(landingRadius(Pattern.HEMISPHERE, dropHeight + Math.max(0, heightOffset), 0) * 2.0);
    }

    /** 最大余数法：按权重把 total 分完，和恰好等于 total */
    static int[] apportion(int total, int[] weights) {
        long sum = 0;
        for (int w : weights) sum += w;
        int[] out = new int[weights.length];
        if (total <= 0 || sum <= 0) return out;
        double[] rest = new double[weights.length];
        int given = 0;
        for (int i = 0; i < weights.length; i++) {
            double exact = (double) total * weights[i] / sum;
            out[i] = (int) Math.floor(exact);
            rest[i] = exact - out[i];
            given += out[i];
        }
        for (; given < total; given++) {
            int best = 0;
            for (int i = 1; i < rest.length; i++) if (rest[i] > rest[best]) best = i;
            out[best]++;
            rest[best] = -1;
        }
        return out;
    }

    private static int[] ones(int n) {
        int[] o = new int[n];
        java.util.Arrays.fill(o, 1);
        return o;
    }

    /** 原版 ExplosiveProjectileEntity.applyDrag：v' = (v + a·v̂)·d；速度恒为 v 时 a = v(1−d)/d */
    static double accelerationFor(double speed, double drag) {
        return speed * (1 - drag) / drag;
    }

    /** 一名玩家的凋灵炮设置（存在 StrikeSettings.cannon，格式见 StrikeStore） */
    public static final class Settings {
        public Pattern pattern = Pattern.DISC;
        public final Map<Pattern, Integer> counts = new EnumMap<>(Pattern.class);
        public final Map<Pattern, Integer> heightOffsets = new EnumMap<>(Pattern.class);
        public final Map<Pattern, Integer> diameters = new EnumMap<>(Pattern.class);
        public Tracking tracking = Tracking.LOCK_FIRST;
        /** 追加波次（第 2..8 波）；为空时仅发射主波（1 波单发） */
        public final List<Wave> extraWaves = new ArrayList<>();
        public TargetKind kind = TargetKind.CROSSHAIR;
        public UUID targetPlayer, targetEntity;
        public String targetName;

        public Settings() {
            for (Pattern p : Pattern.values()) {
                counts.put(p, p.defaultCount);
                heightOffsets.put(p, 0);
                if (p.hasDiameter()) diameters.put(p, p.defaultDiameter);
            }
        }

        public int count() { return count(pattern); }
        public int count(Pattern p) { return counts.getOrDefault(p, p.defaultCount); }

        public int heightOffset() { return heightOffset(pattern); }
        public int heightOffset(Pattern p) { return heightOffsets.getOrDefault(p, 0); }

        public int diameter() { return diameter(pattern); }
        public int diameter(Pattern p) { return p.hasDiameter() ? diameters.getOrDefault(p, p.defaultDiameter) : 0; }

        /** 当前主波规格 */
        public Wave primaryWave() {
            return new Wave(pattern, count(), heightOffset(), diameter(), 0);
        }

        /** 完整波次列表（主波 + 追加波次，至少 1 波、至多 MAX_WAVES 波） */
        public List<Wave> waves() {
            List<Wave> out = new ArrayList<>(1 + extraWaves.size());
            out.add(primaryWave());
            for (Wave w : extraWaves) {
                if (out.size() >= MAX_WAVES) break;
                out.add(w);
            }
            return out;
        }

        public Template toTemplate(String id, String name) {
            return new Template(id, name, tracking, waves());
        }

        public void primaryWave(Wave first) {
            pattern = first.pattern();
            counts.put(pattern, first.count());
            heightOffsets.put(pattern, first.heightOffset());
            if (pattern.hasDiameter()) diameters.put(pattern, first.diameter());
        }

        public void applyTemplate(Template t) {
            if (t == null || t.waves().isEmpty()) return;
            Wave first = t.waves().getFirst();
            primaryWave(first);
            tracking = t.tracking();
            extraWaves.clear();
            for (int i = 1; i < t.waves().size() && extraWaves.size() < MAX_WAVES - 1; i++) {
                extraWaves.add(t.waves().get(i));
            }
            clamp();
        }

        public void clamp() {
            if (pattern == null) pattern = Pattern.DISC;
            if (tracking == null) tracking = Tracking.LOCK_FIRST;
            if (kind == null) kind = TargetKind.CROSSHAIR;
            if (kind == TargetKind.ENTITY && targetEntity == null) kind = TargetKind.CROSSHAIR;
            if (kind == TargetKind.PLAYER && targetPlayer == null) kind = TargetKind.CROSSHAIR;
            for (Pattern p : Pattern.values()) {
                counts.put(p, Math.clamp(count(p), MIN_COUNT, MAX_COUNT));
                heightOffsets.put(p, Math.clamp(heightOffset(p), MIN_HEIGHT_OFFSET, MAX_HEIGHT_OFFSET));
                if (p.hasDiameter()) diameters.put(p, Math.clamp(diameter(p), MIN_DIAMETER, MAX_DIAMETER));
            }
            while (extraWaves.size() >= MAX_WAVES) extraWaves.removeLast();
        }
    }
}
