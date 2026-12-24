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

    /** 存档 / 数据包里已退役的键：丢掉这一项、其余照读 */
    public static void dataRetired(String key) {
        if (DATA_FAILURES.pass("retired:" + key)) LOG.warn("[save] {} 已退役，读入时忽略", key);
    }
}
