package io.github.noncontextual.playerecho.brain.core;

/**
 * 一件东西拿在主手里的全部攻击属性，都是问原版要的（mech.WeaponReader），不认物品名。
 * damage = 蓄满一下、对方没穿甲（含附魔加伤），cooldown = 蓄满几 tick
 */
public record WeaponProfile(int slot, int lunge, double minReach, double maxReach, double margin,
                            double damage, double cooldown, double minimumCharge, double knockback,
                            boolean piercing, boolean pushes, Kinetic kinetic, Traits traits) {
    public WeaponProfile(int slot, int lunge, double minReach, double maxReach, double margin, double damage, double cooldown,
                         double minimumCharge, double knockback, boolean piercing, boolean pushes, Kinetic kinetic) {
        this(slot, lunge, minReach, maxReach, margin, damage, cooldown, minimumCharge, knockback, piercing, pushes, kinetic, Traits.NONE);
    }

    /**
     * enchant = damage 里附魔给的那部分（暴击不乘它）；pierce = 无视掉对方护甲的比例；disable = 打在盾上让盾冷却几 tick；fire = 点燃几秒；
     * sweeps / sweep = 会不会横扫、横扫带上的伤害比例；smash / smashPerBlock = 下落砸不砸、每格附魔多加几点；launch = 砸中把自己弹起的倍率；
     * spin = 激流强度；returns = 扔出去会不会自己回来；pace = 拿着它走多快
     */
    public record Traits(double enchant, double pierce, int disable, double fire, boolean sweeps, double sweep, boolean smash,
                         double smashPerBlock, double launch, double spin, boolean returns, double pace) {
        public static final Traits NONE = new Traits(0, 0, 0, 0, false, 0, false, 0, 0, 0, false, 1);
    }

    public static final Range SPEAR = new Range(2, 4.5);

    public boolean selectable(Snapshot s) {
        return !s.mace.blocked(slot) && (s.inv.slotLock <= 0 || s.inv.selected == slot)
                && !s.self.itemCooldowns.containsKey(s.inv.hotbarItems[slot]);
    }

    public boolean reaches(double nearest) {
        return nearest <= maxReach + margin && nearest + 2 * Ballistics.BODY_HALF_WIDTH + margin >= minReach;
    }

    public double extraKnockback() {
        return pushes ? 0.4 + knockback * 0.5 : 0;
    }

    public record Condition(int duration, double speed, double relative) {
        public boolean meets(int elapsed, double forward, double closing) {
            return elapsed >= 0 && elapsed <= duration && forward >= speed && closing >= relative;
        }
    }

    public record Kinetic(int delay, int contactCooldown, Condition damage, Condition knockback, Condition dismount,
                          double multiplier, double bonus) {
        public double harm(int ticks, double forward, double closing) {
            return damage != null && damage.meets(ticks - delay, forward, closing)
                    ? 1 + bonus + Math.floor(Math.max(0, closing) * multiplier) : 0;
        }

        public int duration() {
            int harm = damage == null ? 0 : damage.duration;
            int push = knockback == null ? 0 : knockback.duration;
            return Math.max(Math.max(harm, push), dismount == null ? 0 : dismount.duration);
        }
    }

    public boolean intersects(double x, double y, double z, Vec3 look, double height, double extension) {
        return contactDistance(x, y, z, look, height, extension) < Double.POSITIVE_INFINITY;
    }

    public double contactDistance(double x, double y, double z, Vec3 look, double height, double extension) {
        double length = maxReach - minReach + Math.max(0, extension);
        double at = Contact.enter(x + minReach * look.x(), y + minReach * look.y(), z + minReach * look.z(),
                look.x() * length, look.y() * length, look.z() * length, height, margin);
        return at <= 1 ? minReach + at * length : Double.POSITIVE_INFINITY;
    }

    private boolean secondaryWindow(Snapshot s, Snapshot.EnemyView primary) {
        if (kinetic == null || kinetic.delay > 0 && (s.self.useTicks < kinetic.delay
                || !ItemUse.active(s, slot, s.inv.hotbarItems[slot]))) return false;
        for (int i = 0; i < s.threats.size(); i++) {
            var v = s.threats.get(i);
            if (v.visible && (primary == null || v.id != primary.id)) return true;
        }
        return false;
    }

    public void sight(Snapshot s, boolean observed, Thrown.Terrain terrain) {
        var m = s.mace;
        var t = s.target();
        boolean primary = t != null && t.visible;
        if (primary && t.allyInCrosshair) {
            m.blockedWeapons |= 1 << slot;
            if (slot == m.spear) m.spearAllyAhead = true;
        }
        boolean fallback = primary && !observed;
        boolean secondary = terrain != null && secondaryWindow(s, primary ? t : null);
        boolean verify = primary && observed && m.spearCrosshair && minReach > 0 && !t.large;
        if (!fallback && !secondary && !verify) return;
        Vec3 look = Ballistics.direction(s.self.yaw, s.self.pitch);
        Vec3 eye = s.self.eye;
        double extension = Math.max(0, forward(s.self.projectileMotion, look));
        double at = Double.POSITIVE_INFINITY;
        if (fallback || verify) {
            double lead = t.displayDelay();
            Vec3 pos = lead == 0 ? t.pos : t.pos.add(t.lead().scale(lead));
            at = contactDistance(eye.x() - pos.x(), eye.y() - pos.y(), eye.z() - pos.z(), look, t.height(), extension);
            if (verify) m.spearCrosshair = Double.isFinite(at);
        }
        if (terrain != null && (secondary || fallback && at > 0 && Double.isFinite(at))) {
            double length = secondary ? maxReach + extension : at;
            m.weaponWall = length * Thrown.impact(terrain, eye.x(), eye.y(), eye.z(),
                    look.x() * length, look.y() * length, look.z() * length);
        }
        if (fallback) m.spearCrosshair = at < m.weaponWall;
    }

    public static double forward(Vec3 v, Vec3 look) {
        return v.x() * look.x() + v.y() * look.y() + v.z() * look.z();
    }
}
