package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.UseAtom;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;

/**
 * 对手拿出斧子（看得见的主手）且在它的触及内就先放盾，免得盾被停用 5 秒（docs/SKILLS.md §5.2 REFLEX，§7.2 H）。
 * S2b 起在打法的交战阶段做（Snapshot.fight，作者 Q4：见斧放盾只在正式开打时）；举盾本身是 ShieldUse。
 * 与 shieldUse 共用档位表（§7.2 H），威胁距离读 shieldUse 的 axeThreat。
 */
public final class ShieldReact extends Reflex {

    @Override
    public String id() {
        return "shieldReact";
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        if (c.snap.fight.engage() && release(c)) out.submit(UseAtom.release(r));
        return Status.RUNNING;
    }

    @Override public boolean drafts() { return true; }

    @Override public Draft draft(SkillRun r, SkillContext c) {
        boolean release = release(c);
        var intent = release ? UseAtom.release(r) : null;
        return out -> {
            if (!c.snap.fight.engage()) return true;
            if (release(c) != release) return false;
            if (intent != null) out.submit(intent);
            return true;
        };
    }

    private boolean release(SkillContext c) {
        Snapshot.SelfView self = c.self();
        Snapshot.EnemyView t = c.target();
        return self.usingItem && ItemIds.SHIELD.equals(self.activeItem)
                && t != null && "axe".equals(t.mainHandClass) && t.dist < num(c.prof, "shieldUse", "axeThreat");
    }
}
