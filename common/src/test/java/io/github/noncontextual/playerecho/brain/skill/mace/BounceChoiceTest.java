package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.SituationTags;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 空中留下砸还是走：没有血量线，只看这一锤和挨的打哪个多（docs/MACE.md §4.4） */
class BounceChoiceTest {
    private final MaceSkillsTest f = new MaceSkillsTest();
    private final MaceAir air = new MaceAir(f.tiers).flightClear((a, b) -> true);

    BounceChoiceTest() {
        f.h.override("firework.mace", 0);
        f.h.override("airEscape.glide", 1);
        f.h.override("airEat.glide", 1);
        f.h.override("diveRedive.use", 0);
        f.h.override("chain.use", 1);
    }

    /** 换甲落下、砸中脚下的人、被风爆弹起；返回弹起那一 tick 后的阶段 */
    private String bounce(float hp, double foe, float armor, double blow) {
        var s = f.s;
        var t = s.target();
        f.falling();
        s.mace.elytraHotbar = 3;
        s.mace.chestHotbar = 4;
        s.mace.wearingElytra = s.self.gliding = true;
        s.mace.groundY = s.mace.targetGroundY = 0;
        s.self.pos = new Vec3(0, 4, 0);
        s.self.eye = new Vec3(0, 4.4, 0);
        t.pos = Vec3.ZERO;
        t.eye = new Vec3(0, 1.62, 0);
        t.dist = 3;
        var run = air.beginFromGlide(f.owner(), f.ctx);
        air.tick(run, f.ctx, f.out::add);
        s.tick++;
        s.mace.wearingElytra = s.self.gliding = false;
        air.tick(run, f.ctx, f.out::add);
        assertEquals("strike", air.phase());
        s.tick++;
        s.mace.rocketStock = s.mace.fireworks = 32;
        s.self.hp = hp;
        s.foeEhp = foe;
        t.armor = armor;
        t.toughness = armor > 0 ? 12 : 0;
        t.facingDot = 1;
        t.feltHit = (float) blow;
        t.swingInterval = 10;
        s.report.attack = Snapshot.Outcome.EXECUTED;
        s.report.hitEntity = true;
        s.report.hitId = t.id;
        s.self.vel = new Vec3(0, 1.2, 0);
        air.tick(run, f.ctx, f.out::add);
        return air.phase();
    }

    @Test
    void aHurtSoldierFliesOffWhenStayingCostsMoreThanTheNextSmash() {
        assertTrue(bounce(8, 40, 20, 4).startsWith("escape."), air.phase());
    }

    @Test
    void theSameHurtSoldierSmashesAgainWhenNobodyHitsBack() {
        assertEquals("aim.fall", bounce(8, 5, 0, .001));
    }

    /** 走掉就少打一个窗口 */
    @Test
    void aHealthyArmedSoldierStaysInAnEvenFight() {
        f.s.inv.bestMeleeDmg = 10;
        f.s.inv.heldDamage = 10;
        f.s.inv.bestMeleeCd = 12.5f;
        assertEquals("aim.fall", bounce(20, 40, 20, 4));
    }

    /** 需要层说走，手里这一锤更值就先砸；不值就走 */
    @Test
    void theStrikeInHandOutweighsASmallerReasonToLeave() {
        var s = f.s;
        f.falling();
        s.mace.elytraHotbar = 3;
        s.mace.groundY = s.mace.targetGroundY = 0;
        s.mace.rocketStock = s.mace.fireworks = 32;
        s.self.pos = new Vec3(0, 6, 0);
        s.self.eye = new Vec3(0, 7.62, 0);
        var t = s.target();
        t.pos = Vec3.ZERO;
        t.eye = new Vec3(0, 1.62, 0);
        t.dist = 6;
        s.mace.wearingElytra = s.self.gliding = true;
        air.beginFromGlide(f.owner(), f.ctx);
        s.mace.wearingElytra = s.self.gliding = false;
        s.needTags |= 1L << SituationTags.index("pressed");
        s.needValue[Need.FIGHT.ordinal()] = 0;
        s.needValue[Need.AVOID.ordinal()] = 1;
        assertFalse(air.escapes(s, f.h, Need.AVOID));
        s.needValue[Need.AVOID.ordinal()] = 1000;
        assertTrue(air.escapes(s, f.h, Need.AVOID));
    }
}
