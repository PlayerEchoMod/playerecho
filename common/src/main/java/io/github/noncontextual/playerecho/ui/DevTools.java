package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.army.BotSelection;
import io.github.noncontextual.playerecho.army.SoloBots;
import io.github.noncontextual.playerecho.boss.BossBlockRule;
import io.github.noncontextual.playerecho.army.BotJoinLines;
import io.github.noncontextual.playerecho.army.CommanderLetters;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.TeamFriendlyFire;
import io.github.noncontextual.playerecho.unit.Formation;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.weapons.ExplosionRules;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.platform.Hooks;
import io.github.noncontextual.playerecho.brain.data.Difficulty;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 开发者工具（0.8.1，作者 10-30，design/leader_vs_devtool.md）：与哪个首领无关的通用设置。管理员专用；
 * 物品「PlayerEcho 开发者工具」主手右键或 /playerecho dev panel 打开（界面是 StrikePanel 的 DEV 视图）。
 * 快速生成与分配队伍已从面板去掉（StrikePanel.Control 的旧控件注释），只剩 /playerecho dev spawn；它的原型是一张表（ARCHETYPES，AC-DEV-5）。
 */
public final class DevTools {
    static final String SAVE_KEY = "devSettings";
    private DevTools() {}

    public static final String TOOL_NAME = "PlayerEcho 开发者工具";
    private static final String KEY = "pecho_dev";

    public record Archetype(String id, String label, java.util.function.Supplier<Item> icon, Position row) {}

    /** NULL 缺省领袖编制里家族以 _&lt;key&gt; 结尾的兵种 Bot */
    private static String nullTroop(String key) {
        for (String bot : io.github.noncontextual.playerecho.kits.FactionDefs.leader("null", null).troops())
            if (io.github.noncontextual.playerecho.kits.KitIds.family(bot).endsWith("_" + key)) return bot;
        throw new IllegalStateException("no NULL troop " + key);
    }

    public static final List<Archetype> ARCHETYPES = List.of(
            new Archetype("soldier", "NULL 士兵", () -> Items.NETHERITE_SWORD, Position.bot(nullTroop("soldier"), 1)),
            new Archetype("general", "NULL 将军", () -> Items.CROSSBOW, Position.bot(nullTroop("general"), 1)),
            new Archetype("commander", "NULL 指挥官", () -> Items.ELYTRA, Position.bot(nullTroop("commander"), 1)),
            new Archetype("slicee", "重锤手", () -> Items.MACE, Position.bot("preset:person:slicee.null", 1)));

    public static Archetype archetype(String id) {
        for (Archetype a : ARCHETYPES) if (a.id().equals(id)) return a;
        return null;
    }

    /** dev spawn 的难度选项：0 = 按当前难度，1..5 = 新兵 … 完全体（只对这一批，不改全局难度） */
    public static final String[] TIER_IDS = {"current", "recruit", "veteran", "elite", "ace", "perfect", "hacker"};

    static String tierLabel(int t) {
        return t == 0 ? Difficulty.current().label + "（当前）" : Difficulty.Preset.values()[t - 1].label;
    }

    public static Difficulty.Preset tierPreset(int t) {
        return t <= 0 ? null : Difficulty.Preset.values()[t - 1];
    }

    public static final int MAX_COUNT = 20;
    public static boolean itemDescriptions = true;

    /** 每名查看者的生成 / 分队偏好，随当前配置范围保存。 */
    public static final class Settings {
        public int kind;
        /** kit 列表的下标（Kits.list），−1 = 原型默认 */
        public int kit = -1;
        public int tier;
        public int count = 1;
        public boolean crosshair;
        /** 生成的 bot 进哪个队伍；null = 原来的规则（跟随者的队伍 / sr_army） */
        public String spawnTeam;
        /** 分配队伍那一行选中的队伍 */
        public String pickTeam;
    }

    static final Map<UUID, Settings> SETTINGS = new HashMap<>();

    public static void load(com.google.gson.JsonObject root) {
        SETTINGS.clear();
        TeamFriendlyFire.load(root);
        if(WorldState.server()!=null)TeamFriendlyFire.apply(WorldState.server().getScoreboard());
        itemDescriptions = true;
        DEV_ABILITIES.clear();
        JoinNotice.enabled = true;
        BotJoinLines.enabled = true;
        BotJoinLines.deathQuiet = false;
        BotJoinLines.clear();
        NullArmy.formation=Formation.FREE;
        Sight.seenHitboxes=true;
        var dev = root.get(SAVE_KEY) instanceof com.google.gson.JsonObject d ? d : null;
        ExplosionRules.load(dev);
        BossBlockRule.load(dev);
        if(!(root.get(SAVE_KEY) instanceof com.google.gson.JsonObject o))return;
        if(o.get("itemDescriptions") instanceof com.google.gson.JsonPrimitive p && p.isBoolean())itemDescriptions=p.getAsBoolean();
        if(o.get("seenbox") instanceof com.google.gson.JsonPrimitive p && p.isBoolean())Sight.seenHitboxes=p.getAsBoolean();
        if(o.get("joinNotice") instanceof com.google.gson.JsonPrimitive p && p.isBoolean())JoinNotice.enabled=p.getAsBoolean();
        if(o.get(QUIET_JOIN) instanceof com.google.gson.JsonPrimitive p && p.isBoolean())BotJoinLines.enabled=p.getAsBoolean();
        if(o.get(QUIET_DEATH) instanceof com.google.gson.JsonPrimitive p && p.isBoolean())BotJoinLines.deathQuiet=p.getAsBoolean();
        if(o.get("abilities") instanceof com.google.gson.JsonArray a)for(var e:a)if(e.isJsonPrimitive())DEV_ABILITIES.add(e.getAsString());
        if(o.get("players") instanceof com.google.gson.JsonObject players)for(var entry:players.entrySet())try {
            UUID id=UUID.fromString(entry.getKey());
            if(!entry.getValue().isJsonObject())throw new IllegalArgumentException("Expected player settings object");
            Settings d=new com.google.gson.Gson().fromJson(entry.getValue(),Settings.class);
            d.kind=Math.floorMod(d.kind,ARCHETYPES.size());d.count=Math.max(1,Math.min(MAX_COUNT,d.count));
            d.tier=Math.max(0,Math.min(TIER_IDS.length-1,d.tier));
            if(d.kit< -1 || WorldState.server()!=null && d.kit>=Kits.list(WorldState.server()).size())d.kit=-1;
            SETTINGS.put(id,d);
        }catch(RuntimeException invalid){ModLog.dataFailure(SAVE_KEY+".players."+entry.getKey(),invalid);}
    }

    public static void store(com.google.gson.JsonObject root) {
        var o=new com.google.gson.JsonObject();
        o.addProperty("itemDescriptions",itemDescriptions);
        TeamFriendlyFire.store(o);
        o.addProperty("formation",io.github.noncontextual.playerecho.unit.Formation.FREE.name());
        // debug / stats / lod 只在本次开服有效（S-T7）：不写
        o.addProperty("seenbox",Sight.seenHitboxes);
        ExplosionRules.store(o);
        BossBlockRule.store(o);
        o.addProperty("joinNotice",JoinNotice.enabled);
        o.addProperty(QUIET_JOIN,BotJoinLines.enabled);
        o.addProperty(QUIET_DEATH,BotJoinLines.deathQuiet);
        o.add("players",new com.google.gson.Gson().toJsonTree(SETTINGS));
        var abilities=new com.google.gson.JsonArray();
        for(String k:new java.util.TreeSet<>(DEV_ABILITIES))abilities.add(k);
        o.add("abilities",abilities);
        root.add(SAVE_KEY,o);
    }

    /** 存盘失败、内存改回之后把 devSettings 按内存重写（子键的 TeamFriendlyFire / ExplosionRules / BossBlockRule 都经这里，AG1128 R9 S-T6） */
    static void resync() {
        store(WorldState.root());
    }

    /** 开发者面板打开的阵营能力（时期数据 devAbilities 里列着的，FactionDefs.devGated）；存 devSettings.abilities */
    static final java.util.Set<String> DEV_ABILITIES = new java.util.HashSet<>();

    public static void clearRuntime() {
        SETTINGS.clear();
        DEV_ABILITIES.clear();
        TEAMS.clear();
        itemDescriptions = true;
        JoinNotice.enabled = true;
        BotJoinLines.enabled = true;
        BotJoinLines.deathQuiet = false;
        BotJoinLines.clear();
    }

    // QUIETJOIN1213
    static final String QUIET_JOIN = "quietBotJoin", QUIET_DEATH = "quietBotDeath";

    static String toggleQuietJoin() {
        boolean previous = BotJoinLines.enabled;
        if (!WorldState.saveEdit(SAVE_KEY, () -> BotJoinLines.enabled = !previous, () -> BotJoinLines.enabled = previous)) return "保存失败，简化 Bot 进服提示未切换";
        BotJoinLines.clear();
        return "简化 Bot 进服提示：" + (BotJoinLines.enabled ? "开" : "关");
    }

    static String toggleQuietDeath() {
        boolean previous = BotJoinLines.deathQuiet;
        if (!WorldState.saveEdit(SAVE_KEY, () -> BotJoinLines.deathQuiet = !previous, () -> BotJoinLines.deathQuiet = previous)) return "保存失败，简化 Bot 阵亡退出提示未切换";
        return "简化 Bot 阵亡退出提示：" + (BotJoinLines.deathQuiet ? "开" : "关");
    }

    public static boolean devAbility(String key) {
        return DEV_ABILITIES.contains(key);
    }

    static String toggleDevAbility(String key, String label) {
        boolean on = !DEV_ABILITIES.contains(key);
        if (!WorldState.saveEdit(SAVE_KEY, () -> setDevAbility(key, on), () -> setDevAbility(key, !on))) {
            return "保存失败，" + label + "未切换";
        }
        return label + "：" + (on ? "开" : "关");
    }

    private static void setDevAbility(String key, boolean on) {
        if (on) DEV_ABILITIES.add(key); else DEV_ABILITIES.remove(key);
    }

    static String toggleItemDescriptions(MinecraftServer server) {
        boolean previous = itemDescriptions;
        if (!WorldState.saveEdit(SAVE_KEY, () -> itemDescriptions = !previous, () -> itemDescriptions = previous)) {
            return "保存失败，道具说明未切换";
        }
        SpecialItemText.refreshOnline(server);
        return "道具说明：" + (itemDescriptions ? "开" : "关");
    }

    /** 上线时接管要多做的事（按 bot 名，小写）：进队伍（难度预设与 kit 在 spawnAt 时已定） */
    private static final Map<String, String> TEAMS = new HashMap<>();

    public static NullArmy.SpawnPreparation prepareSpawn(String name) {
        String team = TEAMS.remove(name.toLowerCase(Locale.ROOT));
        return new NullArmy.SpawnPreparation(Runnable::run, (server, player) -> {
            if (team == null) return;
            PlayerTeam target = server.getScoreboard().getPlayerTeam(team);
            if (target != null) server.getScoreboard().addPlayerToTeam(player.getScoreboardName(), target);
        });
    }

    public static String spawn(ServerPlayer viewer, Archetype a, int count, int tier, boolean crosshair, SoloBots.Options options) {
        String team = options.team();
        MinecraftServer server = viewer.level().getServer();
        ServerLevel w = viewer.level();
        Vec3 c = viewer.position();
        if (crosshair) {
            HitResult hit = viewer.pick(128, 0f, false);
            if (!(hit instanceof BlockHitResult bhr) || hit.getType() != HitResult.Type.BLOCK) return "准星 128 格内没有方块";
            c = Vec3.atBottomCenterOf(bhr.getBlockPos().relative(bhr.getDirection()));
        }
        if (team != null && server.getScoreboard().getPlayerTeam(team) == null) return "没有这个队伍：" + team;
        var army = io.github.noncontextual.playerecho.army.LeaderArmy.nul();
        String ref = options.player() == null ? a.row().bot() : options.player();
        if (ref == null) return "当前时期没有该兵种的默认 Bot";
        var player = BotSelection.select(viewer.getUUID(), options, null, ref);
        if (player.nick() != null && count > 1) return "固定名只能生成一人";
        count = Math.clamp(count, 1, MAX_COUNT);
        int side = (int) Math.ceil(Math.sqrt(count)), ok = 0, refused = 0;
        for (int i = 0; i < count; i++) {
            Vec3 pos = c.add((i % side - (side - 1) / 2.0) * 1.5, 0, (i / side - (side - 1) / 2.0) * 1.5);
            String name = BotSpawning.spawnAt(viewer, w, pos, a.row(), player, tierPreset(tier));
            if (name == null && io.github.noncontextual.playerecho.army.Players.entries(viewer.getUUID()).letters(player) && BotSpawning.commandersFull(server)) {
                refused = count - i;
                break;
            }
            if (name == null) continue;
            if (team != null) TEAMS.put(name.toLowerCase(Locale.ROOT), team);
            ok++;
        }
        return "生成 " + ok + " / " + count + " 名 " + a.label() + "（难度 " + tierLabel(tier) + "，kit " + (options.kit() == null ? "Bot 默认" : options.kit()) + "，队伍 "
                + (team == null ? "按军队默认：首领的队伍，否则你的队伍，否则军队自己的队伍" : team) + "）" + (refused > 0 ? "；拒绝 " + refused + " 名：" + CommanderLetters.FULL : "");
    }

    // ---------------- 队伍 ----------------

    static final ChatFormatting[] COLORS = {ChatFormatting.RED, ChatFormatting.BLUE, ChatFormatting.GREEN, ChatFormatting.YELLOW, ChatFormatting.LIGHT_PURPLE, ChatFormatting.AQUA, ChatFormatting.GOLD, ChatFormatting.DARK_GREEN};

    // ---------------- 物品 ----------------

    public static boolean isTool(ItemStack s) {
        CustomData data = s.get(DataComponents.CUSTOM_DATA);
        return data != null && data.copyTag().getBooleanOr(KEY, false);
    }

    public static ItemStack tool() {
        ItemStack t = new ItemStack(Items.BLAZE_ROD);
        t.set(DataComponents.CUSTOM_NAME, Component.literal(TOOL_NAME));
        t.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        CompoundTag nbt = new CompoundTag();
        nbt.putBoolean(KEY, true);
        t.set(DataComponents.CUSTOM_DATA, CustomData.of(nbt));
        SpecialItemText.devTool(t);
        return t;
    }

    public static void register() {
        Hooks.USE_ITEM.register(DevTools::onUseItem);
    }

    public static InteractionResult onUseItem(Player player, Level world, InteractionHand hand) {
        if (hand != InteractionHand.MAIN_HAND || !isTool(player.getItemInHand(hand))) return InteractionResult.PASS;
        if (world.isClientSide() || !(player instanceof ServerPlayer sp)) return InteractionResult.SUCCESS;
        if (!Perm.op(sp)) {
            LeaderNotify.actionBar(sp, "仅管理员可使用开发者工具");
            return InteractionResult.SUCCESS;
        }
        StrikePanel.openDev(sp);
        return InteractionResult.SUCCESS;
    }
}
