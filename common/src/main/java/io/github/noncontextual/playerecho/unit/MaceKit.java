package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

/**
 * 锤兵 kit 与单位规则的静态工具（一套大脑 S5：原 MaceFighter 只剩这些，单位类已由 BotUnit + 士兵宿主取代）。
 * 技能侧的读数与按键在 brain.skill.mace.MaceKit（不依赖游戏实体）。
 */
public final class MaceKit {
    private MaceKit() {}

    static final String KIT_CLASS = "mace";

    /** 追猎目标在线、同维度且可攻击时返回它，否则 null */
    static LivingEntity huntTarget(ServerPlayer p, UUID hunt) {
        if (hunt == null) return null;
        Player h = p.level().getServer().getPlayerList().getPlayer(hunt);
        if (h != null) return WorldScope.same(h, p) && Stance.lockable(p, h) ? h : null;
        // 首领工具左键锁定的可以是任何活体（0.8.1，AC-DEV-8）：在兵所在维度按 UUID 找
        return p.level() instanceof net.minecraft.server.level.ServerLevel w && w.getEntity(hunt) instanceof LivingEntity le
                && Stance.lockable(p, le) ? le : null;
    }

    /** 关系是敌人（relations_1207 §2，Relations.of）；中立生物冲着我方生气才算（AC-END-8）；锁定目标另由调用方优先（huntTarget / BotUnit.hostileTo） */
    public static boolean isEnemy(ServerPlayer p, LivingEntity e) {
        return BotUnit.relations.relation(p, null, e).hostile();
    }

    /** 中立生物此刻冲着 p / p 的首领 / p 的队友（记分板同队，或同一首领的兵）生气：看它的目标与 angryAt */
    public static boolean angryAtUs(ServerPlayer p, net.minecraft.world.entity.NeutralMob a) {
        LivingEntity t = a.getTarget();
        if (t != null && friendOf(p, t.getUUID())) return true;
        var ref = a.getPersistentAngerTarget();
        return ref != null && friendOf(p, ref.getUUID());
    }

    /** id 是 p 自己、p 的首领、p 的队友（记分板同队，或跟 p 同一个首领的兵） */
    public static boolean friendOf(ServerPlayer p, UUID id) {
        if (id == null) return false;
        if (id.equals(p.getUUID())) return true;
        UUID lead = leaderOf(p);
        if (id.equals(lead)) return true;
        Entity e = p.level().getEntity(id);
        if (e != null && BotUnit.relations.friendly(p, e)) return true;
        return lead != null && e instanceof ServerPlayer sp && lead.equals(leaderOf(sp));
    }

    /** 兵认的人（NullArmy.obeyed：军队的首领 / 归属人；军队没有过归属人的兵、独立重锤手是召唤者）；不是兵为 null */
    static UUID leaderOf(ServerPlayer p) {
        BotUnit unit = BotUnit.directory.player(p);
        return unit == null ? null : BotUnit.directory.leader(unit);
    }
}
