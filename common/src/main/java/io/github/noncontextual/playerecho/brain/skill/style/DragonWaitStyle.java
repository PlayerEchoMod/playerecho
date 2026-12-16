package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.DragonWait;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;

/**
 * 等高空龙（end_campaign §2.10，职责表 A16；s2_design S2b）：龙在跳起也够不着的高处时站在地上看着它等（离命令目的地远时先走过去）；先做共用接近原子的
 * 带目标脱困与追龙环格（A14 / A15，次序同改前 act）。可行性 = DragonWait.wanted、不是只自卫、没着火（改前着火时走近战支），兜底层在弩之后、近战族之前
 * （改前：能射的先射）
 */
public final class DragonWaitStyle extends StyleBase {
    public DragonWaitStyle() {
        super(StyleDecl.DRAGON_WAIT);
    }

    @Override public String id() { return "dragonWaitStyle"; }

    @Override public int fallback(Need n) { return DRAGON; }

    @Override
    public boolean ready(SkillContext c) {
        return !c.snap.combatDefendOnly && !c.snap.host.onFire && DragonWait.wanted(c.snap);
    }

    @Override
    FightPort.Step run(SkillRun r, SkillContext c) {
        return approach.dragonWait(r, c, this, id());
    }
}
