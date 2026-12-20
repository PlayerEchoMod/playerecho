package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.SquadPersons;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.brain.assign.UnitDraw;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class UnderscoreHomeRadiusTest {
    @Test void onlyUnderscoreSettlesAtTwoAndAHalfWithoutChangingCombatOrOrdinaryCommander() throws Exception {
        var registry=ContentRegistry.load(ContentRegistry.classpath());
        for(long seed:new long[]{1,41,90210}){
            var role=UnitDraw.unit(registry,"commander",Rng.seeded(seed),seed).profile();
            var ordinary=UnitDraw.unit(registry,"commander",Rng.seeded(seed),seed).profile();
            double originalHome=BotUnit.home(ordinary).radius();
            io.github.noncontextual.playerecho.army.PresetCatalog.styles().get("preset:person:underscore").habits().forEach((key,value)->role.override(key,((Number) value).doubleValue()));
            assertEquals(2.5,BotUnit.home(role).radius());
            assertEquals(originalHome,BotUnit.home(ordinary).radius(),"another commander keeps its existing draw");
            assertEquals(ordinary.num("regroup.followRadius",Double.NaN),role.num("regroup.followRadius",Double.NaN));
            assertEquals(ordinary.habitTree().get("mace"),role.habitTree().get("mace"));
            assertEquals(ordinary.habitTree().get("tier"),role.habitTree().get("tier"));
            assertEquals(0,role.num("invisibility.renew",Double.NaN));
        }
        assertTrue(SquadPersons.byId("underscore").spec().nullSkin());
        assertFalse(SquadPersons.byId("underscore").spec().placement().standalone(),"the named army character is not the standalone fighter role");
    }
}
