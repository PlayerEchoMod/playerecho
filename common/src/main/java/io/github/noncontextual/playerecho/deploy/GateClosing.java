package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** 关门：排队拆、间隔、声音、残骸 */
public final class GateClosing {
    private final StrikeJob job;

    GateClosing(StrikeJob job) {
        this.job = job;
    }

    boolean closing() { return closing; }

    /** 正在一座座关：不再出兵，关完 finished */
    public boolean closing;
    final ArrayDeque<Integer> closeQueue = new ArrayDeque<>();
    int closeDelay;
    /** 军队解散 / 清军拆门（gate_network_1210 §1.6）：每座门各自随机延迟，不按这一批的关门设置 */
    boolean demolish;
    static final int DEMOLISH_MIN = 5, DEMOLISH_MAX = 60, WRECK_CHECK = 20;
    /** 坏门（门方块缺了）→ 到这一 tick 拆掉剩下的门框 */
    final it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap wrecks = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();
    final java.util.BitSet wreckDone = new java.util.BitSet();
    /** 被炸坏或不完整的门（§1.6）：发现后随机延迟拆掉残框，还原原方块 */
    void wreckTick() {
        if (job.ticked % WRECK_CHECK == 0)
            for (int i = 0; i < job.gates.size(); i++)
                if (!wreckDone.get(i) && !wrecks.containsKey(i) && job.loaded(i) && !job.intact(i)) wrecks.put(i, job.ticked + DEMOLISH_MIN + job.rng.nextInt(DEMOLISH_MAX - DEMOLISH_MIN));
        if (wrecks.isEmpty()) return;
        var it = wrecks.int2IntEntrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            int i = e.getIntKey();
            if (job.ticked < e.getIntValue() || !job.loaded(i)) continue;
            it.remove();
            retire(i);
            breakSounds(job.gates.get(i));
        }
    }

    /**
     * 一座门的方块就地还原、当场了结：门方块不再算入口、预写日志关掉、记成已还原（wreckDone）。之后 abort / 存档都跳过它，
     * 同一位置后来重搭的门不会被这一批再还原一遍（12-10 审阅 #3）
     */
    void retire(int i) {
        if (wreckDone.get(i)) return;
        wreckDone.set(i);
        job.destroyed.set(i);
        StrikeJob.Gate gate = job.gates.get(i);
        StrikeJob.restoreBlocks(job.world, gate.blocks());
        for (StrikeJob.Placed p : gate.blocks()) {
            job.gateBlocks.remove(p.pos());
            job.portalCells.remove(p.pos().asLong());
            GateJournal.close(job.world, p.pos());
        }
    }

    /**
     * 按这一批开门时的设置关：一齐 = 当场全关（同 abort）；其余每隔 closeInterval tick 关一座，随机的间隔在 1–closeInterval 之间抽。
     * 离首领近的先 = 按开始关的那一刻首领（不在线时开门人）的位置排；都不在 = 按开门顺序
     */
    void beginClose(MinecraftServer server) {
        if (closing || job.finished) return;
        StrikeSettings.CloseOrder order = demolish ? StrikeSettings.CloseOrder.RANDOM
                : job.startSettings.closeOrder == null ? StrikeSettings.CloseOrder.ALL : job.startSettings.closeOrder;
        if (order == StrikeSettings.CloseOrder.ALL || job.gates.size() <= 1) {
            job.abort();
            return;
        }
        closing = true;
        job.send = false;
        List<Integer> idx = new ArrayList<>();
        for (int i = 0; i < job.gates.size(); i++) idx.add(i);
        switch (order) {
            case REVERSE -> java.util.Collections.reverse(idx);
            case RANDOM -> {
                for (int i = idx.size() - 1; i > 0; i--) java.util.Collections.swap(idx, i, job.rng.nextInt(i + 1));
            }
            case NEAREST -> {
                UUID who = job.army.leader() != null ? job.army.leader() : job.owner;
                ServerPlayer p = who == null ? null : server.getPlayerList().getPlayer(who);
                if (p != null && WorldScope.same(p, job.world)) {
                    Vec3 at = p.position();
                    idx.sort(java.util.Comparator.comparingDouble(i -> job.gates.get(i).portal().distanceToSqr(at)));
                }
            }
            default -> {
            }
        }
        closeQueue.addAll(idx);
        closeDelay = 0;
    }

    /** 关的那一 tick：到点了关下一座，关完收尾 */
    void closeTick() {
        if (--closeDelay > 0) return;
        Integer gi = closeQueue.poll();
        if (gi != null) {
            shut(gi);
            int gap = Math.max(1, job.startSettings.closeInterval);
            closeDelay = demolish ? demolishGap()
                    : job.startSettings.closeOrder == StrikeSettings.CloseOrder.RANDOM ? 1 + job.rng.nextInt(gap) : gap;
        }
        if (closeQueue.isEmpty()) job.abort();
    }

    /** 拆门的间隔：门少（≤ 4）每座随机 5–59 tick；门多时压短，整批大约 12 秒内拆完（12-10 审阅 #11：128 座逐座累加要 6 分多钟） */
    int demolishGap() {
        if (job.gates.size() <= 4) return DEMOLISH_MIN + job.rng.nextInt(DEMOLISH_MAX - DEMOLISH_MIN);
        return 1 + job.rng.nextInt(Math.max(2, DEMOLISH_MAX * 4 / job.gates.size()));
    }

    /** 拆一座门：仍是我们放的方块就换回原方块，门方块不再算这一批的门；放粒子 */
    void shut(int gi) {
        StrikeJob.Gate gate = job.gates.get(gi);
        retire(gi);
        breakSounds(gate);
        if (StrikeJob.closeParticles()) job.world.sendParticles(net.minecraft.core.particles.ParticleTypes.REVERSE_PORTAL, gate.portal().x, gate.portal().y + 0.5, gate.portal().z,
                StrikeJob.CLOSE_PARTICLES, 0.4, 1.0, 0.4, 0.05);
    }

    /**
     * 关门的声音（作者 11-15 晚「关掉用原版方块破坏的音效（传送门和黑曜石）」）：门里放过的每种方块（黑曜石、传送门）在门中心各放一次
     * 原版破坏音（同原版挖掉方块：方块音组的破坏音，音量 (v + 1) / 2、音调 × 0.8），不放破坏粒子
     */
    void breakSounds(StrikeJob.Gate gate) {
        Set<net.minecraft.world.level.block.Block> played = new java.util.HashSet<>();
        for (StrikeJob.Placed p : gate.blocks()) {
            // 原版碎块粒子（作者 11-15 夜「粒子还是要的吧」）：每块 BREAK_PARTICLES 粒（原版挖一块是 64 粒，一座门约 20 块，十座一齐关太多），关门粒子开关管
            if (StrikeJob.closeParticles() && !p.placed().isAir())
                job.world.sendParticles(new net.minecraft.core.particles.BlockParticleOption(net.minecraft.core.particles.ParticleTypes.BLOCK, p.placed()),
                        p.pos().getX() + 0.5, p.pos().getY() + 0.5, p.pos().getZ() + 0.5, StrikeJob.BREAK_PARTICLES, 0.25, 0.25, 0.25, 0.05);
            if (!played.add(p.placed().getBlock())) continue;
            var group = p.placed().getSoundType();
            job.world.playSound(null, gate.portal().x, gate.portal().y + 0.5, gate.portal().z, group.getBreakSound(), SoundSource.BLOCKS,
                    (group.getVolume() + 1f) / 2f, group.getPitch() * 0.8f);
        }
    }
}
