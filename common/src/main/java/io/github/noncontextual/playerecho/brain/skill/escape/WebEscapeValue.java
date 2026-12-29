package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.control.BucketUse;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.AtomFailMemory;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.BurstThreat;
import io.github.noncontextual.playerecho.brain.core.Contact;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.ItemValue;
import io.github.noncontextual.playerecho.brain.core.NeedLayer;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.WebView;
import io.github.noncontextual.playerecho.brain.core.WeightedChoice;
import io.github.noncontextual.playerecho.brain.skill.Proficiency;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;

import java.util.List;

/**
 * 脱网各做法的效用与取舍（design/web_play.md §1.7）：只算分、不改 WebEscape 的状态。初选与做的过程中重算走同一个 {@link #decide}，「不出手」（walkOut）始终是候选
 */
final class WebEscapeValue {
    private WebEscapeValue() {}

    static final int CUT = 0, WATER = 1, PEARL = 2, CHORUS = 3, N = 4;
    /** 脱网后跑的一步（格） */
    static final double STEP = 0.25;
    /** 玩家碰撞箱半宽 */
    static final double HALF_WIDTH = 0.3;

    /**
     * 这一次估计要用的 WebEscape 状态：odds = 各做法因这次被困里的失败而打的折（随时间回升，珍珠另看 (USE, 珍珠) 失败记忆），loopBack = 回到上一颗珍珠出网的那片网，
     * cur / elapsed = 正在做的做法与已做的 tick，waterLeft / chorusLeft = 倒下的水、吃紫颂果还要的 tick，poured = 水已倒下，outs = 珍珠候选扔法
     */
    record In(double[] odds, boolean loopBack, int cur, long elapsed, double waterLeft, double chorusLeft, boolean poured, boolean pressed, boolean chasing,
              List<PearlPlan.WebOut> outs) {}

    /** u = 各做法的效用（物理前提不成立、做了也会死为 −∞）；pearl = 珍珠效用最高的那个扔法 */
    record Out(double[] u, PearlPlan.WebOut pearl, double alternative) {}

    static int flow(WebView w) {
        return w.steps(w.waterCell, w.falls) * Primitives.WATER_TICK;
    }

    /** 失败 strikes 次、最近一次在 since tick 前：成功率乘 1 − 2^(−since / (half × strikes))（同 AtomFailMemory.odds 的形状） */
    static double retry(int strikes, long since, int half) {
        return strikes == 0 ? 1 : 1 - Math.pow(2, -Math.max(0, since) / ((double) half * strikes));
    }

    static Out score(SkillContext c, WebEscape.Params p, PearlPlan.Terrain terrain, In in, boolean lavaOnly) {
        Snapshot s = c.snap;
        WebView w = s.web;
        int now = (int) s.tick;
        double[] t = new double[N], pr = new double[N], cost = new double[N], u = new double[N];
        java.util.Arrays.fill(u, Double.NEGATIVE_INFINITY);
        boolean[] can = new boolean[N];
        // 水已倒下时换走要在这一 tick 就出手：工具只在背包主区的（要开背包取）不算
        boolean now1 = in.cur == WATER && in.poured;
        boolean cutTool = now1 ? s.inv.slotOf(ItemIds.SHEARS) >= 0 || s.inv.slotOf(ItemIds.SWORD) >= 0 : s.inv.has(ItemIds.SHEARS) || s.inv.has(ItemIds.SWORD);
        // cutTicks 为 0 = 砍不动或执行器不会砍（改地形关着、WEB_CUT 退避，WebProbe / Navigator.webCuttable）；PLACE 失败记忆里的格 PlaceAtom 不点
        if (!lavaOnly && w.cutTicks > 0 && cutTool && !failed(c, AtomFailMemory.Kind.DIG, w.cutCell, now)) {
            can[CUT] = true;
            t[CUT] = w.cutTicks + Math.max(0, p.cutOverhead() - (in.cur == CUT ? in.elapsed : 0));
            pr[CUT] = in.odds[CUT];
        }
        if (now1) {
            can[WATER] = true;
            t[WATER] = in.waterLeft;
            pr[WATER] = in.odds[WATER];
            double bucket = ItemValue.marginal(ItemIds.WATER_BUCKET, s.inv.count(ItemIds.WATER_BUCKET));
            for (int i = 0; i < N; i++) if (i != WATER) cost[i] += bucket;
        } else if (!lavaOnly && s.inv.has(ItemIds.WATER_BUCKET) && w.waterAllowed && w.waterAim != null && flow(w) > 0
                && !failed(c, AtomFailMemory.Kind.PLACE, w.waterCell, now)) {
            can[WATER] = true;
            long aim = Math.max(0, p.waterEscape() - Primitives.WATER_TICK - (in.cur == WATER ? in.elapsed : 0));
            if (w.waterAimed && BucketUse.held(s, ItemIds.WATER_BUCKET)) aim = 0;
            t[WATER] = aim + (in.cur == WATER ? in.waterLeft : flow(w)) + p.pickupTicks();
            pr[WATER] = in.odds[WATER];
            cost[WATER] += Proficiency.pickupMiss(c.habit, p.pickupMiss()) * ItemValue.consumeCost(ItemIds.WATER_BUCKET, s.inv.count(ItemIds.WATER_BUCKET));
        }
        Integer cd = s.self.itemCooldowns.get(ItemIds.PEARL);
        double pearlP = 0;
        if (!in.outs.isEmpty() && (!now1 || s.inv.slotOf(ItemIds.PEARL) >= 0)) {
            can[PEARL] = true;
            pearlP = p.land() * in.odds[PEARL];
            cost[PEARL] += ItemValue.consumeCost(ItemIds.PEARL, s.inv.count(ItemIds.PEARL));
        }
        // 只在副手的紫颂果主手吃不到，统一前奏也不会取（Fetch.need 当它已在手边）
        Snapshot.Where fruit = s.inv.where(ItemIds.CHORUS_FRUIT);
        if ((fruit.loc() == Snapshot.Where.Loc.HOTBAR || !now1 && fruit.pack()) && !s.self.itemCooldowns.containsKey(ItemIds.CHORUS_FRUIT)) {
            can[CHORUS] = true;
            t[CHORUS] = Math.max(1, in.cur == CHORUS ? in.chorusLeft : p.chorusEat());
            pr[CHORUS] = p.chorusP() * in.odds[CHORUS];
            cost[CHORUS] += p.chorusCost();
        }
        double[] pearlT = new double[can[PEARL] ? in.outs.size() : 0];
        for (int k = 0; k < pearlT.length; k++) pearlT[k] = p.pearlAim() + in.outs.get(k).ticks() + (cd == null ? 0 : cd);
        // H 不短于最慢的候选：两边比较同一段时间（窗口外的爆发、掉血两边都不算）
        double h = p.horizon();
        for (int i = 0; i < N; i++) if (can[i] && i != PEARL) h = Math.max(h, t[i]);
        for (double x : pearlT) h = Math.max(h, x);
        double drain = in.pressed ? p.hit() : 0;
        double d = p.stuck() + drain + (in.chasing ? p.chase() : 0), hp = s.self.hp + s.self.absorption;
        // 留在原地的损失：会死再加 danger.death。做法自己的「会不会死」单独判（死了就不做），不与原地的死亡代价相减
        double here = loss(s, p, terrain, h, Double.POSITIVE_INFINITY, null, false) + Contact.trapped(s, h, h, h);
        if (here + drain * h >= hp) here += p.death();
        // 走回上一颗珍珠出来的那片网：再扔一颗出去，路还会穿回来，「不被网粘着」这份价值留不住；避开爆发、少困几 tick 照算
        double pearlV = in.loopBack ? 0 : p.value();
        for (int i = 0; i < N; i++) {
            if (!can[i] || i == PEARL) continue;
            double wet = i != WATER ? h : now1 ? t[i] : Math.max(0, t[i] - p.pickupTicks());
            double li = loss(s, p, terrain, h, t[i], null, i != CHORUS) + Contact.trapped(s, h, t[i], wet);
            if (li + drain * t[i] < hp) u[i] = pr[i] * (p.value() + d * (h - t[i]) + here - li) - cost[i];
        }
        PearlPlan.WebOut best = null;
        double selfHurt = Ballistics.pearlDamage(s);
        for (int k = 0; k < pearlT.length; k++) {
            PearlPlan.WebOut o = in.outs.get(k);
            double li = selfHurt + loss(s, p, terrain, h, pearlT[k], o.teleport(), false) + Contact.trapped(s, h, pearlT[k], h);
            if (li + drain * pearlT[k] >= hp) continue;
            double uk = pearlP * (pearlV + d * (h - pearlT[k]) + here - li) - cost[PEARL];
            if (best == null || uk > u[PEARL]) {
                u[PEARL] = uk;
                best = o;
            }
        }
        double alternative = p.walkOut();
        int incoming = now1 ? 0 : w.incoming(s.tick, Primitives.WATER_TICK);
        if (incoming > 0) {
            double li = loss(s, p, terrain, h, incoming, null, true) + Contact.trapped(s, h, incoming, incoming);
            if (li + drain * incoming < hp)
                alternative = Math.max(alternative, p.value() + d * (h - incoming) + here - li);
        }
        return new Out(u, best, alternative);
    }

    /**
     * 取舍：starts = 这次被困里已经开始过几次做法。初选（cur 为 −1）在 U &gt; walkOut + switchMargin × starts 的里抽（第一次就是 walkOut，经「不出手」再开始也越来越难）；
     * 正在做 cur 时，别的做法要高过 max(walkOut, U_cur + switchMargin × starts) 才换，当前做法跌到 walkOut 以下而没有别的够格时返回 −1（不出手）。
     * 够格的里先扣不爱用的代价，近似平手的按习惯抽（同避险 / 回血的 WeightedChoice.nearTie）；ref = 习惯的人群中心
     */
    static int decide(SkillContext c, WebEscape.Params p, Out quote, double[] habit, double[] ref, int cur, int starts) {
        double[] u = quote.u;
        boolean keep = cur >= 0 && u[cur] > quote.alternative;
        double bar = keep ? Math.max(quote.alternative, u[cur] + p.switchMargin() * starts) : quote.alternative + p.switchMargin() * starts;
        boolean[] ok = new boolean[N];
        boolean any = false;
        for (int i = 0; i < N; i++) any |= ok[i] = i != cur && u[i] > bar;
        if (!any) return keep ? cur : -1;
        var table = NeedLayer.Table.get();
        double[] v = u.clone();
        WeightedChoice.prefCost(v, ok, habit, ref, table.prefCost());
        return WeightedChoice.nearTie(v, habit, ok, table.tieBand(), c.rng);
    }

    /**
     * h 内爆发的 HP 损失：看得见或听得见的爆炸物、按弹道会砸到自己的持锤俯冲者（每个人对每个位置各推一次）。free 之前打到的按原地算（头脚都在网里时近战打不进来）；
     * 之后的：run = 脱网后沿地形走得通的路背离威胁跑，after = 传送到的位置，两者都没有（紫颂果）按 0
     */
    static double loss(Snapshot s, WebEscape.Params p, PearlPlan.Terrain terrain, double h, double free, Vec3 after, boolean run) {
        Vec3 here = s.self.pos;
        double sum = 0;
        for (Snapshot.BlastView.Explosive e : s.blast.list) {
            if (!e.inView && !BurstThreat.heard(s, e)) continue;
            BurstThreat.Blow b = BurstThreat.project(s, e, s.tick);
            if (b == null || b.ticks() > h) continue;
            Vec3 at = free >= b.ticks() ? here : after != null ? after : run ? reach(terrain, here, here.sub(b.centre()), p.sprint() * (b.ticks() - free)) : null;
            if (at != null) sum += BurstThreat.damageAt(e.kind, e.power, e.stars, b.centre(), at, s, true);
        }
        boolean sealed = s.web.headWeb && s.web.feetWeb;
        for (Snapshot.ThreatView th : s.threats) {
            BurstThreat.Smash m = BurstThreat.smash(s, th, here, s.self.vel, s.self.onGround);
            if (m != null && m.ticks() <= Math.min(free, h)) {
                if (!sealed) sum += m.damage();
                continue;
            }
            double left = (m != null ? m.ticks() : h) - free;
            Vec3 at = after != null ? after : run && left > 0 ? reach(terrain, here, here.sub(th.pos), p.sprint() * left) : null;
            BurstThreat.Smash there = at == null ? null : BurstThreat.smash(s, th, at, Vec3.ZERO, true);
            if (there != null && there.ticks() > free && there.ticks() <= h) sum += there.damage();
        }
        return sum;
    }

    /** 从 from 沿水平方向 dir 走 dist 格，遇墙（腰、眼两层射线）或网停下；dir 为零（威胁在正上方）时取 8 个方向里走得最远的；看不见地形不动 */
    static Vec3 reach(PearlPlan.Terrain t, Vec3 from, Vec3 dir, double dist) {
        if (t == null || dist <= 0) return from;
        if (dir.horizontalLength() < 1e-6) {
            Vec3 best = from;
            for (int k = 0; k < 8; k++) {
                double a = Math.toRadians(k * 45);
                Vec3 at = walk(t, from, new Vec3(-Math.sin(a), 0, Math.cos(a)), dist);
                if (at.sub(from).horizontalLength() > best.sub(from).horizontalLength()) best = at;
            }
            return best;
        }
        return walk(t, from, dir, dist);
    }

    /** 起点身子占着的那几格的网正是要砍掉 / 冲掉的，不算脱网后的阻挡 */
    private static Vec3 walk(PearlPlan.Terrain t, Vec3 from, Vec3 dir, double dist) {
        double len = dir.horizontalLength();
        Vec3 u = new Vec3(dir.x() / len, 0, dir.z() / len), at = from;
        for (double gone = 0; gone < dist; gone += STEP) {
            Vec3 next = at.add(u.scale(Math.min(STEP, dist - gone)));
            if (t.web(next) && !occupied(from, next) || t.raycast(at.add(new Vec3(0, 0.5, 0)), next.add(new Vec3(0, 0.5, 0))) != null
                    || t.raycast(at.add(new Vec3(0, 1.5, 0)), next.add(new Vec3(0, 1.5, 0))) != null) break;
            at = next;
        }
        return at;
    }

    private static boolean occupied(Vec3 from, Vec3 q) {
        int x = (int) Math.floor(q.x()), z = (int) Math.floor(q.z());
        return x >= Math.floor(from.x() - HALF_WIDTH) && x <= Math.floor(from.x() + HALF_WIDTH) && z >= Math.floor(from.z() - HALF_WIDTH) && z <= Math.floor(from.z() + HALF_WIDTH);
    }

    private static boolean failed(SkillContext c, AtomFailMemory.Kind kind, Vec3 cell, int now) {
        return c.fails != null && cell != null && c.fails.blocked(kind, WebEscape.key(cell), now);
    }
}
