package io.github.noncontextual.playerecho.brain.skill.idle;

import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.Ballistics;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Steer;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.DistJson;
import io.github.noncontextual.playerecho.brain.data.JsonReq;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import com.google.gson.JsonObject;

/**
 * 空闲的第二套引擎（docs/research/input_composition.md，AC-IDLE-13..16）：每个原版输入通道一条小链，同一 tick 可以同时动——
 * 移动键（走向闲逛落点，世界方向交给输入层按当前朝向量化成 WASD，所以边走边转头会自然按出斜向 / 横移）、步态（走 / 疾跑）、跳（成串）、
 * 潜行（点一下 / 按住）、鼠标（隔一段换一个看的方向或看队友）、快捷栏（成串滚、隔一阵切回武器）、左键（挥空）、右键（饿了吃）。
 * 一个共享的投入度潜状态（挂机 / 闲晃 / 手痒，半马尔可夫）同时调各通道速率；原版硬约束在出键时过一遍；软耦合：
 * 走着时起跳 × jumpWhileWalking、看着队友时潜行切换 × sneakLookingAtMate、吃东西时不挥手不切格；4w2（AC-IDLE-19）加疾跑中连跳、走着蹲、
 * 附近来回跑跳。新组合不改各通道每分钟次数：连跳的起跳记进 jump 预算、走着蹲的按下记进 sneak 预算、来回跑跳整段只算一次开始走。
 * 每 tick 只比较各通道的下一事件时刻，事件发生才抽随机数（指数等待）。
 */
final class IdleCompose {
    enum Engage { AFK, WANDER, RESTLESS }

    private static final int E = Engage.values().length;

    record Params(double share, Dist[] engageDwell, java.util.Map<String, double[]> mix, double[] walk, double[] jump, double[] sneak, double[] hotbar,
                  double[] swing, double eat, double jumpBurst, double hotbarBurst, Dist[] gazeGap, double[] sprintWalk, double jumpWhileWalking,
                  double sneakAtMate, double holdShare, Dist tap, Dist hold, Dist restore, java.util.Map<String, Double> gazeScale,
                  double sprintHop, double sneakWalk, double[] shuttle, Dist shuttlePoints, Dist shuttleLegs) {
        /** 只缩放新一串动作的频率；串内节奏、投入度、吃东西与原版安全规则不变。 */
        Params scaled(double scale) {
            if (scale == 1) return this;
            Dist[] gaze = new Dist[E];
            for (int i = 0; i < E; i++) {
                Dist gap = gazeGap[i];
                gaze[i] = (Dist.Custom) rng -> scale > 0 ? gap.sample(rng) / scale : Long.MAX_VALUE / 4.0;
            }
            return new Params(share, engageDwell, mix, scaled(walk, scale), scaled(jump, scale), scaled(sneak, scale),
                    scaled(hotbar, scale), scaled(swing, scale), eat, jumpBurst, hotbarBurst, gaze, sprintWalk, jumpWhileWalking,
                    sneakAtMate, holdShare, tap, hold, restore, gazeScale, sprintHop, sneakWalk, shuttle, shuttlePoints, shuttleLegs);
        }

        private static double[] scaled(double[] rates, double scale) {
            return java.util.Arrays.stream(rates).map(rate -> rate * scale).toArray();
        }

        static Params of(JsonObject o) {
            JsonObject en = o.getAsJsonObject("engagement"), r = o.getAsJsonObject("rate"), b = o.getAsJsonObject("burst"), cp = o.getAsJsonObject("couple"),
                    sn = o.getAsJsonObject("sneak"), sh = o.getAsJsonObject("shuttle");
            java.util.Map<String, double[]> mix = new java.util.HashMap<>();
            JsonObject mx = en.getAsJsonObject("mix");
            for (String k : mx.keySet()) mix.put(k, row(mx.getAsJsonObject(k)));
            return new Params(o.get("share").getAsDouble(), dists(en.getAsJsonObject("dwell")), mix, row(r.getAsJsonObject("walk")), row(r.getAsJsonObject("jump")),
                    row(r.getAsJsonObject("sneak")), row(r.getAsJsonObject("hotbar")), row(r.getAsJsonObject("swing")), r.get("eat").getAsDouble(),
                    b.get("jump").getAsDouble(), b.get("hotbar").getAsDouble(), dists(o.getAsJsonObject("gazeGap")), row(o.getAsJsonObject("sprintWalk")),
                    cp.get("jumpWhileWalking").getAsDouble(), cp.get("sneakLookingAtMate").getAsDouble(), sn.get("holdShare").getAsDouble(),
                    DistJson.parse(sn.get("tap")), DistJson.parse(sn.get("hold")), DistJson.parse(o.get("restore")), scales(o.getAsJsonObject("gazeScale")),
                    JsonReq.valueOrDefault(cp, "sprintHop", "idleCouple.sprintHop").getAsDouble(),
                    JsonReq.valueOrDefault(cp, "sneakWalk", "idleCouple.sneakWalk").getAsDouble(),
                    sh == null ? new double[E] : row(sh.getAsJsonObject("share")), sh == null ? null : DistJson.parse(sh.get("points")),
                    sh == null ? null : DistJson.parse(sh.get("legs")));
        }

        private static java.util.Map<String, Double> scales(JsonObject o) {
            java.util.Map<String, Double> m = new java.util.HashMap<>();
            if (o != null) for (String k : o.keySet()) m.put(k, o.get(k).getAsDouble());
            return m;
        }

        private static double[] row(JsonObject o) {
            double[] v = new double[E];
            for (Engage e : Engage.values()) v[e.ordinal()] = o.has(e.name()) ? o.get(e.name()).getAsDouble() : 0;
            return v;
        }

        private static Dist[] dists(JsonObject o) {
            Dist[] d = new Dist[E];
            for (Engage e : Engage.values()) d[e.ordinal()] = DistJson.parse(o.get(e.name()));
            return d;
        }
    }

    private final Params q;
    private final Idle.Params p;
    private double[] mix;
    private Engage engage = Engage.WANDER;
    /** 习惯钉住的投入度（GameTest、单元测试；null = 按链走） */
    private Engage pinned;
    private String pinName;
    private long engageUntil = Long.MIN_VALUE;
    // ---------------- 各通道 ----------------
    private long walkAt, jumpAt, sneakAt, hotbarAt, swingAt, eatAt, gazeAt;
    private boolean walking, sprintWanted, sneakDown, eating;
    private Vec3 goal;
    private double heading;
    private long walkUntil, sneakUp, jumpPressed = Long.MIN_VALUE, eatUntil, restoreAt = Long.MAX_VALUE, hotbarStepAt;
    private int jumpsLeft, hotbarLeft, hotbarSlot = -1, hotbarDir = 1;
    private int pendingHotbar = -1;
    private int lookMate = -1;
    /** 这段走动整段连跳 / 整段按住潜行（4w2） */
    private boolean hopping, sneakWalking;
    /** 附近来回跑跳：落点、当前段的下标、还剩几段（0 = 不在来回跑跳） */
    private final Vec3[] shuttlePts = new Vec3[3];
    private int shuttleN, shuttleIdx, shuttleLeft;
    private boolean shuttleHop;
    private double gazeYaw, gazePitch;
    private boolean started;
    /** 走起来以后、下一次换视线之前看路 */
    private boolean lookRoad;
    private long gazeSet = Long.MIN_VALUE;
    /** 这一 tick 之前什么都不会发生（静默快路）；视线已到位 */
    private long quietUntil = Long.MIN_VALUE;
    private boolean lookDone;
    private Aim aim;
    private double aimYaw, aimPitch;
    private Vec3 aimEye;
    private Intent lookIntent;
    private Aim lookAim;
    /** 复用的常量捆（按着跳 / 按着潜行）与移动捆；仲裁只读申请，值都不可变（AC-IDLE-16） */
    private Intent jumpIntent, sneakIntent, moveIntent;
    private double moveHeading;
    private boolean moveSprint;
    /** 疾跑段离落点不足这个距离就松键（疾跑 0.28 格 / tick，松键后滑约 0.34 格） */
    static final double SPRINT_COAST = 0.7;
    /** 离落点不足这个距离不再起跳（疾跑跳一下水平约 2 格，免得冲过落点） */
    static final double HOP_STOP = 1.5;
    /** 疾跑 / 连跳的冲出余量：落点往前这么多格也要过落点检查（连跳同输入层 BotInput.HOP_AHEAD） */
    static final double SPRINT_OVERRUN = 1.0, HOP_OVERRUN = 2.0;
    /** 换视线后一直按着鼠标的 tick 数 */
    static final int SETTLE = 4;
    /** 硬约束拦下的次数（想做、被原版规则挡掉；照报） */
    int blocked;

    IdleCompose(Params q, Idle.Params p) {
        this.q = q;
        this.p = p;
    }

    Engage engagement() {
        return engage;
    }

    /** 习惯 idle.compose.engagement = afk / wander / restless 钉住投入度（每次决策都看） */
    void pin(String name) {
        if (name == pinName) return;
        pinName = name;
        pinned = switch (name) {
            case "afk" -> Engage.AFK;
            case "wander" -> Engage.WANDER;
            case "restless" -> Engage.RESTLESS;
            default -> null;
        };
    }

    /** 本兵风格的视线间隔倍数（爱四处看的 &lt; 1） */
    private double gazeScale = 1;

    void drawHabits(String style, Rng rng) {
        gazeScale = q.gazeScale.getOrDefault(style, 1.0);
        double[] m = q.mix.getOrDefault(style, q.mix.get("lookAround"));
        // 每兵把风格的投入度份额按 Dirichlet(6 × 份额) 抖一下
        double[] a = new double[E];
        for (int i = 0; i < E; i++) a[i] = 6 * m[i];
        mix = Idle.dirichlet(a, rng);
    }

    /** 刚进空闲（或离开过）：重排各通道的下一事件 */
    void enter(Snapshot s, Rng rng) {
        if (!started) {
            engage = pinned != null ? pinned : draw(mix, rng);
            engageUntil = s.tick + Math.round(q.engageDwell[engage.ordinal()].sample(rng));
            started = true;
        }
        walking = false;
        eating = false;
        sneakDown = false;
        hopping = sneakWalking = false;
        shuttleLeft = shuttleN = 0;
        jumpsLeft = hotbarLeft = 0;
        pendingHotbar = -1;
        reschedule(s.tick, rng);
        gazeAt = s.tick;
        quietUntil = Long.MIN_VALUE;
        lookDone = false;
    }

    private void reschedule(long now, Rng rng) {
        int e = engage.ordinal();
        walkAt = now + wait(q.walk[e], rng);
        jumpAt = now + wait(q.jump[e] / q.jumpBurst, rng);
        sneakAt = now + wait(q.sneak[e], rng);
        hotbarAt = now + wait(q.hotbar[e] / q.hotbarBurst, rng);
        swingAt = now + wait(q.swing[e], rng);
        eatAt = now + wait(q.eat, rng);
    }

    /** 每分钟 rate 次的指数等待（tick）；rate ≤ 0 = 永不 */
    private static long wait(double perMin, Rng rng) {
        if (perMin <= 0) return Long.MAX_VALUE / 4;
        return 1 + Math.round(-Math.log(Math.max(1e-12, 1 - rng.nextDouble())) * 1200.0 / perMin);
    }

    private static Engage draw(double[] w, Rng rng) {
        double sum = 0;
        for (double v : w) sum += v;
        double r = rng.nextDouble() * sum;
        for (Engage e : Engage.values()) {
            r -= w[e.ordinal()];
            if (r < 0) return e;
        }
        return Engage.WANDER;
    }

    /**
     * 本 tick 的输入。settle = 刚进空闲还不走；lookOnly = 归队前的停顿，只动鼠标；walkHome = 站的地方不安全，走回站位（AC-IDLE-12）
     */
    void tick(SkillRun r, SkillContext c, IntentSink out, Idle idle, boolean settle, boolean lookOnly, boolean walkHome) {
        Snapshot s = c.snap;
        Rng rng = c.rng;
        long now = s.tick;
        // 静默 tick：没有通道在动、下一个事件还没到、视线已到位——只做这几次比较就返回（AC-IDLE-16）
        if (now < quietUntil && !walkHome && !walking && !eating && !sneakDown && jumpsLeft == 0 && hotbarLeft == 0 && lookDone && lookMate < 0) return;
        // 快路：没在走、没在吃、没在滚快捷栏、没盯着队友、各事件都没到，只剩视线没到位 / 按着潜行 / 一串跳没跳完——只走这几段，
        // 输出与状态和完整一 tick 逐项相同（同序：视角、跳、潜行；AC-IDLE-16，4w2 后非静默 tick 里这类占八成以上，完整走一遍各通道的判断占了大头）。
        // lookOnly 只看视线与投入度两个事件、松潜行、不跳，与完整一 tick 的提前返回一致
        if (!walkHome && !walking && !eating && hotbarLeft == 0 && lookMate < 0 && !s.self.usingItem
                && (pinned == null || engage == pinned) && now < gazeAt && now < engageUntil) {
            long next = Math.min(gazeAt, engageUntil);
            if (lookOnly) {
                sneakDown = false;
                look(r, out, s, now);
                quietUntil = next;
                return;
            }
            long events = Math.min(Math.min(Math.min(walkAt, jumpAt), Math.min(sneakAt, hotbarAt)), Math.min(Math.min(swingAt, eatAt), restoreAt));
            if (now < events) {
                if (sneakDown && now >= sneakUp) sneakDown = false;
                look(r, out, s, now);
                // 首领正对着我打招呼：注意力转过去，不再起新的小跳（不然站不稳、回应永远开始不了，问候 compose 测试 11-05）
                if (s.idle.greetingSelected) jumpsLeft = 0;
                if (jumpsLeft > 0 && now > jumpPressed + 2) hop(idle, r, out, now, s.self.onGround);
                if (sneakDown) out.submit(sneakIntent(r));
                quietUntil = Math.min(next, events);
                if (settle) quietUntil = Math.min(quietUntil, now + 1);
                return;
            }
        }
        // ---------------- 投入度 ----------------
        if (pinned != null && engage != pinned) {
            engage = pinned;
            reschedule(now, rng);
        } else if (pinned == null && now >= engageUntil) {
            double[] w = mix.clone();
            w[engage.ordinal()] = 0;
            Engage next = draw(w, rng);
            if (next != engage) {
                engage = next;
                reschedule(now, rng);
            }
            engageUntil = now + Math.round(q.engageDwell[engage.ordinal()].sample(rng));
        }
        int e = engage.ordinal();
        boolean ground = s.self.onGround;
        // Only release a meal this idle run started. Sustain can be eating in parallel.
        boolean wasEating = eating;
        eating = eating && now < eatUntil && Idle.idleFood(s);
        // 右键（饿了吃）的事件先定：这一 tick 开吃，同一 tick 的疾跑、切格、左键就要让开
        if (!lookOnly && !eating && now >= eatAt) {
            if (Idle.idleFood(s) && !s.self.usingItem) {
                eating = true;
                eatUntil = now + p.eatMaxTicks();
                idle.eats++;
            }
            eatAt = now + wait(q.eat, rng);
        }
        boolean using = eating || s.self.usingItem;
        // ---------------- 鼠标 ----------------
        if (now >= gazeAt) {
            gaze(s, rng);
            gazeSet = now;
            lookDone = false;
            gazeAt = now + Math.max(1, Math.round(q.gazeGap[e].sample(rng) * gazeScale));
        }
        Snapshot.IdleView.Mate mate = lookMate < 0 ? null : s.idle.mate(lookMate);
        // ---------------- 潜行：点一下 / 按住；看着队友时更密（先于疾跑定，潜行挡疾跑） ----------------
        if (sneakDown && now >= sneakUp) sneakDown = false;
        if (!lookOnly && !sneakDown && now >= sneakAt) {
            sneakDown = true;
            sneakUp = now + Math.max(1, Math.round((rng.nextDouble() < q.holdShare ? q.hold : q.tap).sample(rng)));
            idle.crouches++;
            sneakAt = now + wait(q.sneak[e] * (mate != null ? q.sneakAtMate : 1), rng);
        }
        if (lookOnly) sneakDown = false;
        // ---------------- 移动键 ----------------
        if (walkHome) {
            Vec3 spot = s.idle.spot;
            endCouplings();
            startWalk(s, new Vec3(spot.x(), s.self.pos.y(), spot.z()), false);
        } else if (!walking && !lookOnly && !settle && now >= walkAt) {
            if (!(rng.nextDouble() < q.shuttle[e] && beginShuttle(s, c, rng, idle))) {
                Vec3 g = Idle.walkGoal(s, c, rng);
                if (g != null) {
                    // 疾跑走松键后冲出约 SPRINT_OVERRUN：冲出的那段也要过落点检查（同跑跳 / 来回跑），过不了就走着去（作者 11-20 小动作不去边上）
                    boolean sprint = rng.nextDouble() < q.sprintWalk[e] && clearAhead(s, g, SPRINT_OVERRUN);
                    startWalk(s, g, sprint);
                    if (walking && sprint) hopping = rng.nextDouble() < q.sprintHop && clearAhead(s, g, HOP_OVERRUN);
                    else if (walking && !sneakDown && rng.nextDouble() < q.sneakWalk) {
                        // 走着蹲：整段按住，这次按下记进潜行的速率预算
                        sneakWalking = sneakDown = true;
                        sneakUp = walkUntil;
                        idle.crouches++;
                        idle.sneakWalks++;
                        if (q.sneak[e] > 0) sneakAt = Math.max(sneakAt, now) + Math.round(1200 / q.sneak[e]);
                    }
                }
            }
            walkAt = now + wait(q.walk[e], rng);
        }
        if (walking) {
            boolean arrived = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, goal) <= (sprintWanted ? SPRINT_COAST : Idle.COAST)
                    || Math.abs(Angles.wrap(Ballistics.yawTo(s.self.pos, goal) - heading)) > 90;
            if (lookOnly || arrived || now >= walkUntil) {
                walking = false;
                if (sneakWalking) sneakDown = false;
                sneakWalking = hopping = false;
                // 来回跑跳：到了就同一 tick 接下一段（整段算一次开始走）；超时 = 被挡住，收尾
                if (shuttleLeft > 0 && arrived && !lookOnly && !walkHome) nextLeg(s, idle);
                else shuttleLeft = shuttleN = 0;
            }
        }
        boolean sprintOn = false;
        if (walking) {
            double toGoal = Ballistics.yawTo(s.self.pos, goal);
            if (Math.abs(Angles.wrap(toGoal - heading)) > Idle.REAIM) heading = toGoal;
            double rad = Math.toRadians(heading);
            // 步态：疾跑只在走着、没潜行、没用物品时（原版：潜行 / 用物品挡疾跑）；和移动键同一捆
            boolean sprint = sprintWanted && !sneakDown && !using;
            sprintOn = sprint;
            if (sprintWanted && !sprint) blocked++;
            // 航向锁定（偏过 REAIM 才重新对准），多数 tick 是同一捆：同航向、同步态、同申请者就复用
            if (moveIntent == null || moveHeading != heading || moveSprint != sprint || moveIntent.owner() != r) {
                moveIntent = Intent.of(r).put(Channel.MOVE_PLANAR, new Steer(-Math.sin(rad), Math.cos(rad))).put(Channel.SPRINT, sprint);
                moveHeading = heading;
                moveSprint = sprint;
            }
            // Releasing only the sprint key while holding W preserves the native sprint latch.
            if (s.self.sprinting && (sneakDown || using))
                out.submit(Intent.of(r).put(Channel.MOVE_PLANAR, Move.NONE).put(Channel.SPRINT, false));
            else out.submit(moveIntent);
        }
        if (mate != null) out.submit(Intent.of(r).put(Channel.LOOK, Aim.steady(mate.eye)));
        else look(r, out, s, now);
        if (lookOnly) {
            quietUntil = Math.min(gazeAt, engageUntil);
            return;
        }
        // ---------------- 跳：成串，只在着地时按（原版只有着地能起跳） ----------------
        boolean hopNow = hopping && sprintOn && io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, goal) > HOP_STOP;
        if (hopNow) {
            // 疾跑中连跳：着地就跳；每跳一下把下一串普通起跳往后推一个平均间隔（jump 每分钟次数不变）
            if (ground && now > jumpPressed + 2) {
                out.submit(jumpIntent(r));
                jumpPressed = now;
                idle.jumps++;
                idle.sprintHops++;
                if (q.jump[e] > 0) jumpAt = Math.max(jumpAt, now) + Math.round(1200 / q.jump[e]);
            }
        } else if (jumpsLeft == 0 && now >= jumpAt) {
            jumpsLeft = geometric(q.jumpBurst, rng);
            double rate = q.jump[e] / q.jumpBurst * (walking ? q.jumpWhileWalking : 1);
            jumpAt = now + wait(rate, rng);
        }
        if (s.idle.greetingSelected) jumpsLeft = 0;
        if (jumpsLeft > 0 && now > jumpPressed + 2 && !hopNow) hop(idle, r, out, now, ground);
        // ---------------- 潜行（状态在疾跑之前已定） ----------------
        if (sneakDown) out.submit(sneakIntent(r));
        // ---------------- 右键：饿了吃（按住；吃的时候不切格、不挥手） ----------------
        if (eating) {
            out.submit(Intent.of(r).put(Channel.HOTBAR, ItemIds.FOOD).put(Channel.MOUSE_R, Button.HOLD));
            restoreAt = now + 10;
        } else if (wasEating && s.self.usingItem && s.inv.selected == s.inv.slotOf(ItemIds.FOOD)) {
            out.submit(Intent.of(r).put(Channel.MOUSE_R, Button.RELEASE));
        }
        // ---------------- 快捷栏：成串滚，停一阵切回武器 ----------------
        if (hotbarLeft == 0 && now >= hotbarAt) {
            hotbarLeft = Integer.bitCount(s.idle.hotbarUsed) >= 2 ? geometric(q.hotbarBurst, rng) : 0;
            hotbarSlot = s.inv.selected;
            pendingHotbar = -1;
            hotbarDir = rng.nextBoolean() ? 1 : -1;
            hotbarStepAt = now;
            hotbarAt = now + wait(q.hotbar[e] / q.hotbarBurst, rng);
        }
        if (hotbarLeft > 0 && now >= hotbarStepAt) {
            if (using) {
                blocked++;
                hotbarLeft = 0;
                pendingHotbar = -1;
            } else {
                // 七成滚轮一格一格滚，三成数字键直接按到一格有东西的
                if (pendingHotbar < 0) pendingHotbar = rng.nextDouble() < 0.7 ? Math.floorMod(hotbarSlot + hotbarDir, 9) : usedSlot(s, rng);
                if (!idle.maySelect(s, pendingHotbar)) hotbarStepAt = now + 1;
                else {
                    hotbarSlot = pendingHotbar; pendingHotbar = -1;
                    out.submit(Intent.of(r).put(Channel.HOTBAR, new HotbarSlot(hotbarSlot)));
                    idle.hotbarSwitches++;
                    hotbarLeft--;
                    hotbarStepAt = now + Math.round(p.hotbarGap().sample(rng));
                    if (hotbarLeft == 0) restoreAt = now + Math.round(q.restore.sample(rng));
                }
            }
        }
        if (hotbarLeft == 0 && !using && now >= restoreAt) {
            String weapon = s.inv.slotOf(ItemIds.SWORD) >= 0 ? ItemIds.SWORD : s.inv.slotOf(ItemIds.AXE) >= 0 ? ItemIds.AXE : null;
            if (weapon == null || s.inv.selected == s.inv.slotOf(weapon)) restoreAt = Long.MAX_VALUE;
            else out.submit(Intent.of(r).put(Channel.HOTBAR, weapon));
        }
        // ---------------- 左键：挥空（身边有自己人、吃东西时不挥） ----------------
        if (now >= swingAt) {
            if (using || Idle.nearestMate(s) <= p.swingClear()) blocked++;
            else {
                out.submit(Intent.of(r).put(Channel.MOUSE_L, Button.CLICK));
                idle.swings++;
            }
            swingAt = now + wait(q.swing[e], rng);
        }
        quietUntil = Math.min(Math.min(Math.min(gazeAt, engageUntil), Math.min(walkAt, jumpAt)),
                Math.min(Math.min(sneakAt, hotbarAt), Math.min(Math.min(swingAt, eatAt), restoreAt)));
        if (settle) quietUntil = Math.min(quietUntil, now + 1);
    }

    /** 视角：只在离要看的方向还差 0.5° 以上时动鼠标（到了就不动，挂机时大多数 tick 一个按键都不出）；走着时先看路 */
    private void look(SkillRun r, IntentSink out, Snapshot s, long now) {
        boolean road = walking && lookRoad;
        double ty = road ? heading : gazeYaw, tp = road ? 0 : gazePitch;
        // 换视线后的头 SETTLE tick 一直按着（转头模型有加速、过冲、回正），之后只在还差 0.5° 以上时才动
        if (now < gazeSet + SETTLE || Math.abs(Angles.wrap(ty - s.self.yaw)) > 0.5 || Math.abs(tp - s.self.pitch) > 0.5) {
            lookDone = false;
            // 同一个方向、眼睛没动（站着）就复用上次算好的瞄点
            if (aim == null || ty != aimYaw || tp != aimPitch || !s.self.eye.equals(aimEye)) {
                double y = Math.toRadians(ty), pr = Math.toRadians(tp), cp = Math.cos(pr);
                aim = Aim.steady(new Vec3(s.self.eye.x() - Math.sin(y) * cp * 8, s.self.eye.y() - Math.sin(pr) * 8, s.self.eye.z() + Math.cos(y) * cp * 8));
                aimYaw = ty;
                aimPitch = tp;
                aimEye = s.self.eye;
            }
            // 同一个瞄点、同一个申请者：复用上一 tick 的那捆（Aim 不可变，仲裁只读；站着等视线到位时每 tick 都在重发同一捆）
            if (lookIntent == null || lookAim != aim || lookIntent.owner() != r) {
                lookIntent = Intent.of(r).put(Channel.LOOK, aim);
                lookAim = aim;
            }
            out.submit(lookIntent);
        } else if (!road) {
            lookDone = true;
        }
    }

    private Intent jumpIntent(SkillRun r) {
        if (jumpIntent == null || jumpIntent.owner() != r) jumpIntent = Intent.of(r).put(Channel.JUMP, true);
        return jumpIntent;
    }

    private Intent sneakIntent(SkillRun r) {
        if (sneakIntent == null || sneakIntent.owner() != r) sneakIntent = Intent.of(r).put(Channel.SNEAK, true);
        return sneakIntent;
    }

    /** 正在来回跑跳（GameTest 照报） */
    boolean shuttling() {
        return shuttleN > 0 && walking;
    }

    private void endCouplings() {
        if (sneakWalking) sneakDown = false;
        hopping = sneakWalking = false;
        shuttleLeft = shuttleN = 0;
    }

    /** 附近来回跑跳：落点走闲逛的同一入口（Idle.walkGoal，半径跟 walkRadius），2–3 个点往返 legs 段疾跑；起不了头返回 false */
    private boolean beginShuttle(Snapshot s, SkillContext c, Rng rng, Idle idle) {
        if (q.shuttlePoints == null || q.shuttleLegs == null) return false;
        int n = (int) Math.max(2, Math.min(shuttlePts.length, Math.round(q.shuttlePoints.sample(rng))));
        shuttleN = 0;
        for (int k = 0; k < n; k++) {
            Vec3 g = Idle.walkGoal(s, c, rng);
            if (g == null) break;
            shuttlePts[shuttleN++] = g;
        }
        if (shuttleN < 2) {
            shuttleN = 0;
            return false;
        }
        shuttleLeft = (int) Math.max(2, Math.round(q.shuttleLegs.sample(rng)));
        shuttleIdx = -1;
        shuttleHop = rng.nextDouble() < q.sprintHop;
        if (!nextLeg(s, idle)) return false;
        idle.shuttles++;
        return true;
    }

    /** 下一段：从当前位置重查到落点的直线 + 冲出余量（Idle.clearWalk 同一套），查不过收尾 */
    private boolean nextLeg(Snapshot s, Idle idle) {
        for (int tries = 0; tries < shuttleN; tries++) {
            shuttleIdx = (shuttleIdx + 1) % shuttleN;
            Vec3 g = shuttlePts[shuttleIdx];
            if (io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, g) < 1.0) continue;
            if (!clearAhead(s, g, shuttleHop ? HOP_OVERRUN : SPRINT_OVERRUN)) break;
            startWalk(s, g, true);
            hopping = shuttleHop;
            shuttleLeft--;
            idle.shuttleLegs++;
            return true;
        }
        shuttleLeft = shuttleN = 0;
        return false;
    }

    /** 落点和落点往前 over 格（沿走过去的方向）的整条直线都过 Idle.clearWalk */
    private static boolean clearAhead(Snapshot s, Vec3 g, double over) {
        double d = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, g);
        if (d < 1e-6) return Idle.clearWalk(s, g);
        double k = (d + over) / d;
        return Idle.clearWalk(s, new Vec3(s.self.pos.x() + (g.x() - s.self.pos.x()) * k, g.y(), s.self.pos.z() + (g.z() - s.self.pos.z()) * k));
    }

    private void startWalk(Snapshot s, Vec3 g, boolean sprint) {
        if (io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, g) < 0.6) return;
        goal = g;
        heading = Ballistics.yawTo(s.self.pos, g);
        walking = true;
        sprintWanted = sprint;
        walkUntil = s.tick + Idle.WALK_TIMEOUT;
        // 走起来先看路（下一次换视线前）
        lookMate = -1;
        lookRoad = true;
    }

    /** 四个方向各自多久没看就该看一眼（tick）；换视线时有这么大的份额用来看最久没看的方向 */
    private static final int WATCH_EVERY = 100;
    private static final double WATCH_SHARE = 0.6;
    private final long[] watched = {Long.MIN_VALUE, Long.MIN_VALUE, Long.MIN_VALUE, Long.MIN_VALUE};

    /** 最久没看、超过 WATCH_EVERY 的方向（× 90° 是它的 yaw），没有为 -1；正对着的方向记成刚看过 */
    int unwatched(double yaw, long now) {
        int old = -1;
        for (int i = 0; i < 4; i++) {
            if (watched[i] == Long.MIN_VALUE || Math.abs(Angles.wrap(i * 90 - yaw)) <= 60) watched[i] = now;
            if (now - watched[i] > WATCH_EVERY && (old < 0 || watched[i] < watched[old])) old = i;
        }
        return old;
    }

    /** 换一次视线：同 Idle 的环顾（看得见的自己人按距离 / 首领加权，否则随机偏一个方向）；挂机时多是原地小偏 */
    private void gaze(Snapshot s, Rng rng) {
        lookRoad = false;
        int behind = unwatched(s.self.yaw, s.tick);
        if (behind >= 0 && rng.nextDouble() < WATCH_SHARE) {
            lookMate = -1;
            gazeYaw = Angles.wrap(behind * 90 + (rng.nextDouble() - 0.5) * 60);
            gazePitch = Math.max(-Idle.GLANCE_PITCH_MAX, Math.min(Idle.GLANCE_PITCH_MAX, rng.nextGaussian() * Idle.GLANCE_PITCH_SD));
            return;
        }
        lookMate = Idle.glanceMate(s, p.lookAtMate(), rng);
        if (lookMate >= 0) return;
        double sd = engage == Engage.AFK ? Idle.GLANCE_YAW_SD / 3 : Idle.GLANCE_YAW_SD;
        gazeYaw = s.self.yaw + Math.max(-Idle.GLANCE_YAW_MAX, Math.min(Idle.GLANCE_YAW_MAX, rng.nextGaussian() * sd));
        gazePitch = Math.max(-Idle.GLANCE_PITCH_MAX, Math.min(Idle.GLANCE_PITCH_MAX, rng.nextGaussian() * Idle.GLANCE_PITCH_SD));
    }

    private static int usedSlot(Snapshot s, Rng rng) {
        int used = s.idle.hotbarUsed, n = Integer.bitCount(used);
        if (n == 0) return s.inv.selected;
        int k = rng.nextInt(n);
        for (int i = 0; i < 9; i++) if ((used & (1 << i)) != 0 && k-- == 0) return i;
        return s.inv.selected;
    }

    /** 均值 mean（≥ 1）的几何分布 */
    private static int geometric(double mean, Rng rng) {
        double pStop = 1 / Math.max(1, mean);
        int n = 1;
        while (rng.nextDouble() > pStop && n < 20) n++;
        return n;
    }

    /** 一串小跳里的下一下；人还在空中就记一次没跳成 */
    private void hop(Idle idle, SkillRun r, IntentSink out, long now, boolean ground) {
        if (ground) {
            out.submit(jumpIntent(r));
            jumpPressed = now;
            jumpsLeft--;
            idle.jumps++;
        } else {
            blocked++;
        }
    }
}
