package io.github.noncontextual.playerecho.brain.core;

/** COMPOSE1227 */
public final class ItemAttack {
    public static final int PATIENCE = AtomResult.REPORT_TICKS;

    public static boolean lunged(Snapshot s, long pressed, Intent input) {
        return input != null && s.tick == pressed + 1 && input.denyReason == null
                && input.has(Channel.MOUSE_L) && input.has(Channel.HOTBAR)
                && (s.report.attack == Snapshot.Outcome.EXECUTED || s.report.attack == Snapshot.Outcome.NONE)
                && s.report.lungeImpulse > 0;
    }

    public enum Basis { CROSSHAIR, SEEN, FLICK, SPEAR }

    private final AtomResult.Listener listener;
    private long clickTick = Long.MIN_VALUE;
    private int targetId = -1;
    /** 单击时准星下的另一名允许打的敌人（EnemyView.crosshairEnemyId，C8' Q3）：落在它身上也算打中，没有为 −1 */
    private int otherId = -1;
    private boolean pending, dropped;
    private Intent input;
    private AtomResult result;

    public ItemAttack(AtomResult.Listener listener) {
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
        dropped = false;
        // 准星前那一格要清好几 tick（蛛网）：照原版按住左键挖到它破，期间每 tick 出手都续按；单击会在当 tick 末松开、进度清零
        input = t.clearTicks > 1 ? AttackAtom.hold(owner) : AttackAtom.click(owner, button);
        return input;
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
        if (input.denyReason != null || !input.has(Channel.MOUSE_L)) {
            end(AtomResult.premiseLost("denied"));
            return;
        }
        if (rep.attack == Snapshot.Outcome.DROPPED_OTHER || rep.attack == Snapshot.Outcome.DROPPED_USING) dropped = true;
        if (!dropped && rep.attack == Snapshot.Outcome.EXECUTED) {
            if (rep.hitEntity && (rep.hitId == targetId || otherId >= 0 && rep.hitId == otherId)) {
                end(AtomResult.DONE);
                return;
            }
            if (rep.stab) {
                end(AtomResult.UNCONFIRMED);
                return;
            }
            end(AtomResult.failed("miss"));
        } else if (dt == PATIENCE) end(AtomResult.failed("notExecuted"));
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
        input = null;
        result = r;
        listener.finished(r);
    }

    @Override
    public String toString() {
        return "ItemAttack[" + (pending ? "pending@" + clickTick : String.valueOf(result)) + "]";
    }
}
