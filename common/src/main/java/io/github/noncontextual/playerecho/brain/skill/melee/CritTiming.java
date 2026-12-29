package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.ItemUse;

import io.github.noncontextual.playerecho.brain.core.ItemAttack;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Mechanics;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;

/**
 * 跳劈（docs/SKILLS.md §7.2 C，共用段 = 旧 BotUnit 的 critPlan 分支）：离出手还有 riseTicks 时原地起跳，
 * 出手时刻在下落段（fallDistance > 0）且准星在目标上才出手；出手时刻到了还在地面就再跳，等了 abortAfter 个出手 tick 仍没出手就 FAILURE
 * （MainSlot 随即换别的出手，旧代码同样改走疾跑一击）。不占 MOVE_PLANAR，侧移照常由 Strafe 控制 [T7]。
 * 命中后的节奏（design/pvp_092b.md E3）：档 3 剑兵在自己命中那一 tick 被选中时，命中后 J tick（Footwork.postHitJump，每兵中心，拟真 R5）与 jumpLead 先到者起跳，起跳不要求对手在触及内
 * （触及外续跑，MainSlot.near：6 格内、看得见），空中把疾跑松掉；推算到出手那一 tick 对手会在触及外时自己按 W（不按疾跑），否则移动照旧归接近段 / 侧移，
 * 落地还没打出就按 D4 地面出手、不再跳。
 */
public final class CritTiming extends MeleeSkill implements ChaseUtility.Action {
    @Override
    public double bid(ChaseUtility.Prepared projection) { return projection.crit(); }

    @Override
    public int at(ChaseUtility.Prepared projection) { return Math.max(projection.ready(), projection.situation().fall()); }

    private static final String WAIT = "wait", LEAPT = "leapt";
    /** SkillRun 参数（E3）：命中后第几 tick 起跳（只有 E3 运行有）、起跳的 tick、起跳后离过地、落了地 */
    private static final String JUMP_J = "jumpJ", E3_JUMP = "e3Jump", E3_AIR = "e3Air", E3_LANDED = "e3Landed";
    /** 本实例当前的运行是 E3 且还没落地：MainSlot 在触及外照常 tick 它 */
    private boolean outside;

    public CritTiming(ProfParams aim) {
        super(aim);
    }

    @Override
    public boolean continuesOutsideReach() {
        return outside;
    }

    /** 没有本兵习惯时的 J：N(3.5, 1) 取整截到 [1, 7]（真人命中后 3–4 tick 起跳，research/sword_duel_1111.md）；每兵的中心见 Footwork.postHitJump（拟真 R5） */
    static int jFrom(double gauss) {
        return Footwork.delay(Footwork.J_MU, Footwork.J_SD, gauss);
    }

    static int drawJ(io.github.noncontextual.playerecho.brain.core.Rng rng) {
        return jFrom(rng.nextGaussian());
    }

    /** 本次运行的 J（不是 E3 运行为 −1） */
    int jumpAfter(SkillRun r) {
        return r.has(JUMP_J) ? (int) r.param(JUMP_J) : -1;
    }

    /** E3 只给档 3 剑兵在自己命中那一 tick 开始的运行：D4 的地面出手只管剑，是它落地后的兜底 */
    private boolean postHit(SkillContext c) {
        // F4：切破甲锤打中后这一 tick 手上还是锤、正切回剑，按剑算
        // 作者 11-17：档 3 按档 2 的冷却倒数起跳（暴击 0.18 → 档 2 的 0.96 量级），E3 的真人起跳延迟留给后续真实化，默认关（习惯 crit.postHitJump = 1 开）
        return c.snap.report.hitEntity && c.habit.required("crit.postHitJump") > 0 && c.habit.required("tier.jumpCrit") >= 3
                && blade(c) && "sword".equals(heldClass(c));
    }

    @Override
    public String id() {
        return "critTiming";
    }

    /** 原版暴击要求不在水里、不在攀爬、不骑乘、没失明；挂载参数为 null = 本兵档 0 不会（TechniqueMounts，由 tier0Fallback 的 plainHit 顶上） */
    @Override
    public boolean ready(SkillContext c) {
        Snapshot.SelfView s = c.self();
        return c.prof != null && c.target() != null && critCapable(s);
    }

    /** SkillRun 参数：本次用举盾跳劈（1 / 0）、起跳的 tick、松盾的 tick */
    private static final String SHIELD_JUMP = "shieldJump", JUMPED = "jumpedAt", RELEASE_AT = "releaseAt";
    /** 原地起跳到最高点的 tick 数（v0 0.42、每 tick (v − 0.08) × 0.98：第 6 tick 后开始下落） */
    static final int APEX = 6;
    /** 拟人统计 / GameTest：举盾跳劈的次数（开始）、起跳时举着盾的 tick */
    public int shieldJumps, shieldRiseTicks;

    /** SkillRun 参数：本次起跳提前量（档表 jumpLead 每次出手抽一次，截到 [1, 12]；共用段读 riseTicks） */
    private static final String RISE = "rise";
    static final int RISE_MIN = 1, RISE_MAX = 12;

    /** SkillRun 参数：本次出手比满冷却晚几 tick（cooldownDelay 抽值 × 本兵 crit.delayScale） */
    private static final String DELAY = "critDelay";

    /**
     * 抽了 cooldownDelay 时本次出手的 k = 手上这件武器的满冷却 tick 数 + delay（第 6 步审计 #3：每 tick 按此刻手上的武器算，
     * 跳劈切回剑后按剑的冷却，不冻结在开始时手上的斧；换手时 sinceSwing 归零，正好从这件武器重新数）；没抽为 −1
     */
    long critK(SkillRun r, SkillContext c) {
        if (!r.has(DELAY)) return -1;
        return Math.max(1, Mechanics.ticksToReady(0f, perTick(c), 1.0f) + (long) r.param(DELAY));
    }

    /** 离出手还有几 tick（≤ 0 = 该出手了）：抽了 delay 时按 critK，否则同 MeleeSkill；人已经跳起来就只等武器 */
    int due(SkillRun r, SkillContext c) {
        if (r.has(LEAPT) && !c.self().onGround) return ticksToReady(c);
        long k = critK(r, c);
        return k < 0 ? ticksToClick(r, c) : (int) k - (c.self().sinceSwing + 1);
    }

    private void publish(SkillRun r, SkillContext c) {
        long k = critK(r, c);
        if (next != null && k > 0) next.set(k, c.snap.tick);
    }

    /** 档表有 cooldownDelay（档 1–3）时出手时刻由它定，不抽 attack.clickK（tier_table_mapping 协调者裁决 #1） */
    @Override
    protected boolean drawsClickK(SkillContext c) {
        return distOrNull(c.prof, "cooldownDelay") == null;
    }

    @Override
    protected double usualClick(SkillContext c) {
        Dist delay = distOrNull(c.prof, "cooldownDelay");
        return delay == null ? super.usualClick(c) : Mechanics.ticksToReady(0f, perTick(c), 1.0f)
                + delay.sample(io.github.noncontextual.playerecho.brain.core.Rng.Centre.RNG) * c.habit.required("crit.delayScale");
    }

    /**
     * 举盾跳劈（docs/SKILLS.md §4.7 重置与暴击做法总表，2026-10-26 第 2 轮作者）：副手是盾时按本兵 crit.shieldJump.use 的概率选；
     * 起跳前到最高点附近举着盾挡，在 最高点 + N(0, 本兵 crit.shieldJump.sd) tick 松盾（最晚出手前一 tick，原版松右键与左键之间至少隔 1 tick），下落段出手。
     * 0.8.3 第 6b 步（I6，tier_table_mapping §1）：出手时刻 k = 满冷却 tick 数 + round(cooldownDelay 抽值 × 本兵 crit.delayScale)，起跳提前量 = jumpLead 抽值，
     * 都按本兵 tier.jumpCrit 的档（含小数插值）读档表、每次出手抽一次；共用段照旧 clickK / riseTicks
     */
    @Override
    public SkillRun start(SkillContext c) {
        SkillRun r = super.start(c);
        Dist lead = distOrNull(c.prof, "jumpLead");
        if (lead != null) r.param(RISE, Math.max(RISE_MIN, Math.min(RISE_MAX, Math.round(lead.sample(c.rng)))));
        Dist delay = distOrNull(c.prof, "cooldownDelay");
        if (delay != null) {
            r.param(DELAY, Math.max(0, Math.round(delay.sample(c.rng) * c.habit.required("crit.delayScale"))));
            publish(r, c);
        }
        boolean shield = ItemIds.SHIELD.equals(c.snap.inv.offhand);
        r.param(SHIELD_JUMP, shield && c.rng.nextDouble() < c.habit.required("crit.shieldJump.use") ? 1 : 0);
        if (r.param(SHIELD_JUMP) > 0) shieldJumps++;
        boolean e3 = r.param(SHIELD_JUMP) == 0 && postHit(c);
        // 举盾跳劈在触及外也照看（MainSlot.near：6 格内、看得见）：压近段由它定举不举盾、疾不疾跑
        outside = e3 || r.param(SHIELD_JUMP) > 0 || !c.target().inReach;
        // J 由 Footwork 定（拟真 R5：本兵的中心 postHitJump.mu，判断只在那一处）；没有共用走位状态的夹具按本兵习惯直接算，抽同一个正态
        if (e3) r.param(JUMP_J, footwork != null ? footwork.postHitJump(c, true) : Footwork.jumpDelay(c.habit, c.rng.nextGaussian()));
        return r;
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        Status st = step(r, c, out);
        if (r.has(SHIELD_JUMP) && r.param(SHIELD_JUMP) > 0) {
            if (st == Status.SUCCESS) {
                guardRun = r;
                guardAt = c.snap.tick;
            }
            if (st != Status.RUNNING) outside = false;
        }
        return st;
    }

    private Status step(SkillRun r, SkillContext c, IntentSink out) {
        observeAttack(c);
        if (!ready(c)) return Status.FAILURE;
        Snapshot.SelfView s = c.self();
        boolean shieldJump = r.has(SHIELD_JUMP) && r.param(SHIELD_JUMP) > 0;
        if (shieldJump && (c.snap.parallel != null || s.usingItem && !ItemUse.raising(s))) return Status.FAILURE;
        // 清障不等攻击冷却。落地就重跳会让每次出手都赶上离地减速。
        if (s.onGround && !s.usingItem && c.target().clearTicks > 1 && !c.target().allyInCrosshair
                && hit(r, c, null, out, Button.CLICK, ItemAttack.Basis.CROSSHAIR, 0)) return Status.RUNNING;
        Object weapon = weapon(c);
        int rise = r.has(RISE) ? (int) r.param(RISE) : (int) c.prof.need("riseTicks");
        double waited = r.has(WAIT) ? r.param(WAIT) : 0;
        if (waited > c.prof.need("abortAfter")) return Status.FAILURE;
        publish(r, c);
        int due = due(r, c);
        boolean e3 = r.has(JUMP_J);
        if (e3) e3Air(r, c, out);
        boolean landed = e3 && r.has(E3_LANDED), e3Jumped = e3 && e3Jumped(r);
        if (shieldJump && shieldJumpStep(r, c, out, weapon, due, rise)) return Status.RUNNING;
        if (!e3 && !shieldJump && !s.onGround && r.has(LEAPT)) noSprint(r, s, out);
        // 估价按哪一跳算就哪一刻跳；还不到时候就往里跑，跳起来后在触及外也照看到落地
        if (!e3 && !shieldJump && s.onGround && !s.usingItem && !landed) {
            var leap = ChaseUtility.leap(c);
            boolean far = !c.target().inReach;
            outside = far && leap != null && leap.from() == 0 && Footwork.pays(jumpHere(c), due);
            if (far && !outside || leap != null && leap.from() > 0 && due <= rise) {
                hold(r, weapon, out);
                closeIn(r, c, out, true);
                r.plannedAttack = c.snap.tick + (leap == null ? Math.max(due, APEX + 1) : leap.arrival().tick());
                return Status.RUNNING;
            }
            if (outside) {
                hold(r, weapon, out);
                jump(r, c, out);
                r.plannedAttack = c.snap.tick + leap.arrival().tick();
                return Status.RUNNING;
            }
        }
        if (due > 0) {
            hold(r, weapon, out);
            boolean jump;
            int lead = rise;
            if (e3) {
                // E3：命中后 J tick 与 jumpLead 先到者起跳；触及外也跳（MainSlot 只在 6 格内、看得见时 tick），不判出手距离；只跳一次。
                // 起跳门（实验，pvp_092b E3 第二轮）：推到出手那一 tick（最早是下落段 APEX + 1）对手仍在触及外就先不跳，等它回来或落到 D4
                jump = s.onGround && !e3Jumped && !landed && (due <= rise || s.sinceSwing + 1 >= r.param(JUMP_J)) && !shortAtStrike(c, Math.max(due, APEX + 1));
                if (jump) {
                    // W3-6
                    var j = jumpHere(c);
                    lead = Footwork.lead(rise, j);
                    jump = (due <= lead || s.sinceSwing + 1 >= r.param(JUMP_J)) && Footwork.pays(j, due);
                }
            } else {
                // 提前起跳：出手那一 tick 正好在下落段；举着盾也照跳。离出手距离太远就先走近再跳（空中几乎走不动）
                jump = s.onGround && due <= rise;
                if (jump) {
                    // W3-6
                    var j = jumpHere(c);
                    lead = Footwork.lead(rise, j);
                    jump = due <= lead && Footwork.pays(j, due);
                }
                if (jump && tooFar(r, c)) {
                    closeIn(r, c, out, false);
                    jump = false;
                }
            }
            if (jump) jump(r, c, out);
            int eta = Math.max(due, s.onGround ? (jump ? lead : due) : Mechanics.ticksToFall(s.vel.y(), s.fallDistance));
            r.plannedAttack = c.snap.tick + eta;
            return Status.RUNNING;
        }
        r.plannedAttack = c.snap.tick;
        Snapshot.EnemyView target = c.target();
        // WINDOW1226
        boolean landedHit = s.onGround && !s.usingItem && s.attackProgress >= 1.0f
                && blade(c) && "sword".equals(s.mainHandClass) && c.habit.required("tier.jumpCrit") >= 3
                && target.visible && ItemAttack.aimed(target) && !target.raising && target.hurtTime <= 2;
        var timing = s.onGround || e3 || shieldJump ? ChaseUtility.Timing.NORMAL : ChaseUtility.timing(c, 0);
        if (timing == ChaseUtility.Timing.RELEASE) noSprint(r, s, out);
        if ((landedHit || timing == ChaseUtility.Timing.STRIKE)
                && hit(r, c, weapon, out, Button.CLICK, ItemAttack.Basis.CROSSHAIR, 0)) {
            return Status.SUCCESS;
        }
        if (e3 && !target.inReach) {
            // E3 触及外：打不着；还没跳就跳（J 与 jumpLead 都过了），在空中或落了地都等回到触及。不计放弃（同触及外暂停的运行）
            hold(r, weapon, out);
            if (s.onGround && !e3Jumped && !landed && !shortAtStrike(c, APEX + 1) && Footwork.pays(jumpHere(c), 0)) jump(r, c, out);
            return Status.RUNNING;
        }
        trackTarget(r, c, out);
        if (s.usingItem) {
            // 客户端在用物品的 tick 丢弃左键：先松右键，下一 tick 才出手
            hold(r, weapon, out);
            releaseUse(r, out);
            return Status.RUNNING;
        }
        if (s.onGround && tooFar(r, c)) {
            hold(r, weapon, out);
            closeIn(r, c, out, false);
            return Status.RUNNING;
        }
        r.param(WAIT, waited + 1);
        // 下落段还在疾跑（追击最后一跳才松的疾跑，服务端要到这一 tick 末收到 STOP）：这时出手是疾跑击退不是暴击，等一 tick（NAVIGATION.md §5.1）
        if (s.onGround && (landed || e3Jumped)) {
            // E3 跳过了：不跳第二次，等 D4 的条件（准星照常跟）
            hold(r, weapon, out);
        } else if (s.onGround) {
            // W3-6
            if (!Footwork.pays(jumpHere(c), 0)) {
                if (ItemAttack.aimed(target) && hit(r, c, weapon, out, Button.CLICK, ItemAttack.Basis.CROSSHAIR, 0)) return Status.SUCCESS;
                hold(r, weapon, out);
                return Status.RUNNING;
            }
            hold(r, weapon, out);
            jump(r, c, out);
        } else if (s.fallDistance > 0 && !s.sprinting && aimed(r, c)) {
            strike(r, c, weapon, out);
            return Status.SUCCESS;
        } else {
            hold(r, weapon, out);
        }
        return Status.RUNNING;
    }

    /** W3-6 / I8 */
    private io.github.noncontextual.playerecho.brain.control.route.Primitives.Jump jumpHere(SkillContext c) {
        return footwork == null ? Footwork.OPEN : footwork.jumpHere(c.snap);
    }

    private void jump(SkillRun r, SkillContext c, IntentSink out) {
        out.submit(Intent.of(r).put(Channel.JUMP, true));
        jumped(c);
        r.param(LEAPT, 1);
        if (r.has(JUMP_J)) r.param(E3_JUMP, c.snap.tick);
    }

    private static boolean e3Jumped(SkillRun r) {
        return r.has(E3_JUMP) && r.param(E3_JUMP) >= 0;
    }

    /**
     * E3 每 tick 先走这里：起跳后离过地再着地 = 落了地（之后不在触及外续跑、不再跳）；按了跳 2 tick 还没离地（跳被别的技能占了）就当没跳。
     * 跳起来之后、落地之前：松疾跑，按键同追击暴击（Gait.critRelease → Walk.walk）——客户端还在疾跑那一 tick 松 W（原版只松疾跑键停不下来），
     * 之后只压着不按疾跑键，W 交还接近段照常朝对手走。subPriority 1：同为 MAIN、注册在前的接近段每 tick 按 W + 疾跑（先例 pCrit 借力暴击）
     */
    private void e3Air(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot.SelfView s = c.self();
        if (e3Jumped(r) && !r.has(E3_LANDED)) {
            if (!s.onGround) r.param(E3_AIR, 1);
            else if (r.has(E3_AIR)) r.param(E3_LANDED, c.snap.tick);
            else if (c.snap.tick - r.param(E3_JUMP) >= 2) r.param(E3_JUMP, -1);
        }
        outside = !r.has(E3_LANDED);
        if (e3Jumped(r) && !r.has(E3_LANDED) && !s.onGround) {
            Intent it = Intent.of(r).subPriority(1).put(Channel.SPRINT, false);
            if (s.sprinting) it.put(Channel.MOVE_PLANAR, io.github.noncontextual.playerecho.brain.core.Move.NONE);
            else if (!c.snap.combatDefendOnly && shortAtStrike(c, due(r, c))) it.put(Channel.MOVE_PLANAR, new io.github.noncontextual.playerecho.brain.core.Move(1, 0));
            out.submit(it);
        }
    }

    /**
     * E3 B1（pvp_092b 裁决）：按现在的合拢速度推到出手那一 tick（max(1, due) tick 后），对手会不会在触及外。边缘读数同疾跑一击（SprintHit.edgeView：
     * 延迟视图的 reachDist 按对手 lead() 外推到客户端画出来的位置），合拢 = 我朝对手的速度 + 对手朝我的速度；看不见（reachDist 为 NaN）不算
     */
    static boolean shortAtStrike(SkillContext c, int due) {
        if (Double.isNaN(c.target().reachDist)) return false;
        SprintHit.EdgeView e = SprintHit.edgeView(c);
        return e.ahead() - (e.inward() + e.approach()) * Math.max(1, due) > REACH_EDGE;
    }

    /** 原版实体触及（眼→碰撞箱） */
    static final double REACH_EDGE = 3.0;

    /** 地面松开疾跑后的滑行：每 tick 速度 ×0.546（摩擦 0.6 × 0.91），滑行距离 = 速度 × 0.546 / (1 − 0.546) */
    static final double SLIDE = 0.546 / (1 - 0.546);
    /** 举着盾走的速度（格 / tick，原版用物品时输入 ×0.2） */
    static final double SHIELD_WALK = 0.04;
    /** 已举着盾时退出起跳压近距离的回差（格）：对手边缘读数抖一下不在举盾 / 疾跑之间来回切 */
    static final double ENGAGE_HYST = 0.5;

    /**
     * 举盾跳劈的起跳压近距离之外：按此刻的边缘读数（同 shortAtStrike），扣掉松疾跑后的滑行、举盾 SHIELD_UP tick 里自己慢走与对手走来的合拢，仍在触及外。
     * 在触及内不算；看不见（reachDist 为 NaN）又不在触及内算在外（继续压近）
     */
    static boolean beyondEngage(SkillContext c) {
        Snapshot.EnemyView t = c.target();
        if (t.inReach) return false;
        if (Double.isNaN(t.reachDist)) return true;
        SprintHit.EdgeView e = SprintHit.edgeView(c);
        double carry = Math.max(0, e.inward()) * SLIDE + (SHIELD_WALK + e.approach()) * SHIELD_UP;
        double slack = ItemUse.raising(c.self()) ? ENGAGE_HYST : 0;
        return e.ahead() - carry > REACH_EDGE + slack;
    }

    /** 起跳那一 tick：暴击流按本兵 crit.sideSwitchP 抽换不换横移的边（R4-10，作者 11-06「每跳换边」「或者按概率抽换边」；抽签与翻转只在 Footwork / Strafe 一处） */
    private void jumped(SkillContext c) {
        if (footwork != null) footwork.jumped(c);
    }

    /** 举盾跳劈：起跳前盾要先举够这么多 tick（原版盾 0.25 s 后才开始挡）；准备超过 PREP_MAX tick 还没举起来（盾没了）就改普通跳劈 */
    static final int SHIELD_UP = Mechanics.SHIELD_DELAY, PREP_MAX = 20;
    private static final String PREP = "shieldPrep";

    /**
     * 举盾跳劈的一步；返回 true = 这一 tick 由它出按键。地面、起跳压近距离外（{@link #beyondEngage}）：不举盾，疾跑压近；
     * 进了距离还没进触及：举盾走近、不跳；触及内：举盾（按住右键）直到举够 SHIELD_UP tick 且离出手不超过 riseTicks，然后举着盾起跳，
     * 定下松盾时刻 = 起跳 + APEX + N(0, 本兵 crit.shieldJump.sd)；空中、上升、没到松盾时刻：继续举着（出手推到松盾之后）。
     * 到点之后交回普通流程：还在用物品就先松右键、下一 tick 才出手（原版在用物品的 tick 丢弃左键），下落段出手；起跳到出手每 tick 压住疾跑键。
     * 出手后的再举盾见 {@link #afterStrike}。
     * 移动层是 MICRO，距离按 MELEE 带：
     * 压近走 closeIn；起跳提前量与值不值得跳仍用 Footwork.lead / pays，JUMP 由这里发
     */
    private boolean shieldJumpStep(SkillRun r, SkillContext c, IntentSink out, Object weapon, int due, int rise) {
        Snapshot.SelfView s = c.self();
        long now = c.snap.tick;
        boolean usingShield = ItemUse.raising(s);
        if (s.onGround) {
            if (r.has(RELEASE_AT)) r.param(RELEASE_AT, -1);
            // 副手盾被图腾换走或进入斧劈冷却：立刻退出举盾跳劈，改走普通跳劈，不空等 PREP_MAX 期间按住右键
            if (ItemUse.blockPremise(c.snap) != null) {
                r.param(SHIELD_JUMP, 0);
                outside = false;
                return false;
            }
            if (beyondEngage(c)) {
                // 起跳压近距离外：不举盾（举着盾走 ~0.04 格 / tick），疾跑压近；自己举着的常态盾放下（刚举起不满 SHIELD_HOLD 的由仲裁器留着）。
                // 出手计划报在 SHIELD_ROOM 内：常态举盾不在这段新举
                hold(r, weapon, out);
                if (usingShield) releaseUse(r, out);
                closeIn(r, c, out, true);
                r.param(PREP, 0);
                r.plannedAttack = now + Math.min(rise + SHIELD_UP, io.github.noncontextual.playerecho.brain.core.Arbiter.SHIELD_ROOM);
                return true;
            }
            double prep = (r.has(PREP) ? r.param(PREP) : 0) + 1;
            r.param(PREP, prep);
            if (prep > PREP_MAX) {
                r.param(SHIELD_JUMP, 0);
                outside = false;
                return false;
            }
            hold(r, weapon, out);
            if (!c.target().inReach) {
                // 进了起跳压近距离、还没进触及：举盾走近，不起跳（举着盾在空中几乎走不动，触及外起跳落下来够不着）
                closeIn(r, c, out, false);
                r.plannedAttack = now + rise + SHIELD_UP;
                out.submit(raiseNoTap(c.snap, r));
                return true;
            }
            boolean up = ItemUse.blocking(s);
            // W3-6
            int lead = rise;
            boolean worth = true;
            if (up && due <= rise) {
                var j = jumpHere(c);
                lead = Footwork.lead(rise, j);
                worth = Footwork.pays(j, due);
            }
            if (!up || due > lead || !worth) {
                out.submit(raiseNoTap(c.snap, r));
                r.plannedAttack = now + Math.max(due, (up ? 0 : SHIELD_UP - Math.max(0, s.useTicks)) + lead);
                return true;
            }
            out.submit(ItemUse.offhandShield(c.snap, r).put(Channel.JUMP, true));
            noSprint(r, s, out);
            jumped(c);
            // 松盾时刻：最高点 + N(0, sd)，截到起跳后 [3, 10] tick（再晚就赶不上落地前出手）
            r.param(RELEASE_AT, now + Math.max(3, Math.min(10, APEX + Math.round(c.rng.nextGaussian() * c.habit.required("crit.shieldJump.sd")))));
            r.param(PREP, 0);
            r.plannedAttack = now + lead;
            return true;
        }
        if (!r.has(RELEASE_AT) || r.param(RELEASE_AT) < 0) return false;
        // 起跳后到出手：松盾之后接近段的疾跑键会在空中重新起疾跑，疾跑中的出手不是暴击
        noSprint(r, s, out);
        if (now < r.param(RELEASE_AT) && usingShield) {
            // 空中、没到松盾时刻：举着（上升段、过了最高点都照这个时钟，二审 #6）
            hold(r, weapon, out);
            out.submit(ItemUse.offhandShield(c.snap, r));
            if (s.vel.y() > 0) shieldRiseTicks++;
            r.plannedAttack = (long) r.param(RELEASE_AT) + 1;
            return true;
        }
        if (usingShield) {
            // 到点：明确松右键，下一 tick 才能出手
            hold(r, weapon, out);
            releaseUse(r, out);
            r.plannedAttack = now + 1;
            return true;
        }
        return false;
    }

    /**
     * 压住疾跑键（subPriority 1 压过同为 MAIN、注册在前的接近段的 W + 疾跑，先例 e3Air）：客户端还在疾跑时连 W 一起松（原版只松疾跑键停不下来）。
     * 单独一捆：不和起跳 / 举盾 / 出手捆绑在一起，免得疾跑通道被占时整捆被拒
     */
    private static void noSprint(SkillRun r, Snapshot.SelfView s, IntentSink out) {
        Intent it = Intent.of(r).subPriority(1).put(Channel.SPRINT, false);
        if (s.sprinting) it.put(Channel.MOVE_PLANAR, io.github.noncontextual.playerecho.brain.core.Move.NONE);
        out.submit(it);
    }

    /** 出手后多少 tick 内负责把盾再举起来：原版松右键到再举至少隔 Arbiter.MIN_DOWN（点按右键门），留 1 tick 余量 */
    static final int POST_GUARD = io.github.noncontextual.playerecho.brain.core.Arbiter.MIN_DOWN + 1;
    /** 最近一次举盾跳劈出手的运行与 tick（出手后的再举盾以它的名义申请：同一运行刚松过右键，不受"别人松盾后不新举"的门） */
    private SkillRun guardRun;
    private long guardAt;

    /**
     * 举盾跳劈出手后立刻再举盾（护住出手冷却）：出手后 POST_GUARD tick 内、副手是盾且不在冷却、还没在用物品时，每 tick 申请举盾（minHold：举起后按满 SHIELD_HOLD），
     * 同时压住疾跑键（刚落下的衔接拍不疾跑）。noTap 由仲裁器卡在松盾后满 MIN_DOWN 那一 tick 生效（出手前一 tick 松的盾，最早在出手后第 2 tick 举起）
     */
    @Override
    public void afterStrike(SkillContext c, IntentSink out) {
        super.afterStrike(c, out);
        if (guardRun == null) return;
        long since = c.snap.tick - guardAt;
        if (since <= 0) return;
        Snapshot.SelfView s = c.self();
        if (since > POST_GUARD || s.usingItem || c.target() == null || !c.snap.fight.engage()
                || c.target().raising || !ItemIds.SHIELD.equals(c.snap.inv.offhand)) {
            guardRun = null;
            return;
        }
        if (c.snap.parallel != null) return;
        noSprint(guardRun, s, out);
        if (ItemUse.blockPremise(c.snap) != null) return;
        Intent raise = raiseNoTap(c.snap, guardRun);
        raise.minHold = true;
        out.submit(raise);
    }

    /** 举盾跳劈准备阶段的举盾：标 noTap——自己刚松盾出完手、下一 tick 又举起就是点按右键（AC-Q4-2；11-13 实测 critTiming 松盾后 1 tick 重举），等满 Arbiter.MIN_DOWN */
    private static Intent raiseNoTap(Snapshot s, SkillRun r) {
        Intent it = ItemUse.offhandShield(s, r);
        it.noTap = true;
        return it;
    }
}
