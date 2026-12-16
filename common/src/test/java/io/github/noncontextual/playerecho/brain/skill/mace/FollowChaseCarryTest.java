package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.control.route.RouteParams;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.skill.Continuation;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.escape.AirEscape;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * follow_combat_1208 §2（Neon C5）：追敌赶路认领身体只有一处判断（chaseCarries），continues 与 SkillClaims CHASE_CARRY 同读；
 * 目标距离进代价（走到攻击距离的疾跑 tick 对比 RouteParams.SWITCH_DU），不再是 3.5 格硬阈值，也不再出现 continues 认领而 chaseCarries 不认的分歧
 */
class FollowChaseCarryTest {
    private final TierTable tiers = t -> ContentRegistry.get().skill("mace").tier(String.valueOf(t));
    private final ResolvedProfile h = io.github.noncontextual.playerecho.brain.assign.MaceDraw.draw(
            io.github.noncontextual.playerecho.brain.assign.HabitDraw.draw(ContentRegistry.get().unit("null", "commander"), Rng.seeded(7),
                    io.github.noncontextual.playerecho.brain.data.TierDistribution.skillSpec(ContentRegistry.get()), 7), Rng.seeded(8)).profile();
    private final FollowLift lift = new FollowLift(tiers, null).escape(AirEscape.flight((a, b) -> true).flightClear((a, b) -> true));
    private final Snapshot s = new Snapshot();

    FollowChaseCarryTest() {
        for (String atom : List.of("glide", "firework", "armorSwap", "quickSwap")) h.override("tier." + atom, 3);
        s.tick = 100;
        s.self.pos = new Vec3(0, 0, 0);
        s.self.eye = new Vec3(0, 1.62, 0);
        s.self.vel = new Vec3(0, 0, 0);
        s.self.onGround = true;
        s.self.hp = 20;
        s.mace.probed = s.mace.elytraUsable = s.mace.wearingElytra = true;
        s.mace.firework = 6;
        s.mace.fireworks = 64;
        s.mace.rocketStock = 64;
        s.mace.headroom = 40;
        s.inv.cursorEmpty = true;
        s.lift.wanted = s.lift.retryAllowed = s.lift.chase = true;
        s.lift.goal = new Vec3(40, 0, 0);
        s.lift.route = List.of();
    }

    private void target(double dist, boolean inReach) {
        Snapshot.EnemyView t = new Snapshot.EnemyView();
        t.pos = new Vec3(dist, 0, 0);
        t.dist = dist;
        t.visible = true;
        t.inReach = inReach;
        s.targets.clear();
        s.targets.add(t);
    }

    private Continuation continues() {
        return lift.continues(new SkillContext(s, null, null, h, null, Rng.seeded(3)));
    }

    /** 两条入口同一个答案；答案随距离连续代价翻转一次 */
    private void same(boolean expect, String why) {
        assertEquals(expect, lift.chaseCarries(s, h), why);
        assertEquals(expect ? Continuation.CARRIER : Continuation.NONE, continues(), why + "（continues 与 chaseCarries 一致）");
    }

    @Test
    void farTargetIsCarried() {
        target(12, false);
        same(true, "12 格：走过去要 " + (12 - Range.MELEE_REACH) * Primitives.SPRINT + " tick，超过换计划代价");
    }

    @Test
    void targetAtHandStaysWithTheFight() {
        target(3.4, false);
        same(false, "3.4 格：原 continues 在这里认领（不看距离），C5 的那一类");
        target(6, false);
        same(false, "6 格：原 chaseCarries 认领（> 3.5），走 3 格的收益不抵切换代价");
        target(20, true);
        same(false, "准星已在它身上：收益 0");
    }

    @Test
    void breakEvenFollowsTheSwitchCost() {
        double edge = Range.MELEE_REACH + RouteParams.SWITCH_DU / Primitives.SPRINT;
        target(edge - 0.05, false);
        same(false, "略低于盈亏点");
        target(edge + 0.05, false);
        same(true, "略高于盈亏点");
    }

    @Test
    void aTargetHighAboveIsNotAtHand() {
        target(Math.hypot(2, 7), false);
        s.targets.get(0).dy = 7;
        same(true, "水平 2 格、高 7 格（柱顶）：走不上去，直线 7.3 格不算近（he_chases_afar_enemy_with_items）");
    }

    @Test
    void noTargetKeepsChasingTheGoal() {
        s.targets.clear();
        same(true, "没有目标：追的是 M0 的终点，保持 continues 的现状");
    }

    @Test
    void notChasingNeverClaims() {
        target(30, false);
        s.lift.chase = false;
        assertFalse(lift.chaseCarries(s, h));
        assertEquals(Continuation.NONE, continues());
    }
}
