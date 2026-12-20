package io.github.noncontextual.playerecho.brain.skill.mobility;

import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.control.route.ItemCounts;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.DescendView;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.TierLerp;
import io.github.noncontextual.playerecho.brain.skill.flight.TravelGlide;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 虚空里的自救：珍珠、滑翔、重选 */
public final class VoidCrossing {
    private final Descend descend;

    VoidCrossing(Descend descend) {
        this.descend = descend;
    }

    /**
     * 这次下落里扔过、没救上的珍珠落点（落到了却还在往致命处掉 / 珍珠没传送就没了）：探针解珍珠时跳过它们（design/fall_rescue.md §4）。
     * 失败记在落点上、不记在做法上：珍珠这种做法用不用得上每 tick 按探针的解重判，回去的那层够不着了、往下的窗口晚些照样打开；落地 / 入水清空
     */
    final List<Vec3> pearlMisses = new ArrayList<>();
    /**
     * 探针判为虚空坠落（DescendView.voidFall，按推演、不等下落）：首次判到起等 void.react tick（档挂在身上有的做法的原子：有鞘翅读 glide，
     * 否则 pearlThrow），以 void.missP 整段不救；之后每 tick 看两种做法可不可用，按 voidChoice（效用筛近似平手、习惯破平手）选。
     * 都不可用但身上有东西就下一 tick 再看（扫飞初期水平速度太大、珍珠解不出）；什么都没有就不救
     */
    void voidCheck(SkillContext c) {
        Snapshot s = c.snap;
        DescendView d = s.descend;
        long now = s.tick;
        if (Descend.down(s)) return;
        // 短程跳照计划在飞（作者 2026-11-17，FollowLift.hopOnPlan）：走下坑沿、往下滑过坑是计划内的，不当虚空坠落接管（ac_flight_bridge_1_downhill 实测这里补了一发烟花）
        if (s.lift.hopOnPlan) return;
        // 鞘翅回程（§2.3）：自己在滑翔、滑不回落脚点也飞不起来了，同样按反应 / 失手接管、朝落脚点飞回去
        if (!d.voidFall && !d.glideVoid || descend.voidDecided) return;
        boolean hasE = Descend.hasElytra(s), hasP = ItemCounts.of(s).inHotbar(ItemCounts.Item.PEARL);
        if (!descend.voidReacted && descend.voidSeen < 0) {
            descend.voidSeen = now;
            ProfParams vp = TierLerp.of(descend.tiers, c.habit, hasE ? "glide" : "pearlThrow", 0, 3);
            descend.voidReact = vp == null ? 4 : Descend.drawFrom(vp, "void.react", 4, c);
            boolean miss = vp != null && c.rng.nextDouble() < vp.need("void.missP");
            descend.listener.event(String.format(Locale.ROOT, "void seen ticks %d react %d miss %s safe %s%s pearl %s%s", d.voidTicks, descend.voidReact, miss, d.safeAt,
                    d.safeMemory ? " (memory)" : "", d.voidPearl, d.glideVoid ? " gliding" : ""), s);
            if (miss) {
                descend.voidDecided = true;
                return;
            }
        }
        if (!descend.voidReacted && now - descend.voidSeen < descend.voidReact) return;
        descend.voidReacted = true;
        if (!hasE && !hasP) {
            descend.voidDecided = true;
            descend.listener.event("void none", s);
            return;
        }
        boolean[] ok = {hasE && Descend.voidElytraOk(s), hasP && Descend.voidPearlOk(s)};
        double[] u = new double[2];
        int k = descend.rescueMove.voidChoice(c, ok, u);
        if (k < 0) return;
        descend.voidDecided = true;
        Descend.Method m = k == 0 ? Descend.Method.ELYTRA : Descend.Method.PEARL;
        descend.listener.event(String.format(Locale.ROOT, "void %s after %d ticks (ok elytra %s pearl %s, U elytra %.1f pearl %.1f, ticks left %d, goal %s%s)", m.key(), now - descend.voidSeen, ok[0], ok[1], u[0], u[1], d.voidTicks,
                d.safeAt, d.safeMemory ? " memory" : ""), s);
        descend.voidGoal = d.safeAt;
        descend.voidLandingEpisode = new Object();
        descend.voidFailedGoal = null;
        descend.rocketAt = Long.MIN_VALUE / 2;
        // 上一次虚空滑翔落地后还没换回胸甲又掉下去：记住的"原来穿的"仍是那件胸甲，不是身上的鞘翅
        String keepChest = descend.chestBefore != null && !ItemIds.ELYTRA.equals(descend.chestBefore) && ItemIds.ELYTRA.equals(s.self.chestSlot) ? descend.chestBefore : null;
        descend.rescueMove.beginRescue(m, c);
        if (keepChest != null) descend.chestBefore = keepChest;
        descend.voidMode = true;
        // 鞘翅回程的执行质量按档插值（§2.3「档 1 / 2 也会自救」）：瞄准误差、进近时机误差、两发烟花之间的犹豫；档 3 全 0
        glideAimSd = descend.sd("void.glideAimSd");
        // 档 3 的误差为 0 时不抽（不挪动这条随机流，AC-END-4 等档 3 用例逐 tick 不变）
        double asd = descend.sd("void.approachSd");
        approachErr = asd > 0 ? asd * c.rng.nextGaussian() : 0;
        rocketGap = 6 + Math.max(0, (int) Math.round(descend.sd("void.rocketGap")));
        glideErrAt = Long.MIN_VALUE / 2;
        glideErrYaw = glideErrPitch = 0;
    }

    /** 鞘翅回程的误差（度）每 GLIDE_ERR_EVERY tick 重抽一次（真人的手抖与估计偏差不是每 tick 独立的） */
    static final int GLIDE_ERR_EVERY = 10;
    double glideAimSd, approachErr, glideErrYaw, glideErrPitch;
    int rocketGap = 6;
    long glideErrAt;
    /** 这次下落扔过、没救上的珍珠落点（宿主交给 DescendProbe，解珍珠时跳过） */
    public List<Vec3> pearlMisses() {
        return pearlMisses;
    }

    /**
     * 探针的落点解法（safeAt、珍珠解；24 格列扫描 + 最多 16 个落点的弹道）这一 tick 有没有人读（VoidLanding.solve，design/fall_rescue.md §2 开销）：
     * 没接手时只在这次下落的失足自救还会选做法（选做法要知道珍珠用不用得上）；接手后只有虚空、还没扔出去的珍珠、鞘翅读它（鞘翅：ElytraNet 拿 safeAt 当落点提示）。
     * 已选定水桶 / 风弹 / 方块 / 转向、关了失足自救（锤兵：滑翔俯冲是正常打法，空中归 AirRecovery）都不解；探针那边虚空坠落照解（voidCheck 要它）
     */
    public boolean solverWanted() {
        if (descend.phase == Descend.Phase.IDLE) return !descend.rescueDecided && descend.rescueEnabled.getAsBoolean();
        // 失足的珍珠扔出去以后（PEARL_WAIT）解没人读：送没送到看传送计数与自己的珍珠（天路逐 tick：这一段占接手后解的一半）
        return descend.voidMode || descend.method == Descend.Method.PEARL && descend.phase != Descend.Phase.PEARL_WAIT || descend.method == Descend.Method.ELYTRA;
    }

    /**
     * 自救珍珠（虚空 AC-END-1..5 与失足 AC-FALL-7，design/fall_rescue.md §2）：照探针此刻的解（每 tick 跟着自己的速度变、已按转头 tick 核过转得过去）加这一次的瞄准误差。
     * 出手只在两种时候：档 3 按此刻视角扔出去落得上去（voidPearlNow）；档 0–2 转到位（解 + 误差）、或转了 12 tick 还没到位但此刻视角也落得上去（慌了先扔）。
     * 原来档 0–2 转了 12 tick 不管落不落得上去都扔（失足那条更是固定 88° 加"按此刻俯仰来不及就扔"），朝上看着首领时扔出朝上的慢珍珠，人先落地（录像 15_22_21 的 12 次摔死）。
     * 快捷栏只在出手那一 tick 才选珍珠（同 tick 选格再右键）：转头那几 tick 快捷栏让给图腾（TotemSwap 选格 + F）
     */
    void solvedPearl(SkillRun mount, SkillContext c, IntentSink out, int air) {
        Snapshot s = c.snap;
        DescendView d = s.descend;
        if (d.voidPearl) {
            // 探针给的已是几 tick 后的解（DescendProbe.VOID_AIM_AHEAD，要转得久时按转完那一 tick）
            descend.voidYaw = d.voidPearlYaw;
            descend.voidPitch = d.voidPearlPitch;
        }
        if (Double.isNaN(descend.voidYaw)) {
            // 还没解出：虚空平视找落脚点；失足低头看落点（往下扔的方向）
            Descend.look(mount, out, Descend.along(s, s.self.yaw, descend.voidMode ? 0 : 80));
            Descend.hand(mount, out, null, Button.RELEASE);
            return;
        }
        double yaw = descend.voidYaw + descend.errYaw, pitch = descend.voidPitch + descend.errPitch;
        // 档 3：只在此刻的视角（快照里的朝向 = 上一 tick 转完的朝向）扔出去落得上去、传送后站得住时扔（探针按当前视角 + 自己的速度推过，voidPearlNow），
        // 这一 tick 视角停住（steady，不再朝解转）。首版按"离解的误差 < 5°"扔：判的是快照朝向，扔出去用的是这一 tick 又转过的朝向
        // （GameTest 逐 tick：判时 91.8 / −7.3、实际出手 80.4 / −12.7，偏 10°）
        boolean now = descend.tier >= 3 && d.voidPearlNow, aimedNow = descend.aimed(s, yaw, pitch);
        // 可出手解：档 3 = 此刻视角扔得上（voidPearlNow），档 0–2 = 探针解得出（voidPearl）
        descend.pearlLost = Descend.pearlLostTicks(descend.pearlLost, descend.tier >= 3 ? d.voidPearlNow : d.voidPearl);
        if (descend.step == 0 && Descend.pearlReselect(descend.pearlLost, descend.voidReselects)) {
            descend.voidReselects++;
            descend.listener.event(String.format(Locale.ROOT, "%s pearl lost %d ticks, reselect %d", descend.voidMode ? "void" : "rescue", descend.pearlLost, descend.voidReselects), s);
            Descend.hand(mount, out, null, Button.RELEASE);
            if (backToGlide(c, s)) return;
            // 悬在空中结束：finish 把 voidDecided 清掉、跳过反应，下一 tick voidCheck 按 voidChoice 重选；失足的去掉珍珠按剩下的做法重选
            descend.finish(Descend.Outcome.FAILED, s);
            return;
        }
        boolean go = descend.step == 0 && air >= descend.airDelay && !s.self.itemCooldowns.containsKey(ItemIds.PEARL)
                && (descend.tier >= 3 ? now : d.voidPearl && aimedNow || air >= 12 && d.voidPearlNow);
        // 看的点放远（256 格）：快照里自己的眼睛是延迟帧，下落中比服务端眼睛高 1–2 格，8 格处的点换算回来俯仰差 6°（GameTest 逐 tick 证据）
        Vec3 at = go && d.voidPearlNow ? Descend.farAlong(s, s.self.yaw, s.self.pitch) : Descend.farAlong(s, yaw, pitch);
        // 档 3 把落点窗口当成有大小的目标瞄（Aim.track，角半径 = 窗口半宽）：跟踪漂移按窗口大小收、准星漂出窗口就做视觉修正。
        // 原来按无目标的 Aim 瞄，OU 漂移取档位上限 3°、甩过头后只有偏差 > throwDeg 才修，转身 180° 过冲的那十几度要 6–9 tick 才回到偏航窗口（flake 专项 10-31 逐 tick）
        Aim aim = go && d.voidPearlNow ? Aim.steady(at) : descend.tier >= 3 && d.voidPearl ? Aim.track(at, d.voidPearlTol) : new Aim(at);
        out.submit(Intent.of(mount).put(Channel.LOOK, aim));
        voidAimDebug = new double[]{s.tick, yaw, pitch, s.self.yaw, s.self.pitch, s.self.eye.x(), s.self.eye.y(), s.self.eye.z(), at.x(), at.y(), at.z(), d.voidPearl ? 1 : 0};
        String tag = descend.voidMode ? "void" : "rescue";
        if ((s.tick - descend.phaseAt) % 2 == 0)
            descend.listener.event(String.format(Locale.ROOT, "%s pearl aim solved %s now %s err %.1f ticks left %d", tag, d.voidPearl, d.voidPearlNow,
                    Math.hypot(Angles.wrapWithOffset(s.self.yaw - yaw) * Math.cos(Math.toRadians(s.self.pitch)), s.self.pitch - pitch), descend.voidMode ? d.voidTicks : d.landTicks), s);
        Descend.hand(mount, out, go ? ItemIds.PEARL : null, go ? Button.CLICK : Button.RELEASE);
        if (go) {
            descend.listener.event(String.format(Locale.ROOT, "%s pearl throw via %s view %.1f / %.1f (solution %.1f / %.1f) ticks left %d",
                    tag, now ? "crosshair" : aimedNow ? "aimed" : "panic", s.self.yaw, s.self.pitch, yaw, pitch, descend.voidMode ? d.voidTicks : d.landTicks), s);
            throwPearl(s);
        }
    }

    /** 右键扔出：记下扔的 tick 与此刻的传送计数，进 PEARL_WAIT */
    void throwPearl(Snapshot s) {
        descend.tries++;
        descend.mark = s.tick;
        descend.teleportsAt = s.self.pearlTeleports;
        descend.thrownAt = descend.rescue && s.descend.voidPearl ? s.descend.voidPearlAt : null;
        descend.pearlSeen = false;
        descend.enter(Descend.Phase.PEARL_WAIT, s);
    }

    /** GameTest 逐 tick 证据：{tick, 要的 yaw, pitch, 快照 yaw, pitch, 快照眼睛 xyz, LOOK 目标点 xyz, 解得出} */
    public double[] voidAimDebug;
    /**
     * 虚空滑翔回去：朝最近可站地面飞。远的时候看向落点上方 3 格（爬升），身上没有正在推的烟花、已大致朝着落点、离落点不够高或飞得慢时放一发；
     * 到了落点上方、按当前水平速度几 tick 内到时直接朝落点俯冲落地（从上面落，不撞平台侧面）。落地后 SWAPBACK 换回胸甲（glide 的入口处理）
     */
    void voidGlide(SkillRun mount, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        DescendView d = s.descend;
        long now = s.tick;
        if (d.safeAt != null) descend.voidGoal = d.safeAt;
        if (descend.voidGoal == null) {
            descend.keys(mount, out, 0, false);
            Descend.hand(mount, out, null, Button.RELEASE);
            Descend.look(mount, out, Descend.along(s, s.self.yaw, 0));
            return;
        }
        // The episode identity is stable even when the probe returns a fresh nearest-foothold object.
        descend.voidTravel.observe(descend.voidLandingEpisode, s);
        if((descend.inheritedFirework==null||!descend.inheritedFirework.pending())&&Descend.exhaustedGlideGoal(s,descend.voidGoal)){
            if(descend.voidFailedGoal==null){
                descend.voidFailedGoal=descend.voidGoal;
                descend.listener.event("void approach failed: no propulsion below "+descend.voidGoal,s);
            }
            Vec3 alternative=d.glideAlternative;
            if(!d.safeMemory&&alternative!=null&&alternative.y()<s.self.pos.y()
                    &&Ballistics.glideReach(alternative.sub(s.self.pos).horizontalLength(),alternative.y()+1-s.self.pos.y(),0,d.fireworkFlight)){
                descend.voidGoal=alternative;
                if((now-descend.phaseAt)%5==0)descend.listener.event("void retry: selected current loaded lower surface "+alternative,s);
            }else if(ItemCounts.of(s).inHotbar(ItemCounts.Item.PEARL)&&Descend.voidPearlOk(s)&&!(","+c.habit.str("voidRescue.disabled","")+",").contains(",pearl,")){
                switchToPearl(c,s);
                solvedPearl(mount,c,out,0);
                return;
            }else{
                // A failed destination is not permission to release an airborne body or renew its episode.
                descend.voidSneak=false;descend.keys(mount,out,0,false);
                Vec3 velocity=s.self.vel;
                double searchYaw=velocity.horizontalLength()>1e-6?Ballistics.yawTo(velocity.x(),velocity.z()):s.self.yaw;
                out.submit(Intent.of(mount).put(Channel.LOOK,Aim.steady(Descend.along(s,searchYaw,0))));
                Descend.hand(mount,out,null,Button.RELEASE);
                if((now-descend.phaseAt)%5==0)descend.listener.event("void failed approach: controlled glide search, awaiting a loaded reachable lower surface",s);
                return;
            }
        }
        descend.keys(mount, out, 0, false);
        Vec3 pos = s.self.pos, v = s.self.vel;
        double gx = descend.voidGoal.x() - pos.x(), gz = descend.voidGoal.z() - pos.z(), dist = Math.hypot(gx, gz), above = pos.y() - descend.voidGoal.y();
        double hv = Math.hypot(v.x(), v.z());
        if (glideAimSd > 0 && now - glideErrAt >= GLIDE_ERR_EVERY) {
            glideErrAt = now;
            glideErrYaw = glideAimSd * c.rng.nextGaussian();
            glideErrPitch = glideAimSd * c.rng.nextGaussian();
        }
        double yaw = (dist > 0.3 ? Ballistics.yawTo(gx, gz) : s.self.yaw) + glideErrYaw;
        // Above the actual landing plane, share FollowLift's bounded motor/cadence/boost-aware
        // approach model. Below it, retain the existing powered ascent and resource gates.
        boolean landing = above > 0.5 && dist <= Math.max(16, descend.voidTravel.approachDistance(s) + hv * approachErr);
        // Rising on an already attached boost can pass the surface before the old above-plane gate opens.
        double earlyYaw=Math.abs(Angles.wrapWithOffset(yaw-s.self.yaw));
        int earlyTurn=descend.voidTravel.turn(s,Math.hypot(earlyYaw,s.self.pitch));
        boolean early = VoidApproach.early(s,descend.voidGoal,earlyTurn)
                && dist <= Math.max(16, descend.voidTravel.approachDistance(s) + hv * approachErr);
        boolean approach = landing || dist <= hv * Math.max(1, 5 + approachErr) + 1;
        descend.voidSneak = approach && above < 3;
        double aimY = approach ? descend.voidGoal.y() + 0.8 - pos.y() : descend.voidGoal.y() + Math.min(3, dist / 4) - s.self.eye.y();
        double pitch;
        TravelGlide.Choice course = null;
        VoidApproach.Admission admission = null;
        if (landing || early) {
            course = descend.voidTravel.steer(s, descend.voidGoal);
            yaw = course.yaw() + glideErrYaw;
            pitch = course.pitch();
            double yawTurn=Math.abs(Angles.wrapWithOffset(yaw-s.self.yaw));
            int turn=descend.voidTravel.turn(s,Math.hypot(yawTurn,pitch-s.self.pitch));
            admission=VoidApproach.admit(s,descend.voidGoal,turn);
            if(!admission.descend())pitch=Descend.held(pitch,hv);
        } else pitch = approach ? Math.max(-30, Math.min(60, Ballistics.pitchTo(gx, aimY, gz)))
                : Math.max(-40, Math.min(30, Ballistics.pitchTo(gx, aimY, gz)));
        pitch = Math.max(-90, Math.min(90, pitch + glideErrPitch));
        if(admission!=null&&!admission.descend())pitch=Descend.held(pitch,hv);
        if (landing || early) out.submit(Intent.of(mount).put(Channel.LOOK, Aim.steady(Descend.along(s, yaw, pitch))));
        else Descend.look(mount, out, Descend.along(s, yaw, pitch));
        double yawErr = Math.abs(Angles.wrapWithOffset(s.self.yaw - yaw + glideErrYaw));
        if (descend.clickDenied) descend.rocketAt = Long.MIN_VALUE / 2;
        // 只在要爬升（比落点低或平）或几乎停住时放；在落点上方够高就靠滑翔过去，免得推着冲过头。
        // 进近中几乎停住、推演落点偏出 STALL_MISS 以上（滑不过去）也放：原来进近一律不放，兵悬在 10 格外慢慢沉到落点平面才放，
        // 这时太低、冲过平台落不下来（AC-END-1 ① 11-17：推演偏 9.5 格仍不放，来回冲过平台到超时）
        boolean stalledMiss = course != null && hv < 0.4 && (!course.complete() || course.miss() > Descend.STALL_MISS);
        boolean rocket = !s.self.usingItem && (descend.inheritedFirework == null || !descend.inheritedFirework.pending()) && !d.rocketBoost && d.fireworkSlot >= 0 && (!approach || stalledMiss) && dist > 2 && yawErr < 25 && now - descend.rocketAt >= rocketGap
                && (above < 1 || hv < 0.4);
        Intent use = Intent.of(mount).put(Channel.MOUSE_R, rocket ? Button.CLICK : Button.RELEASE);
        if (rocket) use.put(Channel.HOTBAR, new HotbarSlot(d.fireworkSlot));
        out.submit(use);
        if ((now - descend.phaseAt) % 5 == 0)
            descend.listener.event(String.format(Locale.ROOT, "void glide goal %s dist %.1f above %.1f hv %.2f yawErr %.0f pitch %.0f wantedPitch %.0f approach %s landing %s predictedComplete %s predictedMiss %.2f predictedSteps %d boost %s rockets %d", descend.voidGoal, dist, above, hv, yawErr, s.self.pitch, pitch, approach, landing, course != null && course.complete(), course == null ? Double.NaN : course.miss(), course == null ? 0 : course.steps(), d.rocketBoost, d.fireworks), s);
        if(admission!=null&&(now-descend.phaseAt)%5==0)descend.listener.event(String.format(Locale.ROOT,"void steering admission descend %s closing %.3f radialTicks %.2f early %s",admission.descend(),admission.closing(),admission.radialTicks(),early),s);
        if (rocket) {
            if (descend.inheritedFirework != null) descend.inheritedFirework.submit(now,s.mace.rocketStock,d.fireworkFlight,s.self.fireworkBoostLeft>0);
            descend.rocketAt = now;
            descend.listener.event(String.format(Locale.ROOT, "void rocket dist %.1f above %.1f hv %.2f", dist, above, hv), s);
        }
    }

    /**
     * 虚空鞘翅回程推进用完、滑不回去，珍珠扔得上：在同一次自救里换成珍珠（design/fall_rescue.md §5）。不放手：身体与 LOOK 一直在这里（探针照旧每 tick 解珍珠）、
     * 已经反应过不再等、换回胸甲的责任留着（wornForRescue，落地进 SWAPBACK）
     */
    void switchToPearl(SkillContext c, Snapshot s) {
        descend.listener.event("void glide exhausted, pearl still lands: switch to pearl", s);
        descend.wornForRescue = true;
        descend.method = Descend.Method.PEARL;
        descend.tier = descend.atomTier(Descend.Method.PEARL, c);
        descend.p = descend.params(Descend.Method.PEARL, c);
        descend.errYaw = descend.sd("pearlThrow.aimSd") * c.rng.nextGaussian();
        descend.errPitch = descend.sd("pearlThrow.aimSd") * c.rng.nextGaussian();
        descend.pearlLost = descend.step = 0;
        descend.airDelay = 0;
        descend.voidYaw = Double.NaN;
        descend.enter(Descend.Phase.FALL, s);
    }

    /**
     * 滑翔中换的珍珠没成（没送上去、解丢了、等超时）而人还在滑翔：不放手，回到滑翔段，下一 tick 由 voidGlide 重判
     * （珍珠冷却好了又有解就再换，否则继续受控滑翔找落点）。放手的话探针按"没人接手的滑翔"不再解珍珠
     */
    boolean backToGlide(SkillContext c, Snapshot s) {
        if (!descend.voidMode || !s.self.gliding || !s.descend.wearingElytra) return false;
        descend.listener.event("void pearl failed while gliding: back to the glide", s);
        descend.method = Descend.Method.ELYTRA;
        descend.tier = descend.atomTier(Descend.Method.ELYTRA, c);
        descend.p = descend.params(Descend.Method.ELYTRA, c);
        descend.pearlLost = descend.step = 0;
        descend.voidYaw = Double.NaN;
        descend.enter(Descend.Phase.GLIDE, s);
        return true;
    }
}
