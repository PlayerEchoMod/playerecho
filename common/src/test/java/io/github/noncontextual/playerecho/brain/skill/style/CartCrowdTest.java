package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Blast;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.TrialGround;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** CARTCROWD1212：一车炸到的敌人都算进出车的期望伤害，友方不扣 */
class CartCrowdTest {
    private static final double CART_POWER = Blast.minecartPower(Ballistics.bowSpeed(4), Blast.U_MEAN);

    private static Snapshot.EnemyView foe(int id, double x, boolean visible) {
        var e = new Snapshot.EnemyView();
        e.id = id;
        e.visible = visible;
        e.pos = new Vec3(x, 64, 0);
        e.dist = Math.abs(x);
        e.estVel = Vec3.ZERO;
        return e;
    }

    private static Snapshot snap() {
        Snapshot s = new Snapshot();
        s.self.pos = new Vec3(0, 64, 0);
        s.self.eye = new Vec3(0, 65.62, 0);
        s.self.onGround = true;
        s.self.hp = 20;
        s.targets.add(foe(1, 5, true));
        return s;
    }

    @Test
    void catchingHimDependsOnWhetherHeCanLeave() {
        Snapshot s = snap();
        var foe = s.target();
        double still = share(s, 5);
        assertTrue(still > 0);
        assertTrue(share(s, 25) > still, "还没反应过来");
        foe.eating = true;
        assertTrue(share(s, 5) > still, "吃着东西跑不快");
        foe.eating = false;
        foe.webFeet = foe.webHead = true;
        foe.webTiming = new io.github.noncontextual.playerecho.brain.core.WebWindow.Timing(15, 5, 3, 6, 32);
        assertTrue(share(s, 5) > still, "困在网里");
        foe.webFeet = foe.webHead = false;
        assertTrue(net(s, 6) > net(s, 4), "同样炸到他，铺在他身后少炸自己");
        foe.estVel = new Vec3(-0.28, 0, 0);
        assertEquals(0, Footing.meet(s.self.pos, foe, 40, TrialGround.EMPTY).x(), 1e-9, "冲过来的停在我身上");
    }

    private static double net(Snapshot s, double x) {
        return BlastTrade.estimate(s, TrialGround.EMPTY, new Vec3(x, 64, 0), CART_POWER, s.self.pos, 16, BlastTrade.NOTICE, null).net();
    }

    private static double share(Snapshot s, double notice) {
        Vec3 at = s.target().pos;
        return BlastTrade.estimate(s, TrialGround.EMPTY, at, CART_POWER, s.self.pos, 16, notice, new BlastTrade.Victim(s.target().id, at)).victim();
    }

    @Test
    void enemiesNearTheTargetRaiseTheCartValue() {
        Snapshot alone = snap();
        double one = net(alone, 5);
        assertTrue(one > 0);
        Snapshot crowd = snap();
        crowd.targets.add(foe(2, 6, true));
        crowd.targets.add(foe(3, 7, true));
        crowd.targets.add(foe(4, 5.5, false));
        crowd.mace.allies().add(new Vec3(5, 64, 1));
        double group = net(crowd, 5);
        assertTrue(group > one * 1.5 && group < one * 6, one + " " + group);

        Snapshot far = snap();
        far.targets.add(foe(2, 30, true));
        assertEquals(one, net(far, 5), 1e-9, "爆炸半径外的不算");
        var centre = alone.target().pos;
        var empty = TrialGround.EMPTY;
        var wall = empty.block(2, 64, 0).block(2, 65, 0);
        var exposed = BlastTrade.estimate(alone, empty, centre, 6, alone.self.pos, 0, 0, null);
        var hidden = BlastTrade.estimate(alone, wall, centre, 6, alone.self.pos, 0, 0, null);
        assertTrue(exposed.self() > hidden.self() && hidden.self() > 0);
        assertEquals(exposed.enemies(), hidden.enemies());
        assertEquals(exposed, BlastTrade.estimate(alone, empty.web(2, 64, 0, 0), centre, 6, alone.self.pos, 0, 0, null));
        assertEquals(66, wall.floor(2, 67, 0));
        assertEquals(Double.NEGATIVE_INFINITY, empty.floor(2, 67, 0));
        alone.blast.epf = 20;
        assertTrue(net(alone, 5) > one);
    }
}
