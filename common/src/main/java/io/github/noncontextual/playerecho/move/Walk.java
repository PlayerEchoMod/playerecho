package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InputHazard;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** 走一步的按键提议（原 Navigator.walk）：寻路器、排队、脱困、出水等各处共用 */
public final class Walk {
    private Walk() {}

    /** 面朝 to 按 W（前方是危险格或会摔超过 maxFall 的边就不按），撞墙在地面就跳 */
    public static void walk(ServerPlayer p, Vec3 to, boolean sprint, boolean jump, boolean sneak) {
        walk(p, to, sprint, jump, sneak, false);
    }

    /**
     * airStop = 在空中也要停疾跑（留暴击：原版暴击要求不在疾跑）。其余情形在空中不为停疾跑松 W，落地那一 tick 再松：
     * 原版只松疾跑键停不下疾跑，真人也不会在半空为了接下来要转弯 / 改走路松 W（research/airborne：空中松 W 是「腾空不疾跑」的一项来源，
     * 还白丢一 tick 空中加速）
     */
    public static void walk(ServerPlayer p, Vec3 to, boolean sprint, boolean jump, boolean sneak, boolean airStop) {
        BotInput in = BotInput.of(p);
        // 潜行先按下：walkTo 里的悬崖判定按"按住潜行且已是潜行姿态"放宽前推距离（release 每 tick 清 sneak，后置时柱顶对中永远被拦，审计 D1）
        in.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SNEAK, "walk", sneak);
        BotInput.proposeWalk(p, "nav", to, sprint);
        // 撞上的是营火 / 仙人掌 / 浆果丛这类：不按空格跳上去（4o②：撞墙就跳的兜底把兵送上了营火）
        if (jump && p.horizontalCollision && InputHazard.avoidAhead(p, to.x - p.getX(), to.z - p.getZ())) jump = false;
        // Walking after a sprint needs a released forward key; releasing the sprint key alone keeps sprinting.
        if (!sprint && BotInput.clientSprinting(p) && (airStop || p.onGround() || p.isInWater() || p.onClimbable())) {
            in.proposeForward("walkStop", 0);
            in.walkStop = true;
        }
        if (!sprint && in.sprintOffWhy == 0) in.sprintOffWhy = 11;
        // 跳带着走向的方向：着地时过仲裁的对齐闸（KeyArbiter.gate）
        if (jump) in.proposeJump(in.jumpBy != null ? in.jumpBy : "walk", to.x - p.getX(), to.y - p.getY(), to.z - p.getZ());
        in.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SNEAK, "walk", sneak);
    }
}
