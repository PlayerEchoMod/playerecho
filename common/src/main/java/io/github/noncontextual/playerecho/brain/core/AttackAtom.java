package io.github.noncontextual.playerecho.brain.core;

/**
 * 原子 attack（atoms_framework §2 / §3 / §7.2）：左键打一个实体。
 * <ul>
 * <li>通道：MOUSE_L CLICK（或 {@link Flick}）；准星前那一格要清好几 tick（蛛网，EnemyView.clearTicks &gt; 1）时为 HOLD。选格、视角、subPriority 由调用方加进返回的捆；冷却与出手时机仍由技能决定，原子不加参数。</li>
 * <li>前提（单击前判）：目标还在（gone）；眼 → 碰撞箱 ≤ 原版实体交互距离（out_of_reach）；准星射线命中目标或触及内另一名允许打的敌人（not_aimed；后者 C8' Q3）。
 *   触及与准星按什么证据判由 {@link Basis} 给。不用统计距离做门槛（first_principles_1104 D4，bdb83f99）：原版触及内就不拦。</li>
 * <li>效果：快照 T 决定的单击在 T + 1 HEAD 执行，ActionReport 从快照 T + 1 起可见。T + 1 / T + 2 的回报里左键执行且落在该目标（或单击时准星下那名敌人）上 → DONE；
 *   执行了没落在它身上 → FAILED(miss)；两 tick 都没执行（仲裁拒 / 执行时丢弃）→ FAILED(notExecuted)；
 *   调用方在这两 tick 里都没调 {@link #observe}（技能没被 tick），回报已看不到 → FAILED(unobserved)。</li>
 * <li>失败：miss 是近战的正常结果，不写 AtomFailMemory。</li>
 * </ul>
 * 有状态：一个兵、一处用法一个实例；同一时刻只跟一次单击，新单击前先按当前快照结掉上一次（还没回报的记 FAILED(superseded)）。
 */
public final class AttackAtom {
    /** 效果确认的耐心：单击后几个快照内看回报 */
    public static final int PATIENCE = 2;

    /**
     * 前提里触及 / 准星的证据。快照的 crosshair 是"当前朝向"的准星，而出手捆常同 tick 带 LOOK、执行时朝向已变，所以不是每处都能用它：
     * <ul>
     * <li>CROSSHAIR：触及 = 快照 inReach，准星 = 快照 crosshair（§7.2 原文口径）。</li>
     * <li>SEEN：触及 = inReach；准星由技能按兵看到的判定放行（MeleeSkill.aimed，b1fix：准星大致在人身上就点，打没打中由原版准星定），
     *   原子不再拦。打空由效果报 miss。</li>
     * <li>FLICK：触及 = inReach；准星按 Flick 的朝向在服务端判，快照里没有这个朝向的准星，原子不拦。</li>
     * <li>SPEAR：手上是长矛，触及与准星都按长矛的 attack_range（MaceView.spearCrosshair），可超过 3 格。</li>
     * </ul>
     */
    public enum Basis { CROSSHAIR, SEEN, FLICK, SPEAR }

    private final AtomResult.Listener listener;
    private long clickTick = Long.MIN_VALUE;
    private int targetId = -1;
    /** 单击时准星下的另一名允许打的敌人（EnemyView.crosshairEnemyId，C8' Q3）：落在它身上也算打中，没有为 −1 */
    private int otherId = -1;
    private boolean pending, executed;
    private AtomResult result;

    public AttackAtom(AtomResult.Listener listener) {
        this.listener = listener == null ? AtomResult.Listener.NONE : listener;
    }

    /**
     * 准星算对上：落在它身上、落在触及内另一名允许打的敌人身上（C8' Q3），或停在挡在它前面的一格可先清除的方块上（草 / 花 / 持剑时的蛛网，EnemyView.clearTicks；
     * 11-19：原版左键先把它清掉，清掉后下一下才打到人）。
     * CROSSHAIR 前提与近战出手门（MeleeSkill.aimed、PCrit、CritTiming）用这同一个判据
     */
    public static boolean aimed(Snapshot.EnemyView t) {
        return t.crosshair || t.enemyInCrosshair || t.clearTicks > 0;
    }

    /** 前提：第一个不成立的原因，成立为 null */
    public static String premise(Snapshot s, Snapshot.EnemyView t, Basis basis) {
        if (t == null) return "gone";
        if (basis == Basis.SPEAR) return s.mace.spearCrosshair ? null : "out_of_reach";
        if (!t.inReach) return "out_of_reach";
        if (basis == Basis.CROSSHAIR && !aimed(t)) return "not_aimed";
        return null;
    }

    /**
     * 这一 tick 的单击捆（只含 MOUSE_L = button）；前提不成立返回 null，结果 = PREMISE_LOST(原因)，不交左键。
     * button = Button.CLICK 或 Flick
     */
    public Intent click(Snapshot s, IntentOwner owner, Snapshot.EnemyView t, Object button, Basis basis) {
        observe(s);
        if (pending) end(AtomResult.failed("superseded"));
        result = null;
        String why = premise(s, t, basis);
        if (why != null) {
            end(AtomResult.premiseLost(why));
            return null;
        }
        clickTick = s.tick;
        targetId = t.id;
        otherId = t.enemyInCrosshair ? t.crosshairEnemyId : -1;
        pending = true;
        executed = false;
        // 准星前那一格要清好几 tick（蛛网）：照原版按住左键挖到它破，期间每 tick 出手都续按；单击会在当 tick 末松开、进度清零
        return Intent.of(owner).put(Channel.MOUSE_L, t.clearTicks > 1 ? Button.HOLD : button);
    }

    /** 每个快照调一次（至少单击后的两 tick 内）：看回报确认效果 */
    public void observe(Snapshot s) {
        if (!pending || s.tick <= clickTick) return;
        long dt = s.tick - clickTick;
        if (dt > PATIENCE) {
            end(AtomResult.failed("unobserved"));
            return;
        }
        Snapshot.ActionReport rep = s.report;
        if (rep.attack == Snapshot.Outcome.EXECUTED) {
            if (rep.hitEntity && (rep.hitId == targetId || otherId >= 0 && rep.hitId == otherId)) {
                end(AtomResult.DONE);
                return;
            }
            executed = true;
        }
        if (executed) end(AtomResult.failed("miss"));
        else if (dt == PATIENCE) end(AtomResult.failed("notExecuted"));
    }

    /** 还在等这次单击的效果 */
    public boolean pending() {
        return pending;
    }

    /** 最近一次的结果；null = 还没结束或还没单击过 */
    public AtomResult result() {
        return result;
    }

    /** 最近一次单击打的实体 id */
    public int targetId() {
        return targetId;
    }

    private void end(AtomResult r) {
        if (!pending && r.kind() != AtomResult.Kind.PREMISE_LOST) return;
        pending = false;
        result = r;
        listener.finished(r);
    }

    @Override
    public String toString() {
        return "AttackAtom[" + (pending ? "pending@" + clickTick : String.valueOf(result)) + "]";
    }
}
