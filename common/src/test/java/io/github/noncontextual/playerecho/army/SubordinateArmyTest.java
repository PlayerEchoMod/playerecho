package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.kits.EquipmentFixtures;
import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** generation_1206 G2.4 */
class SubordinateArmyTest {
    private static final UUID COMMANDER = UUID.fromString("0a0a0a0a-0000-4000-8000-000000000001");
    private static final UUID RIVAL = UUID.fromString("0b0b0b0b-0000-4000-8000-000000000002");
    private static final UUID BOT = UUID.fromString("0c0c0c0c-0000-4000-8000-000000000003");
    private static final String DEV = FactionDefs.personalArmy(COMMANDER), RIVAL_DEV = FactionDefs.personalArmy(RIVAL);
    private static final String SUB = FactionDefs.subordinateArmy(COMMANDER, "jamatop/1");

    @AfterEach
    void restore() {
        Tokens.load(new JsonObject(), BossSummons::ownsToken);
        LeaderArmy.clearAll();
    }

    private static void holders() {
        Tokens.load(JsonParser.parseString("{\"tokens\":{"
                + "\"" + DEV + "\":{\"holder\":\"" + COMMANDER + "\",\"name\":\"Boss\"},"
                + "\"" + RIVAL_DEV + "\":{\"holder\":\"" + RIVAL + "\",\"name\":\"Rival\"},"
                + "\"" + SUB + "\":{\"holder\":\"" + BOT + "\",\"name\":\"JamatoP\"}}}").getAsJsonObject(), BossSummons::ownsToken);
    }

    @Test void theIdUsesItsOwnPrefixAndNamesTheCommander() {
        assertEquals("sub:" + COMMANDER + "/jamatop/1", SUB);
        assertTrue(FactionDefs.subordinateArmy(SUB));
        assertFalse(FactionDefs.personalArmy(SUB), "a subordinate army is not a personal army");
        assertTrue(EquipmentFixtures.subordinateOwner(SUB, COMMANDER));
        assertFalse(EquipmentFixtures.subordinateOwner(SUB, RIVAL));
        assertFalse(FactionDefs.subordinateArmy(DEV));
    }

    @Test void theSubordinateArmySharesTheCommandersFinalHolder() {
        holders();
        LeaderArmy dev = LeaderArmy.personal(COMMANDER);
        LeaderArmy sub = LeaderArmy.subordinate(dev, COMMANDER, "jamatop/1");
        LeaderArmy sibling = LeaderArmy.subordinate(dev, COMMANDER, "jamatop/2");
        LeaderArmy rival = LeaderArmy.personal(RIVAL);
        assertEquals(BOT, sub.holder(), "the token belongs to the leader bot");
        assertSame(dev, sub.root());
        assertTrue(sub.sameHolder(dev) && dev.sameHolder(sub), "allied with the commander's army both ways");
        assertTrue(sub.sameHolder(sibling), "two subordinate armies of one commander are allied");
        assertFalse(sub.sameHolder(rival) || rival.sameHolder(sub), "another player's army is not");
        assertTrue(dev.hostile.contains(RIVAL_DEV) || rival.hostile.contains(DEV), "control: personal armies stay mutually hostile");
        assertFalse(dev.hostile.contains(SUB) || rival.hostile.contains(SUB) || sub.hostile.contains(RIVAL_DEV),
                "the personal-army hostility does not reach subordinate armies");
    }

    @Test void aBrokenLinkOrCycleReadsAsNoParent() {
        holders();
        LeaderArmy dev = LeaderArmy.personal(COMMANDER);
        LeaderArmy sub = LeaderArmy.subordinate(dev, COMMANDER, "jamatop/1");
        sub.parent(FactionDefs.personalArmy(UUID.randomUUID()));
        assertSame(sub, sub.root(), "a missing commander army");
        assertFalse(sub.sameHolder(dev));
        LeaderArmy a = LeaderArmy.of("gt_cycle_a"), b = LeaderArmy.of("gt_cycle_b");
        a.parent(b.faction);
        b.parent(a.faction);
        assertSame(a, a.root());
        assertSame(b, b.root());
        sub.parent(dev.faction);
        assertSame(dev, sub.root(), "the walk is redone when the parent changes");
    }

    @Test void theParentIsSavedAndTheCommandersDisbandingBreaksIt() {
        holders();
        LeaderArmy dev = LeaderArmy.personal(COMMANDER);
        LeaderArmy.subordinate(dev, COMMANDER, "jamatop/1");
        JsonObject root = new JsonObject();
        LeaderArmy.store(root);
        assertEquals(DEV, root.getAsJsonObject(LeaderArmy.KEY).getAsJsonObject(SUB).get("parent").getAsString());
        assertFalse(root.getAsJsonObject(LeaderArmy.KEY).getAsJsonObject(DEV).has("parent"), "armies without a parent write no key");
        LeaderArmyFile.load(JsonParser.parseString(root.toString()).getAsJsonObject());
        LeaderArmy sub = LeaderArmy.byId(SUB);
        assertSame(LeaderArmy.byId(DEV), sub.root());
        LeaderArmy.orphan(LeaderArmy.byId(DEV));
        assertNull(OrderFixtures.parent(sub));
        assertSame(sub, sub.root());
        assertFalse(sub.sameHolder(LeaderArmy.byId(DEV)), "an orphaned subordinate army is independent");
    }
}
