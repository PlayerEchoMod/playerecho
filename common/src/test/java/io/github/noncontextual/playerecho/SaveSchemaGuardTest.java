package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.world.WorldFixtures;
import io.github.noncontextual.playerecho.world.ConfigProjection;
import io.github.noncontextual.playerecho.world.SaveSchema;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 存档键登记表 SaveSchema 的守卫（AG1128 R9 S-T5）：键唯一、登记的键在代码里真的有、共享配置的键集合就是登记表的可共享列 */
class SaveSchemaGuardTest {
    static String raw(String cls) throws IOException {
        return Files.readString(ArchScan.MAIN.resolve(cls + ".java"), StandardCharsets.UTF_8);
    }

    @Test
    void keysAreUnique() {
        for (List<SaveSchema.Key> table : List.of(SaveSchema.WORLD, SaveSchema.SHARED, SaveSchema.PLAYER)) {
            Set<String> seen = new HashSet<>();
            for (SaveSchema.Key k : table) assertTrue(seen.add(k.name()), "重复登记：" + k.name());
        }
    }

    /** 登记的负责类 / 共写类存在；登记的键在 main 里（SaveSchema 之外）有字面量，不是过期条目 */
    @Test
    void registeredKeysAndOwnersAreReal() throws IOException {
        StringBuilder all = new StringBuilder();
        try (Stream<Path> files = Files.walk(ArchScan.MAIN)) {
            for (Path f : (Iterable<Path>) files.filter(x -> x.toString().endsWith(".java") && !x.endsWith("SaveSchema.java"))::iterator)
                all.append(Files.readString(f, StandardCharsets.UTF_8));
        }
        List<String> bad = new ArrayList<>();
        for (SaveSchema.Key k : concat()) {
            if (!Files.exists(ArchScan.MAIN.resolve(k.owner() + ".java"))) bad.add(k.name() + "：负责类 " + k.owner() + " 不存在");
            for (String w : k.coWriters().split(" ")) if (!w.isEmpty() && !Files.exists(ArchScan.MAIN.resolve(w + ".java"))) bad.add(k.name() + "：共写类 " + w + " 不存在");
            if (!k.name().equals(SaveSchema.VERSION_KEY) && !all.toString().contains("\"" + k.name() + "\"")) bad.add(k.name() + "：main 里没有这个键");
        }
        assertTrue(bad.isEmpty(), "SaveSchema 条目过期：\n  " + String.join("\n  ", bad));
    }

    /** 共享配置 settings 的顶层键 = 登记表里 share 不是 WORLD 的键（新偏好键漏登记就不会共享，这里会红） */
    @Test
    void sharedProjectionMatchesSchema() {
        assertEquals(new TreeSet<>(WorldFixtures.shareable()), new TreeSet<>(ConfigProjection.extract(new JsonObject()).keySet()));
    }

    static final java.util.regex.Pattern ROOT_CALL = java.util.regex.Pattern.compile("\\bWorldState\\s*\\.\\s*root\\s*\\(");
    static final java.util.regex.Pattern SYNC_SAVE = java.util.regex.Pattern.compile("\\bWorldState\\s*\\.\\s*save\\s*\\(");
    private static final java.util.regex.Pattern UI_WRITE = java.util.regex.Pattern.compile(
            "\\b(?:WorldState\\s*(?:\\.\\s*save\\s*[;(]|::\\s*save\\b)|JsonFiles\\s*\\.\\s*writeAtomic\\s*\\("
                    + "|Files\\s*\\.\\s*(?:write|writeString|newBufferedWriter|newOutputStream)\\s*\\()");

    /** 只有登记表里的负责类调 WorldState.root()；别的类经负责类的方法读写（AG1128 R9 S-T6，没有例外表：新的直改 = 红） */
    @Test
    void onlyOwnersTouchWorldStateRoot() throws IOException {
        Set<String> owners = new TreeSet<>();
        for (SaveSchema.Key k : SaveSchema.WORLD) owners.add(k.owner() + ".java");
        List<String> bad = new ArrayList<>();
        for (ArchScan.Src s : ArchScan.load()) {
            if (s.rel().equals("world/WorldState.java") || owners.contains(s.rel())) continue;
            for (int i = 0; i < s.code().size(); i++)
                if (ROOT_CALL.matcher(s.code().get(i)).find()) bad.add(s.rel() + ":" + (i + 1));
        }
        assertTrue(bad.isEmpty(), "WorldState.root() 只许 SaveSchema 登记的负责类调（改用负责类的方法，或先在 SaveSchema 登记）：\n  " + String.join("\n  ", bad));
    }

    static final String SYNC_HEADER = """
            # 同步整份存盘 WorldState.save() 的调用数棘轮（AG1128 R9 S-T6），逐文件。一行「文件 次数」。
            # 写盘方式按键登记在 SaveSchema.Write：WAL（预写日志）和 SYNC（玩家操作，写失败改回并提示）要同步；只记录、没人等结果的改用 WorldState.markDirty()。
            # 变多 = 红（先想能不能 markDirty）；只准减，减了把基线降下来。
            """;

    @Test
    void syncSavesOnlyShrink() throws IOException {
        java.util.Map<String, Integer> got = new java.util.TreeMap<>();
        for (ArchScan.Src s : ArchScan.load()) {
            if (s.rel().equals("world/WorldState.java")) continue;
            int n = 0;
            for (String l : s.code()) for (var m = SYNC_SAVE.matcher(l); m.find(); ) n++;
            if (n > 0) got.put(s.rel(), n);
        }
        String d = ArchScan.countDiff("sync_saves.txt", got, SYNC_HEADER);
        assertTrue(d == null, "同步存盘棘轮（common/src/test/resources/arch/sync_saves.txt）：\n  " + d);
    }

    @Test
    void uiWritesGoThroughTheSaveOwner() throws IOException {
        var bad = new ArrayList<String>();
        for (var source : ArchScan.texts().entrySet()) {
            if (!source.getKey().startsWith("ui/")) continue;
            String code = ArchScan.strip(source.getValue(), false, null);
            UI_WRITE.matcher(code).results().forEach(m -> bad.add(source.getKey() + ":" + ArchScan.lineOf(code, m.start())));
        }
        assertEquals(List.of(), bad, "Use the owning edit API for UI writes");
    }

    @Test
    void scannersCatchPlantedCases() {
        assertTrue(ROOT_CALL.matcher("var r = WorldState . root ();").find());
        assertTrue(SYNC_SAVE.matcher("if (!WorldState.save()) return;").find());
        assertTrue(!ROOT_CALL.matcher("WorldState.rootDir()").find());
        assertTrue(UI_WRITE.matcher("if (!WorldState . save ()) return;").find());
        assertTrue(UI_WRITE.matcher("Runnable bypass = WorldState::save;").find());
        assertTrue(UI_WRITE.matcher("Files.writeString(file, data);").find());
        assertTrue(!UI_WRITE.matcher("WorldState.saveEdit(KEY, apply, restore)").find());
    }

    static List<SaveSchema.Key> concat() {
        List<SaveSchema.Key> out = new ArrayList<>(SaveSchema.WORLD);
        out.addAll(SaveSchema.SHARED);
        return out;
    }
}
