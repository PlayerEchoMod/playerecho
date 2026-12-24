package io.github.noncontextual.playerecho.brain.skill;

import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.Situation;

import java.util.HashMap;
import java.util.Map;
import io.github.noncontextual.playerecho.brain.core.Purpose;

/** 技能的一次运行；start() 抽好的参数存在这里，整次执行内不变（§4.4） */
public class SkillRun implements IntentOwner {
    public static final int MAX_DENIED = 3;
    /** 参数键：这次 FAILURE 的失败冷却（tick）；没写按本兵 select.failCooldown（0.9.3 F5c 绕背放弃 100） */
    public static final String FAIL_COOLDOWN = "failCooldown";

    public final Skill skill;
    public final Purpose purpose;
    private final Band band;
    private final int regOrder;
    public final long startTick;
    public final Situation startedIn;
    public int step;
    public int deniedTicks;
    /** 带左键的捆被拒的累计次数（MainSlot 据此判断上一 tick 交的出手有没有分到通道，§5.4） */
    public int attackDenied;
    /** 时间线执行器写入；NO_PLAN = 下一次攻击时刻依赖对手状态或没有攻击步 */
    public long plannedAttack = NO_PLAN;
    private final Map<String, Double> params = new HashMap<>();

    public SkillRun(Skill skill, Purpose purpose, Band band, int regOrder, long startTick, Situation startedIn) {
        this.skill = skill;
        this.purpose = purpose;
        this.band = band;
        this.regOrder = regOrder;
        this.startTick = startTick;
        this.startedIn = startedIn;
    }

    @Override public String inputName() { return skill.id(); }
    @Override public boolean combatMovement() { return purpose == Purpose.ATTACK || purpose == Purpose.ENGAGE; }

    public SkillRun param(String key, double value) {
        params.put(key, value);
        return this;
    }

    public double param(String key) {
        Double v = params.get(key);
        if (v == null) throw new IllegalStateException(skill.id() + " param " + key);
        return v;
    }

    public boolean has(String key) {
        return params.containsKey(key);
    }

    @Override
    public Band band() {
        return band;
    }

    @Override
    public int regOrder() {
        return regOrder;
    }

    @Override
    public void denied(Intent intent) {
        if (intent.has(Channel.MOUSE_L)) attackDenied++;
        skill.denied(this, intent);
    }

    @Override
    public long plannedAttackTick() {
        return plannedAttack;
    }

    public boolean deniedTooLong() {
        return deniedTicks > MAX_DENIED;
    }
}
