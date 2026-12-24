package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Snapshot;

/** MC1223 C1/C5 */
public final class CombatPriority {
    private CombatPriority() {}

    public static boolean retreating(Snapshot s) {
        return s.need == Need.AVOID && s.primary != null;
    }

    public static boolean deferBuff(Snapshot s) {
        return retreating(s) || s.need == Need.HEAL && s.primary != null || NeedValue.lethalBefore(s, NeedValue.THROW_TICKS);
    }
}
