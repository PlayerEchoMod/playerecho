package io.github.noncontextual.playerecho.brain.core;

import java.util.Set;
import java.util.UUID;

/**
 * 兵本 tick 读的命令视图（leader_commands §10.3）：宿主从本兵已听到的编队状态合成，兵这一侧只读它。
 * anchor = 锚点种类，fixed = 非 LEADER 锚点时的固定首领记录（LEADER / NONE 为 null）；gate = 姿态门槛；attack = 本编队攻击指令的目标（无为 null）；
 * leashAt / leash = 牵引区的区心与半径（v3_contracts §7 作者裁定续：驻扎点 / 巡逻路线上离本兵最近的点 / 自由活动的活动点，半径 = 每兵牵引半径；
 * 跟随、攻击、无首领、还在去目的地的路上为 null）；seq = 已听到的编队序号；counter = 本军反击记录（只读）；
 * leading = 首领正在打的（stance_v3 §2，100 tick，只读）；primary = 本编队的首要目标（玩家 UUID，只读）。后两项为 null = 没有
 */
public record OrderView(Anchor anchor, CommandLayer.Leader fixed, Station station, Gate gate, Scan scan, UUID attack,
                        Vec3 leashAt, double leash, int seq, CounterTable counter, long tick, CounterTable leading, Set<UUID> primary) {
    public OrderView(Anchor anchor, CommandLayer.Leader fixed, Station station, Gate gate, Scan scan, UUID attack,
                     Vec3 leashAt, double leash, int seq, CounterTable counter, long tick) {
        this(anchor, fixed, station, gate, scan, attack, leashAt, leash, seq, counter, tick, null, null);
    }

    /** LEADER 跟领袖；SELF 每兵自己的点；POINT 全编队共用的点；ROUTE 巡逻的当前路点；SEARCH 攻击的搜索点；LOCAL 跨维度就地点；NONE 无首领 */
    public enum Anchor { LEADER, SELF, POINT, ROUTE, SEARCH, LOCAL, NONE }

    /** FORMATION 按阵位站；WANDER 自由活动漫步；STAND 坚守原地（stance_v3 §3：脚不动，只在被推离站点时走回去） */
    public enum Station { FORMATION, WANDER, STAND }

    /**
     * 姿态门槛（stance_v3 §2）：ENEMY = 主动（主动目标 ∪ 反击 ∪ 首领正在打的 ∪ 首要目标）；PASSIVE = 被动（只有 反击 ∪ 首领正在打的 ∪ 首要目标）；
     * CEASEFIRE = 停火（只打首要目标，不躲不撤）；HOSTILE = 隐身投送途中（敌对生物 + 冲着我们生气的中立，原被动的规则）；
     * RECALL = 号角召来途中只还手贴身打我的（群 N20：吹号是明确的指令，压过跟随时打怪，AC-HORN-RECALL-1）
     */
    public enum Gate { ENEMY, PASSIVE, CEASEFIRE, HOSTILE, RECALL }

    public enum Scan { DYNAMIC, FIXED }

    /** 无首领的兵：没有命令（打谁按 isEnemy、现行获取半径、现行 leaderId = null 路径），不看反击记录 */
    public static final OrderView NONE = new OrderView(Anchor.NONE, null, Station.FORMATION, Gate.ENEMY, Scan.FIXED, null, null, 0, 0, null, 0);

    public boolean none() {
        return anchor == Anchor.NONE;
    }

    public boolean countered(UUID id) {
        return counter != null && counter.has(id, tick);
    }

    /** 首领 100 tick 内打中过它（「首领正在打的」） */
    public boolean leaderHit(UUID id) {
        return leading != null && leading.has(id, tick);
    }

    /** 本编队的首要目标 */
    public boolean primary(UUID id) {
        return primary != null && id != null && primary.contains(id);
    }

    /** 锚点是不是每兵各自的点（这类锚点的站位不再加阵位偏移，兵站在点上） */
    public boolean ownPoint() {
        return anchor == Anchor.SELF || anchor == Anchor.SEARCH || anchor == Anchor.LOCAL;
    }
}
