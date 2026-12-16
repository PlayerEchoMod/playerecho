package io.github.noncontextual.playerecho.input;


import io.github.noncontextual.playerecho.brain.mech.ItemCaps;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import java.util.Locale;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Items;

/**
 * 临时诊断计数（只在 InputSession.stats 下累计，/playerecho dev stats 开关，和 debug 的物理审计分开），每名兵每 400 tick 打一行 [dbg] 后清零。
 * 用来拆解近战弱化的原因：点击去向、命中类型、出手节奏、举盾、距离、饥饿。
 */
public final class DebugStats {
    static final int PERIOD = 400;

    int ticks, targetTicks, inReach, shieldUp, blocking, shieldCd, hungry, minFood = 20, sprinting;
    double distSum;
    /** 点击：排队 / 被用物品吞 / 被点空锁吞 / 执行后点空 / 执行后点到方块 / 执行后点到实体 */
    public int queued, swUsing, swMiss, whiff, blockHit, entityHit;
    /** 点到实体后：掉血 / 被盾挡 / 无伤（无敌帧等）；暴击 / 疾跑击退 / 普通；斧子出手 */
    public int landed, blockedByTarget, noDamage, crit, sprintHit, plain, axe;
    double cdSum;
    int lastHit = -1, intervals;
    long intervalSum;
    /** 冷却 ≥0.9 且在触及内的 tick，按 AI 这一 tick 的选择分 */
    int ready, rUsing, rCritRise, rCritNoAim, rCritSprinting, rWtap, rNoAim, rStrike, rAxe, critAbort;
    int hurt, hurtSeen10, jrAttempt, jrOpportunity;
    /** 准星没落在目标上时准星落在哪：空 / 方块 / 别的实体 */
    int naMiss, naBlock, naOther;
    String lastTarget = "-";
    /** 回血状态机接管的 tick / 其中在吃金苹果 / 副手是图腾 / 血量和 */
    public int healTicks, eatApple, totemOff;
    double hpSum;
    private int prevHurt;

    void noAim(ServerPlayer p, LivingEntity target) {
        var hit = BotInput.crosshair(p);
        if (hit instanceof net.minecraft.world.phys.EntityHitResult) naOther++;
        else if (hit.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK) naBlock++;
        else naMiss++;
    }

    public void observe(ServerPlayer p, LivingEntity target) {
        ticks++;
        if (p.hurtTime > prevHurt) {
            hurt++;
            if (p.hurtTime == 10) {
                hurtSeen10++;
                if (p.onGround()) jrOpportunity++;
            }
        }
        prevHurt = p.hurtTime;
        if (p.isUsingItem() && p.getUseItem().is(Items.SHIELD)) shieldUp++;
        if (p.isBlocking()) blocking++;
        if (p.isUsingItem() && (p.getUseItem().is(Items.GOLDEN_APPLE) || p.getUseItem().is(Items.ENCHANTED_GOLDEN_APPLE))) eatApple++;
        if (p.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) totemOff++;
        hpSum += p.getHealth();
        if (p.getCooldowns().isOnCooldown(p.getOffhandItem().is(Items.SHIELD) ? p.getOffhandItem() : Items.SHIELD.getDefaultInstance())) shieldCd++;
        int food = p.getFoodData().getFoodLevel();
        if (food <= 6) hungry++;
        minFood = Math.min(minFood, food);
        if (p.isSprinting()) sprinting++;
        if (target != null) {
            lastTarget = target.getName().getString() + "@" + String.format(Locale.ROOT, "%.1f", target.getY() - p.getY());
            targetTicks++;
            distSum += p.distanceTo(target);
            if (Crosshair.inReach(p, target, 3.0)) inReach++;
        }
        if (ticks >= PERIOD) report(p);
    }

    /** BotInput.click 里、p.attack 之前 */
    void beforeAttack(ServerPlayer p, Entity e) {
        entityHit++;
        float cd = p.getAttackStrengthScale(0.5f);
        cdSum += cd;
        boolean strong = cd > 0.9f;
        if (strong && p.fallDistance > 0 && !p.onGround() && !p.onClimbable() && !p.isInWater()
                && !p.hasEffect(MobEffects.BLINDNESS) && !p.isPassenger() && !p.isSprinting()) crit++;
        else if (strong && p.isSprinting()) sprintHit++;
        else plain++;
        if (ItemCaps.axe(p.getMainHandItem())) axe++;
        int now = p.level().getServer().getTickCount();
        if (lastHit >= 0 && now - lastHit < 200) {
            intervalSum += now - lastHit;
            intervals++;
        }
        lastHit = now;
    }

    void afterAttack(LivingEntity t, float hpBefore, boolean wasBlocking) {
        float hp = t.getHealth() + t.getAbsorptionAmount();
        if (hp < hpBefore - 1e-3) landed++;
        else if (wasBlocking) blockedByTarget++;
        else noDamage++;
    }

    private void report(ServerPlayer p) {
        ModLog.LOG.info(String.format(Locale.ROOT,
                "[dbg] tick=%d bot=%s ticks=%d tgt=%d reach=%d meanDist=%.2f shieldUp=%d blocking=%d shieldCd=%d sprinting=%d hungry=%d minFood=%d"
                        + " | clicks queued=%d swUsing=%d swMiss=%d whiff=%d blockHit=%d entity=%d"
                        + " | landed=%d tgtBlocked=%d noDmg=%d crit=%d sprint=%d plain=%d axe=%d meanCd=%.2f meanInterval=%.1f"
                        + " | ready=%d using=%d critRise=%d critNoAim=%d critSprinting=%d wtap=%d noAim=%d strike=%d axeBr=%d critAbort=%d"
                        + " | hurt=%d hurt10=%d jrOpp=%d jrAttempt=%d | na miss=%d block=%d other=%d tgt=%s | heal=%d eatApple=%d totemOff=%d meanHp=%.1f",
                p.level().getServer().getTickCount(), p.getName().getString(), ticks, targetTicks, inReach,
                targetTicks == 0 ? 0 : distSum / targetTicks, shieldUp, blocking, shieldCd, sprinting, hungry, minFood,
                queued, swUsing, swMiss, whiff, blockHit, entityHit,
                landed, blockedByTarget, noDamage, crit, sprintHit, plain, axe, entityHit == 0 ? 0 : cdSum / entityHit,
                intervals == 0 ? 0 : (double) intervalSum / intervals,
                ready, rUsing, rCritRise, rCritNoAim, rCritSprinting, rWtap, rNoAim, rStrike, rAxe, critAbort,
                hurt, hurtSeen10, jrOpportunity, jrAttempt, naMiss, naBlock, naOther, lastTarget, healTicks, eatApple, totemOff, ticks == 0 ? 0 : hpSum / ticks));
        int keepLast = lastHit, keepPrev = prevHurt;
        reset();
        lastHit = keepLast;
        prevHurt = keepPrev;
    }

    private void reset() {
        ticks = targetTicks = inReach = shieldUp = blocking = shieldCd = hungry = sprinting = 0;
        minFood = 20;
        distSum = 0;
        queued = swUsing = swMiss = whiff = blockHit = entityHit = 0;
        landed = blockedByTarget = noDamage = crit = sprintHit = plain = axe = 0;
        cdSum = 0;
        intervals = 0;
        intervalSum = 0;
        ready = rUsing = rCritRise = rCritNoAim = rCritSprinting = rWtap = rNoAim = rStrike = rAxe = critAbort = 0;
        hurt = hurtSeen10 = jrAttempt = jrOpportunity = 0;
        naMiss = naBlock = naOther = 0;
        healTicks = eatApple = totemOff = 0;
        hpSum = 0;
    }
}
