package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.mech.StandingSite;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.Footholds;
import io.github.noncontextual.playerecho.brain.core.DiveCut;
import io.github.noncontextual.playerecho.brain.core.NetPilot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.mech.BowlProbe;
import io.github.noncontextual.playerecho.brain.mech.VoidZones;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;

/**
 * 鞘翅兜底的落点（design/elytra_net_pilot.md §2）：一次兜底只在定落点那一刻算一次候选，挑一个、登记，飞的路上每 20 tick 只核这一格。
 * 候选按来源分档：0 = 落脚提示（首领 / 命令点）所在台面上连通的格（一格能站、头顶 3 格空就算，不要 3 × 3）；1 = 自己记得的落脚点，起飞点在前；
 * 2 = 大脑判过的安全落点、正下方的地面；3 = 末地返回门碗沿。fallback（驾驶超时 / 复飞用完）时 1、2 在前，0 在后。
 * 有人站着的格、别的兜底兵已经登记的格、刚放弃的格不要；分数 = 离提示 2–5 格最好 + 台边（四邻不能站）+ 挤（八邻有人）。
 * 有人站 = 一次实体查询（提示周围 RADIUS + 2 格的活物）落到格上，不是每格一次查询。
 * 看得见才算（评审 11-15）：台面上的格要从眼睛到格面中心那条线不被方块挡住才能当落点（按分数从好到差试，最多 SIGHT_TRIES 条）；
 * 自己记得的落脚点看不见时按记得的算（能站、没人），看得见才读它现在的样子；飞的路上核格同样，看不见就照旧。
 * 台面的连通搜索读的是方块网格，只用来圈出「首领那一片」，落点本身一定是看见的那一格
 */
final class NetLandingSites {
    /** 台面连通搜索半径（切比雪夫，格）；登记过期（tick） */
    static final int RADIUS = 8, CLAIM_STALE = 400, FOOTHOLDS = 8;
    /** 头顶要空的格数（站立的 2 格之上再要 1 格：从上面滑进来不擦头） */
    static final int HEADROOM = 3;
    /** 一次定落点最多看几条线（台面格 + 落脚点分开算） */
    static final int SIGHT_TRIES = 12;

    record Site(Vec3 at, BlockPos floor, int tier, String why, DiveCut.Support support) {
        Site(Vec3 at, BlockPos floor, int tier, String why) { this(at, floor, tier, why, DiveCut.Support.UNKNOWN); }
    }
    private record Cand(Site site, double score) {}

    /** 换别的模块认领的落点用：返回 true 的格不选；默认 = M7 预约表里别人的站位（STAND，M8 写入；没人写时谁都不占） */
    interface Reservations { boolean reserved(ServerLevel w, BlockPos floor, UUID self); }
    static volatile Reservations RESERVED = (w, c, id) -> io.github.noncontextual.playerecho.brain.control.route.Reservations.get().occupiedBy(WorldScope.id(w), c.getX(), c.getY(), c.getZ(), id,
            w.getServer().getTickCount(), io.github.noncontextual.playerecho.brain.control.route.Reservations.Kind.STAND) != null;

    /** 落点认领在 M7 预约表（LANDING，每兵一格、CLAIM_STALE tick 后失效） */
    private static final io.github.noncontextual.playerecho.brain.control.route.Reservations R = io.github.noncontextual.playerecho.brain.control.route.Reservations.get();
    private static final io.github.noncontextual.playerecho.brain.control.route.Reservations.Kind LANDING = io.github.noncontextual.playerecho.brain.control.route.Reservations.Kind.LANDING;
    /** 测量用：定落点的次数（每次兜底 1 次 + 每次复飞 / 落点失效 1 次） */
    static int commits;

    private NetLandingSites() {}

    static void release(UUID id) { R.release(id, LANDING); }

    static void clear() { R.clear(LANDING); cached = null; }

    /** 这一格现在：还能站、没人站为 OK；方块还在但有人站为 OCCUPIED；站不了了为 GONE */
    enum Check { OK, OCCUPIED, GONE }
    record Checked(Check status, Site site) {}

    static Checked check(ServerPlayer p, Site site) {
        if (site == null || site.tier() == 3) return new Checked(Check.OK, site);
        ServerLevel w = p.level();
        // 看不见那一格（在台子底下、隔着别的台子）：照上一次看到 / 记得的算
        if (!visible(p, site.floor())) return new Checked(Check.OK, site);
        var observed = StandingSite.observe(w, site.floor(), p, false);
        if (observed == null || Math.abs(observed.feet().y - site.at().y()) > .01) return new Checked(Check.GONE, site);
        Site refreshed = new Site(site.at(), site.floor(), site.tier(), site.why(), observed.support());
        return new Checked(StandingSite.stand(w, site.floor(), p, true) == null ? Check.OCCUPIED : Check.OK, refreshed);
    }

    /** 起飞点（最近站过的落脚点）的脚高；没有为 NaN。不读世界 */
    static double takeoffY(ServerPlayer p, long now) {
        BotUnit u = BotUnit.directory.player(p);
        if (u == null || u.shadow == null) return Double.NaN;
        for (Footholds.Spot s : u.shadow.probe.footholds.recent(WorldScope.id(p), now, io.github.noncontextual.playerecho.brain.core.Footholds.AGE))
            if (s.stood()) return s.y();
        return Double.NaN;
    }

    /**
     * 定落点：hint = 落脚提示（高度已知时）；fallback = 落起飞点 / 地面优先；failed = 这次兜底放弃过的格。
     * 代价：台面 BFS ≤ (2·RADIUS+1)² 格、每格 1 次 stand（方块）+ 头顶 3 格；1 次实体查询；落脚点 ≤ FOOTHOLDS 次 stand；正下方一列 ≤ 64 格
     */
    static Site commit(ServerPlayer p, Vec3 hint, boolean fallback, Set<BlockPos> failed, long now) {
        commits++;
        ServerLevel w = p.level();
        UUID self = p.getUUID();
        Set<BlockPos> claimed = new HashSet<>();
        for (long c : R.heldByOthers(LANDING, WorldScope.id(w), self, now))
            claimed.add(new BlockPos(io.github.noncontextual.playerecho.brain.control.route.Reservations.unpackX(c), io.github.noncontextual.playerecho.brain.control.route.Reservations.unpackY(c),
                    io.github.noncontextual.playerecho.brain.control.route.Reservations.unpackZ(c)));
        Site best = null;
        List<Cand> all = new ArrayList<>();
        if (hint != null) all.addAll(platform(p, w, hint, claimed, failed, now));
        all.addAll(footholds(p, w, claimed, failed, now));
        all.addAll(below(p, w, claimed, failed));
        if (all.isEmpty()) {
            int[] portal = BowlProbe.portal(w);
            if (portal != null) all.add(new Cand(new Site(new Vec3(portal[0] + 3.5, portal[2] + 1, portal[1] + 0.5), new BlockPos(portal[0] + 3, portal[2], portal[1]), 3, "portal"), 0));
        }
        // 从好到差：台面格要看得见（最多 SIGHT_TRIES 条线），其余档在各自的列表里已经按看没看见处理过
        all.sort(java.util.Comparator.comparingDouble(c -> score(c, fallback)));
        int looks = 0;
        for (Cand c : all) {
            if (c.site().tier() == 0) {
                if (looks >= SIGHT_TRIES) continue;
                looks++;
                if (!visible(p, c.site().floor())) continue;
            }
            best = c.site();
            break;
        }
        if (best == null) R.release(self, LANDING);
        else R.claim(io.github.noncontextual.playerecho.brain.control.route.Reservations.Resource.of(LANDING, WorldScope.id(w), best.floor().getX(), best.floor().getY(), best.floor().getZ()),
                self, io.github.noncontextual.playerecho.brain.control.route.Reservations.NO_CELL, now, CLAIM_STALE);
        return best;
    }

    /** 档内分数各自 < 100；fallback 时起飞点 / 地面排到台面前面 */
    private static double score(Cand c, boolean fallback) {
        int tier = c.site().tier();
        return (fallback && tier == 0 ? 250 : tier * 100) + Math.min(99, c.score());
    }

    private record Cell(BlockPos floor, net.minecraft.world.phys.Vec3 feet, int exposed, DiveCut.Support support) {}
    private record Platform(ServerLevel world, BlockPos from, long tick, List<Cell> cells) {}
    private static Platform cached;
    /** 同一提示格的台面搜索结果多名兵共用这么久（tick）：方块在变（台子在长），不能留太久 */
    private static final int PLATFORM_TTL = 20;

    private static List<Cand> platform(ServerPlayer p, ServerLevel w, Vec3 hint, Set<BlockPos> claimed, Set<BlockPos> failed, long now) {
        BlockPos from = start(p, w, hint);
        List<Cand> out = new ArrayList<>();
        if (from == null) return out;
        List<Cell> cells = cells(p, w, from, now);
        // 谁站在哪：一次查询，按站立箱落到格上
        Set<BlockPos> occupied = new HashSet<>();
        AABB around = new AABB(from.getX() - RADIUS - 2, from.getY() - 1, from.getZ() - RADIUS - 2, from.getX() + RADIUS + 3, from.getY() + 4, from.getZ() + RADIUS + 3);
        for (LivingEntity e : w.getEntitiesOfClass(LivingEntity.class, around, e -> e != p && e.isAlive() && !e.isSpectator())) {
            AABB b = e.getBoundingBox();
            for (int x = Mth.floor(b.minX); x <= Mth.floor(b.maxX - 1e-7); x++)
                for (int z = Mth.floor(b.minZ); z <= Mth.floor(b.maxZ - 1e-7); z++)
                    occupied.add(new BlockPos(x, from.getY(), z));
        }
        for (Cell c : cells) {
            BlockPos f = c.floor();
            if (occupied.contains(f) || claimed.contains(f) || failed.contains(f) || RESERVED.reserved(w, f, p.getUUID())) continue;
            double d = Math.hypot(f.getX() + 0.5 - hint.x(), f.getZ() + 0.5 - hint.z());
            if (d < 1) continue;
            int crowd = 0;
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) if ((dx != 0 || dz != 0) && occupied.contains(f.offset(dx, 0, dz))) crowd++;
            double score = Math.abs(d - 3.5) * 0.5 + (d < 2 || d > 6 ? 3 : 0) + c.exposed() * 1.5 + crowd * 0.6;
            out.add(new Cand(new Site(new Vec3(c.feet().x, c.feet().y, c.feet().z), f, 0, "platform", c.support()), score));
        }
        return out;
    }

    /** 台面搜索的起点：提示脚下那格；那格是洞（提示在还没铺的格上）就在同一层 3 格内找最近能站的 */
    private static BlockPos start(ServerPlayer p, ServerLevel w, Vec3 hint) {
        BlockPos f = BlockPos.containing(hint.x(), hint.y() - 0.01, hint.z());
        for (BlockPos c : new BlockPos[]{f, f.below()}) if (StandingSite.stand(w, c, p, false) != null) return c.immutable();
        for (int r = 1; r <= 3; r++)
            for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                BlockPos c = f.offset(dx, 0, dz);
                if (StandingSite.stand(w, c, p, false) != null) return c.immutable();
            }
        return null;
    }

    private static List<Cell> cells(ServerPlayer p, ServerLevel w, BlockPos from, long now) {
        Platform c = cached;
        if (c != null && c.world() == w && c.from().equals(from) && now - c.tick() >= 0 && now - c.tick() < PLATFORM_TTL) return c.cells();
        Map<BlockPos, StandingSite.Observation> seen = new HashMap<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        var first = StandingSite.observe(w, from, p, false);
        List<BlockPos> order = new ArrayList<>();
        if (first != null) { seen.put(from, first); queue.add(from); }
        Set<BlockPos> rejected = new HashSet<>();
        while (!queue.isEmpty()) {
            BlockPos q = queue.poll();
            order.add(q);
            for (Direction d : Direction.Plane.HORIZONTAL) {
                BlockPos n = q.relative(d);
                if (Math.max(Math.abs(n.getX() - from.getX()), Math.abs(n.getZ() - from.getZ())) > RADIUS || seen.containsKey(n) || rejected.contains(n)) continue;
                var observed = StandingSite.observe(w, n, p, false);
                if (observed == null || Math.abs(observed.feet().y - first.feet().y) > 0.01) { rejected.add(n); continue; }
                seen.put(n, observed);
                queue.add(n);
            }
        }
        List<Cell> out = new ArrayList<>();
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (BlockPos q : order) {
            boolean open = true;
            for (int y = 3; y <= HEADROOM && open; y++) open = w.getBlockState(m.set(q.getX(), q.getY() + y, q.getZ())).getCollisionShape(w, m).isEmpty();
            if (!open) continue;
            int exposed = 0;
            for (Direction d : Direction.Plane.HORIZONTAL) if (!seen.containsKey(q.relative(d))) exposed++;
            out.add(new Cell(q, seen.get(q).feet(), exposed, seen.get(q).support()));
        }
        cached = new Platform(w, from, now, out);
        return out;
    }

    /** 自己的落脚点：站过的在前、新的在前（第一个就是起飞点） */
    private static List<Cand> footholds(ServerPlayer p, ServerLevel w, Set<BlockPos> claimed, Set<BlockPos> failed, long now) {
        List<Cand> out = new ArrayList<>();
        BotUnit u = BotUnit.directory.player(p);
        if (u == null || u.shadow == null) return out;
        List<Footholds.Spot> spots = new ArrayList<>(u.shadow.probe.footholds.recent(WorldScope.id(w), now, io.github.noncontextual.playerecho.brain.core.Footholds.AGE));
        spots.sort((a, b) -> a.stood() != b.stood() ? (a.stood() ? -1 : 1) : Long.compare(b.tick(), a.tick()));
        int i = 0;
        for (Footholds.Spot s : spots) {
            if (i >= FOOTHOLDS) break;
            BlockPos f = new BlockPos(s.x(), s.y() - 1, s.z());
            if (claimed.contains(f) || failed.contains(f) || RESERVED.reserved(w, f, p.getUUID())) continue;
            i++;
            // 看得见才读它现在能不能站、有没有人；看不见按记得的（站过 / 见过的那个脚高）
            boolean visible = i <= SIGHT_TRIES && visible(p, f);
            var observed = visible ? StandingSite.observe(w, f, p, true) : null;
            net.minecraft.world.phys.Vec3 feet = visible ? observed == null ? null : observed.feet() : new net.minecraft.world.phys.Vec3(s.x() + 0.5, s.y(), s.z() + 0.5);
            if (feet == null) continue;
            out.add(new Cand(new Site(new Vec3(feet.x, feet.y, feet.z), f, 1, s.stood() ? (out.isEmpty() ? "take-off" : "road") : "seen",
                    visible ? observed.support() : s.support().in(WorldScope.id(w))), i * 2.0));
        }
        return out;
    }

    /** 大脑判过的安全落点、正下方那一列的第一块（虚空里没有） */
    private static List<Cand> below(ServerPlayer p, ServerLevel w, Set<BlockPos> claimed, Set<BlockPos> failed) {
        List<Cand> out = new ArrayList<>();
        var pack = MacePack.LIVE.get(p.getUUID());
        if (pack != null && pack.snap != null && pack.snap.descend.safeAt != null) {
            var h = pack.snap.descend.safeAt;
            BlockPos f = BlockPos.containing(h.x(), h.y() - 0.01, h.z());
            var observed = claimed.contains(f) || failed.contains(f) ? null : StandingSite.observe(w, f, p, true);
            if (observed != null) {
                net.minecraft.world.phys.Vec3 feet = observed.feet();
                out.add(new Cand(new Site(new Vec3(feet.x, feet.y, feet.z), f, 2, "safe ground", observed.support()), 0));
            }
        }
        double bottom = VoidZones.bottom(w, p.getX(), p.getZ());
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        int x = p.getBlockX(), z = p.getBlockZ(), y0 = Mth.floor(p.getY() - 1e-3);
        for (int y = y0; y >= y0 - ElytraNet.LOOK_DOWN && y >= bottom; y--) {
            m.set(x, y, z);
            if (!w.getFluidState(m).isEmpty()) break;
            if (w.getBlockState(m).getCollisionShape(w, m).isEmpty()) continue;
            BlockPos f = m.immutable();
            var observed = claimed.contains(f) || failed.contains(f) ? null : StandingSite.observe(w, f, p, true);
            if (observed != null) {
                net.minecraft.world.phys.Vec3 feet = observed.feet();
                out.add(new Cand(new Site(new Vec3(feet.x, feet.y, feet.z), f, 2, "ground below", observed.support()), 5));
            }
            break;
        }
        return out;
    }

    /** 从眼睛到这一格顶面中心（高出 0.1）的线没被方块碰撞形状挡住 */
    static boolean visible(ServerPlayer p, BlockPos floor) {
        ServerLevel w = p.level();
        net.minecraft.world.phys.Vec3 eye = p.getEyePosition();
        if (!w.hasChunkAt(floor)) return false;
        double top = w.getBlockState(floor).getCollisionShape(w, floor).isEmpty() ? floor.getY() : floor.getY() + w.getBlockState(floor).getCollisionShape(w, floor).max(Direction.Axis.Y);
        net.minecraft.world.phys.Vec3 to = new net.minecraft.world.phys.Vec3(floor.getX() + 0.5, top + 0.1, floor.getZ() + 0.5);
        return w.clip(new net.minecraft.world.level.ClipContext(eye, to, net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.NONE, p)).getType() == net.minecraft.world.phys.HitResult.Type.MISS;
    }

    /** 驾驶要的两样：头顶一列 SKY_UP 格；平着往 8 个方向每 2 格看一次、到哪儿头顶（连同再往外 1.5 格）是空的 */
    static final int SKY_UP = 8, EXIT_RANGE = 24;
    /**
     * 冻住以后「前面下面是不是虚空」：脚下起沿航向每 AHEAD_STEP 格一列、到 AHEAD 格，每列从脚高往下到虚空底 / LOOK_DOWN 格（同 danger 的口径）。
     * 一块方块或液体都没有才算虚空；没加载的列算有（不回头，照原来）。只按中线看，1 格宽的柱子可能漏看——漏看只会多回一次头，回的是记得的落点
     */
    static final int AHEAD = 48, AHEAD_STEP = 3;

    static NetPilot.Sky sky(ServerPlayer p) {
        ServerLevel w = p.level();
        double boxH = p.getBoundingBox().getYsize();
        return new NetPilot.Sky() {
            @Override public double cover(Vec3 body) {
                BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
                int bx = Mth.floor(body.x()), bz = Mth.floor(body.z()), y0 = Mth.floor(body.y() + boxH + 0.01);
                for (int y = y0; y <= y0 + SKY_UP; y++)
                    if (!w.getBlockState(m.set(bx, y, bz)).getCollisionShape(w, m).isEmpty()) return y;
                return Double.POSITIVE_INFINITY;
            }
            @Override public double exit(Vec3 body, double prefer) {
                double bestD = Double.POSITIVE_INFINITY, bestYaw = Double.NaN;
                for (double o : new double[]{0, 45, -45, 90, -90, 135, -135, 180}) {
                    double yaw = prefer + o;
                    Vec3 dir = io.github.noncontextual.playerecho.brain.core.Ballistics.direction(yaw, 0);
                    for (double s = 2; s <= EXIT_RANGE && s < bestD; s += 2) {
                        double x = body.x() + dir.x() * s, z = body.z() + dir.z() * s;
                        if (solid(w, x, body.y(), z) || solid(w, x, body.y() + boxH, z)) break;
                        if (!covered(w, x, body.y() + boxH, z, 6) && !covered(w, x + dir.x() * 1.5, body.y() + boxH, z + dir.z() * 1.5, 6)) {
                            bestD = s; bestYaw = yaw;
                            break;
                        }
                    }
                }
                return bestYaw;
            }
            @Override public boolean voidAhead(Vec3 body, double yaw) {
                Vec3 dir = io.github.noncontextual.playerecho.brain.core.Ballistics.direction(yaw, 0);
                BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
                int y0 = Mth.floor(body.y());
                for (int s = 0; s <= AHEAD; s += AHEAD_STEP) {
                    double x = body.x() + dir.x() * s, z = body.z() + dir.z() * s;
                    int bx = Mth.floor(x), bz = Mth.floor(z);
                    if (!w.hasChunkAt(m.set(bx, y0, bz))) return false;
                    double bottom = VoidZones.bottom(w, x, z);
                    for (int y = y0; y >= y0 - ElytraNet.LOOK_DOWN && y >= bottom; y--) {
                        var st = w.getBlockState(m.set(bx, y, bz));
                        if (!st.getFluidState().isEmpty() || !st.getCollisionShape(w, m).isEmpty()) return false;
                    }
                }
                return true;
            }
            @Override public int fireworks() { return ElytraNet.rockets(p); }
        };
    }

    private static boolean solid(ServerLevel w, double x, double y, double z) {
        BlockPos c = BlockPos.containing(x, y, z);
        return !w.hasChunkAt(c) || !w.getBlockState(c).getCollisionShape(w, c).isEmpty();
    }

    private static boolean covered(ServerLevel w, double x, double top, double z, int up) {
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        int bx = Mth.floor(x), bz = Mth.floor(z), y0 = Mth.floor(top + 0.01);
        for (int y = y0; y <= y0 + up; y++)
            if (!w.getBlockState(m.set(bx, y, bz)).getCollisionShape(w, m).isEmpty()) return true;
        return false;
    }
}
