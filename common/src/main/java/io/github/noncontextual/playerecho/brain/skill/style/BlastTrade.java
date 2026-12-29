package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Blast;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.TrialGround;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.WebWindow;

/** TRADE1226 */
public record BlastTrade(double enemies, double self, double victim) {
    /** CARTWORTH1226 */
    public static final int NOTICE = 5;
    private static final double MAY_RUN = 0.5;

    public record Victim(int id, Vec3 feet, double held) {
        public Victim(int id, Vec3 feet) { this(id, feet, 0); }
    }

    public ActionEffect effect(double free, double impact) {
        return new ActionEffect(free, impact, -self, -victim, victim - enemies, 0);
    }

    public double net() { return enemies - self; }

    /** 只有 sure 的把握真炸起来 */
    public BlastTrade times(double sure) { return new BlastTrade(enemies * sure, self * sure, victim * sure); }

    public static BlastTrade estimate(Snapshot s, TrialGround ground, Vec3 centre, double power,
                                      Vec3 stand, double ticks, double notice, Victim victim) {
        double theirs = 0, his = 0;
        boolean found = false;
        for (var foe : s.visibleEnemies()) {
            boolean projected = victim != null && foe.id == victim.id;
            Vec3 feet = projected ? victim.feet : Footing.meet(s.self.pos, foe, ticks, ground);
            double hit = caught(s, foe, ground, centre, power, feet, ticks, projected ? Math.max(notice, victim.held) : notice);
            theirs += hit;
            if (projected) { found = true; his = hit; }
        }
        if (victim != null && !found) {
            var known = s.target() != null && s.target().id == victim.id ? s.target() : null;
            his = known == null ? hit(s, null, ground, centre, power, victim.feet)
                    : caught(s, known, ground, centre, power, victim.feet, ticks, Math.max(notice, victim.held));
            theirs += his;
        }
        return new BlastTrade(theirs, self(s, ground, centre, power, stand), his);
    }

    private static double caught(Snapshot s, Snapshot.EnemyView foe, TrialGround ground, Vec3 centre, double power,
                                 Vec3 feet, double ticks, double notice) {
        double held = foe.webFeet || foe.webHead ? WebWindow.observed(foe).ticks() : 0;
        double run = Math.max(0, ticks - Math.max(notice, held))
                / (foe.eating || foe.raising || foe.blocking ? Primitives.USING_ITEM : Primitives.SPRINT);
        double stay = hit(s, foe, ground, centre, power, feet);
        if (run == 0) return stay;
        Vec3 away = feet.sub(centre).horizontalLength() > Ballistics.BODY_HALF_WIDTH ? feet.sub(centre) : feet.sub(s.self.pos);
        double d = away.horizontalLength();
        Vec3 clear = feet.add(d < 1e-6 ? new Vec3(run, 0, 0) : new Vec3(away.x(), 0, away.z()).scale(run / d));
        return MAY_RUN * hit(s, foe, ground, centre, power, clear) + (1 - MAY_RUN) * stay;
    }

    private static double hit(Snapshot s, Snapshot.EnemyView foe, TrialGround ground, Vec3 centre, double power, Vec3 feet) {
        return enemy(s, foe, feet.sub(centre).length(), power, 1 - Blast.blockShare(centre, feet, ground));
    }

    public static double self(Snapshot s, TrialGround ground, Vec3 centre, double power, Vec3 stand) {
        return Blast.damage(stand.sub(centre).length(), power, 1 - Blast.blockShare(centre, stand, ground),
                s.blast.difficulty, s.self.armor, s.self.toughness, s.blast.epf, s.self.resistance);
    }

    private static double enemy(Snapshot s, Snapshot.EnemyView foe, double distance, double power, double exposure) {
        return Blast.damage(distance, power, exposure, s.blast.difficulty, foe == null ? 0 : foe.armor, foe == null ? 0 : foe.toughness,
                foe == null ? 0 : foe.estimatedProtection(), -1);
    }
}
