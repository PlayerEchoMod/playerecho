package io.github.noncontextual.playerecho.input;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Drop;
import io.github.noncontextual.playerecho.brain.core.Flick;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.InvOp;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Steer;
import io.github.noncontextual.playerecho.brain.perception.ItemFacts;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.reflex.OffhandSwap;
import io.github.noncontextual.playerecho.brain.skill.sustain.Eat;
import java.util.List;
import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.phys.Vec3;

/**
 * 仲裁结果写进 BotInput（docs/SKILLS.md §2.1 g）。未分到的通道保持 release() 之后的默认值（§5.1）。
 * 鼠标通道：legacy 捆带着旧代码入队的原动作（含挖掘坐标、放块面），按原样重新入队；
 * 没带动作的按键（仲裁器 lookahead 补的松右键）照 BotInput 的单次动作翻译。右键 HOLD 在已经用着物品时不再按一次（按住的键不是新的按下）。
 * HOTBAR 的 InvTxn（背包 / 容器事务，S2-6）交给输入层的事务执行器；单个 InvOp（关背包等）照旧翻译成开背包、点格子、关背包。
 * Eat 的选格（#heal / #heal.enchanted / #food）选不上（快捷栏没有、换副手选格锁内）时同一捆的右键也不按，免得按着别的物品右键。
 */
public final class InputWriter {
    /** 旧路径 LOOK 的值：look = false 时 yaw / pitch 无意义但照样比较，旧代码不会只改其一；steady = 本 tick 没有目标（看路，AimModel 不加跟踪漂移） */
    /** 旧路径 LOOK 的值；tol = 视觉修正容差（度，0 = 不修），旧代码自己设了 aimSteady / aimTol（搭路看固定的面）时带过来（0.8.0 part 9） */
    public record Look(boolean look, float yaw, float pitch, boolean steady, double tol) {}

    /** 旧路径 HOTBAR 的值：选格、F、换副手锁 */
    public record Hotbar(int select, boolean swap, int slotLock) {}

    /** 一次甩准星的最大角度（度）：作者单 tick 转动 p99 41.5°（replay_2026-10-26 §2），取 35° */
    static final double FLICK_MAX = 35;

    private InputWriter() {}

    public static void write(ServerPlayer p, BotInput in, List<Intent> granted, Map<Intent, List<BotInput.Action>> actions) {
        Steer steer = null;
        SkillRun dropRun = null, lookRun = null;
        in.descendDropPlan = null;
        List<BotInput.Action> orbitRocketActions=List.of(), escapeRocketActions=List.of();
        boolean escapeLook=false;
        IntentClaim steerClaim = null;
        boolean sprintingNow = BotInput.clientSprinting(p);
        if (p.isInWater() && in.waterSprintWas && !sprintingNow) in.waterSprintAfter = p.level().getServer().getTickCount() + WATER_SPRINT_DWELL;
        in.waterSprintWas = sprintingNow;
        for (Intent it : granted) {
            // 这一捆写的通道带它的认领（M5 整帧仲裁：通道已由技能认领系统分好，认领排在前面的提议留下）
            in.claim = new IntentClaim(it);
            boolean orbitRocket=it.plan()!=null&&io.github.noncontextual.playerecho.brain.skill.mace.FlightContinuation.LOITER_ROCKET.equals(it.plan().why());
            boolean escapeRocket=it.plan()!=null && "airEscapeRocket".equals(it.plan().why());
            escapeLook |= it.plan()!=null && "airEscapeCourse".equals(it.plan().why()) && it.has(Channel.LOOK);
            int actionStart=orbitRocket||escapeRocket?in.actionCount():0;
            boolean noUse = false;
            // 计划内的离地（end_campaign §2.0）：带移动键 / 跳的那一捆的计划交给输入层的后果检查
            if (it.plan() != null && (it.has(Channel.MOVE_PLANAR) || it.has(Channel.JUMP))) in.leave(it.plan());
            // 短程跳走下坑沿（FollowLift.HOP_WALK_OFF）：鞘翅已穿好，下一 tick 在空中开翼；悬崖拦截放行（同「决定跳下」，危险格、传送门照拦）
            if (it.plan() != null && io.github.noncontextual.playerecho.brain.skill.mace.FollowLift.HOP_WALK_OFF.equals(it.plan().why()) && it.has(Channel.MOVE_PLANAR)) in.hopLaunch = true;
            for (Channel c : it.channels()) {
                Object v = it.get(c);
                switch (c) {
                    case MOVE_PLANAR -> {
                        in.moveBy = it.owner() instanceof SkillRun r ? r.skill.id() : String.valueOf(it.owner());
                        if (waterFight(p, it)) in.require(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SNEAK, io.github.noncontextual.playerecho.brain.control.KeyArbiter.Need.MUST_NOT, "waterFight");
                        // 下高处（Descend）走向出口、走下边缘：计划内离开，输入层不替它按靠边潜行（潜行会把出口那几步拖慢，鞘翅起飞时水平速度不够）
                        if ("descend".equals(in.moveBy)) in.leave(null);
                        if (v instanceof Steer st) {
                            steer = st;
                            steerClaim = (IntentClaim) in.claim;
                        } else if (v instanceof Drop d) {
                            // 决定跳下：这一 tick 的悬崖拦截放到底（危险格、传送门照拦）
                            in.proposeMove(in.moveBy, d.forward(), 0);
                            in.approvedFall = 4096;
                            in.leave(null);
                            if (d.forward() == 1 && it.owner() instanceof SkillRun r
                                    && r.skill.underlying() instanceof io.github.noncontextual.playerecho.brain.skill.mobility.Descend descend
                                    && descend.active() && "WALK".equals(descend.phaseName()) && it.plan() != null && it.plan().land() != null) {
                                dropRun = r;
                                in.descendDropPlan = it.plan();
                            }
                        } else {
                            Move m = (Move) v;
                            in.proposeMove(in.moveBy, m.forward(), m.strafe());
                        }
                    }
                    case JUMP -> {
                        // 旧路径写的带方向的跳经帧差变成布尔意图：方向从撤回前带回来（BotInput.echoJumpDir）
                        if ((Boolean) v && in.echoJumpDir != null) in.proposeJump(owner(it), in.echoJumpDir[0], in.echoJumpDir[1]);
                        else in.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.JUMP, owner(it), (Boolean) v);
                        if (in.jump && in.jumpBy == null) in.jumpBy = it.owner() instanceof SkillRun r ? r.skill.id() : String.valueOf(it.owner());
                        if (in.jump && it.owner() instanceof SkillRun r && r.skill.id().equals("jumpReset")) in.jrJump = true;
                    }
                    case SPRINT -> {
                        // 水里技能不开关疾跑，疾跑由游泳控制管（design/threat_1201.md §5）
                        in.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SPRINT, owner(it),
                                (Boolean) v && !(waterFight(p, it) && p.level().getServer().getTickCount() < in.waterSprintAfter));
                    }
                    case SNEAK -> in.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SNEAK, owner(it), (Boolean) v);
                    case LOOK -> {
                        lookRun = it.owner() instanceof SkillRun r ? r : null;
                        in.lookBy = it.owner() instanceof SkillRun r ? r.skill.id() : String.valueOf(it.owner());
                        if (v instanceof Aim a) {
                            BotInput.proposeFace(p, in.lookBy, new Vec3(a.at().x(), a.at().y(), a.at().z()), a.tolDeg());
                            in.aimTol = a.tolDeg();
                            in.aimSteady = a.steady();
                            in.aimBox = a.box();
                        } else if (v instanceof Look l) {
                            in.proposeLook(in.lookBy, l.look(), l.yaw(), l.pitch());
                            // 旧代码的视角：没有目标时是看路 / 看喊话的方向，不加跟踪漂移
                            in.aimSteady = l.steady();
                            in.aimTol = l.tol();
                            in.aimBox = null;
                        } else {
                            throw new IllegalArgumentException("LOOK " + v);
                        }
                    }
                    case HOTBAR -> {
                        String by = it.owner() instanceof SkillRun r ? r.skill.id() : String.valueOf(it.owner());
                        in.selectBy = v instanceof Hotbar && in.holdBy != null ? by + "(" + in.holdBy + ")" : by;
                        if (v instanceof Hotbar h) {
                            in.proposeHotbar(by, h.select(), h.swap(), h.slotLock());
                        } else if (ItemIds.HEAL.equals(v) || ItemIds.HEAL_ENCHANTED.equals(v) || ItemIds.FOOD.equals(v)) {
                            noUse = !eatSlot(p, in, by, BotInput.host.foodSlot(p, (String) v));
                        } else if (v instanceof InvOp op) {
                            switch (op.kind()) {
                                case OPEN -> InventoryInput.openInventory(p);
                                case PICKUP -> {
                                    if (p.containerMenu == p.inventoryMenu) InventoryInput.clickSlot(p, op.slot(), 0, ClickType.PICKUP);
                                }
                                case CLOSE -> {
                                    // 提交方关背包 = 放弃进行中的事务（S2-6）：开着当场关
                                    InventoryInput.abortTxn(p, io.github.noncontextual.playerecho.brain.core.AtomResult.premiseLost("closed by owner"));
                                    InventoryInput.closeInventory(p);
                                }
                                case PLAYER_SWAP -> {
                                    if (p.containerMenu == p.inventoryMenu) InventoryInput.clickSlot(p, op.slot(), op.argument(), ClickType.SWAP);
                                }
                                case SHULKER_TAKE, CONTAINER_DEPOSIT, THROW, PICKUP_HALF, QUICK_MOVE -> throw new IllegalArgumentException(op.kind() + " only inside an InvTxn");
                                case SHULKER_QUICK_MOVE -> {
                                    if (p.containerMenu instanceof net.minecraft.world.inventory.ShulkerBoxMenu && p.containerMenu.containerId == op.argument())
                                        InventoryInput.clickSlot(p, op.slot(), 0, ClickType.QUICK_MOVE);
                                }
                            }
                        } else if (v instanceof io.github.noncontextual.playerecho.brain.core.InvTxn t) {
                            // 背包 / 容器事务（invTxn，S2-6）：下一 tick HEAD 由输入层按 inv.stepGap 执行
                            InventoryInput.submitTxn(p, t);
                        } else if (v instanceof io.github.noncontextual.playerecho.brain.core.DropKey dk) {
                            // drop 原子（S3-2 D6）：数字键选格、同一 tick Ctrl-Q（原版 handleInputEvents 先处理数字键再处理丢弃键）；换副手的选格锁内不按
                            if (in.slotLock == 0) {
                                in.proposeSelect(by, dk.slot());
                                BotInput.dropSelected(p, true);
                            }
                        } else if (v instanceof io.github.noncontextual.playerecho.brain.core.HotbarSlot hs) {
                            // 空闲滚快捷栏 / 换空手：数字键选格，换副手的选格锁内不抢
                            // SHORT1211 §3–4：带锁的已在这一格时续锁；高档压过低档上的锁
                            boolean mine = hs.lock() && p.getInventory().getSelectedSlot() == hs.slot();
                            boolean over = it.band().value > in.slotLockBand, own = by.equals(in.slotLockBy);
                            if (in.slotLock == 0 || mine || over || own) {
                                if (in.proposeSelect(by, hs.slot())) {
                                    if (hs.lock()) { in.slotLock = Math.max(in.slotLock, 2); in.slotLockBand = it.band().value; in.slotLockBy = by; }
                                    else if (over || own) { in.slotLock = 0; in.slotLockBand = Integer.MAX_VALUE; in.slotLockBy = null; }
                                }
                            }
                            else noUse = p.getInventory().getSelectedSlot() != hs.slot();
                        } else if (OffhandSwap.F.equals(v)) {
                            in.proposeSwap(by, 1);
                        } else if (v instanceof String cls && cls.startsWith("#")) {
                            hold(p, by, cls.substring(1));
                        } else if (v instanceof String item) {
                            select(p, in, by, item);
                        } else {
                            throw new IllegalArgumentException("HOTBAR " + v);
                        }
                    }
                    case MOUSE_L, MOUSE_R -> {
                        if (v instanceof Flick f) {
                            Vec3 at = new Vec3(f.at().x(), f.at().y(), f.at().z());
                            // 甩准星是两 tick 之间的一次鼠标移动：走 AimModel 的兵甩角超过 FLICK_MAX 就做不到，按当前准星点一下（B1b，审计）
                            float[] r = Sight.rotationTo(p, at);
                            double off = Math.hypot(Mth.wrapDegrees(r[0] - p.getYRot()), r[1] - p.getXRot());
                            BotInput.attackHolding(p, in.aim == null || off <= FLICK_MAX ? at : null, wields(it));
                            continue;
                        }
                        if (c == Channel.MOUSE_L && v == Button.CLICK && it.airSwing) {
                            BotInput.airSwing(p);
                            continue;
                        }
                        if (c == Channel.MOUSE_R && noUse) continue;
                        if (c == Channel.MOUSE_R && it.chargedItem != null && it.get(Channel.HOTBAR) instanceof io.github.noncontextual.playerecho.brain.core.HotbarSlot slot) {
                            in.drawSlot = slot.slot();
                            in.drawItem = it.chargedItem;
                            in.drawFire = v == Button.RELEASE;
                        }
                        if (c == Channel.MOUSE_R && v == Button.HOLD && it.passiveShield) {
                            BotInput.holdIdleShield(p);
                            continue;
                        }
                        if (c == Channel.MOUSE_R && v == Button.CLICK && it.openBlock && !actions.containsKey(it)) {
                            BotInput.proposeOpenBlock(p, owner(it));
                            continue;
                        }
                        if (c == Channel.MOUSE_R && v == Button.HOLD) BotInput.proposeHoldUse(p, owner(it));
                        if (actions.containsKey(it)) continue;
                        press(p, owner(it), c, (Button) v, it);
                    }
                }
            }
            List<BotInput.Action> queued = actions.get(it);
            if (queued != null) for (BotInput.Action a : queued) in.replay(a);
            if(orbitRocket)orbitRocketActions=in.actionsSince(actionStart);
            if(escapeRocket)escapeRocketActions=in.actionsSince(actionStart);
        }
        in.claim = null;
        // The actual arbitrated look must belong to the same descent, not an unrelated facing request.
        if (dropRun == null || dropRun != lookRun) in.descendDropPlan = null;
        // B1b：目标朝向经 AimModel 换成本 tick 实际转到的朝向；世界方向的移动按这个朝向量化，所以排在它之后
        in.commitLook(p);
        BotInput.host.guardMotors(p, in, granted, escapeLook, escapeRocketActions, orbitRocketActions);
        if(in.awaitFlightResume)in.flightResumeWrittenAt=followLiftGranted(granted)?p.level().getServer().getTickCount():Long.MIN_VALUE;
        if (steer != null) {
            in.claim = steerClaim;
            BotInput.proposeSteer(p, in.moveBy, new Vec3(steer.dx(), 0, steer.dz()));
            in.claim = null;
        }
    }

    /** 一捆的认领：排序照技能认领系统（brain/core/Arbiter 的 band → subPriority → 注册顺序），M5 不另设优先级 */
    record IntentClaim(Intent it) implements io.github.noncontextual.playerecho.brain.control.ChannelArbiter.Claim {
        @Override
        public boolean outranks(io.github.noncontextual.playerecho.brain.control.ChannelArbiter.Claim other) {
            return other instanceof IntentClaim o && io.github.noncontextual.playerecho.brain.core.Arbiter.outranks(it, o.it);
        }
    }

    public static boolean followLiftGranted(List<Intent> granted) {
        for(var move:granted) {
            if(!(move.owner() instanceof SkillRun run) || !run.skill.id().equals("followLift") || !move.has(Channel.MOVE_PLANAR)
                    || !move.has(Channel.JUMP) || move.plan()==null || !move.plan().flight() || !"followLift".equals(move.plan().why()))continue;
            for(var look:granted)if(look.owner()==move.owner() && look.has(Channel.LOOK))return true;
        }
        return false;
    }

    /** Eat 的选格：照旧 Survival.startEating，换副手的选格锁内不选（也不吃）；返回选上了 */
    private static boolean eatSlot(ServerPlayer p, BotInput in, String by, int slot) {
        if (slot < 0 || in.slotLock > 0) return false;
        in.proposeSelect(by, slot);
        return true;
    }

    /** 武器类选择器（#sword、#axe）：快捷栏第一把该类武器，照 BotInput.hold 的规矩，换副手的选格锁内不抢 */
    private static void hold(ServerPlayer p, String by, String cls) {
        BotInput.proposeHold(p, by, BotInput.hotbar(p, s -> cls.equals(ItemFacts.itemClass(s))));
    }

    /**
     * 物品 id 选择器：执行这一 tick 按当前背包查格号（§4.2）。现在只有换副手序列（选格 → 下一 tick F）会申请，
     * 照旧换副手序列（原 Survival.offhand，S2a 删）选格锁 2 tick、F 锁 1 tick，锁内旧代码的 hold() 不抢选格。
     */
    private static void select(ServerPlayer p, BotInput in, String by, String item) {
        int slot = BotInput.hotbar(p, s -> !s.isEmpty() && BuiltInRegistries.ITEM.getKey(s.getItem()).toString().equals(item));
        if (slot < 0) return;
        if (in.proposeSelect(by, slot)) { in.slotLock = 2; in.slotLockBand = Integer.MAX_VALUE; in.slotLockBy = null; }
    }

    /**
     * 左键单击执行时主手要满足什么：捆里 HOTBAR 是近战武器类（#sword / #axe / #mace）就要拿着这一类；别的（选格、事务、没写）也不拿食物挥
     * （吃完东西手还停在金苹果上，P1217e）
     */
    static WieldLog.Want wields(Intent it) {
        if (it.get(Channel.HOTBAR) instanceof String cls && (cls.equals(ItemIds.SWORD) || cls.equals(ItemIds.AXE) || cls.equals(ItemIds.MACE))) {
            String want = cls.substring(1);
            return new WieldLog.Want(cls, s -> want.equals(ItemFacts.itemClass(s)));
        }
        return new WieldLog.Want("not food", s -> !s.has(net.minecraft.core.component.DataComponents.FOOD));
    }

    private static void press(ServerPlayer p, String by, Channel c, Button b, Intent it) {
        if (c == Channel.MOUSE_L) {
            if (b == Button.CLICK) BotInput.attackHolding(p, null, wields(it));
            else if (b == Button.HOLD) BotInput.proposeHoldAttack(p, by);
            else if (b != Button.RELEASE) throw new IllegalArgumentException("MOUSE_L " + b);
        } else if (b == Button.HOLD) {
            BotInput.proposeHoldUse(p, by);
        } else if (b == Button.RELEASE) {
            BotInput.proposeStopUse(p, by);
        } else {
            BotInput.proposeUseOnBlock(p, by);
        }
    }

    /** 请求键的来源名：技能 id，不是技能时照对象名 */
    /** 水中交战掉出疾跑（游泳姿态）后，至少这么多 tick 才再按疾跑（design/threat_1201.md §5） */
    static final int WATER_SPRINT_DWELL = 30;

    /** 水里由交战技能驱动：不潜行下潜；疾跑击中照打，但掉出疾跑后停留 WATER_SPRINT_DWELL（design/threat_1201.md §5） */
    private static boolean waterFight(ServerPlayer p, Intent it) {
        return p.isInWater() && it.owner() instanceof SkillRun r && (r.purpose == io.github.noncontextual.playerecho.brain.core.Purpose.ATTACK || r.purpose == io.github.noncontextual.playerecho.brain.core.Purpose.ENGAGE
                || r.skill.id().startsWith("sprintHit"));
    }

        private static String owner(Intent it) {
        return it.owner() instanceof SkillRun r ? r.skill.id() : String.valueOf(it.owner());
    }
}
