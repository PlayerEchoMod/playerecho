package io.github.noncontextual.playerecho.world;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * 存档与共享配置的唯一写盘口（AG1128 R9 D-T10）：同目录临时文件写完再 ATOMIC_MOVE 换上，文件系统不支持原子移动时退回普通替换。
 * 写一半崩溃时旧文件保持完整；临时文件在失败时删掉。playerecho.json、config-scope.json 都走这里。
 * Windows 上目标文件被别的进程短暂占着时换名报 AccessDenied：重试几次，仍不行就把临时文件内容复制过去（SAVERETRY1213）。
 */
public final class JsonFiles {
    private JsonFiles() {}

    /** SAVERETRY1213 */
    interface Mover {
        void move(Path from, Path to) throws IOException;
    }

    static final int MOVE_TRIES = 4;

    public static void writeAtomic(Path target, String json) throws IOException {
        writeAtomic(target, json, JsonFiles::replace);
    }

    static void writeAtomic(Path target, String json, Mover mover) throws IOException {
        Path pending = Files.createTempFile(target.getParent(), ".playerecho-", ".json.tmp");
        try {
            Files.writeString(pending, json, StandardCharsets.UTF_8);
            for (int attempt = 1; ; attempt++) {
                try {
                    mover.move(pending, target);
                    return;
                } catch (AccessDeniedException e) {
                    if (attempt < MOVE_TRIES) { Thread.onSpinWait(); continue; }
                    Files.copy(pending, target, StandardCopyOption.REPLACE_EXISTING);
                    return;
                }
            }
        } finally {
            Files.deleteIfExists(pending);
        }
    }

    static void replaceAtomic(Path target, String json) throws IOException {
        Path pending = Files.createTempFile(target.getParent(), ".playerecho-", ".json.tmp");
        try {
            Files.writeString(pending, json, StandardCharsets.UTF_8);
            try (var channel = java.nio.channels.FileChannel.open(pending, java.nio.file.StandardOpenOption.WRITE)) {
                channel.force(true);
            }
            Files.move(pending, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(pending);
        }
    }

    private static void replace(Path pending, Path target) throws IOException {
        try {
            Files.move(pending, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(pending, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
