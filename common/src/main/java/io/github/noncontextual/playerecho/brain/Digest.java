package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import org.slf4j.Logger;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 确定性摘要（docs/design/determinism.md §3）：-Dplayerecho.digest=&lt;文件&gt; 时每名兵每次决策后写一行，
 * 比较两次运行用 tools/replay/diverge.py，报第一个分歧的 tick、兵和字段。只读现有状态，不改行为；关着时每兵一次静态判断。
 * <pre>
 * D 绝对tick 相对tick 名字#n | 大脑部分 | 宿主部分     一名兵一次决策
 * P 绝对tick 相对tick 名字#n 标签 值                    探针：决策中途的中间量（候选顺序、快照内容……），二分分歧 tick 用
 * O 绝对tick 名字#n 名字#n …                           本 tick 各兵的决策顺序
 * I 绝对tick 相对tick 名字#n h|t …                       输入层：这一 tick 最终送进原版的输入（h = playerTick 头：键、移动输入、朝向、选格、
 *                                                       动作结果、推出；t = 尾：移动包结算后的位置、摔落距离、着地）。只写文件，不进内存捕获
 * </pre>
 * 名字#n = 这个名字第 n 次登记的大脑；相对 tick 从这个大脑第一次决策起算。capture() 另把 D / P 行按兵留在内存里（determinism_* GameTest 比较同一 JVM 里的两局）。
 * 只在服务端主线程上调用。
 */
public final class Digest {
    private static final Logger LOG = io.github.noncontextual.playerecho.brain.core.ModLog.LOG;
    public static final String FILE = SwitchRegistry.property("playerecho.digest");
    private static final boolean FILE_ON = FILE != null && !FILE.isBlank();
    /** 文件或内存捕获任一开着；调用方先判它再拼字符串 */
    public static volatile boolean on = FILE_ON;
    private static BufferedWriter out;
    private static boolean failed;
    private static Map<String, List<String>> captured;

    private static final class Unit {
        final String name, plain;
        final long first;

        Unit(String name, String plain, long first) {
            this.name = name;
            this.plain = plain;
            this.first = first;
        }
    }

    /** 只按大脑对象查找，不遍历 */
    private static final Map<Object, Unit> UNITS = new IdentityHashMap<>();
    /** 只按名字查找，不遍历 */
    private static final Map<String, Integer> SESSIONS = new HashMap<>();
    /** 名字 → 这个名字最近登记的大脑（输入层按玩家名找）；只按名字查找，不遍历 */
    private static final Map<String, Unit> BY_NAME = new HashMap<>();
    private static Unit cur;
    private static long curTick;
    private static final StringBuilder order = new StringBuilder();

    private Digest() {}

    static void clearRuntime() {
        stopCapture();
        UNITS.clear();
        BY_NAME.clear();
        cur = null;
        curTick = 0;
        order.setLength(0);
        flush();
    }

    /** 本 tick 开始给 brain（名字 name）决策；之后的 probe 记在它名下 */
    public static void enter(Object brain, String name, long tick) {
        Unit u = UNITS.get(brain);
        if (u == null) {
            int n = SESSIONS.merge(name, 1, Integer::sum);
            UNITS.put(brain, u = new Unit(name + "#" + n, name, tick));
            BY_NAME.put(name, u);
        }
        cur = u;
        curTick = tick;
        order.append(' ').append(u.name);
    }

    static void resume(Object brain, long tick) {
        cur = UNITS.get(brain);
        curTick = tick;
    }

    /** 当前兵这次决策的结果行 */
    public static void decision(String brainPart, String hostPart) {
        if (cur == null) return;
        emit('D', cur, brainPart + " | " + hostPart, " | ");
    }

    /** 输入层（tick_profile.md §15 B）：兵 name 这一 tick 最终送进原版的输入；还没决策过的兵不写 */
    public static void input(String name, long tick, String body) {
        if (!FILE_ON) return;
        Unit u = BY_NAME.get(name);
        if (u != null) write("I " + tick + " " + (tick - u.first) + " " + u.name + " " + body);
    }

    /** 当前兵决策完 */
    public static void exit() {
        cur = null;
    }

    /** 探针：当前兵（没有为 "-"）此刻的中间量；值里不要有换行 */
    public static void probe(String tag, Object value) {
        if (!on) return;
        String v = tag + " " + value;
        if (cur == null) write("P " + curTick + " - - " + v);
        else emit('P', cur, v, " ");
    }

    /** 本服务端 tick 的兵都跑完：写决策顺序行 */
    public static void endTick(long tick) {
        if (order.isEmpty()) return;
        write("O " + tick + order);
        order.setLength(0);
    }

    /** 大脑注销：之后这个对象不会再写 */
    public static void forget(Object brain) {
        UNITS.remove(brain);
    }

    /** GameTest：开始在内存里按兵名（不带 #n）留 D / P 行（不含绝对 tick），之后新登记的大脑才记；文件照常写 */
    public static void capture() {
        captured = new LinkedHashMap<>();
        on = true;
    }

    /** 停止内存捕获并返回 兵名 → 按序的「相对tick 内容」行 */
    public static Map<String, List<String>> stopCapture() {
        Map<String, List<String>> r = captured == null ? Map.of() : captured;
        captured = null;
        on = FILE_ON;
        return r;
    }

    private static void emit(char kind, Unit u, String body, String sep) {
        long rel = curTick - u.first;
        if (captured != null) captured.computeIfAbsent(u.plain, k -> new ArrayList<>()).add(kind + " " + rel + " " + body);
        if (FILE_ON) write(kind + " " + curTick + " " + rel + " " + u.name + sep + body);
    }

    private static void write(String line) {
        if (!FILE_ON || failed) return;
        try {
            if (out == null) {
                Path p = Path.of(FILE);
                if (p.getParent() != null) Files.createDirectories(p.getParent());
                out = Files.newBufferedWriter(p, StandardCharsets.UTF_8);
                Runtime.getRuntime().addShutdownHook(new Thread(Digest::flush, "digest-close"));
            }
            out.write(line);
            out.newLine();
        } catch (IOException e) {
            failed = true;
            LOG.warn("[digest] write failed, digest off: {}", e.toString());
        }
    }

    public static synchronized void flush() {
        try {
            if (out != null) out.flush();
        } catch (IOException ignored) {
        }
    }
}
