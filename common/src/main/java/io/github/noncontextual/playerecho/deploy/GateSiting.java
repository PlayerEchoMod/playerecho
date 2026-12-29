package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.weapons.TntBombard;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/** 门开在哪：找位置、朝向、层高、安全 */
final class GateSiting {
    private final StrikeJob job;

    GateSiting(StrikeJob job) {
        this.job = job;
    }

    void nextGate() {
        StrikeLayouts.Site s = job.pending.poll();
        if (job.density == StrikeSettings.Density.PACKED) {
            packedGate();
            job.delay = job.interval == 0 ? 0 : job.interval + (job.jitter > 0 ? job.rng.nextInt(job.jitter + 1) : 0);
            return;
        }
        job.hovering = job.airShare > 0 && job.rng.nextDouble() < job.airShare;
        int dx = GateDensity.scale(s.dx(), job.density), dz = GateDensity.scale(s.dz(), job.density);
        // 作者 10-27：各层的位置也随机——上层不再严格照底层的位置叠，错开 ±3 格；random 形状底层也错开（其他形状的底层照布局保形）
        if (job.layer > 0 || job.randomShape) {
            dx += job.rng.nextInt(2 * StrikeJob.JITTER + 1) - StrikeJob.JITTER;
            dz += job.rng.nextInt(2 * StrikeJob.JITTER + 1) - StrikeJob.JITTER;
        }
        siteSearch(new BlockPos(job.x + dx, job.curY, job.z + dz), s.face());
        job.delay = job.interval == 0 ? 0 : job.interval + (job.jitter > 0 ? job.rng.nextInt(job.jitter + 1) : 0);
    }

    void siteSearch(BlockPos p0, int face) {
        int before = job.opened;
        // 非标准密度：缩放后的原位可能挨着已开的门，原位也按「±3 格内跳过」查（标准档不查，同改前）
        boolean scaled = job.density != StrikeSettings.Density.NORMAL;
        if (!scaled || !nearGate(p0)) for (int f : faceOrder(p0, face)) {
            site(p0, f);
            if (job.opened > before) return;   // 一个门位只开一座门
        }
        for (int[] n : StrikeLayouts.near()) {
            if (n[3] == 1 && groundLayer()) continue;
            BlockPos c = p0.offset(n[0], n[1], n[2]);
            if (nearGate(c)) continue;
            int b = job.opened;
            // 方形按此备用位置重算朝中心方向；其他形状沿用原先尝试顺序。
            for (int f : faceOrder(c, face)) {
                site(c, f);
                if (job.opened > b) return;
            }
        }
        if (!scaled) return;
        // 稀疏 / 密集：邻近候选也放不下时，从原位由内向外再找（同样跳过已开门 ±3 格内），排满为止
        for (int[] o : GateDensity.outward(GateDensity.FALLBACK_RADIUS)) {
            BlockPos c = p0.offset(o[0], 0, o[1]);
            if (nearGate(c)) continue;
            int b = job.opened;
            for (int f : faceOrder(c, face)) {
                site(c, f);
                if (job.opened > b) return;
            }
        }
    }

    /** 贴紧档（design/tnt_minecart.md §1）：不看形状，从中心（奇数层错开 2 格）由内向外取第一个放得下的位置，跳过已开门 ±3 格内 */
    void packedGate() {
        if (job.packedLayer != job.layer) {
            job.packedLayer = job.layer;
            job.packedCursor = 0;
        }
        int[] shift = GateDensity.layerShift(job.layer);
        while (job.packedCursor < job.packed.size()) {
            int[] o = job.packed.get(job.packedCursor++);
            int dx = o[0] + shift[0], dz = o[1] + shift[1];
            BlockPos c = new BlockPos(job.x + dx, job.curY, job.z + dz);
            if (groundLayer() ? nearGate(c) : nearHoverGate(c)) continue;
            // 悬空层把目标那一柱（中心 ±2 格）空出来：矿车都朝目标落，中心站着一座门时它的框和平台接住旁边门的矿车（11-12 GameTest，design §4.1）
            if (!groundLayer() && Math.max(Math.abs(dx), Math.abs(dz)) < GateDensity.HOVER_CLEAR) continue;
            int before = job.opened;
            for (int f : job.fixedFace > 0 ? new int[]{job.fixedFace} : GateDensity.packedFaces(dx, dz)) {
                site(c, f);
                if (job.opened > before) return;
            }
        }
    }

    /** Square gates always emerge inward, including relocated candidates; other layouts retain their direction order. */
    int[] faceOrder(BlockPos stand, int face) {
        if (job.fixedFace > 0) return new int[]{job.fixedFace};
        if ("square".equals(job.shape)) return new int[]{GateFacing.inward(stand.getX() - job.x, stand.getZ() - job.z, face)};
        int[] rest = {1, 2, 3, 4};
        for (int i = rest.length - 1; i > 0; i--) {
            int j = job.rng.nextInt(i + 1);
            int t = rest[i]; rest[i] = rest[j]; rest[j] = t;
        }
        if (!job.randomShape && job.rng.nextBoolean()) {
            int k = 0;
            while (rest[k] != face) k++;
            rest[k] = rest[0];
            rest[0] = face;
        }
        return rest;
    }

    /** 贴紧档悬空层：同一层已开的门 ±(HOVER_SPACING − 1) 格内跳过（按门开在哪一层比，不按高度：各门补抬后高度不齐） */
    boolean nearHoverGate(BlockPos c) {
        int r = GateDensity.HOVER_SPACING - 1;
        for (StrikeJob.Gate g : job.gates) {
            BlockPos s = g.stand();
            if (g.layer() == job.layer && Math.abs(s.getX() - c.getX()) <= r && Math.abs(s.getZ() - c.getZ()) <= r) return true;
        }
        return false;
    }

    boolean nearGate(BlockPos c) {
        for (StrikeJob.Gate g : job.gates) {
            BlockPos s = g.stand();
            if (Math.abs(s.getX() - c.getX()) <= 3 && Math.abs(s.getZ() - c.getZ()) <= 3
                    && (groundLayer() || Math.abs(s.getY() - c.getY()) <= 4)) {
                return true;
            }
        }
        return false;
    }

    /** 当前层是否贴地表：贴地表模式，或混合模式的最底层 */
    boolean groundLayer() {
        return job.placement == StrikeSettings.Placement.SURFACE && !job.hovering || job.placement == StrikeSettings.Placement.MIXED && job.layer == 0;
    }

    int ground(int bx, int bz) {
        return job.world.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz);
    }

    /**
     * 贴地表的层取地面高度、原版门无平台；混合模式的上层在该位置地面上方每 6 格叠一座悬空门（保留邻近候选的 dy）；
     * 悬空模式按目标高度逐层上叠。悬空门都带原版式平台。
     */
    void site(BlockPos p, int face) {
        boolean onGround = groundLayer();
        if (onGround) {
            // 作者 10-27：指针 / 指定实体开门要认 y——指着屋里、洞里（离地表两层以上）时不要抬到屋顶上开，
            // 就按指的高度找落脚点；地表附近仍吸到地面高度（摊平地形用高度图）
            // 中心在半空（准星指墙给的是墙边半空、实体跳起来）时脚下不是地板：在中心 y 附近找最近的可站格，先往下（4n②）
            int g = ground(p.getX(), p.getZ());
            p = new BlockPos(p.getX(), Math.abs(p.getY() - g) <= 2 ? g : standNear(p.getX(), p.getY(), p.getZ()), p.getZ());
        } else if (job.hovering) {
            p = new BlockPos(p.getX(), standNear(p.getX(), p.getY(), p.getZ()) + StrikeJob.AIR_CLEARANCE + job.rng.nextInt(StrikeJob.GAP + 1), p.getZ());
            if (p.getY() <= maxGateY(job.world)) job.createGate(p, face, true);
            return;
        } else if (job.placement == StrikeSettings.Placement.MIXED) {
            p = new BlockPos(p.getX(), ground(p.getX(), p.getZ()) + job.layer * StrikeJob.GAP + (p.getY() - job.curY), p.getZ());
        } else {
            // 悬空：目标站在地上时按目标高度开门会落在地面，往上抬到离正下方地面 AIR_CLEARANCE 格，层间距不变。
            // 地面从这一层的高度往下找（不用高度图：目标在屋檐、洞里时高度图给的是顶上的方块）
            int base = p.getY() - job.layer * StrikeJob.GAP;
            p = new BlockPos(p.getX(), Math.max(base, floorBelow(p.getX(), base, p.getZ()) + StrikeJob.AIR_CLEARANCE) + job.layer * StrikeJob.GAP, p.getZ());
        }
        if (p.getY() > maxGateY(job.world)) return;
        if (onGround) {
            job.createGate(p, face, false);
            return;
        }
        hoverGate(p, face);
    }

    int hoverBase = Integer.MIN_VALUE;
    /** 目标正下方第一块非空气方块的顶面 + hoverMinDrop − 2（第一次用到时量一次，开门时的地形） */
    int hoverBase() {
        if (hoverBase == Integer.MIN_VALUE) hoverBase = floorBelow(job.x, job.y, job.z) + job.hoverMinDrop - 2;
        return hoverBase;
    }

    /** 第一层悬空门所在的层：悬空 = 0，混合 = 1 */
    int firstHoverLayer() {
        return job.placement == StrikeSettings.Placement.MIXED ? 1 : 0;
    }

    /**
     * 悬空的门（design/tnt_minecart.md §4.2）：上层先整体抬第一层抬过的格数；再按轰炸的同一个推算量落差，不到 hoverMinDrop 就差多少抬多少（抬完重量，最多 3 次）；
     * 抬过的位置被挡就再往上试 3 格；再不行按齐高后的高度、最后按改前的高度开（这座门轰炸时算不够高）
     */
    void hoverGate(BlockPos p, int face) {
        BlockPos asToday = p;
        // 一层悬空门先齐到同一高度：第一层悬空门的落脚点 ≥ 目标正下方地面 + hoverMinDrop − 2（出射点在落脚点上方约 2.5 格），
        // 免得门各抬各的、高低错开后上面门的矿车落在下面门的框顶 / 平台上（11-12 GameTest：贴紧一圈门各自抬高时 8 座里只有 1–2 座够高）
        int base = hoverBase() + (job.layer - firstHoverLayer()) * StrikeJob.GAP;
        if (p.getY() < base) p = new BlockPos(p.getX(), base, p.getZ());
        if (job.layer > firstHoverLayer()) p = p.above(job.hoverLift);
        int lift = 0;
        for (int k = 0; k < 3; k++) {
            int need = hoverNeed(p.above(lift), face);
            if (need <= 0) break;
            lift += need;
        }
        int before = job.opened;
        if (lift > 0) {
            for (int extra = 0; extra <= 3 && job.opened == before; extra++) {
                BlockPos q = p.above(lift + extra);
                if (q.getY() > maxGateY(job.world)) break;
                job.createGate(q, face, true);
                if (job.opened > before && job.layer == firstHoverLayer()) job.hoverLift = Math.max(job.hoverLift, lift + extra);
            }
            if (job.opened > before) return;
        }
        if (p.getY() <= maxGateY(job.world)) job.createGate(p, face, true);
        // 齐高 / 补抬后的位置都放不下（低矮的顶、上方有东西）：按改前的高度开，这座门轰炸时算不够高
        if (job.opened == before && !asToday.equals(p)) job.createGate(asToday, face, true);
    }

    /** 落脚点 stand、门向 face 的悬空门：出射点到推算落点的落差差 hoverMinDrop 多少格（向上取整；够或量不出为 0） */
    int hoverNeed(BlockPos stand, int face) {
        Vec3 target = new Vec3(job.x + 0.5, job.y, job.z + 0.5);
        Vec3 nozzle = StrikeJob.launchPoint(job.world, stand, face, airSpawn(stand, face), target);
        if (nozzle == null) return 0;
        double drop = TntBombard.probe(job.world, -1, nozzle, target, job.probeSettings).drop();
        if (Double.isNaN(drop) || drop >= job.hoverMinDrop) return 0;
        return (int) Math.ceil(job.hoverMinDrop - drop);
    }

    /** 悬空门的出兵点：门框底中间往落脚点那边 1 格、平台上方一格（同 createGate） */
    static BlockPos airSpawn(BlockPos stand, int face) {
        return StrikeJob.frameOrigin(stand, face).relative(StrikeJob.toStand(face), 1).above();
    }

    /** 门（站格）最低 y：主世界离世界底 4 格、下界 1 格（原版 -60 / 1） */
    static int minGateY(ServerLevel world) {
        return world.getMinY() + (WorldScope.is(world, Level.NETHER) ? 1 : 4);
    }

    /** 门（站格）最高 y：门框顶（站格 + 4）不超过世界顶 */
    static int maxGateY(ServerLevel world) {
        return world.getMaxY() - 4;
    }

    /** y 往下 FLOOR_DOWN、往上 FLOOR_UP 格内离 y 最近的可站格（同距先下）；都不行原样返回 y（createGate 会判失败） */
    int standNear(int x, int y, int z) {
        for (int d = 0; d <= StrikeJob.FLOOR_DOWN; d++) {
            if (job.safe(new BlockPos(x, y - d, z))) return y - d;
            if (d > 0 && d <= StrikeJob.FLOOR_UP && job.safe(new BlockPos(x, y + d, z))) return y + d;
        }
        return y;
    }

    /** (x, y, z) 及以下第一个非空气方块的上方一格；一直是空气则返回世界底 */
    int floorBelow(int x, int y, int z) {
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos(x, y, z);
        for (; m.getY() >= job.world.getMinY(); m.move(Direction.DOWN)) {
            if (!StrikeJob.clear(job.world.getBlockState(m))) return m.getY() + 1;
        }
        return job.world.getMinY();
    }

    boolean airColumn(BlockPos stand) {
        return StrikeJob.clear(job.world.getBlockState(stand)) && StrikeJob.clear(job.world.getBlockState(stand.above())) && StrikeJob.clear(job.world.getBlockState(stand.above(2)));
    }
}
