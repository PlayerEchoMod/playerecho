package io.github.noncontextual.playerecho.platform;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/** 加载器能力（neoforge_port_p3_multiloader §3.1）：每个加载器在 META-INF/services 里给一个实现 */
public interface Platform {
    String CARPET_CRIT_FIX_ID = "carpet_crit_attack_fix";

    Platform I = Services.load(Platform.class);

    /** "fabric" / "neoforge" */
    String loader();

    boolean isDev();

    boolean isModLoaded(String id);

    Path gameDir();

    Path configDir();

    /** playerecho 自身的版本号；取不到为 "dev" */
    String modVersion();

    /** 本模组 jar 内的文件或目录 */
    Optional<Path> modFile(String path);

    /** 顶层模组（不含 jar-in-jar 内嵌的） */
    List<ModInfo> mods();

    /** 内置数据包 resourcepacks/&lt;name&gt; 在 PackRepository 里的 id */
    String builtinPackId(String name);

    record ModInfo(String id, String version) {}
}
