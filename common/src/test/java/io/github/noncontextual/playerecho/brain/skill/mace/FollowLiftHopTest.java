package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.DiveCut;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.escape.AirEscape;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 短程跳（作者 2026-11-17「很近的距离鞘翅都不用」，design/role_travel.md「2026-11-17 短程滑翔」）：没有烟花时纯滑翔的短程跳也能起飞；
 * 短程跳的控制只在纯滑翔够不着时放烟花；跟随航线烟花用完 / 鞘翅快坏了提前降落
 */
class FollowLiftHopTest {
    private final TierTable tiers = t -> ContentRegistry.get().skill("mace").tier(String.valueOf(t));
    private final ResolvedProfile h = io.github.noncontextual.playerecho.brain.assign.MaceDraw.draw(
            io.github.noncontextual.playerecho.brain.assign.HabitDraw.draw(ContentRegistry.get().unit("null", "commander"), Rng.seeded(7),
                    io.github.noncontextual.playerecho.brain.data.TierDistribution.skillSpec(ContentRegistry.get()), 7), Rng.seeded(8)).profile();
    private final Snapshot s = new Snapshot();

    FollowLiftHopTest() {
        for (String atom : List.of("glide", "firework", "armorSwap", "quickSwap")) h.override("tier." + atom, 3);
        h.override("travel.windLaunch", 0);
        s.tick = 100;
        s.self.pos = new Vec3(0, 0, 0);
        s.self.eye = new Vec3(0, 1.62, 0);
        s.self.vel = new Vec3(0, 0, 0);
        s.self.onGround = true;
        s.self.hp = 20;
        s.mace.probed = s.mace.elytraUsable = s.mace.wearingElytra = true;
        s.mace.firework = -1;
        s.mace.fireworks = 0;
        s.mace.rocketStock = 0;
        s.mace.chestHotbar = 2;
        s.mace.headroom = 40;
        s.mace.groundY = 0;
        s.inv.cursorEmpty = true;
        s.lift.wanted = s.lift.retryAllowed = s.lift.clear = true;
        s.lift.route = List.of(new Vec3(3, 0, 0), new Vec3(8, -2, 0), new Vec3(14, -4, 0));
        s.lift.goal = s.lift.route.getLast();
        s.lift.leader = new Vec3(16, -4, 0);
    }

    @Test void activeRouteAnswersOnlyForItsOwnTaskAndLetsHealUseAnAccessibleApple() {
        var lift = new FollowLift(tiers, null).escape(AirEscape.flight((a,b)->true).flightClear((a,b)->true));
        var run = new SkillRun(lift,null,Band.COMMAND,0,s.tick,null);
        s.lift.longFollow=true;
        s.lift.followLeader=new java.util.UUID(0,1);
        Object task=s.lift.taskKey=new Object();
        s.lift.route=List.of(new Vec3(24,10,0),new Vec3(80,0,0));
        s.lift.goal=s.lift.route.getLast();
        s.mace.elytraDurability=400;
        s.mace.firework=3;
        s.mace.fireworks=s.mace.rocketStock=12;
        h.override("tier.glide",2);
        h.override("airEscape.glide",1);
        h.override("airEat.glide",1);
        lift.tick(run,ctx(), intent->{});
        s.tick++;
        s.self.onGround=false;
        s.self.gliding=true;
        s.self.pos=new Vec3(0,4,0);
        lift.tick(run,ctx(), intent->{});
        s.tick++;
        assertEquals("route",lift.state());
        var enemy=new Snapshot.EnemyView();
        enemy.visible=true;
        enemy.pos=new Vec3(4,0,0);
        s.targets.add(enemy);
        s.need=Need.FIGHT;
        s.needTags=1L << io.github.noncontextual.playerecho.brain.core.Situations.id("pressed");
        s.lift.routeClear=false;
        s.self.hp=8;
        assertTrue(lift.routeCanRespond(s,h,Need.AVOID), "the blocked follow course has an open escape course");
        assertFalse(lift.routeCanRespond(s,h,Need.HEAL));
        s.inv.slots.put(ItemIds.HEAL_ENCHANTED,4);
        assertTrue(lift.routeCanRespond(s,h,Need.HEAL));
        s.lift.taskKey=new Object();
        assertFalse(lift.routeCanRespond(s,h,Need.AVOID));
        s.lift.taskKey=task;
        s.need=Need.AVOID;
        assertTrue(lift.willEscape(s,h));
        lift.tick(run,ctx(), intent->{});
        assertTrue(lift.escaping(), "the existing source turned before processing the blocked follow course");
        s.tick++;
        s.mace.rocketStock=0;
        s.self.fireworkBoostLeft=0;
        assertTrue(lift.routeCanRespond(s,h,Need.AVOID), "ongoing escape does not require a new launch");
        s.inv.slots.clear();
        assertFalse(lift.routeCanRespond(s,h,Need.HEAL));
        lift.revoke();
        assertFalse(lift.routeCanRespond(s,h,Need.AVOID));
    }

    private SkillContext ctx() {
        return new SkillContext(s, null, null, h, null, Rng.seeded(3));
    }

    @Test void noRocketsNeedsAGlideOnlyHop() {
        assertNull(FollowLift.method(s, s.lift.goal), "no rockets and not a glide-only hop: no elytra take-off (old rule)");
        s.lift.hop = s.lift.glideOnly = true;
        assertEquals(FollowLift.Method.ELYTRA, FollowLift.method(s, s.lift.goal), "glide-only hop: wings alone are enough");
        var lift = new FollowLift(tiers, null).escape(AirEscape.flight((a, b) -> true).flightClear((a, b) -> true));
        assertTrue(lift.startable(s, h), "startable without firework tier/rockets on a glide-only hop");
    }

    @Test void hopWaitsForAttachmentAndKeepsTheSubmittedRocketLifetime() {
        s.lift.hop = true;
        s.lift.route = List.of(new Vec3(3, 1, 0), new Vec3(16, 0, 0));
        s.lift.goal = s.lift.route.getLast();
        s.mace.firework = 3;
        s.mace.fireworkFlight = 3;
        s.mace.fireworkLow = 4;
        s.mace.fireworkLowFlight = 1;
        s.mace.fireworks = s.mace.rocketStock = 2;
        var events = new ArrayList<String>();
        var lift = new FollowLift(tiers, new FollowLift.Listener() {
            public void event(String e, Snapshot q) { if (e.startsWith("hop dist=")) events.add(e); }
        }).glideClear((a, b, m) -> true).escape(AirEscape.flight((a, b) -> true).flightClear((a, b) -> true));
        var r = new SkillRun(lift, null, Band.COMMAND, 0, s.tick, null);
        lift.tick(r, ctx(), i -> {});
        s.self.onGround = false;
        s.self.gliding = true;
        s.self.pos = new Vec3(.6, 1.2, 0);
        s.self.vel = new Vec3(.26, 0, 0);
        s.self.yaw = -90;
        s.self.pitch = -6;
        s.tick++;
        lift.tick(r, ctx(), i -> {});
        assertTrue(lift.fireworkRequest.pending(), events.toString());
        s.mace.fireworkLow = -1;
        s.mace.fireworks = s.mace.rocketStock = 1;
        s.tick++;
        lift.tick(r, ctx(), i -> {});
        assertTrue(events.getLast().contains(" boost=0 ") && events.getLast().contains(" fire=false "), events.toString());
        s.self.fireworkBoostLeft = 1;
        s.tick++;
        lift.tick(r, ctx(), i -> {});
        assertFalse(lift.fireworkRequest.pending());
        assertTrue(events.getLast().contains(" boost=19 "), events.toString());
        s.self.fireworkBoostLeft = 0;
        s.mace.firework = -1;
        s.tick++;
        lift.tick(r, ctx(), i -> {});
        s.self.fireworkBoostLeft = 1;
        s.tick++;
        lift.tick(r, ctx(), i -> {});
        assertTrue(events.getLast().contains(" boost=1 "), events.toString());
        assertEquals(1, lift.fireworkRequest.submission());
    }

    @Test void glideOnlyHopLaunchesAndNeverFires() {
        s.lift.hop = s.lift.glideOnly = true;
        var events = new ArrayList<String>();
        var lift = new FollowLift(tiers, new FollowLift.Listener() {
            public void event(String e, Snapshot q) { events.add(e); }
        }).escape(AirEscape.flight((a, b) -> true).flightClear((a, b) -> true));
        // 开阔地形：落点那一层（y −4，x ≥ 10）以外都空
        lift.glideClear((a, b, m) -> Math.min(a.y(), b.y()) - m >= -4 || Math.max(a.x(), b.x()) + 0.3 + m < 10);
        SkillRun r = new SkillRun(lift, null, Band.COMMAND, 0, s.tick, null);
        List<Intent> out = new ArrayList<>();
        lift.tick(r, ctx(), out::add);
        assertTrue(lift.bodyActive() && lift.hopping(), "take-off started as a hop: " + events);
        // 已在空中滑翔：推演够得着落点，这一 tick 不放烟花
        s.self.onGround = false; s.self.gliding = true; s.self.pos = new Vec3(1, 0.8, 0); s.self.vel = new Vec3(0.3, -0.05, 0);
        s.self.yaw = (float) io.github.noncontextual.playerecho.brain.core.Ballistics.yawTo(1, 0);
        for (int i = 0; i < 6; i++) {
            s.tick++; out.clear();
            lift.tick(r, ctx(), out::add);
            assertFalse(events.stream().anyMatch(e -> e.startsWith("rocket")), "pure glide hop never fires: " + events);
            double pitch = out.stream().filter(it -> it.has(Channel.LOOK)).findFirst().map(it -> {
                var aim = (io.github.noncontextual.playerecho.brain.core.Aim) it.get(Channel.LOOK);
                return io.github.noncontextual.playerecho.brain.core.Ballistics.pitchTo(aim.at().x() - s.self.eye.x(), aim.at().y() - s.self.eye.y(), aim.at().z() - s.self.eye.z());
            }).orElse(Double.NaN);
            assertTrue(Double.isFinite(pitch) && pitch > -30 && pitch < 50, "hop steers toward the lower landing, pitch " + pitch);
        }
        assertTrue(events.stream().anyMatch(e -> e.startsWith("hop ")), "hop controller ran: " + events);
    }

    /**
     * 落脚区（作者 11-17）：短程跳换胸甲后的落点离对岸沿口（x 10）至少 1.5 格、往回 1.5 格与往前 0.6 格都有地 → 换（录像场景 1 着地都过对岸沿口 3.2 格以上）；
     * 落点那个盒子只压着台边、或离沿口不到 1.5 格 → 不换（11-17 ac_flight_bridge_2_ledge 实测压边那次掉下台子 14 格）。
     * 从 (x, 高 1.2)、速度 (0.5, −0.2) 自由落体 4 tick 落地，水平走 1.746
     */
    @Test void zoneCutNeedsFootingAlongTheDrop() {
        assertTrue(zoneCutAt(9.854, 0, at -> true), "drop ~11.6, 1.6 past the far lip at x 10: swap to the chestplate");
        assertFalse(zoneCutAt(9.154, 0, at -> true), "drop ~10.9: only 0.9 past the far lip");
        assertFalse(zoneCutAt(8.004, 0, at -> true), "drop ~9.75: its 0.6 box only grazes the edge at x 10, no footing behind it");
    }

    /** 判「有地」的 glideClear 碰到岩浆也不通：落点前方 0.6 格那一处脚下 / 身体是危险方块（x ≥ 11.9 是岩浆）就不换 */
    @Test void zoneCutRefusesLavaBesideTheDrop() {
        assertFalse(zoneCutAt(9.854, 0, at -> at.x() + 0.3 < 11.9), "the footing 0.6 beyond the drop touches lava");
        assertFalse(zoneCutAt(9.854, 0, at -> false), "host says no spot is safe");
    }

    /** 烟花还在推也换（换甲那一 tick 滑翔标志清掉，烟花只在滑翔时推） */
    @Test void zoneCutDuringABoost() {
        assertTrue(zoneCutAt(9.854, 1, at -> true), "a rocket still attached does not hold the swap back");
    }

    private boolean zoneCutAt(double x, int boost, java.util.function.Predicate<Vec3> footSafe) {
        s.lift.hop = s.lift.glideOnly = true;
        s.lift.route = List.of(new Vec3(3, 0, 0), new Vec3(8, -2, 0), new Vec3(12, -4, 0));
        s.lift.goal = s.lift.route.getLast();
        s.self.onGround = true; s.self.gliding = false; s.self.pos = new Vec3(0, 0, 0); s.self.vel = new Vec3(0, 0, 0);
        var events = new ArrayList<String>();
        var lift = new FollowLift(tiers, new FollowLift.Listener() {
            public void event(String e, Snapshot q) { events.add(e); }
        }).escape(AirEscape.flight((a, b) -> true).flightClear((a, b) -> true));
        // 落点那一层 y −4，x ≥ 10 是地，x < 10 是坑
        lift.glideClear((a, b, m) -> Math.min(a.y(), b.y()) - m >= -4 || Math.max(a.x(), b.x()) + 0.3 + m < 10)
                .footing(at -> new DiveCut.Footing(footSafe.test(at), new DiveCut.Support("test", List.of(new DiveCut.Top(10, 100, -10, 10, -4)))));
        SkillRun r = new SkillRun(lift, null, Band.COMMAND, 0, s.tick, null);
        List<Intent> out = new ArrayList<>();
        lift.tick(r, ctx(), out::add);
        assertTrue(lift.hopping(), "hop started: " + events);
        s.self.onGround = false; s.self.gliding = true; s.self.pos = new Vec3(x, -2.8, 0); s.self.vel = new Vec3(0.5, -0.2, 0);
        s.self.fireworkBoostLeft = boost;
        s.self.yaw = (float) io.github.noncontextual.playerecho.brain.core.Ballistics.yawTo(1, 0);
        s.tick++; out.clear();
        lift.tick(r, ctx(), out::add);
        return events.stream().anyMatch(e -> e.startsWith("hop zone cut"));
    }

    /** 录像场景 1：第一次换甲 7/7 在上升或平飞中（竖直 −0.04…+0.75）。短程跳上升中也判落点；换完占住空中段（cutFalling），空中恢复不接管 */
    @Test void zoneCutWhileRisingHoldsTheAirLeg() {
        s.lift.hop = s.lift.glideOnly = true;
        s.lift.route = List.of(new Vec3(3, 0, 0), new Vec3(8, -2, 0), new Vec3(12, -4, 0));
        s.lift.goal = s.lift.route.getLast();
        var events = new ArrayList<String>();
        var lift = new FollowLift(tiers, new FollowLift.Listener() {
            public void event(String e, Snapshot q) { events.add(e); }
        }).escape(AirEscape.flight((a, b) -> true).flightClear((a, b) -> true));
        lift.glideClear((a, b, m) -> Math.min(a.y(), b.y()) - m >= -4 || Math.max(a.x(), b.x()) + 0.3 + m < 10)
                .footing(at -> new DiveCut.Footing(true, new DiveCut.Support("test", List.of(new DiveCut.Top(10, 100, -10, 10, -4)))));
        SkillRun r = new SkillRun(lift, null, Band.COMMAND, 0, s.tick, null);
        List<Intent> out = new ArrayList<>();
        lift.tick(r, ctx(), out::add);
        // 高出落点那一层 1.2、往上 0.3、水平 1.2：落点约在 x 12.3（对岸沿口 x 10 后 2.3）
        s.self.onGround = false; s.self.gliding = true; s.self.pos = new Vec3(3.5, -2.8, 0); s.self.vel = new Vec3(1.2, 0.3, 0);
        s.self.yaw = (float) io.github.noncontextual.playerecho.brain.core.Ballistics.yawTo(1, 0);
        s.tick++; out.clear();
        lift.tick(r, ctx(), out::add);
        assertTrue(events.stream().anyMatch(e -> e.startsWith("hop zone cut")), "rising hop swaps to the chestplate: " + events);
        assertTrue(lift.cutFalling(), "the fall after the swap holds the air leg");
        // 下一 tick：落点还在对岸有地处
        s.self.gliding = false; s.self.pos = new Vec3(4.7, -2.5, 0); s.self.vel = new Vec3(1.09, 0.22, 0);
        s.tick++; out.clear();
        lift.tick(r, ctx(), out::add);
        assertTrue(lift.cutFalling(), "landing still safe: " + events);
        // 宿主说落脚处都不安全了：放手（空中恢复可以接管）
        lift.footSafe(at -> false);
        s.self.pos = new Vec3(5.8, -2.3, 0); s.self.vel = new Vec3(0.99, 0.14, 0);
        s.tick++; out.clear();
        lift.tick(r, ctx(), out::add);
        assertFalse(lift.cutFalling(), "landing no longer safe: recovery may take over");
    }

    /** 录像 14/14 疾跑起跳、12/14 跳顶开翼：地上疾跑朝落点跑，沿口在 1 格内起跳；往上时不按跳，到跳顶再按 */
    @Test void sprintJumpTakeOffOpensAtTheTop() {
        s.lift.hop = s.lift.glideOnly = true;
        s.self.food = 20;
        var events = new ArrayList<String>();
        var lift = new FollowLift(tiers, new FollowLift.Listener() {
            public void event(String e, Snapshot q) { events.add(e); }
        }).escape(AirEscape.flight((a, b) -> true).flightClear((a, b) -> true));
        // 地面 y 0 到 x 1.0 为止，之后是坑
        lift.glideClear((a, b, m) -> Math.min(a.y(), b.y()) - m >= 0 || Math.min(a.x(), b.x()) - 0.3 - m >= 1.0);
        SkillRun r = new SkillRun(lift, null, Band.COMMAND, 0, s.tick, null);
        List<Intent> out = new ArrayList<>();
        s.self.pos = new Vec3(-1.5, 0, 0);
        s.self.yaw = (float) io.github.noncontextual.playerecho.brain.core.Ballistics.yawTo(1, 0);
        lift.tick(r, ctx(), out::add);
        assertTrue(keyOf(out, Channel.SPRINT) && !keyOf(out, Channel.JUMP), "runs up sprinting, lip 2.5 away: no jump yet " + events);
        s.self.pos = new Vec3(0.1, 0, 0); s.tick++; out.clear();
        lift.tick(r, ctx(), out::add);
        assertTrue(keyOf(out, Channel.JUMP) && keyOf(out, Channel.SPRINT), "lip within 1 block: sprint-jump " + events);
        s.self.onGround = false; s.self.pos = new Vec3(0.6, 0.75, 0); s.self.vel = new Vec3(0.3, 0.25, 0); s.tick++; out.clear();
        lift.tick(r, ctx(), out::add);
        assertFalse(keyOf(out, Channel.JUMP), "still rising: no jump");
        s.self.pos = new Vec3(1.5, 1.25, 0); s.self.vel = new Vec3(0.29, 0.0, 0); s.tick++; out.clear();
        lift.tick(r, ctx(), out::add);
        assertTrue(keyOf(out, Channel.JUMP), "top of the jump: press to open " + events);
    }

    private static boolean keyOf(List<Intent> out, Channel c) {
        return out.stream().filter(it -> it.has(c)).anyMatch(it -> Boolean.TRUE.equals(it.get(c)));
    }

    @Test void lowSupplyLandsEarly() {
        s.mace.firework = -1; s.mace.rocketStock = 0; s.self.fireworkBoostLeft = 0;
        assertTrue(FollowLift.lowSupply(s), "no rockets anywhere and none pushing");
        s.self.fireworkBoostLeft = 1;
        assertFalse(FollowLift.lowSupply(s), "the last one is still pushing");
        s.self.fireworkBoostLeft = 0; s.mace.firework = 4; s.mace.fireworks = 3;
        assertFalse(FollowLift.lowSupply(s));
        s.mace.elytraDurability = 0.05;
        assertTrue(FollowLift.lowSupply(s), "elytra about to break");
    }
}
