package io.github.noncontextual.playerecho.brain.core;

/** BOWUSE1228 */
public record ArrowProfile(boolean crossbow, boolean loaded, int charge, double damage, double punch, int piercing, int count, double spread, int loyalty) {
    public ArrowProfile(boolean crossbow, boolean loaded, int charge, double damage, double punch, int piercing, int count, double spread) {
        this(crossbow, loaded, charge, damage, punch, piercing, count, spread, -1);
    }

    public static ArrowProfile trident(double damage, int loyalty) {
        return new ArrowProfile(false, false, Ballistics.TRIDENT_MIN_USE, damage, 0, 0, 1, 0, Math.clamp(loyalty, 0, 127));
    }

    public boolean trident() { return loyalty >= 0; }

    public static final double BASE = 2;
    public static final int DRAW = 20;
    public static final ArrowProfile PLAIN = new ArrowProfile(false, false, DRAW, BASE, 0, 0, 1, 0);

    public static ArrowProfile observed(Snapshot.EnemyView e) {
        if (!Mechanics.ranged(e.weaponClass())) return null;
        return "crossbow".equals(e.weaponClass())
                ? new ArrowProfile(true, e.chargedCrossbow, CROSSBOW_CHARGE, BASE, 0, 0, 1, 0) : PLAIN;
    }

    private static final int CROSSBOW_CHARGE = 25;

    public static void observeArrow(Snapshot.EnemyView e) {
        e.arrowAt = Double.NaN;
        if (!e.visible || !Mechanics.ranged(e.weaponClass())) return;
        boolean bolt = "crossbow".equals(e.weaponClass());
        int seen = bolt ? e.loadTicks : e.drawTicks;
        int left = Math.max(0, (bolt ? CROSSBOW_CHARGE : DRAW) - seen - (seen > 0 ? e.viewDelay : 0));
        int fire = bolt ? e.chargedCrossbow ? 1 : left + 2 : left + 1;
        e.arrowAt = fire + Math.ceil(e.dist / (bolt ? Ballistics.CROSSBOW_ARROW_SPEED : Ballistics.ARROW_SPEED));
    }

    public static int arrowPeriod(Snapshot.EnemyView e) {
        return "crossbow".equals(e.weaponClass()) ? CROSSBOW_CHARGE + 2 : DRAW + 1;
    }

    public double speed() {
        return trident() ? Ballistics.TRIDENT_THROW_SPEED : crossbow ? Ballistics.CROSSBOW_ARROW_SPEED : Ballistics.ARROW_SPEED;
    }

    public double hit(Snapshot.EnemyView foe, Snapshot.Flight flight, Vec3 launch) {
        if (trident()) return foe.meleeTaken(damage, 0);
        Vec3 v = Ballistics.direction(flight.yaw(), flight.pitch()).scale(speed()).add(launch);
        for (int step = 1; step < flight.ticks(); step++)
            v = v.scale(Ballistics.ARROW_DRAG).sub(new Vec3(0, Ballistics.ARROW_GRAVITY, 0));
        int raw = (int) Math.ceil((float) v.length() * damage);
        int outcomes = raw / 2 + 2;
        double total = 0;
        for (int bonus = 0; bonus < outcomes; bonus++) total += foe.meleeTaken(raw + bonus, 0);
        return total / outcomes;
    }
}
