package io.github.noncontextual.playerecho.brain.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;

/**
 * 每兵一份。按捆贪心分配通道（§5.3），并处理盾 / 攻的原版耦合（§5.5）：
 * 本 tick 开头仍在用物品时客户端丢弃左右键，所以确定时刻 T 的攻击要求 T−1 松右键、T−5..T+1 不新举盾；
 * 某技能显式松右键后 SHIELD_DELAY tick 内比它低的技能不新举盾（举不满 blockDelay 的盾不挡，只是点按右键，4q）。
 * 这些约束按攻击 / 松手方的优先级生效，更高优先级的举盾（REFLEX 自保）不受影响。
 */
public final class Arbiter {
    public static final int SHIELD_DELAY = Mechanics.SHIELD_DELAY;
    /**
     * 离计划出手多少 tick 以内不新举盾（作者 11-13「闪盾」）：原来是 SHIELD_DELAY（5）——剑的出手间隔约 12 tick，刚出完手举起的盾举满 blockDelay 那一 tick
     * 正好进这个窗口被松掉，只挡 1 tick（SMP 对打 331 次举盾里 204 次正好 5 tick）。改成「不新举的 5 + 举满的 5 + 至少挡 5」= 15：两次出手之间放不下一次有用的
     * 举盾就不举；没有出手计划（够不着、在等）时照常举。
     */
    public static final int SHIELD_ROOM = 3 * SHIELD_DELAY;
    /** 举起的盾至少按这么久（举满 blockDelay 的 5 + 挡 5） */
    public static final int SHIELD_HOLD = 2 * SHIELD_DELAY;
    /** 举盾方自己抽按住时长（Intent.holdTicks）时的上限（HUM1223） */
    public static final int SHIELD_HOLD_MAX = 14;
    /**
     * 标了 noTap 的举盾（ShieldUse）在盾放下后至少等这么多 tick（放下那一 tick 记 0）：放下 ≤ 2 tick 又举起 = 点按右键（AC-Q4-2，作者 10-27）。
     * 0.8.3 查到两条漏网路径：出手计划在 T−1 合成松盾后、T 那一 tick 技能撤了计划（被击退出触及），T 与 T+1 无人守；
     * 出手技能显式松盾后下一 tick 对手冷却将满，ShieldUse 升 REFLEX 盖过"低优先级不新举"那条
     */
    public static final int MIN_DOWN = 3;

    private static final Comparator<Intent> ORDER = (a, b) -> {
        int lane = Integer.compare(lane(b).value, lane(a).value);
        if (lane != 0) return lane;
        if (a.carried != b.carried) return a.carried ? -1 : 1;
        return compare(a.band(), a.subPriority(), a.owner().regOrder(), b.band(), b.subPriority(), b.owner().regOrder());
    };

    /**
     * 空中负责身体的载体（续做 CARRIER）按挂载档交的捆：至少按 COMMAND 争，同档先于非载体的捆，仍让 ESCAPE 以上；载体之间照原档比。
     * 自己显式改了档的捆（让位兜底、反射）不动。只改认领顺序，快捷栏档位、ESCAPE 标记照原档。有技能跨 tick 复用同一捆，每 tick 都要重设
     */
    public static void carry(Intent it, boolean on) {
        it.carried = on && it.band() == it.owner().band() && it.band().value <= Band.COMMAND.value;
    }

    private static Band lane(Intent it) {
        return it.carried ? Band.COMMAND : it.band();
    }

    private final List<Intent> work = new ArrayList<>();
    private final List<Intent> granted = new ArrayList<>();
    private final EnumMap<Channel, Object> out = new EnumMap<>(Channel.class);
    /** 上一 tick 分配结果里右键是否按住；"新举盾" = 上一 tick 没按住、本 tick 申请 HOLD */
    private boolean holdingUse;
    private int shieldHold = SHIELD_HOLD;
    /** 上一 tick 守着出手时刻 T 的技能与 T：T+1 计划已撤也照样守（出手回报 T+2 才到，§5.5） */
    private IntentOwner lastGuard;
    private long lastGuardAt = Long.MIN_VALUE;
    /** 最近一次显式松右键的技能（优先级快照）与时刻：之后 SHIELD_DELAY tick 内不让比它低的技能新举盾（§5.5） */
    private Band relBand;
    private int relSub, relReg;
    private IntentOwner relOwner;
    private long relAt = Long.MIN_VALUE;
    /** 举盾（minHold）开始的 tick：之后 SHIELD_DELAY tick 内盾不被低于 ESCAPE 的技能松掉（AC-Q4-2，0.7.9） */
    private long shieldAt = Long.MIN_VALUE;
    /** 右键最近一次由按住变为松开的 tick */
    private long downAt = Long.MIN_VALUE / 2;
    /** 右键这一段按住从哪个 tick 开始；举盾（minHold）的技能（"没人申请也按住"时以它的名义补一捆 HOLD） */
    private long holdSince = Long.MIN_VALUE / 2;
    private IntentOwner shieldOwner;
    /** 本 tick 快照：准星停在目标前一格要清好几 tick 的方块（蛛网）上（EnemyView.clearTicks &gt; 1），由 {@link #clearing} 每 tick 设 */
    private boolean clearing;
    /** 上一 tick 左键按住剪准星前那张网（ItemAttack 的 HOLD）的技能；没有为 null */
    private IntentOwner clearOwner;

    /**
     * 快捷栏持有（design/hotbar_flicker.md §3.2）：换了格（或按 F）的技能持有快捷栏 HOTBAR_HOLD tick，期间别的技能要换格得在更高的快捷栏档
     * （hotbarRank：自保 / 逃生 &gt; 战斗 &gt; 走位 / 搭路 &gt; 常拿）；持有者某 tick 不再申请 HOTBAR 即放手。
     * 保命换手（Intent.urgentHand：选图腾格、F、防锤主手图腾）不受持有限制，否则被同档的逃生 / 出手持有挡几 tick；其余 REFLEX（补盾、恢复原格）照原规则，免得两个反射逐 tick 翻格
     * 选格同捆按住右键（进食）的持有者一直持有到松手，期间只有 REFLEX / ESCAPE 能换格（replay_2026-11-01c §3：挨打后切锤打断金苹果，循环到死）
     */
    public static final int HOTBAR_HOLD = 6;
    /** HotbarTarget 的返回值：按 F（主手换成副手那件，总算换了主手） */
    public static final int HOTBAR_F = 9;

    /** 宿主把 HOTBAR 的取值换成要选的格（0–8）、HOTBAR_F，或 −1 = 不动选格（开背包点格子等） */
    public interface HotbarTarget {
        int slot(Object value);
    }

    private HotbarTarget hotbarTarget = v -> v instanceof HotbarSlot h ? h.slot() : -1;
    private int selected = -1;
    private IntentOwner hotOwner;
    private int hotRank;
    private long hotAt = Long.MIN_VALUE / 2;
    private boolean hotUse;
    /** 持有期内被挡下的换格申请次数（GameTest 照报） */
    public int hotbarHeld;
    /**
     * 仪态锁死手上（stance_v3 §4，作者 11-07「打起来也照设定」、11-08「不能，仪态锁死手上」）：仪态设了主手时，别的技能只能换到 pinMask 里的格
     * （空手 = 别的空格，某类物品 = 合这一类的格），换到别的格 / 按 F 的那一捆摘掉换格这一项，连带摘掉按下的右键（右键是给要换上的那件用的：吃、扔珍珠、拉弓），
     * 其余照交（主手空手 = 空着手打、主手弓 = 拿着弓打）；仪态设了副手时别的技能的 F 一律摘掉。吃喝、图腾、REFLEX / STRIKE / ESCAPE 都不例外，
     * 只有姿态车道自己（posture）与仲裁自己补的（synthetic）不受限；只有「照常」放开那只手
     */
    private boolean pinned, offPinned;
    private int pinMask;
    /** 被摘掉换格的申请次数（GameTest 照报） */
    public int pinStripped;

    /** 本 tick 主手钉不钉、还能换到哪些格（位 0–8）；副手照常（单测、旧调用） */
    public void pin(boolean on, int mask) {
        pin(on, mask, false);
    }

    /** 本 tick 主手钉不钉、还能换到哪些格（位 0–8）、副手钉不钉；宿主每 tick 在 resolve 之前给 */
    public void pin(boolean on, int mask, boolean off) {
        pinned = on;
        pinMask = mask;
        offPinned = off;
    }

    private boolean pinBlocks(Intent it) {
        if (!pinned && !offPinned || it.synthetic || it.posture || !it.has(Channel.HOTBAR)) return false;
        int t = hotbarTarget.slot(it.get(Channel.HOTBAR));
        if (t == HOTBAR_F) return true;
        return pinned && t >= 0 && t != selected && (pinMask >>> t & 1) == 0;
    }

    /** 本 tick 当前选中的格与取值换算（宿主每 tick 在 resolve 之前给） */
    public void hotbar(int selected, HotbarTarget target) {
        this.selected = selected;
        this.hotbarTarget = target;
    }

    static int hotbarRank(Band b) {
        return switch (b) {
            case REFLEX, STRIKE, ESCAPE -> 3;
            case MAIN -> 2;
            case COMMAND -> 1;
            case PARALLEL, BASELINE -> 0;
        };
    }

    private static boolean usesHotbar(Intent it) {
        return it.has(Channel.HOTBAR) && it.get(Channel.MOUSE_R) == Button.HOLD;
    }

    private boolean changesHotbar(Intent it) {
        if (!it.has(Channel.HOTBAR)) return false;
        int t = hotbarTarget.slot(it.get(Channel.HOTBAR));
        return t >= 0 && t != selected;
    }

    /** a 在认领排序里排在 b 前面（输入层 M5 按通道仲裁时用同一排序，不另设优先级） */
    public static boolean outranks(Intent a, Intent b) {
        return ORDER.compare(a, b) < 0;
    }

    /** 负数 = a 优先 */
    private static int compare(Band ba, int sa, int ra, Band bb, int sb, int rb) {
        if (ba != bb) return Integer.compare(bb.value, ba.value);
        if (sa != sb) return Integer.compare(sb, sa);
        return Integer.compare(ra, rb);
    }

    private static boolean outranks(IntentOwner a, Band bb, int sb, int rb) {
        return compare(a.band(), a.subPriority(), a.regOrder(), bb, sb, rb) < 0;
    }

    /** 本 tick 快照里准星是否停在目标前一格要清好几 tick 的方块上（EnemyView.clearTicks &gt; 1）；resolve 前设 */
    public void clearing(boolean on) {
        clearing = on;
    }

    /**
     * @param planners 本 tick 正在运行、可能声明了确定攻击时刻的实例（不要求本 tick 提交了 Intent）
     */
    public void resolve(long tick, List<Intent> intents, List<? extends IntentOwner> planners) {
        resolve(tick, intents, planners, holdingUse);
    }

    /**
     * using = 本 tick 快照里服务端是否还在用物品（举盾 / 吃）。上一 tick 起按住右键已满 2 tick、服务端却不在用了（被别的输入打断：换格、合成松手之外的路径），
     * 按"上一 tick 已放下"记，之后 noTap 的举盾照样等满 MIN_DOWN（AC-Q4-2）
     */
    public void resolve(long tick, List<Intent> intents, List<? extends IntentOwner> planners, boolean using) {
        boolean pressed = using || holdingUse;
        if (holdingUse && !using && tick - holdSince >= 2) {
            holdingUse = false;
            shieldAt = Long.MIN_VALUE;
            downAt = tick - 1;
        }
        work.clear();
        granted.clear();
        out.clear();
        for (Intent it : intents) {
            if (pinBlocks(it)) {
                it.without(Channel.HOTBAR);
                if (it.get(Channel.MOUSE_R) == Button.CLICK || it.get(Channel.MOUSE_R) == Button.HOLD) it.without(Channel.MOUSE_R);
                pinStripped++;
            }
            if (!it.channels().isEmpty()) work.add(it);
        }

        IntentOwner guard = null;
        for (IntentOwner p : planners) {
            long t = p.plannedAttackTick();
            if (t == IntentOwner.NO_PLAN) continue;
            if (tick == t - 1 && !claimsRight(intents, p)) {
                Intent release = Intent.of(p).put(Channel.MOUSE_R, Button.RELEASE);
                release.synthetic = true;
                work.add(release);
            }
            if (tick >= t - SHIELD_ROOM && tick <= t
                    && (guard == null || outranks(p, guard.band(), guard.subPriority(), guard.regOrder()))) guard = p;
        }
        boolean planned = guard != null;
        if (guard == null && lastGuard != null && tick == lastGuardAt + 1) guard = lastGuard;
        IntentOwner thisGuard = planned ? guard : null;
        long thisGuardAt = planned ? guard.plannedAttackTick() : Long.MIN_VALUE;
        boolean refractory = relOwner != null && tick - relAt <= SHIELD_DELAY;

        work.sort(ORDER);
        if (hotOwner != null) {
            boolean asks = false;
            hotUse = false;
            for (Intent it : intents) if (it.owner() == hotOwner && it.has(Channel.HOTBAR)) {
                asks = true;
                hotUse |= usesHotbar(it);
            }
            if (!asks || !hotUse && tick - hotAt >= HOTBAR_HOLD) hotOwner = null;
        }
        EnumSet<Channel> taken = EnumSet.noneOf(Channel.class);
        // 举起的盾按满 SHIELD_HOLD（举满 blockDelay + 至少挡 5 tick）：这段时间里自己的出手（含出手计划 T−1 的合成松盾）不把它放下，出手等盾放下之后再出。
        // 原来只保 SHIELD_DELAY 且合成松盾照常，举起的盾在举满那一 tick 就被松掉、只挡 1 tick（作者 11-13「闪盾」）
        boolean young = holdingUse && shieldAt != Long.MIN_VALUE && tick - shieldAt < shieldHold;
        boolean keepShield = young;
        boolean retained = false, changed = false;
        for (Intent it : work) {
            it.denyReason = null;
            if (young && it.get(Channel.MOUSE_R) == Button.RELEASE
                    && it.band().value < Band.ESCAPE.value) {
                it.denyReason = "shield";
                it.owner().denied(it);
                continue;
            }
            if (young && it.get(Channel.MOUSE_R) == Button.RELEASE && it.band().value >= Band.ESCAPE.value) keepShield = false;
            if (hotOwner != null && it.owner() != hotOwner && !it.synthetic && changesHotbar(it)
                    && !it.urgentHand && (hotUse ? it.band() != Band.REFLEX && it.band() != Band.ESCAPE : !it.posture && hotbarRank(it.band()) <= hotRank)) {
                hotbarHeld++;
                it.denyReason = "hotbar";
                it.owner().denied(it);
                continue;
            }
            boolean switchHand = changesHotbar(it);
            if (retained && switchHand || changed && it.keepsSelection) {
                it.denyReason = "hotbar";
                if (!it.synthetic) it.owner().denied(it);
                continue;
            }
            if (it.has(Channel.LOOK) && taken.contains(Channel.LOOK) && out.get(Channel.LOOK) instanceof Aim aim && it.accepts(aim))
                it.without(Channel.LOOK);
            boolean raise = !holdingUse && it.get(Channel.MOUSE_R) == Button.HOLD;
            boolean newRaise = raise && guard != null && it.owner() != guard
                    && outranks(guard, it.band(), it.subPriority(), it.owner().regOrder());
            boolean afterRelease = raise && refractory && it.owner() != relOwner
                    && compare(relBand, relSub, relReg, it.band(), it.subPriority(), it.owner().regOrder()) < 0;
            boolean tap = raise && it.noTap && tick - downAt < MIN_DOWN;
            if (!newRaise && !afterRelease && !tap && disjoint(it, taken)) {
                granted.add(it);
                retained |= it.keepsSelection;
                changed |= switchHand;
                taken.addAll(it.channels());
                for (Channel c : it.channels()) out.put(c, it.get(c));
                if (it.owner() != hotOwner && (changesHotbar(it) || usesHotbar(it))) {
                    hotOwner = it.owner();
                    hotRank = hotbarRank(it.band());
                    hotAt = tick;
                    hotUse = usesHotbar(it);
                }
                // F 换副手（如残血 TotemSwap 把盾换走、图腾换进副手）：原副手盾已不在副手，取消 young 续按，避免按住右键误用换进主手的物品
                if (it.has(Channel.HOTBAR) && hotbarTarget.slot(it.get(Channel.HOTBAR)) == HOTBAR_F) {
                    keepShield = false;
                    shieldAt = Long.MIN_VALUE;
                }
                if (!it.synthetic && pressed && it.get(Channel.MOUSE_R) == Button.RELEASE) {
                    relOwner = it.owner();
                    relBand = it.band();
                    relSub = it.subPriority();
                    relReg = it.owner().regOrder();
                    relAt = tick;
                }
            } else if (!it.synthetic) {
                it.denyReason = !disjoint(it, taken) ? "busy" : newRaise ? "guard" : afterRelease ? "refractory" : "tap";
                it.owner().denied(it);
            }
        }
        if (keepShield && !changed && !taken.contains(Channel.MOUSE_R)) {
            // 没人申请也按住：以举盾技能的名义补一捆 HOLD 进授予列表（输入层只照授予的捆写键；0.7.9 起这里只改了 out，实际没按住，0.8.3 查到）
            Intent keep = Intent.of(shieldOwner).put(Channel.MOUSE_R, Button.HOLD);
            keep.synthetic = true;
            granted.add(keep);
            out.put(Channel.MOUSE_R, Button.HOLD);
        }
        // 剪网续按（作者 11-19「用剑剪掉其中一格，然后砍」）：原版剪网要按住左键约 9 tick，而按住时每 tick 的挥手把出手冷却清零，出手技能等冷却就不再申请左键，
        // 松一 tick 进度就清零。上一 tick 在按住剪网、准星还停在那张网上、这一 tick 没人要左键：以上一 tick 按住的技能的名义补一捆 HOLD（同上面举盾的续按）。
        // 不要求那个技能还在运行：出手技能交了左键就收尾（CritTiming 出手即 SUCCESS），下一 tick 是新的一次运行
        if (clearing && clearOwner != null && !taken.contains(Channel.MOUSE_L)) {
            Intent keep = Intent.of(clearOwner).put(Channel.MOUSE_L, Button.HOLD);
            keep.synthetic = true;
            granted.add(keep);
            out.put(Channel.MOUSE_L, Button.HOLD);
        }
        clearOwner = null;
        if (clearing && out.get(Channel.MOUSE_L) == Button.HOLD) for (Intent it : granted) if (it.get(Channel.MOUSE_L) == Button.HOLD) clearOwner = it.owner();
        boolean nowHolding = out.get(Channel.MOUSE_R) == Button.HOLD;
        if (nowHolding && !holdingUse) {
            shieldAt = Long.MIN_VALUE;
            holdSince = tick;
            for (Intent it : granted) if (it.minHold && it.get(Channel.MOUSE_R) == Button.HOLD) {
                shieldAt = tick;
                shieldHold = it.holdTicks;
                shieldOwner = it.owner();
            }
        }
        if (!nowHolding) shieldAt = Long.MIN_VALUE;
        if (holdingUse && !nowHolding) downAt = tick;
        holdingUse = nowHolding;
        lastGuard = thisGuard;
        lastGuardAt = thisGuardAt;
    }

    private static boolean claimsRight(List<Intent> intents, IntentOwner owner) {
        for (Intent it : intents) if (it.owner() == owner && it.has(Channel.MOUSE_R)) return true;
        return false;
    }

    private static boolean disjoint(Intent it, EnumSet<Channel> taken) {
        for (Channel c : it.channels()) if (taken.contains(c)) return false;
        return true;
    }

    /** 本 tick 分配到的值；未申请的通道返回默认值（§5.1），LOOK / HOTBAR 为 null = 保持当前 */
    public Object get(Channel channel) {
        Object v = out.get(channel);
        if (v != null) return v;
        return switch (channel) {
            case MOVE_PLANAR -> Move.NONE;
            case JUMP, SPRINT, SNEAK -> Boolean.FALSE;
            case MOUSE_L, MOUSE_R -> Button.RELEASE;
            case LOOK, HOTBAR -> null;
        };
    }

    public List<Intent> granted() {
        return granted;
    }
}
