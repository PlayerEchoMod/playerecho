package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.MaceView;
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

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * hotbar_v2 §1 §2 迁移补漏（作者 11-07「那为啥喷完药没换回来？」）：跟随起飞的推进烟花 / 鞘翅只在背包主区时照样可行，FollowLift 报招式物品，
 * Brain 统一前奏取上快捷栏后起飞；空中不取。改前 method() 只认快捷栏，_________ 出生喷药把烟花换进背包后一路走路（acc089）
 */
class FollowLiftPackGearTest {
    private final TierTable tiers = t -> ContentRegistry.get().skill("mace").tier(String.valueOf(t));
    private final ResolvedProfile h = io.github.noncontextual.playerecho.brain.assign.MaceDraw.draw(
            io.github.noncontextual.playerecho.brain.assign.HabitDraw.draw(ContentRegistry.get().unit("null", "commander"), Rng.seeded(7),
                    io.github.noncontextual.playerecho.brain.data.TierDistribution.skillSpec(ContentRegistry.get()), 7), Rng.seeded(8)).profile();
    private final FollowLift lift = new FollowLift(tiers, null).escape(AirEscape.flight((a, b) -> true).flightClear((a, b) -> true));
    private final Snapshot s = new Snapshot();

    FollowLiftPackGearTest() {
        for (String atom : List.of("glide", "firework", "armorSwap", "quickSwap")) h.override("tier." + atom, 3);
        s.tick = 100;
        s.self.pos = new Vec3(0, 0, 0);
        s.self.eye = new Vec3(0, 1.62, 0);
        s.self.vel = new Vec3(0, 0, 0);
        s.self.onGround = true;
        s.self.hp = 20;
        s.mace.probed = s.mace.elytraUsable = s.mace.wearingElytra = true;
        s.mace.firework = -1;
        s.mace.fireworks = 0;
        s.mace.rocketStock = 64;
        s.mace.headroom = 40;
        s.mace.groundY = 0;
        s.inv.cursorEmpty = true;
        s.inv.packSlots.put(ItemIds.FLIGHT_ROCKET, 20);
        s.lift.wanted = true;
        s.lift.goal = s.lift.leader = new Vec3(60, 0, 0);
        s.lift.route = List.of();
    }

    private SkillContext ctx() {
        return new SkillContext(s, null, null, h, null, Rng.seeded(3));
    }

    @Test
    void rocketsOnlyInThePackAreFetchedThenTheFlightStarts() {
        assertEquals(FollowLift.Method.ELYTRA, FollowLift.method(s, s.lift.goal), "rockets in the pack keep the elytra flight feasible on the ground");
        assertEquals(ItemIds.FLIGHT_ROCKET, lift.moveItem(ctx()), "the lift reports its rockets for the Brain prelude");
        SkillRun r = new SkillRun(lift, null, Band.COMMAND, 0, s.tick, null);
        // 前奏取物退避的那一 tick 技能照跑：道具还在背包就不起飞
        lift.tick(r, ctx(), i -> {});
        assertFalse(lift.bodyActive(), "no launch while the rockets are still in the pack");
        // 前奏取完：烟花到了快捷栏 6
        s.inv.packSlots.remove(ItemIds.FLIGHT_ROCKET);
        s.mace.firework = 6;
        s.mace.fireworks = 64;
        s.tick++;
        assertNull(lift.moveItem(ctx()), "fetched: nothing left to move");
        lift.tick(r, ctx(), i -> {});
        assertTrue(lift.bodyActive(), "with the fetched rockets the follow flight starts");
    }

    @Test
    void elytraOnlyInThePackIsFetchedAfterTheRockets() {
        s.mace.wearingElytra = false;
        s.inv.packSlots.put(ItemIds.GLIDER, 9);
        assertEquals(ItemIds.FLIGHT_ROCKET, lift.moveItem(ctx()), "rockets first");
        s.inv.packSlots.remove(ItemIds.FLIGHT_ROCKET);
        s.mace.firework = 6;
        s.mace.fireworks = 64;
        assertEquals(ItemIds.GLIDER, lift.moveItem(ctx()), "then the elytra (the existing hotbar path puts it on)");
    }

    @Test
    void packGearIsNotUsableInTheAir() {
        s.self.onGround = false;
        s.self.gliding = true;
        assertNull(FollowLift.method(s, s.lift.goal), "no fetching mid-air: hotbar-only as before");
        assertNull(FollowLift.gearToFetch(s));
    }
}
