package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.data.NavParams;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.route.Reservations;
import io.github.noncontextual.playerecho.brain.core.Prof;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * 桥头排队、窄地单列过（end_campaign §2.1；QUEUE 的 BridgeQueue 交互，arch_split_0806 §2.4 第 4 步）：原 Navigator.bridgeQueue / singleFile /
 * queueTick 与排队计数、等候格、前车静止计时。不碰路径：读 Navigator 给的路径与下标；本 tick 的目的地、追打目标位置、连续搭路状态与超额侧路经 Host。
 * 躲龙（dragonHold）仍在 Navigator
 */
public final class QueueGate {
    /** 当前注册表的调参（reload 后跟着换，AG1128 R6） */
    private static NavParams P() {
        return NullTuning.get().nav;
    }

    /** Navigator 一侧 */
    interface Host {
        /** 本 tick 的目的地（Navigator.lastDest） */
        Vec3 lastDest();

        /** 本次 moveTo 的追打目标位置（Navigator.targetAt；不追打为 null） */
        Vec3 targetAt();

        /** 连续倒退搭路进行中（Navigator.bridging） */
        boolean bridging(int now);

        /** 连续倒退搭路要放的那一格（BridgeRun.at） */
        BlockPos runAt();

        /** 排队超额起侧路（Navigator.trySideRoute：PathSearch 在那里构造） */
        void trySideRoute(ServerPlayer p, Path path, int entrance, int hit, int now);
    }


    /** 往前看几步找别人正在搭的桥头 */
    static final int QUEUE_LOOK = 16;
    /** 等的位置离桥起点至少这么远（格，§2.1「桥起点后 3 格外」）；离起点超过 QUEUE_FAR 照路走过来，再近就停 */
    static final double QUEUE_GAP = 3, QUEUE_FAR = 5;
    /** 前面几步内有窄地就算在走向窄地（开始排单列、不疾跑） */
    static final int FILE_LOOK = 3;
    /** 找等候位置的搜索半径（步） */
    static final int SPOT_R = 8;
    /** 迎面互等（对方也在等）连续这么多 tick 就放行 FILE_REST tick */
    static final int FILE_MAX = 100, FILE_REST = 20;

    private final Host host;

    private final Navigator.Host rules;

    QueueGate(Host host, Navigator.Host rules) {
        this.rules = rules;
        this.host = host;
    }

    /**
     * 这一 tick 在搭上首领旁边那格（Order.exact，AC-BRIDGE-4 / 6）：柱林里的挤人由奇偶列、buildYield、pillarBump 管，桥头排队和窄地单列不管
     * （柱顶都是 1 × 1 窄地，单列与桥头占用让相邻柱子的兵互等，AC-BRIDGE-6 四轮 3 / 3 / 5 / 3，关掉 4 / 4 / 4 / 4）
     */
    private boolean climbNow;
    /**
     * 驻扎带每兵站格（LeaderArmy holdCell，§4.12）：去自己站格的移动不进窄地单列（AC-HOLD-SPREAD-1 台面 16 人：台子一侧 1 格宽台阶下地面，
     * 站格在地面的兵下台阶时排单列，"离自己站格 1 格内"0.90–0.99，改前 1.00）；没有目标时才算，宿主每 tick 给
     */
    private boolean holdCell;

    void holdCell(boolean on) {
        holdCell = on;
    }

    /** 这一 tick 在搭上首领旁边那格（tick 开头由 Navigator 给） */
    void climbTrip(boolean on) {
        climbNow = on;
    }

    /** 最近一次在排队（等桥头 / 窄地让前一名）的 tick：命令层把它当作有进展，不按停滞就地站定 */
    private int queuedAt = Integer.MIN_VALUE / 2;
    /** 这一 tick 在窄地上（或下一步上）：不做步态起跳 */
    private boolean narrowNow;
    /**
     * 窄地上 3 格内有自己人（或在放行期、没看人）：不疾跑。O11 D1（作者录像 #6 虚空窄路疾跑 0.99、兵 0.12）：窄地不疾跑原是单列过时留刹车距离，
     * 一个人走窄路照常疾跑
     */
    private boolean fileMates;
    private int fileRun, fileRestUntil = Integer.MIN_VALUE;
    /** 等桥头时选的等候格（宽地上、离桥起点 > QUEUE_GAP）与选它时的桥起点 */
    private BlockPos waitSpot;
    private long waitFor = Long.MIN_VALUE;

    /**
     * 这几 tick 在排队、且这一趟排队累计没超过 QUEUE_CREDIT：命令层当作有进展。窄地让前一名（fileAt）与桥头排队一起计入 queueTotal，
     * 超过后照样排，但交回命令层的停滞 / 重试规则（first_principles_1104 S2-4 / A7）
     */
    boolean queued(int now) {
        return waiting(now) && queueTotal <= QUEUE_CREDIT;
    }

    /** 这几 tick 实际在排队（桥头有人在搭、窄地上前一名太近），不论累计多久：别的兵判断"前车也在排队"、迎面互等用 */
    boolean waiting(int now) {
        return now - fileAt <= 2 || now - queuedAt <= 2;
    }

    /** 最近一次在窄地上让前一名的 tick */
    private int fileAt = Integer.MIN_VALUE / 2;
    /** 前车静止的判定速度（格 / tick）与等静止前车的耐心（tick），每兵习惯 file.stillSpeed / file.stillPatience */
    private double fileStillSpeed = 0.03;
    private int fileStillPatience = 20;
    /** 正在数静止时长的前车、它开始静止的 tick、最近一次看到它的 tick */
    private UUID fileStillOf;
    private int fileStillSince, fileStillSeen = Integer.MIN_VALUE / 2;

    void filing(double stillSpeed, int stillPatience) {
        fileStillSpeed = Math.max(0, stillSpeed);
        fileStillPatience = Math.max(0, stillPatience);
    }

    /**
     * 这一趟（目的地挪动不到 3 格）累计在桥头排队的 tick；超过 QUEUE_CREDIT 就不再算命令层的进展（AI 助手 11-01：排队本身不能让兵无限期既不上去也不站定，
     * 交回命令层的停滞 / 到不了规则）；超过个人 queueMax 后仅在宽地尝试独立侧路，无可行候选继续等待
     */
    private int queueTotal, queueWaits;
    private Vec3 queueFor;
    public static final int QUEUE_CREDIT = 60, QUEUE_MAX = 200;
    private int queueMax = QUEUE_MAX;
    private double queueGap = QUEUE_GAP;

    /** 每兵习惯（Navigator.building 的排队部分）：排队超额的耐心倍率、等候位置离桥起点多远 */
    void building(double patience, double gap) {
        queueMax = (int) Math.round(QUEUE_MAX * Math.max(0.3, Math.min(3, patience)));
        queueGap = Math.max(QUEUE_GAP, Math.min(6, gap));
    }

    int queueWaits() { return queueWaits; }

    int total() { return queueTotal; }

    int max() { return queueMax; }

    /** 这一 tick 在窄地上（或下一步上）：不做步态起跳 */
    boolean narrow() { return narrowNow; }

    /** 窄地上身边 3 格内有自己人：不疾跑（单列过的刹车距离） */
    boolean narrowCrowded() { return narrowNow && fileMates; }

    /** 下一步不是同高的平走（上台阶、跳上邻柱）：不算过窄地 */
    void notNarrow() { narrowNow = false; }

    /** 采用了侧路（SideRoute）：这一趟排队计数清零、等候格作废 */
    void sideAdopted() {
        queueTotal = 0;
        waitSpot = null;
    }

    /** 记一 tick 排队：file = 窄地让前一名，否则 = 桥头排队；同一 tick 两样都有只记一次 */
    private void queueTick(int now, boolean file) {
        if (queueFor == null || host.lastDest() == null || queueFor.distanceToSqr(host.lastDest()) > 9) {
            queueFor = host.lastDest();
            queueTotal = 0;
        }
        if (file) {
            if (fileAt != now && queuedAt != now) queueTotal++;
            fileAt = now;
            return;
        }
        if (queuedAt != now) {
            if (fileAt != now) queueTotal++;
            queueWaits++;
        }
        queuedAt = now;
    }

    /** 路径第 k 格沿这一段走向是窄地 */
    private boolean narrowStep(McBlockGrid g, Path path, int k) {
        Path.Step s = path.get(k), o = path.get(k + 1 < path.size() ? k + 1 : Math.max(0, k - 1));
        int ux = Integer.signum(k + 1 < path.size() ? o.x() - s.x() : s.x() - o.x()), uz = Integer.signum(k + 1 < path.size() ? o.z() - s.z() : s.z() - o.z());
        if (ux != 0 && uz != 0) uz = 0;
        if (ux == 0 && uz == 0) return BridgeQueue.narrowAny(g, P().maxFall(), s.x(), s.y(), s.z());
        return BridgeQueue.narrow(g, P().maxFall(), s.x(), s.y(), s.z(), ux, uz);
    }

    /**
     * 桥头占用（§2.1 第 1 条）：下一步要搭（还没放的搭路 / 阶梯块）且附近没有别人占着，就登记成这座桥的搭路人；路径前方 QUEUE_LOOK 步内、首个未完成施工前经过
     * 别人正在搭的桥头（放块格或搭路人脚格 1 格内），就不上桥：离桥起点（路径上第一格窄地或还没放的块）QUEUE_FAR 格外照走，近了就停，
     * 已经在 QUEUE_GAP 内或在窄地上就退到宽地上离起点 &gt; QUEUE_GAP 的等候格。返回 true = 这一 tick 在排队，不跟路径
     */
    boolean bridgeQueue(McBlockGrid g, ServerPlayer p, Path path, int index, int now, BridgeQueue.Draft draft) {
        if (climbNow) return false;
        UUID me = p.getUUID();
        int i0 = Math.min(index, path.size() - 1);
        BlockPos feet = p.blockPosition();
        BlockPos runAt = host.runAt();
        String world = WorldScope.id(p);
        if (host.bridging(now) && runAt != null) {
            if (BridgeQueue.overDrop(g, runAt.asLong(), P().maxFall()))
                BridgeQueue.claim(world, me, runAt.getX(), runAt.getY(), runAt.getZ(), feet.getX(), feet.getY(), feet.getZ(), now);
            return false;
        }
        int fy = Mth.floor(p.getY() + 0.01);
        boolean prepared = draft != null && draft.matches(path, i0, fy);
        if (draft != null && Prof.profile) Prof.count(prepared ? "nav:draftCommit:bridge" : "nav:draftConflict:bridge", 1);
        long validate = Prof.t0();
        int hit = prepared ? draft.blockingStep(world, me, now) : BridgeQueue.blockingStep(world, g, me, path, i0, fy, QUEUE_LOOK, now);
        Prof.lap("nav:bridgeValidate", validate);
        if (prepared && draft.claim != Reservations.NO_CELL && Prof.profile)
            Prof.count(hit < 0 ? "nav:draftCommit:bridgeClaim" : "nav:draftConflict:bridgeClaim", 1);
        if (hit < 0) {
            long claim = prepared ? draft.claim : BridgeQueue.pendingClaim(g, path, i0, P().maxFall());
            if (claim != Reservations.NO_CELL)
                BridgeQueue.claim(world, me, Moves.unpackX(claim), Moves.unpackY(claim), Moves.unpackZ(claim), feet.getX(), feet.getY(), feet.getZ(), now);
            waitSpot = null;
            return false;
        }
        BridgeQueue.release(me);
        // 桥起点：自己已经在窄地上就沿路径往回找到窄地的第一格，否则往前找第一格窄地 / 还没放的块
        int b = hit;
        if (narrowStep(g, path, i0)) {
            b = i0;
            while (b > 0 && narrowStep(g, path, b - 1)) b--;
        } else {
            for (int k = i0; k <= hit; k++) {
                if (BridgeQueue.unplaced(g, path.get(k)) || narrowStep(g, path, k)) {
                    b = k;
                    break;
                }
            }
        }
        Path.Step start = path.get(b);
        double sx = start.x() + 0.5, sz = start.z() + 0.5;
        double dist = Math.hypot(p.getX() - sx, p.getZ() - sz);
        // 宽地 = 不是窄地、而且过得了落点检查：柱顶挨着墙 / 别的柱子时两侧不算"会摔"，窄地判不出来（Q7：y 19 的柱顶上排了 107 tick）
        boolean wide = !BridgeQueue.narrowAny(g, P().maxFall(), feet.getX(), Mth.floor(p.getY() + 0.01), feet.getZ()) && NavGeometry.safeSpot(g, p.getX(), p.getY(), p.getZ());
        if (dist > Math.max(QUEUE_FAR, queueGap + 1.5) && wide) return false;
        if (wide && p.onGround() && queueFor != null && host.lastDest() != null && queueFor.distanceToSqr(host.lastDest()) <= 9 && queueTotal > queueMax)
            host.trySideRoute(p,path,b,hit,now);
        queueTick(now, false);
        Vec3 look = new Vec3(sx, start.y() + 1.0, sz);
        if (dist > queueGap && wide && p.onGround()) {
            waitSpot = null;
            BotInput.proposeFace(p, "queueGate", look);
            return true;
        }
        long key = Moves.pack(start.x(), start.y(), start.z());
        if (waitSpot == null || waitFor != key || now % 20 == 0) {
            waitSpot = waitSpot(g, p, sx, sz);
            waitFor = key;
        }
        // 自己不在宽地上、附近也找不到宽地上的等候格（站在柱顶上、桥头在旁边的柱子上）：原地等没有意义，也退不回去，不排队，
        // 照常走（窄地单列、搭路让位照管）。AC-BRIDGE-14 整轮：高台边两三根柱子顶上的兵互相等对方的桥头，排队又算命令层进展，600 tick 停在比首领低 1–2 格
        if (waitSpot == null && !wide) {
            queuedAt = Integer.MIN_VALUE / 2;
            return false;
        }
        if (waitSpot == null || Math.hypot(waitSpot.getX() + 0.5 - p.getX(), waitSpot.getZ() + 0.5 - p.getZ()) < 0.3) {
            BotInput.proposeFace(p, "queueGate", look);
            return true;
        }
        Walk.walk(p, Vec3.atBottomCenterOf(waitSpot), false, false, false);
        return true;
    }

    /**
     * 等候格：从脚下按 4 邻、同高可站格往外搜 SPOT_R 步，取宽地上（不是窄地）、离桥起点 &gt; QUEUE_GAP、没被别的玩家站着的格；
     * 挨着会摔的边的格多算 2 步（玩家互相推挤，§2.1：等的位置在宽地上，不挤在桥头）。没有就原地等
     */
    private BlockPos waitSpot(McBlockGrid g, ServerPlayer p, double sx, double sz) {
        int x0 = p.getBlockX(), y = Mth.floor(p.getY() + 0.01), z0 = p.getBlockZ();
        java.util.ArrayDeque<int[]> q = new java.util.ArrayDeque<>();
        java.util.Set<Long> seen = new java.util.HashSet<>();
        q.add(new int[]{x0, z0, 0});
        seen.add(Moves.pack(x0, y, z0));
        BlockPos best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        while (!q.isEmpty()) {
            int[] c = q.poll();
            int x = c[0], z = c[1];
            if (c[2] >= bestScore) break;
            if (Math.hypot(x + 0.5 - sx, z + 0.5 - sz) > queueGap && !BridgeQueue.narrowAny(g, P().maxFall(), x, y, z) && NavGeometry.safeSpot(g, x + 0.5, y, z + 0.5)
                    && !takenByOther(p, x, y, z)) {
                boolean edge = false;
                for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) edge |= BridgeQueue.drop(g, P().maxFall(), x + d[0], y, z + d[1]);
                double score = c[2] + (edge ? 2 : 0);
                if (score < bestScore) {
                    bestScore = score;
                    best = new BlockPos(x, y, z);
                }
            }
            if (c[2] >= SPOT_R) continue;
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                int nx = x + d[0], nz = z + d[1];
                if (!seen.add(Moves.pack(nx, y, nz)) || !Moves.standable(g, nx, y, nz)) continue;
                q.add(new int[]{nx, nz, c[2] + 1});
            }
        }
        return best;
    }

    /** 别的玩家站在这一格里（水平 0.8 格内、高差 &lt; 1.5） */
    private static boolean takenByOther(ServerPlayer p, int x, int y, int z) {
        for (ServerPlayer o : p.level().players()) {
            if (o == p || o.isSpectator()) continue;
            if (Math.abs(o.getY() - y) < 1.5 && Math.hypot(o.getX() - (x + 0.5), o.getZ() - (z + 0.5)) < 0.8) return true;
        }
        return false;
    }

    /** 窄地限速并保留防碰撞跟随距离；入口只有实际汇入冲突时按先后避让。 */
    boolean singleFile(McBlockGrid g, ServerPlayer p, double ux, double uz, Path path, int from, int now) {
        narrowNow = false;
        double ul = Math.hypot(ux, uz);
        if (ul < 1e-6 || climbNow || holdCell && host.targetAt() == null) return false;
        int ax = Math.abs(ux) >= Math.abs(uz) ? (int) Math.signum(ux) : 0, az = ax == 0 ? (int) Math.signum(uz) : 0;
        int x = p.getBlockX(), y = Mth.floor(p.getY() + 0.01), z = p.getBlockZ();
        boolean here = BridgeQueue.narrow(g, P().maxFall(), x, y, z, ax, az);
        double ex = Double.NaN, ez = Double.NaN;
        if (!here) {
            if (path != null) {
                for (int k = from + 1; k < path.size() && k <= from + FILE_LOOK; k++) {
                    if (!narrowStep(g, path, k)) continue;
                    ex = path.get(k).x() + 0.5;
                    ez = path.get(k).z() + 0.5;
                    break;
                }
            } else {
                for (int k = 1; k <= FILE_LOOK; k++) {
                    int cx = Mth.floor(p.getX() + ux / ul * k), cz = Mth.floor(p.getZ() + uz / ul * k);
                    if (!BridgeQueue.narrow(g, P().maxFall(), cx, y, cz, ax, az)) continue;
                    ex = cx + 0.5;
                    ez = cz + 0.5;
                    break;
                }
            }
            if (Double.isNaN(ex)) return false;
        }
        narrowNow = true;
        fileMates = now < fileRestUntil;
        UUID me = p.getUUID();
        int since = BridgeQueue.narrowSince(WorldScope.id(p),me, now);
        boolean wait = false, mutual = false;
        ServerPlayer stale = null;
        if (now >= fileRestUntil) {
            for (ServerPlayer o : p.level().players()) {
                if (o == p || o.isSpectator() || Math.abs(o.getY() - p.getY()) >= 1.5 || rules.enemyOf(p, o)) continue;
                double dx = o.getX() - p.getX(), dz = o.getZ() - p.getZ();
                if (dx * dx + dz * dz > 9) continue;
                fileMates = true;
                int theirs = BridgeQueue.narrowSinceOf(WorldScope.id(p),o.getUUID(), now);
                double along = (dx * ux + dz * uz) / ul, lat = Math.abs(dx * uz - dz * ux) / ul;
                boolean later = theirs > since || theirs == since && o.getUUID().compareTo(me) > 0;
                double toward = -(o.getDeltaMovement().x * dx + o.getDeltaMovement().z * dz) / Math.max(1e-6, Math.hypot(dx, dz));
                double closing = ((p.getDeltaMovement().x - o.getDeltaMovement().x) * ux + (p.getDeltaMovement().z - o.getDeltaMovement().z) * uz) / ul;
                boolean opposing = toward > 0.02;
                if (!io.github.noncontextual.playerecho.brain.control.nav.BridgeFlow.waitAhead(along, lat, closing, opposing, later)
                        && !(!here && !later && along > -0.3 && Math.hypot(p.getX() - ex, p.getZ() - ez) < 1.6
                        && Math.hypot(o.getX() - ex, o.getZ() - ez) < 1.1)) continue;
                Navigator other = rules.navigatorOf(o);
                boolean theyWait = other != null && other.waiting(now);
                // A7：同向前车不动也不在排队、静止满本兵耐心，就不再等它（宽够侧挪，否则照走，原版推挤）
                if (!opposing) {
                    double speed = Math.hypot(o.getX() - o.xo, o.getZ() - o.zo);
                    int still = stillFor(o.getUUID(), io.github.noncontextual.playerecho.brain.control.nav.BridgeFlow.still(speed, theyWait, fileStillSpeed), now);
                    if (!io.github.noncontextual.playerecho.brain.control.nav.BridgeFlow.worthWaiting(speed, theyWait, still, fileStillSpeed, fileStillPatience)) {
                        if (stale == null) stale = o;
                        continue;
                    }
                }
                wait = true;
                // 对方也在等、且面朝我（等的时候面朝自己要走的方向）：迎面互等
                float yaw = o.getYRot() * Mth.DEG_TO_RAD;
                mutual = theyWait && (-Mth.sin(yaw) * -dx + Mth.cos(yaw) * -dz) > 0;
                break;
            }
        }
        if (!wait) {
            fileRun = 0;
            if (stale == null) return false;
            if (slipPast(g, p, stale, ux, uz, ul)) return true;
            // 11-04（AC-BRIDGE-15 回归）：这里只在两侧悬空的窄道上运行，挤过静止的前车可能把正在搭桥的人推下去——不挤，继续等；
            // 等待照 S2-4 计入排队额度，超额不算进展，由命令层判停 / 重试 / 换路（A7 永久停住仍被打破）
            queueTick(now, true);
            BotInput.proposeFace(p, "queueGate", p.getEyePosition().add(ux, 0, uz));
            return true;
        }
        // 只有对方也在等（迎面互等）才计数放行；排在长队后面等前面的人走是正常的，不放行
        if (!mutual) fileRun = 0;
        else if (++fileRun > FILE_MAX) {
            fileRun = 0;
            fileRestUntil = now + FILE_REST;
        }
        queueTick(now, true);
        BotInput.proposeFace(p, "queueGate", p.getEyePosition().add(ux, 0, uz));
        return true;
    }

    /** 前车（同一名）连续静止了几 tick；隔 2 tick 以上没看到它就重新数 */
    private int stillFor(UUID ahead, boolean still, int now) {
        if (!still) {
            if (ahead.equals(fileStillOf)) fileStillOf = null;
            return 0;
        }
        if (!ahead.equals(fileStillOf) || now - fileStillSeen > 2) {
            fileStillOf = ahead;
            fileStillSince = now;
        }
        fileStillSeen = now;
        return now - fileStillSince;
    }

    /** 绕过静止的前车：它旁边（垂直走向）一格能站、没人，就走到那格；没有返回 false，调用方继续等（窄道不挤，11-04） */
    private static boolean slipPast(McBlockGrid g, ServerPlayer p, ServerPlayer o, double ux, double uz, double ul) {
        double px = -uz / ul, pz = ux / ul;
        int y = Mth.floor(o.getY() + 0.01), ox = o.getBlockX(), oz = o.getBlockZ();
        Vec3 best = null;
        double far = 0;
        for (int side = -1; side <= 1; side += 2) {
            int cx = Mth.floor(o.getX() + side * px), cz = Mth.floor(o.getZ() + side * pz);
            if (cx == ox && cz == oz || !Moves.standable(g, cx, y, cz) || takenByOther(p, cx, y, cz)) continue;
            double d = Math.hypot(cx + 0.5 - o.getX(), cz + 0.5 - o.getZ());
            if (d > far) {
                far = d;
                best = new Vec3(cx + 0.5, y, cz + 0.5);
            }
        }
        if (best == null) return false;
        Walk.walk(p, best, false, false, false);
        return true;
    }
}
