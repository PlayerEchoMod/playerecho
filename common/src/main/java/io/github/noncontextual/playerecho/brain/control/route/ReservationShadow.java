package io.github.noncontextual.playerecho.brain.control.route;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * M7 等待项的影子量法（movement_fit_o11 §2.7 修订：expectedWait 计入候选 T）：每次影子决策另算一份「T + 等待」的选择，两份各自登记进
 * 一张影子预约表（不是行为用的那一张），后来者按自己那一份的表算等待。只记日志与计数，不改任何行为。
 * 两次选择与候选占用的资源由宿主算好传进来（TravelIntent.shadowRecord / resourceOf，R1126 A5），这里不反调选路。
 */
public final class ReservationShadow {
    /** 影子登记保留多久（tick）：影子决策每兵每 20 tick 一次，留两轮 */
    static final int TTL = 40;

    private ReservationShadow() {}

    /** 一种算法（不计等待 / 计等待）的计数 */
    public static final class Stats {
        public final Reservations table = new Reservations();
        public final EnumMap<MeansKind, Integer> chosen = new EnumMap<>(MeansKind.class);
        public final Map<String, Integer> chosenVia = new LinkedHashMap<>();
        public int decisions, switches, conflicts, landingDecisions;
        final Map<UUID, String> last = new LinkedHashMap<>();
        final Map<UUID, long[]> span = new LinkedHashMap<>();

        void reset() {
            table.clearAll();
            chosen.clear();
            chosenVia.clear();
            decisions = switches = conflicts = landingDecisions = 0;
            last.clear();
            span.clear();
        }

        /** 每兵每 100 tick 的换手段次数：换的次数 / 各兵首末两次决策之间的 tick 合计 × 100 */
        public double switchesPer100() {
            long ticks = 0;
            for (long[] s : span.values()) ticks += s[1] - s[0];
            return ticks == 0 ? 0 : switches * 100.0 / ticks;
        }

        /** 首选手段的集中度：最多的那种占决策的份额 */
        public double topShare() {
            int m = 0;
            for (int v : chosen.values()) m = Math.max(m, v);
            return decisions == 0 ? 0 : m / (double) decisions;
        }

        /** 首选（手段 + 落点 / 对岸格）的集中度 */
        public double topViaShare() {
            int m = 0;
            for (int v : chosenVia.values()) m = Math.max(m, v);
            return decisions == 0 ? 0 : m / (double) decisions;
        }

        public String summary() {
            return String.format(Locale.ROOT, "n=%d top=%.2f topVia=%.2f switches/100t=%.2f landingConflicts=%d/%d kinds=%s", decisions, topShare(), topViaShare(),
                    switchesPer100(), conflicts, landingDecisions, chosen);
        }
    }

    public static final Stats PLAIN = new Stats(), WAITED = new Stats();

    public static void reset() {
        PLAIN.reset();
        WAITED.reset();
    }

    /**
     * 一次影子决策的计数：plain = 不计等待的选择，waited = 在 WAITED 的表上计等待另选的那次（宿主选好）；kind 为 null = 没选出，res = 那个选择占用的资源（没有为 null）
     */
    public static void record(UUID who, long now, MeansKind plain, Reservations.Resource plainRes, MeansKind waited, Reservations.Resource waitedRes) {
        count(PLAIN, who, now, plain, plainRes);
        count(WAITED, who, now, waited, waitedRes);
    }

    static void count(Stats s, UUID who, long now, MeansKind kind, Reservations.Resource r) {
        s.decisions++;
        long[] sp = s.span.computeIfAbsent(who, x -> new long[]{now, now});
        sp[1] = now;
        String key = kind == null ? "-" : kind.name();
        if (kind != null) s.chosen.merge(kind, 1, Integer::sum);
        String prev = s.last.put(who, key);
        if (prev != null && !prev.equals(key)) s.switches++;
        s.chosenVia.merge(key + (r == null ? "" : "@" + Reservations.unpackX(r.cell()) + "," + Reservations.unpackY(r.cell()) + "," + Reservations.unpackZ(r.cell())), 1, Integer::sum);
        if (r == null) {
            s.table.release(who, Reservations.Kind.LANDING);
            s.table.release(who, Reservations.Kind.BRIDGE_HEAD);
            return;
        }
        s.table.release(who, r.kind() == Reservations.Kind.LANDING ? Reservations.Kind.BRIDGE_HEAD : Reservations.Kind.LANDING);
        if (r.kind() == Reservations.Kind.LANDING) {
            s.landingDecisions++;
            Reservations.Hold h = s.table.holder(r, now);
            if (h != null && !h.owner.equals(who)) s.conflicts++;
        }
        s.table.reserve(r, who, now, TTL);
    }
}
