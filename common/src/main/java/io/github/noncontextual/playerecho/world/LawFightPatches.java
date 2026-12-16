package io.github.noncontextual.playerecho.world;

import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.platform.Hooks;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.CommandBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

/**
 * LawFight 北方议会存档的修补，开服时与区块加载时检查，命令方块仍是原文才改（改过的不再动，不是这张图也不动）：
 * ① FlameFrags 拿附了锋利的木铲冒充长矛，突刺靠 `tp ^ ^1 ^6` 瞬移，前方有墙会被传进墙里。
 * 换成 1.21.11 真长矛（netherite_spear，带 lunge），突刺改成 `/playerecho dev stab`：真刺击，突进靠物理，撞墙会停。
 * ② 锤 bot 的「下落窗口」读 `FallDistance`，1.21.11 的实体 NBT 键是 `fall_distance`，`data get` 一直失败、Falling 记分不更新（AC-LAW-1）。
 * ② 有两块所在区块不是强加载，开服时没加载，所以区块加载时也查一次。
 * 区块加载回调里不能直接改：markDirty 会回头向世界要这个还没加载完的区块，服务器线程卡死（0.7.9 进不了存档）。只记下区块，下一 tick 再改。
 */
public final class LawFightPatches {
    record Patch(BlockPos pos, String from, String to) {}

    static final String STAB = "playerecho dev stab FlameFrags";

    static final List<Patch> PATCHES = patches();
    private static final Set<Long> PENDING = new HashSet<>();

    private LawFightPatches() {}

    private static List<Patch> patches() {
        List<Patch> l = new ArrayList<>();
        l.add(new Patch(new BlockPos(-182, -41, -2392),
                "item replace entity FlameFrags hotbar.4 with minecraft:wooden_shovel[minecraft:enchantments={unbreaking:3,sharpness:5}]",
                "item replace entity FlameFrags hotbar.4 with minecraft:netherite_spear[minecraft:enchantments={unbreaking:3,sharpness:5,lunge:3}]"));
        l.add(new Patch(new BlockPos(-188, -45, -2392),
                "execute at FlameFrags run tp FlameFrags ^ ^1 ^6",
                STAB));
        fallKey(l, -169, -46, -2395, "FlameFrags");
        fallKey(l, -127, -46, -2373, "MinuteTech");
        fallKey(l, -199, -46, -2345, "Marlowww");
        fallKey(l, -200, -46, -2344, "LettuceK");
        fallKey(l, -169, -45, -2346, "Wemmbu");
        fallKey(l, -142, -46, -2342, "Jaden_MAN");
        return List.copyOf(l);
    }

    private static void fallKey(List<Patch> l, int x, int y, int z, String bot) {
        String from = "/execute as " + bot + " store result score @s Falling run data get entity @s FallDistance";
        l.add(new Patch(new BlockPos(x, y, z), from, from.replace("FallDistance", "fall_distance")));
    }

    public static void register() {
        Hooks.STARTED.register(LawFightPatches::apply);
        Hooks.CHUNK_LOAD.register(LawFightPatches::onChunkLoad);
        Hooks.TICK_END.register(LawFightPatches::drain);
    }

    /** pos 处的命令方块若仍是原文，返回新文；否则 null */
    static String rewrite(BlockPos pos, String command) {
        for (Patch patch : PATCHES) if (patch.pos().equals(pos) && patch.from().equals(command)) return patch.to();
        return null;
    }

    /** 按 key 位置的补丁改这个命令方块（生产里 key = 它自己的位置；GameTest 用场地里的方块冒充） */
    public static boolean patch(CommandBlockEntity cb, BlockPos key) {
        String to = rewrite(key, cb.getCommandBlock().getCommand());
        if (to == null) return false;
        cb.getCommandBlock().setCommand(to);
        cb.setChanged();
        ModLog.LOG.info("LawFight 修补：{} 改为「{}」", key.toShortString(), to);
        return true;
    }

    private static void apply(MinecraftServer server) {
        ServerLevel w = server.overworld();
        for (Patch patch : PATCHES) {
            if (!w.hasChunk(patch.pos().getX() >> 4, patch.pos().getZ() >> 4)) continue;
            if (w.getBlockEntity(patch.pos()) instanceof CommandBlockEntity cb) patch(cb, patch.pos());
        }
    }

    private static void onChunkLoad(ServerLevel world, LevelChunk chunk) {
        if (!WorldScope.is(world, Level.OVERWORLD)) return;
        ChunkPos cp = chunk.getPos();
        for (Patch patch : PATCHES)
            if (patch.pos().getX() >> 4 == cp.x && patch.pos().getZ() >> 4 == cp.z) PENDING.add(cp.toLong());
    }

    private static void drain(MinecraftServer server) {
        if (PENDING.isEmpty()) return;
        ServerLevel w = server.overworld();
        for (Iterator<Long> it = PENDING.iterator(); it.hasNext(); ) {
            ChunkPos cp = new ChunkPos(it.next());
            it.remove();
            if (!w.hasChunk(cp.x, cp.z)) continue;
            for (Patch patch : PATCHES) {
                if (patch.pos().getX() >> 4 != cp.x || patch.pos().getZ() >> 4 != cp.z) continue;
                if (w.getBlockEntity(patch.pos()) instanceof CommandBlockEntity cb) patch(cb, patch.pos());
            }
        }
    }

    /** 停服后（STOPPED），RuntimeState 按登记顺序调（AG1128 R6 S-T1） */
    public static void runtimeStopped(net.minecraft.server.MinecraftServer s) {
        PENDING.clear();
    }
}
