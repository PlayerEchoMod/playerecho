package io.github.noncontextual.playerecho.platform.fabric;

import io.github.noncontextual.playerecho.platform.Platform;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public final class FabricPlatform implements Platform {
    public static final String MOD_ID = "playerecho";

    @Override
    public String loader() {
        return "fabric";
    }

    @Override
    public boolean isDev() {
        return FabricLoader.getInstance().isDevelopmentEnvironment();
    }

    @Override
    public boolean isModLoaded(String id) {
        return FabricLoader.getInstance().isModLoaded(id);
    }

    @Override
    public Path gameDir() {
        return FabricLoader.getInstance().getGameDir();
    }

    @Override
    public Path configDir() {
        return FabricLoader.getInstance().getConfigDir();
    }

    @Override
    public String modVersion() {
        return FabricLoader.getInstance().getModContainer(MOD_ID).map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("dev");
    }

    @Override
    public Optional<Path> modFile(String path) {
        return FabricLoader.getInstance().getModContainer(MOD_ID).flatMap(c -> c.findPath(path));
    }

    @Override
    public List<ModInfo> mods() {
        List<ModInfo> out = new ArrayList<>();
        for (ModContainer c : FabricLoader.getInstance().getAllMods())
            if (c.getContainingMod().isEmpty()) out.add(new ModInfo(c.getMetadata().getId(), c.getMetadata().getVersion().getFriendlyString()));
        return out;
    }

    @Override
    public String builtinPackId(String name) {
        return MOD_ID + ":" + name;
    }
}
