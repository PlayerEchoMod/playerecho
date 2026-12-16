package io.github.noncontextual.playerecho.dev;

import io.github.noncontextual.playerecho.kits.McTiers;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.platform.Platform;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * PvP 评测台的数据（docs/TODO.md「PvP 评测台」）：一局每名参战者一份 Side、一局一份 Round；每局一行 [bench]、每组一行汇总，
 * 整组写 run/bench/&lt;label&gt;.json 给版本对照。口径：
 * <ul>
 * <li>伤害 = 血量 + 伤害吸收的实际减少（护甲、附魔、盾之后）；致命那一下按挨打前的血量 + 吸收记（含被图腾救回）；
 * 对方造成的记 dealt，摔落 / 着火 / 岩浆 / 自己的珍珠记 takenOther</li>
 * <li>命中 = 近战（玩家攻击 / 重锤砸击，直接来源是本人）真掉血的次数；打在盾上的记 onShield、不算命中；挥 = 兵的左键执行次数
 * （BotInput 回报；真人看不到，记 −1）</li>
 * <li>暴击按原版条件近似（同 CritAudit / HumanStats）：上一 tick 末蓄力 &gt; 0.9、在下落、不在地面 / 梯子 / 水里、无失明、不骑乘、不疾跑</li>
 * <li>连击 = 本方连续命中、中间没被对方打中（打在盾上不算被打中）；逃跑 = 兵的需要进入 AVOID 的次数，回血 = 进入 HEAL 的次数</li>
 * <li>道具 = 背包 41 格 + 鼠标上这些物品的数量减少（珍珠 / 金苹果 / 药水 / 图腾…），tick 从开打算</li>
 * </ul>
 */
public final class BenchStats {
    private BenchStats() {}

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    /** 一次道具用量：物品键、开打后第几 tick、用了几个 */
    public static final class Use {
        public final String item;
        public final int tick, n;

        Use(String item, int tick, int n) {
            this.item = item;
            this.tick = tick;
            this.n = n;
        }
    }

    /** 一局里一名参战者 */
    public static final class Side {
        public String role, name;
        public int tier;
        public boolean bot;
        public double dealt, meleeDealt, rangedDealt, taken, takenOther, endHp;
        public int swings, landed, onShield, crits, comboMax, blocks, escapes, heals, diedAt = -1;
        /** 走下一 tick 血量差结算的挨打次数（AFTER_DAMAGE 没来：VexBot 的伤害管线；docs/design/melee_trace.md §3.2） */
        public int settled;
        /** 只按 AFTER_DAMAGE 记的旧口径（同一局两种口径核对用，不写 JSON） */
        public transient int legacyLanded;
        public transient double legacyTaken;
        public boolean died;
        public final List<Use> uses = new ArrayList<>();
        final List<Integer> escapeTicks = new ArrayList<>();
        transient int combo;

        public Side(String role, String name, int tier, boolean bot) {
            this.role = role;
            this.name = name;
            this.tier = tier;
            this.bot = bot;
            this.swings = bot ? 0 : -1;
        }

        /** 物品键以 prefix 开头的用量合计（"splash:" = 全部喷溅药水） */
        public int used(String prefix) {
            int n = 0;
            for (Use u : uses) if (u.item.startsWith(prefix)) n += u.n;
            return n;
        }

        /** 物品键以 prefix 开头的每次用的 tick */
        public List<Integer> ticks(String prefix) {
            List<Integer> out = new ArrayList<>();
            for (Use u : uses) if (u.item.startsWith(prefix)) out.add(u.tick);
            return out;
        }

        String usesText() {
            Map<String, StringBuilder> by = new LinkedHashMap<>();
            for (Use u : uses) {
                StringBuilder sb = by.computeIfAbsent(u.item, k -> new StringBuilder());
                if (!sb.isEmpty()) sb.append(',');
                sb.append(u.tick);
                if (u.n > 1) sb.append('x').append(u.n);
            }
            if (by.isEmpty()) return "-";
            StringBuilder out = new StringBuilder();
            for (var e : by.entrySet()) out.append(out.isEmpty() ? "" : " ").append(e.getKey()).append('@').append(e.getValue());
            return out.toString();
        }
    }

    /** 一局：end = death / timeout / stall / left；winner = 赢家的 role（平局、没分出胜负为 null） */
    public static final class Round {
        public String kit, variant, end, winner;
        public int round, rounds, ticks, firstDamage = -1, maxGap;
        public long seed;
        public Side a, b;
    }

    // ---------------- 道具 ----------------

    /** 记用量的物品键；不记的返回 null */
    static String itemKey(ItemStack s) {
        if (s.isEmpty()) return null;
        if (s.is(Items.ENDER_PEARL)) return "pearl";
        if (s.is(Items.GOLDEN_APPLE)) return "gapple";
        if (s.is(Items.ENCHANTED_GOLDEN_APPLE)) return "egapple";
        if (s.is(Items.TOTEM_OF_UNDYING)) return "totem";
        if (s.is(Items.SPLASH_POTION)) return "splash:" + potion(s);
        if (s.is(Items.LINGERING_POTION)) return "lingering:" + potion(s);
        if (s.is(Items.POTION)) return "drink:" + potion(s);
        if (s.is(Items.EXPERIENCE_BOTTLE)) return "xp";
        if (s.is(Items.WIND_CHARGE)) return "wind";
        if (s.is(Items.FIREWORK_ROCKET)) return "rocket";
        if (s.is(Items.COBWEB)) return "cobweb";
        if (s.is(Items.WATER_BUCKET)) return "water";
        if (s.is(Items.LAVA_BUCKET)) return "lava";
        if (s.is(Items.ARROW) || s.is(Items.SPECTRAL_ARROW) || s.is(Items.TIPPED_ARROW)) return "arrow";
        if (s.get(DataComponents.FOOD) != null) return "food";
        return null;
    }

    private static String potion(ItemStack s) {
        PotionContents pc = s.get(DataComponents.POTION_CONTENTS);
        String id = pc == null ? "?" : pc.potion().map(e -> e.getRegisteredName()).orElse("?");
        return id.startsWith("minecraft:") ? id.substring("minecraft:".length()) : id;
    }

    /** 背包 41 格 + 鼠标上（背包事务进行中，物品可能正在鼠标上）按物品键的数量 */
    public static Map<String, Integer> inventory(ServerPlayer p) {
        Map<String, Integer> out = new HashMap<>();
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) add(out, inv.getItem(i));
        add(out, p.containerMenu.getCarried());
        return out;
    }

    private static void add(Map<String, Integer> out, ItemStack s) {
        String k = itemKey(s);
        if (k != null) out.merge(k, s.getCount(), Integer::sum);
    }

    private static final Map<String, String> ITEM_ZH = Map.ofEntries(Map.entry("pearl", "珍珠"), Map.entry("gapple", "金苹果"),
            Map.entry("egapple", "附魔金苹果"), Map.entry("totem", "图腾"), Map.entry("xp", "经验瓶"), Map.entry("wind", "风弹"),
            Map.entry("rocket", "烟花"), Map.entry("cobweb", "蜘蛛网"), Map.entry("water", "水桶"), Map.entry("lava", "岩浆桶"),
            Map.entry("arrow", "箭"), Map.entry("food", "食物"));
    private static final Map<String, String> POTION_ZH = Map.of("strong_healing", "治疗 II", "healing", "治疗", "strong_strength", "力量 II",
            "strength", "力量", "strong_swiftness", "迅捷 II", "swiftness", "迅捷", "long_fire_resistance", "抗火", "fire_resistance", "抗火",
            "long_regeneration", "再生", "regeneration", "再生");

    // ---------------- 一行 ----------------

    public static String line(Round r) {
        return String.format(Locale.ROOT, "[bench] %s %s r%d/%d seed=%d end=%s win=%s ticks=%d firstHit=%d maxGap=%d | %s | %s",
                McTiers.shortName(r.kit), r.variant, r.round, r.rounds, r.seed, r.end, r.winner == null ? "-" : r.winner, r.ticks,
                r.firstDamage, r.maxGap, side(r.a), side(r.b));
    }

    public static String side(Side s) {
        return String.format(Locale.ROOT, "%s %s%s dealt=%.1f(melee %.1f ranged %.1f) taken=%.1f(env %.1f) hit=%d/%s shield=%d crit=%d combo=%d"
                        + " block=%d esc=%d heal=%d hp=%.1f%s uses=%s",
                s.role, s.name, s.bot ? " t" + s.tier : "", s.dealt, s.meleeDealt, s.rangedDealt, s.taken, s.takenOther, s.landed,
                s.swings < 0 ? "?" : String.valueOf(s.swings), s.onShield, s.crits, s.comboMax, s.blocks, s.escapes, s.heals, s.endHp,
                s.died ? " died@" + s.diedAt : "", s.usesText());
    }

    // ---------------- 汇总 ----------------

    /** 一组里同一 role 的合计 */
    private static final class Sum {
        public double dealt, taken;
        public int n, swings, landed, onShield, crits, comboMax, blocks, escapes, heals, pearls, gapples, potions, totems, xp, wind;

        public void add(Side s) {
            n++;
            dealt += s.dealt;
            taken += s.taken;
            if (s.swings > 0) swings += s.swings;
            landed += s.landed;
            onShield += s.onShield;
            crits += s.crits;
            comboMax = Math.max(comboMax, s.comboMax);
            blocks += s.blocks;
            escapes += s.escapes;
            heals += s.heals;
            pearls += s.used("pearl");
            gapples += s.used("gapple") + s.used("egapple");
            potions += s.used("splash:") + s.used("drink:") + s.used("lingering:");
            totems += s.used("totem");
            xp += s.used("xp");
            wind += s.used("wind");
        }

        public String text(String role) {
            double per = Math.max(1, n);
            return String.format(Locale.ROOT, "%s dealt/r=%.1f taken/r=%.1f hit=%d/%d(%.2f) shield=%d crit=%d(%.2f of hits) comboMax=%d block=%d"
                            + " pearl=%d gapple=%d pot=%d totem=%d xp=%d wind=%d esc=%d heal=%d",
                    role, dealt / per, taken / per, landed, swings, swings == 0 ? 0 : (double) landed / swings, onShield, crits,
                    landed == 0 ? 0 : (double) crits / landed, comboMax, blocks, pearls, gapples, potions, totems, xp, wind, escapes, heals);
        }

        public JsonObject json() {
            JsonObject o = new JsonObject();
            o.addProperty("rounds", n);
            o.addProperty("dealtPerRound", dealt / Math.max(1, n));
            o.addProperty("takenPerRound", taken / Math.max(1, n));
            o.addProperty("swings", swings);
            o.addProperty("landed", landed);
            o.addProperty("hitRate", swings == 0 ? 0 : (double) landed / swings);
            o.addProperty("onShield", onShield);
            o.addProperty("crits", crits);
            o.addProperty("comboMax", comboMax);
            o.addProperty("blocks", blocks);
            o.addProperty("pearls", pearls);
            o.addProperty("gapples", gapples);
            o.addProperty("potions", potions);
            o.addProperty("totems", totems);
            o.addProperty("xp", xp);
            o.addProperty("windCharges", wind);
            o.addProperty("escapes", escapes);
            o.addProperty("heals", heals);
            return o;
        }
    }

    private static int count(List<Round> rs, String end) {
        int n = 0;
        for (Round r : rs) if (end.equals(r.end)) n++;
        return n;
    }

    public static int wins(List<Round> rs, String role) {
        int n = 0;
        for (Round r : rs) if (role.equals(r.winner)) n++;
        return n;
    }

    /** 分出胜负的局的击杀用时中位（tick；没有为 −1） */
    private static int ttkMedian(List<Round> rs) {
        List<Integer> t = new ArrayList<>();
        for (Round r : rs) if (r.winner != null) t.add(r.ticks);
        if (t.isEmpty()) return -1;
        t.sort(null);
        return t.get(t.size() / 2);
    }

    public static String aggregate(String kit, String variant, List<Round> rs) {
        Sum a = new Sum(), b = new Sum();
        for (Round r : rs) {
            a.add(r.a);
            b.add(r.b);
        }
        return String.format(Locale.ROOT, "[bench] %s %s aggregate rounds=%d winA=%d winB=%d draw=%d timeout=%d stall=%d left=%d ttkMedian=%d | %s | %s",
                McTiers.shortName(kit), variant, rs.size(), wins(rs, "A"), wins(rs, "B"),
                count(rs, "death") - wins(rs, "A") - wins(rs, "B"), count(rs, "timeout"), count(rs, "stall"), count(rs, "left"), ttkMedian(rs),
                a.text("A"), b.text("B"));
    }

    static JsonObject aggregateJson(List<Round> rs) {
        Sum a = new Sum(), b = new Sum();
        for (Round r : rs) {
            a.add(r.a);
            b.add(r.b);
        }
        JsonObject o = new JsonObject();
        o.addProperty("rounds", rs.size());
        o.addProperty("winA", wins(rs, "A"));
        o.addProperty("winB", wins(rs, "B"));
        o.addProperty("timeout", count(rs, "timeout"));
        o.addProperty("stall", count(rs, "stall"));
        o.addProperty("left", count(rs, "left"));
        o.addProperty("ttkMedian", ttkMedian(rs));
        o.add("A", a.json());
        o.add("B", b.json());
        return o;
    }

    // ---------------- 陪练简报 ----------------

    private static String sec(int ticks) {
        return String.format(Locale.ROOT, "%.1fs", ticks / 20.0);
    }

    /** 某类道具：「扔珍珠 2 次（12.3s、30.1s）」；没用过返回 null */
    private static String usesZh(Side s, String verb, String prefix) {
        List<Integer> t = s.ticks(prefix);
        if (t.isEmpty()) return null;
        StringBuilder sb = new StringBuilder(verb).append(' ').append(s.used(prefix)).append(" 次（");
        for (int i = 0; i < t.size() && i < 6; i++) sb.append(i == 0 ? "" : "、").append(sec(t.get(i)));
        if (t.size() > 6) sb.append("…");
        return sb.append('）').toString();
    }

    /** 陪练结束时给玩家看的几行；r.a = 玩家、r.b = bot */
    static List<String> sparSummary(Round r, String kitId, int tier) {
        Side me = r.a, it = r.b;
        List<String> out = new ArrayList<>();
        String head = switch (r.end) {
            case "death" -> r.winner == null ? "同归于尽" : r.winner.equals(me.role) ? "你赢了" : "它赢了";
            case "timeout" -> "超时，没分出胜负";
            default -> "中止";
        };
        out.add(String.format(Locale.ROOT, "[陪练] MCTiers · %s 档 %d：%s（用时 %s）", McTiers.label(kitId), tier, head, sec(r.ticks)));
        out.add(String.format(Locale.ROOT, "你造成 %.1f 伤害 / 它造成 %.1f；你命中 %d 次、暴击 %d 次、最长连击 %d、盾挡 %d 次",
                me.dealt, it.dealt, me.landed, me.crits, me.comboMax, me.blocks));
        out.add(String.format(Locale.ROOT, "它：挥 %d 次命中 %d 次（%d%%）、打在盾上 %d 次、暴击 %d 次、最长连击 %d、盾挡 %d 次、开始逃跑 %d 次、回血 %d 次",
                it.swings, it.landed, it.swings <= 0 ? 0 : Math.round(100.0 * it.landed / it.swings), it.onShield, it.crits, it.comboMax, it.blocks,
                it.escapes, it.heals));
        List<String> parts = new ArrayList<>();
        for (String[] k : new String[][]{{"扔珍珠", "pearl"}, {"吃金苹果", "gapple"}, {"吃附魔金苹果", "egapple"}, {"扔药水", "splash:"},
                {"喝药水", "drink:"}, {"扔经验瓶", "xp"}, {"扔风弹", "wind"}, {"放蜘蛛网", "cobweb"}, {"倒水", "water"}, {"倒岩浆", "lava"},
                {"射箭", "arrow"}, {"吃东西", "food"}, {"用掉图腾", "totem"}}) {
            String s = usesZh(it, k[0], k[1]);
            if (s != null) parts.add(s);
        }
        out.add(parts.isEmpty() ? "它没用道具" : "它" + String.join("、", parts));
        return out;
    }

    // ---------------- 写文件 ----------------

    private static String prop(String key, String env) {
        String v = SwitchRegistry.property(key);
        if (v == null || v.isBlank()) v = System.getenv(env);
        return v == null || v.isBlank() ? null : v.trim();
    }

    /** 整数设置：系统属性优先，其次环境变量（runGameTest 不转发命令行的 -D，环境变量会传到游戏进程），都没有用 def */
    public static int intSetting(String key, String env, int def) {
        String v = prop(key, env);
        if (v == null) return def;
        try {
            return Integer.parseInt(v);
        } catch (NumberFormatException e) {
            ModLog.LOG.warn("[bench] {}={} 不是整数，用默认 {}", key, v, def);
            return def;
        }
    }

    /**
     * 输出目录：-Dplayerecho.benchDir / PLAYERECHO_BENCH_DIR；否则游戏目录下 bench（开发服 = run/bench）。GameTest 的游戏目录
     * build/run/gameTest 每次清空，改写到项目根的 run/bench，版本之间才能对照
     */
    public static Path dir() {
        String d = prop("playerecho.benchDir", "PLAYERECHO_BENCH_DIR");
        if (d != null) return Path.of(d);
        Path game = Platform.I.gameDir().toAbsolutePath().normalize();
        if (game.endsWith(Path.of("build", "run", "gameTest")) && game.getNameCount() > 3)
            return game.getParent().getParent().getParent().resolve("run").resolve("bench");
        return game.resolve("bench");
    }

    /** 文件名前缀：-Dplayerecho.benchLabel / PLAYERECHO_BENCH_LABEL，默认 mod 版本号 */
    public static String labelPrefix() {
        String l = prop("playerecho.benchLabel", "PLAYERECHO_BENCH_LABEL");
        if (l == null) l = Platform.I.modVersion();
        return safe(l);
    }

    public static String safe(String s) {
        return s.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    public static String stamp() {
        return LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
    }

    /** 写 &lt;dir&gt;/&lt;label&gt;.json：meta 的字段 + rounds + aggregate（+ extra 的字段）；失败记日志返回 null */
    public static Path write(String label, JsonObject meta, List<Round> rounds, JsonObject extra) {
        JsonObject o = meta.deepCopy();
        o.addProperty("label", label);
        o.addProperty("version", Platform.I.modVersion());
        o.addProperty("written", LocalDateTime.now().toString());
        o.add("rounds", GSON.toJsonTree(rounds));
        o.add("aggregate", aggregateJson(rounds));
        if (extra != null) for (var e : extra.entrySet()) o.add(e.getKey(), e.getValue());
        Path f = dir().resolve(safe(label) + ".json");
        try {
            Files.createDirectories(f.getParent());
            Files.writeString(f, GSON.toJson(o));
            return f;
        } catch (IOException | RuntimeException e) {
            ModLog.LOG.warn("[bench] 写 {} 失败：{}", f, e.toString());
            return null;
        }
    }
}
