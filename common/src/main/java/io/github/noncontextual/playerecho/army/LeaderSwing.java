package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.unit.IdleFacts;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.core.Dbg;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

/**
 * 首领目标先验的事件源（docs/SKILLS.md §6.10）：玩家左键攻击实体（PlayerEntity.attack 入口，打没打中都算）、玩家挨打（applyDamage 入口），
 * 交给 LeaderCalls.leaderEvent，由跟这名玩家的兵当场做视线检查、各自记住。原版 getAttacking 只在伤害生效后更新，首领砍的目标正被士兵围着时
 * 伤害常被受击无敌吃掉；getAttacker 会留着 100 tick、换了维度也不清。砍到同队的人（挡在中间的士兵）不算；兵自己的出手不算。
 */
public final class LeaderSwing {
    private static final Dbg.Gate SWINGS = Dbg.Gate.strict(100);

    private LeaderSwing() {}

    public static void attacked(Player p, Entity target) {
        // 空闲社交层：自己人 / 首领空手捶兵（兵自己的出手也算，队友之间的打闹）
        IdleFacts.poke(p, target);
        if (!(p instanceof ServerPlayer sp) || !(target instanceof LivingEntity l) || Relations.of(p, target).friendly() || BotInput.active(sp) != null) return;
        if (InputSession.debug) {
            // 同一人连砍同一目标只每 100 tick 打一行（0.8.9 实机同一行 12063 次，TODO 4zal）
            String suffix = SWINGS.line(p.getUUID(), target.getName().getString(), sp.level().getServer().getTickCount());
            if (suffix != null) ModLog.LOG.info("[leader] {} attacks {}{}", p.getName().getString(), target.getName().getString(), suffix);
        }
        LeaderCalls.leaderEvent(sp, l, false);
    }

    public static void hurt(Player p, DamageSource source) {
        if (p instanceof ServerPlayer sp) LeaderTokens.memberHurt(sp, source);
        if (!(p instanceof ServerPlayer sp) || !(source.getEntity() instanceof LivingEntity a) || a == p || Relations.of(p, a).friendly()
                || BotInput.active(sp) != null) return;
        LeaderCalls.leaderEvent(sp, a, true);
    }
}
