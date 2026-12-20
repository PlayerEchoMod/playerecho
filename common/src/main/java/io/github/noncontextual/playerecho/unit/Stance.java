package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.world.TargetMode;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.brain.core.OrderView;
import java.util.function.BooleanSupplier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.world.entity.monster.spider.Spider;
import net.minecraft.world.item.ArrowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/**
 * 可打判定的门槛部分（leader_commands §3 公式的 stance_v3 §2 新版）：e 是本编队攻击指令的目标 ∨ 姿态门槛（gate：主动 = 主动目标 ∪ 反击 ∪ 首领正在打的 ∪ 首要目标；
 * 被动 = 反击 ∪ 首领正在打的 ∪ 首要目标；停火 = 只有首要目标）。反击记录只来自对方伤到首领或本军兵（「首领先打不算」）。
 * 另加一条指令带来的获取限制：攻击期间还没看见目标或决定先打完的兵只打贴身的与反击记录里的（§4.2）。驻扎的拴绳（§4.1）推广为牵引区，只在目标层的
 * LeashZoneBand 约束里判（按兵知道的位置、带进线滞回；v3_contracts §7 牵引区，同一事一份实现），这里不再按真实坐标另查一遍。
 * 调用方已查过基本条件与 isTeammate
 */
public final class Stance {
    private Stance() {}

    /** 追猎锁定能落在谁身上：锁定是命令不是关系（relations_1207 §2），只排除自己、死者、创造 / 旁观、记分板同队 */
    static boolean lockable(ServerPlayer p, LivingEntity e) {
        return e != p && e.isAlive() && TargetMode.permitsCombat(e) && !io.github.noncontextual.playerecho.world.TeamCache.teammate(p, e);
    }

    /** u = null（不是 NULL 兵）或视图为 NONE（无首领的兵）：现行 isEnemy，不看反击记录 */
    public static boolean attackable(ServerPlayer p, LivingEntity e, BotUnit u) {
        if (!TargetMode.permitsCombat(e)) return false;
        OrderView v = u == null ? null : u.view;
        if (v == null || v.none()) return BotUnit.relations.hostility(p, u, e).hostile();
        if (e.getUUID().equals(v.attack())) return true;
        boolean counter = v.countered(e.getUUID());
        // 号角召来途中（N20）：只还手贴身打我的，别的一概不接
        if (v.gate() == OrderView.Gate.RECALL) return recall(counter, p.distanceTo(e));
        boolean primary = v.primary(e.getUUID());
        OrderView.Gate g = v.gate();
        if (!gate(g, counter, v.leaderHit(e.getUUID()), primary, () -> g == OrderView.Gate.HOSTILE ? passive(p, e) : active(p, e, u))) return false;
        return !u.atkRestrict || counter || e.getId() == u.finishId || p.distanceTo(e) <= BotUnit.BUSY_WITHIN;
    }

    /** 只认反击记录的目标（Relations.ownPet）：在本军反击记录里，且姿态门槛放行反击（停火不打，号角召来途中只打贴身的） */
    static boolean counterOnly(ServerPlayer p, LivingEntity e, BotUnit u) {
        if (!TargetMode.permitsCombat(e) || !u.membership().hasCounter(e.getUUID(), p.level().getServer().getTickCount())) return false;
        OrderView v = u.view;
        if (v == null || v.none()) return true;
        if (v.gate() == OrderView.Gate.RECALL) return recall(true, p.distanceTo(e));
        return gate(v.gate(), true, false, false, () -> false);
    }

    /**
     * 姿态门槛的真值表（stance_v3 §2，纯函数）：counter = 在反击记录里，leader = 首领正在打的，primary = 本编队首要目标，own = 姿态自己的那一类
     * （主动 = active，隐身投送途中 = 敌对生物 / 生气的中立；只在要用时才算）。RECALL 不经这里（recall）
     */
    public static boolean gate(OrderView.Gate g, boolean counter, boolean leader, boolean primary, BooleanSupplier own) {
        return switch (g) {
            case ENEMY, HOSTILE -> counter || leader || primary || own.getAsBoolean();
            case PASSIVE -> counter || leader || primary;
            case CEASEFIRE -> primary;
            case RECALL -> false;
        };
    }

    /**
     * 坚守原地（stance_v3 §3，作者 11-07）：脚不动，只打站在原地够得着的——近战触及内，或身上有能用的远程武器（弓 + 箭、弩 + 箭 / 烟花或已上弦、三叉戟）且看得见。
     * 不在坚守原地的兵恒为 true
     */
    public static boolean reachable(ServerPlayer p, LivingEntity e, BotUnit u) {
        if (u == null || !u.holdSpot.standing()) return true;
        if (Sight.inReachSeen(p, e, Range.MELEE_REACH)) return true;
        return ranged(p) && io.github.noncontextual.playerecho.brain.perception.LosCache.sees(p, e);
    }

    public static boolean ranged(ServerPlayer p) {
        boolean bow = false, crossbow = false, arrows = false, rockets = false;
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty()) continue;
            if (ItemCaps.trident(s) || ItemCaps.crossbow(s) && CrossbowItem.isCharged(s)) return true;
            bow |= s.is(Items.BOW);
            crossbow |= ItemCaps.crossbow(s);
            arrows |= s.getItem() instanceof ArrowItem;
            rockets |= ItemCaps.combatFirework(s);
        }
        return bow && arrows || crossbow && (arrows || rockets);
    }

    /** 召来途中的可打（AC-HORN-RECALL-1）：在反击记录里且在 BUSY_WITHIN 格内 */
    public static boolean recall(boolean counter, double dist) {
        return counter && dist <= BotUnit.BUSY_WITHIN;
    }

    /** 主动门槛：关系是敌人；中立生物（neutral，含猪灵、亮处蜘蛛）只认生气的和表上列了的（relations_1207 §2） */
    public static boolean active(ServerPlayer player, LivingEntity target, BotUnit u) {
        if (!neutral(target)) return BotUnit.relations.hostility(player, u, target).hostile();
        if (BotUnit.relations.ownPet(player, target)) return false;
        return passive(player, target) || BotUnit.relations.listed(player, u, target);
    }

    /** 敌对生物 ∨（中立生物 ∧ 冲着我们生气）：原被动门槛，现用于隐身投送途中（HOSTILE）与主动目标里的中立生物 */
    public static boolean passive(ServerPlayer p, LivingEntity e) {
        if (BotUnit.relations.ownPet(p, e)) return false;
        boolean neutral = neutral(e);
        if (e instanceof Enemy && !neutral) return true;
        return neutral && angryAtUs(p, e);
    }

    /**
     * 中立生物按原版行为定（§3 表）：实现 Angerable 的全部；猪灵（不含蛮兵，1.21.11 里它实现 Monster、不实现 Angerable）；
     * 蜘蛛、洞穴蜘蛛在眼睛处亮度 ≥ 0.5 时（SpiderEntity 的 TargetGoal 在这时不启动，洞穴蜘蛛继承它）
     */
    public static boolean neutral(LivingEntity e) {
        return e instanceof NeutralMob || e instanceof Piglin || e instanceof Spider s && s.getLightLevelDependentMagicValue() >= 0.5f;
    }

    private static boolean angryAtUs(ServerPlayer p, LivingEntity e) {
        if (e instanceof NeutralMob a) return MaceKit.angryAtUs(p, a);
        return e instanceof Mob m && m.getTarget() != null && MaceKit.friendOf(p, m.getTarget().getUUID());
    }
}
