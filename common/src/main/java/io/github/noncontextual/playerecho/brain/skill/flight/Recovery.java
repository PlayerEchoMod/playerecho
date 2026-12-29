package io.github.noncontextual.playerecho.brain.skill.flight;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.FallRescue;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;

/**
 * 落地保护（docs/design/fall_rescue.md §5）：直接落、扔风弹、开鞘翅滑，三种按落地后剩多少血选；
 * 滑的时候朝哪、低头多少、多高拉起，到底是拉起还是用手上的东西接住，每条航线飞一遍，同一个分选。
 */
public final class Recovery {
    public enum Method { NONE, ELYTRA, WIND, OTHER }

    // This bounds operation attempts, not airborne ownership. Actual contact is
    // still required; exhausted ground equipment work returns to the normalizer.
    private static final int ATTEMPT_TICKS = 400;
    private final TierTable tiers;
    private FireworkRequest firework;
    private final FlightActions launch = new FlightActions();
    public Recovery firework(FireworkRequest request){firework=request;return this;}
    private Method method = Method.NONE;
    private long started, mark, planned = Long.MIN_VALUE;
    private int openDelay, landDelay;
    private boolean jumpHeld, clicked, equipped, landed;
    private Landing.Line plan;
    private long planAt, pickAt;
    private boolean flared, resuming;
    private Vec3 lastTarget;

    public Recovery(TierTable tiers) {
        this.tiers = tiers;
    }

    /** 找不到地面时的预计伤害：比任何血量都大 */
    public static final double LETHAL = 1e9;

    /**
     * 飞完收尾用哪种：宿主接失足自救的同一份比较（RescueMove.best）；OTHER = 水桶、方块、珍珠这些更好，这边放手给它做。
     * 没接时（单测、没有失足自救的载体）只在直接落、风弹、鞘翅里比
     */
    public interface Chooser {
        Method best(SkillContext c);

        /** 滑到底用这件东西接住的把握（Landing.Odds） */
        double odds(SkillContext c, String item, io.github.noncontextual.playerecho.brain.core.FallModel.Cushion cushion, double vy);

        /** 发现自己要摔了，几 tick 后手才动（完全体和黑客为 0） */
        int react(SkillContext c);

        /** 手空着的话，落地前还砸不砸得中人 */
        Landing.Swing swing(SkillContext c);

        /** 快到底了：接手，用 item 接住 */
        void take(SkillContext c, String item);
    }

    private Landing.Odds odds(SkillContext c) {
        return chooser == null ? null : (item, cushion, vy) -> chooser.odds(c, item, cushion, vy);
    }

    private Chooser chooser;

    public Recovery chooser(Chooser value) {
        chooser = value;
        return this;
    }

    private static final int REPLAN = 4;
    /** 穿翅、起跳、展开要几 tick */
    private static final int OPEN = 4;

    private Landing landing(SkillContext c) {
        Snapshot s = c.snap;
        return new Landing(s, s.mace.height(s.self.pos.y()), dropDamage(s), lastTarget, chooser == null ? Landing.Swing.NONE : chooser.swing(c));
    }

    /** 此刻不滑翔、直接落下去的预计摔伤（已按保护减伤；脚下没有地面为 LETHAL） */
    private static double dropDamage(Snapshot s) {
        double h = s.mace.height(s.self.pos.y());
        return Double.isNaN(h) ? LETHAL : Ballistics.protectedFallDamage(FallRescue.distance(s.descend, s.self.fallDistance, h), s.mace.protection);
    }

    private long missAt = Long.MIN_VALUE;
    private int react;

    /** 锤空了还在往下掉：反应过来时还来得及换更好的落法。没反应过来就照样砸到地面 */
    public boolean afterMiss(SkillContext c, boolean missed) {
        Snapshot s = c.snap;
        if (chooser == null || !missed || s.self.onGround || s.self.gliding || s.self.vel.y() >= 0) {
            missAt = Long.MIN_VALUE;
            return false;
        }
        if (missAt == Long.MIN_VALUE) {
            missAt = s.tick;
            react = chooser.react(c);
        }
        return s.tick - missAt >= react && chooser.best(c) != Method.NONE;
    }

    private static boolean wings(Snapshot s, HabitView habit) {
        MaceView m = s.mace;
        return (m.elytraHotbar >= 0 || m.wearingElytra) && m.elytraUsable && MaceKit.tier(habit, "glide") >= 1;
    }

    private static boolean wind(Snapshot s) {
        double h = s.mace.height(s.self.pos.y());
        return s.mace.wind >= 0 && !s.self.itemCooldowns.containsKey(ItemIds.WIND) && !Double.isNaN(h)
                && Ballistics.windWindow(h, s.self.vel.y()) != null;
    }

    private Method pick(SkillContext c) {
        Snapshot s = c.snap;
        boolean wings = wings(s, c.habit);
        if (Double.isNaN(s.mace.height(s.self.pos.y()))) return wings ? Method.ELYTRA : Method.NONE;
        if (chooser != null && !s.self.gliding) {
            Method m = chooser.best(c);
            if (m != Method.ELYTRA && m != Method.WIND || (m == Method.WIND ? wind(s) : wings)) return m;
        }
        var land = landing(c);
        Method best = Method.NONE;
        double most = land.drop;
        if (!s.mace.wearingElytra && wind(s)) {
            double v = land.value(new Landing.Way(1, 0, land.down, null, NeedValue.cost(s, ItemIds.WIND)));
            if (v > most) {
                most = v;
                best = Method.WIND;
            }
        }
        var glide = wings ? land.glide(s.self.gliding ? 0 : OPEN, odds(c)) : null;
        return glide != null && glide.worth() > most ? Method.ELYTRA : best;
    }

    /** 预计落地伤害（已按保护减伤）：滑翔中按竖直速度是否压住摔落估 */
    public static double expectedDamage(Snapshot s) {
        MaceView m = s.mace;
        double h = m.height(s.self.pos.y());
        // 脚下扫描范围内没有地面（虚空 / 太高）：按摔死算（end_campaign §2.9，原来返回 0、AirRecovery 判"摔不疼"不动作）
        if (Double.isNaN(h)) return LETHAL;
        double fd = s.self.gliding && s.self.vel.y() > Ballistics.GLIDE_SAFE_VY ? 1 : FallRescue.distance(s.descend, s.self.fallDistance, h);
        return Ballistics.protectedFallDamage(fd, m.protection);
    }

    /** 选做法；返回 NONE 表示不需要或做不到（照常落地） */
    public Method begin(SkillContext c) {
        return begin(c, null);
    }

    /** only ≠ null：失足自救按效用选中了这一种（design/fall_rescue.md §5 让位），只试它，做不了返回 NONE */
    public Method begin(SkillContext c, Method only) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        method = Method.NONE;
        started = mark = s.tick;
        launch.reset();
        planned = Long.MIN_VALUE;
        jumpHeld = clicked = landed = false;
        plan = null;
        flared = resuming = false;
        Snapshot.EnemyView target = s.target();
        lastTarget = target != null && target.located() ? target.pos : null;
        equipped = m.wearingElytra;
        ProfParams glide = MaceKit.params(tiers, c.habit, "glide");
        ProfParams swap = MaceKit.params(tiers, c.habit, "armorSwap");
        openDelay = Math.max(0, MaceKit.drawInt(glide, "glide.openDelay", c.rng, 4));
        landDelay = Math.max(1, MaceKit.drawInt(swap, "armorSwap.landDelay", c.rng, 4));
        pickAt = s.tick;
        if (only != null) return method = (only == Method.WIND ? wind(s) : wings(s, c.habit)) ? only : Method.NONE;
        method = pick(c);
        // 翅膀还穿在身上：直接落也由它收尾，落地换回胸甲
        if (method == Method.NONE && m.wearingElytra) method = Method.ELYTRA;
        return method;
    }

    /** Replan against the next fresh snapshot; never replay an old item operation or reset started. */
    public void resumeControl(){resuming=true;plan=null;flared=false;planned=Long.MAX_VALUE;clicked=true;jumpHeld=false;}

    /** true = 已落地/入水；换甲已确认、无可执行换甲或地面尝试预算耗尽后交还地面装备控制。 */
    // SPAR14
    public boolean canYield(Snapshot s) {
        return !resuming && method != Method.WIND && !jumpHeld && s.handsFree()
                && (firework == null || !firework.pending());
    }

    /** 选中的做法不归这边做 */
    public boolean handsOver() {
        return method == Method.OTHER;
    }

    // AIRPEARL1227
    public boolean fallOver(Snapshot s) {
        return s.self.vel.y() > 0 && !s.self.gliding && !s.mace.wearingElytra && !jumpHeld && !resuming && s.handsFree()
                && (firework == null || !firework.pending());
    }

    /** 滑着、直接往下掉时只管方向，手空着 */
    public boolean steering(Snapshot s) {
        return method == Method.NONE || method == Method.ELYTRA && s.self.gliding && s.mace.wearingElytra && !jumpHeld && !resuming && !landed
                && (firework == null || !firework.pending());
    }

    public boolean tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        long now = s.tick;
        boolean down = s.self.onGround || s.self.inWater;
        if(firework!=null){
            firework.observe(s);
            if(firework.expired(now))firework.reset();
            if(firework.pending()){
                jumpHeld = !down && !s.self.gliding && m.wearingElytra && m.elytraUsable && MaceKit.tier(c.habit,"glide") >= 1
                        && launch.advance(r, c, out, FlightActions.Goal.GLIDE, true, m.elytraHotbar, true, started + ATTEMPT_TICKS) == FlightActions.Result.JUMP;
                MaceKit.keys(r, out, 0, 0, jumpHeld, false);
                MaceKit.look(r,out,io.github.noncontextual.playerecho.brain.core.Aim.steady(MaceKit.along(s,s.self.yaw,
                        s.self.fireworkBoostLeft>0?0:Ballistics.SETTLE_PITCH)));
                if (s.self.usingItem) out.submit(io.github.noncontextual.playerecho.brain.core.UseAtom.release(r));
                return false;
            }
        }
        if(resuming){
            resuming=false;method=m.wearingElytra?Method.ELYTRA:Method.NONE;
            equipped=m.wearingElytra;landed=false;mark=now;
        }
        boolean attemptsExhausted = now - started > ATTEMPT_TICKS;
        if (!down && attemptsExhausted && (method != Method.ELYTRA || !m.wearingElytra)) method = Method.NONE;
        if (method == Method.NONE && !down && !attemptsExhausted && now - pickAt >= REPLAN) {
            pickAt = now;
            method = pick(c);
        }
        switch (method) {
            case OTHER -> {
                return true;
            }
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
            launch.restoreChest(r, s, out);
            return false;
        }
        // 换甲结果可能在越过边缘后才读到。重新核算脚下落差，仍能直接落地或即将砸中时不穿回鞘翅。
        if (!m.wearingElytra && ((landed && pick(c) != Method.ELYTRA)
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
            equipped = false;
        } else if (!equipped) {
            equipped = true;
            mark = now;
        }
        if (!s.self.gliding) {
            jumpHeld = launch.advance(r, c, out, FlightActions.Goal.GLIDE, m.wearingElytra, m.elytraHotbar,
                    now - mark >= openDelay, started + ATTEMPT_TICKS) == FlightActions.Result.JUMP;
            MaceKit.keys(r, out, 0, 0, jumpHeld, false);
            return false;
        }
        jumpHeld = false;
        MaceKit.keys(r, out, 0, 0, false, false);
        Snapshot.EnemyView t = s.target();
        if (t != null && t.located()) lastTarget = t.pos;
        double h = m.height(s.self.pos.y());
        // LAND1228
        if (plan == null || now - planAt >= REPLAN || plan.item() != null
                && (!s.descend.cushions.containsKey(plan.item()) || s.self.cooldownTicks(plan.item()) > 0)) {
            plan = Double.isNaN(h) ? null : landing(c).glide(0, odds(c));
            planAt = now;
        }
        if (plan != null && plan.item() != null && h <= Landing.LEAD * -s.self.vel.y()) {
            var cushion = s.descend.cushions.get(plan.item());
            if (cushion != null && chooser != null && chooser.odds(c, plan.item(), cushion, s.self.vel.y()) > 0) {
                chooser.take(c, plan.item());
                method = Method.OTHER;
                return true;
            }
            plan = null;
        }
        // FLARE1228
        if (Double.isFinite(h) && (plan == null || h <= plan.flareAt())) flared = true;
        double yaw = plan == null ? s.self.yaw : plan.yaw();
        double pitch = flared || s.descend.aheadBlocked ? Ballistics.flarePitch(s.self.vel.y())
                : plan == null ? Ballistics.SETTLE_PITCH : plan.dive();
        MaceKit.look(r, out, io.github.noncontextual.playerecho.brain.core.Aim.steady(MaceKit.along(s, yaw, pitch)));
        return false;
    }
}
