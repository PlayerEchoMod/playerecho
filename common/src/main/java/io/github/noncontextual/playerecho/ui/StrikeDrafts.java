package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import net.minecraft.server.level.ServerPlayer;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** 面板里没提交的设置 */
public final class StrikeDrafts {
    private StrikeDrafts() {}

    static final Map<UUID, StrikeSettings> DRAFTS = new HashMap<>();
    /** 生成页上别的军队那几段的草稿：玩家 → 军队 id → 草稿 */
    static final Map<UUID, Map<String, StrikeSettings>> GEN_DRAFTS = new HashMap<>();
    /** 这名玩家设置 + 确认页的草稿（没有就按当前设置建一份） */
    public static StrikeSettings draftSettings(ServerPlayer p) {
        return DRAFTS.computeIfAbsent(p.getUUID(), k -> StrikeSettings.copy(NullStrike.settings(p, StrikePanel.army(p))));
    }

    static void drop(UUID player) {
        DRAFTS.remove(player);
        GEN_DRAFTS.remove(player);
        StrikeDeploymentPage.dropDraft(player);
    }

    static void beginDraft(ServerPlayer p, StrikePanel.View v) {
        DRAFTS.put(p.getUUID(), StrikeSettings.copy(NullStrike.settings(p, StrikePanel.pageArmy(p, v))));
        GEN_DRAFTS.remove(p.getUUID());
        StrikeDeploymentPage.dropDraft(p.getUUID());
    }
}
