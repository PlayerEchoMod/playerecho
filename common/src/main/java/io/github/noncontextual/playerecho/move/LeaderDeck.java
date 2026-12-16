package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.control.route.Reservations;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;

/**
 * 首领身边的台面（作者 11-13「我总感觉他们不会搭平台」「补缝隙拓宽」；录像 16:42：兵放的 1175 块里 1132 块是垫自己脚下的柱子，
 * 首领那一层只有一根根孤柱，72 个兵同时站得上去的最多 25 个，会飞的没地方落、在头顶盘旋）。
 *
 * 已经站到首领那一层的兵，把自己身边的缝补上：首领脚下那一层、离首领 rings 圈以内、紧挨着自己站的那一格的空格，
 * 四邻里已有两格以上是实心的（真的是缝，不是台沿；首领那一层能站的格比兵数少时放宽到一格，见 job），而且下面是深的（往下 DROP 格都是空气——台阶、浅坑、水面不补）。
 * 一格一格地领：领到的格别人不领（CLAIM tick，M7 预约表 DECK：每兵一格），搭了 STALL tick 没搭上就记进这名兵的统一失败记忆（BUILD，前提 = 这一格的支点数，BAN 作半衰期，backoff_audit_1207 §6.9 a37）。每补一格，旁边的空格又多出实心的邻格，
 * 孤柱之间就连成了一片；直的台沿（只有一个实心邻格）不会往外长，所以不会在平地的悬崖边上凭空搭出去。
 * 由指令技能 endRing 领活（同末地门边平台），执行是站在原地放：潜行挪到自己这一格朝那边的边上、对着脚下那块的侧面放一块
 *（BotUnit.deckBuild，同 RoadWork 的放法）。不走寻路——领到的格就在脚边，走寻路要先搜一条带搭路的路，实测每格要 130 tick。
 * -Dplayerecho.leaderDeck=false 关
 *
 * 11-14 夜（作者「拓宽道路倾向的士兵感觉有点少，还有我阶梯搭的时候也多来点这样的士兵」「还有我边行军边拓宽，不止站定」；WIDE，
 * -Dplayerecho.deckWide=false 回到上面的旧规则）：
 * ①补的是**自己脚下那一层**紧挨着自己的格，不再要求和首领同一层——首领在搭阶梯、兵排在阶梯上时每一级都能往两边拓；
 * ②不再要求首领站在地上（首领边走边跳时一半的 tick 不在地上，活一会儿有一会儿没有）；
 * ③范围从首领身边 rings + 2 圈放到 ZONE 格（跟在后面那一串兵也拓），高差 LEVELS 以内；
 * ④不在首领那一层的兵要站在一条路上才拓（onPath），就在首领脚边、只差一两级的先上去（NEAR）；手上有往上搭的名额的不拓；
 * ⑤往哪儿拓：**首领走过的那条线两侧 TRAIL_W 格以内**（trail：首领每踩进一个新的格，把它周围 ±TRAIL_W、上下一级的格记下来）。这些格只要有一个实心邻格就补，
 * 所以 1 格宽的路、阶梯会被拓到 2 × TRAIL_W + 1 格宽为止，不会无边地往外长。只在首领行军时做（MARCH tick 内踩进过新的格）；首领站定后回到旧规则。
 * 不在这条线上的格照旧规则（首领那一层、rings 圈内、两个实心邻格，站不下时放宽到一个）。
 * 试过没留的：「身边挤着、脚下这一片窄就照一个实心邻格往旁边铺」——平路上拓宽的格数没有更多（165 对 196），小台子上 4 次里 2 次有人被带下去（AC-EDGE-1）
 */
public final class LeaderDeck {
    private LeaderDeck() {}

    public static final int RETRY = 4;

    public static boolean handBusy(long now, long buildAt, long retryAt) {
        // 快照读上一 tick 的输入。刚搭过时等一次补缝复查，连续空查不能一直占着手。
        return now - buildAt <= 1 || now <= retryAt && now - buildAt <= 1 + RETRY;
    }

    static boolean ENABLED = !"false".equals(SwitchRegistry.property("playerecho.leaderDeck"));
    public static boolean WIDE = !"false".equals(SwitchRegistry.property("playerecho.deckWide"));
    static final int ZONE = Integer.getInteger("playerecho.deckZone", 16), LEVELS = 10, NEAR = 3;
    static final int TRAIL_W = Integer.getInteger("playerecho.deckTrailW", 2), TRAIL_MAX = 30000, MARCH = 100;

    /** 首领走过的线两侧的脚格（world、最近踩的格、格表：插入序，超过 TRAIL_MAX 丢最老的） */
    private static final class Trail {
        ServerLevel world;
        long last = Long.MIN_VALUE;
        /** 首领上一次踩进新格的 tick（第一格不算） */
        long movedAt = Long.MIN_VALUE / 2;
        final java.util.LinkedHashMap<Long, Boolean> near = new java.util.LinkedHashMap<>(1024) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, Boolean> eldest) {
                return size() > TRAIL_MAX;
            }
        };
    }

    private static final Map<UUID, Trail> TRAILS = new HashMap<>();

    /** 首领着地、踩进了一个新的格时记一次（每名兵每 tick 都会经过这里，大多数时候只比一个 long） */
    private static Trail trail(ServerLevel w, Player leader, int lx, int ly, int lz, long now) {
        Trail t = TRAILS.computeIfAbsent(leader.getUUID(), k -> new Trail());
        if (t.world != w) {
            t.world = w;
            t.near.clear();
            t.last = Long.MIN_VALUE;
        }
        long key = BlockPos.asLong(lx, ly, lz);
        if (leader.onGround() && key != t.last) {
            if (t.last != Long.MIN_VALUE) t.movedAt = now;
            t.last = key;
            for (int dx = -TRAIL_W; dx <= TRAIL_W; dx++) for (int dz = -TRAIL_W; dz <= TRAIL_W; dz++) for (int dy = -1; dy <= 1; dy++)
                t.near.put(BlockPos.asLong(lx + dx, ly + dy, lz + dz), Boolean.TRUE);
        }
        return t;
    }
    /** occupied 往下看这么多格 */
    static final int COLUMN_BELOW = 32;
    public static final int BAN = 400;
    static final int STALL = 100, CLAIM = 40, RESERVE = 8, REACH = 1, DROP = 4;

    /** 诊断计数（GameTest 读）：进过 job 几次、过了门几次、给出活几次 */
    public static int asked, passed, given, built, ticks, moving;
    /** 诊断：候选格被哪一条筛掉（0 圈外 1 封着 2 别人领了 3 脚头不空 4 下面不够深 5 实心邻格不足 6 有人挡着） */
    public static final int[] why = new int[7];

    private static final Reservations R = Reservations.get();

    private static Reservations.Resource deck(ServerLevel w, int x, int y, int z) {
        return Reservations.Resource.of(Reservations.Kind.DECK, WorldScope.id(w), x, y, z);
    }

    /** 这名兵站在首领那一层、离首领 rings + 2 圈以内（首领站在地上、同一世界） */
    public static boolean site(ServerPlayer p, Player leader, int rings) {
        if (WIDE) return ENABLED && leader != null && leader != p && WorldScope.same(leader, p) && p.onGround()
                && Math.abs(p.getY() - leader.getY()) <= LEVELS
                && Math.max(Math.abs(p.getBlockX() - leader.getBlockX()), Math.abs(p.getBlockZ() - leader.getBlockZ())) <= Math.max(rings + 2, ZONE);
        if (!ENABLED || leader == null || leader == p || !WorldScope.same(leader, p) || !leader.onGround() || !p.onGround()) return false;
        // 要和首领同一层：低一层的兵去补「首领脚下那一层」等于在自己脚的高度放块，被自己的身体挡着，一直点一直放不上（实测 167 次点击 0 块）
        if (Math.abs(p.getY() - leader.getY()) > 0.6) return false;
        return Math.max(Math.abs(p.getBlockX() - leader.getBlockX()), Math.abs(p.getBlockZ() - leader.getBlockZ())) <= rings + 2;
    }

    /**
     * 这名兵这一 tick 要补的格（脚格，世界坐标）；没活为 null。crowd = 跟着这名首领的兵数。首领那一层、rings 圈内能站的格比兵数少（首领站在孤柱 / 窄台上）时放宽：只要有一个实心邻格就补，
     * 台面往外长到够每人一格为止；够了就回到只补缝（两个实心邻格）。平地的悬崖边上能站的格本来就够，不会放宽。
     * fails = 这名兵的统一失败记忆（BUILD 记录：搭不上的格，支点没变时按 BAN 半衰期再领）
     */
    public static BlockPos job(ServerPlayer p, Player leader, int rings, int crowd, io.github.noncontextual.playerecho.brain.core.AtomFailMemory fails, long now) {
        asked++;
        if (!site(p, leader, rings) || !io.github.noncontextual.playerecho.brain.mech.McBlockGrid.placeAllowed.test(p) || io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.blockCount(p) <= RESERVE) return null;
        passed++;
        ServerLevel w = p.level();
        int lx = leader.getBlockX(), lz = leader.getBlockZ(), ly = Mth.floor(leader.getY() + 0.01);
        // 补哪一层：WIDE = 自己脚下那一层；旧规则 = 首领脚下那一层（site 已保证两者同层）
        int fy = WIDE ? Mth.floor(p.getY() + 0.01) : ly;
        Trail trail = WIDE ? trail(w, leader, lx, ly, lz, now) : null;
        // 行军中才沿线拓宽：首领 MARCH tick 内踩进过新的格。首领站定以后回到旧规则——够站就不动（小台子上人人去台沿铺，
        // AC-EDGE-1 平台 6 名兵第 33 tick 就有人被带下去，11-14 实测 4 次里 2 次）
        boolean walked = trail != null && trail.movedAt > Long.MIN_VALUE / 2, marching = walked && now - trail.movedAt <= MARCH;
        int px = p.getBlockX(), pz = p.getBlockZ();
        UUID id = p.getUUID();
        // 不在首领那一层的兵要站在一条路上才拓（四邻里至少有一列是走得过去的：平着、上一级或下一级）。正往上垫的孤柱顶上四邻都是空的：
        // 在那里往旁边铺会打断垫柱子、把人带下去（AC-CLIMB-SLOTS-1 两个种子都红、AC-BRIDGE-4 的坠落从 1 次变 3–4 次，11-14 实测）
        if (WIDE && fy != ly && !onPath(w, new BlockPos.MutableBlockPos(), px, fy, pz)) return null;
        // 就在首领脚边、只差一两级没上去的兵先上去，不在下面那一层铺（AC-BRIDGE-6：差一级的兵停在自己的柱顶上往旁边铺，第 902 tick 还没连上）
        if (WIDE && fy != ly && Math.max(Math.abs(px - lx), Math.abs(pz - lz)) <= NEAR) return null;
        BlockPos best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        // 站不下 = 首领 rings 圈内过落点检查的跟随站格（LeaderStands）不够每人一格；这名首领没有站格表（开关关着、阵型不是空闲站位类、没人来要格）时
        // 照旧数首领那一层 rings 圈内能站的格（11-15：没有表时原来一律答「站得下」，楔形阵 / 搭路场景里拓台面不开，AC-BRIDGE-13、AC-ROAD 回归）
        int minSolid = crowd > 0 && fy == ly && leader.onGround()
                && (LeaderStands.tracks(leader.getUUID()) ? LeaderStands.shortOfRoom(leader.getUUID(), rings) : capacity(w, leader, lx, fy, lz, rings, now) < crowd) ? 1 : 2;
        for (int dx = -REACH; dx <= REACH; dx++) for (int dz = -REACH; dz <= REACH; dz++) {
            int reach = Math.abs(dx) + Math.abs(dz);
            if (reach == 0 || reach > REACH) continue;
            int x = px + dx, z = pz + dz;
            long key = BlockPos.asLong(x, fy, z);
            // 首领停下以后，他身边 rings 圈内回到旧规则；身后那条走过的线照旧拓（跟在后面的兵还在路上）。从没挪过窝的首领没有线
            boolean onTrail = walked && (marching || Math.max(Math.abs(x - lx), Math.abs(z - lz)) > rings) && trail.near.containsKey(key);
            // 不在线上的格照旧规则：首领那一层、rings 圈内，而且首领站在地上（同改前；没走过路的首领身边与改前逐条相同）
            if (!onTrail && (fy != ly || !leader.onGround() || Math.max(Math.abs(x - lx), Math.abs(z - lz)) > rings)) { why[0]++; continue; }
            if (fails.strikes(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.BUILD, key) > 0 && !fails.worth(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.BUILD, key, support(w, m, x, fy, z), (int) now, io.github.noncontextual.playerecho.brain.core.AtomFailMemory.RETRY_COST)) { why[1]++; continue; }
            Reservations.Hold c = R.holder(deck(w, x, fy, z), now);
            if (c != null && !c.owner.equals(id)) { why[2]++; continue; }
            if (!gap(w, m, x, fy, z, onTrail ? 1 : minSolid)) continue;
            if (occupied(w, p, x, fy, z)) { why[6]++; continue; }
            // 近的先；一样近时离首领近的先（台面从里往外长）
            double score = reach * 100 + Math.hypot(x - lx, z - lz);
            if (score < bestScore) {
                bestScore = score;
                best = new BlockPos(x, fy, z);
            }
        }
        if (best != null) given++;
        // 改前 until = now + CLAIM、until <= now 失效：持有到 now + CLAIM − 1
        if (best != null) R.claim(deck(w, best.getX(), best.getY(), best.getZ()), id, Reservations.NO_CELL, now, CLAIM - 1);
        return best;
    }

    /** (x, fy, z) 这一格（脚格）是台面上的缝：脚、头两格空，脚下是空气且往下 DROP 格都是空气，脚下那一层的四邻至少两格实心 */
    /** 每名首领每 tick 数一遍：首领那一层、rings 圈内脚下实心、脚头两格空的格数 */
    private static final Map<UUID, long[]> CAPACITY = new HashMap<>();

    private static int capacity(ServerLevel w, Player leader, int lx, int fy, int lz, int rings, long now) {
        long[] c = CAPACITY.computeIfAbsent(leader.getUUID(), k -> new long[]{Long.MIN_VALUE, 0});
        if (c[0] == now) return (int) c[1];
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        int n = 0;
        for (int dx = -rings; dx <= rings; dx++) for (int dz = -rings; dz <= rings; dz++) {
            m.set(lx + dx, fy - 1, lz + dz);
            if (!w.getBlockState(m).isCollisionShapeFullBlock(w, m)) continue;
            if (w.getBlockState(m.set(lx + dx, fy, lz + dz)).isAir() && w.getBlockState(m.set(lx + dx, fy + 1, lz + dz)).isAir()) n++;
        }
        c[0] = now;
        c[1] = n;
        return n;
    }

    /** (px, fy, pz) 站的这一格连着路：四邻里至少一列在 fy − 2 … fy 有实心方块、上面两格空（平着走、下一级、上一级都算） */
    private static boolean onPath(ServerLevel w, BlockPos.MutableBlockPos m, int px, int fy, int pz) {
        for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) for (int top = fy - 2; top <= fy; top++) {
            m.set(px + d[0], top, pz + d[1]);
            if (!w.getBlockState(m).isCollisionShapeFullBlock(w, m)) continue;
            if (w.getBlockState(m.set(px + d[0], top + 1, pz + d[1])).isAir() && w.getBlockState(m.set(px + d[0], top + 2, pz + d[1])).isAir()) return true;
        }
        return false;
    }

    private static boolean gap(ServerLevel w, BlockPos.MutableBlockPos m, int x, int fy, int z, int minSolid) {
        if (!w.getBlockState(m.set(x, fy, z)).isAir() || !w.getBlockState(m.set(x, fy + 1, z)).isAir()) { why[3]++; return false; }
        for (int k = 1; k <= DROP; k++) if (!w.getBlockState(m.set(x, fy - k, z)).isAir()) { why[4]++; return false; }
        int solid = 0;
        for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            m.set(x + d[0], fy - 1, z + d[1]);
            if (w.getBlockState(m).isCollisionShapeFullBlock(w, m)) solid++;
        }
        if (solid < minSolid) why[5]++;
        return solid >= minSolid;
    }

    /** 这一列里有别人（挂在边上、正往下掉，或者还在下面往上垫——在它头顶补一块就把它盖在下面了）：先不补 */
    private static boolean occupied(ServerLevel w, ServerPlayer p, int x, int fy, int z) {
        return !w.getEntities(p, new AABB(x, fy - COLUMN_BELOW, z, x + 1, fy + 2, z + 1)).isEmpty();
    }

    /** 搭不上：放掉这一格的预约（失败记在兵的 BUILD 记录里，BotUnit.banBuildCell） */
    public static void release(ServerPlayer p, BlockPos cell, long now) {
        R.free(deck(p.level(), cell.getX(), cell.getY(), cell.getZ()), now);
    }

    /** BUILD 记录的前提（§6.9 a37）：(x, fy, z) 脚下那一层四邻的实心格数；别人补上一块就变 */
    public static long support(ServerLevel w, BlockPos.MutableBlockPos m, int x, int fy, int z) {
        int solid = 0;
        for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            m.set(x + d[0], fy - 1, z + d[1]);
            if (w.getBlockState(m).isCollisionShapeFullBlock(w, m)) solid++;
        }
        return solid;
    }

    /** 停服清（RuntimeState，AG1128 R6 S-T1） */
    public static void clear() {
        TRAILS.clear();
        CAPACITY.clear();
    }
}
