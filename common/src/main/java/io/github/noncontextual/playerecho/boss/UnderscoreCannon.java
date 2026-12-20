package io.github.noncontextual.playerecho.boss;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.kits.Abilities;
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
 * 打法动作 underscoreCannon 安排时机的两项成员能力（ontology §5.1，special_role_autoskills_1210）：凋零轨道炮（按战局距离与目标高度选模板）
 * 与生物轨道炮（复用 MobOrbital 的投放，放一次扣一根竿）。资格 = 这支军队的信物开着这项能力 + 军队授权了这名成员（LeaderArmy.grants，
 * 召唤模板的授权见 FactionTemplate.memberGrants）；只在成员此刻在场、存活、属于本军时由它自己放
 */
public final class UnderscoreCannon {
    private UnderscoreCannon() {}

    /** 打法动作 id（只决定时机，不给资格） */
    static final String ACTION = "underscoreCannon";
    static final int CHECK_EVERY = 20;
    /** 首发静默：2.5 分钟（special_role_autoskills_1210.md、gate_network_1210 §11.1 同口径） */
    static final int QUIET_TICKS = 3000;
    static final Abilities.Ability WITHER = Abilities.byId(Abilities.WITHER_CANNON), MOBS = Abilities.byId(Abilities.MOB_ORBITAL);

    private static final Map<UUID, Integer> NEXT_AT = new HashMap<>(), MOB_NEXT_AT = new HashMap<>();

    public static void clear() {
        NEXT_AT.clear();
        MOB_NEXT_AT.clear();
    }

    static boolean timed(BotUnit u) {
        return u != null && u.spec != null && u.spec.actions().contains(ACTION);
    }

    /** 这项能力此刻该不该由这名成员自己放：present = 在场、存活、属于这支军队且不在待命 / 只自卫；资格看信物与授权 */
    static boolean fires(boolean present, Abilities.Token token, Set<String> grants, String bot, String ability) {
        return present && Abilities.memberAllows(token, grants, bot, ability);
    }

    public static void tick(MinecraftServer server) {
        int now = server.getTickCount();
        if (now % CHECK_EVERY != 0) return;
        for (BotUnit u : NullArmy.units().values()) {
            if (!timed(u) || u.standalone()) continue;
            LeaderArmy army = LeaderArmy.ofUnit(u);
            if (army == null) continue;
            ServerPlayer self = server.getPlayerList().getPlayer(u.id);
            boolean present = self != null && self.isAlive() && !u.command.held() && !u.combatScope.combatDefendOnly();
            Set<String> bossGrants = BossSummons.memberGrants(army.faction), grants = bossGrants == null ? army.grants : bossGrants;
            boolean boss = bossGrants != null;
            Abilities.Token token = army.token();
            boolean wither = fires(present, token, grants, u.spec.bot(), WITHER.id()), mobs = fires(present, token, grants, u.spec.bot(), MOBS.id());
            // 授权关着时忘掉静默起点：再打开从头等 2.5 分钟（召唤的军队授权不变，不清）
            if (!wither && !boss) NEXT_AT.remove(u.id);
            if (!mobs) MOB_NEXT_AT.remove(u.id);
            if (!wither && !mobs) continue;
            LivingEntity target = u.target;
            if (target == null || !target.isAlive() || !io.github.noncontextual.playerecho.brain.mt.WorldScope.same(target, self)) continue;
            double dist = self.distanceTo(target);
            if (wither) wither(u, self, army.faction, target, dist, now);
            if (mobs) mobs(u, self, army.faction, target, dist, now);
        }
    }

    private static void wither(BotUnit u, ServerPlayer self, String faction, LivingEntity target, double dist, int now) {
        int readyAt = NEXT_AT.computeIfAbsent(u.id, id -> now + QUIET_TICKS);
        if (now < readyAt || WitherCannon.salvoActive(u.id) || WitherCannon.factionCooling(faction, now)) return;
        var wither = Abilities.tuned(faction, WITHER.id());
        if (dist < wither.minRange() || dist > wither.maxRange()) return;
        WitherCannonPattern.Template tpl = AutoSkills.pickTacticalTemplate(dist, target.getY() - self.getY(), target.isFallFlying());
        UUID trackPlayer = target instanceof ServerPlayer sp ? sp.getUUID() : null;
        WitherCannon.launchTemplate(self.level(), self, target.blockPosition(), tpl, trackPlayer, faction, wither.cooldown());
        ModLog.LOG.info("[cannon] {} launched {} at {} (dist={}, faction={})", self.getName().getString(), tpl.id(), target.getName().getString(), Math.round(dist), faction);
    }

    /** 生物轨道炮：身上设置过的竿按竿的载荷投到目标头顶 SkyDrop.HEIGHT 格，成功后扣一根（同真人 MobOrbital.use）；没有竿不放 */
    private static void mobs(BotUnit u, ServerPlayer self, String faction, LivingEntity target, double dist, int now) {
        int readyAt = MOB_NEXT_AT.computeIfAbsent(u.id, id -> now + QUIET_TICKS);
        var mobs = Abilities.tuned(faction, MOBS.id());
        if (now < readyAt || dist < mobs.minRange() || dist > mobs.maxRange()) return;
        if (target.level().getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL) return;
        var inv = self.getInventory();
        int slot = MobOrbital.loadedRod(inv.getNonEquipmentItems());
        if (slot < 0) return;
        MobOrbitalConfig cfg = MobOrbital.config(inv.getItem(slot));
        BlockPos base = target.blockPosition().above();
        Vec3 origin = new Vec3(base.getX() + 0.5, Math.min(base.getY() + SkyDrop.HEIGHT, target.level().getMaxY() - 2), base.getZ() + 0.5);
        String team = self.getTeam() == null ? null : self.getTeam().getName();
        if (MobOrbital.drop(self.level(), origin, cfg, team) <= 0) return;
        inv.getItem(slot).shrink(1);
        MOB_NEXT_AT.put(u.id, now + mobs.cooldown());
        ModLog.LOG.info("[mob orbital] {} -> {} (dist={})", self.getName().getString(), target.getName().getString(), Math.round(dist));
    }
}
