package io.github.noncontextual.playerecho.dev;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.unit.MacePack;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

/**
 * 伤害来源日志，只在 debug 下运行：被接管的兵（士兵、指挥官、重锤手）每挨一下 applyDamage 记一行
 * （来源类型、攻击者 / 直接来源、护甲前 / 护甲后 / 附魔与抗性后、血量与吸收前后、fallDistance、重锤手模式）。
 * 不经 applyDamage 的掉血（直接 setHealth）另记一行并带调用栈，用来追查说不出来源的掉血。
 */
public final class DamageLog {
    private static final class Pending {
        public DamageSource source;
        public float raw, armored = Float.NaN, applied = Float.NaN, hp, absorption;
        public double fall;
    }

    private static final Map<LivingEntity, Pending> PENDING = new IdentityHashMap<>();

    private DamageLog() {}

    private static ServerPlayer bot(LivingEntity e) {
        return InputSession.debug && e instanceof ServerPlayer p && BotInput.active(p) != null ? p : null;
    }

    /** PlayerEntity.applyDamage HEAD（玩家覆写了 applyDamage，LivingEntity 那份不会被调用） */
    public static void begin(LivingEntity e, DamageSource source, float amount) {
        if (bot(e) == null) return;
        Pending d = new Pending();
        d.source = source;
        d.raw = amount;
        d.hp = e.getHealth();
        d.absorption = e.getAbsorptionAmount();
        d.fall = e.fallDistance;
        PENDING.put(e, d);
    }

    /** LivingEntity.applyArmorToDamage RETURN */
    public static void armor(LivingEntity e, float amount) {
        Pending d = PENDING.get(e);
        if (d != null) d.armored = amount;
    }

    /** LivingEntity.modifyAppliedDamage RETURN：附魔保护、抗性 */
    public static void modified(LivingEntity e, float amount) {
        Pending d = PENDING.get(e);
        if (d != null) d.applied = amount;
    }

    /** PlayerEntity.applyDamage RETURN（含无敌、伤害被吸收完的提前返回） */
    public static void end(LivingEntity e) {
        Pending d = PENDING.remove(e);
        ServerPlayer p = bot(e);
        if (d == null || p == null) return;
        DamageSource s = d.source;
        ModLog.LOG.info(String.format(Locale.ROOT,
                "[dmg] tick=%d bot=%s src=%s attacker=%s direct=%s raw=%.2f armor=%.2f final=%.2f hp %.2f->%.2f abs %.2f->%.2f fall=%.2f ground=%b mode=%s",
                p.level().getServer().getTickCount(), p.getName().getString(), s.typeHolder().getRegisteredName(),
                describe(s.getEntity()), describe(s.getDirectEntity()), d.raw, d.armored, d.applied, d.hp, e.getHealth(),
                d.absorption, e.getAbsorptionAmount(), d.fall, e.onGround(), MacePack.modeOf(p.getUUID())));
    }

    /** LivingEntity.setHealth HEAD：不在 applyDamage 里的掉血 */
    public static void health(LivingEntity e, float next) {
        ServerPlayer p = bot(e);
        if (p == null || PENDING.containsKey(e) || !(next < e.getHealth())) return;
        StringBuilder where = new StringBuilder();
        int n = 0;
        for (StackTraceElement f : Thread.currentThread().getStackTrace()) {
            String c = f.getClassName();
            if (c.startsWith("java.") || c.equals(DamageLog.class.getName()) || f.getMethodName().contains("handler$")) continue;
            if (n++ > 0) where.append(" < ");
            where.append(c.substring(c.lastIndexOf('.') + 1)).append('.').append(f.getMethodName()).append(':').append(f.getLineNumber());
            if (n >= 8) break;
        }
        ModLog.LOG.info(String.format(Locale.ROOT, "[dmg] tick=%d bot=%s src=setHealth hp %.2f->%.2f fall=%.2f ground=%b mode=%s at %s",
                p.level().getServer().getTickCount(), p.getName().getString(), e.getHealth(), next, e.fallDistance, e.onGround(),
                MacePack.modeOf(p.getUUID()), where));
    }

    /** END_SERVER_TICK：applyDamage 中途抛异常时 RETURN 不执行，条目留着会强引用实体、挡住它之后的 setHealth 记录 */
    public static void endTick() {
        if (!PENDING.isEmpty()) PENDING.clear();
    }

    private static String describe(Entity e) {
        if (e == null) return "-";
        return BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath() + ":" + e.getName().getString();
    }
}
