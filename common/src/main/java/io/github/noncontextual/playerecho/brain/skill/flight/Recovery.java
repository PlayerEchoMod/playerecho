package io.github.noncontextual.playerecho.brain.skill.flight;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.TierTable;

/**
 * 落地保护（docs/MACE.md §4.9 AirRecovery 的做法部分，锤技能在空中收尾时与常驻的 AirRecovery 共用）。按可用性取第一个：
 * ① 鞘翅在快捷栏（或已穿着）、glide ≥ 1、离地 ≥ 6：穿上（选格右键）+ 空格边沿展开，浅角滑下去，竖直速度快于 −0.45 时抬平
 *   （滑翔中竖直速度 &gt; −0.5 时摔落距离压到 1，DESCEND §2），落地后等 armorSwap.landDelay 换回胸甲；
 * ② 风弹可用：按 Ballistics.windWindow 在窗口中点低头扔（落地风弹，DESCEND §4.2）；
 * ③ 都不可用：照常落地。预计落地伤害 &lt; minDamage 时什么都不做。
 */
public final class Recovery {
    public enum Method { NONE, ELYTRA, WIND }

    // This bounds operation attempts, not airborne ownership. Actual contact is
    // still required; exhausted ground equipment work returns to the normalizer.
    private static final int ATTEMPT_TICKS = 400;
    private final TierTable tiers;
    private FireworkRequest firework;
    private long pendingJumpAt=Long.MIN_VALUE/2;
    public Recovery firework(FireworkRequest request){firework=request;return this;}
    private Method method = Method.NONE;
    private long started, mark, planned = Long.MIN_VALUE;
    private int openDelay, landDelay, presses;
    private boolean jumpHeld, clicked, equipped, landed;
    private Ballistics.GlidePlan plan;
    private long planAt;
    private boolean flared, resuming;
    private Vec3 lastTarget;

    public Recovery(TierTable tiers) {
        this.tiers = tiers;
    }

    /** 找不到地面时的预计伤害：比任何血量都大 */
    public static final double LETHAL = 1e9;

    /**
     * 打斗中落地（docs/design/mace_mirror.md F-A，AI 助手代定）：目标看得见、需要是打时，落地保护按「快落到它旁边」做，不按零摔伤做——
     * 直接落下来的预计摔伤 ≤ DROP_FRAC × (血 + 吸收) 就不穿鞘翅滑；已经穿着在滑的顺着视线朝它滑下去（俯仰至少 FIGHT_PITCH_DESCEND，
     * 它在远处下方（水平 > FIGHT_FAR × 高差）时至少 FIGHT_PITCH_MIN，最多 FIGHT_PITCH_MAX），
     * 落到它身上前由出锤反射换胸甲。摔伤更大（残血、太高）时照原来的零摔伤滑翔，只是落点对着它。
     */
    static final double DROP_FRAC = 0.25, FIGHT_PITCH_MIN = 15, FIGHT_PITCH_DESCEND = 35, FIGHT_PITCH_MAX = 80, FIGHT_FAR = 4;

    /** 在打：目标看得见、当前需要是打、不是只自卫 */
    static boolean fight(Snapshot s) {
        Snapshot.EnemyView t = s.target();
        return t != null && t.visible && s.need == io.github.noncontextual.playerecho.brain.core.Need.FIGHT && !s.combatDefendOnly;
    }

    /** 此刻不滑翔、直接落下去的预计摔伤（已按保护减伤；脚下没有地面为 LETHAL） */
    static double dropDamage(Snapshot s) {
        double h = s.mace.height(s.self.pos.y());
        if (Double.isNaN(h)) return LETHAL;
        return Ballistics.protectedFallDamage(Math.max(0, s.self.fallDistance) + Math.max(0, h), s.mace.protection);
    }

    /** 这一下摔伤认不认：不超过血量（含吸收）的 DROP_FRAC */
    static boolean dropOk(Snapshot s, double damage) {
        return damage < LETHAL && damage <= DROP_FRAC * (s.self.hp + s.self.absorption);
    }

    private static boolean canDropInFight(Snapshot s) {
        return fight(s) && dropOk(s, dropDamage(s));
    }

    /** 预计落地伤害（已按保护减伤）：滑翔中按竖直速度是否压住摔落估 */
    public static double expectedDamage(Snapshot s) {
        MaceView m = s.mace;
        double h = m.height(s.self.pos.y());
        // 脚下扫描范围内没有地面（虚空 / 太高）：按摔死算（end_campaign §2.9，原来返回 0、AirRecovery 判"摔不疼"不动作）
        if (Double.isNaN(h)) return LETHAL;
        double fd = s.self.gliding && s.self.vel.y() > Ballistics.GLIDE_SAFE_VY ? 1 : s.self.fallDistance + h;
        return Ballistics.protectedFallDamage(fd, m.protection);
    }

    /** 选做法；返回 NONE 表示不需要或做不到（照常落地） */
    public Method begin(SkillContext c, double minDamage) {
        return begin(c, minDamage, null);
    }

    /** only ≠ null：失足自救按效用选中了这一种（design/fall_rescue.md §5 让位），只试它，做不了返回 NONE */
    public Method begin(SkillContext c, double minDamage, Method only) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        method = Method.NONE;
        started = s.tick;
        pendingJumpAt=Long.MIN_VALUE/2;
        planned = Long.MIN_VALUE;
        presses = 0;
        jumpHeld = clicked = landed = false;
        plan = null;
        flared = resuming = false;
        Snapshot.EnemyView target = s.target();
        lastTarget = target != null ? target.pos : null;
        equipped = m.wearingElytra;
        ProfParams glide = MaceKit.params(tiers, c.habit, "glide");
        ProfParams swap = MaceKit.params(tiers, c.habit, "armorSwap");
        openDelay = Math.max(0, MaceKit.drawInt(glide, "glide.openDelay", c.rng, 4));
        landDelay = Math.max(1, MaceKit.drawInt(swap, "armorSwap.landDelay", c.rng, 4));
        double h = m.height(s.self.pos.y());
        if (expectedDamage(s) < minDamage && !m.wearingElytra) return method;
        // 打斗中（mace_mirror F-A）：直接落下来只掉一点血就不穿鞘翅滑——零摔伤的滑翔要在 10 格高拉起、再慢慢沉 50 多 tick，落点还在 25 格外
        boolean drop = !m.wearingElytra && canDropInFight(s);
        // SPAR9
        boolean wind = m.wind >= 0 && !s.self.itemCooldowns.containsKey(ItemIds.WIND) && !Double.isNaN(h);
        if (only == null && wind && !m.wearingElytra && fight(s) && s.self.vel.y() < 0
                && dropDamage(s) < s.self.hp + s.self.absorption
                && dropDamage(s) > io.github.noncontextual.playerecho.brain.skill.style.NeedValue.cost(s, ItemIds.WIND)
                && Ballistics.windWindow(h, s.self.vel.y()) != null) return method = Method.WIND;
        if (only != Method.WIND && !drop && (m.elytraHotbar >= 0 || m.wearingElytra) && m.elytraUsable && MaceKit.tier(c.habit, "glide") >= 1 && (Double.isNaN(h) || h >= 6)) {
            method = Method.ELYTRA;
        } else if (only != Method.ELYTRA && wind) {
            method = Method.WIND;
        } else if (only == null && m.wearingElytra) {
            // 鞘翅穿着但太低：直接落地后换回
            method = Method.ELYTRA;
        }
        return method;
    }

    /** Replan against the next fresh snapshot; never replay an old item operation or reset started. */
    public void resumeControl(){resuming=true;plan=null;flared=false;planned=Long.MAX_VALUE;clicked=true;jumpHeld=false;}

    /** true = 已落地/入水；换甲已确认、无可执行换甲或地面尝试预算耗尽后交还地面装备控制。 */
    // SPAR14
    public boolean canYield(Snapshot s) {
        return !resuming && method != Method.WIND && !jumpHeld && equipmentReady(s)
                && (firework == null || !firework.pending());
    }

    public boolean tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        long now = s.tick;
        boolean down = s.self.onGround || s.self.inWater;
        if(firework!=null){
            firework.observe(now,m.rocketStock,ItemIds.ROCKET.equals(s.report.consumed),s.self.fireworkBoostLeft>0);
            if(firework.expired(now))firework.reset();
            if(firework.pending()){
                boolean press=!down&&!s.self.gliding&&m.wearingElytra&&m.elytraUsable&&MaceKit.tier(c.habit,"glide")>=1
                        &&now-started<=ATTEMPT_TICKS&&now-pendingJumpAt>=2;
                if(press)pendingJumpAt=now;
                MaceKit.keys(r,out,0,0,press,false);
                MaceKit.look(r,out,io.github.noncontextual.playerecho.brain.core.Aim.steady(MaceKit.along(s,s.self.yaw,
                        s.self.fireworkBoostLeft>0?0:Ballistics.SETTLE_PITCH)));
                if(s.self.usingItem)out.submit(io.github.noncontextual.playerecho.brain.core.Intent.of(r).put(
                        io.github.noncontextual.playerecho.brain.core.Channel.MOUSE_R,io.github.noncontextual.playerecho.brain.core.Button.RELEASE));
                return false;
            }
        }
        if(resuming){
            resuming=false;method=m.wearingElytra?Method.ELYTRA:Method.NONE;
            equipped=m.wearingElytra;landed=false;mark=now;
        }
        boolean attemptsExhausted = now - started > ATTEMPT_TICKS;
        if (!down && attemptsExhausted && (method != Method.ELYTRA || !m.wearingElytra)) method = Method.NONE;
        switch (method) {
            case NONE -> {
                MaceKit.keys(r, out, 0, 0, false, false);
                return down;
            }
            case WIND -> {
                MaceKit.keys(r, out, 0, 0, false, false);
                if (down) return true;
                double h = m.height(s.self.pos.y());
                if (!clicked && (planned == Long.MIN_VALUE || now >= planned) && s.self.vel.y() < 0 && !Double.isNaN(h)) {
                    int[] w = Ballistics.windWindow(h, s.self.vel.y());
                    planned = w == null ? Long.MIN_VALUE : now + (w[0] == 0 ? 0 : (w[0] + w[1]) / 2);
                }
                MaceKit.look(r, out, io.github.noncontextual.playerecho.brain.core.Aim.steady(MaceKit.along(s, s.self.yaw, 90)));
                // SPAR9
                if (!clicked && planned != Long.MIN_VALUE && now >= planned && m.wind >= 0
                        && !s.self.itemCooldowns.containsKey(ItemIds.WIND) && MaceKit.airWindOk(s)) {
                    MaceKit.use(r, out, m.wind);
                    clicked = true;
                } else if (m.wind >= 0) {
                    MaceKit.select(r, out, m.wind);
                }
                return false;
            }
            default -> {
                return elytra(r, c, out, down);
            }
        }
    }

    private static boolean equipmentReady(Snapshot s) {
        return !s.mace.inventoryBusy && s.inv.cursorEmpty && s.inv.slotLock <= 0;
    }

    private boolean elytra(SkillRun r, SkillContext c, IntentSink out, boolean down) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        long now = s.tick;
        if (down) {
            if (!landed) {
                landed = true;
                mark = now;
            }
            MaceKit.keys(r, out, 0, 0, false, false);
            if (!m.wearingElytra || now - started > ATTEMPT_TICKS) return true;
            if (now - mark < landDelay) return false;
            if (m.chestHotbar < 0) return true;
            if (equipmentReady(s) && (now - mark - landDelay) % 3 == 0) MaceKit.use(r, out, m.chestHotbar);
            return false;
        }
        // 换甲结果可能在越过边缘后才读到。重新核算脚下落差，仍能直接落地或即将砸中时不穿回鞘翅。
        if (!m.wearingElytra && ((landed && canDropInFight(s))
                || MaceKit.contact(s, 1, MaceKit.CONTACT_LOOK_AHEAD, 2.9) != null)) {
            MaceKit.keys(r, out, 0, 0, false, false);
            return false;
        }
        if (!s.self.gliding && (s.target() == null || !s.target().visible) && s.self.pitch > Ballistics.SETTLE_PITCH)
            MaceKit.look(r, out, io.github.noncontextual.playerecho.brain.core.Aim.steady(
                    MaceKit.along(s, s.self.yaw, Ballistics.SETTLE_PITCH)));
        if (!m.wearingElytra) {
            // 穿上：选鞘翅格右键（胸甲换到这一格）
            if (m.elytraHotbar < 0 || !m.elytraUsable) {
                method = Method.NONE;
                MaceKit.keys(r, out, 0, 0, false, false);
                return false;
            }
            if (equipmentReady(s) && (now - started) % 3 == 0) MaceKit.use(r, out, m.elytraHotbar);
            MaceKit.keys(r, out, 0, 0, false, false);
            return false;
        }
        if (!equipped) {
            equipped = true;
            mark = now;
        }
        if (!s.self.gliding) {
            boolean press = now - started <= ATTEMPT_TICKS && now - mark >= openDelay && !jumpHeld && (presses == 0 || now % 3 == 0);
            if (press) presses++;
            jumpHeld = press;
            MaceKit.keys(r, out, 0, 0, press, false);
            return false;
        }
        jumpHeld = false;
        MaceKit.keys(r, out, 0, 0, false, false);
        Snapshot.EnemyView t = s.target();
        if (t != null) lastTarget = t.pos;
        double yaw = s.self.yaw;
        boolean fight = fight(s);
        if (fight && !s.descend.aheadBlocked && dropOk(s, dropDamage(s))) {
            // 打斗中（mace_mirror F-A）：顺着视线朝它滑下去（陡、快），几 tick 内会落到它身上时出锤反射替这一段换胸甲（AirSmash：落地保护里 GLIDE_ANY）；
            // 换不上就落在它旁边，摔伤已按 dropOk 认了
            Vec3 at = MaceKit.ahead(s, t, Math.min(15, t.dist / Math.max(0.8, s.self.vel.length()))).add(new Vec3(0, 1, 0));
            Vec3 d = at.sub(s.self.eye);
            double line = Math.toDegrees(Math.atan2(-d.y(), Math.max(0.05, Math.hypot(d.x(), d.z()))));
            double dyaw = d.x() * d.x() + d.z() * d.z() > 0.25 ? Ballistics.yawTo(d.x(), d.z()) : s.self.yaw;
            // 它在远处的下方：平一点赶路（滑翔比跑快）；它和我差不多高或更高（空对空）：至少 FIGHT_PITCH_DESCEND 往下落——
            // 俯仰 15° 的滑翔竖直速度只有 −0.19，fix1 磁带里两名对飞时照样滑了 90 tick
            double above = s.self.pos.y() - t.pos.y(), hd = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, t.pos);
            double min = above > 2 && hd > FIGHT_FAR * above ? FIGHT_PITCH_MIN : FIGHT_PITCH_DESCEND;
            MaceKit.look(r, out, io.github.noncontextual.playerecho.brain.core.Aim.steady(MaceKit.along(s, dyaw, Math.max(min, Math.min(FIGHT_PITCH_MAX, line)))));
            return false;
        }
        Vec3 blindGoal = t != null ? t.pos : lastTarget;
        if (!fight && s.need == io.github.noncontextual.playerecho.brain.core.Need.FIGHT && !s.combatDefendOnly
                && blindGoal != null && !s.descend.aheadBlocked && dropOk(s, dropDamage(s))) {
            // 战斗滑翔中短暂失视：朝最后目标位置陡降落地，不再沿旧朝向平飞几十格飞离战场。
            double dx = blindGoal.x() - s.self.pos.x(), dz = blindGoal.z() - s.self.pos.z();
            double dyaw = dx * dx + dz * dz > 1.0 ? Ballistics.yawTo(dx, dz) : s.self.yaw;
            MaceKit.look(r, out, io.github.noncontextual.playerecho.brain.core.Aim.steady(MaceKit.along(s, dyaw, FIGHT_PITCH_DESCEND)));
            return false;
        }
        // Reuse the safe landing planner instead of gliding past the visible landing area.
        double h = m.height(s.self.pos.y()), hv = s.self.vel.horizontalLength();
        if (plan == null || now - planAt >= 4) {
            // 打斗中落点对着它（原来固定 12 格，落点与它无关）
            double want = fight && t != null ? Math.max(0, io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, t.pos) - 1.5) : 12;
            plan = Ballistics.planGlide(h, hv, s.self.vel.y(), s.self.fallDistance, s.self.pitch, want, Ballistics.FLARE_MARGIN);
            planAt = now;
        }
        double latest = plan == null ? Double.NaN : Ballistics.latestFlare(h, hv, s.self.vel.y(), s.self.fallDistance, s.self.pitch, plan.dive());
        // Missing terrain is an observation gap, not evidence of imminent ground contact.
        // A real obstacle or a finite-height unsafe plan still retains the original flare latch.
        boolean knownHeight = Double.isFinite(h);
        if (s.descend.aheadBlocked || knownHeight && (plan == null || Double.isNaN(latest)
                || h <= Math.max(plan.flareAt(), latest + Ballistics.FLARE_MARGIN))) flared = true;
        double pitch = flared ? Ballistics.flarePitch(s.self.vel.y())
                : plan == null ? Ballistics.SETTLE_PITCH : plan.dive();
        if (t != null) {
            double dx = t.pos.x() - s.self.pos.x(), dz = t.pos.z() - s.self.pos.z();
            if (dx * dx + dz * dz > 4) yaw = Ballistics.yawTo(dx, dz);
        } else {
            // 目标丢了（TODO 4zag）：朝首领滑（没有首领位置时朝指令锚点或最后目标位置），不再沿当前朝向一路滑出去
            Vec3 home = home(s);
            if (home == null) home = lastTarget;
            if (home != null) {
                double dx = home.x() - s.self.pos.x(), dz = home.z() - s.self.pos.z();
                if (dx * dx + dz * dz > 4) yaw = Ballistics.yawTo(dx, dz);
            }
        }
        MaceKit.look(r, out, io.github.noncontextual.playerecho.brain.core.Aim.steady(MaceKit.along(s, yaw, pitch)));
        return false;
    }

    /** 没有目标时落地保护往哪滑：首领（宿主每 tick 给的 lift.leader），没有时指令锚点；都没有为 null */
    static Vec3 home(Snapshot s) {
        if (s.lift.leader != null) return s.lift.leader;
        return s.command != null ? s.command.anchor() : null;
    }
}
