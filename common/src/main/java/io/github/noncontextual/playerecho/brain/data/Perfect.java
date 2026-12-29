package io.github.noncontextual.playerecho.brain.data;

import io.github.noncontextual.playerecho.brain.core.Dist;

import java.util.regex.Pattern;

/**
 * 等级 0（完全体 /「黑客」，测试中）：各技能参数照最高档，误差项（标准差、噪声、抖动、漂移、误差）与反应时间取 0，正态分布去掉方差，
 * 转头一 tick 到位。留下的只有原版自己的限制：网络传输与插值的延迟、一 tick 一次的按键、冷却与触及
 */
public final class Perfect {
    private Perfect() {}

    /**
     * 完全体没有偏好（REACH1218）：会不会用一招由熟练度定，爱不爱用才写在这里；完全体读到的一律是这张表的值，选哪招只看去不去得了、砸得多重。
     * 新加一项偏好时补进来。兵种爱用激流（mace.riptideBias）或烟花（mace.rocketBias）不在表里，完全体照用；人物和面板写明的习惯是固定项，也照用
     */
    static final java.util.Map<String, Object> NEUTRAL = java.util.Map.ofEntries(
            java.util.Map.entry("mace.opener.elytra", 1.0), java.util.Map.entry("mace.opener.windJump", 1.0), java.util.Map.entry("mace.opener.pearlWind", 1.0),
            java.util.Map.entry("style.bow", 1.0), java.util.Map.entry("style.crossbow", 1.0),
            java.util.Map.entry("mace.spearBias", 1.0),
            java.util.Map.entry("firework.mace", 1.0), java.util.Map.entry("firework.afterLift", 0.5), java.util.Map.entry("elytra.steepScale", 1.0),
            java.util.Map.entry("dive.boost.use", 1.0), java.util.Map.entry("dive.takeoff", "ground"), java.util.Map.entry("diveRedive.use", 1.0),
            java.util.Map.entry("glideSmash.use", 1.0), java.util.Map.entry("elytraSpear.use", 1.0),
            java.util.Map.entry("pearlWind.elytra", 1.0), java.util.Map.entry("lunge.use", 1.0), java.util.Map.entry("lungeSwap.methodPref.sameTick", 1.0), java.util.Map.entry("chain.use", 1.0),
            java.util.Map.entry("reachSwap.use", 1.0), java.util.Map.entry("maceShield.use", 1.0),
            java.util.Map.entry("maceDef.response.sidestep", 1.0), java.util.Map.entry("maceDef.response.shield", 1.0),
            java.util.Map.entry("maceDef.response.web", 1.0), java.util.Map.entry("maceDef.response.landingWeb", 1.0),
            java.util.Map.entry("maceDef.mainTotemUse", 1.0), java.util.Map.entry("windJump.runUp", 0.0), java.util.Map.entry("windJump.shieldLow", 0.0),
            java.util.Map.entry("escapePearl.use", 1.0), java.util.Map.entry("escape.windLunge", 1.0));

    /** 打法表「原剧」限定的招式（repertoires.json canon 一层写 mace.canon = 1）：完全体也照它，不换成 NEUTRAL 的值 */
    static final java.util.Set<String> CANON = java.util.Set.of("mace.opener.elytra", "mace.opener.windJump", "mace.opener.pearlWind",
            "dive.boost.use", "elytra.steepScale", "firework.afterLift", "elytraSpear.use");

    /** 内部档高于最高档 3 即完全体（等级 0 → 档 3.5；各技能档仍截在 3，只有 tier.base 留着它） */
    public static boolean on(double tierBase) {
        return tierBase > 3;
    }

    /** 这名兵是不是完全体：等级 0，或单独开了 tier.perfect（测试用） */
    public static boolean on(HabitView h) {
        return h.required("tier.perfect") > 0 || on(h.num("tier.base", 0));
    }

    /** 键的最后一段以误差词结尾，或误差词后接大写（sdAlong、timingErrTicks、void.glideAimSd、etaNoise） */
    private static final Pattern NOISE = Pattern.compile("(^|[a-z])(sd|Sd|SD|sigma|Sigma|noise|Noise|jitter|Jitter|drift|Drift|err|Err)([A-Z]|$)");

    /** 名字看不出来的误差项（aim.json）与反应时间 */
    private static final java.util.Set<String> HUMAN = java.util.Set.of("over", "floor", "ouDeg", "react", "judge", "simple", "refractory");

    /** 判断性反应：是完全体的时候 0，其余照 d 抽 */
    public static Dist reaction(java.util.function.BooleanSupplier perfect, Dist d) {
        return (Dist.Custom) rng -> perfect.getAsBoolean() ? 0 : d.sample(rng);
    }

    static boolean noise(String key) {
        String last = key.substring(key.lastIndexOf('.') + 1);
        return HUMAN.contains(last) || NOISE.matcher(last).find();
    }

    public static ProfParams of(ProfParams l) {
        if (l == null) return null;
        return new ProfParams() {
            @Override
            public int tier() {
                return l.tier();
            }

            @Override
            public String method() {
                return l.method();
            }

            @Override
            public Dist dist(String key) {
                if (noise(key)) return new Dist.Fixed(0);
                Dist d = l.dist(key);
                return d instanceof Dist.Normal n ? new Dist.Normal(n.mu(), 0, n.integer()) : d;
            }

            @Override
            public double num(String key, double fallback) {
                return noise(key) ? 0 : l.num(key, fallback);
            }
        };
    }
}
