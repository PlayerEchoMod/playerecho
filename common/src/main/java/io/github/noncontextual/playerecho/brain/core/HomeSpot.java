package io.github.noncontextual.playerecho.brain.core;



/** 归队落点：绕开、换位、占用 */
final class HomeSpot {
    private final CommandLayer layer;

    HomeSpot(CommandLayer layer) {
        this.layer = layer;
    }

    /** 记下这一 tick 给出的模式（下一 tick 的 anchor 读「上一 tick」用） */
    CommandLayer.Order out(CommandLayer.Order o) {
        layer.mode = o.mode();
        // 在水里（浮着 / 没顶，宿主每 tick 给 wet）不站定：跟随 / 归队的「不走」（到了跟随半径、够不着站到卡住点、起步停顿、重试回程）一律改成往锚点走，
        // 寻路走不通时 Navigator 游回岸（TODO 4zal：对岸上不去、离首领不到跟随半径，兵在水里不按键泡了 500 tick）
        if (layer.wet && !o.move() && o.dest() != null && (o.mode() == CommandLayer.Mode.FOLLOW || o.mode() == CommandLayer.Mode.REGROUP)) return new CommandLayer.Order(o.mode(), o.dest(), true, false, o.exact());
        return o;
    }

    /**
     * 离锚点够远、要走过去：水平 &gt; followRadius；exactSpot 站格另算着地时的高差——站在台边、站格在正下方地面时水平只差半格，不算到了
     *（11-01 AC-HOLD-SPREAD-1 台面 16 人）。只看着地：闲逛起跳到顶点高差约 1.25，空中也算的话命令层每跳一次接管一次，平地站格 1 格内 1.00 → 0.83
     */
    boolean away(Vec3 self, Vec3 anchor, CommandLayer.Params p) {
        return io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(self, anchor) > p.followRadius() || p.exactSpot() && layer.grounded && Math.abs(self.y() - anchor.y()) > CommandLayer.EXACT_DY;
    }

    boolean spotJoined(Vec3 s, Vec3 lead) {
        return layer.spots.spotJoined(s.x(), s.z(), lead.x(), lead.y(), lead.z(), CommandLayer.HOME_RING);
    }

    /** 当前站位那一列：站位格、首领格都没换就沿用 */
    long bjSpot = Long.MIN_VALUE, bjLead = Long.MIN_VALUE;
    boolean bjHit;
    boolean baseJoined(Vec3 s, Vec3 lead) {
        long k = CommandLayer.homeKey(new Vec3(s.x(), lead.y(), s.z())), l = CommandLayer.homeKey(lead);
        if (k != bjSpot || l != bjLead) {
            bjSpot = k;
            bjLead = l;
            bjHit = spotJoined(s, lead);
        }
        return bjHit;
    }

    /** BF1127 G3：站位安全但和首领站格不相连时重选（COLLAB §10.1）；按站定点格、首领格、方位记住上一次的结果 */
    long reKey = Long.MIN_VALUE, reLead = Long.MIN_VALUE;
    double reAngle = Double.NaN;
    Vec3 reOut;
    Vec3 reSpot(FormationKind f, CommandLayer.Leader at, Vec3 spot) {
        long key = CommandLayer.homeKey(layer.settled), lead = CommandLayer.homeKey(at.pos());
        if (key == reKey && lead == reLead && layer.homeAngle == reAngle && reOut != null) return reOut;
        Vec3 out = spot;
        boolean found = false;
        for (int k = 0; k < CommandLayer.HOME_TRIES && !found; k++) {
            double a = layer.homeRng.nextDouble() * Math.PI * 2;
            Vec3 alt = CommandLayer.followPoint(f, layer.settled, at.yaw(), layer.slot, a, layer.hr());
            if (layer.spotOk(alt.x(), at.pos().y(), alt.z()) && spotJoined(alt, at.pos())) {
                layer.homeAngle = a;
                out = alt;
                found = true;
            }
        }
        if (!found && !Double.isNaN(joinedAngle(f, at))) {
            out = CommandLayer.followPoint(f, layer.settled, at.yaw(), layer.slot, layer.homeAngle, layer.hr());
            found = true;
        }
        for (double r = layer.hr() - 1; !found && r > -1 && layer.hr() - Math.max(0, r) < layer.home.disconnect(); r -= 1) {
            Vec3 alt = CommandLayer.followPoint(f, layer.settled, at.yaw(), layer.slot, layer.homeAngle, Math.max(0, r));
            if (layer.spotOk(alt.x(), at.pos().y(), alt.z()) && spotJoined(alt, at.pos())) {
                out = alt;
                found = true;
            }
        }
        reKey = key;
        reLead = lead;
        reAngle = layer.homeAngle;
        reOut = out;
        layer.respotWhy = String.format(java.util.Locale.ROOT, "found=%s hr=%.2f disc=%.2f spot=%.2f,%.2f out=%.2f,%.2f lead=%.2f,%.2f", found, layer.hr(), layer.home.disconnect(),
                spot.x(), spot.z(), out.x(), out.z(), at.pos().x(), at.pos().z()); // BF1129 #3
        return out;
    }

    /** LW1207§改法 */
    static final double DETOUR_W = 4, DETOUR_KEEP = 4;
    /** 首领和自己都在动时，最多这么久重找一次（每次最多搜 SWEEP + 1 趟路） */
    static final int DETOUR_EVERY = 10;
    long dtAt = Long.MIN_VALUE / 2;
    long dtSpot = Long.MIN_VALUE, dtLead = Long.MIN_VALUE, dtSelf = Long.MIN_VALUE;
    /** LW1207§改法：站位绕远代价；不相连为无穷 */
    double detour(Vec3 s, Vec3 lead, Vec3 self, int selfSteps) {
        int d = layer.spots.spotSteps(s.x(), s.z(), lead.x(), lead.y(), lead.z(), CommandLayer.HOME_RING);
        if (d < 0) return Double.POSITIVE_INFINITY;
        double sx = Math.floor(s.x()), sz = Math.floor(s.z());
        double lead4 = Math.abs(sx - Math.floor(lead.x())) + Math.abs(sz - Math.floor(lead.z()));
        double self4 = Math.abs(sx - Math.floor(self.x())) + Math.abs(sz - Math.floor(self.z()));
        return d - lead4 + (selfSteps < 0 ? 0 : DETOUR_W * Math.max(0, Math.abs(selfSteps - d) - self4));
    }

    /** LW1207§改法：SWEEP 等分方位里取绕远代价最小的 */
    Vec3 nearSpot(long tick, FormationKind f, CommandLayer.Leader at, Vec3 self, Vec3 spot) {
        long key = CommandLayer.homeKey(new Vec3(spot.x(), at.pos().y(), spot.z())), lead = CommandLayer.homeKey(at.pos()), me = CommandLayer.homeKey(self);
        if (key == dtSpot && lead == dtLead && me == dtSelf || tick - dtAt < DETOUR_EVERY && tick >= dtAt) return spot;
        dtAt = tick;
        dtSpot = key;
        dtLead = lead;
        dtSelf = me;
        int selfSteps = layer.spots.spotSteps(self.x(), self.z(), at.pos().x(), at.pos().y(), at.pos().z(), CommandLayer.HOME_RING);
        double cur = detour(spot, at.pos(), self, selfSteps), best = cur, bestA = layer.homeAngle;
        Vec3 out = spot;
        // LW1207§改法
        if (cur <= DETOUR_KEEP) return spot;
        for (int k = 1; k < CommandLayer.SWEEP; k++) {
            double a = layer.homeAngle + (k % 2 == 1 ? 1 : -1) * ((k + 1) / 2) * (Math.PI * 2 / CommandLayer.SWEEP);
            Vec3 alt = CommandLayer.followPoint(f, layer.settled, at.yaw(), layer.slot, a, layer.hr());
            if (!layer.spotOk(alt.x(), at.pos().y(), alt.z())) continue;
            double c = DETOUR_KEEP + detour(alt, at.pos(), self, selfSteps);
            if (c < best) {
                best = c;
                bestA = a;
                out = alt;
            }
        }
        if (out != spot) {
            layer.respotWhy = String.format(java.util.Locale.ROOT, "detour %.0f->%.0f spot=%.2f,%.2f out=%.2f,%.2f lead=%.2f,%.2f", cur, best,
                    spot.x(), spot.z(), out.x(), out.z(), at.pos().x(), at.pos().z());
            layer.homeAngle = bestA;
            dtSpot = CommandLayer.homeKey(new Vec3(out.x(), at.pos().y(), out.z()));
        }
        return out;
    }

    /** 随机方位都没找到相连的安全站位：半径不变，从当前方位往两边按 SWEEP 等分再找一圈；找到就改 homeAngle 并返回它，没有为 NaN */
    double joinedAngle(FormationKind f, CommandLayer.Leader at) {
        for (int k = 1; k < CommandLayer.SWEEP; k++) {
            double a = layer.homeAngle + (k % 2 == 1 ? 1 : -1) * ((k + 1) / 2) * (Math.PI * 2 / CommandLayer.SWEEP);
            Vec3 alt = CommandLayer.followPoint(f, layer.settled, at.yaw(), layer.slot, a, layer.hr());
            if (layer.spotOk(alt.x(), at.pos().y(), alt.z()) && spotJoined(alt, at.pos())) return layer.homeAngle = a;
        }
        return Double.NaN;
    }
}
