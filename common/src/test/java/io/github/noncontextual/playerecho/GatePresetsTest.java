package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.ui.PresetDetails;
import io.github.noncontextual.playerecho.deploy.GatePresets;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import io.github.noncontextual.playerecho.weapons.TntPlan;
import io.github.noncontextual.playerecho.weapons.WitherCannonPattern;
import io.github.noncontextual.playerecho.world.TargetKind;
import io.github.noncontextual.playerecho.world.ConfigProjection;
import com.google.gson.JsonObject;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GatePresetsTest {
    @Test void playerCentreAndAllGateFieldsSurvivePortableSettings() {
        var original = new StrikeSettings();
        var player = UUID.fromString("00000000-0000-0000-0000-000000000123");
        original.kind = TargetKind.PLAYER;
        assertFalse(GatePresets.validCentre(original));
        original.targetPlayer = player;
        original.targetName = "Centre";
        original.placement = StrikeSettings.Placement.AIR;
        original.shape = 2;
        original.gates = 4;
        original.layers = 2;
        original.density = StrikeSettings.Density.DENSE;
        original.hoverHeight = StrikeSettings.HoverHeight.HIGH;
        original.interval = 11;
        original.closeOrder = StrikeSettings.CloseOrder.REVERSE;
        original.closeInterval = 7;
        assertTrue(GatePresets.validCentre(original));
        var preset = GatePresets.capture(original);
        var gate = PresetDetails.gate(preset).stream().map(PanelFixtures::text).toList();
        assertTrue(gate.containsAll(Set.of("门数：4","层数：2","开门中心：玩家 Centre","开门间隔：11 tick","关门间隔：7 tick")));
        original.tnt.speed=TntPlan.SPEED_AUTO;
        var tnt=PresetDetails.tnt(StrikeStore.tntJson(original.tnt)).stream().map(PanelFixtures::text).toList();
        assertTrue(tnt.containsAll(Set.of("水平初速度：自动","使用门批次："+TntPlan.batchLabel(TntPlan.BATCH_AUTO))));
        var cannon=PresetDetails.cannon(StrikeStore.cannonJson(original.cannon)).stream().map(PanelFixtures::text).toList();
        for (var pattern : WitherCannonPattern.Pattern.values())
            assertTrue(cannon.contains(pattern.label+"弹头数："+original.cannon.count(pattern)+" 发"));
        assertEquals(Set.of("shape","gates","layers","density","placement","hoverHeight","kind",
                "targetPlayer","targetName","interval","closeOrder","closeInterval"),preset.keySet());
        var army = new JsonObject();
        army.add("9",preset);
        var mine = new JsonObject();
        mine.add("null",army);
        var all = new JsonObject();
        all.add(player.toString(),mine);
        var source = new JsonObject();
        source.add(GatePresets.KEY,all);
        var destination = new JsonObject();
        ConfigProjection.apply(ConfigProjection.extract(source),destination);
        var draft = new StrikeSettings();
        draft.setCount(TroopFixture.SOLDIER.bot, 17);
        GatePresets.load(GatePresets.get(destination,player,"null",9),draft);
        assertEquals(preset,GatePresets.capture(draft));
        assertEquals(17,draft.count(TroopFixture.SOLDIER.bot));
        assertNull(GatePresets.get(destination,player,"law",9));
        assertNull(GatePresets.get(destination,player,"null",1));
        original.kind = TargetKind.CROSSHAIR;
        assertFalse(GatePresets.capture(original).has("targetPlayer"));
        assertFalse(GatePresets.capture(original).has("targetName"));
        original.kind = TargetKind.ENTITY;
        assertFalse(GatePresets.validCentre(original));
    }
}
