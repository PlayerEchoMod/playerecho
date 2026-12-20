package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;

/** 选定应对后的动作：突刺、珍珠、风弹、走开 */
final class DefenceActions {
    private final MaceDefence defence;

    DefenceActions(MaceDefence defence) {
        this.defence = defence;
    }

    void act(MaceDefence.Eval cur, Snapshot s, ProfParams p, SkillRun run, IntentSink out, long now) {
        Snapshot.ThreatView v = defence.watches.get(defence.activeId).last();
        switch (defence.choice) {
            case SHIELD -> {
                int slot = defence.mainShield ? s.inv.slotOf(ItemIds.SHIELD) : -1;
                boolean usable = !s.self.itemCooldowns.containsKey(ItemIds.SHIELD) && (defence.mainShield ? slot >= 0 && slot <= 8 : ItemIds.SHIELD.equals(s.inv.offhand));
                if (!usable && defence.mainShield) {
                    // 主手盾没了（被换走 / 进冷却）：这一段不再举，收尾切回
                    defence.choice = MaceDefence.Choice.NONE;
                    if (defence.mainUp) defence.shieldOffAt = now - MaceDefence.SHIELD_AFTER;
                }
                if (usable) {
                    Vec3 eye = v.pos.add(new Vec3(0, v.eyeHeight, 0));
                    // 档 3（late）：先盯住他，ETA 到 lead + 余量才举，举起后一直举到这段结束
                    if (!defence.shieldUp && (p.need("late") <= 0 || cur == null || s.self.usingItem && ItemIds.SHIELD.equals(s.self.activeItem)
                            || defence.eta(cur.eta()) <= MaceDefence.lead(defence.shieldTurn(s, cur, p)) + MaceDefence.SHIELD_SLACK)) defence.shieldUp = true;
                    // 档 3（shieldArc）：偏航朝预测接触时他的水平位置（原版按来源位置判 ±90°，他落到头顶略过时在身后），俯仰微抬；低档盯他的眼睛
                    Aim look;
                    if (p.need("shieldArc") > 0 && cur != null) {
                        double[] d = MaceDefence.blockDir(cur, s);
                        look = Aim.steady(s.self.eye.add(new Vec3(d[0] * 4, 2, d[1] * 4)));
                    } else {
                        look = Aim.track(eye, Aim.angularRadius(0.3, Math.max(0.5, eye.sub(s.self.eye).length())));
                    }
                    Intent it = Intent.of(run).band(Band.REFLEX).subPriority(1).put(Channel.LOOK, look);
                    if (defence.shieldUp) {
                        if (defence.mainShield) {
                            // 同一 tick 选盾格 + 按右键（输入层先选格后右键）
                            if (!defence.mainUp) {
                                defence.mainUp = true;
                                defence.shieldHome = s.inv.selected == slot ? -1 : s.inv.selected;
                            }
                            defence.shieldOffAt = Long.MAX_VALUE;
                            it.put(Channel.HOTBAR, new HotbarSlot(slot));
                        }
                        it.put(Channel.MOUSE_R, Button.HOLD);
                        it.minHold = true;
                    }
                    out.submit(it);
                    first(now);
                }
            }
            case SIDESTEP -> {
                if (!defence.going && defence.goAt == Long.MAX_VALUE && cur != null && !defence.fluid) {
                    // 档 3 最晚还来得及才起步；他换了甲（不再滑翔）弹道定死后，过了 t_go 立即走
                    int spare = defence.sidestepFeasible(cur, s, defence.eta(cur.eta()), p, false);
                    if (spare <= 0 || !cur.v().gliding && spare <= 1) defence.goAt = now;
                }
                if (now >= defence.goAt && !defence.going) {
                    defence.going = true;
                    // 档 3：起步时按当前（真实推演优先）重算方向
                    if (p.need("late") > 0 && cur != null && !cur.setup() && !defence.fluid) defence.direction(cur, s, null, p);
                }
                if (!defence.going && p.need("late") > 0 && MaceDefence.safeAhead(s, defence.dirX, defence.dirZ)) {
                    // 等起步时先转向逃跑方向（准备，不算首个动作）
                    Vec3 at = s.self.eye.add(new Vec3(defence.dirX * 8, 0, defence.dirZ * 8));
                    // 脚不停：站着等，落点就定死了
                    double side = (now - defence.decideAt) / 6 % 2 == 0 ? 1 : -1;
                    double wx = defence.dirX * 0.3 - defence.dirZ * side, wz = defence.dirZ * 0.3 + defence.dirX * side, n = Math.hypot(wx, wz);
                    Intent wait = Intent.of(run).band(Band.ESCAPE).subPriority(3).put(Channel.LOOK, Aim.steady(at));
                    if (MaceDefence.safeAhead(s, wx / n, wz / n)) wait.put(Channel.MOVE_PLANAR, io.github.noncontextual.playerecho.brain.skill.MaceKit.toward(s, wx / n, wz / n));
                    out.submit(wait);
                }
                if (defence.going && MaceDefence.safeAhead(s, defence.dirX, defence.dirZ)) {
                    Vec3 at = s.self.eye.add(new Vec3(defence.dirX * 8, 0, defence.dirZ * 8));
                    out.submit(Intent.of(run).band(Band.ESCAPE).subPriority(3).put(Channel.LOOK, Aim.steady(at))
                            .put(Channel.MOVE_PLANAR, new Move(1, 0)).put(Channel.SPRINT, Boolean.TRUE));
                    first(now);
                }
            }
            case LUNGE -> lunge(s, run, out, now);
            case PEARL -> pearl(s, run, out, now);
            case WIND -> wind(s, cur, run, out, now);
            default -> {}
        }
        if (defence.totem) defence.totemHold(s, run, out, now);
    }

    /** 先转过去；到点了地面起跳，离地就戳，之后一直往那边按 */
    void lunge(Snapshot s, SkillRun run, IntentSink out, long now) {
        double yaw = Ballistics.yawTo(defence.dirX, defence.dirZ);
        Intent it = Intent.of(run).band(Band.REFLEX).subPriority(1).put(Channel.LOOK, Aim.steady(s.self.eye.add(new Vec3(defence.dirX * 8, 0, defence.dirZ * 8))));
        if (defence.going) {
            boolean aimed = Math.abs(Angles.wrap(yaw - s.self.yaw)) < 10 && Math.abs(s.self.pitch) < 15;
            it.put(Channel.MOVE_PLANAR, new Move(1, 0)).put(Channel.SPRINT, Boolean.TRUE).put(Channel.JUMP, s.self.onGround && aimed && !defence.stabbed);
            if (!s.self.onGround && aimed && !defence.stabbed && s.mace.attackCharge >= 1) {
                it.put(Channel.HOTBAR, new HotbarSlot(s.mace.spear)).put(Channel.MOUSE_L, Button.CLICK);
                defence.stabbed = true;
            }
            first(now);
        }
        out.submit(it);
    }

    void pearl(Snapshot s, SkillRun run, IntentSink out, long now) {
        if (defence.stabbed || s.mace.pearl < 0) return;
        double yaw = Ballistics.yawTo(defence.dirX, defence.dirZ), pitch = MaceEvade.pearlPitch(s, defence.dirX, defence.dirZ, defence.pearlFar);
        Intent it = Intent.of(run).band(Band.REFLEX).subPriority(1).put(Channel.LOOK, Aim.steady(io.github.noncontextual.playerecho.brain.skill.MaceKit.along(s, yaw, pitch)));
        if (Math.abs(Angles.wrap(yaw - s.self.yaw)) < 8 && Math.abs(s.self.pitch - pitch) < 5) {
            it.put(Channel.HOTBAR, new HotbarSlot(s.mace.pearl)).put(Channel.MOUSE_R, Button.CLICK);
            defence.stabbed = true;
            first(now);
        }
        out.submit(it);
    }

    MaceWind.Shot windShot;
    /** 扔一颗风弹占手几 tick；没拦住还剩这么多 tick 就来得及换别的招 */
    static final int WIND_BUSY = 3, WIND_SPARE = 8;
    void wind(Snapshot s, MaceDefence.Eval cur, SkillRun run, IntentSink out, long now) {
        if (defence.stabbed) return;
        // 出手的 tick 每 tick 重算：他的速度一变，能碰上的那一步就变
        windShot = cur == null ? null : MaceWind.best(s, cur, defence.turnTicks);
        if (windShot == null) {
            defence.decided = defence.going = false;
            return;
        }
        Vec3 d = windShot.aim().sub(s.self.eye);
        double yaw = Ballistics.yawTo(d.x(), d.z()), pitch = Ballistics.pitchTo(d.x(), d.y(), d.z());
        Intent it = Intent.of(run).band(Band.REFLEX).subPriority(1).put(Channel.LOOK, Aim.steady(windShot.aim()));
        double off = Math.toDegrees(Math.atan2(DiveForecast.HALF, d.length()));
        if (windShot.hold() == 0 && Math.abs(Angles.wrap(yaw - s.self.yaw)) * Math.cos(Math.toRadians(pitch)) < off && Math.abs(s.self.pitch - pitch) < off) {
            it.put(Channel.HOTBAR, new HotbarSlot(s.mace.wind)).put(Channel.MOUSE_R, Button.CLICK);
            defence.stabbed = true;
            first(now);
        }
        out.submit(it);
    }

    void first(long now) {
        if (defence.firstAction) return;
        defence.firstAction = true;
        defence.listener.acted(now, defence.choice);
    }
}
