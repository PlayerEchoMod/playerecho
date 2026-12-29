package io.github.noncontextual.playerecho.dev;

import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.brain.BrainSystem;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.platform.Hooks;
import io.github.noncontextual.playerecho.platform.Platform;
import io.github.noncontextual.playerecho.unit.BotUnit;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class BotTrace {
    private static final long CAP = 200L * 1024 * 1024;
    private static final DateTimeFormatter FILE = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private static BufferedOutputStream out;
    private static long bytes;
    private static final Set<UUID> seen = new HashSet<>();
    private static final Map<UUID, Trace> online = new HashMap<>();

    private BotTrace() {}

    public static void install() {
        Hooks.STARTED.register(BotTrace::open);
        Hooks.TICK_END.register(Hooks.Phase.LAST, BotTrace::tick);
    }

    private static void open(MinecraftServer server) {
        if ("false".equalsIgnoreCase(SwitchRegistry.property("playerecho.botTrace"))) return;
        var now = LocalDateTime.now();
        var dir = Platform.I.gameDir().resolve("playerecho/trace");
        try {
            Files.createDirectories(dir);
            out = new BufferedOutputStream(Files.newOutputStream(dir.resolve(FILE.format(now) + ".jsonl"), StandardOpenOption.CREATE_NEW));
            bytes = 0;
            JsonObject row = new JsonObject();
            row.addProperty("k", "open");
            row.addProperty("g", server.overworld().getGameTime());
            row.addProperty("st", server.getTickCount());
            row.addProperty("wall", now.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME));
            row.addProperty("level", server.getWorldData().getLevelName());
            write(row);
        } catch (IOException e) {
            failed(e);
        }
    }

    private record State(String need, String skill, String sit, int target, Item main, Item use, int slot) {
        void writeTo(ServerPlayer p, BotUnit u) {
            JsonObject row = row(p, "state");
            row.addProperty("need", need);
            row.addProperty("skill", skill == null ? "-" : skill);
            row.addProperty("sit", sit);
            row.addProperty("tgt", target);
            row.addProperty("main", BuiltInRegistries.ITEM.getKey(main).toString());
            row.addProperty("use", use == null ? "-" : BuiltInRegistries.ITEM.getKey(use).toString());
            row.addProperty("sel", slot);
            // 估的，不是读的：和 duel-frames 记下的真实血量对着看估得准不准
            var seen = target < 0 ? null : u.seen();
            if (seen != null) row.addProperty("foe", Math.round(seen.foeEhp * 10) / 10.0);
            write(row);
        }
    }

    private static final class Trace {
        State last;
        int tick;

        void sample(ServerPlayer p, BotUnit u, int now) {
            tick = now;
            var why = BrainSystem.why(p.getUUID());
            // need 后面的处境标签变得勤，进比较会把轨迹写爆；同 SelfPlayTrace 只留需要本身
            State state = new State(why == null ? "-" : why.need().replaceFirst("\\[.*$", ""), why == null ? null : why.winner(),
                    why == null ? "-" : why.situation(), why == null ? -1 : why.targetId(), p.getMainHandItem().getItem(),
                    p.isUsingItem() ? p.getUseItem().getItem() : null, p.getInventory().getSelectedSlot());
            if (!state.equals(last)) {
                state.writeTo(p, u);
                last = state;
            }
        }
    }

    private static JsonObject row(ServerPlayer p, String kind) {
        JsonObject row = new JsonObject();
        row.addProperty("g", p.level().getGameTime());
        row.addProperty("bot", p.getScoreboardName());
        row.addProperty("k", kind);
        return row;
    }

    private static Trace trace(ServerPlayer p, BotUnit u) {
        UUID id = p.getUUID();
        Trace trace = online.get(id);
        if (trace != null) return trace;
        trace = new Trace();
        online.put(id, trace);
        if (out != null && seen.add(id)) {
            LeaderArmy army = u.standalone() ? null : LeaderArmy.ofUnit(u);
            JsonObject row = row(p, "unit");
            row.addProperty("uuid", p.getStringUUID());
            row.addProperty("army", u.standalone() ? "solo" : army == null ? "?" : army.faction);
            row.addProperty("botKey", u.spec.bot());
            row.addProperty("kit", u.equipment.kitClass());
            write(row);
        }
        return trace;
    }

    public static void note(ServerPlayer p, String tag, String msg) {
        // 开了 brainThreads 时技能在工作线程上跑；这里的表和文件只许服务器线程碰
        if (out == null || !p.level().getServer().isSameThread()) return;
        BotUnit u = NullArmy.unitOf(p);
        if (u == null) return;
        trace(p, u);
        JsonObject row = row(p, "note");
        row.addProperty("tag", tag);
        row.addProperty("msg", msg);
        write(row);
    }

    private static void tick(MinecraftServer server) {
        if (out == null) return;
        int now = server.getTickCount();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            BotUnit u = NullArmy.unitOf(p);
            if (u != null) trace(p, u).sample(p, u, now);
        }
        online.values().removeIf(t -> t.tick != now);
        if (now % 20 == 0) {
            try {
                out.flush();
            } catch (IOException e) {
                failed(e);
            }
        }
    }

    private static void write(JsonObject row) {
        try {
            byte[] line = (row + "\n").getBytes(StandardCharsets.UTF_8);
            out.write(line);
            bytes += line.length;
            if (bytes > CAP) {
                out.write("{\"k\":\"cap\"}\n".getBytes(StandardCharsets.UTF_8));
                stopWriting();
                ModLog.LOG.warn("[botTrace] 轨迹超过 200 MB，本次开服停止写入");
            }
        } catch (IOException e) {
            failed(e);
        }
    }

    private static void stopWriting() throws IOException {
        var file = out;
        out = null;
        if (file != null) file.close();
    }

    private static void failed(IOException e) {
        try {
            stopWriting();
        } catch (IOException close) {
            e.addSuppressed(close);
        }
        ModLog.LOG.warn("[botTrace] 轨迹写入失败，本次开服停止写入", e);
    }

    public static void close() {
        try {
            stopWriting();
        } catch (IOException e) {
            failed(e);
        }
        seen.clear();
        online.clear();
    }
}
