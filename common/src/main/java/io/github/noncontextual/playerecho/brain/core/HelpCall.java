package io.github.noncontextual.playerecho.brain.core;

/**
 * 呼救（first_principles_1104 C9，作者 11-07「首领挨打自动呼救」「主要是向挂机的呼救，包括 general 那种呼救也是，距离在玩家视距 80% 内就行」
 * 「有目标了就不接受新的喊话，直到再次没目标」）的纯逻辑，每兵一份：接不接、接了以后跑过去还是站着看、找多久。
 * 两个喊的人共用这一条：首领挨打（宿主的 leaderCall）与兵 / 将军 / 指挥官挨打（宿主的 shout）。投递与每名接收者的延迟在 CallOut。
 * 接收者：没有目标的（挂机的）兵，任何小队命令，同维度、离喊的人水平距离在 FollowCombatScope.radius（玩家视距 × 16 × 0.8）内，
 * 不在待命 / 托管、不是停火的编队，按战斗设置能打这名攻击者。有目标的兵（任何来源）不接新的呼救、也不排队，送到时已有目标的作废；
 * 正在应同一名攻击者的呼救时，新的一声只刷新它的位置。
 */
public final class HelpCall {
    /**
     * 首领对同一名攻击者多久最多喊一声（tick，AI 助手代定）：真人被连着打时语音里约一秒喊一次「我被 X 打了」，比兵的 callout.cooldown（40）短——
     * 首领位置变得快，刷新给赶路的兵用
     */
    public static final int LEADER_COOLDOWN = 20;

    /**
     * look = 站住转头找的 tick（callout.lookTicks）；runBeyond = 接到时离攻击者（喊话那一刻的位置）水平超过这么远就跑过去（callout.runBeyond，
     * 原喊话半径 12：12 格内照旧站住看）；arriveWithin = 跑到这么近改站住看（callout.arriveWithin）；speed = 估算赶到要多久用的速度（格 / 秒，callout.answerSpeed）
     */
    public record Params(int look, double runBeyond, double arriveWithin, double speed) {}

    private CallOut.Heard call;
    private long until;
    private boolean run;
    /** 应过的那名攻击者（接到后成了目标的，跟随视距圈 / 牵引区对它放行，见 exempt） */
    private int answered = -1;

    /** 这名兵此刻接不接攻击者 attacker 的呼救：没有目标，且没在应别人的呼救（同一名攻击者的 = 刷新） */
    public static boolean accepts(boolean hasTarget, int answering, int attacker) {
        return !hasTarget && (answering < 0 || answering == attacker);
    }

    /**
     * 喊的那一刻谁收得到：accepts 成立、不在待命 / 托管（held）、不是停火的编队（ceasefire，作者 11-07）、按战斗设置能打攻击者（canFight）、同维度、
     * 离喊的人水平距离 ≤ radius（玩家视距 80%）。小队命令不是输入：跟随 / 驻扎 / 巡逻 / 自由活动一样
     */
    public static boolean recipient(boolean accepts, boolean held, boolean ceasefire, boolean canFight, boolean sameWorld, double horizontal, double radius) {
        return accepts && !held && !ceasefire && canFight && sameWorld && horizontal <= radius;
    }

    /** 接到后找多久：站住看 look tick；要跑过去的再加按 speed 走完水平距离的时间 */
    public static long patience(double horizontal, boolean run, Params p) {
        return p.look() + (run ? (long) Math.ceil(horizontal / Math.max(0.1, p.speed()) * 20) : 0);
    }

    /** 送到一声（h，attacker 与喊话那一刻它的位置）。true = 接了；有目标 / 在应别的攻击者时作废（不排队、之后不补） */
    public boolean offer(CallOut.Heard h, boolean hasTarget, Vec3 self, long now, Params p) {
        if (h == null || !accepts(hasTarget, attacker(), h.attacker()) || h.sighted() && helping()) return false;
        double d = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(self, h.at());
        run = !h.sighted() && (call != null && run || d > p.runBeyond());
        call = h;
        until = now + patience(d, run, p);
        return true;
    }

    /**
     * 本 tick 还在应的呼救（没有为 null）。有了目标 → 结束（记下 answered）；跑到 arriveWithin 内 → 改站住看、最多再看 look tick；过了耐心 → 放弃
     */
    public CallOut.Heard active(boolean hasTarget, Vec3 self, long now, Params p) {
        if (call == null) return null;
        if (hasTarget) {
            answered = call.sighted() ? -1 : call.attacker();
            call = null;
            return null;
        }
        if (run && io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(self, call.at()) <= p.arriveWithin()) {
            run = false;
            until = Math.min(until, now + p.look());
        }
        if (now > until) call = null;
        return call;
    }

    /** 本 tick 要跑去的点（喊话那一刻攻击者的位置）；站住看 / 没在应为 null */
    public Vec3 runTo() {
        return call != null && run ? call.at() : null;
    }

    /** 在应呼救；只是转头去看队友报的位置时为 false：不停步、不放行跟随视距圈和牵引区 */
    public boolean helping() {
        return call != null && !call.sighted();
    }

    public CallOut.Heard call() {
        return call;
    }

    /** 在应的攻击者，没有为 −1 */
    public int attacker() {
        return call == null ? -1 : call.attacker();
    }

    /**
     * 跟随视距圈 / 牵引区对谁放行（同攻击指令的目标）：在应的攻击者；应完后它仍是当前目标（current）时照旧。换了目标就不再放行
     */
    public int exempt(int current) {
        if (helping()) return call.attacker();
        if (answered >= 0 && answered != current) answered = -1;
        return answered;
    }

    /** 攻击者没了 / 不再是敌人：不应了 */
    public void drop() {
        call = null;
    }

    public void clear() {
        call = null;
        answered = -1;
        run = false;
    }
}
