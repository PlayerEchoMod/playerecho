package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;

/** 续做中的飞行技能的目的地（v3_contracts §1.5）：由需要层按当前需要给出；null = 没有目的地（就地保命） */
public interface DestinationProvider {
    Vec3 destination(Snapshot s);
}
