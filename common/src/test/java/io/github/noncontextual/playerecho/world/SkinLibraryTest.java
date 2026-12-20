package io.github.noncontextual.playerecho.world;

import com.mojang.authlib.GameProfile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SkinLibraryTest {
    private static int[][] opaque(int w, int h) {
        int[][] px = new int[w][h];
        for (int[] col : px) java.util.Arrays.fill(col, 0xff336699);
        return px;
    }

    private static void clear(int[][] px, int x0, int y0, int w, int h) {
        for (int x = x0; x < x0 + w; x++) for (int y = y0; y < y0 + h; y++) px[x][y] = 0;
    }

    @Test
    void slimWhenAllFourWideOnlyArmStripsAreTransparent() {
        int[][] px = opaque(64, 64);
        assertFalse(SkinLibrary.slim(64, 64, (x, y) -> px[x][y]));
        clear(px, 50, 16, 2, 4);
        clear(px, 54, 20, 2, 12);
        clear(px, 42, 48, 2, 4);
        assertFalse(SkinLibrary.slim(64, 64, (x, y) -> px[x][y]), "three strips empty is still wide");
        clear(px, 46, 52, 2, 12);
        assertTrue(SkinLibrary.slim(64, 64, (x, y) -> px[x][y]));
        int[][] legacy = new int[64][32];
        assertFalse(SkinLibrary.slim(64, 32, (x, y) -> legacy[x][y]), "64x32 has no slim arms");
    }

    private static void png(Path file, int w, int h) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(33);
        b.put(new byte[]{(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 0, 0, 0, 13, 'I', 'H', 'D', 'R'}).putInt(w).putInt(h);
        Files.write(file, b.array());
    }

    @Test
    void listsTopLevelPngsWithProblems(@TempDir Path dir) throws IOException {
        png(dir.resolve("Alex.png"), 64, 64);
        png(dir.resolve("old.png"), 64, 32);
        png(dir.resolve("big.png"), 128, 128);
        png(dir.resolve("two words.png"), 64, 64);
        Files.writeString(dir.resolve("fake.png"), "not a png");
        Files.writeString(dir.resolve("signed.json"), "{}");
        Files.createDirectories(dir.resolve("sub"));
        png(dir.resolve("sub/inner.png"), 64, 64);

        var list = SkinLibrary.pngs(dir);
        assertEquals(java.util.List.of("Alex.png", "big.png", "fake.png", "old.png", "two words.png"), list.stream().map(SkinLibrary.Png::file).toList());
        var byFile = new java.util.HashMap<String, SkinLibrary.Png>();
        list.forEach(p -> byFile.put(p.file(), p));
        assertNull(byFile.get("Alex.png").problem());
        assertEquals("library:Alex", byFile.get("Alex.png").ref());
        assertNull(byFile.get("old.png").problem());
        assertNotNull(byFile.get("big.png").problem());
        assertNotNull(byFile.get("fake.png").problem());
        assertNotNull(byFile.get("two words.png").problem());
        assertTrue(SkinLibrary.pngs(dir.resolve("missing")).isEmpty());
        assertEquals(list, SkinLibrary.listed(dir));
        png(dir.resolve("Steve.png"), 64, 64);
        assertTrue(SkinLibrary.listed(dir).stream().anyMatch(p -> p.file().equals("Steve.png")), "a new file refreshes the cached listing");
    }

    @Test
    void sharedCheckRejectsTruncatedOversizeAndWrongChunk(@TempDir Path dir) throws IOException {
        png(dir.resolve("ok.png"), 64, 64);
        assertNull(SkinLibrary.problem(dir.resolve("ok.png")));
        byte[] ok = Files.readAllBytes(dir.resolve("ok.png"));
        Files.write(dir.resolve("short.png"), java.util.Arrays.copyOf(ok, 24));
        assertNotNull(SkinLibrary.problem(dir.resolve("short.png")));
        byte[] chunk = ok.clone();
        chunk[12] = 'X';
        Files.write(dir.resolve("chunk.png"), chunk);
        assertNotNull(SkinLibrary.problem(dir.resolve("chunk.png")));
        Files.write(dir.resolve("huge.png"), java.util.Arrays.copyOf(ok, SkinLibrary.MAX_BYTES + 1));
        assertNotNull(SkinLibrary.problem(dir.resolve("huge.png")));
        png(dir.resolve("big.png"), 128, 128);
        assertNull(SkinLibrary.png(dir, "big"), "the command path uses the same check as the editor");
        assertNull(SkinLibrary.png(dir, "huge"));
    }

    @Test
    void symbolicLinksAreNotFollowed(@TempDir Path dir, @TempDir Path outside) throws IOException {
        png(outside.resolve("target.png"), 64, 64);
        try {
            Files.createSymbolicLink(dir.resolve("link.png"), outside.resolve("target.png"));
        } catch (IOException | UnsupportedOperationException | SecurityException noLinks) {
            org.junit.jupiter.api.Assumptions.abort("symbolic links unavailable: " + noLinks);
        }
        assertNull(SkinLibrary.png(dir, "link"));
        assertNotNull(SkinLibrary.pngs(dir).getFirst().problem());
    }

    @Test
    void slimTableMatchesFetchSkins() throws IOException {
        Path script = Path.of("tools/skins/fetch_skins.py");
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.exists(script), "开发仓库专用");
        String py = Files.readString(script);
        var m = java.util.regex.Pattern.compile("SLIM_EMPTY = \\((.*)\\)\\s*$", java.util.regex.Pattern.MULTILINE).matcher(py);
        assertTrue(m.find(), "SLIM_EMPTY in fetch_skins.py");
        String table = java.util.Arrays.stream(SkinLibrary.SLIM_EMPTY).map(r -> "(" + r[0] + ", " + r[1] + ", " + r[2] + ", " + r[3] + ")")
                .collect(java.util.stream.Collectors.joining(", "));
        assertEquals(m.group(1), table);
    }

    @Test
    void refResolvesOnlyToTopLevelFiles(@TempDir Path dir) throws IOException {
        png(dir.resolve("Alex.png"), 64, 64);
        assertEquals("Alex", SkinLibrary.name("library:Alex"));
        assertNull(SkinLibrary.name("preset:Alex"));
        assertNull(SkinLibrary.name("library:"));
        assertNull(SkinLibrary.name("library:../x"));
        assertNull(SkinLibrary.name("library:.hidden"));
        assertNull(SkinLibrary.name("library:a\u0000b"));
        assertNull(SkinLibrary.name("library:C:x"));
        assertNull(SkinLibrary.name("library:中文"));
        assertNull(SkinLibrary.png(dir, "a\u0000b"));
        assertEquals(dir.resolve("Alex.png"), SkinLibrary.png(dir, "Alex"));
        assertNull(SkinLibrary.png(dir, "Steve"));
        assertNull(SkinLibrary.png(dir, "../Alex"));
    }

    @Test
    void ensureCreatesFolderAndKeepsReadme(@TempDir Path root) throws IOException {
        Path dir = root.resolve("playerecho/skins");
        SkinLibrary.ensure(dir);
        Path readme = dir.resolve(SkinLibrary.README);
        assertTrue(Files.isRegularFile(readme));
        Files.writeString(readme, "mine");
        SkinLibrary.ensure(dir);
        assertEquals("mine", Files.readString(readme));
    }

    @Test
    void lookCarriesUnsignedMarkerWithoutTextures() {
        var base = new GameProfile(UUID.randomUUID(), "Bot1");
        var dressed = SkinCards.get().apply(base, new SkinCards.Look("library:Alex", null, null), true);
        assertTrue(dressed.properties().get("textures").isEmpty());
        var marker = dressed.properties().get(SkinCards.MARKER).iterator().next();
        assertEquals("library:Alex", marker.value());
        assertNull(marker.signature());
        assertEquals("Alex", SkinLibrary.marked(dressed));
        assertNull(SkinCards.get().local(dressed), "table-local mixin must not take library markers");
        assertNull(SkinLibrary.marked(base));
    }
}
