package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.platform.Hooks;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import io.github.noncontextual.playerecho.brain.core.Prof;

/**
 * 交战量（docs/design/combat_nav.md §1，「省下的开销是不是因为兵不再接敌」的对照）：dev profile 开着时按攻击方 / 死者的计分板队伍记
 * combat:hit:&lt;队&gt;（玩家打中玩家的次数，含远程，盾挡住的算 blocked）、combat:dmg10:&lt;队&gt;（实际掉血 ×10）、combat:death:&lt;队&gt;、
 * combat:firstHit:&lt;队&gt;（每名攻击方第一次打中离 profile on 的 tick 数，均值 = 平均首次接敌时间）。只读事件，不改行为；监听全服只挂一次
 */
public final class CombatTally {
    private CombatTally() {}

    private static boolean hooked;
    private static int startTick;
    private static final Set<UUID> FIRST = new HashSet<>();

    public static void clearRuntime() {
        startTick = 0;
        FIRST.clear();
    }

    /** profile on（清零）时调：记起点 tick、清首次打中的名单 */
    public static void reset(int now) {
        startTick = now;
        FIRST.clear();
        if (hooked) return;
        hooked = true;
        Hooks.AFTER_DAMAGE.register((e, src, base, taken, blocked) -> {
            if (!Prof.profile || !(e instanceof ServerPlayer) || !(src.getEntity() instanceof ServerPlayer a) || a == e) return;
            String team = team(a);
            Prof.count(blocked ? "combat:blocked:" + team : "combat:hit:" + team, 1);
            Prof.count("combat:dmg10:" + team, Math.round(taken * 10));
            if (FIRST.add(a.getUUID())) Prof.count("combat:firstHit:" + team, a.level().getServer().getTickCount() - startTick);
        });
        Hooks.AFTER_DEATH.register((e, src) -> {
            if (Prof.profile && e instanceof ServerPlayer p) Prof.count("combat:death:" + team(p), 1);
        });
    }

    private static String team(Entity e) {
        return e.getTeam() == null ? "-" : e.getTeam().getName();
    }
}
