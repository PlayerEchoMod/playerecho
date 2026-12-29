package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.MaceWatch;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder;
import io.github.noncontextual.playerecho.brain.perception.WorldTape;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

/**
 * 目标以外的敌人与看得见的自己人（MaceView.others / allies，锤战技能读）：玩家走 0.6.0 的网格（PlayerIndex），敌对生物小半径实体查询；
 * 只收看得见的（视野 + 视线），位置读延迟视图，速度按延迟视图前后 3 tick 差分。刚才还看得见的（3 秒内）按最后看到的位置记着、标 visible = false。
 * 一份实现：外壳（BotUnit.othersForHost）与独立重锤手的 MaceSenses 共用（一套大脑 S2）
 */
final class OthersView {
    /**
     * perf P3a #2（-Dplayerecho.perfLazyAllies，默认开）：自己人一列只在读者要时才算（全仓唯一读者 AirEscape.escapeYaw），
     * 不读就不为自己人查视线、不占全服每 tick 的射线预算；敌人那一列只取 ENEMY_QUERY 格内的玩家（敌人只收 16 格内）
     */
    static boolean lazyAllies = !"false".equalsIgnoreCase(SwitchRegistry.property("playerecho.perfLazyAllies"));
    /** 敌人只收 16 格内（实时距离）；玩家网格的坐标是本 tick 建索引时的，多查 2 格容下建索引后的位移 */
    private static final double ENEMY_QUERY = 18;
    private static final double ALLY_QUERY = 24;
    /** BotUnit.othersView */
    static final double COLUMN_QUERY = 16;

    /** The hostile players around, sorted out by the snapshot task while nobody acts; sight is still asked in roster order. */
    private record Foes(long tick, int teams, double radius, List<LivingEntity> players) {}

    private Foes foes;

    /** Null: this soldier's answers read more than the relations (Stance.reachable), so they stay on the server thread. */
    Runnable prepare(BotUnit u, ServerPlayer p, long tick, boolean mace, java.util.function.BooleanSupplier column) {
        foes = null;
        BotUnit.relations.publish();
        if (!lazyAllies || u.holdSpot.standing()) return null;
        double radius = mace ? ENEMY_QUERY : COLUMN_QUERY;
        int teams = io.github.noncontextual.playerecho.world.TeamCache.epoch();
        var query = io.github.noncontextual.playerecho.brain.perception.PlayerIndex.snapshotNear(p.level(), p.getX(), p.getY(), p.getZ(), radius);
        return () -> {
            if (!mace && !column.getAsBoolean()) return;
            List<LivingEntity> players = new ArrayList<>();
            query.collect(e -> { if (mace ? u.hostileTo(p, e) : CalloutAnswer.enemyOf(p, e)) players.add(e); });
            foes = new Foes(tick, teams, radius, players);
        };
    }

    /** A fresh list to add to, or null if this tick has none */
    List<LivingEntity> foes(long tick, double radius) {
        return foes == null || foes.tick != tick || foes.radius != radius || foes.teams != io.github.noncontextual.playerecho.world.TeamCache.epoch()
                ? null : new ArrayList<>(foes.players);
    }

    /** 短时记忆：id → 最后看到的位置（swingAgo 借来存看到的 tick） */
    private final Map<Integer, Snapshot.EnemyView> seen = new HashMap<>();

    /** enemy = 敌对生物的预筛；hostile = 敌我；sees(e, priority) = 看得见（priority = 档 3 空中 8 格内每 tick 重查视线，AC-RNS-2） */
    void fill(ServerPlayer p, LivingEntity target, MaceView m, long tick, boolean fastLos, Predicate<LivingEntity> enemy,
              Predicate<LivingEntity> hostile, BiPredicate<LivingEntity, Boolean> sees) {
        // P4-0：每次快照一次（lazyAllies 开时自己人一列这里只留填法，第一次读才算），读点见 AirEscape（b1:alliesRead）
        if (io.github.noncontextual.playerecho.brain.core.Prof.profile) io.github.noncontextual.playerecho.brain.core.Prof.count("b1:alliesFill", 1);
        var world = p.level();
        boolean lazy = lazyAllies;
        List<LivingEntity> found = lazy ? foes(tick, ENEMY_QUERY) : null;
        int sifted = found == null ? 0 : found.size();
        if (found == null) {
            found = new ArrayList<>();
            io.github.noncontextual.playerecho.brain.perception.PlayerIndex.query((net.minecraft.server.level.ServerLevel) world, p.getX(), p.getY(), p.getZ(),
                    lazy ? ENEMY_QUERY : ALLY_QUERY, found::add);
        }
        io.github.noncontextual.playerecho.brain.perception.MobIndex.box((net.minecraft.server.level.ServerLevel) world, p.getBoundingBox().inflate(16),
                e -> e != target && enemy.test(e), found::add);
        Vec3 me = vec(p.position());
        for (int i = 0; i < found.size(); i++) {
            LivingEntity e = found.get(i);
            if (e == p || e == target || !e.isAlive() || e.isSpectator()) continue;
            boolean foe = i < sifted || hostile.test(e);
            if (!foe && !lazy && ally(p, e)) {
                if (sees.test(e, false)) m.allies.add(vec(e.position()));
                continue;
            }
            if (!foe || e.distanceToSqr(p) > 256) continue;
            if (!sees.test(e, fastLos && e.distanceToSqr(p) <= 64)) continue;
            var f = WorldTape.at(e, tick, tick - SnapshotBuilder.OBSERVE);
            var prev = WorldTape.at(e, tick, f.tick - 3);
            double dt = Math.max(1, f.tick - prev.tick);
            Snapshot.EnemyView v = new Snapshot.EnemyView();
            v.id = e.getId();
            v.visible = true;
            v.viewDelay = (int) Math.max(0, tick - f.tick);
            v.pos = new Vec3(f.x, f.y, f.z);
            v.eye = new Vec3(f.x, f.y + f.eyeHeight, f.z);
            v.estVel = new Vec3((f.x - prev.x) / dt, (f.y - prev.y) / dt, (f.z - prev.z) / dt);
            if (v.estVel.y() < 0 && v.estVel.x() * v.estVel.x() + v.estVel.z() * v.estVel.z() > 1) {
                var old = seen.get(v.id);
                v.continuous = old != null && tick - old.swingAgo == 1
                        && v.pos.sub(old.pos).lengthSqr() <= MaceWatch.TELEPORT * MaceWatch.TELEPORT;
            }
            v.dist = v.pos.sub(me).length();
            v.dy = f.y - p.getY();
            v.raising = f.raising;
            v.blocking = f.blocking;
            f.appearance(v);
            ranged(v, f, tick);
            v.hurtTime = f.hurtTime;
            v.totemPopAt = f.popTick;
            v.inReach = Sight.inReachSeen(p, e, io.github.noncontextual.playerecho.brain.core.Range.MELEE_REACH);
            v.crosshair = v.inReach && Sight.aimsAt(p, e);
            m.others.add(v);
            remember(e, f, tick);
        }
        if (target != null && target.isAlive() && sees.test(target, true)) remember(target, WorldTape.at(target, tick, tick - SnapshotBuilder.OBSERVE), tick);
        recall(p, target, m, tick, e -> enemy.test(e) || hostile.test(e));
        if (lazy) m.alliesLater(() -> allies(p, target, m, hostile, sees));
    }

    private void ranged(Snapshot.EnemyView v, WorldTape.Frame f, long tick) {
        var prev = seen.get(v.id);
        f.ranged(v, prev, prev == null ? 1 : tick - prev.swingAgo, true);
    }

    private void remember(LivingEntity e, WorldTape.Frame f, long tick) {
        Snapshot.EnemyView mem = seen.computeIfAbsent(e.getId(), id -> new Snapshot.EnemyView());
        mem.id = e.getId();
        mem.pos = new Vec3(f.x, f.y, f.z);
        mem.eye = new Vec3(f.x, f.y + f.eyeHeight, f.z);
        f.ranged(mem, mem, tick - mem.swingAgo, true);
        mem.swingAgo = (int) tick;
        f.appearance(mem);
        mem.lastMainClass = mem.mainHandClass;
        mem.lastBreaks = mem.breaks;
        mem.lastBlade = mem.blade;
    }

    /** 低头扔风弹、背过身、换了目标、飞远了，人还记得谁站在哪 */
    private void recall(ServerPlayer p, LivingEntity target, MaceView m, long tick, Predicate<LivingEntity> foe) {
        seen.values().removeIf(o -> tick - o.swingAgo > 60);
        Vec3 me = vec(p.position());
        for (Snapshot.EnemyView old : seen.values()) {
            if (old.swingAgo == tick || target != null && old.id == target.getId()) continue;
            if (!(p.level().getEntity(old.id) instanceof LivingEntity e) || !e.isAlive() || e.isSpectator() || !foe.test(e)) continue;
            Snapshot.EnemyView v = new Snapshot.EnemyView();
            v.id = old.id;
            v.pos = old.pos;
            v.eye = old.eye;
            v.dist = v.pos.sub(me).length();
            v.dy = old.pos.y() - p.getY();
            v.remembered = true;
            v.lastMainClass = old.lastMainClass;
            v.lastBreaks = old.lastBreaks;
            v.lastBlade = old.lastBlade;
            v.armor = old.armor;
            v.toughness = old.toughness;
            v.glintPieces = old.glintPieces;
            m.others.add(v);
        }
    }

    /** BotUnit.othersView: what a soldier without a mace can see of each enemy near him */
    void column(BotUnit u, ServerPlayer p, LivingEntity target, MaceView m, long tick) {
        net.minecraft.server.level.ServerLevel w = p.level();
        List<LivingEntity> found = foes(tick, COLUMN_QUERY);
        if (found == null) {
            var foes = found = new ArrayList<>();
            io.github.noncontextual.playerecho.brain.perception.PlayerIndex.query(w, p.getX(), p.getY(), p.getZ(), COLUMN_QUERY, e -> { if (CalloutAnswer.enemyOf(p, e)) foes.add(e); });
        }
        io.github.noncontextual.playerecho.brain.perception.MobIndex.box(w, p.getBoundingBox().inflate(16), e -> CalloutAnswer.enemyOf(p, e), found::add);
        Vec3 me = vec(p.position());
        for (LivingEntity e : found) {
            if (e == target || !e.isAlive() || e.distanceToSqr(p) > 256 || !u.bodySeen(p, e)) continue;
            WorldTape.Frame f = WorldTape.at(e, tick, tick - SnapshotBuilder.OBSERVE);
            Snapshot.EnemyView v = new Snapshot.EnemyView();
            v.id = e.getId();
            v.visible = true;
            v.viewDelay = (int) Math.max(0, tick - f.tick);
            v.pos = new Vec3(f.x, f.y, f.z);
            v.eye = new Vec3(f.x, f.y + f.eyeHeight, f.z);
            v.dist = v.pos.sub(me).length();
            v.dy = f.y - p.getY();
            f.appearance(v);
            ranged(v, f, tick);
            v.hurtTime = f.hurtTime;
            m.others.add(v);
            remember(e, f, tick);
        }
        if (target != null && target.isAlive() && u.bodySeen(p, target))
            remember(target, WorldTape.at(target, tick, tick - SnapshotBuilder.OBSERVE), tick);
        recall(p, target, m, tick, e -> CalloutAnswer.enemyOf(p, e));
    }

    /** 贴身名单的按需填法（宿主每次快照都留，SoldierHost） */
    static void touchingLater(ServerPlayer p, MaceView m) {
        m.touchingLater(() -> io.github.noncontextual.playerecho.brain.perception.PlayerIndex.query((net.minecraft.server.level.ServerLevel) p.level(), p.getX(), p.getY(), p.getZ(), TOUCH, e -> {
            if (e != p && e.isAlive() && !e.isSpectator() && e.distanceToSqr(p) <= TOUCH * TOUCH) m.touching.add(vec(e.position()));
        }));
    }

    /** 贴身名单半径（PT1210，MaceView.touching） */
    private static final double TOUCH = 4;

    private static boolean ally(ServerPlayer p, LivingEntity e) {
        return BotUnit.relations.friendlyOrSoldier(p, e);
    }

    /** 身边的自己人一列：不是敌人，且是队友或本模组的兵 */
    private static boolean friend(ServerPlayer p, LivingEntity e, Predicate<LivingEntity> hostile) {
        return !hostile.test(e) && ally(p, e);
    }

    /** 按需的自己人一列：同改前的筛法与顺序（玩家网格 24 格、活着、不旁观、不是敌人、队友或 NULL 兵、看得见） */
    private static void allies(ServerPlayer p, LivingEntity target, MaceView m, Predicate<LivingEntity> hostile, BiPredicate<LivingEntity, Boolean> sees) {
        io.github.noncontextual.playerecho.brain.perception.PlayerIndex.query((net.minecraft.server.level.ServerLevel) p.level(), p.getX(), p.getY(), p.getZ(), ALLY_QUERY, e -> {
            if (e == p || e == target || !e.isAlive() || e.isSpectator() || !friend(p, e, hostile)) return;
            if (sees.test(e, false)) m.allies.add(vec(e.position()));
        });
    }

    private static Vec3 vec(net.minecraft.world.phys.Vec3 v) {
        return new Vec3(v.x, v.y, v.z);
    }
}
