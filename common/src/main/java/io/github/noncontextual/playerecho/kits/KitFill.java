package io.github.noncontextual.playerecho.kits;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * 内置默认 kit 在底稿之后的追加层（只认格号、物品 id、药水 id，不碰 Minecraft；生产用 {@link KitStacks}，单测 KitFillTest / KitGoldenTest 用字符串物品跑同一份）。
 * 哪套 kit 追加什么、加多少、放主包还是备用盒只在 faction_kits.json 的 fill 段（{@link KitFillRules}，design/kit_unify_1210.md）；这里只有与兵种无关的算法。
 * 顺序（{@link #pipeline}，design/faction_kits.md §8）：饮用药水换喷溅（{@link #splash}）→ 方块封顶 → fill.extras（{@link #extras}）→ fill.cap（{@link #floor}）→
 * fill.roles 角色补给（{@link #roles}）→ 末影箱（已有就不加）→ 搭路方块 → 调用方的固定件 → 增益药补到 3 / 3 / 2 → fill.supply（{@link #supply}）→
 * 增益药把主区填到 FILL 格（{@link #fillPotions}）→ 收尾腾格（{@link #room}）。
 * 所有追加只放空格，不挤掉底稿里的任何一件；放不下就少放并记日志。主区最多占 {@link #MAX_USED} 格（36 − Snapshot.InventoryView.RESERVE）；
 * 要追加而已占满时先去掉一组多余的方块、再一组多余的食物（各留一组；角色 kit 挪进备用盒），装备、药水、图腾、珍珠、武器、工具一件不动；还放不下就不加
 */
public final class KitFill {
    private KitFill() {}

    /** 一格物品的读写口径 */
    public interface Ops<T> {
        T empty();

        boolean isEmpty(T s);

        /** 物品 id（空 = minecraft:air） */
        String item(T s);

        /** 药水 id（任何瓶型；不是药水为 null） */
        String potion(T s);

        /** 同物品同组件（可以合堆） */
        boolean same(T a, T b);

        int count(T s);

        int max(T s);

        T withCount(T s, int n);

        /** 按 {@link #make} 的键造一件（数量 1） */
        T make(String key);

        /** 往潜影盒里装 27 格 */
        T fill(T box, List<T> contents);

        /** 搭路 / 垫脚方块（ItemCaps.block） */
        boolean block(T s);

        /** 食物（ItemCaps.food：金苹果不算） */
        boolean food(T s);

        void log(String fmt, Object... args);
    }

    /** design/item_categories.md §3 */
    public static final int RESERVE = io.github.noncontextual.playerecho.brain.core.Snapshot.InventoryView.RESERVE, MAX_USED = 36 - RESERVE;

    /** 不守 MAX_USED 的内置 kit（faction_kits.md §8）：MCTiers 标准 kit（tier:*）、首领 kit、导入器标了豁免的时期 */
    public static boolean reserveExempt(String id) {
        return id != null && (id.startsWith("tier:") || id.equals("null:SpokeIsHere") || id.equals("null:JamatoP") || KitEras.reserveExempt(id));
    }

    public static final String WRAITH = "null:wraith", WRAITH_PRE_NULL = "null:wraith.pre_null", UNDERSCORE = "person:_________";
    public static boolean wraith(String id) {
        // 三职业两时期（design/kit_eras.md §1.5）：null:wraith、null:wraith_spear、null:wraith_cart 及各自的 .pre_null
        return id != null && (id.equals(WRAITH) || id.startsWith(WRAITH + ".") || id.startsWith(WRAITH + "_"));
    }

    public static final String END_STONE = "minecraft:end_stone", NETHERRACK = "minecraft:netherrack", OBSIDIAN = "minecraft:obsidian", ENDER_CHEST = "minecraft:ender_chest",
            WIND = "minecraft:wind_charge", PEARL = "minecraft:ender_pearl", ARROW = "minecraft:arrow", NOTCH = "minecraft:enchanted_golden_apple",
            TOTEM = "minecraft:totem_of_undying", APPLE = "minecraft:golden_apple", XP = "minecraft:experience_bottle", COBWEB = "minecraft:cobweb",
            PICKAXE_ITEM = "minecraft:netherite_pickaxe", SPLASH = "minecraft:splash_potion", DRINK = "minecraft:potion", ROCKET = "minecraft:firework_rocket";
    public static final String INVIS = "minecraft:invisibility", LONG_INVIS = "minecraft:long_invisibility", TIPPED = "minecraft:tipped_arrow", SLOW_FALLING = "minecraft:slow_falling",
            STRENGTH = "minecraft:strong_strength", SWIFT = "minecraft:strong_swiftness", FIRE = "minecraft:long_fire_resistance";
    /** make 的键：物品 id 照原版造；以下几种带组件（fill 段的物品也写这些键） */
    public static final String K_BOX_LIME = "box:lime", K_BOX_BLACK = "box:black", K_ROCKET = "rocket:3", K_BOW = "bow:flame",
            K_PICKAXE = "tool:pickaxe", K_AXE = "tool:axe", K_SPLASH = "splash:", K_TIPPED = "tipped:";

    public static final String COBBLESTONE = "minecraft:cobblestone";
    public static final int END_STONE_MAX = 128;
    /** AC-KIT-10 */
    public static final int FILL = 27;
    /** 角色 kit 在备用物资之前每种增益药先放的瓶数（faction_kits.md §8.1 第 4 条） */
    public static final int BUFF_MIN = 2;
    /** 快捷栏固定格（NullKits APPLE / TOTEM / BLOCK / FOOD），镐不放这几格 */
    private static final Set<Integer> FIXED = Set.of(NullKits.APPLE_SLOT, NullKits.TOTEM_SLOT, NullKits.BLOCK_SLOT, NullKits.FOOD_SLOT);
    /** 增益药先后：三种轮流，合计 3 / 3 / 2 */
    static final List<String> ORDER = List.of(STRENGTH, SWIFT, FIRE, STRENGTH, SWIFT, FIRE, STRENGTH, SWIFT);
    private static final List<String> CYCLE = List.of(STRENGTH, SWIFT, FIRE);

    /** 这套 kit 在 fill 段的追加 */
    static KitFillRules.Spec spec(String id) {
        return Kits.fillRules().of(id);
    }

    /** beforePotions：末影箱之后、增益药之前往主区放的固定件（Kits.cannons，放前用 {@link #fits} 腾格），之后的增益药、补给、填充药照占用少放，MAX_USED 照旧 */
    public static <T> void pipeline(Ops<T> o, String id, List<T> items, Runnable beforePotions) {
        splash(o, items);
        trim(o, items);
        extras(o, id, items);
        floor(o, id, items);
        roles(o, id, items);
        enderChest(o, id, items);
        blocks(o, id, items, COBBLESTONE);
        beforePotions.run();
        potions(o, items);
        fillPotions(o, items, supply(o, id, items));
        room(o, id, items);
    }

    // ---------------- 饮用药水换喷溅（faction_kits.md §8.1） ----------------

    /**
     * 0–40 每一瓶饮用药水换成同一药水 id 的喷溅药水（同效果同等级，时长照原版喷溅）、数量不变；水瓶等没有效果的不动。
     * 数据 rows 已经都写成喷溅，这一步兜底所有内置 kit（MCTiers 标准 kit 不过流水线，Kits.builtinDefault 单独调）；自建 kit 与存档覆盖不经这里
     */
    public static <T> void splash(Ops<T> o, List<T> items) {
        for (int i = 0; i < items.size(); i++) {
            T s = items.get(i);
            String p = o.isEmpty(s) || !DRINK.equals(o.item(s)) ? null : o.potion(s);
            if (p != null && !NO_EFFECT.contains(p)) items.set(i, o.withCount(o.make(K_SPLASH + p), o.count(s)));
        }
    }

    /** 没有状态效果的药水（水瓶、粗制 / 平凡 / 浓稠） */
    static final Set<String> NO_EFFECT = Set.of("minecraft:water", "minecraft:awkward", "minecraft:mundane", "minecraft:thick");

    // ---------------- 方块封顶（faction_kits.md §1.1） ----------------

    static <T> void trim(Ops<T> o, List<T> items) {
        trim(o, items, END_STONE);
        trim(o, items, NETHERRACK);
        trim(o, items, OBSIDIAN);
    }

    private static <T> void trim(Ops<T> o, List<T> items, String block) {
        trim(o, items, block, END_STONE_MAX);
    }

    private static <T> void trim(Ops<T> o, List<T> items, String block, int max) {
        int left = max;
        for (int i = 0; i < 36; i++) {
            T s = items.get(i);
            if (!block.equals(o.item(s))) continue;
            int keep = Math.min(left, o.count(s));
            left -= keep;
            items.set(i, keep == 0 ? o.empty() : o.withCount(s, keep));
        }
    }

    // ---------------- fill.cap / fill.supply ----------------

    /** fill.cap：这套 kit 的某种方块封顶（在 extras 之后） */
    static <T> void floor(Ops<T> o, String id, List<T> items) {
        spec(id).caps().forEach((block, max) -> trim(o, items, block, max));
    }

    /** 这套 kit 每样补给要补到的数（主区 + 盔甲 + 副手合计）：fill.supply 与 fill.supplyIf（kit 带着触发物品时）取大；0 = 不补 */
    static <T> int want(Ops<T> o, String id, List<T> items, String item) {
        KitFillRules.Spec spec = spec(id);
        int n = spec.supply().getOrDefault(item, 0);
        for (var e : spec.supplyIf().entrySet()) if (has(o, items, e.getKey())) n = Math.max(n, e.getValue().getOrDefault(item, 0));
        return n;
    }

    /**
     * fill.supply（kit_unify_1210.md §2.4）：在 3 / 3 / 2 增益药之后、填充增益药之前跑，按 fill.supplyOrder 轮流；
     * 只往已有的同物品堆里加数量、再放背包（9–35）空格，主区占到 MAX_USED 为止；不腾格、不进盒、不挪任何一件。
     * 豁免 kit 与有 fill.roles 的 kit 不走这里。返回新占的格数
     */
    static <T> int supply(Ops<T> o, String id, List<T> items) {
        if (reserveExempt(id) || spec(id).roles() != null) return 0;
        List<String> order = Kits.fillRules().supplyOrder();
        int placed = 0;
        int[] want = new int[order.size()], have = new int[order.size()];
        List<T> proto = new ArrayList<>();
        for (int k = 0; k < order.size(); k++) {
            T made = o.make(order.get(k));
            String item = o.item(made);
            want[k] = want(o, id, items, item);
            int at = -1;
            for (int i = 0; i < 41; i++) if (item.equals(o.item(items.get(i)))) {
                have[k] += o.count(items.get(i));
                if (at < 0) at = i;
            }
            // 照 kit 自己那组的组件（烟花的飞行时间）；没有就用 make 的键
            proto.add(at >= 0 ? o.withCount(items.get(at), 1) : made);
            for (int i = 0; i < 36 && have[k] < want[k]; i++) {
                T s = items.get(i);
                if (o.isEmpty(s) || !o.same(s, proto.get(k))) continue;
                int add = Math.min(want[k] - have[k], o.max(s) - o.count(s));
                if (add > 0) { items.set(i, o.withCount(s, o.count(s) + add)); have[k] += add; }
            }
        }
        for (boolean more = true; more; ) {
            more = false;
            for (int k = 0; k < order.size(); k++) {
                if (have[k] >= want[k] || used(o, items) >= MAX_USED || empty(o, items) < 0) continue;
                int n = Math.min(want[k] - have[k], o.max(proto.get(k)));
                items.set(empty(o, items), o.withCount(proto.get(k), n));
                have[k] += n;
                placed++;
                more = true;
            }
        }
        return placed;
    }

    private static <T> boolean has(Ops<T> o, List<T> items, String item) {
        for (int i = 0; i < 41; i++) if (item.equals(o.item(items.get(i)))) return true;
        return false;
    }

    // ---------------- fill.extras ----------------

    /**
     * fill.extras 按数据顺序（kit_unify_1210.md §2.2）：
     * atLeast = 主区 key 那种物品（药水按药水 id）补到 count，一次放一件；ifNone = 主区没有 has 模式的物品就放 count 个 key；
     * pickaxe = {@link #pickaxe}（有 has 时主区已有就跳过）；swapFirst = 主区没有 has 时，第一组 from 换成 key、数量 max(count, 原数)，没有 from 就放 count 个
     */
    static <T> void extras(Ops<T> o, String id, List<T> items) {
        for (KitFillRules.Step st : spec(id).extras()) {
            switch (st.op()) {
                case "atLeast" -> {
                    T one = o.make(st.key());
                    String potion = o.potion(one);
                    for (int n = potion != null ? count(o, items, o.item(one), potion) : total(o, items, o.item(one)); n < st.count(); n++)
                        if (!place(o, items, o.make(st.key()), id)) break;
                }
                case "ifNone" -> {
                    if (find(o, items, s -> KitFillRules.itemMatches(st.has(), o.item(s))) < 0)
                        place(o, items, o.withCount(o.make(st.key()), st.count()), id);
                }
                case "pickaxe" -> {
                    if (st.has() == null || find(o, items, s -> KitFillRules.itemMatches(st.has(), o.item(s))) < 0) pickaxe(o, items, o.make(st.key()), id);
                }
                case "swapFirst" -> {
                    if (find(o, items, s -> KitFillRules.itemMatches(st.has(), o.item(s))) >= 0) break;
                    int plain = find(o, items, s -> st.from().equals(o.item(s)));
                    if (plain >= 0) items.set(plain, o.withCount(o.make(st.key()), Math.max(st.count(), o.count(items.get(plain)))));
                    else place(o, items, o.withCount(o.make(st.key()), st.count()), id);
                }
                default -> throw new IllegalStateException("faction_kits.json fill: unknown extras op " + st.op() + " (" + id + ")");
            }
        }
    }

    private static <T> int total(Ops<T> o, List<T> items, String item) {
        int n = 0;
        for (int i = 0; i < 36; i++) if (!o.isEmpty(items.get(i)) && item.equals(o.item(items.get(i)))) n += o.count(items.get(i));
        return n;
    }

    /**
     * 镐（AC-KIT-1）：已有下界合金镐就换成这把；放第一个空着的非固定快捷栏格，没有就放背包，不挤掉任何一件。
     * kit_null.json 的镐已写在数据里（design/kit_eras.md §3.5），缺镐的底稿由 fill.extras 的 pickaxe 步补
     */
    public static <T> void pickaxe(Ops<T> o, List<T> items, T want, String id) {
        int at = find(o, items, s -> PICKAXE_ITEM.equals(o.item(s)));
        if (at >= 0 && !o.same(items.get(at), want)) items.set(at, want);
        if (at >= 0 && at < 9 && !FIXED.contains(at)) return;
        if (at < 0 && !fits(o, items, null)) {
            o.log("默认 kit {} 主区已到 MAX_USED，放不下镐", id);
            return;
        }
        int hot = -1;
        for (int i = 0; i < 9 && hot < 0; i++) if (o.isEmpty(items.get(i)) && !FIXED.contains(i)) hot = i;
        if (hot >= 0) {
            items.set(hot, want);
            if (at >= 0) items.set(at, o.empty());
            return;
        }
        if (at >= 9) return;
        int slot = empty(o, items);
        if (slot >= 0) {
            items.set(slot, want);
            if (at >= 0) items.set(at, o.empty());
        } else if (at < 0) o.log("默认 kit {} 没有空格放镐", id);
    }

    // ---------------- fill.roles 角色补给（design/wraith.md §6，kit_unify_1210.md §2.3） ----------------

    /**
     * 两只备用盒 → 主包只留一组 keepOne、其余进盒，swap 换件 → main 核心物资进主包（已有同物品不加，放不下进盒）→ atHand 补到手边的数
     * → 每种增益药先放 BUFF_MIN 瓶 → stock 补到合计数（先并堆、再主包空格、满了进盒）→ 装盒。备用盒只是储备；能不能取出由 ShulkerProbe 的补给种类决定
     */
    public static <T> void roles(Ops<T> o, String id, List<T> items) {
        KitFillRules.Roles r = spec(id).roles();
        if (r == null) return;
        List<T> reserve = new ArrayList<>(Collections.nCopies(27 * r.boxes().size(), o.empty()));
        int[] boxes = new int[r.boxes().size()];
        for (int i = 0; i < boxes.length; i++) {
            boxes[i] = need(o, items, reserve);
            items.set(boxes[i], o.make(r.boxes().get(i)));
        }
        boolean blocks = false;
        for (int i = 0; i < 36; i++) {
            T s = items.get(i);
            if (r.keepOne() != null && r.keepOne().equals(o.item(s))) {
                if (!blocks) blocks = true;
                else {
                    put(o, reserve, s);
                    items.set(i, o.empty());
                }
            }
            for (KitFillRules.Swap w : r.swap()) {
                s = items.get(i);
                if (w.potion() != null ? !w.potion().equals(o.potion(s)) : !w.item().equals(o.item(s))) continue;
                items.set(i, w.atLeast() > 0 ? o.withCount(o.make(w.to()), Math.max(w.atLeast(), o.count(s))) : o.make(w.to()));
            }
        }
        for (KitFillRules.Put p : r.main()) main(o, items, p.count() == 1 ? o.make(p.key()) : o.withCount(o.make(p.key()), p.count()), reserve);
        for (KitFillRules.Put p : r.atHand()) {
            T one = o.make(p.key());
            String k = key(o, one);
            while (held(o, items, k) < p.count() && fits(o, items, reserve)) items.set(empty(o, items), o.make(p.key()));
        }
        for (int k = 0; k < BUFF_MIN; k++)
            for (String p : CYCLE) if (count(o, items, null, p) < k + 1 && fits(o, items, reserve)) items.set(empty(o, items), o.make(K_SPLASH + p));
        for (KitFillRules.Put p : r.stock()) stock(o, items, reserve, o.make(p.key()), p.count());
        for (int i = 0; i < boxes.length; i++) items.set(boxes[i], o.fill(items.get(boxes[i]), reserve.subList(i * 27, i * 27 + 27)));
    }

    /** 主区 0–35 里这种物品（药水再分药水 id，同 {@link #key}）的件数 */
    private static <T> int held(Ops<T> o, List<T> items, String key) {
        int n = 0;
        for (int i = 0; i < 36; i++) if (!o.isEmpty(items.get(i)) && key(o, items.get(i)).equals(key)) n += o.count(items.get(i));
        return n;
    }

    private static <T> int need(Ops<T> o, List<T> items, List<T> reserve) {
        if (!fits(o, items, reserve)) throw new IllegalStateException("角色默认Kit没有空格存放补给");
        return empty(o, items);
    }

    /** 核心物资进主包（已有同物品就不加）；主包到 MAX_USED 放不下的进备用盒 */
    private static <T> void main(Ops<T> o, List<T> items, T stack, List<T> reserve) {
        for (int i = 0; i < 36; i++) if (o.item(items.get(i)).equals(o.item(stack))) return;
        if (fits(o, items, reserve)) items.set(empty(o, items), stack);
        else put(o, reserve, stack);
    }

    /** 补到 target（主包与盒合计，按物品 id 数，药水再分药水 id：先放的增益药不算隐身药）：先并进主包同组件的堆，再放主包 9–35 空格，满了进盒 */
    private static <T> void stock(Ops<T> o, List<T> items, List<T> reserve, T prototype, int target) {
        String key = key(o, prototype);
        int have = 0;
        for (int i = 0; i < 36; i++) if (key(o, items.get(i)).equals(key)) have += o.count(items.get(i));
        for (T s : reserve) if (key(o, s).equals(key)) have += o.count(s);
        int left = Math.max(0, target - have);
        for (int i = 0; i < 36 && left > 0; i++) {
            T s = items.get(i);
            if (!o.isEmpty(s) && o.same(s, prototype)) {
                int add = Math.min(left, o.max(s) - o.count(s));
                if (add > 0) items.set(i, o.withCount(s, o.count(s) + add));
                left -= add;
            }
        }
        while (left > 0) {
            int add = Math.min(left, o.max(prototype));
            T s = o.withCount(prototype, add);
            int slot = used(o, items) < MAX_USED ? empty(o, items) : -1;
            if (slot >= 0) items.set(slot, s);
            else put(o, reserve, s);
            left -= add;
        }
    }

    private static <T> String key(Ops<T> o, T s) {
        String p = o.potion(s);
        return p == null ? o.item(s) : o.item(s) + "|" + p;
    }

    private static <T> void put(Ops<T> o, List<T> reserve, T stack) {
        for (int i = 0; i < reserve.size(); i++)
            if (o.isEmpty(reserve.get(i))) {
                reserve.set(i, stack);
                return;
            }
        throw new IllegalStateException("角色默认Kit的备用盒容量不足");
    }

    // ---------------- 搭路方块与导入时期（design/kit_eras.md §1.5、§2.6） ----------------

    /** 主区（0–35）没有搭路方块的放一组 64 个 material，按 MAX_USED 放（{@link #place}）；已有的不动 */
    static <T> void blocks(Ops<T> o, String id, List<T> items, String material) {
        if (find(o, items, o::block) >= 0) return;
        if (!place(o, items, o.withCount(o.make(material), 64), id)) o.log("内置 kit {} 背包放不下搭路方块", id);
    }

    /** 导入时期的同种消耗品（各留第一组，多余的组可入盒；药水按药水 id 分种） */
    static final Set<String> SURPLUS = Set.of(APPLE, COBWEB, WIND, XP, SPLASH, DRINK, "minecraft:lingering_potion", ARROW, TIPPED,
            "minecraft:spectral_arrow", ROCKET);

    /**
     * 导入时期的短流程（不走 pipeline 的追加步骤）：喷溅 → 超堆叠拆出的组（extra）补主区空格到上限 → 溢出入盒 → 搭路方块 → 收尾检查；
     * 没有方块的上限少一格，留给那组方块（主区满时方块先放不进）。
     * 溢出：背包原有的潜影盒挪进末影箱，再按 {@link #free} 的顺序（多余方块、多余食物）、再按同种消耗品的多余组从高格号往低腾，
     * 腾出的与没放下的 extra 装进备用盒（lime / black 轮换），盒放末影箱空格。豁免（{@link #reserveExempt}）的上限是 36 格（没有方块时 35，
     * 同样按这个顺序腾出那一格），extra 照样补空格、余下入盒
     */
    public static <T> void imported(Ops<T> o, String id, List<T> items, List<T> ender, List<T> extra) {
        splash(o, items);
        splash(o, ender);
        List<T> loose = new ArrayList<>(extra);
        splash(o, loose);
        boolean exempt = reserveExempt(id), noBlock = find(o, items, o::block) < 0;
        int target = (exempt ? 36 : MAX_USED) - (noBlock ? 1 : 0);
        while (!loose.isEmpty() && used(o, items) < target && anyEmpty(o, items) >= 0) items.set(anyEmpty(o, items), loose.remove(0));
        List<T> reserve = new ArrayList<>(Collections.nCopies(27 * ender.size(), o.empty()));
        for (int i = 0; i < 36 && used(o, items) > target; i++) {
            T s = items.get(i);
            if (o.isEmpty(s) || !o.item(s).endsWith("shulker_box")) continue;
            int at = enderEmpty(o, ender);
            if (at < 0) break;
            ender.set(at, s);
            items.set(i, o.empty());
        }
        while (used(o, items) > target && free(o, items, reserve, 2)) {
            // 一次腾一组
        }
        for (int i = 35; i >= 0 && used(o, items) > target; i--) {
            T s = items.get(i);
            if (o.isEmpty(s) || !SURPLUS.contains(o.item(s))) continue;
            String k = key(o, s);
            boolean first = true;
            for (int j = 0; j < i && first; j++) if (!o.isEmpty(items.get(j)) && key(o, items.get(j)).equals(k)) first = false;
            if (first) continue;
            put(o, reserve, s);
            items.set(i, o.empty());
        }
        reserve.removeIf(o::isEmpty);
        reserve.addAll(loose);
        for (int b = 0; !reserve.isEmpty(); b++) {
            int at = enderEmpty(o, ender);
            if (at < 0) {
                o.log("导入时期 {} 的末影箱放不下备用盒，{} 组没放", id, reserve.size());
                break;
            }
            List<T> box = new ArrayList<>(Collections.nCopies(27, o.empty()));
            for (int i = 0; i < 27 && !reserve.isEmpty(); i++) box.set(i, reserve.remove(0));
            ender.set(at, o.fill(o.make(b % 2 == 0 ? K_BOX_LIME : K_BOX_BLACK), box));
        }
        if (noBlock && exempt && anyEmpty(o, items) >= 0) items.set(anyEmpty(o, items), o.withCount(o.make(COBBLESTONE), 64));
        else if (noBlock && exempt) o.log("导入时期 {} 主区腾不出一格放搭路方块", id);
        else blocks(o, id, items, COBBLESTONE);
        if (used(o, items) > MAX_USED && !exempt) o.log("导入时期 {} 主区占 {} 格，超过 MAX_USED", id, used(o, items));
    }

    private static <T> int anyEmpty(Ops<T> o, List<T> items) {
        int at = empty(o, items);
        for (int i = 0; i < 9 && at < 0; i++) if (o.isEmpty(items.get(i))) at = i;
        return at;
    }

    private static <T> int enderEmpty(Ops<T> o, List<T> ender) {
        for (int i = 0; i < ender.size(); i++) if (o.isEmpty(ender.get(i))) return i;
        return -1;
    }

    // ---------------- 末影箱与增益药 ----------------

    /** 16 个末影箱放背包主区第一个空格；kit 里已有末影箱就不加（改前不查，快照自带的将军 / 指挥官 / _slicee 各多出一组） */
    public static <T> void enderChest(Ops<T> o, String id, List<T> items) {
        if (find(o, items, s -> ENDER_CHEST.equals(o.item(s))) >= 0) return;
        if (!place(o, items, o.withCount(o.make(ENDER_CHEST), KitStore.ENDER_CHESTS), id)) o.log("内置 kit {} 背包主区没有空格，不加末影箱", id);
    }

    /**
     * 喷溅力量 II / 迅捷 II / 长效抗火（faction_kits.md §8.1，照 MCTiers SMP）：按 ORDER 补到 3 / 3 / 2（已有同种药水按任何瓶型都算）；只放 9–35 空格，放不下就少放
     */
    public static <T> void potions(Ops<T> o, List<T> items) {
        for (String p : ORDER) {
            if (count(o, items, null, p) >= ORDER.stream().filter(p::equals).count()) continue;
            if (!place(o, items, o.make(K_SPLASH + p), null)) return;
        }
    }

    /**
     * 补给之后，增益药轮流补到主区占满 FILL 格（AC-KIT-10）；补给新占的 supplied 格不算在 FILL 里，
     * 只在两样合起来超过 MAX_USED 时填充药让出（faction_kits.md §8.1）
     */
    public static <T> void fillPotions(Ops<T> o, List<T> items, int supplied) {
        int to = Math.min(MAX_USED, FILL + supplied);
        for (int k = 0; used(o, items) < to; k++) if (!place(o, items, o.make(K_SPLASH + CYCLE.get(k % CYCLE.size())), null)) return;
    }

    // ---------------- 主区上限 MAX_USED ----------------

    /**
     * 主区还能再放一组（占用 &lt; MAX_USED 且 9–35 有空格）：占满时先腾一格（{@link #free}）。reserve = 角色 kit 的备用盒（腾出来的那组挪进去），其余为 null（去掉）
     */
    public static <T> boolean fits(Ops<T> o, List<T> items, List<T> reserve) {
        if (used(o, items) >= MAX_USED && !free(o, items, reserve)) return false;
        return empty(o, items) >= 0;
    }

    /**
     * 腾一格：先一组多余的方块，再一组多余的食物（各留第一组，去掉最后那组）；角色 kit（reserve 不为 null）再把主包的经验瓶挪进备用盒
     * （补给盒能取回经验瓶，ShulkerProbe 种类 9）。都腾不出返回 false
     */
    public static <T> boolean free(Ops<T> o, List<T> items, List<T> reserve) {
        return free(o, items, reserve, reserve == null ? 2 : 3);
    }

    private static <T> boolean free(Ops<T> o, List<T> items, List<T> reserve, int passes) {
        for (int pass = 0; pass < passes; pass++) {
            int first = pass == 2 ? 0 : -1, last = -1;
            for (int i = 0; i < 36; i++) {
                T s = items.get(i);
                if (o.isEmpty(s) || !(pass == 0 ? o.block(s) : pass == 1 ? o.food(s) : XP.equals(o.item(s)))) continue;
                if (first < 0) first = i;
                else last = i;
            }
            if (last < 0) continue;
            if (reserve != null) put(o, reserve, items.get(last));
            items.set(last, o.empty());
            return true;
        }
        return false;
    }

    /** 收尾：底稿本身超过 MAX_USED 的照同一顺序腾格；腾不出来记日志（首领 kit：都是装备与补给，没有多余的方块 / 食物） */
    static <T> void room(Ops<T> o, String id, List<T> items) {
        while (used(o, items) > MAX_USED && free(o, items, null)) {
            // 一次腾一组
        }
        if (used(o, items) > MAX_USED && !reserveExempt(id)) o.log("内置 kit {} 主区占 {} 格，超过 MAX_USED", id, used(o, items));
    }

    // ---------------- 小工具 ----------------

    /** 9–35 第一个空格，没有 −1 */
    public static <T> int empty(Ops<T> o, List<T> items) {
        for (int i = 9; i < 36; i++) if (o.isEmpty(items.get(i))) return i;
        return -1;
    }

    /** 放进 9–35 第一个空格，主区守 MAX_USED（{@link #fits}）；放不下返回 false（id 不为 null 时记日志） */
    private static <T> boolean place(Ops<T> o, List<T> items, T stack, String id) {
        if (!fits(o, items, null)) {
            if (id != null) o.log("内置 kit {} 背包主区没有空格放 {}", id, o.item(stack));
            return false;
        }
        items.set(empty(o, items), stack);
        return true;
    }

    private static <T> int find(Ops<T> o, List<T> items, java.util.function.Predicate<T> m) {
        for (int i = 0; i < 36; i++) if (!o.isEmpty(items.get(i)) && m.test(items.get(i))) return i;
        return -1;
    }

    /** 0–35 里这种药水的瓶数（item 为 null = 任何瓶型） */
    public static <T> int count(Ops<T> o, List<T> items, String item, String potion) {
        int n = 0;
        for (int i = 0; i < 36; i++) {
            T s = items.get(i);
            if (!o.isEmpty(s) && potion.equals(o.potion(s)) && (item == null || item.equals(o.item(s)))) n += o.count(s);
        }
        return n;
    }

    public static <T> int used(Ops<T> o, List<T> items) {
        int n = 0;
        for (int i = 0; i < 36; i++) if (!o.isEmpty(items.get(i))) n++;
        return n;
    }
}
