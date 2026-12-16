package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 11-20 AI 助手裁决「Java 缺省 = defaults.json」：BotUnit / Navigator 读这几项习惯时的缺省值（BotUnit.java 构造 Moves.Style 与 nav.building 处、
 * Navigator.sneakFrom 字段）与 defaults.json 的标量一致。改前缺省是 parkour 0、routeJitter 0、queueGap 3、Navigator.sneakFrom 0.6
 */
class MoveFallbacksTest {
    @Test
    void defaultsJsonScalarsAreTheJavaFallbacks() {
        ResolvedProfile p = ContentRegistry.get().unit(ContentRegistry.NULL, null);
        assertEquals(0.6, p.num("build.parkour", Double.NaN));
        assertEquals(0.3, p.num("realism.routeJitter", Double.NaN));
        assertEquals(3.5, p.num("realism.queueGap", Double.NaN));
        assertEquals(0.8, p.num("build.sneakFrom", Double.NaN));
    }
}
