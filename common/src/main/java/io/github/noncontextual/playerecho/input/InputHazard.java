package io.github.noncontextual.playerecho.input;

import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.data.NavParams;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import io.github.noncontextual.playerecho.brain.mech.Lean;

/**
 * 按键层的前方危险判定（hazardAhead / avoidAhead / sweepKeys）：原在 Navigator，arch_split_0806 §2.4 第 1 步移出，
 * BotInput 与 Navigator 都依赖它，不再互相依赖。只读 static P 与 BotInput 的每 tick 标志，无实例状态
 */
public final class InputHazard {
    /** 当前注册表的调参（reload 后跟着换，AG1128 R6） */
    private static NavParams P() {
        return NullTuning.get().nav;
    }

    private InputHazard() {
    }

    /** 朝 (dx, dz) 前方 0.6 格的脚 / 头那两格是危险格（岩浆、火、营火、仙人掌、浆果丛、细雪、凋灵玫瑰、岩浆块） */
    public static boolean avoidAhead(ServerPlayer p, double dx, double dz) {
        double len = Math.hypot(dx, dz);
        if (len < 1e-6) return false;
        int bx = Mth.floor(p.getX() + dx / len * 0.6), bz = Mth.floor(p.getZ() + dz / len * 0.6), y = Mth.floor(p.getY() + 0.01);
        McBlockGrid g = new McBlockGrid(p, pos -> false, false);
        return Cell.has(g.cell(bx, y, bz) | g.cell(bx, y + 1, bz) | g.cell(bx, y - 1, bz), Cell.AVOID);
    }

    /**
     * 身体扫掠（AC-IDLE-11）：本 tick 想按 (fwd, str)，返回按原版地面运动预测不会让碰撞箱擦进危险格的键（BodySweep 打包格式）；
     * leg = FREE 时按宿主写的 guard.holdY 另算落差的回程代价（melee_edge_1207 §2.2–2.3）
     */
    static int sweepKeys(ServerPlayer p, BotInput in, int fwd, int str) {
        double k = 1;
        if (p.isUsingItem()) k *= p.getUseItem().getOrDefault(net.minecraft.core.component.DataComponents.USE_EFFECTS,
                net.minecraft.world.item.component.UseEffects.DEFAULT).speedMultiplier();
        if (p.isCrouching() || p.isVisuallyCrawling()) k *= p.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.SNEAKING_SPEED);
        Vec3 v = p.getDeltaMovement();
        double holdY = in.leg == LedgeGuard.Leg.FREE ? in.guard.holdY : Double.NaN;
        McBlockGrid g = EdgeYield.probeGrid(p);
        int keys;
        try {
            keys = io.github.noncontextual.playerecho.brain.control.nav.BodySweep.filter(g, p.getX(), p.getY(), p.getZ(), v.x, v.z, p.getYRot(), in.sprinting.client(), k, fwd, str,
                    holdY, P().maxFallWater());
        } finally {
            if (Lean.INPUT) g.memoClose();
        }
        if (InputSession.debug && !Double.isNaN(holdY) && keys != io.github.noncontextual.playerecho.brain.control.nav.BodySweep.pack(fwd, str))
            io.github.noncontextual.playerecho.brain.core.ModLog.LOG.info("[ledge] step cost {} keys {}/{} -> {} holdY {} at {}", p.getName().getString(), fwd, str, keys, holdY, p.position());
        return keys;
    }

    /**
     * 按键方向 (dx, dz)：前方约 0.6 格的脚 / 头格是传送门 / 危险格，或这组键会把人带下边缘（往下超过 maxFall，跟着困住时的跳下路径时放宽到
     * BotInput.fallLimit）时返回 true（docs/NAVIGATION.md §9）。悬崖按碰撞箱判支撑（EdgeSupport，AC-EDGE-1）：碰撞箱沿按键方向前推
     * 0.9 格还要有一角压在可站的列上；按住潜行且已是潜行姿态时前推 0.35（原版潜行不走下边缘）。0.7.8 的两处漏洞（前方仍是本格就放行、
     * 人在空中不判）去掉：垫高跳 / 原地跳刚离地（摔落距离 &lt; 1）时同样判，已经在下落的不管（空中往水里挪、往回拉都要能按）。
     * 身体已碰到传送门时前方的门格不拦（站在门里的兵能往门外走）。
     */
    public static boolean hazardAhead(ServerPlayer p, double dx, double dz) {
        return hazardAhead(p, dx, dz, false);
    }

    /** Only the aim precheck may defer a real final Drop to the mandatory consequence check. */
    public static boolean hazardAhead(ServerPlayer p, double dx, double dz, boolean checkedDrop) {
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 1e-6) return false;
        int bx = Mth.floor(p.getX() + dx / len * 0.6), bz = Mth.floor(p.getZ() + dz / len * 0.6);
        int y = Mth.floor(p.getY() + 0.01);
        McBlockGrid g = EdgeYield.probeGrid(p);
        try {
            return hazardAhead(p, g, bx, y, bz, dx, dz, len, checkedDrop);
        } finally {
            if (Lean.INPUT) g.memoClose();
        }
    }

    private static boolean hazardAhead(ServerPlayer p, McBlockGrid g, int bx, int y, int bz, double dx, double dz, double len, boolean checkedDrop) {
        // 已经泡在岩浆里：前面还是岩浆也不拦（要先出去；群友 11-13「泡岩浆里会卡住」——Navigator.lavaEscape 按的前进键以前在这里被吞掉，兵只会原地上下浮）
        if (p.isInLava()) return false;
        if (bx != p.getBlockX() || bz != p.getBlockZ()) {
            int bad = inPortal(g, p) ? Cell.AVOID : Cell.AVOID | Cell.PORTAL;
            if (Cell.has(g.cell(bx, y, bz), bad) || Cell.has(g.cell(bx, y + 1, bz), bad)) return true;
        }
        BotInput bi = BotInput.of(p);
        boolean sneaking = bi.sneak && p.isCrouching();
        // 搭路时潜行着往边上挪（姿势已生效）：原版潜行不会走下边缘，悬崖不拦
        // 边缘作业（搭路潜行着往边上挪、连续倒退搭路）与跳坑助跑是声明过的本意（BotInput.leg，ledge_guard §2），悬崖不拦
        if (p.isInWater() || p.onClimbable() || bi.leg == LedgeGuard.Leg.EDGE_WORK && (sneaking || bi.bridgeRun) || bi.leaping() || bi.hopLaunch) return false;
        // 空中：只管刚起跳的小跳（垫高跳、原地跳、走路跳——脚下这一列 2 格内有地面）；已经在下落、或风弹 / 击飞到高处的不管（空中往水里挪、往回拉都要能按）
        // 竖直速度 > 0.6（原版起跳 0.42，垫高跳同）是风弹 / 风爆弹起：贴边起飞的头 1–2 tick 脚下 2 格内还有地，原来照拦、风弹跳 / 逃生起跳的方向键被吞（审计 D8）
        if (!p.onGround() && (p.fallDistance >= 1.0 || p.getDeltaMovement().y > 0.6 || !groundBelow(g, p.getBlockX(), y, p.getBlockZ(), 2))) return false;
        int maxFall = (bi.climbTrip || bi.lastClimbTrip ? 1 : Math.max(P().maxFall(), bi.fallLimit)) + (p.onGround() ? 0 : 1);
        boolean cliff = io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.cliffAhead(g, p.getX(), y, p.getZ(), dx / len, dz / len,
                sneaking ? io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.AHEAD_SNEAK : io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.AHEAD,
                maxFall, P().maxFallWater());
        if (cliff && checkedDrop) {
            bi.guard.deferredDrop = true;
            return false;
        }
        return cliff;
    }

    /** 碰撞箱碰到的格（脚、头两层）里有传送门（Navigator.leavePortal 也用） */
    public static boolean inPortal(McBlockGrid g, ServerPlayer p) {
        var b = p.getBoundingBox();
        int y = Mth.floor(p.getY() + 0.01);
        for (int bx = Mth.floor(b.minX); bx <= Mth.floor(b.maxX); bx++) {
            for (int bz = Mth.floor(b.minZ); bz <= Mth.floor(b.maxZ); bz++) {
                if (Cell.has(g.cell(bx, y, bz) | g.cell(bx, y + 1, bz), Cell.PORTAL)) return true;
            }
        }
        return false;
    }

    /** (x, y, z) 这一列往下 depth 格内（含 y）有能站的面 */
    private static boolean groundBelow(McBlockGrid g, int x, int y, int z, int depth) {
        for (int k = 0; k <= depth; k++) if (Moves.standable(g, x, y - k, z)) return true;
        return false;
    }
}
