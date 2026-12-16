package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;

/**
 * 防连击（pvp_skills_0806.md §4，参考 VexBot ComboBreakController + BunnyHopController），只写 JUMP，珍珠交给现有珍珠逃生。
 * <ul>
 * <li>连续挨打（快照 hitsInRow，自己挨的打）≥ jumpAt 时给一次起跳机会；每个连击数只给一次，多挨一下再给一次。机会给出后按连跳节奏等：
 *     被击飞在空中就等落地，落地后（或给机会时已在地上）均匀等 0..hopDelayMax tick 再跳，每个周期以 hopSkip 跳过这一跳、重掷间隔
 *     （真人节奏不是失误，档 3 也保留）。跳完冷却 jumpCooldown；等了 armTicks 还没跳成就作废；自己打中对方（hitsInRow 清零）也作废。</li>
 * <li>≥ pearlAt 时向珍珠逃生申请扔一发拉开（每个连击数一次）；逃生接下了就不跳（站在地上扔，跳起来会打乱它），冷却 pearlCooldown。</li>
 * <li>距上次挨打超过 chainFresh tick 算这串连击断了，不再给新机会（已给出的照等）。</li>
 * </ul>
 * 与 JumpReset 分工：JumpReset 按对手的出手节奏在挨打之前预判起跳卸力；本反射在已经被连上之后起跳打断连击。两者都在有看得见的目标时起跳，
 * 不看在做哪个需要（作者 Q4：含只自卫还手、边吃边挨打；S2a 前只在旧近战入口跑了的 tick），同一 tick 都要跳时一起按空格。
 * 状态在实例里（每兵一个实例）。
 */
public final class ComboBreak extends Reflex {
    /** 珍珠逃生入口：能接下（有珍珠不冷却、落地扛得住、附近看得见敌人）返回 true，下一 tick 由逃生挂载扔一发拉开 */
    public interface Pearl {
        boolean request(Snapshot s, HabitView h);
    }

    private final Pearl pearl;
    private int jumpCd, pearlCd;
    /** 已给过起跳 / 珍珠机会的连击数 */
    private int jumpGiven, pearlGiven, priorHits;
    private long lastHit = Long.MIN_VALUE / 2;
    /** 起跳机会给出的 tick；没有待跳为 −1 */
    private long armedAt = -1;
    /** 连跳节奏：本周期落地后要等的 tick、已在地上的 tick、本周期跳过；上一 tick 不在地上 */
    private int hopDelay, groundTicks;
    private boolean skipHop, drawn, airborne = true;
    private int jumps, pearls, skips;

    public ComboBreak(Pearl pearl) {
        this.pearl = pearl;
    }

    @Override
    public String id() {
        return "comboBreak";
    }

    /** 申请起跳次数、珍珠逃生接下次数、跳过的周期数（单元、GameTest） */
    public int jumps() {
        return jumps;
    }

    public int pearls() {
        return pearls;
    }

    public int skips() {
        return skips;
    }

    /** 有待跳的机会（单元） */
    boolean armed() {
        return armedAt >= 0;
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        Snapshot.SelfView self = c.self();
        if (jumpCd > 0) jumpCd--;
        if (pearlCd > 0) pearlCd--;
        int hits = self.hitsInRow;
        if (hits > priorHits) lastHit = s.tick;
        priorHits = hits;
        int jumpAt = (int) num(c.prof, id(), "jumpAt");
        boolean grounded = self.onGround && !self.inWater && !self.climbing && !self.vehicle && !self.gliding;
        if (hits < jumpAt) {
            // 连击断了（自己打中对方清零）：机会作废
            jumpGiven = pearlGiven = 0;
            armedAt = -1;
        } else if (s.tick - lastHit <= num(c.prof, id(), "chainFresh")) {
            if (hits >= num(c.prof, id(), "pearlAt") && hits != pearlGiven && pearlCd == 0) {
                pearlGiven = hits;
                if (pearl != null && pearl.request(s, c.habit)) {
                    pearls++;
                    pearlCd = (int) num(c.prof, id(), "pearlCooldown");
                    armedAt = -1;
                    jumpGiven = hits;
                }
            }
            if (hits != jumpGiven && jumpCd == 0) {
                jumpGiven = hits;
                armedAt = s.tick;
                // 给机会时已在地上：从这一 tick 起开一个周期
                if (grounded) restart();
            }
        }
        if (armedAt >= 0 && s.tick - armedAt > num(c.prof, id(), "armTicks")) armedAt = -1;
        if (!grounded) {
            airborne = true;
            return Status.RUNNING;
        }
        if (airborne) {
            airborne = false;
            restart();
        }
        // 没有待跳时不掷签（不动这名兵的战斗随机流）
        if (armedAt < 0) {
            groundTicks++;
            return Status.RUNNING;
        }
        if (!drawn) draw(c);
        if (groundTicks++ < hopDelay) return Status.RUNNING;
        // 受击那一 tick 不跳：击退已经给了速度，下一 tick 多半已离地，按了也是空按
        Snapshot.EnemyView t = s.target();
        if (t == null || !t.visible || self.usingItem || self.freshHit) return Status.RUNNING;
        if (skipHop) {
            skips++;
            restart();
            return Status.RUNNING;
        }
        out.submit(Intent.of(r).put(Channel.JUMP, true));
        jumps++;
        armedAt = -1;
        jumpCd = (int) num(c.prof, id(), "jumpCooldown");
        return Status.RUNNING;
    }

    /** 从这一 tick 起开一个连跳周期（间隔与跳过到有待跳时再掷） */
    private void restart() {
        groundTicks = 0;
        drawn = false;
    }

    /** 掷本周期：间隔 0..hopDelayMax 均匀取整，以 hopSkip 跳过这一跳 */
    private void draw(SkillContext c) {
        drawn = true;
        hopDelay = c.rng.nextInt((int) num(c.prof, id(), "hopDelayMax") + 1);
        skipHop = c.rng.nextDouble() < num(c.prof, id(), "hopSkip");
    }
}
