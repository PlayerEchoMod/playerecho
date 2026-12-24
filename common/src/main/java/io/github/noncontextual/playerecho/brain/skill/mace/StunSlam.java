package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.skill.Proficiency;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import com.google.gson.JsonObject;

/**
 * 空中斧破盾接锤（StunSlam）的唯一判断处（0.9.4 F8，作者 11-12「破盾锤是下落的时候 1tick 用斧头破盾，下一 tick 用锤砸，参考地面破盾做完全体」）。
 * 照地面 AxeBreak 的两个量：这次下落做不做（decide，相当于地面的 decideBase）、斧之后下一 tick 就出锤的概率（nextTick，相当于地面的同 tick 率）。
 * 数值读 skills/stunSlam.json（档表按 keyAtoms 最低值 取整数档；完全体 tier.perfect 读同文件的 perfect 段）；
 * 不是下一 tick 时的间隔照旧抽 skills/mace.json 的 axeBreak.g，至少 2。每兵习惯 stunSlam.use（伯努利，锤战抽签链末尾）= 0 就不会。
 * 执行（斧左键 → 切锤 → 锤左键、时间够不够）在 AirStrike.stun
 */
public final class StunSlam {
    private StunSlam() {}

    /** 本兵这一档的参数；不会（档表 null、习惯关）为 null */
    static ProfParams params(HabitView h) {
        boolean perfect = io.github.noncontextual.playerecho.brain.data.Perfect.on(h);
        // 等级 0 什么招都会
        if (h.required("stunSlam.use") < 0.5 && !io.github.noncontextual.playerecho.brain.data.Perfect.on(h.num("tier.base", 0))) return null;
        var def = ContentRegistry.get().skill("stunSlam");
        if (perfect) return new Perfect(def.json.getAsJsonObject("perfect"));
        int tier = Proficiency.optionTier(h, "stunSlam");
        return def.tier(String.valueOf(tier));
    }

    /**
     * 这次下落做不做（每次空中段开始时掷一次，AirStrike.begin）：档表 decide；快捷栏没有长矛时 × noSpear
     * （作者 10-27「空中没有长矛的斧 → 锤破盾人也难」，档 3 / 完全体写 1）
     */
    public static double decide(HabitView h, boolean spear) {
        ProfParams p = params(h);
        if (p == null) return 0;
        return Math.max(0, Math.min(1, p.need("decide") * (spear ? 1 : p.need("noSpear"))));
    }

    /** 斧击之后第几 tick 出锤：按 nextTick 掷中 = 1（原版下限：斧击当 tick 盾进冷却，下一 tick 锤照全额结算），否则抽 axeBreak.g、至少 2 */
    public static int gap(HabitView h, ProfParams maceTier, Rng rng) {
        ProfParams p = params(h);
        double next = p == null ? 0 : p.need("nextTick");
        if (next >= 1 || next > 0 && rng.nextDouble() < next) return 1;
        return Math.max(2, MaceKit.drawInt(maceTier, "axeBreak.g", rng, 3));
    }

    /** 完全体那一段（stunSlam.json 的 perfect，只有数值键） */
    private record Perfect(JsonObject o) implements ProfParams {
        @Override
        public int tier() {
            return 3;
        }

        @Override
        public String method() {
            return null;
        }

        @Override
        public io.github.noncontextual.playerecho.brain.core.Dist dist(String key) {
            return o.has(key) ? new io.github.noncontextual.playerecho.brain.core.Dist.Fixed(o.get(key).getAsDouble()) : null;
        }

        @Override
        public double num(String key, double fallback) {
            return o.has(key) ? o.get(key).getAsDouble() : fallback;
        }
    }
}
