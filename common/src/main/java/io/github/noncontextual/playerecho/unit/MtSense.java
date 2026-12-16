package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.world.TeamCache;
import io.github.noncontextual.playerecho.brain.mt.ChunkView;
import io.github.noncontextual.playerecho.brain.mt.Mt;
import io.github.noncontextual.playerecho.brain.mt.MtBuffer;
import io.github.noncontextual.playerecho.brain.mt.MtKernel;
import io.github.noncontextual.playerecho.brain.mt.MtKey;
import io.github.noncontextual.playerecho.brain.mt.MtWorld;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import java.util.List;
import java.util.UUID;

/**
 * MT-0 的宿主侧（perf_mt.md §6 MT-0「只预测、不采用」）：fork 时按预计输入写各内核的键，消费点按实际输入再算一次去比，计 mt:pred:* 。
 * 预计输入 = 此刻的世界与本兵状态 + 上一 tick 消费点记下的参数（d、柱扫描开没开、矛在哪格、准星射了几次多远……）。
 * 键的字段：每个内核在 MT-2 里会读、而在 fork 与消费之间可能变的输入（本兵 begin 里换目标 / 重抽 d / 取物、前面的兵改队伍或改方块）；
 * 按实例的输入另带数量与组件哈希（L-099）。这里的函数只读，不抽数、不登记录像带、不扣视线预算。
 */
public final class MtSense {
    private static final MtKey SCRATCH = new MtKey();
    private static boolean idsDone;

    private MtSense() {}

    /** 每服务端 tick、BrainSystem.tick 之前（PlayerEcho）：IDS 预先算好；测量时记下预备阶段的玩家网格签名 */
    public static void serverTick(MinecraftServer server) {
        if (!Mt.on && !(Mt.frame && Mt.threads > 0)) return;
        if (!idsDone) {
            io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.precomputeIds();
            idsDone = true;
        }
        if (Mt.predicting()) io.github.noncontextual.playerecho.brain.perception.PlayerIndex.predict(server);
    }

    // ---------------- fork ----------------

    static void fork(SoldierHost.Soldier s, MtBuffer b, long tick, boolean predict) {
        ServerPlayer p = s.p;
        if (p == null || p.isRemoved()) return;
        ChunkView view = ChunkView.of(p.level());
        view.prefetchAround(p.getBlockX(), p.getBlockZ(), 2);
        if (Mt.verify) {
            int cx = p.getBlockX() >> 4, cz = p.getBlockZ() >> 4;
            for (int x = cx - 2; x <= cx + 2; x++) for (int z = cz - 2; z <= cz + 2; z++) view.audit(x, z);
        }
        // 属性预调（§2.2）：getValue 在 dirty 时现算再写回，主线程先算一次，之后读到的都是算好的值（与懒算相同）
        p.getAttributeValue(Attributes.ARMOR);
        p.getAttributeValue(Attributes.ARMOR_TOUGHNESS);
        if (!predict) return;
        BotUnit u = s.unit();
        for (MtBuffer.Rec r : b.recorded(MtKernel.THREAT)) threatKey(b.put(MtKernel.THREAT, r.at, MtBuffer.PREDICTED, tick), p, u.target, (int) r.args[0], u);
        if (!b.recorded(MtKernel.INV).isEmpty()) invKey(b.put(MtKernel.INV, MtKernel.INV, MtBuffer.PREDICTED, tick), p);
        for (MtBuffer.Rec r : b.recorded(MtKernel.PROBE)) probeKey(b.put(MtKernel.PROBE, r.at, MtBuffer.PREDICTED, tick), p, r.args[0] != 0);
        for (MtBuffer.Rec r : b.recorded(MtKernel.OTHERS)) othersKey(b.put(MtKernel.OTHERS, r.at, MtBuffer.PREDICTED, tick), p, u.target, r.args[0] != 0, u);
        for (MtBuffer.Rec r : b.recorded(MtKernel.SPEAR)) spearKey(b.put(MtKernel.SPEAR, r.at, MtBuffer.PREDICTED, tick), p, (int) r.args[0], u);
        for (MtBuffer.Rec r : b.recorded(MtKernel.SEENRAY)) {
            Vec3 eye = p.getEyePosition(1f), rot = p.getViewVector(1f);
            double reach = r.args[0];
            seenKey(b.put(MtKernel.SEENRAY, r.at, MtBuffer.PREDICTED, tick), p, eye, eye.add(rot.x * reach, rot.y * reach, rot.z * reach), r.args[1]);
        }
        for (MtBuffer.Rec r : b.recorded(MtKernel.SOUND)) u.mtSoundKey(b.put(MtKernel.SOUND, r.at, MtBuffer.PREDICTED, tick), p);
        for (MtBuffer.Rec r : b.recorded(MtKernel.STANCE)) u.mtStanceKey(b.put(MtKernel.STANCE, r.at, MtBuffer.PREDICTED, tick), p, r.args[0]);
        for (MtBuffer.Rec r : b.recorded(MtKernel.DESCEND))
            descendKey(b.put(MtKernel.DESCEND, r.at, MtBuffer.PREDICTED, tick), p, r.args[0] != 0, r.args[1], r.args[2], r.args[3], r.args[4] != 0);
        MtWorld.forkXhair(b, p, tick);
        MtWorld.forkRay(b, p, tick);
    }

    // ---------------- 消费点 ----------------

    /** SoldierHost 建快照：builder.threats 之前；d = 这次 threats 用的视图延迟 */
    static void threat(ServerPlayer p, BotUnit u, int d) {
        MtBuffer b = Mt.consumer();
        if (b == null) return;
        if (b.sampled) Mt.consume(b, MtKernel.THREAT, MtKernel.THREAT, threatKey(SCRATCH.clear(), p, u.target, d, u));
        b.record(MtKernel.THREAT, MtKernel.THREAT, d);
    }

    /** builder.build 之前（背包选择器） */
    static void inv(ServerPlayer p) {
        MtBuffer b = Mt.consumer();
        if (b == null) return;
        if (b.sampled) Mt.consume(b, MtKernel.INV, MtKernel.INV, invKey(SCRATCH.clear(), p));
        b.record(MtKernel.INV, MtKernel.INV);
    }

    /** maceProbe.fill 之前 */
    static void probe(ServerPlayer p, boolean column) {
        MtBuffer b = Mt.consumer();
        if (b == null) return;
        if (b.sampled) Mt.consume(b, MtKernel.PROBE, MtKernel.PROBE, probeKey(SCRATCH.clear(), p, column));
        b.record(MtKernel.PROBE, MtKernel.PROBE, column ? 1 : 0);
    }

    /** BotUnit.othersForHost（where = "mace"）与 othersView（where = "column"）开头 */
    static void others(ServerPlayer p, String where, LivingEntity target, boolean fastLos, BotUnit u) {
        MtBuffer b = Mt.consumer();
        if (b == null) return;
        if (b.sampled) Mt.consume(b, MtKernel.OTHERS, where, othersKey(SCRATCH.clear(), p, target, fastLos, u));
        b.record(MtKernel.OTHERS, where, fastLos ? 1 : 0);
    }

    /** MacePack.friendlyInSpearLane 开头；slot = snap.mace.spear */
    static void spear(ServerPlayer p, BotUnit u, int slot) {
        MtBuffer b = Mt.consumer();
        if (b == null) return;
        if (b.sampled) Mt.consume(b, MtKernel.SPEAR, MtKernel.SPEAR, spearKey(SCRATCH.clear(), p, slot, u));
        b.record(MtKernel.SPEAR, MtKernel.SPEAR, slot);
    }

    /** BotInput.seenRaycast 开头；reach = 算 end 用的距离（下一 tick 按它预计 end） */
    public static void seen(ServerPlayer p, Vec3 eye, Vec3 end, double maxSq, double reach) {
        MtBuffer b = Mt.consumer();
        if (b == null) return;
        int i = b.nextCall(MtKernel.SEENRAY);
        if (b.sampled) Mt.consume(b, MtKernel.SEENRAY, i, seenKey(SCRATCH.clear(), p, eye, end, maxSq));
        b.record(MtKernel.SEENRAY, i, reach, maxSq);
    }

    /** BotUnit.listenSounds 开头 */
    static void sound(ServerPlayer p, BotUnit u) {
        MtBuffer b = Mt.consumer();
        if (b == null) return;
        if (b.sampled) Mt.consume(b, MtKernel.SOUND, MtKernel.SOUND, soundKey(p, u));
        b.record(MtKernel.SOUND, MtKernel.SOUND);
    }

    /** SoldierHost.senseDescend：probe.fill 之前 */
    static void descend(ServerPlayer p, boolean wanted, Vec3 goal, boolean active) {
        MtBuffer b = Mt.consumer();
        if (b == null) return;
        double gx = goal == null ? Double.NaN : goal.x, gy = goal == null ? Double.NaN : goal.y, gz = goal == null ? Double.NaN : goal.z;
        if (b.sampled) Mt.consume(b, MtKernel.DESCEND, MtKernel.DESCEND, descendKey(SCRATCH.clear(), p, wanted, gx, gy, gz, active));
        b.record(MtKernel.DESCEND, MtKernel.DESCEND, wanted ? 1 : 0, gx, gy, gz, active ? 1 : 0);
    }

    // ---------------- 键 ----------------

    private static MtKey soundKey(ServerPlayer p, BotUnit u) {
        u.mtSoundKey(SCRATCH.clear(), p);
        return SCRATCH;
    }

    static MtKey hunt(MtKey k, UUID h) {
        return k.l("hunt", h == null ? 0 : h.getMostSignificantBits()).l("hunt", h == null ? 0 : h.getLeastSignificantBits());
    }

    static MtKey pos(MtKey k, String tag, double x, double y, double z) {
        return k.d(tag, x).d(tag, y).d(tag, z);
    }

    /** K-THREAT：目标、d、追猎、队伍代号、编队、自己的位置（§2.1 第 5 行） */
    static MtKey threatKey(MtKey k, ServerPlayer p, LivingEntity target, int d, BotUnit u) {
        k.o("target", target).l("d", d);
        hunt(k, u.command.hunt()).l("epoch", TeamCache.epoch()).o("formation", BotUnit.directory.formation());
        return pos(k, "pos", p.getX(), p.getY(), p.getZ());
    }

    /** 一格物品：实例 + 原地会变的数量与组件（耐久在组件里；L-099） */
    static MtKey stack(MtKey k, ItemStack s) {
        k.o("slot", s);
        if (!s.isEmpty()) k.l("count", s.getCount()).l("components", s.getComponents().hashCode());
        return k;
    }

    /** 背包内核：选中格 + 全部 41 格（主区、护甲、副手） */
    static MtKey invKey(MtKey k, ServerPlayer p) {
        Inventory inv = p.getInventory();
        k.l("selected", inv.getSelectedSlot());
        for (int i = 0; i < inv.getContainerSize(); i++) stack(k, inv.getItem(i));
        return k;
    }

    /** K-PROBE：柱扫描开没开、背包（附魔、鞘翅、烟花、矛）、眼位与脚位、饱食度、方块版本 */
    static MtKey probeKey(MtKey k, ServerPlayer p, boolean column) {
        k.b("column", column);
        invKey(k, p);
        Vec3 eye = p.getEyePosition();
        pos(k, "eye", eye.x, eye.y, eye.z);
        pos(k, "pos", p.getX(), p.getY(), p.getZ());
        return k.l("food", p.getFoodData().getFoodLevel()).l("blocks", Mt.blocks);
    }

    /** K-OTHERS：目标、档 3 空中快视线、敌我（追猎 + 队伍代号）、眼位与朝向（视野）、方块版本 */
    static MtKey othersKey(MtKey k, ServerPlayer p, LivingEntity target, boolean fastLos, BotUnit u) {
        k.o("target", target).b("fastLos", fastLos);
        hunt(k, u.command.hunt()).l("epoch", TeamCache.epoch());
        Vec3 eye = p.getEyePosition();
        pos(k, "eye", eye.x, eye.y, eye.z);
        return k.f("yaw", p.getYRot()).f("pitch", p.getXRot()).l("blocks", Mt.blocks);
    }

    /** K-SPEAR：矛那一格（实例、数量、组件）、眼位、头朝向、移动、敌我、方块版本 */
    static MtKey spearKey(MtKey k, ServerPlayer p, int slot, BotUnit u) {
        k.l("spearSlot", slot);
        if (slot >= 0) stack(k, p.getInventory().getItem(slot));
        Vec3 eye = p.getEyePosition(), mv = p.getKnownMovement();
        pos(k, "eye", eye.x, eye.y, eye.z);
        k.f("headYaw", p.getYHeadRot()).f("pitch", p.getXRot());
        pos(k, "movement", mv.x, mv.y, mv.z);
        hunt(k, u.command.hunt()).l("epoch", TeamCache.epoch());
        return k.l("blocks", Mt.blocks);
    }

    /** K-SEENRAY：射线两端与最远距离平方（搜索框由它们和碰撞箱定） */
    static MtKey seenKey(MtKey k, ServerPlayer p, Vec3 eye, Vec3 end, double maxSq) {
        k.l("entity", p.getId());
        pos(k, "eye", eye.x, eye.y, eye.z);
        pos(k, "end", end.x, end.y, end.z);
        return k.d("maxSq", maxSq);
    }

    /** DescendProbe：要不要下、下到哪、在不在下、位置与速度、方块版本 */
    static MtKey descendKey(MtKey k, ServerPlayer p, boolean wanted, double gx, double gy, double gz, boolean active) {
        k.b("wanted", wanted);
        pos(k, "goal", gx, gy, gz).b("active", active);
        pos(k, "pos", p.getX(), p.getY(), p.getZ());
        Vec3 v = p.getDeltaMovement();
        pos(k, "velocity", v.x, v.y, v.z).b("onGround", p.onGround());
        return k.l("blocks", Mt.blocks);
    }

    // ---------------- trace ----------------

    /** 决策摘要每行的宿主部分：目标、命令、输入帧（同 AC-CMD-1 决策记录的字段）、动作、位置原始位、寻路剩余格数 */
    static String trace(SoldierHost.Soldier s) {
        ServerPlayer p = s.p;
        if (p == null) return "-";
        BotUnit u = s.unit();
        LivingEntity t = u.target;
        StringBuilder b = new StringBuilder(160);
        b.append(t == null ? "-" : t instanceof ServerPlayer tp ? tp.getName().getString() : net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(t.getType()).getPath()).append(' ');
        var o = u.order();
        b.append(o == null ? "null" : o.mode() + "/" + o.move()).append(' ');
        BotInput in = BotInput.of(p);
        BotInput.Frame f = in.frame();
        b.append(f.forward()).append(' ').append(f.strafe()).append(' ').append(f.jump() ? 'J' : '-').append(f.sneak() ? 'S' : '-').append(f.sprint() ? 'R' : '-')
                .append(f.useHeld() ? 'U' : '-').append(' ').append(f.select()).append(' ')
                .append(Integer.toHexString(Float.floatToRawIntBits(f.yaw()))).append(' ').append(Integer.toHexString(Float.floatToRawIntBits(f.pitch()))).append(' ');
        List<BotInput.Action> acts = in.actionsSince(0);
        if (acts.isEmpty()) b.append('_');
        for (BotInput.Action a : acts) b.append(a.kind().ordinal()).append(',');
        b.append(' ').append(Long.toHexString(Double.doubleToRawLongBits(p.getX()))).append(',').append(Long.toHexString(Double.doubleToRawLongBits(p.getY())))
                .append(',').append(Long.toHexString(Double.doubleToRawLongBits(p.getZ())));
        b.append(" path=").append(u.nav().pathRemaining());
        return b.toString();
    }
}
