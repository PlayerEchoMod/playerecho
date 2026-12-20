package io.github.noncontextual.playerecho.brain.data;

import io.github.noncontextual.playerecho.brain.core.Dist;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/** 一份 skills/&lt;id&gt;.json（docs/SKILLS.md §10.2），已通过加载校验 */
public final class SkillDef {
    public final String id;
    public final int maxTier;
    public final JsonObject json;
    /** 选招依赖的基本功。空表表示按组合动作或同名基本功取档。 */
    public final List<String> keyAtoms;
    /** 档位键（"0".."maxTier"）→ 参数；值为 null = 该档不会 */
    private final Map<String, ProfParams> tiers;
    /** 不分档的共用段（"shared"）：每一档缺的键都回落到这里；没写 = 空 */
    private final ProfParams shared;

    SkillDef(String id, int maxTier, JsonObject json, List<String> keyAtoms, Map<String, ProfParams> tiers, ProfParams shared) {
        this.id = id;
        this.maxTier = maxTier;
        this.json = json;
        this.keyAtoms = List.copyOf(keyAtoms);
        this.tiers = Collections.unmodifiableMap(tiers);
        this.shared = shared != null ? shared : new Params(-2, new JsonObject());
    }

    /** "inherit": "&lt;技能&gt;"：本表同一档缺的键从那张表的同一档读（同一事实只写一处，descend.json 读 mace.json 的共用时机键） */
    SkillDef inherit(SkillDef from) {
        Map<String, ProfParams> out = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, ProfParams> e : tiers.entrySet()) {
            ProfParams own = e.getValue(), base = from.tiers.get(e.getKey());
            out.put(e.getKey(), own instanceof Params p && base != null ? new Params(p.tier(), p.o(), base) : own);
        }
        return new SkillDef(id, maxTier, json, keyAtoms, out, shared);
    }

    /** 该档参数；不会或没有这一档返回 null */
    public ProfParams tier(String key) {
        return tiers.get(key);
    }

    /** 不分档的共用参数（寻路、弩射程、进食阈值等与熟练度无关的常数） */
    public ProfParams shared() {
        return shared;
    }

    /** tiers 的一格；数值键可以写数字或分布 */
    record Params(int tier, JsonObject o, ProfParams base) implements ProfParams {
        Params(int tier, JsonObject o) {
            this(tier, o, null);
        }

        /** Gson 读进来的数每次取都重新解析文字；技能参数每 tick 都读，读入时换成解析好的数 */
        static JsonObject parsed(JsonObject o) {
            for (var e : o.entrySet()) e.setValue(parsed(e.getValue()));
            return o;
        }

        private static JsonElement parsed(JsonElement e) {
            if (e instanceof JsonObject o) return parsed(o);
            if (e instanceof com.google.gson.JsonArray a) {
                for (int i = 0; i < a.size(); i++) a.set(i, parsed(a.get(i)));
                return a;
            }
            if (!(e instanceof com.google.gson.JsonPrimitive p) || !p.isNumber()) return e;
            String s = p.getAsString();
            return new com.google.gson.JsonPrimitive(s.matches("-?\\d{1,18}") ? (Number) Long.valueOf(s) : (Number) Double.valueOf(s));
        }

        @Override
        public String method() {
            return o.has("method") ? o.get("method").getAsString() : base != null ? base.method() : null;
        }

        @Override
        public Dist dist(String key) {
            if (!o.has(key)) {
                if (base != null) return base.dist(key);
                throw new IllegalArgumentException("no param '" + key + "'");
            }
            return DistJson.parse(o.get(key));
        }

        @Override
        public double num(String key, double fallback) {
            JsonElement e = o.get(key);
            if (e == null) return base != null ? base.num(key, fallback) : fallback;
            if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber()) return e.getAsDouble();
            if (DistJson.isDist(e) && DistJson.parse(e) instanceof Dist.Fixed f) return f.v();
            return fallback;
        }
    }
}
