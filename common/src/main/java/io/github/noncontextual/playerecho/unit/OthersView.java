package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.brain.core.MaceView;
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

    /** 短时记忆：id → 最后看到的位置（swingAgo 借来存看到的 tick） */
    private final Map<Integer, Snapshot.EnemyView> seen = new HashMap<>();

    /** enemy = 敌对生物的预筛；hostile = 敌我；sees(e, priority) = 看得见（priority = 档 3 空中 8 格内每 tick 重查视线，AC-RNS-2） */
    void fill(ServerPlayer p, LivingEntity target, MaceView m, long tick, boolean fastLos, Predicate<LivingEntity> enemy,
              Predicate<LivingEntity> hostile, BiPredicate<LivingEntity, Boolean> sees) {
        // P4-0：每次快照一次（lazyAllies 开时自己人一列这里只留填法，第一次读才算），读点见 AirEscape（b1:alliesRead）
        if (io.github.noncontextual.playerecho.brain.core.Prof.profile) io.github.noncontextual.playerecho.brain.core.Prof.count("b1:alliesFill", 1);
        var world = p.level();
        boolean lazy = lazyAllies;
        List<LivingEntity> found = new ArrayList<>();
        io.github.noncontextual.playerecho.brain.perception.PlayerIndex.query((net.minecraft.server.level.ServerLevel) world, p.getX(), p.getY(), p.getZ(),
                lazy ? ENEMY_QUERY : ALLY_QUERY, found::add);
        io.github.noncontextual.playerecho.brain.perception.MobIndex.box((net.minecraft.server.level.ServerLevel) world, p.getBoundingBox().inflate(16),
                e -> e != target && enemy.test(e), found::add);
        Vec3 me = vec(p.position());
        for (LivingEntity e : found) {
            if (e == p || e == target || !e.isAlive() || e.isSpectator()) continue;
            boolean foe = hostile.test(e);
            if (!foe && !lazy && ally(p, e)) {
                if (sees.test(e, false)) m.allies.add(vec(e.position()));
                continue;
            }
            if (!foe || e.distanceToSqr(p) > 256) continue;
            if (!sees.test(e, fastLos && e.distanceToSqr(p) <= 64)) {
                // 低头扔风弹、背过身时人还记得谁站在哪
                Snapshot.EnemyView old = seen.get(e.getId());
                if (old != null && tick - old.swingAgo <= 60) {
                    Snapshot.EnemyView v = new Snapshot.EnemyView();
                    v.id = old.id;
                    v.pos = old.pos;
                    v.eye = old.eye;
                    v.dist = v.pos.sub(me).length();
                    v.dy = old.pos.y() - p.getY();
                    v.visible = false;
                    v.remembered = true;
                    v.lastMainClass = old.lastMainClass;
                    m.others.add(v);
                }
                continue;
            }
            var f = WorldTape.at(e, tick, tick - SnapshotBuilder.OBSERVE);
            var prev = WorldTape.at(e, tick, f.tick - 3);
            double dt = Math.max(1, f.tick - prev.tick);
            Snapshot.EnemyView v = new Snapshot.EnemyView();
            v.id = e.getId();
            v.visible = true;
            v.pos = new Vec3(f.x, f.y, f.z);
            v.eye = new Vec3(f.x, f.y + f.eyeHeight, f.z);
            v.estVel = new Vec3((f.x - prev.x) / dt, (f.y - prev.y) / dt, (f.z - prev.z) / dt);
            v.dist = v.pos.sub(me).length();
            v.dy = f.y - p.getY();
            v.raising = f.raising;
            v.blocking = f.blocking;
            f.appearance(v);
            v.inReach = Sight.inReachSeen(p, e, io.github.noncontextual.playerecho.brain.core.Range.MELEE_REACH);
            v.crosshair = v.inReach && Sight.aimsAt(p, e);
            m.others.add(v);
            Snapshot.EnemyView mem = new Snapshot.EnemyView();
            mem.id = v.id;
            mem.pos = v.pos;
            mem.eye = v.eye;
            mem.swingAgo = (int) tick;
            mem.lastMainClass = v.mainHandClass;
            seen.put(v.id, mem);
        }
        seen.values().removeIf(o -> tick - o.swingAgo > 60);
        if (lazy) m.alliesLater(() -> allies(p, target, m, hostile, sees));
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
