package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.world.TeamCache;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** 领袖信物在谁手里：易手、掉落、图腾触发 */
public final class LeaderTokens {
    private LeaderTokens() {}

    /**
     * 一名归属人的队伍（design/army_model.md §5.2；原版一名玩家只能在一个队伍里，所以队伍跟着人走）：他已经在不是本模组建的队伍里
     *（地图队伍）→ 用那个；否则 → 他名下的军队里顺序最靠前那支的队伍；名下没有军队 → null。name = 他在记分板上的名字（他可以不在线）
     */
    static net.minecraft.world.scores.PlayerTeam holderTeam(MinecraftServer server, UUID person, String name) {
        var now = server.getScoreboard().getPlayersTeam(name);
        if (now != null && !ArmyTeams.armyTeam(now)) return now;
        for (LeaderArmy a : LeaderArmy.all()) if (person.equals(a.holder())) return ArmyTeams.armyTeam(server, a.faction);
        return null;
    }

    /**
     * 原版触发不死图腾的那一处（mixin/LivingEntityMixin；只在玩家身上触发）：被触发的那一枚是有效信物 → 那支军队的信物编号当场清空，
     * 坠虚空排到下一次 trackTotem（时机同改前；这里在伤害结算里，不动兵表）。带兵标记的假人触发的不算（它当不了首领）。
     * 按被触发的那一枚判，不按「信物不见了 + 用过不死图腾的次数涨了」（design/army_model.md S2.2）：那种判法一名玩家只记得住一支军队，
     * 背包里的信物同一 tick 被挪走而副手的普通图腾弹掉也会算成信物触发
     */
    public static void tokenPopped(ServerPlayer player, ItemStack used) {
        if ((player.getTags().contains(NullArmy.TAG) || player.getTags().contains(NullArmy.FIGHTER_TAG)) && !ArmyBossFacts.current().player().test(player.getUUID())) return;
        String army = Tokens.validArmy(used);
        if (army == null) return;
        Tokens.consumed(army);
        // 坠不坠虚空是阵营文件里信物的一个字段（voidOnPop，只有 NULL 是 true）；别的阵营的信物被用掉只是没了，军队留下
        if (Tokens.def(army).voidOnPop()) BotSpawning.POPPED.add(new BotSpawning.Popped(player.getName().getString(), army));
    }

    /** LivingEntityMixin：原版判不死图腾之前、图腾刚弹掉之后。boss 秒换图腾（BossSummons.refill），别人什么都不做 */
    public static void bossTotem(ServerPlayer player) {
        ArmyBossFacts.current().refillTotem().accept(player);
    }

    /** LivingEntityMixin：图腾刚弹掉（boss 的普通图腾 → 图腾弹出波，JamatoBoss.popped） */
    public static void bossTotemPopped(ServerPlayer player, ItemStack used) {
        ArmyBossFacts.current().poppedTotem().accept(player, used);
    }

    /** 这名兵所在军队的现任首领（记在军队上，LeaderArmy.leader；每支军队同一套，design/army_model.md S2.1） */
    static UUID leaderOf(BotUnit u) {
        return LeaderArmy.ofUnit(u).leader;
    }

    /** 出兵后传送门不收兵的 tick 数：够走出门框；之后站在门里的时间按原版累计 */
    public static final int PORTAL_GUARD = 60;
    static final List<String> SWEPT = new ArrayList<>();
    /**
     * 一支军队的首领 = 带着它有效信物（Tokens.carries：背包、鼠标上、自带合成格）、且不带本模组兵标记的在线玩家（含外部假人）；
     * 一名玩家带几件就是几支军队的首领（design/army_model.md S2.3）。信物被触发（tokenPopped 记下的）：那支军队坠入虚空
     *（只坠 Bot 的 tokenBound 为 true 的成员，ontology §6）。
     * 分两步（§2.5，一个编号只认一枚）：先收集每名在线真人带着哪几支军队的信物，再按军队裁定谁的那一枚算数。
     * 分两步是为了不误删：甲把信物放进箱子、乙同一 tick 取走时，不能因为先扫到乙就把乙手里的当成复制品。
     * 成本：每名真人扫一遍身上 48 格；之后每支军队一次，O(带着这支军队信物的人数)
     */
    static void trackTotem(MinecraftServer server) {
        for (BotSpawning.Popped pop : BotSpawning.POPPED) Dismissal.voidAll(server, pop.holder(), pop.army());
        BotSpawning.POPPED.clear();
        Tokens.giveBack(server);
        List<LeaderArmy> armies = LeaderArmy.all();
        for (LeaderArmy a : armies) a.carriers.clear();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            // boss 是带兵标记的假人、又是他那支军队的首领（JamatoBoss）
            if ((p.getTags().contains(NullArmy.TAG) || p.getTags().contains(NullArmy.FIGHTER_TAG)) && !ArmyBossFacts.current().player().test(p.getUUID())) continue;
            if (Tokens.sweep(p, SWEPT) > 0) LeaderNotify.actionBar(p, "已清理失效的信物");
            for (int i = 0; i < SWEPT.size(); i++) {
                LeaderArmy a = LeaderArmy.byId(SWEPT.get(i));
                if (a != null) a.carriers.add(p);
            }
        }
        for (LeaderArmy a : armies) {
            if (FactionDefs.customArmy(a.faction)) {
                ServerPlayer boss = a.leader == null ? null : server.getPlayerList().getPlayer(a.leader);
                BotUnit unit = boss == null ? null : NullArmy.unitOf(boss);
                if (unit == null || !boss.isAlive() || LeaderArmy.ofUnit(unit) != a) a.leader = null;
                continue;
            }
            // 归属人在这一遍里带着 → 他那一枚算数；他下线时带着（下线那一刻确认过）→ 算数的那一枚在他存档的背包里。
            // 这两种情况下别人身上的同编号物品是复制品，清掉。否则（他在线而信物已不在他身上、或从没有过归属人）→ 在线列表里第一个带着的人
            UUID holder = a.holder();
            boolean away = holder != null && Tokens.carriedAway(a.faction) && server.getPlayerList().getPlayer(holder) == null;
            ServerPlayer keep = null;
            if (holder != null) for (int i = 0; i < a.carriers.size() && keep == null; i++) if (a.carriers.get(i).getUUID().equals(holder)) keep = a.carriers.get(i);
            if (keep == null && !away && !a.carriers.isEmpty()) keep = a.carriers.get(0);
            for (int i = 0; i < a.carriers.size(); i++) {
                ServerPlayer copy = a.carriers.get(i);
                if (copy == keep || Tokens.strip(copy, a.faction) == 0) continue;
                String with = keep != null ? keep.getName().getString() : Tokens.holderName(a.faction);
                LeaderNotify.actionBar(copy, "已清除复制的" + a.label() + "信物：有效的那一枚在 " + with + " 身上");
            }
            // leader 先写再做换人的事：换人时要按新的归属人重算队伍，同一 tick 里另一支军队也可能换到同一个人
            UUID was = a.leader;
            a.leader = keep == null ? null : keep.getUUID();
            if (keep != null && !keep.getUUID().equals(was)) holderChanged(server, a, keep);
            // 档案里的「在归属人身上」：有人带着 = 在（换人的那一刻 holderChanged 已写）；归属人在线而没人带着 = 不在。
            // 归属人不在线时不动，那是他下线那一刻判的
            else if (keep != null) Tokens.carried(server, a.faction, true);
            else if (!away && holder != null && server.getPlayerList().getPlayer(holder) != null) Tokens.carried(server, a.faction, false);
        }
    }

    /**
     * 一支军队有了新首领（上一 tick 的首领不是他）。归属人换了人（design/army_model.md §2.4）：档案落盘；新旧两人各自重算队伍，名下军队的兵跟着走。
     * 没人带着之后同一个人再带上也经过这里：归属人没变，档案和队伍都不动，只有通知。每支军队同一套
     */
    static void holderChanged(MinecraftServer server, LeaderArmy army, ServerPlayer p) {
        UUID former = army.holder();
        String formerName = Tokens.holderName(army.faction);
        Tokens.holderConfirmed(server, p, army);
        NullCrew.leaderChanged(server, p.getUUID());
        p.removeTag("sr.enemy");
        boolean changed = !p.getUUID().equals(former);
        if (changed) {
            if (former != null) NullArmy.reteam(server, former, formerName);
            NullArmy.reteam(server, p.getUUID(), p.getScoreboardName());
            // 换人最常见的是敌人夺走信物，夺的人此前多半在这支军队的反击记录、首领正在打的、首要目标里：把他拿掉；
            // 他名下别的军队和这支军队从此是自己人，两边互相记着的兵也拿掉。别的敌人照旧记着（只清成了自己人的，不整表清空）。
            // 攻击令不用在这里丢：目标成了自己人，LeaderArmy.attackTick 下一 tick 就取消它。O(在场兵数 × 他名下军队数)，只在换人事件里
            NullArmy.forgetFriend(army, p.getUUID());
            for (LeaderArmy other : LeaderArmy.all()) {
                if (other == army || !p.getUUID().equals(other.holder())) continue;
                for (BotUnit u : NullArmy.UNITS.values()) {
                    if (u.standalone()) continue;
                    if (LeaderArmy.ofUnit(u) == army) NullArmy.forgetFriend(other, u.id);
                    else if (LeaderArmy.ofUnit(u) == other) NullArmy.forgetFriend(army, u.id);
                }
            }
        }
        String notice = army.label() + " 首领：" + p.getName().getString();
        for (ServerPlayer recipient : server.getPlayerList().getPlayers()) LeaderNotify.actionBar(recipient,
                changed && recipient.getUUID().equals(former) ? army.label() + " 队伍：已退出" : notice);
    }

    /**
     * 别人在信物没人带着时领了首领 kit（army_model_addendum_1115 §7）：接管，不解散。兵全部留下；各编队的命令回到出兵默认（跟随首领 = 跟随他），
     * 姿态、编队划分、模板、方块与地形开关、敌人表都不动。归属人换人的其余几件事（队伍、反击记录、原归属人成外人）在他下一 tick 带上新信物时
     * 由 holderChanged 做，同捡起信物。事件：O(编队数)
     */
    static void takeover(MinecraftServer server, LeaderArmy army, ServerPlayer by) {
        UUID former = army.holder();
        // 归属人自己（信物丢了、被 /clear）再领：不是换人，命令不动
        if (!by.getUUID().equals(former)) army.resetOrders();
        ServerPlayer told = former == null || former.equals(by.getUUID()) ? null : server.getPlayerList().getPlayer(former);
        if (told != null) LeaderNotify.actionBar(told, army.label() + " 军被 " + by.getName().getString() + " 接管");
        ModLog.LOG.info("[leader] {} 军队被 {} 接管：兵留下 {} 名，命令回到默认", army.faction, by.getName().getString(), NullArmy.strength(army));
    }

    /**
     * 兵捡起了自己军队的有效信物（TokenItems.pickedUp，拾取事件）：这支军队没有了归属人，原归属人成了外人——摘出盟友表、重算他的队伍
     *（名下没有别的军队就离开本模组的队伍），所以他再打兵会被还手、主不主动打他看交战姿态。命令不变，没人能下令。O(在线玩家数)，只在事件里
     */
    static void tokenBorne(MinecraftServer server, ServerPlayer soldier, String armyId) {
        BotUnit u = NullArmy.BY_ID.get(soldier.getUUID());
        LeaderArmy army = LeaderArmy.byId(armyId);
        if (u == null || u.standalone() || army == null || LeaderArmy.ofUnit(u) != army) return;
        String[] former = Tokens.borne(server, army, soldier.getName().getString().toLowerCase(Locale.ROOT));
        army.leader = null;
        if (former != null) {
            UUID id = UUID.fromString(former[0]);
            NullArmy.reteam(server, id, former[1]);
            ServerPlayer was = server.getPlayerList().getPlayer(id);
            if (was != null) LeaderNotify.actionBar(was, army.label() + " 的信物被 " + soldier.getName().getString() + " 拿走：你现在是外人");
        }
        ModLog.LOG.info("[leader] {} 的信物在兵 {} 身上：军队没有归属人", army.faction, soldier.getName().getString());
    }

    /**
     * 拿着信物的兵死亡或离场（mixin：ServerPlayerEntity.onDeath 开头、PlayerManager.remove 开头）：它身上的信物一律掉在原地（B3、B4），
     * 不看 keepInventory，也不随消失诅咒消失。作废的旧信物一样丢下（地上的作废信物被真人捡起时清掉）。只看兵：带兵标记的假人
     */
    static void dropTokens(ServerPlayer soldier) {
        if (!soldier.getTags().contains(NullArmy.TAG) || !(soldier.level() instanceof ServerLevel w)) return;
        var inv = soldier.getInventory();
        boolean boss = ArmyBossFacts.current().player().test(soldier.getUUID());
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty() || !Tokens.isToken(s)) continue;
            String army = Tokens.validArmy(s);
            inv.setItem(i, ItemStack.EMPTY);
            // Bot 首领的信物按军队文件 token.onLeaderDeath：vanish 随他消失；drop 掉在原地仍有效，真人捡起接手有限的残军（ontology §9.5）
            if (boss && !Tokens.dropsOnLeaderDeath(army)) continue;
            net.minecraft.world.entity.item.ItemEntity drop = new net.minecraft.world.entity.item.ItemEntity(w, soldier.getX(), soldier.getY() + 0.5, soldier.getZ(), s);
            drop.setDefaultPickUpDelay();
            w.addFreshEntity(drop);
            if (army != null) Tokens.unborne(w.getServer(), army, soldier.getName().getString().toLowerCase(Locale.ROOT));
        }
    }

    /** 自己的首领和自己人不进反击记录、不当目标（`-Dplayerecho.leaderImmune=false` 回到只看记分板队伍） */
    public static boolean LEADER_IMMUNE = !"false".equals(SwitchRegistry.property("playerecho.leaderImmune"));
    public static void memberHurt(ServerPlayer p, net.minecraft.world.damagesource.DamageSource src) {
        BotUnit u = NullArmy.BY_ID.get(p.getUUID());
        if (u == null || u.standalone() || !(src.getEntity() instanceof LivingEntity a) || a == p
                || (LEADER_IMMUNE ? Relations.friendly(p, u, a) : TeamCache.teammate(p, a)) && !Relations.ownPet(p, a)) return;
        if (a instanceof Player pl && (!Relations.targetablePlayer(pl))) return;
        // 自己的首领（现在持有效信物的人）和自己人永远不进反击记录，不管记分板队伍对不对得上（群 11-14：「有 totem 的情况下 null 会攻击我」
        // 「给自己首领的图腾打没了」「重新领一下图腾就好了」）。首领拿着信物但还没领首领 Kit 时不在军队队伍里（Tokens.NEEDS_KIT），
        // 别的模组 / 命令也会把他移出队伍；这时他的横扫、溅射伤到自己的兵，原来会被当成敌人记下来，全军还手
        LeaderArmy.ofUnit(u).counter.hit(a.getUUID(), p.level().getServer().getTickCount());
    }
}
