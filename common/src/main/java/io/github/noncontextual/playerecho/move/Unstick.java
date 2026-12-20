package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.data.NavParams;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * 卡住脱困（DIG 的 digOut / 脱困部分，AC-STUCK-2；arch_split_0806 §2.4 第 2 步）：原 Navigator.unstick 与它的计时、挖出状态。
 * Navigator 持一份并委托；作废当前路径（follow.clear + direct = false）、写 editTick / mineTick、砍网、读失败记忆都经 Host 回到 Navigator，原位调用
 */
public final class Unstick {
    /** 当前注册表的调参（reload 后跟着换，AG1128 R6） */
    private static NavParams P() {
        return NullTuning.get().nav;
    }
    /** 当前注册表的调参（reload 后跟着换，AG1128 R6） */
    private static NullTuning TUNE() {
        return NullTuning.get();
    }

    /** Navigator 一侧 */
    interface Host {
        /** Navigator.cutWeb（WebCutter） */
        boolean cutWeb(ServerPlayer p, McBlockGrid g, int now);

        boolean clearAbsentWeb(int now);

        /** 作废当前路径：follow.clear(); direct = false */
        void abandonPath();

        /** editTick = mineTick = now */
        void edited(int now);

        /** 本兵的通用失败记忆（BotUnit 构造后注入，用时现取） */
        io.github.noncontextual.playerecho.brain.core.AtomFailMemory atomFails();
    }

    private final Host host;
    /** 卡住计时（AC-STUCK-2 ②）：碰撞箱连续几 tick 与方块重叠、连续几 tick 四面被封死；正在挖的格、挖开后要走进的格 */
    private int wallTicks, boxTicks, stepTicks;
    private BlockPos digOut, digStep;
    /**
     * 卡住兜底（D）朝目标挖的这一步：digStep 是要走进的格（上 1 格时比脚高 1），digPre 是先挖开的自己头顶上方那格（上 1 格的起跳空间，没有为 null）；
     * forced = 这一步是兜底起的（不是四面封死 / 卡进方块），forcedEnded = 这一步刚结束（Navigator 读一次清掉）
     */
    private BlockPos digPre;
    private boolean forced, forcedEnded;
    private int ranAt = Integer.MIN_VALUE;
    /**
     * 挖出等待上限（first_principles_1104 S3-1 B3）：正在挖的格（它的挖掘原子 digOutAtom）。没按下左键（准星对不上）累计 &gt; 2 × stuckTicks、
     * 或总共超过 max(预计 + 2 × stuckTicks, 预计 × 1.5 + 10) 还没挖开就记进 digBan、换块 / 换出口；都换不了就交回寻路，按前提签名记失败（backoff_audit_1207 §6.3 H4）
     */
    private BlockPos digOutFor;
    private io.github.noncontextual.playerecho.brain.core.DigAtom digOutAtom;
    /** 上一次挖出失败那一块的 breakTicks：同前提下重试把握的半衰期（backoff_audit_1207 §6.3 H4） */
    private int restHalf = io.github.noncontextual.playerecho.brain.control.route.Primitives.RETRY_HALF_PLACE;
    private final it.unimi.dsi.fastutil.longs.LongOpenHashSet digBan = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
    /** 推出方块推不出来（重叠 WALL_TICKS tick）、或四面封死 BOX_TICKS tick，就挖 */
    static final int WALL_TICKS = 10, BOX_TICKS = 20;

    private final Navigator.Host rules;

    Unstick(Host host, Navigator.Host rules) {
        this.rules = rules;
        this.host = host;
    }

    /** 卡住计时在走或正在挖出 / 走进挖开的格（无副作用，轻档排除用） */
    /** backoff_audit_1207 §6.3 H4：快捷栏 + 副手物品、脚格、脚边 3×3×3 区段的方块变化计数 */
    static long premise(ServerPlayer p) {
        BlockPos at = p.blockPosition();
        return premise(handsSig(p), at.asLong(), McBlockGrid.nearVersion(p.level(), at.getX(), at.getY(), at.getZ()));
    }

    static long premise(long hands, long feet, int near) {
        return io.github.noncontextual.playerecho.brain.core.AtomFailMemory.sig(hands, feet, near);
    }

    /** 快捷栏 9 格 + 副手的物品与数量、选中格（物品按注册表数字 id，同 SnapshotBuilder.stackHash） */
    static long handsSig(ServerPlayer p) {
        var inv = p.getInventory();
        long h = inv.getSelectedSlot();
        for (int i = 0; i < 9; i++) h = 31 * h + stackSig(inv.getItem(i));
        return 31 * h + stackSig(p.getOffhandItem());
    }

    private static int stackSig(net.minecraft.world.item.ItemStack st) {
        return st.isEmpty() ? 0 : net.minecraft.core.registries.BuiltInRegistries.ITEM.getId(st.getItem()) * 67 + st.getCount();
    }

    /** 挖出失败过、前提没变、重试把握还不到 cost（按血量）：这一 tick 不再挖出；前提变了立刻可挖 */
    private boolean resting(ServerPlayer p, int now) {
        var f = host.atomFails();
        if (f == null || f.strikes(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.UNSTICK, 0) == 0) return false;
        return !f.worth(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.UNSTICK, 0, premise(p), now, restHalf,
                io.github.noncontextual.playerecho.brain.core.AtomFailMemory.cost(p.getHealth() / Math.max(1f, p.getMaxHealth())));
    }

    boolean busy() {
        return wallTicks > 0 || boxTicks > 0 || stepTicks > 0 || digOut != null || digStep != null;
    }

    /** R1126 I1：挖出 / 走进挖开的格进行中 */
    boolean digging() {
        return digOut != null || digStep != null;
    }

    /**
     * 卡住脱困（AC-STUCK-2，TODO 4s④；作者 10-29「被方块困住时用最快的工具挖出来」）：碰撞箱卡进方块（原版推出方块推不出来）超过 WALL_TICKS，
     * 挖掉与碰撞箱重叠的方块；四面封死（四邻脚、头两格都不让身体过、头顶上方也挡着）超过 BOX_TICKS，朝 toward（没有就随便一面）挖开头、脚两格再走进去。
     * 工具按原版破坏速度挑（快捷栏 + 背包主区，同 MINE）。改地形开关关着不挖。返回 true = 这一 tick 在脱困（调用方不再走路）
     */
    /** 此刻是不是被困（无副作用）：碰撞箱卡进方块、着地且四面封死、或挖开的这一段还没走完。闲置候选「站住」按它判可行（legacy_migration S1：没命令的兵也要脱困） */
    boolean trapped(ServerPlayer p) {
        if (digOut != null || digStep != null || io.github.noncontextual.playerecho.brain.mech.ClientPush.overlapping(p)) return true;
        if (!p.onGround()) return false;
        McBlockGrid g = new McBlockGrid(p, pos -> rules.protectsBlock(p.level(), pos), io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(p));
        return boxedIn(g, p.getBlockX(), Mth.floor(p.getY() + 0.01), p.getBlockZ());
    }

    boolean unstick(ServerPlayer p, Vec3 toward) {
        int now = p.level().getServer().getTickCount();
        ranAt = now;
        boolean overlap = io.github.noncontextual.playerecho.brain.mech.ClientPush.overlapping(p);
        wallTicks = overlap ? wallTicks + 1 : 0;
        // D1（nav_batch3 §3）：队友刚垫 / 搭的块不挖（同规划的不挖名单）
        McBlockGrid g = new McBlockGrid(p, AllyBlocks.guard(rules, p, pos -> rules.protectsBlock(p.level(), pos), now, "nav:keepAlly:unstick"), io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(p));
        int x = p.getBlockX(), y = Mth.floor(p.getY() + 0.01), z = p.getBlockZ();
        boolean boxed = p.onGround() && !overlap && boxedIn(g, x, y, z);
        boxTicks = boxed ? boxTicks + 1 : 0;
        if (digStep != null && digOut == null && (p.getBlockX() == digStep.getX() && p.getBlockZ() == digStep.getZ() || ++stepTicks > 40)) {
            // 走进挖开的那一格了（或 40 tick 还没进去）：脱困结束
            endStep();
            boxTicks = 0;
            digBan.clear();
            return false;
        }
        if (!rules.digAllowed(p)) return false;
        if (host.cutWeb(p, g, now)) return true;
        if (resting(p, now)) return false;
        if (digOut == null && wallTicks >= WALL_TICKS) digOut = overlapBlock(g, p, digBan);
        if (digOut == null && digStep == null && boxTicks >= BOX_TICKS) {
            digStep = boxExit(g, x, y, z, toward, digBan);
            stepTicks = 0;
            if (digStep == null) boxTicks = 0;
        }
        if (digOut == null && digStep != null) {
            int head = g.cell(digStep.getX(), digStep.getY() + 1, digStep.getZ()), feet = g.cell(digStep.getX(), digStep.getY(), digStep.getZ());
            if (digPre != null && !Cell.head(g.cell(digPre.getX(), digPre.getY(), digPre.getZ()))) digOut = digPre;
            else if (!Cell.head(head)) digOut = digStep.above();
            else if (!Cell.feet(feet) || Cell.has(feet, Cell.LOW)) digOut = digStep;
            else {
                host.abandonPath();
                // 上 1 格（挖出坑、上台阶）：跳上去
                Walk.walk(p, Vec3.atBottomCenterOf(digStep), false, digStep.getY() > y, false);
                return true;
            }
        }
        if (digOut == null) {
            if (!overlap && !boxed) digBan.clear();
            return false;
        }
        ServerLevel w = p.level();
        McBlockGrid.forget(w, digOut);
        if (w.getBlockState(digOut).getCollisionShape(w, digOut).isEmpty()) {
            digOut = null;
            digOutFor = null;
            wallTicks = 0;
            return true;
        }
        if (g.breakTicks(digOut.getX(), digOut.getY(), digOut.getZ()) == io.github.noncontextual.playerecho.brain.control.nav.BlockGrid.NO_BREAK) {
            digOut = null;
            endStep();
            wallTicks = boxTicks = 0;
            return false;
        }
        if (!digOut.equals(digOutFor) || digOutAtom == null) {
            digOutFor = digOut;
            int t = g.breakTicks(digOut.getX(), digOut.getY(), digOut.getZ());
            // 失败写 (DIG, 格)；寻路一侧是本地的 digBan（下面），没有路径边可记
            digOutAtom = new io.github.noncontextual.playerecho.brain.core.DigAtom(Moves.pack(digOut.getX(), digOut.getY(), digOut.getZ()),
                    Math.max(io.github.noncontextual.playerecho.brain.core.DigAtom.patience(t), t + 2 * P().stuckTicks()), 2 * P().stuckTicks(), false, host.atomFails(), TUNE().failEdgeTicks, null, null);
        } else if (digOutAtom.finished() && !digOutAtom.result().done()) {
            // 这一块挖了 2 × stuckTicks 还在、准星一直对不上，或刚失败过（S3-1 B3）：换一块重叠的 / 换一个出口；都没有就交回寻路、记失败
            if (InputSession.debug) ModLog.LOG.info("[nav] {} dig out {} ended {}", p.getName().getString(), digOut.toShortString(), digOutAtom.result());
            int failedBreak = g.breakTicks(digOut.getX(), digOut.getY(), digOut.getZ());
            digBan.add(digOut.asLong());
            if (digStep != null) digBan.add(digStep.asLong());
            digOut = digOutFor = null;
            endStep();
            if (wallTicks >= WALL_TICKS) digOut = overlapBlock(g, p, digBan);
            if (digOut == null && boxed) {
                digStep = boxExit(g, x, y, z, toward, digBan);
                stepTicks = 0;
            }
            if (digOut == null && digStep == null) {
                restHalf = Math.max(io.github.noncontextual.playerecho.brain.control.route.Primitives.RETRY_HALF_PLACE, failedBreak);
                if (host.atomFails() != null) host.atomFails().record(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.UNSTICK, 0, premise(p), now);
                digBan.clear();
                wallTicks = boxTicks = 0;
                return false;
            }
            return true;
        }
        host.abandonPath();
        host.edited(now);
        if (InputSession.debug && now % 10 == 0) ModLog.LOG.info("[nav] {} dig out {} overlap={} boxed={}", p.getName().getString(), digOut.toShortString(), overlap, boxed);
        digTick(p, w, digOut, digOutAtom, now);
        return true;
    }

    boolean commitClear(ServerPlayer p) {
        if (digOut != null || digStep != null) return false;
        int now = p.level().getServer().getTickCount();
        boolean edits = rules.digAllowed(p);
        if (edits && !host.clearAbsentWeb(now)) return false;
        ranAt = now;
        wallTicks = boxTicks = 0;
        if (edits && !resting(p, now)) digBan.clear();
        return true;
    }

    private void endStep() {
        if (digStep != null && forced) forcedEnded = true;
        digStep = null;
        digPre = null;
        forced = false;
    }

    /** 这一 tick 已经跑过 unstick（命令技能 / 打法在走路前先调；Navigator 兜底时不重复跑） */
    boolean ranThisTick(int now) {
        return ranAt == now;
    }

    /** 兜底起的这一步还在做 */
    boolean forcedActive() {
        return forced && (digStep != null || digOut != null);
    }

    /** 兜底起的一步刚结束（读一次清掉） */
    boolean takeForcedEnd() {
        boolean e = forcedEnded;
        forcedEnded = false;
        return e;
    }

    /**
     * 卡住兜底（D，作者 11-08，NAVIGATION §6）：找不到路或没有进展满每兵的延迟后，朝 toward 挖开一步走进去——4 邻里离 toward 最近、
     * 有要挖的格且都挖得动（不在硬名单、不是危险格、不受保护）的那一面；toward 比脚高时先试上 1 格（挖自己头顶上方、那一列的头、脚那层上面一格，跳上去），
     * 否则平着挖那一列的脚、头两格。不挖脚下。工具、对准、挖掘原子同四面封死的挖出（digTick）。没有这样的一面返回 false
     */
    boolean digToward(ServerPlayer p, McBlockGrid g, Vec3 toward, int now) {
        if (toward == null || !rules.digAllowed(p) || resting(p, now) || digOut != null || digStep != null) return false;
        int x = p.getBlockX(), y = Mth.floor(p.getY() + 0.01), z = p.getBlockZ();
        StringBuilder why = InputSession.debug ? new StringBuilder() : null;
        BlockPos[] step = towardExit(g, x, y, z, toward, digBan, why);
        if (step == null) {
            if (why != null) ModLog.LOG.info("[nav] {} stuck dig none at {},{},{} {}", p.getName().getString(), x, y, z, why);
            return false;
        }
        digStep = step[0];
        digPre = step[1];
        stepTicks = 0;
        forced = true;
        if (InputSession.debug) ModLog.LOG.info("[nav] {} stuck dig toward {} step={} pre={}", p.getName().getString(), toward, digStep.toShortString(),
                digPre == null ? "-" : digPre.toShortString());
        return unstick(p, toward);
    }

    /** {step, pre}：见 digToward；没有可挖的一面为 null。why 非空时每面记没选上的原因（W5 P1-4：u / f = 上 1 格 / 平着，见 W5.md） */
    public static BlockPos[] towardExit(io.github.noncontextual.playerecho.brain.control.nav.BlockGrid g, int x, int y, int z, Vec3 toward, it.unimi.dsi.fastutil.longs.LongSet ban, StringBuilder why) {
        BlockPos[] best = null;
        double bestD = Double.POSITIVE_INFINITY;
        boolean upFirst = toward.y > y + 0.5;
        for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            int nx = x + d[0], nz = z + d[1];
            double dd = Math.hypot(nx + 0.5 - toward.x, nz + 0.5 - toward.z);
            if (dd >= bestD) continue;
            if (why != null) why.append(d[0] > 0 ? " +x:" : d[0] < 0 ? " -x:" : d[1] > 0 ? " +z:" : " -z:");
            BlockPos[] got = null;
            for (int k = 0; k < 2 && got == null; k++) {
                boolean up = upFirst == (k == 0);
                if (why != null) why.append(k == 0 ? "" : ",").append(up ? "u=" : "f=");
                int[][] cells = up ? new int[][]{{x, y + 2, z}, {nx, y + 2, nz}, {nx, y + 1, nz}} : new int[][]{{nx, y + 1, nz}, {nx, y, nz}};
                // 平着那一面脚下没地面：B14 挖开平走 + 下落（NAVIGATION §8.2），落点同规划（Moves.dropAfterDig）
                boolean drop = !up && !Cell.floor(g.cell(nx, y - 1, nz));
                if (up && !Cell.floor(g.cell(nx, y, nz))) {
                    if (why != null) why.append("noFloor");
                    continue;
                }
                String no = null;
                int digs = 0;
                long[] cut = new long[cells.length];
                for (int i = 0; i < cells.length && no == null; i++) {
                    int[] c = cells[i];
                    int cell = g.cell(c[0], c[1], c[2]);
                    boolean clear = i == cells.length - 1 ? Cell.feet(cell) && !Cell.has(cell, Cell.LOW) : Cell.head(cell);
                    if (clear) continue;
                    no = ban.contains(BlockPos.asLong(c[0], c[1], c[2])) ? "ban" : Cell.hazard(cell) ? "hazard" : g.digFailed(Moves.pack(c[0], c[1], c[2])) ? "failed"
                            : g.breakTicks(c[0], c[1], c[2]) > P().maxBreakTicks() ? "hard" : null;
                    cut[digs++] = Moves.pack(c[0], c[1], c[2]);
                }
                if (drop && no == null) {
                    if (digs == 0) {
                        if (why != null) why.append("noFloor");
                        continue;
                    }
                    if (Moves.dropAfterDig(g, P(), nx, y, nz, java.util.Arrays.copyOf(cut, digs)) == 0) no = "noLand";
                }
                if (no == null && digs > 0) got = new BlockPos[]{new BlockPos(nx, up ? y + 1 : y, nz), up && !Cell.head(g.cell(x, y + 2, z)) ? new BlockPos(x, y + 2, z) : null};
                else if (why != null) why.append(no == null ? "open" : no);
            }
            if (got != null) {
                best = got;
                bestD = dd;
                if (why != null) why.append("ok");
            }
        }
        return best;
    }

    /** 四邻每一面脚、头两格都不让身体过，头顶上方也挡着（垫不上去） */
    private static boolean boxedIn(McBlockGrid g, int x, int y, int z) {
        if (Cell.head(g.cell(x, y + 2, z))) return false;
        for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            if (Moves.body(g, x + d[0], y, z + d[1])) return false;
        }
        return true;
    }

    /** 与碰撞箱重叠的实心方块（头那层先挖）；挖不动的跳过 */
    private static BlockPos overlapBlock(McBlockGrid g, ServerPlayer p, it.unimi.dsi.fastutil.longs.LongSet ban) {
        var b = p.getBoundingBox().deflate(1.0E-7);
        var w = p.level();
        for (int by = Mth.floor(b.maxY); by >= Mth.floor(b.minY); by--) {
            for (int bx = Mth.floor(b.minX); bx <= Mth.floor(b.maxX); bx++) {
                for (int bz = Mth.floor(b.minZ); bz <= Mth.floor(b.maxZ); bz++) {
                    BlockPos q = new BlockPos(bx, by, bz);
                    if (ban.contains(q.asLong())) continue;
                    var shape = w.getBlockState(q).getCollisionShape(w, q);
                    if (shape.isEmpty() || !shape.bounds().move(q).intersects(b)) continue;
                    if (g.breakTicks(bx, by, bz) == io.github.noncontextual.playerecho.brain.control.nav.BlockGrid.NO_BREAK) continue;
                    return q;
                }
            }
        }
        return null;
    }

    /** 四面封死时挖哪一面：离 toward 最近、脚和头两格都挖得动（或已空）的那一面；toward 为空取第一面 */
    private static BlockPos boxExit(McBlockGrid g, int x, int y, int z, Vec3 toward, it.unimi.dsi.fastutil.longs.LongSet ban) {
        BlockPos best = null;
        double bestD = Double.POSITIVE_INFINITY;
        for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            int nx = x + d[0], nz = z + d[1];
            boolean ok = !ban.contains(BlockPos.asLong(nx, y, nz)) && !ban.contains(BlockPos.asLong(nx, y + 1, nz));
            for (int dy = 0; dy <= 1 && ok; dy++) {
                int c = g.cell(nx, y + dy, nz);
                boolean clear = dy == 0 ? Cell.feet(c) && !Cell.has(c, Cell.LOW) : Cell.head(c);
                ok = clear || !Cell.hazard(c) && g.breakTicks(nx, y + dy, nz) != io.github.noncontextual.playerecho.brain.control.nav.BlockGrid.NO_BREAK;
            }
            if (!ok) continue;
            double dd = toward == null ? 0 : Math.hypot(nx + 0.5 - toward.x, nz + 0.5 - toward.z);
            if (dd < bestD) {
                bestD = dd;
                best = new BlockPos(nx, y, nz);
            }
        }
        return best;
    }

    /** 经挖掘原子挖一格（选工具、对准同 WebCutter.mineBlock；工具同 MiningInput.selectTool）：原子说按才按住左键；返回 true = 这一 tick 按下了左键 */
    private static boolean digTick(ServerPlayer p, ServerLevel w, BlockPos at, io.github.noncontextual.playerecho.brain.core.DigAtom a, int now) {
        boolean ready = MiningInput.selectTool(p, w.getBlockState(at), now) >= 0;
        BotInput.proposeFace(p, "unstick", MiningInput.aim(w, at));
        // 更快的工具正在从背包取上来（E1）：这一 tick 只对准
        if (!ready) return false;
        boolean aimed = Sight.crosshair(p) instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(at);
        boolean hold = a.tick(new io.github.noncontextual.playerecho.brain.core.DigAtom.View(false, p.isWithinBlockInteractionRange(at, 0), aimed, BotInput.attackLocked(p)), now);
        if (hold) BotInput.proposeHoldAttack(p, "unstick");
        return hold;
    }
}
