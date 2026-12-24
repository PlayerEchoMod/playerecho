package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.world.TargetMode;
import io.github.noncontextual.playerecho.unit.MaceKit;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.Rel;
import io.github.noncontextual.playerecho.unit.UnitRelations;
import io.github.noncontextual.playerecho.world.TeamCache;

import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;

/**
 * 「它是我的什么人」的唯一入口（design/army_relations.md §2.2、relations_1207.md §2）。只回答关系，不回答此刻打不打（反击记录、首领目标、姿态门槛在 Stance）。
 *
 * 事实来源是军队自己的成员表（LeaderArmy.enrolled：本军和同归属人军队的兵、现任首领、归属人、盟友），不是记分板：记分板队伍是别的命令 / 模组能改的公共状态，
 * 0.9.6 之前只看它，首领一被移出队伍兵就不认他了。记分板同队仍然算自己人（地图用队伍定的盟友，LawFight 的 protag），但它只能加人、
 * 不能把成员表里的人变成外人。
 *
 * 性能：每兵每 tick 会被调很多次。快路径 = 两次引用 / UUID 比较 + 一次队伍缓存查询（按实体号、每 tick 记忆）；只有「不同队」时才走慢路径
 *（至多两次按 UUID 的哈希查找 + 一次集合查询）。不扫实体、不建对象。
 */
public final class Relations {
    private Relations() {}

    public static boolean targetablePlayer(Player player) {
        return player != null && TargetMode.permitsCombat(player);
    }

    public static UnitRelations unitPolicy() {
        return new UnitRelations() {
            @Override public boolean friendly(ServerPlayer player, BotUnit unit, Entity target) {
                return Relations.friendly(player, unit, target);
            }

            @Override public boolean friendly(ServerPlayer player, Entity target) {
                return Relations.friendly(player, target);
            }

            @Override public boolean friendly(ServerPlayer player, Player master, UUID owner, Entity target) {
                return Relations.friendly(player, master, owner, target);
            }

            @Override public java.util.function.Predicate<Player> possibleFriends(ServerPlayer player, BotUnit unit, Player master, UUID owner) {
                var team = TeamCache.team(player);
                var army = unit.standalone() ? null : LeaderArmy.ofUnit(unit);
                return target -> target == master || target.getUUID().equals(owner) || (team != null && team == target.getTeam())
                        || army != null && army.possiblyEnrolled(target);
            }

            @Override public boolean friendlyOrSoldier(ServerPlayer player, Entity target) {
                return Relations.friendlyOrSoldier(player, target);
            }

            @Override public Rel relation(ServerPlayer player, BotUnit unit, Entity target) {
                return of(player, unit, target);
            }

            @Override public Rel hostility(ServerPlayer player, BotUnit unit, Entity target) {
                return Relations.hostility(player, unit, target);
            }

            @Override public boolean listed(ServerPlayer player, BotUnit unit, Entity target) {
                return table(player, unit == null ? NullArmy.unitOf(player) : unit, target) != Hostility.Level.NEUTRAL;
            }

            @Override public boolean ownPet(ServerPlayer player, Entity target) {
                return Relations.ownPet(player, target);
            }
        };
    }

    /** 兵 p（它的 unit，可为 null = 不是本模组的兵）看 e：是不是自己人 */
    public static boolean friendly(ServerPlayer p, BotUnit u, Entity e) {
        if (u == null) return e == p || TeamCache.teammate(p, e);
        return friendly(p, u, u.masterNow(), u.owner, e);
    }

    public static boolean friendly(ServerPlayer p, Entity e) {
        return friendly(p, NullArmy.unitOf(p), e);
    }

    /** 调用方手上已有 master / owner（空闲扫描）时用：不先查兵表，走到慢路径才查 */
    public static boolean friendly(ServerPlayer p, Player master, UUID owner, Entity e) {
        return friendly(p, null, master, owner, e);
    }

    private static boolean friendly(ServerPlayer p, BotUnit u, Player master, UUID owner, Entity e) {
        if (e == p || TeamCache.teammate(p, e)) return true;
        if (u == null) u = NullArmy.unitOf(p);
        if (master != null && e == master && followedFriend(u, e)) return true;
        // 独立单位（陪练、独立重锤手）不属于军队：只认召唤它的人，军队的首领、兵、盟友对它不是自己人
        if (u == null || u.standalone()) return e.getUUID().equals(owner);
        LeaderArmy a = LeaderArmy.ofUnit(u);
        // 召唤者只在军队从没有过归属人时算自己人（命令或测试直接生成的兵）；有归属人的军队认信物不认人（design/army_model.md S2.6）
        // 「从没有过」用落盘标记判（Tokens.unowned），不用 holder() == null：兵捡走信物、归属人清空的那一刻召唤者不能又变回自己人（army_model_addendum_1115 §1）
        // Hostile summons use the summoner's definition partition even when no token has been issued.
        return a.enrolled(e) || ArmyBossFacts.current().allied().test(a, e)
                || e.getUUID().equals(owner) && Tokens.unowned(a.faction) && !ArmyBossFacts.current().leads().test(a);
    }

    /** 此刻跟随的人是自己人，除非他是军队外的人、又被敌人表列成敌对（W2-1，coding_loop.md §W2 设计）。只在 e == 跟随的人时调 */
    private static boolean followedFriend(BotUnit u, Entity e) {
        if (u == null || u.standalone()) return true;
        LeaderArmy a = LeaderArmy.ofUnit(u);
        return a.enrolled(e) || Hostility.of(a, e) == Hostility.Level.NEUTRAL;
    }

    // ---------------- relations_1207 §2：一个入口，五层先到先得 ----------------

    /** 玩家（不是兵）看 e 也走这里（C21）：他的「军队」是他带领 / 持有的那几支，全部军队只扫一遍（自己人与表同一遍取） */
    public static Rel of(Player viewer, Entity e) {
        BotUnit u = viewer instanceof ServerPlayer sp ? NullArmy.unitOf(sp) : null;
        if (u != null) return of((ServerPlayer) viewer, u, e);
        if (viewer == e) return Rel.SELF;
        if (TeamCache.teammate(viewer, e)) return Rel.ALLY;
        Hostility.Level t = Hostility.Level.NEUTRAL;
        for (LeaderArmy a : LeaderArmy.all()) {
            if (!a.ledBy(viewer.getUUID())) continue;
            if (a.enrolled(e)) return Rel.SAME_ARMY;
            if (ArmyBossFacts.current().allied().test(a, e)) return Rel.ALLY;
            if (t == Hostility.Level.NEUTRAL) t = Hostility.of(a, e);
        }
        if (!open(e)) return Rel.NEUTRAL;
        if (t == Hostility.Level.NEUTRAL) t = solo(viewer, e);
        return decide(t, viewer instanceof ServerPlayer sp && nature(sp, e));
    }

    /** 军队看 e（自动技能按军队选人）：成员表是自己人，表是这支军队的 Hostility（含总指挥军的表、敌对 Boss 军）；没有看的人，不算生气的中立生物 */
    public static Rel of(LeaderArmy viewer, Entity e) {
        if (viewer.ledBy(e.getUUID())) return Rel.MY_LEADER;
        if (viewer.allies.contains(e.getUUID())) return Rel.ALLY;
        if (viewer.enrolled(e)) return Rel.SAME_ARMY;
        if (ArmyBossFacts.current().allied().test(viewer, e)) return Rel.ALLY;
        if (!open(e)) return Rel.NEUTRAL;
        return decide(Hostility.of(viewer, e), !(e instanceof NeutralMob) && nature(null, e));
    }

    /** 兵 p（u 可为 null：先查兵表，查不到按玩家）看 e */
    public static Rel of(ServerPlayer p, BotUnit u, Entity e) {
        if (u == null) u = NullArmy.unitOf(p);
        if (u == null) return of((Player) p, e);
        Rel kin = kin(p, u, e);
        if (kin != null) return kin;
        if (ownPet(p, e)) return Rel.ALLY;
        return hostility(p, u, e);
    }

    /** 第 1、3、4、5 层：调用方已用 friendly 排过自己人（enemyOf 的门）；宠物仍排除 */
    static Rel hostility(ServerPlayer p, BotUnit u, Entity e) {
        if (!open(e) || ownPet(p, e)) return Rel.NEUTRAL;
        if (u == null) u = NullArmy.unitOf(p);
        if (u == null) return of((Player) p, e).hostile() ? Rel.ENEMY : Rel.NEUTRAL;
        return decide(table(p, u, e), nature(p, e));
    }

    /** 层的合成（纯函数）：表给出的等级与天性取高者，其余中立 */
    static Rel decide(Hostility.Level table, boolean nature) {
        return table == Hostility.Level.ENEMY || nature ? Rel.ENEMY : Rel.NEUTRAL;
    }

    /** 第 1 层：创造 / 旁观玩家、已死的不可当敌 */
    private static boolean open(Entity e) {
        return !(e instanceof Player pl && !targetablePlayer(pl)) && !(e instanceof LivingEntity l && !l.isAlive());
    }

    /** 第 2 层（兵）：自己人是哪一种；不是自己人为 null。事实同 friendly，只是要区分种类 */
    private static Rel kin(ServerPlayer p, BotUnit u, Entity e) {
        if (e == p) return Rel.SELF;
        Player master = u.masterNow();
        if (!friendly(p, u, master, u.owner, e)) return null;
        if (master != null && e == master && followedFriend(u, e) || e.getUUID().equals(NullArmy.obeyed(u))) return Rel.MY_LEADER;
        if (!u.standalone()) {
            LeaderArmy a = LeaderArmy.ofUnit(u);
            if (a.ledBy(e.getUUID())) return Rel.MY_LEADER;
            if (a.allies.contains(e.getUUID())) return Rel.ALLY;
            if (a.enrolled(e)) return Rel.SAME_ARMY;
        }
        return Rel.ALLY;
    }

    /**
     * 第 3 层（兵）：所在军队的表（含总指挥军的表、军队之间、敌对 Boss 军）；独立单位只看借住军队的队伍与指定玩家两栏；
     * 独立敌方召唤 = 一人军队，表是所有人（双向）
     */
    static Hostility.Level table(ServerPlayer p, BotUnit u, Entity e) {
        Hostility.Level s = solo(p, e);
        if (s != Hostility.Level.NEUTRAL || u == null) return s;
        return Hostility.of(LeaderArmy.ofUnit(u), e, !u.standalone());
    }

    /** 一人军队：viewer 或 e 是开启 ffa 的独立 Bot，另一方是不同队的玩家 */
    private static Hostility.Level solo(Player viewer, Entity e) {
        if (!(e instanceof Player)) return Hostility.Level.NEUTRAL;
        boolean hostile = isFfa(viewer) || isFfa(e);
        return hostile && !TeamCache.teammate(viewer, e) ? Hostility.Level.ENEMY : Hostility.Level.NEUTRAL;
    }

    private static boolean isFfa(Entity e) {
        if (!(e instanceof ServerPlayer sp)) return false;
        BotUnit u = NullArmy.unitOf(sp);
        return u != null && !u.standalone() && LeaderArmy.ofUnit(u).ffa;
    }

    /** 第 4 层：原版敌对生物、带 sr.enemy 的玩家、正冲着我方生气的中立生物 */
    private static boolean nature(ServerPlayer p, Entity e) {
        if (e instanceof NeutralMob a) return MaceKit.angryAtUs(p, a);
        return e instanceof Enemy || e instanceof Player && e.getTags().contains("sr.enemy");
    }

    /**
     * 驯服动物（狼、猫、马…），owner 是 p 的自己人（MaceKit.friendOf：p、p 的首领、自己人、同首领的兵）。兵不主动打它：主动 / 被动门槛都跳过，
     * 只在它进了反击记录（咬过本军的兵）时还手（army_relations §9，AG1128 R4b）
     */
    public static boolean ownPet(ServerPlayer p, Entity e) {
        var owner = e instanceof TamableAnimal pet ? pet.getOwnerReference() : e instanceof AbstractHorse horse ? horse.getOwnerReference() : null;
        return owner != null && MaceKit.friendOf(p, owner.getUUID());
    }

    /** 锤战里的「自己人一列」（OthersView）：自己人，或任何本模组的兵（敌对的由调用方先排掉）——独立单位、别的首领的兵在这里算友方身位（不打穿、不朝它躲），AG1128 R4 */
    static boolean friendlyOrSoldier(ServerPlayer p, Entity e) {
        return e instanceof ServerPlayer sp && (friendly(p, sp) || NullArmy.unitOf(sp) != null);
    }
}
