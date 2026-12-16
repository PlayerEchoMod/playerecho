package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.world.TargetMode;
import io.github.noncontextual.playerecho.move.Navigator;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.Attention;
import io.github.noncontextual.playerecho.brain.core.Attention.Reason;
import io.github.noncontextual.playerecho.brain.core.CommandLayer;
import io.github.noncontextual.playerecho.brain.core.OrderView;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.perception.PlayerIndex;
import io.github.noncontextual.playerecho.brain.perception.Seen;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ProjectileWeaponItem;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/**
 * 交战分档的宿主侧检查（docs/design/engage_tiers.md）：每 tick 每名不闲置的兵一次，把实体与寻路器的事实填进 {@link Attention.Facts}，
 * 按段交给纯规则（便宜的先算，满档就停）。只读世界与实体，不写任何决策输入、不抽随机数。敌我按首领 / 记分板队伍粗判（不走 Stance）：
 * 只决定多想还是少想，读到兵不知道的真实位置不进决策（§2 知识与算力的区分）
 */
public final class AttentionProbe {
    private AttentionProbe() {}

    /** 没有首领的兵之间的「同一边」 */
    private static final UUID NO_OWNER = new UUID(0, 1);

    private static ContentRegistry loadedFrom;

    /** 参数按内容注册表实例换（/playerecho reload 后生效）；数据缺键时注册表本身加载失败（ContentRegistry.load），这里不再有兜底 */
    public static Attention.Params params() {
        ContentRegistry r = ContentRegistry.get();
        if (r == loadedFrom) return Attention.params;
        loadedFrom = r;
        return Attention.params = r.attention();
    }

    // ---- 每 tick 全服共用：实体 id → 哪一边（首领 UUID / 自己的 UUID），快速移动的玩家 ----
    private static long cacheTick = Long.MIN_VALUE;
    private static MinecraftServer cacheFor;
    private static final Int2ObjectOpenHashMap<UUID> SIDE = new Int2ObjectOpenHashMap<>();
    private static final Map<ServerLevel, List<Player>> FAST = new IdentityHashMap<>();

    public static void clearCaches() {
        loadedFrom = null;
        Attention.params = null;
        cacheTick = Long.MIN_VALUE;
        cacheFor = null;
        SIDE.clear();
        FAST.clear();
    }

    private static void caches(MinecraftServer s, long now, Attention.Params k) {
        if (now == cacheTick && s == cacheFor) return;
        cacheTick = now;
        cacheFor = s;
        SIDE.clear();
        for (List<Player> l : FAST.values()) l.clear();
        double v2 = k.fastSpeed() * k.fastSpeed();
        for (ServerPlayer q : s.getPlayerList().getPlayers()) {
            if (!q.isAlive() || q.isSpectator() || q.isRemoved() || !(q.level() instanceof ServerLevel w)) continue;
            double dx = q.getX() - q.xo, dy = q.getY() - q.yo, dz = q.getZ() - q.zo;
            if (dx * dx + dy * dy + dz * dz >= v2) FAST.computeIfAbsent(w, x -> new ArrayList<>()).add(q);
        }
    }

    private static UUID side(Player q) {
        UUID v = SIDE.get(q.getId());
        if (v != null) return v;
        BotUnit o = q instanceof ServerPlayer sp ? BotUnit.directory.player(sp) : null;
        v = o == null ? q.getUUID() : o.owner != null ? o.owner : NO_OWNER;
        SIDE.put(q.getId(), v);
        return v;
    }

    private static boolean friend(SoldierHost.Soldier h, Player q) {
        BotUnit u = h.unit();
        if (BotUnit.relations.friendly(h.p, u, q)) return true;
        return side(q).equals(u.owner != null ? u.owner : NO_OWNER);
    }

    /** 本 tick 的档与原因；见类注释 */
    static Reason probe(SoldierHost.Soldier h, long tick, int phase, boolean busy, boolean airSkill) {
        ServerPlayer p = h.p;
        if (p == null || !(p.level() instanceof ServerLevel w)) return Reason.ACTION;
        Attention.Params k = params();
        BotUnit u = h.unit();
        Attention.Facts f = h.attnFacts;
        Attention.State s = h.attnState;
        int now = w.getServer().getTickCount();
        caches(w.getServer(), now, k);
        f.clear(tick);
        // ---- 便宜的：自身 ----
        f.action = busy || h.perTick() || p.isUsingItem() || p.isFallFlying() || p.isInWater() || p.isInLava() || p.isPassenger()
                || InventoryInput.inventoryBusy(p) || InventoryInput.inventoryOpen(p);
        Navigator nav = u.nav();
        f.step = nav.bridging(now) || nav.editing(now, 20) || nav.mining(now, 5) || !nav.following() && nav.busy(now);
        Path path = nav.pathId() instanceof Path q ? q : null;
        int idx = path == null ? -1 : Mth.clamp(path.size() - 1 - nav.pathRemaining(), 0, path.size() - 1);
        if (path != null && !f.step) f.step = perTickStep(path, idx) || perTickStep(path, idx + 1);
        f.mace = h.observesMace() && (u.target != null || airSkill || h.mace.continuationActive() || h.mace.lift.active()
                || h.escape != null && h.escape.busy() || h.descend != null && h.descend.active() || !p.onGround());
        // 防爆（design/blast_defence.md §7）：共享索引空表时不花什么
        f.blast = io.github.noncontextual.playerecho.brain.perception.ExplosiveIndex.near(w, p.getX(), p.getY(), p.getZ())
                || BlastZones.near(h.master, w, p.getX(), p.getZ());
        f.onGround = p.onGround();
        f.fallDistance = p.fallDistance;
        f.x = p.getX();
        f.y = p.getY();
        f.z = p.getZ();
        f.vx = p.getX() - p.xo;
        f.vy = p.getY() - p.yo;
        f.vz = p.getZ() - p.zo;
        f.health = p.getHealth();
        f.hurtTime = p.hurtTime;
        f.sinceAttack = Math.max(0, p.tickCount - p.getLastHurtMobTimestamp());
        LivingEntity t = u.target;
        f.targetId = t == null ? -1 : t.getId();
        if (t != null && t.isAlive() && WorldScope.same(t, w) && TargetMode.permitsCombat(t) && u.vision.of(p, t)) {
            f.targetValid = true;
            f.tx = t.getX();
            f.ty = t.getY();
            f.tz = t.getZ();
            f.tvx = t.getX() - t.xo;
            f.tvy = t.getY() - t.yo;
            f.tvz = t.getZ() - t.zo;
        }
        f.commandSig = commandSig(u.view);
        f.callout = u.listeningCallout();
        Player m = h.master;
        if (m != null && m.isAlive() && WorldScope.same(m, w)) {
            f.leader = true;
            f.leaderX = m.getX();
            f.leaderZ = m.getZ();
            f.leaderDist = p.distanceTo(m);
            f.leaderHurtTime = m.hurtTime;
            CommandLayer.Order o = u.order();
            f.following = o != null && o.mode() == CommandLayer.Mode.FOLLOW;
        }
        Reason r = Attention.cheap(s, f, k);
        if (r != Reason.NONE) return finish(s, tick, r);
        // ---- 索引：敌对、队友、真人 ----
        f.lookValid = Attention.due(tick, phase, k.aimedEvery());
        f.allyValid = Attention.due(tick, phase, k.allyFightEvery());
        if (f.targetValid) {
            int i = f.hostile(t.getId(), f.tx, f.ty, f.tz, f.tvx, f.tvy, f.tvz);
            if (f.lookValid) look(f, i, t);
        }
        double radius = Math.max(Math.max(k.midRange(), k.aimedRange()), Math.max(k.watchRange(), Math.max(k.allyFightRange(), k.allyHurtRange())));
        PlayerIndex.query(w, f.x, f.y, f.z, radius, h.attnScanner);
        List<Player> fast = FAST.get(w);
        if (fast != null) for (Player q : fast) {
            if (q == p || q.getId() == f.targetId) continue;
            double d2 = p.distanceToSqr(q);
            if (d2 <= radius * radius || d2 > k.fastRange() * k.fastRange() || friend(h, q)) continue;
            if (u.vision.of(p, q, Seen.SCAN_TTL, false)) recordHostile(f, q);
        }
        f.ranged = f.targetValid && Math.sqrt(p.distanceToSqr(t)) <= h.fullRateWithin() && (u.crossbowSelected() || rangedItem(p.getMainHandItem()));
        r = Attention.scan(s, f, k);
        // ---- 本该跳过的 tick：前路与悬崖 ----
        int period = k.period(r);
        if (!r.full() && !Attention.due(tick, phase, period)) {
            fillPath(f, path, idx, w);
            if (Attention.mustDecide(s, f, k, period)) r = Reason.PATH;
            else if (hazard(p, w, f, k)) r = Reason.HAZARD;
        }
        return finish(s, tick, r);
    }

    private static Reason finish(Attention.State s, long tick, Reason r) {
        s.mark(tick, r);
        return r;
    }

    /** 索引里的一名玩家（PlayerIndex.query 的回调，每名兵一个、建宿主时建） */
    static void scanOne(SoldierHost.Soldier h, LivingEntity e) {
        ServerPlayer p = h.p;
        if (e == p || !(e instanceof Player q) || !h.unit().vision.of(p, q, Seen.SCAN_TTL, false)) return;
        Attention.Facts f = h.attnFacts;
        Attention.Params k = Attention.params;
        double d2 = p.distanceToSqr(q);
        if (q.getClass() == ServerPlayer.class && d2 <= k.watchRange() * k.watchRange()) f.watch = true;
        if (friend(h, q)) {
            if (q.hurtTime > 0 && d2 <= k.allyHurtRange() * k.allyHurtRange()) {
                int ago = Math.max(0, q.hurtDuration - q.hurtTime);
                f.allyHurtAgo = f.allyHurtAgo < 0 ? ago : Math.min(f.allyHurtAgo, ago);
            }
            if (f.allyValid && d2 <= k.allyFightRange() * k.allyFightRange() && (q.swinging || q.isBlocking()))
                f.allyContact = true;
            return;
        }
        if (q.getId() == f.targetId) return;
        if (d2 > k.midRange() * k.midRange() && d2 > k.aimedRange() * k.aimedRange()) return;
        int i = recordHostile(f, q);
        if (f.lookValid && d2 <= k.aimedRange() * k.aimedRange()) look(f, i, q);
    }

    static int recordHostile(Attention.Facts f, Player q) {
        if (!TargetMode.permitsCombat(q)) return -1;
        return f.hostile(q.getId(), q.getX(), q.getY(), q.getZ(), q.getX() - q.xo, q.getY() - q.yo, q.getZ() - q.zo);
    }

    private static void look(Attention.Facts f, int i, LivingEntity e) {
        if (i < 0) return;
        Vec3 l = e.getLookAngle();
        f.look(i, l.x, l.y, l.z, rangedItem(e.getMainHandItem()), e.isUsingItem(), e.isSprinting());
    }

    private static boolean rangedItem(ItemStack s) {
        return !s.isEmpty() && (s.getItem() instanceof ProjectileWeaponItem || ItemCaps.trident(s));
    }

    /** 命令的签名：OrderView 的 seq / 锚 / 门 / 攻击对象 + 编队阵型；任何一项变了 = 命令变了 */
    private static long commandSig(OrderView v) {
        long sig = BotUnit.directory.formation().ordinal();
        if (v == null) return sig;
        sig = sig * 31 + v.seq();
        sig = sig * 31 + (v.anchor() == null ? 0 : v.anchor().ordinal() + 1);
        sig = sig * 31 + (v.gate() == null ? 0 : v.gate().ordinal() + 1);
        return sig * 31 + (v.attack() == null ? 0 : v.attack().hashCode());
    }

    /** 这一步要逐 tick 输入：跳坑、垫、搭、挖、游、爬、阶梯，或带改地形 */
    private static boolean perTickStep(Path path, int i) {
        if (i < 0 || i >= path.size()) return false;
        Path.Step st = path.get(i);
        if (st.edits() != null && st.edits().length > 0) return true;
        Moves.Kind kd = st.kind();
        return kd != Moves.Kind.START && kd != Moves.Kind.WALK && kd != Moves.Kind.ASCEND && kd != Moves.Kind.DESCEND;
    }

    private static final BlockPos.MutableBlockPos CELL = new BlockPos.MutableBlockPos();

    /** 当前步起最多 PATH_STEPS 步；平地直走 = START / WALK、不带改地形、脚 / 头两格不是门、栅栏门、活板门 */
    private static void fillPath(Attention.Facts f, Path path, int idx, ServerLevel w) {
        if (path == null) return;
        f.hasPath = true;
        f.footY = path.get(idx).y();
        for (int i = idx; i < path.size() && f.pathSteps < Attention.Facts.PATH_STEPS; i++) {
            Path.Step st = path.get(i);
            boolean walk = (st.kind() == Moves.Kind.WALK || st.kind() == Moves.Kind.START) && (st.edits() == null || st.edits().length == 0)
                    && !door(w.getBlockState(CELL.set(st.x(), st.y(), st.z()))) && !door(w.getBlockState(CELL.set(st.x(), st.y() + 1, st.z())));
            f.step(st.x(), st.y(), st.z(), walk);
        }
    }

    private static boolean door(BlockState b) {
        return b.getBlock() instanceof DoorBlock || b.getBlock() instanceof FenceGateBlock || b.getBlock() instanceof TrapDoorBlock;
    }

    /** 正在移动，沿移动方向 1、2 格处脚下有 ≥ dropDepth 的落差，或脚边 / 脚下是岩浆 / 火 */
    private static boolean hazard(ServerPlayer p, ServerLevel w, Attention.Facts f, Attention.Params k) {
        double speed = Math.hypot(f.vx, f.vz);
        if (speed < 0.05) return false;
        double hx = f.vx / speed, hz = f.vz / speed;
        int by = Mth.floor(f.y + 0.01), depth = (int) Math.ceil(k.dropDepth());
        for (int d = 1; d <= 2; d++) {
            int bx = Mth.floor(f.x + hx * d), bz = Mth.floor(f.z + hz * d);
            for (int dy = 0; dy >= -1; dy--) {
                BlockState b = w.getBlockState(CELL.set(bx, by + dy, bz));
                if (b.getFluidState().is(FluidTags.LAVA) || b.is(BlockTags.FIRE)) return true;
            }
            boolean drop = true;
            for (int j = 1; j <= depth && drop; j++) {
                BlockState b = w.getBlockState(CELL.set(bx, by - j, bz));
                if (!b.getCollisionShape(w, CELL).isEmpty() || !b.getFluidState().isEmpty()) drop = false;
            }
            if (drop) return true;
        }
        return false;
    }
}
