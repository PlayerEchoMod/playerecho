package io.github.noncontextual.playerecho;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** 开发仓库与公开导出的唯一判别：tools/release/ 永不导出（tools/release/README.md）。只读开发仓库文件的守卫先调 only() */
final class DevTree {
    static final Path MARKER = Path.of("tools/release/public_export.py");

    private DevTree() {}

    static void only() {
        assumeTrue(Files.isRegularFile(MARKER), "开发仓库专用（公开导出不含 tools/release/）");
    }
}
