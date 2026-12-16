package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;

import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.escape.GapTechnique;

import java.util.Set;

/**
 * 锤兵空中逃生（fix-designs R6-5）：避险 / 回血的正式做法 escape:maceAir，由 EngageSlot（TechniqueHost）给出、经锤列逃生位（R_AVOID）进候选。
 * 可行 = 空战宏在滑翔、此刻会转去逃（MaceAir.escapes，与 willEscape 同一判据：需要按被问的那个算）、有逃生走廊；回血另要直接回血手段（同拉开做法，C5）。
 * 胸甲跳砸出手前不可行（残血弹起后的逃生由 AirStrike 转，逃生段在做时照算可行）。
 * 执行不在这里：被选中后宿主挂载放行，同一个锤宏在需要换成避险 / 回血时自己转 escape.glide（同一实例续做），逃生段在做时照算可行。
 * 地面（没有空战宏在空中）不可行——EngageSlot 挂 R_AVOID 不让避险 / 回血可行（R5-7c）照旧
 */
public final class MaceAirEscape implements Skill {
    public static final String ID = "escape:maceAir";
    private static final Range NONE = new Range(0, 0);

    /** 宿主（EngageSlot）报的锤宏状态 */
    public interface Macro {
        /** 锤宏在逃生段（这一次空中逃生在做） */
        boolean escaping();

        /** 需要 n 下锤宏此刻会在空中转去逃 */
        boolean escapes(SkillContext c, Need n);
    }

    private final Macro macro;

    public MaceAirEscape(Macro macro) {
        this.macro = macro;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Set<Purpose> purposes() {
        return Set.of(Purpose.ESCAPE);
    }

    @Override
    public Need serves() {
        return Need.AVOID;
    }

    @Override
    public boolean servesNeed(Need n) {
        return n == Need.AVOID || n == Need.HEAL;
    }

    /** 同拉开做法（GapTechnique）：避险 / 回血下与别的做法同一层，按期望血量差（风弹自弹几 tick 离地；回血下 = 拉开再吃） */
    @Override
    public int fallback(Need n) {
        return 0;
    }

    @Override
    public double selectionFactor(io.github.noncontextual.playerecho.brain.skill.SkillContext c) {
        double t = GapTechnique.WIND_EXPOSURE;
        String wind = io.github.noncontextual.playerecho.brain.core.ItemIds.WIND;
        return io.github.noncontextual.playerecho.brain.skill.style.NeedValue.factor(c.snap.need == Need.HEAL
                ? io.github.noncontextual.playerecho.brain.skill.style.NeedValue.gapThenEat(c.snap, t, wind)
                : io.github.noncontextual.playerecho.brain.skill.style.NeedValue.escape(c.snap, t, wind));
    }

    @Override
    public double preference(HabitView h) {
        return h == null ? 1 : MaceKit.flightShare(h);
    }

    @Override
    public int tier(HabitView h) {
        return h == null ? 3 : MaceKit.flightTier(h);
    }

    @Override
    public boolean feasible(SkillContext c, Need n) {
        if (macro.escaping()) return true;
        return macro.escapes(c, n) && (n != Need.HEAL || GapTechnique.healMeans(c.snap));
    }

    @Override
    public boolean ready(SkillContext c) {
        return feasible(c, c.snap.need);
    }

    @Override
    public double suitability(SkillContext c) {
        return 1;
    }

    @Override
    public Range effectiveRange(SkillContext c) {
        return NONE;
    }

    @Override
    public boolean countsForNear() {
        return false;
    }

    @Override
    public SkillRun start(SkillContext c) {
        throw new UnsupportedOperationException("escape:maceAir runs inside the mace macro (EngageSlot)");
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        return Status.RUNNING;
    }

    @Override
    public Interruptibility interruptibility(SkillRun r) {
        return Interruptibility.ANY;
    }
}
