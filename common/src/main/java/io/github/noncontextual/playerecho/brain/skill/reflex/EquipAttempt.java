package io.github.noncontextual.playerecho.brain.skill.reflex;

/** 从第一次提交计时，选格、仲裁拒绝和重复点击都不算换装成功。 */
final class EquipAttempt {
    private long deadline = Long.MIN_VALUE, retryAt = Long.MIN_VALUE;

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

    void start(long now) {
        if (deadline == Long.MIN_VALUE) deadline = now + 6;
    }
}
