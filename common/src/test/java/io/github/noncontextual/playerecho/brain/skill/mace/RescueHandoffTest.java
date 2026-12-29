package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.skill.mobility.Descend;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * design/fall_rescue.md §5 让位：失足自救（Descend）与空中恢复（AirRecovery）在同一份快照上每 tick 都跑（宿主的接法：handoff + airRecoveryRunning）。
 * 走下 20 格的平台，前 5 tick 探针还没判失足（已摔 &lt; 1.3 格）
 */
class RescueHandoffTest {
    private final MaceSkillsTest f = new MaceSkillsTest();
    private final Snapshot s = f.s;
    private final List<Intent> airOut = new ArrayList<>();
    private boolean enabled = true;
    private final Descend descend = new Descend(t -> ContentRegistry.get().skill("descend").tier(String.valueOf(t)), null, null).rescues(() -> enabled);
    private final AirRecovery air = new AirRecovery(f.tiers, () -> false);
    private final SkillContext dc = new SkillContext(s, null, null, f.h, Purpose.DESCEND, Rng.seeded(2));
    private final SkillRun dm = new SkillRun(descend, Purpose.DESCEND, Band.ESCAPE, 0, 0, null);
    private final SkillRun am = f.owner();

    RescueHandoffTest() {
        descend.rescueYieldsToAirRecovery(io.github.noncontextual.playerecho.brain.SkillClaims.Item.AIR_RECOVERY_GEAR.has).airRecoveryRunning(air::owned);
        air.handoff(new AirRecovery.Handoff() {
            public io.github.noncontextual.playerecho.brain.skill.flight.Recovery.Method call(Snapshot q) {return descend.rescueMove.airCall(q);}
            public void answer(Snapshot q, boolean took) {descend.rescueMove.airAnswer(q, took);}
        });
        f.h.override("tier.place", 3);
        f.h.override("tier.windThrow", 3);
        s.targets.clear();
        s.self.hp = 20;
        s.self.onGround = false;
        s.self.inWater = false;
        s.self.gliding = false;
        s.self.pos = new Vec3(0.5, 20, 0.5);
        s.self.vel = new Vec3(0.2, 0, 0);
        s.self.fallDistance = 0;
        s.mace.probed = true;
        s.mace.groundY = 0;
        s.mace.protection = 0;
        s.mace.elytraHotbar = -1;
        s.mace.wearingElytra = false;
        s.descend.groundY = 0;
        s.descend.waterAllowed = true;
        s.descend.cushions.put(ItemIds.WATER_BUCKET, io.github.noncontextual.playerecho.brain.core.FallModel.Cushion.WATER);
        s.descend.cushions.put(ItemIds.WIND, io.github.noncontextual.playerecho.brain.core.FallModel.Cushion.BLAST);
        s.descend.protection = 0;
    }

    private void wind(int count) {
        s.inv.slots.put(ItemIds.WIND, 6);
        s.inv.counts.put(ItemIds.WIND, count);
        s.mace.wind = 6;
    }

    /** 一 tick：原版自由落体推一步、探针字段跟着填，两个技能各跑一次；返回空中恢复这一 tick 有没有右键风弹 */
    private boolean step(int t) {
        s.tick = t;
        double vy = (s.self.vel.y() - 0.08) * 0.98;
        s.self.vel = new Vec3(0.2, vy, 0);
        s.self.pos = s.self.pos.add(new Vec3(0, vy, 0));
        s.self.eye = s.self.pos.add(new Vec3(0, 1.62, 0));
        s.self.fallDistance -= vy;
        var d = s.descend;
        d.falling = s.self.fallDistance >= 1.3;
        d.probed = d.falling;
        d.fallDistance = s.self.fallDistance + s.self.pos.y();
        d.fallDamage = Math.max(0, Math.floor(d.fallDistance - 3));
        descend.tick(dm, dc, x -> {});
        airOut.clear();
        air.tick(am, f.ctx, airOut::add);
        return airOut.stream().anyMatch(i -> ItemIds.WIND.equals(i.get(Channel.HOTBAR)) && i.get(Channel.MOUSE_R) == Button.CLICK);
    }

    /** 水桶 + 最后一颗风弹：空中恢复不抢跑（前几 tick 它要等失足自救选），效用选水桶，风弹留着 */
    @Test
    void airRecoveryWaitsAndWaterWins() {
        s.inv.slots.put(ItemIds.WATER_BUCKET, 7);
        wind(1);
        for (int t = 1; t <= 17; t++) {
            assertFalse(step(t), "tick " + t + ": the last wind charge is not thrown");
            assertFalse(air.active(), "tick " + t + ": air recovery must not start");
        }
        assertEquals(Descend.Method.WATER, descend.method());
    }

    /** 风弹带满：效用选风弹、交给空中恢复；它接了以后失足自救不再自己做（不两边同时扔） */
    @Test
    void chosenWindIsDoneByAirRecoveryOnly() {
        wind(64);
        boolean airStarted = false;
        for (int t = 1; t <= 17; t++) {
            step(t);
            airStarted |= air.active();
            if (airStarted) assertFalse(descend.active(), "tick " + t + ": Descend must not throw a second charge");
        }
        assertTrue(airStarted, "air recovery took the handed-over wind charge");
    }

    /** 空中恢复已经在做（失足自救当时关着）：失足自救打开后也不另选、不接手 */
    @Test
    void runningAirRecoveryIsNotDoubled() {
        s.inv.slots.put(ItemIds.WATER_BUCKET, 7);
        wind(64);
        enabled = false;
        for (int t = 1; t <= 3; t++) step(t);
        assertTrue(air.active(), "with the rescue off, air recovery starts on its own");
        enabled = true;
        for (int t = 4; t <= 17; t++) {
            step(t);
            assertFalse(descend.active(), "tick " + t);
        }
    }
}
