package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.world.ConfigProjection;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FreeCooperationPersistenceTest {
    @Test void existingPortableProjectionCarriesTheCanonicalModeWithoutWorldIdentity() {
        var world=new JsonObject();world.addProperty("totemId","old-world");var dev=new JsonObject();dev.addProperty("formation","FREE");dev.addProperty("itemDescriptions",false);world.add("devSettings",dev);
        var portable=ConfigProjection.extract(world);assertFalse(portable.has("totemId"));
        var other=new JsonObject();other.addProperty("totemId","new-world");ConfigProjection.apply(portable,other);
        assertEquals("new-world",other.get("totemId").getAsString());assertEquals("FREE",other.getAsJsonObject("devSettings").get("formation").getAsString());assertFalse(other.getAsJsonObject("devSettings").get("itemDescriptions").getAsBoolean());
    }
}
