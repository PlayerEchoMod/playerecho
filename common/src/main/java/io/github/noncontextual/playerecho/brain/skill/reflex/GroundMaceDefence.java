package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.data.JsonReq;
import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;

/** 地面锤击的应对：跳开、举盾 */
public final class GroundMaceDefence {
    private final MaceDefence defence;

    GroundMaceDefence(MaceDefence defence) {
        this.defence = defence;
    }

    /**
     * @param judge     本兵的判断性反应 r_judge（tick）
     * @param turnTicks 本兵 AimModel 转过 a 度要几 tick
     * @param profile   本兵档案（保留给以后的 prefs 表；应对权重读习惯 maceDef.response）
     */
    /** 地面锤手一层的参数（skills/maceDefence.json 的 ground 段；缺键抛，AG1128 R6 S-T9：数值只在 JSON） */
    public record Ground(double near, double hopDy, double popVy, double keep, int backTicks, int cooldown, int forget) {
        public static Ground of(com.google.gson.JsonObject o) {
            return new Ground(JsonReq.num(o, "near"), JsonReq.num(o, "hopDy"), JsonReq.num(o, "popVy"), JsonReq.num(o, "keep"),
                    JsonReq.integer(o, "backTicks"), JsonReq.integer(o, "cooldown"), JsonReq.integer(o, "forget"));
        }

        /** 当前注册表的 ground 段 */
        public static Ground current() {
            return of(io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().skill("maceDefence").json.getAsJsonObject("ground"));
        }
    }

    Ground ground = Ground.current();
    // 地面锤手这一段：他是谁、最后看到的 tick、判断完成的 tick、后撤窗口与冷却、选了举盾还是后撤、第一次动手报过没有
    int groundId = -1;
    long groundSeen, groundDecideAt, groundBackUntil = Long.MIN_VALUE / 2, groundCoolUntil = Long.MIN_VALUE / 2;
    boolean groundDecided, groundShield, groundReported;
    /** 斜走的横移方向（每段掷一次） */
    int groundSide = 1;
    /** 水平 ground.near 格内、看得见、主手锤的最近一名（地面的或在小跳里的） */
    Snapshot.ThreatView groundThreat(Snapshot s) {
        Snapshot.ThreatView best = null;
        double bestD = Double.POSITIVE_INFINITY;
        for (java.util.List<Snapshot.ThreatView> l : java.util.List.of(s.groundThreats, s.threats))
            for (Snapshot.ThreatView v : l) {
                if (!v.visible || !"mace".equals(v.mainHandClass)) continue;
                double d = Math.hypot(v.pos.x() - s.self.pos.x(), v.pos.z() - s.self.pos.z());
                if (d <= ground.near && d < bestD) {
                    bestD = d;
                    best = v;
                }
            }
        return best;
    }

    /**
     * 风弹小跳：离地、高差在俯冲那一层的门（maceDef.height）以下，且在上冲（竖直速度 ≥ popVy、按原版弹道推的顶点也到不了那道门——到得了的
     * 归俯冲那一层管，它的推演判"明显错过 / 伤害轻"时不理，这里不另起反应）或比我高 ≥ hopDy 在下落
     */
    boolean hop(Snapshot.ThreatView v, Snapshot s, double height) {
        double vy = v.vel.y(), dy = v.pos.y() - s.self.pos.y();
        if (v.onGround || dy >= height) return false;
        if (vy < 0) return dy >= ground.hopDy;
        return vy >= ground.popVy && apex(dy, vy) < height;
    }

    /** 从高差 dy、竖直速度 vy 按原版弹道（DiveForecast）推到顶点的高差 */
    static double apex(double dy, double vy) {
        DiveForecast.Body b = new DiveForecast.Body(0, dy, 0, 0, vy, 0);
        for (int k = 0; k < 60 && b.vy() > 0; k++) b = DiveForecast.ballisticStep(b);
        return b.y();
    }

    /**
     * 地面锤手一层（S3-2 D5）：看到之后过 r_judge 判断一次——副手盾可用且档 ≥ 1 时按习惯 maceDef.response.shield 对 sidestep（后撤）的权重抽，
     * 否则后撤。他在小跳时一直应对；站地上时只在后撤窗口（backTicks）里应对，之后冷却 cooldown tick，免得整场只退不打。
     * 后撤 = 看着他倒退到水平 keep 格外，身后 1–3 格不安全就不退（举得起盾时改举盾）。p 为 null = 档 &lt; 1，只后撤
     */
    void ground(Snapshot s, SkillContext c, ProfParams p, SkillRun run, IntentSink out, long now) {
        Snapshot.ThreatView v = groundThreat(s);
        if (v == null) {
            if (groundId >= 0 && now - groundSeen > ground.forget) groundEnd();
            return;
        }
        if (v.id != groundId) {
            // 一段从看到他站在地上（4 格内持锤）开始；一直在空中的人（从高处俯冲下来）归俯冲那一层
            if (!v.onGround) return;
            groundEnd();
            groundId = v.id;
            groundDecideAt = now + Math.max(1, (int) defence.judge.sample(c.rng));
        }
        groundSeen = now;
        // 档 < 1 没有俯冲那一层，小跳多高都归这里
        double height = p == null ? Double.POSITIVE_INFINITY : c.habit.num("maceDef.height", 4.5);
        if (now < groundDecideAt) return;
        boolean shieldOk = p != null && ItemIds.SHIELD.equals(s.inv.offhand) && !s.self.itemCooldowns.containsKey(ItemIds.SHIELD)
                && !(s.self.usingItem && !ItemIds.SHIELD.equals(s.self.activeItem));
        if (!groundDecided) {
            groundDecided = true;
            double ws = shieldOk ? Math.max(0, c.habit.required("maceDef.response.shield")) : 0;
            double wb = p == null ? 1 : Math.max(0, c.habit.required("maceDef.response.sidestep"));
            var target = s.target();
            if (ws > 0 && v.onGround && target != null && target.id == v.id && target.visible && Double.isFinite(target.reachDist)) {
                double gap = Math.max(0, target.reachDist - DiveForecast.REACH);
                double closing = Math.max(0, io.github.noncontextual.playerecho.brain.skill.style.AttackUtility.closingSpeed(s));
                double eta = gap / (closing + 1 / io.github.noncontextual.playerecho.brain.control.route.Primitives.SPRINT);
                ws *= MaceDefence.lead(0) / (MaceDefence.lead(0) + eta);
            }
            groundShield = ws > 0 && (wb <= 0 || c.rng.nextDouble() * (ws + wb) < ws);
            groundSide = c.rng.nextDouble() < 0.5 ? -1 : 1;
        }
        if (v.onGround) hopRun = null;
        // 跑起来就跑到他落地：他在顶点附近那几 tick 也算
        boolean hop = hopRun != null || hop(v, s, height);
        if (!hop) {
            var target = s.target();
            if (s.mace.carries && v.onGround && target != null && target.id == v.id && target.visible
                    && target.inReach && !s.hpLow && !s.combatDefendOnly && s.need == io.github.noncontextual.playerecho.brain.core.Need.FIGHT) return;
            // 不在小跳：只有他站在地上时按后撤窗口应对（起跳后高到俯冲那一层的门、或下落还没到 hopDy 的，不另起反应）
            if (!v.onGround) return;
            if (now >= groundCoolUntil && now >= groundBackUntil) {
                groundBackUntil = now + ground.backTicks;
                groundCoolUntil = groundBackUntil + ground.cooldown;
            }
            if (now >= groundBackUntil) return;
        }
        double dx = s.self.pos.x() - v.pos.x(), dz = s.self.pos.z() - v.pos.z(), d = Math.hypot(dx, dz);
        Vec3 eye = v.pos.add(new Vec3(0, v.eyeHeight, 0));
        // 作者 11-04「走位的话跑跳跳到背后，横向斜走也行」：他已起跳 → 朝他身后疾跑跳、从弹道底下穿过去（对穿，相对速度相加）；
        // 他还站在地上 → 后退加横移斜着走开（正后方退一路在他弹道线上，跳砸水平比后退快）
        if (!groundShield && hop && d > 1e-3) {
            if (hopRun == null) hopRun = hopRun(s, v, -dx / d, -dz / d);
            Vec3 behind = new Vec3(s.self.pos.x() + hopRun[0] * ground.keep, s.self.eye.y(), s.self.pos.z() + hopRun[1] * ground.keep);
            out.submit(Intent.of(run).band(Band.ESCAPE).subPriority(3).put(Channel.LOOK, Aim.steady(behind))
                    .put(Channel.MOVE_PLANAR, new Move(1, 0)).put(Channel.SPRINT, Boolean.TRUE).put(Channel.JUMP, s.self.onGround && s.self.sprinting && Math.hypot(s.self.vel.x(), s.self.vel.z()) > 0.1));
            groundFirst(now, MaceDefence.Choice.SIDESTEP, hop);
            return;
        }
        boolean back = !groundShield && d < ground.keep && (d < 1e-3 || MaceDefence.safeAhead(s, dx / d, dz / d));
        if (back) {
            out.submit(Intent.of(run).band(Band.ESCAPE).subPriority(3).put(Channel.LOOK, Aim.steady(eye))
                    .put(Channel.MOVE_PLANAR, new Move(-1, groundSide)).put(Channel.SPRINT, Boolean.FALSE));
            groundFirst(now, MaceDefence.Choice.SIDESTEP, hop);
        } else if (shieldOk && (groundShield || d < ground.keep)) {
            Intent it = Intent.of(run).band(Band.REFLEX).subPriority(1)
                    .put(Channel.LOOK, Aim.track(eye, Aim.angularRadius(0.3, Math.max(0.5, eye.sub(s.self.eye).length()))))
                    .put(Channel.MOUSE_R, Button.HOLD);
            it.minHold = true;
            out.submit(it);
            groundFirst(now, MaceDefence.Choice.SHIELD, hop);
        }
    }

    /** 这一跳往哪跑，起跑时定死：看得见身后的人以后，每 tick 按他的另一侧重算会在穿过去以后掉头 */
    double[] hopRun;
    double[] hopRun(Snapshot s, Snapshot.ThreatView v, double tx, double tz) {
        DiveForecast.Body him = new DiveForecast.Body(v.pos.x(), v.pos.y(), v.pos.z(), v.vel.x(), v.vel.y(), v.vel.z());
        DiveForecast.Body me = new DiveForecast.Body(s.self.pos.x(), s.self.pos.y(), s.self.pos.z(), s.self.vel.x(), 0, s.self.vel.z());
        for (int deg : HOP_RUNS) {
            double a = Math.toRadians(deg), x = tx * Math.cos(a) - tz * Math.sin(a), z = tx * Math.sin(a) + tz * Math.cos(a);
            int turn = defence.turnTicks.applyAsInt((int) Math.ceil(Math.abs(Angles.wrap(Ballistics.yawTo(x, z) - s.self.yaw))));
            if (MaceDefence.safeAhead(s, x, z) && DiveForecast.escapes(him, 0, 0, me, x, z, turn, s.self.pos.y())) return new double[]{x, z};
        }
        return new double[]{tx, tz};
    }

    /** 先试从他底下穿过去，再往两侧偏 */
    static final int[] HOP_RUNS = {0, 30, -30, 60, -60, 90, -90, 135, -135, 180};
    void groundFirst(long now, MaceDefence.Choice c, boolean hop) {
        if (groundReported) return;
        groundReported = true;
        defence.listener.groundActed(now, c, hop);
    }

    void groundEnd() {
        groundId = -1;
        hopRun = null;
        groundDecided = groundShield = groundReported = false;
        groundBackUntil = groundCoolUntil = Long.MIN_VALUE / 2;
    }
}
