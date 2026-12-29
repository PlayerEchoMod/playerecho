package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.ItemAttack;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TierTable;

/** CHOICE1227 */
final class LungeInput {
    static final int RTT = 1;
    // 按早时，下一拍才选矛，再下一拍恢复。
    static final int EARLY_RETURN = RTT + 1;
    static double earlyChance(TierTable tiers, HabitView h) {
        return MaceKit.clickEarly(tiers, h, "quickSwap.lungeClickEarly");
    }
    private long pressed;
    private Intent input;
    private boolean active, early, confirmed;
    private int mistakes;

    /** 带突进的矛的等级，快捷栏里没有就看背包 */
    static int level(Snapshot s) { return packed(s) ? s.inv.lungePack : s.mace.spear >= 0 ? s.mace.lunge : 0; }
    static boolean packed(Snapshot s) { return s.mace.lunge <= 0 && s.inv.lungePack > 0 && s.inv.where(ItemIds.LUNGE).pack(); }
    static double fetch(SkillContext c) { return packed(c.snap) ? Fetch.ticks(c.habit) : 0; }

    boolean active() { return active; }
    boolean early() { return early; }
    int mistakes() { return mistakes; }
    String phase() { return early ? "mistake" : "dash"; }
    void reset() { active = false; }

    boolean press(SkillRun r, SkillContext c, IntentSink out, TierTable tiers, boolean swap, boolean aimed) {
        var m = c.snap.mace;
        if (!swap && !MaceKit.holding(c.snap, m.spear)) {
            MaceKit.select(r, out, m.spear);
            return false;
        }
        if (!aimed || !(m.attackCharge >= 1)) return false;
        double chance = swap ? earlyChance(tiers, c.habit) : 0;
        early = chance > 0 && (chance >= 1 || c.rng.nextDouble() < chance);
        if (early) {
            mistakes++;
            MaceKit.click(r, out);
        } else input = MaceKit.attack(r, out, m.spear);
        active = true;
        confirmed = false;
        pressed = c.snap.tick;
        return !early;
    }

    Status finish(SkillRun r, Snapshot s, IntentSink out, int delay, int restore) {
        return finish(r, s, out, delay, restore, MaceKit.airWeapon(s.mace));
    }

    // ROUTELUNGE1228
    Status finish(SkillRun r, Snapshot s, IntentSink out, int delay, int restore, int missed) {
        long elapsed = s.tick - pressed;
        if (early && elapsed == RTT) {
            MaceKit.select(r, out, s.mace.spear);
            return Status.RUNNING;
        }
        if (!early && !confirmed && elapsed >= RTT) {
            confirmed = ItemAttack.lunged(s, pressed, input);
            if (!confirmed) {
                active = false;
                MaceKit.select(r, out, missed);
                return Status.FAILURE;
            }
        }
        if (elapsed < RTT + delay) return Status.RUNNING;
        active = false;
        MaceKit.select(r, out, restore);
        return early ? Status.FAILURE : Status.SUCCESS;
    }
}
