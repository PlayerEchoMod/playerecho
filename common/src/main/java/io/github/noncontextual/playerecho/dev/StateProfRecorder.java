package io.github.noncontextual.playerecho.dev;

import io.github.noncontextual.playerecho.input.InputSession;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.platform.Hooks;
import io.github.noncontextual.playerecho.bot.Bots;
import io.github.noncontextual.playerecho.brain.StateProf;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * 状态画像的文件与命令（docs/design/state_profile.md §2.4）：StateProf 一段收尾时写 &lt;bench 目录&gt;/stateprof_&lt;时间&gt;.csv 与同名 .json，
 * 日志打一行、给在线管理员发一行。写失败只记日志。CSV：#K 表头 + K 行（每个状态键；ns_nav 是 b.tick 期间的寻路，已含在各阶段里），
 * #T 表头 + T 行（每 WINDOW tick；run / skip / air 是窗口内的兵·tick 和，air = glide + airfight；nav_ns_mean = 每 tick 全部寻路，含 b.tick 之外的）
 */
public final class StateProfRecorder {
    private StateProfRecorder() {}

    private static MinecraftServer server;
    /** 最近写出的 CSV（GameTest 读）；没写过为 null */
    public static Path lastCsv;

    public static void register() {
        StateProf.sink = StateProfRecorder::write;
        StateProf.autoGate = () -> InputSession.debug;
        Hooks.STARTED.register(s -> server = s);
    }

    /** PlayerEcho 的 SERVER_STOPPED：在记的收尾写文件 */
    public static void serverStopped() {
        StateProf.serverStop();
        // 整 tick 画像（tick_profile.md）：auto 模式随上面状态画像的收尾已写；force 模式在这里写
        TickProf.serverStopped();
        server = null;
    }

    static String on() {
        return StateProf.manualOn() ? "[stateprof] on（手动，下一 tick 起记）" : "[stateprof] 已在记，改为手动（不再按阈值自动关）";
    }

    public static String off() {
        Path before = lastCsv;
        StateProf.Session s = StateProf.manualOff();
        if (s == null) return "[stateprof] 没在记";
        return "[stateprof] off，" + s.ticks() + " tick" + (lastCsv != before && lastCsv != null ? " -> " + lastCsv.getFileName() : "（写文件失败，见日志）");
    }

    public static String status() {
        StateProf.Session s = StateProf.current();
        if (s == null) return String.format(Locale.ROOT, "[stateprof] 关；自动门槛 Bot ≥ %d 且交战 ≥ %d 连续 %d tick（已连续 %d）%s", StateProf.MIN_UNITS,
                StateProf.MIN_FIGHTING, StateProf.ON_TICKS, StateProf.gateRun(), lastCsv == null ? "" : "；上一份 " + lastCsv.getFileName());
        return String.format(Locale.ROOT, "[stateprof] 在记（%s%s）：%d tick，%d 个状态键，Bot 数峰值 %d%s", s.startReason, StateProf.manual() ? "，手动" : "",
                s.ticks(), s.table.size(), s.unitsMax, StateProf.manual() ? "" : "；条件已连续不成立 " + StateProf.gateRun() + " / " + StateProf.OFF_TICKS + " tick");
    }

    private static void write(StateProf.Session s) {
        try {
            Path dir = BenchStats.dir();
            Files.createDirectories(dir);
            String base = "stateprof_" + BenchStats.stamp();
            Path csv = dir.resolve(base + ".csv");
            for (int i = 2; Files.exists(csv); i++) csv = dir.resolve(base + "_" + i + ".csv");
            Files.write(csv, csv(s), StandardCharsets.UTF_8);
            Path json = csv.resolveSibling(csv.getFileName().toString().replace(".csv", ".json"));
            Files.writeString(json, new GsonBuilder().setPrettyPrinting().create().toJson(summary(s)), StandardCharsets.UTF_8);
            lastCsv = csv;
            // 整 tick 画像同一段：tickprof_<同一时间戳>.csv / .json
            TickProf.stateProfWritten(csv);
            ModLog.LOG.info("[stateprof] wrote {}", csv.toAbsolutePath());
            // 群友 11-13「左下角一直提示 csv」、作者「记录文件只在开调试时写」：自动开记只在调试开着时（StateProf.autoGate）；
            // 聊天栏这一行也只在调试开着时发（手动开记、调试关着收尾的只进日志）
            if (InputSession.debug) notifyAdmins("[stateprof] wrote " + csv.getFileName());
        } catch (IOException | RuntimeException e) {
            ModLog.LOG.warn("[stateprof] write failed", e);
        }
    }

    private static void notifyAdmins(String msg) {
        MinecraftServer srv = server;
        if (srv == null) return;
        for (ServerPlayer p : srv.getPlayerList().getPlayers())
            if (!Bots.serverSide(p) && Perm.op(p)) p.displayClientMessage(Component.literal(msg), false);
    }

    private static String cell(String v) {
        return v.replace(',', ';');
    }

    static List<String> csv(StateProf.Session s) {
        StateProf.Table t = s.table;
        List<String> out = new ArrayList<>(t.size() + s.windows() + 4);
        out.add(String.format(Locale.ROOT, "# stateprof start=%d end=%d ticks=%d startReason=%s endReason=%s window=%d", s.firstTick, s.lastTick, s.ticks(),
                s.startReason, s.endReason, StateProf.WINDOW));
        StringBuilder h = new StringBuilder("#K");
        for (String d : StateProf.DIMS) h.append(',').append(d);
        h.append(",ticks,ns_total,ns_max,ns_nav");
        for (String st : StateProf.STAGES) h.append(",ns_").append(st);
        out.add(h.toString());
        for (int r : t.order(StateProf.Table.TOTAL)) {
            StringBuilder b = new StringBuilder("K");
            for (String d : StateProf.dims(t.key(r))) b.append(',').append(cell(d));
            for (int c = 0; c < StateProf.Table.W; c++) b.append(',').append(t.get(r, c));
            out.add(b.toString());
        }
        out.add("#T,tick,ticks,wall_ns_mean,wall_ns_max,units_max,run,skip,fight_mean,fight_max,air,air_max,nav_ns_mean");
        for (int w = 0; w < s.windows(); w++) {
            long n = s.series(w, StateProf.Session.T_N);
            out.add(String.format(Locale.ROOT, "T,%d,%d,%d,%d,%d,%d,%d,%.2f,%d,%d,%d,%d", s.series(w, StateProf.Session.T_TICK), n, s.series(w, StateProf.Session.T_WALL) / n,
                    s.series(w, StateProf.Session.T_WALL_MAX), s.series(w, StateProf.Session.T_UNITS_MAX), s.series(w, StateProf.Session.T_RUN),
                    s.series(w, StateProf.Session.T_SKIP), (double) s.series(w, StateProf.Session.T_FIGHT) / n, s.series(w, StateProf.Session.T_FIGHT_MAX),
                    s.series(w, StateProf.Session.T_AIR), s.series(w, StateProf.Session.T_AIR_MAX), s.series(w, StateProf.Session.T_NAV) / n));
        }
        return out;
    }

    public static JsonObject summary(StateProf.Session s) {
        JsonObject o = new JsonObject();
        o.addProperty("startTick", s.firstTick);
        o.addProperty("endTick", s.lastTick);
        o.addProperty("ticks", s.ticks());
        o.addProperty("seconds", (s.endMillis - s.startMillis) / 1000.0);
        o.addProperty("startReason", s.startReason);
        o.addProperty("endReason", s.endReason);
        o.addProperty("unitsMax", s.unitsMax);
        long[] w = s.wall();
        Arrays.sort(w);
        o.addProperty("brainTickUsP50", w.length == 0 ? 0 : pct(w, 0.50) / 1e3);
        o.addProperty("brainTickUsP95", w.length == 0 ? 0 : pct(w, 0.95) / 1e3);
        o.addProperty("brainTickUsMax", w.length == 0 ? 0 : w[w.length - 1] / 1e3);
        StateProf.Table t = s.table;
        long unitTicks = 0;
        for (int r = 0; r < t.size(); r++) unitTicks += t.get(r, StateProf.Table.TICKS);
        o.addProperty("unitTicks", unitTicks);
        o.addProperty("keys", t.size());
        o.add("topByUnitTicks", top(t, StateProf.Table.TICKS));
        o.add("topByTotalNs", top(t, StateProf.Table.TOTAL));
        return o;
    }

    private static JsonArray top(StateProf.Table t, int col) {
        JsonArray a = new JsonArray();
        Integer[] order = t.order(col);
        for (int i = 0; i < Math.min(10, order.length); i++) {
            int r = order[i];
            JsonObject k = new JsonObject();
            String[] d = StateProf.dims(t.key(r));
            for (int j = 0; j < d.length; j++) k.addProperty(StateProf.DIMS[j], d[j]);
            k.addProperty("ticks", t.get(r, StateProf.Table.TICKS));
            k.addProperty("totalMs", t.get(r, StateProf.Table.TOTAL) / 1e6);
            a.add(k);
        }
        return a;
    }

    private static long pct(long[] sorted, double q) {
        int i = (int) Math.ceil(q * sorted.length) - 1;
        return sorted[Math.max(0, Math.min(sorted.length - 1, i))];
    }
}
