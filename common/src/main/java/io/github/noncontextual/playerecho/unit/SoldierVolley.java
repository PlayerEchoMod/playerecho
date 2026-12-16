package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.control.VolleyRisk;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import io.github.noncontextual.playerecho.input.InputSession;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import java.util.ArrayList;
import java.util.List;

import static io.github.noncontextual.playerecho.unit.BotUnit.vec;

/** Crossbow shot timing and friendly-fire admission. */
final class SoldierVolley {
    private final double allyRisk;
    private final Rng rng;
    private int volleyCooldown = 20;
    private int holdFire;
    private int volleySide;

    SoldierVolley(double allyRisk, Rng rng) {
        this.allyRisk = allyRisk;
        this.rng = rng;
    }

    void tick() {
        if (volleyCooldown > 0) volleyCooldown--;
        if (holdFire > 0) holdFire--;
    }

    boolean ready() { return volleyCooldown == 0 && holdFire == 0; }
    int cooldown() { return volleyCooldown; }
    int holdTicks() { return holdFire; }
    int side() { return volleySide; }
    void fired() { volleyCooldown = NullTuning.get().volleyCooldown; }

    /**
     * 齐射前看一眼自己人（非敌对的玩家）与自己：按支算爆点（命中目标 / 第一块方块 / 寿命到，R1126 H3 / H4，VolleyRisk.burstPoint），
     * 弹道旁的记 1、某一支爆点 BLAST 格内（自己人按开火时速度外推到爆炸 tick）的记 2、射手本人在爆点 BLAST 格内记 2，按 allyRisk^权重 决定这一发射不射
     * （docs/SKILLS.md §4.7 CrossbowVolley）。方块射线只在这里（真要开火的那一刻）做，每支一条；侧移候选不做射线
     */
    boolean canFire(ServerPlayer p, LivingEntity target, ItemStack bow, net.minecraft.world.phys.Vec3 at, int strafeDir) {
        net.minecraft.world.phys.Vec3 eye = p.getEyePosition();
        var load = bow.get(DataComponents.CHARGED_PROJECTILES);
        if (load == null || load.getItems().isEmpty()) return false;
        var projectiles = load.getItems();
        int count = projectiles.size();
        ItemStack rocket = projectiles.stream().filter(item -> item.is(net.minecraft.world.item.Items.FIREWORK_ROCKET)).findFirst().orElse(ItemStack.EMPTY);
        if (rocket.isEmpty()) return arrowShot(p, target, eye, at, count, strafeDir);
        var fw = rocket.get(DataComponents.FIREWORKS);
        int flight = fw == null ? 0 : fw.flightDuration();
        // R1126 H3
        net.minecraft.world.phys.Vec3 launch = eye.add(0, -0.15, 0);
        Vec3 start = vec(launch), dir = vec(p.getViewVector(1f)), up = vec(p.getUpVector(1f));
        List<Vec3> dirs = VolleyRisk.spread(dir, up, count);
        double reach = VolleyRisk.reach(flight);
        var world = p.level();
        var tb = target.getBoundingBox().move(target.position().subtract(target.xo, target.yo, target.zo).scale(eye.distanceTo(at) / VolleyRisk.SPEED));
        VolleyRisk.Box box = new VolleyRisk.Box(new Vec3(tb.minX, tb.minY, tb.minZ), new Vec3(tb.maxX, tb.maxY, tb.maxZ));
        List<VolleyRisk.Burst> bursts = new ArrayList<>(dirs.size());
        int cells0 = volleyCells;
        for (Vec3 d : dirs) bursts.add(VolleyRisk.burstPoint(start, d, box, flight, rocketBlockHit(world, launch, d, reach, p)));
        var span = p.getBoundingBox();
        double last = 0;
        for (VolleyRisk.Burst b : bursts) {
            Vec3 e = b.at(b.t1());
            span = span.minmax(new net.minecraft.world.phys.AABB(e.x(), e.y(), e.z(), e.x(), e.y(), e.z()));
            last = Math.max(last, b.t1());
        }
        List<Player> near = world.getEntitiesOfClass(Player.class, span.inflate(VolleyRisk.BLAST + ALLY_SPEED * last),
                e -> e != p && e != target && e.isAlive() && !e.isSpectator() && mate(p, e));
        List<VolleyRisk.Mover> allies = new ArrayList<>(near.size());
        for (Player e : near) allies.add(mover(e));
        int n = VolleyRisk.riskWeight(bursts, mover(p), allies, NullTuning.get().volleyLineClearance);
        boolean fire = n == 0 || rng.nextDouble() < VolleyRisk.fireChance(allyRisk, n);
        if (!fire) {
            holdFire = NullTuning.get().volleyHoldTicks;
            List<Vec3> centres = new ArrayList<>(near.size());
            for (Player e : near) centres.add(vec(e.getBoundingBox().getCenter()));
            Vec3 end = vec(at), side = vec(new net.minecraft.world.phys.Vec3(-(at.z - eye.z), 0, at.x - eye.x).normalize().scale(3)), from = vec(eye);
            int left = VolleyRisk.riskWeight(from.add(side), end, centres, NullTuning.get().volleyLineClearance, count, true);
            int right = VolleyRisk.riskWeight(from.sub(side), end, centres, NullTuning.get().volleyLineClearance, count, true);
            volleySide = left == right ? strafeDir : left < right ? 1 : -1;
        }
        volleyChecks++;
        StringBuilder bs = new StringBuilder();
        for (VolleyRisk.Burst b : bursts) {
            Vec3 e = b.at(b.t0());
            bs.append(String.format(java.util.Locale.ROOT, " %.1f,%.1f,%.1f@%.0f-%.0f%s", e.x(), e.y(), e.z(), b.t0(), b.t1(), b.hit() ? "hit" : ""));
        }
        for (VolleyRisk.Mover m : allies) bs.append(String.format(java.util.Locale.ROOT, " ally %.1f,%.1f,%.1f v %.2f,%.2f,%.2f", m.pos().x(), m.pos().y(), m.pos().z(), m.vel().x(), m.vel().y(), m.vel().z()));
        volleyLast = String.format(java.util.Locale.ROOT, "weight=%d tolerance=%.2f near=%d self=%s bursts%s -> %s", n, allyRisk, near.size(), vec(p.position()), bs, fire ? "fire" : "hold");
        if (InputSession.debug) ModLog.LOG.info("[volley] {} rays={} cells={} {}", p.getName().getString(), dirs.size(), volleyCells - cells0, volleyLast);
        return fire;
    }

    /** 箭（不炸）：弹道旁的自己人记 1，弹道只算到目标 */
    private boolean arrowShot(ServerPlayer p, LivingEntity target, net.minecraft.world.phys.Vec3 eye, net.minecraft.world.phys.Vec3 at, int count, int strafeDir) {
        List<Player> near = p.level().getEntitiesOfClass(Player.class, p.getBoundingBox().inflate(eye.distanceTo(at) + VolleyRisk.BLAST),
                e -> e != p && e != target && e.isAlive() && !e.isSpectator() && mate(p, e));
        List<Vec3> allies = new ArrayList<>(near.size());
        for (Player e : near) allies.add(vec(e.getBoundingBox().getCenter()));
        Vec3 start = vec(eye), end = vec(at);
        int n = VolleyRisk.riskWeight(start, end, allies, NullTuning.get().volleyLineClearance, count, false);
        if (n > 0) {
            holdFire = NullTuning.get().volleyHoldTicks;
            Vec3 side = vec(new net.minecraft.world.phys.Vec3(-(at.z - eye.z), 0, at.x - eye.x).normalize().scale(3));
            int left = VolleyRisk.riskWeight(start.add(side), end, allies, NullTuning.get().volleyLineClearance, count, false);
            int right = VolleyRisk.riskWeight(start.sub(side), end, allies, NullTuning.get().volleyLineClearance, count, false);
            volleySide = left == right ? strafeDir : left < right ? 1 : -1;
        }
        if (InputSession.debug && n > 0) ModLog.LOG.info("[volley] {} allies={} tolerance={} -> hold", p.getName().getString(), n, String.format("%.2f", allyRisk));
        return n == 0;
    }

    /** 要避开的人：不是敌人的（关系里自己人压过表，记分板同队即自己人，relations_1207 §2；12-03 A/B 镜像混战） */
    private static boolean mate(ServerPlayer p, Player e) {
        return !MaceKit.isEnemy(p, e);
    }

    /** 自己人外推的速度上限（格 / tick，疾跑跳约 0.32）：只用来圈查自己人的范围 */
    private static final double ALLY_SPEED = 0.4;

    /** 位置（脚）与上一 tick 的位移（真人玩家服务端没有可靠的 deltaMovement，按位置差） */
    private static VolleyRisk.Mover mover(Entity e) {
        return new VolleyRisk.Mover(vec(e.position()), new Vec3(e.getX() - e.xo, e.getY() - e.yo, e.getZ() - e.zo));
    }

    /** 诊断（GameTest / C2 读数）：takeShot 做过的烟花判断次数、射线数、访问格数 */
    int volleyChecks, volleyRays, volleyCells;
    String volleyLast = "-";

    /**
     * R1126 H3：烟花从 from 沿 dir 最远飞 len 格，碰到的第一块方块的距离（同原版弹射物 COLLIDER、不看液体）；没有为 +∞。
     * 只在开火那一刻调；进了没加载的区块就停（不加载区块）
     */
    private double rocketBlockHit(net.minecraft.server.level.ServerLevel w, net.minecraft.world.phys.Vec3 from, Vec3 dir, double len, Entity shooter) {
        net.minecraft.world.phys.Vec3 to = from.add(dir.x() * len, dir.y() * len, dir.z() * len);
        var cc = new net.minecraft.world.level.ClipContext(from, to, net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, shooter);
        int[] cells = {0};
        double d = net.minecraft.world.level.BlockGetter.traverseBlocks(from, to, cc, (c, pos) -> {
            cells[0]++;
            if (!w.hasChunkAt(pos)) return Double.POSITIVE_INFINITY;
            var st = w.getBlockState(pos);
            var hit = w.clipWithInteractionOverride(from, to, pos, c.getBlockShape(st, w, pos), st);
            return hit == null ? null : hit.getLocation().distanceTo(from);
        }, c -> Double.POSITIVE_INFINITY);
        volleyRays++;
        volleyCells += cells[0];
        if (io.github.noncontextual.playerecho.brain.core.Prof.profile) {
            io.github.noncontextual.playerecho.brain.core.Prof.count("volley:rays", 1);
            io.github.noncontextual.playerecho.brain.core.Prof.count("volley:cells", cells[0]);
        }
        return d;
    }
}
