package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.deploy.GateBatches;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import io.github.noncontextual.playerecho.deploy.TntDeployment;
import io.github.noncontextual.playerecho.unit.CeremonyItems;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.weapons.TntBombard;
import io.github.noncontextual.playerecho.weapons.TntPlan;
import io.github.noncontextual.playerecho.weapons.WitherCannon;
import io.github.noncontextual.playerecho.weapons.WitherCannonPattern;
import io.github.noncontextual.playerecho.platform.CommandBuilders;
import io.github.noncontextual.playerecho.world.TargetKind;
import io.github.noncontextual.playerecho.world.EntityLookup;
import io.github.noncontextual.playerecho.platform.CommandResult;
import io.github.noncontextual.playerecho.world.SpokeNight;
import io.github.noncontextual.playerecho.world.DeathSound;
import io.github.noncontextual.playerecho.input.Crosshair;
import io.github.noncontextual.playerecho.world.BlockPreference;
import io.github.noncontextual.playerecho.world.SettingKey;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.platform.Hooks;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.Ceremony;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import java.util.Optional;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 领袖动作的单一入口（leader_commands §10.2）：命令、面板按钮、左键都先变成 Action 再交给 dispatch。分发顺序：权限（唯一判定 armies）→ 定军队 →
 * 定编队（@&lt;n&gt; / @all / 上一组）→ 查表 → 条件 → 执行（设值幂等，§4.8）→ 落盘与刷新面板。分发函数里没有开关：面板按钮与命令
 * 在发出前算好显式值。回执由调用方发：键入的命令与面板、左键的结果都进动作栏（§9.1），只有 status 进聊天栏
 */
public final class LeaderDispatcher {
    public interface Presentation {
        default String selectedFaction(ServerPlayer player) { return LeaderArmy.ROOT_KEYED; }
        default void forget(UUID player) {}
        default void primaryTargetChanged(MinecraftServer server) {}
        default void commandApplied(MinecraftServer server) {}
        default void eraChanged(MinecraftServer server) {}
        default boolean patrolParticles(UUID player) { return true; }
    }

    static Presentation presentation = new Presentation() {};

    public static void wirePresentation(Presentation listener) {
        presentation = listener;
    }
    private LeaderDispatcher() {}

    /** 发出者：玩家（持信物）或 dev 代理（管理员经 dev leader &lt;阵营&gt;，不持信物）；player 可空（控制台的 dev 代理） */
    public record Issuer(CommandSourceStack src, ServerPlayer player, boolean dev) {
        public static Issuer of(ServerPlayer p) {
            return new Issuer(p.createCommandSourceStack(), p, false);
        }

        UUID uuid() {
            return player == null ? null : player.getUUID();
        }

        MinecraftServer server() {
            return src.getServer();
        }
    }

    /** 动作 = 阵营（可空）+ 路径（子命令）+ 参数 + 编队（null = 上一组，all，或 "1,3"） */
    public record Action(String faction, String path, List<String> args, String selector) {
        public static Action of(String faction, String path, String... args) {
            return new Action(faction, path, List.of(args), null);
        }

        /** 改一个设置项（{@link SettingKey}）：faction gate|army set &lt;项&gt; &lt;值…&gt; */
        public static Action set(String faction, SettingKey key, String... values) {
            return of(faction, "faction", key.args(values));
        }

        public Action at(String sel) {
            return new Action(faction, path, args, sel);
        }
    }

    /**
     * leader 的子命令（阵营 id 不许与它们重名，§10.1）；template / squad new / reinforce / assign 是编队模板第一刀（squad_templates §8），
     * disband 随第一刀提前（rev3）；merge 第 2 期（11-01）；squad（只设上一组）名字先占住
     */
    public static final List<String> SUBS = List.of("stance", "order", "squad", "assign", "disband", "merge", "status", "faction", "template", "reinforce", "ceremony", "target", "returnstage");
    /** 阵营行动（§6）：出兵类与能力类只对声明了它的军队执行 */
    public static final String DEPLOY_COMMAND = "deploy";
    public static final List<String> DEPLOY_ACTIONS = List.of("stage", DEPLOY_COMMAND, "dismiss", "pause"), CONTROL_ACTIONS = List.of("army", "enemy", "targets");
    /** 能力类行动的名字（§6）；哪支军队有哪几样由阵营文件定（declared） */
    public static final List<String> ABILITY_ACTIONS = List.of("gate", "cannon", "tnt", "spokeNight", "deathSound");

    /**
     * 这支军队的阵营有没有这项行动（design/army_model.md §4.1「能力分两层」，数据在阵营文件）：地狱门、TNT 矿车看它有没有哪个时期带这项
     *（这个时期没有的由各自的入口按时期拒绝并写原因）；凋零炮、光效、音效看阵营的 abilities。生成、遣散每支军队都有；出兵、暂停跟着地狱门。
     * 没有阵营文件的军队 id（只有测试会建）按 NULL 的内容取
     */
    public static boolean declared(String faction, String id) {
        return switch (id) {
            case "stage", "dismiss" -> true;
            case "gate", "pause" -> FactionDefs.declares(faction, FactionDefs.Feature.NETHER_GATE);
            case DEPLOY_COMMAND -> FactionDefs.deployFromTokenPanel(faction) || FactionDefs.declares(faction, FactionDefs.Feature.NETHER_GATE);
            case "tnt" -> LeaderArmy.declaresSkill(faction, "tntMinecart");
            case "cannon" -> LeaderArmy.declaresSkill(faction, "witherCannon");
            case "spokeNight", "deathSound" -> FactionDefs.ability(faction, id);
            default -> false;
        };
    }
    /** 有阵营文件的阵营 id（命令树按它建，进程内固定：reload 增删阵营会被拒，DataReload）；这个世界里另有的军队（测试建的）见 factions() */
    static final List<String> FACTIONS = validate(List.copyOf(io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().factionIds()));

    /** 全部能被命令的军队 id：有阵营文件的，加这个世界里已有的军队 */
    public static List<String> factions() {
        List<String> out = new ArrayList<>(FACTIONS);
        for (LeaderArmy a : LeaderArmy.all()) if (!out.contains(a.faction)) out.add(a.faction);
        return out;
    }

    /** 加载校验（§10.1）：阵营 id 不许与 leader 子命令名重名 */
    public static List<String> validate(List<String> factions) {
        for (String f : factions)
            if (SUBS.contains(f) || LeaderCommands.reserved().contains(f)) throw new IllegalArgumentException("阵营 id 与命令动词重名：" + f);
        return factions;
    }

    /**
     * 唯一的权限判定（§10.2 第 1 步）：发出者能命令的军队 = 他背包里带着有效信物的每一支（按背包格的顺序；作者 11-15「一个人可以指挥几支」）；
     * dev 代理 = 全部军队
     */
    public static boolean hasCommandArmy(ServerPlayer player) {
        return !armies(Issuer.of(player)).isEmpty();
    }

    public static List<String> armies(Issuer is) {
        if (is.dev()) return factions();
        return is.player() == null ? List.of() : Tokens.heldArmies(is.player());
    }

    /**
     * 没写阵营的动作发给哪一支（design/army_model.md §6 末段）：手上那件信物的军队（Tokens.tokenHand，OFFTOKEN1213）；手上不是信物时，只带一件就是那一件，
     * 带几件返回 null（要求写阵营）
     */
    static String handArmy(Issuer is, List<String> mine) {
        if (mine.size() == 1) return mine.get(0);
        String hand = is.player() == null ? null : Tokens.handArmy(is.player());
        return hand != null && mine.contains(hand) ? hand : null;
    }

    // ---------------- 上一组编队（§2.1，只在内存） ----------------

    /** 上一组：阵营（null = 命令里没写）+ 编队写法 + 那次命令实际发给的军队；没有 = 「名下全部」 */
    public record Group(String faction, String selector, String army) {
        /** 命令里写了阵营的一组：发给的就是那支军队 */
        public Group(String faction, String selector) {
            this(faction, selector, faction);
        }
    }

    static final Map<UUID, Group> LAST = new HashMap<>();
    static final Group ALL = new Group(null, "all", null);

    /** 上一组记的是另一支军队的编队（主手换了一件信物）时不带过来：这支军队没有上一组 */
    private static Group lastGroup(Issuer is, List<String> armies) {
        Group g = lastGroup(is.player());
        return g.army() != null && !armies.contains(g.army()) ? ALL : g;
    }

    public static Group lastGroup(ServerPlayer p) {
        return LAST.getOrDefault(p.getUUID(), ALL);
    }

    public static void clearMemory() {
        LAST.clear();
        presentation.forget(null);
    }

    /**
     * 下线清掉这名玩家的上一组（§8、AC-CMD-29⑤：重新登录后 = 名下全部），并从首要目标里移除（stance_v3 §2）。挂在 PlayerManager.remove 上
     * （ServerPlayerEvents.LEAVE）：Fabric 的 DISCONNECT 只在真连接断开时发，兵下线（BotPlayer.despawn → onDisconnect）不经过它
     */
    public static void register() {
        Hooks.LEAVE.register(p -> {
            LAST.remove(p.getUUID());
            presentation.forget(p.getUUID());
            primaryGone(p.level().getServer(), p.getUUID(), "已下线");
        });
        // 首要目标真阵亡（AFTER_DEATH 只在真死时发，不死图腾挡下的不发）即从集合里移除（作者 11-07）
        Hooks.AFTER_DEATH.register((e, src) -> {
            if (e instanceof ServerPlayer sp) primaryGone(sp.level().getServer(), sp.getUUID(), "已阵亡");
        });
    }

    private static void primaryGone(MinecraftServer server, UUID id, String why) {
        ArmyBossFacts.current().targetGone().accept(id);
        if (!LeaderArmy.primaryGone(server, id, why)) return;
        WorldState.markDirty();
        presentation.primaryTargetChanged(server);
    }

    // ---------------- 分发 ----------------

    public static CommandResult dispatch(Issuer is, Action a) {
        CommandResult r = run(is, a);
        if (r.ok()) {
            if (!a.path().equals("order") && !a.path().equals("stance") && !a.path().equals("target")) WorldState.save();
            presentation.commandApplied(is.server());
        }
        return r;
    }

    private static CommandResult run(Issuer is, Action a) {
        List<String> mine = armies(is);
        if (mine.isEmpty()) {
            if (is.player() != null && Perm.op(is.player()))
                return CommandResult.no("你没有有效的阵营信物；" + LeaderCommands.DEV_HINT);
            return CommandResult.no("你没有有效的阵营信物（不是领袖）");
        }
        if (is.dev() && a.faction() == null) return CommandResult.no("dev as 要写阵营");
        List<String> armies;
        if (a.faction() != null) armies = mine.contains(a.faction()) ? List.of(a.faction()) : List.of();
        else {
            String hand = handArmy(is, mine);
            if (hand == null) return CommandResult.no("你带着 " + mine.size() + " 支军队的信物：主手拿其中一件，或写阵营（" + String.join(" / ", mine) + "）");
            armies = List.of(hand);
        }
        if (armies.isEmpty()) return CommandResult.no("你不是 " + a.faction() + " 的领袖");
        List<String> scoped = scopedArgs(a);
        if (scoped == null) return CommandResult.no("这条命令不收编队 @" + a.selector() + "（编队写在它该在的位置，见 /pecho help）");
        return switch (a.path()) {
            case "stance", "order", "target" -> squadCommand(is, a, armies);
            case "status" -> status(is, a, armies);
            case "faction" -> faction(is, scoped, armies);
            case "template" -> template(is, scoped, armies);
            case "ceremony" -> ceremony(is, scoped, armies);
            case "reinforce" -> reinforce(is, a, armies);
            case "assign" -> assign(scoped, armies);
            case "withdraw", "returnstage" -> {
                boolean stage = a.path().equals("returnstage");
                if (stage && (a.selector() == null || !a.args().isEmpty())) yield CommandResult.no(LeaderCommands.use("army", "returnstage"));
                List<Squad> selected = select(is, a, armies, new String[1]);
                if (selected == null) yield CommandResult.no("请选择有效编队");
                if (armies.size() != 1) yield CommandResult.no("请指定一支军队");
                LeaderArmy army = LeaderArmy.of(armies.getFirst());
                var squads = selected.stream().map(sq -> sq.no).collect(java.util.stream.Collectors.toSet());
                yield stage ? NullArmy.returnToStage(is.server(), is.player(), army, squads) : NullArmy.withdraw(is.server(), army, squads);
            }
            case "squad" -> !scoped.isEmpty() && scoped.get(0).equals("new") ? squadNew(is, scoped, armies)
                    : CommandResult.no("只设上一组还没有实现；从模板建队：" + LeaderCommands.use("squad", "new"));
            case "disband" -> disband(scoped, armies);
            case "merge" -> merge(scoped, armies);
            default -> CommandResult.no("没有这个领袖命令：" + a.path());
        };
    }

    /** 定编队（§10.2 第 3 步）：写了 @n → 那几队；@all → 第 2 步定下的全部军队的全部编队；不写 → 上一组（dev 代理为 @all） */
    private static List<Squad> select(Issuer is, Action a, List<String> armies, String[] err) {
        String sel = a.selector();
        String faction = a.faction();
        if (sel == null) {
            if (is.dev() || is.player() == null) sel = "all";
            else {
                Group g = lastGroup(is, armies);
                sel = g.selector();
                if (faction == null) faction = g.faction();
            }
        }
        List<String> use = faction == null ? armies : List.of(faction);
        List<Squad> out = new ArrayList<>();
        if (sel.equals("all")) {
            for (String f : use) for (int n : squadSet(f, ALL_SQUADS)) out.add(LeaderArmy.of(f).squads[n]);
            return out;
        }
        if (use.size() > 1) {
            err[0] = "名下有几支军队，@" + sel + " 要写阵营";
            return null;
        }
        LeaderArmy army = LeaderArmy.of(use.get(0));
        for (String t : sel.split(",")) {
            for (int n : parseSquad(army.faction, t.trim())) {
                if (n < 0) {
                    err[0] = "编队写法：@<0–27>[,<n>…] 或 @all（0 = 全部未编队，0p = 人物队，0aux = 外援队，0aux:玩家名 = 单个外援队）：@" + sel;
                    return null;
                }
                if (!out.contains(army.squads[n])) out.add(army.squads[n]);
            }
        }
        return out;
    }

    /** 池的写法和「0 = 全部池」按这个阵营的池表认 */
    private static boolean specialGroup(String t) {
        return t.equalsIgnoreCase("0p") || t.equals("0特殊");
    }

    private static boolean auxiliaryGroup(String t) {
        return t.equalsIgnoreCase("0aux") || t.equals("0外援");
    }

    public static int[] parseSquad(String faction, String t) {
        if (auxiliaryGroup(t))
            return Squad.pools(faction).stream().filter(p -> Squad.isAuxiliaryPool(p.no())).mapToInt(Squad.Pool::no).toArray();
        if (specialGroup(t))
            return Squad.pools(faction).stream().filter(p -> Squad.poolPerson(p.no()) != null).mapToInt(Squad.Pool::no).toArray();
        int pool = Squad.poolOf(faction, t);
        if (pool >= 0) return new int[]{pool};
        try {
            int n = Integer.parseInt(t);
            if (n == 0) return Squad.poolNos(faction);
            if (n >= 1 && n <= Squad.NUMBERED) return new int[]{n};
        } catch (NumberFormatException ignored) {
            return new int[]{-1};
        }
        return new int[]{-1};
    }

    /** 回执里的编队组：@all 写「本军全部」/「名下全部」，否则「第1队、第3队」 */
    public static String groupLabel(String faction, String sel, List<Squad> sqs) {
        if ("all".equals(sel)) return faction == null ? "名下全部" : "本军全部";
        // 全部池都在时合写「未编队」（@0），否则逐个写池名
        int pools = 0;
        for (Squad s : sqs) if (Squad.isPool(s.no)) pools++;
        List<String> l = new ArrayList<>();
        boolean poolsDone = false;
        for (Squad s : sqs) {
            if (pools == Squad.poolNos(s.faction).length && Squad.isPool(s.no)) {
                if (!poolsDone) l.add("未编队");
                poolsDone = true;
            } else l.add(s.label());
        }
        return String.join("、", l);
    }

    private static CommandResult squadCommand(Issuer is, Action a, List<String> armies) {
        String[] err = {null};
        List<Squad> sqs = select(is, a, armies, err);
        if (sqs == null) return CommandResult.no(err[0]);
        String sel = a.selector();
        String faction = a.faction();
        if (sel == null && !is.dev() && is.player() != null) {
            Group g = lastGroup(is, armies);
            sel = g.selector();
            if (faction == null) faction = g.faction();
        }
        if (sel == null) sel = "all";
        String label = groupLabel(faction, sel, sqs);
        List<LeaderArmy.CommandSnapshot> snapshots = new ArrayList<>();
        for (LeaderArmy army : armiesOf(sqs)) snapshots.add(new LeaderArmy.CommandSnapshot(army, of(army, sqs), is.server()));
        CommandResult r = switch (a.path()) {
            case "stance" -> stance(is, a.args(), sqs, label);
            case "target" -> target(is, a.args(), sqs, label);
            default -> order(is, a.args(), sqs, label);
        };
        if (!r.ok()) {
            snapshots.forEach(LeaderArmy.CommandSnapshot::rollback);
            return r;
        }
        var cancellation = a.path().equals("order") ? ArmyStealth.cancelGlideOnOrder(sqs) : null;
        if (needsWorldSave(sqs) && !WorldState.save()) {
            snapshots.forEach(LeaderArmy.CommandSnapshot::rollback);
            if (cancellation != null) cancellation.rollback();
            LeaderArmy.resync();
            return CommandResult.no("保存失败，编队命令未生效");
        }
        if (cancellation != null) cancellation.commit();
        if (a.path().equals("order") && is.player() != null && !sqs.isEmpty() && sqs.getFirst().state.order().route() != null)
            LeaderClick.showRoute(is.player(), sqs.getFirst().state.order().route(), LeaderClick.ROUTE_SHOW);
        if (a.path().equals("order") && a.args().size() == 2 && a.args().get(0).equals("attack") && !a.args().get(1).equals("end"))
            LeaderArmy.highlightAttack(Crosshair.hitOwner(target(is.server(), a.args().get(1)).orElse(null)));
        if (r.ok() && !is.dev() && is.player() != null) LAST.put(is.player().getUUID(), new Group(faction, sel, armies.size() == 1 ? armies.get(0) : null));
        // 只有人物、没有通用兵的编队：命令对人物不生效，回执写明（squad_templates §9.1 ④）
        if (r.ok() && !"all".equals(sel))
            for (LeaderArmy army : armiesOf(sqs)) {
                String note = SquadOps.personOnlyNote(army, of(army, sqs));
                if (note != null) r = CommandResult.ok(r.text() + "；" + note);
            }
        return r;
    }

    private static CommandResult stance(Issuer is, List<String> args, List<Squad> sqs, String label) {
        if (args.size() != 1 || LeaderOrderSpec.get().stance(args.get(0)) == null)
            return CommandResult.no(LeaderCommands.use("army", "stance"));
        String id = LeaderOrderSpec.get().stance(args.get(0)).id();
        int n = 0;
        for (LeaderArmy army : armiesOf(sqs)) n += army.stance(of(army, sqs), id);
        String l = LeaderOrderSpec.get().label(id);
        return n == 0 ? CommandResult.ok("已经是 " + l) : CommandResult.ok(label + "：" + l);
    }

    /**
     * 首要目标（stance_v3 §2）：target set &lt;玩家名…&gt; = 这几队的首要目标换成这些玩家（在线名字或 UUID；面板用 UUID，适用于真人和 Bot）；target clear = 清空。
     * 设了一直有效，直到改成别的、清空，或那名玩家真阵亡 / 下线（作者 11-07）
     */
    private static CommandResult target(Issuer is, List<String> args, List<Squad> sqs, String label) {
        String use = LeaderCommands.use("army", "target");
        if (args.isEmpty()) return CommandResult.no(use);
        MinecraftServer server = is.server();
        Map<UUID, String> ids = new java.util.LinkedHashMap<>();
        if (args.get(0).equals("set")) {
            if (args.size() < 2) return CommandResult.no(use);
            var armies = armiesOf(sqs);
            for (String n : args.subList(1, args.size())) {
                Entity entity = target(server, n).orElse(null);
                if (!(entity instanceof ServerPlayer q) || server.getPlayerList().getPlayer(q.getUUID()) != q)
                    return CommandResult.no("玩家或 Bot 不在线：" + n);
                for (LeaderArmy army : armies)
                    if (!army.canNamePrimary(server, is.player(), q))
                        return CommandResult.no("不能将 " + q.getName().getString() + " 设为首要目标");
                ids.put(q.getUUID(), q.getName().getString());
            }
        } else if (!args.get(0).equals("clear") || args.size() != 1) return CommandResult.no(use);
        int n = 0;
        for (LeaderArmy army : armiesOf(sqs)) n += army.primary(server, of(army, sqs), ids);
        String what = ids.isEmpty() ? "清空首要目标" : "首要目标 " + String.join("、", ids.values());
        return n == 0 ? CommandResult.ok("已经是 " + (ids.isEmpty() ? "没有首要目标" : what)) : CommandResult.ok(label + "：" + what);
    }

    static boolean needsWorldSave(List<Squad> sqs) {
        return sqs.isEmpty() || !armiesOf(sqs).stream().allMatch(army -> FactionDefs.soloArmy(army.faction));
    }

    private static List<LeaderArmy> armiesOf(List<Squad> sqs) {
        List<LeaderArmy> out = new ArrayList<>();
        for (LeaderArmy a : LeaderArmy.all())
            for (Squad s : sqs)
                if (a.squads[s.no] == s) {
                    out.add(a);
                    break;
                }
        return out;
    }

    private static List<Squad> of(LeaderArmy army, List<Squad> sqs) {
        List<Squad> out = new ArrayList<>();
        for (Squad s : sqs) if (army.squads[s.no] == s) out.add(s);
        return out;
    }

    private static String world(Issuer is) {
        return WorldScope.id(is.player() != null ? is.player().level() : is.src().getLevel());
    }

    private static float yaw(Issuer is) {
        return is.player() == null ? 0 : is.player().getYRot();
    }

    /** 三个坐标参数 → 点；按原版 Vec3ArgumentType 解析，`~` / `^` 相对下令者（作者 10-31 Q12：原地 = 键入 ~ ~ ~）。数字原样取，不把整数挪到格子中心 */
    private static Optional<UnitOrders.Pt> pt(Issuer is, List<String> a, int from) {
        try {
            String text = a.get(from) + " " + a.get(from + 1) + " " + a.get(from + 2);
            com.mojang.brigadier.StringReader reader = new com.mojang.brigadier.StringReader(text);
            net.minecraft.commands.arguments.coordinates.Coordinates arg = net.minecraft.commands.arguments.coordinates.Vec3Argument.vec3(false).parse(reader);
            // 原版解析读完第三个数就停，后面剩的（如 1.5E7 的 E7）不报错：剩字符一律拒绝，不悄悄截断
            if (reader.canRead()) return Optional.empty();
            CommandSourceStack src = is.player() != null ? is.player().createCommandSourceStack() : is.src();
            net.minecraft.world.phys.Vec3 v = arg.getPosition(src);
            net.minecraft.world.level.Level w = is.player() != null ? is.player().level() : is.src().getLevel();
            if (!validCoord(v.x, v.y, v.z, w.getMinY(), w.getMaxY())) return Optional.empty();
            return Optional.of(new UnitOrders.Pt(world(is), v.x, v.y, v.z, yaw(is)));
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException | IndexOutOfBoundsException e) {
            return Optional.empty();
        }
    }

    /** 坐标可用：三个都是有限数、水平在世界边界 ±3e7 内、高度在 [bottom, top + 1]（审计 #1：NaN 让相邻距离检查失效、粒子循环卡主线程） */
    public static boolean validCoord(double x, double y, double z, int bottom, int topInclusive) {
        return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z) && Math.abs(x) <= 3.0E7 && Math.abs(z) <= 3.0E7 && y >= bottom && y <= topInclusive + 1;
    }

    public static final int MAX_WAYPOINTS = 32;
    static final double MAX_LEG = 256;

    private static CommandResult order(Issuer is, List<String> args, List<Squad> sqs, String label) {
        if (args.isEmpty()) return CommandResult.no(LeaderCommands.use("army", "order"));
        MinecraftServer server = is.server();
        long now = server.getTickCount();
        String kind = args.get(0);
        if (kind.equals("attack")) return attack(is, args, sqs, label);
        LeaderOrderSpec.Option o = LeaderOrderSpec.get().order(kind);
        if (o == null) return CommandResult.no("没有这个指令：" + kind);
        UnitOrders.Pt dest = null;
        UnitOrders.Route route = null;
        if (o.takesRoute()) {
            if (args.size() < 2 || !(args.get(1).equals("loop") || args.get(1).equals("line")) || (args.size() - 2) % 3 != 0)
                return CommandResult.no(LeaderCommands.head("army", "order") + " " + kind + " <loop|line> x1 y1 z1 x2 y2 z2 …");
            List<UnitOrders.Pt> pts = new ArrayList<>();
            for (int i = 2; i < args.size(); i += 3) {
                UnitOrders.Pt p = pt(is, args, i).orElse(null);
                if (p == null) return CommandResult.no("坐标不合法");
                pts.add(p);
            }
            if (pts.size() < 2 || pts.size() > MAX_WAYPOINTS) return CommandResult.no("巡逻路线要 2–" + MAX_WAYPOINTS + " 个路点（现在 " + pts.size() + " 个）");
            for (int i = 1; i < pts.size(); i++) {
                UnitOrders.Pt p = pts.get(i), q = pts.get(i - 1);
                if (Math.sqrt((p.x() - q.x()) * (p.x() - q.x()) + (p.y() - q.y()) * (p.y() - q.y()) + (p.z() - q.z()) * (p.z() - q.z())) > MAX_LEG)
                    return CommandResult.no("相邻路点相距不能超过 " + (int) MAX_LEG + " 格（第 " + i + "–" + (i + 1) + " 个）");
            }
            route = new UnitOrders.Route(pts.get(0).world(), args.get(1).equals("loop"), List.copyOf(pts));
        } else if (args.size() == 3 && args.get(1).equals("player") && "leader".equals(o.effect("anchor"))) {
            // 跟随某玩家（stance_v3 §3）：order follow player <名字>
            return followPlayer(is, o, args.get(2), sqs, label);
        } else if (args.size() == 2 && "leader".equals(o.effect("anchor"))) {
            // 跟随第 N 队（§4.1）：order follow <1–27>
            return followSquad(is, o, args.get(1), sqs, label);
        } else if (args.size() == 4 && o.takesPos()) {
            dest = pt(is, args, 1).orElse(null);
            if (dest == null) return CommandResult.no("坐标不合法");
        } else if (o.needsPos() || args.size() != 1)
            return CommandResult.no(o.needsPos() ? LeaderCommands.head("army", "order") + " " + kind + " <x y z>（~ ~ ~ = 你脚下）"
                    : o.takesPos() ? LeaderCommands.head("army", "order") + " " + kind + " [x y z]" : o.label() + " 不带参数");
        int changed = 0;
        for (LeaderArmy army : armiesOf(sqs)) changed += army.order(server, of(army, sqs), new UnitOrders.Order(o.id(), dest, route, 0), now).size();
        String what = o.label() + (dest != null ? " " + dest.coords() : route != null ? "（" + route.pts().size() + " 个路点，" + (route.loop() ? "首尾相连" : "来回走") + "）" : "");
        return changed == 0 ? CommandResult.ok("已经是 " + what) : CommandResult.ok(label + "：" + what);
    }

    /**
     * 跟随第 N 队（leader_commands §4.1）：目标是第 1–27 队、有成员；任一所选编队经跟随链会回到自己（含跟随自己）即成环，整条命令拒绝、状态不变。
     * 每支军队按自己的第 N 队算（并军时各跟各的）
     */
    private static CommandResult followSquad(Issuer is, LeaderOrderSpec.Option o, String arg, List<Squad> sqs, String label) {
        int n;
        try {
            n = Integer.parseInt(arg);
        } catch (NumberFormatException e) {
            n = -1;
        }
        if (n < 1 || n > Squad.NUMBERED) return CommandResult.no(LeaderCommands.head("army", "order") + " " + o.id() + " [<1–27>]（不写 = 跟随我）");
        List<LeaderArmy> armies = armiesOf(sqs);
        for (LeaderArmy army : armies) {
            if (!army.hasMembers(n)) return CommandResult.no("第 " + n + " 队是空的，不能跟随");
            int[] f = army.follows();
            for (Squad s : of(army, sqs)) {
                if (s.no == n) return CommandResult.no(s.spaced() + "不能跟随自己");
                if (!Squad.cycle(f, s.no, n)) continue;
                return CommandResult.no("第 " + n + " 队已经（间接）跟随" + s.spaced() + "，不能互相跟随");
            }
        }
        MinecraftServer server = is.server();
        int changed = 0;
        for (LeaderArmy army : armies) changed += army.order(server, of(army, sqs), new UnitOrders.Order(o.id(), null, null, 0, n), server.getTickCount()).size();
        String what = "跟随第 " + n + " 队";
        return changed == 0 ? CommandResult.ok("已经是 " + what) : CommandResult.ok(label + "：" + what);
    }

    /** 跟随某玩家（stance_v3 §3）：玩家要在线；本军兵不行（跟随编队用 order follow &lt;编队号&gt;）。玩家下线 / 换维度时就地驻扎，回来接着跟 */
    private static CommandResult followPlayer(Issuer is, LeaderOrderSpec.Option o, String name, List<Squad> sqs, String label) {
        MinecraftServer server = is.server();
        ServerPlayer q = BotProfiles.online(server, name);
        if (q == null) return CommandResult.no("玩家不在线：" + name);
        if (NullArmy.unitOf(q) != null) return CommandResult.no(name + " 是我方 Bot；跟随编队用 /pecho army order " + o.id() + " <1–27>");
        int changed = 0;
        UnitOrders.Order ord = new UnitOrders.Order(o.id(), null, null, 0, 0, q.getUUID(), q.getName().getString());
        for (LeaderArmy army : armiesOf(sqs)) changed += army.order(server, of(army, sqs), ord, server.getTickCount()).size();
        String what = "跟随 " + q.getName().getString();
        return changed == 0 ? CommandResult.ok("已经是 " + what) : CommandResult.ok(label + "：" + what);
    }

    /** 攻击（§4.2）：order attack &lt;玩家 | 实体 UUID&gt;，同一目标 = 刷新；order attack end = 结束攻击、回退 */
    private static CommandResult attack(Issuer is, List<String> args, List<Squad> sqs, String label) {
        MinecraftServer server = is.server();
        if (args.size() != 2) return CommandResult.no(LeaderCommands.head("army", "order") + " attack <玩家|实体 UUID|end>");
        String v = args.get(1);
        if (v.equals("end")) {
            int n = 0;
            String back = null;
            for (LeaderArmy army : armiesOf(sqs))
                for (Squad s : of(army, sqs)) {
                    if (s.state.temp() == null) continue;
                    back = LeaderOrderSpec.get().label(s.state.temp().fallback().type());
                    army.revert(server, s);
                    n++;
                }
            return n == 0 ? CommandResult.ok("已经是 没有进行中的攻击") : CommandResult.ok(label + "：结束攻击，回到 " + back);
        }
        Entity t = target(server, v).orElse(null);
        if (t == null) return CommandResult.no(v.length() == 36 ? "找不到实体：" + v : "玩家不在线：" + v);
        t = Crosshair.hitOwner(t);
        if (!(t instanceof LivingEntity le) || !le.isAlive()) return CommandResult.no("只能攻击活体：" + t.getName().getString());
        if (t instanceof Player pl && (!Relations.targetablePlayer(pl))) return CommandResult.no("不能攻击 " + t.getName().getString() + "（队友或创造模式）");
        boolean refresh = false;
        for (LeaderArmy army : armiesOf(sqs)) {
            if (army.friend(server, t)) return CommandResult.no("不能攻击 " + t.getName().getString() + "（自己人）");
            for (Squad s : of(army, sqs)) refresh |= s.state.temp() != null && s.state.temp().target().equals(t.getUUID());
            army.attack(of(army, sqs), t, server.getTickCount(), false);
        }
        return CommandResult.ok(label + "：" + (refresh ? "刷新 " + t.getName().getString() + " 的位置" : "攻击 " + t.getName().getString()));
    }

    /** 玩家名或实体 UUID */
    static Optional<Entity> target(MinecraftServer server, String v) {
        if (v.length() == 36 && v.chars().filter(ch -> ch == '-').count() == 4) {
            UUID id;
            try {
                id = UUID.fromString(v);
            } catch (IllegalArgumentException e) {
                return Optional.empty();
            }
            Entity t = server.getPlayerList().getPlayer(id);
            return Optional.ofNullable(t != null ? t : EntityLookup.find(server, id));
        }
        return Optional.ofNullable(BotProfiles.online(server, v));
    }

    /** 准星方块的上表面（256 格、不穿方块、不算流体，同开门准星），点空返回 null */
    static UnitOrders.Pt crosshairTop(ServerPlayer p) {
        // 本 tick 的朝向（tickDelta 1）：0 会插值到上一 tick 的朝向，同 tick 先转头再点时射线方向不对
        HitResult hit = p.pick(256, 1f, false);
        if (!(hit instanceof BlockHitResult b) || hit.getType() != HitResult.Type.BLOCK) return null;
        var pos = b.getBlockPos();
        return new UnitOrders.Pt(WorldScope.id(p), pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5, p.getYRot());
    }

    // ---------------- 阵营行动（§6） ----------------

    private static CommandResult faction(Issuer is, List<String> args, List<String> armies) {
        if (args.isEmpty()) return CommandResult.no(LeaderCommands.use("army"));
        String id = args.get(0);
        List<String> rest = args.subList(1, args.size());
        boolean deploy = DEPLOY_ACTIONS.contains(id), control = CONTROL_ACTIONS.contains(id);
        boolean ability = ABILITY_ACTIONS.contains(id);
        if (!deploy && !control && !ability) return CommandResult.no("没有这个阵营行动：" + id);
        if (control) return exec(is, id, rest, armies);
        List<String> ok = new ArrayList<>(), skipped = new ArrayList<>();
        for (String f : armies) (declared(f, id) ? ok : skipped).add(f);
        if (ok.isEmpty()) return CommandResult.no(deploy ? "本阵营没有出兵方式" : "本阵营没有这个能力");
        CommandResult r = null;
        for (String f : ok) r = exec(is, id, rest, List.of(f));
        return skipped.isEmpty() || !r.ok() ? r : CommandResult.ok(r.text() + "（跳过：" + String.join("、", skipped) + "）");
    }

    private static CommandResult exec(Issuer is, String id, List<String> args, List<String> armies) {
        MinecraftServer server = is.server();
        return switch (id) {
            case "stage" -> is.player() == null ? CommandResult.no("生成要在游戏里执行（按你的打击设置）")
                    : !args.isEmpty() && args.get(0).equals("fill") ? stageFill(is, args.subList(1, args.size()), armies.get(0))
                    : staged(GenerationDraft.stage(is.player(), LeaderArmy.of(armies.get(0)), NullStrike.settings(is.player(), LeaderArmy.of(armies.get(0)))));
            // faction deploy [<编队>]：不写编队 = 全部带标签的（原行为），写了只送这些编队的待命兵
            case DEPLOY_COMMAND -> {
                String faction = armies.get(0);
                if (FactionDefs.deployFromTokenPanel(faction)) {
                    if (is.player() == null) yield CommandResult.no("隐身投送要由带信物的首领在游戏里执行");
                    if (!args.isEmpty()) yield CommandResult.no("请在出兵设置分配隐身投送的待命编队");
                    String result = StealthDeployment.start(is.player(), faction);
                    yield result.startsWith("已提交") ? CommandResult.ok(result) : CommandResult.no(result);
                }
                // 从这支军队自己的那一批门出（NullStrike.jobOf）
                LeaderArmy deployArmy = LeaderArmy.of(faction);
                StrikeJob own = NullStrike.jobOf(deployArmy);
                if (args.isEmpty()) yield sent(NullStrike.deploy(server, null, own, deployArmy));
                SquadScope scope = args.size() == 1 ? parseSquads(armies.get(0), args.get(0)) : null;
                if (scope == null) yield CommandResult.no(LeaderCommands.use("army", DEPLOY_COMMAND));
                yield sent(NullStrike.deploy(server, squadSet(armies.get(0), scope), own, deployArmy));
            }
            case "dismiss" -> {
                LeaderArmy army = LeaderArmy.of(armies.get(0));
                for (GateBatches.Batch b : GateBatches.all()) if (!b.auto() && b.job.send && b.job.army == army) b.job.hold(server);
                yield CommandResult.ok(ArmyGates.dismissAll(server, army));
            }
            case "pause" -> pause(server, args, NullStrike.sendingJobOf(LeaderArmy.of(armies.get(0))));
            case "army" -> army(is, args, armies);
            // 敌人表：一个人改的是他名下所有军队（army_model_addendum_1115 §6.3），不只是这条命令定下的那一支
            case "enemy" -> Hostility.command(is, args, is.dev() ? armies : armies(is));
            case "targets" -> activeTargets(args, armies);
            case "gate" -> gate(is, args, LeaderArmy.of(armies.get(0)));
            case "cannon" -> cannon(is, args, LeaderArmy.of(armies.get(0)));
            case "tnt" -> tnt(is, args, LeaderArmy.of(armies.get(0)));
            case "spokeNight" -> onOff(args, SpokeNight.on(), () -> SpokeNight.toggle(server), "光效");
            case "deathSound" -> onOff(args, DeathSound.on(), DeathSound::toggle, "音效");
            default -> CommandResult.no("没有这个阵营行动：" + id);
        };
    }

    private static CommandResult army(Issuer is, List<String> args, List<String> armies) {
        SettingKey k = args.size() >= 2 && args.get(0).equals("set") ? SettingKey.byCommand(args.get(1)) : null;
        if (k == SettingKey.TERRAIN && args.size() == 3) return terrain(args.get(2), armies);
        if (k == SettingKey.BLOCK && args.size() == 3) return blockPreference(args.get(2), armies);
        if (k != null && k.group == SettingKey.Group.SQUAD && args.size() == 4) return squadEditSetting(k, args.get(2), args.get(3), armies);
        if (k == SettingKey.IDLEFILL && args.size() == 3) return idlefill(args.get(2), armies);
        if (k == SettingKey.AUTOMATION && args.size() == 3) return automation(args.get(2), armies);
        if (k == SettingKey.ROLE_SKILL && args.size() == 4) return roleSkill(args.get(2), args.get(3), armies);
        if (!args.isEmpty() && args.get(0).equals("set")) return settings(is, args.subList(1, args.size()), true, LeaderArmy.of(armies.get(0)));
        return CommandResult.no(LeaderCommands.configUse("<键>", "<值>；键见 /pecho config list"));
    }

    /** 出兵的回执：deploy 成功返回 null，否则是拒绝理由 */
    private static CommandResult sent(String refusal) {
        return refusal == null ? CommandResult.ok("已开始出兵") : CommandResult.no(refusal);
    }

    /** 生成的回执：同生成面板（StrikeGenerationPage），改了且存下才算成功 */
    private static CommandResult staged(io.github.noncontextual.playerecho.deploy.GenerationCommit.Result r) {
        return r.changed() && r.saved() ? CommandResult.ok(r.text()) : CommandResult.no(r.text());
    }

    private static CommandResult pause(MinecraftServer server, List<String> args, StrikeJob own) {
        boolean paused = own != null && own.paused();
        Boolean want = args.size() == 1 ? CommandBuilders.bool(args.get(0), paused) : null;
        if (want == null) return CommandResult.no(LeaderCommands.use("army", "pause"));
        boolean on = want;
        if (own == null) return CommandResult.no("这支军队没有开着的门");
        if (on == paused) return CommandResult.ok(on ? "已经是 暂停" : "已经是 没在暂停");
        if (on) {
            if (!own.send) return CommandResult.no("现在没在出兵");
            own.hold(server);
            return CommandResult.ok("已暂停出兵");
        }
        return sent(NullStrike.deploy(server, own.squads, own));
    }

    /**
     * gate open [<批次 1–9>] [+<阵营>…]：不写批次 = 这支军队已有开着的门就「已经是 门开着」，否则开在第一个空着的批次（原行为）；
     * gate close [<批次 1–9>|all]：不写 = 这支军队最近开的那一批（原行为），all = 你开的、这支军队的全部批次。
     * 批次是开门人的（docs/design/restock_gates_auto_1115.md 二，每人至多 9 批）
     */
    private static CommandResult gate(Issuer is, List<String> args, LeaderArmy army) {
        String use = LeaderCommands.use("gate");
        if (args.isEmpty()) return CommandResult.no(use);
        UUID me = is.uuid();
        return switch (args.get(0)) {
            case "open" -> {
                List<String> rest = args.subList(1, args.size());
                int slot = 0;
                if (!rest.isEmpty() && !rest.get(0).startsWith("+")) {
                    slot = batchNo(rest.get(0));
                    if (slot < 1) yield CommandResult.no(use);
                    rest = rest.subList(1, rest.size());
                }
                if (slot == 0 && NullStrike.jobOf(army) != null && NullStrike.jobOf(army).army == army) yield CommandResult.ok("已经是 门开着");
                if (slot > 0 && GateBatches.manual(me, army, slot) != null) yield CommandResult.ok("已经是 第 " + slot + " 批开着");
                if (is.player() == null) yield CommandResult.no("开门要在游戏里执行");
                // +<阵营> = 同一批门一起出兵的别的军队（面板上身上几件信物都有地狱门时，panel_tidy_1115）：要带着它的信物、它要有地狱门
                List<LeaderArmy> also = new ArrayList<>();
                for (String t : rest) {
                    if (!t.startsWith("+")) yield CommandResult.no(use);
                    String f = t.substring(1);
                    if (!armies(is).contains(f)) yield CommandResult.no("你不是 " + f + " 的领袖");
                    if (!declared(f, "gate")) yield CommandResult.no(LeaderArmy.of(f).label() + " 没有地狱门");
                    also.add(LeaderArmy.of(f));
                }
                StrikeJob before = NullStrike.job;
                String m = NullStrike.start(is.player(), army, also, slot);
                yield NullStrike.job != null && NullStrike.job != before && NullStrike.job.army == army ? CommandResult.ok(m) : CommandResult.no(m);
            }
            case "close" -> {
                if (args.size() == 1) {
                    StrikeJob own = NullStrike.jobOf(army);
                    yield own == null || own.army != army ? CommandResult.ok("已经是 门关着") : CommandResult.ok(NullStrike.close(own));
                }
                if (args.size() != 2) yield CommandResult.no(use);
                if (args.get(1).equals("all")) {
                    int n = 0;
                    for (GateBatches.Batch b : GateBatches.manual(me)) if (b.job.army == army) { NullStrike.close(b.job); n++; }
                    yield CommandResult.ok(n == 0 ? "已经是 门关着" : "已关门 " + n + " 批");
                }
                int slot = batchNo(args.get(1));
                if (slot < 1) yield CommandResult.no(use);
                GateBatches.Batch b = GateBatches.manual(me, army, slot);
                yield b == null || b.job.army != army ? CommandResult.ok("已经是 第 " + slot + " 批关着") : CommandResult.ok(NullStrike.close(b.job));
            }
            case "net" -> {
                // gate_network_1210 §12.1 #2②：这一批门开 / 关网络功能（关 = 普通地狱门去下界，退出全服门网）
                if (args.size() != 3) yield CommandResult.no(use);
                int slot = batchNo(args.get(1));
                GateBatches.Batch b = slot < 1 ? null : GateBatches.manual(me, army, slot);
                Boolean want = b == null ? null : CommandBuilders.bool(args.get(2), b.job.network);
                if (b != null && want == null) yield CommandResult.no(use);
                if (b == null || b.job.army != army) yield CommandResult.no("第 " + args.get(1) + " 批门没开着");
                boolean on = want;
                String label = "第 " + slot + " 批门：" + (on ? "接入全服门网" : "普通地狱门");
                if (b.job.network == on) yield CommandResult.ok("已经是 " + label);
                b.job.network = on;
                yield CommandResult.ok(label);
            }
            case "dest" -> {
                // gate_network_1210 §12.1 #2①：首领个人的进门目的地，存在这支军队里
                if (args.size() < 2) yield CommandResult.no(use);
                io.github.noncontextual.playerecho.deploy.GateRoute r;
                if (args.get(1).equals("random")) {
                    if (args.size() != 2) yield CommandResult.no(use);
                    r = io.github.noncontextual.playerecho.deploy.GateRoute.RANDOM;
                } else if (args.get(1).equals("track")) {
                    // gate_network_1210 §7：track <名> attack <编队…> = 设目的地 + 给这些编队下「攻击 <名>」
                    boolean attack = args.size() == 5 && args.get(3).equals("attack");
                    if (args.size() != 3 && !attack) yield CommandResult.no(use);
                    r = io.github.noncontextual.playerecho.deploy.GateRoute.track(args.get(2));
                    if (attack) {
                        var was = army.gateDest;
                        army.gateDest = r;
                        CommandResult order = dispatch(is, new Action(army.faction, "order", List.of("attack", args.get(2)), args.get(4)));
                        if (!order.ok()) army.gateDest = was;
                        yield order.ok() ? CommandResult.ok("我的进门目的地 → " + r.label() + "；" + order.text()) : order;
                    }
                } else {
                    java.util.Set<Integer> to = new java.util.TreeSet<>();
                    for (String t : args.subList(1, args.size())) {
                        int n = batchNo(t);
                        if (n < 1) yield CommandResult.no(use);
                        to.add(n);
                    }
                    r = io.github.noncontextual.playerecho.deploy.GateRoute.group(to);
                }
                io.github.noncontextual.playerecho.deploy.GateRoute was = army.gateDest == null ? io.github.noncontextual.playerecho.deploy.GateRoute.RANDOM : army.gateDest;
                if (r.equals(was)) yield CommandResult.ok("已经是 我的进门目的地 → " + r.label());
                army.gateDest = r.kind() == io.github.noncontextual.playerecho.deploy.GateRoute.Kind.RANDOM ? null : r;
                yield CommandResult.ok("我的进门目的地 → " + r.label());
            }
            case "set" -> settings(is, args.subList(1, args.size()), false, army);
            case "centre" -> centre(is, args.subList(1, args.size()), army);
            default -> CommandResult.no(use);
        };
    }

    /** 批次号 1–9；不是返回 −1 */
    static int batchNo(String t) {
        try {
            int n = Integer.parseInt(t);
            return n >= 1 && n <= GateBatches.MANUAL ? n : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** 凋灵炮（design/wither_cannon.md §5）：开火与每名玩家的设置 */
    private static CommandResult cannon(Issuer is, List<String> args, LeaderArmy army) {
        String use = LeaderCommands.use("cannon") + "；设置用 /pecho config cannon.<pattern|count|height|diameter|tracking> …（图样 " + String.join("|", cannonIds())
                + "，弹头数 " + WitherCannonPattern.MIN_COUNT + "–" + WitherCannonPattern.MAX_COUNT + "）";
        if (args.isEmpty()) return CommandResult.no(use);
        if (is.player() == null) return CommandResult.no("凋零轨道炮要在游戏里执行（按你的设置）");
        ServerPlayer p = is.player();
        WitherCannonPattern.Settings c = NullStrike.settings(p, army).cannon;
        if (args.getFirst().equals("fire")) return args.size() == 1 ? WitherCannon.fire(p, NullStrike.settings(p, army).cannon) : CommandResult.no(use);
        if (args.getFirst().equals("stop")) {
            if (args.size() != 1) return CommandResult.no(use);
            // WCSTOP1213
            WitherCannon.Running n = WitherCannon.stop(p.getUUID());
            return n.any() ? CommandResult.ok("已停止凋零轨道炮打击（中止连发 " + n.salvos() + " 组，清除在飞弹头 " + n.skulls() + " 发）")
                    : CommandResult.ok("当前没有进行中的凋零轨道炮打击");
        }
        var before = StrikeStore.cannonJson(c);
        CommandResult r = switch (args.get(0)) {
            case "template" -> {
                if (args.size() != 2) yield CommandResult.no(LeaderCommands.use("cannon", "template"));
                var tpl = WitherCannonPattern.builtinTemplate(args.get(1));
                if (tpl == null) yield CommandResult.no("未知凋零炮模板：" + args.get(1));
                c.applyTemplate(tpl);
                yield CommandResult.ok("凋零轨道炮模板：" + tpl.name() + "（" + tpl.waves().size() + " 波）");
            }
            case "set" -> {
                if (args.size() == 3 && args.get(1).equals(SettingKey.CANNON_PATTERN.command)) {
                    WitherCannonPattern.Pattern pt = WitherCannonPattern.Pattern.byId(args.get(2));
                    if (pt == null) yield CommandResult.no(use);
                    boolean same = c.pattern == pt;
                    c.pattern = pt;
                    yield CommandResult.ok((same ? "已经是 " : "") + "凋零轨道炮图样：" + pt.label);
                }
                if (args.size() == 4 && args.get(1).equals(SettingKey.CANNON_COUNT.command)) {
                    WitherCannonPattern.Pattern pt = WitherCannonPattern.Pattern.byId(args.get(2));
                    int n;
                    try { n = Integer.parseInt(args.get(3)); } catch (NumberFormatException ex) { yield CommandResult.no(use); }
                    if (pt == null) yield CommandResult.no(use);
                    int v = Math.clamp(n, WitherCannonPattern.MIN_COUNT, WitherCannonPattern.MAX_COUNT);
                    boolean same = c.count(pt) == v;
                    c.counts.put(pt, v);
                    yield CommandResult.ok((same ? "已经是 " : "") + pt.label + "弹头数：" + v);
                }
                if (args.size() == 4 && args.get(1).equals(SettingKey.CANNON_HEIGHT.command)) {
                    WitherCannonPattern.Pattern pt = WitherCannonPattern.Pattern.byId(args.get(2));
                    int n;
                    try { n = Integer.parseInt(args.get(3)); } catch (NumberFormatException ex) { yield CommandResult.no(use); }
                    if (pt == null) yield CommandResult.no(use);
                    int v = Math.clamp(n, WitherCannonPattern.MIN_HEIGHT_OFFSET, WitherCannonPattern.MAX_HEIGHT_OFFSET);
                    c.heightOffsets.put(pt, v);
                    yield CommandResult.ok(pt.label + "高度抬升：+" + v + " 格");
                }
                if (args.size() == 4 && args.get(1).equals(SettingKey.CANNON_DIAMETER.command)) {
                    WitherCannonPattern.Pattern pt = WitherCannonPattern.Pattern.byId(args.get(2));
                    int n;
                    try { n = Integer.parseInt(args.get(3)); } catch (NumberFormatException ex) { yield CommandResult.no(use); }
                    if (pt == null || !pt.hasDiameter()) yield CommandResult.no("当前图样不支持调节圆盘直径");
                    int v = Math.clamp(n, WitherCannonPattern.MIN_DIAMETER, WitherCannonPattern.MAX_DIAMETER);
                    c.diameters.put(pt, v);
                    yield CommandResult.ok(pt.label + "圆盘直径：" + v + " 格");
                }
                if (args.size() == 3 && args.get(1).equals(SettingKey.CANNON_TRACKING.command)) {
                    c.tracking = WitherCannonPattern.Tracking.byId(args.get(2));
                    yield CommandResult.ok("凋零轨道炮追踪模式：" + c.tracking.label);
                }
                if (args.size() == 3 && args.get(1).equals("blocks")) yield CommandResult.no("凋零轨道炮破坏地形由开发者面板统一控制");
                yield CommandResult.no(use);
            }
            case "centre" -> cannonCentre(is, c, args.subList(1, args.size()));
            default -> CommandResult.no(use);
        };
        if (r.ok() && !NullStrike.saveArmySettings(p, army)) {
            StrikeStore.readCannon(before, c);
            return CommandResult.no("凋零轨道炮设置保存失败，已恢复原设置");
        }
        return r;
    }

    public static final List<String> TNT_KEYS = SettingKey.commands(SettingKey.Group.TNT);

    /** TNT 矿车轰炸（design/tnt_minecart.md §2）：开始 / 停止与每名玩家的设置；超范围按上下限收紧，回执写收紧后的值 */
    private static CommandResult tnt(Issuer is, List<String> args, LeaderArmy army) {
        String eraNo = FactionDefs.Feature.TNT_MINECART.refusal(army.era());
        if (eraNo != null && !args.equals(List.of("stop"))) return CommandResult.no(eraNo);
        String use = LeaderCommands.use("tnt") + "；设置用 /pecho config tnt.<键> <值>（" + String.join("、", SettingKey.of(SettingKey.Group.TNT).stream().map(k -> k.config() + " " + k.value).toList()) + "）";
        if (args.isEmpty()) return CommandResult.no(use);
        if (args.size() == 1 && args.get(0).equals("stop")) return TntBombard.stop(is.server(), is.player() == null ? null : is.player().getUUID());
        if (is.player() == null) return CommandResult.no("TNT 矿车轰炸要在游戏里执行（按你的设置）");
        ServerPlayer p = is.player();
        if (args.size() == 1 && args.get(0).equals("fire")) return TntDeployment.fire(p, army);
        if (args.size() == 3 && args.get(0).equals("set") && args.get(1).equals("blocks"))
            return CommandResult.no("TNT 矿车破坏地形由开发者面板统一控制，不再提供局部设置");
        SettingKey key = args.size() == 3 && args.get(0).equals("set") ? SettingKey.in(SettingKey.Group.TNT, args.get(1)) : null;
        if (key == null) return CommandResult.no(use);
        TntPlan.Settings t = NullStrike.settings(p, army).tnt;
        String v = args.get(2);
        var before = StrikeStore.tntJson(t);
        try {
            switch (key) {
                case TNT_WAVES -> t.waves = Integer.parseInt(v);
                case TNT_GAP -> t.gap = Integer.parseInt(v);
                case TNT_GATES -> t.gates = v.equals("half") ? TntPlan.GATES_HALF : Math.max(1, Integer.parseInt(v));
                case TNT_CARTS -> t.carts = Integer.parseInt(v);
                case TNT_SPEED -> t.speed = v.equals("auto") ? TntPlan.SPEED_AUTO : (int) Math.round(Math.clamp(Double.parseDouble(v), 0, 1) * 100);
                case TNT_BATCH -> t.batch = v.equals("auto") ? TntPlan.BATCH_AUTO : Integer.parseInt(v);
                default -> t.spread = Integer.parseInt(v);
            }
        } catch (NumberFormatException ex) {
            return CommandResult.no(use);
        }
        t.clamp();
        boolean same = before.equals(StrikeStore.tntJson(t));
        if (!NullStrike.saveArmySettings(p, army)) {
            StrikeStore.readTnt(before, t);
            return CommandResult.no("TNT 矿车设置保存失败，已恢复原设置");
        }
        String value = switch (key) {
            case TNT_WAVES -> t.waves + " 波";
            case TNT_GAP -> t.gap + " tick";
            case TNT_GATES -> TntPlan.gatesLabel(t.gates);
            case TNT_CARTS -> t.carts + " 辆";
            case TNT_SPEED -> TntPlan.speedLabel(t.speed);
            case TNT_BATCH -> TntPlan.batchLabel(t.batch);
            default -> t.spread + "°";
        };
        return CommandResult.ok((same ? "已经是 " : "") + "TNT 矿车轰炸 " + tntLabel(key) + "：" + value);
    }

    static String tntLabel(SettingKey key) {
        return switch (key) {
            case TNT_WAVES -> "波数";
            case TNT_GAP -> "波间隔";
            case TNT_GATES -> "每波门数";
            case TNT_CARTS -> "每门辆数";
            case TNT_SPEED -> "水平初速度";
            case TNT_BATCH -> "使用门批次";
            default -> "散布";
        };
    }

    private static List<String> cannonIds() {
        List<String> l = new ArrayList<>();
        for (WitherCannonPattern.Pattern pt : WitherCannonPattern.Pattern.values()) l.add(pt.id);
        return l;
    }

    private static CommandResult cannonCentre(Issuer is, WitherCannonPattern.Settings c, List<String> args) {
        MinecraftServer server = is.server();
        TargetKind kind;
        UUID player = null, entity = null;
        String label;
        if (args.size() == 1 && args.get(0).equals("self")) { kind = TargetKind.SELF; label = "我的位置"; }
        else if (args.size() == 1 && args.get(0).equals("crosshair")) { kind = TargetKind.CROSSHAIR; label = "准星方块"; }
        else if (args.size() == 2 && (args.get(0).equals("player") || args.get(0).equals("entity"))) {
            UUID id;
            try { id = UUID.fromString(args.get(1)); } catch (IllegalArgumentException ex) { return CommandResult.no("标识无效"); }
            if (args.get(0).equals("player")) {
                ServerPlayer t = server.getPlayerList().getPlayer(id);
                if (t == null || NullArmy.unitOf(t) != null || t.getTags().contains(NullArmy.FIGHTER_TAG)) return CommandResult.no("选择在线真实玩家");
                kind = TargetKind.PLAYER; player = id; label = t.getName().getString();
            } else {
                Entity t = EntityLookup.find(server, id);
                if (!(t instanceof LivingEntity le) || !le.isAlive()) return CommandResult.no("选择活着的实体");
                kind = TargetKind.ENTITY; entity = id; label = t.getName().getString();
            }
        } else return CommandResult.no("选择我的位置、准星方块、准星实体或指定玩家");
        boolean same = c.kind == kind && java.util.Objects.equals(c.targetPlayer, player) && java.util.Objects.equals(c.targetEntity, entity);
        c.kind = kind;
        c.targetPlayer = player;
        c.targetEntity = entity;
        c.targetName = kind == TargetKind.PLAYER || kind == TargetKind.ENTITY ? label : null;
        return CommandResult.ok((same ? "已经是 " : "") + "凋零轨道炮中心：" + label);
    }

    /**
     * 开门中心设置（§6、C10）：我的位置 / 准星，每名玩家一份；记下设置的时刻，开门时与这支军队最近一次下达的攻击比先后。不结束任何攻击（§11 ⑯）
     */
    private static CommandResult centre(Issuer is, List<String> args, LeaderArmy army) {
        boolean playerTarget = args.size() == 2 && args.get(0).equals("player");
        if (!playerTarget && (args.size() != 1 || !(args.get(0).equals("self") || args.get(0).equals("crosshair")))) return CommandResult.no("选择我的位置、准星方块或指定玩家");
        if (is.player() == null) return CommandResult.no("开门中心要在游戏里设置");
        StrikeSettings s = NullStrike.settings(is.player(), army);
        UUID target = null;
        if (playerTarget) {
            try { target = UUID.fromString(args.get(1)); } catch (IllegalArgumentException ex) { return CommandResult.no("玩家标识无效"); }
            ServerPlayer p = is.server().getPlayerList().getPlayer(target);
            if (p == null || NullArmy.unitOf(p) != null || p.getTags().contains(NullArmy.FIGHTER_TAG)) return CommandResult.no("选择在线真实玩家");
        }
        TargetKind kind = playerTarget ? TargetKind.PLAYER : args.get(0).equals("self") ? TargetKind.SELF : TargetKind.CROSSHAIR;
        String label = kind == TargetKind.PLAYER ? is.server().getPlayerList().getPlayer(target).getName().getString() : kind == TargetKind.SELF ? "我的位置" : "准星方块";
        if (s.kind == kind && java.util.Objects.equals(s.targetPlayer, target)) return CommandResult.ok("已经是 开门中心：" + label);
        s.kind = kind;
        s.targetEntity = null;
        s.targetPlayer = target;
        s.targetName = playerTarget ? label : null;
        army.centreTick = is.server().getTickCount();
        NullStrike.saveSettings(is.player());
        return CommandResult.ok("开门中心：" + label);
    }

    public static final List<String> GATE_KEYS = SettingKey.commands(SettingKey.Group.GATE);
    public static final List<String> ARMY_KEYS = SettingKey.commands(SettingKey.Group.ARMY, SettingKey.Group.SQUAD);

    private static CommandResult settings(Issuer is, List<String> args, boolean army, LeaderArmy of) {
        // 生成数量按兵种键、人物按 id 也收（别的阵营的兵种和人物没有 NULL 那几个专用的键；design/army_model.md §4.5）
        boolean unit = army && args.size() == 2 && (NullArmy.Rank.byKey(of.faction, args.get(0)) != null || SquadPersons.byId(args.get(0)) != null);
        if (args.size() != 2 || !unit && !(army ? ARMY_KEYS : GATE_KEYS).contains(args.get(0)))
            return CommandResult.no(LeaderCommands.configUse("<" + String.join("|", (army ? SettingKey.of(SettingKey.Group.ARMY, SettingKey.Group.SQUAD) : SettingKey.of(SettingKey.Group.GATE)).stream().map(SettingKey::config).toList()) + ">", "<值>"));
        if (is.player() == null && !args.get(0).equals("formation")) return CommandResult.no("打击设置是每名玩家的设置，要在游戏里执行");
        String before = (is.player() == null ? "" : StrikeStore.toJson(NullStrike.settings(is.player(), of)).toString()) + NullArmy.formation;
        String m = ArmyGates.set(is.player(), of, args.get(0), args.get(1));
        if (!m.startsWith(args.get(0) + " = ")) return CommandResult.no(m);
        String after = (is.player() == null ? "" : StrikeStore.toJson(NullStrike.settings(is.player(), of)).toString()) + NullArmy.formation;
        return CommandResult.ok(before.equals(after) ? "已经是 " + m : m);
    }

    /** 自动化模式开关（panel_tidy_1115，作者 11-15「信息按钮……自动化模式」）：每支军队一个，存在这支军队里 */
    private static CommandResult automation(String v, List<String> armies) {
        Boolean on = CommandBuilders.bool(v, !armies.isEmpty() && LeaderArmy.of(armies.getFirst()).automation);
        if (on == null) return CommandResult.no(LeaderCommands.configUse(SettingKey.AUTOMATION));
        boolean want = on, changed = false;
        for (String f : armies) {
            LeaderArmy army = LeaderArmy.of(f);
            changed |= army.automation != want;
            army.automation = want;
        }
        return CommandResult.ok((changed ? "" : "已经是 ") + "自动化：" + (want ? "开" : "关"));
    }

    /** 特殊角色自动技能开关（special_role_autoskills_1210）：每支军队每项一个，缺省关，存在这支军队里 */
    static CommandResult roleSkill(String key, String v, List<String> armies) {
        RoleSkills.Skill skill = RoleSkills.byKey(key);
        Boolean on = skill == null ? null : CommandBuilders.bool(v, armies.stream().anyMatch(f -> LeaderArmy.of(f).roleSkills.contains(key)));
        if (on == null) return CommandResult.no(LeaderCommands.configUse(SettingKey.ROLE_SKILL.config(), "<" + String.join("|", RoleSkills.ALL.stream().map(RoleSkills.Skill::key).toList()) + "> " + CommandBuilders.BOOL_USE));
        boolean want = on, changed = false, offered = false;
        for (String f : armies) {
            LeaderArmy army = LeaderArmy.of(f);
            if (!RoleSkills.of(army).contains(skill)) continue;
            offered = true;
            changed |= want ? army.roleSkills.add(key) : army.roleSkills.remove(key);
        }
        if (!offered) return CommandResult.no("当前阵营暂无可配置的特殊角色自动技能");
        return CommandResult.ok((changed ? "" : "已经是 ") + skill.role() + " · " + skill.label() + "：" + (want ? "开" : "关"));
    }

    /** 闲散兵补缺开关（squad_templates §5.6）：每支军队一个，存在这支军队的 leaderOrders 里 */
    private static CommandResult idlefill(String v, List<String> armies) {
        Boolean on = CommandBuilders.bool(v, !armies.isEmpty() && LeaderArmy.of(armies.getFirst()).idlefill);
        if (on == null) return CommandResult.no(LeaderCommands.configUse(SettingKey.IDLEFILL));
        boolean want = on, changed = false;
        for (String f : armies) {
            LeaderArmy army = LeaderArmy.of(f);
            changed |= army.idlefill != want;
            army.idlefill = want;
        }
        return CommandResult.ok((changed ? "" : "已经是 ") + "闲散 Bot 补缺：" + (want ? "开" : "关"));
    }

    private static CommandResult activeTargets(List<String> args, List<String> armies) {
        if (args.size() != 2) return CommandResult.no("选择一种被动或中立生物（或 all）及 on/off");
        String kind = args.get(0);
        List<String> ids = Hostility.listedIds();
        Boolean on = CommandBuilders.bool(args.get(1), armies.stream().allMatch(f -> kind.equals("all")
                ? LeaderArmy.of(f).activeTargets.containsAll(ids) : LeaderArmy.of(f).activeTargets.contains(kind)));
        if (on != null && kind.equals("all")) {
            // 全选 / 全不选（active_targets.md 全选节）：只动交战设置列出的种类，列表外保留的旧 ID 不动
            boolean want = on;
            for (String faction : armies) {
                var selected = LeaderArmy.of(faction).activeTargets;
                // 全不选 = 列出的种类全部回到中立，「优先」一起清（优先 ⊂ 敌对，补稿 1115 §8.5）
                if (want) selected.addAll(ids); else ids.forEach(selected::remove);
            }
            return CommandResult.ok(want ? "主动目标：全选（" + ids.size() + " 种）" : "主动目标：全不选");
        }
        if (on == null || !Hostility.validType(kind))
            return CommandResult.no("选择一种被动或中立生物（或 all）及 on/off");
        boolean want = on;
        for (String faction : armies) {
            var selected = LeaderArmy.of(faction).activeTargets;
            if (want) selected.add(args.get(0)); else selected.remove(args.get(0));
        }
        return CommandResult.ok("主动目标已更新");
    }

    /** 没单独设的编队的地形破坏（11-08 起；原来的全军开关），单独设过的编队不变 */
    private static CommandResult terrain(String value, List<String> armies) {
        Boolean on = CommandBuilders.bool(value, !armies.isEmpty() && LeaderArmy.of(armies.getFirst()).terrain);
        if (on == null) return CommandResult.no("选择 on 或 off");
        boolean want = on;
        var before = new java.util.HashMap<LeaderArmy, Boolean>();
        for (String faction : armies) {
            var army = LeaderArmy.of(faction);
            before.put(army, army.terrain);
            army.terrain = want;
        }
        if (!WorldState.save()) {
            before.forEach((a, previous) -> a.terrain = previous);
            LeaderArmy.resync();
            return CommandResult.no("地形权限保存失败，已恢复原设置");
        }
        return CommandResult.ok("没单独设的编队 地形破坏：" + terrainLabel(want));
    }

    public static String terrainLabel(boolean on) {
        return on ? "允许" : "不允许";
    }

    private static CommandResult blockPreference(String value, List<String> armies) {
        BlockPreference preference = BlockPreference.byId(value);
        if (preference == null) return CommandResult.no("选择 end_stone、netherrack、cobblestone 或 obsidian");
        if (armies.size() != 1) return CommandResult.no("请指定一支军队的方块偏好");
        LeaderArmy army = LeaderArmy.of(armies.getFirst());
        BlockPreference before = army.blockPreference;
        army.blockPreference = preference;
        if (!WorldState.save()) {
            army.blockPreference = before;
            LeaderArmy.resync();
            return CommandResult.no("方块偏好保存失败，已恢复原设置");
        }
        return CommandResult.ok("没单独设的编队 方块偏好：" + preference.label);
    }

    private static CommandResult squadEditSetting(SettingKey key, String selector, String value, List<String> armies) {
        if (armies.size() != 1) return CommandResult.no("请指定一支军队");
        String faction = armies.getFirst();
        int[] targets = (specialGroup(selector) || auxiliaryGroup(selector)) ? parseSquad(faction, selector) : new int[]{squadNo(faction, selector)};
        if (targets.length == 0 || targets[0] < 0) return CommandResult.no("请选择编队或人物");
        boolean clear = value.equals("clear"), block = key == SettingKey.SQUAD_BLOCK;
        BlockPreference pref = block && !clear ? BlockPreference.byId(value) : null;
        Boolean on = block || clear || targets.length == 0 || targets[0] < 0 ? null : CommandBuilders.bool(value, switch (key) {
            case SQUAD_DIG -> LeaderArmy.of(faction).digAllowed(targets[0]);
            case SQUAD_PLACE -> LeaderArmy.of(faction).placeAllowed(targets[0]);
            default -> LeaderArmy.of(faction).squadTerrain.getOrDefault(targets[0], LeaderArmy.of(faction).terrain);
        });
        if (!clear && (block ? pref == null : on == null))
            return CommandResult.no(block ? "选择 end_stone、netherrack、cobblestone 或 obsidian 或 clear" : "选择 on、off 或 clear");
        LeaderArmy army = LeaderArmy.of(faction);
        var terrain = new java.util.TreeMap<>(army.squadTerrain);
        var dig = new java.util.TreeMap<>(army.squadDig);
        var place = new java.util.TreeMap<>(army.squadPlace);
        var blocks = new java.util.TreeMap<>(army.squadBlocks);
        List<String> lines = new ArrayList<>();
        for (int n : targets) {
            String label = army.squads[n].displayName() + " ";
            if (block) {
                if (clear) army.squadBlocks.remove(n); else army.squadBlocks.put(n, pref);
                lines.add(label + "方块偏好：" + (clear ? "默认（" + army.blockPreference.label + "）" : pref.label));
                continue;
            }
            var table = switch (key) {
                case SQUAD_DIG -> army.squadDig;
                case SQUAD_PLACE -> army.squadPlace;
                default -> army.squadTerrain;
            };
            if (clear) table.remove(n); else table.put(n, on);
            if (table == army.squadTerrain) {
                army.squadDig.remove(n);
                army.squadPlace.remove(n);
                lines.add(label + "地形破坏：" + (clear ? "跟随全军（" + terrainLabel(army.terrain) + "）" : terrainLabel(on)));
            } else {
                boolean digging = table == army.squadDig;
                lines.add(label + (digging ? "挖掘：" : "放置：") + terrainLabel(digging ? army.digAllowed(n) : army.placeAllowed(n)));
            }
        }
        if (WorldState.save()) return CommandResult.ok(String.join("、", lines));
        army.squadTerrain.clear(); army.squadTerrain.putAll(terrain);
        army.squadDig.clear(); army.squadDig.putAll(dig);
        army.squadPlace.clear(); army.squadPlace.putAll(place);
        army.squadBlocks.clear(); army.squadBlocks.putAll(blocks);
        LeaderArmy.resync();
        return CommandResult.no("编队设置保存失败，已恢复原设置");
    }

    static int squadNo(String faction, String token) {
        try {
            int n = Integer.parseInt(token);
            return n >= 1 && n <= Squad.NUMBERED ? n : Squad.poolOf(faction, token);
        } catch (NumberFormatException ex) {
            return Squad.poolOf(faction, token);
        }
    }

    // ---------------- 仪态 / 即时指令（stance_v3 §4–§6：每个编队一份，命令名沿用 ceremony） ----------------

    static final String CEREMONY_USE = LeaderCommands.head("squad", "ceremony") + " [show] | posture <编队> [<项> <值>]…（仪态：只改写了的项，设了一直生效，直到再改）"
            + " | equip <编队> …（只收装备 / 动作的项）| look <编队> …（只收朝向的项）| cancel [<编队>]（按键与朝向清回默认）"
            + " | action <splash|stealth> <编队>（即时指令：做一次就完）"
            + "；项：装备 armor on|off、main <物品>、off <物品>、left|right none|hold|tap；朝向 facing default|plus_x|plus_z|minus_x|minus_z|leader|away|same|block|player、"
            + "faceBlock x,y,z、facePlayer <uuid> facePlayerName <名字>、pitch default|-90…90；动作 jump default|hold|off、crouch default|tap|hold|off"
            + "；物品 = default（照常）|empty（空手）|sword|axe|mace|spear|bow|crossbow|shield|totem|potion|invisibility|food|apple|banner|blocks|horn|pearl|wind|firework|tool";
    public static final SquadScope ALL_SQUADS = SquadScope.ALL;

    public static java.util.Set<Integer> squadSet(String faction, SquadScope scope) {
        var out = new java.util.LinkedHashSet<Integer>();
        for (int n = 1; n <= Squad.NUMBERED; n++) if (scope.contains(n)) out.add(n);
        for (int n : Squad.poolNos(faction)) if (scope.contains(n)) out.add(n);
        return out;
    }

    public static SquadScope parseSquads(String faction, String t) {
        if (t.equals("all")) return ALL_SQUADS;
        if (t.equals("none")) return SquadScope.NONE;
        var out = new java.util.LinkedHashSet<Integer>();
        for (String part : t.split(",", -1)) {
            int[] nos = parseSquad(faction, part.trim());
            if (nos.length == 0 || nos[0] < 0) return null;
            for (int n : nos) out.add(n);
        }
        return SquadScope.of(out);
    }

    public static String squadsLabel(String faction, SquadScope scope) {
        if (allSquadsSelected(faction, scope)) return "全部编队";
        List<String> out = new ArrayList<>();
        int[] pools = Squad.poolNos(faction);
        if (java.util.Arrays.stream(pools).allMatch(scope::contains)) out.add("未编队");
        else for (int n : pools) if (scope.contains(n)) out.add(Squad.poolName(faction, n));
        for (int n = 1; n <= Squad.NUMBERED; n++) if (scope.contains(n)) out.add("第" + n + "队");
        return out.isEmpty() ? "未选编队" : String.join("、", out);
    }

    /** 池的写法按这个阵营的池表；它没有的池号不写 */
    public static String selector(String faction, SquadScope scope) {
        if (allSquadsSelected(faction, scope)) return "all";
        return String.join(",", Squad.ordered(scope.squads()).stream()
                .filter(n -> Squad.exists(faction, n)).map(n -> Squad.token(faction, n)).toList());
    }

    public static boolean allSquadsSelected(SquadScope scope) {
        return allSquadsSelected(LeaderArmy.ROOT_KEYED, scope);
    }

    public static boolean allSquadsSelected(String faction, SquadScope scope) {
        return scope.all() || squadSet(faction, scope).size() == Squad.NUMBERED + Squad.poolNos(faction).length;
    }

    public static String squadsToken(SquadScope scope) {
        return squadsToken(LeaderArmy.ROOT_KEYED, scope, true);
    }

    public static String squadsToken(String faction, SquadScope scope) {
        return squadsToken(faction, scope, false);
    }

    private static String squadsToken(String faction, SquadScope scope, boolean foreign) {
        if (scope.all()) return "all";
        List<String> tokens = new ArrayList<>();
        for (Squad.Pool pool : Squad.pools(faction)) if (scope.contains(pool.no())) tokens.add(pool.aliases().getFirst());
        // An entry point without an army can still format an army-specific pool by stable ID.
        if (foreign) for (int n = Squad.POOL_BASE; n < Squad.COUNT; n++)
            if (n != Squad.AUXILIARIES && scope.contains(n) && Squad.poolInfo(faction, n) == null) tokens.add(String.valueOf(n));
        for (int n = 1; n <= Squad.NUMBERED; n++) if (scope.contains(n)) tokens.add(String.valueOf(n));
        return tokens.isEmpty() ? "none" : String.join(",", tokens);
    }

    /**
     * leader ceremony …（stance_v3 §6）：equip / look 只改所选编队里写了的项（没写的项各编队保持原样）；cancel = 按键与朝向清回默认（交战姿态不动）；
     * action = 即时指令，给所选编队此刻在场的兵各派一单（喷隐身按位置分团合用一瓶），做完照常。
     */
    private static CommandResult ceremony(Issuer is, List<String> args, List<String> armies) {
        if (armies.size() != 1) return CommandResult.no("请指定一支军队的仪态");
        LeaderArmy army = LeaderArmy.of(armies.getFirst());
        if (args.isEmpty() || args.get(0).equals("show")) return CommandResult.ok("仪态：" + ceremonyShow(army));
        String op = args.get(0);
        if (op.equals("action") && args.size() == 3) {
            Ceremony.Forced kind = Ceremony.parse(Ceremony.Forced.class, args.get(1));
            SquadScope m = parseSquads(army.faction, args.get(2));
            if (kind == null || m == null) return CommandResult.no(CEREMONY_USE);
            Ceremony.Equip[] equipBefore = army.equips.clone();
            // 一键预设 = 喷隐身 + 所选编队的仪态设成 盔甲脱 + 主手空手 + 副手空手
            if (kind == Ceremony.Forced.STEALTH) {
                for (int n : squadSet(army.faction, m)) army.equips[n] = Ceremony.Equip.STRIPPED;
                var revealed = StealthDeployment.revealForPosture(name -> {
                    Integer squad = army.members.get(name);
                    return squad != null && m.contains(squad);
                });
                if (!WorldState.save()) {
                    System.arraycopy(equipBefore, 0, army.equips, 0, army.equips.length);
                    revealed.forEach(r -> r.remove(StealthDeployment.REVEAL_NOW));
                    LeaderArmy.resync();
                    return CommandResult.no("仪态保存失败，已恢复原设置");
                }
                army.postureApplied(m);
            }
            int n = army.force(kind, m, splashMembers(is));
            return CommandResult.ok("即时指令 " + kind.label() + "：" + n + " 名（" + squadsLabel(army.faction, m) + "）" + (kind == Ceremony.Forced.STEALTH ? "，仪态 盔甲脱 + 主副手空手" : ""));
        }
        Ceremony[] before = army.ceremoniesCopy();
        Ceremony.Equip[] equipBefore = army.equips.clone();
        SquadScope mask;
        String done;
        if ((op.equals("posture") || op.equals("equip") || op.equals("look")) && args.size() >= 2 && args.size() % 2 == 0) {
            SquadScope m = parseSquads(army.faction, args.get(1));
            List<String> pairs = args.subList(2, args.size());
            if (m == null || !postureValid(op, pairs)) return CommandResult.no(CEREMONY_USE);
            mask = m;
            for (int n : squadSet(army.faction, mask)) {
                army.ceremonies[n] = postureKeys(army.ceremonies[n], pairs);
                army.equips[n] = postureEquip(army.equips[n], pairs);
            }
            int first = squadSet(army.faction, mask).stream().findFirst().orElse(Squad.SPECIAL);
            done = "仪态：" + postureLabel(army.equip(first), army.ceremony(first)) + "（" + squadsLabel(army.faction, mask) + "）";
        } else if (op.equals("cancel") && args.size() <= 2) {
            SquadScope m = args.size() == 2 ? parseSquads(army.faction, args.get(1)) : ALL_SQUADS;
            if (m == null) return CommandResult.no(CEREMONY_USE);
            mask = m;
            for (int n : squadSet(army.faction, mask)) army.ceremonies[n] = army.ceremonies[n].cleared();
            done = "按键与朝向清回默认（" + squadsLabel(army.faction, mask) + "），交战姿态不动";
        } else return CommandResult.no(CEREMONY_USE);
        // 隐身投送那一层（出发时的 脱甲 + 空手）让位给新下的仪态：还托管着的兵当场显装（同号角左键，不等随机错峰），BotUnit 按 postureApplied 去掉那一层
        var revealed = StealthDeployment.revealForPosture(name -> {
            Integer squad = army.members.get(name);
            return squad != null && mask.contains(squad);
        });
        if (!WorldState.save()) {
            army.ceremonies(before);
            System.arraycopy(equipBefore, 0, army.equips, 0, army.equips.length);
            revealed.forEach(r -> r.remove(StealthDeployment.REVEAL_NOW));
            LeaderArmy.resync();
            return CommandResult.no("仪态保存失败，已恢复原设置");
        }
        army.postureApplied(mask);
        return CommandResult.ok(done);
    }

    /** 喷隐身分团用的事实：此刻在场的每名兵（小写名）→ 维度、位置、背包里有没有隐身喷溅药 */
    private static java.util.Map<String, io.github.noncontextual.playerecho.brain.core.SplashClusters.Member> splashMembers(Issuer is) {
        java.util.Map<String, io.github.noncontextual.playerecho.brain.core.SplashClusters.Member> here = new java.util.TreeMap<>();
        for (var e : NullArmy.units().entrySet()) {
            ServerPlayer p = is.server().getPlayerList().getPlayer(e.getValue().id);
            if (p == null || !p.isAlive()) continue;
            here.put(e.getKey().toLowerCase(java.util.Locale.ROOT), new io.github.noncontextual.playerecho.brain.core.SplashClusters.Member(e.getKey(), WorldScope.id(p),
                    p.getX(), p.getY(), p.getZ(), CeremonyItems.hasInvisibilitySplash(p)));
        }
        return here;
    }

    /** equip / look 的 &lt;项&gt; &lt;值&gt; 都认得、同一条里左右键不同时按（左右键互斥） */
    public static boolean postureValid(String op, List<String> pairs) {
        Ceremony k = Ceremony.DEFAULT;
        Ceremony.Equip e = Ceremony.Equip.DEFAULT;
        boolean left = false, right = false;
        for (int i = 0; i + 1 < pairs.size(); i += 2) {
            String key = pairs.get(i), value = pairs.get(i + 1);
            boolean keyRow = Ceremony.KEY_KEYS.contains(key), itemRow = LeaderArmy.EQUIP_ITEM_KEYS.contains(key), lookRow = Ceremony.LOOK_KEYS.contains(key);
            boolean formationRow = key.equals("formation") || key.equals("spacing");
            if (op.equals("equip") ? !keyRow && !itemRow : op.equals("look") ? !lookRow : !keyRow && !itemRow && !lookRow && !formationRow) return false;
            if (itemRow) {
                e = e.set(key, value);
                if (e == null) return false;
                continue;
            }
            k = k.set(key, value);
            if (k == null) return false;
            if (key.equals("left") && !value.equals("none")) left = true;
            if (key.equals("right") && !value.equals("none")) right = true;
        }
        return !(left && right);
    }

    /** 按 pairs 里写了的按键 / 朝向项改一份（没写的不动；pairs 已经 postureValid） */
    public static Ceremony postureKeys(Ceremony k, List<String> pairs) {
        for (int i = 0; i + 1 < pairs.size(); i += 2) {
            if (LeaderArmy.EQUIP_ITEM_KEYS.contains(pairs.get(i))) continue;
            Ceremony next = k.set(pairs.get(i), pairs.get(i + 1));
            if (next != null) k = next;
        }
        return k;
    }

    /** 按 pairs 里写了的装备项改一份（没写的不动） */
    public static Ceremony.Equip postureEquip(Ceremony.Equip e, List<String> pairs) {
        for (int i = 0; i + 1 < pairs.size(); i += 2) {
            if (!LeaderArmy.EQUIP_ITEM_KEYS.contains(pairs.get(i))) continue;
            Ceremony.Equip next = e.set(pairs.get(i), pairs.get(i + 1));
            if (next != null) e = next;
        }
        return e;
    }

    /** 面板确认：op = posture（或 equip / look），pairs = 改过的 &lt;项&gt; &lt;值&gt; 对 */
    public static List<String> postureArgs(String op, SquadScope mask, List<String> pairs) {
        List<String> a = new ArrayList<>(List.of(op, squadsToken(mask)));
        a.addAll(pairs);
        return a;
    }

    /** 仪态的装备一组：盔甲、主 / 副手、左 / 右键 */
    static String equipLabel(Ceremony.Equip e, Ceremony k) {
        return e.summary() + "、左键 " + k.left().label() + "、右键 " + k.right().label();
    }

    /** 仪态的朝向一组：水平 / 俯仰 */
    static String lookLabel(Ceremony k) {
        return "水平 " + k.facingLabel() + "、俯仰 " + Ceremony.pitchLabel(k.pitch());
    }

    /** 仪态的动作一组：跳 / 蹲 */
    static String moveLabel(Ceremony k) {
        return "跳 " + k.jump().label() + "、蹲 " + k.crouch().label();
    }

    /** 回执：整份仪态（装备；朝向；动作） */
    static String postureLabel(Ceremony.Equip e, Ceremony k) {
        return "装备 " + equipLabel(e, k) + "；朝向 " + lookLabel(k) + "；动作 " + moveLabel(k);
    }

    /** 各编队的仪态（只列不是默认的） */
    public static String ceremonyShow(LeaderArmy army) {
        List<String> out = new ArrayList<>();
        for (int n = 0; n < Squad.COUNT; n++) {
            Ceremony k = army.ceremony(n);
            Ceremony.Equip e = army.equip(n);
            if (k.isDefault() && e.equals(Ceremony.Equip.DEFAULT)) continue;
            out.add((Squad.isPool(n) ? Squad.poolName(n) : "第" + n + "队") + "：" + postureLabel(e, k));
        }
        return out.isEmpty() ? "各编队都是默认" : String.join("｜", out);
    }
    // ---------------- 编队模板（squad_templates §8） ----------------

    /** 模板与补兵命令作用的那一支军队：写了阵营或名下只有一支；几支时要写阵营 */
    private static String oneArmy(List<String> armies) {
        return armies.size() == 1 ? armies.get(0) : null;
    }

    /** leader template list | set | rename | delete */
    private static CommandResult template(Issuer is, List<String> args, List<String> armies) {
        String use = LeaderCommands.use("squad", "template");
        if (args.isEmpty()) return CommandResult.no(use);
        UUID owner = is.uuid();
        if (owner == null) return CommandResult.no("模板是每名玩家的，要在游戏里执行");
        String f = oneArmy(armies);
        if (f == null) return CommandResult.no("名下有几支军队，模板命令要写阵营");
        LeaderArmy army = LeaderArmy.of(f);
        switch (args.get(0)) {
            case "list" -> {
                List<SquadTemplates.Template> l = SquadTemplates.of(owner, f);
                StringBuilder b = new StringBuilder("模板（" + f + "，" + l.size() + "/" + SquadTemplates.MAX_PER + "）");
                for (SquadTemplates.Template t : l) {
                    List<Integer> bound = bound(army, owner, t.name());
                    b.append("\n").append(t.name()).append("：").append(t.summary(f));
                    if (!bound.isEmpty()) b.append("（绑定 ").append(String.join("、", bound.stream().map(SquadOps::label).toList())).append("）");
                }
                if (l.isEmpty()) b.append("\n无（/pecho squad template set <名> <positions JSON>）");
                return new CommandResult(true, b.toString(), true);
            }
            case "set" -> {
                SquadTemplates.Template t;
                if (args.size() < 3) return CommandResult.no(use);
                try {
                    var rows = com.google.gson.JsonParser.parseString(String.join(" ", args.subList(2, args.size()))).getAsJsonArray();
                    t = new SquadTemplates.Template(args.get(1), io.github.noncontextual.playerecho.unit.Position.read(rows, true));
                } catch (RuntimeException invalid) {
                    return CommandResult.no("位置无效：" + invalid.getMessage());
                }
                SquadTemplates.Template old = SquadTemplates.find(owner, f, t.name());
                if (t.equals(old)) return CommandResult.ok("已经是 模板 " + t.name() + "：" + t.summary(f));
                String err = SquadTemplates.put(owner, f, t);
                if (err != null) return CommandResult.no(err);
                List<Integer> bound = bound(army, owner, t.name());
                for (int b : bound) army.squads[b].template = new Squad.Binding(owner, t);
                return CommandResult.ok("模板 " + t.name() + "：" + t.summary(f) + (bound.isEmpty() ? "" : "（已同步 " + String.join("、", bound.stream().map(SquadOps::label).toList()) + "）"));
            }
            case "rename" -> {
                if (args.size() != 3) return CommandResult.no(use);
                if (args.get(1).equals(args.get(2))) return CommandResult.ok("已经是 " + args.get(2));
                String err = SquadTemplates.rename(owner, f, args.get(1), args.get(2));
                if (err != null) return CommandResult.no(err);
                for (int b : bound(army, owner, args.get(1)))
                    army.squads[b].template = new Squad.Binding(owner, army.squads[b].template.tpl().named(args.get(2)));
                return CommandResult.ok("模板 " + args.get(1) + " 改名为 " + args.get(2));
            }
            case "delete" -> {
                if (args.size() != 2) return CommandResult.no(use);
                if (SquadTemplates.find(owner, f, args.get(1)) == null) return CommandResult.no("没有模板 " + args.get(1));
                List<Integer> bound = bound(army, owner, args.get(1));
                if (!bound.isEmpty()) return CommandResult.no(args.get(1) + " 仍绑定 " + SquadOps.label(bound.get(0)) + "，先解散那一队");
                SquadTemplates.remove(owner, f, args.get(1));
                return CommandResult.ok("已删除模板 " + args.get(1));
            }
            default -> {
                return CommandResult.no(use);
            }
        }
    }

    /** 绑定 owner 名下模板 name 的编队号 */
    public static List<Integer> bound(LeaderArmy army, UUID owner, String name) {
        List<Integer> out = new ArrayList<>();
        for (Squad sq : army.squads)
            if (sq.template != null && owner.equals(sq.template.owner()) && sq.template.tpl().name().equals(name)) out.add(sq.no);
        return out;
    }

    /** leader squad new &lt;模板&gt; [1–27]（§4） */
    private static CommandResult squadNew(Issuer is, List<String> args, List<String> armies) {
        if (args.size() < 2 || args.size() > 3) return CommandResult.no(LeaderCommands.use("squad", "new"));
        UUID owner = is.uuid();
        if (owner == null) return CommandResult.no("从模板建队要在游戏里执行");
        String f = oneArmy(armies);
        if (f == null) return CommandResult.no("名下有几支军队，要写阵营");
        SquadTemplates.Template t = SquadTemplates.find(owner, f, args.get(1));
        if (t == null) return CommandResult.no("没有模板 " + args.get(1) + "（/pecho squad template list）");
        int n = 0;
        if (args.size() == 3) {
            try {
                n = Integer.parseInt(args.get(2));
            } catch (NumberFormatException e) {
                n = -1;
            }
            if (n < 1 || n > Squad.NUMBERED) return CommandResult.no("编队号要在 1–27 之间：" + args.get(2));
        }
        SquadOps.Outcome o = SquadOps.newSquad(is.player(), LeaderArmy.of(f), owner, t, n);
        return o.ok() ? CommandResult.ok(o.text()) : CommandResult.no(o.text());
    }

    /** leader reinforce [@n[,m…]]（§5.2）：不改上一组；编队命令只从池里调、不生成（作者 11-08），生成用 leader faction stage fill */
    private static CommandResult reinforce(Issuer is, Action a, List<String> armies) {
        if (!a.args().isEmpty()) return CommandResult.no(LeaderCommands.use("army", "reinforce"));
        String f = oneArmy(armies);
        if (f == null) return CommandResult.no("名下有几支军队，要写阵营");
        java.util.Set<Integer> only = null;
        if (a.selector() != null && !a.selector().equals("all")) {
            only = templateSquads(a.selector()).orElse(null);
            if (only == null) return CommandResult.no("编队写法：@<1–27>[,<n>…] 或 @all：@" + a.selector());
        }
        SquadOps.Outcome o = SquadOps.reinforce(is.player(), LeaderArmy.of(f), only, false);
        return o.ok() ? CommandResult.ok(o.text()) : CommandResult.no(o.text());
    }

    /** 自己读选择器的命令（select / reinforce / returnstage） */
    private static final List<String> READS_SELECTOR = List.of("stance", "order", "target", "status", "reinforce", "withdraw", "returnstage");

    /**
     * 命令解析把末尾的 @… 拿成了选择器；按位置收编队的命令（deploy、stage fill、ceremony cancel / posture）把它放回参数末尾，
     * 别的命令写了编队返回 null（拒绝，不悄悄当成全部编队，CMDV2 §2）
     */
    static List<String> scopedArgs(Action a) {
        List<String> args = a.args();
        if (a.selector() == null || READS_SELECTOR.contains(a.path())) return args;
        boolean positional = switch (a.path()) {
            case "faction" -> args.equals(List.of(DEPLOY_COMMAND)) || args.equals(List.of("stage", "fill"))
                    || args.size() == 5 && args.subList(0, 3).equals(List.of("gate", "dest", "track")) && args.get(4).equals("attack");
            case "ceremony" -> args.equals(List.of("cancel")) || args.equals(List.of("posture")) || args.size() == 2 && args.get(0).equals("action");
            default -> false;
        };
        if (!positional) return null;
        List<String> out = new ArrayList<>(args);
        out.add(a.selector());
        return out;
    }

    /** 「1,3,7」→ 编队号；写错为 null */
    private static Optional<java.util.Set<Integer>> templateSquads(String sel) {
        java.util.Set<Integer> only = new java.util.HashSet<>();
        for (String t : sel.split(",")) {
            try {
                only.add(Integer.parseInt(t.trim()));
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        }
        return Optional.of(only);
    }

    /** leader faction stage fill [<编队>]：生成命令里的填入缺额，按模板缺额先调未编队、仍缺才生成待命（同生成页「填入缺额」，不写编队 = 全部模板队） */
    private static CommandResult stageFill(Issuer is, List<String> args, String f) {
        if (args.size() > 1) return CommandResult.no(LeaderCommands.use("army", "stage"));
        java.util.Set<Integer> only = args.isEmpty() || args.get(0).equals("all") ? null : templateSquads(args.get(0).replace("@", "")).orElse(null);
        if (!args.isEmpty() && !args.get(0).equals("all") && only == null) return CommandResult.no("编队写法：1,3,7 或 all：" + args.get(0));
        SquadOps.Outcome o = SquadOps.reinforce(is.player(), LeaderArmy.of(f), only, true);
        return o.ok() ? CommandResult.ok(o.text()) : CommandResult.no(o.text());
    }

    /** leader assign &lt;兵名或人物名&gt; &lt;0–27&gt; */
    private static CommandResult assign(List<String> args, List<String> armies) {
        if (args.size() != 2) return CommandResult.no(LeaderCommands.use("squad", "assign"));
        String f = oneArmy(armies);
        if (f == null) return CommandResult.no("名下有几支军队，要写阵营");
        int n;
        try {
            n = Integer.parseInt(args.get(1));
        } catch (NumberFormatException e) {
            n = -1;
        }
        if (n < 0 || n > Squad.NUMBERED) return CommandResult.no("编队号要在 0–27 之间（0 = 放回它自己种类的未编队池）：" + args.get(1));
        SquadOps.Outcome o = SquadOps.assign(LeaderArmy.of(f), args.get(0), n);
        return o.ok() ? CommandResult.ok(o.text()) : CommandResult.no(o.text());
    }

    /** leader disband &lt;n&gt;[,&lt;m&gt;…]（squad_templates §8，rev3 提前）：第 1–27 队的成员各回自己种类的池，编队重置为默认、绑定清掉 */
    private static CommandResult disband(List<String> args, List<String> armies) {
        if (args.size() != 1) return CommandResult.no(LeaderCommands.use("squad", "disband"));
        String f = oneArmy(armies);
        if (f == null) return CommandResult.no("名下有几支军队，要写阵营");
        List<Integer> l = new ArrayList<>();
        for (String t : args.get(0).split(",")) {
            int[] n = parseSquad(f, t.trim());
            if (n.length != 1 || n[0] < 1 || n[0] > Squad.NUMBERED) return CommandResult.no("只能解散第 1–27 队：" + t);
            if (!l.contains(n[0])) l.add(n[0]);
        }
        SquadOps.Outcome o = SquadOps.disband(LeaderArmy.of(f), l);
        return o.ok() ? CommandResult.ok(o.text()) : CommandResult.no(o.text());
    }

    /** leader merge &lt;n&gt;,&lt;n&gt;[,…]（§2.1）：写法同编队（0 = 四池，0s 等 = 单个池）；至少两项、至少一个第 1–27 队（池不当目标） */
    private static CommandResult merge(List<String> args, List<String> armies) {
        if (args.size() != 1) return CommandResult.no(LeaderCommands.use("squad", "merge"));
        String f = oneArmy(armies);
        if (f == null) return CommandResult.no("名下有几支军队，要写阵营");
        List<Integer> l = new ArrayList<>();
        for (String t : args.get(0).split(",")) {
            for (int n : parseSquad(f, t.trim())) {
                if (n < 0) return CommandResult.no("编队写法：<0–27>[,<n>…]（0 = 全部未编队；0p = 全部人物队）：" + t);
                if (!l.contains(n)) l.add(n);
            }
        }
        if (l.size() < 2) return CommandResult.no("合并至少选两个编队");
        int target = Squad.mergeTarget(l);
        if (target < 0) return CommandResult.no("合并要有一个第 1–27 队（未编队不当目标）");
        SquadOps.Outcome o = SquadOps.merge(LeaderArmy.of(f), target, l);
        return o.ok() ? CommandResult.ok(o.text()) : CommandResult.no(o.text());
    }

    private static CommandResult onOff(List<String> args, boolean cur, Runnable toggle, String label) {
        Boolean on = args.size() == 1 ? CommandBuilders.bool(args.get(0), cur) : null;
        if (on == null) return CommandResult.no("用法：… " + CommandBuilders.BOOL_USE);
        boolean want = on;
        if (want == cur) return CommandResult.ok("已经是 " + label + (want ? "开" : "关"));
        toggle.run();
        return CommandResult.ok(label + "：" + (want ? "开" : "关"));
    }

    // ---------------- 状态（命令主动查询，进聊天栏） ----------------

    private static CommandResult status(Issuer is, Action a, List<String> armies) {
        MinecraftServer server = is.server();
        String gateStatus = armies.size() == 1 ? NullStrike.status(LeaderArmy.of(armies.get(0))) : NullStrike.status();
        StringBuilder b = new StringBuilder(gateStatus + "，待命 " + (armies.size() == 1 ? NullArmy.stagedCount(LeaderArmy.of(armies.get(0))) : NullArmy.stagedCount()) + " 名");
        String[] err = {null};
        List<Squad> only = a.selector() == null ? null : select(is, a, armies, err);
        if (a.selector() != null && only == null) return CommandResult.no(err[0]);
        for (String f : armies) {
            LeaderArmy army = LeaderArmy.of(f);
            b.append("\n[").append(f).append("] 反击记录 ").append(army.counter.size(server.getTickCount())).append(" 条");
            SquadTemplates.Roster roster = SquadOps.roster(army);
            for (Squad s : army.squads) {
                String line = SquadOps.line(army, s, roster, true);
                if (only != null ? !only.contains(s) : line == null) continue;
                b.append("\n").append(line == null ? SquadOps.label(s.no) + "（空）：" + stateLine(s) : line);
                UnitOrders.Route r = s.state.standing().route();
                if (only != null && r != null) {
                    StringBuilder rs = new StringBuilder();
                    for (UnitOrders.Pt p : r.pts()) rs.append(rs.isEmpty() ? "" : " → ").append(p.coords());
                    b.append("\n  路线（").append(r.loop() ? "首尾相连" : "来回走").append("，").append(r.world()).append("）：").append(rs);
                    if (is.player() != null) LeaderClick.showRoute(is.player(), r, LeaderClick.ROUTE_SHOW);
                }
            }
        }
        return new CommandResult(true, b.toString(), true);
    }

    /** 「被动交战，驻扎」；攻击中「主动交战，攻击 X（之后回到 驻扎）」 */
    static String stateLine(Squad s) {
        LeaderOrderSpec spec = LeaderOrderSpec.get();
        UnitOrders.State st = s.state;
        String o = SquadOps.orderLabel(st.standing()) + (st.standing().dest() != null ? " " + st.standing().dest().coords() : "");
        if (st.temp() != null) o = "攻击 " + st.temp().name() + "（之后回到 " + o + "）";
        return spec.label(st.stance()) + "，" + o;
    }

    /**
     * 键入命令的回执（§9.1）：成功回执进动作栏（控制台没有动作栏，走命令反馈）；status 等主动查询进聊天栏；失败走 Brigadier 的 sendError
     */
    public static int reply(CommandSourceStack src, CommandResult r, boolean dev) {
        String t = (dev ? "[dev] " : "") + r.text();
        if (!r.ok()) src.sendFailure(Component.literal("[PlayerEcho] " + t));
        else if (r.chat() || src.getPlayer() == null) src.sendSuccess(() -> Component.literal("[PlayerEcho] " + t).withStyle(ChatFormatting.GRAY), false);
        else LeaderNotify.result(src.getPlayer(), true, t);
        return r.ok() ? 1 : 0;
    }

    /** 面板、左键的回执（§9.1）：成功与失败都进动作栏 */
    public static void notify(ServerPlayer p, CommandResult r) {
        if (r.chat()) p.displayClientMessage(Component.literal("[NULL] " + r.text()).withStyle(ChatFormatting.GRAY), false);
        else LeaderNotify.result(p, r.ok(), r.text());
    }
}
