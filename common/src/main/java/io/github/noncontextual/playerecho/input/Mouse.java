package io.github.noncontextual.playerecho.input;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.AttackRange;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/** 鼠标：左键一下与右键一下，按原版客户端的判定发包 */
public final class Mouse {
    private Mouse() {}

    /** 正在 click 里跑 PlayerEntity.attack 的兵：服务端对它自身的减速由 mixin 拦掉 */
    static ServerPlayer clientAttacker;
    /** Rechecked in the native input phase, after selection keys and before any use packet. */
    static boolean idleShieldSafe(ServerPlayer p) {
        return InputSnapshotFacts.idleShieldHands(p) && !BotInput.of(p).mining.breaking()
                && (p.isUsingItem() || Sight.crosshair(p).getType() == HitResult.Type.MISS);
    }

    /** 坚守原地时不用的物品（会让脚离开站点的）：珍珠、烟花、风弹、紫颂果、方块 */
    public static boolean standBlocks(ItemStack s) {
        return s.is(net.minecraft.world.item.Items.ENDER_PEARL) || ItemCaps.firework(s) || s.is(net.minecraft.world.item.Items.WIND_CHARGE)
                || s.is(net.minecraft.world.item.Items.CHORUS_FRUIT) || s.getItem() instanceof net.minecraft.world.item.BlockItem;
    }

    /**
     * 照 1.21.11 MinecraftClient.doItemUse：在挖方块就什么都不做（也不设 itemUseCooldown）；否则每只手依次试
     * 准星上的实体（interactAt，不接受再 interact）→ 准星上的方块 → 手上的物品，SUCCESS 就停，方块返回 FAIL 也停。
     * 结果取服务端那次处理的；挥手照 SwingSource：CLIENT 是客户端发挥手包，SERVER 是服务端自己挥。
     * 船上按着移动键时客户端也直接返回，兵不坐船，没模拟。
     */
    static void doItemUse(ServerPlayer q) {
        if (BotInput.of(q).mining.breaking()) return;
        BotInput in = BotInput.INPUTS.get(q.getUUID());
        if (in != null) in.useKey.used();
        ServerLevel w = q.level();
        HitResult hit = Sight.inputCrosshair(q);
        boolean refused = false;
        for (InteractionHand h : InteractionHand.values()) {
            ItemStack s = q.getItemInHand(h);
            if (q.isFallFlying() && ItemCaps.firework(s) && !ItemCaps.flightFirework(s)) continue;
            if (in != null && in.standLock && standBlocks(s)) continue;
            if (!s.isItemEnabled(w.enabledFeatures())) return;
            if (hit instanceof EntityHitResult eh) {
                Entity e = eh.getEntity();
                if (!w.getWorldBorder().isWithinBounds(e.blockPosition())) return;
                if (!e.isRemoved() && q.isWithinEntityInteractionRange(Sight.seenBox(q, e), 0)) {
                    InteractionResult r = in.packets.interact(q, () -> q.connection.handleInteract(
                            ServerboundInteractPacket.createInteractionPacket(e, q.isShiftKeyDown(), h, eh.getLocation().subtract(clientPosition(q, e)))));
                    if (!r.consumesAction()) r = in.packets.interact(q, () -> q.connection.handleInteract(
                            ServerboundInteractPacket.createInteractionPacket(e, q.isShiftKeyDown(), h)));
                    if (r instanceof InteractionResult.Success ok) {
                        swing(q, h, ok);
                        return;
                    }
                }
            } else if (hit instanceof BlockHitResult bh && bh.getType() == HitResult.Type.BLOCK) {
                if (s.getItem() instanceof net.minecraft.world.item.BlockItem && !BotInput.host.placeAllowed(q)) continue;
                if (!w.getWorldBorder().isWithinBounds(bh.getBlockPos())) return;
                InteractionResult r = in.packets.interact(q, () -> q.connection.handleUseItemOn(
                        new ServerboundUseItemOnPacket(h, bh, in.packets.nextSequence())));
                if (r instanceof InteractionResult.Success ok) {
                    in.lastBlockUse = bh.getBlockPos().asLong();
                    in.lastBlockUseAt = w.getServer().getTickCount();
                    swing(q, h, ok);
                    return;
                }
                if (r instanceof InteractionResult.Fail) return;
            }
            if (!BotInput.host.splashAllowed(q, s)) { refused = true; continue; }
            if (!s.isEmpty() && !q.isSpectator()
                    && in.packets.interact(q, () -> q.connection.handleUseItem(
                            new ServerboundUseItemPacket(h, in.packets.nextSequence(), q.getYRot(), q.getXRot()))) instanceof InteractionResult.Success ok) {
                swing(q, h, ok);
                return;
            }
        }
        if (in != null) in.splashRefused = refused;
    }

    static Vec3 clientPosition(ServerPlayer player, Entity entity) {
        AABB seen = Sight.seenBox(player, entity), actual = entity.getBoundingBox();
        return entity.position().add(seen.minX - actual.minX, seen.minY - actual.minY, seen.minZ - actual.minZ);
    }

    static void swing(ServerPlayer q, InteractionHand h, InteractionResult.Success ok) {
        if (ok.swingSource() == InteractionResult.SwingSource.NONE) return;
        BotInput in = BotInput.INPUTS.get(q.getUUID());
        if (in != null) in.report.swung = true;
        // 客户端挥手包到服务端走 swingHand(Hand)，会重置攻击冷却；服务端自己挥手不会
        if (ok.swingSource() == InteractionResult.SwingSource.CLIENT) q.connection.handleAnimate(new ServerboundSwingPacket(h));
    }

    /**
     * 左键通过客户端门槛后，穿刺武器走 STAB；普通攻击用本 tick 的准星，点空设 attackCooldown = 10。随后发挥手包：
     * 服务端 onHandSwing → ServerPlayerEntity.swingHand(Hand) 会 resetTicksSince，所以点空也会清掉服务端攻击冷却。
     */
    public static void click(ServerPlayer p) {
        click(p, null);
    }

    /** flickAt ≠ null：准星按看向 flickAt 的朝向判定（attackHolding 带 flickAt），审计器的朝向检查用同一朝向 */
    public static void click(ServerPlayer p, Vec3 flickAt) {
        BotInput self = BotInput.INPUTS.get(p.getUUID());
        if (!canClick(p, self)) return;
        var piercing = p.getMainHandItem().get(DataComponents.PIERCING_WEAPON);
        if (piercing != null && !p.isSpectator()) {
            // onPlayerAction(STAB)，随后 onHandSwing；刺击不使用准星，也不走普通 attack。
            BotInput.of(p).packets.action(p, ServerboundPlayerActionPacket.Action.STAB, BlockPos.ZERO, Direction.DOWN);
            if (self != null) {
                self.sprinting.serverIs(p.isSprinting());
                self.report.stab = true;
            }
            swing(p);
            return;
        }
        float[] flick = flickAt == null ? null : Sight.rotationTo(p, flickAt);
        AttackRange range = self != null && self.handlingInputs ? self.tickAttackRange
                : p.getActiveItem().get(DataComponents.ATTACK_RANGE);
        HitResult hit = flick == null ? Sight.inputCrosshair(p) : Sight.crosshairAt(p, flick[0], flick[1], range);
        if (self != null) self.audit.attackHit = hit;
        DebugStats dbg = InputSession.stats && BotInput.INPUTS.containsKey(p.getUUID()) ? BotInput.INPUTS.get(p.getUUID()).dbg : null;
        if (hit instanceof EntityHitResult eh) {
            Entity e = eh.getEntity();
            LivingEntity le = e instanceof LivingEntity l ? l : null;
            float hp = le == null ? 0 : le.getHealth() + le.getAbsorptionAmount();
            boolean blocking = le != null && le.isBlocking();
            if (dbg != null) dbg.beforeAttack(p, e);
            if (flick != null) {
                BotInput.observer.flick(p, e);
                if (self != null) {
                    self.lastFlickSprint = p.isSprinting() && p.getAttackStrengthScale(0.5f) > 0.9f;
                    self.flicks++;
                    self.lastFlickTick = p.level().getServer().getTickCount();
                }
            }
            BotInput.observer.criticalAttack(p, e, self != null ? self.srcItem : "-");
            boolean sprintHit = BotInput.observer.beforeAttack(p, e);
            BotInput in = BotInput.INPUTS.get(p.getUUID());
            if (in != null) {
                in.report.hitEntity = true;
                in.report.hitId = e.getId();
            }
            // 客户端本地也跑一遍 PlayerEntity.attack：目标在客户端 clientDamage 为真（别的玩家在客户端是 OtherClientPlayerEntity）时
            // knockbackTarget，强度 = 击退属性 / 2（客户端世界不算附魔）+ 疾跑且蓄力 > 0.9 时 0.5，> 0 就自身水平速度 ×0.6、清自己的疾跑
            boolean clientDamage = e instanceof Player || e.hurtClient(p.damageSources().playerAttack(p));
            boolean sprinting = in != null ? in.sprinting.client() : p.isSprinting();
            boolean charged = sprinting && p.getAttackStrengthScale(0.5f) > 0.9f;
            boolean clientKb = clientDamage && (p.getAttributeValue(Attributes.ATTACK_KNOCKBACK) > 0 || charged);
            if (in != null) in.report.sprintImpact = clientDamage && charged;
            if (in != null) clientAttacker = p;
            // 客户端按插值碰撞箱判中、发出攻击包；服务端 onPlayerInteractEntity 用真实碰撞箱验距离（触及 + 3.0），不过就丢弃，等于打空
            try {
                p.connection.handleInteract(ServerboundInteractPacket.createAttackPacket(e, p.isShiftKeyDown()));
            } finally {
                clientAttacker = null;
            }
            if (in != null) {
                // 与重锤 postHit 的反弹（只改竖直速度）可交换，放在 attack 之后
                if (clientKb) p.setDeltaMovement(p.getDeltaMovement().multiply(0.6, 1, 0.6));
                in.sprinting.clientHit(clientDamage, clientKb);
                in.sprinting.serverIs(p.isSprinting());
            }
            if (dbg != null && le != null) dbg.afterAttack(le, hp, blocking);
            BotInput.observer.afterAttack(p, sprintHit);
        } else if (hit.getType() == HitResult.Type.MISS) {
            BotInput in = BotInput.INPUTS.get(p.getUUID());
            if (in != null && !p.isCreative()) in.missLock = 10;
            if (dbg != null) dbg.whiff++;
        } else {
            // 挡在准星上的草 / 花照原版一下劈掉（作者 11-19）：不算地形破坏，坚守原地与「地形破坏」关着也劈
            if (hit instanceof BlockHitResult block && (!BotInput.of(p).standLock && BotInput.host.digAllowed(p) || Sight.cuttable(p.level(), block.getBlockPos())))
                BotInput.of(p).mining.start(p, block, BotInput.of(p).packets);
            if (dbg != null) dbg.blockHit++;
        }
        if (self != null) self.audit.attackHit = null;
        if (!p.isSpectator()) swing(p);
    }

    static boolean canClick(ServerPlayer p, BotInput in) {
        ItemStack stack = p.getMainHandItem();
        return !p.isUsingItem() && (in == null || in.missLock == 0)
                && !(p.isPassenger() && (in != null ? in.forward != 0 || in.strafe != 0
                : p.getLastClientInput().forward() || p.getLastClientInput().backward() || p.getLastClientInput().left() || p.getLastClientInput().right()))
                && stack.isItemEnabled(p.level().enabledFeatures()) && !p.cannotAttackWithItem(stack, 0);
    }

    /** 服务端 knockbackTarget 对攻击方的 ×0.6 减速真人客户端收不到：兵左键出手时拦掉，由 click 按客户端规则补 */
    public static boolean clientSideSlowdown(Player self) {
        return self == clientAttacker;
    }

    /** 客户端挥手发 HandSwingC2SPacket，服务端 onHandSwing 调 swingHand(Hand)：广播动画并重置攻击冷却 */
    static void swing(ServerPlayer p) {
        BotInput in = BotInput.INPUTS.get(p.getUUID());
        if (in != null) in.report.swung = true;
        BotInput.observer.swing(p);
        p.connection.handleAnimate(new ServerboundSwingPacket(InteractionHand.MAIN_HAND));
    }
}
