package io.github.noncontextual.playerecho.brain.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 换需要时旧需要的去向（brain_model §5 打断表 = 数据，N3 §2.3）：need_transitions.json 每行（from, to, 可选 cause / when / reason, fate），
 * 按表序第一条匹配的为准，都不匹配取 default（挂起）。applies ≠ need 的行是 §5 里不属于"换需要"的那些（同一需要换参数、技能层、原子锁），
 * 只登记出处，执行器不看
 */
public final class NeedTransitions {
    /**
     * suspend = 现有门控挂起（技能留进度，回来续做）；abandon = 硬结束旧需要的做法（forceEnd，进度与 checkpoint 一并清）；replace = 同 abandon，由新内容接手；
     * deny = 这次切换不许发生：需要层在 when 成立时不让 to 参选（急迫度按前提不成立算，fix-designs B3），去向查询跳过这种行
     */
    public enum Fate {
        SUSPEND, ABANDON, REPLACE, DENY;

        static Fate of(String key) {
            for (Fate f : values()) if (f.name().toLowerCase(Locale.ROOT).equals(key)) return f;
            throw new IllegalArgumentException("need_transitions.json: unknown fate " + key);
        }
    }

    /**
     * from / to / cause = null 为任意；when = 情境标签位集（任一成立；0 = 不看）；reason = 这次切换要不要开一段归队、原因是什么
     * （v3_contracts §7：outOfScope / targetLost / leaderLeftWorld，null = 不开；出界另置只自卫承诺，见 ReturnCommitment）
     */
    public record Row(int index, String ref, Need from, Need to, NeedLayer.Cause cause, long when, Fate fate, String applies, String why,
                      ReturnCommitment.Reason reason) {
        boolean matches(Need f, Need t, NeedLayer.Cause c, long tags) {
            return "need".equals(applies) && (from == null || from == f) && (to == null || to == t) && (cause == null || cause == c) && (when == 0 || (tags & when) != 0);
        }
    }

    private static volatile NeedTransitions resource;

    private final List<Row> rows;
    private final Fate fallback;

    private NeedTransitions(List<Row> rows, Fate fallback) {
        this.rows = Collections.unmodifiableList(rows);
        this.fallback = fallback;
    }

    /** classpath 上的 /fakesoldiers/need_transitions.json，首次用到时读一次 */
    public static NeedTransitions get() {
        NeedTransitions t = resource;
        if (t != null) return t;
        synchronized (NeedTransitions.class) {
            if (resource != null) return resource;
            try (InputStream in = NeedTransitions.class.getResourceAsStream("/fakesoldiers/need_transitions.json")) {
                if (in == null) throw new IllegalStateException("need_transitions.json missing");
                return resource = parse(JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject());
            } catch (java.io.IOException e) {
                throw new IllegalStateException("need_transitions.json unreadable", e);
            }
        }
    }

    public static NeedTransitions parse(JsonObject o) {
        Fate fallback = o.has("default") ? Fate.of(o.get("default").getAsString()) : Fate.SUSPEND;
        List<Row> rows = new ArrayList<>();
        if (o.has("rows")) for (JsonElement e : o.getAsJsonArray("rows")) {
            JsonObject r = e.getAsJsonObject();
            Need from = need(r, "from"), to = need(r, "to");
            String applies = r.has("applies") ? r.get("applies").getAsString() : "need";
            if ("need".equals(applies) && from != null && from == to) throw new IllegalArgumentException("need_transitions.json: row " + rows.size() + " " + from + " -> " + to + " is not a need switch (mark applies)");
            if ("deny".equals(r.get("fate").getAsString()) && (to == null || r.has("cause") || r.has("reason")))
                throw new IllegalArgumentException("need_transitions.json: deny row " + rows.size() + " needs a concrete to and takes no cause / reason");
            long when = 0;
            if (r.has("when")) {
                int i = SituationTags.index(r.get("when").getAsString());
                if (i < 0) throw new IllegalArgumentException("need_transitions.json: unknown situation tag " + r.get("when").getAsString());
                when = 1L << i;
            }
            rows.add(new Row(rows.size(), r.has("ref") ? r.get("ref").getAsString() : "-", from, to,
                    r.has("cause") ? NeedLayer.Cause.of(r.get("cause").getAsString()) : null, when,
                    Fate.of(r.get("fate").getAsString()), applies, r.has("why") ? r.get("why").getAsString() : "",
                    r.has("reason") ? ReturnCommitment.Reason.of(r.get("reason").getAsString()) : null));
        }
        return new NeedTransitions(rows, fallback);
    }

    private static Need need(JsonObject r, String key) {
        if (!r.has(key)) throw new IllegalArgumentException("need_transitions.json: row without " + key);
        String v = r.get(key).getAsString();
        return "*".equals(v) ? null : Need.of(v);
    }

    /** 换需要（from → to，原因 cause，本 tick 情境标签 tags）匹配到的行；没有为 null（取缺省）。不许切换的行（deny）不算 */
    public Row row(Need from, Need to, NeedLayer.Cause cause, long tags) {
        for (Row r : rows) if (r.fate() != Fate.DENY && r.matches(from, to, cause, tags)) return r;
        return null;
    }

    /** 当前需要 from 时，本 tick 情境标签 tags 下不许切到 to（有 deny 行匹配；deny 行不看 cause） */
    public boolean denies(Need from, Need to, long tags) {
        for (Row r : rows) if (r.fate() == Fate.DENY && "need".equals(r.applies()) && (r.from() == null || r.from() == from) && (r.to() == null || r.to() == to)
                && (r.when() == 0 || (tags & r.when()) != 0)) return true;
        return false;
    }

    /** 换需要匹配到的行记的归队原因（v3_contracts §7）；不开归队为 null */
    public ReturnCommitment.Reason reason(Need from, Need to, NeedLayer.Cause cause, long tags) {
        Row r = row(from, to, cause, tags);
        return r == null ? null : r.reason();
    }

    public Fate fate(Need from, Need to, NeedLayer.Cause cause, long tags) {
        Row r = row(from, to, cause, tags);
        return r == null ? fallback : r.fate();
    }

    public List<Row> rows() {
        return rows;
    }

    public Fate fallback() {
        return fallback;
    }
}
