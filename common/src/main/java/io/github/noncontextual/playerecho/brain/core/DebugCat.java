package io.github.noncontextual.playerecho.brain.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 通用 debug 开关与它的类别（C14、C16；AG1128 R8.6）：只有一个开关 {@code -Dplayerecho.debug}。
 * {@code =true} 开通用 debug；{@code =m0,route}（逗号分隔，{@code all} = 全部类别）开通用 debug 并加开这些类别的诊断。
 * 诊断代码只问 {@code DebugCat.X.on}，不另读 -D / 环境变量；类别在开服时定（类加载时读一次），运行中 dev debug 只切通用 debug。
 * 类别的唯一清单就是下面的常量（每个常量的注释写它管哪些诊断）。
 */
public enum DebugCat {
    /** 地面意图 [m0] 行、M0 影子（移动意图）、M0 持有探针 */
    M0("m0"),
    /** 赶路影子打分 [route-shadow]、执行记账 ExecLog、寻路额度排队 [nav-budget] [nav-wait]（NavBudget N1） */
    ROUTE("route"),
    /** 输入层逐 tick 追查（[r3l5-*]）、移动守卫与快捷栏审计行 */
    INPUT("input"),
    /** 掉落物来源 [itemsrc] */
    ITEMS("items"),
    /** 起飞判断 [lift] 行 */
    LIFT("lift"),
    /** 快照分组变化率、背包指纹缓存核对 */
    SNAP("snap"),
    /** 扫描探针、按需要分段剖析、生成逐 tick 耗时 */
    PROF("prof"),
    /** 珍珠出手轨迹：逃跑珍珠出手 [pearl-plan]、真珍珠出手 / 命中 / 进门 [pearl-release] [pearl-hit] [pearl-portal]（BF1129 #1） */
    PEARL("pearl"),
    /** 物理审计和起飞决策全量 */
    AUDIT("audit"),
    /** 调试日志全量 */
    FULL("full"),
    /** 追打效用 [chase] 行：每次在追打那一格选出手方式时各候选的 m / L / B / τ / U、pushEdge / pushDrop、选中的（design/chase_utility.md） */
    CHASE("chase"),
    /** 可见交战决策的离线重放输入。 */
    REPLAY("replay"),
    /** 槽位争抢 [claim] 行：仲裁被拒的「败方&gt;胜方」与打断表抢占「被抢方&lt;抢占方:结局」，每兵约每 200 tick 一行累计（ClaimCensus，BM1207） */
    CLAIM("claim"),
    /** 快捷栏普查 [hotbar] 行：开打后空格数、取物次数、因不在快捷栏没开的技能 tick 数（HotbarCensus，hotbar_lru_1207 §5） */
    HOTBAR("hotbar"),
    /** 偏离路线诊断：看门狗 why=1 的 [nav] follow asks to replan 行尾接上前 10 tick 的按键 / 写移动键的一方 / 速度、推出与受伤距今、实体重叠、水流（OffPathDiag，TR1208 F3） */
    NAV("nav"),
    /** 靠边记账逐 tick 环（LedgeGuard.TRACE 同款）与自由下台 [ledge] drop 行：落点比离地处低 1.5 格以上时打离地前后的按键 / 速度 / 朝向 / 受伤 / 谁写的移动（melee_edge_1207 §6） */
    LEDGE("ledge");

    /** 开服时通用 debug 开不开：非空且不是 false */
    public static final boolean GENERAL = !Raw.VALUE.isEmpty() && !Raw.VALUE.equals("false");

    public final String id;
    /** 这一类诊断开不开 */
    public final boolean on;

    DebugCat(String id) {
        this.id = id;
        this.on = Raw.LISTED.contains(id) || Raw.LISTED.contains("all");
    }

    /** -D 值里认不出的类别（拼错了开服时报一行） */
    public static List<String> unknown() {
        List<String> out = new ArrayList<>();
        for (String s : Raw.LISTED) {
            if (s.equals("true") || s.equals("all")) continue;
            boolean known = false;
            for (DebugCat c : values()) known |= c.id.equals(s);
            if (!known) out.add(s);
        }
        return out;
    }

    /** 枚举常量先于本类的静态字段初始化：-D 值放在嵌套类里，构造时才读得到 */
    private static final class Raw {
        static final String VALUE = SwitchRegistry.property("playerecho.debug", "").trim().toLowerCase(Locale.ROOT);
        static final Set<String> LISTED = Set.copyOf(java.util.Arrays.stream(VALUE.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList());
    }
}
