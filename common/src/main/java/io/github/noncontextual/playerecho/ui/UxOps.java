package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.GenerationDraft;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.deploy.StrikeLayouts;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.unit.UnitCap;
import io.github.noncontextual.playerecho.world.TargetKind;

import io.github.noncontextual.playerecho.world.MsptGuard;
import io.github.noncontextual.playerecho.brain.data.Difficulty;
import com.google.gson.JsonObject;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 易用性包的操作（面板与命令共用，返回给操作者看的消息）：打击设置存档槽、一键演示（design/ux_package_design.md §4–§5，0.8.0 part 9）。
 */
public final class UxOps {
    private UxOps() {}

    static final String RESTORE_CMD = "/playerecho demo restore";

    public static String togglePatrolParticles(ServerPlayer viewer) {
        if (!Tokens.carries(viewer, LeaderArmy.ROOT_KEYED)) return "需要有效首领信物";
        Boolean shown = UxSettings.togglePatrolParticles(viewer.getUUID());
        if (shown == null) return "保存失败，巡逻粒子未切换";
        return "巡逻粒子：" + (shown ? "开" : "关");
    }

    // ---------------- 存档槽 ----------------

    static String saveSlot(ServerPlayer p, int slot, String name) {
        if (slot < 1 || slot > UxSettings.SLOT_COUNT) return "槽号 1–" + UxSettings.SLOT_COUNT;
        if (!UxSettings.saveSlot(p.getUUID(), slot, name, System.currentTimeMillis(),
                UxSettings.snapshot(NullStrike.settings(p), NullArmy.formation, Difficulty.current()))) return "保存失败，槽 " + slot + " 未更改";
        return "已存到槽 " + slot + "：" + UxSettings.summary(UxSettings.slot(p.getUUID(), slot));
    }

    static String loadSlot(ServerPlayer p, int slot) {
        JsonObject snap = UxSettings.slot(p.getUUID(), slot);
        if (snap == null) return "槽 " + slot + " 是空的";
        MinecraftServer server = p.level().getServer();
        StrikeSettings s = UxSettings.settingsOf(snap, id -> server.getPlayerList().getPlayer(id) != null);
        boolean fellBack = s.kind == TargetKind.SELF && "PLAYER".equals(((JsonObject) snap.get("settings")).get("kind").getAsString());
        var formation = NullArmy.formation;
        var difficulty = Difficulty.current();
        if (!NullStrike.editSettings(p, s, List.of(UxSettings.KEY), () -> {
            NullArmy.formation = UxSettings.formationOf(snap, formation);
            Difficulty.set(UxSettings.difficultyOf(snap));
        }, () -> {
            NullArmy.formation = formation;
            Difficulty.set(difficulty);
        })) return "保存失败，槽 " + slot + " 未载入";
        return "已载入槽 " + slot + "：" + UxSettings.summary(snap) + (fellBack ? "（锁定的玩家不在线，目标改为你的位置）" : "");
    }

    static String listSlots(ServerPlayer p) {
        StringBuilder b = new StringBuilder("存档槽：");
        for (int i = 1; i <= UxSettings.SLOT_COUNT; i++) {
            JsonObject snap = UxSettings.slot(p.getUUID(), i);
            b.append(i > 1 ? "；" : "").append(i).append(" ").append(snap == null ? "空" : snap.get("name").getAsString() + "（" + UxSettings.summary(snap) + "）");
        }
        return b.toString();
    }

    // ---------------- 演示 ----------------

    /** 演示场景（AI 助手代定）：目标自己、圆形 1 门 1 层、士兵 6 将军 1 指挥官 0、不带重锤手、难度新兵、不改地形 */
    public static final int DEMO_UNITS = 7;
    static void clearRuntime() { demoBy = null; demoJob = null; demoDeployBy = -1; }

    private static UUID demoBy;
    private static StrikeJob demoJob;
    private static int demoDeployBy = -1;

    static StrikeSettings demoSettings() {
        StrikeSettings s = new StrikeSettings();
        s.kind = TargetKind.SELF;
        int circle = Arrays.asList(StrikeLayouts.SHAPES).indexOf("circle");
        s.shape = circle >= 0 ? circle : s.shape;
        s.gates = 1;
        s.layers = 1;
        s.placement = StrikeSettings.Placement.SURFACE;
        s.setCount(StagedBots.troopBot(LeaderArmy.ROOT_KEYED, "soldier"), 6);
        s.setCount(StagedBots.troopBot(LeaderArmy.ROOT_KEYED, "general"), 1);
        s.setCount(StagedBots.troopBot(LeaderArmy.ROOT_KEYED, "commander"), 0);
        s.clamp();
        return s;
    }

    /** 拒绝的原因；可以演示返回 null（不改任何设置） */
    static String demoBlocked() {
        if (MsptGuard.throttled()) return "服务器卡（MSPT 保护已暂停生成），先不演示";
        if (BotSpawning.regularRoom() < DEMO_UNITS) return "NULL 上限余量不足 " + DEMO_UNITS + " 名（上限 " + UnitCap.get() + "，在场 " + NullArmy.count() + "）";
        if (NullStrike.job != null) return "门已开着，先关门";
        return null;
    }

    static String demo(ServerPlayer p) {
        String no = demoBlocked();
        if (no != null) return no;
        var difficulty = Difficulty.current();
        JsonObject backup = UxSettings.snapshot(NullStrike.settings(p), NullArmy.formation, difficulty);
        captureTerrain(backup);
        boolean saved = NullStrike.editSettings(p, demoSettings(), List.of(UxSettings.DEMO, UxSettings.KEY, LeaderArmy.KEY), () -> {
            UxSettings.putBackup(p.getUUID(), backup);
            Difficulty.set(Difficulty.Preset.RECRUIT);
            LeaderArmy.nul().terrain = false;
            LeaderArmy.nul().squadTerrain.clear();
            LeaderArmy.nul().squadDig.clear();
            LeaderArmy.nul().squadPlace.clear();
        }, () -> {
            Difficulty.set(difficulty);
            restoreTerrain(backup);
        });
        if (!saved) return "保存失败，演示未启动";
        String open = NullStrike.start(p, LeaderArmy.nul(), List.of());
        demoJob = NullStrike.jobOf(LeaderArmy.nul());
        String staged = GenerationDraft.stage(p);
        demoBy = p.getUUID();
        demoDeployBy = p.level().getServer().getTickCount() + 400;
        p.displayClientMessage(Component.literal("[PlayerEcho] 演示结束后点这里恢复原设置：").withStyle(ChatFormatting.GRAY)
                .append(Component.literal("[恢复]").withStyle(st -> st.withColor(ChatFormatting.AQUA).withClickEvent(new ClickEvent.RunCommand(RESTORE_CMD)))), false);
        return "演示：" + open + "；" + staged + "；生成好就出兵（难度：新兵、不改地形）";
    }

    static String demoRestore(ServerPlayer p) {
        JsonObject b = UxSettings.backup(p.getUUID());
        if (b == null) return "没有演示前的备份";
        MinecraftServer server = p.level().getServer();
        var formation = NullArmy.formation;
        var difficulty = Difficulty.current();
        var terrain = new JsonObject();
        captureTerrain(terrain);
        StrikeSettings settings = UxSettings.settingsOf(b, id -> server.getPlayerList().getPlayer(id) != null);
        boolean saved = NullStrike.editSettings(p, settings, List.of(UxSettings.DEMO, UxSettings.KEY, LeaderArmy.KEY), () -> {
            NullArmy.formation = UxSettings.formationOf(b, formation);
            Difficulty.set(UxSettings.difficultyOf(b));
            restoreTerrain(b);
            UxSettings.clearBackup(p.getUUID());
        }, () -> {
            NullArmy.formation = formation;
            Difficulty.set(difficulty);
            restoreTerrain(terrain);
        });
        return saved ? "已恢复演示前的设置" : "保存失败，演示设置未恢复";
    }

    private static void captureTerrain(JsonObject root) {
        LeaderArmy army = LeaderArmy.nul();
        root.addProperty("terrain", army.terrain);
        terrainTables(army).forEach((key, table) -> {
            var values = new JsonObject();
            table.forEach((n, allowed) -> values.addProperty(String.valueOf(n), allowed));
            root.add(key, values);
        });
    }

    private static void restoreTerrain(JsonObject root) {
        LeaderArmy army = LeaderArmy.nul();
        if (root.has("terrain")) army.terrain = root.get("terrain").getAsBoolean();
        terrainTables(army).forEach((key, table) -> {
            if (key.equals(LeaderArmy.SQUAD_TERRAIN) && !root.has(key)) return;
            table.clear();
            table.putAll(LeaderArmy.readTerrainTable(root.get(key), key));
        });
    }

    private static Map<String, Map<Integer, Boolean>> terrainTables(LeaderArmy army) {
        return Map.of(LeaderArmy.SQUAD_TERRAIN, army.squadTerrain, LeaderArmy.SQUAD_DIG, army.squadDig, LeaderArmy.SQUAD_PLACE, army.squadPlace);
    }

    /** NullStrike.tick 调：演示的兵生成好、门空闲就出兵（最多等 400 tick） */
    static void tick(MinecraftServer server) {
        if (demoBy == null) return;
        if (server.getTickCount() > demoDeployBy || demoJob == null) {
            demoBy = null;
            demoJob = null;
            return;
        }
        if (NullStrike.readyToDeploy(demoJob) && StrikeJob.deployableCount(server, demoJob) >= DEMO_UNITS) {
            String msg = NullStrike.deploy(server, null, demoJob, LeaderArmy.nul());
            ServerPlayer p = server.getPlayerList().getPlayer(demoBy);
            if (p != null && msg != null) p.displayClientMessage(Component.literal("[PlayerEcho] 演示：" + msg).withStyle(ChatFormatting.GRAY), false);
            demoBy = null;
            demoJob = null;
        }
    }
}
