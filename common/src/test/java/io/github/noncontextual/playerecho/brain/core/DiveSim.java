package io.github.noncontextual.playerecho.brain.core;

import java.util.ArrayList;
import java.util.List;

/**
 * 防锤单元测试的合成俯冲（AC-MDEF-1 等）：按原版公式逐 tick 推持锤者的真实状态（DiveForecast 的弹道 / 滑翔步），
 * 记真实摔落距离（向下移动累加；滑翔中 vy &gt; −0.5 压到 1），我站在原点不动、地面 y = 0。
 * 视图：tick t 看到第 t − delay 帧（WorldTape 读服务端每 tick 的真实位置）。
 */
public final class DiveSim {
    public final List<DiveForecast.Body> states = new ArrayList<>();
    public final List<Boolean> gliding = new ArrayList<>();
    public final List<Double> fall = new ArrayList<>();
    public double yaw, pitch;
    /** 真实接触帧（没有为 −1） */
    public int contact = -1;
    public int delay = 2;
    /** 从这一帧起看得见（之前 visible = false） */
    public int visibleFrom = 0;
    public int id = 42;
    public String hand = "mace";
    public boolean glint;

    /** 弹道：从地面 (x0, 0, z0) 以 (vx, vy, vz) 起跳 */
    public static DiveSim ballistic(double x0, double z0, double vx, double vy, double vz) {
        DiveSim s = new DiveSim();
        s.run(new DiveForecast.Body(x0, 0, z0, vx, vy, vz), -1);
        return s;
    }

    /** 滑翔 switchAt tick 后换甲转弹道 */
    public static DiveSim glide(DiveForecast.Body start, double yaw, double pitch, int switchAt) {
        DiveSim s = new DiveSim();
        s.yaw = yaw;
        s.pitch = pitch;
        s.run(start, switchAt);
        return s;
    }

    private void run(DiveForecast.Body b, int switchAt) {
        double f = 0;
        boolean glide = switchAt > 0;
        states.add(b);
        gliding.add(glide);
        fall.add(0.0);
        for (int k = 1; k <= 120; k++) {
            if (glide && k > switchAt) glide = false;
            DiveForecast.Body n = glide ? DiveForecast.glideStep(b, yaw, pitch) : DiveForecast.ballisticStep(b);
            if (n.y() < b.y()) f += b.y() - n.y();
            if (glide && n.vy() > -0.5) f = 1;
            b = n;
            states.add(b);
            gliding.add(glide);
            fall.add(f);
            if (b.y() <= 0) break;
            if (contact < 0 && !glide && f > DiveForecast.MIN_FALL
                    && DiveForecast.eyeToBox(b.x(), b.y() + DiveForecast.EYE, b.z(), 0, 0, 0) <= DiveForecast.REACH) contact = k;
        }
    }

    /** 真实接触帧的摔落距离（没有接触为 NaN） */
    public double fallAtContact() {
        return contact < 0 ? Double.NaN : fall.get(contact);
    }

    public int frames() {
        return states.size();
    }

    /** tick t（= 帧 t − delay）看到的样子；帧越界返回 null */
    public Snapshot.ThreatView view(int t) {
        int f = t - delay;
        if (f < 0 || f >= states.size()) return null;
        DiveForecast.Body b = states.get(f), p1 = states.get(Math.max(0, f - 1)), p2 = states.get(Math.max(0, f - 2));
        Snapshot.ThreatView v = new Snapshot.ThreatView();
        v.id = id;
        v.frame = f;
        v.pos = new Vec3(b.x(), b.y(), b.z());
        v.vel = f >= 1 ? new Vec3(b.x() - p1.x(), b.y() - p1.y(), b.z() - p1.z()) : Vec3.ZERO;
        v.vel3 = f >= 2 ? new Vec3((b.x() - p2.x()) / 2, (b.y() - p2.y()) / 2, (b.z() - p2.z()) / 2) : v.vel;
        v.gliding = gliding.get(f);
        v.onGround = b.y() <= 0;
        v.yaw = (float) yaw;
        v.pitch = (float) pitch;
        v.visible = f >= visibleFrom;
        v.eyeHeight = v.gliding ? 0.4 : DiveForecast.EYE;
        if (v.visible) {
            v.mainHandClass = hand;
            v.glint = glint;
        }
        return v;
    }
}
