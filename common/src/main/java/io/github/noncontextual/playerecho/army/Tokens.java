package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonObject;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import java.util.List;
import java.util.UUID;

/**
 * 军队的信物。每支军队同一时刻至多一枚有效：每次发放生成新编号写进存档，这支军队的旧信物全部作废——
 * 在线玩家身上的立即收走，其余（箱子里、地上）失去效力，被玩家捡起时清除。
 * 信物是什么物品、叫什么、长什么样由阵营文件的 token 一节定（FactionDefs.TokenDef；作者 11-15「信物 = 模块」）：这里不按物品种类分支，
 * 认信物只看物品标签里的编号键。
 */
public final class Tokens {
    public static final String NAME = FactionDefs.token(LeaderArmy.ROOT_KEYED).name();
    private static final String KEY = "null_totem", ARMY = "army", PLAYER = "player";
    public static final String OWNERSHIP = "nullTotemOwnership", TOKENS = "tokens";
    public static void clearRuntime() {
        TABLE.clear();
        savePending = false;
        retryAt = 0;
        LOOKS.clear();
        TokenBanners.clear();
    }

    private static boolean savePending;
    private static long retryAt;

    /**
     * 一支军队的信物档案（design/army_model.md §4.2、S1.2）：所有军队同一张表、同一套读写，没有哪支军队另有字段。
     * 两支军队的差别只在盘上的位置（load / store）：LeaderArmy.ROOT_KEYED 那支沿用根键 totemId / nullTotemOwnership（存档格式不改），别的在 tokens.&lt;军队 id&gt;
     */
    static final class Entry {
        /** 当前有效的编号；null = 这支军队现在没有有效信物 */
        String id;
        /**
         * {null_totem: id}：认信物时拿它去比物品的标签（NbtComponent.matches），不为读一个键复制整份标签——每 tick 每名玩家每件带标签的物品都要认一次。
         * volatile、整个建好再赋值：单人游戏里客户端线程也会认信物（NullStrike 的右键 / 左键回调在客户端先跑一遍），不能读到半成品
         */
        volatile CompoundTag probe;
        /** 归属人：上一个被确认带着这枚信物的人（现在带着的人，或没人带着时的上一个） */
        UUID holder;
        String holderName;
        /** 归属人是什么（design/army_model.md §4.2）：现在只有 player；留给将来敌对 bot 当首领（作者 11-15 补充 1），读进来原样写回 */
        String kind = PLAYER;
        /**
         * 信物此刻在归属人身上（总则 1）。他在线时由每 tick 的扫描写；他下线时按下线那一刻的背包定，下线期间不变。
         * away = 这个「带着」是在他下线那一刻确认过的。只有确认过的才用来清别人身上的同编号物品：崩溃前没来得及判的，
         * 都读成「带着」（今天下线首领就是这么假定的），但那只是假定——真信物其实躺在箱子里时，不能把后来取出它的人当成拿了复制品
         */
        boolean carried = true, away;
        /** 信物掉进了虚空，等归属人在线且活着时还给他（S3.4） */
        boolean returning;
        /**
         * 拿着信物的兵（小写名；army_model_addendum_1115 §1、B7）：它捡起的那一刻（拾取事件）记下，它死亡 / 离场把信物丢在地上、或重发信物时清掉。
         * 不靠每 tick 扫兵的背包。有它时归属人为空：这支军队没有归属人
         */
        String bearer;
        /** 这支军队有过归属人（落盘）。召唤者只在从没有过时算自己人（Relations.friendly）：兵捡走信物、归属人清空之后，召唤者不能又变回自己人 */
        boolean everHeld;

        /** {null_totem: id, 说明行}：信物上的说明（第一行是军队现在的时期）是不是最新的，同样一次 matches 判；时期或编号变了重建 */
        CompoundTag dressed;
        FactionDefs.Leader dressedFor;

        void id(String next) {
            id = next;
            dressed = null;
            CompoundTag built = null;
            if (next != null) {
                built = new CompoundTag();
                built.putString(KEY, next);
            }
            probe = built;
        }

        boolean matches(ItemStack s) {
            CompoundTag probe = this.probe;
            CustomData data = probe == null ? null : s.get(DataComponents.CUSTOM_DATA);
            return data != null && data.matchedBy(probe);
        }

        boolean blank() {
            return id == null && holder == null && !everHeld;
        }

        /** 不再有归属人和有效信物：谁领都是发新信物（ISSUE），不解散不接管 */
        void release() {
            id(null);
            holder = null;
            holderName = null;
            carried = true;
            away = returning = false;
        }

        void read(com.google.gson.JsonElement totemId, JsonObject ownership) {
            if (totemId instanceof com.google.gson.JsonPrimitive text && text.isString()) id(text.getAsString());
            if (ownership == null) return;
            holder = uuid(ownership.get("holder"));
            if (ownership.get("name") instanceof com.google.gson.JsonPrimitive name && name.isString()) holderName = name.getAsString();
            if (holderName == null || holderName.isBlank()) holder = null;
            if (ownership.get("kind") instanceof com.google.gson.JsonPrimitive k && k.isString()) kind = k.getAsString();
            if (ownership.get("carried") instanceof com.google.gson.JsonPrimitive c && c.isBoolean()) { carried = c.getAsBoolean(); away = carried; }
            returning = ownership.get("returning") instanceof com.google.gson.JsonPrimitive r && r.isBoolean() && r.getAsBoolean();
            if (ownership.get("bearer") instanceof com.google.gson.JsonPrimitive b && b.isString()) bearer = b.getAsString();
            everHeld = holder != null || bearer != null || ownership.get("held") instanceof com.google.gson.JsonPrimitive h && h.isBoolean() && h.getAsBoolean();
        }

        /** 三个新键只在不是缺省值时写：归属人在线带着信物的常见状态下，这一节与加这三个键之前逐字相同 */
        void write(JsonObject ownership) {
            if (holder == null) { ownership.remove("holder"); ownership.remove("name"); }
            else { ownership.addProperty("holder", holder.toString()); ownership.addProperty("name", holderName); }
            if (PLAYER.equals(kind)) ownership.remove("kind"); else ownership.addProperty("kind", kind);
            if (holder == null || carried && !away) ownership.remove("carried"); else ownership.addProperty("carried", carried);
            if (returning) ownership.addProperty("returning", true); else ownership.remove("returning");
            // 兵不跨重启（NullArmy 说明）：重启后它不在了，但信物已在它离场时丢在地上；记着名字只为读档后清掉这条
            if (bearer != null) ownership.addProperty("bearer", bearer); else ownership.remove("bearer");
            if (everHeld && holder == null) ownership.addProperty("held", true); else ownership.remove("held");
        }
    }

    /**
     * 军队 id → 信物档案，按 id 排序。改它的只有服务端线程；用并发表是因为单人游戏里客户端线程也会来读（isToken），
     * 普通的有序表在另一个线程新增军队时被遍历会抛异常
     */
    static final java.util.Map<String, Entry> TABLE = new java.util.concurrent.ConcurrentSkipListMap<>();

    private static Entry entry(String army) {
        return TABLE.computeIfAbsent(army, k -> new Entry());
    }

    /**
     * 这枚信物对哪支军队有效；作废的、不是信物的为 null。按编号认：编号是随机的，至多和一支军队的档案对得上。
     * 物品上的 army 键是写给人和工具看的，有效与否不靠它；也不看物品种类
     */
    public static String validArmy(ItemStack s) {
        CustomData data = s.isEmpty() ? null : s.get(DataComponents.CUSTOM_DATA);
        if (data == null) return null;
        for (var e : TABLE.entrySet()) {
            CompoundTag probe = e.getValue().probe;
            if (probe != null && data.matchedBy(probe)) return e.getKey();
        }
        return null;
    }

    /** 这支军队的信物定义（阵营文件的 token 一节） */
    public static FactionDefs.TokenDef def(String army) {
        if (FactionDefs.personalArmy(army) || FactionDefs.subordinateArmy(army)) return DEV;
        return FactionDefs.token(army);
    }

    private static final FactionDefs.TokenDef DEV = new FactionDefs.TokenDef(
            "minecraft:totem_of_undying", "The Totem of Dev", null, List.of(),
            java.util.Map.of(), List.of(), true, "epic", false, List.of("主手右键打开首领面板"),
            "use", false, false, false, "drop");

    public static String devName(String owner) { return owner == null ? DEV.name() : "The Totem of " + owner; }

    private static String tokenName(String army) {
        return FactionDefs.personalArmy(army) ? devName(holderName(army)) : def(army).name();
    }

    public static LeaderArmy personalArmy(ServerPlayer owner) {
        LeaderArmy army = LeaderArmy.personal(owner.getUUID());
        Entry e = entry(army.faction);
        // 仅预写显示名（供物品名与面板标题立刻显示）；不预写 e.holder，归属变更交下一 tick holderChanged 走完 reteam / forgetFriend（B3）
        if (!owner.getScoreboardName().equals(e.holderName)) {
            e.holderName = owner.getScoreboardName();
            WorldState.markDirty();
        }
        return army;
    }

    /** 本人持有个人军队信物的资格（开发页单领与 Kit 第一格的整套共用）；能领为 null */
    public static String devProblem(ServerPlayer player) {
        return Perm.op(player) ? null : "只有管理员能领取 " + devName(null);
    }

    public static boolean claimDev(ServerPlayer player) {
        if (devProblem(player) != null) return false;
        // 名称立即可用，持有人由下一次信物扫描登记。
        LeaderArmy army = personalArmy(player);
        ItemStack token = issue(player.level().getServer(), army);
        toHand(player, token);
        return true;
    }

    /**
     * 领到的东西交到主手，返回值是落点：信物、号角、钓竿都只认主手右键，放副手等于领了不能用（TOKHAND1219）。
     * 手里原有的挪进空格；没有空格才放副手，副手也满就丢在脚边
     */
    public static String toHand(ServerPlayer p, ItemStack item) {
        var inv = p.getInventory();
        ItemStack held = p.getMainHandItem();
        int free = held.isEmpty() ? -1 : inv.getFreeSlot();
        String where;
        if (held.isEmpty() || free >= 0) {
            if (free >= 0) inv.setItem(free, held);
            p.setItemInHand(InteractionHand.MAIN_HAND, item);
            where = "主手";
        } else if (p.getOffhandItem().isEmpty()) {
            p.setItemInHand(InteractionHand.OFF_HAND, item);
            where = "副手，拿到主手才能右键";
        } else {
            p.drop(item, false);
            where = "背包已满，掉在脚边";
        }
        inv.setChanged();
        p.inventoryMenu.broadcastChanges();
        return where;
    }

    private static boolean canCarry(ServerPlayer player, String army) {
        return !FactionDefs.customArmy(army)
                && (!FactionDefs.personalArmy(army) || FactionDefs.personalOwner(army, player.getUUID()) && Perm.op(player));
    }

    private static final java.util.Map<String, Item> ITEMS = new java.util.concurrent.ConcurrentHashMap<>();

    private static Item item(FactionDefs.TokenDef def) {
        return ITEMS.computeIfAbsent(def.item(), id -> BuiltInRegistries.ITEM.getValue(Identifier.parse(id)));
    }

    // ---------------- 「带着」只定义在这里（design/army_model.md §2.1 总则 1、S3.2） ----------------
    // 一名玩家身上算数的位置：背包（主背包、快捷栏、盔甲格、副手）、鼠标上、自带的 2x2 合成格。别处一律不算：
    // 末影箱、背包里的潜影盒和收纳袋、打开着的箱子与工作台都不是。整理背包时用鼠标拿起信物挪一格，一直算带着

    private static int places(ServerPlayer p) {
        return p.getInventory().getContainerSize() + 1 + p.inventoryMenu.getCraftSlots().getContainerSize();
    }

    private static ItemStack at(ServerPlayer p, int place) {
        int inv = p.getInventory().getContainerSize();
        if (place < inv) return p.getInventory().getItem(place);
        return place == inv ? p.containerMenu.getCarried() : p.inventoryMenu.getCraftSlots().getItem(place - inv - 1);
    }

    private static void clear(ServerPlayer p, int place) {
        int inv = p.getInventory().getContainerSize();
        if (place < inv) p.getInventory().setItem(place, ItemStack.EMPTY);
        else if (place == inv) p.containerMenu.setCarried(ItemStack.EMPTY);
        else p.inventoryMenu.getCraftSlots().setItem(place - inv - 1, ItemStack.EMPTY);
    }

    /** 这名玩家带着的有效信物指挥哪支军队（按上面位置的顺序第一枚有效的）；没有为 null */
    public static String heldArmy(ServerPlayer p) {
        for (int i = 0, n = places(p); i < n; i++) {
            String a = validArmy(at(p, i));
            if (a != null && canCarry(p, a)) return a;
        }
        return null;
    }

    /** 这名玩家带着的有效信物各指挥哪支军队：按位置的顺序、不重复（heldArmy = 其中第一支）；没有为空表 */
    public static List<String> heldArmies(ServerPlayer p) {
        List<String> out = new java.util.ArrayList<>();
        for (int i = 0, n = places(p); i < n; i++) {
            String a = validArmy(at(p, i));
            if (a != null && canCarry(p, a) && !out.contains(a)) out.add(a);
        }
        return out;
    }

    /** 这名玩家是不是带着这支军队的有效信物。一切「他此刻能不能指挥这支军队」的判断都问这一个函数 */
    public static boolean carries(ServerPlayer p, String army) {
        if (!canCarry(p, army)) return false;
        Entry e = TABLE.get(army);
        if (e == null || e.probe == null) return false;
        for (int i = 0, n = places(p); i < n; i++) {
            ItemStack s = at(p, i);
            if (!s.isEmpty() && e.matches(s)) return true;
        }
        return false;
    }

    /**
     * 下线那一刻判一次「下线时带着」（mixin/PlayerLeftMixin，在原版存档和移出世界之前）：只看背包。原版在玩家离开世界时把鼠标上和合成格里的东西丢在脚下
     *（PlayerEntity.remove 里关界面；断线的人不放回背包），那两处的信物此后是地上的掉落物
     */
    static void playerLeft(MinecraftServer server, ServerPlayer p) {
        boolean changed = false;
        for (Entry e : TABLE.values()) {
            if (!p.getUUID().equals(e.holder)) continue;
            boolean in = false;
            var inv = p.getInventory();
            for (int i = 0; i < inv.getContainerSize() && !in; i++) in = !inv.getItem(i).isEmpty() && e.matches(inv.getItem(i));
            changed |= e.carried != in || e.away != in;
            e.carried = e.away = in;
        }
        if (changed) saveState(server);
    }

    /** 档案里记着这支军队的信物在它的归属人身上（他在线带着，或下线时带着） */
    public static boolean carried(String army) {
        Entry e = TABLE.get(army);
        return e != null && e.holder != null && e.id != null && e.carried;
    }

    /** 上面的「带着」是不是在归属人下线那一刻确认过的 */
    public static boolean carriedAway(String army) {
        Entry e = TABLE.get(army);
        return carried(army) && e.away;
    }

    /** LeaderTokens.trackTotem 每 tick 写：归属人在线时，这支军队的信物此刻在不在他身上。变了才落盘 */
    public static void carried(MinecraftServer server, String army, boolean now) {
        Entry e = TABLE.get(army);
        if (e == null || e.holder == null || e.carried == now && !e.away) return;
        e.carried = now;
        e.away = false;
        saveState(server);
    }

    /**
     * 每 tick 每名真人一遍（LeaderTokens.trackTotem 的第一步）：作废的信物清掉；有效的整理外观；同一支军队的信物他身上多出的副本只留靠前的一枚
     *（一个编号只认一枚，design/army_model.md §2.5）；他带着哪几支军队的信物记进 out。返回清掉了几件。
     * 成本：每名真人 48 格（背包 43、鼠标 1、合成格 4），空格直接跳过；带 custom_data 的物品按军队数各比一次编号
     */
    static int sweep(ServerPlayer p, List<String> out) {
        out.clear();
        int removed = 0;
        boolean changed = false;
        MinecraftServer server = p.level().getServer();
        for (int i = 0, n = places(p); i < n; i++) {
            ItemStack s = at(p, i);
            if (!isToken(s)) continue;
            String army = validArmy(s);
            if (army == null || out.contains(army)) {
                clear(p, i);
                removed++;
                changed = true;
                continue;
            }
            if (!canCarry(p, army)) continue;
            out.add(army);
            changed |= presentation(s, def(army), server, tokenName(army));
            changed |= TokenBanners.dress(s, TokenBanners.of(server, army)); // TOKBANNER1213
            // 说明第一行的时期跟着军队走（切时期时在这里更新）；说明被整体关掉（DevTools.itemDescriptions）时不管
            if (ItemCaps.loreVisible.getAsBoolean() && !dressed(s, army, TABLE.get(army))) {
                ItemCaps.writeMarkedLore.accept(s, lore(s));
                changed = true;
            }
        }
        if (changed) {
            p.getInventory().setChanged();
            p.containerMenu.broadcastChanges();
        }
        return removed;
    }

    /** 清掉这名玩家身上这支军队的信物（有效的那一枚在别人身上，他这枚是复制品，§2.5）；返回清掉了几件 */
    static int strip(ServerPlayer p, String army) {
        Entry e = TABLE.get(army);
        int removed = 0;
        if (e != null && e.probe != null) for (int i = 0, n = places(p); i < n; i++) if (!at(p, i).isEmpty() && e.matches(at(p, i))) {
            clear(p, i);
            removed++;
        }
        if (removed > 0) {
            p.getInventory().setChanged();
            p.containerMenu.broadcastChanges();
        }
        return removed;
    }

    /** 给一支军队发新的信物：生成新编号，收走所有在线玩家身上这支军队的旧信物 */
    public static ItemStack issue(MinecraftServer server, LeaderArmy army) {
        Entry e = entry(army.faction);
        e.id(UUID.randomUUID().toString());
        // 新编号的这一枚还没有到任何人身上：上一枚「在归属人身上」「待归还」都不再成立，等扫描看到谁带着它
        e.carried = e.away = e.returning = false;
        // 兵身上那枚旧的作废（B9）：它下一次被拿起时清掉，那名兵照样留在军里
        e.bearer = null;
        saveState(server);
        for (ServerPlayer p : server.getPlayerList().getPlayers()) purgeInvalid(p);
        return stack(server, army.faction, e.id);
    }

    /** 这支军队编号为 id 的信物物品（发放、虚空归还共用）：按定义造，写上编号和军队 id，再写说明 */
    private static ItemStack stack(MinecraftServer server, String army, String id) {
        ItemStack t = create(server, army);
        if (FactionDefs.personalArmy(army)) t.set(DataComponents.CUSTOM_NAME, Component.literal(tokenName(army)));
        CompoundTag nbt = new CompoundTag();
        nbt.putString(KEY, id);
        // 这枚信物指挥哪一支军队
        nbt.putString(ARMY, army);
        t.set(DataComponents.CUSTOM_DATA, CustomData.of(nbt));
        ItemCaps.writeMarkedLore.accept(t, lore(t));
        return t;
    }

    /**
     * 有效信物的掉落物掉出了世界底部（TokenItems.fellIntoVoid，原版移除它之前）：记成待归还并落盘（design/army_model.md §2.2 第 14 行）。
     * 从没有过归属人的不记（没有人可还）；待归还期间别人照常可以重领，重领即清掉这个标记（issue）
     */
    static void fellIntoVoid(MinecraftServer server, ItemStack s) {
        String army = validArmy(s);
        Entry e = army == null ? null : TABLE.get(army);
        if (e == null || e.holder == null) return;
        e.returning = true;
        saveState(server);
    }

    /**
     * 每 tick（LeaderTokens.trackTotem 开头）：待归还的信物，归属人在线且活着 → 重新造一枚同编号的放进他背包，背包满了放脚下
     *（脚下的掉落物同样受保护）；他不在线或死了就等。成本：每支军队一次布尔判断
     */
    static void giveBack(MinecraftServer server) {
        for (var row : TABLE.entrySet()) {
            Entry e = row.getValue();
            if (!e.returning) continue;
            ServerPlayer p = e.holder == null || e.id == null ? null : server.getPlayerList().getPlayer(e.holder);
            if (e.holder != null && e.id != null && (p == null || !p.isAlive())) continue;
            e.returning = false;
            if (p != null) {
                ItemStack t = stack(server, row.getKey(), e.id);
                if (!p.getInventory().add(t)) p.drop(t, false);
                LeaderNotify.actionBar(p, def(row.getKey()).name() + " 掉进了虚空，已回到你身上");
            }
            saveState(server);
        }
    }

    /** 按定义造一件没有编号的信物物品：物品种类、旗帜图案（盾）、名字、附魔与光效 */
    private static ItemStack create(MinecraftServer server, String army) {
        FactionDefs.TokenDef def = def(army);
        ItemStack t = new ItemStack(item(def));
        TokenBanners.dress(t, TokenBanners.of(server, army)); // TOKBANNER1213
        // A real enchantment supplies rarity; a plain custom name uses vanilla color and italics.
        presentation(t, def, server);
        return t;
    }

    /**
     * 此刻带着这支军队信物的人（同 plan 的「别人带着」：在线的真人现看背包；boss 带着。归属人下线不算，TOKOFF1213）；都不是为 null。
     * boss 召唤前查（一张地图只有一支 NULL 军，作者 11-15「只能有一个，看先后」）
     */
    public static String carriedBy(MinecraftServer server, LeaderArmy army) {
        String boss = ArmyBossFacts.current().carrier().apply(army);
        if (boss != null) return boss;
        Entry e = TABLE.get(army.faction);
        if (e == null || e.id == null) return null;
        for (ServerPlayer q : server.getPlayerList().getPlayers())
            if (!q.getTags().contains(NullArmy.TAG) && !q.getTags().contains(NullArmy.FIGHTER_TAG) && carries(q, army.faction)) return q.getName().getString();
        return null;
    }

    /** Bot 首领死时信物掉不掉（军队文件 token.onLeaderDeath = drop）；army = null（作废的旧信物）不掉 */
    public static boolean dropsOnLeaderDeath(String army) {
        return army != null && dropsOnLeaderDeath(def(army));
    }

    static boolean dropsOnLeaderDeath(FactionDefs.TokenDef def) {
        return "drop".equals(def.onLeaderDeath());
    }

    /** Bot 首领收场：死了且信物照 onLeaderDeath 掉在地上时信物仍有效（等真人捡起接手），否则同 released */
    public static void leaderGone(MinecraftServer server, String army, UUID boss, boolean died) {
        if (!(died && dropsOnLeaderDeath(army))) released(server, army, boss);
    }

    /** boss 撤下（JamatoBoss.remove）：他还是归属人时这支军队不再有归属人和有效信物，谁领都是发新信物（ISSUE），不解散不接管 */
    public static void released(MinecraftServer server, String army, UUID boss) {
        Entry e = TABLE.get(army);
        if (e == null || !boss.equals(e.holder)) return;
        e.release();
        saveState(server);
    }

    /**
     * 这支军队的归属人：带着信物的人；没人带着时是上一个带着的人（落盘）。「上一任首领」只记在这一处（design/army_model.md §4.2）——
     * 下线不卸任、召唤者的兵进哪支军队都读它
     */
    public static UUID holder(String army) {
        Entry e = TABLE.get(army);
        return e == null ? null : e.holder;
    }

    /** 归属人在记分板上的名字（他不在线时队伍只能按名字改）；没有归属人为 null */
    public static String holderName(String army) {
        Entry e = TABLE.get(army);
        return e == null ? null : e.holderName;
    }

    /** 某支军队的信物被触发消耗：没有有效信物了，等下一次发放 */
    public static void consumed(String army) {
        Entry e = TABLE.get(army);
        if (e != null) e.id(null);
        saveState(WorldState.server());
    }

    /**
     * 一支军队的归属人记成 holder 并落盘；前任从这支军队的盟友表里移出。只管档案——队伍、反击记录这些随之要做的事在 LeaderTokens.holderChanged。
     * Called only after a valid eligible holder is observed, never on temporary absence.
     */
    static void holderConfirmed(MinecraftServer server, ServerPlayer holder, LeaderArmy army) {
        Entry e = entry(army.faction);
        UUID next = holder.getUUID();
        String name = holder.getScoreboardName();
        if (next.equals(e.holder) && name.equals(e.holderName) && e.carried && !e.away) return;
        if (e.holder != null && !next.equals(e.holder) && !(ArmyBossFacts.current().leads().test(army) && ArmyBossFacts.current().player().test(next))) army.allies.remove(e.holder);
        e.holder = next;
        e.holderName = name;
        e.carried = true;
        e.away = false;
        e.everHeld = true;
        e.bearer = null;
        saveState(server);
    }

    /** generation_1206 G2.4：从属军首领的背包没有空格放信物（独立角色的 kit 占满 36 格）：只记他为归属人，不压掉 kit 里的物品 */
    public static void heldWithoutItem(MinecraftServer server, ServerPlayer leader, LeaderArmy army) {
        holderConfirmed(server, leader, army);
        carried(server, army.faction, false);
    }

    /** 这支军队从没有过归属人（命令或测试直接生成的兵认召唤者，design/army_model.md S2.6）。兵拿走信物后归属人为空，但不算「从没有过」 */
    public static boolean unowned(String army) {
        Entry e = TABLE.get(army);
        return e == null || e.holder == null && !e.everHeld;
    }

    /**
     * 这支军队自己的兵捡起了它的有效信物（army_model_addendum_1115 §1，作者 11-15「不如丢给小兵」）：归属人清空（原归属人成了外人），
     * 记下拿着它的兵。返回原归属人的 {UUID, 记分板名}（调用方重算他的队伍）；原来就没有归属人为 null。事件里调
     */
    static String[] borne(MinecraftServer server, LeaderArmy army, String soldier) {
        Entry e = entry(army.faction);
        String[] former = e.holder == null ? null : new String[]{e.holder.toString(), e.holderName};
        if (e.holder != null) army.allies.remove(e.holder);
        e.everHeld |= e.holder != null;
        e.holder = null;
        e.holderName = null;
        e.carried = e.away = false;
        e.bearer = soldier;
        saveState(server);
        return former;
    }

    /** 拿着信物的兵把它丢在了地上（死亡、离场）：不再记它 */
    static void unborne(MinecraftServer server, String army, String soldier) {
        Entry e = TABLE.get(army);
        if (e == null || !soldier.equals(e.bearer)) return;
        e.bearer = null;
        saveState(server);
    }

    private Tokens() {}

    /** 盘上的位置见 Entry 的说明：根键的那一支和 tokens.&lt;id&gt; 的各支读进同一张表 */
    public static void load(JsonObject root, java.util.function.BiPredicate<UUID, String> bossHolder) {
        TABLE.clear();
        savePending = false; retryAt = 0;
        entry(LeaderArmy.ROOT_KEYED).read(root.get("totemId"), root.get(OWNERSHIP) instanceof JsonObject saved ? saved : null);
        if (root.get(TOKENS) instanceof JsonObject all) for (var e : all.entrySet()) {
            if (!(e.getValue() instanceof JsonObject t) || LeaderArmy.ROOT_KEYED.equals(e.getKey())) continue;
            entry(e.getKey()).read(t.get("totemId"), t);
        }
        // boss 的运行状态不落盘（JamatoBoss / BossSummons.forget）：读档时没有在场的 boss，记着 boss 是归属人的 = 没有归属（作者 11-26）。
        // 关服时 boss 先被忘、后被移出，他的信物会当兵的信物掉在地上；这里一并作废
        for (Entry e : TABLE.values())
            if (e.holder != null && e.holderName != null && bossHolder.test(e.holder, e.holderName)) e.release();
    }

    private static UUID uuid(com.google.gson.JsonElement value) {
        if (!(value instanceof com.google.gson.JsonPrimitive text) || !text.isString()) return null;
        try {
            return UUID.fromString(text.getAsString());
        } catch (IllegalArgumentException malformed) {
            ModLog.dataFailure(OWNERSHIP + ".holder", malformed);
            return null;
        }
    }

    public static void store(JsonObject root) {
        JsonObject all = new JsonObject();
        for (var e : TABLE.entrySet()) {
            Entry t = e.getValue();
            if (LeaderArmy.ROOT_KEYED.equals(e.getKey()) || t.blank()) continue;
            JsonObject o = new JsonObject();
            if (t.id != null) o.addProperty("totemId", t.id);
            t.write(o);
            all.add(e.getKey(), o);
        }
        if (all.size() == 0) root.remove(TOKENS); else root.add(TOKENS, all);
        Entry rooted = entry(LeaderArmy.ROOT_KEYED);
        if (rooted.id == null) root.remove("totemId");
        else root.addProperty("totemId", rooted.id);
        JsonObject saved = root.get(OWNERSHIP) instanceof JsonObject existing ? existing.deepCopy() : new JsonObject();
        rooted.write(saved);
        if (saved.size() == 0) root.remove(OWNERSHIP); else root.add(OWNERSHIP, saved);
    }

    /**
     * 这支军队的归属人没有队伍时放回他的队伍（LeaderTokens.holderTeam）。不是归属人的人不动：交出信物的前任不会被后来的首领 / 开门操作悄悄拉回来。
     * 归属人一律在队里——原来「交出过信物的人要重新领首领 Kit 才回队」已取消（design/army_model.md §5.2）
     */
    public static void ensureLeaderTeam(MinecraftServer server, ServerPlayer holder, LeaderArmy army) {
        if (!holder.getUUID().equals(entry(army.faction).holder) || holder.getTeam() != null) return;
        var team = LeaderTokens.holderTeam(server, holder.getUUID(), holder.getScoreboardName());
        if (team != null) server.getScoreboard().addPlayerToTeam(holder.getScoreboardName(), team);
    }

    /** Runtime ownership follows actual pickups; retry the latest state rather than undoing a real transfer. */
    private static void saveState(MinecraftServer server) {
        savePending = !WorldState.save();
        retryAt = server == null ? 0 : (long) server.getTickCount() + 20;
    }

    static void retrySave(MinecraftServer server) {
        if (savePending && server.getTickCount() >= retryAt) saveState(server);
    }

    /**
     * 任何一枚信物，不论是否有效、是哪支军队的：带信物编号键的物品（不看物品种类，design/army_model.md S3.1）。
     */
    public static boolean isToken(ItemStack s) {
        if (s.isEmpty()) return false;
        CustomData data = s.get(DataComponents.CUSTOM_DATA);
        if (data != null && !data.isEmpty()) {
            for (Entry e : TABLE.values()) {
                CompoundTag probe = e.probe;
                if (probe != null && data.matchedBy(probe)) return true;
            }
            var tag = data.copyTag();
            return tag.contains(KEY) && tag.getString(ARMY).isPresent();
        }
        return false;
    }

    private static FactionDefs.TokenDef defOf(ItemStack s) {
        String army = validArmy(s);
        if (army == null) army = s.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getString(ARMY).orElseThrow();
        return def(army);
    }

    /**
     * 拿着这枚信物右键，这一下是不是开首领面板（design/army_model.md §6 第 1 条，数据 token.open）：
     * use = 右键就开（图腾）；sneakUse = 潜行 + 右键才开，不潜行时这一下归原版（盾照常举，作者 11-15「举盾优先」）。
     * 哪只手算拿着见 tokenHand（OFFTOKEN1213）
     */
    public static boolean opensPanel(ItemStack s, boolean sneaking) {
        if (!isToken(s)) return false;
        String open = defOf(s).open();
        return "use".equals(open) || "sneakUse".equals(open) && sneaking;
    }

    // OFFTOKEN1213
    public static InteractionHand tokenHand(Player p) {
        if (isToken(p.getMainHandItem())) return InteractionHand.MAIN_HAND;
        return isToken(p.getOffhandItem()) ? InteractionHand.OFF_HAND : null;
    }

    /** tokenHand 那件信物对哪支军队有效；没有或作废为 null（OFFTOKEN1213） */
    public static String handArmy(Player p) {
        InteractionHand hand = tokenHand(p);
        return hand == null ? null : validArmy(p.getItemInHand(hand));
    }

    public static boolean voidsOnHook(ItemStack rod, String army) {
        if (army == null) return false;
        var token = def(army);
        return token.voidOnHook() && rod.is(item(token));
    }

    /**
     * 这枚信物的说明行（SpecialItemText 写到物品上）：有效的信物第一行是它那支军队现在的时期（作者 11-15：时期是军队的属性，
     * 写在信物说明和面板标题上；design/army_model.md S3.7），后面是阵营文件里的 token.item.lore；作废的只有后者
     */
    public static String[] lore(ItemStack s) {
        String army = validArmy(s);
        if (!isToken(s)) return new String[0];
        return army == null ? defOf(s).lore().toArray(String[]::new) : lore(army);
    }

    private static String[] lore(String army) {
        List<String> lines = new java.util.ArrayList<>();
        LeaderArmy a = LeaderArmy.byId(army);
        if (a != null) lines.add("领袖 " + a.preset().label());
        lines.addAll(def(army).lore());
        return lines.toArray(String[]::new);
    }

    /** 这枚有效信物上的说明是不是最新的。每 tick 每枚信物一次：军队的时期一次查表、物品标签一次两键比较，不复制标签 */
    private static boolean dressed(ItemStack s, String army, Entry e) {
        LeaderArmy a = LeaderArmy.byId(army);
        FactionDefs.Leader era = a == null ? null : a.preset();
        if (e.dressed == null || e.dressedFor != era) {
            e.dressedFor = era;
            e.dressed = e.probe.copy();
            e.dressed.putString(ItemCaps.MANAGED_LORE_KEY, String.join("\n", lore(army)));
        }
        return s.get(DataComponents.CUSTOM_DATA).matchedBy(e.dressed);
    }

    // ---------------- 领取（design/army_model.md §2.3，作者 11-15 补充 1「先到先得」） ----------------

    public enum Branch { REFUSED, DISBAND, ISSUE, TAKEOVER }

    /**
     * 别人领 = 接管、只有带着的人自己重发才解散（army_model_addendum_1115 §7，作者 11-15「对」）。
     * -Dplayerecho.takeover=false 回到原来的「没人带着时领 = 解散重来」
     */
    static final boolean TAKEOVER = !"false".equalsIgnoreCase(SwitchRegistry.property("playerecho.takeover"));

    /**
     * confirm = 这次会解散一支非空的军队，要点两次；line = 动作栏上的一行（拒绝的原因 / 再点一次会做什么）；
     * cell = 写在格子说明里的那一行（点之前就看得到这次会走哪个分支）。格子说明一行一条、不用逗号串（作者 10-31「物品注释最好一行一个」）
     */
    public record Plan(Branch branch, boolean confirm, String line, String cell) {}
    /** 只看当前携带。归属人带着下线后，接管会使他身上那枚作废（TOKOFF1213）。 */
    public static Plan plan(ServerPlayer p, LeaderArmy army) {
        Entry e = TABLE.get(army.faction);
        String label = army.label();
        boolean mine = carries(p, army.faction);
        // boss 带着这支军队（他是带兵标记的假人，下面的扫描跳过他）：一张地图只有一支 NULL 军，先到先得（作者 11-15）
        if (!mine && ArmyBossFacts.current().leads().test(army)) {
            String carrier = ArmyBossFacts.current().carrier().apply(army);
            String no = label + " 正由 " + (carrier == null ? "Boss 召唤" : carrier) + " 控制，不能领取信物";
            return new Plan(Branch.REFUSED, false, no, no);
        }
        if (!mine && e != null && e.id != null) {
            MinecraftServer server = p.level().getServer();
            for (ServerPlayer q : server.getPlayerList().getPlayers()) {
                if (q == p || q.getTags().contains(NullArmy.TAG) || q.getTags().contains(NullArmy.FIGHTER_TAG) || !carries(q, army.faction)) continue;
                String no = label + " 的信物在 " + q.getName().getString() + " 身上，不能领取";
                return new Plan(Branch.REFUSED, false, no, no);
            }
        }
        if (e == null || e.id == null) return new Plan(Branch.ISSUE, false, "发 " + label + " 信物", "领取后得到 " + label + " 信物");
        int n = NullArmy.strength(army);
        if (!mine && TAKEOVER) {
            if (n == 0) return new Plan(Branch.TAKEOVER, false, "发 " + label + " 信物", "领取后得到 " + label + " 信物");
            return new Plan(Branch.TAKEOVER, false, "接管 " + label + " 军 " + n + " 名：Bot 留下，命令回到跟随", "领取后由你接管 " + label + " 军的 " + n + " 名 Bot");
        }
        if (n > 0) return new Plan(Branch.DISBAND, true, "再点一次：解散 " + label + " 军 " + n + " 名并领取新信物", "需要点两次。领取后解散 " + label + " 军的 " + n + " 名 Bot，并发新信物");
        return new Plan(Branch.DISBAND, false, "发新的 " + label + " 信物，旧信物作废", "领取后发新信物，旧信物作废");
    }

    /** done = 这次执行了；token = 新发的信物（没发为空，调用方放进他的背包）；line = 没执行时给人看的一行 */
    public record Claim(Branch branch, boolean done, ItemStack token, String line) {}

    /** 信物格与命令共用领取。force 允许管理员接管在线持有人的军队。 */
    public static Claim claim(ServerPlayer p, LeaderArmy army, boolean confirmed, boolean force) {
        MinecraftServer server = p.level().getServer();
        Plan plan = plan(p, army);
        Branch branch = plan.branch();
        // 管理员强制 = 接管（AI 助手代定，§7 末行）：和别人领同一条路，要清空可以接着点重发
        if (branch == Branch.REFUSED && force) branch = TAKEOVER ? Branch.TAKEOVER : Branch.DISBAND;
        else if (branch == Branch.REFUSED || plan.confirm() && !confirmed) return new Claim(branch, false, ItemStack.EMPTY, plan.line());
        if (branch == Branch.DISBAND) {
            UUID former = holder(army.faction);
            int n = Dismissal.disband(server, army);
            ServerPlayer told = former == null || former.equals(p.getUUID()) ? null : server.getPlayerList().getPlayer(former);
            if (told != null) LeaderNotify.actionBar(told, army.label() + " 军已解散（" + n + " 名）：" + p.getName().getString() + " 重新领取了信物");
        }
        if (branch == Branch.TAKEOVER) LeaderTokens.takeover(server, army, p);
        return new Claim(branch, true, issue(server, army), null);
    }

    /** 清掉玩家身上作废的信物，返回清掉的数量；有效的顺手整理外观（名字、附魔、光效按定义） */
    public static int purgeInvalid(ServerPlayer p) {
        var inv = p.getInventory();
        int n = 0;
        boolean changed = false;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (!isToken(s)) continue;
            String army = validArmy(s);
            if (army == null) {
                inv.setItem(i, ItemStack.EMPTY);
                n++;
                changed = true;
            } else {
                changed |= presentation(s, def(army), p.level().getServer(), tokenName(army));
                changed |= TokenBanners.dress(s, TokenBanners.of(p.level().getServer(), army)); // TOKBANNER1213
            }
        }
        if (changed) {
            inv.setChanged();
            p.containerMenu.broadcastChanges();
        }
        return n;
    }

    /**
     * 一份信物定义里要查注册表的那几样（附魔、稀有度），按这个服务器的附魔注册表解析一次。presentation 每 tick 对每名真人身上的每枚信物跑一遍，
     * 不在那里解析标识符、查注册表；单人游戏换存档后注册表是新的，按注册表对象认，变了重新解析
     */
    private record Look(Object registry, java.util.Map<net.minecraft.core.Holder<net.minecraft.world.item.enchantment.Enchantment>, Integer> add,
                        List<net.minecraft.core.Holder<net.minecraft.world.item.enchantment.Enchantment>> strip, net.minecraft.world.item.Rarity rarity) {}

    private static final java.util.Map<FactionDefs.TokenDef, Look> LOOKS = new java.util.IdentityHashMap<>();

    private static Look look(FactionDefs.TokenDef def, MinecraftServer server) {
        var enchantments = server.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        Look look = LOOKS.get(def);
        if (look != null && look.registry() == enchantments) return look;
        java.util.Map<net.minecraft.core.Holder<net.minecraft.world.item.enchantment.Enchantment>, Integer> add = new java.util.LinkedHashMap<>();
        for (var want : def.enchantments().entrySet()) enchantments.get(Identifier.parse(want.getKey())).ifPresent(e -> add.put(e, want.getValue()));
        List<net.minecraft.core.Holder<net.minecraft.world.item.enchantment.Enchantment>> strip = new java.util.ArrayList<>();
        for (String id : def.strip()) enchantments.get(Identifier.parse(id)).ifPresent(strip::add);
        look = new Look(enchantments, add, strip, def.rarity() == null ? null : net.minecraft.world.item.Rarity.valueOf(def.rarity().toUpperCase(java.util.Locale.ROOT)));
        LOOKS.put(def, look);
        return look;
    }

    private static boolean presentation(ItemStack stack, FactionDefs.TokenDef def, MinecraftServer server) {
        return presentation(stack, def, server, def.name());
    }

    private static boolean presentation(ItemStack stack, FactionDefs.TokenDef def, MinecraftServer server, String title) {
        boolean changed = false;
        Look look = look(def, server);
        for (var want : look.add().entrySet()) {
            if (EnchantmentHelper.getItemEnchantmentLevel(want.getKey(), stack) >= want.getValue()) continue;
            // Vanilla apply() ignores an explicitly removed enchantment component.
            if (!stack.has(DataComponents.ENCHANTMENTS)) stack.set(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
            stack.enchant(want.getKey(), want.getValue());
            changed = true;
        }
        for (var gone : look.strip()) {
            if (EnchantmentHelper.getItemEnchantmentLevel(gone, stack) == 0) continue;
            EnchantmentHelper.updateEnchantments(stack, builder -> builder.removeIf(e -> e.equals(gone)));
            changed = true;
        }
        if (def.glint() == null ? stack.has(DataComponents.ENCHANTMENT_GLINT_OVERRIDE) : !def.glint().equals(stack.get(DataComponents.ENCHANTMENT_GLINT_OVERRIDE))) {
            if (def.glint() == null) stack.remove(DataComponents.ENCHANTMENT_GLINT_OVERRIDE);
            else stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, def.glint());
            changed = true;
        }
        if (look.rarity() != null) {
            // 定义里写的是显示出来的稀有度（名字颜色）。原版给带附魔的物品自动升一档，所以身上另有附魔的信物（玩家自己加的）底子要低一档
            var rarity = look.rarity();
            if (stack.isEnchanted()) rarity = switch (rarity) {
                case RARE -> net.minecraft.world.item.Rarity.UNCOMMON;
                case EPIC -> net.minecraft.world.item.Rarity.RARE;
                default -> rarity;
            };
            if (stack.get(DataComponents.RARITY) != rarity) {
                stack.set(DataComponents.RARITY, rarity);
                changed = true;
            }
        }
        if (def.unbreakable() && !stack.has(DataComponents.UNBREAKABLE)) {
            stack.set(DataComponents.UNBREAKABLE, net.minecraft.util.Unit.INSTANCE);
            changed = true;
        }
        if (title.isEmpty()) {
            // 不带名字：显示原版名，以前发出去带名字的摘掉
            if (stack.has(DataComponents.CUSTOM_NAME)) {
                stack.remove(DataComponents.CUSTOM_NAME);
                changed = true;
            }
            return changed;
        }
        Component name = Component.literal(title);
        if (!name.equals(stack.get(DataComponents.CUSTOM_NAME))) {
            stack.set(DataComponents.CUSTOM_NAME, name);
            changed = true;
        }
        return changed;
    }

    /** 面板展示（特殊物品）：外观与 issue 相同，不生成编号、不收旧信物 */
    public static ItemStack preview(MinecraftServer server, String army) {
        return create(server, army);
    }

    public static ItemStack preview(MinecraftServer server) {
        return preview(server, LeaderArmy.ROOT_KEYED);
    }
}
