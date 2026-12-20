package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.ui.PanelSpec;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.ui.UxSettings;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import io.github.noncontextual.playerecho.world.TargetKind;
import io.github.noncontextual.playerecho.world.MsptGuard;
import io.github.noncontextual.playerecho.brain.data.Difficulty;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 易用性包的单元部分（design/ux_package_design.md，AC-UX-2.1 / 3.2–3.4 / 4.3 / 4.4） */
class UxPackageTest {
    /** AC-UX-2.1 / AC-DEV-6（0.8.1）：每张面板布局里出现的每个 Control 在这张面板的说明表里都有一项（首领面板 = PanelSpec.LEADER，开发者工具 = PanelSpec.DEV），
     * 都有"命令"一行的生成函数；两张表除"返回"外不重叠 */
    @Test
    void ac_ux_2_1_everyControlHasSpec() {
        int n = 0;
        for (StrikePanel.View v : StrikePanel.View.values()) {
            for (StrikePanel.Control c : PanelFixtures.layout(v)) {
                if (c == null) continue;
                n++;
                var spec = PanelSpec.table(v).get(c);
                assertNotNull(spec, v + " control " + c + " has no entry in its panel's PanelSpec table (tooltip missing)");
                assertNotNull(StrikePanel.kind(c), c + " has no click category");
            }
        }
        for (StrikePanel.Control c : PanelSpec.LEADER.keySet())
            if (c != StrikePanel.Control.BACK) assertFalse(PanelSpec.DEV.containsKey(c), c + " is in both the leader and the developer-tool tables");
        System.out.printf("AC-UX-2.1 controls checked across %d views: %d cells%n", StrikePanel.View.values().length, n);
        assertTrue(n > 60);
    }

    /** AC-UX-3.2：滞回——超线 5 秒进 THROTTLED，介于两线 10 秒不变，低线以下 5 秒恢复；AC-UX-3.4：关掉后 200 ms 也不暂停 */
    @Test
    void ac_ux_3_2_hysteresis() {
        MsptGuard.Machine m = new MsptGuard.Machine();
        m.enabled = true;
        for (int i = 0; i < 4; i++) assertFalse(m.sample(60) && m.throttled(), "second " + i);
        assertFalse(m.throttled());
        assertTrue(m.sample(60));
        assertTrue(m.throttled());
        for (int i = 0; i < 10; i++) m.sample(40);
        assertTrue(m.throttled(), "between low and high must stay throttled");
        for (int i = 0; i < 4; i++) m.sample(30);
        assertTrue(m.throttled());
        m.sample(30);
        assertFalse(m.throttled());
        // 一次回落打断计数
        for (int i = 0; i < 4; i++) m.sample(60);
        m.sample(30);
        for (int i = 0; i < 4; i++) m.sample(60);
        assertFalse(m.throttled());
        MsptGuard.Machine off = new MsptGuard.Machine();
        off.enabled = false;
        for (int i = 0; i < 10; i++) off.sample(200);
        assertFalse(off.throttled());
    }

    /** 作者 11-18「MSPT 保护默认关」：没存过 ux.mspt.enabled 的存档关；存过的照读（老存档存的 true 仍是开） */
    @Test
    void msptGuardDefaultsOffButKeepsTheStoredValue() {
        assertFalse(new MsptGuard.Machine().enabled);
        MsptGuard.Machine m = new MsptGuard.Machine();
        m.enabled = true;
        UxSettings.loadMspt(m, null);
        assertFalse(m.enabled);
        UxSettings.loadMspt(m, com.google.gson.JsonParser.parseString("{\"mspt\":{\"high\":50}}").getAsJsonObject());
        assertFalse(m.enabled);
        assertEquals(50, m.high);
        UxSettings.loadMspt(m, com.google.gson.JsonParser.parseString("{\"mspt\":{\"enabled\":true}}").getAsJsonObject());
        assertTrue(m.enabled);
        for (int i = 0; i < 5; i++) m.sample(200);
        assertTrue(m.throttled());
        UxSettings.loadMspt(m, null);
        for (int i = 0; i < 10; i++) m.sample(200);
        assertFalse(m.throttled());
    }

    /** AC-UX-3.3：MSPT 状态机不碰行动的暂停（只给 throttled()）：NullStrike.paused() 的判据只看 job */
    @Test
    void ac_ux_3_3_independentOfHold() throws Exception {
        for (var f : MsptGuard.class.getDeclaredFields()) assertNotEquals(StrikeJob.class, f.getType(), "MsptGuard must not hold a job reference");
        for (var f : MsptGuard.Machine.class.getDeclaredFields()) assertNotEquals(StrikeJob.class, f.getType());
    }

    /** AC-UX-4.3：槽数据 JSON 往返；两名玩家的槽互不可见 */
    @Test
    void ac_ux_4_3_slotsRoundTrip() {
        JsonObject root = new JsonObject();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        StrikeSettings s = new StrikeSettings();
        s.gates = 3;
        s.setCount(TroopFixture.SOLDIER.bot, 12);
        UxSettings.putSlot(root, a, 1, "测试", 123L, snap(s, "ELITE"));
        JsonObject back = new com.google.gson.Gson().fromJson(root.toString(), JsonObject.class);
        JsonObject slot = UxSettings.slot(back, a, 1);
        assertNotNull(slot);
        assertEquals(StrikeStore.toJson(s), StrikeStore.toJson(UxSettings.settingsOf(slot, id -> true)));
        assertEquals(Difficulty.Preset.ELITE, UxSettings.difficultyOf(slot));
        assertEquals("测试", slot.get("name").getAsString());
        assertNull(UxSettings.slot(back, b, 1));
        assertNull(UxSettings.slot(back, a, 2));
    }

    /** AC-UX-4.4：锁定的玩家不在线 → 目标改为自己 */
    @Test
    void ac_ux_4_4_offlineTargetFallsBackToSelf() {
        StrikeSettings s = new StrikeSettings();
        s.kind = TargetKind.PLAYER;
        s.targetPlayer = UUID.randomUUID();
        JsonObject snap = snap(s, "VETERAN");
        assertEquals(TargetKind.SELF, UxSettings.settingsOf(snap, id -> false).kind);
        assertEquals(TargetKind.PLAYER, UxSettings.settingsOf(snap, id -> true).kind);
    }

    /** 不经 Formation（带物品图标、要注册表）拼一个槽 */
    private static JsonObject snap(StrikeSettings s, String difficulty) {
        JsonObject o = new JsonObject();
        o.add("settings", StrikeStore.toJson(s));
        o.addProperty("formation", "ENCIRCLE");
        o.addProperty("difficulty", Difficulty.Preset.valueOf(difficulty).id);
        return o;
    }
}
