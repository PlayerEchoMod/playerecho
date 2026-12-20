package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.kits.NullKits;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.input.Hands;
import io.github.noncontextual.playerecho.input.HostFetch;
import io.github.noncontextual.playerecho.world.BlockPreference;

import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;


/**
 * 假人兵的被动行为，照真人玩家的习惯：
 * - 回血 / 饥饿：所有单位走 brain 的 Sustain + Eat（docs/SKILLS.md §4.7）；这里只剩它们用的选格函数。
 * - 副手：这里只剩平时放什么的分类（Offhand）；换副手归 brain 的 TotemSwap + EquipmentNormalizer。
 * - 地形（所属队伍允许改地形时）：只由路径的第二阶段步骤调用（docs/NAVIGATION.md §8）：垫高、搭路、挖开挡路的方块。
 *   放方块 = 选末地石、准星对准相邻方块的面右键；挖 = 选最快的工具、准星对准按住左键，原版破坏进度（输入进度见 docs/INPUT.md）。
 * - 闲时：在站位附近随机走动、东张西望。
 * 全部经 BotInput 按键执行；物品按类型在快捷栏里找，默认 kit 的固定格（NullKits.APPLE_SLOT / FOOD_SLOT / BLOCK_SLOT）优先，
 * 改过的 kit 换了格也能找到；快捷栏没有就不做这件事。
 */
public final class Survival {

    /** 每名假人一份 */
    public static final class State {
        boolean eating;
        boolean healing;
        /** 这一 tick 刚看到 hurtTime 上涨（对手在自己之后 tick 时是 10，之前是 9） */
        public boolean freshHit;
        /** 最近单下最大掉血（含吸收），缓慢衰减；用来判断"会不会被一下打死" */
        public float maxHit = 4f;
        /** 这一 tick 新挨的这一下掉了多少血（含吸收；没挨打为 0） */
        public float lastDrop;
        private int prevHurt;
        private float prevHp;
        public BlockPos pillarBase;
        public int pillarWait;
        /** 这一格连续几跳没升过 1 格（AC-STUCK-3） */
        public int pillarFails;
    }

    private Survival() {}

    /** 每 tick 开头调用一次 */
    public static void observe(ServerPlayer p, State st) {
        float hp = p.getHealth() + p.getAbsorptionAmount();
        st.freshHit = p.hurtTime > st.prevHurt;
        st.lastDrop = st.freshHit ? Math.max(0f, st.prevHp - hp) : 0f;
        if (st.freshHit && st.prevHp > hp) st.maxHit = Math.max(st.maxHit, st.prevHp - hp);
        else st.maxHit = Math.max(4f, st.maxHit * 0.998f);
        st.prevHurt = p.hurtTime;
        st.prevHp = hp;
    }

    // ---------------- 吃东西 ----------------

    /**
     * 快捷栏里满足 match 的格：默认 kit 的固定格 home 优先，否则第一个；没有返回 -1。
     * 只在背包主区的不在这里补（hotbar_v2 §2：要用时由技能 / 大脑的取物原子 Fetch 当场拿，快照的 inv.where 读 {@link #packSlot}）
     */
    private static int slot(ServerPlayer p, int home, Predicate<ItemStack> match) {
        return match.test(p.getInventory().getItem(home)) ? home : BotInput.hotbar(p, match);
    }

    /** 背包主区（9–35）第一格满足 match 的；没有 -1（快照 inv.packSlots 的 #heal / #heal.enchanted / #food 读它） */
    public static int packSlot(ServerPlayer p, Predicate<ItemStack> match) {
        for (int i = 9; i < 36; i++) if (match.test(p.getInventory().getItem(i))) return i;
        return -1;
    }

    /** 背包主区的 #heal：同 healSlot 的口径，普通金苹果优先 */
    public static int healPackSlot(ServerPlayer p) {
        int apple = packSlot(p, ItemCaps::apple);
        return apple >= 0 ? apple : packSlot(p, ItemCaps::enchantedApple);
    }

    /** 要动手放方块了：快捷栏没有就请求取物（HostFetch.want → 取物原子 Fetch，hotbar_v2 §2）；取着的时候返回 -1 */
    private static int blocksNow(ServerPlayer p) {
        int b = blockSlot(p);
        if (b >= 0) return b;
        Predicate<ItemStack> match = blockMatch(p);
        if (packSlot(p, match) < 0 && match.test(p.getOffhandItem())) return offhandBlocks(p);
        return HostFetch.of(p).want(match, "blocks", p.level().getServer().getTickCount());
    }

    /**
     * 方块只在副手（寻路的块数含副手，ItemFacts.blockCount，会照常规划搭 / 垫）：选一格快捷栏（空格优先，否则方块的家格）按 F 换到手上，
     * 同 InputWriter 的 OffhandSwap.F（选格与 F 同一 tick，锁一 tick 选格）；这一 tick 返回 -1，下一 tick 方块就在快捷栏
     */
    private static int offhandBlocks(ServerPlayer p) {
        BotInput in = BotInput.of(p);
        if (in.slotLock != 0 || in.swap) return -1;
        int dst = BotInput.hotbar(p, ItemStack::isEmpty);
        Hands.swapOffhandToHand(p, "survival", dst >= 0 ? dst : NullKits.BLOCK_SLOT);
        return -1;
    }

    static int appleSlot(ServerPlayer p) {
        return slot(p, NullKits.APPLE_SLOT, ItemCaps::apple);
    }

    public static int enchantedAppleSlot(ServerPlayer p) {
        return slot(p, NullKits.APPLE_SLOT, ItemCaps::enchantedApple);
    }

    /** Eat 的 #heal：普通金苹果优先，快捷栏没有才取附魔金苹果（SKILLS §4.7 Eat） */
    public static int healSlot(ServerPlayer p) {
        int apple = appleSlot(p);
        return apple >= 0 ? apple : enchantedAppleSlot(p);
    }

    public static int foodSlot(ServerPlayer player, String selector) {
        return io.github.noncontextual.playerecho.brain.core.ItemIds.HEAL.equals(selector) ? healSlot(player)
                : io.github.noncontextual.playerecho.brain.core.ItemIds.HEAL_ENCHANTED.equals(selector) ? enchantedAppleSlot(player) : foodSlot(player);
    }

    public static int foodSlot(ServerPlayer p) {
        return slot(p, NullKits.FOOD_SLOT, ItemCaps::food);
    }

    public static int blockSlot(ServerPlayer p) {
        return slot(p, NullKits.BLOCK_SLOT, blockMatch(p));
    }

    private static java.util.function.Function<ServerPlayer, BlockPreference> blockPreference;

    public static void wireBlockPreference(java.util.function.Function<ServerPlayer, BlockPreference> preference) {
        blockPreference = preference;
    }

    private static Predicate<ItemStack> blockMatch(ServerPlayer player) {
        BlockPreference preference = blockPreference.apply(player);
        if (preference != null) {
            var item = net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(net.minecraft.resources.Identifier.withDefaultNamespace(preference.id));
            Predicate<ItemStack> preferred = stack -> !stack.isEmpty() && stack.is(item) && ItemCaps.block(stack);
            for (int i = 0; i < 36; i++) if (preferred.test(player.getInventory().getItem(i))) return preferred;
        }
        return ItemCaps::block;
    }

    // ---------------- 放方块 ----------------

    private static boolean canPlace(ServerLevel w, BlockPos pos) {
        BlockState s = w.getBlockState(pos);
        return s.isAir() || s.canBeReplaced();
    }

    /**
     * 把现有方块放进 pos：按本队材质偏好选格；准星已对准"右键后方块会落在 pos"的面就右键，否则转向一个看得见的相邻方块面。
     * 返回 true 表示这一 tick 点了右键。
     */
    public static boolean place(ServerPlayer p, BlockPos pos) {
        if (!McBlockGrid.placeAllowed.test(p)) return false;
        ServerLevel w = p.level();
        if (!canPlace(w, pos)) return false;
        int block = blockSlot(p);
        boolean aimed = block >= 0 && p.getInventory().getSelectedSlot() == block && onSupport(p, pos);
        Vec3 face = aimed ? null : clickableFace(p, w, pos);
        if (!aimed && face == null) return false;
        if (block < 0) block = blocksNow(p);
        if (block < 0) return false;
        // 举着盾右键不出方块：先松手
        if (p.isUsingItem()) {
            BotInput.proposeStopUse(p, "survival");
            return false;
        }
        Hands.hold(p, "survival", block);
        if (aimed) {
            BotInput.proposeUseOnBlock(p, "survival");
            return true;
        }
        if (face != null) BotInput.proposeFace(p, "survival", face);
        return false;
    }

    /**
     * 连续倒退搭路（AC-BRIDGE-5）：选好现有方块；准星此刻已经落在"右键后方块会落在 pos"的面上就右键，否则不动视角（视角由执行器按每兵偏好给）。
     * 返回 true = 这一 tick 点了右键
     */
    public static boolean placeIfAimed(ServerPlayer p, BlockPos pos) {
        if (!McBlockGrid.placeAllowed.test(p)) return false;
        ServerLevel w = p.level();
        int block = blocksNow(p);
        if (block < 0 || !canPlace(w, pos)) return false;
        if (p.isUsingItem()) {
            BotInput.proposeStopUse(p, "survival");
            return false;
        }
        Hands.hold(p, "survival", block);
        if (p.getInventory().getSelectedSlot() == block && Sight.crosshair(p) instanceof BlockHitResult bh
                && bh.getType() == HitResult.Type.BLOCK && placesAt(w, bh, pos)) {
            BotInput.proposeUseOnBlock(p, "survival");
            return true;
        }
        return false;
    }

    /** 搭路中每 tick 都把方块格选上（节拍之间别的技能会把武器选回来，只在拍子上选的话选中与按下永远错开一 tick） */
    static void holdBlocks(ServerPlayer p) {
        int block = blocksNow(p);
        if (block >= 0) Hands.hold(p, "survival", block);
    }

    /**
     * 按住右键放块（档 1 搭路，0.8.0 part 9 AC-BRIDGE-9）：选方块格、按住右键，原版 itemUseCooldown 归零就自动再用一次（每 4 tick），不看准星何时到达。
     * 准星对着的面会把方块放到别处（那格是空的、不和自己重叠）时这一 tick 松开。返回准星此刻是否对着要放的面
     */
    static boolean holdPlace(ServerPlayer p, BlockPos pos) {
        ServerLevel w = p.level();
        int block = blocksNow(p);
        // 那格已经放上（路径还没前进）也照样按住：松开再按会让原版的 4 tick 重复重新起拍
        if (block < 0) return false;
        if (p.isUsingItem()) {
            BotInput.proposeStopUse(p, "survival");
            return false;
        }
        Hands.hold(p, "survival", block);
        if (p.getInventory().getSelectedSlot() != block) return false;
        boolean aimed = false;
        if (Sight.crosshair(p) instanceof BlockHitResult bh && bh.getType() == HitResult.Type.BLOCK) {
            aimed = canPlace(w, pos) && placesAt(w, bh, pos);
            BlockPos cell = w.getBlockState(bh.getBlockPos()).canBeReplaced() ? bh.getBlockPos() : bh.getBlockPos().relative(bh.getDirection());
            if (!aimed && canPlace(w, cell) && !p.getBoundingBox().intersects(new AABB(cell))) return false;
        }
        BotInput.proposeHoldUse(p, "survival");
        return aimed;
    }

    /** 右键这个面方块落在哪：点的是可替换方块（草）就替换它，否则放在面外侧 */
    private static boolean placesAt(ServerLevel w, BlockHitResult hit, BlockPos pos) {
        BlockPos clicked = hit.getBlockPos();
        return w.getBlockState(clicked).canBeReplaced() ? clicked.equals(pos) : clicked.relative(hit.getDirection()).equals(pos);
    }

    /** pos 的相邻完整方块里，眼睛能直视、在方块触及内的那个贴着 pos 的面中心；没有返回 null */
    private static Vec3 clickableFace(ServerPlayer p, ServerLevel w, BlockPos pos) {
        Vec3 eye = p.getEyePosition();
        for (Direction d : Direction.values()) {
            BlockPos n = pos.relative(d);
            BlockState s = w.getBlockState(n);
            // 只点完整方块且没有方块实体，避免右键到门、拉杆、箱子这类会响应的方块
            if (!s.isCollisionShapeFullBlock(w, n) || w.getBlockEntity(n) != null) continue;
            Vec3 pt = Vec3.atCenterOf(pos).add(d.getStepX() * 0.5, d.getStepY() * 0.5, d.getStepZ() * 0.5);
            if (d.getAxis().isVertical()) {
                // 竖直面（垫脚时瞄脚下方块顶面）：人几乎站在这格正上方，瞄面中心会从棱上擦过去打到隔壁格，
                // 改瞄"眼睛正下方 / 正上方"那个点，视线一定落在这个面上（4o①）
                pt = new Vec3(Mth.clamp(eye.x, n.getX() + 0.15, n.getX() + 0.85), pt.y,
                        Mth.clamp(eye.z, n.getZ() + 0.15, n.getZ() + 0.85));
            }
            if (!pt.closerThan(eye, p.blockInteractionRange() - 0.1)) continue;
            Vec3 past = pt.add(pt.subtract(eye).normalize().scale(0.1));
            BlockHitResult hit = w.clip(new ClipContext(eye, past, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
            if (hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(n) && hit.getDirection() == d.getOpposite()) return pt;
        }
        return null;
    }

    /**
     * 垫高一格（路径的垫高步骤，docs/NAVIGATION.md §5）：站在 base 上，选末地石、低头到底、不按方向键起跳，
     * 升过一格后准星落在 base 下一格的顶面，右键把方块垫进 base。返回 true 表示这一 tick 在垫。
     */
    public static boolean pillarAt(ServerPlayer p, State st, BlockPos base) {
        if (!McBlockGrid.placeAllowed.test(p)) return false;
        int block = blocksNow(p);
        // 方块正从背包取出来（取物原子）：原地等这一两 tick，不丢路径
        if (block < 0) return HostFetch.of(p).busy();
        if (st.pillarBase != null && !st.pillarBase.equals(base)) {
            st.pillarBase = null;
            st.pillarFails = 0;
        }
        if (p.onGround() && st.pillarBase == null) {
            if (p.isUsingItem()) {
                BotInput.proposeStopUse(p, "survival");
                return true;
            }
            Hands.hold(p, "survival", block);
            // 先选好方块、把准星真正落到脚下那格的支持面上，再起跳：准星是这一 tick 的实体朝向，
            // 光"命令转"没用，得等它真的对上（审计：jump-before-align 的时序问题，4o①）
            if (!onSupport(p, base)) {
                aimSupport(p, base);
                return true;
            }
            // 还在疾跑或还在滑：这时起跳会带着疾跑跳的 0.2 水平加速度飞出这一列（悬崖边垫高时直接掉下去），先松键站稳
            Vec3 v = p.getDeltaMovement();
            if (BotInput.clientSprinting(p) || v.x * v.x + v.z * v.z > 0.03 * 0.03) {
                BotInput.of(p).proposeForward("pillar", 0);
                BotInput.of(p).require(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SPRINT, io.github.noncontextual.playerecho.brain.control.KeyArbiter.Need.MUST_NOT, "pillar");
                return true;
            }
            st.pillarBase = base;
            st.pillarWait = 0;
            BotInput.of(p).propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.JUMP, "pillar", true);
            BotInput.of(p).jumpBy = "pillar";
            return true;
        }
        if (st.pillarBase != null) {
            if (p.getY() >= st.pillarBase.getY() + 1.0) {
                if (onSupport(p, st.pillarBase) && place(p, st.pillarBase)) {
                    st.pillarBase = null;
                    st.pillarFails = 0;
                }
                else aimSupport(p, st.pillarBase);   // 空中也要继续把准星压回去（下一 tick 就能点）
            } else {
                Hands.hold(p, "survival", block);
                aimSupport(p, st.pillarBase);
                // 输入下一 tick 才生效：起跳那一 tick 还站在原地，不算失败；一跳 12 tick 没升过 1 格算失败一次，连续 3 次失败返回 false
                // 让 Navigator 丢路重找（AC-STUCK-3：0.7.8 清掉 pillarBase 仍返回 true，下一 tick 再跳，永远不退出）
                if (p.onGround() && p.getY() <= st.pillarBase.getY() + 0.01 && ++st.pillarWait > 12) {
                    st.pillarBase = null;
                    if (++st.pillarFails >= 3) {
                        st.pillarFails = 0;
                        return false;
                    }
                }
            }
            return true;
        }
        // 上一格刚垫好、人还在空中（或垫完正落回去）：等落地再起下一跳，不当失败——
        // 原来这里返回 false，Navigator 就丢掉路径在半空重找，跟随垫了一格就停住（4o①）
        if (!p.onGround()) {
            Hands.hold(p, "survival", block);
            aimSupport(p, base);
            return true;
        }
        return false;
    }

    /** 没在一跳的中间（还没起跳、或上一格已经放好）：可以先对中再起跳 */
    static boolean pillarIdle(State st) {
        return st.pillarBase == null;
    }

    /** 这一 tick 的准星是不是已经落在 pos 上（place 的同一判据） */
    private static boolean onSupport(ServerPlayer p, BlockPos pos) {
        ServerLevel w = p.level();
        return Sight.crosshair(p) instanceof BlockHitResult bh && bh.getType() == HitResult.Type.BLOCK
                && placesAt(w, bh, pos);
    }

    /** 把准星对到 pos 的支持面（clickableFace 已经验过这条视线真的会打在那个面上） */
    static void aimPillar(ServerPlayer p, BlockPos pos) {
        holdBlocks(p);
        aimSupport(p, pos);
    }

    private static void aimSupport(ServerPlayer p, BlockPos pos) {
        Vec3 face = clickableFace(p, p.level(), pos);
        if (face != null) BotInput.proposeFace(p, "survival", face);
        else BotInput.proposeLook(p, "survival", p.getYRot(), 90f);
    }
}

