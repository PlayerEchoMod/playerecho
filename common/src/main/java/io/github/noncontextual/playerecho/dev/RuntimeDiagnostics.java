package io.github.noncontextual.playerecho.dev;

import io.github.noncontextual.playerecho.platform.Hooks;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

public final class RuntimeDiagnostics implements Hooks.Observation {
    @Override public void push(Entity entity, Entity other) { PhysicsAudit.push(entity, other); }

    @Override public void impulse(Entity entity, double magnitude) { PhysicsAudit.impulse(entity, magnitude); }

    @Override public void pearl(ServerPlayer player) { PhysicsAudit.pearl(player); }

    @Override public void knockback(LivingEntity entity, double strength, double x, double z) {
        PhysicsAudit.knockback(entity, strength);
        if (entity instanceof ServerPlayer player) HumanStats.knockback(player, x, z);
    }

    @Override public void attack(ServerPlayer player, Entity target) { PhysicsAudit.attack(player, target); }

    @Override public void damageBegin(LivingEntity entity, DamageSource source, float amount) {
        DamageLog.begin(entity, source, amount);
        TapeRecorder.damage(entity, source);
    }

    @Override public void armor(LivingEntity entity, float amount) { DamageLog.armor(entity, amount); }

    @Override public void modified(LivingEntity entity, float amount) { DamageLog.modified(entity, amount); }

    @Override public void health(LivingEntity entity, float next) { DamageLog.health(entity, next); }

    @Override public void damageEnd(LivingEntity entity) { DamageLog.end(entity); }

    @Override public long playerHeadStart(ServerPlayer player) {
        if (!TickProf.on) return 0;
        TickProf.beginPlayerTick(player);
        return System.nanoTime();
    }

    @Override public void playerHeadEnd(ServerPlayer player, long start) {
        if (start != 0 && TickProf.self(player)) TickProf.add(TickProf.S_IN_HEAD, start);
    }

    @Override public long playerTailStart() { return TickProf.t0(); }

    @Override public void playerTailEnd(ServerPlayer player, long start) {
        if (start != 0) {
            if (TickProf.self(player)) TickProf.add(TickProf.S_IN_TAIL, start);
            TickProf.endPlayerTick();
        }
    }

    @Override public void trackerNoRemove() { TickProf.count(TickProf.TRK_NOREMOVE); }

    @Override public void trackerBroken() { TickProf.count(TickProf.LC_BROKEN); }

    @Override public void trackerFiltered(int count) {
        if (TickProf.on) for (int i = 0; i < count; i++) TickProf.count(TickProf.TRK_FILTERED);
    }
}
