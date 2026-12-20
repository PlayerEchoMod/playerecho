package io.github.noncontextual.playerecho.brain.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 呼救的投递（docs/SKILLS.md §6.10，C7；first_principles_1104 C9），每兵一份（首领的一份在宿主）：收件箱（攻击者、喊话时攻击者的位置、听到的绝对 tick）
 * + 自己喊过的冷却。喊出由 shout 投给半径内的接收者（隔墙也听得见；半径与谁收得到由宿主按 HelpCall 定，C9 起 = 玩家视距 80%、只投没有目标的兵），
 * 每名接收者按自己的随机流抽延迟；到期那一 tick poll 取出。传的只是喊话那一刻的位置：接收者跑过去 / 转头看那里，亲眼看见攻击者之后才采纳（适配器做），不给实时坐标。
 */
public final class CallOut {
    /** radius = 水平半径（宿主每次喊按玩家视距算，C9）；delay = 接收者没带自己的延迟分布时用；cooldown = 同一攻击者多少 tick 内不重喊 */
    public record Params(double radius, Dist delay, int cooldown) {}

    /** 一名可能听到的接收者：位置、收件箱、随机流、自己的延迟分布（null = 用喊的人的 Params.delay） */
    public record Listener(Vec3 pos, CallOut inbox, Rng rng, Dist delay) {
        public Listener(Vec3 pos, CallOut inbox, Rng rng) {
            this(pos, inbox, rng, null);
        }
    }

    /** 听到的一次喊话：敌人、喊话时它的位置、听到的绝对 tick；sighted = 队友看见它报的位置，没有人挨打 */
    public record Heard(int attacker, Vec3 at, long due, boolean sighted) {
        public Heard(int attacker, Vec3 at, long due) {
            this(attacker, at, due, false);
        }
    }

    public record Draft(CallOut caller, int attacker, Vec3 at, long tick, Long previous,
                        List<Listener> recipients, Dist delay) {
        public Draft {
            recipients = List.copyOf(recipients);
        }

        public int commit() {
            MtGuard.check("CallOut.Draft.commit");
            if (!java.util.Objects.equals(previous, caller.shouted.get(attacker))) return -1;
            caller.shouted.put(attacker, tick);
            for (Listener listener : recipients) {
                Dist dist = listener.delay() != null ? listener.delay() : delay;
                long d = Math.max(1, Math.round(dist.sample(listener.rng())));
                listener.inbox().schedule(attacker, at, tick + d);
            }
            return recipients.size();
        }
    }

    final List<Heard> inbox = new ArrayList<>();
    private final Map<Integer, Long> shouted = new HashMap<>(), reported = new HashMap<>();

    /** 看见敌人报位置：同一敌人 cooldown tick 内不重报；每名接收者抽自己的延迟后听到。返回投给了几名 */
    public int report(long tick, int enemy, Vec3 at, List<Listener> listeners, int cooldown) {
        MtGuard.check("CallOut.report");
        if (!mayReport(enemy, tick, cooldown)) return 0;
        reported.put(enemy, tick);
        for (Listener l : listeners) l.inbox().schedule(new Heard(enemy, at, tick + Math.max(1, Math.round(l.delay().sample(l.rng()))), true));
        return listeners.size();
    }

    public boolean mayReport(int enemy, long tick, int cooldown) {
        Long last = reported.get(enemy);
        return last == null || tick - last >= cooldown;
    }

    /** 排进收件箱；同一个攻击者已在排队时保留更早的那次，呼救顶掉报位置 */
    public void schedule(int attacker, Vec3 at, long due) {
        schedule(new Heard(attacker, at, due));
    }

    private void schedule(Heard call) {
        MtGuard.check("CallOut.schedule");
        for (int i = 0; i < inbox.size(); i++) {
            Heard h = inbox.get(i);
            if (h.attacker() != call.attacker()) continue;
            if (h.sighted() && !call.sighted() || h.sighted() == call.sighted() && call.due() < h.due()) inbox.set(i, call);
            return;
        }
        inbox.add(call);
    }

    /** 本 tick 听到的喊话（到期的里最早排到的那次），没有为 null；到期的全部移出 */
    public Heard poll(long tick) {
        MtGuard.check("CallOut.poll");
        Heard best = null;
        for (int i = inbox.size() - 1; i >= 0; i--) {
            Heard h = inbox.get(i);
            if (h.due() > tick) continue;
            if (best == null || h.due() <= best.due()) best = h;
            inbox.remove(i);
        }
        return best;
    }

    /** 冷却（同一攻击者 cooldown tick）外才能喊；适配器先查这个再枚举接收者 */
    public boolean mayShout(int attacker, long tick, int cooldown) {
        Long last = shouted.get(attacker);
        return last == null || tick - last >= cooldown;
    }

    public int pending() {
        return inbox.size();
    }

    public void relocated() {
        MtGuard.check("CallOut.relocated");
        inbox.clear(); shouted.clear(); reported.clear();
    }

    /**
     * 自己（在 at）被 attacker（喊话时在 attackerAt）打中：冷却内不喊；否则投给水平 radius 内的 listeners（调用方按 HelpCall.recipient 筛过、已排除自己），
     * 每名接收者听到的 tick = tick + 本人抽的 delay（至少 1）。返回投给了几名
     */
    public int shout(long tick, Vec3 at, int attacker, Vec3 attackerAt, List<Listener> listeners, Params p) {
        MtGuard.check("CallOut.shout");
        var draft = draft(tick, at, attacker, attackerAt, listeners, p);
        return draft == null ? 0 : draft.commit();
    }

    public Draft draft(long tick, Vec3 at, int attacker, Vec3 attackerAt, List<Listener> listeners, Params p) {
        Long last = shouted.get(attacker);
        if (last != null && tick - last < p.cooldown()) return null;
        var recipients = new ArrayList<Listener>();
        for (Listener l : listeners) {
            if (l.inbox() == this || Math.hypot(l.pos().x() - at.x(), l.pos().z() - at.z()) > p.radius()) continue;
            recipients.add(l);
        }
        return new Draft(this, attacker, attackerAt, tick, last, recipients, p.delay());
    }
}
