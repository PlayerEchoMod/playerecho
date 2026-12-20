package io.github.noncontextual.playerecho.world;

import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.platform.Platform;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntBinaryOperator;
import java.util.regex.Pattern;

/** Skin library folder config/playerecho/skins (docs/design/skins_bundle.md「皮肤库」): PNG skins referenced as library:&lt;file name&gt; */
public final class SkinLibrary {
    private SkinLibrary() {}

    public static final String REF = "library:", DIR = "playerecho/skins", README = "说明.txt", PNG = ".png";
    public static final int MAX_BYTES = 64 * 1024;
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_-][A-Za-z0-9_.-]{0,63}");
    private static final byte[] SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};
    /** Strips a wide arm draws and a slim arm leaves empty: {x, y, w, h}; SkinLibraryTest keeps it equal to tools/skins/fetch_skins.py SLIM_EMPTY */
    static final int[][] SLIM_EMPTY = {{50, 16, 2, 4}, {54, 20, 2, 12}, {42, 48, 2, 4}, {46, 52, 2, 12}};

    /** problem = null: usable (checked by problem(Path)) */
    public record Png(String name, String file, String problem) {
        public String ref() { return REF + name; }
    }

    private record Listing(Path dir, List<String> stamp, List<Png> pngs) {}

    private static volatile Listing listed;

    public static void clear() {
        listed = null;
    }

    public static Path dir() {
        return Platform.I.configDir().resolve(DIR);
    }

    public static void ensure(Path dir) {
        try {
            Files.createDirectories(dir);
            Path readme = dir.resolve(README);
            if (Files.notExists(readme)) Files.writeString(readme, """
                    PlayerEcho 皮肤库

                    把皮肤文件放进这个文件夹，文件名（不含扩展名）就是皮肤名，在 Bot 编辑器的皮肤页选用，
                    或在生成 Bot 的命令里写 skin library:<皮肤名>（写法见模组的命令文档）。

                    - <皮肤名>.png：Minecraft 皮肤图，64x64 或旧版 64x32。手臂按图自动判断粗细。
                      PNG 皮肤没有 Mojang 签名，只有装了本模组、且自己的 config/playerecho/skins 里有同名同图的客户端能看到；
                      单人游戏总能看到。服务器会把 PNG 上传到 mineskin.org 取签名（config/playerecho/signed_skins.json
                      的 autoSign 设为 false 可关），签好后原版客户端也能看到，之前看到默认皮肤。换图后重新进入世界生效。
                      多人服里客户端只按同名文件读，不核对内容是否与服务器那张相同。
                    - <皮肤名>.json：签名皮肤 {"value":"…","signature":"…"}，所有客户端都能看到。
                      在皮肤页选中后，保存 Bot 时存入自建皮肤。

                    皮肤名只用英文字母、数字和 _ - .，不以 . 开头，最长 64 个字符；PNG 不超过 64 KB。
                    """, StandardCharsets.UTF_8);
        } catch (IOException bad) {
            ModLog.dataFailure(dir.toString(), bad);
        }
    }

    /** Skin name of a library ref, or null */
    public static String name(String ref) {
        if (ref == null || !ref.startsWith(REF)) return null;
        String n = ref.substring(REF.length());
        return NAME.matcher(n).matches() ? n : null;
    }

    /** Library skin name a profile is marked with (SkinCards.MARKER), or null */
    public static String marked(com.mojang.authlib.GameProfile profile) {
        for (var p : profile.properties().get(SkinCards.MARKER)) return name(p.value());
        return null;
    }

    /** The PNG of this skin name when problem(file) is null, else null; the one check the command, editor, completion and client share */
    public static Path png(Path dir, String name) {
        if (name == null || !NAME.matcher(name).matches()) return null;
        try {
            Path file = dir.resolve(name + PNG);
            return problem(file) == null ? file : null;
        } catch (InvalidPathException bad) {
            ModLog.dataFailure(name, bad);
            return null;
        }
    }

    /** Top-level *.png of dir by file name */
    public static List<Png> pngs(Path dir) {
        List<Png> out = new ArrayList<>();
        if (!Files.isDirectory(dir)) return out;
        List<Path> files;
        try (var list = Files.list(dir)) {
            files = list.filter(p -> p.getFileName().toString().endsWith(PNG)).sorted().toList();
        } catch (IOException bad) {
            ModLog.dataFailure(dir.toString(), bad);
            return out;
        }
        for (Path file : files) {
            String f = file.getFileName().toString(), name = f.substring(0, f.length() - PNG.length());
            out.add(new Png(name, f, NAME.matcher(name).matches() ? problem(file) : "skin.name"));
        }
        return out;
    }

    /**
     * pngs(dir) reused while the top-level *.png names, sizes and modified times are unchanged. The folder's own modified time
     * is not enough: on a coarse clock it can stay equal after a file is added
     */
    public static List<Png> listed(Path dir) {
        List<String> stamp = new ArrayList<>();
        if (Files.isDirectory(dir)) try (var list = Files.list(dir)) {
            for (Path p : list.filter(f -> f.getFileName().toString().endsWith(PNG)).sorted().toList()) {
                var a = Files.readAttributes(p, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                stamp.add(p.getFileName() + "/" + a.size() + "/" + a.lastModifiedTime().toMillis());
            }
        } catch (IOException bad) {
            ModLog.dataFailure(dir.toString(), bad);
            return List.of();
        }
        Listing l = listed;
        if (l != null && l.dir().equals(dir) && l.stamp().equals(stamp)) return l.pngs();
        List<Png> out = List.copyOf(pngs(dir));
        listed = new Listing(dir, List.copyOf(stamp), out);
        return out;
    }

    /** null = a regular file (links not followed) of at most MAX_BYTES whose IHDR chunk says 64x64 or 64x32 */
    static String problem(Path file) {
        byte[] head;
        try {
            var attrs = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!attrs.isRegularFile()) return "skin.file";
            if (attrs.size() > MAX_BYTES) return "skin.bytes " + attrs.size();
            try (InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                head = in.readNBytes(33);
            }
        } catch (IOException | UnsupportedOperationException bad) {
            return "skin.read";
        }
        return header(head);
    }

    /** problem(Path) for bytes already in memory (a datapack PNG, SignedSkins) */
    public static String problem(byte[] data) {
        return data.length > MAX_BYTES ? "skin.bytes " + data.length : header(data);
    }

    private static String header(byte[] head) {
        if (head.length < 33) return "skin.png";
        for (int i = 0; i < SIGNATURE.length; i++) if (head[i] != SIGNATURE[i]) return "skin.png";
        if (int32(head, 8) != 13 || head[12] != 'I' || head[13] != 'H' || head[14] != 'D' || head[15] != 'R') return "skin.png";
        int w = int32(head, 16), h = int32(head, 20);
        return w == 64 && (h == 64 || h == 32) ? null : "skin.size " + w + "x" + h;
    }

    private static int int32(byte[] b, int at) {
        return (b[at] & 0xff) << 24 | (b[at + 1] & 0xff) << 16 | (b[at + 2] & 0xff) << 8 | b[at + 3] & 0xff;
    }

    /** Slim arms: a 64x64 skin whose four wide-only arm strips are fully transparent; argb(x, y) has alpha in the top byte */
    public static boolean slim(int width, int height, IntBinaryOperator argb) {
        if (width != 64 || height != 64) return false;
        for (int[] r : SLIM_EMPTY)
            for (int y = r[1]; y < r[1] + r[3]; y++)
                for (int x = r[0]; x < r[0] + r[2]; x++) if (argb.applyAsInt(x, y) >>> 24 != 0) return false;
        return true;
    }
}
