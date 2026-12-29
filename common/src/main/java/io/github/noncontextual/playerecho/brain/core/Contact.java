package io.github.noncontextual.playerecho.brain.core;

/** FLUID1226 */
public record Contact(int fire, int immune, int flash, double armor, double toughness, double protection,
                      int resistance, int resistanceTicks, boolean rain) {
    private static final int HIT = 10, BURN = 20;
    /** 抗性每级挡下的份额 */
    private static final double COVER = 0.2;
    public static final int WINDOW = 40;

    /** PAIR1226 */
    public static double enter(double x, double y, double z, double dx, double dy, double dz, double height, double margin) {
        double w = Ballistics.BODY_HALF_WIDTH + margin;
        if (Math.min(x, x + dx) > w || Math.max(x, x + dx) < -w
                || Math.min(z, z + dz) > w || Math.max(z, z + dz) < -w
                || Math.min(y, y + dy) > height + margin || Math.max(y, y + dy) < -margin) return Double.POSITIVE_INFINITY;
        double lo = 0, hi = 1;
        if (dx != 0) {
            lo = Math.max(lo, ((dx > 0 ? -w : w) - x) / dx);
            hi = Math.min(hi, ((dx > 0 ? w : -w) - x) / dx);
        }
        if (dz != 0) {
            lo = Math.max(lo, ((dz > 0 ? -w : w) - z) / dz);
            hi = Math.min(hi, ((dz > 0 ? w : -w) - z) / dz);
        }
        if (dy != 0) {
            lo = Math.max(lo, ((dy > 0 ? -margin : height + margin) - y) / dy);
            hi = Math.min(hi, ((dy > 0 ? height + margin : -margin) - y) / dy);
        }
        return lo <= hi ? lo : Double.POSITIVE_INFINITY;
    }

    public record Body(Vec3 pos, Vec3 velocity, Contact contact, Vec3 webAim) {
        public Body(Vec3 pos, Vec3 velocity, Contact contact) {
            this(pos, velocity, contact, null);
        }

        public static Body self(Snapshot s) { return new Body(s.self.pos, s.self.vel, Contact.self(s)); }
        public static Body seen(Snapshot.EnemyView t) { return new Body(t.pos, t.lead(), Contact.seen(t)); }
    }

    public static Contact exposed(boolean burning) {
        return new Contact(burning ? WINDOW : 0, 0, 0, 0, 0, 0, -1, 0, false);
    }

    public static Contact self(Snapshot s) {
        var me = s.self;
        var b = s.buff;
        return new Contact(b.fireTicks, b.fireResTicks, me.hurtTime, me.armor, me.toughness, me.protEpf,
                me.resistance, b.resistanceTicks, me.rain);
    }

    public static Contact seen(Snapshot.EnemyView t) {
        return new Contact(t.burning ? WINDOW : 0, t.fireProtected ? WINDOW : 0, t.hurtTime,
                t.armor, t.toughness, t.estimatedProtection(), -1, 0, t.wet && t.fluid == null);
    }

    /** 身上多了这瓶药、药效还剩 ticks 时的身体 */
    public Contact with(Snapshot.BuffView.Dose d, int ticks) {
        int level = (int) Math.round(d.cover() / COVER) - 1;
        boolean firmer = ticks > 0 && level >= 0 && (level > resistance || level == resistance && ticks > resistanceTicks || resistanceTicks <= 0);
        return new Contact(fire, d.fire() ? Math.max(immune, ticks) : immune, flash, armor, toughness, protection,
                firmer ? level : resistance, firmer ? ticks : resistanceTicks, rain);
    }

    public static double trapped(Snapshot s, double horizon, double free, double water) {
        return self(s).trappedIn(s, horizon, free, water);
    }

    /** 换成这副身体，身上的火、脚下的岩浆照旧，窗口里掉多少血 */
    public double trappedIn(Snapshot s, double horizon, double free, double water) {
        if (!(s.web.lava || s.buff.inLava || s.buff.fireTicks > 0)) return 0;
        int h = (int) Math.ceil(horizon);
        int stop = Math.min(h, (int) Math.ceil(water));
        return loss(h, s.web.lava || s.buff.inLava ? Fluid.LAVA : null, 0, (int) Math.ceil(free), stop);
    }

    /** 第几 tick 走出脚下的岩浆；不在岩浆里为 0 */
    public static int out(Snapshot s) {
        return s.web.lava || s.buff.inLava ? Fluid.LAVA.remaining(s.self.pos, s.self.vel, WINDOW) : 0;
    }

    /** 放着不管，身上的火第几 tick 灭 */
    public static int burning(Snapshot s) {
        return s.web.lava || s.buff.inLava ? out(s) + Fluid.LAVA.ignite : s.buff.fireTicks;
    }

    /** 泼出去收不回来、自己踩进去，比不踩多掉多少 */
    public double spill(Fluid f) {
        return f.damage <= 0 ? 0 : Math.max(0, loss(WINDOW, f, 0, WINDOW, WINDOW) - loss(WINDOW, null, 0, 0, WINDOW));
    }

    private double hit(double amount, int time) {
        if (time < immune) return 0;
        return time < resistanceTicks ? amount * Math.max(0, 1 - COVER * (resistance + 1)) : amount;
    }

    public double loss(int horizon, Fluid liquid, int enter, int exit, int wet) {
        int stop = Math.min(horizon, wet);
        if (liquid != null && liquid.clears && enter < exit) stop = Math.min(stop, enter);
        int end = Math.min(exit, stop);
        boolean hot = liquid != null && liquid.damage > 0 && enter < end;
        int ready = flash;
        double sum = 0;
        double burn = Ballistics.protect(1, protection);
        int until = Math.min(fire, hot ? enter : stop);
        if (!rain) for (int t = fire % BURN; t < until; t += BURN) {
            if (t < ready || t < immune) continue;
            sum += hit(burn, t);
            ready = t + HIT;
        }
        if (!hot) return sum;
        double damage = Ballistics.afterArmor(liquid.damage, armor, toughness, 0, protection);
        for (int t = Math.max(enter, Math.max(immune, ready)); t < end; t += HIT) {
            sum += hit(damage, t);
            ready = t + HIT;
        }
        int left = Math.max(fire - end, liquid.ignite);
        if (!rain) for (int t = end + left % BURN; t < Math.min(end + left, stop); t += BURN)
            if (t >= ready) sum += hit(burn, t);
        return sum;
    }
}
