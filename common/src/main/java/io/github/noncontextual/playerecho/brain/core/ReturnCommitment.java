package io.github.noncontextual.playerecho.brain.core;

/**
 * 归队（v3_contracts §7，COMMAND 需要的一段）：每兵一份，「该回去了」的单一事实源。需要层换需要时按 need_transitions.json 那一行记的原因开一段
 * （Brain，begin）：命令层据此给 REGROUP（停顿 delay tick 后走回阵位，到了 / 被新的交战打断就结束，end）；原因 = 出界（outOfScope）时另置只自卫承诺
 * （defending）——DefendOnly 约束读它；跟随时回到圈内一段余量或到站位（FollowCombatScope.arrived）、换任务 / 首领 / 维度、不再跟随时解除，驻扎 / 巡逻 / 自由活动时
 * 回到牵引区区心跟随半径内或牵引区关掉时解除（LeashZoneBand；release），
 * 不随这一段归队结束。纯 Java，无随机数
 */
public final class ReturnCommitment {
    /** 换需要时记下的原因（need_transitions.json 的 reason） */
    public enum Reason {
        /** 跟随：自己追出了视距圈（11-07 B2）；驻扎 / 巡逻 / 自由活动：牵引区挡掉过外线外的敌人或自己在区外。只自卫着回去 */
        OUT_OF_SCOPE("outOfScope"),
        /** 目标死了 / 丢了 */
        TARGET_LOST("targetLost"),
        /** 首领去了别的维度 */
        LEADER_LEFT_WORLD("leaderLeftWorld");

        private final String key;

        Reason(String key) {
            this.key = key;
        }

        public String key() {
            return key;
        }

        public static Reason of(String key) {
            for (Reason r : values()) if (r.key.equals(key)) return r;
            throw new IllegalArgumentException("unknown return reason " + key);
        }

        @Override
        public String toString() {
            return key;
        }
    }

    private Reason reason;
    private long since = -1;
    private boolean active, defend;
    private int delay;

    /** 需要层：开一段归队（同一段里再开 = 重新开始，停顿重新计）；原因 = 出界 / 首领离开维度时置只自卫承诺 */
    public void begin(long tick, Reason why) {
        reason = why;
        since = tick;
        active = true;
        // 出界回去、首领去了别的维度往门走：都边走边还手（只自卫承诺；作者 11-05 夜「近传送门不应该也边走边打吗」）
        if (why == Reason.OUT_OF_SCOPE || why == Reason.LEADER_LEFT_WORLD) defend = true;
    }

    /**
     * 归队原因升级（fix-designs R3-9，与 B2 的 outOfScope 保持对称）：这一段归队还在、原因是目标丢失、还没只自卫，且开归队之后 hold tick 内（情境 outOfScope
     * 那一行的 hold，宿主读同一行）情境 outOfScope 成立 → 原因改为出界并置只自卫承诺；since 不变，不重开停顿。打死圈内的怪当 tick 换需要，圈外怪的拒绝
     * 要等扫描（每 4 tick、带注意延迟）才到，换需要那一 tick 读不到，原因被记成 targetLost（int3 t12209 换需要、t12220 才挡掉圈外怪）。true = 升了
     */
    public boolean escalate(long tick, boolean outOfScope, int hold) {
        if (!outOfScope || !active || reason != Reason.TARGET_LOST || defend || tick - since > hold) return false;
        reason = Reason.OUT_OF_SCOPE;
        defend = true;
        return true;
    }

    /** 命令层：这一段归队结束（到了 / 被交战打断 / 没有阵位）；只自卫承诺不随之解除 */
    public void end() {
        active = false;
    }

    /** 只自卫承诺解除：跟随视距圈（回到站位 / 换任务、首领、维度 / 不再跟随）或牵引区（回到区心 / 区关掉） */
    public void release() {
        defend = false;
    }

    /** 这一段归队还在（命令层给 REGROUP） */
    public boolean active() {
        return active;
    }

    /** 只自卫承诺中（DefendOnly 约束生效） */
    public boolean defending() {
        return defend;
    }

    /** 最近一次开归队的原因（没开过为 null） */
    public Reason reason() {
        return reason;
    }

    /** 最近一次开归队的 tick（没开过为 −1） */
    public long since() {
        return since;
    }

    /** 命令层每 tick 给：归队前停顿多少 tick（习惯 regroup.delay） */
    public void delay(int ticks) {
        delay = Math.max(0, ticks);
    }

    public int delay() {
        return delay;
    }

    /** 停顿结束、开始走的绝对 tick */
    public long moveAt() {
        return since + delay;
    }

    /** 这一 tick 在归队前的停顿里（服务端绝对 tick，LOD 降频不拉长） */
    public boolean paused(long tick) {
        return active && tick < since + delay;
    }

    @Override
    public String toString() {
        return (active ? "returning:" : "idle:") + (reason == null ? "-" : reason.key()) + "@" + since + (defend ? "+defendOnly" : "");
    }
}
