package io.github.noncontextual.playerecho.army;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.Choice;
import io.github.noncontextual.playerecho.brain.data.DistJson;
import io.github.noncontextual.playerecho.kits.PlayerNames;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** 昵称规则表（design/player_layer_1213.md §2b，数据 fakesoldiers/name_rules.json） */
public final class NameRules {
    private NameRules() {}

    public static final String DEFAULT = "alnum";
    /** 规则的 source（key_map_1217.md §7）：canon = 原剧里的名字，made = 本模组自制（含生成器）；没写 = made */
    public static final String CANON = "canon", MADE = "made";

    public sealed interface Rule {}

    /** underscore = null：不换下划线 */
    public record Chars(String chars, Dist length, Dist underscore) implements Rule {}

    public record Letters() implements Rule {}

    /** names = 按权重抽的名字（categorical） */
    public record Pool(Choice names) implements Rule {}

    public record Smp() implements Rule {}

    private static Map<String, Rule> rules;

    public static synchronized Map<String, Rule> rules() {
        if (rules == null) {
            JsonObject root = io.github.noncontextual.playerecho.kits.KitIds.nameRules();
            try {
                rules = parse(root);
            } catch (RuntimeException e) {
                throw new IllegalStateException("name_rules.json", e);
            }
        }
        return rules;
    }

    /** 内置规则的原始 JSON（source、wraith 等标注）；没有为 null */
    private static JsonObject builtin(String id) {
        return id != null && io.github.noncontextual.playerecho.kits.KitIds.nameRules().get(id) instanceof JsonObject o ? o : null;
    }

    /** 内置规则 JSON 的副本（迁移层取旧 Wraith 池的现行内容）；没有为 null */
    public static JsonObject builtinRule(String id) {
        JsonObject o = builtin(id);
        return o == null ? null : o.deepCopy();
    }

    /** 一条规则 JSON 的 source：canon 或 made（没写、写错都按 made） */
    public static String source(JsonObject rule) {
        return rule != null && rule.get("source") instanceof com.google.gson.JsonPrimitive p && CANON.equals(p.getAsString()) ? CANON : MADE;
    }

    /** 内置规则 id 的 source */
    public static String source(String id) {
        return source(builtin(id));
    }

    /** 用这条内置规则起名的兵种 Bot 是 Wraith（name_rules.json 的 wraithNames: true；UUID 前缀 WRTH、不参加图腾召回） */
    public static boolean wraith(String ref) {
        JsonObject o = ref == null || !ref.startsWith(io.github.noncontextual.playerecho.kits.KitIds.PRESET) ? null : builtin(ref.substring(io.github.noncontextual.playerecho.kits.KitIds.PRESET.length()));
        return o != null && o.get("wraithNames") instanceof com.google.gson.JsonPrimitive w && w.getAsBoolean();
    }

    /** 全部内置名字池里的名字（KitFamilies 的已知名、fetch_skins.py 的名单） */
    public static java.util.Set<String> poolNames() {
        return io.github.noncontextual.playerecho.kits.KitIds.poolNames();
    }

    static Map<String, Rule> parse(JsonObject root) {
        Map<String, Rule> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : root.entrySet()) {
            if (e.getKey().startsWith("_")) continue;
            out.put(e.getKey(), rule(e.getKey(), e.getValue().getAsJsonObject()));
        }
        if (!(out.get(DEFAULT) instanceof Chars)) throw new IllegalArgumentException("name_rules: " + DEFAULT + " must be a chars rule");
        return Map.copyOf(out);
    }

    static Rule rule(String id, JsonObject o) {
        String gen = o.get("gen").getAsString();
        return switch (gen) {
            case "chars" -> {
                String chars = o.get("chars").getAsString();
                if (chars.isEmpty() || !chars.chars().allMatch(c -> PlayerNames.encodable(String.valueOf((char) c)))) throw new IllegalArgumentException("name_rules." + id + ": chars");
                yield new Chars(chars, DistJson.parse(o.get("length")), o.has("underscoreRate") ? DistJson.parse(o.get("underscoreRate")) : null);
            }
            case "letters" -> new Letters();
            case "pool" -> {
                JsonElement n = o.get("names");
                if (!DistJson.isCategorical(n)) throw new IllegalArgumentException("name_rules." + id + ": names must be a categorical");
                Choice names = Choice.parse(n);
                for (String name : names.labels())
                    if (name.isEmpty() || !PlayerNames.encodable(name)) throw new IllegalArgumentException("name_rules." + id + ".names: " + name);
                yield new Pool(names);
            }
            case "smp" -> new Smp();
            default -> throw new IllegalArgumentException("name_rules." + id + ": unknown gen " + gen);
        };
    }

    public static Rule get(String id) {
        Rule r = id == null ? null : rules().get(id);
        return r != null ? r : rules().get(DEFAULT);
    }

    /** fresh 的抽签上限：起不出来就返回 null，不在服务器线程上死循环 */
    static final int MAX_ATTEMPTS = 4096;

    /** 起不出不重名的名字（规则的名字空间被占满）时返回 null */
    static String fresh(Predicate<String> taken, Rule rule, Rng rng) {
        Predicate<String> no = n -> taken.test(n) || SquadPersons.fixedName(n);
        if (rule instanceof Letters) return CommanderLetters.pick(no, rng);
        if (rule instanceof Pool p) {
            String name = poolName(p.names(), no, rng);
            if (name != null) return name;
        }
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            String name = draw(rule, rng, attempt);
            if (!name.isEmpty() && !no.test(name)) return name;
        }
        return null;
    }

    /**
     * 池里不在场的名字中按权重抽一个（不放回：在场的不参与）；池里的名字都在场为 null（调用方改用 smp）。
     * 先按原权重抽、撞上在场的重抽（拒绝抽样，条件分布不变），抽不中再在空闲的里均匀取
     */
    static String poolName(Choice names, Predicate<String> taken, Rng rng) {
        List<String> free = names.labels().stream().distinct().filter(n -> !taken.test(n)).toList();
        if (free.isEmpty()) return null;
        for (int i = 0; i < 4 * names.labels().size(); i++) {
            String n = names.draw(rng);
            if (!taken.test(n)) return n;
        }
        return free.get(rng.nextInt(free.size()));
    }

    /** 规则最多能起多少个不同的名字（饱和到 Long.MAX_VALUE）；数据包按它校验一行的 count */
    public static long capacity(Rule rule) {
        return switch (rule) {
            case Letters l -> CommanderLetters.MAX;
            case Smp s -> Long.MAX_VALUE;
            // 池名用完改用 smp 起名（draw），和 smp 一样不设上限
            case Pool p -> Long.MAX_VALUE;
            case Chars c -> chars(c.chars().chars().distinct().count() + (c.underscore() != null ? 1 : 0), lengths(c.length()));
        };
    }

    /** 字母表 alphabet 个字符、长度 len[0]–len[1] 的串有多少个（饱和） */
    private static long chars(long alphabet, int[] len) {
        long total = 0, cap = Long.MAX_VALUE / Math.max(2, alphabet);
        for (int n = len[0]; n <= len[1]; n++) {
            long k = 1;
            for (int i = 0; i < n; i++) {
                if (k >= cap) return Long.MAX_VALUE;
                k *= alphabet;
            }
            if (total >= Long.MAX_VALUE - k) return Long.MAX_VALUE;
            total += k;
        }
        return total;
    }

    /** 长度分布能抽到的整数区间，截到 [1, MAX_LENGTH]（draw 同样截断）；认不出上下界的分布按全区间 */
    private static int[] lengths(Dist d) {
        double lo, hi;
        switch (d) {
            case Dist.Fixed f -> { lo = f.v(); hi = f.v(); }
            case Dist.Uniform u -> { lo = u.lo(); hi = u.hi(); }
            case Dist.ExGaussian g -> { lo = g.lo(); hi = g.hi(); }
            case Dist.Clamped c -> { lo = c.lo(); hi = c.hi(); }
            case Dist.Quantiles q -> { lo = q.q()[0]; hi = q.q()[q.q().length - 1]; }
            case Dist.Empirical e -> { lo = java.util.Arrays.stream(e.values()).min().orElse(1); hi = java.util.Arrays.stream(e.values()).max().orElse(1); }
            case Dist.BucketPmf b -> { lo = java.util.Arrays.stream(b.lo()).min().orElse(1); hi = java.util.Arrays.stream(b.hi()).max().orElse(1); }
            default -> { lo = 1; hi = PlayerNames.MAX_LENGTH; }
        }
        int a = (int) Math.max(1, Math.min(PlayerNames.MAX_LENGTH, Math.round(lo))), b = (int) Math.max(1, Math.min(PlayerNames.MAX_LENGTH, Math.round(hi)));
        return new int[] {Math.min(a, b), Math.max(a, b)};
    }

    static String draw(Rule rule, Rng rng, int attempt) {
        return switch (rule) {
            case Chars c -> {
                int len = Math.max(1, Math.min(PlayerNames.MAX_LENGTH, (int) Math.round(c.length().sample(rng))));
                StringBuilder sb = new StringBuilder(len);
                for (int i = 0; i < len; i++) {
                    boolean under = c.underscore() != null && c.underscore().sample(rng) >= 0.5;
                    sb.append(under ? '_' : c.chars().charAt(rng.nextInt(c.chars().length())));
                }
                yield sb.toString();
            }
            // 池里的名字 fresh 先按 poolName 不放回取；到这里 = 都在场，改用 smp（不加数字后缀：后缀名不是正版账号）
            case Pool p -> SmpNames.next(rng);
            case Smp s -> SmpNames.next(rng);
            case Letters l -> throw new IllegalStateException("letters is drawn by CommanderLetters");
        };
    }
}
