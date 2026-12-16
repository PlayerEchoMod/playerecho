package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.platform.Hooks;
import io.github.noncontextual.playerecho.bot.Bots;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 待命区：现行 = 首领所在维度高空、旁观模式、无平台（LOCAL_SPECTATOR，NULL_STRIKE.md「待命默认 = 观察者」）。
 * 下面写的末地高空平台是回退模式 end2m：按编制把 NULL 和唯一人物先生成在平台上静止无敌待命（「加入游戏」提示在这时出现），
 * 出兵时 StrikeJob 把他们逐个传送进主世界传送门内框，恢复行动后自己走出来。
 * 新平台优先远离战场，放在末地 x/z 各 200 万格、y=200（外围虚空，离主岛很远），边界不够时才用首领的 x/z（不再 ÷8），
 * 离主岛不到 MAIN_ISLAND_CLEAR 格时沿首领方向推到这个距离外（龙战的玩家范围是 (0,128,0) 192 格）。黑色玻璃上不生成怪物；
 * 待命的兵全部派出或解散后自动拆除。
 * 0.9.7 之前平台在下界：机器人像真人一样加载平台周围的区块，下界 200 万格那片区块里约 43.9 万格岩浆，每次岩浆随机刻
 * （LavaFluid.onRandomTick → ServerWorld.canFireSpread → isAnyNonSpectatorWithin）都遍历一遍看着区块的玩家，
 * 约 105 名在线时空转 243 ms/tick（作者 11-17 实测，40 份线程转储一半落在这里）；末地外围虚空没有岩浆、几乎没有随机刻方块。
 * 站位（NULL_STRIKE.md「末地待命平台」，11-07 TODO 4zah）：从中心起按方环一格一名（第 r 环 8r 格），间距 1 格 > 身宽 0.6，互不重叠也不互推；
 * 平台起步 11 × 11（同改前），站位用到第 r 环时玻璃铺到第 r + 1 环（外留一圈），拆除时按原样逐格还原。
 */
public final class Staging {
    private static final int Y = 200;
    static final BlockPos REMOTE = new BlockPos(2_000_000, Y, 2_000_000);
    private static final boolean LOCAL_SPECTATOR = !"end2m".equals(SwitchRegistry.property("playerecho.standby", "spectator"));

    public static boolean localSpectator() {
        return LOCAL_SPECTATOR;
    }

    public static String areaLabel() {
        return LOCAL_SPECTATOR ? "首领所在维度的高空" : "末地待命区";
    }
    /** 待命平台所在的维度（方法而不是常量：World 的静态初始化要原版引导，单元测试里加载 Staging 不能碰它） */
    public static ResourceKey<Level> standby() {
        return Level.END;
    }
    /** 退到首领附近时离末地主岛中心至少这么远（水平格；龙战只管 (0,128,0) 192 格内的玩家，主岛黑曜石柱半径约 42） */
    public static final int MAIN_ISLAND_CLEAR = 256;
    private static final int HALF = 5;
    /** 站位最多到第 MAX_RING 环（41 × 41 = 1681 格，平台 43 × 43）；本平台用满后从中心重新数（同改前的循环，只是从 81 放大到 1681） */
    public static final int MAX_RING = 20, MAX_CELLS = (2 * MAX_RING + 1) * (2 * MAX_RING + 1);
    private static final int SET_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    private record Placed(BlockPos pos, BlockState original) {}

    static final List<Placed> PLATFORM = new ArrayList<>();
    private static final Set<UUID> JOINED = new HashSet<>();
    private static ServerLevel world;
    private static BlockPos center;
    private static int nextCell;
    /** 已铺玻璃的半宽（-1 = 没有平台） */
    private static int built = -1;

    private Staging() {}

    public interface RosterPresence {
        int stagedCount();
        boolean registered(ServerPlayer player);
        boolean stagedPending(String name);
        boolean canRelease(ServerPlayer player);
    }

    private static RosterPresence roster;

    public static void register(RosterPresence membership) {
        roster = membership;
        Hooks.JOIN.register(p -> JOINED.add(p.getUUID()));
        Hooks.STARTED.register(server -> {
            unforceStale(server);
            prewarm(server);
        });
        Hooks.TICK_END.register(server -> {
            // BotSpawner reads playerdata after JOIN; inspect only after that synchronous creation returns.
            for (UUID id : JOINED) {
                var player = server.getPlayerList().getPlayer(id);
                if (player != null) recover(player);
            }
            JOINED.clear();
            if (server.getTickCount() % 20 == 0 && !PLATFORM.isEmpty() && roster.stagedCount() == 0) restore(false);
        });
    }

    /** Native playerdata outlives the army registry; an orphan must not retain our staging invulnerability. */
    public static void recover(ServerPlayer player) {
        if (!Bots.ours(player) || !player.getTags().contains(StrikeJob.DEPLOY_TAG)
                || roster.registered(player)
                || EquipmentEscrow.held(player)) return;
        clearProtection(player);
    }

    public static int count() {
        return Math.max(0, roster.stagedCount() - PearlDeployment.inFlight());
    }

    /** 这支军队待命的兵数（面板上「待命 N 名」）；珍珠投送中的那几名只从 NULL 军里扣（珍珠投送的记录还不分军队） */
    public static int count(int staged, boolean includesPearlFlights) {
        return Math.max(0, staged - (includesPearlFlights ? PearlDeployment.inFlight() : 0));
    }

    /** 准备待命平台；不能生成时返回原因，可以时返回 null。 */
    public static String platform(ServerPlayer leader) {
        return prepare(leader.level(), leader.getX(), leader.getZ());
    }

    public static String prepare(ServerLevel reference, BlockPos anchor) {
        return prepare(reference, anchor.getX(), anchor.getZ());
    }

    public static String prepare(ServerLevel reference, double x, double z) {
        if (LOCAL_SPECTATOR) {
            BlockPos anchor = BlockPos.containing(x, 0, z);
            return reference.getChunkSource().getChunkNow(anchor.getX() >> 4, anchor.getZ() >> 4) != null
                    ? null : "待命位置所在区块尚未加载";
        }
        ServerLevel end = reference.getServer().getLevel(standby());
        if (end == null) return "这个存档没有末地";
        if (PLATFORM.isEmpty()) {
            BlockPos at = preferredCenter(end.getWorldBorder(), x, z);
            if (at == null) return "末地世界边界内放不下待命平台";
            if (!ready(end, at)) return "末地待命平台那片区块正在加载 / 生成，过几秒再点一次";
            build(end, at);
        }
        return null;
    }

    /**
     * 平台最大占地（中心 ± MAX_RING + 1）所在的区块：没票的先挂强制票（只登记，不当场加载），全部已加载完才可以铺平台。
     * 11-16 群友崩溃报告：原版 ServerWorld.setChunkForced 强制时同步 getChunk，新世界 200 万格的区块当场生成，装了 C2ME 时服务端线程永久等在
     * Staging.hold → getChunkBlocking。这里与铺平台、拆平台都不再做会阻塞的区块加载
     */
    private static boolean ready(ServerLevel w, BlockPos at) {
        world = w;
        int r = MAX_RING + 1, x0 = (at.getX() - r) >> 4, x1 = (at.getX() + r) >> 4, z0 = (at.getZ() - r) >> 4, z1 = (at.getZ() + r) >> 4;
        boolean loaded = true;
        for (int x = x0; x <= x1; x++)
            for (int z = z0; z <= z1; z++) {
                if (HELD.add(net.minecraft.world.level.ChunkPos.asLong(x, z))) w.getChunkSource().updateChunkForced(new net.minecraft.world.level.ChunkPos(x, z), true);
                loaded &= w.getChunkSource().hasChunk(x, z);
            }
        return loaded;
    }

    public static BlockPos preferredCenter(WorldBorder border, double leaderX, double leaderZ) {
        if (fits(border, REMOTE)) return REMOTE;
        // 首领坐标是主世界的；末地不按 8 缩放，直接用。离主岛太近时先试沿首领方向推出去的那一点，边界放不下再用原点
        double r = Math.hypot(leaderX, leaderZ);
        if (r < MAIN_ISLAND_CLEAR) {
            BlockPos away = r < 1 ? new BlockPos(MAIN_ISLAND_CLEAR, Y, 0)
                    : BlockPos.containing(leaderX * MAIN_ISLAND_CLEAR / r, Y, leaderZ * MAIN_ISLAND_CLEAR / r);
            if (fits(border, away)) return away;
        }
        BlockPos nearby = BlockPos.containing(leaderX, Y, leaderZ);
        return fits(border, nearby) ? nearby : null;
    }

    private static boolean fits(WorldBorder border, BlockPos at) {
        int half = MAX_RING + 1;
        return at.getX() - half >= border.getMinX() && at.getX() + half + 1 <= border.getMaxX()
                && at.getZ() - half >= border.getMinZ() && at.getZ() + half + 1 <= border.getMaxZ();
    }

    /** 待命平台所在的世界（platform 之后才有） */
    public static ServerLevel world() {
        return world;
    }

    /** 平台上的下一个站位（platform 之后才可用；模板建队与补充兵力用，squad_templates §9 ③） */
    public static Vec3 nextCell() {
        return cell();
    }

    public static ServerLevel world(ServerLevel reference) {
        return LOCAL_SPECTATOR ? reference : world();
    }

    public static Vec3 nextCell(ServerPlayer reference) {
        return nextCell(reference.level(), reference.blockPosition());
    }

    public static Vec3 nextCell(ServerLevel reference, BlockPos anchor) {
        if (!LOCAL_SPECTATOR) return nextCell();
        var type = reference.dimensionType();
        int y = type.minY() + Math.max(0, Math.min(type.height(), type.logicalHeight()) - 8);
        return Vec3.atBottomCenterOf(anchor.atY(y));
    }

    private static void build(ServerLevel w, BlockPos c) {
        world = w;
        center = c;
        nextCell = 0;
        built = -1;
        grow(HALF);
    }

    /** 玻璃铺到半宽 half（只铺还没铺的外环，原方块逐格记下） */
    private static void grow(int half) {
        for (int r = built + 1; r <= half; r++)
            for (int dx = -r; dx <= r; dx++)
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    set(center.offset(dx, 0, dz), Blocks.BLACK_STAINED_GLASS.defaultBlockState());
                    for (int dy = 1; dy <= 3; dy++) {
                        BlockPos up = center.offset(dx, dy, dz);
                        if (!world.getBlockState(up).isAir()) set(up, Blocks.AIR.defaultBlockState());
                    }
                }
        built = Math.max(built, half);
    }

    /** 站位 i 所在的环：最小的 r 使 (2r + 1)² > i */
    public static int ring(int i) {
        int r = 0;
        while ((2 * r + 1) * (2 * r + 1) <= i) r++;
        return r;
    }

    /** 站位 i 相对中心的 {dx, dz}：第 r 环从 (−r, −r) 起顺时针一圈 8r 格 */
    public static int[] offset(int i) {
        int r = ring(i);
        if (r == 0) return new int[]{0, 0};
        int k = i - (2 * r - 1) * (2 * r - 1), side = k / (2 * r), t = k % (2 * r);
        return switch (side) {
            case 0 -> new int[]{-r + t, -r};
            case 1 -> new int[]{r, -r + t};
            case 2 -> new int[]{r - t, r};
            default -> new int[]{-r, r - t};
        };
    }

    /** 放下站位 i 所需的玻璃半宽：站位外留一圈，至少 HALF */
    public static int halfFor(int i) {
        return Math.max(HALF, ring(i) + 1);
    }

    private static void set(BlockPos p, BlockState state) {
        hold(p);
        PLATFORM.add(new Placed(p, world.getBlockState(p)));
        world.setBlock(p, state, SET_FLAGS);
    }

    /**
     * 平台占的区块在平台存在期间强制加载（0.9.6.1）。0.9.6 起待命的兵是旁观模式，旁观玩家不一定留得住区块（游戏规则 spectatorsGenerateChunks 关着时
     * 完全不算）；兵都派出去以后拆平台，区块已经卸了，setBlockState 就在 tick 末尾同步加载区块——群友 11-14 的线程转储里服务端线程卡在
     * Staging.restore → getChunkBlocking 上 8 分钟（装了 C2ME），整个游戏未响应。拆平台不再做任何会阻塞的区块加载（restore）
     */
    private static final it.unimi.dsi.fastutil.longs.LongSet HELD = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();

    private static void hold(BlockPos p) {
        if (HELD.add(net.minecraft.world.level.ChunkPos.asLong(p.getX() >> 4, p.getZ() >> 4)))
            world.getChunkSource().updateChunkForced(new net.minecraft.world.level.ChunkPos(p.getX() >> 4, p.getZ() >> 4), true);
    }

    private static void release() {
        for (long c : HELD) world.getChunkSource().updateChunkForced(new net.minecraft.world.level.ChunkPos(c), false);
        HELD.clear();
        // 拆完立刻按远处平台那一片重新挂票：图腾召回要随时把兵送回平台（PlatformRecall / ac_staging_totem），等区块再加载就回不来了
        if (world != null) prewarm(world.getServer());
    }

    /**
     * 开服与拆平台后：远处平台那一片（中心 ± MAX_RING + 1，最多 5 × 5 区块）挂票（不当场加载，后台生成），点生成或图腾召回时多半已就绪。
     * 拆平台只留这一片，平台自己按首领附近铺的不留（PearlSpectatorGameTests）
     * 世界边界放不下远处平台时不预热（到时按首领的 x/z，那片末地区块在点生成时才挂票，第一次点会说「正在加载」）
     */
    static void prewarm(MinecraftServer server) {
        if (LOCAL_SPECTATOR) return;
        ServerLevel end = server.getLevel(standby());
        if (end != null && PLATFORM.isEmpty() && fits(end.getWorldBorder(), REMOTE)) ready(end, REMOTE);
    }

    /**
     * 上次没来得及放掉的强制加载（崩溃、强杀）：开服时把远处平台那一片放掉；setChunkForced(false) 不加载区块。
     */
    private static void unforceStale(MinecraftServer server) {
        if (!PLATFORM.isEmpty()) return;
        ServerLevel w = server.getLevel(standby());
        if (w == null) return;
        int cx = REMOTE.getX() >> 4, cz = REMOTE.getZ() >> 4, r = (MAX_RING + 1 >> 4) + 1;
        for (int x = cx - r; x <= cx + r; x++) for (int z = cz - r; z <= cz + r; z++) w.setChunkForced(x, z, false);
    }

    /** 平台上的下一个站位（方环一格一名，平台不够就往外铺） */
    private static Vec3 cell() {
        int i = nextCell++ % MAX_CELLS;
        if (halfFor(i) > built) grow(halfFor(i));
        int[] o = offset(i);
        return new Vec3(center.getX() + o[0] + 0.5, Y + 1, center.getZ() + o[1] + 0.5);
    }

    /**
     * 拆平台、按原样逐格还原。只在平台的区块都已加载时做，绝不为了还原去同步加载区块：有没加载的就等下一次（20 tick 后；区块在强制加载名单里，会自己加载好）。
     * last = 停服：不等了，已加载的还原、没加载的留在原地（远处高空的几块黑玻璃），强制加载一律放掉
     */
    private static void restore(boolean last) {
        if (PLATFORM.isEmpty()) return;
        var chunks = world.getChunkSource();
        boolean ready = true;
        for (Placed p : PLATFORM) {
            hold(p.pos());
            if (!chunks.hasChunk(p.pos().getX() >> 4, p.pos().getZ() >> 4)) ready = false;
        }
        if (!ready && !last) return;
        for (int i = PLATFORM.size() - 1; i >= 0; i--) {
            Placed p = PLATFORM.get(i);
            if (chunks.hasChunk(p.pos().getX() >> 4, p.pos().getZ() >> 4)) world.setBlock(p.pos(), p.original(), SET_FLAGS);
        }
        PLATFORM.clear();
        built = -1;
        release();
    }

    /**
     * 在末地待命平台上干等的兵切成旁观模式（作者 11-14「现在改成观察者模式，0.9.6 做了」）：别人看不见、打不到、不占刷怪名额；解除待命时切回生存。
     * 只管「平台上、没有被哪种投送占着、装备没有托管」的兵（NullArmy 每兵 tick 里对账，{@link #spectate}）：隐身投送脱甲、图腾交接这些流程
     * 要在待命期间操作物品栏，旁观模式下做不了，所以它们一开始就切回生存。`-Dplayerecho.standbySpectator=false` 关
     */
    public static boolean SPECTATOR = !"false".equals(SwitchRegistry.property("playerecho.standbySpectator"));

    /**
     * 待命兵不挂玩家区块票（server_lag_audit_1120 一兵复现：旁观者照样挂票，首次待命在末地生成约 1300 个新区块，那 100 tick 平均 31.7 ms）。
     * ServerChunkLoadingManagerMixin 让原版 doesNotGenerateChunks 对它们返回 true（同 spectatorsGenerateChunks 关着时的旁观者）；平台那片由 ready / hold 的强制票留着。
     * 判据：在待命平台那个世界里、本 mod 的假人、挂着待命标签或正以待命身份上线（上线那一刻标签还没挂）
     */
    public static boolean noChunkTickets(ServerPlayer p) {
        // 调用时 p 已在这个区块管理的世界里（换维度时原版先 setServerWorld 再加进新世界；移出时原版用记下的状态，不再问这里）
        if (!Bots.ours(p) || roster == null) return false;
        boolean pending = roster.stagedPending(p.getName().getString());
        boolean tagged = p.getTags().contains(StrikeJob.DEPLOY_TAG);
        return LOCAL_SPECTATOR ? pending || tagged && p.isSpectator()
                : (pending || tagged) && WorldScope.is(p, standby());
    }

    /** 待命：无敌、原地不动，挂 ns.deploy 标签等出兵 */
    public static void hold(ServerPlayer p) {
        p.setInvulnerable(true);
        p.addTag(StrikeJob.DEPLOY_TAG);
    }

    /** 解除待命保护和标签。命令、装备与入场增益由各自流程处理。 */
    public static void clearProtection(ServerPlayer player) {
        free(player);
        player.removeTag(StrikeJob.DEPLOY_TAG);
    }

    /** 仅恢复受伤与行动能力，保留标签直到出场或登记完成。 */
    public static void free(ServerPlayer p) {
        p.setInvulnerable(false);
        survival(p);
    }

    public static void survival(ServerPlayer p) {
        if (p.isSpectator() && Bots.ours(p)) p.setGameMode(GameType.SURVIVAL);
    }

    /** 干等的待命兵进旁观模式：要在待命平台那个世界、挂着待命标签、没有被哪种投送预定（调用方已查过：命令待命中、装备没托管、不在隐身接近里） */
    public static void spectate(ServerPlayer p, String name) {
        if ((!LOCAL_SPECTATOR && (!SPECTATOR || world == null || !WorldScope.same(p, world)))
                || !p.getTags().contains(StrikeJob.DEPLOY_TAG) || !Bots.ours(p)
                || DeploymentReservations.reserved(name)) return;
        p.setGameMode(GameType.SPECTATOR);
    }

    public static boolean returnToPlatform(ServerPlayer p, ServerPlayer reference) {
        if (platform(reference) != null || !LOCAL_SPECTATOR && !fits(world.getWorldBorder(), center)) return false;
        Vec3 pos = nextCell(reference);
        ServerLevel standbyLevel = world(reference.level());
        if (!LOCAL_SPECTATOR) return p.teleportTo(standbyLevel, pos.x, pos.y, pos.z, Set.of(), 0, 0, false);
        GameType previous = p.gameMode();
        boolean wasTagged = p.getTags().contains(StrikeJob.DEPLOY_TAG);
        p.addTag(StrikeJob.DEPLOY_TAG);
        p.setGameMode(GameType.SPECTATOR);
        if (p.teleportTo(standbyLevel, pos.x, pos.y, pos.z, Set.of(), 0, 0, false)) return true;
        if (!wasTagged) p.removeTag(StrikeJob.DEPLOY_TAG);
        p.setGameMode(previous);
        return false;
    }

    /** 派出：解除无敌，传送到 pos（主世界传送门内框），面朝 yaw */
    public static boolean release(ServerPlayer p, ServerLevel w, Vec3 pos, float yaw) {
        if (!roster.canRelease(p)) return false;
        if (!p.teleportTo(w, pos.x, pos.y, pos.z, Set.of(), yaw, 0f, false)) return false;
        free(p);
        return true;
    }

    /** 停服后（STOPPED），RuntimeState 按登记顺序调（AG1128 R6 S-T1） */
    public static void runtimeStopped(net.minecraft.server.MinecraftServer server) {
        JOINED.clear();
        // HELD is static: in single player the next world opens in the same JVM. Left filled, ready() skipped
        // setChunkForced for the remote platform chunks there, they never loaded, and every spawn answered
        // "chunks loading" forever (owner 2026-11-17, second world of the session)
        HELD.clear();
        world = null;
    }

    /** 停服前（STOPPING），RuntimeState 按登记顺序调（AG1128 R6 S-T1） */
    public static void runtimeStopping(net.minecraft.server.MinecraftServer server) {
        restore(true);
    }
}
