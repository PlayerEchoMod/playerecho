package io.github.noncontextual.playerecho.brain.skill.reflex;

/**
 * 从第一次提交计时，选格、仲裁拒绝和重复点击都不算换装成功。
 * 保命换手（urgent）不继承常态换装留下的时限与冷却：接管时给一次完整窗口，之后照常计时。
 */
final class EquipAttempt {
    private long deadline = Long.MIN_VALUE, retryAt = Long.MIN_VALUE;
    private boolean urgent;

    void reset() {
        deadline = Long.MIN_VALUE;
    }

    boolean cooling(long now) {
        if (deadline != Long.MIN_VALUE && now >= deadline) {
            retryAt = deadline + 20;
            reset();
        }
        return now < retryAt;
    }

    void escalate() {
        if (urgent) return;
        urgent = true;
        deadline = retryAt = Long.MIN_VALUE;
    }

    /** 保命的需要没了：下一次残血重新给完整窗口 */
    void calm() {
        urgent = false;
    }

    void start(long now, boolean urgent) {
        if (deadline != Long.MIN_VALUE) return;
        deadline = now + 6;
        this.urgent = urgent;
    }
}
