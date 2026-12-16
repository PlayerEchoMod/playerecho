package io.github.noncontextual.playerecho.brain.mech;

import io.github.noncontextual.playerecho.brain.core.Vec3;
import java.util.List;
import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LandingSupportTest {
    @Test void translatedStairKeepsOnlyExposedTopRectanglesAtEachRealHeight() {
        var support = LandingSupport.observed("end", 10, 49, 13,
                List.of(new AABB(0, 0, 0, 1, .5, 1), new AABB(.5, .5, 0, 1, 1, 1)));
        assertTrue(support.touches(new Vec3(10.1, 49.5, 13.5), 49.5));
        assertFalse(support.touches(new Vec3(10.85, 49.5, 13.5), 49.5), "upper step covers the lower box's internal top");
        assertTrue(support.touches(new Vec3(10.85, 50, 13.5), 50));
        assertFalse(support.touches(new Vec3(.85, 1, .5), 1), "shape coordinates must be translated to their observed floor");
        assertTrue(support.in("nether").tops().isEmpty());
    }
}
