package io.github.noncontextual.playerecho.boss;

import io.github.noncontextual.playerecho.unit.Placement;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.Positions;
import io.github.noncontextual.playerecho.army.Hostility;
import io.github.noncontextual.playerecho.army.GenerationDraft;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderOrderSpec;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Roster;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.boss.JamatoBoss.Phase;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 召唤请求：校验模板、排队、分组提交、回执 */
public final class SummonRequests {
    private SummonRequests() {}

    /** faction_templates §统一自动化 2 / 4：真人首领的物品技能走手动入口，背包里有这件物品就放，不动手上 */
    static int humanHandRecipe(MinecraftServer server, BossSummons.Instance inst, ServerPlayer self, ServerPlayer enemy, String recipe, int now) {
        double d = Math.sqrt(enemy.distanceToSqr(self));
        return switch (recipe) {
            case "hornReinforce", "hornRaid" -> {
                boolean raid = recipe.endsWith("Raid");
                if (raid ? d < 18 || d > 64 : SoloBots.nearbyAllies(server, inst, self, 20) >= 10) yield 0;
                yield io.github.noncontextual.playerecho.army.HornControl.blowFromInventory(self, inst.army) ? (raid ? 900 : 700) : 0;
            }
            default -> 0;
        };
    }

    /** 跳过固定昵称已在场或待上线的非首领成员（如 Wemmbu 已单体生成时，不阻塞整支 Arachn1d 军） */
    static List<SummonLedger.Slot> skipTaken(MinecraftServer server, UUID owner, List<SummonLedger.Slot> slots) {
        var out = new ArrayList<SummonLedger.Slot>(slots.size());
        for (var slot : slots) {
            if (slot.remnant() == null) {
                var bot = Players.bot(owner, slot.row().bot());
                if (bot != null && bot.nick() != null && BotSpawning.nameTaken(server, bot.nick())) continue;
            }
            out.add(slot);
        }
        return out;
    }

    /** 门技能补待命（GateSkillRunner）：prepare 好的一批按召唤的同一条生成路径排进待命区 */
    static void queueStaging(BossSummons.Instance inst) {
        SummonStaging.queue(inst, inst.army, inst.stagedReserve, member -> stage(inst, member), inst.ledger::disbanded, 2);
    }

    /**
     * 真人首领自动化的门技能（ontology §9.4）用的召唤实例：军队当前领袖的召唤计划（编制与索敌半径），名册记在这里；不进 ACTIVE。
     * 军队没有对应的召唤计划时为 null
     */
    /** 真人首领自动化用的召唤计划：这支军队的领袖模板首个编制，时期对得上的优先；没有为 null */
    static BossSummons.Spec automationSpec(LeaderArmy army) {
        if (army.maintainPlan != null && FactionTemplateLoader.builtin(army.maintainPlan) instanceof FactionTemplate chosen
                && army.faction.equals(chosen.army()) && !chosen.squads().isEmpty())
            return BossSummons.spec(chosen, chosen.squads().getFirst());
        String era = army.preset() == null ? null : army.preset().id();
        BossSummons.Spec spec = null;
        for (FactionTemplate template : FactionTemplateLoader.builtins()) {
            if (!army.faction.equals(template.army()) || template.squads().isEmpty()) continue;
            var squad = template.squads().getFirst();
            if (spec == null || era != null && era.equals(squad.preset())) spec = BossSummons.spec(template, squad);
        }
        return spec;
    }

    static BossSummons.Instance automationInstance(MinecraftServer server, LeaderArmy army, ServerPlayer leader) {
        BossSummons.Spec spec = automationSpec(army);
        if (spec == null) return null;
        int now = server.getTickCount();
        BlockPos at = leader.blockPosition();
        var out = new UnitOrders.Pt(WorldScope.id(leader), leader.getX(), leader.getY(), leader.getZ(), leader.getYRot());
        BossSummons.Instance inst = new BossSummons.Instance(spec, army, leader.level(), at, at, out, leader.getYRot(), "", null, leader.getUUID(), Phase.FIGHT, now);
        inst.owner = leader.getUUID();
        inst.id = leader.getUUID();
        inst.leaderName = leader.getScoreboardName();
        inst.instance = UUID.randomUUID();
        inst.ledger = new SummonLedger(spec.name(), leader.getUUID(), 1, 0);
        return inst;
    }

    static String prepare(BossSummons.Instance inst, List<SummonLedger.Slot> slots) {
        return prepare(inst, slots, false);
    }

    /** partial = 逐名：一名起不出来（名字被占、装备不可用）跳过它，已备好的留着，返回第一条问题；否则整批回滚 */
    static String prepare(BossSummons.Instance inst, List<SummonLedger.Slot> slots, boolean partial) {
        var server = inst.world.getServer();
        boolean ready = false;
        String first = null;
        try {
            for (var slot : slots) {
                if (slot.remnant() != null) {
                    inst.ledger.inherit(slot);
                    continue;
                }
                var row = slot.row();
                var address = new Placement.Address(inst.spec.id(), inst.instance, inst.ledger.group(), row.id(), slot.index());
                var b = BotSpawning.resolvePosition(server, inst.army, inst.owner, row, address, false, row.reserveOnly(),
                        io.github.noncontextual.playerecho.army.Positions.vanguard(inst.spec.squad().positions(), row));
                String problem = null;
                if (b == null) problem = row.id() + " 名字已占用或用尽";
                else {
                    var birth = BotSpawning.freeze(server, BotSpawning.actor(inst.army, b), b);
                    if (birth == null || !BotSpawning.reserve(server, inst.army, birth)) problem = row.id() + " 装备或名字不可用";
                    else inst.stagedReserve.add(birth);
                }
                if (problem == null) continue;
                if (!partial) return problem;
                if (first == null) first = problem;
            }
            inst.ledger.observe();
            ready = true;
            return first;
        } finally {
            if (!ready) {
                inst.stagedReserve.forEach(BotSpawning::release);
                inst.stagedReserve.clear();
            }
        }
    }

    /** 从属军这一队跟随总指挥（generation_1206 G2.4）：首领在 BOSS_SQUAD 跟总指挥，首领倒下后成员也跟总指挥 */
    static void followCommander(BossSummons.Instance inst, int squad) {
        String name = Tokens.holderName(FactionDefs.personalArmy(inst.owner));
        inst.army.squads[squad].set(new UnitOrders.State(LeaderOrderSpec.get().defStance(),
                new UnitOrders.Order("follow", null, null, inst.army.id(), 0, inst.owner, name), null));
        WorldState.markDirty();
    }

    static int freeSquad(LeaderArmy army) {
        for (int slot = 1; slot <= Squad.NUMBERED; slot++) {
            int candidate = slot;
            if (army.freeSquad(slot) && BossSummons.ACTIVE.values().stream().noneMatch(inst -> inst.army == army && inst.squad == candidate))
                return slot;
        }
        return -1;
    }

    static void stage(BossSummons.Instance inst, BotSpawning.Birth birth) {
        String row = birth.placement().address().row();
        try {
            var site = stagedSite(inst.world, inst.gate);
            int squad = birth.placement().leader() ? inst.subordinate() ? Squad.BOSS_SQUAD : inst.squad : -1;
            String name = BotSpawning.stageBirth(site.world(), site.pos(), inst.army, inst.owner, birth, squad);
            if (name == null) inst.ledger.missing(row, "生成被拒绝");
            else inst.ledger.accepted(row, birth.placement().address().index(), name);
        } catch (RuntimeException failure) {
            inst.ledger.missing(row, "生成失败");
            ModLog.LOG.warn("[summon] {} 待命生成失败", row, failure);
        } finally {
            BotSpawning.release(birth);
        }
    }

    record StageSite(ServerLevel world, Vec3 pos) {}

    static StageSite stagedSite(ServerLevel world, BlockPos near) {
        return new StageSite(Staging.world(world), Staging.nextCell(world, near));
    }

    public static FactionTemplate enemyTemplate(ServerPlayer player, String id) {
        return CustomFactions.list(player.getUUID()).stream().filter(row -> row.id().equals(id)).findFirst().orElse(null);
    }

    public static List<JamatoBoss.Summonable> presetKinds() {
        return FactionTemplateLoader.builtins().stream()
                .<JamatoBoss.Summonable>map(t -> new JamatoBoss.BossKind(t.name(), t.id())).toList();
    }

    public static boolean canReinforce(String id, UUID owner) {
        var raw = FactionTemplateLoader.builtin(id);
        if (raw == null) return false;
        var groups = groups(raw.effective(owner), owner, id, true);
        return !groups.isEmpty() && groups.stream().allMatch(group -> group.active() != null
                && group.active().phase == Phase.FIGHT && !group.active().toppingUp);
    }

    public static String summonCustom(ServerPlayer player, String id) {
        return summonCustom(player, id, null).problem();
    }

    /** 自建敌军：按本人 UUID 重取原模板再验，敌对关系在提交时才写 */
    public static Receipt summonCustom(ServerPlayer player, String id, java.util.function.Consumer<String> reply) {
        return summonCustom(player, id, reply, java.util.Map.of());
    }

    public static Receipt summonCustom(ServerPlayer player, String id, java.util.function.Consumer<String> reply, java.util.Map<Integer, SummonTactics> tactics) {
        if (!Perm.op(player)) return Receipt.refused(Perm.OPS_ONLY);
        var template = enemyTemplate(player, id);
        if (template == null) return Receipt.refused("阵营已删除");
        return submitEnemy(template.effective(player.getUUID()), player.createCommandSourceStack(), player.position(), null, false, reply, tactics);
    }

    static Receipt submitEnemy(FactionTemplate template, net.minecraft.commands.CommandSourceStack src,
                               net.minecraft.world.phys.Vec3 at, ServerPlayer target, boolean fresh,
                               java.util.function.Consumer<String> reply, java.util.Map<Integer, SummonTactics> tactics) {
        if (!FactionDefs.customArmy(template.army())) return BossSummons.submit(template, null, src, at, target, fresh, reply, tactics);
        var player = src.getPlayer();
        UUID requester = player == null ? null : player.getUUID();
        String problem = player == null ? null : templateProblem(player, template, template.id(), requester);
        if (problem != null) return Receipt.refused(problem);
        var army = LeaderArmy.of(template.army());
        if (player != null) {
            Hostility.set(army, Hostility.Kind.PLAYER, requester.toString(), Hostility.Level.ENEMY, player.getScoreboardName());
            army.hostility.declareHostile(FactionDefs.personalArmy(requester));
            for (LeaderArmy other : LeaderArmy.all()) if (other.ledBy(requester)) army.hostility.declareHostile(other.faction);
        }
        return BossSummons.submit(template, army, src, at, target, fresh, reply, tactics);
    }

    public static String customProblem(ServerPlayer player, FactionTemplate template) {
        return templateProblem(player, template.effective(player.getUUID()), template.id(), player.getUUID());
    }

    static String templateProblem(ServerPlayer player, FactionTemplate template, String key, UUID owner) {
        if (!JamatoBoss.enabled()) return "Boss 召唤已在服务器关闭";

        if (template.size() > FactionTemplateLoader.MAX_MEMBERS) return "覆盖后人数超过 700";
        if (template.size() == 0) return "阵营中还没有 Bot";
        if (BotSpawning.regularRoom() == 0) return "Bot 数量已达上限";
        var names = new java.util.HashSet<String>();
        for (int i = 0; i < template.squads().size(); i++) {
            var squad = template.squads().get(i);
            var current = BossSummons.ACTIVE.get(key + "/" + (i + 1));
            boolean same = BossSummons.sameLeader(current, owner, squad);
            if (current != null && !current.over() && !same) return "该模板的 Bot 已在场";
            var added = new java.util.HashSet<String>();
            var problem = Positions.check(squad.positions(), owner, added);
            if (problem != null) return problem;
            for (String name : added) {
                if (!names.add(name)) return "固定名重复：" + name;
                if (BotSpawning.nameTaken(player.level().getServer(), name) && !(same && current.ledger.owns(name)))
                    return name + " 已在场或待上线";
            }
        }
        return null;
    }

    static String devProblem(ServerPlayer player, LeaderArmy army, FactionTemplate template) {
        if (army == null || !Roster.of(army, player).unrestricted()) return "需要自己的开发者图腾";
        return templateProblem(player, template, template.id() + "@" + player.getUUID(), player.getUUID());
    }

    public static GenerationDraft.Submission submitDevTemplate(ServerPlayer player, LeaderArmy army, FactionTemplate template) {
        template = template.effective(player.getUUID());
        String problem = devProblem(player, army, template);
        return problem == null ? BossSummons.submit(template, army, player.createCommandSourceStack(), player.position(), null, false, null).submission()
                : new GenerationDraft.Submission(0, problem);
    }

    /** 并入本人携带的有效个人军队；不取手里别的信物 */
    public static String joinProblem(ServerPlayer player, FactionTemplate raw) {
        return devProblem(player, LeaderArmy.byId(FactionDefs.personalArmy(player.getUUID())), raw.effective(player.getUUID()));
    }

    public static Receipt join(ServerPlayer player, FactionTemplate raw, java.util.function.Consumer<String> reply) {
        return join(player, raw, player.position(), reply);
    }

    /** at = 在哪生成（地图命令 /pecho map ally … at） */
    public static Receipt join(ServerPlayer player, FactionTemplate raw, Vec3 at, java.util.function.Consumer<String> reply) {
        String problem = joinProblem(player, raw);
        return problem != null ? Receipt.refused(problem) : BossSummons.submit(raw.effective(player.getUUID()), LeaderArmy.byId(FactionDefs.personalArmy(player.getUUID())),
                player.createCommandSourceStack(), at, null, false, reply);
    }

    /** 一次提交的逐队回执：members 是进入队列的人数，不等于已上线 */
    public record Receipt(int squads, int failed, int members, String problem) {
        static Receipt refused(String problem) { return new Receipt(0, 0, 0, problem); }

        GenerationDraft.Submission submission() { return new GenerationDraft.Submission(members, problem); }
    }

    record Group(int number, String key, FactionTemplate.Squad squad, BossSummons.Instance active) {
        boolean needsLeader() { return squad.commander() != null && active == null; }
    }

    static List<Group> groups(FactionTemplate template, UUID owner, String root, boolean builtin) {
        var groups = new ArrayList<Group>();
        for (int i = 0; i < template.squads().size(); i++) {
            var squad = template.squads().get(i);
            if (squad.size() == 0) continue;
            String key = builtin && i == 0 ? root : root + "/" + (i + 1);
            var current = BossSummons.ACTIVE.get(key);
            groups.add(new Group(i + 1, key, squad, BossSummons.sameLeader(current, owner, squad) ? current : null));
        }
        return groups;
    }
}
