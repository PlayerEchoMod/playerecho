package io.github.noncontextual.playerecho.dev;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.platform.Hooks;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 整 tick 画像按回调计时（tick_profile.md §2.4）：开服后第一段画像开始时给本 mod 的 tick 回调（Hooks.TICK_START / TICK_END）编号，
 * 由 Hook.forEach 计时；别的 mod 的回调由平台层 {@link #foreign} 包（只有 Fabric 有，neoforge_port_p3_multiloader §3.1「能力损失」）。
 * 标签 = 登记 lambda 的类名去掉 $$Lambda 后缀 + 同类内序号（PlayerEcho#1 = 大脑，见设计文档 §2.4 的对照表）。
 * 之后才登记的监听器不计，只在 start_cb / end_cb 的差额里。平台层包装失败只记一行日志，不影响游戏。
 */
public final class TickProfEvents {
    private TickProfEvents() {}

    static final List<String> LABELS = new ArrayList<>();
    public static long[] ns = new long[0], calls = new long[0];
    private static boolean wrapped;
    /** 平台层给别的 mod 的 tick 回调装计时（每个回调先 {@link #label} 拿 id，调用后 {@link #done}） */
    public static Runnable foreign = () -> {};

    private static final Hooks.Timing TIMING = new Hooks.Timing() {
        @Override
        public boolean on() {
            return TickProf.on;
        }

        @Override
        public void done(int id, String kind, long t0) {
            TickProfEvents.done(id, "start".equals(kind) ? TickProf.START_CB : TickProf.END_CB, t0);
        }
    };

    static void wrapOnce() {
        if (wrapped || !TickProf.ENABLED) return;
        wrapped = true;
        own(Hooks.TICK_START);
        own(Hooks.TICK_END);
        try {
            foreign.run();
        } catch (Throwable e) {
            ModLog.LOG.warn("[tickprof] listener timing not installed for other mods: {}", e.toString());
        }
        ns = new long[LABELS.size()];
        calls = new long[LABELS.size()];
        Hooks.timing = TIMING;
        ModLog.LOG.info("[tickprof] timing {} server tick listeners", LABELS.size());
    }

    private static <T> void own(Hooks.Hook<T> hook) {
        Map<String, Integer> seen = new HashMap<>();
        for (Hooks.Phase p : Hooks.Phase.values())
            for (Hooks.Entry<T> e : hook.entries(p)) e.id = label(hook.kind, owner(e.listener), seen);
    }

    /** 登记 lambda 的类的简单名（去掉 $$Lambda 后缀） */
    public static String owner(Object listener) {
        String owner = listener.getClass().getName();
        int cut = owner.indexOf("$$Lambda");
        if (cut > 0) owner = owner.substring(0, cut);
        return owner.substring(owner.lastIndexOf('.') + 1);
    }

    /** 记一个标签 kind:owner#k（k = 这个事件里同类的第几个，seen 每个事件一份），返回计时 id */
    public static int label(String kind, String owner, Map<String, Integer> seen) {
        int k = seen.merge(owner, 1, Integer::sum) - 1;
        LABELS.add(kind + ":" + owner + "#" + k);
        return LABELS.size() - 1;
    }

    public static boolean on() {
        return TickProf.on;
    }

    public static void done(int id, int col, long t0) {
        if (Thread.currentThread() != TickProf.thread) return;
        long d = System.nanoTime() - t0;
        ns[id] += d;
        calls[id]++;
        TickProf.CUR[col] += d;
        TickProf.CUR_N[col]++;
        TickProf.pairs++;
    }
}
