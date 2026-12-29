package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.kits.Abilities;
import io.github.noncontextual.playerecho.deploy.GateBatches;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.platform.CommandBuilders;
import io.github.noncontextual.playerecho.platform.CommandResult;
import io.github.noncontextual.playerecho.world.SpokeNight;
import io.github.noncontextual.playerecho.world.DeathSound;
import io.github.noncontextual.playerecho.input.Crosshair;
import io.github.noncontextual.playerecho.world.SettingKey;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.platform.Hooks;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import java.util.Optional;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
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
        default void presetChanged(MinecraftServer server) {}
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
    public static final List<String> SUBS = List.of("stance", "order", "squad", "assign", "disband", "merge", "status", "faction", "template", "reinforce", "autofill", "ceremony", "target", "returnstage", "unassign", "reclaim");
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
            case "gate", "pause" -> Abilities.offered(faction, Abilities.NETHER_GATE);
            case DEPLOY_COMMAND -> FactionDefs.deployFromTokenPanel(faction) || Abilities.offered(faction, Abilities.NETHER_GATE);
            case "tnt" -> LeaderArmy.offers(faction, Abilities.TNT_MINECART);
            case "cannon" -> LeaderArmy.offers(faction, Abilities.WITHER_CANNON);
            case "spokeNight", "deathSound" -> Abilities.offered(faction, id);
            default -> false;
        };
    }
    /** 有军队文件的军队 id：内置的加数据包的（命令树建树时按它列，数据包重载重建命令树时跟着变）；这个世界里另有的军队（测试建的）见 factions() */
    static List<String> armyFiles() {
        var registry = io.github.noncontextual.playerecho.brain.data.ContentRegistry.get();
        var out = new java.util.LinkedHashSet<>(registry.factionIds());
        out.addAll(io.github.noncontextual.playerecho.brain.data.ContentRegistry.packArmyIds());
        return validate(List.copyOf(out));
    }

    /** 全部能被命令的军队 id：有军队文件的，加这个世界里已有的军队 */
    public static List<String> factions() {
        List<String> out = new ArrayList<>(armyFiles());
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
        if (!PrimaryTarget.primaryGone(server, id, why)) return;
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
        List<String> scoped = TemplateCommands.scopedArgs(a);
        if (scoped == null) return CommandResult.no("这条命令不收编队 @" + a.selector() + "（编队写在它该在的位置，见 /pecho help）");
        return switch (a.path()) {
            case "stance", "order", "target" -> squadCommand(is, a, armies);
            case "status" -> status(is, a, armies);
            case "faction" -> OrderCommands.faction(is, scoped, armies);
            case "template" -> TemplateCommands.template(is, scoped, armies);
            case "ceremony" -> PostureCommands.ceremony(is, scoped, armies);
            case "reinforce" -> TemplateCommands.reinforce(is, a, armies);
            case "autofill" -> SquadRefill.command(a, armies);
            case "assign" -> TemplateCommands.assign(scoped, armies);
            case "withdraw", "returnstage" -> {
                boolean stage = a.path().equals("returnstage");
                if (stage && (a.selector() == null || !a.args().isEmpty())) yield CommandResult.no(LeaderCommands.use("army", "returnstage"));
                List<Squad> selected = select(is, a, armies, new String[1]);
                if (selected == null) yield CommandResult.no("请选择有效编队");
                if (armies.size() != 1) yield CommandResult.no("请指定一支军队");
                LeaderArmy army = LeaderArmy.of(armies.getFirst());
                var squads = selected.stream().map(sq -> sq.no).collect(java.util.stream.Collectors.toSet());
                yield stage ? Dismissal.returnToStage(is.server(), is.player(), army, squads) : Dismissal.withdraw(is.server(), army, squads);
            }
            case "unassign", "reclaim" -> {
                if (is.player() == null) yield CommandResult.no("要由玩家执行");
                String text;
                if (a.path().equals("unassign")) text = StealthDeployment.cancelPrepared(is.player(), armies.getFirst());
                else {
                    ServerPlayer wearer = scoped.size() == 1 ? is.server().getPlayerList().getPlayerByName(scoped.getFirst()) : null;
                    text = wearer == null ? "没有在线的角色 " + String.join(" ", scoped) : EquipmentEscrow.reclaim(is.player(), wearer);
                }
                yield text.startsWith("已") ? CommandResult.ok(text) : CommandResult.no(text);
            }
            case "squad" -> !scoped.isEmpty() && scoped.get(0).equals("new") ? TemplateCommands.squadNew(is, scoped, armies)
                    : CommandResult.no("暂不支持只设上一组；从模板建队：" + LeaderCommands.use("squad", "new"));
            case "disband" -> TemplateCommands.disband(scoped, armies);
            case "merge" -> TemplateCommands.merge(scoped, armies);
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
            for (String f : use) for (int n : SquadSelectors.squadSet(f, SquadSelectors.ALL_SQUADS)) out.add(LeaderArmy.of(f).squads[n]);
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
    static boolean specialGroup(String t) {
        return t.equalsIgnoreCase("0p") || t.equals("0特殊");
    }

    static boolean auxiliaryGroup(String t) {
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
            case "target" -> OrderCommands.target(is, a.args(), sqs, label);
            default -> OrderCommands.order(is, a.args(), sqs, label);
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
            LeaderArmy.highlightAttack(Crosshair.hitOwner(OrderCommands.target(is.server(), a.args().get(1)).orElse(null)));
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

    static boolean needsWorldSave(List<Squad> sqs) {
        return sqs.isEmpty() || !armiesOf(sqs).stream().allMatch(army -> FactionDefs.soloArmy(army.faction));
    }

    static List<LeaderArmy> armiesOf(List<Squad> sqs) {
        List<LeaderArmy> out = new ArrayList<>();
        for (LeaderArmy a : LeaderArmy.all())
            for (Squad s : sqs)
                if (a.squads[s.no] == s) {
                    out.add(a);
                    break;
                }
        return out;
    }

    static List<Squad> of(LeaderArmy army, List<Squad> sqs) {
        List<Squad> out = new ArrayList<>();
        for (Squad s : sqs) if (army.squads[s.no] == s) out.add(s);
        return out;
    }

    static String world(Issuer is) {
        return WorldScope.id(is.player() != null ? is.player().level() : is.src().getLevel());
    }

    private static float yaw(Issuer is) {
        return is.player() == null ? 0 : is.player().getYRot();
    }

    /** 三个坐标参数 → 点；按原版 Vec3ArgumentType 解析，`~` / `^` 相对下令者（作者 10-31 Q12：原地 = 键入 ~ ~ ~）。数字原样取，不把整数挪到格子中心 */
    static Optional<UnitOrders.Pt> pt(Issuer is, List<String> a, int from) {
        try {
            String text = a.get(from) + " " + a.get(from + 1) + " " + a.get(from + 2);
            com.mojang.brigadier.StringReader reader = new com.mojang.brigadier.StringReader(text);
            net.minecraft.commands.arguments.coordinates.Coordinates arg = net.minecraft.commands.arguments.coordinates.Vec3Argument.vec3(false).parse(reader);
            // 原版解析读完第三个数就停，后面剩的（如 1.5E7 的 E7）不报错：剩字符一律拒绝，不悄悄截断
            if (reader.canRead()) return Optional.empty();
            CommandSourceStack src = is.player() != null ? is.player().createCommandSourceStack() : is.src();
            net.minecraft.world.phys.Vec3 v = arg.getPosition(src);
            net.minecraft.world.level.Level w = is.player() != null ? is.player().level() : is.src().getLevel();
            if (!OrderCommands.validCoord(v.x, v.y, v.z, w.getMinY(), w.getMaxY())) return Optional.empty();
            return Optional.of(new UnitOrders.Pt(world(is), v.x, v.y, v.z, yaw(is)));
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException | IndexOutOfBoundsException e) {
            return Optional.empty();
        }
    }

    // ---------------- 阵营行动（§6） ----------------

    static CommandResult exec(Issuer is, String id, List<String> args, List<String> armies) {
        MinecraftServer server = is.server();
        return switch (id) {
            case "stage" -> is.player() == null ? CommandResult.no("生成要在游戏里执行（按你的打击设置）")
                    : !args.isEmpty() && args.get(0).equals("fill") ? TemplateCommands.stageFill(is, args.subList(1, args.size()), armies.get(0))
                    : staged(GenerationDraft.stage(is.player(), LeaderArmy.of(armies.get(0)), NullStrike.settings(is.player(), LeaderArmy.of(armies.get(0)))));
            // faction deploy [<编队>]：不写编队 = 全部带标签的（原行为），写了只送这些编队的待命兵
            case DEPLOY_COMMAND -> {
                String faction = armies.get(0);
                if (FactionDefs.deployFromTokenPanel(faction)) {
                    if (is.player() == null) yield CommandResult.no("隐身投送要由带信物的首领在游戏里执行");
                    if (!args.isEmpty()) yield CommandResult.no("请在出兵设置分配隐身投送的待命编队");
                    String result = StealthDeployment.start(is.player(), faction);
                    yield result.startsWith("已开始") ? CommandResult.ok(result) : CommandResult.no(result);
                }
                // 从这支军队自己的那一批门出（NullStrike.jobOf）
                LeaderArmy deployArmy = LeaderArmy.of(faction);
                StrikeJob own = NullStrike.jobOf(deployArmy);
                if (args.isEmpty()) yield sent(NullStrike.deploy(server, null, own, deployArmy));
                SquadScope scope = args.size() == 1 ? SquadSelectors.parseSquads(armies.get(0), args.get(0)) : null;
                if (scope == null) yield CommandResult.no(LeaderCommands.use("army", DEPLOY_COMMAND));
                yield sent(NullStrike.deploy(server, SquadSelectors.squadSet(armies.get(0), scope), own, deployArmy));
            }
            case "dismiss" -> {
                LeaderArmy army = LeaderArmy.of(armies.get(0));
                for (GateBatches.Batch b : GateBatches.all()) if (!b.auto() && b.job.send && b.job.army == army) b.job.deploying.hold(server);
                yield CommandResult.ok(ArmyGates.dismissAll(server, army));
            }
            case "pause" -> pause(server, args, NullStrike.sendingJobOf(LeaderArmy.of(armies.get(0))));
            case "army" -> army(is, args, armies);
            // 敌人表：一个人改的是他名下所有军队（army_model_addendum_1115 §6.3），不只是这条命令定下的那一支
            case "enemy" -> Hostility.command(is, args, is.dev() ? armies : armies(is));
            case "targets" -> SettingCommands.activeTargets(args, armies);
            case "gate" -> gate(is, args, LeaderArmy.of(armies.get(0)));
            case "cannon" -> StrikeCommands.cannon(is, args, LeaderArmy.of(armies.get(0)));
            case "tnt" -> StrikeCommands.tnt(is, args, LeaderArmy.of(armies.get(0)));
            case "spokeNight" -> onOff(args, SpokeNight.on(), () -> SpokeNight.toggle(server), "光效");
            case "deathSound" -> onOff(args, DeathSound.on(), DeathSound::toggle, "音效");
            default -> CommandResult.no("没有这个阵营行动：" + id);
        };
    }

    static CommandResult army(Issuer is, List<String> args, List<String> armies) {
        SettingKey k = args.size() >= 2 && args.get(0).equals("set") ? SettingKey.byCommand(args.get(1)) : null;
        if (k == SettingKey.TERRAIN && args.size() == 3) return SettingCommands.terrain(args.get(2), armies);
        if (k == SettingKey.BLOCK && args.size() == 3) return SettingCommands.blockPreference(args.get(2), armies);
        if (k != null && k.group == SettingKey.Group.SQUAD && args.size() == 4) return SettingCommands.squadEditSetting(k, args.get(2), args.get(3), armies);
        if (k == SettingKey.IDLEFILL && args.size() == 3) return SettingCommands.idlefill(args.get(2), armies);
        if (k == SettingKey.AUTOMATION && args.size() == 3) return SettingCommands.automation(args.get(2), armies);
        if (k == SettingKey.ROLE_SKILL && args.size() == 4) return SettingCommands.roleSkill(args.get(2), args.get(3), armies);
        if (!args.isEmpty() && args.get(0).equals("set")) return SettingCommands.settings(is, args.subList(1, args.size()), true, LeaderArmy.of(armies.get(0)));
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
        if (on == paused) return CommandResult.ok(on ? "已经暂停" : "没有暂停");
        if (on) {
            if (!own.send) return CommandResult.no("现在没在出兵");
            own.deploying.hold(server);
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
                    slot = StrikeCommands.batchNo(rest.get(0));
                    if (slot < 1) yield CommandResult.no(use);
                    rest = rest.subList(1, rest.size());
                }
                if (slot == 0 && NullStrike.jobOf(army) != null && NullStrike.jobOf(army).army == army) yield CommandResult.ok("门已经开着");
                if (slot > 0 && GateBatches.manual(me, army, slot) != null) yield CommandResult.ok("第 " + slot + " 批门已经开着");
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
                    yield own == null || own.army != army ? CommandResult.ok("门已经关着") : CommandResult.ok(NullStrike.close(own));
                }
                if (args.size() != 2) yield CommandResult.no(use);
                if (args.get(1).equals("all")) {
                    int n = 0;
                    for (GateBatches.Batch b : GateBatches.manual(me)) if (b.job.army == army) { NullStrike.close(b.job); n++; }
                    yield CommandResult.ok(n == 0 ? "门已经关着" : "已关门 " + n + " 批");
                }
                int slot = StrikeCommands.batchNo(args.get(1));
                if (slot < 1) yield CommandResult.no(use);
                GateBatches.Batch b = GateBatches.manual(me, army, slot);
                yield b == null || b.job.army != army ? CommandResult.ok("第 " + slot + " 批门已经关着") : CommandResult.ok(NullStrike.close(b.job));
            }
            case "net" -> {
                // gate_network_1210 §12.1 #2②：这一批门开 / 关网络功能（关 = 普通地狱门去下界，退出全服门网）
                if (args.size() != 3) yield CommandResult.no(use);
                int slot = StrikeCommands.batchNo(args.get(1));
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
                        int n = StrikeCommands.batchNo(t);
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
            case "set" -> SettingCommands.settings(is, args.subList(1, args.size()), false, army);
            case "centre" -> StrikeCommands.centre(is, args.subList(1, args.size()), army);
            default -> CommandResult.no(use);
        };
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

    // ---------------- 编队模板（squad_templates §8） ----------------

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
        StringBuilder b = new StringBuilder(gateStatus + "，待命 " + (armies.size() == 1 ? StagedBots.stagedCount(LeaderArmy.of(armies.get(0))) : StagedBots.stagedCount()) + " 名");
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
