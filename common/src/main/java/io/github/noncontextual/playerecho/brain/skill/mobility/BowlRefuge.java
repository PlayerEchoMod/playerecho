package io.github.noncontextual.playerecho.brain.skill.mobility;

import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Steer;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;

import java.util.Set;

/**
 * 龙来时站返回门基岩碗内侧（design/end_campaign.md §2.4）：探针给出碗内要站的格（DescendView.bowlSpot）时，看到后等 REACT tick 起
 * 只接管走路的几个通道（MOVE_PLANAR / SPRINT / JUMP / SNEAK），按世界方向挪（Steer，输入层照常拦悬崖），不疾跑、不跳、不潜行（从碗沿往里是下一格，
 * 潜行会被边截住），走进那一格站住；视角、攻击、换格照旧由近战 / 命令段给，够得着龙就照打（AI 助手 11-01）。挂在 ESCAPE、Descend 之后（虚空自救优先）
 */
public final class BowlRefuge implements Skill {
    private static final Range NONE = new Range(0, 0);
    /** 看到龙来到走进碗的反应（tick，U{lo..hi}，AI 助手代定：判断性反应约 0.2–0.5 s） */
    static final int REACT_LO = 4, REACT_HI = 10;
    /** 离格中心多近算站到了（格） */
    static final double ARRIVE = 0.3;

    /** 关掉时不接管。默认关（AI 助手 11-01：1 格宽桥上挪不动、冲撞场景开关无差别，end_campaign §2.4 状态行，待重做）；AC-END-15 按场景自己开关 */
    public static volatile boolean ENABLED = false;

    private long seenAt = -1;
    private int react;
    private boolean active;
    /** 测量用：这一 tick 接管了 */
    public boolean active() {
        return active;
    }

    @Override
    public String id() {
        return "bowlRefuge";
    }

    @Override
    public Set<Purpose> purposes() {
        return Set.of();
    }

    @Override
    public boolean ready(SkillContext c) {
        return c.snap.descend.bowlSpot != null;
    }

    @Override
    public double suitability(SkillContext c) {
        return 1;
    }

    @Override
    public Range effectiveRange(SkillContext c) {
        return NONE;
    }

    @Override
    public boolean countsForNear() {
        return false;
    }

    @Override
    public SkillRun start(SkillContext c) {
        throw new UnsupportedOperationException("BowlRefuge is mounted, not started");
    }

    @Override
    public Interruptibility interruptibility(SkillRun r) {
        return Interruptibility.ANY;
    }

    @Override
    public Status tick(SkillRun mount, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        Vec3 at = s.descend.bowlSpot;
        active = false;
        if (at == null || !ENABLED) {
            seenAt = -1;
            return Status.RUNNING;
        }
        if (seenAt < 0) {
            seenAt = s.tick;
            react = REACT_LO + (int) Math.floor(c.rng.nextDouble() * (REACT_HI - REACT_LO + 1));
        }
        if (s.tick - seenAt < react || s.self.gliding || s.self.vehicle) return Status.RUNNING;
        active = true;
        double dx = at.x() - s.self.pos.x(), dz = at.z() - s.self.pos.z();
        // 只申请移动通道：视角与出手照旧归近战段，够得着龙就照打（AI 助手 11-01）
        Object move = Math.hypot(dx, dz) <= ARRIVE ? Move.NONE : new Steer(dx, dz);
        // 各通道单独一捆：反射（跳跃卸力抢 JUMP 等）拿走其中一个时不连带走路一起被拒
        out.submit(Intent.of(mount).put(Channel.MOVE_PLANAR, move));
        out.submit(Intent.of(mount).put(Channel.SPRINT, false));
        out.submit(Intent.of(mount).put(Channel.JUMP, false));
        out.submit(Intent.of(mount).put(Channel.SNEAK, false));
        return Status.RUNNING;
    }
}
