package io.github.noncontextual.playerecho.brain.control;

/**
 * 客户端自己的疾跑标志与服务端标志之间的包语义（1.21.11 ClientPlayerEntity.tickMovement / sendSprintingPacket）。
 * 服务端只在两处改疾跑：攻击方疾跑击退时置 false，收到 START / STOP_SPRINTING 时照包设置；
 * 客户端只在 tick 末比较 isSprinting 与 lastSprinting，变了才发包。所以按住 W + 疾跑键时，
 * 疾跑击退之后服务端一直不疾跑，直到某个 tick 末客户端处于非疾跑（发 STOP），之后再疾跑（发 START）。
 * 推导见 docs/research/techniques.md sprintHit「实现注意」。
 */
public final class ClientSprint {
    public enum Packet { NONE, START, STOP }

    private boolean client;
    private boolean lastSent;
    private boolean server;

    /** 客户端 isSprinting：移动物理（移速、起跳 +0.2）看的是这个 */
    public boolean client() {
        return client;
    }

    /** 服务端标志：疾跑击退看的是这个 */
    public boolean server() {
        return server;
    }

    /**
     * 客户端本地 PlayerEntity.attack 的 knockbackTarget：目标在客户端 clientDamage 为真（其他玩家、末影水晶、载具、展示框、
     * 掉落物、经验球、潜影弹）且击退强度 > 0 时才清自己的疾跑；打生物时客户端标志不变。客户端不知道目标是否在无敌帧里。
     */
    public void clientHit(boolean clientDamage, boolean knockback) {
        if (clientDamage && knockback) client = false;
    }

    /**
     * 服务端实体标志字节（疾跑是其中一位）变过之后，EntityTrackerEntry.syncEntityData 用 sendToSelfAndListeners 连同发给自己，
     * onEntityTrackerUpdate 对本地玩家照写：客户端疾跑标志被服务端的值覆盖，lastSprinting 不变。
     * 疾跑击中生物后客户端就是这样被清掉的；这时疾跑键或前进键没按着、或处于潜行姿态，客户端才会停在非疾跑、发出 STOP。
     */
    public void trackerSync() {
        client = server;
    }

    /** 服务端标志被包以外的途径改了（攻击方疾跑击退、外部代码）：照实记下 */
    public void serverIs(boolean sprinting) {
        server = sprinting;
    }

    /**
     * tickMovement 的疾跑段：canStartSprinting 为真且疾跑键按着就开始（不模拟双击 W）；在疾跑且 shouldStopSprinting 就停。
     * startable = canStartSprinting 里除"当前没在疾跑"之外的全部条件。
     */
    public void tick(boolean startable, boolean sprintKey, boolean shouldStop) {
        if (!client && startable && sprintKey) client = true;
        if (client && shouldStop) client = false;
    }

    /** tick 末 sendSprintingPacket：与上次发出的状态不同才发包，服务端照包设置 */
    public Packet send() {
        if (client == lastSent) return Packet.NONE;
        lastSent = client;
        server = client;
        return client ? Packet.START : Packet.STOP;
    }

    /** 初次接管或被外部改过之后，两边从服务端当前值开始同步 */
    public void reset(boolean sprinting) {
        client = lastSent = server = sprinting;
    }
}
