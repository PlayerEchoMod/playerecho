package io.github.noncontextual.playerecho.brain.skill.idle;

import io.github.noncontextual.playerecho.brain.core.ItemValue;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.data.PickupRequests;
import io.github.noncontextual.playerecho.brain.skill.sustain.SplashAim;
import io.github.noncontextual.playerecho.brain.control.DropAtom;
import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Ceremony;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.InvOp;
import io.github.noncontextual.playerecho.brain.core.InvTxn;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.SplashClusters;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;

import java.util.Set;

/**
 * 仪态 / 即时指令的姿态车道（docs/design/stance_v3.md §4、§5）：有即时指令（喷隐身）时先做它，做完报 {@link #forcedDone}；
 * 其余时候按编队的设置摆手、按左 / 右键、跳跃键、蹲键、朝向。设了一直生效，打起来也照设定（作者 11-07）；只有隐身投送那一层开打时让回兵自己拔武器
 * （Snapshot.postureMain / postureOff）。都没设时什么都不交。
 * <ol>
 * <li>背包活一次只做一笔（同 Loadout 节奏）：副手 → 主手 → 盔甲一件。主 / 副手拿仪态选的类别（取物原子 Fetch；快捷栏里的直接选格），背包里没有这一类 → 那只手空；
 * 主副手要同一件、只有一件时主手优先（副手先收进背包，主手再拿）。盔甲开始前 / 件与件之间等一点随机时间（每兵习惯 × 抖动）。</li>
 * <li>背包活都做完才按键：左键点按 = 挥空一下（闲着时准星抬向天空，输入层执行时再查准星，有实体 / 方块就不点）；左键长按 = 按下那一下同点按；
 * 右键点按 = 按一下（主手拿着药水先低头看脚下再扔）；右键长按 = 一直按住（原版：主手能用先用主手，否则副手 = 举盾）。</li>
 * <li>跳跃键长按 = 一直按住空格；蹲键点按 = 一直点按（原蹲起，全军按服务器 tick 同拍）、长按 = 一直按住；朝向 = 朝向 + 高低角，交视角目标，转向交给输入层的视角平滑。</li>
 * </ol>
 * 挂在姿态车道（POSTURE）；换格的申请带 Intent.posture（主手钉住对它不起作用）
 */
public final class CeremonyPosture implements Skill {
    /** 蹲键点按：周期与每周期按住潜行的 tick（沿用原蹲起，全军按服务器 tick 同拍） */
    static final int CROUCH_PERIOD = 20, CROUCH_HOLD = 4;
    /** 背包活没做成后多久再试；一次点按没生效最多重试几次 */
    static final int RETRY = 20, ONCE_TRIES = 40;
    /** 抬头挥空压过闲置环顾（Idle 同在 COMMAND 档，subPriority 0） */
    static final int LOOK_SUB = 2;
    /** 视角：独占，压过看路 / 环顾 / 挥空抬头（同在 COMMAND 档） */
    static final int SIGHT_SUB = 3;
    /** 低头扔药压过赶路看路与视角（一两 tick；扔完视角转回来） */
    static final int THROW_SUB = 4;
    /** 跳跃键 / 蹲键长按压过赶路；明确禁止使用 REFLEX 档，同一按键的技能申请也让路 */
    static final int KEY_SUB = 5;
    /** 低头够不够（同 SplashInvisibility：俯仰 ≥ 80° 才扔） */
    static final float THROW_PITCH = 80f;
    /** throwAtFeet 开始因为落不到脚下而等的 tick（N35）；没在等为 Long.MIN_VALUE */
    private long edgeSince = Long.MIN_VALUE;
    /** 盔甲的等待（ceremony_v2 11-07 第 4 条）：习惯缺省（tick）、抖动区间 [JITTER_LO, JITTER_LO + 1)、自己那条流的盐 */
    static final double ARMOR_START = 8, ARMOR_GAP = 4, JITTER_LO = 0.5;
    public static final long ARMOR_SALT = 0xA4D07L;
    /** 强制动作最多做多久（tick，AI 助手代定）：到点还没做完也报做完 */
    static final int FORCED_MAX = 600;
    /** 强制动作的背包活 / 扔药压过背包整理、取物这些同在 COMMAND 档的申请（兵不在仪式里，别的挂载照跑） */
    static final int FORCED_SUB = 6;

    private Ceremony last;
    /** 在做的背包活（InvTxn 或 DropAtom）；结束前每 tick 重交 */
    private Object work;
    /** 背包活没做成（backoff_audit_1207 §6.9 a31）：INV WORK_KEY，前提 = {@link #workPremise}，RETRY 作半衰期；没注入时用自带的一份（单测） */
    private io.github.noncontextual.playerecho.brain.core.AtomFailMemory fails = new io.github.noncontextual.playerecho.brain.core.AtomFailMemory();
    static final long WORK_KEY = io.github.noncontextual.playerecho.brain.core.AtomFailMemory.key("posture");
    private boolean leftDone, rightDone;
    private int leftTries, rightTries;
    /** 上一 tick 交了一次性的左 / 右键（下一 tick 看回报认没认） */
    private boolean leftSent, rightSent;
    /** 统计（单测 / GameTest 照报）：盔甲挪动件数、丢出组数、挥空的申请次数、蹲下的按下沿 */
    int armorMoves, drops, swings, crouches;
    private boolean wasCrouching;
    /** 诊断：最近一次没能做的原因（脱甲腾不出位置等） */
    String blocked;
    /** 盔甲活最早什么时候开始下一件（开始前 / 件与件之间的随机等待） */
    private long armorAt = Long.MIN_VALUE / 2;
    private Rng armorRng;
    private io.github.noncontextual.playerecho.brain.data.HabitView habit;
    /** 统计（GameTest 照报）：本次盔甲活开始等待的 tick 与第一件开始的 tick */
    long armorWaitFrom = -1, armorFirstAt = -1;
    /** 盔甲还有活没做完（宿主不降频用） */
    private boolean armorLeft;
    /** 强制动作：在做的单号、开始的 tick、做完的单号 */
    private long forcedId = -1, forcedFrom, forcedDoneId = -1;
    /** 这一 tick 背包活 / 按键申请的 subPriority（强制动作时 FORCED_SUB） */
    private int sub;

    @Override
    public String id() {
        return "ceremony";
    }

    @Override
    public Set<Purpose> purposes() {
        return Set.of();
    }

    @Override
    public boolean ready(SkillContext c) {
        return true;
    }

    @Override
    public double suitability(SkillContext c) {
        return 1;
    }

    @Override
    public Range effectiveRange(SkillContext c) {
        return new Range(0, 0);
    }

    @Override
    public boolean countsForNear() {
        return false;
    }

    @Override
    public SkillRun start(SkillContext c) {
        throw new UnsupportedOperationException("mounted");
    }

    @Override
    public Interruptibility interruptibility(SkillRun r) {
        return Interruptibility.ANY;
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        Snapshot.CeremonyView v = s.ceremony;
        habit = c.habit;
        if (c.fails != null) fails = c.fails;
        sub = FORCED_SUB;
        if (v.forced != null && v.forcedId != forcedDoneId) {
            forced(r, c, out, v.forced, v.forcedId, v.forcedRole);
            return Status.RUNNING;
        }
        forcedId = -1;
        if (v.wearArmour && !lastWear) {
            // 穿甲（装备设回穿、隐身投送显装后）：同脱甲，先等每兵的随机时间再一件一件穿
            armorAt = s.tick + armorWait(ARMOR_START, "ceremony.armorStart");
            armorWaitFrom = s.tick;
            armorFirstAt = -1;
            wearFinished = false;
        }
        lastWear = v.wearArmour;
        if (!v.wearArmour) wearFinished = false;
        if (v.armorOff && !lastArmorOff) {
            // 设成盔甲脱（含这名兵第一次看到）：先等一小段再动第一件（作者 11-07「都加一点随机时间」）
            armorAt = s.tick + armorWait(ARMOR_START, "ceremony.armorStart");
            armorWaitFrom = s.tick;
            armorFirstAt = -1;
            if ("armorNoRoom".equals(blocked)) blocked = null;
        }
        lastArmorOff = v.armorOff;
        Ceremony k = v.settings;
        Ceremony.Hold wantMain = s.postureMain(), wantOff = s.postureOff();
        boolean hands = wantMain != Ceremony.Hold.DEFAULT || wantOff != Ceremony.Hold.DEFAULT;
        if (k.isDefault() && !hands && !v.armorOff && !v.wearArmour) {
            last = null;
            work = null;
            wasCrouching = false;
            armorLeft = false;
            return Status.RUNNING;
        }
        if (k != last) {
            last = k;
            leftDone = rightDone = leftSent = rightSent = false;
            leftTries = rightTries = 0;
            blocked = null;
        }
        crouch(r, s, out, k);
        sight(r, s, out, k);
        if (k.jump() == Ceremony.Jump.HOLD) out.submit(Intent.of(r).subPriority(KEY_SUB).put(Channel.JUMP, true));
        if (k.jump() == Ceremony.Jump.OFF) out.submit(Intent.of(r).band(Band.REFLEX).subPriority(KEY_SUB).put(Channel.JUMP, false));
        if (work != null && pending(r, s, out)) return Status.RUNNING;
        // 背包界面还开着（事务刚关、别人开的）：不点格、不做动作
        if (s.descend.screenOpen) return Status.RUNNING;
        boolean busy = inventory(r, c, out, wantMain, wantOff, v.armorOff ? Boolean.TRUE : v.wearArmour ? Boolean.FALSE : null);
        if (v.wearArmour && !busy && !armorLeft && work == null) wearFinished = true;
        if (!busy) keys(r, s, out, k, wantMain, wantOff);
        return Status.RUNNING;
    }

    /** 上一 tick 在不在穿甲；穿甲这一段做完了（背包里没有能穿进空格的了，宿主据此清掉） */
    private boolean lastWear, wearFinished;

    /** 穿甲那一段做完了（装备设回穿、隐身投送显装后，宿主 BotUnit 据此不再让补位让路） */
    public boolean wearDone() {
        return wearFinished;
    }

    /** 上一 tick 的装备是不是盔甲脱（变成脱时重等开始前那一段） */
    private boolean lastArmorOff;

    /**
     * 即时指令（stance_v3 §5）：一单做一次——喷隐身（一键预设也是这一单，脱甲 / 空手由编队装备做）= 主手拿隐身喷溅药、按一下右键：团里扔的那名（FEET）往脚下扔，
     * 单独的兵按习惯 splash.aim（up = 抬头到正上方扔、落回自己头上；feet = 低头往脚下扔），团里不扔的（SKIP）当场做完。没药就当场做完；超过 FORCED_MAX 也算做完。
     * 兵照常跟随 / 打，这里的申请在 COMMAND 档 FORCED_SUB
     */
    private void forced(SkillRun r, SkillContext c, IntentSink out, Ceremony.Forced kind, long id, SplashClusters.Role role) {
        Snapshot s = c.snap;
        Snapshot.CeremonyView v = s.ceremony;
        if (role == SplashClusters.Role.SKIP) {
            forcedId = id;
            forcedDoneId = id;
            return;
        }
        boolean up = role == SplashClusters.Role.SOLO && aimUp(c.habit);
        if (id != forcedId) {
            forcedId = id;
            forcedFrom = s.tick;
            rightDone = rightSent = false;
            rightTries = 0;
            blocked = null;
        }
        if (work != null && pending(r, s, out)) return;
        if (s.descend.screenOpen) return;
        Ceremony.Hold main = kind.splash() && !rightDone ? Ceremony.Hold.INVISIBILITY : Ceremony.Hold.DEFAULT;
        // 扔完了 / 本来就没有：手不再管（背包整理把武器拿回来）
        if (main == Ceremony.Hold.INVISIBILITY && effectiveMain(main, v) == Ceremony.Hold.EMPTY) main = Ceremony.Hold.DEFAULT;
        boolean splashLeft = main == Ceremony.Hold.INVISIBILITY;
        boolean busy = inventory(r, c, out, main, Ceremony.Hold.DEFAULT, null);
        if (!busy && splashLeft) {
            if (rightSent && s.report.use == Snapshot.Outcome.EXECUTED) rightDone = true;
            rightSent = false;
            if (!rightDone && rightTries < ONCE_TRIES) {
                if (up) throwUp(r, s, out);
                else throwAtFeet(r, s, out);
            }
            else rightDone = true;
        }
        boolean done = !busy && (!splashLeft || rightDone) || s.tick - forcedFrom >= FORCED_MAX;
        if (done) forcedDoneId = id;
    }

    /** 习惯 splash.aim（stance_v3 §5，代定 50 / 50）：up = 往正上方扔；没有这项习惯按 feet */
    static boolean aimUp(io.github.noncontextual.playerecho.brain.data.HabitView h) {
        return h != null && "up".equals(h.str("splash.aim", "feet"));
    }

    /** 往正上方扔（落回自己头上）：抬头到 −80° 以上才扔，不等靠边（落点就是自己） */
    private void throwUp(SkillRun r, Snapshot s, IntentSink out) {
        if (!SplashAim.inReach(s, true)) return;
        Intent it = Intent.of(r).subPriority(Math.max(THROW_SUB, sub)).put(Channel.LOOK, Aim.steady(s.self.eye.add(new Vec3(0, 8, 0))));
        if (s.self.pitch <= -THROW_PITCH && !s.self.usingItem) {
            it.put(Channel.MOUSE_R, Button.CLICK);
            rightSent = true;
            rightTries++;
        }
        out.submit(it);
    }

    /**
     * 喷溅药扔在自己脚下（同 SplashInvisibility：低头到 80° 以上才扔）；落不到脚下（靠边、中心越出格边，N35「刚出来的时候」）先不扔，
     * 最多等 SplashAim.EDGE_WAIT tick（仪式车道不管腿，靠边潜行 / 站位会把人收回来）
     */
    private void throwAtFeet(SkillRun r, Snapshot s, IntentSink out) {
        if ("minecraft:splash_potion".equals(s.inv.hotbarItems[s.inv.selected]) && !SplashAim.inReach(s, false)) return;
        Intent it = Intent.of(r).subPriority(Math.max(THROW_SUB, sub)).put(Channel.LOOK, SplashAim.feetLook(s));
        var step = SplashAim.step(s);
        if (step == null) edgeSince = Long.MIN_VALUE;
        else if (edgeSince == Long.MIN_VALUE) edgeSince = s.tick;
        boolean edge = SplashAim.waiting(step, s.tick, edgeSince);
        if (s.self.pitch >= THROW_PITCH && !s.self.usingItem && !edge) {
            it.put(Channel.MOUSE_R, Button.CLICK);
            rightSent = true;
            rightTries++;
        }
        out.submit(it);
    }

    /** 在做的背包活：没结束 → 重交、返回 true；结束（没做成的退避 RETRY）→ 清掉、返回 false */
    private boolean pending(SkillRun r, Snapshot s, IntentSink out) {
        if (work instanceof InvTxn t) {
            if (!t.finished()) {
                inv(r, out, t);
                return true;
            }
            if (t.result().done() && t == armorTxn) {
                armorMoves++;
                armorAt = s.tick + armorWait(ARMOR_GAP, "ceremony.armorGap");
            } else if (!t.result().done()) workFailed(s);
        } else if (work instanceof DropAtom d) {
            Object key = d.tick(s);
            if (d.result() == null) {
                if (d.aim() != null) out.submit(Intent.of(r).subPriority(sub).put(Channel.LOOK, d.aim()));
                if (key != null) inv(r, out, key);
                return true;
            }
            if (d.result().done()) drops++;
            else workFailed(s);
        }
        work = null;
        armorTxn = null;
        return false;
    }

    private void workFailed(Snapshot s) {
        fails.record(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.INV, WORK_KEY, workPremise(s), (int) s.tick, RETRY);
    }

    /** 背包活的前提：选中格、空的背包格 / 快捷栏格、主副手要的那件在哪（这些变了，同一笔活就是新的一次） */
    static long workPremise(Snapshot s) {
        Snapshot.CeremonyView v = s.ceremony;
        return io.github.noncontextual.playerecho.brain.core.AtomFailMemory.sig(s.inv.selected, v.emptyPack, v.emptyHotbar, v.offFrom, v.mainHotbar, v.mainPack);
    }

    /** 这一笔是脱 / 穿盔甲（计数用） */
    private InvTxn armorTxn;

    /**
     * 开始下一笔背包活（副手 → 主手 → 盔甲一件）或选格；交了（或在等盔甲的随机时间）返回 true。能开始的前提：退避过了、光标空、没在换副手的选格锁里、宿主的取物没在做
     */
    private boolean inventory(SkillRun r, SkillContext c, IntentSink out, Ceremony.Hold wantMain, Ceremony.Hold wantOff, Boolean armorOff) {
        Snapshot s = c.snap;
        Snapshot.CeremonyView v = s.ceremony;
        boolean free = fails.worth(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.INV, WORK_KEY, workPremise(s), (int) s.tick,
                io.github.noncontextual.playerecho.brain.core.AtomFailMemory.RETRY_COST) && s.inv.cursorEmpty && s.inv.slotLock == 0 && !s.mace.inventoryBusy;
        // 副手（仪态的副手；主手要的那件只在副手里时副手先让出来，主手优先）
        Ceremony.Hold off = effectiveOff(wantOff, wantMain, v);
        if (off == Ceremony.Hold.EMPTY && !v.offEmpty) {
            int to = v.emptyPack >= 0 ? v.emptyPack : freeHotbar(s, v);
            if (to >= 0) {
                if (free) start(r, out, Fetch.of(screen(to), Fetch.OFFHAND, Fetch.ticks(c.habit), "posture:off", null).txn(), false);
                return true;
            }
            blocked = "offhandNoRoom";
        } else if (off.item() && !v.offMatch && v.offFrom >= 0) {
            if (free) start(r, out, Fetch.of(screen(v.offFrom), Fetch.OFFHAND, Fetch.ticks(c.habit), "posture:off", null).txn(), false);
            return true;
        }
        // 主手（仪态的主手 / 喷隐身的药）
        Ceremony.Hold main = effectiveMain(wantMain, v);
        if (main == Ceremony.Hold.EMPTY && !v.mainEmpty) {
            if (v.emptyHotbar >= 0) {
                inv(r, out, new HotbarSlot(v.emptyHotbar));
                return true;
            }
            if (v.emptyPack >= 0) {
                if (free) start(r, out, Fetch.of(v.emptyPack, s.inv.selected, Fetch.ticks(c.habit), "posture:main", null).txn(), false);
                return true;
            }
            blocked = "mainNoRoom";
        } else if (main.item() && !v.mainMatch) {
            if (v.mainHotbar >= 0) {
                inv(r, out, new HotbarSlot(v.mainHotbar));
                return true;
            }
            if (v.mainPack >= 0) {
                Fetch f = Fetch.toHotbar(s, v.mainPack, "posture:main", c.habit, null);
                if (f != null) {
                    if (free) start(r, out, f.txn(), false);
                    return true;
                }
            }
        }
        // 盔甲一件（盔甲脱 / 穿甲那一段）：还在等（开始前 / 件间）就占着
        armorLeft = armorOff != null && armorWork(armorOff, v) && !"armorNoRoom".equals(blocked);
        if (armorOff == null) return false;
        if (armorLeft && s.tick < armorAt) return true;
        if (armorOff) {
            for (int a = 0; a < 4; a++) {
                if (!v.armorWorn[a]) continue;
                int to = v.emptyPack >= 0 ? v.emptyPack : freeHotbar(s, v);
                if (to >= 0) {
                    if (free) start(r, out, InvTxn.player(InvOp.pickup(5 + a), InvOp.pickup(screen(to))), true);
                    if (free && armorFirstAt < 0) armorFirstAt = s.tick;
                    return true;
                }
                // 背包满：优先丢不缺的最便宜一组，全在 want 内时按价值表兜底丢最便宜的非关键消耗品（如方块/多余食物），确保脱甲不卡死
                var pickup = PickupRequests.get();
                int slot = pickup.dropFor(s, "ARMOR");
                if (slot < 0 || slot == s.inv.selected) slot = cheapestExpendable(s, pickup);
                if (slot < 0 || slot == s.inv.selected) {
                    blocked = "armorNoRoom";
                    armorLeft = false;
                    return false;
                }
                if (free) {
                    DropAtom d = new DropAtom(slot, s.inv.mainKinds[slot], pickup.dropPatience(), null);
                    work = d;
                    Object key = d.tick(s);
                    if (d.aim() != null) out.submit(Intent.of(r).subPriority(sub).put(Channel.LOOK, d.aim()));
                    if (key != null) inv(r, out, key);
                }
                return true;
            }
        } else {
            // 穿甲：把背包里能穿进空着那一格的穿上
            for (int a = 0; a < 4; a++) {
                if (v.armorWorn[a] || v.armorFrom[a] < 0) continue;
                int from = screen(v.armorFrom[a]);
                if (free) start(r, out, io.github.noncontextual.playerecho.brain.control.ArmorPick.wear(from, a), true);
                if (free && armorFirstAt < 0) armorFirstAt = s.tick;
                return true;
            }
        }
        return false;
    }

    /** 盔甲还有活：脱时身上还有一件，穿时空着的格背包里有能穿的 */
    private static boolean armorWork(boolean off, Snapshot.CeremonyView v) {
        for (int a = 0; a < 4; a++)
            if (off ? v.armorWorn[a] : !v.armorWorn[a] && v.armorFrom[a] >= 0) return true;
        return false;
    }

    /**
     * 一次等待（tick）= 本兵的习惯值（key，没有用 base）× [JITTER_LO, JITTER_LO + 1) 的均匀抖动；抖动走自己的流（种子 = 习惯 ceremony.seed ^ ARMOR_SALT，
     * 不动士兵流 / 闲置流），同一兵同一串设置变化可复现
     */
    long armorWait(double base, String key) {
        if (armorRng == null) armorRng = Rng.seeded((long) (habit == null ? 0 : habit.num("ceremony.seed", 0)) ^ ARMOR_SALT);
        return jitter(habit == null ? base : habit.num(key, base), armorRng);
    }

    /** 习惯值 h 乘 [JITTER_LO, JITTER_LO + 1) 的一次抖动，取整 tick（GameTest 用同一式子按种子预言等待） */
    public static long jitter(double h, Rng rng) {
        return Math.max(0, Math.round(h * (JITTER_LO + rng.nextDouble())));
    }

    /** 主手实际要的（Snapshot.CeremonyView.effectiveMain，口径只写在那里） */
    static Ceremony.Hold effectiveMain(Ceremony.Hold h, Snapshot.CeremonyView v) {
        return v.effectiveMain(h);
    }

    /** 副手实际要的（Snapshot.CeremonyView.effectiveOff） */
    static Ceremony.Hold effectiveOff(Ceremony.Hold h, Ceremony.Hold main, Snapshot.CeremonyView v) {
        return v.effectiveOff(h, main);
    }

    /** 不是选中格的空快捷栏格（脱下的盔甲、副手的东西不放进手里） */
    private static int freeHotbar(Snapshot s, Snapshot.CeremonyView v) {
        if (v.emptyHotbar >= 0 && v.emptyHotbar != s.inv.selected) return v.emptyHotbar;
        for (int i = 0; i < 9; i++) if (i != s.inv.selected && s.inv.mainKinds[i] == null && s.inv.mainCounts[i] == 0) return i;
        return -1;
    }

    private void start(SkillRun r, IntentSink out, InvTxn t, boolean armor) {
        work = t;
        armorTxn = armor ? t : null;
        inv(r, out, t);
    }

    /** 仪态选了物品、身上却一件都没有（喷溅药扔掉了、背包里本来就没有）：不按，免得拿着别的东西按 */
    private static boolean itemGone(Ceremony.Hold main, Ceremony.Hold off, Snapshot.CeremonyView v) {
        boolean m = main.item(), o = off.item();
        if (!m && !o) return false;
        return (!m || effectiveMain(main, v) == Ceremony.Hold.EMPTY) && (!o || effectiveOff(off, main, v) == Ceremony.Hold.EMPTY);
    }

    /** 手 / 背包都归位了：按左 / 右键 */
    private void keys(SkillRun r, Snapshot s, IntentSink out, Ceremony k, Ceremony.Hold main, Ceremony.Hold off) {
        // 上一 tick 交过的一次性按键：回报认了就算做过
        if (leftSent && (s.report.swung || s.report.attack == Snapshot.Outcome.EXECUTED)) leftDone = true;
        if (rightSent && (s.report.use == Snapshot.Outcome.EXECUTED || s.report.swung)) rightDone = true;
        leftSent = rightSent = false;
        if (k.key() == null || itemGone(main, off, s.ceremony)) return;
        // 左键点按 / 长按：按下那一下挥空（长按之后按住在原版只对方块起作用 = 挖，仪式不开挖）
        if (k.left() != Ceremony.Press.NONE && !leftDone && leftTries < ONCE_TRIES) {
            // 闲着、没设视角时把准星抬向天空；赶路时视角归赶路，只靠输入层的准星复查
            if (s.need == Need.IDLE && !k.sight()) out.submit(Intent.of(r).subPriority(LOOK_SUB).put(Channel.LOOK, Aim.steady(s.self.eye.add(new Vec3(0, 8, 0)))));
            Intent hit = Intent.of(r).put(Channel.MOUSE_L, Button.CLICK);
            hit.airSwing = true;
            out.submit(hit);
            swings++;
            leftSent = true;
            leftTries++;
        }
        if (k.right() == Ceremony.Press.HOLD) {
            out.submit(Intent.of(r).put(Channel.MOUSE_R, Button.HOLD));
        } else if (k.right() == Ceremony.Press.TAP && !rightDone && rightTries < ONCE_TRIES) {
            if (main == Ceremony.Hold.INVISIBILITY || main == Ceremony.Hold.POTION) {
                throwAtFeet(r, s, out);
            } else if (!s.self.usingItem) {
                out.submit(Intent.of(r).put(Channel.MOUSE_R, Button.CLICK));
                rightSent = true;
                rightTries++;
            }
        }
    }

    /**
     * 视角（作者 11-07「左键切换垂直视角，右键进入箱子编辑朝x,z,-x-z，朝首领，背对首领，朝指针方块，朝某玩家」）：有设置时每 tick 交一个视角目标，
     * 转向交给输入层的视角平滑（AimModel）。只设高低角 → 水平保持当时的；只设朝向 → 平视，朝首领 / 朝某玩家 / 朝指针方块看那一点；对象不在同一维度时朝向按不管
     */
    private void sight(SkillRun r, Snapshot s, IntentSink out, Ceremony k) {
        if (!k.sight()) return;
        double[] yp = sightAngles(k, s.self, s.ceremony);
        Idle.lookAt(r, out, s.self, yp[0], yp[1], SIGHT_SUB);
    }

    /** 视角目标（原版 yaw / pitch，pitch 正 = 低头） */
    static double[] sightAngles(Ceremony k, Snapshot.SelfView self, Snapshot.CeremonyView v) {
        double yaw = self.yaw, pitch = 0;
        Vec3 at = switch (k.facing()) {
            case LEADER, AWAY -> v.leaderHere ? v.leaderEye : null;
            case SAME -> null;
            case PLAYER -> v.playerHere ? v.playerEye : null;
            case BLOCK -> k.faceBlock() == null ? null : k.faceBlock().centre();
            default -> null;
        };
        if (!Double.isNaN(k.facing().fixedYaw())) yaw = k.facing().fixedYaw();
        else if (k.facing() == Ceremony.Facing.SAME) {
            if (v.leaderHere) yaw = v.leaderYaw;
        } else if (at != null) {
            Vec3 to = at.sub(self.eye);
            yaw = Ballistics.yawTo(to.x(), to.z());
            if (k.facing() == Ceremony.Facing.AWAY) yaw += 180;
            else pitch = Ballistics.pitchTo(to.x(), to.y(), to.z());
        }
        if (k.pitch() != Ceremony.NO_PITCH) pitch = -k.pitch();
        return new double[]{yaw, Math.clamp(pitch, -90, 90)};
    }

    /** 蹲键：点按 = 一直点按（全军同拍，服务器 tick，最低档，赶路的潜行 / 别的技能要潜行键时让给它们）；长按 = 一直按住（压过赶路那一份） */
    private void crouch(SkillRun r, Snapshot s, IntentSink out, Ceremony k) {
        if (k.crouch() == Ceremony.Crouch.OFF) {
            wasCrouching = false;
            out.submit(Intent.of(r).band(Band.REFLEX).subPriority(KEY_SUB).put(Channel.SNEAK, false));
            return;
        }
        if (k.crouch() == Ceremony.Crouch.HOLD) {
            if (!wasCrouching) crouches++;
            wasCrouching = true;
            out.submit(Intent.of(r).subPriority(KEY_SUB).put(Channel.SNEAK, true));
            return;
        }
        if (k.crouch() != Ceremony.Crouch.TAP) {
            wasCrouching = false;
            return;
        }
        boolean down = Math.floorMod(s.tick, CROUCH_PERIOD) < CROUCH_HOLD;
        if (down && !wasCrouching) crouches++;
        wasCrouching = down;
        out.submit(Intent.of(r).band(Band.BASELINE).put(Channel.SNEAK, down));
    }

    private void inv(SkillRun r, IntentSink out, Object op) {
        Intent it = Intent.of(r).subPriority(sub).put(Channel.HOTBAR, op).put(Channel.MOUSE_L, Button.RELEASE).put(Channel.MOUSE_R, Button.RELEASE);
        it.posture = true;
        out.submit(it);
    }

    /** PlayerScreenHandler 格号：背包主区 9–35 同号，快捷栏 0–8 = 36–44 */
    static int screen(int slot) {
        return slot < 9 ? 36 + slot : slot;
    }

    /** 统计（GameTest 照报）：盔甲挪动件数、丢出组数、挥空申请、蹲下次数 */
    public int[] counts() {
        return new int[]{armorMoves, drops, swings, crouches};
    }

    /** 统计（GameTest 照报）：本次盔甲活从设置生效到第一件开始等了几 tick；还没开始为 −1 */
    public long armorStartDelay() {
        return armorFirstAt < 0 || armorWaitFrom < 0 ? -1 : armorFirstAt - armorWaitFrom;
    }

    /** 这一单强制动作做完了（宿主据此删掉这一单，LeaderArmy.forcedDone） */
    public boolean forcedDone(long id) {
        return id == forcedDoneId;
    }

    /**
     * 宿主这时不按 LOD 降频（SoldierHost 士兵宿主 everyTick，远档、轻档都不降）：在做背包活、等一次性按键的回报、等盔甲的随机时间；
     * 设置里有逐 tick 的按键（还没按成的左 / 右键点按、蹲键点按同拍、跳跃键长按——LOD 回填不重放跳跃），或明确禁止蹲跳。右键长按、蹲键长按靠回填的按住，不算
     */
    public boolean everyTick() {
        if (work != null || leftSent || rightSent || armorLeft || forcedId >= 0) return true;
        Ceremony k = last;
        if (k == null) return false;
        boolean left = k.left() != Ceremony.Press.NONE && !leftDone && leftTries < ONCE_TRIES;
        boolean rightOnce = k.right() == Ceremony.Press.TAP && !rightDone && rightTries < ONCE_TRIES;
        return k.crouch() == Ceremony.Crouch.TAP || k.crouch() == Ceremony.Crouch.OFF || k.jump() == Ceremony.Jump.HOLD || k.jump() == Ceremony.Jump.OFF || left || rightOnce;
    }

    /** 诊断：最近一次没能做的原因（null = 没有） */
    public String blocked() {
        return blocked;
    }

    /** 脱甲腾格兜底：按边际损失（ItemValue.slotLoss，SA1210 §9）挑最低、低于一件盔甲增益且非手上/非关键保命箱具/非最后一组箭的一组；刚需只在一件本身不及盔甲时可丢 */
    private static int cheapestExpendable(Snapshot s, PickupRequests.Params pickup) {
        double armorVal = ItemValue.marginal("ARMOR", 0, s.inv);
        int arrowStacks = 0;
        for (int i = 0; i < 36; i++) {
            if ("ARROW".equals(s.inv.mainKinds[i])) arrowStacks++;
        }
        int best = -1;
        double bestVal = Double.POSITIVE_INFINITY;
        for (int i = 0; i < 36; i++) {
            if (i == s.inv.selected) continue;
            String k = s.inv.mainKinds[i];
            if (k == null || "BOX".equals(k) || "ENDER_CHEST".equals(k) || "TOTEM".equals(k) || io.github.noncontextual.playerecho.brain.core.ItemCategories.get().armor(k)) continue;
            if ("ARROW".equals(k) && arrowStacks <= 1) continue;
            if (pickup.essentialSlot(s, i, k) && ItemValue.marginal(k, 0, s.inv) >= armorVal) continue;
            double v = ItemValue.slotLoss(s.inv, i);
            if (v >= armorVal) continue;
            if (best < 0 || v < bestVal || (v == bestVal && s.inv.mainCounts[i] < s.inv.mainCounts[best])) {
                best = i;
                bestVal = v;
            }
        }
        return best;
    }
}
