package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.weapons.TntBombard;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import io.github.noncontextual.playerecho.brain.control.route.GateAccess;

/**
 * 地狱门的批次表（docs/design/restock_gates_auto_1115.md 二，作者 11-15）：原来全服只有一个 NullStrike.job，现在同时开着的门按批次记。
 * 手动批次 = 玩家在地狱门页开的，每人至多 9 批（批次号 1–9），每一批 = 原来的一次开门，各批互不影响，开新的一批不关旧的；
 * 关掉一批时没出完的兵留在待命，同一批到别处重开会接着把它们出完。
 * 自动批次 = boss / 自动化模式开的（openAuto）：玩家看不到，不占 9 批，开门时绑一条指令（先生成再出兵 / TNT 矿车一波），做完自己关。
 * 全服同时开着的（手动 + 自动）至多 TOTAL 批（AI 助手代定 12，防卡）。
 */
public final class GateBatches {
    public static final int MANUAL = 9, TOTAL = 12;
    /** gate_network_1210 §5：一支军队留着的门总数上限（超了从最早留下的那批拆起） */
    public static final int KEPT_GATES = 128;
    /** 自动批次门开好后多久没把指令做起来就关（区块加载、没有可开门的位置由 StrikeJob 自己关） */
    static final int AUTO_START_TIMEOUT = 200;

    private GateBatches() {}

    /** 自动批次绑的那条指令 */
    public record AutoOrder(Kind kind, Runnable stage, Set<Integer> squads, int patience, java.util.function.BooleanSupplier gate, int linger) {
        enum Kind { DEPLOY, TNT, EXIT }

        /** 门全开后先 stage（可为 null：兵已在待命），再从这批门出 squads 的待命兵（null = 这支军队全部待命的）；出完关门 */
        public static AutoOrder deploy(Runnable stage, Set<Integer> squads) {
            return new AutoOrder(Kind.DEPLOY, stage, squads == null ? null : Set.copyOf(squads), AUTO_START_TIMEOUT, null, 0);
        }

        /** 门技能的突袭门 / 防空门（ontology §9.2）：不出兵，门开好就留进门网，不占全服批次上限 TOTAL，由开门的人自己关 */
        public static AutoOrder exit() {
            return new AutoOrder(Kind.EXIT, null, Set.of(), AUTO_START_TIMEOUT, null, 0);
        }

        /** 门开好后最多等多久把指令做起来（兵由别的一批生成时要等得久些） */
        public AutoOrder waiting(int ticks) {
            return new AutoOrder(kind, stage, squads, ticks, gate, linger);
        }

        /** 出兵前还要等 gate 成立（GateWave：一波的门全开完、兵全上线） */
        public AutoOrder gated(java.util.function.BooleanSupplier g) {
            return new AutoOrder(kind, stage, squads, patience, g, linger);
        }

        /** 出完以后门再开 ticks 才关（作者 11-15：不要一开就关） */
        public AutoOrder lingering(int ticks) {
            return new AutoOrder(kind, stage, squads, patience, gate, ticks);
        }
    }

    public static final class Batch {
        public final StrikeJob job;
        /** 手动 = 开门的玩家；自动 = 下令的首领（boss），可为 null */
        public final UUID owner;
        /** 手动 1–9；自动 0 */
        public final int slot;
        final AutoOrder order;
        final int opened;
        int allAt = -1, doneAt = -1;
        boolean started;
        /** gate_network_1210 §1.1：自动批次出完兵 / 打完轰炸后留门（不再推进、不算这一波还开着）；军队解散或腾位时才拆 */
        boolean kept;
        /** gate_network_1210 §3.3：最近一次有人从这一批的门进出（GateNetwork）；腾位时先拆最久没用的 */
        int usedAt = -1;
        /** 被 Bot 用过几次（突袭门到批次上限时先关最少的，GateSkills） */
        int uses;

        int lastUse() {
            return Math.max(opened, usedAt);
        }

        public boolean kept() {
            return kept;
        }

        private Batch(StrikeJob job, UUID owner, int slot, AutoOrder order, int opened) {
            this.job = job;
            this.owner = owner;
            this.slot = slot;
            this.order = order;
            this.opened = opened;
        }

        public boolean auto() {
            return order != null;
        }

        public int uses() {
            return uses;
        }

        /** 算进全服批次上限 TOTAL（门技能的突袭门、防空门不算） */
        boolean pooled() {
            return order == null || order.kind() != AutoOrder.Kind.EXIT;
        }
    }

    /** 关掉时没出完的一轮：重开同一批时接着出（作者 11-15「重新关门后换位开门投放」） */
    public record Resume(Set<Integer> squads) {}

    static final List<Batch> OPEN = new ArrayList<>();
    /** 玩家 → 「军队 id#批次号」→ 没出完的一轮 */
    private static final Map<UUID, Map<String, Resume>> RESUME = new HashMap<>();

    private static String key(GateArmy army, int slot) {
        return army.faction() + "#" + slot;
    }

    public static List<Batch> all() {
        return List.copyOf(OPEN);
    }

    /** 这名玩家开着的手动批次，按批次号 */
    public static List<Batch> manual(UUID owner) {
        List<Batch> out = new ArrayList<>();
        for (Batch b : OPEN) if (!b.auto() && !b.job.closingDown.closing && owner != null && owner.equals(b.owner)) out.add(b);
        out.sort(java.util.Comparator.comparingInt(b -> b.slot));
        return out;
    }

    /**
     * 批次号按军队分（作者 11-15「分开，信息格切换」：一张面板一支军队，各军队的地狱门页各有自己的 9 批）
     */
    public static Batch manual(UUID owner, GateArmy army, int slot) {
        for (Batch b : OPEN) if (!b.auto() && !b.job.closingDown.closing && b.slot == slot && owner != null && owner.equals(b.owner) && b.job.army == army) return b;
        return null;
    }

    public static List<Batch> manual(UUID owner, GateArmy army) {
        List<Batch> out = new ArrayList<>();
        for (Batch b : manual(owner)) if (b.job.army == army) out.add(b);
        return out;
    }

    /** 这支军队的自动批次（boss / 自动化查看用） */
    public static List<Batch> autos(GateArmy army) {
        List<Batch> out = new ArrayList<>();
        for (Batch b : OPEN) if (b.auto() && b.job.army == army) out.add(b);
        return out;
    }

    public static Batch of(StrikeJob job) {
        for (Batch b : OPEN) if (b.job == job) return b;
        return null;
    }

    public static int freeSlot(UUID owner, GateArmy army) {
        for (int n = 1; n <= MANUAL; n++) if (manual(owner, army, n) == null) return n;
        return 0;
    }

    public static Resume resume(UUID owner, GateArmy army, int slot) {
        Map<String, Resume> m = owner == null ? null : RESUME.get(owner);
        return m == null ? null : m.get(key(army, slot));
    }

    /** 开新一批前的上限检查；能开为 null */
    static String capProblem(UUID owner, GateArmy army, int slot) {
        if (slot < 0 || slot > MANUAL) return "批次号 1–" + MANUAL;
        if (slot > 0 && manual(owner, army, slot) != null) return "第 " + slot + " 批开着：先关掉它";
        if (slot == 0 && freeSlot(owner, army) == 0) return "已开 " + MANUAL + " 批：先在地狱门页关掉一批";
        // 这里只看有没有能腾的位；真拆旧门在门开好之后（addManual），被拒的开门不先拆掉一批（12-10 审阅 #10）
        if (live() >= TOTAL && stalest() == null) return "全服同时开着的门已到 " + TOTAL + " 批：先关掉一批";
        return null;
    }

    /** 记一批手动门（NullStrike.start 开好之后）；slot 0 = 第一个空着的。重开的这一批有没出完的兵就接着出 */
    public static Batch addManual(MinecraftServer server, StrikeJob job, UUID owner, int slot) {
        if (slot == 0) slot = freeSlot(owner, job.army);
        if (live() >= TOTAL) makeRoom();
        Batch b = new Batch(job, owner, slot, null, server.getTickCount());
        OPEN.add(b);
        Map<String, Resume> m = owner == null ? null : RESUME.get(owner);
        Resume r = m == null ? null : m.remove(key(job.army, slot));
        if (r != null && job.deploying.deploy(server, r.squads()) == null) NullStrike.gateRoster.notify(server.getPlayerList().getPlayer(owner), "第 " + slot + " 批：门开好后接着出上次没出完的 Bot");
        return b;
    }

    /**
     * boss / 自动化模式开一批门（玩家看不到、不占 9 批）：按 s 在 world 的 centre 开，门属于 army；order 做完自己关。
     * leader = 下令的首领（TNT 矿车按他的设置喷、冷却记在他身上；出兵时可为 null）。开不了抛 IllegalArgumentException（消息给人看）。
     * 追踪开门（锁定玩家）：调用方开门那一刻按目标位置传 centre（作者 11-15「追踪开门都能用」）
     */
    public static Batch openAuto(MinecraftServer server, ServerPlayer leader, GateArmy army, ServerLevel world, BlockPos centre, StrikeSettings s, AutoOrder order) {
        return openAuto(server, leader, army, world, centre, s, order, null, 0);
    }

    /** 锁定玩家的单门（同手动开门「锁某个玩家」）：centre = 他的位置，门开在他面前 StrikeJob.FRONT 格、出口朝他（s 须是方形 1 座） */
    public static Batch openAuto(MinecraftServer server, ServerPlayer leader, GateArmy army, ServerLevel world, BlockPos centre, StrikeSettings s, AutoOrder order, float targetYaw) {
        requireGate(army);
        if (live() >= TOTAL && !makeRoom()) throw new IllegalArgumentException("全服同时开着的门已到 " + TOTAL + " 批");
        StrikeJob job = StrikeJob.create(world, centre, StrikeSettings.copy(s), null, null, army.label(), GlobalRng.INSTANCE, null, targetYaw);
        job.army = army;
        Batch b = new Batch(job, leader == null ? null : leader.getUUID(), 0, order, server.getTickCount());
        OPEN.add(b);
        return b;
    }

    /** layout ≠ null：按给的门位开（相对 centre）；jitter = 开门间隔上随机多 0–jitter tick */
    public static Batch openAuto(MinecraftServer server, ServerPlayer leader, GateArmy army, ServerLevel world, BlockPos centre, StrikeSettings s, AutoOrder order,
                          StrikeLayouts.Layout layout, int jitter) {
        requireGate(army);
        if (order.kind() != AutoOrder.Kind.EXIT && live() >= TOTAL && !makeRoom()) throw new IllegalArgumentException("全服同时开着的门已到 " + TOTAL + " 批");
        if (order.kind() == AutoOrder.Kind.TNT && leader == null) throw new IllegalArgumentException("TNT 矿车要有下令的首领");
        StrikeSettings use = StrikeSettings.copy(s);
        StrikeJob job = layout == null ? StrikeJob.create(world, centre, use, null, null, army.label(), GlobalRng.INSTANCE)
                : StrikeJob.create(world, centre, use, layout, army.label(), GlobalRng.INSTANCE);
        job.jitter = jitter;
        job.army = army;
        Batch b = new Batch(job, leader == null ? null : leader.getUUID(), 0, order, server.getTickCount());
        OPEN.add(b);
        return b;
    }

    private static void requireGate(GateArmy army) {
        if (!NullStrike.gateRoster.declares(army, StrikeSettings.Transport.GATE))
            throw new IllegalArgumentException(army.label() + " 没有地狱门出兵");
    }

    /** gate_network_1210 §1.1：开服时按存档放回一批门（GateSave）；manual = 那名玩家的批次号还空着，否则当留着的自动批次 */
    public static Batch restored(StrikeJob job, UUID owner, int slot, boolean manual) {
        boolean asManual = manual && owner != null && slot >= 1 && slot <= MANUAL && manual(owner, job.army, slot) == null;
        Batch b = new Batch(job, owner, asManual ? slot : 0, asManual ? null : AutoOrder.deploy(null, Set.of()), 0);
        if (!asManual) {
            b.started = true;
            b.kept = true;
        }
        OPEN.add(b);
        return b;
    }

    /** 有人从这一批的门进出（GateNetwork）：最近使用时间谁都算；突袭门的使用次数（GateSkills 关门先后）只算 Bot */
    static void used(StrikeJob job, int now, GateAccess.Entrant who) {
        Batch b = of(job);
        if (b != null) {
            b.usedAt = now;
            if (countsUse(who)) b.uses++;
        }
    }

    static boolean countsUse(GateAccess.Entrant who) {
        return who == GateAccess.Entrant.GATE_BOT || who == GateAccess.Entrant.BOT;
    }

    /** 停服存档后放下（不还原方块） */
    static void detach(Batch b) {
        OPEN.remove(b);
        b.job.detach();
    }

    /** 拆这一批：每扇随机延迟（§1.6），军队解散、Boss 收场、腾位时用 */
    public static void demolish(Batch b) {
        if (b == null || of(b.job) == null || b.job.closingDown.closing || b.job.finished) return;
        b.job.closingDown.demolish = true;
        close(b);
    }

    /** UNIFY1211 §2：出口批不出兵，门开好就留（进全服门网） */
    public static void hold(Batch b) {
        keep(b);
    }

    /**
     * 自动批次做完了：留门；这支军队留着的门超过 KEPT_GATES 就从最早的拆起。门技能的突袭门 / 防空门（EXIT）不进这条规则：
     * 它们有自己的批次上限（GateSkills.RAID_BATCH_CAP），由开门的人按使用次数关
     */
    private static void keep(Batch b) {
        if (b.kept) return;
        b.kept = true;
        b.job.releaseChunks();
        ModLog.LOG.info("[strike] auto {}：{} 座门留着（gate_network §1.1）", b.job.army.faction(), b.job.gateCount());
        List<Batch> mine = new ArrayList<>();
        for (Batch o : OPEN) if (o.job.army == b.job.army && !o.job.closingDown.closing && !o.job.finished) mine.add(o);
        List<Kept> rows = new ArrayList<>();
        for (Batch o : mine) rows.add(new Kept(o.pooled(), o.kept, o.lastUse(), o.job.intactCount()));
        for (int i : overKept(rows, mine.indexOf(b))) demolish(mine.get(i));
    }

    /** 一支军队一批留着的门：pooled = 算进 KEPT_GATES（门技能的突袭门 / 防空门不算），intact = 完好的门数 */
    record Kept(boolean pooled, boolean kept, int lastUse, int intact) {}

    /** 刚留下的是 self：算进规则的门超过 KEPT_GATES 时要拆的那几批（最久没用的先拆，不拆 self、不拆不算的） */
    static List<Integer> overKept(List<Kept> batches, int self) {
        if (self < 0 || !batches.get(self).pooled()) return List.of();
        int total = 0;
        for (Kept k : batches) if (k.pooled()) total += k.intact();
        List<Integer> out = new ArrayList<>();
        while (total > KEPT_GATES) {
            int stale = -1;
            for (int i = 0; i < batches.size(); i++) {
                Kept k = batches.get(i);
                if (i != self && k.pooled() && k.kept() && !out.contains(i) && (stale < 0 || k.lastUse() < batches.get(stale).lastUse())) stale = i;
            }
            if (stale < 0) break;
            total -= batches.get(stale).intact();
            out.add(stale);
        }
        return out;
    }

    /** 全服批次满了：拆最久没人进出的一批留着的门腾位；没有留着的批次返回 false */
    private static boolean makeRoom() {
        Batch stale = stalest();
        if (stale == null) return false;
        demolish(stale);
        return true;
    }

    private static Batch stalest() {
        Batch stale = null;
        for (Batch o : OPEN) if (o.pooled() && o.kept && !o.job.closingDown.closing && !o.job.finished && (stale == null || o.lastUse() < stale.lastUse())) stale = o;
        return stale;
    }

    private static int live() {
        int n = 0;
        for (Batch o : OPEN) if (o.pooled() && !o.job.closingDown.closing && !o.job.finished) n++;
        return n;
    }

    public static void close(Batch b) {
        if (b.kept && !b.job.closingDown.demolish) return;
        if (b.auto() && b.started && b.job.all && !b.job.closingDown.demolish && b.job.gateCount() > 0) {
            keep(b);
            return;
        }
        if (!b.auto() && b.owner != null && b.job.battle >= 0 && !b.job.roundDone && b.job.spawned < b.job.requested)
            RESUME.computeIfAbsent(b.owner, k -> new HashMap<>()).put(key(b.job.army, b.slot), new Resume(b.job.squads));
        b.job.closingDown.beginClose(b.job.world.getServer());
        if (b.job.finished) OPEN.remove(b);
        if (NullStrike.job == b.job) NullStrike.job = latestManual();
    }

    static void closeAll() {
        for (Batch b : List.copyOf(OPEN)) b.job.abort();
        OPEN.clear();
        RESUME.clear();
        NullStrike.job = null;
    }

    /** 最近开的手动批次；没有为 null */
    static StrikeJob latestManual() {
        for (int i = OPEN.size() - 1; i >= 0; i--) if (!OPEN.get(i).auto() && !OPEN.get(i).job.closingDown.closing && !OPEN.get(i).job.finished) return OPEN.get(i).job;
        return null;
    }

    /** DEP1206 B1：这支军队有一批门（手动或自动）正在送兵 */
    static boolean sending(String army) {
        for (Batch b : OPEN) if (b.job.send && !b.job.finished && b.job.armies().stream().anyMatch(a -> a.faction().equals(army))) return true;
        return false;
    }

    public static boolean isGateBlock(ServerLevel w, net.minecraft.core.BlockPos pos) {
        for (Batch b : OPEN) if (b.job.isGateBlock(w, pos)) return true;
        return false;
    }

    static void tick(MinecraftServer server) {
        for (Batch b : List.copyOf(OPEN)) {
            b.job.tick(server);
            if (b.auto() && !b.job.finished && !b.job.closingDown.closing) autoStep(server, b);
        }
        OPEN.removeIf(b -> b.job.finished);
        if (NullStrike.job != null && NullStrike.job.finished) NullStrike.job = latestManual();
    }

    /** 自动批次：门全开后做绑定的指令，做完关门。O(1) / 批 / tick，TNT 查一次进行中的轰炸 */
    private static void autoStep(MinecraftServer server, Batch b) {
        if (b.kept) return;
        StrikeJob j = b.job;
        if (!j.all) return;
        int now = server.getTickCount();
        if (b.allAt < 0) b.allAt = now;
        if (!b.started) {
            if (now - b.allAt > b.order.patience()) {
                ModLog.LOG.info("[strike] auto {}：门开好 {} tick 没把指令做起来，关门", j.army.faction(), b.order.patience());
                close(b);
                return;
            }
            if (b.order.kind() == AutoOrder.Kind.EXIT) {
                b.started = true;
                keep(b);
                return;
            }
            if (b.order.kind() == AutoOrder.Kind.TNT) {
                ServerPlayer leader = b.owner == null ? null : server.getPlayerList().getPlayer(b.owner);
                b.started = leader != null && TntDeployment.fire(leader, j, GlobalRng.INSTANCE.nextLong()).ok();
                if (!b.started && leader == null) close(b);
                return;
            }
            if (now == b.allAt && b.order.stage() != null) b.order.stage().run();
            // 一波的门（GateWave）：等整波开完、站稳 1s（SETTLE=20t）才出；之后每 5 tick 试一次。没有 gate 的自动门也在全开满 1s（20t）后再出兵
            if (b.order.gate() != null) {
                if (b.order.gate().getAsBoolean() && (now - b.allAt) % 5 == 0) b.started = NullStrike.deploy(server, b.order.squads(), j) == null;
            } else if (now - b.allAt >= 20 && (now - b.allAt) % 20 == 0) b.started = NullStrike.deploy(server, b.order.squads(), j) == null;
            return;
        }
        boolean done = b.order.kind() == AutoOrder.Kind.TNT ? !TntBombard.busy(j) : j.roundDone;
        if (!done) return;
        if (b.doneAt < 0) b.doneAt = now;
        if (now - b.doneAt >= b.order.linger()) keep(b);
    }
}
