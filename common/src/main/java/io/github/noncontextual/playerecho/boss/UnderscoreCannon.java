package io.github.noncontextual.playerecho.boss;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.RoleSkills;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.weapons.MobOrbital;
import io.github.noncontextual.playerecho.weapons.MobOrbitalConfig;
import io.github.noncontextual.playerecho.weapons.WitherCannon;
import io.github.noncontextual.playerecho.weapons.WitherCannonPattern;
import io.github.noncontextual.playerecho.world.SkyDrop;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 特殊角色「_________」（Spoke / NULL 军团下属）在场时自己放的技能（special_role_autoskills_1210）：
 * 凋零轨道炮（按战局距离与目标高度选模板）与怪物轨道炮（复用 MobOrbital 的投放）。
 * /pecho summon 召出的 Boss 军照旧只放凋零炮、不看开关；玩家军看首领面板「特殊角色自动技能」的开关（LeaderArmy.roleSkills，缺省全关），
 * 且只在 _________ 此刻在场、存活、属于本军时由它自己放
 */
public final class UnderscoreCannon {
    private UnderscoreCannon() {}

    static final int CHECK_EVERY = 20;
    /** Boss 军（/pecho summon）的首发静默：同玩家军 2.5 分钟（special_role_autoskills_1210.md） */
    static final int QUIET_TICKS = 3000;
    /** 玩家军开关打开后的首波凋零炮静默：2.5 分钟（gate_network_1210 §11.1 同口径） */
    static final int PLAYER_QUIET_TICKS = 3000;
    /** 释放完六波后开始计算全军共享冷却：3 分钟 = 3600 tick */
    static final int COOLDOWN_TICKS = 3600;
    static final double MIN_RANGE = 12.0, MAX_RANGE = 96.0;
    /** 怪物轨道炮：射程与冷却同 Boss 的 mobOrbital 手法（BossSummons.fireHandRecipe） */
    static final double MOB_MIN = 10, MOB_MAX = 96;
    static final int MOB_COOLDOWN = 600;

    private static final Map<UUID, Integer> NEXT_AT = new HashMap<>(), MOB_NEXT_AT = new HashMap<>();

    public static void clear() {
        NEXT_AT.clear();
        MOB_NEXT_AT.clear();
    }

    static boolean isUnderscore(BotUnit u) {
        return u != null && u.spec != null && u.spec.actions().contains("underscoreCannon");
    }

    /**
     * 这项技能此刻该不该由 _________ 自己放：present = 在场、存活、属于这支军队且不在待命 / 只自卫；
     * Boss 军（/pecho summon）只放凋零炮、不看开关；玩家军看开关 on
     */
    static boolean fires(boolean present, boolean bossArmy, Set<String> on, String skill) {
        if (!present) return false;
        if (bossArmy) return RoleSkills.WITHER.equals(skill);
        return on.contains(skill);
    }

    public static void tick(MinecraftServer server) {
        int now = server.getTickCount();
        if (now % CHECK_EVERY != 0) return;
        for (BotUnit u : NullArmy.units().values()) {
            if (!isUnderscore(u) || u.standalone()) continue;
            LeaderArmy army = LeaderArmy.ofUnit(u);
            if (army == null) continue;
            ServerPlayer self = server.getPlayerList().getPlayer(u.id);
            boolean present = self != null && self.isAlive() && !u.command.held() && !u.combatDefendOnly();
            boolean boss = BossSummons.isBossArmy(army.faction);
            boolean wither = fires(present, boss, army.roleSkills, RoleSkills.WITHER), mobs = fires(present, boss, army.roleSkills, RoleSkills.MOBS);
            // 开关关着时忘掉静默起点：再打开从头等 2.5 分钟
            if (!wither && !boss) NEXT_AT.remove(u.id);
            if (!mobs) MOB_NEXT_AT.remove(u.id);
            if (!wither && !mobs) continue;
            LivingEntity target = u.target;
            if (target == null || !target.isAlive() || !io.github.noncontextual.playerecho.brain.mt.WorldScope.same(target, self)) continue;
            double dist = self.distanceTo(target);
            if (wither) wither(u, self, army.faction, target, dist, now, boss ? QUIET_TICKS : PLAYER_QUIET_TICKS);
            if (mobs) mobs(u, self, target, dist, now);
        }
    }

    private static void wither(BotUnit u, ServerPlayer self, String faction, LivingEntity target, double dist, int now, int quiet) {
        int readyAt = NEXT_AT.computeIfAbsent(u.id, id -> now + quiet);
        if (now < readyAt || WitherCannon.salvoActive(u.id) || WitherCannon.factionCooling(faction, now)) return;
        if (dist < MIN_RANGE || dist > MAX_RANGE) return;
        WitherCannonPattern.Template tpl = AutoSkills.pickTacticalTemplate(dist, target.getY() - self.getY(), target.isFallFlying());
        UUID trackPlayer = target instanceof ServerPlayer sp ? sp.getUUID() : null;
        WitherCannon.launchTemplate(self.level(), self, target.blockPosition(), tpl, trackPlayer, faction, COOLDOWN_TICKS);
        ModLog.LOG.info("[cannon] _________ launched {} at {} (dist={}, faction={})", tpl.id(), target.getName().getString(), Math.round(dist), faction);
    }

    /** 怪物轨道炮：身上有设置过的 Mob Orbital 竿按竿的载荷，没有按 Boss 的缺省载荷（监守者 ×4）；目标头顶 SkyDrop.HEIGHT 格投放 */
    private static void mobs(BotUnit u, ServerPlayer self, LivingEntity target, double dist, int now) {
        int readyAt = MOB_NEXT_AT.computeIfAbsent(u.id, id -> now + QUIET_TICKS);
        if (now < readyAt || dist < MOB_MIN || dist > MOB_MAX) return;
        if (target.level().getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL) return;
        MobOrbitalConfig cfg = null;
        var inv = self.getInventory();
        for (int i = 0; i < inv.getContainerSize() && cfg == null; i++)
            if (MobOrbital.isRod(inv.getItem(i)) && !MobOrbital.config(inv.getItem(i)).empty()) cfg = MobOrbital.config(inv.getItem(i));
        if (cfg == null) return;
        BlockPos base = target.blockPosition().above();
        Vec3 origin = new Vec3(base.getX() + 0.5, Math.min(base.getY() + SkyDrop.HEIGHT, target.level().getMaxY() - 2), base.getZ() + 0.5);
        String team = self.getTeam() == null ? null : self.getTeam().getName();
        if (MobOrbital.drop(self.level(), origin, cfg, team) <= 0) return;
        MOB_NEXT_AT.put(u.id, now + MOB_COOLDOWN);
        ModLog.LOG.info("[mob orbital] _________ -> {} (dist={})", target.getName().getString(), Math.round(dist));
    }
}
