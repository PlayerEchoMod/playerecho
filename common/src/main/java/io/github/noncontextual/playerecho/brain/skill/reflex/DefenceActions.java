package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.skill.MainHandShield;
import io.github.noncontextual.playerecho.brain.core.ShieldFront;
import io.github.noncontextual.playerecho.brain.core.ShotReceipt;
import io.github.noncontextual.playerecho.brain.core.UseAtom;
import io.github.noncontextual.playerecho.brain.core.AttackAtom;
import io.github.noncontextual.playerecho.brain.core.ItemAttack;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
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
    private ShotReceipt shot;
    private Intent thrust;
    private long thrustAt;

    void resetInput() {
        shot = null;
        thrust = null;
        defence.stabbed = false;
    }

    boolean pending() { return shot != null || thrust != null; }

    void observe(Snapshot s) {
        if (shot != null) {
            var result = shot.observe(s);
            if (result != ShotReceipt.State.PENDING) {
                defence.stabbed = result == ShotReceipt.State.FIRED;
                shot = null;
            }
        }
        if (thrust != null && s.tick > thrustAt) {
            defence.stabbed = ItemAttack.lunged(s, thrustAt, thrust);
            thrust = null;
        }
    }

    DefenceActions(MaceDefence defence) {
        this.defence = defence;
    }

    void act(MaceDefence.Eval cur, Snapshot s, ProfParams p, SkillRun run, IntentSink out, long now) {
        Snapshot.ThreatView v = defence.watches.get(defence.activeId).last();
        if (defence.totem) defence.totemHold(s, run, out, now);
        switch (defence.choice) {
            case SHIELD -> {
                int slot = defence.mainShield ? s.inv.slotOf(ItemIds.SHIELD) : -1;
                boolean usable = !s.self.itemCooldowns.containsKey(ItemIds.SHIELD) && (defence.mainShield ? slot >= 0 && slot <= 8 : ItemIds.SHIELD.equals(s.inv.offhand));
                if (!usable) {
                    defence.choice = MaceDefence.Choice.NONE;
                    defence.shieldUp = false;
                    defence.handShield.drop(now);
                    return;
                }
                if (defence.shieldWindow(s, cur, p)) {
                    Vec3 eye = v.pos.add(new Vec3(0, v.eyeHeight, 0));
                    Aim look;
                    if (p.need("shieldArc") > 0 && cur != null) {
                        look = Aim.steady(ShieldFront.face(s, v, cur.f()));
                    } else {
                        look = Aim.track(eye, Aim.angularRadius(0.3, Math.max(0.5, eye.sub(s.self.eye).length())));
                    }
                    Intent it;
                    if (defence.shieldUp && MaceDefence.releaseFirst(s)) {
                        it = Intent.of(run).band(Band.REFLEX).subPriority(1).put(Channel.MOUSE_R, Button.RELEASE);
                    } else if (defence.shieldUp && defence.mainShield) {
                        it = defence.handShield.hold(s, run, slot);
                    } else {
                        it = defence.shieldUp ? MainHandShield.offhand(s, run, defence.totem) : Intent.of(run).band(Band.REFLEX).subPriority(1);
                    }
                    out.submit(it.put(Channel.LOOK, look));
                    first(now);
                }
            }
            case SIDESTEP -> {
                if (defence.shortStep != null) {
                    defence.going = true;
                    out.submit(defence.shortStep.walk(s, Intent.of(run).band(Band.ESCAPE).subPriority(3)));
                    first(now);
                    return;
                }
                if (!defence.going && MaceDefence.safeAhead(s, defence.dirX, defence.dirZ)) {
                    // 等起步时先转向逃跑方向（准备，不算首个动作）
                    Vec3 at = s.self.eye.add(new Vec3(defence.dirX * 8, 0, defence.dirZ * 8));
                    out.submit(Intent.of(run).band(Band.ESCAPE).subPriority(3).put(Channel.LOOK, Aim.steady(at)));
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
    }

    /** 先转过去；到点了地面起跳，离地就戳，之后一直往那边按 */
    void lunge(Snapshot s, SkillRun run, IntentSink out, long now) {
        double yaw = Ballistics.yawTo(defence.dirX, defence.dirZ);
        Intent it = Intent.of(run).band(Band.REFLEX).subPriority(1).put(Channel.LOOK, Aim.steady(s.self.eye.add(new Vec3(defence.dirX * 8, 0, defence.dirZ * 8))));
        if (defence.going) {
            boolean aimed = Math.abs(Angles.wrap(yaw - s.self.yaw)) < 10 && Math.abs(s.self.pitch) < 15;
            it.put(Channel.MOVE_PLANAR, new Move(1, 0)).put(Channel.SPRINT, Boolean.TRUE).put(Channel.JUMP, s.self.onGround && aimed && !defence.stabbed);
            if (!s.self.onGround && aimed && !defence.stabbed && thrust == null && s.mace.spear >= 0 && s.mace.attackCharge >= 1) {
                thrust = AttackAtom.click(it).select(s.mace.spear);
                thrustAt = now;
            }
            first(now);
        }
        out.submit(it);
    }

    void pearl(Snapshot s, SkillRun run, IntentSink out, long now) {
        if (defence.stabbed || shot != null) return;
        var destination = defence.pearlLanding;
        var aim = destination == null || !s.self.onGround ? null : destination.aim(s);
        if (aim == null) { defence.reconsiderEvade(); return; }
        Intent it = Intent.of(run).band(Band.REFLEX).subPriority(1).put(Channel.LOOK, Aim.steady(MaceKit.along(s, aim[0], aim[1])));
        if (destination.aligned(s)) {
            shot = ShotReceipt.PEARL.request(s, UseAtom.click(it).select(s.mace.pearl));
            first(now);
        }
        out.submit(it);
    }

    void wind(Snapshot s, MaceDefence.Eval cur, SkillRun run, IntentSink out, long now) {
        if (defence.stabbed || shot != null || cur == null) return;
        var windShot = defence.windShot;
        Intent it = Intent.of(run).band(Band.REFLEX).subPriority(1).put(Channel.LOOK, Aim.steady(windShot.aim()));
        if (windShot.hold() == 0) {
            shot = ShotReceipt.WIND.request(s, UseAtom.click(it).select(s.mace.wind));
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
