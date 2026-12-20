package io.github.noncontextual.playerecho.brain.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.function.IntSupplier;

/**
 * 每兵一份的听觉状态（4c，docs/SKILLS.md §3.8.3；从 BotUnit.listenSounds 原样搬出，docs/design/hearing_off.md §3）：上次取声音的 tick、
 * 排队等反应的、已送达的（发出者 → 最近一次，keep tick 内有效）、本 tick 送达的。总开关不在这里：宿主每 tick 三选一调 {@link #listen} / {@link #idle} / {@link #off}。
 * 抽数：每条「听得到、敌人发出」的声音先抽一次判断性反应（reaction，宿主的感知流），再由 Hearing.perceive 抽 1–5 次（rng，宿主的记忆流）；off / idle 不抽
 */
public final class Ear {
    /** 取「上次以来」的声音：tick 在 (after, now] 的，追加进 out（out 已清空） */
    public interface Tape {
        void since(long after, List<Hearing.Sound> out);
    }

    private long polled = Long.MIN_VALUE;
    private final List<Hearing.Heard> queue = new ArrayList<>();
    private final Map<Integer, Hearing.Heard> heard = new HashMap<>();
    private final Set<Integer> now = new HashSet<>();
    private final List<Hearing.Sound> buf = new ArrayList<>();
    /** 一次 listen 内的敌我结果（发出者 → 是否敌人）：同一发出者一 tick 常有几条声音（脚步、挥击、受伤），谓词只查一次；谓词纯读世界，结果与逐条查相同 */
    private final Map<Integer, Boolean> enemies = new HashMap<>();
    /** 测量（单元测试 / ScanProbe）：累计取过几次录像带、走过几条声音；最近一次 listen 走过的与过了响度粗筛的条数 */
    private long polls, walked;
    private int lastTotal, lastAudible;

    /**
     * 有目标或在追猎、听觉开着：取上次以来的声音（第一次只记 tick 不取），不是自己发的、听得到、是敌人发的才按 ear / yaw 加误差排队；
     * 到期的送达（同一发出者留最新一次），过期（送达后超过 keep tick）的丢掉。返回本 tick 送达几条
     */
    public int listen(long tick, Tape tape, int self, Vec3 ear, float yaw, IntSupplier reaction, Hearing.Params p, int keep, Rng rng, IntPredicate enemy) {
        now.clear();
        lastTotal = lastAudible = 0;
        if (polled != Long.MIN_VALUE) {
            polls++;
            buf.clear();
            tape.since(polled, buf);
            lastTotal = buf.size();
            walked += lastTotal;
            if (!enemies.isEmpty()) enemies.clear();
            java.util.function.Function<Integer, Boolean> isEnemy = enemy::test;
            for (Hearing.Sound snd : buf) {
                if (snd.emitter() == self) continue;
                // 响度不够的 perceive 不抽随机数就返回 null：先粗筛再查发出者与敌我（P3a #4，抽数不变）
                if (!Hearing.audible(snd, ear, p)) continue;
                lastAudible++;
                if (!enemies.computeIfAbsent(snd.emitter(), isEnemy)) continue;
                int r = reaction.getAsInt();
                Hearing.Heard h = Hearing.perceive(snd, ear, yaw, r, p, rng);
                if (h != null) queue.add(h);
            }
        }
        polled = tick;
        int delivered = 0;
        for (java.util.Iterator<Hearing.Heard> it = queue.iterator(); it.hasNext(); ) {
            Hearing.Heard h = it.next();
            if (h.due() > tick) continue;
            it.remove();
            heard.put(h.emitter(), h);
            now.add(h.emitter());
            delivered++;
        }
        if (!heard.isEmpty()) heard.values().removeIf(h -> tick - h.due() > keep);
        return delivered;
    }

    /** 听觉开着、但没有目标也不在追猎：不取声音（漏掉的这段不补），本 tick 没有送达；排队的与已送达的留着（同改前） */
    public void idle(long tick) {
        now.clear();
        polled = tick;
    }

    /** 听觉关着（hearing.enabled = false）：什么都不留，不取声音、不抽数；再打开时从打开那一 tick 起听 */
    public void off(long tick) {
        now.clear();
        if (!queue.isEmpty()) queue.clear();
        if (!heard.isEmpty()) heard.clear();
        polled = tick;
    }

    /** 换世界 / 复活（BotUnit.relocated） */
    public void reset() {
        queue.clear();
        heard.clear();
        now.clear();
        polled = Long.MIN_VALUE;
    }

    /** 本 tick 送达了 id 发出的声音 */
    public boolean heardNow(int id) {
        return now.contains(id);
    }

    /** 送达过、还没过期 */
    public boolean has(int id) {
        return heard.containsKey(id);
    }

    /** 送达过、还没过期的 id 的估计位置，没有为 null */
    public Vec3 at(int id) {
        Hearing.Heard h = heard.get(id);
        return h == null ? null : h.at();
    }

    public long polled() {
        return polled;
    }

    public long polls() {
        return polls;
    }

    public long walked() {
        return walked;
    }

    public int lastTotal() {
        return lastTotal;
    }

    public int lastAudible() {
        return lastAudible;
    }

    /** 排队等反应的条数（测试用） */
    public int pending() {
        return queue.size();
    }
}
