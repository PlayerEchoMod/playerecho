package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.deploy.DeploymentFixtures;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 浮空高度设置与门的「重要框」（design/tnt_minecart.md §4.2、§4.3；AC-GATE-HOVER-1 / AC-GATE-INTACT-1 的纯计算部分） */
class GateHoverIntegrityTest {
    /** 重要框 = 两侧中间各 3 格 + 顶、底内框宽度各 2 格 = 10 格；四角不算（原版 NetherPortal 不查角） */
    @Test void importantFrameIsTheFrameWithoutCorners() {
        int frame = 0, important = 0;
        for (int along = -2; along <= 1; along++)
            for (int up = 0; up <= 4; up++) {
                boolean inner = along >= -1 && along <= 0 && up >= 1 && up <= 3;
                if (inner) continue;
                frame++;
                if (DeploymentFixtures.importantFrameCell(along, up)) important++;
            }
        assertEquals(14, frame);
        assertEquals(10, important);
        for (int[] corner : new int[][]{{-2, 0}, {-2, 4}, {1, 0}, {1, 4}}) assertFalse(DeploymentFixtures.importantFrameCell(corner[0], corner[1]));
        for (int up = 1; up <= 3; up++) {
            assertTrue(DeploymentFixtures.importantFrameCell(-2, up), "left column row " + up);
            assertTrue(DeploymentFixtures.importantFrameCell(1, up), "right column row " + up);
        }
        for (int along = -1; along <= 0; along++) {
            assertTrue(DeploymentFixtures.importantFrameCell(along, 0), "bottom " + along);
            assertTrue(DeploymentFixtures.importantFrameCell(along, 4), "top " + along);
        }
    }

    /** 四档、默认标准 10、往返、坏值回标准 */
    @Test void hoverHeightSettingPersists() {
        assertEquals(StrikeSettings.HoverHeight.STANDARD, new StrikeSettings().hoverHeight);
        assertEquals(java.util.List.of(6, 10, 16, 24), java.util.Arrays.stream(StrikeSettings.HoverHeight.values()).map(h -> h.drop).toList());
        UUID me = UUID.randomUUID();
        JsonObject root = new JsonObject();
        JsonObject old = new JsonObject();
        old.addProperty("shape", "circle");
        root.add(StrikeStore.KEY, new JsonObject());
        root.getAsJsonObject(StrikeStore.KEY).add(me.toString(), old);
        assertEquals(StrikeSettings.HoverHeight.STANDARD, StrikeStore.read(root, me, ContentRegistry.NULL).hoverHeight, "missing height defaults to standard");
        for (StrikeSettings.HoverHeight h : StrikeSettings.HoverHeight.values()) {
            StrikeSettings s = new StrikeSettings();
            s.hoverHeight = h;
            JsonObject r = new JsonObject();
            StrikeStore.write(r, me, ContentRegistry.NULL, s);
            assertEquals(h, StrikeStore.read(r, me, ContentRegistry.NULL).hoverHeight);
        }
        old.addProperty("hoverHeight", "sky");
        assertEquals(StrikeSettings.HoverHeight.STANDARD, StrikeStore.read(root, me, ContentRegistry.NULL).hoverHeight);
        assertTrue(LeaderDispatcher.GATE_KEYS.contains("hoverHeight") && LeaderDispatcher.GATE_KEYS.contains("density"));
    }
}
