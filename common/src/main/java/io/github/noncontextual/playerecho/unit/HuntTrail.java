package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.CommandLayer;
import io.github.noncontextual.playerecho.brain.core.TargetMemory;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import java.util.UUID;

/** 目标丢了往哪找、锁首领、锁目标的反应 */
public final class HuntTrail {
    private final BotUnit unit;

    HuntTrail(BotUnit unit) {
        this.unit = unit;
    }

    /** 未锁定的追猎目标只提供带误差的水平方位。 */
    LivingEntity huntUnknown;
    double huntDir = Double.NaN;
    int huntDirNext;
    /** 方位误差 σ（度）与搜索点的距离（格，不暴露真实距离）：AI 助手 11-01 代定 */
    static final double HUNT_BEARING_SD = 10, HUNT_SEARCH = 16;
    /**
     * 本 tick 的 Boss 锁定目标（JamatoBoss.lockFor）与改打的那名（lockReaction，写进 lockOff），一 tick 算一次：跟随视距圈 / 牵引区在选目标之前就按它放行
     * （scopeExempt），选目标再用同一份，两处不差一 tick
     */
    UUID bossLock(ServerPlayer p) {
        int now = BotUnit.now(p);
        if (unit.bossLockAt != now) {
            unit.bossLockAt = now;
            unit.bossLockNow = BotUnit.bossFacts.lockedTarget().apply(unit, p);
            unit.lockOff = lockReaction(p, unit.bossLockNow);
        }
        return unit.bossLockNow;
    }

    /**
     * Boss 锁定期间被别的敌人近身打中时改打谁（LockReact，作者 11-19 三种偏好）：候选只从受击记录 hitFrom 里取（不扫实体），
     * 近身 = BUSY_WITHIN（同召来途中「反击记录里且在这个距离内可打」，Stance），还手的时限 = hitFrom 的保留期 HIT_FROM_KEEP。没锁定时清掉
     */
    LivingEntity lockReaction(ServerPlayer p, UUID lock) {
        if (lock == null || unit.lockReact == io.github.noncontextual.playerecho.brain.core.LockReact.Mode.IGNORE) {
            unit.lockDivert.clear();
            return null;
        }
        var world = p.level();
        double near = BotUnit.BUSY_WITHIN * BotUnit.BUSY_WITHIN, best = near;
        int cand = -1;
        for (int id : unit.hitFrom.keySet())
            if (world.getEntity(id) instanceof LivingEntity e && e.isAlive() && !e.getUUID().equals(lock) && CalloutAnswer.enemyOf(p, e) && p.distanceToSqr(e) <= best) {
                best = p.distanceToSqr(e);
                cand = id;
            }
        LivingEntity cur = world.getEntity(unit.lockDivert.current()) instanceof LivingEntity e && e.isAlive() && CalloutAnswer.enemyOf(p, e) ? e : null;
        int id = unit.lockDivert.step(unit.lockReact, cur != null && p.distanceToSqr(cur) <= near, cur != null && unit.hitFrom.containsKey(cur.getId()), cand);
        return id >= 0 && world.getEntity(id) instanceof LivingEntity e ? e : null;
    }

    boolean arrivedAt(ServerPlayer p, int now) {
        return unit.nav.mining(now, 20) || unit.hostAirBusy ? unit.memory.arrived() : unit.memory.arrivedAt(now, BotUnit.vec(p.position()));
    }

    /** 候选只采集本 tick 的分实体证据，不改锁定、记忆或转向。 */
    boolean canHunt(ServerPlayer p, LivingEntity h, int now, boolean boss) {
        boolean fresh = unit.bodySeen(p, h) || unit.labelSeen(p, h) || unit.ear.heardNow(h.getId()) || unit.combatScope.freshAttacker == h || boss;
        return unit.targeting.simple.hunt(h.getId(), fresh, unit.targets.allows(p, h, true),
                () -> unit.memory.lost(now, unit.memoryRng, named(h, bossLock(p)), arrivedAt(p, now)));
    }

    /** 目标是不是还在生效的命令点名的（攻击令 / 首要目标的已听到指令、Boss 锁定）：TargetMemory.lost 的 named（W3 R3 L6） */
    boolean named(LivingEntity e, UUID bossLock) {
        UUID id = e.getUUID();
        return id.equals(unit.view.attack()) || id.equals(bossLock);
    }

    /** 没锁定的追猎目标：同维度时每 max(10, 一次判断性反应) tick 重估一次大致方位（真实方位 + N(0, σ)）；没有追猎时清掉 */
    void huntDirection(ServerPlayer p, LivingEntity h, int now) {
        if (h == null) {
            huntDir = Double.NaN;
            return;
        }
        huntUnknown = h;
        if (Double.isNaN(huntDir) || now >= huntDirNext) {
            huntDir = Math.atan2(h.getZ() - p.getZ(), h.getX() - p.getX()) + Math.toRadians(HUNT_BEARING_SD) * unit.huntRng.nextGaussian();
            huntDirNext = now + (int) Math.max(10, Math.round(unit.judge.sample(unit.huntRng)));
        }
    }

    /** 命令层的锚点：没锁定的追猎目标在时 = 本兵位置 + 大致方位 × HUNT_SEARCH（往那边搜），否则照常 */
    UUID cmdAnchorId(Player master) {
        return huntUnknown != null && !Double.isNaN(huntDir) ? unit.anchorId(6) : unit.anchorUuid(master);
    }

    CommandLayer.Leader cmdAnchor(ServerPlayer p, Player master) {
        if (huntUnknown == null || Double.isNaN(huntDir)) return unit.anchorView(p, master);
        float yaw = (float) Math.toDegrees(huntDir) - 90;
        return new CommandLayer.Leader(unit.anchorId(6), WorldScope.id(p), new Vec3(p.getX() + Math.cos(huntDir) * HUNT_SEARCH, p.getY(), p.getZ() + Math.sin(huntDir) * HUNT_SEARCH), yaw);
    }

    /** 没锁定的追猎目标此刻的大致方位（弧度，测试读）；NaN = 没有 */
    public double huntBearing() {
        return huntUnknown == null ? Double.NaN : huntDir;
    }
}
