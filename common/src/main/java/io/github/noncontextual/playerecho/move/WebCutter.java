package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.brain.data.NavParams;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import io.github.noncontextual.playerecho.brain.mech.WebProbe;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * 砍网（WEB 块，S3-1 D2；arch_split_0806 §2.4 第 2 步）：原 Navigator.webCut / cutWeb / mineBlock 与砍网计时。Navigator 持一份并委托，
 * 砍的那一 tick 经 edited 回调写 Navigator 的 editTick / mineTick（原位，先于按左键）
 */
final class WebCutter {
    /** 当前注册表的调参（reload 后跟着换，AG1128 R6） */
    private static NavParams P() {
        return NullTuning.get().nav;
    }
    /** 当前注册表的调参（reload 后跟着换，AG1128 R6） */
    private static NullTuning TUNE() {
        return NullTuning.get();
    }
    /** 被网住先砍网（S3-1 D2）：开始砍的 tick（MIN_VALUE = 没在砍），超时后到哪一 tick 前不再砍 */
    private int webCutSince = Integer.MIN_VALUE;
    private int cutBudget;
    private int webCutTick = Integer.MIN_VALUE;
    private BlockPos webCutAt;
    private final java.util.function.IntConsumer edited;

    private final Navigator.Host host;
    private final java.util.function.Supplier<io.github.noncontextual.playerecho.brain.core.AtomFailMemory> fails;

    WebCutter(java.util.function.IntConsumer edited, Navigator.Host host, java.util.function.Supplier<io.github.noncontextual.playerecho.brain.core.AtomFailMemory> fails) {
        this.host = host;
        this.edited = edited;
        this.fails = fails;
    }

    /** 被网困住时脱网的 WebEscape 经 Navigator.webCut 调用：本 tick 在砍网 */
    boolean webCut(ServerPlayer p) {
        if (!host.digAllowed(p)) return false;
        int now = p.level().getServer().getTickCount();
        if (webCutTick == now) return true;
        return cut(p, new McBlockGrid(p, pos -> host.protectsBlock(p.level(), pos), io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(p)), now);
    }

    boolean cut(ServerPlayer p, McBlockGrid g, int now) {
        if (webCutTick == now) return true;
        ServerLevel w = p.level();
        BlockPos web = WebProbe.cutCell(p, null);
        int ticks = web == null ? 0 : g.breakTicks(web.getX(), web.getY(), web.getZ(), !p.onGround(), p.isEyeInFluid(net.minecraft.tags.FluidTags.WATER));
        if (web == null || ticks > P().maxBreakTicks()) {
            clearAbsent(now);
            return false;
        }
        var f = fails.get();
        var kind = io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.WEB_CUT;
        if (backedOff(p, web, ticks, now)) return false;
        // 超时按单张网计：换一张网重新计时，上限 = 这张网预计破坏 tick × 2 + 10（原来整段连砍共用 webCutTicks 20，头脚两张 9 + 13 tick 就超、
        // 进入 100 tick 休息，随后头顶落网不砍，S31-WEB 11-04）
        // 同一格又落了一张新网（上一张砍掉、这一段被困是新的一段：webCutTick 不是上一 tick）也重新计时。原来只按格子比，旧计时留到下一次被困，
        // 同一格的新网一上手就"超时"、进 100 tick 休息、CUT 记失败（red_ledger ac_web_escape：脚格同一格每回合重新落网，第 2 回合起 cutStopped）
        if (webCutAt == null || !webCutAt.equals(web) || webCutTick < now - 1) {
            webCutAt = web.immutable();
            webCutSince = now;
            cutBudget = TUNE().webCutTicks;
        }
        // 落地后速度恢复，不能用缩短后的时限判定之前的悬空挖掘已经超时。
        cutBudget = Math.max(cutBudget, 2 * ticks + 10);
        if (InputSession.debug) ModLog.LOG.info("[nav] {} cut web {} for {} ticks, hand={} breakTicks={} seen={} locked={}", p.getName().getString(), web.toShortString(),
                now - webCutSince, p.getMainHandItem().getItem(), ticks,
                Sight.crosshair(p) instanceof BlockHitResult hit ? hit.getBlockPos().toShortString() + " " + w.getBlockState(hit.getBlockPos()).getBlock() : Sight.crosshair(p), BotInput.attackLocked(p));
        if (now - webCutSince > cutBudget) {
            webCutSince = Integer.MIN_VALUE;
            if (f != null) f.record(kind, web.asLong(), Unstick.premise(p), now);
            return false;
        }
        McBlockGrid.forget(w, web);
        edited.accept(now);
        mineBlock(p, w, web, now);
        webCutTick = now;
        return true;
    }

    /** backoff_audit_1207 §6.3 H4：这张网砍超时过、还在动态退避里 */
    private boolean backedOff(ServerPlayer p, BlockPos web, int ticks, int now) {
        var f = fails.get();
        var kind = io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.WEB_CUT;
        int half = Math.max(io.github.noncontextual.playerecho.brain.control.route.Primitives.RETRY_HALF_PLACE, ticks);
        return f != null && f.strikes(kind, web.asLong()) > 0 && !f.worth(kind, web.asLong(), Unstick.premise(p), now, half,
                io.github.noncontextual.playerecho.brain.core.AtomFailMemory.cost(p.getHealth() / Math.max(1f, p.getMaxHealth())));
    }

    /** WebEscape 的 CUT 前提（WebEscapeValue）：webCut 此刻会不会动手砍（改地形开着、不在 WEB_CUT 退避里）；ticks = 预计砍这张的 tick */
    boolean cuttable(ServerPlayer p, int ticks) {
        if (!host.digAllowed(p)) return false;
        BlockPos web = WebProbe.cutCell(p, null);
        return web != null && !backedOff(p, web, ticks, p.level().getServer().getTickCount());
    }

    boolean clearAbsent(int now) {
        if (webCutTick == now) return false;
        webCutSince = Integer.MIN_VALUE;
        webCutAt = null;
        return true;
    }

    /** 挖一格：按原版破坏速度挑快捷栏最快的一格（背包主区有更快的先取上来再挖，E1），对准按住左键（同 execute 的 MINE）；返回 true = 这一 tick 按下了左键 */
    private static boolean mineBlock(ServerPlayer p, ServerLevel w, BlockPos at, int now) {
        BlockState state = w.getBlockState(at);
        boolean ready = MiningInput.selectTool(p, state, now) >= 0;
        BotInput.proposeFace(p, "webCutter", Vec3.atCenterOf(at));
        // 更快的工具（剪刀）正在从背包取上来（E1）：这一 tick 只对准
        if (ready && !BotInput.attackLocked(p) && Sight.crosshair(p) instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(at)) {
            BotInput.proposeHoldAttack(p, "webCutter");
            return true;
        }
        return false;
    }
}
