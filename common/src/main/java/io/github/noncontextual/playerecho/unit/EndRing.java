package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;

import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.PortalRing;
import io.github.noncontextual.playerecho.brain.core.CommandLayer;
import io.github.noncontextual.playerecho.brain.core.OrderView;
import io.github.noncontextual.playerecho.brain.mech.BowlProbe;
import java.util.List;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * 门边作战平台（design/end_campaign.md §2.6，NullArmy 级的共享状态，同 BridgeQueue）：返回门找得到（BowlProbe.portal，要有活着的龙）时，
 * 到了门边的兵按到达先后各领一段弧（PortalRing.Table），把碗沿外一圈（离中心 4–7 格）在碗沿那一层补成站立面；补一格 = 寻路器"精确目标"
 * 走上这一格（下面空着就搭，AC-BRIDGE-4 那套），按从内往外、离自己近的顺序。门边的走位（跟随站位、追龙）收进站立面内侧（stance）。
 * 只记世界里的事实与分段表，谁什么时候搭由 BotUnit 判
 */
public final class EndRing {
    /** 门边：离中心水平 ZONE 格内、脚离碗沿站立高度 ≤ ZONE_Y；INSIDE 内（环外沿再外 1 格）不再为走位改地形；跟随的目的地离中心 DEST_ZONE 内才收 */
    static final double ZONE = 12, ZONE_Y = 4, INSIDE = PortalRing.OUTER + 1, DEST_ZONE = 16;
    /** 门边外追龙改去门边的范围：离中心水平这么远内（格，§2.7） */
    static final double FAR = 160;
    /** 冲撞往内收：龙离中心水平这么远内才算（格） */
    static final double PULL_NEAR = 32;
    /** 同一格搭了这么久还没搭上（tick）就对这名兵封这么久 */
    static final int STALL = 160, BAN = 600;
    /** GameTest 对照用：关掉时不搭环、不收站位 */
    static volatile boolean ENABLED = true;

    public record Site(int ox, int oz, int sy) {
        /** 碗沿那一层方块的 y（环搭在这一层） */
        int layer() {
            return sy;
        }

        /** 站在碗沿 / 环上时脚的高度 */
        public int stand() {
            return sy + 1;
        }
    }

    record Stance(Vec3 dest, boolean inside) {}

    private static final class State {
        Site site;
        long at = Long.MIN_VALUE;
        final boolean[] solid = new boolean[PortalRing.CELLS.size()];
        final PortalRing.Table table = new PortalRing.Table();
    }

    private static final WeakHashMap<ServerLevel, State> STATES = new WeakHashMap<>();
    // 不随 State / site 重建：同一世界切换 site 也不能刷新这一 tick 的16格额度。
    private static final WeakHashMap<ServerLevel, PortalRing.RimCache<Site>> ENTRIES = new WeakHashMap<>();
    // cache 是每 world 唯一的身份；不从弱实体缓存反向强引用 world / 其玩家列表。
    private record EntryKey(PortalRing.RimCache<Site> world, Site site, int squad, int seq, OrderView.Anchor anchor, UUID master,
                            CommandLayer.Mode mode, boolean hold, UUID hunt, OrderView.Gate gate) {}
    private static final WeakHashMap<ServerPlayer, PortalRing.RimEntry<EntryKey>> STEPS = new WeakHashMap<>();

    private EndRing() {}

    public static void clear() {
        STATES.clear();
        ENTRIES.clear();
        STEPS.clear();
    }

    /** 这一世界的门边状态（每 tick 刷一次环格能不能站）；没有返回门为 null */
    private static State state(ServerLevel w) {
        long now = w.getServer().getTickCount();
        State s = STATES.get(w);
        if (s != null && s.at == now) return s.site == null ? null : s;
        int[] b = BowlProbe.portal(w);
        if (b == null) {
            if (s != null) {
                s.site = null;
                s.at = now;
            }
            return null;
        }
        Site site = new Site(b[0], b[1], b[2]);
        if (s == null || s.site != null && !s.site.equals(site)) STATES.put(w, s = new State());
        s.site = site;
        s.at = now;
        List<int[]> cells = PortalRing.CELLS;
        for (int i = 0; i < cells.size(); i++) s.solid[i] = standable(w, site.ox + cells.get(i)[0], site.stand(), site.oz + cells.get(i)[1]);
        return s;
    }

    /** 脚格 (x, y, z) 站得住：脚下有碰撞，脚、头两格没有 */
    static boolean standable(ServerLevel w, int x, int y, int z) {
        return io.github.noncontextual.playerecho.brain.mech.StandShape.anySupport(w, new BlockPos(x, y, z));
    }

    private static PortalRing.Solid solid(ServerLevel w, Site site) {
        return (dx, dz) -> standable(w, site.ox + dx, site.stand(), site.oz + dz);
    }

    /** 测量用：{最宽一段的宽度（层）, 宽 ≥ MIN_WIDTH 的段数, 能站的环格数, 环格总数}；没有返回门为 null */
    public static int[] report(ServerLevel w) {
        State s = state(w);
        if (s == null) return null;
        PortalRing.Solid sol = solid(w, s.site);
        int max = 0, wide = 0, n = 0;
        for (int k = 0; k < PortalRing.SEGMENTS; k++) {
            int wd = PortalRing.segmentWidth(k, sol);
            max = Math.max(max, wd);
            if (wd >= PortalRing.MIN_WIDTH) wide++;
        }
        for (boolean b : s.solid) if (b) n++;
        return new int[]{max, wide, n, s.solid.length};
    }

    /**
     * 门边平台这件活对这名兵是否存在：开关与改地形开着、身上有方块、站在返回门 DEST_ZONE 内（还没走进 INSIDE 也算——要先走过去）。
     * 龙高飞够不着时由它决定"去补环格"而不是原地等（DragonWait；11-04 移植的等龙修复让 AC-END-16 一格不搭，11-05）
     */
    static boolean workNear(ServerPlayer p) {
        if (!ENABLED || !io.github.noncontextual.playerecho.brain.mt.WorldScope.is(p, net.minecraft.world.level.Level.END) || !McBlockGrid.placeAllowed.test(p) || io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(p) <= 0) return false;
        State s = state(p.level());
        if (s == null) return false;
        return Math.hypot(p.getX() - (s.site.ox + 0.5), p.getZ() - (s.site.oz + 0.5)) <= DEST_ZONE;
    }

    /** 返回门（测量用）；没有为 null */
    static Site site(ServerLevel w) {
        State s = state(w);
        return s == null ? null : s.site;
    }

    /** 坑底先走上已有碗沿；不是建造 job，不授予挖放权限。每世界每 tick 最多16次 standable（48次显式 getBlockState）。 */
    static Stance entry(ServerPlayer p, BotUnit u) {
        if (!ENABLED || u.command.held() || u.holdSpot.standing() || u.holdSpot.holdingCell() || u.combatScope.combatDefendOnly()) {
            STEPS.remove(p);
            return null;
        }
        ServerLevel w = p.level();
        State s = state(w);
        if (s == null) {
            STEPS.remove(p);
            return null;
        }
        Site site = s.site;
        double cx = site.ox + 0.5, cz = site.oz + 0.5;
        var self = new io.github.noncontextual.playerecho.brain.core.Vec3(p.getX() - cx, p.getY(), p.getZ() - cz);
        long now = w.getServer().getTickCount();
        var cache = ENTRIES.computeIfAbsent(w, k -> new PortalRing.RimCache<>());
        var key = new EntryKey(cache, site, u.heardSquad, u.heardSeq, u.view.anchor(), u.calloutAnswer.masterId(),
                u.command.mode(), u.command.held(), u.command.hunt(), u.view.gate());
        PortalRing.Solid terrain = solid(w, site);
        var dest = STEPS.computeIfAbsent(p, k -> new PortalRing.RimEntry<>()).step(now, key,
                p.isAlive() && !p.isFallFlying() && !p.isPassenger(), p.onGround(), self, site.sy,
                (dx, dz) -> cache.supported(now, site, site.sy, dx, dz, terrain));
        return dest == null ? null : new Stance(new Vec3(cx + dest.x(), dest.y(), cz + dest.z()), true);
    }

    /**
     * 这名兵这一 tick 要搭的环格（脚格，世界坐标；寻路器精确目标走上去）：开关与「改地形」开着、身上有方块、在碗沿那一层的地上、离中心 ≤ INSIDE；
     * 按到达先后领段，段里挑还没搭上、四邻有能站的格（搭路的支点）、没被别人站着、没对它封着的格，从内往外、同层离自己近的先。没有活为 null
     */
    static BlockPos job(ServerPlayer p, long now, io.github.noncontextual.playerecho.brain.core.AtomFailMemory fails) {
        if (!ENABLED || !McBlockGrid.placeAllowed.test(p)) return null;
        ServerLevel w = p.level();
        State s = state(w);
        if (s == null) return null;
        Site site = s.site;
        double dx = p.getX() - (site.ox + 0.5), dz = p.getZ() - (site.oz + 0.5);
        if (!p.onGround() || Math.abs(p.getY() - site.stand()) > 0.6 || PortalRing.r(dx, dz) > INSIDE || io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(p) <= 0) return null;
        UUID id = p.getUUID();
        s.table.arrive(id, PortalRing.angle(dx, dz));
        BlockPos[] pick = new BlockPos[1];
        int seg = s.table.claim(id, now, k -> (pick[0] = pick(s, w, p, k, fails, now)) != null);
        return seg < 0 ? null : pick[0];
    }

    /** 搭了 STALL tick 还没搭上：记进兵的 BUILD 记录（BotUnit.banBuildCell，backoff_audit_1207 §6.9 a38）；前提 = 四邻能站的格数，BAN 作半衰期 */
    static long support(ServerLevel w, BlockPos at) {
        int n = 0;
        for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) if (standable(w, at.getX() + d[0], at.getY(), at.getZ() + d[1])) n++;
        return n;
    }

    /** 搭环 / 补台面这一格搭不上（§6.9 a37 / a38）：一件失败一条 BUILD 记录，前提 = 这一格的支点数，半衰期按是哪一种活；补台面的预约放掉 */
    static void buildFailed(ServerPlayer p, io.github.noncontextual.playerecho.brain.core.AtomFailMemory fails, BlockPos cell, boolean deck, int now) {
        long premise = deck ? io.github.noncontextual.playerecho.move.LeaderDeck.support(p.level(), new BlockPos.MutableBlockPos(), cell.getX(), cell.getY(), cell.getZ())
                : support(p.level(), cell);
        fails.record(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.BUILD, cell.asLong(), premise, now, deck ? io.github.noncontextual.playerecho.move.LeaderDeck.BAN : BAN);
        io.github.noncontextual.playerecho.move.LeaderDeck.release(p, cell, now);
    }

    private static BlockPos pick(State s, ServerLevel w, ServerPlayer p, int seg, io.github.noncontextual.playerecho.brain.core.AtomFailMemory fails, long now) {
        Site site = s.site;
        List<int[]> cells = PortalRing.CELLS;
        BlockPos best = null;
        double bestR = Double.POSITIVE_INFINITY, bestD = Double.POSITIVE_INFINITY;
        for (int i = 0; i < cells.size(); i++) {
            int[] c = cells.get(i);
            if (s.solid[i] || PortalRing.segment(c[0], c[1]) != seg) continue;
            double r = PortalRing.r(c[0], c[1]);
            // 按层（四舍五入到格）从内往外：外层的格要等内层搭完
            if (best != null && Math.round(r) > Math.round(bestR)) break;
            int x = site.ox + c[0], z = site.oz + c[1], y = site.stand();
            BlockPos at = new BlockPos(x, y, z);
            if (fails.strikes(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.BUILD, at.asLong()) > 0
                    && !fails.worth(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.BUILD, at.asLong(), support(w, at), (int) now, io.github.noncontextual.playerecho.brain.core.AtomFailMemory.RETRY_COST) || !open(w, at) || occupied(w, p, at)) continue;
            boolean anchor = false;
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) anchor |= standable(w, x + d[0], y, z + d[1]);
            if (!anchor) continue;
            double dd = Math.hypot(x + 0.5 - p.getX(), z + 0.5 - p.getZ());
            if (best == null || dd < bestD) {
                best = at;
                bestR = r;
                bestD = dd;
            }
        }
        return best;
    }

    /** 脚、头两格没有碰撞（搭上下面那块就能站） */
    private static boolean open(ServerLevel w, BlockPos at) {
        return w.getBlockState(at).getCollisionShape(w, at).isEmpty() && w.getBlockState(at.above()).getCollisionShape(w, at.above()).isEmpty();
    }

    private static boolean occupied(ServerLevel w, ServerPlayer p, BlockPos at) {
        AABB box = new AABB(at.getX(), at.getY() - 1, at.getZ(), at.getX() + 1, at.getY() + 2, at.getZ() + 1);
        for (ServerPlayer q : w.players()) if (q != p && q.isAlive() && !q.isSpectator() && q.getBoundingBox().intersects(box)) return true;
        return false;
    }

    /**
     * 打龙站位（§2.6 第 2 条）：兵在门边，且这一次是追龙、或跟随的目的地也在门边时，目的地按它的方位收进站立面内侧：外沿 = 那一段弧
     * 搭满的宽度（只有 1 宽的桥不算，站位不上窄桥），离外沿 ≥ 1 格（PortalRing.stanceRadius）；龙在扫射 / 冲撞、离中心 PULL_NEAR 内、正朝这名兵来，且目的地方位在龙的方位 ±60° 内时再收到 4.5 格。
     * inside = 兵已在站立面那一层、离中心 ≤ INSIDE（这时走位不改地形）。门边外（离中心 ≤ FAR）追龙时目的地改成自己这一侧的门边站位（§2.7）。不适用为 null
     */
    static Stance stance(ServerPlayer p, Vec3 dest, boolean dragonTarget, BotUnit u) {
        if (!ENABLED) return null;
        ServerLevel w = p.level();
        State s = state(w);
        if (s == null) return null;
        Site site = s.site;
        double cx = site.ox + 0.5, cz = site.oz + 0.5;
        double ur = PortalRing.r(p.getX() - cx, p.getZ() - cz);
        if (ur > ZONE || Math.abs(p.getY() - site.stand()) > ZONE_Y) {
            // 门边外追龙（§2.7）：不朝空中的龙垫高 / 搭路，往返回门的站立面去（龙栖息在那里），从自己这一侧进门
            if (!dragonTarget || ur > FAR) return null;
            double deg = PortalRing.angle(p.getX() - cx, p.getZ() - cz);
            int seg = PortalRing.segment(Math.cos(Math.toRadians(deg)), Math.sin(Math.toRadians(deg)));
            double r = PortalRing.stanceRadius(PortalRing.INNER + PortalRing.segmentWidth(seg, solid(w, site)), false);
            return new Stance(new Vec3(cx + Math.cos(Math.toRadians(deg)) * r, site.stand(), cz + Math.sin(Math.toRadians(deg)) * r), false);
        }
        double dx = dest.x - cx, dz = dest.z - cz;
        if (!dragonTarget && PortalRing.r(dx, dz) > DEST_ZONE) return null;
        Stance entry = entry(p, u);
        if (entry != null) return entry;
        double deg = PortalRing.r(dx, dz) < 1e-6 ? PortalRing.angle(p.getX() - cx, p.getZ() - cz) : PortalRing.angle(dx, dz);
        int seg = PortalRing.segment(Math.cos(Math.toRadians(deg)), Math.sin(Math.toRadians(deg)));
        double maxR = PortalRing.stanceRadius(PortalRing.INNER + PortalRing.segmentWidth(seg, solid(w, site)), pull(w, p, cx, cz, deg));
        double[] c = PortalRing.clamp(dx, dz, maxR);
        double rr = PortalRing.r(c[0], c[1]);
        boolean inside = ur <= INSIDE && Math.abs(p.getY() - site.stand()) <= 1.5;
        return new Stance(new Vec3(cx + c[0], rr < PortalRing.RIM_IN ? site.sy : site.stand(), cz + c[1]), inside);
    }

    private static boolean pull(ServerLevel w, ServerPlayer p, double cx, double cz, double deg) {
        EnderDragon d = BowlProbe.dragon(w);
        if (d == null || !BowlProbe.PHASES.contains(d.getPhaseManager().getCurrentPhase().getPhase())) return false;
        if (PortalRing.r(d.getX() - cx, d.getZ() - cz) > PULL_NEAR) return false;
        double vx = d.getDeltaMovement().x, vz = d.getDeltaMovement().z;
        if (vx * vx + vz * vz < 1e-6) {
            vx = d.getX() - d.xo;
            vz = d.getZ() - d.zo;
        }
        if (vx * (p.getX() - d.getX()) + vz * (p.getZ() - d.getZ()) <= 0) return false;
        return Angles.absDiffWithOffset(deg, PortalRing.angle(d.getX() - cx, d.getZ() - cz)) <= PortalRing.PULL_HALF;
    }
}
