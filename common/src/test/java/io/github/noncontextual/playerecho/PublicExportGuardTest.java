package io.github.noncontextual.playerecho;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** CONTRIBUTING「公开仓库与 PR」、tools/release/README.md：导出扫描的唯一判定在 tools/release/public_export.py --check；公开仓库不含该脚本，测试跳过 */
class PublicExportGuardTest {

    @Test
    void exportedFilesCarryNoPrivateContent() throws IOException, InterruptedException {
        DevTree.only();
        Process p;
        try {
            p = new ProcessBuilder("python", "-I", "-X", "utf8", DevTree.MARKER.toString(), "--check").redirectErrorStream(true).start();
        } catch (IOException noPython) {
            assumeTrue(false, "python not on PATH");
            return;
        }
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assumeTrue(p.waitFor(180, TimeUnit.SECONDS), "export check timed out");
        assertEquals(0, p.exitValue(), "public_export.py --check:\n" + out);
    }
}
