package io.github.noncontextual.playerecho.world;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import com.google.gson.JsonObject;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.gamerules.GameRules;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Spoke-Atmosphere 数据包的 mod 收编（作者 10-27：两个数据包全打包到模组里）：
 * 环境配色（深蓝天空 / 灰蓝远雾 / 冷色天光）本体 data/spoke/timeline/night_palette.json 常驻（时间线是世界加载时读一次的注册表，运行中启用的数据包读不进来）；让它在主世界生效的标签 tags/timeline/in_overworld 放在内置数据包 {@link #PACK}（resourcepacks/spoke_palette，默认不启用，标签能随 datapack enable / disable 重载）；
 * 0.8.5.1 作者「关的时候应该完全不修改光效和天气」：配色只在开时启用，关时停用，原版光效与天气一点不动。
 * 11-05 作者实测：配色时间线随数据包启停，但客户端只在进世界时读，运行中开关要重进世界才生效（提示文字写明）。
 * 11-07 玩家「关了重进也没用」：启停数据包是异步重载，生效前退出存档 level.dat 仍记着启用；原来开服第一 tick 才补停用，
 * 而客户端在第一 tick 之后就连上来、拿到的还是带配色的标签。现在开服时（SERVER_STARTED，客户端连上之前）按开关对齐并等重载生效；
 * 运行中开关在上一次重载生效后再按当时的开关对齐一次（快速连点不会留下与开关相反的数据包状态）。
 * 时间 / 天气锁逻辑照抄数据包 on / off / maintain：
 * 开 = 记下当前 time（day*24000+daytime）和目标时间（day*24000+18000），gamerule advance_time / advance_weather false，
 *      之后每秒 time set 目标 + weather clear；
 * 关 = 恢复记录的时间，时间 / 天气循环恢复开（默认值；数据包原版은记录原 gamerule，实际世界这两个本来就是开）。
 * 状态 per-world 存 WorldState（原来在数据包 storage spoke:state）。
 */
public final class SpokeNight {
    private static final String KEY = "atmosphere";
    /** 内置数据包（平台入口注册，新世界默认不启用）：目录 resourcepacks/&lt;PACK_NAME&gt;；id 两个加载器格式不同（neoforge_port_p3_multiloader §4.6） */
    public static final String PACK_NAME = "spoke_palette";
    public static final String PACK = io.github.noncontextual.playerecho.platform.Platform.I.builtinPackId(PACK_NAME);

    /** 没存过的世界不开（编译期常量：开发者面板读它不触发本类初始化） */
    public static final boolean DEFAULT_ACTIVE = false;
    static boolean active = DEFAULT_ACTIVE;
    /** 进行中的配色包重载：生效前 getEnabledIds 还是旧的；生效时按当时的开关再对齐一次 */
    static CompletableFuture<Void> pending;
    /** save：原来的 time（day*24000+daytime）与两个 gamerule 的原值 */
    private static int savedTime, advanceTime, advanceWeather;
    /** save：目标时间（day*24000+18000） */
    private static int target;

    public static synchronized void clearRuntime() {
        pending = null;
        active = DEFAULT_ACTIVE;
        savedTime = target = advanceTime = advanceWeather = 0;
    }

    public static synchronized void load(JsonObject root) {
        pending = null;
        JsonObject o = root.getAsJsonObject(KEY);
        if (o == null) { active = DEFAULT_ACTIVE; return; }
        active = o.get("active").getAsBoolean();
        savedTime = o.get("time").getAsInt();
        target = o.get("target").getAsInt();
        advanceTime = o.has("advanceTime") ? o.get("advanceTime").getAsInt() : 0;
        advanceWeather = o.has("advanceWeather") ? o.get("advanceWeather").getAsInt() : 0;
    }

    public static synchronized void store(JsonObject root) {
        JsonObject o = new JsonObject();
        o.addProperty("active", active);
        o.addProperty("time", savedTime);
        o.addProperty("target", target);
        o.addProperty("advanceTime", advanceTime);
        o.addProperty("advanceWeather", advanceWeather);
        root.add(KEY, o);
    }

    public static boolean on() {
        return active;
    }

    public static synchronized String toggle(MinecraftServer server) {
        return active ? off(server,true) : start(server,true);
    }

    private static String start(MinecraftServer server,boolean save) {
        ServerLevel w = server.overworld();
        if (!active) {
            // save.mcfunction：记原 gamerule + time = day*24000+daytime，target = day*24000+18000
            var rules = w.getGameRules();
            advanceTime = rules.get(GameRules.ADVANCE_TIME) ? 1 : 0;
            advanceWeather = rules.get(GameRules.ADVANCE_WEATHER) ? 1 : 0;
            // time query day / daytime 都按时刻（timeOfDay，含已过的天数）算；用游戏总时长 getTime 当天数会把天数算两遍
            long tod = w.getDayTime(), day = tod / 24000L;
            savedTime = (int) Math.min((long) Integer.MAX_VALUE, tod);
            target = (int) Math.min((long) Integer.MAX_VALUE, day * 24000L + 18000L);
        }
        active = true;
        var rules = w.getGameRules();
        rules.set(GameRules.ADVANCE_TIME, false, server);
        rules.set(GameRules.ADVANCE_WEATHER, false, server);
        cmd(server, "time set " + target);
        cmd(server, "weather clear");
        palette(server);
        if(save)WorldState.save();
        return "已固定晴朗午夜（时间与天气已锁定；深蓝天空配色需重进世界后生效）";
    }

    private static String off(MinecraftServer server,boolean save) {
        if (!active) return "当前未开启";
        active = false;
        cmd(server, "time set " + savedTime);
        var rules = server.overworld().getGameRules();
        rules.set(GameRules.ADVANCE_TIME, advanceTime != 0, server);
        rules.set(GameRules.ADVANCE_WEATHER, advanceWeather != 0, server);
        palette(server);
        if(save)WorldState.save();
        return "已关闭：时间与天气循环已恢复；天空配色需重进世界后还原为原版";
    }

    public static synchronized void applyConfiguration(JsonObject root,MinecraftServer server) {
        if(!root.has("configurationAtmosphere") || server==null)return;
        boolean wanted=root.remove("configurationAtmosphere").getAsBoolean();
        if(wanted!=active) {
            if(wanted)start(server,false);else off(server,false);
            store(root);
        }
    }

    /**
     * 开服（SERVER_STARTED，第一 tick 之前；单人存档的客户端要等第一 tick 跑完才连上来）：配色包按开关对齐，并等重载生效再返回，
     * 这样进世界时拿到的时间线标签就是开关对应的状态（AC-ATM-4）。存档里记的数据包状态与开关不一致时记一行日志。
     */
    public static synchronized void alignAtStart(MinecraftServer server) {
        boolean enabled = enabled(server);
        if (pending == null && enabled != active)
            ModLog.LOG.info("[spoke] 存档里配色数据包 {} 为{}，光效开关为{}，开服时已{}", PACK,
                    enabled ? "启用" : "停用", active ? "开" : "关", active ? "启用" : "停用");
        palette(server);
        long deadline = System.nanoTime() + 60_000_000_000L;
        server.managedBlock(() -> pending == null || System.nanoTime() > deadline);
        if (pending != null) ModLog.LOG.warn("[spoke] 配色数据包重载 60 秒未完成，进世界后可能仍是{}配色", enabled ? "深蓝" : "原版");
    }

    /** 维持：每 20 tick（1s）把时间钉回目标、天气清空（maintain.mcfunction） */
    public static void maintain(MinecraftServer server) {
        if (!active || server.getTickCount() % 20 != 0) return;
        cmd(server, "time set " + target);
        cmd(server, "weather clear");
    }

    public static boolean enabled(MinecraftServer server) {
        return server.getPackRepository().getSelectedIds().contains(PACK);
    }

    /** 与 datapack enable / disable 同一条路（reloadResources），但记下重载，生效后按那时的开关再对齐 */
    private static void palette(MinecraftServer server) {
        if (pending != null || enabled(server) == active) return;
        List<String> ids = new ArrayList<>(server.getPackRepository().getSelectedIds());
        if (active) ids.add(PACK); else ids.remove(PACK);
        CompletableFuture<Void> f = server.reloadResources(ids);
        pending = f;
        f.whenCompleteAsync((v, e) -> {
            synchronized (SpokeNight.class) {
                if (pending != f) return;
                pending = null;
                if (e != null) ModLog.LOG.error("[spoke] 配色数据包{}失败", active ? "启用" : "停用", e);
                else palette(server);
            }
        }, server);
    }

    private static void cmd(MinecraftServer server, String c) {
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), c);
    }

    private SpokeNight() {}
}
