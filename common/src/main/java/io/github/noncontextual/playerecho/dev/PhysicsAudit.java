package io.github.noncontextual.playerecho.dev;

import io.github.noncontextual.playerecho.input.AuditState;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.brain.core.Dbg;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * 物理审计器（docs/REALISM.md §5），只在 dev diag 下运行（11-12 起；GameTest 里 debug 开着就跑，Dbg.FULL）：每 tick 检查每名被接管的兵，超限记一条日志。
 *
 * 水平位移不用固定上限，而按原版积分逐 tick 推上限：本 tick 位移 ≤ 带进本 tick 的速度 + 本 tick 输入加速度，
 * 带进来的速度 = 上 tick 位移 × 上 tick 摩擦，再依次叠上两次 travel 之间原版施加的外力：
 * takeKnockback（挨打、疾跑击退、盾挡下时 takeShieldHit 把举盾方拉向对手）把速度减半再加强度 ×（1 − 击退抗性），
 * pushAwayFrom 每次推挤加一份原版推力（每对实体在双方各自的 tickCramming 里各推一次），爆炸（含风弹）与附魔冲量加上原版增加速度的水平长度。
 * 外力由 EntityMixin / LivingEntityMixin / ExplosionImplMixin 记录，不论发生在谁的 tick 里。
 * 稳态即 §5 的疾跑 0.2806 / 行走 0.2159 / 用物品 0.0432（地面）、空中每 tick 0.026 / 0.02 加速度；
 * 药水、冰面通过移速属性和方块滑度自动计入。挨打（hurtTime）本身不豁免：上一 tick 吃到的击退已经在带进来的速度里。
 * 没接上的外力源会误报：矿车推挤（AbstractMinecartEntity.pushAwayFrom 不调 super）、重锤落地的范围击退、冲击弓箭。
 */
public final class PhysicsAudit {
    private static final double TELEPORT = 4.0;
    public static final String SPRINT_RESTORE = "疾跑恢复(停止疾跑后没有客户端非疾跑 tick)";
    /** 每条检查项累计的违规次数（键 = 日志里的 item），给 GameTest 断言用；只在 diag 下累计，不清零 */
    public static final Map<String, Integer> VIOLATIONS = new HashMap<>();


    private PhysicsAudit() {}

    public static void head(ServerPlayer p, BotInput in) {
        AuditState s = in.audit;
        Vec3 pos = p.position();
        if (s.prevTail != null && !WorldScope.same(p, s.prevWorld)) {
            // 跨维度：坐标不可比
            s.hasPrev = false;
        } else if (s.pearl) {
            // 珍珠传送：原版位移，不比
            s.hasPrev = false;
        } else if (s.prevTail != null) {
            double gap = pos.distanceTo(s.prevTail);
            // 出兵传送、坠入虚空是叙事例外；更小的帧间位移只可能来自直接改坐标
            if (gap >= TELEPORT) s.hasPrev = false;
            else if (gap > 1e-3) log(p, "帧间位移", gap, 0);
        }
        s.pearl = false;
        items(p, in, "帧间");
        sprint(p, in);
        s.head = pos;
        s.headOnGround = p.onGround();
        s.headSlip = p.level().getBlockState(p.getBlockPosBelowThatAffectsMyMovement()).getBlock().getFriction();
        s.headSprinting = in.sprinting.client();
        s.headGliding = p.isFallFlying();
        s.headWater = p.isInWater();
        s.usingAtMouse = p.isUsingItem();
    }

    /** 输入层执行完动作之后、travel 之前：到此为止记下的外力都作用在本 tick 的 travel 上 */
    public static void arm(BotInput in) {
        in.audit.arm();
    }

    /**
     * 服务端疾跑恢复必须照包语义：服务端停止疾跑之后，要先有一个 tick 末客户端处于非疾跑（发 STOP），才能被 START 恢复。
     * 在 HEAD、动作后、TAIL 发包后三处看服务端标志；直接 setSprinting(true) 的代码在这里露馅。
     */
    public static void sprint(ServerPlayer p, BotInput in) {
        AuditState s = in.audit;
        boolean now = p.isSprinting();
        if (now && !s.serverSprint && !s.idleSinceDrop) log(p, SPRINT_RESTORE, 1, 0);
        if (!now && s.serverSprint) s.idleSinceDrop = false;
        s.serverSprint = now;
    }

    /** TAIL 恢复服务端标志之后：先查这次恢复，再记下本 tick 末客户端是否非疾跑 */
    static void sprintSent(ServerPlayer p, BotInput in) {
        sprint(p, in);
        if (!in.sprinting.client()) in.audit.idleSinceDrop = true;
    }

    public static void tail(ServerPlayer p, BotInput in) {
        AuditState s = in.audit;
        if (s.head == null) return;
        Vec3 pos = p.position();
        double dx = pos.x - s.head.x, dz = pos.z - s.head.z;
        double disp = Math.sqrt(dx * dx + dz * dz);
        // 本 tick 开头在滑翔（切胸甲停滑翔的那一 tick 仍按滑翔积分，竖直速度会折进水平）也不按步行 / 空中加速度判
        boolean exempt = p.isPassenger() || p.isFallFlying() || s.headGliding || p.isInWater() || s.headWater || p.isInLava()
                || p.onClimbable() || p.getAbilities().flying;
        if (s.hasPrev && !exempt) {
            boolean sprint = s.headSprinting || in.travelSprint;
            // 原版 getMovementSpeed(滑度)：地面 移速 × 0.216 / 滑度³；空中 0.02，疾跑 0.026
            double accel = s.headOnGround
                    ? p.getSpeed() * (0.21600002f / (s.headSlip * s.headSlip * s.headSlip))
                    : sprint ? 0.026 : 0.02;
            // tickMovementInput 之后 forwardSpeed / sidewaysSpeed 即 travel 用的输入
            double input = Math.min(1.0, Mth.sqrt(p.xxa * p.xxa + p.zza * p.zza));
            double carried = s.armA * s.prevDisp * s.prevFriction + s.armB;
            double limit = carried + accel * input + 1e-4;
            if (in.jump && s.headOnGround && sprint) limit += 0.2;
            if (disp > limit) {
                double near = p.level().getEntities(p, p.getBoundingBox().inflate(8), e -> e instanceof LivingEntity && e.isAlive())
                        .stream().mapToDouble(p::distanceTo).min().orElse(-1);
                log(p, s.headOnGround ? "地面水平位移" : "空中水平加速度", disp, limit, String.format(Locale.ROOT,
                        " hurtTime=%d blocking=%b ground=%b->%b near=%.2f kb=%d push=%d blast=%d carried=%.4f input=%.3f sprint=%b jump=%b",
                        p.hurtTime, p.isBlocking(), s.headOnGround, p.onGround(), near, s.armKbs, s.armPushes, s.armBlasts, carried, input,
                        sprint, in.jump));
            }
        }
        s.armA = 1;
        s.armB = 0;
        s.armKbs = s.armPushes = s.armBlasts = 0;
        // 用物品只挡开始疾跑，已在疾跑时举盾、吃东西照样疾跑
        if (in.travelSprint) {
            boolean forward = in.appliedForward > 0 || p.isSwimming() && (p.onGround() || p.getLastClientInput().shift());
            boolean ok = forward && (p.getFoodData().hasEnoughFood() || p.getAbilities().mayfly);
            if (!ok) {
                VIOLATIONS.merge("疾跑", 1, Integer::sum);
                ModLog.LOG.info("[audit] tick={} bot={} item=疾跑 measured=前进{} 饥饿{} limit=前进>0 饥饿>6",
                        p.level().getServer().getTickCount(), p.getName().getString(),
                        in.appliedForward, p.getFoodData().getFoodLevel());
            }
        }
        s.prevDisp = disp;
        s.prevFriction = s.headGliding ? 1.0 : s.headOnGround ? s.headSlip * 0.91f : 0.91f;
        s.prevTail = pos;
        s.prevWorld = p.level();
        s.hasPrev = true;
        // 捡物品、经验修补都发生在本 tick 之内，快照在 tail 取，所以只有 tick 之间（AI 代码）和动作里的增加会被查到
        Map<ItemStack, int[]> snap = new IdentityHashMap<>();
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty()) snap.put(st, new int[]{st.getCount(), st.getDamageValue(), Item.getId(st.getItem())});
        }
        // 背包界面光标上拿着的那份（点格子换装备时两次点击之间在这里）
        ItemStack cursor = p.containerMenu.getCarried();
        if (!cursor.isEmpty()) snap.put(cursor, new int[]{cursor.getCount(), cursor.getDamageValue(), Item.getId(cursor.getItem())});
        s.snapshot = snap;
    }

    /** 由 EnderPearlEntityMixin 在珍珠落地时调用（扔的人是假人） */
    public static void pearl(ServerPlayer p) {
        BotInput in = Dbg.diag() ? BotInput.active(p) : null;
        if (in != null) in.audit.pearl = true;
    }

    /** 由 LivingEntityMixin 在 takeKnockback HEAD 调用 */
    public static void knockback(LivingEntity e, double strength) {
        if (!Dbg.diag() || !(e instanceof ServerPlayer p)) return;
        BotInput in = BotInput.active(p);
        if (in == null) return;
        double s = strength * (1.0 - p.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE));
        if (s > 0) in.audit.knockback(s);
    }

    /** 爆炸 / 附魔增加原版速度之前调用，magnitude 是这份冲量的水平长度。 */
    public static void impulse(Entity e, double magnitude) {
        if (!Dbg.diag() || !(e instanceof ServerPlayer p)) return;
        BotInput in = BotInput.active(p);
        if (in != null && magnitude > 0) in.audit.blast(magnitude);
    }

    /** 由 EntityMixin 在 pushAwayFrom HEAD 调用，推力照 Entity.pushAwayFrom 计算：两方各受一份 */
    public static void push(Entity a, Entity b) {
        if (!Dbg.diag()) return;
        BotInput ia = a instanceof ServerPlayer pa ? BotInput.active(pa) : null;
        BotInput ib = b instanceof ServerPlayer pb ? BotInput.active(pb) : null;
        if (ia == null && ib == null) return;
        if (a.isPassengerOfSameVehicle(b) || a.noPhysics || b.noPhysics) return;
        double dx = b.getX() - a.getX(), dz = b.getZ() - a.getZ();
        double m = Mth.absMax(dx, dz);
        if (m < 0.01f) return;
        m = Math.sqrt(m);
        // 两个分量各除以 √max 再乘 min(1, 1/√max) 和 0.05：对角方向合力最大 0.05·√2
        double mag = Math.sqrt(dx * dx + dz * dz) / m * Math.min(1.0, 1.0 / m) * 0.05f;
        if (ia != null && !a.isVehicle() && a.isPushable()) ia.audit.push(mag);
        if (ib != null && !b.isVehicle() && b.isPushable()) ib.audit.push(mag);
    }

    /**
     * 手上和身上 6 个装备格的物品必须是上一次快照时已在背包某格的同一份（凭空复制出来的是新对象），
     * 且数量没变多、耐久没回升。
     */
    public static void items(ServerPlayer p, BotInput in, String when) {
        Map<ItemStack, int[]> snap = in.audit.snapshot;
        if (snap == null) return;
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            if (slot.getType() != EquipmentSlot.Type.HAND && slot.getType() != EquipmentSlot.Type.HUMANOID_ARMOR) continue;
            check(p, snap, p.getItemBySlot(slot), when, slot.getName());
        }
    }

    private static void check(ServerPlayer p, Map<ItemStack, int[]> snap, ItemStack st, String when, String slot) {
        if (st.isEmpty()) return;
        int[] was = snap.get(st);
        // 穿戴（EquippableComponent.equip 用 copyAndEmpty）、背包界面点格子会把同一份物品换成新对象：上次快照里有同种物品、
        // 那份对象已经空了或不在背包里、数量不少于现在、耐久损耗不高于现在，就算同一份
        if (was == null) was = moved(p, snap, st);
        String what;
        if (was == null) what = "背包内已有的物品";
        else if (st.getCount() > was[0]) what = "数量不增加(原 " + was[0] + ")";
        else if (st.getDamageValue() < was[1]) what = "耐久不回升(原损耗 " + was[1] + ")";
        else return;
        VIOLATIONS.merge("物品来源", 1, Integer::sum);
        ModLog.LOG.info("[audit] tick={} bot={} item=物品来源({} {}) measured={}x{} 损耗{} limit={}",
                p.level().getServer().getTickCount(), p.getName().getString(), when, slot, st.getItem(), st.getCount(),
                st.getDamageValue(), what);
        snap.put(st, new int[]{st.getCount(), st.getDamageValue()});
    }

    private static int[] moved(ServerPlayer p, Map<ItemStack, int[]> snap, ItemStack st) {
        var inv = p.getInventory();
        java.util.Set<ItemStack> present = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        for (int i = 0; i < inv.getContainerSize(); i++) present.add(inv.getItem(i));
        present.add(p.containerMenu.getCarried());
        for (Map.Entry<ItemStack, int[]> e : snap.entrySet()) {
            int[] v = e.getValue();
            // 水桶装水 / 倒水换成另一种桶（ItemUsage.exchangeStack 给新对象）也算同一份
            boolean same = v.length >= 3 && (v[2] == Item.getId(st.getItem())
                    || Item.byId(v[2]) instanceof net.minecraft.world.item.BucketItem && st.getItem() instanceof net.minecraft.world.item.BucketItem);
            if (!same || v[0] < st.getCount() || v[1] > st.getDamageValue()) continue;
            if (e.getKey().isEmpty() || !present.contains(e.getKey())) return v;
        }
        return null;
    }

    /** 由 ServerPlayerEntityMixin 在 attack HEAD 调用 */
    public static void attack(ServerPlayer p, Entity target) {
        BotInput in = Dbg.diag() ? BotInput.active(p) : null;
        if (in == null) return;
        if (in.audit.usingAtMouse) log(p, "攻击时机(鼠标阶段仍在用物品)", 1, 0);
        // 距离按兵的客户端画出来的碰撞箱（插值位置，B1a）量：客户端准星判定用的就是它；服务端 handler 另按真实碰撞箱验"触及 + 3.0"
        AABB b = Sight.seenBox(p, target);
        Vec3 eye = p.getEyePosition();
        Vec3 near = new Vec3(Mth.clamp(eye.x, b.minX, b.maxX), Mth.clamp(eye.y, b.minY, b.maxY),
                Mth.clamp(eye.z, b.minZ, b.maxZ));
        double d = eye.distanceTo(near);
        if (!p.isWithinAttackRange(target.getBoundingBox(), 3.0)) log(p, "攻击距离(服务端拒绝)", d, 0);
        // 准星已含客户端范围限制；同 tick 切格不能用新物品重算、也不能套固定 3 格。
        HitResult hit = in.audit.attackHit != null ? in.audit.attackHit : Sight.crosshair(p);
        if (hit instanceof EntityHitResult eh) {
            if (eh.getEntity() != target) log(p, "攻击朝向(准星落在别的实体上)", d, 0);
        } else if (hit.getType() == HitResult.Type.BLOCK) {
            log(p, "攻击视线(准星先碰到方块)", d, 0);
        } else {
            log(p, "攻击朝向(准星不在目标上)", d, 0);
        }
    }

    private static void log(ServerPlayer p, String item, double measured, double limit) {
        log(p, item, measured, limit, "");
    }

    private static void log(ServerPlayer p, String item, double measured, double limit, String extra) {
        VIOLATIONS.merge(item, 1, Integer::sum);
        ModLog.LOG.info("[audit] tick={} bot={} item={} measured={} limit={}{}", p.level().getServer().getTickCount(),
                p.getName().getString(), item, String.format(Locale.ROOT, "%.4f", measured), String.format(Locale.ROOT, "%.4f", limit), extra);
    }

    /** 停服与 GameTest 之间清（RuntimeState，AG1128 R6 S-T1） */
    public static void clear() {
        VIOLATIONS.clear();
    }
}
