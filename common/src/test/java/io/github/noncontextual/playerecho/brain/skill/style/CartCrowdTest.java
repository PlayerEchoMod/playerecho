package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** CARTCROWD1212：一车炸到的敌人都算进出车的期望伤害，友方不扣 */
class CartCrowdTest {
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
    void enemiesNearTheTargetRaiseTheCartValue() {
        Snapshot alone = snap();
        assertEquals(1, AttackUtility.cartCrowd(alone, alone.target().pos), 1e-9);
        double one = AttackUtility.tntCartDamage(alone, 1, 9);

        Snapshot crowd = snap();
        crowd.targets.add(foe(2, 6, true));
        crowd.targets.add(foe(3, 7, true));
        crowd.targets.add(foe(4, 5.5, false));
        crowd.mace.allies().add(new Vec3(5, 64, 1));
        double c = AttackUtility.cartCrowd(crowd, crowd.target().pos);
        assertTrue(c > 1.5 && c < 3, "两个看得见的敌人在 1–2 格：" + c);
        assertEquals(one * c, AttackUtility.tntCartDamage(crowd, 1, 9), 1e-6, "看不见的敌人、友方都不计");

        Snapshot far = snap();
        far.targets.add(foe(2, 30, true));
        assertEquals(1, AttackUtility.cartCrowd(far, far.target().pos), 1e-9, "爆炸半径外的不算");
    }
}
