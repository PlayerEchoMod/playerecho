package io.github.noncontextual.playerecho.brain.core;

import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * 自对战 A/B（开发用，默认关）：只给一边的兵打开具名的行为开关，另一边照旧。边 = 记分板队伍名或跟随的首领名（不分大小写）。
 * 打开：-Dplayerecho.ab=&lt;边&gt;:&lt;开关,开关…&gt; 或 /playerecho dev ab set &lt;边&gt; &lt;开关,…&gt;；关：dev ab off。
 * 宿主每 tick 把「这名兵在不在 A 边」写进 Snapshot.SelfView.abSide（没打开时一直 false），行为代码问 AbSide.on(c.self(), "名字")。
 * 没打开时 on 恒为 false：被它门住的新行为不跑，旧行为不变。用法见本机 data/20261202_ab/README.md
 */
public final class AbSide {
    private AbSide() {}

    private static volatile String side;
    private static volatile Set<String> flags = Set.of();

    static {
        String v = SwitchRegistry.property("playerecho.ab");
        if (v != null && v.indexOf(':') > 0) set(v.substring(0, v.indexOf(':')), v.substring(v.indexOf(':') + 1));
    }

    /** 打开（side 为空 = 关）；返回给人看的状态 */
    public static String set(String s, String list) {
        Set<String> f = new TreeSet<>();
        if (list != null) for (String x : list.split(",")) if (!x.isBlank()) f.add(x.trim());
        flags = Set.copyOf(f);
        side = s == null || s.isBlank() || f.isEmpty() ? null : s.toLowerCase(Locale.ROOT);
        return status();
    }

    public static String status() {
        return side == null ? "[ab] off" : "[ab] side " + side + " on: " + String.join(",", flags);
    }

    public static boolean active() { return side != null; }

    /** 宿主用：队伍名或首领名是不是 A 边 */
    public static boolean matches(String team, String leader) {
        String s = side;
        return s != null && (team != null && s.equals(team.toLowerCase(Locale.ROOT)) || leader != null && s.equals(leader.toLowerCase(Locale.ROOT)));
    }

    /** 这名兵（它的自身视图）此刻打开了 flag 没有 */
    public static boolean on(Snapshot.SelfView self, String flag) {
        return self.abSide && flags.contains(flag);
    }
}
