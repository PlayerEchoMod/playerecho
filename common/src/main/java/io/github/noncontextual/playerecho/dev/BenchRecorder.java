package io.github.noncontextual.playerecho.dev;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;

import io.github.noncontextual.playerecho.platform.Hooks;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 评测台一局的记录器（口径见 BenchStats）：两名参战者（兵或真人），伤害走 Fabric 的伤害事件（ALLOW_DAMAGE 记挨打前血量、AFTER_DAMAGE 算实际减少，
 * 致命一下用 ALLOW_DEATH 标记）；AFTER_DAMAGE 没来的（VexBot 走自己的伤害管线）下一 tick 开头按血量差结算（docs/design/melee_trace.md §3.2），
 * 原版路径的数字不变。其余每 tick 末采样（左键回报、需要、背包、蓄力、位移）。从构造那一 tick 算开打。
 * 事件监听全服只挂一次（第一次用到时），只认登记在 ACTIVE 里的局的两名参战者。
 */
public final class BenchRecorder {
    private static final List<BenchRecorder> ACTIVE = new CopyOnWriteArrayList<>();
    private static boolean hooked;

    public static void clearRuntime(MinecraftServer server) {
        ACTIVE.removeIf(recorder -> recorder.server == server);
    }

    public static void hook() {
        if (hooked) return;
        hooked = true;
        Hooks.ALLOW_DAMAGE.register((e, src, amount) -> {
            for (BenchRecorder r : ACTIVE) r.before(e, src);
            return true;
        });
        Hooks.ALLOW_DEATH.register((e, src, amount) -> {
            for (BenchRecorder r : ACTIVE) r.fatal(e);
            return true;
        });
        Hooks.AFTER_DAMAGE.register((e, src, base, taken, blocked) -> {
            for (BenchRecorder r : ACTIVE) r.damaged(e, src, blocked, false);
        });
        Hooks.AFTER_DEATH.register((e, src) -> {
            for (BenchRecorder r : ACTIVE) r.damaged(e, src, false, true);
        });
        Hooks.TICK_START.register(s -> {
            for (BenchRecorder r : ACTIVE) r.settle();
        });
        Hooks.TICK_END.register(s -> {
            for (BenchRecorder r : ACTIVE) r.tick();
        });
    }

    /** 一名参战者 */
    private static final class Who {
        public final UUID id;
        public final BenchStats.Side side;
        final BenchCalibration cal;
        public ServerPlayer p;
        /** 本次挨打前的血量 + 吸收（ALLOW_DAMAGE 记，AFTER_DAMAGE / AFTER_DEATH 或下一 tick 开头的结算用完清掉） */
        float preHp = Float.NaN;
        /** ALLOW_DAMAGE 那一刻的来源与攻击方暴击条件（结算路径用：下一 tick 攻击方的状态已经变了） */
        DamageSource preSrc;
        int preTick;
        boolean preCrit;
        public boolean fatal, gone;
        /** 上一 tick 末的蓄力（下一 tick 出手时原版读的就是这个值，同武器时） */
        float charge;
        public Vec3 prev, motion = Vec3.ZERO;
        public Map<String, Integer> inv;
        public Need need;
        /** 上一次图腾减少的 tick（没爆过为 MIN_VALUE / 2） */
        public int totemAt = Integer.MIN_VALUE / 2;

        Who(ServerPlayer p, BenchStats.Side side, BenchCalibration cal) {
            this.id = p.getUUID();
            this.p = p;
            this.side = side;
            this.cal = cal;
            this.prev = p.position();
            this.charge = p.getAttackStrengthScale(0.5f);
            this.inv = BenchStats.inventory(p);
            this.side.endHp = p.getHealth() + p.getAbsorptionAmount();
        }
    }

    private final MinecraftServer server;
    private final int start;
    private final Who a, b;
    private int lastHit, firstHit = -1, maxGap;
    /** mace_mirror §7 Q2（作者 11-21）：上一次打中后两边都不在回血 / 逃的 tick 数 */
    private int quiet;
    /** 爆图腾后算作回血的 tick（mace_mirror §7 Q2） */
    static final int TOTEM_RECOVERY = 60;
    private boolean over;

    /** cal：这名参战者的重锤打法采样（只给锤 kit 的兵，可空；同一组的几局可以传同一个，跨局累计） */
    public BenchRecorder(MinecraftServer server, ServerPlayer pa, BenchStats.Side sa, BenchCalibration calA,
                  ServerPlayer pb, BenchStats.Side sb, BenchCalibration calB) {
        hook();
        this.server = server;
        this.start = server.getTickCount();
        this.a = new Who(pa, sa, calA);
        this.b = new Who(pb, sb, calB);
        ACTIVE.add(this);
    }

    /** 开打后第几 tick */
    public int t() {
        return server.getTickCount() - start;
    }

    private Who of(Entity e) {
        if (e == null) return null;
        UUID id = e.getUUID();
        return a.id.equals(id) ? a : b.id.equals(id) ? b : null;
    }

    private void before(LivingEntity e, DamageSource src) {
        Who w = of(e);
        if (w == null || over || w.side.died) return;
        w.preTick = t();
        w.preHp = e.getHealth() + e.getAbsorptionAmount();
        w.preSrc = src;
        Who k = of(src.getEntity());
        w.preCrit = k != null && k != w && critLike(k);
        w.fatal = false;
    }

    /**
     * 下一 tick 开头：ALLOW_DAMAGE 之后 AFTER_DAMAGE / AFTER_DEATH 都没来的挨打按血量差结算（只记掉了血的；分不出打在盾上）。
     * 原版里被无敌帧整个吃掉的那一下也停在这里，血量没变就什么都不记
     */
    private void settle() {
        if (over) return;
        for (Who v : new Who[]{a, b}) {
            if (Float.isNaN(v.preHp)) continue;
            ServerPlayer p = server.getPlayerList().getPlayer(v.id);
            boolean dead = p != null && !p.isAlive();
            double dmg = p == null ? 0 : v.fatal || dead ? v.preHp : v.preHp - (p.getHealth() + p.getAbsorptionAmount());
            DamageSource src = v.preSrc;
            boolean crit = v.preCrit;
            v.preHp = Float.NaN;
            v.preSrc = null;
            v.fatal = false;
            if (dmg <= 0 || src == null) continue;
            v.side.settled++;
            account(v, src, dmg, false, dead, crit, false);
        }
    }

    private void fatal(LivingEntity e) {
        Who w = of(e);
        if (w != null && !over) w.fatal = true;
    }

    private void damaged(LivingEntity e, DamageSource src, boolean blocked, boolean died) {
        Who v = of(e);
        // BENCH1228
        if (v == null || over || v.side.died) return;
        float after = died ? 0 : e.getHealth() + e.getAbsorptionAmount();
        double dmg = Float.isNaN(v.preHp) ? 0 : v.fatal || died ? v.preHp : Math.max(0, v.preHp - after);
        v.preHp = Float.NaN;
        v.preSrc = null;
        v.fatal = false;
        Who k = of(src.getEntity());
        account(v, src, dmg, blocked, died, k != null && k != v && critLike(k), true);
    }

    /** 记一次挨打；live = 攻击方此刻的状态就是出手那一刻的（AFTER_DAMAGE 路径），重锤校准只在这时采 */
    private void account(Who v, DamageSource src, double dmg, boolean blocked, boolean died, boolean crit, boolean live) {
        int t = t();
        Entity atk = src.getEntity();
        Who k = of(atk);
        if (k == v) k = null;
        if (live) {
            v.side.legacyTaken += dmg;
            if (k != null && src.getDirectEntity() == atk && (src.is(DamageTypes.PLAYER_ATTACK) || src.is(DamageTypes.MACE_SMASH)) && !blocked) k.side.legacyLanded++;
        }
        v.side.damage.add(new BenchStats.Damage(live ? t : v.preTick, src.typeHolder().getRegisteredName(), dmg, k != null, blocked));
        v.side.taken += dmg;
        if (blocked) v.side.blocks++;
        if (k == null) {
            v.side.takenOther += dmg;
        } else {
            k.side.dealt += dmg;
            boolean melee = src.getDirectEntity() == atk && (src.is(DamageTypes.PLAYER_ATTACK) || src.is(DamageTypes.MACE_SMASH));
            if (!melee) k.side.rangedDealt += dmg;
            else if (blocked) k.side.onShield++;
            else {
                k.side.landed++;
                k.side.meleeDealt += dmg;
                if (crit) k.side.crits++;
                k.side.combo++;
                k.side.comboMax = Math.max(k.side.comboMax, k.side.combo);
                if (live && k.cal != null && k.p != null && k.p.getMainHandItem().is(Items.MACE) && !k.p.onGround()) k.cal.strike(k.p, k.motion, t);
            }
            if (!blocked) v.side.combo = 0;
            if (firstHit < 0) firstHit = t;
            maxGap = Math.max(maxGap, t - lastHit);
            lastHit = t;
            quiet = 0;
        }
        if (died && !v.side.died) {
            v.side.died = true;
            v.side.diedAt = t;
            v.side.endHp = 0;
        }
    }

    /** 原版暴击条件（PlayerEntity.attack，CritAudit 同口径），蓄力用上一 tick 末的值 */
    private static boolean critLike(Who k) {
        ServerPlayer p = k.p;
        return p != null && k.charge > 0.9f && p.fallDistance > 0 && !p.onGround() && !p.onClimbable() && !p.isInWater()
                && !p.hasEffect(MobEffects.BLINDNESS) && !p.isPassenger() && !p.isSprinting();
    }

    private void tick() {
        if (over) return;
        int t = t();
        for (Who w : new Who[]{a, b}) {
            if (w.side.died) continue;
            ServerPlayer p = server.getPlayerList().getPlayer(w.id);
            if (p == null || !p.isAlive() || p.isDeadOrDying() || p.isRemoved()) {
                if (!w.side.died) w.gone = true;
                continue;
            }
            w.p = p;
            if (w.side.bot) {
                BotInput in = BotInput.active(p);
                if (in != null && in.report.attack == Snapshot.Outcome.EXECUTED) w.side.swings++;
                BotUnit u = NullArmy.unitOf(p);
                Need n = u != null && u.shadow != null && u.shadow.currentSnapshot() != null ? u.shadow.currentSnapshot().need : null;
                if (n == Need.AVOID && w.need != Need.AVOID) {
                    w.side.escapes++;
                    w.side.escapeTicks.add(t);
                }
                if (n == Need.HEAL && w.need != Need.HEAL) w.side.heals++;
                w.need = n;
            }
            Map<String, Integer> inv = BenchStats.inventory(p);
            for (var e : w.inv.entrySet()) {
                int now = inv.getOrDefault(e.getKey(), 0);
                if (now < e.getValue()) {
                    w.side.uses.add(new BenchStats.Use(e.getKey(), t, e.getValue() - now));
                    if ("totem".equals(e.getKey())) w.totemAt = t;
                }
            }
            w.inv = inv;
            w.charge = p.getAttackStrengthScale(0.5f);
            Vec3 pos = p.position();
            w.motion = pos.subtract(w.prev);
            w.prev = pos;
            w.side.endHp = p.getHealth() + p.getAbsorptionAmount();
            if (w.cal != null) w.cal.tick(p, t);
        }
        if (!recovering(a, t) && !recovering(b, t)) quiet++;
    }

    /** mace_mirror §7 Q2：需要是回血 / 避险、正在吃喝、或爆图腾后 TOTEM_RECOVERY tick 内 */
    private static boolean recovering(Who w, int t) {
        if (w.need == Need.HEAL || w.need == Need.AVOID || t - w.totemAt <= TOTEM_RECOVERY) return true;
        ServerPlayer p = w.p;
        if (p == null || !p.isUsingItem()) return false;
        var item = p.getUseItem();
        return item.has(net.minecraft.core.component.DataComponents.FOOD) || item.has(net.minecraft.core.component.DataComponents.POTION_CONTENTS);
    }

    /**
     * 这一局该不该结束：death（有人死了）/ left（有人不在了但没死：下线、被遣散）/ stall（开打后或上一次打中后、扣掉任一方回血 / 逃的 tick，
     * 满 stall tick 两边都没打中对方；mace_mirror §7 Q2）/ timeout；还在打返回 null。stall ≤ 0 不判
     */
    public String end(int timeout, int stall) {
        if (a.side.died || b.side.died) return "death";
        if (a.gone || b.gone) return "left";
        int t = t();
        if (stall > 0 && quiet > stall) return "stall";
        if (t >= timeout) return "timeout";
        return null;
    }

    /** 收尾：停止记录、出这一局（kit / variant / 第几局 / 种子由调用方填） */
    public BenchStats.Round finish(String end) {
        settle();
        over = true;
        ACTIVE.remove(this);
        BenchStats.Round r = new BenchStats.Round();
        r.end = end;
        r.ticks = t();
        r.firstDamage = firstHit;
        r.maxGap = Math.max(maxGap, r.ticks - lastHit);
        r.a = a.side;
        r.b = b.side;
        if ("death".equals(end) && a.side.died != b.side.died) r.winner = a.side.died ? b.side.role : a.side.role;
        return r;
    }
}
