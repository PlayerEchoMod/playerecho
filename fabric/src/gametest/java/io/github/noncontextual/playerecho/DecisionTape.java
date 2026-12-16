package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.SoldierHost;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.Brain;
import io.github.noncontextual.playerecho.brain.BrainSystem;
import io.github.noncontextual.playerecho.brain.core.CommandLayer;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * 决策记录：每 tick、每名兵在本兵决策结束时一行（leader_commands §7）。字段：tick｜兵（生成顺序 名字）｜目标（首次出现顺序，无 −1）与类型｜
 * 获取来源｜Mode｜Order（dest 三坐标 double 原始位、move、sprint、exact）｜输入（前后、左右、跳、潜行、疾跑、动作队列、选格、yaw / pitch float 原始位）｜
 * 当前的招｜本 tick 抽随机数次数。golden 在 fabric/src/gametest/resources/golden（build.gradle 传 playerecho.golden.dir）
 */
final class DecisionTape {
    final List<String> lines = new ArrayList<>();
    private final Map<UUID, Integer> units = new LinkedHashMap<>(), ents = new HashMap<>();
    private final MinecraftServer server;
    private long t0 = -1;

    DecisionTape(MinecraftServer server) {
        this.server = server;
    }

    void start() {
        BrainSystem.recorder = this::record;
    }

    void stop() {
        if (BrainSystem.recorder != null) BrainSystem.recorder = null;
    }

    /** 第一名兵第一次决策的 tick 起算的相对 tick；还没开始为 −1 */
    long elapsed() {
        return t0 < 0 ? -1 : server.getTickCount() - t0;
    }

    private void record(Brain b, long draws) {
        if (!(b.host() instanceof SoldierHost.Soldier s)) return;
        BotUnit u = s.unit();
        ServerPlayer p = server.getPlayerList().getPlayer(u.id);
        if (p == null) return;
        long now = server.getTickCount();
        if (t0 < 0) t0 = now;
        int uid = units.computeIfAbsent(u.id, k -> units.size());
        LivingEntity t = u.target;
        String tgt = t == null ? "-1 -" : ents.computeIfAbsent(t.getUUID(), k -> ents.size()) + " " + BuiltInRegistries.ENTITY_TYPE.getKey(t.getType());
        String src = t == null ? "-" : u.targeting.source().name();
        CommandLayer.Order o = BrainProbe.of(u).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class);
        String ord = o == null ? "null" : o.mode() + " " + vec(o.dest()) + " " + o.move() + " " + o.sprint() + " " + o.exact();
        BotInput in = BotInput.of(p);
        BotInput.Frame f = in.frame();
        StringBuilder acts = new StringBuilder();
        for (BotInput.Action a : in.actionsSince(0)) acts.append(a.kind().ordinal());
        lines.add(String.format(Locale.ROOT, "%d %d %s %s %s %s %d %d %b %b %b %s %d %08x %08x %s %d",
                now - t0, uid, p.getName().getString(), tgt, src, ord, f.forward(), f.strafe(), f.jump(), f.sneak(), f.sprint(),
                acts.length() == 0 ? "_" : acts, f.select(), Float.floatToRawIntBits(f.yaw()), Float.floatToRawIntBits(f.pitch()), b.winner(), draws));
    }

    private static String vec(Vec3 v) {
        return v == null ? "null" : Long.toHexString(Double.doubleToRawLongBits(v.x())) + "," + Long.toHexString(Double.doubleToRawLongBits(v.y()))
                + "," + Long.toHexString(Double.doubleToRawLongBits(v.z()));
    }

    static Path dir() {
        String d = System.getProperty("playerecho.golden.dir");
        return d == null ? null : Path.of(d);
    }

    static boolean recordMode() {
        return Boolean.getBoolean("playerecho.golden.record");
    }

    static void write(Path file, List<String> lines) throws IOException {
        Files.createDirectories(file.getParent());
        try (Writer w = new OutputStreamWriter(new GZIPOutputStream(Files.newOutputStream(file)), StandardCharsets.UTF_8)) {
            for (String l : lines) w.write(l + "\n");
        }
    }

    static List<String> read(Path file) throws IOException {
        List<String> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(file)), StandardCharsets.UTF_8))) {
            for (String l; (l = r.readLine()) != null; ) out.add(l);
        }
        return out;
    }

    private static final String[] FIELDS = {"tick", "unit", "name", "target", "type", "source", "mode", "dest", "move", "sprint", "exact", "forward",
            "strafe", "jump", "sneak", "sprintKey", "actions", "select", "yaw", "pitch", "skill", "draws"};

    /** 逐行逐字段比较；全等返回 null，否则第一处差异的描述 */
    static String diff(List<String> want, List<String> got) {
        int n = Math.min(want.size(), got.size());
        for (int i = 0; i < n; i++) {
            if (want.get(i).equals(got.get(i))) continue;
            String[] a = want.get(i).split(" "), b = got.get(i).split(" ");
            StringBuilder sb = new StringBuilder("line " + (i + 1) + ":");
            for (int k = 0; k < Math.max(a.length, b.length); k++) {
                String x = k < a.length ? a[k] : "∅", y = k < b.length ? b[k] : "∅";
                if (!x.equals(y)) sb.append(' ').append(k < FIELDS.length ? FIELDS[k] : "f" + k).append(' ').append(x).append(" -> ").append(y);
            }
            return sb.append(" | want ").append(want.get(i)).append(" | got ").append(got.get(i)).toString();
        }
        return want.size() == got.size() ? null : "length " + want.size() + " -> " + got.size();
    }
}
