package io.github.noncontextual.playerecho.dev;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.Filter;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.apache.logging.log4j.core.filter.AbstractFilter;
import org.apache.logging.log4j.core.impl.Log4jContextFactory;
import org.apache.logging.log4j.core.selector.ContextSelector;

import java.util.ArrayList;
import java.util.List;

/**
 * 整 tick 画像的日志耗时（tick_profile.md §2.6）：服务端线程上每条日志在根 LoggerConfig 里先过一个过滤器（记起点，返回 NEUTRAL 不改去向），
 * 再依次走原有的 appender（控制台 = 启动器读的 stdout、latest.log），最后走本类加在末尾的空 appender（记终点）。两点之差 = 这条日志格式化与写出的耗时。
 * 只在一段画像开着时装，收尾卸掉；装不上（日志实现不是 log4j core）就没有这一列（JSON 的 logHook = false）。
 */
final class TickProfLog {
    private TickProfLog() {}

    private static final String NAME = "playerecho-tickprof";
    private static final List<LoggerConfig> ROOTS = new ArrayList<>();
    private static final List<LoggerContext> CTXS = new ArrayList<>();
    private static Filter filter;
    private static Tail tail;
    private static long t0, ns, n;
    public static boolean installed;

    public static void install() {
        if (installed) return;
        try {
            filter = new AbstractFilter() {
                @Override
                public Result filter(LogEvent event) {
                    if (Thread.currentThread() == TickProf.thread) t0 = System.nanoTime();
                    return Result.NEUTRAL;
                }
            };
            filter.start();
            tail = new Tail();
            tail.start();
            List<LoggerContext> ctxs = new ArrayList<>();
            if (LogManager.getFactory() instanceof Log4jContextFactory f) {
                ContextSelector sel = f.getSelector();
                ctxs.addAll(sel.getLoggerContexts());
            }
            if (ctxs.isEmpty() && LogManager.getContext(false) instanceof LoggerContext c) ctxs.add(c);
            for (LoggerContext c : ctxs) {
                LoggerConfig root = c.getConfiguration().getRootLogger();
                root.addFilter(filter);
                root.addAppender(tail, Level.ALL, null);
                ROOTS.add(root);
                CTXS.add(c);
                c.updateLoggers();
            }
            installed = !ROOTS.isEmpty();
        } catch (Throwable e) {
            ModLog.LOG.warn("[tickprof] log hook not installed: {}", e.toString());
            uninstall();
        }
    }

    static void uninstall() {
        try {
            for (LoggerConfig root : ROOTS) {
                root.removeFilter(filter);
                root.removeAppender(NAME);
            }
            for (LoggerContext c : CTXS) c.updateLoggers();
        } catch (Throwable e) {
            ModLog.LOG.warn("[tickprof] log hook removal failed: {}", e.toString());
        }
        ROOTS.clear();
        CTXS.clear();
        if (tail != null) tail.stop();
        installed = false;
        t0 = ns = n = 0;
    }

    public static long drain() {
        long v = ns;
        ns = 0;
        return v;
    }

    static long drainCount() {
        long v = n;
        n = 0;
        return v;
    }

    private static final class Tail extends AbstractAppender {
        public Tail() {
            super(NAME, null, null, true, Property.EMPTY_ARRAY);
        }

        @Override
        public void append(LogEvent event) {
            if (Thread.currentThread() != TickProf.thread || t0 == 0) return;
            ns += System.nanoTime() - t0;
            n++;
            t0 = 0;
        }
    }
}
