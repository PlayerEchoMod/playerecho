package io.github.noncontextual.playerecho.army;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 测试夹具里的数据包（testFixtures/resources/datapacks/&lt;包&gt;/）：按游戏的目录约定读成 PackDefs.Source，单元测试与 GameTest 共用。
 * 只读 data/&lt;ns&gt;/playerecho/&lt;类型目录&gt;/ 下的 .json，类型目录同 PackDefs（含 rc.4 的 bosses/）
 */
public final class PackFixture {
    private PackFixture() {}

    /** classpath 上的包根目录 */
    public static Path root(String pack) {
        var url = PackFixture.class.getResource("/datapacks/" + pack + "/pack.mcmeta");
        if (url == null) throw new IllegalStateException("no fixture pack " + pack);
        try {
            var uri = url.toURI();
            if ("jar".equals(uri.getScheme())) {
                try {
                    FileSystems.newFileSystem(uri, Map.of());
                } catch (java.nio.file.FileSystemAlreadyExistsException ignored) {
                    // 同一个 jar 已经开过
                }
            }
            return Path.of(uri).getParent();
        } catch (URISyntaxException | IOException bad) {
            throw new IllegalStateException(bad);
        }
    }

    public static List<PackDefs.Source> sources(String pack) {
        return sources(root(pack), pack);
    }

    /** 按 data/&lt;ns&gt;/playerecho/&lt;目录&gt;/&lt;path&gt;.json 推出类型与引用 */
    public static List<PackDefs.Source> sources(Path root, String pack) {
        List<PackDefs.Source> out = new ArrayList<>();
        List<EntryStore.Table<?>> tables = new ArrayList<>(PackDefs.ALL);
        tables.add(PackArmies.BOSSES);
        try (var namespaces = Files.list(root.resolve("data"))) {
            for (Path ns : namespaces.sorted().toList())
                for (EntryStore.Table<?> t : tables) {
                    Path dir = ns.resolve("playerecho").resolve(PackDefs.dir(t));
                    if (!Files.isDirectory(dir)) continue;
                    try (var files = Files.walk(dir)) {
                        for (Path f : files.filter(p -> p.toString().endsWith(".json")).sorted().toList()) {
                            String rel = dir.relativize(f).toString().replace('\\', '/');
                            String ref = ns.getFileName().toString().replace("/", "") + ":" + rel.substring(0, rel.length() - ".json".length());
                            out.add(new PackDefs.Source(pack, t, ref, Files.readString(f, StandardCharsets.UTF_8)));
                        }
                    }
                }
        } catch (IOException bad) {
            throw new UncheckedIOException(bad);
        }
        return out;
    }

    /** 整包校验并发布（领袖别名对内置查重；不验签名皮肤、不查数据包 kit）；返回问题清单，空 = 已发布 */
    public static List<String> load(String pack) {
        return apply(sources(pack), io.github.noncontextual.playerecho.boss.FactionTemplateLoader.reservedAliases());
    }

    /** aliases = 数据包领袖别名不能撞的名字（空 = 不查，如把内置军队原样改个 namespace 的 rc.4 夹具） */
    public static List<String> apply(List<PackDefs.Source> sources, java.util.Set<String> aliases) {
        return PackDefs.apply(sources, new PackDefs.Context(id -> false, aliases, signed -> {}));
    }

    /** 同 apply，不发布：只要问题清单 */
    public static List<String> problems(List<PackDefs.Source> sources) {
        return PackDefs.compile(sources, new PackDefs.Context(id -> false, io.github.noncontextual.playerecho.boss.FactionTemplateLoader.reservedAliases(), signed -> {})).problems();
    }

    public static void clear() {
        PackDefs.clear();
    }
}
