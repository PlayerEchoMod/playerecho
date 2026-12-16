package io.github.noncontextual.playerecho.brain.skill;

import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.SkillDef;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 选项的档（docs/design/param_layers.md §4.2，0.8.3 第 6 步取代熟练度系数）：选项档 = min(选项 maxTier, 各关键原子整数档的最低值)，
 * 链条按最弱一环（审计 #8、10-31 审计 #7）；只比整数档，小数不参与选招（作者 10-30）。选招三步见 core.TierPick / Selector。
 * 原来的熟练度系数 f = {0.5, 1, 1.8, 3}（与 styles 的 select.proficiency）删除（作者 10-30，代定条目 #4）。
 */
public final class Proficiency {
    private Proficiency() {}

    /**
     * 关键原子与选项 maxTier 的权威在技能文件（param_layers §4.2、§5）：skills/&lt;候选键&gt;.json 写了 keyAtoms 的，原子取它、maxTier 取该文件的 maxTier
     * （跳劈 / 疾跑一击 / 普通出手 / 跳跃卸力 / 举盾 / 横移，0.8.3 第 6 步）。没有技能文件或文件没写 keyAtoms 的候选（锤兵起跳组合、逃生入口、地面近战、追击、空中修向…）
     * 退回下面这张表（TODO 4z7①），maxTier 3；表里也没有的键按键名本身找 tier.&lt;键&gt;
     */
    private static final Map<String, List<String>> ATOMS = new HashMap<>();

    static {
        ATOMS.put("windJumpSmash:height", List.of("windThrow", "maceSmash"));
        ATOMS.put("windJumpSmash:approach", List.of("windThrow", "maceSmash"));
        ATOMS.put("windJumpSmash:moving", List.of("windThrow", "maceSmash"));
        // 珍珠风弹同样要扔风弹（S4，design/one_brain.md §3）
        ATOMS.put("pearlWind:height", List.of("pearlThrow", "windThrow", "maceSmash"));
        ATOMS.put("pearlWind:approach", List.of("pearlThrow", "windThrow", "maceSmash"));
        ATOMS.put("elytraDive", List.of("glide", "firework", "armorSwap"));
        ATOMS.put("lungeChase", List.of("spearStab"));
        // 烟花鞘翅 + 矛长按冲锋（elytra_spear_1115）：起飞、烟花、换甲、用矛，按最弱一环
        ATOMS.put("elytraSpear", List.of("glide", "firework", "armorSwap", "spearStab"));
        // I10（审计 #9）：地面近战取近战关键原子的档；直接追击、失足自救的空中修向各自一个 maxTier 3 的档键
        ATOMS.put("groundMelee", List.of("swing"));
        ATOMS.put("pursue", List.of("pursuit"));
        ATOMS.put("rescue:steer", List.of("airSteer"));
        ATOMS.put("escape:windPearl", List.of("windThrow", "pearlThrow"));
        ATOMS.put("windLunge:entry", List.of("windThrow", "spearStab", "quickSwap"));
        ATOMS.put("escape:windLunge", List.of("windThrow", "spearStab"));
        // 疾跑击退拉开（brain_v3_target §9，M5-A）：出手 + 疾跑那一下的档，链条按最弱一环
        ATOMS.put("gap:sprintKnockback", List.of("swing", "sprintReset"));
    }

    /** 这名兵在 atom 上的浮点档；没有每兵档时按 tier.base（缺省 1） */
    public static double tierX(HabitView h, String atom) {
        double v = h.num("tier." + atom, Double.NaN);
        if (Double.isNaN(v)) v = h.num("tier.base", 1);
        return Math.max(0, Math.min(3, v));
    }

    /** 这名兵在 atom 上的整数档；没有每兵档时按 tier.base（缺省 1） */
    public static int tier(HabitView h, String atom) {
        return (int) tierX(h, atom);
    }

    public static List<String> atoms(String key) {
        return atoms(key, ContentRegistry.get().skills.get(key));
    }

    static List<String> atoms(String key, SkillDef d) {
        if (d != null && !d.keyAtoms.isEmpty()) return d.keyAtoms;
        var keys = ATOMS.get(key);
        return keys != null ? keys : List.of(key);
    }

    /** 只有显式声明基本功的技能表才限制选招档位。例：pursue 的执行表只有档 0，选招按 pursuit。 */
    public static int optionTier(HabitView h, String key) {
        SkillDef d = ContentRegistry.get().skills.get(key);
        int t = d != null && !d.keyAtoms.isEmpty() ? d.maxTier : 3;
        for (String atom : atoms(key, d)) t = Math.min(t, tier(h, atom));
        return t;
    }

    /** 选招松紧系数 k（§4.3；作者 10-31 Q8 = 0：只在最高整数档里抽） */
    public static double k(HabitView h) {
        return h.required("select.k");
    }
}
