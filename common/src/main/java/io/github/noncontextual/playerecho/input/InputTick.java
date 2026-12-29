package io.github.noncontextual.playerecho.input;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.core.Dbg;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.control.ClientSprint;
import io.github.noncontextual.playerecho.brain.control.InventoryScreen;
import io.github.noncontextual.playerecho.brain.control.nav.BodySweep;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.perception.ItemFacts;
import io.github.noncontextual.playerecho.mixin.EntityAccessor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import io.github.noncontextual.playerecho.brain.control.route.MotionFact;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import io.github.noncontextual.playerecho.brain.mech.Lean;

/** 每 tick 执行按键：playerTick 开头按原版客户端的顺序处理选格、点击、移动键，结尾结算并记回报 */
public final class InputTick {
    private InputTick() {}

    public static void beforeTick(ServerPlayer p) {
        BotInput in = BotInput.active(p);
        if (in == null) return;
        long t = BotInput.observer.startTiming();
        if (t != 0) in.parked = parked(in);
        // 注入点在 playerTick 的 try 里，异常会被包成 CrashException 让整个服务器崩溃；这里只丢掉这名兵的输入
        try {
            head(p, in);
        } catch (RuntimeException ex) {
            drop(p, in, ex);
        } finally {
            publishMotion(p, in);
            in.handlingInputs = false;
            in.tickCrosshair = null;
            in.tickAttackRange = null;
            in.audit.attackHit = null;
            if (t != 0 && in.parked) BotInput.observer.timed(InputObserver.Phase.S_IN_IDLE, t, true);
        }
    }

    static boolean parked(BotInput in) {
        return in.forward == 0 && in.strafe == 0 && !in.jump && !in.sneak && !in.sprint && !in.look && !in.useHeld && in.select < 0 && !in.swap
                && in.actions.isEmpty() && in.reissue.isEmpty() && !in.txns.busy();
    }

    static void drop(ServerPlayer p, BotInput in, RuntimeException ex) {
        ModLog.LOG.error("{} 输入层出错，丢弃这名兵的输入", p.getName().getString(), ex);
        BotInput.INPUTS.remove(p.getUUID());
        // 服务端标志停在客户端的 travel 值上，下次接管会把它当成服务端值
        endTravel(p, in);
    }

    static void head(ServerPlayer p, BotInput in) {
        // 决策后驾驶位可能换人。撤掉整帧骑射，已在拉的弓交给 managedDraw 换格取消。
        Entity seat = in.firingSeat;
        in.firingSeat = null;
        if (seat != null && (p.getVehicle() != seat || seat.getFirstPassenger() == p || seat.getControllingPassenger() == p)) {
            in.look = false;
            in.netTakeover();
            if (p.getUseItem().is(Items.BOW)) in.drawingItem = p.getUseItem();
            in.reissue.clear();
            in.openUse = null;
            in.drawFire = false;
        }
        int now = beginHead(p, in);
        InventoryScreen.Phase phase = applyHeadActions(p, in, now);
        applyHeadMovement(p, in, now, phase);
    }

    private static boolean needsCrosshair(ServerPlayer p, BotInput in) {
        if (!in.reissue.isEmpty()) return true;
        if (in.useHeld) {
            return !in.rightDown || !p.isUsingItem() || in.swap || !in.actions.isEmpty()
                    || in.select >= 0 && in.select != p.getInventory().getSelectedSlot()
                    || in.drawItem != null || !in.drawingItem.isEmpty() || in.txns.busy() || in.screen.busy()
                    || p.containerMenu != p.inventoryMenu || p.getUseItem() != p.getItemInHand(p.getUsedItemHand());
        }
        for (int i = 0; i < in.actions.size(); i++) {
            switch (in.actions.get(i).kind()) {
                case CLICK, BLOCK, USE, USE_ON_BLOCK -> { return true; }
                default -> {}
            }
        }
        return false;
    }

    static int beginHead(ServerPlayer p, BotInput in) {
        var connection = (io.github.noncontextual.playerecho.mixin.ServerPlayNetworkHandlerAccessor) p.connection;
        // ClientPlayNetworkHandler.onPlayerPositionLook: acknowledge our own correction before new inputs.
        if (connection.fakesoldiers$pendingPosition() != null) {
            p.connection.handleAcceptTeleportPacket(new ServerboundAcceptTeleportationPacket(connection.fakesoldiers$teleportId()));
        }
        // 带锤指挥官的鞘翅兜底反射（end_campaign §2.9）：在大脑写完这一 tick 的按键之后、按键生效之前，需要时整 tick 接管
        in.netActive = false;
        if (BotInput.host.equipmentHeld(p)) {
            // Keep native movement keys, but no reflection, inventory, left/right click or hand selection while naked.
            in.actions.clear(); in.screen.cancelRequests();
            in.require(io.github.noncontextual.playerecho.brain.control.ChannelArbiter.Ch.USE, io.github.noncontextual.playerecho.brain.control.KeyArbiter.Need.MUST_NOT, "escrow");
            in.require(io.github.noncontextual.playerecho.brain.control.ChannelArbiter.Ch.HOTBAR, io.github.noncontextual.playerecho.brain.control.KeyArbiter.Need.MUST_NOT, "escrow");
            in.slotLock = 0; in.slotLockBand = Integer.MAX_VALUE; in.slotLockBy = null;
        } else {
            long te = BotInput.observer.startTiming();
            BotInput.movementReflexes.tickGlider(p, in);
            BotInput.observer.timed(InputObserver.Phase.IN_ELYTRA, te, true);
            BotInput.host.acknowledgeRoute(p, in);
        }
        if (!p.connection.hasClientLoaded() && p.isAlive() && !p.isChangingDimension()
                && p.level().hasChunkAt(p.blockPosition())) {
            p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        }
        in.tickAttackRange = p.getActiveItem().get(DataComponents.ATTACK_RANGE);
        // 无点击 / 右键时不射线；有输入时结果在切格、F 和界面动作之前固定。
        in.tickCrosshair = needsCrosshair(p, in) ? Sight.crosshair(p, in.tickAttackRange) : null;
        in.handlingInputs = true;
        in.motion.begin(p);
        in.headWorld = p.level();
        if (Dbg.diag()) {
            long ta = BotInput.observer.startTiming();
            BotInput.observer.physicsHead(p, in);
            BotInput.observer.timed(InputObserver.Phase.IN_AUDIT, ta, true);
        }
        int now = p.level().getServer().getTickCount();
        byte flags = p.getEntityData().get(EntityAccessor.fakesoldiers$flags());
        if (!in.sprintSynced || in.headTick != now - 1) {
            // 刚接管或接管断过：两边从服务端当前值开始
            in.sprinting.reset(p.isSprinting());
            in.sprintSynced = true;
        } else {
            // 服务端标志被包以外的代码改过（攻击、刺击、Staging）：照实记下，客户端标志不跟着变
            in.sprinting.serverIs(p.isSprinting());
            // 上一 tick 里标志字节变过：同步包在这一 tick 的输入处理之前到达，客户端疾跑标志被服务端值覆盖
            if (flags != in.flags) in.sprinting.trackerSync();
        }
        in.headTick = now;
        in.flags = flags;
        return now;
    }

    static InventoryScreen.Phase applyHeadActions(ServerPlayer p, BotInput in, int now) {
        Snapshot.ActionReport rep = in.report;
        rep.reset();
        // MinecraftClient.tick：itemUseCooldown 先减 1；界面在按键处理前后开关
        in.useKey.tick();
        in.screen.observeContainer(p.containerMenu == p.inventoryMenu ? -1 : p.containerMenu.containerId);
        // 上一 tick 之后在输入层以外开出来的别人的界面（不是本兵右键误开的，那种在动作循环里当 tick 就关了）：开头当场关掉再接着做本 tick 的事
        if (BotInput.strayMenu(p)) {
            InventoryInput.closeStray(p, in, now, null);
            in.require(io.github.noncontextual.playerecho.brain.control.ChannelArbiter.Ch.USE, io.github.noncontextual.playerecho.brain.control.KeyArbiter.Need.MUST_NOT, "strayMenu");
            // Never click an unowned menu or reopen it with the previous frame's right-click.
            in.actions.removeIf(a -> a.kind() == BotInput.Kind.INVENTORY || a.kind() == BotInput.Kind.USE || a.kind() == BotInput.Kind.USE_ON_BLOCK);
        }
        in.menuAtHead = p.containerMenu.containerId;
        // 背包事务（invTxn）：玩家背包事务在输入阶段开、点、关（stepGap = 0 时同一 tick 做完）；反射接管 / 装备托管的 tick 不做
        boolean txnAllowed = !in.netActive && !BotInput.host.equipmentHeld(p);
        InventoryTxnHands hands = new InventoryTxnHands(p, in, BotInput.host, in.menuAtHead);
        int gap = in.txns.busy() ? BotInput.stepGap(p) : 0;
        boolean txnClosed = false;
        InventoryScreen.Phase ph;
        var playerTxn = in.txns.current();
        var played = txnAllowed && in.txns.pending(io.github.noncontextual.playerecho.brain.core.InvTxn.Menu.PLAYER)
                ? in.txns.step(hands, now, gap) : io.github.noncontextual.playerecho.brain.control.InvTxnRunner.Tick.NONE;
        if (played.opened() && played.closed()) ph = InventoryScreen.Phase.FLASH;
        else if (played.opened()) ph = InventoryScreen.Phase.OPENING;
        else if (played.closed()) {
            ph = InventoryScreen.Phase.CLOSED_JUST;
            txnClosed = true;
        } else if (played.openAtEnd()) ph = InventoryScreen.Phase.OPEN;
        else ph = in.screen.advance();
        if (played.ran()) in.txnTicks++;
        if (InputSession.debug && playerTxn != null) BotInput.txnDebug(p, in, playerTxn, txnAllowed, played);
        if (played.closed() && playerTxn != null && playerTxn.finished() && playerTxn.result().done()) in.playerTxnsDone++;
        boolean acts = InventoryScreen.acts(ph);
        boolean acted = in.select >= 0 || in.swap || !in.actions.isEmpty();
        List<BotInput.Action> todo = new ArrayList<>(in.actions);
        // 上一 tick 被误开界面挡下的右键（S2-6）：这一 tick 大脑没再发右键就照原样重发（容器守卫按潜行）
        List<BotInput.Action> carried = new ArrayList<>();
        if (!in.reissue.isEmpty()) {
            if (todo.stream().noneMatch(a -> a.kind() == BotInput.Kind.USE || a.kind() == BotInput.Kind.USE_ON_BLOCK)) carried.addAll(in.reissue);
            todo.addAll(carried);
            in.reissue.clear();
        }
        // TAPHOLD1228: a tap ends between samples. Only an actual hold continues into the next tick.
        boolean pressed = false, tap = false;
        for (int i = 0; i < todo.size(); i++) {
            var kind = todo.get(i).kind();
            if (kind == BotInput.Kind.USE_ON_BLOCK) tap = true;
            if (kind == BotInput.Kind.USE || kind == BotInput.Kind.USE_ON_BLOCK) pressed = true;
        }
        if (in.useHeld && !in.rightDown && !pressed) {
            todo.add(new BotInput.Action(BotInput.Kind.USE, Mouse::doItemUse));
            pressed = true;
        }
        in.rightDown = acts && in.useHeld && !tap;
        in.actions.clear();
        // 容器守卫（S2-3）：这一 tick 会发出右键、意图不是"开这个方块"、准星落在受守卫的方块上 → 按住潜行（原版潜行右键跳过方块交互，物品照用）。
        // 潜行要等移动包（本 tick 动作之后才发）到了服务端才算数：没在潜行就先只按潜行，右键推迟到下一 tick
        BotInput.Action open = in.openUse;
        in.openUse = null;
        boolean deferUse = false;
        // 规则本身在物品使用分子（ItemUse.guard，atoms_framework §5 第 2 步），这里只执行
        var menuGuard = io.github.noncontextual.playerecho.brain.core.ItemUse.guard(
                acts && (pressed || in.useHeld && !p.isUsingItem()),
                todo.stream().anyMatch(a -> a == open),
                () -> in.tickCrosshair instanceof BlockHitResult gbh && gbh.getType() == HitResult.Type.BLOCK && Sight.menuGuarded(p, in, gbh.getBlockPos(), now),
                p.isShiftKeyDown());
        if (menuGuard != io.github.noncontextual.playerecho.brain.core.ItemUse.Guard.NONE) {
            in.require(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SNEAK, io.github.noncontextual.playerecho.brain.control.KeyArbiter.Need.MUST, "menuGuard");
            in.menuSneaks++;
            if (menuGuard == io.github.noncontextual.playerecho.brain.core.ItemUse.Guard.SNEAK_DEFER) {
                deferUse = true;
                in.menuDeferred++;
                in.rightDown = false;
                if (todo.removeIf(a -> a.kind() == BotInput.Kind.USE || a.kind() == BotInput.Kind.USE_ON_BLOCK)) note(rep, BotInput.Kind.USE, Snapshot.Outcome.DROPPED_OTHER);
                // 误触重发的右键等潜行生效再按，不丢（S2-6）
                in.reissue.addAll(carried);
            }
        }
        todo.sort(Comparator.comparingInt(a -> a.kind().rank()));
        // 界面里点格子发生在上一 tick 之后的帧里，先于这一 tick 的按键处理；关界面在点格子之后，照 onCloseHandledScreen 退回光标和合成格
        if (InventoryScreen.clicksSlots(ph)) {
            for (BotInput.Action a : todo) if (a.kind() == BotInput.Kind.INVENTORY) a.run().accept(p);
        }
        if (ph == InventoryScreen.Phase.CLOSED_JUST && !txnClosed) {
            p.connection.handleContainerClose(new ServerboundContainerClosePacket(p.containerMenu.containerId));
            if (in.netActive) InventoryInput.reconcileRescueMenu(p);
            in.missLock = 10000;
        }
        in.srcItem = String.valueOf(ItemFacts.id(p.getMainHandItem()));
        int selectedBeforeKeys = p.getInventory().getSelectedSlot();
        if (in.select >= 0 && InventoryScreen.selects(ph)) {
            BotInput.selectSlot(p, in.select);
            rep.select = Snapshot.Outcome.EXECUTED;
        }
        if (in.swap && acts && !p.isSpectator()) BotInput.swapHands(p);
        in.hotbar.observe(now, HotbarAudit.item(in.srcItem.equals("null") ? null : in.srcItem), HotbarAudit.item(ItemFacts.id(p.getMainHandItem())),
                in.selectBy == null ? "?" : in.selectBy, p);
        if (acts) for (BotInput.Action a : todo) if (a.kind() == BotInput.Kind.KEY) a.run().accept(p);
        // handleInputEvents 617: selection and F/Q may have stopped the active item already.
        boolean using = p.isUsingItem();
        // A passing main stack may have the same item id as the active offhand.
        InteractionHand drawHand = BotInput.drawHand(in.drawItem, in.drawOffhand ? null : ItemFacts.id(p.getMainHandItem()), ItemFacts.id(p.getOffhandItem()));
        boolean requestedDraw = acts && in.drawSlot == p.getInventory().getSelectedSlot() && drawHand != null;
        if (requestedDraw && !in.drawFire) in.drawingItem = p.getItemInHand(drawHand);
        boolean managedDraw = using && !in.drawingItem.isEmpty() && p.getUseItem() == in.drawingItem;
        // 没人要的拉弓（P-121，12-03 定：不想射就换格子）：手里已经换掉了照原版停；还拿着弓就真切一格（原版换格即停用），副手蓄力连按两下 F（原版换手即停用，两下换回原位），
        // 切不了（锁格、开着界面）就接着拉着，不凭空收弓
        boolean stuckDraw = false;
        if (managedDraw && !requestedDraw) {
            if (p.getItemInHand(p.getUsedItemHand()) != in.drawingItem) p.stopUsingItem();
            else if (in.slotLock == 0 && InventoryScreen.selects(ph) && !p.isSpectator() && p.getUsedItemHand() == InteractionHand.MAIN_HAND) BotInput.selectSlot(p, BotInput.otherSlot(p));
            else if (in.slotLock == 0 && InventoryScreen.selects(ph) && !p.isSpectator()) { BotInput.swapHands(p); BotInput.swapHands(p); }
            stuckDraw = using = p.isUsingItem();
        }
        in.drawSlot = -1;
        // 切不了格就一直按着右键：松开等于放箭
        boolean keepDrawing = managedDraw && (requestedDraw && !in.drawFire || stuckDraw);
        if (keepDrawing) todo.removeIf(action -> action.kind() == BotInput.Kind.STOP_USE);
        in.audit.usingAtMouse = using;
        if (!keepDrawing && acts && using && !in.useHeld && todo.stream().noneMatch(a -> a.kind() == BotInput.Kind.STOP_USE)) {
            todo.addFirst(new BotInput.Action(BotInput.Kind.STOP_USE, q -> in.packets.action(q, ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM, BlockPos.ZERO, Direction.DOWN)));
        }
        // 打开那一 tick：unpressAll 之后右键没按着，handleInputEvents 稍后 stopUsingItem
        if (!keepDrawing && (ph == InventoryScreen.Phase.OPENING || ph == InventoryScreen.Phase.FLASH) && p.isUsingItem()) in.packets.action(p, ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM, BlockPos.ZERO, Direction.DOWN);
        if (InputSession.stats) BotInput.observer.headBeforeActions(p, InventoryScreen.moves(ph) && in.jump, in.jrJump, in.jrOutcome);
        in.jrJump = false;
        in.jrOutcome = null;
        boolean held = false;
        for (BotInput.Action a : todo) {
            if (a.kind() == BotInput.Kind.INVENTORY || a.kind() == BotInput.Kind.KEY) continue;
            if (!acts && a.kind() != BotInput.Kind.OTHER) {
                note(rep, a.kind(), Snapshot.Outcome.DROPPED_OTHER);
                continue;
            }
            if (a.kind() == BotInput.Kind.BLOCK) held = true;
            if (using && a.kind() != BotInput.Kind.STOP_USE && a.kind() != BotInput.Kind.OTHER) {
                if (InputSession.stats && a.kind() == BotInput.Kind.CLICK) in.dbg.swUsing++;
                note(rep, a.kind(), Snapshot.Outcome.DROPPED_USING);
                continue;
            }
            if (in.missLock > 0 && (a.kind() == BotInput.Kind.CLICK || a.kind() == BotInput.Kind.BLOCK)) {
                if (InputSession.stats && a.kind() == BotInput.Kind.CLICK) in.dbg.swMiss++;
                note(rep, a.kind(), Snapshot.Outcome.DROPPED_OTHER);
                continue;
            }
            if (a.kind() == BotInput.Kind.CLICK && !Mouse.canClick(p, in)) {
                note(rep, a.kind(), Snapshot.Outcome.DROPPED_OTHER);
                continue;
            }
            in.splashRefused = false;
            a.run().accept(p);
            note(rep, a.kind(), in.splashRefused ? Snapshot.Outcome.DROPPED_OTHER : Snapshot.Outcome.EXECUTED);
            // 这一下右键误开了别人的界面：当 tick 关掉，接着做本 tick 剩下的动作，这一下留到下一 tick 潜行重发（S2-6）
            // 显式"开这个方块"（openUse）不算误触：本意就是开，属于别人的界面照旧在下一 tick 开头关掉并记入屏蔽表
            if ((a.kind() == BotInput.Kind.USE || a.kind() == BotInput.Kind.USE_ON_BLOCK) && a != open && BotInput.strayMenu(p)) InventoryInput.closeStray(p, in, now, a);
        }
        // 按下循环之后：按住右键的自动重复看此刻（按下处理完）是否在用物品
        if (acts && !deferUse && in.useKey.repeats(in.useHeld, p.isUsingItem())) {
            Mouse.doItemUse(p);
            if (BotInput.strayMenu(p)) InventoryInput.closeStray(p, in, now, new BotInput.Action(BotInput.Kind.USE, Mouse::doItemUse));
        }
        // 容器事务（补给盒"开→取→关"）：盒子由本 tick 的方块右键同步打开，之后按 inv.container 的手速看清、逐下点、关上
        if (txnAllowed && in.txns.pending(io.github.noncontextual.playerecho.brain.core.InvTxn.Menu.CONTAINER)) {
            var boxTxn = in.txns.current();
            var boxTick = in.txns.step(hands, now, hands.containerPace(now));
            if (boxTick.ran()) in.txnTicks++;
            if (boxTick.closed() && boxTxn.finished() && boxTxn.result().done()) in.containerTxnsDone++;
        }
        var request = in.itemRequest;
        in.itemRequest = null;
        if (request != null && request.player() == p && now - request.tick() <= 1 && p.isAlive()) {
            boolean free = ph == InventoryScreen.Phase.CLOSED && !in.netActive && !BotInput.host.equipmentHeld(p)
                    && !p.isSpectator() && !p.isUsingItem() && p.containerMenu == p.inventoryMenu
                    && p.containerMenu.getCarried().isEmpty() && in.slotLock == 0
                    && !in.txns.busy() && todo.isEmpty();
            request.run().accept(in.new ItemFrame(p, request.source(), free, selectedBeforeKeys));
        }
        in.miningHeld = held && acts;
        if (!held || !acts || p.isUsingItem() || in.missLock > 0 || in.standLock || !BotInput.host.digAllowed(p)) in.mining.cancel(p, in.packets);
        if (p.getUseItem() != in.drawingItem) in.drawingItem = ItemStack.EMPTY;
        rep.selectedSlot = p.getInventory().getSelectedSlot();
        ItemStack main = p.getMainHandItem();
        rep.selectedItem = ItemFacts.id(main);
        if (InputSession.stats) BotInput.observer.headAfterActions(p, String.valueOf(rep.selectedItem));
        rep.useTicks = p.getTicksUsingItem();
        // handleInputEvents 末尾 handleBlockBreaking(左键按着)：没按着就把 attackCooldown 清零，之后 tick() 再减 1
        // 界面开着时不跑 handleInputEvents，关闭时重新锁上
        if (!acts || !held) in.missLock = 0;
        else if (in.missLock > 0) in.missLock--;
        if (Dbg.diag() && acted) BotInput.observer.physicsItems(p, in, "动作后");
        if (Dbg.diag()) {
            BotInput.observer.physicsArm(in);
            BotInput.observer.physicsSprint(p, in);
        }
        return ph;
    }

    static void applyHeadMovement(ServerPlayer p, BotInput in, int now, InventoryScreen.Phase ph) {
        long tEdge = BotInput.observer.startTiming();
        boolean keys = InventoryScreen.moves(ph);
        if (keys && !in.netActive && in.prepareAirLook(p, now)) in.commitLook(p);
        boolean flightLookApplied=in.look&&InventoryScreen.looks(ph);
        if (flightLookApplied) {
            p.setYRot(in.yaw);
            p.setXRot(in.pitch);
        }
        // 界面开着时 Keyboard.onKey 不登记按下，打开时 unpressAll：移动、跳、潜行、疾跑键全松
        in.keysNow = keys;
        int fwd = keys ? in.forward : 0, str = keys ? in.strafe : 0;
        int cut = fwd > 0 ? 0 : in.walkStop ? 9 : 10;
        in.edgeDiag = !keys ? 1 : !p.onGround() ? 2 : 0;
        if (keys && p.onGround() && !p.isInWater() && !p.isPassenger()) EdgeYield.edgeSneak(p, in, fwd, str);
        // 离地 / 进水：点一下的习惯重新上膛，落到边上再点（空中不跑 edgeSneak，上一 tick 在边上的标记会一直留着）
        else in.edgeWas = false;
        // 转头有了速度（AimModel）：按键是对着转向前的目标朝向算的，实际走的方向可能偏开，前方危险就不按（B1b）
        in.guard.deferredDrop = false;
        if (in.aim != null && (fwd != 0 || str != 0)) {
            float rad = p.getYRot() * Mth.DEG_TO_RAD;
            double fx = -Mth.sin(rad), fz = Mth.cos(rad);
            in.fallLimit = in.approvedFall;
            boolean hazard;
            try {
                boolean checkedDrop = !InputGuard.OFF && in.descendDropPlan != null && in.descendDropPlan == in.guard.plan
                        && in.look && fwd == 1 && str == 0 && Math.abs(Mth.wrapDegrees(p.getYRot() - in.wantYaw)) < 30;
                hazard = InputHazard.hazardAhead(p, fwd * fx + str * fz, fwd * fz - str * fx, checkedDrop);
            } finally {
                in.fallLimit = 0;
            }
            // 跟路 WALK 步、只是当前朝向的前方危险而路径方向（目标偏航）安全：转到 WALK_ALIGN 内照常走，没到位本 tick 只转头、不算卡住（§2）；
            // 路径方向本身危险照旧松键
            boolean pathSafe = false;
            if (hazard && (in.pathWalk || STEER && in.walkAim) && in.look) {
                float wr = in.wantYaw * Mth.DEG_TO_RAD;
                double wx = -Mth.sin(wr), wz = Mth.cos(wr);
                in.fallLimit = in.approvedFall;
                try {
                    pathSafe = !InputHazard.hazardAhead(p, fwd * wx + str * wz, fwd * wz - str * wx);
                } finally {
                    in.fallLimit = 0;
                }
            }
            // 跟路步、朝向偏出 WALK_ALIGN、沿当前朝向前面是路上没有的 ≥ 2 格落差（没到摔伤，hazardAhead 不拦）而路径方向没有：同样只转头。
            // AimModel 转得慢时按着 W 沿旧朝向走，会从 3 格宽台阶侧面走下去（fix/d1-exec，ac_d1_stair3_b t=159–168：偏 90° 疾跑出东沿）
            if (!hazard && (in.pathWalk || STEER && in.walkAim) && in.look && !io.github.noncontextual.playerecho.brain.control.nav.PathFollow.aligned(p.getYRot(), in.wantYaw, BotInput.WALK_ALIGN) && p.onGround()) {
                float wr = in.wantYaw * Mth.DEG_TO_RAD;
                double wx = -Mth.sin(wr), wz = Mth.cos(wr);
                double ax = fwd * fx + str * fz, az = fwd * fz - str * fx, al = Math.hypot(ax, az), bx = fwd * wx + str * wz, bz = fwd * wz - str * wx, bl = Math.hypot(bx, bz);
                int y = Mth.floor(p.getY() + 0.01);
                var g = EdgeYield.probeGrid(p);
                try {
                    // 改 WASD 时（STEER）落差 ≥ 1 格就算：沿旧朝向从第一级台阶侧面走下去也是偏（ac_d1_stair3 残留）；路径方向同样有 1 格落差（台阶下行）时照走。
                    // 不改 WASD 时落差 ≥ 2 格（maxFall 传 1）
                    // 路径方向是 1 格下行、旧朝向前面却是 ≥ 2 格落差（下台阶时朝向还偏着、沿台阶这一级的侧面走出去）：落差更深的那边同样只转头（11-21 o11/reds ac_d1_stair3_c 盐 6 t=103–119：
                    // 在第 2 级要回第 1 级，朝向偏 50–70° 疾跑出西沿，3 → 1）
                    int mf = STEER ? 0 : 1;
                    pathSafe = al > 1e-6 && bl > 1e-6
                            && (io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.cliffAhead(g, p.getX(), y, p.getZ(), ax / al, az / al, io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.AHEAD, mf, mf)
                                && !io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.cliffAhead(g, p.getX(), y, p.getZ(), bx / bl, bz / bl, io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.AHEAD, mf, mf)
                            || STEER && io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.cliffAhead(g, p.getX(), y, p.getZ(), ax / al, az / al, io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.AHEAD, 1, 1)
                                && !io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.cliffAhead(g, p.getX(), y, p.getZ(), bx / bl, bz / bl, io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.AHEAD, 1, 1));
                } finally {
                    if (Lean.INPUT) g.memoClose();
                }
                hazard = pathSafe;
            }
            if (pathSafe && io.github.noncontextual.playerecho.brain.control.nav.PathFollow.aligned(p.getYRot(), in.wantYaw, BotInput.WALK_ALIGN)) hazard = false;
            else if (pathSafe) {
                in.alignHold = p.level().getServer().getTickCount();
                // 转头没到位：按当前朝向换算出最接近路径方向的 WASD 组合（不是只按 W），那个方向前面没有落差 / 危险就照它走（O11 M6，ac_d1_stair3 残留）
                int k = STEER ? steerKeys(p, in, fwd, str) : -1;
                if (k >= 0) {
                    fwd = k / 3 - 1;
                    str = k % 3 - 1;
                    hazard = false;
                    in.steers++;
                }
            }
            if (hazard) {
                if (InputSession.debug) ModLog.LOG.info("[aim] {} keys held back: hazard along the faced direction yaw={}{}", p.getName().getString(), p.getYRot(), pathSafe ? " (turning)" : "");
                if (fwd > 0) cut = 1;
                fwd = 0;
                str = 0;
            }
        }
        // 搭方块时不挤人（AC-BRIDGE-13）：自己在搭就记下；没在搭、这一 tick 要朝一名正在搭的自己人走、离它不到自己的让位间距 → 不按移动键
        long nowTick = p.level().getServer().getTickCount();
        // 只算搭路（搭路 / 搭路越边）：垫高的柱子列本来按阵位错开、两两不共边（AC-BRIDGE-4），相邻柱子的兵互相让会都垫不上去
        //（0.8.1 首版算上垫高跳，AC-BRIDGE-6 只上去 2 / 5）；垫高跳的挤人由起跳闸（LedgeGuard.jumpGate 的垫高一条）管
        if (in.bridgeRun || in.bridgeEdge) EdgeYield.anyBuildAt = Math.max(EdgeYield.anyBuildAt, in.buildAt = nowTick);
        // 连续让了 YIELD_MAX tick 还没让开（对方一直在搭、或两边都在等）就放行 YIELD_REST tick：柱顶上一名在搭上去格、旁边一名要进自己的格时，
        // 一直让会让后者永远到不了（0.8.1 首版 AC-BRIDGE-6 只上去 3 / 5）
        // 自己在搭 / 在垫高这一步（含走向柱列）不让：让位是执行器之间的礼让，看执行器自己的记录，不看安全意图（走向柱列那一 tick 是 FREE）
        boolean building = in.leg == LedgeGuard.Leg.EDGE_WORK || in.pillarJump;
        boolean yielding = nowTick >= in.yieldRestUntil && !building
                && !(in.leap && !p.onGround()) && (fwd != 0 || str != 0)
                && EdgeYield.yieldToBuilder(p, fwd, str, nowTick);
        in.yieldDiag = fwd == 0 && str == 0 ? 0 : yielding ? 1 : nowTick < in.yieldRestUntil ? 2 : building ? 3 : 4;
        if (yielding) {
            if (fwd > 0) cut = 2;
            fwd = 0;
            str = 0;
            // 让掉助跑也要让掉起跳；已经升空的跳坑不能中途断掉前进。
            if (in.leap) {
                in.require(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.JUMP, io.github.noncontextual.playerecho.brain.control.KeyArbiter.Need.MUST_NOT, "yield");
                in.require(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SNEAK, io.github.noncontextual.playerecho.brain.control.KeyArbiter.Need.MUST, "yield");
            }
            in.buildYield++;
            boolean groundedLeap = in.leap && p.onGround();
            if (EdgeYield.yieldReleases(++in.yieldRun, groundedLeap)) {
                in.yieldRestUntil = nowTick + BotInput.YIELD_REST;
                in.yieldRun = 0;
            } else if (groundedLeap) in.yieldRun = Math.min(in.yieldRun, BotInput.YIELD_MAX + 1);
        } else if (fwd != 0 || str != 0) in.yieldRun = 0;
        // 身体扫掠（AC-IDLE-11）：按这组键 1 tick 再滑到停，碰撞箱会擦进危险格就换一组不擦的键（只在地面上；跳坑冲刺不管）
        if (keys && p.onGround() && !in.leap && !p.isPassenger() && !p.isInWater()
                && (fwd != 0 || str != 0 || p.getDeltaMovement().horizontalDistanceSqr() > 1e-4)) {
            int k = InputHazard.sweepKeys(p, in, fwd, str);
            int f2 = io.github.noncontextual.playerecho.brain.control.nav.BodySweep.forward(k), s2 = io.github.noncontextual.playerecho.brain.control.nav.BodySweep.strafe(k);
            if (f2 != fwd || s2 != str) {
                in.sweeps++;
                if (InputSession.debug) ModLog.LOG.info("[sweep] {} keys {}/{} -> {}/{} at {}", p.getName().getString(), fwd, str, f2, s2, p.position());
                if (fwd > 0 && f2 <= 0) cut = 3;
                fwd = f2;
                str = s2;
            }
        }
        boolean jump = keys && in.jump, sneak = keys && in.sneak, sprintKey = keys && in.sprint;
        // 带方向的跳过对齐闸（KeyArbiter.gate）：按这一 tick 已转到的朝向、当前速度
        // 起跳闸按原版运动模拟（JumpSim，三档速度都落在要去的格上才跳）；模拟只在真有一个带方向的着地跳待放行时才跑。
        // 跳坑（leap）不过：它的起跳点由 SprintJump.gap4 规划、落点由 LedgeGuard.leapSafe 核，4 格坑的 0.85 档本来就跳不过（ac_d1_gap4_mid / far）
        final int jf = fwd, js = str;
        final boolean jsp = sprintKey, jsn = sneak;
        jump = in.arb.gate(jump, p.onGround(), p.getDeltaMovement().x, p.getDeltaMovement().z, p.horizontalCollision,
                !in.leap ? (rx, ry, rz) -> jumpVerdict(p, in, jf, js, jsp, jsn, rx, ry, rz) : null);
        if (keys && in.standLock && (fwd != 0 || str != 0 || sprintKey)) {
            if (fwd > 0) cut = 4;
            fwd = 0;
            str = 0;
            sprintKey = false;
            in.standHolds++;
        }
        // 靠边姿态与起跳闸（LedgeGuard，docs/design/ledge_guard.md）：后果检查之前定潜行与跳，后果检查按这组键推演。
        // safeSneak = 这一 tick 为保命按的潜行，只有一个来源变量：挂边 / 被挤（posture）与跳坑没过核对停在坑边（STOP）同一条规则，和仪态的取舍也只在下面一处
        boolean safeSneak = false;
        in.ledge.legNow = in.leg;
        if (keys && !in.netActive) {
            safeSneak = LedgeGuard.posture(p, in, fwd, str, jump) || LedgeGuard.touchdownClip(p, in);
            sneak |= safeSneak;
            int verdict = LedgeGuard.jumpGate(p, in, fwd, str, jump, sprintKey, sneak);
            if (verdict != LedgeGuard.PASS) {
                LedgeGuard.held(in);
                jump = false;
                // 跳坑起跳没过核对：不跳也不往坑里冲，停在边上（潜行着，带着助跑的冲势不按潜行会滑进坑里）等下一 tick 再核对 / 路径重找
                if (verdict == LedgeGuard.STOP) {
                    if (fwd > 0) cut = 5;
                    fwd = str = 0;
                    sprintKey = false;
                    sneak = safeSneak = true;
                }
            }
        }
        BotInput.observer.timed(InputObserver.Phase.IN_EDGE, tEdge, true);
        // 输入层的后果检查（end_campaign §2.0）：按这一帧的键推演到落地，会掉进虚空 / 摔伤 / 碰进危险格就依次去掉跳、疾跑、前进、侧移
        // 反射接管时不过后果检查（§2.0 对 §2.9 放行：已经在虚空上方，移动键全松，只按空格展开）
        if (keys && !in.netActive) {
            long tg = BotInput.observer.startTiming();
            // 可开翼的空中空格升沿交原版展开。预测只检验会改变身体运动的输入，方向键仍照常核对。
            boolean glidePress = jump && !in.jumpKey.last() && canStartFallFlying(p, in);
            io.github.noncontextual.playerecho.brain.core.MoveGuard.Keys g = InputGuard.check(p, in, fwd, str, jump && !glidePress, sprintKey, sneak);
            BotInput.observer.timed(InputObserver.Phase.IN_GUARD, tg, true);
            if (g != null) {
                if (fwd > 0 && (g.stopSprint() || g.forward() <= 0)) cut = g.stopSprint() ? 6 : 7;
                fwd = g.stopSprint() ? 0 : g.forward();
                str = g.strafe();
                jump = glidePress || g.jump();
                sprintKey = g.sprint();
            }
        }
        // water_exit.md §9
        InputHost.Unit postureUnit = BotInput.host.unit(p);
        if (keys && !in.netActive && postureUnit != null && p.isInLava() && !p.isPassenger()) {
            Vec3 shore = postureUnit.lavaBank(p, now);
            if (shore != null) {
                int k = BotInput.movementToward(shore.x - p.getX(), shore.z - p.getZ(), p.getYRot());
                fwd = BodySweep.forward(k);
                str = BodySweep.strafe(k);
            }
            jump = true;
            sneak = false;
        } else if (postureUnit != null && !p.isInLava()) postureUnit.clearLavaBank();
        // water_exit.md §3、§9
        if (keys && !in.netActive && (in.swimSurfacing || in.atAirPocket) && p.isInWater()) {
            jump = p.isUnderWater();
            if (in.atAirPocket) fwd = str = 0;
            else if (p.isSwimming() && in.sprinting.client() && fwd > 0) fwd = 0;
            sprintKey = sneak = false;
            in.airReflexTicks++;
        } else if (keys && !in.netActive && in.airRescuing) {
            BotInput.SwimKeys rk = BotInput.movementReflexes.swimKeys(p, in);
            if (fwd > 0 && rk.forward() <= 0) cut = 8;
            fwd = rk.forward();
            str = rk.strafe();
            sprintKey = rk.sprint();
            sneak = rk.sneak();
            jump = rk.jump();
            if (rk.driven()) in.swimDriven = true;
            in.airReflexTicks++;
        }
        // 水下换气（SwimRule）：整个人在水下又没按跳 / 潜行时按住跳往上游，不在水下原地待着
        if (keys && !in.netActive && !in.swimDriven && io.github.noncontextual.playerecho.brain.control.nav.SwimRule.surfaceForAir(p.isUnderWater(), jump, sneak, p.isFallFlying(), p.isPassenger())) {
            jump = true;
            in.surfaceJumps++;
        }
        // 仪态的「禁止主动跳 / 潜行」也压过上面结算段里后加的键（换气 / 后果检查 / 边缘）：仪态向仲裁提，仲裁定（KeyArbiter.release / settle）
        var keyPosture = postureUnit == null ? null : postureUnit.keyPosture();
        in.arb.release(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.JUMP, keyPosture != null && keyPosture.jump() == io.github.noncontextual.playerecho.brain.core.Ceremony.Jump.OFF);
        in.arb.release(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SNEAK, keyPosture != null && keyPosture.crouch() == io.github.noncontextual.playerecho.brain.core.Ceremony.Crouch.OFF);
        jump = in.arb.settle(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.JUMP, jump);
        sneak = in.arb.settle(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SNEAK, sneak);
        // 保命的潜行（挂边、被挤向悬崖、跳坑停在坑边）与仪态"禁止主动潜行"的取舍（待作者裁决，ledge_guard §4）：默认保命的压过仪态；
        // -Dplayerecho.ledgeSneakOverCeremony=false 时仪态压过保命（同改前），两种来源一起让
        if (safeSneak && LedgeGuard.SNEAK_OVER_CEREMONY) sneak = true;
        // 坐进非己方入场载具（例如被敌方船 / 矿车困住）：按原生潜行键下坐骑脱困
        Entity ride = p.getVehicle();
        if (ride != null && BotInput.host.entryRide(p)) {
            sneak = jump = sprintKey = false;
            if (ride.getControllingPassenger() != p) fwd = str = 0;
        } else if (keys && ride != null) sneak = true;
        // ClientPlayerEntity.tickMovement：input.tick() 之后、疾跑判定之前，碰撞箱四个角点各推一次（AC-STUCK-2，客户端物理，服务端没有）
        long tp = BotInput.observer.startTiming();
        int pushed = io.github.noncontextual.playerecho.brain.mech.ClientPush.apply(p);
        BotInput.observer.timed(InputObserver.Phase.IN_PUSH, tp, true);
        in.pushes += pushed;
        // 推出给的速度会带到之后几 tick（撞墙时位移被挡、速度还在）：审计上限按 0.91 / tick 衰减地多留一份
        if (Dbg.diag() && in.pushCarry > 1e-3) in.audit.armB += in.pushCarry;
        in.pushCarry = pushed > 0 ? io.github.noncontextual.playerecho.brain.mech.ClientPush.SPEED * pushed : in.pushCarry * 0.91;
        // 审计：推出把一个水平分量设成 ±0.1，速度上限最多多 0.1 / 次（这一份在 arm 之后发生，直接记进本 tick travel 用的那份）
        if (pushed > 0 && Dbg.diag()) in.audit.armB += io.github.noncontextual.playerecho.brain.mech.ClientPush.SPEED * pushed;
        if (pushed > 0 && InputSession.debug) {
            ModLog.LOG.info("[push] {} pushed out x{} at {} ground={}", p.getName().getString(), pushed, p.position(), p.onGround());
        }
        // 用物品只挡开始疾跑，不停止疾跑（shouldStopSprinting 里没有 isBlockedFromSprinting）
        boolean blocked = !MovementAxes.useAllowsSprint(p);
        // ClientPlayerEntity.shouldStopSprinting does not inspect the sprint key (INPUT.md).
        boolean sprintBefore = in.sprinting.client();
        sprintRules(p, in.sprinting, sprintKey, sneak, fwd > 0, blocked);
        in.sprintDiag = cut | (sprintKey ? 16 : 0) | (fwd > 0 ? 32 : 0) | (sprintBefore ? 64 : 0) | (in.sprinting.client() ? 128 : 0)
                | (p.horizontalCollision && !p.minorHorizontalCollision ? 256 : 0) | (p.getFoodData().hasEnoughFood() ? 512 : 0) | Math.min(in.sprintOffWhy, 15) << 10;
        in.headJumpBy = jump ? (in.jumpBy == null ? "?" : in.jumpBy) : null;
        // travel 是客户端算的，用客户端标志；服务端标志在 TAIL 照包语义恢复
        in.travelSprint = in.sprinting.client();
        sprintFlag(p, in.travelSprint);
        in.travelling = true;

        MovementAxes.apply(p, fwd, str);
        in.appliedForward = fwd;
        if (jump && p.onGround() && io.github.noncontextual.playerecho.brain.core.DebugCat.INPUT.on) ModLog.LOG.info("[r3l5-jump] {} t{} by={} fwd={}", p.getName().getString(), now, in.arb.by(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.JUMP), fwd);
        p.setJumping(jump);
        LedgeGuard.takeoff(p, in, fwd, str, jump, sneak, sprintKey, now);
        // 鞘翅展开（START_FALL_FLYING）只在按下空格的那一 tick：上一 tick 没按、不在攀爬，PlayerEntity.checkGliding 能开就开
        if (in.jumpKey.press(jump) && canStartFallFlying(p, in)) {
            p.connection.handlePlayerCommand(new ServerboundPlayerCommandPacket(p, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
        }
        Input input = new Input(fwd > 0, fwd < 0, str > 0, str < 0, jump, sneak, sprintKey);
        if (!input.equals(in.lastPlayerInput)) {
            p.connection.handlePlayerInput(new ServerboundPlayerInputPacket(input));
            in.lastPlayerInput = input;
        }
        // A native rescue lease is acknowledged only after the real look and movement writes above.
        BotInput.movementReflexes.acceptGliderInputs(p,in,now,flightLookApplied,keys&&fwd==in.forward&&str==in.strafe
                &&jump==in.jump&&WorldScope.same(p, in.headWorld));
        // ClientPlayerEntity.tickMovement 702–730: descending in fluid is client travel glue.
        if (p.isInWater() && sneak && p.isAffectedByFluids()) {
            ((io.github.noncontextual.playerecho.mixin.LivingEntityAccessor) p).fakesoldiers$knockDownwards();
        }
        if (io.github.noncontextual.playerecho.brain.Digest.on) digestHead(p, in, now, input, pushed, flightLookApplied);
    }

    /** 珍珠飞多久还没传送就当它没了（tick） */
    static final int PEARL_FLIGHT_MAX = 100;
    /** 冷却查询用的珍珠（类加载时不碰物品注册表：单测里 BotInput 也会被加载） */
    static final class Pearl {
        static final net.minecraft.world.item.ItemStack STACK = new net.minecraft.world.item.ItemStack(Items.ENDER_PEARL);
    }

    /** 战斗技能读本兵这一 tick 的运动阶段（没在输入层里的玩家为 UNKNOWN） */
    public static io.github.noncontextual.playerecho.brain.control.route.MotionFact motionFact(ServerPlayer p) {
        BotInput in = BotInput.of(p.getUUID());
        return in == null ? io.github.noncontextual.playerecho.brain.control.route.MotionFact.UNKNOWN : in.motionFact;
    }

    /** FireworkRocketEntityMixin：自己的烟花这一 tick 推了这名玩家 */
    public static void rocketed(ServerPlayer p) {
        BotInput in = BotInput.active(p);
        if (in != null) in.rocketTick = p.level().getServer().getTickCount();
    }

    /** 由现有状态定阶段（不扫方块 / 实体，碰撞只读实体字段）：烟花推进 &gt; 滑翔 &gt; 珍珠在飞 &gt; 游泳 &gt; 地面 &gt; 起跳（上升）&gt; 下落 */
    static void publishMotion(ServerPlayer p, BotInput in) {
        int now = p.level().getServer().getTickCount();
        boolean cool = p.getCooldowns().isOnCooldown(Pearl.STACK);
        int count = io.github.noncontextual.playerecho.brain.perception.PearlTeleports.count(p.getUUID());
        if (cool && !in.pearlCool) {
            in.pearlTick = now;
            in.pearlCount = count;
        }
        in.pearlCool = cool;
        boolean pearl = count == in.pearlCount && now - in.pearlTick <= PEARL_FLIGHT_MAX;
        if (!pearl) in.pearlTick = Integer.MIN_VALUE / 2;
        Vec3 v = p.getDeltaMovement();
        MotionFact.Phase phase =
                p.isFallFlying() ? now - in.rocketTick <= 1 ? MotionFact.Phase.ROCKET : MotionFact.Phase.GLIDE
                        : pearl ? MotionFact.Phase.PEARL_IN_FLIGHT
                        : p.isInWater() && (p.isSwimming() || !p.onGround()) ? MotionFact.Phase.SWIMMING
                        : p.onGround() || p.onClimbable() || p.isPassenger() ? MotionFact.Phase.GROUND
                        : v.y > 0 ? MotionFact.Phase.LAUNCH : MotionFact.Phase.FALLING;
        // W4-F
        boolean stalled = p.isFallFlying() && p.horizontalCollision && v.length() < io.github.noncontextual.playerecho.brain.control.route.Primitives.GLIDE_STALL_SPEED;
        in.glideStallTicks = stalled ? in.glideStallTicks + 1 : 0;
        in.motionFact = new MotionFact(phase, now, new io.github.noncontextual.playerecho.brain.core.Vec3(p.getX(), p.getY(), p.getZ()),
                new io.github.noncontextual.playerecho.brain.core.Vec3(v.x, v.y, v.z), null, in.glideStallTicks >= io.github.noncontextual.playerecho.brain.control.route.Primitives.GLIDE_STALL_TICKS);
    }

    /** 转头没到位时改按 WASD 组合（-Dplayerecho.steer=false 关：只转头不走，同 fix/d1-exec） */
    static final boolean STEER = !"false".equals(SwitchRegistry.property("playerecho.steer"));
    /** 带方向的跳过闸：按这一 tick 的键（含跳）推演，结论分 OK / SOFT（偏了但不掉）/ HARD（掉下路、摔伤、虚空、危险） */
    static int jumpVerdict(ServerPlayer p, BotInput in, int fwd, int str, boolean sprintKey, boolean sneak, double rx, double ry, double rz) {
        var g = EdgeYield.probeGrid(p);
        try {
            var v = io.github.noncontextual.playerecho.brain.control.nav.JumpSim.check(new io.github.noncontextual.playerecho.brain.mech.GuardWorld(p, g), InputGuard.body(p, in),
                    new io.github.noncontextual.playerecho.brain.core.MoveGuard.Keys(fwd, str, true, sprintKey, sneak), rx, ry, rz);
            in.jumpWhy = v.why();
            return switch (v.why()) {
                case OK -> io.github.noncontextual.playerecho.brain.control.KeyArbiter.OK;
                case OFF_LANE, BEHIND, EDGE -> io.github.noncontextual.playerecho.brain.control.KeyArbiter.SOFT;
                default -> io.github.noncontextual.playerecho.brain.control.KeyArbiter.HARD;
            };
        } finally {
            if (Lean.INPUT) g.memoClose();
        }
    }

    /**
     * 当前朝向下最接近 (fwd, str) 在目标朝向 wantYaw 里那个方向的 WASD 组合，编码 (f + 1) × 3 + (s + 1)；和要去的方向夹角 &gt; 67.5° 或那个方向前面
     * 有 ≥ 1 格落差 / 危险时返回 −1
     */
    static int steerKeys(ServerPlayer p, BotInput in, int fwd, int str) {
        float rad = p.getYRot() * Mth.DEG_TO_RAD, wr = in.wantYaw * Mth.DEG_TO_RAD;
        double fx = -Mth.sin(rad), fz = Mth.cos(rad), wx = -Mth.sin(wr), wz = Mth.cos(wr);
        double bx = fwd * wx + str * wz, bz = fwd * wz - str * wx, bl = Math.hypot(bx, bz);
        if (bl < 1e-6) return -1;
        int best = -1;
        double bestDot = Math.cos(Math.toRadians(67.5));
        // 不往后退（S 组合把身体往回带，下一 tick 又要转回来）
        for (int f = 0; f <= 1; f++)
            for (int s2 = -1; s2 <= 1; s2++) {
                if (f == 0 && s2 == 0) continue;
                double cx = f * fx + s2 * fz, cz = f * fz - s2 * fx, cl = Math.hypot(cx, cz);
                double dot = (cx * bx + cz * bz) / (cl * bl);
                if (dot > bestDot + 1e-9) {
                    bestDot = dot;
                    best = (f + 1) * 3 + s2 + 1;
                }
            }
        if (best < 0) return -1;
        int f = best / 3 - 1, s2 = best % 3 - 1;
        double cx = f * fx + s2 * fz, cz = f * fz - s2 * fx, cl = Math.hypot(cx, cz);
        if (InputHazard.hazardAhead(p, cx, cz)) return -1;
        var g = EdgeYield.probeGrid(p);
        try {
            int y = Mth.floor(p.getY() + 0.01);
            // 两倍前探：一格宽的路上斜着的组合会把身体带到沿上（ac_d1_edge_pass_no_sneak 挂边的习惯潜行 1 tick）
            if (io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.cliffAhead(g, p.getX(), y, p.getZ(), cx / cl, cz / cl, 2 * io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.AHEAD, 0, 0)) return -1;
        } finally {
            if (Lean.INPUT) g.memoClose();
        }
        return best;
    }

    static boolean canStartFallFlying(ServerPlayer p, BotInput in) {
        return !in.standLock && !p.onGround() && !p.isFallFlying() && !p.onClimbable() && !p.isInWater()
                && !p.getAbilities().flying && ((io.github.noncontextual.playerecho.mixin.LivingEntityAccessor) p).fakesoldiers$canGlide();
    }

    /** 输入摘要 I h 行（-Pdigest，tick_profile.md §15 B 逐位相同的证据）：这一 tick 最终的移动输入、朝向、速度、选格与动作结果 */
    static void digestHead(ServerPlayer p, BotInput in, int now, Input input, int pushed, boolean looked) {
        Snapshot.ActionReport r = in.report;
        Vec3 v = p.getDeltaMovement();
        StringBuilder b = new StringBuilder(160).append("h ")
                .append(input.forward() ? 'F' : '-').append(input.backward() ? 'B' : '-').append(input.left() ? 'L' : '-').append(input.right() ? 'R' : '-')
                .append(input.jump() ? 'J' : '-').append(input.shift() ? 'S' : '-').append(input.sprint() ? 'P' : '-')
                .append(' ').append(Integer.toHexString(Float.floatToRawIntBits(p.xxa))).append(',').append(Integer.toHexString(Float.floatToRawIntBits(p.zza)))
                .append(' ').append(Integer.toHexString(Float.floatToRawIntBits(p.getYRot()))).append(',').append(Integer.toHexString(Float.floatToRawIntBits(p.getXRot())))
                .append(looked ? " L" : " -").append(in.travelSprint ? 'S' : '-').append(p.isSprinting() ? 's' : '-')
                .append(' ').append(Long.toHexString(Double.doubleToRawLongBits(v.x))).append(',').append(Long.toHexString(Double.doubleToRawLongBits(v.y)))
                .append(',').append(Long.toHexString(Double.doubleToRawLongBits(v.z)))
                .append(" sel=").append(p.getInventory().getSelectedSlot()).append(" att=").append(r.attack).append(" use=").append(r.use).append(" sel=").append(r.select)
                .append(" hit=").append(r.hitId).append(" push=").append(pushed).append(" menu=").append(p.containerMenu.containerId)
                .append(" using=").append(p.isUsingItem() ? p.getUseItemRemainingTicks() : -1);
        io.github.noncontextual.playerecho.brain.Digest.input(p.getName().getString(), now, b.toString());
    }

    /** 输入摘要 I t 行：移动包结算之后的位置、摔落距离、着地、撞墙 */
    static void digestTail(ServerPlayer p) {
        StringBuilder b = new StringBuilder(96).append("t ")
                .append(Long.toHexString(Double.doubleToRawLongBits(p.getX()))).append(',').append(Long.toHexString(Double.doubleToRawLongBits(p.getY())))
                .append(',').append(Long.toHexString(Double.doubleToRawLongBits(p.getZ())))
                .append(" fall=").append(Long.toHexString(Double.doubleToRawLongBits(p.fallDistance))).append(p.onGround() ? " G" : " -")
                .append(p.horizontalCollision ? 'C' : '-').append(p.isSprinting() ? 'S' : '-').append(" hp=").append(Float.floatToRawIntBits(p.getHealth()));
        io.github.noncontextual.playerecho.brain.Digest.input(p.getName().getString(), p.level().getServer().getTickCount(), b.toString());
    }

    /** 同 tick 多个同类动作时，执行过一次就算执行 */
    static void note(Snapshot.ActionReport r, BotInput.Kind kind, Snapshot.Outcome o) {
        if (kind == BotInput.Kind.CLICK && r.attack != Snapshot.Outcome.EXECUTED) r.attack = o;
        else if ((kind == BotInput.Kind.USE || kind == BotInput.Kind.USE_ON_BLOCK) && r.use != Snapshot.Outcome.EXECUTED) r.use = o;
    }

    /**
     * 照 ClientPlayerEntity.tickMovement 的疾跑段、canStartSprinting / shouldStopSprinting / shouldStopSwimSprinting（1.21.11），
     * 作用在客户端标志上。潜行姿态在 HEAD 时还是上一 tick 的（服务端 updatePose 在之后），与客户端在 input.tick() 之前算姿态一致。
     */
    static void sprintRules(ServerPlayer p, ClientSprint cs, boolean sprintKey, boolean sneakKey, boolean hasForward, boolean blocked) {
        boolean flying = p.getAbilities().flying;
        Entity vehicle = p.getVehicle();
        boolean canSprint = !p.hasEffect(MobEffects.BLINDNESS)
                && (vehicle != null ? vehicle.canSprint() && vehicle.getControllingPassenger() == p
                        : p.getFoodData().hasEnoughFood() || p.getAbilities().mayfly)
                && (flying || !p.isInShallowWater());
        boolean slowed = p.isCrouching() || p.isVisuallyCrawling();
        boolean startable = hasForward && canSprint && !blocked
                && (!p.isFallFlying() || p.isUnderWater()) && (!slowed || p.isUnderWater());
        boolean stop = p.isSwimming()
                ? p.hasEffect(MobEffects.BLINDNESS)
                        || !(p.getFoodData().hasEnoughFood() || p.getAbilities().mayfly) || !p.isInWater() || !hasForward && !p.onGround() && !sneakKey
                : !canSprint || !hasForward || p.horizontalCollision && !p.minorHorizontalCollision;
        cs.tick(startable, sprintKey, stop);
    }

    /** 只在值变了才改：setSprinting(true) 每次都重挂疾跑速度修饰符，移速属性被标记同步，每个同步周期多发一个属性包 */
    static void sprintFlag(ServerPlayer p, boolean sprinting) {
        if (p.isSprinting() != sprinting) p.setSprinting(sprinting);
    }

    /**
     * tick 末 sendSprintingPacket，服务端下一 tick 起照包里的状态。travel 期间服务端标志被 knockbackTarget 清掉（蓄力刺击）
     * 也是服务端真实发生的，照实记下，不能被换回的值盖掉。
     */
    static void endTravel(ServerPlayer p, BotInput in) {
        if (!in.travelling) return;
        in.travelling = false;
        if (in.travelSprint && !p.isSprinting()) in.sprinting.serverIs(false);
        sprintFlag(p, in.sprinting.server());
        ClientSprint.Packet packet = in.sprinting.send();
        if (packet != ClientSprint.Packet.NONE) p.connection.handlePlayerCommand(new ServerboundPlayerCommandPacket(p,
                packet == ClientSprint.Packet.START ? ServerboundPlayerCommandPacket.Action.START_SPRINTING : ServerboundPlayerCommandPacket.Action.STOP_SPRINTING));
    }

    /** Send the travelled position through onPlayerMove for fall settlement and throw movement inheritance. */
    public static void afterTick(ServerPlayer p) {
        BotInput in = BotInput.active(p);
        if (in == null) return;
        if (!WorldScope.same(p, in.headWorld)) {
            // 换了维度：下落不结算，服务端标志照样换回
            endTravel(p, in);
            return;
        }
        long t = BotInput.observer.startTiming();
        try {
            tail(p, in);
        } catch (RuntimeException ex) {
            drop(p, in, ex);
        }
        if (t != 0 && in.parked) BotInput.observer.timed(InputObserver.Phase.S_IN_IDLE, t, false);
        if (InputSession.stats) BotInput.observer.afterMove(p);
    }

    /** [fall] 的限频：签名 = 着地、撞墙、刚进下落、摔落距离减少；N = 5 tick（一次 10 格下落约 20 tick，留 4–5 行与落地那一行） */
    static final int FALL_EVERY = 5;
    static final Dbg.Gate FALL_LOG = new Dbg.Gate(FALL_EVERY);
    static void tail(ServerPlayer p, BotInput in) {
        // 审计按 travel 时的移速（客户端疾跑标志）推上限，在恢复服务端标志之前
        if (Dbg.diag()) {
            long ta = BotInput.observer.startTiming();
            BotInput.observer.physicsTail(p, in);
            BotInput.observer.timed(InputObserver.Phase.IN_AUDIT, ta, false);
        } else in.audit.reset();
        endTravel(p, in);
        double fallBefore = p.fallDistance;
        long ts = BotInput.observer.startTiming();
        in.motion.send(p);
        BotInput.observer.timed(InputObserver.Phase.IN_SEND, ts, true);
        LedgeGuard.afterMove(p, in, p.level().getServer().getTickCount());
        in.fallBefore = fallBefore;
        in.fallAfter = p.fallDistance;
        in.fallTick = p.level().getGameTime();
        // 4m 现场追查（作者 10-28：2 格坎 fall=4.03，GameTest 同地形复现不出）：摔落距离过 2.5 时记下包前后的值。
        // 限频（tick_profile.md §15 A）：一次下落里逐 tick 一行（实机 3.4 行 / tick）→ 进入下落、着地 / 撞墙变化、摔落距离没有照常增加
        // （减少或清零 = 结算 / 落地）那一 tick 照打，其余最多每 FALL_EVERY tick 一行；中间压掉的行数附在下一行行尾
        if (InputSession.debug && (p.fallDistance > 2.5 || fallBefore > 2.5)) {
            long sig = Dbg.sig(Dbg.sig(Dbg.sig(Dbg.sig(0, p.onGround()), p.horizontalCollision), fallBefore <= 2.5), p.fallDistance < fallBefore);
            if (FALL_LOG.pass(p, sig, p.level().getGameTime()))
                ModLog.LOG.info("[fall] {} y={} vy={} ground={} hcol={} fall {}->{} pos={}{}", p.getName().getString(),
                        String.format(java.util.Locale.ROOT, "%.3f", p.getY()), String.format(java.util.Locale.ROOT, "%.3f", p.getDeltaMovement().y),
                        p.onGround(), p.horizontalCollision, String.format(java.util.Locale.ROOT, "%.3f", fallBefore),
                        String.format(java.util.Locale.ROOT, "%.3f", p.fallDistance), p.blockPosition().toShortString(), FALL_LOG.suffix());
        }
        if (Dbg.diag()) BotInput.observer.physicsSprintSent(p, in);
        if (io.github.noncontextual.playerecho.brain.Digest.on) digestTail(p);
    }
}
