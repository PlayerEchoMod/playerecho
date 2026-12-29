package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.control.BucketReturn;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.core.Snapshot.BuffView.Bottle;
import io.github.noncontextual.playerecho.brain.core.Snapshot.BuffView.Dose;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.skill.ActionBook;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.sustain.Douse;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 药水和倒岩浆、倒水谁也不认识谁，只读同一份身体属性：换了身体，已有动作的分数自己变 */
class SplashValueTest {
    private static final Bottle FIRE_RES = Bottle.of(new Dose(3600, 0, 0, 0, 0, 0, true));
    private static final PlaceProbe FLAT = new PlaceProbe() {
        public int cell(int x, int y, int z) { return EMPTY; }
        public Vec3 face(int x, int y, int z, Vec3 eye) { return new Vec3(x + 0.5, y, z + 0.5); }
        public boolean placesNow(int x, int y, int z) { return true; }
        public boolean placeAllowed() { return true; }
    };

    private final Snapshot s = new Snapshot();
    private final ActionBook book = new ActionBook();
    private final SkillContext c = new SkillContext(s, null, null, null, null, 0, null, book);

    /** 两个人都没穿甲，他在 +x 方向 d 格外，朝我走 closing 格/tick */
    private Snapshot.EnemyView face(double d, double closing) {
        s.tick = 1000;
        s.self.hp = s.self.maxHp = 20;
        s.self.pos = new Vec3(0.5, 0, 0.5);
        s.self.eye = new Vec3(0.5, 1.62, 0.5);
        s.self.onGround = true;
        s.self.pitch = 90;
        s.inv.bestMeleeDmg = 8;
        s.inv.bestMeleeCd = 12.5f;
        var e = new Snapshot.EnemyView();
        e.id = 1;
        e.visible = e.onGround = true;
        e.dist = d;
        e.reachDist = Math.max(0, d - 0.3);
        e.inReach = d <= 3;
        e.facingDot = 1;
        e.mainHandClass = "sword";
        e.pos = new Vec3(0.5 + d, 0, 0.5);
        e.eye = new Vec3(0.5 + d, 1.62, 0.5);
        e.estVel = new Vec3(-closing, 0, 0);
        s.targets.clear();
        s.targets.add(e);
        return e;
    }

    private static Pour pour() {
        return new Pour(FLAT, new BucketCast(FLAT, new BucketReturn(FLAT, 4, 20, 20, m -> {}), new double[4], 12, 4));
    }

    private FluidTrial atMyFeet(Snapshot.EnemyView foe) {
        return FluidTrial.tryAt(s, foe, Fluid.LAVA, WaterFlow.cell(s.self.pos), 1, 0, 4);
    }

    /** 不值得倒时没有分数，当 0 */
    private double pouring() {
        double v = pour().value(c);
        return Double.isNaN(v) ? 0 : v;
    }

    /** 同一个局面，只改身上抗火剩多久：往两人脚下倒岩浆这一招的分数自己变高 */
    @Test void pouringLavaOnBothOfUsIsWorthMoreToABodyThatDoesNotBurn() {
        var foe = face(1, 0);
        s.inv.slots.put(Fluid.LAVA.bucket, 1);
        double bare = pouring(), shared = atMyFeet(foe).gain();
        s.buff.fireResTicks = 600;
        double proof = pouring();
        assertTrue(proof > bare, proof + " against " + bare);
        assertTrue(atMyFeet(foe).gain() > shared, "倒在自己脚下、流到他那边");
        foe.fireProtected = true;
        assertTrue(pouring() < proof, "他也不怕火，就没什么好倒的");
    }

    /** 药效不够长，收不回来的岩浆照样会烧到自己 */
    @Test void spilledLavaCostsWhatThisBodyWouldLose() {
        face(1, 0);
        double bare = Contact.self(s).spill(Fluid.LAVA);
        s.buff.fireResTicks = 20;
        double brief = Contact.self(s).spill(Fluid.LAVA);
        s.buff.fireResTicks = 600;
        assertTrue(bare > brief && brief > 0);
        assertEquals(0, Contact.self(s).spill(Fluid.LAVA));
        assertEquals(0, Contact.self(s).spill(Fluid.WATER));
    }

    private double follow() {
        s.buff.bottles.clear();
        s.buff.bottles.add(FIRE_RES);
        s.inv.slots.put(FIRE_RES.selector(), 5);
        return SplashValue.follow(c, FIRE_RES, null);
    }

    /** 他正跑过来、溅不到他：带着岩浆桶的人，抗火药多值「扔完再倒」的那份；没有桶就没有 */
    @Test void fireResistanceIsWorthTheLavaItMakesSafe() {
        pour().registerActions(c);
        book.seal();
        face(7.8, 0.28);
        assertEquals(0, follow(), 1e-9);
        double empty = SplashValue.score(s, FIRE_RES, null, follow());
        s.inv.slots.put(Fluid.LAVA.bucket, 1);
        double loaded = SplashValue.score(s, FIRE_RES, null, follow());
        assertTrue(loaded > 0 && empty < 0, "没着火也先扔一瓶：" + empty + " then " + loaded);
        double early = follow();
        face(6, 0.28);
        assertTrue(follow() < early, "爆开时他已经到跟前，两个人都不怕火");
        face(7.8, 0.28);
        s.buff.fireResTicks = Integer.MAX_VALUE;
        assertEquals(0, follow(), 1e-9, "本来就不怕火");
    }

    /** 着火时手边有水桶：倒水更省，抗火药的分数自己降下去 */
    @Test void aWaterBucketMakesTheBottleWorthLess() {
        new Douse(() -> true, Douse.Params.of(ContentRegistry.get().skill("douse").json),
                new BucketReturn(FLAT, 4, 20, 20, m -> {})).registerActions(c);
        book.seal();
        face(12, 0);
        s.targets.clear();
        s.buff.onFire = true;
        s.buff.fireTicks = 200;
        double alone = follow();
        assertEquals(0, alone, 1e-9);
        double bottle = SplashValue.score(s, FIRE_RES, null, alone);
        s.inv.slots.put(ItemIds.WATER_BUCKET, 2);
        double withWater = SplashValue.score(s, FIRE_RES, null, follow());
        assertTrue(bottle > 0 && withWater < 0, bottle + " then " + withWater);
        s.buff.nether = true;
        assertTrue(SplashValue.score(s, FIRE_RES, null, follow()) > 0, "下界倒不出水，还是扔药");
    }
}
