package io.github.noncontextual.playerecho.dev;

import io.github.noncontextual.playerecho.brain.core.HabitNumbers;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;
import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.world.TeamCache;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Mouse;
import io.github.noncontextual.playerecho.input.InputTick;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.unit.MaceKit;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.UnitObserver;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.brain.core.CommandLayer;
import io.github.noncontextual.playerecho.brain.core.TargetSelector;
import io.github.noncontextual.playerecho.brain.skill.Triggers;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.reflex.JumpReset;
import io.github.noncontextual.playerecho.input.InputObserver;
import io.github.noncontextual.playerecho.brain.skill.sustain.Eat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

/**
 * C5 拟人指标（docs/SKILLS.md §12.2，对照 fit_2026-10-25）：只在 InputSession.stats 开着时累计，按 NULL 兵分开，
 * `/playerecho dev human` 打印每兵一行 + 总体，`/playerecho dev brain reset` 清零。全部是服务端量：
 * - 疾跑击退后重新疾跑：出手前服务端在疾跑且蓄力 > 0.9、出手后服务端停了疾跑 = 一次疾跑击退；之后第一个服务端疾跑的 END tick − 命中 tick，20 tick 内没有记不重置
 * - 剑出手 k：打中实体时主手是剑，k = 命中 tick − 上次挥手或主手换物品的 tick
 * - 换目标（fit §4 口径）：60 tick 内连续两次命中、自己 6 格内有上一个目标以外的敌人；Δ = d(上一个目标) − d(最近的另一名敌人)
 * - TargetSelector 的每次换目标考虑（原因、Δ、换没换）
 * - 受击 tick 起跳（AC-C5-5a/b）：在受击那一刻记（takeKnockback，hurtTime 刚置 10，同 tick 只记一次），按这一 server tick 里兵自己的 HEAD 归属，
 *   与实体更新顺序无关。受击在兵的 HEAD 之前：机会 = 那个 HEAD 时着地（击退还没走），起跳 = 那个 HEAD 按着空格；
 *   受击在 HEAD 之后：机会 = 这个 HEAD 时着地（自己这 tick 移动之前），起跳 = 这个 HEAD 按着空格，没按则看下一个 HEAD（受击后最早生效的输入）且仍着地。
 *   其中空格由 JumpReset 发出（技能自己的触发记录：JumpReset.Listener → BotInput.jrOutcome，InputWriter 写入时标 jrJump）的另记；
 *   技能每次起跳按"受击 tick − 起跳 tick"记 −1..3，4 tick 内没有着地受击记 none；起跳与否分三组记受击后 5 次移动沿击退方向的位移，
 *   再按受击时是否在疾跑且面朝攻击方分开（原版 jump 的 0.2 只在疾跑时沿朝向给）
 * - 1b：出手距离（剑 / 斧打中生物时两者脚底的水平距离，按这一周期 keepRange 做没做分开）；甩准星出手时服务端 yaw 与"我 → 目标"方位的夹角；
 *   每兵的技能触发记录（Triggers：计数、样本）与抽到的档位 tier.*
 * - C6 回血 / 进食（[heal] 行，AC-C6-1/4/11/13）：HEAL 段进出按本兵此刻的习惯审计（§6.1 HEAL = (lowE ∨ lowH) ∧ 有金苹果）：段内记下 health ≤ healAt.enter
 *   （lowH 进过）和 health + 吸收 ≤ retreatHp.enter（lowE 进过）；进入时两条都没进记违例；还有金苹果、活着却退出时，进过的那条线没回到退出值
 *   （health < healAt.exit / health + 吸收 < retreatHp.exit）记违例、
 *   开吃次数与开吃时 health、四种结果（吃完 / EatInterrupt 放下 / 外部中止 / 卡死）、每次放下的剩余 tick 与 k 和距离（剩余 ≤ k 或距离 ≥ dist 记违例）、
 *   按住 tick 里有移动申请的占比（按本兵抽到的 heal.moveWhileEating 分组）
 * - C7 命令层（[human] TOTAL command 行，AC-C7-5/7/8）：喊出 / 听到的喊话、听到后直接取用 / 换目标考虑、首领先验的获取与考虑、
 *   归队段数与"失去目标 → 开始走 / 到达阵位"的 tick 差
 */
public final class HumanStats {
    private static final int[] BIN_EDGES_X10 = {-10, 5, 20, 50};
    private static final String[] BINS = {"<-1", "-1..0.5", "0.5..2", "2..5", ">=5"};

    /** 命令层事件（拟人统计计数） */
    /** SOUND = 听觉送达（4c）、SOUND_ACQUIRE = 只凭听到取到目标 */

    public static final class Unit implements HabitNumbers {
        public final String name;
        public final String rank;
        public final Map<String, Double> drawn;
        public final Triggers triggers;
        final List<Double> hitDist = new ArrayList<>(), hitDistKr = new ArrayList<>(), flickDeg = new ArrayList<>();
        public final Map<String, String> labels;
        /** 抽完的习惯（调试改过的值也在里面） */
        public final HabitView habits;
        boolean inHeal, sawH, sawE;
        /** 开吃（0 heal 1 feed）、heal 开吃时 health（取整 0..20）、结果（Eat.Outcome 序号） */
        final int[] eatStarts = new int[2], eatHp = new int[21], eatOut = new int[4];
        public int dropBad, holdTicks, holdMoving, healIn, healOut, healInBad, healOutBad;
        public final List<String> drops = new ArrayList<>();
        final int[] resprint = new int[21];
        public int sprintHits, noReset;
        public final Map<Integer, Integer> k = new TreeMap<>();
        public int jrOpp, jrJump, jrSkill, jrTrig;
        /** 抽签结果、执行了的起跳按抽签结果（分别用技能和输入观测的枚举序号）；起跳相对受击：下标 = 受击 tick − 起跳 tick + 1（−1..3），5 = none */
        final int[] jrDraw = new int[4], jrTrigBy = new int[4], jrOffset = new int[6];
        /** 还没配上受击的技能起跳（HEAD tick） */
        final ArrayDeque<Integer> trigs = new ArrayDeque<>();
        public int headTick = Integer.MIN_VALUE, hitTick = Integer.MIN_VALUE, pendingEarly = Integer.MIN_VALUE, pendingLate = Integer.MIN_VALUE;
        boolean groundHead, jumpHead, skillHead;
        /**
         * 击退位移：起点、方向（单位）、已走的移动次数、分组（0 技能起跳 1 其他起跳 2 没跳；受击时没在疾跑且面朝攻击方的 +3；−1 未定 −2 不计）
         */
        double kbX, kbZ, kbDx, kbDz;
        int kbMoves = -1, kbBucket;
        boolean kbSprintFacing;
        final double[] kbSum = new double[6];
        final int[] kbN = new int[6];
        final int[] swN = new int[5], swY = new int[5];
        final int[] decN = new int[5], decY = new int[5];
        public final int[] cmd = new int[UnitObserver.Cmd.values().length];
        /** 0.6.0 获取时离目标的距离：看见本人 / 只看见名牌 / 只听到（AC VIS 获取距离） */
        final List<Double> acqBody = new ArrayList<>(), acqLabel = new ArrayList<>(), acqSound = new ArrayList<>();
        /** 按原因（TargetSelector.Reason 序号）的换目标考虑 / 换了 */
        final int[] reasonN = new int[TargetSelector.Reason.values().length], reasonY = new int[TargetSelector.Reason.values().length];
        final List<Integer> regroupMove = new ArrayList<>(), regroupArrive = new ArrayList<>();
        int pendingSprintHit = -1;
        int lastReset = Integer.MIN_VALUE / 2;
        String lastMain;
        public LivingEntity lastHit;
        int lastHitTick = Integer.MIN_VALUE / 2;
        /** 打中实体的出手数、其中暴击（原版 PlayerEntity.isCriticalHit 的条件 + 蓄力 > 0.9） */
        public int hitsAll, crits, swings;
        /** 选择器本 tick 的目标；上次命中以来目标怎么变的（换目标原因 / 重新获取，null = 没变） */
        int selTarget = -1;
        String selChange;
        /** 换目标归因：Δ 段|原因|换没换 → 次数 */
        final Map<String, Integer> swCause = new TreeMap<>();
        /**
         * 步态与空闲（docs/NAVIGATION.md §5.1、SKILLS §4.7 Idle）：非交战移动 tick 按疾跑着地 / 疾跑腾空 / 走着地 / 不疾跑腾空；疾跑着地起跳次数；
         * 追击留暴击次数、追击后第一下的命中数与其中暴击数；空闲 tick、其中站着的、站着时 |Δyaw| &gt; 2° 的；Idle 的小动作计数
         */
        public final int[] gait = new int[4];
        public int gaitJumps, critSetups, chaseHits, chaseCrits, idleTicks, idleStill, idleLook;
        int[] idleCounts = new int[6], idleBase;
        int critBase = -1;
        String gaitStyle = "-", idleStyle = "-";
        public boolean moved, lastGround, lastGroundSprint, critArmed, chaseOpen;
        public double lx, ly, lz;
        float lyaw;
        int lastChaseTick = Integer.MIN_VALUE / 2;

        public Unit(String name, String rank, Map<String, Double> drawn, Map<String, String> labels, HabitView habits, Triggers triggers) {
            this.name = name;
            this.rank = rank;
            this.drawn = drawn;
            this.labels = labels;
            this.habits = habits;
            this.triggers = triggers;
        }

        /** 抽到的数值习惯（违例判定用）；没抽过的取 fallback */
        @Override
        public double num(String key, double fallback) {
            Double v = drawn.get(key);
            return v == null ? fallback : v;
        }
    }

    private static final Map<UUID, Unit> UNITS = new LinkedHashMap<>();

    private HumanStats() {}

    public static NullArmy.SpawnObserver spawnObserver() {
        return new NullArmy.SpawnObserver() {
            @Override public void registered(UUID id, String name, String profile, Map<String, Double> drawn,
                                             Map<String, String> labels, HabitView habits, Triggers triggers) {
                register(id, name, profile, drawn, labels, habits, triggers);
            }

            @Override public void redrawn(UUID id, String path, double value) {
                HumanStats.redrawn(id, path, value);
            }

            @Override public void relabeled(UUID id, String path, String label) {
                HumanStats.relabeled(id, path, label);
            }
        };
    }

    private static void register(UUID id, String name, String rank, Map<String, Double> drawn, Map<String, String> labels, HabitView habits, Triggers triggers) {
        UNITS.put(id, new Unit(name, rank, drawn, labels, habits, triggers));
    }

    public static void clear() {
        UNITS.clear();
    }

    /** 统计清零，兵和抽值保留 */
    public static void reset() {
        UNITS.replaceAll((id, u) -> {
            u.triggers.clear();
            return new Unit(u.name, u.rank, u.drawn, u.labels, u.habits, u.triggers);
        });
    }

    private static Unit unit(ServerPlayer p) {
        return InputSession.stats ? UNITS.get(p.getUUID()) : null;
    }

    private static int now(ServerPlayer p) {
        return p.level().getServer().getTickCount();
    }

    private static int bin(double delta) {
        int x = (int) Math.floor(delta * 10), i = 0;
        while (i < BIN_EDGES_X10.length && x >= BIN_EDGES_X10[i]) i++;
        return i;
    }

    /** Mouse.click 里、p.attack 之前；返回出手前服务端疾跑且蓄力 > 0.9（afterAttack 用） */
    public static boolean beforeAttack(ServerPlayer p, Entity e) {
        Unit u = unit(p);
        if (u == null) return false;
        int t = now(p);
        if (ItemCaps.sword(p.getMainHandItem())) u.k.merge(t - u.lastReset, 1, Integer::sum);
        u.hitsAll++;
        if (e instanceof LivingEntity && p.getAttackStrengthScale(0.5f) > 0.9f && p.fallDistance > 0 && !p.onGround() && !p.onClimbable()
                && !p.isInWater() && !p.hasEffect(net.minecraft.world.effect.MobEffects.BLINDNESS) && !p.isPassenger() && !p.isSprinting()) u.crits++;
        if (e instanceof LivingEntity && u.chaseOpen && t - u.lastChaseTick <= 20) {
            // 追击（目标在拉开）之后的第一下：是不是暴击（发版指标"追击暴击占比"）
            u.chaseOpen = false;
            u.chaseHits++;
            if (p.getAttackStrengthScale(0.5f) > 0.9f && p.fallDistance > 0 && !p.onGround() && !p.isSprinting()) u.chaseCrits++;
        }
        if (e instanceof LivingEntity && (ItemCaps.sword(p.getMainHandItem()) || ItemCaps.axe(p.getMainHandItem()))) {
            double d = Math.hypot(e.getX() - p.getX(), e.getZ() - p.getZ());
            (u.triggers.flag("keepRange") ? u.hitDistKr : u.hitDist).add(d);
        }
        if (e instanceof LivingEntity le) {
            if (u.lastHit != null && t - u.lastHitTick <= 60) {
                double dPrev = p.distanceTo(u.lastHit), dOther = Double.MAX_VALUE;
                for (LivingEntity o : p.level().getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(6),
                        o -> o != p && o != u.lastHit && o.isAlive() && !TeamCache.teammate(p, o) && MaceKit.isEnemy(p, o))) {
                    double d = p.distanceTo(o);
                    if (d <= 6) dOther = Math.min(dOther, d);
                }
                if (dOther < Double.MAX_VALUE && u.lastHit.isAlive()) {
                    int b = bin(dPrev - dOther);
                    u.swN[b]++;
                    if (le != u.lastHit) u.swY[b]++;
                    // 归因：上一个目标已在 6 格外 / 打中的不是选择器的目标（准星扫到别人）/ 选择器换了目标的原因 / 没换
                    String cause = dPrev > 6 ? "prevFar" : e.getId() != u.selTarget ? "xhairOther" : u.selChange != null ? u.selChange : "kept";
                    u.swCause.merge(BINS[b] + "|" + cause + "|" + (le != u.lastHit ? 1 : 0), 1, Integer::sum);
                }
            }
            u.lastHit = le;
            u.lastHitTick = t;
            u.selChange = null;
        }
        return p.isSprinting() && p.getAttackStrengthScale(0.5f) > 0.9f;
    }

    public static void afterAttack(ServerPlayer p, boolean sprintBefore) {
        Unit u = unit(p);
        if (u == null || !sprintBefore || p.isSprinting()) return;
        int t = now(p);
        // 上一次疾跑击退还没记到重新疾跑（同一 HEAD 里又疾跑出手了）：服务端出手前在疾跑 = 已经续上
        if (u.pendingSprintHit >= 0) {
            int dt = t - u.pendingSprintHit;
            if (dt > 0 && dt <= 20) u.resprint[dt]++;
            else u.noReset++;
        }
        u.sprintHits++;
        u.pendingSprintHit = t;
    }

    /** 甩准星出手（Mouse.click 的 flick 分支，结算前）：服务端 yaw 与"我 → 目标"方位的夹角 = 击退方向偏了多少 */
    public static void flick(ServerPlayer p, Entity e) {
        Unit u = unit(p);
        if (u == null) return;
        double bearing = Ballistics.yawTo(e.getX() - p.getX(), e.getZ() - p.getZ());
        double d = Angles.wrapWithOffset(p.getYRot() - bearing);
        u.flickDeg.add(Math.abs(d));
    }

    /** 挥手（含点空）：攻击冷却清零 */
    public static void swing(ServerPlayer p) {
        Unit u = unit(p);
        if (u == null) return;
        u.lastReset = now(p);
        u.swings++;
    }

    /** InputTick.head 动作执行前、移动之前：本 tick 的空格；bySkill = 这次空格由 JumpReset 发出，outcome 是它的抽签结果 */
    public static void headBeforeActions(ServerPlayer p, boolean jump, boolean bySkill, InputObserver.JumpOutcome outcome) {
        Unit u = unit(p);
        if (u == null) return;
        int t = now(p);
        boolean ground = p.onGround(), skill = jump && bySkill;
        if (skill) {
            u.jrTrig++;
            if (outcome != null) u.jrTrigBy[outcome.ordinal()]++;
            u.trigs.add(t);
        }
        if (u.pendingEarly == t) {
            if (ground) resolve(u, t, jump, skill);
            else u.kbBucket = -2;
        }
        if (u.pendingLate == t - 1) resolve(u, t - 1, jump && ground, skill && ground);
        u.pendingEarly = u.pendingLate = Integer.MIN_VALUE;
        while (!u.trigs.isEmpty() && u.trigs.peekFirst() < t - 4) {
            u.trigs.pollFirst();
            u.jrOffset[5]++;
        }
        u.headTick = t;
        u.groundHead = ground;
        u.jumpHead = jump;
        u.skillHead = skill;
    }

    /** LivingEntity.takeKnockback 开头（mixin）：(x, z) 指向攻击方，击退朝反方向；只记刚受伤（hurtTime = 10）的，同 tick 第二次（疾跑附加击退）不记 */
    public static void knockback(ServerPlayer p, double x, double z) {
        Unit u = unit(p);
        if (u == null || p.hurtTime != 10) return;
        int t = now(p);
        if (u.hitTick == t) return;
        u.hitTick = t;
        double len = Math.sqrt(x * x + z * z);
        u.kbX = p.getX();
        u.kbZ = p.getZ();
        u.kbDx = len < 1e-6 ? 0 : -x / len;
        u.kbDz = len < 1e-6 ? 0 : -z / len;
        u.kbMoves = 0;
        u.kbBucket = -1;
        // 原版 jump 只在疾跑时沿朝向加 0.2：受击时在疾跑（客户端标志）且面朝攻击方的才可能卸力
        double yaw = Math.toRadians(p.getYRot());
        u.kbSprintFacing = BotInput.clientSprinting(p) && len > 1e-6 && (-Math.sin(yaw) * x + Math.cos(yaw) * z) / len > 0.5;
        if (u.headTick != t) {
            u.pendingEarly = t;
        } else if (!u.groundHead) {
            u.kbBucket = -2;
        } else if (u.jumpHead) {
            resolve(u, t, true, u.skillHead);
        } else {
            u.pendingLate = t;
        }
    }

    private static void resolve(Unit u, int hit, boolean jumped, boolean skill) {
        u.jrOpp++;
        if (jumped) u.jrJump++;
        if (skill) u.jrSkill++;
        u.kbBucket = (skill ? 0 : jumped ? 1 : 2) + (u.kbSprintFacing ? 0 : 3);
        for (var it = u.trigs.iterator(); it.hasNext(); ) {
            int off = hit - it.next();
            if (off >= -1 && off <= 3) {
                u.jrOffset[off + 1]++;
                it.remove();
                break;
            }
        }
    }

    /** InputTick.afterTick（playerTick TAIL，本 tick 移动之后）：受击后第 5 次移动结算击退位移 */
    public static void afterMove(ServerPlayer p) {
        Unit u = unit(p);
        if (u == null || u.kbMoves < 0 || ++u.kbMoves < 5) return;
        u.kbMoves = -1;
        if (u.kbBucket < 0) return;
        u.kbSum[u.kbBucket] += (p.getX() - u.kbX) * u.kbDx + (p.getZ() - u.kbZ) * u.kbDz;
        u.kbN[u.kbBucket]++;
    }

    /** JumpReset 的每次抽签（技能触发记录） */
    public static void jrDrawn(ServerPlayer p, JumpReset.Outcome o) {
        Unit u = unit(p);
        if (u != null) u.jrDraw[o.ordinal()]++;
    }

    /** /playerecho unit <兵> habit 改了抽值：报告里的 draw 跟着改 */
    private static void redrawn(UUID id, String path, double v) {
        Unit u = UNITS.get(id);
        if (u != null) u.drawn.put(path, v);
    }

    /** /playerecho unit <兵> habit 改了类别型习惯 */
    private static void relabeled(UUID id, String path, String v) {
        Unit u = UNITS.get(id);
        if (u != null) u.labels.put(path, v);
    }

    // ---------------- C6 回血 / 进食 ----------------

    public static void eatStarted(ServerPlayer p, Purpose purpose, float health, double dist) {
        Unit u = unit(p);
        if (u == null) return;
        u.eatStarts[purpose == Purpose.FEED ? 1 : 0]++;
        if (purpose != Purpose.FEED) u.eatHp[Math.max(0, Math.min(20, Math.round(health)))]++;
    }

    public static void eatEnded(ServerPlayer p, Purpose purpose, Eat.Outcome o, float health, int left, int k, double dist) {
        Unit u = unit(p);
        if (u == null) return;
        u.eatOut[o.ordinal()]++;
        if (o != Eat.Outcome.INTERRUPTED) return;
        if (left <= k || !(dist < u.required("eatInterrupt.dist"))) u.dropBad++;
        if (u.drops.size() < 8) u.drops.add(String.format(Locale.ROOT, "%s:left%d/k%d@%.2f", purpose == Purpose.FEED ? "feed" : "heal", left, k, dist));
    }

    public static void eatHeld(ServerPlayer p, boolean moved) {
        Unit u = unit(p);
        if (u == null) return;
        u.holdTicks++;
        if (moved) u.holdMoving++;
    }

    /** 每 tick（Sustain）：HEAL 段进出与段内血量；阈值读这名兵此刻的习惯 */
    public static void healTick(ServerPlayer p, boolean inHeal, float health, float absorption, int apples) {
        Unit u = unit(p);
        if (u == null) return;
        HabitView h = u.habits;
        double e = h.required("healAt.enter"), x = h.required("healAt.exit"), re = h.required("retreatHp.enter"), rx = h.required("retreatHp.exit");
        float hp = health + absorption;
        if (inHeal) {
            if (!u.inHeal) {
                u.healIn++;
                u.sawH = u.sawE = false;
            }
            u.sawH |= health <= e;
            u.sawE |= hp <= re;
            if (!u.inHeal) {
                if (!u.sawH && !u.sawE) u.healInBad++;
                debugEp(u, "in", health, absorption, e, x, apples);
            }
        } else if (u.inHeal) {
            u.healOut++;
            boolean early = u.sawH && health < x || u.sawE && hp < rx;
            if (apples > 0 && p.isAlive() && early) u.healOutBad++;
            debugEp(u, early && apples > 0 ? "out(early)" : "out", health, absorption, e, x, apples);
        }
        u.inHeal = inHeal;
    }

    private static void debugEp(Unit u, String what, float health, float absorption, double e, double x, int apples) {
        if (InputSession.debug) ModLog.LOG.info("[healEp] {} {} health={} abs={} enter={} exit={} lowH={} lowE={} apples={}", u.name, what,
                health, absorption, Math.round(e * 10) / 10.0, Math.round(x * 10) / 10.0, u.sawH, u.sawE, apples);
    }

    /** InputTick.head 动作执行后：主手换了物品 = 攻击冷却清零 */
    public static void headAfterActions(ServerPlayer p, String mainItem) {
        Unit u = unit(p);
        if (u == null) return;
        if (u.lastMain != null && !u.lastMain.equals(mainItem)) u.lastReset = now(p);
        u.lastMain = mainItem;
    }

    /** 每兵每 tick END（BotUnit.begin）：重新疾跑 */
    static void end(ServerPlayer p) {
        Unit u = unit(p);
        if (u == null || u.pendingSprintHit < 0) return;
        int dt = now(p) - u.pendingSprintHit;
        if (p.isSprinting() && dt > 0) {
            if (dt <= 20) u.resprint[dt]++;
            else u.noReset++;
            u.pendingSprintHit = -1;
        } else if (dt > 20) {
            u.noReset++;
            u.pendingSprintHit = -1;
        }
    }

    /**
     * 每兵每 tick END 开头（BotUnit.begin，目标选择之前）：上一 tick 的步态 / 空闲结果。calm = 上一 tick 没有目标、100 tick 内没跟敌人交手
     * （replay_2026-10-26b §9 "非交战"的近似）；idle = 上一 tick 在阵位闲着；chase = 上一 tick 步态情境是追击；critArmed = 在留暴击
     */
    public static void move(ServerPlayer p, boolean calm, boolean idle, boolean chase, boolean critArmed, int critSetups, String gaitStyle, String idleStyle, int[] idleCounts) {
        Unit u = unit(p);
        if (u == null) return;
        double dx = p.getX() - u.lx, dz = p.getZ() - u.lz, v = Math.hypot(dx, dz);
        boolean ground = p.onGround(), sprint = BotInput.clientSprinting(p);
        if (u.moved && v < 2) {
            if (calm && v >= 0.05) u.gait[(sprint ? 0 : 2) + (ground ? 0 : 1)]++;
            if (u.lastGround && !ground && p.getY() > u.ly + 0.01 && u.lastGroundSprint) u.gaitJumps++;
            if (idle) {
                u.idleTicks++;
                if (v < 0.02) {
                    u.idleStill++;
                    if (Math.abs(net.minecraft.util.Mth.wrapDegrees(p.getYRot() - u.lyaw)) > 2) u.idleLook++;
                }
            }
        }
        u.lastGroundSprint = calm && ground && sprint && v >= 0.05;
        u.moved = true;
        u.lx = p.getX();
        u.ly = p.getY();
        u.lz = p.getZ();
        u.lyaw = p.getYRot();
        u.lastGround = ground;
        u.critArmed = critArmed;
        if (chase) {
            u.lastChaseTick = now(p);
            u.chaseOpen = true;
        }
        // Gait / Idle 的计数是兵一生的累计：按本统计窗口第一次见到时的值作基线（统计清零后不混进旧数，审计 #12）
        if (u.critBase < 0) u.critBase = critSetups;
        u.critSetups = critSetups - u.critBase;
        u.gaitStyle = gaitStyle;
        u.idleStyle = idleStyle;
        if (idleCounts != null) {
            if (u.idleBase == null) u.idleBase = idleCounts.clone();
            for (int k = 0; k < 6; k++) u.idleCounts[k] = idleCounts[k] - u.idleBase[k];
        }
    }

    public static void decision(ServerPlayer p, TargetSelector.Decision d) {
        Unit u = unit(p);
        if (u == null) return;
        int b = bin(d.delta());
        u.decN[b]++;
        if (d.switched()) u.decY[b]++;
        u.reasonN[d.reason().ordinal()]++;
        if (d.switched()) u.reasonY[d.reason().ordinal()]++;
    }

    /** 每兵每 tick 选完目标：记下选择器的目标与它这一 tick 怎么变的（换目标归因用） */
    public static void selected(ServerPlayer p, int target, String change) {
        Unit u = unit(p);
        if (u == null) return;
        if (change != null && target != u.selTarget) u.selChange = change;
        u.selTarget = target;
    }

    /** 获取到目标（从没有目标到有）：距离与来源（0 本人 1 名牌 2 听到 / 其他） */
    public static void acquired(ServerPlayer p, double dist, int source) {
        Unit u = unit(p);
        if (u != null) (source == 0 ? u.acqBody : source == 1 ? u.acqLabel : u.acqSound).add(dist);
    }

    public static void commandEvent(ServerPlayer p, UnitObserver.Cmd c) {
        Unit u = unit(p);
        if (u != null) u.cmd[c.ordinal()]++;
    }

    /** 一段归队结束（到达或被新目标打断）：开始走、到达相对失去目标的 tick 差（没走 / 没到不记） */
    public static void regroup(ServerPlayer p, CommandLayer.Regroup r) {
        Unit u = unit(p);
        if (u == null) return;
        if (r.moveAt() >= 0) u.regroupMove.add((int) (r.moveAt() - r.start()));
        if (r.arrived() >= 0) u.regroupArrive.add((int) (r.arrived() - r.start()));
    }

    // ---------------- 报告 ----------------

    private static int quantile(Map<Integer, Integer> hist, double q) {
        int n = hist.values().stream().mapToInt(Integer::intValue).sum(), c = 0;
        for (Map.Entry<Integer, Integer> e : hist.entrySet()) if ((c += e.getValue()) >= q * n && n > 0) return e.getKey();
        return -1;
    }

    private static int median(int[] hist) {
        int n = Arrays.stream(hist).sum(), c = 0;
        for (int i = 0; i < hist.length; i++) if ((c += hist[i]) * 2 >= n && n > 0) return i;
        return -1;
    }

    /** 中位数(n)；空为 -(0) */
    private static String med(List<Double> v) {
        if (v.isEmpty()) return "-(0)";
        List<Double> c = new ArrayList<>(v);
        Collections.sort(c);
        return String.format(Locale.ROOT, "%.2f(%d)", c.get(c.size() / 2), c.size());
    }

    private static String kb(double sum, int n) {
        return n == 0 ? "-(0)" : String.format(Locale.ROOT, "%.3f(%d)", sum / n, n);
    }

    private static String label(Unit u, String key) {
        return u.labels.getOrDefault(key, "-");
    }

    private static String drawn(Unit u, String key, String fmt) {
        Double v = u.drawn.get(key);
        return v == null ? "-" : String.format(Locale.ROOT, fmt, v);
    }

    public static List<String> report() {
        List<String> lines = new ArrayList<>();
        int[] resAll = new int[21];
        int sprintAll = 0, noResetAll = 0, oppAll = 0, jumpAll = 0, skillAll = 0, trigAll = 0, unitsZero = 0, unitsJr30 = 0, units = 0;
        int[] drawAll = new int[4], trigByAll = new int[4], offAll = new int[6], kbN = new int[6];
        double[] kbSum = new double[6];
        Map<Integer, Integer> kAll = new TreeMap<>();
        Map<String, Integer> trigAll1b = new TreeMap<>(), swCauseAll = new TreeMap<>();
        int hitsAll = 0, critsAll = 0, swingsAll = 0;
        Map<String, List<Double>> samplesAll = new TreeMap<>();
        List<Double> hitKrAll = new ArrayList<>(), hitOtherAll = new ArrayList<>(), flickAll = new ArrayList<>();
        int[] swN = new int[5], swY = new int[5], decN = new int[5], decY = new int[5];
        for (Unit u : UNITS.values()) {
            units++;
            int kn = u.k.values().stream().mapToInt(Integer::intValue).sum();
            int mode = u.k.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(-1);
            List<Integer> ks = new ArrayList<>();
            u.k.forEach((k, c) -> ks.addAll(Collections.nCopies(c, k)));
            int resN = Arrays.stream(u.resprint).sum();
            lines.add(String.format(Locale.ROOT,
                    "[human] %s %s | draw use=%s noReset=%s sShare=%s onsetScale=%s relMu=%s kMu=%s kTau=%s"
                            + " | sprintHits=%d resprintMed=%d eq2=%d noReset=%d | kN=%d kMode=%d kMed=%d k11=%d"
                            + " | jrOpp=%d jrJump=%d jrSkill=%d jrTrig=%d trigAE=%d/%d draw=%s off=%s | sw0.5..2=%d/%d dec0.5..2=%d/%d",
                    u.name, u.rank, drawn(u, "jumpReset.use", "%.3f"), drawn(u, "tap.noResetRate", "%.2f"), drawn(u, "tap.sShare", "%.2f"),
                    drawn(u, "tap.releaseOnset.scale", "%.2f"), drawn(u, "tap.releaseTicks.mu", "%.2f"),
                    drawn(u, "attack.clickK.sword.mu", "%.2f"), drawn(u, "attack.clickK.sword.tau", "%.2f"),
                    u.sprintHits, median(u.resprint), u.resprint[2], u.noReset, kn, mode, ks.isEmpty() ? -1 : ks.get(ks.size() / 2),
                    u.k.getOrDefault(11, 0), u.jrOpp, u.jrJump, u.jrSkill, u.jrTrig, u.jrTrigBy[InputObserver.JumpOutcome.ACCURATE.ordinal()],
                    u.jrTrigBy[InputObserver.JumpOutcome.EARLY.ordinal()], Arrays.toString(u.jrDraw), Arrays.toString(u.jrOffset),
                    u.swY[2], u.swN[2], u.decY[2], u.decN[2]));
            StringBuilder tiers = new StringBuilder();
            u.drawn.forEach((k, v) -> {
                // 浮点档（AC-FSK-5）：读当前习惯（出兵后 unit habit 改的也显示），两位小数
                if (k.startsWith("tier.") && !k.startsWith("tier.draw")) tiers.append(' ').append(k.substring(5)).append('=').append(io.github.noncontextual.playerecho.brain.skill.TierLerp.text(u.habits == null ? v : u.habits.num(k, v)));
            });
            lines.add(String.format(Locale.ROOT, "[human] %s 1b tiers:%s | trig=%s | hitDist kr=%s other=%s", u.name, tiers, u.triggers.counts(),
                    med(u.hitDistKr), med(u.hitDist)));
            u.triggers.counts().forEach((k, v) -> trigAll1b.merge(k, v, Integer::sum));
            u.triggers.samples().forEach((k, v) -> samplesAll.computeIfAbsent(k, x -> new ArrayList<>()).addAll(v));
            hitKrAll.addAll(u.hitDistKr);
            hitOtherAll.addAll(u.hitDist);
            flickAll.addAll(u.flickDeg);
            for (int i = 0; i < 21; i++) resAll[i] += u.resprint[i];
            sprintAll += u.sprintHits;
            noResetAll += u.noReset;
            oppAll += u.jrOpp;
            jumpAll += u.jrJump;
            skillAll += u.jrSkill;
            trigAll += u.jrTrig;
            for (int i = 0; i < 4; i++) {
                drawAll[i] += u.jrDraw[i];
                trigByAll[i] += u.jrTrigBy[i];
            }
            for (int i = 0; i < 6; i++) offAll[i] += u.jrOffset[i];
            for (int i = 0; i < 6; i++) {
                kbSum[i] += u.kbSum[i];
                kbN[i] += u.kbN[i];
            }
            Double use = u.drawn.get("jumpReset.use");
            if (use != null && use == 0) unitsZero++;
            if (u.jrOpp >= 30) unitsJr30++;
            u.k.forEach((k, c) -> kAll.merge(k, c, Integer::sum));
            u.swCause.forEach((k, c) -> swCauseAll.merge(k, c, Integer::sum));
            hitsAll += u.hitsAll;
            critsAll += u.crits;
            swingsAll += u.swings;
            for (int i = 0; i < 5; i++) {
                swN[i] += u.swN[i];
                swY[i] += u.swY[i];
                decN[i] += u.decN[i];
                decY[i] += u.decY[i];
            }
        }
        int resN = Arrays.stream(resAll).sum();
        int kn = kAll.values().stream().mapToInt(Integer::intValue).sum();
        int kMode = kAll.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(-1);
        StringBuilder sw = new StringBuilder(), dec = new StringBuilder();
        for (int i = 0; i < 5; i++) {
            sw.append(String.format(Locale.ROOT, " %s=%d/%d", BINS[i], swY[i], swN[i]));
            dec.append(String.format(Locale.ROOT, " %s=%d/%d", BINS[i], decY[i], decN[i]));
        }
        StringBuilder kh = new StringBuilder();
        for (int k = 5; k <= 25; k++) kh.append(' ').append(k).append(':').append(kAll.getOrDefault(k, 0));
        lines.add(String.format(Locale.ROOT, "[human] TOTAL units=%d | sprintHits=%d resets=%d resprintMed=%d eq2=%d (%.3f of sprint hits) noReset=%d (%.3f) hist=%s",
                units, sprintAll, resN, median(resAll), resAll[2], sprintAll == 0 ? 0 : resAll[2] / (double) sprintAll, noResetAll,
                sprintAll == 0 ? 0 : noResetAll / (double) sprintAll, Arrays.toString(resAll)));
        lines.add(String.format(Locale.ROOT, "[human] TOTAL swordK n=%d mode=%d k11=%d (%.3f) q25/50/75=%d/%d/%d hist%s", kn, kMode, kAll.getOrDefault(11, 0),
                kn == 0 ? 0 : kAll.getOrDefault(11, 0) / (double) kn, quantile(kAll, 0.25), quantile(kAll, 0.5), quantile(kAll, 0.75), kh));
        lines.add(String.format(Locale.ROOT, "[human] TOTAL crit hits=%d crits=%d (%.3f) swings=%d (hit share %.3f) | switchCause %s", hitsAll, critsAll,
                hitsAll == 0 ? 0 : critsAll / (double) hitsAll, swingsAll, swingsAll == 0 ? 0 : hitsAll / (double) swingsAll, swCauseAll));
        lines.add(String.format(Locale.ROOT, "[human] TOTAL jumpOnHit opp=%d jump=%d (%.4f) bySkill=%d (%.4f) incidental=%d (%.4f) unitsUse0=%d/%d unitsWith30Hits=%d",
                oppAll, jumpAll, oppAll == 0 ? 0 : jumpAll / (double) oppAll, skillAll, oppAll == 0 ? 0 : skillAll / (double) oppAll,
                jumpAll - skillAll, oppAll == 0 ? 0 : (jumpAll - skillAll) / (double) oppAll, unitsZero, units, unitsJr30));
        lines.add(String.format(Locale.ROOT,
                "[human] TOTAL jumpReset triggers=%d (%.4f per on-ground hit) byDraw acc/early=%d/%d | draws none/acc/early/late=%d/%d/%d/%d"
                        + " | trigger vs hit off-1/0/1/2/3/none=%d/%d/%d/%d/%d/%d | kbAway5 sprintFacing skillJump=%s otherJump=%s noJump=%s"
                        + " | notSprintFacing skillJump=%s otherJump=%s noJump=%s",
                trigAll, oppAll == 0 ? 0 : trigAll / (double) oppAll, trigByAll[1], trigByAll[2], drawAll[0], drawAll[1], drawAll[2], drawAll[3],
                offAll[0], offAll[1], offAll[2], offAll[3], offAll[4], offAll[5], kb(kbSum[0], kbN[0]), kb(kbSum[1], kbN[1]), kb(kbSum[2], kbN[2]),
                kb(kbSum[3], kbN[3]), kb(kbSum[4], kbN[4]), kb(kbSum[5], kbN[5])));
        lines.add("[human] TOTAL switchPerHit(fit §4)" + sw + " | selectorDecisions" + dec);
        lines.add("[human] TOTAL 1b triggers " + trigAll1b);
        StringBuilder sm = new StringBuilder();
        samplesAll.forEach((k, v) -> sm.append(' ').append(k).append('=').append(med(v)));
        lines.add(String.format(Locale.ROOT, "[human] TOTAL 1b hitDist keepRange=%s other=%s | flickDeg=%s | samples%s", med(hitKrAll), med(hitOtherAll),
                med(flickAll), sm));
        lines.addAll(java.util.Arrays.asList(commandLine().split("\n")));
        heal(lines);
        gaitLines(lines);
        return lines;
    }

    /** [gait] / [idle] 每兵一行与 TOTAL（发版开发服指标，docs/NAVIGATION.md §5.1、SKILLS §4.7 Idle）；每兵 ≥ 200 tick 才进分位数 */
    private static void gaitLines(List<String> lines) {
        int[] g = new int[4];
        int jumps = 0, setups = 0, chaseHits = 0, chaseCrits = 0, idleTicks = 0, still = 0, look = 0;
        int[] counts = new int[6];
        List<Double> airShare = new ArrayList<>(), jumpRate = new ArrayList<>(), walkShare = new ArrayList<>(), standShare = new ArrayList<>();
        Map<String, Integer> idleClass = new TreeMap<>();
        for (Unit u : UNITS.values()) {
            int mv = Arrays.stream(u.gait).sum();
            double mins = u.idleTicks / 1200.0;
            lines.add(String.format(Locale.ROOT, "[gait] %s style=%s idle=%s | calm moving %d: sprintGround %d sprintAir %d walk %d walkAir %d | jumps/100 sprintGround %.1f"
                            + " | chase critSetups %d hits %d crits %d | idle %d still %d look %d | per idle min jump %.1f crouch %.1f hotbar %.1f eat %.1f swing %.1f punch %.1f",
                    u.name, u.gaitStyle, u.idleStyle, mv, u.gait[0], u.gait[1], u.gait[2], u.gait[3], u.gait[0] == 0 ? 0 : 100.0 * u.gaitJumps / u.gait[0],
                    u.critSetups, u.chaseHits, u.chaseCrits, u.idleTicks, u.idleStill, u.idleLook,
                    perMin(u.idleCounts[0], mins), perMin(u.idleCounts[1], mins), perMin(u.idleCounts[2], mins), perMin(u.idleCounts[3], mins),
                    perMin(u.idleCounts[4], mins), perMin(u.idleCounts[5], mins)));
            for (int k = 0; k < 4; k++) g[k] += u.gait[k];
            for (int k = 0; k < 6; k++) counts[k] += u.idleCounts[k];
            jumps += u.gaitJumps;
            setups += u.critSetups;
            chaseHits += u.chaseHits;
            chaseCrits += u.chaseCrits;
            idleTicks += u.idleTicks;
            still += u.idleStill;
            look += u.idleLook;
            if (mv >= 200) {
                airShare.add(u.gait[1] / (double) mv);
                walkShare.add((u.gait[2] + u.gait[3]) / (double) mv);
                if (u.gait[0] >= 100) jumpRate.add(100.0 * u.gaitJumps / u.gait[0]);
            }
            if (u.idleTicks >= 200) {
                double st = u.idleStill / (double) u.idleTicks;
                standShare.add(st);
                idleClass.merge(st >= 0.7 ? "stand" : "other", 1, Integer::sum);
            }
        }
        int mv = Arrays.stream(g).sum();
        double mins = idleTicks / 1200.0;
        lines.add(String.format(Locale.ROOT, "[gait] TOTAL calm moving %d: sprintGround %.3f sprintAir %.3f walk %.3f walkAir %.3f | jumps/100 sprintGround %.1f"
                        + " | per unit (>= 200 ticks) sprintAir q10/50/90 %s walk %s jumps/100 %s | chase critSetups %d first hits %d crits %d (%.3f)",
                mv, frac(g[0], mv), frac(g[1], mv), frac(g[2], mv), frac(g[3], mv), g[0] == 0 ? 0 : 100.0 * jumps / g[0], q3(airShare), q3(walkShare), q3(jumpRate),
                setups, chaseHits, chaseCrits, frac(chaseCrits, chaseHits)));
        lines.add(String.format(Locale.ROOT, "[idle] TOTAL idle ticks %d still %.3f lookWhileStill %.3f | per unit still q10/50/90 %s classes %s"
                        + " | per idle min jump %.1f crouch %.1f hotbar %.1f eat %.1f swing %.1f punch %.2f",
                idleTicks, frac(still, idleTicks), frac(look, still), q3(standShare), idleClass, perMin(counts[0], mins), perMin(counts[1], mins),
                perMin(counts[2], mins), perMin(counts[3], mins), perMin(counts[4], mins), perMin(counts[5], mins)));
    }

    private static double perMin(int n, double mins) {
        return mins <= 0 ? 0 : n / mins;
    }

    private static double frac(int a, int b) {
        return b == 0 ? 0 : a / (double) b;
    }

    private static String q3(List<Double> v) {
        if (v.isEmpty()) return "-";
        List<Double> s = new ArrayList<>(v);
        Collections.sort(s);
        return String.format(Locale.ROOT, "%.2f/%.2f/%.2f", s.get(s.size() / 10), s.get(s.size() / 2), s.get(Math.min(s.size() - 1, 9 * s.size() / 10)));
    }

    /** [human] TOTAL command 行（C7） */
    private static String commandLine() {
        int[] cmd = new int[UnitObserver.Cmd.values().length], rn = new int[TargetSelector.Reason.values().length], ry = new int[rn.length];
        List<Integer> mv = new ArrayList<>(), ar = new ArrayList<>();
        List<Double> ab = new ArrayList<>(), al = new ArrayList<>(), as = new ArrayList<>();
        for (Unit u : UNITS.values()) {
            ab.addAll(u.acqBody);
            al.addAll(u.acqLabel);
            as.addAll(u.acqSound);
            for (int i = 0; i < cmd.length; i++) cmd[i] += u.cmd[i];
            for (int i = 0; i < rn.length; i++) {
                rn[i] += u.reasonN[i];
                ry[i] += u.reasonY[i];
            }
            mv.addAll(u.regroupMove);
            ar.addAll(u.regroupArrive);
        }
        StringBuilder rs = new StringBuilder();
        for (TargetSelector.Reason r : TargetSelector.Reason.values()) rs.append(' ').append(r).append('=').append(ry[r.ordinal()]).append('/').append(rn[r.ordinal()]);
        Collections.sort(mv);
        Collections.sort(ar);
        return String.format(Locale.ROOT, "[human] TOTAL acquireDist body %s | label %s | sound/other %s", acq(ab), acq(al), acq(as)) + "\n"
                + String.format(Locale.ROOT, "[human] TOTAL command shouts=%d heard=%d seen=%d calloutAdopt=%d leaderAcquire=%d sounds=%d soundAcquire=%d | decisionsByReason%s | regroups moved=%d moveAfterMed=%d max=%d arrived=%d arriveAfterMed=%d max=%d",
                cmd[UnitObserver.Cmd.SHOUT.ordinal()], cmd[UnitObserver.Cmd.HEARD.ordinal()], cmd[UnitObserver.Cmd.SEEN.ordinal()], cmd[UnitObserver.Cmd.CALLOUT_ADOPT.ordinal()], cmd[UnitObserver.Cmd.LEADER_ACQUIRE.ordinal()],
                cmd[UnitObserver.Cmd.SOUND.ordinal()], cmd[UnitObserver.Cmd.SOUND_ACQUIRE.ordinal()], rs,
                mv.size(), mv.isEmpty() ? -1 : mv.get(mv.size() / 2), mv.isEmpty() ? -1 : mv.get(mv.size() - 1),
                ar.size(), ar.isEmpty() ? -1 : ar.get(ar.size() / 2), ar.isEmpty() ? -1 : ar.get(ar.size() - 1));
    }

    /** 获取距离：次数、中位、p90、32 格外的占比 */
    private static String acq(List<Double> d) {
        if (d.isEmpty()) return "n=0";
        List<Double> s = new ArrayList<>(d);
        Collections.sort(s);
        long far = s.stream().filter(x -> x > 32).count();
        return String.format(Locale.ROOT, "n=%d med=%.1f p90=%.1f >32=%.2f", s.size(), s.get(s.size() / 2), s.get(s.size() * 9 / 10), far / (double) s.size());
    }

    /** [heal] 行：每兵一行 + 总体 */
    private static void heal(List<String> lines) {
        int[] starts = new int[2], hp = new int[21], out = new int[4];
        int dropBad = 0, in = 0, outN = 0, inBad = 0, outBad = 0;
        Map<String, int[]> byMove = new TreeMap<>();
        for (Unit u : UNITS.values()) {
            String move = label(u, "heal.moveWhileEating");
            lines.add(String.format(Locale.ROOT,
                    "[heal] %s %s | draw enter=%s exit=%s move=%s facing=%s | starts heal=%d feed=%d hpMed=%d | fin/drop/broken/stuck=%d/%d/%d/%d dropBad=%d drops=%s"
                            + " | hold=%d moving=%d | healEp in=%d(bad %d) out=%d(bad %d)",
                    u.name, u.rank, drawn(u, "healAt.enter", "%.1f"), drawn(u, "healAt.exit", "%.1f"), move, label(u, "heal.facing"),
                    u.eatStarts[0], u.eatStarts[1], median(u.eatHp), u.eatOut[0], u.eatOut[1], u.eatOut[2], u.eatOut[3], u.dropBad, u.drops,
                    u.holdTicks, u.holdMoving, u.healIn, u.healInBad, u.healOut, u.healOutBad));
            for (int i = 0; i < 2; i++) starts[i] += u.eatStarts[i];
            for (int i = 0; i < 21; i++) hp[i] += u.eatHp[i];
            for (int i = 0; i < 4; i++) out[i] += u.eatOut[i];
            dropBad += u.dropBad;
            in += u.healIn;
            outN += u.healOut;
            inBad += u.healInBad;
            outBad += u.healOutBad;
            int[] m = byMove.computeIfAbsent(move, k -> new int[3]);
            m[0]++;
            m[1] += u.holdTicks;
            m[2] += u.holdMoving;
        }
        StringBuilder mv = new StringBuilder();
        byMove.forEach((k, m) -> mv.append(String.format(Locale.ROOT, " %s: units=%d hold=%d moving=%d (%.3f)", k, m[0], m[1], m[2],
                m[1] == 0 ? 0 : m[2] / (double) m[1])));
        lines.add(String.format(Locale.ROOT, "[heal] TOTAL starts heal=%d feed=%d | heal start health med=%d hist=%s | fin/drop/broken/stuck=%d/%d/%d/%d dropBad=%d"
                        + " | healEpisodes in=%d bad=%d out=%d bad=%d | eatMove%s",
                starts[0], starts[1], median(hp), Arrays.toString(hp), out[0], out[1], out[2], out[3], dropBad, in, inBad, outN, outBad, mv));
    }

    /** 场景测试读：疾跑击退命中后到服务端再疾跑的 tick 数直方图；不在统计里为 null */
    public static int[] resprintHistogram(java.util.UUID id) {
        Unit u = UNITS.get(id);
        return u == null ? null : u.resprint.clone();
    }

    public static int resprintMedian(int[] hist) {
        return median(hist);
    }
}
