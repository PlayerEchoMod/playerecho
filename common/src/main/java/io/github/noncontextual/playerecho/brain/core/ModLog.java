package io.github.noncontextual.playerecho.brain.core;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 模组唯一的 logger（"playerecho"，AG1128 R8.7）：全仓只在这里建。日志标签的契约见 tools/replay/log_tags.txt */
public final class ModLog {
    public static final Logger LOG = LoggerFactory.getLogger("playerecho");

    private static final Dbg.Gate.Once DATA_FAILURES = new Dbg.Gate.Once(4096);

    private ModLog() {}

    public static void dataFailure(String key, Throwable cause) {
        if (DATA_FAILURES.pass(key)) LOG.warn("[save] {} 无法读取", key, cause);
    }
}
