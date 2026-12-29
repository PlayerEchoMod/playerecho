package io.github.noncontextual.playerecho.brain.skill.ranged;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Thrown;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** 按看到的画面瞄、按原版弹道飞：人跳起来、来回横移时还打不打得中 */
class ShotLeadTest {
    private static final int SHOTS = 300, DELAY = 2;

    private static Vec3[] walk(boolean strafes, boolean jumps, int n, Random rng, boolean[] ground) {
        var out = new Vec3[n];
        double x = 0, y = 0, vx = 0, vy = 0;
        int side = 1, left = 0;
        boolean on = true;
        for (int i = 0; i < n; i++) {
            if (strafes && left-- <= 0) {
                side = -side;
                left = 6 + rng.nextInt(11);
            }
            vx += ((strafes ? 0.216 * side : 0.28) - vx) * (on ? 0.454 : 0.09);
            if (jumps && on) {
                vy = 0.42;
                on = false;
            }
            x += vx;
            if (!on) {
                y += vy;
                vy = Ballistics.nextFallVy(vy);
                if (y <= 0) {
                    y = 0;
                    on = true;
                }
            }
            out[i] = new Vec3(x, y, 0);
            ground[i] = on;
        }
        return out;
    }

    private static double rate(boolean strafes, boolean jumps, double dist, long seed) {
        var rng = new Random(seed);
        int hits = 0;
        for (int shot = 0; shot < SHOTS; shot++) {
            int now = 110 + rng.nextInt(40);
            var ground = new boolean[now + 40];
            var path = walk(strafes, jumps, now + 40, rng, ground);
            var lead = new ShotLead();
            for (int i = 0; i <= now - DELAY; i++) lead.see(1, i, path[i], ground[i]);
            var muzzle = new Vec3(path[now].x(), 1.52, -dist);
            var aim = lead.solve(muzzle, DELAY + 1, .5, 1.8, Vec3.ZERO, Ballistics.ARROW_SPEED, false);
            var v = Ballistics.direction(aim.yaw() + spread(rng), aim.pitch() + spread(rng)).scale(Ballistics.ARROW_SPEED);
            var at = muzzle;
            for (int t = 1; t < 30; t++) {
                var step = v;
                double in = Thrown.enter(at, step, path[now + 1 + t], 1.8, t);
                if (in >= 0 && in <= 1) {
                    hits++;
                    break;
                }
                at = at.add(step);
                v = v.scale(Ballistics.ARROW_DRAG).add(new Vec3(0, -Ballistics.ARROW_GRAVITY, 0));
            }
        }
        return hits / (double) SHOTS;
    }

    private static double spread(Random rng) {
        return Math.toDegrees(0.0172275 * (rng.nextDouble() - rng.nextDouble()));
    }

    @Test
    void hitsPeopleWhoRunJumpAndStrafe() {
        var out = new StringBuilder();
        for (double d : new double[]{8, 12, 16, 20}) {
            double run = rate(false, false, d, 1), hop = rate(false, true, d, 2), side = rate(true, false, d, 3), both = rate(true, true, d, 4);
            out.append(String.format("%n%.0f blocks: run %.2f, sprint-jump %.2f, strafe %.2f, strafe and jump %.2f", d, run, hop, side, both));
            assertTrue(run > .9 && hop > .8 && side > .35, out::toString);
        }
        System.out.println(out);
    }
}
