package io.github.noncontextual.playerecho.dev;

import io.github.noncontextual.playerecho.army.BotSelection;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.Proficiencies;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.SoloBots;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.unit.SoldierEquipment;
import io.github.noncontextual.playerecho.kits.McTiers;

import io.github.noncontextual.playerecho.army.Relations;
import io.github.noncontextual.playerecho.army.BotSpawning;

import io.github.noncontextual.playerecho.platform.CommandBuilders;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.platform.Hooks;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import com.google.gson.JsonObject;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 陪练（docs/TODO.md「PvP 评测台」第①层的真人版，作者 11-05）：/playerecho dev spar player &lt;Bot&gt; [kit …] [tier …] 在执行者面前 6 格生成一名
 * 使用所选装备和熟练度的 Bot，上线保护过后锁定执行者开打；全程按评测台口径记录（BenchRecorder），
 * 一方死亡 / 超时 / 执行者离开时在聊天栏给简报、写 &lt;bench 目录&gt;/spar_*.json、遣散 bot。管理员专用（挂在 dev 下）。
 * bot 不进执行者的队伍、没有首领、只锁定执行者（不是全体兵的敌人）；执行者附近若有自己的 NULL 兵，它们会照常护主。
 * 本类的静态字段不碰注册表（CommandTreeTest 在单元测试里建命令树）。
 */
public final class PvpSpar {
    private PvpSpar() {}

    public static final String TEAM = "pe_spar";
    // SPAR16
    public static final int MAX_TICKS = 6000, JOIN_AGE = 70, JOIN_TIMEOUT = 600;

    private static final Map<UUID, Session> SESSIONS = new HashMap<>();
    private static boolean hooked;

    private static final class Session {
        public final UUID owner;
        public final String name, kitId;
        final SoldierEquipment.Loadout equipment;
        /** tier = 内部档（文件名、bench 记录照旧）；level = 给人看的熟练度等级（1 最强） */
        public final int tier, spawnedAt;
        public final String level;
        final int selectedLevel;
        public boolean configured;
        /** 本局记录的文件名（开打时定；磁带 .csv 与结束时的 .json 同名）；taped = 本局自动开了磁带 */
        public String label;
        boolean taped;
        public BenchRecorder rec;
        BenchCalibration cal;
        final Match match;

        public Session(Match match, String name, SoldierEquipment.Loadout equipment, int tier, double level, int spawnedAt) {
            this.match = match;
            this.owner = match.owner;
            this.name = name;
            this.equipment = equipment;
            this.kitId = equipment.id();
            this.tier = tier;
            this.level = Proficiencies.label(level);
            this.selectedLevel = match.options.pin() == 0 ? (int) Math.round(level) : Math.max(0, match.options.pin());
            this.spawnedAt = spawnedAt;
        }
    }

    /** 先赢 wins 回合结束；下一回合开打前双方回到 at / botAt。平局和超时不计分 */
    private static final class Match {
        final UUID owner;
        final Players.Player bot;
        final net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> world;
        final Vec3 at, botAt;
        final float yaw;
        final int wins;
        final SoloBots.Options options;
        int mine, theirs, round = 1, nextAt;

        Match(ServerPlayer p, Players.Player bot, SoloBots.Options options, int wins) {
            this.options = options;
            this.owner = p.getUUID();
            this.bot = bot;
            this.world = p.level().dimension();
            this.at = p.position();
            this.yaw = p.getYRot();
            // 面前 6 格（只看水平朝向），面朝执行者
            this.botAt = at.add(new Vec3(-Mth.sin(yaw * Mth.DEG_TO_RAD), 0, Mth.cos(yaw * Mth.DEG_TO_RAD)).scale(6));
            this.wins = wins;
        }

        String score() {
            return mine + " : " + theirs;
        }
    }

    /** 两回合之间隔多久 */
    private static final int BREAK = 60;
    /** 等下一回合的（等复活、等间隔） */
    private static final Map<UUID, Match> NEXT = new HashMap<>();
    /** 死亡界面会遮住快捷栏，复活后补发结果。 */
    private static final Map<UUID, String> AFTER_RESPAWN = new HashMap<>();

    /** 陪练收的选项（player 必填，不收 at / tag / team） */
    public static final List<String> SELECTION = List.of(BotSelection.PLAYER, BotSelection.KIT, BotSelection.TIER, BotSelection.STYLE, BotSelection.PROFICIENCY, BotSelection.SKIN, BotSelection.WINS);

    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return CommandBuilders.literal("spar")
                .then(CommandBuilders.literal("stop").executes(ctx -> say(ctx, stop(ctx.getSource().getPlayerOrException()))))
                .then(CommandBuilders.argument("selection", StringArgumentType.greedyString())
                        .suggests(BotSelection.suggester(SELECTION)).executes(PvpSpar::start));
    }

    private static int say(CommandContext<CommandSourceStack> ctx, String msg) {
        ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
        return 1;
    }

    private static void hook() {
        if (hooked) return;
        hooked = true;
        BenchRecorder.hook();
        Hooks.TICK_END.register(PvpSpar::tick);
    }

    /** 陪练选项的全部文字检查（欢迎语的同步测试也走这里）：BotSelection.parse + player 必填、不收 at / tag / team */
    public static BotSelection.Parsed check(CommandSourceStack src, String selection) {
        var parsed = BotSelection.parse(src, selection, SELECTION);
        if (parsed.error() != null) return parsed;
        if (parsed.options().player() == null)
            return new BotSelection.Parsed(null, "写法为 player <Bot> [kit <套装>] [skin <皮肤>] [style <打法>] [proficiency <熟练度>] [" + BotSelection.TIER_HINT + "] [wins 1–" + SoloBots.MAX_WINS + "]");
        return parsed;
    }

    private static int start(CommandContext<CommandSourceStack> ctx) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        var parsed = check(ctx.getSource(), StringArgumentType.getString(ctx, "selection"));
        if (parsed.error() != null) return say(ctx, "[陪练] " + parsed.error());
        var options = parsed.options();
        // 兵不锁定创造 / 旁观玩家（MaceKit.huntTarget）
        if (!Relations.targetablePlayer(player)) return say(ctx, "[陪练] 先切到生存或冒险模式");
        MinecraftServer server = ctx.getSource().getServer();
        hook();
        Session old = SESSIONS.remove(player.getUUID());
        if (old != null) end(server, old, "left");
        NEXT.remove(player.getUUID());
        AFTER_RESPAWN.remove(player.getUUID());
        var selected = BotSelection.select(player.getUUID(), options, null, Players.DEFAULT_BOT);
        return say(ctx, spawn(player, new Match(player, selected, options, parsed.wins())));
    }

    /** 生成这一回合的 Bot，返回给人看的一行 */
    private static String spawn(ServerPlayer player, Match match) {
        MinecraftServer server = player.level().getServer();
        var birth = BotSpawning.soloBirth(server, player.getUUID(), match.bot);
        if (birth == null) return "[陪练] 名字或装备不可用，或已达上限";
        String name = birth.name();
        double base = ((Number) birth.born().spec().habits().get("tier.base")).doubleValue();
        int tier = (int) base;
        double lv = Proficiencies.levelOf(base);
        PvpBench.team(server, TEAM, ChatFormatting.DARK_RED);
        if (!BotSpawning.enlist(player.level(), match.botAt, Mth.wrapDegrees(match.yaw + 180), birth, new BotSpawning.Enlist(LeaderArmy.nul(), -1, player.getUUID(), true, null)))
            return "[陪练] 生成失败";
        Session session = new Session(match, name, birth.loadout(), tier, lv, server.getTickCount());
        SESSIONS.put(player.getUUID(), session);
        if (match.round > 1) return "[陪练] 第 " + match.round + " 回合准备中";
        return "[陪练] 对手 " + name + "（" + session.level + "），先赢 " + match.wins + " 回合。中止请用 /playerecho dev spar stop";
    }

    private static String stop(ServerPlayer player) {
        AFTER_RESPAWN.remove(player.getUUID());
        boolean between = NEXT.remove(player.getUUID()) != null;
        Session s = SESSIONS.remove(player.getUUID());
        if (s == null && !between) return "[陪练] 没有进行中的陪练";
        if (s != null) end(player.level().getServer(), s, "left");
        else LeaderNotify.actionBar(player, "[陪练] 已中止");
        return "[陪练] 已中止";
    }

    private static void tick(MinecraftServer server) {
        if (!AFTER_RESPAWN.isEmpty()) AFTER_RESPAWN.entrySet().removeIf(e -> {
            ServerPlayer player = server.getPlayerList().getPlayer(e.getKey());
            if (player == null) return true;
            if (!player.isAlive()) return false;
            LeaderNotify.actionBar(player, e.getValue());
            return true;
        });
        for (Match m : new ArrayList<>(NEXT.values())) nextRound(server, m);
        if (SESSIONS.isEmpty()) return;
        for (Session s : new ArrayList<>(SESSIONS.values())) {
            ServerPlayer owner = server.getPlayerList().getPlayer(s.owner);
            ServerPlayer bot = PvpBench.online(server, s.name);
            boolean separated = owner != null && bot != null && !WorldScope.same(owner, bot);
            if (s.rec == null) {
                if (owner == null || !owner.isAlive() || !Relations.targetablePlayer(owner) || separated) {
                    SESSIONS.remove(s.owner);
                    if (owner != null) LeaderNotify.actionBar(owner, separated ? "[陪练] 双方不在同一维度，陪练已中止" : "[陪练] 已中止");
                    PvpBench.dismiss(server, s.name);
                    continue;
                }
                if (bot == null) {
                    if (server.getTickCount() - s.spawnedAt > JOIN_TIMEOUT) {
                        SESSIONS.remove(s.owner);
                        LeaderNotify.actionBar(owner, "[陪练] Bot 未能上线，陪练已中止");
                    }
                    continue;
                }
                if (!s.configured) {
                    even(owner);
                    even(bot);
                    PvpBench.configure(bot, TEAM, s.owner);
                    s.configured = true;
                }
                // 原版上线保护（60 tick 无敌）过了再放开
                if (bot.tickCount < JOIN_AGE) continue;
                List<ItemStack> kit = s.equipment.items();
                owner.closeContainer();
                owner.releaseUsingItem();
                s.equipment.give(owner);
                prepare(owner, kit);
                prepare(bot, kit);
                PvpBench.release(bot);
                s.cal = McTiers.mace(s.kitId) ? new BenchCalibration() : null;
                s.rec = new BenchRecorder(server, owner, new BenchStats.Side("你", owner.getName().getString(), -1, false), null,
                        bot, new BenchStats.Side("它", s.name, s.tier, true), s.cal);
                // 作者 11-11「能不能打 spar 就自动生成」：开打起自动记磁带（P / Q / A / B / H 行 + 兵每 tick 的 M 行，design/melee_trace.md），结束时停
                s.label = "spar_" + McTiers.shortName(s.kitId) + "_t" + s.tier + "_" + BenchStats.stamp();
                try {
                    s.taped = TapeRecorder.startAuto(BenchStats.dir().resolve(BenchStats.safe(s.label) + ".csv"));
                } catch (java.io.IOException e) {
                    ModLog.LOG.warn("spar tape not started", e);
                }
                Match m = s.match;
                if (m.round == 1) {
                    if (!new BotSelection.Spar(m.options.player(), m.options.kit(), s.selectedLevel, m.wins).save(m.owner))
                        tell(owner, "[陪练] 未能保存本次设置", ChatFormatting.GRAY);
                }
                LeaderNotify.actionBar(owner, "[陪练] 第 " + m.round + " 回合开始！");
                continue;
            }
            String end = s.rec.end(MAX_TICKS, 0);
            if (end == null && owner == null) end = "left";
            if (end == null && separated) end = "dimension";
            if (end == null) continue;
            SESSIONS.remove(s.owner);
            end(server, s, end);
        }
    }

    private static void nextRound(MinecraftServer server, Match m) {
        ServerPlayer owner = server.getPlayerList().getPlayer(m.owner);
        if (owner != null && (!owner.isAlive() || server.getTickCount() < m.nextAt)) return;
        NEXT.remove(m.owner);
        var world = server.getLevel(m.world);
        if (owner == null) return;
        if (world == null) {
            LeaderNotify.actionBar(owner, "[陪练] 已中止");
            return;
        }
        if (!Relations.targetablePlayer(owner)) {
            LeaderNotify.actionBar(owner, "[陪练] 请切换到生存或冒险模式，陪练已中止");
            return;
        }
        owner.teleportTo(world, m.at.x, m.at.y, m.at.z, java.util.Set.of(), m.yaw, 0, true);
        String status = spawn(owner, m);
        if (SESSIONS.containsKey(m.owner)) tell(owner, status, ChatFormatting.WHITE);
        else LeaderNotify.actionBar(owner, status);
    }

    private static void tell(ServerPlayer p, String line, ChatFormatting color) {
        p.displayClientMessage(Component.literal(line).withStyle(color), false);
    }

    /** 记比分；没人赢够就排下一回合 */
    private static void score(MinecraftServer server, Match m, BenchStats.Round r) {
        if (!"death".equals(r.end) && !"timeout".equals(r.end)) return;
        if (r.winner != null) {
            if (r.winner.equals(r.a.role)) m.mine++;
            else m.theirs++;
        }
        boolean over = m.wins == 1 || m.mine >= m.wins || m.theirs >= m.wins;
        ServerPlayer owner = server.getPlayerList().getPlayer(m.owner);
        String result = over && m.wins > 1 ? (m.mine > m.theirs ? "你赢得了整场比赛" : "Bot 赢得了整场比赛") : BenchStats.sparResult(r);
        String message = "[陪练] " + result + "（你 " + m.score() + " Bot）";
        if (owner != null && !owner.isAlive()) AFTER_RESPAWN.put(m.owner, message);
        else LeaderNotify.actionBar(owner, message);
        if (owner != null && m.wins > 1) tell(owner, message, ChatFormatting.AQUA);
        if (over) return;
        m.round++;
        m.nextAt = server.getTickCount() + BREAK;
        NEXT.put(m.owner, m);
    }

    /** Only the live spar startup uses these buffs; the bot-vs-bot benchmark keeps its own baseline. */
    public static void prepare(ServerPlayer player, List<ItemStack> kit) {
        player.removeAllEffects();
        player.setAbsorptionAmount(0);
        player.clearFire();
        player.fallDistance = 0;
        // A new manager also clears the old exhaustion and regeneration/starvation timer.
        var hunger = new FoodData();
        hunger.setFoodLevel(20);
        hunger.setSaturation(20);
        ((io.github.noncontextual.playerecho.mixin.PlayerHungerAccessor) player).fakesoldiers$hungerManager(hunger);
        Map<Holder<MobEffect>, MobEffectInstance> effects = new LinkedHashMap<>();
        for (ItemStack stack : kit) ItemCaps.collectPotionBuffs(stack, effects);
        for (MobEffectInstance effect : effects.values()) player.addEffect(new MobEffectInstance(effect));
        player.setHealth(player.getMaxHealth());
    }

    /** 开局对称（docs/design/melee_trace.md §3.1）：饥饿 20、饱和 20、清掉无敌帧；在兵拿到目标（configure 里的 hunt）之前做 */
    private static void even(ServerPlayer p) {
        p.getFoodData().setFoodLevel(20);
        p.getFoodData().setSaturation(20);
        p.invulnerableTime = 0;
        p.hurtTime = 0;
    }

    /** 收尾：记录、简报、写文件、遣散 bot */
    private static void end(MinecraftServer server, Session s, String why) {
        ServerPlayer owner = server.getPlayerList().getPlayer(s.owner);
        if (owner != null && "left".equals(why)) LeaderNotify.actionBar(owner, "[陪练] 已中止");
        if (owner != null && "dimension".equals(why)) LeaderNotify.actionBar(owner, "[陪练] 双方不在同一维度，陪练已中止");
        if (s.taped) TapeRecorder.stopAuto();
        if (s.rec != null) {
            BenchStats.Round r = s.rec.finish(why);
            r.kit = s.kitId;
            r.variant = "spar_t" + s.tier;
            r.round = s.match.round;
            r.rounds = s.match.wins;
            ModLog.LOG.info(BenchStats.line(r));
            JsonObject meta = new JsonObject();
            meta.addProperty("kind", "spar");
            meta.addProperty("kit", s.kitId);
            meta.addProperty("tier", s.tier);
            JsonObject extra = null;
            if (s.cal != null) {
                extra = new JsonObject();
                extra.add("calibration", s.cal.toJson());
                ModLog.LOG.info(s.cal.summary("bot"));
            }
            Path f = BenchStats.write(s.label != null ? s.label : "spar_" + McTiers.shortName(s.kitId) + "_t" + s.tier + "_" + BenchStats.stamp(), meta, List.of(r), extra);
            if (owner != null) {
                for (String line : BenchStats.sparSummary(r, s.kitId, s.level)) owner.displayClientMessage(Component.literal(line).withStyle(ChatFormatting.GOLD), false);
                if (f != null) tell(owner, s.taped ? "[陪练] 记录：" + f.getFileName() + "（同名 .csv 是逐 tick 磁带）"
                        : "[陪练] 记录：" + f.getFileName(), ChatFormatting.GRAY);
            }
            score(server, s.match, r);
        }
        PvpBench.dismiss(server, s.name);
    }

    /** 停服清（RuntimeState，AG1128 R6 S-T1） */
    public static void clear() {
        SESSIONS.clear();
        NEXT.clear();
        AFTER_RESPAWN.clear();
    }
}
