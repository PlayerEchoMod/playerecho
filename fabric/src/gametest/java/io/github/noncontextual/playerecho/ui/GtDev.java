package io.github.noncontextual.playerecho.ui;

import static io.github.noncontextual.playerecho.ui.DevTools.DEV_ABILITIES;

public final class GtDev {
    private GtDev() {}

    public static String tr(String key, Object... args) {
        return PanelLore.tr(key, args).getString();
    }

    public static java.util.Set<String> devAbilities() {
        return java.util.Set.copyOf(DEV_ABILITIES);
    }

    public static void restoreDevAbilities(java.util.Set<String> keys) {
        DEV_ABILITIES.clear();
        DEV_ABILITIES.addAll(keys);
    }
}
