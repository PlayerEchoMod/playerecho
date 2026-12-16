package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;

import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * 手上姿态（姿态车道，s2_design S2a / 职责表 A7–A9）：无目标时预装弩、松开不该按着的右键（拉一半的弩；盾与可吃的不松）、无目标手持弩没在用就拿回近战武器。
 * 任何需要下都跑（挂载角色 BACKGROUND）；手被别的技能占着（注册表门 HANDS 空闲为假）时不做。按键由宿主写（BotUnit.postureStep，经 segment 交意图）。
 * 预装弩是姿态，不停腿（裁决 7）：指令技能照走
 */
public final class PostureKeep implements Skill {
    /** 宿主一侧：这一 tick 的姿态按键 */
    @FunctionalInterface
    public interface Port {
        void keep(IntentOwner owner);
    }

    /**
     * 预装弩的开始窗口（原 BotUnit.preloadCrossbow 的条件，作者 Q2 / Q6 后）：每一项为真都不装。不看军衔（Q2：有弩和弹药就装），
     * 不看走没走、有没有移动命令（Q6：走路中也装）
     */
    public record Preload(boolean notFollowing, boolean commandBusy, boolean recentEnemy, boolean unsteady, boolean notFull, boolean hurt,
                          boolean enemyNear, boolean otherItemInUse, boolean escrow, boolean inventoryBusy, boolean ceremony) {
        public boolean open() {
            return !(notFollowing || commandBusy || recentEnemy || unsteady || notFull || hurt || enemyNear || otherItemInUse || escrow || inventoryBusy
                    || ceremony);
        }
    }

    private final BooleanSupplier hands;
    private final Port port;

    public PostureKeep(BooleanSupplier hands, Port port) {
        this.hands = hands;
        this.port = port;
    }

    @Override public String id() { return "postureKeep"; }
    @Override public Set<Purpose> purposes() { return Set.of(); }
    @Override public boolean ready(SkillContext c) { return true; }
    @Override public double suitability(SkillContext c) { return 1; }
    @Override public Range effectiveRange(SkillContext c) { return new Range(0, 0); }
    @Override public boolean countsForNear() { return false; }
    @Override public SkillRun start(SkillContext c) { throw new UnsupportedOperationException("mounted"); }
    @Override public Interruptibility interruptibility(SkillRun r) { return Interruptibility.ANY; }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        if (hands.getAsBoolean()) port.keep(r);
        return Status.RUNNING;
    }
}
