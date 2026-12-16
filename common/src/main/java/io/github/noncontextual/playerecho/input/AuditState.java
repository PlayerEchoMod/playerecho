package io.github.noncontextual.playerecho.input;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** BotInput.audit：物理审计（dev/PhysicsAudit）每兵的帧间基线与外力合成 */
public final class AuditState {
    public boolean hasPrev;
    public double prevDisp;
    public double prevFriction;
    public Vec3 prevTail;
    public net.minecraft.world.level.Level prevWorld;
    public Vec3 head;
    public boolean headOnGround;
    public float headSlip;
    public boolean headSprinting;
    /** 这一 tick 开头碰着水（这一 tick 里水被收走时 TAIL 已不在水里，水流的推力照样作用了） */
    public boolean headWater;
    /** 这一 tick 开头在滑翔：滑翔的 travel 移动后不再乘摩擦，下一 tick 带进来的位移 = 这一 tick 的位移 */
    public boolean headGliding;
    /** 扔的珍珠这一 tick 落地（会把人传送过去）：下一次 HEAD 不比帧间位移 */
    public boolean pearl;
    /** 处理完选格 / F / Q 后仍在用物品：客户端丢弃鼠标按下事件 */
    public boolean usingAtMouse;
    /** 本次攻击实际使用的客户端准星（切格前范围，含甩准星与插值箱）。 */
    public HitResult attackHit;
    /** 上次武装之后外力对水平速度的作用，按发生顺序合成 v ↦ impA·v + impB */
    double impA = 1, impB;
    int kbs, pushes, blasts;
    /** 本 tick travel 用的那一份：输入层执行完动作、travel 之前武装 */
    public double armA = 1, armB;
    public int armKbs, armPushes, armBlasts;
    /** 背包里每份物品（按对象）上次快照时的 {数量, 耐久损耗, 物品原始 id} */
    public java.util.Map<ItemStack, int[]> snapshot;
    /** 上次看到的服务端疾跑标志；服务端上次停止疾跑之后是否有过 tick 末客户端非疾跑（STOP 之后才能 START） */
    public boolean serverSprint;
    public boolean idleSinceDrop = true;

    /** diag 关着时不留旧基线，重新打开时从头量 */
    public void reset() {
        hasPrev = false;
        pearl = false;
        prevTail = null;
        prevWorld = null;
        head = null;
        snapshot = null;
        serverSprint = false;
        idleSinceDrop = true;
        impA = armA = 1;
        impB = armB = 0;
        kbs = pushes = blasts = armKbs = armPushes = armBlasts = 0;
    }

    /** takeKnockback：速度先减半，再减去强度方向的向量 */
    public void knockback(double strength) {
        impA *= 0.5;
        impB = impB * 0.5 + strength;
        kbs++;
    }

    public void push(double magnitude) {
        impB += magnitude;
        pushes++;
    }

    public void blast(double magnitude) {
        impB += magnitude;
        blasts++;
    }

    public void arm() {
        armA = impA;
        armB = impB;
        armKbs = kbs;
        armPushes = pushes;
        armBlasts = blasts;
        impA = 1;
        impB = 0;
        kbs = pushes = blasts = 0;
    }
}
