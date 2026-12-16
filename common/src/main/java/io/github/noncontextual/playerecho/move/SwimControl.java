package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.platform.Hooks;
import io.github.noncontextual.playerecho.brain.control.nav.AirBudget;
import io.github.noncontextual.playerecho.brain.control.nav.BodySweep;
import io.github.noncontextual.playerecho.brain.control.nav.FluidSearchBudget;
import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch;
import io.github.noncontextual.playerecho.brain.control.nav.NavProf;
import io.github.noncontextual.playerecho.brain.control.nav.Swim;
import io.github.noncontextual.playerecho.brain.control.nav.SwimSteer;
import io.github.noncontextual.playerecho.brain.control.nav.SwimSurface;
import io.github.noncontextual.playerecho.brain.control.nav.WaterExit;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.component.UseEffects;
import net.minecraft.world.phys.Vec3;


/**
 * 游泳驾驶（docs/design/swimming.md §A、§C）：每兵一份，挂在 Navigator 上。兵在深水里赶路时代替步态走位：
 * 疾跑 + 前进进潜泳姿态，偏航朝要去的点、俯仰按竖直差（SwimSteer，同鞘翅「把身体对准」）；气由 AirBudget 管——
 * 气不够游到换气处 + 余量就先去换气（压过赶路），要进一段换不了气的水下路之前先在水面补够。
 * 只用原版客户端能发的输入（前进 / 疾跑 / 跳 / 潜行 / 视角），潜泳姿态由服务端 Entity.updateSwimming 按疾跑标志自己判。
 */
public final class SwimControl {
    /** 档（tier.swim，0–3） */
    private int tier = 3;
    /** 正在换气（滞回：AirBudget.refilled 才停） */
    private boolean breathing;
    /** 这次换气边换边往前漂（气不够时浮上去换、前面不是盖着的水）；潜下去之前的补气、出水子目标的换气处原地不动 */
    private boolean breathMove;
    /** 这一次换气要补到够多长的一段水下路（tick） */
    private double breathFor;
    /** 正在出水上岸（交回步态）：出水或目标回到水里才清 */
    private boolean exiting;
    /** 上一 tick 由本驾驶接管（换回步态时松一 tick 前进键停掉疾跑游泳） */
    private boolean drove;
    private final SwimSteer.Out out = new SwimSteer.Out();

    /** GameTest / 诊断：疾跑游泳的 tick、漂着划的 tick、为换气上浮的次数、潜下去之前补气的次数、换气中的 tick */
    public int swimTicks, floatTicks, surfacings, topUps, breathTicks;
    /** 兵受到溺水伤害的次数（全服，AFTER_DAMAGE；必须一直是 0） */
    public static int drownEvents;

    /** 深水的判据（swimming.md §A）：游泳姿态出水以后、目标是近处的岸时交回步态走（原版漂浮出水），这么近以内算近 */
    static final double EXIT_R = 2.5;

    public void tier(int t) {
        tier = Math.max(0, Math.min(3, t));
    }

    public int tier() {
        return tier;
    }

    Swim.Tier spec() {
        return Swim.tier(tier);
    }

    public static void register() {
        Hooks.AFTER_DAMAGE.register((e, src, base, taken, blocked) -> {
            if (!(e instanceof ServerPlayer p) || !src.is(DamageTypes.DROWN) || BotInput.active(p) == null) return;
            drownEvents++;
            NavProf.note("nav:swim:drown");
            if (InputSession.debug) ModLog.LOG.info("[swim] {} took drowning damage air={} at {}", p.getName().getString(), p.getAirSupply(), p.position());
        });
    }

    /** 原版客户端 canSprint（不看水）：没失明、饱食度 &gt; 6 或可飞行 */
    static boolean canSprint(ServerPlayer p) {
        return !p.hasEffect(MobEffects.BLINDNESS) && (p.getFoodData().hasEnoughFood() || p.getAbilities().mayfly);
    }

    static double oxygen(ServerPlayer p) {
        return p.getAttributeValue(Attributes.OXYGEN_BONUS);
    }

    /** 这一 tick 规划用的能力（BlockGrid.swim）；开关关为 null（W1 原样） */
    Swim.Caps caps(ServerPlayer p) {
        if (!Swim.ON) return null;
        Swim.Tier t = spec();
        boolean sprint = t.sprintSwim() && canSprint(p);
        double bonus = oxygen(p);
        return new Swim.Caps(t.dive() && sprint, AirBudget.planBudget(p.getMaxAirSupply(), bonus, t.margin()),
                AirBudget.startWet(p.getAirSupply(), p.getMaxAirSupply(), bonus), sprint ? Swim.SPRINT_SWIM : Moves.SWIM);
    }

    /** 身体在水里靠什么撑着：DRY 没碰水；BOTTOM 站在底上（或碰撞箱下有一列站上去眼睛在水外）；FLOAT 漂在水面、脚下没有这样的底；UNDER 潜泳或眼睛在水下 */
    public enum Support { DRY, BOTTOM, FLOAT, UNDER }

    /**
     * 支撑状态（出水接管、垫柱、游泳驾驶、下潜按潜行共用；每一列的深浅按 route/WaterDepth.of）。按碰撞箱盖到的每一列判，不只看身体中心那一列：
     * 一格深的池底有两格深的坑时，中心越过坑沿、碰撞箱还压在沿上（站着或在浅水里跳起来）是站底，不是漂；
     * 原来只看中心那一列，判成深水交给游泳驾驶，驾驶为下潜按潜行，原版潜行在地上卡边（作者 11-19「水里一格深不要在方块边缘蹲下」）
     */
    public static Support support(McBlockGrid g, ServerPlayer p) {
        if (!p.isInWater()) return Support.DRY;
        if (p.isSwimming() || p.isUnderWater()) return Support.UNDER;
        if (p.onGround()) return Support.BOTTOM;
        var b = p.getBoundingBox();
        int y = Mth.floor(p.getY() + 0.01);
        for (int x = Mth.floor(b.minX + 1e-4); x <= Mth.floor(b.maxX - 1e-4); x++)
            for (int z = Mth.floor(b.minZ + 1e-4); z <= Mth.floor(b.maxZ - 1e-4); z++)
                if (standsOut(g, x, y, z)) return Support.BOTTOM;
        return Support.FLOAT;
    }

    /**
     * 脚在 y 那一层时这一列能站、站着眼睛在水外：脚那格不是游泳格（底在脚这层或更高），或底就在脚下一格、再上一格（站着时眼睛那格）不是水。
     * 一格深池底上的单格两格深坑：坑底那一格站着眼睛在水下，不算（原来只看「脚那格和下面一格都是水」，兵浮到坑里眼睛刚出水就判成浅水交回步态，
     * 步态不管，兵又沉下去，在坑里上下漂几百 tick 出不来）
     */
    static boolean standsOut(McBlockGrid g, int x, int y, int z) {
        var d = io.github.noncontextual.playerecho.brain.control.route.WaterDepth.of(g, x, y, z);
        return d == io.github.noncontextual.playerecho.brain.control.route.WaterDepth.Depth.DRY || d == io.github.noncontextual.playerecho.brain.control.route.WaterDepth.Depth.SHALLOW;
    }

    /** 脚在深水里（漂着或潜着，浅水里原版不能疾跑） */
    static boolean deep(McBlockGrid g, ServerPlayer p) {
        Support s = support(g, p);
        return s == Support.FLOAT || s == Support.UNDER;
    }

    /**
     * 往上到能换气还有几格：眼睛已出水 0；碰撞箱盖到的每一列从眼睛那格往上都是水、第一个不是水的格头能进时为最多的那列的水格数；
     * 有一列被挡着（天花板、冰、睡莲）或 12 格内没出水为 −1（water_exit.md §3：原来只看眼睛那一列，睡莲盖住半个身子时以为头顶开着，
     * 按住跳顶在睡莲下面、松掉移动键，补不上气也走不开）
     */
    static int upToAir(McBlockGrid g, ServerPlayer p) {
        if (!p.isUnderWater()) return 0;
        var b = p.getBoundingBox();
        return WaterExit.upToAir(g, Mth.floor(b.minX + 1e-4), Mth.floor(b.maxX - 1e-4), Mth.floor(p.getEyeY()),
                Mth.floor(b.minZ + 1e-4), Mth.floor(b.maxZ - 1e-4));
    }

    // ---------------- 往上出不了水时：游去最近的能换气处（water_exit.md §3） ----------------

    /** 最近能换气处的路（WaterExit.plan 的 AIR，不看规划的气预算）与它的 tick；重找间隔、半径、节点上限 */
    private long[] escape;
    private long escapeAt = FluidSearchBudget.NEVER;
    private double escapeTicks = Double.POSITIVE_INFINITY;
    /** R1126 L3b H9：换气处是半中间旁边的干地时它的站点（到了那一列走上去，不往上浮）；否则 null */
    private Vec3 escapeOut;
    static final int ESCAPE_R = 16, ESCAPE_CAP = 512;
    /** 按住跳往上这么多 tick 眼睛还没往上走 0.3 格：当作头顶挡着（格分类看不出的碰撞） */
    static final int PIN_TICKS = 12;
    /** GameTest / 诊断：游去换气处的 tick 数 */
    int escapeTicksUsed;

    /** 这一 tick 按哪种身体判水格：会疾跑游泳的潜水档按潜泳姿态（一格高），否则按站着漂（两格高） */
    boolean diverNow(ServerPlayer p) {
        return Swim.ON && spec().dive() && canSprint(p);
    }

    /** water_exit.md §9 */
    private long[] escapeRoute(McBlockGrid g, ServerPlayer p, int now) {
        if (!FluidSearchBudget.SERVER.acquire(p.getUUID(), now, escapeAt)) return escape;
        escapeAt = now;
        boolean diver = diverNow(p);
        long s = WaterExit.start(g, diver, p.getBlockX(), p.getY(), p.getBlockZ());
        escape = null;
        escapeTicks = Double.POSITIVE_INFINITY;
        escapeOut = null;
        if (s == WaterExit.NO) return null;
        int x = Moves.unpackX(s), y = Moves.unpackY(s), z = Moves.unpackZ(s);
        WaterExit.Exit e = WaterExit.plan(g, x, y, z, x, y, z, new WaterExit.Caps(diver, diver ? Swim.SPRINT_SWIM : Moves.SWIM, 0, 0, 0, false), ESCAPE_R, ESCAPE_CAP);
        if (e == null || e.kind() != WaterExit.Kind.AIR) {
            // 脚这一列本身能换气、只是碰撞箱还伸在旁边盖着的那一列下面（贴着洞口边、睡莲边）：挪到这一列中间
            if (!WaterExit.breathable(g, x, y, z)) return null;
            escape = new long[]{s};
            escapeTicks = 1;
            return escape;
        }
        escape = e.route();
        escapeTicks = e.score();
        long ap = e.approach();
        if (e.x() != Moves.unpackX(ap) || e.z() != Moves.unpackZ(ap)) escapeOut = new Vec3(e.x() + 0.5, e.y(), e.z() + 0.5);
        NavProf.note("nav:swim:escapePlan");
        return escape;
    }

    /** 路上往前看：兵到它一路都是游泳格的、最远的那一格（至多 4 格）的脚点；route 为空返回 null */
    static Vec3 routeAim(McBlockGrid g, ServerPlayer p, long[] route) {
        if (route == null || route.length == 0) return null;
        int near = 0;
        double nd = Double.MAX_VALUE;
        for (int i = 0; i < route.length; i++) {
            double d = sq(Moves.unpackX(route[i]) + 0.5 - p.getX()) + sq(Moves.unpackY(route[i]) - p.getY()) + sq(Moves.unpackZ(route[i]) + 0.5 - p.getZ());
            if (d < nd) {
                nd = d;
                near = i;
            }
        }
        Vec3 from = p.position().add(0, 0.3, 0);
        for (int j = Math.min(route.length - 1, near + 4); j > near; j--) {
            Vec3 at = new Vec3(Moves.unpackX(route[j]) + 0.5, Moves.unpackY(route[j]) + 0.15, Moves.unpackZ(route[j]) + 0.5);
            if (j == near + 1 || swimLine(g, from, at.add(0, 0.3, 0))) return at;
        }
        long r = route[near];
        return new Vec3(Moves.unpackX(r) + 0.5, Moves.unpackY(r) + SWIM_AIM_Y, Moves.unpackZ(r) + 0.5);
    }

    private static double sq(double v) {
        return v * v;
    }

    /** a 到 b 的直线（每 0.5 格取一点）都在游泳格里 */
    static boolean swimLine(McBlockGrid g, Vec3 a, Vec3 b) {
        double len = a.distanceTo(b);
        int n = Math.max(1, (int) Math.ceil(len / 0.5));
        for (int i = 1; i <= n; i++) {
            Vec3 q = a.lerp(b, (double) i / n);
            if (!SwimSurface.swimCell(g, Mth.floor(q.x), Mth.floor(q.y), Mth.floor(q.z))) return false;
        }
        return true;
    }

    /** water_exit.md §1 */
    void breathe(double need) {
        if (breathing) return;
        breathing = true;
        breathMove = false;
        breathFor = need;
        surfacings++;
    }

    boolean breathing() {
        return breathing;
    }

    /** BF1127 #87 */
    void breathEnough() {
        breathing = false;
    }

    /** 脚比这一串游泳格的顶（水面）低 0.6 格以上：潜在水下，不是贴着水面游 */
    static boolean belowSurface(McBlockGrid g, ServerPlayer p) {
        int x = p.getBlockX(), y = Mth.floor(p.getY() + 0.01), z = p.getBlockZ();
        if (!SwimSurface.swimCell(g, x, y, z)) return false;
        return p.getY() < SwimSurface.runTop(g, x, y, z) - 0.6;
    }

    /** 平着游时值得先按潜行沉下去开疾跑的水面长度（格） */
    static final double DIP_RUN = 4;

    /** 朝 (dx, dz) 方向 run 格内（每 0.8 格取一点）脚那层都是游泳格 */
    static boolean waterAhead(McBlockGrid g, ServerPlayer p, double dx, double dz, double run) {
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 1e-6) return false;
        int y = Mth.floor(p.getY() + 0.01);
        for (double d = 0.8; d <= run + 1e-9; d += 0.8) {
            if (!SwimSurface.swimCell(g, Mth.floor(p.getX() + dx / len * d), y, Mth.floor(p.getZ() + dz / len * d))) return false;
        }
        return true;
    }

    /** 面朝 yaw 前面 0.8 格那一列，脚那格或上一格不能站进去（墙，不是水面上的薄顶） */
    static boolean wallAhead(McBlockGrid g, ServerPlayer p, float yaw) {
        double r = Math.toRadians(yaw);
        int x = Mth.floor(p.getX() - Math.sin(r) * 0.8), z = Mth.floor(p.getZ() + Math.cos(r) * 0.8), y = Mth.floor(p.getY() + 0.01);
        return !Cell.feet(g.cell(x, y, z)) || !Cell.feet(g.cell(x, y + 1, z));
    }

    /** 朝 (dx, dz) 方向 EXIT_R 内（每 0.8 格取一点）脚那层有不是游泳格的格 */
    static boolean bankAhead(McBlockGrid g, ServerPlayer p, double dx, double dz) {
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 1e-6) return false;
        int y = Mth.floor(p.getY() + 0.01);
        for (double d = 0.8; d <= EXIT_R + 1e-9; d += 0.8) {
            int x = Mth.floor(p.getX() + dx / len * d), z = Mth.floor(p.getZ() + dz / len * d);
            if (!SwimSurface.swimCell(g, x, y, z)) return true;
        }
        return false;
    }

    /** 往上游一格要的 tick：走 Primitives.SWIM_UP 单一事实源 */

    /**
     * Navigator.stride 的水里分支：兵在深水里、档能疾跑游泳、目标不是近处的岸 → 游泳驾驶朝 to（脚的目标点）去，返回 true；否则 false，调用方照旧走 / 漂。
     * aheadCovered = 前面紧接着的一段换不了气的水下路要多少 tick（跟路时从路上数，没有为 0）；toAirAlong = 现在在水下时沿路到下一个能换气处多少 tick（不知道为 +∞）
     */
    public boolean drive(McBlockGrid g, ServerPlayer p, Vec3 to, double aheadCovered, double toAirAlong, int now) {
        if (!Swim.ON || p.isPassenger() || p.isFallFlying() || !p.isInWater()) {
            exiting = false;
            return false;
        }
        Swim.Tier t = spec();
        Support body = support(g, p);
        if (!t.sprintSwim() || body != Support.FLOAT && body != Support.UNDER) return false;
        double dx = to.x - p.getX(), dz = to.z - p.getZ();
        int tx = Mth.floor(to.x), ty = Mth.floor(to.y + 0.01), tz = Mth.floor(to.z);
        // 出水上岸：目标格不是水、水平 EXIT_R 以内 → 交回步态（原版漂浮出水：贴岸前进 + 跳，resetVerticalVelocityInFluid 的 0.3 出水加速）
        // 目标在岸上时，正前方 EXIT_R 内脚那层已经不是水（岸、墙）也交回步态：游泳姿态贴着水底撞岸出不去（11-12 第一次跑：
        // 直线目的地在对岸远处，兵潜到运河底朝它游、顶在岸壁下 50 tick）
        // 交回以后一直交回到出水（或目标又回到水里）：不在步态与驾驶之间来回切（来回切时 SwimRule 一会儿按跳一会儿不按，
        // 每切一次还松一 tick 前进键：11-12 运河出水慢了 40 tick）
        boolean landTarget = !Cell.has(g.cell(tx, ty, tz), Cell.WATER);
        if (!landTarget) exiting = false;
        boolean bank = landTarget && bankAhead(g, p, dx, dz), below = landTarget && belowSurface(g, p);
        if (landTarget && (exiting || !below && (bank || dx * dx + dz * dz <= EXIT_R * EXIT_R))) {
            exiting = true;
            return false;
        }
        // 不能疾跑（饱食度 ≤ 6、失明、在用挡疾跑的物品）：交回步态，SwimRule 照旧按跳浮着（= W1）
        boolean blocked = p.isUsingItem() && !p.getUseItem().getOrDefault(DataComponents.USE_EFFECTS, UseEffects.DEFAULT).canSprint();
        if (!canSprint(p) || blocked) return false;
        BotInput in = BotInput.of(p);
        boolean canSwim = true;
        // 气（§C）：一处判断，三种用法
        int air = p.getAirSupply(), up = upToAir(g, p);
        double bonus = oxygen(p), toAir = Math.min(up >= 0 ? up * io.github.noncontextual.playerecho.brain.control.route.Primitives.SWIM_UP + 2 : Double.POSITIVE_INFINITY, toAirAlong);
        if (breathing) {
            if (AirBudget.refilled(air, p.getMaxAirSupply(), bonus, t.margin(), breathFor)) breathing = false;
        } else if (up >= 0 && p.isUnderWater() && AirBudget.mustSurface(air, bonus, t.margin(), toAir)) {
            // 头顶挡着时不算换气：只能照路往前（规划保证这一段的气够），见下
            breathing = true;
            breathFor = aheadCovered;
            breathMove = aheadCovered <= 0;
            surfacings++;
            NavProf.note("nav:swim:surfaceForAir");
        } else if (aheadCovered > 0 && up >= 0 && up <= 1 && AirBudget.topUp(air, p.getMaxAirSupply(), bonus, t.margin(), aheadCovered)) {
            breathing = true;
            breathFor = aheadCovered;
            breathMove = false;
            topUps++;
            NavProf.note("nav:swim:topUp");
        }
        Vec3 aim = to;
        // 头顶挡着、气只够游到最近的换气处：不再「照路往前」，游去最近的能换气处（「规划保证这段的气」在被推离路、被打下水、不按计划进来时不成立）
        if (!breathing && up < 0 && p.isUnderWater()) {
            long[] r = escapeRoute(g, p, now);
            if (r != null && escapeTicks < toAirAlong && AirBudget.mustSurface(air, bonus, t.margin(), escapeTicks)) {
                Vec3 esc = routeAim(g, p, r);
                if (esc != null) {
                    aim = esc;
                    in.swimEscapeAim = esc;
                    escapeTicksUsed++;
                    NavProf.note("nav:swim:escape");
                }
            }
        }
        // 岸就在前面、自己还在水下：先疾跑游泳陡着往上游到水面（往岸的方向 1.5 格的水面点），到了水面再交回步态出水
        if (bank && below && in.swimEscapeAim == null) {
            double len = Math.sqrt(dx * dx + dz * dz);
            int top = SwimSurface.runTop(g, p.getBlockX(), Mth.floor(p.getY() + 0.01), p.getBlockZ());
            aim = new Vec3(p.getX() + dx / len * 1.5, top + 0.15, p.getZ() + dz / len * 1.5);
        }
        in.swimSurfacing = breathing && up >= 0;
        if (in.swimSurfacing) {
            breathTicks++;
            if (breathMove && dx * dx + dz * dz > 0.35 * 0.35) in.proposeSwimDrift(p, dx, dz);
        } else {
            // 头顶挡着时换气也只能照路往前（规划保证这一段的气够）
            SwimSteer.steer(p.getX(), p.getY(), p.getZ(), aim.x, aim.y, aim.z, canSwim, out);
            // 在水面漂着、眼睛露在水外、要往下去：原版开不了疾跑（canStartSprinting 不许 isPartlyTouchingWater），先按潜行沉下去。
            // 平着游时前面至少还有 DIP_RUN 格水才按（自己沉到眼睛没水要 20 tick 左右，按潜行约 3 tick）
            // 俯仰只在潜泳姿态里管上下；顶着墙开不了疾跑（原版撞墙停疾跑）就进不了潜泳姿态，要往上只能按跳（swimUpward），
            // 贴墙按跳浮到离沿 0.6 格内原版自己把人顶出水。一格深池底的单格坑里原来只低头 −80° 按疾跑 + 前进，兵在坑底顶着坑壁几百 tick 不动
            // 只在撞上的是身体下半截前面的墙时按跳（脚那格或上一格挡着）：顶着水面上睡莲这类薄顶时按跳会一直浮在顶下，沉下去才游得过去（11-20 full30 lily：一名兵在睡莲间的空格里漂 220 tick）
            if (out.mode == SwimSteer.Mode.SWIM && !p.isSwimming() && p.horizontalCollision && aim.y > p.getY() + 0.15 && wallAhead(g, p, out.yaw)) out.jump = true;
            if (out.mode == SwimSteer.Mode.SWIM && body == Support.FLOAT && (aim.y < p.getY() - 0.5 || waterAhead(g, p, dx, dz, DIP_RUN))) out.sneak = true;
            BotInput.proposeLook(p, "swim", out.yaw, out.pitch);
            in.proposeMove("swim", out.forward ? 1 : 0, 0);
            in.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SPRINT, "swim", out.sprint);
            in.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.JUMP, "swim", out.jump);
            in.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SNEAK, "swim", out.sneak);
            in.moveBy = "swim";
            if (!out.sprint && BotInput.clientSprinting(p)) in.proposeForward("swim", 0);
        }
        in.swimDriven = true;
        if (p.isSwimming()) swimTicks++;
        else floatTicks++;
        drove = true;
        if (io.github.noncontextual.playerecho.brain.core.Prof.profile) NavProf.note(p.isSwimming() ? "nav:swim:swimTick" : "nav:swim:floatTick");
        return true;
    }

    static final double CHASE_R = 24, CHASE_NEAR = 0.8;
    /** SHAFT1212 */
    static final int HOLD = 60;
    private int holdUntil = Integer.MIN_VALUE;

    /** SHAFT1212：兵在水里、要去的点在水下、两点之间整段是水：不经寻路直接朝它游 */
    public boolean chase(McBlockGrid g, ServerPlayer p, Vec3 to, int now) {
        if (!Swim.ON || p.isPassenger() || p.isFallFlying() || !p.isInWater() || to.distanceToSqr(p.position()) > CHASE_R * CHASE_R) return false;
        if (!SwimSurface.swimCell(g, Mth.floor(to.x), Mth.floor(to.y + 0.1) + 1, Mth.floor(to.z)) || !waterLine(g, p.getX(), p.getY() + 0.1, p.getZ(), to.x, to.y + 0.1, to.z)) return false;
        holdUntil = now + HOLD;
        double dx = to.x - p.getX(), dz = to.z - p.getZ();
        if (dx * dx + dz * dz < CHASE_NEAR * CHASE_NEAR && Math.abs(to.y - p.getY()) < 1) return false;
        if (drive(g, p, to, 0, Double.POSITIVE_INFINITY, now)) return true;
        SwimSteer.steer(p.getX(), p.getY(), p.getZ(), to.x, to.y, to.z, false, out);
        BotInput in = BotInput.of(p);
        BotInput.proposeLook(p, "swim", out.yaw, out.pitch);
        in.proposeMove("swim", out.forward ? 1 : 0, 0);
        in.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SPRINT, "swim", false);
        in.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.JUMP, "swim", out.jump);
        in.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SNEAK, "swim", to.y < p.getY() - SwimSteer.VERTICAL_DY && p.getAirSupply() > spec().margin());
        in.moveBy = "swim";
        floatTicks++;
        return true;
    }

    static boolean waterLine(McBlockGrid g, double x0, double y0, double z0, double x1, double y1, double z1) {
        double len = Math.sqrt((x1 - x0) * (x1 - x0) + (y1 - y0) * (y1 - y0) + (z1 - z0) * (z1 - z0));
        int n = Math.max(1, (int) Math.ceil(len / 0.25));
        for (int i = 0; i <= n; i++) {
            double t = (double) i / n;
            if (!SwimSurface.swimCell(g, Mth.floor(x0 + (x1 - x0) * t), Mth.floor(y0 + (y1 - y0) * t), Mth.floor(z0 + (z1 - z0) * t))) return false;
        }
        return true;
    }

    /** 换气反射：OFF / SURFACE = 头顶开着，松掉移动键往上换气（AirBudget.refilled 才停） / ESCAPE = 往上出不了水，游去最近的能换气处 */
    private enum Reflex { OFF, SURFACE, ESCAPE }

    private Reflex reflex = Reflex.OFF;
    /** 往上换气的起点 tick 与眼高（顶着东西出不去的判据）；ESCAPE 这一 tick 的瞄点 */
    private int upSince;
    private double upEye;
    private Vec3 escapeAim;

    private static java.util.function.Function<ServerPlayer, SwimControl> unitLookup;

    public static void wireUnitLookup(java.util.function.Function<ServerPlayer, SwimControl> lookup) {
        unitLookup = lookup;
    }

    /** water_exit.md §3、§9 */
    public static boolean prepareReflexLook(ServerPlayer p, BotInput in) {
        if (!Swim.ON) return false;
        SwimControl sc = unitLookup.apply(p);
        if (sc == null) return false;
        Vec3 a = in.swimEscapeAim;
        if (a == null) {
            if (!in.swimDriven && p.isUnderWater() && p.level().getServer().getTickCount() < sc.holdUntil && p.getAirSupply() > sc.spec().margin()) {
                in.swimDriven = true;
                return false;
            }
            if (in.swimDriven || !sc.reflex(p)) return false;
            if (sc.reflex == Reflex.ESCAPE) a = sc.escapeAim;
        }
        in.airRescuing = true;
        if (a == null) {
            in.swimSurfacing = true;
            return false;
        }
        boolean dive = sc.diverNow(p);
        SwimSteer.steer(p.getX(), p.getY(), p.getZ(), a.x, a.y, a.z, dive, sc.out);
        BotInput.proposeLook(p, "swim", sc.out.yaw, dive ? sc.out.pitch : 0);
        return true;
    }

    private boolean reflex(ServerPlayer p) {
        if (p.isPassenger() || !p.isInWater()) {
            reflex = Reflex.OFF;
            escape = null;
            escapeAt = FluidSearchBudget.NEVER;
            return false;
        }
        Swim.Tier t = spec();
        int air = p.getAirSupply(), now = p.level().getServer().getTickCount();
        double bonus = oxygen(p);
        boolean sub = p.isUnderWater();
        if (reflex != Reflex.OFF && AirBudget.refilled(air, p.getMaxAirSupply(), bonus, t.margin(), 0)) {
            reflex = Reflex.OFF;
            return false;
        }
        // 眼睛出了水：原地漂着回气（同原来）
        if (!sub) {
            if (reflex == Reflex.ESCAPE) reflex = Reflex.SURFACE;
            return reflex != Reflex.OFF;
        }
        McBlockGrid g = new McBlockGrid(p, pos -> false, false);
        int up = upToAir(g, p);
        if (reflex == Reflex.SURFACE) {
            if (p.getEyeY() > upEye + 0.3) {
                upSince = now;
                upEye = p.getEyeY();
            }
            if (up >= 0 && now - upSince < PIN_TICKS) return true;
            // 格分类说头顶开着、按住跳 PIN_TICKS 眼睛却没往上走：顶着格分类看不出的东西，横着游进旁边一列开着的
            if (up >= 0) {
                Vec3 side = sideways(g, p);
                NavProf.note("nav:swim:pinned");
                if (side == null) return true;
                reflex = Reflex.ESCAPE;
                escapeAim = side;
                sideUntil = now + PIN_TICKS;
                return true;
            }
            escapeAt = FluidSearchBudget.NEVER;
            escape = null;
            escapeAim = null;
            sideUntil = Integer.MIN_VALUE;
            reflex = Reflex.ESCAPE;
        }
        if (reflex == Reflex.ESCAPE && now < sideUntil) {
            if (p.getBlockX() == Mth.floor(escapeAim.x) && p.getBlockZ() == Mth.floor(escapeAim.z)) return surface(p, now);
            return true;
        }
        long[] r = null;
        if (reflex == Reflex.OFF && up >= 0) {
            double upT = up * io.github.noncontextual.playerecho.brain.control.route.Primitives.SWIM_UP + 2;
            if (!AirBudget.mustSurface(air, bonus, t.margin(), upT)) return false;
            // R1126 L3b H9
            r = escapeRoute(g, p, now);
            if (r == null || escapeOut == null || escapeTicks >= upT) return surface(p, now);
        }
        if (r == null) r = escapeRoute(g, p, now);
        if (r == null) {
            if (InputSession.debug && now % 20 == 0) ModLog.LOG.info("[swim] {} reflex: blocked overhead, no air within {} air={} up={}", p.getName().getString(), ESCAPE_R, air, up);
            return reflex != Reflex.OFF;
        }
        if (reflex == Reflex.OFF && !AirBudget.mustSurface(air, bonus, t.margin(), escapeTicks)) return false;
        if (reflex != Reflex.ESCAPE && InputSession.debug)
            ModLog.LOG.info("[swim] {} reflex escape: air={} up={} route={} ticks={}", p.getName().getString(), air, up, r.length, escapeTicks);
        Vec3 aim = routeAim(g, p, r);
        long last = r[r.length - 1];
        // 到了那一列（碰撞箱都在它里面、头顶全开）：往上换气
        if (up >= 0 && reflex == Reflex.ESCAPE && p.getBlockX() == Moves.unpackX(last) && p.getBlockZ() == Moves.unpackZ(last)) {
            if (escapeOut == null) return surface(p, now);
            aim = escapeOut;
        }
        if (reflex == Reflex.OFF) surfacings++;
        reflex = Reflex.ESCAPE;
        escapeAim = aim;
        escapeTicksUsed++;
        NavProf.note("nav:swim:escapeReflex");
        return true;
    }

    private int sideUntil = Integer.MIN_VALUE;

    /** 碰撞箱盖到的列以外、相邻 8 列里最近的一列：它在眼睛那一层是游泳格、往上能出水；没有为 null */
    private static Vec3 sideways(McBlockGrid g, ServerPlayer p) {
        int bx = p.getBlockX(), bz = p.getBlockZ(), ey = Mth.floor(p.getEyeY());
        var b = p.getBoundingBox();
        Vec3 best = null;
        double bd = Double.MAX_VALUE;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            int x = bx + dx, z = bz + dz;
            if (b.intersects(x, b.minY, z, x + 1, b.maxY, z + 1)) continue;
            if (!SwimSurface.swimCell(g, x, Mth.floor(p.getY() + 0.01), z) || WaterExit.upToAir(g, x, x, ey, z, z) < 0) continue;
            double d = sq(x + 0.5 - p.getX()) + sq(z + 0.5 - p.getZ());
            if (d < bd) {
                bd = d;
                best = new Vec3(x + 0.5, p.getY(), z + 0.5);
            }
        }
        return best;
    }

    private boolean surface(ServerPlayer p, int now) {
        if (reflex == Reflex.OFF) {
            surfacings++;
            NavProf.note("nav:swim:surfaceReflex");
            if (InputSession.debug) ModLog.LOG.info("[swim] {} reflex surface: air={} escape={} out={}", p.getName().getString(), p.getAirSupply(), escapeTicks, escapeOut);
        }
        reflex = Reflex.SURFACE;
        upSince = now;
        upEye = p.getEyeY();
        return true;
    }

    /** water_exit.md §9 */
    public static BotInput.SwimKeys reflexKeys(ServerPlayer p, BotInput in) {
        SwimControl sc = unitLookup.apply(p);
        Vec3 a = in.swimEscapeAim;
        if (a == null && sc != null && sc.reflex == Reflex.ESCAPE) a = sc.escapeAim;
        if (sc == null || a == null) return new BotInput.SwimKeys(0, 0, false, p.isUnderWater(), false, false);
        boolean swim = sc.diverNow(p);
        double dx = a.x - p.getX(), dz = a.z - p.getZ();
        double room = (1 - p.getBbWidth()) / 2;
        boolean align = Math.abs(dx) > room || Math.abs(dz) > room;
        int k = sc.out.forward || align ? BotInput.movementToward(dx, dz, p.getYRot()) : BodySweep.pack(0, 0);
        int forward = BodySweep.forward(k);
        return new BotInput.SwimKeys(forward, BodySweep.strafe(k), forward > 0 && swim && sc.out.sprint, swim ? sc.out.jump : p.isUnderWater(), swim && sc.out.sneak, swim);
    }

    /** 这一 tick 步态接管：上一 tick 还在疾跑游泳就松一 tick 前进键（出水上岸照原版漂浮的做法） */
    void released(ServerPlayer p) {
        if (!drove) return;
        drove = false;
        if (p.isInWater() && BotInput.clientSprinting(p)) {
            BotInput in = BotInput.of(p);
            in.proposeForward("swimRelease", 0);
            in.require(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SPRINT, io.github.noncontextual.playerecho.brain.control.KeyArbiter.Need.MUST_NOT, "swimRelease");
        }
        breathing = false;
    }
    /** 搜索已穷尽（不是预算用完）、没到终点、最后一步在水里 = 这条路只通到水里出不去 */
    public static boolean wetDeadEnd(Path result, PathSearch.Status status) {
        return result != null && !result.complete() && status == PathSearch.Status.EXHAUSTED && result.size() > 1
                && result.last().kind() == Moves.Kind.SWIM;
    }

    public static boolean swims(Path path, int from) {
        if (path == null) return false;
        for (int i = Math.max(0, from); i < path.size(); i++) if (path.get(i).kind() == io.github.noncontextual.playerecho.brain.control.nav.Moves.Kind.SWIM) return true;
        return false;
    }

    /**
     * stride 的水里分支：在深水里就交给游泳驾驶。跟路时瞄点往前看：从下一步起连续的水路步骤里最远的、兵到它的直线一路都是游泳格的那一步（至多 SWIM_LOOK 步）；
     * 并从路上数出前面那段换不了气的水下路要多久、现在在水下时沿路到下一个能换气处要多久（AirBudget 用）
     */
    boolean follow(McBlockGrid g, ServerPlayer p, Vec3 to, Path path, int index) {
        if (!Swim.ON || !p.isInWater()) return false;
        Vec3 aim = to;
        double ahead = 0, along = Double.POSITIVE_INFINITY;
        if (index >= 0 && path != null && index + 1 < path.size() && path.get(index + 1).kind() == Moves.Kind.SWIM) {
            int i0 = index;
            for (int j = Math.min(path.size() - 1, i0 + SWIM_LOOK); j > i0; j--) {
                boolean all = true;
                for (int k = i0 + 1; k <= j && all; k++) all = path.get(k).kind() == Moves.Kind.SWIM;
                Path.Step sj = path.get(j);
                Vec3 at = new Vec3(sj.x() + 0.5, sj.y() + SWIM_AIM_Y, sj.z() + 0.5);
                if (all && (j == i0 + 1 || swimLine(g, p.position().add(0, 0.3, 0), at.add(0, 0.3, 0)))) {
                    aim = at;
                    break;
                }
            }
            Path.Step here = path.get(i0);
            Vec3 down = diveDown(g, p, here, path.get(i0 + 1));
            if (down != null) aim = down;
            double tpb = Swim.SPRINT_SWIM;
            boolean nowCovered = SwimSurface.covered(g, here.x(), here.y(), here.z());
            double run = 0;
            Path.Step prev = here;
            for (int k = i0 + 1; k < path.size() && k <= i0 + 64; k++) {
                Path.Step sk = path.get(k);
                boolean cov = SwimSurface.covered(g, sk.x(), sk.y(), sk.z());
                double len = Math.sqrt(sq(sk.x() - prev.x()) + sq(sk.y() - prev.y()) + sq(sk.z() - prev.z())) * tpb;
                prev = sk;
                if (!cov) {
                    if (nowCovered) along = run + len;
                    break;
                }
                run += len;
            }
            // 现在能换气：前面紧接着（3 步内开始）的那段水下路；现在在水下：沿路到下一个能换气处
            if (!nowCovered) ahead = coveredSoon(g, path, i0) ? run : 0;
        }
        return drive(g, p, aim, ahead, along, p.level().getServer().getTickCount());
    }

    /** R1126 L3b H11；null = 下一步不是潜下去横过去的步 */
    static Vec3 diveDown(io.github.noncontextual.playerecho.brain.control.nav.BlockGrid g, ServerPlayer p, Path.Step here, Path.Step next) {
        if (Math.abs(next.x() - here.x()) + Math.abs(next.z() - here.z()) != 1 || next.y() >= here.y() - 1) return null;
        int cross = here.y();
        while (cross > next.y() && SwimSurface.swimCell(g, here.x(), cross - 1, here.z())) cross--;
        if (p.getY() > cross + 0.4) return new Vec3(here.x() + 0.5, cross + SWIM_AIM_Y, here.z() + 0.5);
        return new Vec3(next.x() + 0.5, cross + SWIM_AIM_Y, next.z() + 0.5);
    }

    /** 路上 i0 之后 3 步内有换不了气的水路步骤 */
    private static boolean coveredSoon(McBlockGrid g, Path path, int i0) {
        for (int k = i0 + 1; k < path.size() && k <= i0 + 3; k++) {
            Path.Step sk = path.get(k);
            if (SwimSurface.covered(g, sk.x(), sk.y(), sk.z())) return true;
        }
        return false;
    }

    /** 往前看几步 */
    static final int SWIM_LOOK = 4;
    /** 水路步骤的瞄点：脚在节点格底上方这么多（游泳姿态贴着格底游；水面节点停在水面下） */
    static final double SWIM_AIM_Y = 0.15;
}
