package io.github.noncontextual.playerecho.boss;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.JsonReq;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.deploy.GateBatches;
import io.github.noncontextual.playerecho.deploy.GateSkills;
import io.github.noncontextual.playerecho.deploy.GateSkills.Action;
import io.github.noncontextual.playerecho.deploy.GateWave;
import io.github.noncontextual.playerecho.deploy.StrikeLayouts;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.kits.Abilities;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.world.SettingKey;
import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 门技能的执行端（ontology §9）：deploy/GateSkills 决定什么时候做什么，这里把动作落到世界——待命生成走召唤的同一条生成路径（SummonRequests.prepare / stage），
 * 出兵波走 GateWave，突袭门与防空门走 GateBatches 的门技能批次（进门网、不占全服批次上限）。
 * 状态按军队记（剩余数跟着军队走：真人接过 Bot 首领的信物仍用同一份），不落盘。
 * 成本：每支军队每 20 tick 扫一遍本次召唤的名册 O(人数)；防空门每 2 tick 只看一名目标，目标在空中拿锤 / 滑翔时才数兵
 */
public final class GateSkillRunner {
    /** 突袭只在目标离 Bot 一侧这么远时开（近了走路就到）；补兵波的门开在首领身后这么远 */
    static final double RAID_MIN = 20, BEHIND = 6;
    /** 防空门：目标高出被砸的人 HEIGHT 格以上、推算落点在他 NEAR 格内时，在落点上方 ABOVE 格开 */
    static final double HEIGHT = 6, NEAR = 4, ABOVE = 3;
    static final int SCAN = 20;

    private GateSkillRunner() {}

    static final class State {
        final GateSkills.Army model;
        BossSummons.Instance inst;
        /** 这支军队这一份的各队召唤实例：[0] = 首领那一队（inst），之后是同一次召唤的其余各队（§9：门技能状态按军队一份，不按队） */
        final List<BossSummons.Instance> members = new ArrayList<>();
        UUID leader;
        /** 已记过的阵亡（名字@生命）：死亡事件只记一次 */
        final java.util.Set<String> dead = new java.util.HashSet<>();
        /** 真人关掉自动化：门拆掉、名册与模型留着，再开时接着用 */
        boolean paused;
        final Map<Integer, GateBatches.Batch> raids = new HashMap<>(), antiAir = new HashMap<>();
        int pops, lastActive = -1, pendingAntiAir = -1;
        Vec3 targetPos, targetVel = Vec3.ZERO;
        int targetAt;
        /** 测试读：各门技能放过几次 */
        public final Map<String, Integer> fired = new HashMap<>();

        State(GateSkills.Army model, BossSummons.Instance inst, UUID leader) {
            this.model = model;
            this.inst = inst;
            this.leader = leader;
            if (inst != null) members.add(inst);
        }
    }

    /** 模型里的行号：首领那一队用编制行号，其余各队加队序前缀（各队编制的行号可以重） */
    static String key(int member, String row) {
        return member == 0 ? row : member + "#" + row;
    }

    static int member(String key) {
        int at = key.indexOf('#');
        return at < 0 ? 0 : Integer.parseInt(key.substring(0, at));
    }

    static String row(String key) {
        return key.substring(key.indexOf('#') + 1);
    }

    private static final Map<String, State> STATES = new LinkedHashMap<>();

    public static void clear() {
        STATES.clear();
    }

    /** 测试用 */
    static void put(String faction, State s) {
        STATES.put(faction, s);
    }

    /** 测试读 */
    public static GateSkills.Army model(String faction) {
        State s = STATES.get(faction);
        return s == null ? null : s.model;
    }

    /** 测试读：这支军队此刻开着的防空门批次 */
    static List<GateBatches.Batch> antiAirOpen(String faction) {
        State s = STATES.get(faction);
        return s == null ? List.of() : List.copyOf(s.antiAir.values());
    }

    public static int fired(String faction, GateSkills.Skill skill) {
        State s = STATES.get(faction);
        return s == null ? 0 : s.fired.getOrDefault(skill.key, 0);
    }

    /** 军队文件的 gateSkills；没有地狱门能力的军队不开门技能 */
    public static GateSkills.Config config(String faction) {
        JsonObject army = ContentRegistry.get().configuredFaction(faction);
        if (army == null || !(army.get("gateSkills") instanceof JsonObject g)) return GateSkills.Config.NONE;
        if (!io.github.noncontextual.playerecho.kits.FactionDefs.strings(army, "abilities").contains(Abilities.NETHER_GATE)) return GateSkills.Config.NONE;
        return GateSkills.Config.of(io.github.noncontextual.playerecho.kits.FactionDefs.strings(g, "use"),
                JsonReq.stringOr(g, SettingKey.DEPLOY.save, "surge"), JsonReq.integerOr(g, SettingKey.GATES.save, 6));
    }

    /** 召唤计划的位置行 → 首批生成的行：在场取维持数，再加待命目标（§9.1、§9.4）；领袖行不变，首批为 0 的行（维持在场 0）不进 */
    static List<Position> deployRows(List<Position> rows) {
        List<Position> out = new ArrayList<>();
        for (Position p : rows) {
            if (p.leads()) { out.add(p); continue; }
            int n = GateSkills.initial(p.count(), p.field(), p.value().staged());
            if (n == 0 && p.count() > 0) continue;
            out.add(new Position(p.id(), new Position.Value(p.bot(), n, Math.min(p.field(), n), null, null)));
        }
        return out;
    }

    static List<GateSkills.RowDef> rowDefs(FactionTemplate.Squad plan) {
        return rowDefs(plan, 0, ref -> {
            var bot = io.github.noncontextual.playerecho.army.Players.bot(null, ref);
            return bot != null && bot.nick() != null;
        });
    }

    /** fixed = 这个 Bot 引用是固定昵称（同时最多 1 名） */
    static List<GateSkills.RowDef> rowDefs(FactionTemplate.Squad plan, int member, java.util.function.Predicate<String> fixed) {
        List<GateSkills.RowDef> out = new ArrayList<>();
        for (Position p : plan.positions())
            if (!p.leads() && p.count() > 0)
                out.add(new GateSkills.RowDef(key(member, p.id()), p.count(), p.field(), p.value().staged(), fixed.test(p.bot()) ? 1 : Integer.MAX_VALUE));
        return out;
    }

    static Map<String, Integer> caps(List<GateSkills.RowDef> defs) {
        Map<String, Integer> out = new HashMap<>();
        for (var d : defs) if (d.cap() != Integer.MAX_VALUE) out.put(d.id(), d.cap());
        return out;
    }

    /**
     * Bot 首领召唤：这支军队换成新的一份（剩余数初值取编制的总数 count）。没有门技能的军队也建一份（只记剩余、首领死亡时冻结并让待命退场，§9.2）；
     * 同一次召唤里不带领袖的其余各队并进首领那一份
     */
    static void start(BossSummons.Instance inst, int now) {
        if (inst.army == null) return;
        State s = STATES.get(inst.army.faction);
        if (s != null && s.model.finite() && s.model.leaderAlive() && s.inst != inst && !s.inst.over()
                && inst.spec.squad().commander() == null && !s.members.contains(inst)) {
            s.model.join(rowDefs(inst.spec.plan(), s.members.size(), fixed()));
            s.members.add(inst);
            return;
        }
        if (s != null) stop(inst.army);
        // Dev 召来的首领带从属军（sub:…）：从属军没有军队文件，门技能照召唤模板所属的军队
        String source = inst.subordinate() ? inst.spec.army() : inst.army.faction;
        STATES.put(inst.army.faction, new State(GateSkills.Army.bot(config(source), rowDefs(inst.spec.plan(), 0, fixed()), now), inst, inst.id));
    }

    private static java.util.function.Predicate<String> fixed() {
        return ref -> {
            var bot = io.github.noncontextual.playerecho.army.Players.bot(null, ref);
            return bot != null && bot.nick() != null;
        };
    }

    /** 召唤实例收场（撤下或全军覆没）：没被真人接过的那一份跟着丢掉 */
    static void ended(BossSummons.Instance inst) {
        State s = inst.army == null ? null : STATES.get(inst.army.faction);
        if (s != null && s.inst == inst && !s.model.leaderAlive()) stop(inst.army);
    }

    static void stop(LeaderArmy army) {
        State s = army == null ? null : STATES.remove(army.faction);
        if (s == null) return;
        s.raids.values().forEach(GateBatches::demolish);
        s.antiAir.values().forEach(GateBatches::demolish);
    }

    /** 信物被触发、全军坠虚空（Dismissal.voidAll）：首领留场，但待命不再补、门技能停下；他之后再用掉普通图腾也不出兵 */
    public static void voided(LeaderArmy army) {
        SummonStaging.cancelArmy(army);
        stop(army);
    }

    /** 首领用掉一枚普通图腾（JamatoBoss.popped）：下一次推进时放图腾弹出波 */
    static void popped(UUID leader) {
        for (State s : STATES.values()) if (leader.equals(s.leader)) s.pops++;
    }

    /** Bot 首领倒下：待命退场，剩余冻结为在场人数 */
    static void leaderDied(MinecraftServer server, BossSummons.Instance inst) {
        State s = inst.army == null ? null : STATES.get(inst.army.faction);
        if (s == null || s.inst != inst) return;
        s.members.forEach(SummonStaging::cancel);
        View v = view(server, s);
        execute(server, s, null, s.model.leaderDied(v), v, server.getTickCount());
    }

    /**
     * 真人首领开着自动化（§9.4）：接过 Bot 首领信物的军队沿用那一份（有限，名册仍记在那次召唤上）；否则按军队当前领袖的编制建一份无限的，
     * 维持在场数见 HumanMaintain（面板设的；一行都没设过时用编制的）
     */
    static void human(MinecraftServer server, LeaderArmy army, ServerPlayer leader) {
        int now = server.getTickCount();
        State s = resume(army.faction, leader.getUUID());
        if (s == null && STATES.get(army.faction) instanceof State old && old.paused) stop(army);
        else if (s == null) s = STATES.get(army.faction);
        if (s != null && !s.model.leaderAlive()) {
            s.model.takenOver(now);
            s.leader = leader.getUUID();
        }
        if (s == null) {
            var inst = SummonRequests.automationInstance(server, army, leader);
            if (inst == null) return;
            var config = config(army.faction);
            if (config.use().isEmpty()) return;
            var defs = rowDefs(inst.spec.plan());
            STATES.put(army.faction, s = new State(GateSkills.Army.human(config, HumanMaintain.effective(army, defs), caps(defs), now), inst, leader.getUUID()));
        }
        tick(server, s, leader, now);
    }

    /** 真人首领在面板上改了维持在场数：正在跑的那一份（无限的）按新表换行 */
    static void maintainChanged(LeaderArmy army) {
        State s = STATES.get(army.faction);
        if (s != null) s.model.maintain(HumanMaintain.effective(army, rowDefs(s.inst.spec.plan())));
    }

    /** 自动化关掉：门拆掉、暂停；名册与模型留着（再开时已在场的兵照算，不重补一批）。接手的有限军队本来就留着 */
    static void humanOff(LeaderArmy army) {
        humanOff(army.faction);
    }

    static void humanOff(String faction) {
        State s = STATES.get(faction);
        if (s == null || s.model.finite() || s.paused) return;
        s.paused = true;
        s.raids.keySet().forEach(s.model::raidGone);
        s.raids.values().forEach(GateBatches::demolish);
        s.antiAir.values().forEach(GateBatches::demolish);
        s.raids.clear();
        s.antiAir.clear();
        s.pendingAntiAir = -1;
    }

    /** 同一名真人再开自动化：接着用暂停的那一份；换了人或没暂停的为 null */
    static State resume(String faction, UUID leader) {
        State s = STATES.get(faction);
        if (s == null || !s.paused || !leader.equals(s.leader)) return null;
        s.paused = false;
        return s;
    }

    /** 兵死亡（ServerPlayerEntityMixin.die 开头）：按死亡事件记剩余，不靠名册扫描（扫描之间出场又死的也记得到） */
    public static void died(ServerPlayer p) {
        if (STATES.isEmpty() || !p.getTags().contains(NullArmy.TAG)) return;
        String name = p.getScoreboardName();
        String life = StagedBots.life(name);
        for (State s : STATES.values())
            for (int k = 0; k < s.members.size(); k++) {
                var inst = s.members.get(k);
                if (name.equalsIgnoreCase(inst.leaderName) || !inst.ledger.owns(name)) continue;
                memberDied(s.model, s.dead, key(k, Position.baseId(inst.ledger.row(name))), name, life);
                return;
            }
    }

    /** 一名成员死了一次：同一条生命只减一次剩余 */
    static boolean memberDied(GateSkills.Army model, java.util.Set<String> dead, String row, String name, String life) {
        if (!dead.add(name.toLowerCase(java.util.Locale.ROOT) + "@" + life)) return false;
        model.died(row);
        return true;
    }

    /** BossSummons 每 tick（召唤实例在场或首领已倒下）：self = 在场的首领，null = 只记账（阵亡、消失） */
    static void tick(MinecraftServer server, BossSummons.Instance inst, ServerPlayer self, int now) {
        State s = inst.army == null ? null : STATES.get(inst.army.faction);
        if (s != null && s.inst == inst && (self != null || inst.id.equals(s.leader))) tick(server, s, self, now);
    }

    private static void tick(MinecraftServer server, State s, ServerPlayer self, int now) {
        if (self != null) {
            if (s.lastActive == now) return;
            s.lastActive = now;
        }
        // 防空门到点就关、图腾弹出波当 tick 放，不等名册扫描（审计：最多晚 19 tick）
        execute(server, s, self, s.model.closeDue(now), null, now);
        if (self != null && s.pops > 0) {
            View v = view(server, s);
            for (; s.pops > 0; s.pops--) execute(server, s, self, s.model.popWave(now, v), v, now);
        }
        ServerPlayer target = self == null ? null : target(server, s, self);
        if (target != null && now % 2 == 0) track(s, target, now);
        if (self != null && target != null && now % 2 == 0 && airborne(target)) {
            BlockPos at = impactSite(server, s, self, target);
            if (at != null) execute(server, s, self, s.model.antiAir(now), null, now);
            if (at != null) openPendingAntiAir(server, s, self, at);
        }
        if (now % SCAN != 0) return;
        for (var e : List.copyOf(s.raids.entrySet()))
            if (GateBatches.of(e.getValue().job) == null || e.getValue().job.finished) {
                s.raids.remove(e.getKey());
                s.model.raidGone(e.getKey());
            }
        View v = view(server, s);
        if (self != null) {
            if (target != null && far(server, s, self, target)) execute(server, s, self, s.model.raid(now, v), v, now);
        }
        execute(server, s, self, s.model.tick(now, v), v, now);
        if (s.model.disbanded()) STATES.values().remove(s);
    }

    // ---------------- 世界 ----------------

    /** 本次召唤名册的在场 / 待命人数（行 = 编制里的行号）；顺带记阵亡 */
    record View(Map<String, Integer> field, Map<String, Integer> staged, Map<String, String> fielded, Map<String, List<String>> held,
                Map<Integer, GateBatches.Batch> raids) implements GateSkills.View {
        public int field(String row) { return field.getOrDefault(row, 0); }

        public int staged(String row) { return staged.getOrDefault(row, 0); }

        public int raidUses(int batch) {
            var b = raids.get(batch);
            return b == null ? 0 : b.uses();
        }
    }

    private static View view(MinecraftServer server, State s) {
        Map<String, Integer> field = new HashMap<>(), staged = new HashMap<>();
        Map<String, String> fielded = new HashMap<>();
        Map<String, List<String>> held = new HashMap<>();
        for (int k = 0; k < s.members.size(); k++) {
            var inst = s.members.get(k);
            view(server, inst, k, field, staged, fielded, held);
        }
        if (!s.model.finite()) enlisted(server, s, field);
        return new View(field, staged, fielded, held, s.raids);
    }

    /** GROUP1226 */
    private static void enlisted(MinecraftServer server, State s, Map<String, Integer> field) {
        Map<String, String> rows = new HashMap<>();
        for (int k = 0; k < s.members.size(); k++)
            for (Position p : s.members.get(k).spec.plan().positions())
                if (!p.leads()) rows.putIfAbsent(p.bot(), key(k, p.id()));
        for (var e : NullArmy.units().entrySet()) {
            BotUnit u = e.getValue();
            String row = u.spec == null || u.standalone() || u.command.held() || LeaderArmy.ofUnit(u) != s.inst.army ? null : rows.get(u.spec.bot());
            if (row == null || s.members.stream().anyMatch(m -> m.ledger.owns(e.getKey()))) continue;
            ServerPlayer p = server.getPlayerList().getPlayer(u.id);
            if (p != null && p.isAlive()) field.merge(row, 1, Integer::sum);
        }
    }

    private static void view(MinecraftServer server, BossSummons.Instance inst, int k, Map<String, Integer> field, Map<String, Integer> staged,
                             Map<String, String> fielded, Map<String, List<String>> held) {
        for (String name : inst.ledger.names()) {
            if (name.equalsIgnoreCase(inst.leaderName)) continue;
            String row = key(k, Position.baseId(inst.ledger.row(name)));
            BotUnit u = NullArmy.units().get(name);
            if (u == null) {
                if (StagedBots.stagedPending(name)) staged.merge(row, 1, Integer::sum);
                continue;
            }
            if (u.command.held()) {
                staged.merge(row, 1, Integer::sum);
                held.computeIfAbsent(row, r -> new ArrayList<>()).add(name);
                continue;
            }
            ServerPlayer p = server.getPlayerList().getPlayer(u.id);
            if (p != null && p.isAlive()) {
                field.merge(row, 1, Integer::sum);
                fielded.put(name, row);
            }
        }
        for (var birth : inst.stagedReserve)
            if (!birth.placement().leader()) staged.merge(key(k, Position.baseId(birth.placement().address().row())), 1, Integer::sum);
    }

    private static void execute(MinecraftServer server, State s, ServerPlayer leader, List<Action> actions, View v, int now) {
        for (Action a : actions) {
            switch (a) {
                case Action.Stage st -> stage(server, s, st.row(), st.n());
                case Action.Wave w -> { if (leader != null) wave(server, s, leader, w, v); }
                case Action.Raid r -> { if (leader != null) raid(server, s, leader, r); }
                case Action.CloseRaid c -> GateBatches.demolish(s.raids.remove(c.batch()));
                case Action.AntiAir g -> s.pendingAntiAir = g.gate();
                case Action.CloseAntiAir c -> GateBatches.demolish(s.antiAir.remove(c.gate()));
                case Action.Exit e -> exit(server, v, e.row());
                case Action.Disband d -> ModLog.LOG.info("[gate] {} 剩余数全为 0，军队消失", s.inst.army.faction);
            }
        }
    }

    private static void stage(MinecraftServer server, State s, String key, int n) {
        int k = member(key);
        if (k >= s.members.size()) return;
        var inst = s.members.get(k);
        String row = row(key);
        if (!inst.stagedReserve.isEmpty()) return;
        Position plan = null;
        for (Position p : inst.spec.plan().positions()) if (p.id().equals(row)) plan = p;
        if (plan == null) return;
        String kind = row + Position.RESERVE;
        int have = inst.ledger.held(kind);
        int want = stagedTarget(have, n, BotSpawning.regularRoom());
        if (want <= have) return;
        var part = new Position(kind, new Position.Value(plan.bot(), want, 0, null, null));
        var slots = inst.ledger.vacancies(List.of(part), inst.owner, BotSpawning.regularRoom(), BotSpawning.personalRoom(inst.army));
        if (slots.isEmpty()) return;
        // 逐名：一个名字被占（固定昵称在别处）不连累同批其余的
        String problem = SummonRequests.prepare(inst, slots, true);
        if (problem != null) ModLog.LOG.info("[gate] {} {} 待命有 {} 名补不了：{}", inst.army.faction, row, slots.size() - inst.stagedReserve.size(), problem);
        if (!inst.stagedReserve.isEmpty()) SummonRequests.queueStaging(inst);
    }

    /** 待命行要记的总人数：先按剩余名额裁，再按一行上限裁，构造 Position.Value 前不会越界（tick 路径上不抛） */
    static int stagedTarget(int have, int n, int room) {
        return Math.min(Position.MAX_COUNT, have + Math.max(0, Math.min(n, room)));
    }

    private static void wave(MinecraftServer server, State s, ServerPlayer leader, Action.Wave w, View v) {
        List<String> names = new ArrayList<>();
        w.rows().forEach((row, n) -> names.addAll(v.held().getOrDefault(row, List.of()).stream().limit(n).toList()));
        if (names.isEmpty()) return;
        var config = s.model.config();
        StrikeSettings settings = GateWave.batchSettings(StrikeSettings.Placement.SURFACE, GateSkills.waveGates(config.gates(), names.size()));
        settings.deploy = config.deploy() == GateSkills.Deploy.PAIRS ? StrikeSettings.Deploy.PAIRS : StrikeSettings.Deploy.SURGE;
        settings.closeOrder = StrikeSettings.CloseOrder.RANDOM;
        settings.interval = 2;
        settings.closeInterval = 4;
        var skill = w.pop() ? GateSkills.Skill.POP_WAVE : GateSkills.Skill.REFILL;
        GateWave wave = GateWave.open(server, s.inst.army, leader, List.of(behind(leader)), List.of(settings), names, 2, skill.key, 20, Integer.MAX_VALUE);
        if (wave == null) return;
        s.fired.merge(skill.key, 1, Integer::sum);
        ModLog.LOG.info("[gate] {} {}：{} 名", s.inst.army.faction, skill.key, names.size());
    }

    private static void raid(MinecraftServer server, State s, ServerPlayer leader, Action.Raid r) {
        ServerPlayer target = target(server, s, leader);
        if (target == null) {
            s.model.raidGone(r.a());
            s.model.raidGone(r.b());
            return;
        }
        var side = side(server, s, leader);
        int near = raidGates(side), far = raidGates(side);
        open(server, s, leader, r.a(), side.centre(), near);
        open(server, s, leader, r.b(), target.blockPosition(), far);
        s.fired.merge(GateSkills.Skill.RAID.key, 1, Integer::sum);
        ModLog.LOG.info("[gate] {} raid：{} + {} 座（{} 名 Bot 在追 {}）", s.inst.army.faction, near, far, side.travellers(), target.getName().getString());
    }

    private static int raidGates(Side side) {
        return GateSkills.raidGates(side.travellers(), io.github.noncontextual.playerecho.brain.core.GlobalRng.INSTANCE.nextDouble());
    }

    private static void open(MinecraftServer server, State s, ServerPlayer leader, int id, BlockPos centre, int gates) {
        StrikeSettings settings = GateWave.batchSettings(StrikeSettings.Placement.SURFACE, gates);
        settings.density = StrikeSettings.Density.SPARSE;
        settings.shape = List.of(StrikeLayouts.SHAPES).indexOf("random");
        settings.closeOrder = StrikeSettings.CloseOrder.RANDOM;
        try {
            var b = GateBatches.openAuto(server, leader, s.inst.army, leader.level(), centre, settings, GateBatches.AutoOrder.exit(), null, 2);
            GateWave.window(b.job, centre.getY(), settings);
            GateWave.scatter(b.job, GateSkills.RAID_AIR);
            s.raids.put(id, b);
        } catch (IllegalArgumentException no) {
            s.model.raidGone(id);
            ModLog.LOG.info("[gate] {} raid 开不了：{}", s.inst.army.faction, no.getMessage());
        }
    }

    private static void exit(MinecraftServer server, View v, String row) {
        if (v == null) return;
        for (String name : v.held().getOrDefault(row, List.of())) Dismissal.sendOff(server, name);
    }

    private record Side(BlockPos centre, int travellers) {}

    /** 有索敌目标的 Bot 一侧：首领索敌半径内在场的本军兵的重心（没有就首领脚下） */
    private static Side side(MinecraftServer server, State s, ServerPlayer leader) {
        double r = s.inst.spec.targetRadius(), x = 0, y = 0, z = 0;
        int n = 0;
        for (BotUnit u : NullArmy.units().values()) {
            if (u.standalone() || LeaderArmy.ofUnit(u) != s.inst.army || u.command.held()) continue;
            ServerPlayer p = server.getPlayerList().getPlayer(u.id);
            if (p == null || p == leader || !p.isAlive() || !WorldScope.same(p, leader) || p.distanceToSqr(leader) > r * r) continue;
            x += p.getX();
            y += p.getY();
            z += p.getZ();
            n++;
        }
        return n == 0 ? new Side(leader.blockPosition(), 0) : new Side(BlockPos.containing(x / n, y / n, z / n), n);
    }

    private static boolean far(MinecraftServer server, State s, ServerPlayer leader, ServerPlayer target) {
        BlockPos c = side(server, s, leader).centre();
        return WorldScope.same(target, leader) && target.distanceToSqr(Vec3.atCenterOf(c)) >= RAID_MIN * RAID_MIN;
    }

    /** 首领此刻的目标（Boss 战与伪领袖由 AutoSkills 选，真人首领取首要目标里最近的敌人） */
    private static ServerPlayer target(MinecraftServer server, State s, ServerPlayer self) {
        var d = s.inst.driver;
        if (d.current == null && NullArmy.unitOf(self) == null && server.getTickCount() % SCAN == 0)
            d.track(AutoSkills.pick(server, d, self, AutoSkills.enemies(server, s.inst.army, self, s.inst.spec.targetRadius())));
        ServerPlayer t = d.current == null ? null : server.getPlayerList().getPlayer(d.current);
        return t != null && t.isAlive() && WorldScope.same(t, self) ? t : null;
    }

    /** 目标的速度按两次位置差算（真人的速度服务端不知道） */
    private static void track(State s, ServerPlayer target, int now) {
        Vec3 pos = target.position();
        s.targetVel = s.targetPos == null || now <= s.targetAt ? Vec3.ZERO : pos.subtract(s.targetPos).scale(1.0 / (now - s.targetAt));
        s.targetPos = pos;
        s.targetAt = now;
    }

    private static boolean airborne(ServerPlayer t) {
        return !t.onGround() && !t.isInWater() && !t.hasEffect(MobEffects.SLOW_FALLING) && (ItemCaps.mace(t.getMainHandItem()) || t.isFallFlying());
    }

    /** 推算的落点在首领或某名在场的兵 NEAR 格内、目标高出他 HEIGHT 格以上：落点上方 ABOVE 格；没有为 null */
    private static BlockPos impactSite(MinecraftServer server, State s, ServerPlayer leader, ServerPlayer t) {
        List<ServerPlayer> victims = new ArrayList<>();
        victims.add(leader);
        for (BotUnit u : NullArmy.units().values()) {
            if (u.standalone() || LeaderArmy.ofUnit(u) != s.inst.army || u.command.held()) continue;
            ServerPlayer p = server.getPlayerList().getPlayer(u.id);
            if (p != null && p != leader && p.isAlive() && WorldScope.same(p, t)) victims.add(p);
        }
        Vec3 v = s.targetVel;
        for (ServerPlayer victim : victims) {
            double h = t.getY() - victim.getY();
            if (h < HEIGHT) continue;
            double ticks = fallTicks(-v.y, h), lx = t.getX() + v.x * ticks, lz = t.getZ() + v.z * ticks;
            double dx = lx - victim.getX(), dz = lz - victim.getZ();
            if (dx * dx + dz * dz <= NEAR * NEAR) return BlockPos.containing(lx, victim.getY() + ABOVE, lz);
        }
        return null;
    }

    /** 从 h 格高、向下速度 down（格/tick）落到底要几 tick（重力 0.08，不计阻力） */
    static double fallTicks(double down, double h) {
        // h = down·t + 0.04·t²
        return (-down + Math.sqrt(Math.max(0, down * down + 0.16 * h))) / 0.08;
    }

    private static void openPendingAntiAir(MinecraftServer server, State s, ServerPlayer leader, BlockPos at) {
        if (s.pendingAntiAir < 0) return;
        int id = s.pendingAntiAir;
        s.pendingAntiAir = -1;
        StrikeSettings settings = GateWave.batchSettings(StrikeSettings.Placement.AIR, 1);
        try {
            s.antiAir.put(id, GateBatches.openAuto(server, leader, s.inst.army, leader.level(), at, settings, GateBatches.AutoOrder.exit(), null, 0));
            s.fired.merge(GateSkills.Skill.ANTI_AIR.key, 1, Integer::sum);
        } catch (IllegalArgumentException no) {
            ModLog.LOG.info("[gate] {} antiAir 开不了：{}", s.inst.army.faction, no.getMessage());
        }
    }

    private static BlockPos behind(ServerPlayer p) {
        double yaw = Math.toRadians(p.getYRot());
        return BlockPos.containing(p.getX() + Math.sin(yaw) * BEHIND, p.getY(), p.getZ() - Math.cos(yaw) * BEHIND);
    }
}
