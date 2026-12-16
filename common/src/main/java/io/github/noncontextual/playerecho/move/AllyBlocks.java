package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.control.route.AllyBlockTable;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.NavProf;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.core.MtGuard;
import io.github.noncontextual.playerecho.brain.core.Prof;
import io.github.noncontextual.playerecho.brain.mt.ChunkView;
import io.github.noncontextual.playerecho.brain.mt.Mt;
import io.github.noncontextual.playerecho.brain.mt.MtAbort;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;

/**
 * D1 keepAllyBlocks（docs/design/nav_batch3.md §3）的入口；表本身归 M7 预约（route/Reservations.get().allyBlocks()，movement_fit_o11 §2.7）。
 * 同 PillarClaims / ClimbSlots，NullArmy.clearNavTables() 清（停服、GameTest reset）；记的是世界里的块，放块人离场不放掉。
 * 只在服务端主线程用
 */
public final class AllyBlocks {
    public static boolean ON = !"false".equals(SwitchRegistry.property("playerecho.navKeepAllyBlocks"));
    public static final AllyBlockTable TABLE = io.github.noncontextual.playerecho.brain.control.route.Reservations.get().allyBlocks();

    private AllyBlocks() {}

    public static void clear() {
        io.github.noncontextual.playerecho.brain.core.MtGuard.check("AllyBlocks.clear");
        TABLE.clear();
    }

    /** 阵营键：编队阵营（不在编队 / 在两个编队为 null）+ 计分板队伍 */
    private static String side(Navigator.Host host, ServerPlayer p) {
        var team = p.getTeam();
        return host.sharedFaction(p) + "|" + (team == null ? "" : team.getName());
    }

    /** 兵的路在 pos 放下了 block（Navigator 跟路时看到计划要放的格已经是实心） */
    public static void placed(Navigator.Host host, ServerPlayer p, BlockPos pos, Block block, int serial, int now) {
        io.github.noncontextual.playerecho.brain.core.MtGuard.check("AllyBlocks.placed");
        if (TABLE.record(WorldScope.id(p), pos.asLong(), p.getUUID(), side(host, p), block, serial, now)) NavProf.note("nav:keepAlly:record");
    }

    static void active(UUID me, int serial) {
        TABLE.active(me, serial);
    }

    private record Placement(BlockPos pos, Block block) {}

    static final class PlacementDraft {
        private final Path path;
        private final int index;
        private final long blocks;
        private final List<Placement> found;

        private PlacementDraft(Path path, int index, long blocks, List<Placement> found) {
            this.path = path;
            this.index = index;
            this.blocks = blocks;
            this.found = found;
        }

        static PlacementDraft compute(Path path, int index, ChunkView chunks, long blocks) {
            if (!ON) return null;
            long start = Prof.t0();
            try {
                List<Placement> found = new ArrayList<>();
                scanPlacements(path, index, pos -> {
                    var state = chunks.getBlockState(pos);
                    if (state.isAir()) return null;
                    if (state.getBlock().hasDynamicShape()) throw new MtAbort("ally placement shape");
                    return state.getCollisionShape(chunks, pos).isEmpty() ? null : state.getBlock();
                }, (pos, block) -> found.add(new Placement(pos, block)));
                return new PlacementDraft(path, index, blocks, found);
            } catch (MtAbort unavailable) {
                if (Prof.profile) Prof.count("allyPlaces:unavailable", 1);
                return null;
            } finally {
                Prof.lap("workers:allyPlaces", start);
            }
        }

        boolean commit(Navigator.Host host, ServerPlayer player, Path current, int cursor, int serial, int now) {
            MtGuard.check("AllyBlocks.PlacementDraft.commit");
            boolean valid = current == path && cursor == index && blocks == Mt.blocks;
            if (Prof.profile) Prof.count(valid ? "allyPlaces:commit" : "allyPlaces:recompute", 1);
            if (!valid) return false;
            for (var place : found) placed(host, player, place.pos, place.block, serial, now);
            return true;
        }
    }

    static void recordPath(Navigator.Host host, ServerPlayer player, Path path, int index, int serial, int now) {
        var world = player.level();
        scanPlacements(path, index, pos -> {
            var state = world.getBlockState(pos);
            return state.isAir() || state.getCollisionShape(world, pos).isEmpty() ? null : state.getBlock();
        }, (pos, block) -> placed(host, player, pos, block, serial, now));
    }

    private static void scanPlacements(Path path, int index, Function<BlockPos, Block> blockAt,
                                       BiConsumer<BlockPos, Block> found) {
        int last = Math.min(path.size() - 1, index + 3);
        for (int i = Math.max(1, index - 3); i <= last; i++) {
            Path.Step step = path.get(i);
            int n = Moves.placed(step.kind(), step.edits());
            for (int k = 0; k < n; k++) {
                long edit = step.edits()[k];
                BlockPos pos = new BlockPos(Moves.unpackX(edit), Moves.unpackY(edit), Moves.unpackZ(edit));
                Block block = blockAt.apply(pos);
                if (block != null) found.accept(pos, block);
            }
        }
    }

    /**
     * pos 对 p 现在受保护（D1）：counter 非空时受保护记一次。记录的方块已经不是那种（被挖、被炸、换了）就删掉记录、不保护
     */
    static boolean protects(Navigator.Host host, ServerPlayer p, BlockPos pos, int now, String counter) {
        if (!ON || TABLE.isEmpty()) return false;
        String world = WorldScope.id(p);
        long key = pos.asLong();
        Object block = TABLE.block(world, key);
        if (block == null) return false;
        if (p.level().getBlockState(pos).getBlock() != block) {
            TABLE.drop(world, key);
            NavProf.note("nav:keepAlly:stale");
            return false;
        }
        if (TABLE.verdict(world, key, p.getUUID(), side(host, p), now) == AllyBlockTable.Verdict.FREE) return false;
        if (counter != null) NavProf.note(counter);
        return true;
    }

    /** pos 记着是别的兵放的块（不看保护期；BF1129 #2b 判头顶被队友块压住） */
    static boolean byOther(ServerPlayer p, BlockPos pos) {
        UUID o = TABLE.owner(WorldScope.id(p), pos.asLong());
        return o != null && !o.equals(p.getUUID());
    }

    /** 规划 / 脱困网格的「不挖」名单：base（NULL Strike 门框）加上受保护的格 */
    static Predicate<BlockPos> guard(Navigator.Host host, ServerPlayer p, Predicate<BlockPos> base, int now, String counter) {
        if (!ON) return base;
        return pos -> base.test(pos) || protects(host, p, pos, now, counter);
    }
}
