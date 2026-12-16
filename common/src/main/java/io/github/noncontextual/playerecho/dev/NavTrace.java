package io.github.noncontextual.playerecho.dev;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.move.Navigator;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import net.minecraft.server.level.ServerPlayer;

/**
 * 寻路逐兵追查（TODO 4zbi，docs/design/nav_backoff.md §1）：-Dplayerecho.navTrace=&lt;文件&gt; 时每次搜索起 / 结束、采用、作废、跟路要求重找，
 * 以及每名兵每 20 tick 一行位置快照，写成空格分隔的行（tools/perf/nav_trace.py 读）。只读现有状态，不改行为；没设属性时每个入口只判一次常量
 */
public final class NavTrace {
    public static final String FILE = SwitchRegistry.property("playerecho.navTrace");
    public static final boolean ON = FILE != null && !FILE.isBlank();
    /** 快照里量距离的首领（玩家名）；场景包的首领叫 FollowLead */
    private static final String LEADER = SwitchRegistry.property("playerecho.navTraceLeader", "FollowLead");
    private static BufferedWriter out;
    private static boolean failed;
    private static int flushedAt;

    private NavTrace() {}

    public static Navigator.Trace observer() {
        return new Navigator.Trace() {
            @Override public boolean enabled() { return ON; }

            @Override public void event(ServerPlayer player, int now, String event) {
                NavTrace.event(player, now, event);
            }

            @Override public void start(ServerPlayer player, PathSearch search, String why, int x, int y, int z, int now, String context) {
                NavTrace.start(player, search, why, x, y, z, now, context);
            }

            @Override public void end(ServerPlayer player, PathSearch search, int now) {
                NavTrace.end(player, search, now);
            }

            @Override public void snapshot(ServerPlayer player, int now, String navigation) {
                snap(player, now, navigation);
            }
        };
    }

    static void start(ServerPlayer p, PathSearch s, String why, int sx, int sy, int sz, int now) {
        start(p, s, why, sx, sy, sz, now, null);
    }

    /** ctx：起搜索时的情境（combat_nav.md §1：兵种、需要、主技能、目标状态、腾空 / 滑翔），接在 ph 之后，`|` 分隔 */
    static void start(ServerPlayer p, PathSearch s, String why, int sx, int sy, int sz, int now, String ctx) {
        if (!ON || s == null) return;
        PathSearch.Goal g = s.goal();
        line(now, p, "S " + why + " " + sx + "," + sy + "," + sz + " " + g.x() + "," + g.y() + "," + g.z() + "r" + g.radius() + " ph" + (s.edits() ? 2 : 1)
                + (ctx == null ? "" : " | " + ctx));
    }

    static void end(ServerPlayer p, PathSearch s, int now) {
        if (!ON || s == null) return;
        Path path = s.path();
        int edits = 0, placed = 0;
        for (Path.Step st : path.steps()) if (st.edits() != null) {
            edits += st.edits().length;
            placed += io.github.noncontextual.playerecho.brain.control.nav.Moves.placed(st.kind(), st.edits());
        }
        line(now, p, "E " + s.status() + " " + s.expanded() + " " + path.size() + " " + (path.complete() ? "complete" : "incomplete") + " edits=" + edits + " places=" + placed
                + " last=" + path.last().x() + "," + path.last().y() + "," + path.last().z() + " ph" + (s.edits() ? 2 : 1));
    }

    public static void event(ServerPlayer p, int now, String what) {
        if (ON) line(now, p, what);
    }

    /** 每名兵约每 20 tick：位置、身上方块数、目的地、离首领多远、路的类型与进度、原地等 / 排队 */
    public static void snap(ServerPlayer p, int now, String nav) {
        if (!ON) return;
        ServerPlayer lead = p.level().getServer().getPlayerList().getPlayerByName(LEADER);
        String d = "-";
        if (lead != null) d = String.format(java.util.Locale.ROOT, "%.1f/%.1f", lead.position().distanceTo(p.position()),
                Math.hypot(lead.getX() - p.getX(), lead.getZ() - p.getZ()));
        line(now, p, String.format(java.util.Locale.ROOT, "P %.2f,%.2f,%.2f blocks=%d lead=%s og=%b %s", p.getX(), p.getY(), p.getZ(), io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.blockCount(p), d, p.onGround(), nav));
    }

    /** -Dplayerecho.navTraceEvery=N（默认 1 = 全部兵）：只记名字散列 mod N == 0 的兵（人多时抽样；按名字定，各跑同一批） */
    private static final int EVERY = Math.max(1, Integer.getInteger("playerecho.navTraceEvery", 1));

    private static void line(int now, ServerPlayer p, String s) {
        if (failed) return;
        if (EVERY > 1 && Math.floorMod(p.getName().getString().hashCode(), EVERY) != 0) return;
        try {
            if (out == null) {
                java.nio.file.Path f = java.nio.file.Path.of(FILE);
                if (f.getParent() != null) Files.createDirectories(f.getParent());
                out = Files.newBufferedWriter(f, StandardCharsets.UTF_8);
                Runtime.getRuntime().addShutdownHook(new Thread(NavTrace::close, "nav-trace-close"));
            }
            out.write(Integer.toString(now));
            out.write(' ');
            out.write(p.getName().getString());
            out.write(' ');
            out.write(s);
            out.newLine();
            if (now - flushedAt >= 100) {
                flushedAt = now;
                out.flush();
            }
        } catch (IOException e) {
            failed = true;
            ModLog.LOG.warn("[nav] trace write failed, trace off: {}", e.toString());
        }
    }

    public static synchronized void close() {
        try {
            if (out != null) out.flush();
        } catch (IOException ignored) {
        }
    }
}
