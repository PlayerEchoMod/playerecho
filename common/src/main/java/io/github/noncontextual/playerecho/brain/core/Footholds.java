package io.github.noncontextual.playerecho.brain.core;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * 记得的落脚点（design/end_campaign.md §2.3，§0.6）：每兵一份，最近站过 / 看见过的可站格（脚会站的格），按 CELL × CELL 的水平粗格去重、
 * 带维度与 tick。站过的留最近 CAP 个，看见过的另留最近 SEEN_CAP 个（大片地面一次扫描就能看见上百个粗格，不能把站过的挤掉）。
 * 虚空自救与鞘翅回程在 24 格扫描找不到落点时用它；用的时候宿主再核这一格还在不在、往里挑内侧格。
 */
public final class Footholds {
    /** 记得的落脚点保留多久（tick，AI 助手代定：一局末地 15 分钟内平台与桥不会自己消失，被拆掉的用时核掉）；DescendProbe 与鞘翅网共用（AG1128 R4） */
    public static final long AGE = 18_000;
    /** 粗格边长（格）与保留条数（AI 助手代定：5 × 5 平台约 4 个粗格，一条 60 格的桥约 15 个） */
    public static final int CELL = 4, CAP = 48, SEEN_CAP = 16;

    /** stood = 自己站过（看见过的为 false） */
    public record Spot(String dim, int x, int y, int z, long tick, boolean stood, DiveCut.Support support) {
    }

    private final LinkedHashMap<String, Spot> stood = new LinkedHashMap<>(), seen = new LinkedHashMap<>();

    private static String key(String dim, int x, int y, int z) {
        return dim + '|' + Math.floorDiv(x, CELL) + '|' + y + '|' + Math.floorDiv(z, CELL);
    }

    /** 站过的粗格再被看见不另记 */
    public void record(String dim, int x, int y, int z, long tick, boolean stoodOn) {
        record(dim, x, y, z, tick, stoodOn, DiveCut.Support.UNKNOWN);
    }

    public void record(String dim, int x, int y, int z, long tick, boolean stoodOn, DiveCut.Support support) {
        String k = key(dim, x, y, z);
        if (!stoodOn && stood.containsKey(k)) return;
        LinkedHashMap<String, Spot> m = stoodOn ? stood : seen;
        if (stoodOn) seen.remove(k);
        m.remove(k);
        DiveCut.Support observed = support.in(dim);
        if (!observed.touches(new Vec3(x + .5, y, z + .5), y)) observed = DiveCut.Support.UNKNOWN;
        m.put(k, new Spot(dim, x, y, z, tick, stoodOn, observed));
        int cap = stoodOn ? CAP : SEEN_CAP;
        Iterator<String> it = m.keySet().iterator();
        while (m.size() > cap && it.hasNext()) {
            it.next();
            it.remove();
        }
    }

    /** 这一维度里 maxAge tick 内记下的（站过的与看见过的），新的在前 */
    public List<Spot> recent(String dim, long now, long maxAge) {
        List<Spot> out = new ArrayList<>();
        for (Spot s : stood.values()) if (s.dim.equals(dim) && now - s.tick <= maxAge) out.add(s);
        for (Spot s : seen.values()) if (s.dim.equals(dim) && now - s.tick <= maxAge) out.add(s);
        out.sort((a, b) -> Long.compare(b.tick, a.tick));
        return out;
    }

    /** 核过已经不在的格（方块被拆）删掉 */
    public void forget(Spot s) {
        String k = key(s.dim, s.x, s.y, s.z);
        (s.stood ? stood : seen).remove(k);
    }

    public int size() {
        return stood.size() + seen.size();
    }
}
