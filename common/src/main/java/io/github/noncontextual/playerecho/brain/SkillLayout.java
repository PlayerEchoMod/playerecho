package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.SkillRegistry.Entry;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.MountRole;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.style.AttackRoster;
import io.github.noncontextual.playerecho.brain.skill.style.FightStyle;

import java.util.Map;
import java.util.function.BooleanSupplier;


import static io.github.noncontextual.playerecho.brain.SkillRegistry.Stage.AIR;
import static io.github.noncontextual.playerecho.brain.SkillRegistry.Stage.BODY;
import static io.github.noncontextual.playerecho.brain.SkillRegistry.Stage.HEAD;
import static io.github.noncontextual.playerecho.brain.SkillRegistry.Stage.FIGHT_COMMAND;
import static io.github.noncontextual.playerecho.brain.SkillRegistry.Stage.READS_FIGHT;
import static io.github.noncontextual.playerecho.brain.SkillRegistry.Stage.SUSTAIN;
import static io.github.noncontextual.playerecho.brain.SkillRegistry.Stage.TAIL;

/** S2c §2.1 */
public final class SkillLayout {
    private SkillLayout() {}

    /*
     * 挂载角色（brain_model §9 N1 不一致率观测；§10 N2 门控开时 NEED 类不服务当前需要即不跑）。拉开的做法（逃生挂载里的珍珠 / 风弹 / 直飞 / 疾跑击退、
     * 步行后撤）服务避险与回血的「拉开再吃」（R_AVOID，v3_contracts §6 M5-A：每次运行只为一个需要），进食 / 喷治疗 / 修甲只服务回血，脱网只服务避险，
     * 交战只服务打，补给只服务补给。战前满血补吸收（附魔金苹果 topUp）不靠"吃也服务打"：Sustain.maintains 按维持类放行
     */
    public static final MountRole R_HEAL = MountRole.need(Need.HEAL), R_AVOID = MountRole.need(Need.AVOID, Need.HEAL), R_FIGHT = MountRole.need(Need.FIGHT),
            R_SUPPLY = MountRole.need(Need.SUPPLY), R_COMMAND = MountRole.need(Need.COMMAND), R_IDLE = MountRole.need(Need.IDLE);
    /**
     * 能为补给拉开的挂载：避险 / 回血「拉开再吃」之外，也是补给被近敌挡着时「先拉开再开盒」的做法。步行后撤（RetreatGap.supply，补给下兜底层 2）；
     * 逃生挂载里只有士兵珍珠声明补给（SoldierPearlEscape.supply，补给下兜底层 1，先于步行后撤），其余做法补给下不进候选，
     * 补给下只在珍珠被选中时放行（Brain.allowed）。补给盒可行时两者都不抽（补给盒兜底层 0）
     */
    public static final MountRole R_RETREAT = MountRole.need(Need.AVOID, Need.HEAL, Need.SUPPLY);
    /** 脱网（v3.1 §3「网 + 残血」行、§6 (e)，M5-A）：只服务避险，不是回血的「拉开再吃」；被网困住时以维持类在别的需要下照跑 */
    public static final MountRole R_UNTRAP = MountRole.need(Need.AVOID);

    /** 门边平台：执行命令与闲置都服务（站在门边不走的兵也补环格，legacy_migration S1） */
    public static final MountRole R_STATION = MountRole.need(Need.COMMAND, Need.IDLE);

    /**
     * 指令技能（legacy_migration S1，v3_contracts §1.7）：执行命令 / 闲置的正式候选，挂在原旧命令段的位置（LEGACY 20 起，同 band 先后不变：起飞在前、Idle 在后）。
     * 先后 = 原路由顺序；谁接活由主技能选择的兜底层定（CommandSkill.fallback：门边平台 0 &lt; 过门 1 &lt; 跟随起飞 2 &lt; 跟随 / 移动到 / 归队 3；闲置下门边平台 0 &lt; 站住 1 &lt; 漫步 2）
     */
    public static final java.util.List<String> COMMAND_CANDIDATES = java.util.List.of("endRing", "portalFollow", "follow", "moveTo", "regroup", "wander", "stand");

    /** S2c §2.4 */
    public interface Parts {
        Skill skill(String id);

        Rng rng(String stream);

        ProfParams prof(String key);

        HabitView habit(String key);

        SkillGates gates();

        default BooleanSupplier gate(String id) { return gates().gate(id); }

        default BooleanSupplier maceGear(boolean finish) { return gates().maceGear(finish); }
    }

    /** 按名字查表的零件；缺键抛（挂载参数可以登记为 null = 显式档 0）；门由 gates 按条目 id 给 */
    public static Parts parts(Map<String, Skill> skills, Map<String, Rng> rngs, Map<String, ProfParams> profs, Map<String, HabitView> habits,
                              SkillGates gates) {
        return new Parts() {
            public Skill skill(String id) { return need(skills, id, "skill"); }

            public Rng rng(String stream) { return need(rngs, stream, "rng stream"); }

            public ProfParams prof(String key) {
                if (!profs.containsKey(key)) throw new IllegalArgumentException("skill layout: no tier params '" + key + "'");
                return profs.get(key);
            }

            public HabitView habit(String key) { return need(habits, key, "habit view"); }

            public SkillGates gates() { return gates; }
        };
    }

    private static <T> T need(Map<String, T> m, String key, String what) {
        T v = m.get(key);
        if (v == null) throw new IllegalArgumentException("skill layout: no " + what + " '" + key + "'");
        return v;
    }

    public static SkillRegistry register(SkillRegistry r, Parts k, AttackRoster.Mounts attacks) {
        Rng unit = k.rng("unit"), slotRng = k.rng("slot");
        HabitView habit = k.habit("unit"), maceHabit = k.habit("mace");
        ProfParams eat = k.prof("eat"), shield = k.prof("shield"), combo = k.prof("combo"), aim = k.prof("aim");
        Skill slot = k.skill("slot"), descend = k.skill("descend"), bowl = k.skill("bowl"), escape = k.skill("escape"), jumpReset = k.skill("jumpReset"),
                shieldReact = k.skill("shieldReact"), comboBreak = k.skill("comboBreak"), aimTrack = k.skill("aimTrack");
        // S2c §2.1
        r.add(Entry.of("totem", k.skill("totem")).band(Band.REFLEX).habit(habit).rng(unit)
                .role(MountRole.REFLEX).at(HEAD, 20));
        r.add(Entry.of("maceDefence", k.skill("maceDefence")).band(Band.REFLEX).habit(habit).rng(k.rng("defence"))
                .freeze(k.gate("maceDefence")).role(MountRole.REFLEX).at(HEAD, 30));
        r.add(Entry.of("normalizer", k.skill("normalizer")).band(Band.BASELINE).habit(habit).rng(unit).role(MountRole.POSTURE).at(HEAD, 40));
        // v3_contracts §9
        r.add(Entry.of("loadout", k.skill("loadout")).band(Band.MAIN).habit(maceHabit).rng(unit)
                .freeze(k.gate("loadout")).role(MountRole.POSTURE).at(AIR, 10));
        // 出锤反射常驻（AirSmash 类注释：不受任何技能槽门控）：挂成 R_FIGHT 时切到避险 / 回血就被门控挂起，空中段到触及不出锤（fix-designs R5-1）；
        // 弹起后接不接着砸由 MaceAir.bounced 比
        r.add(Entry.of("smash", k.skill("smash")).band(Band.STRIKE).habit(maceHabit).rng(k.rng("smash")).gated(k.maceGear(false))
                .gated(k.gate("smash")).role(MountRole.REFLEX).at(AIR, 40));
        // S2c §2.4
        r.add(Entry.of("recovery", k.skill("recovery")).band(Band.ESCAPE).habit(maceHabit).rng(k.rng("recovery")).role(MountRole.CARRIER).at(AIR, 50));
        // 两处 Engage 挂载都用实体门限制发招。候选层保留旧表首 tick 的门缓存语义。
        // Engage 逃生情境的挂载排在进食之前（R7）
        r.add(Entry.of("engageSlotEscape", slot).band(Band.MAIN).habit(maceHabit).rng(slotRng).gated(k.maceGear(true)).freeze(k.gate("engageSlotEscape")).role(R_AVOID)
                .at(AIR, 60));
        // ---- 增益药 → 进食 → 拉开 → 补给 → 隐身
        // 增益药排在 Sustain 之前（R10）：本 tick 要丢治疗时 Sustain 不开新的一口。仍是姿态：治疗那一份的回血可行性由末尾的 buffHeal 报
        r.add(Entry.of("buff", k.skill("buff")).band(Band.COMMAND).habit(habit).rng(unit).role(MountRole.POSTURE).at(SUSTAIN, 10));
        r.add(Entry.of("sustain", k.skill("sustain")).band(Band.MAIN).prof(eat).habit(habit).rng(unit)
                .gated(k.gate("sustain")).role(R_HEAL)
                .at(SUSTAIN, 20).after("buff", "engageSlotEscape"));
        // 步行后撤排在 Sustain 之后（R1）、近战段之前（R2）；M5-A 起是避险 / 回血「拉开再吃」的兜底做法，也为补给拉开（R_RETREAT）
        r.add(Entry.of("retreat", k.skill("retreat")).band(Band.MAIN).prof(eat).habit(habit).rng(unit).gated(k.gate("retreat")).role(R_RETREAT)
                .at(SUSTAIN, 30).after("sustain"));
        r.add(Entry.of("restock", k.skill("restock")).band(Band.COMMAND).habit(habit).rng(unit).role(R_SUPPLY).at(SUSTAIN, 40));
        // 补给先于隐身（R9）；W5R splash_gate：服务 SUPPLY（战后进效用比，交战中靠 maintains 照常当场取药）
        r.add(Entry.of("invisibility", k.skill("invisibility")).band(Band.COMMAND).habit(habit).rng(unit).role(R_SUPPLY)
                .feasible(SkillClaims.Item.SPLASH_INVISIBILITY.has).at(SUSTAIN, 50).after("restock"));
        // S2c §2.2
        r.add(Entry.of("engageSlot", slot).band(Band.MAIN).habit(maceHabit).rng(slotRng).gated(k.maceGear(true)).freeze(k.gate("engageSlot")).role(R_FIGHT)
                .at(BODY, 10).after("sustain"));
        r.add(Entry.of("lift", k.skill("lift")).band(Band.COMMAND).habit(maceHabit).rng(unit).freeze(k.gate("lift")).role(R_COMMAND).at(BODY, 20));
        r.add(Entry.of("descend", descend).band(Band.ESCAPE).habit(habit).rng(unit).freeze(k.gate("descend")).role(MountRole.CARRIER)
                .at(BODY, 30));
        // 龙来时站返回门碗内侧（end_campaign §2.4）：只抢走路通道，视角与出手照旧归近战段
        r.add(Entry.of("bowl", bowl).band(Band.ESCAPE).habit(habit).rng(unit).freeze(k.gate("bowl")).role(MountRole.CONSTRAINT).at(BODY, 40));
        r.add(Entry.of("escape", escape).band(Band.ESCAPE).habit(habit).rng(unit).gated(k.gate("escape")).role(R_RETREAT).at(BODY, 50));
        // 弓打法 = BowShot 本身（FightStyle）。弓挂在旧近战段之前：同在 MAIN，注册在前的先拿移动 / 视角 / 快捷栏；在 Sustain、拉开之后，进食照旧先拿快捷栏与右键
        r.add(Entry.of("bow", k.skill("bow")).band(Band.MAIN).habit(habit).rng(unit).gated(k.gate("bow")).role(R_FIGHT)
                .at(BODY, 60).after("sustain", "retreat"));
        // ---- 车道（s2_design S2a）：原旧近战段在任何需要下都做的两件，打法挂载之前。出门持腿的那一 tick 打法的门关（同改前出门后当 tick 返回），
        // 同 tick 稍后的指令技能读 leavingPortal 不动（B8）；姿态在打法之前写快捷栏 / 右键，同 band 先拿（改前在近战段体内最先做）
        r.add(Entry.of("portalExit", k.skill("portalExit")).band(Band.MAIN).habit(habit).rng(unit)
                .gated(k.gate("portalExit")).role(MountRole.BACKGROUND).at(SkillRegistry.Stage.PREPARE_FIGHT, 5));
        r.add(Entry.of("postureKeep", k.skill("postureKeep")).band(Band.MAIN).habit(habit).rng(unit).role(MountRole.BACKGROUND)
                .at(SkillRegistry.Stage.PREPARE_FIGHT, 6).after("portalExit"));
        for (int i = 0; i < attacks.independent().size(); i++) {
            var attack = attacks.independent().get(i);
            FightStyle style = attack.style();
            k.gates().attack(style);
            MountRole role = style instanceof FightStyle.Hand ? MountRole.POSTURE : R_FIGHT;
            r.add(Entry.attack(style).band(Band.MAIN).habit(habit)
                    .rng(attack.rng()).gated(k.gate(style.id())).role(role).at(SkillRegistry.Stage.ATTACK, i));
        }
        // S2b §2 / S2c §2.7
        r.add(Entry.of("fight", attacks.fight()).band(Band.MAIN).habit(habit).rng(unit).gated(k.gate("fight")).role(R_FIGHT).at(FIGHT_COMMAND, 10)
                .after("buff", "sustain", "retreat", "restock", "invisibility", "descend", "escape", "bow", "portalExit"));
        // ---- 指令技能（legacy_migration S1）：执行命令 / 闲置的正式候选，接在旧命令段的位置（同 band：起飞在前、Idle 在后）。赶路三者是腿的正式持有者，
        // 挂注册表门（打断表：回血 / 补给 / 喝药 / 修甲 / 捡东西开始时挂起它们）；其余只写停顿或进门 / 搭环格，不挂门。不抽签（只用公共部分的攻击原子）
        r.add(Entry.of("endRing", k.skill("endRing")).band(Band.COMMAND).habit(habit).rng(unit).role(R_STATION).at(FIGHT_COMMAND, 30).after("fight"));
        r.add(Entry.of("portalFollow", k.skill("portalFollow")).band(Band.COMMAND).habit(habit).rng(unit).role(R_COMMAND).at(FIGHT_COMMAND, 40));
        for (String id : new String[]{"follow", "moveTo", "regroup"})
            r.add(Entry.of(id, k.skill(id)).band(Band.COMMAND).habit(habit).rng(unit).gated(k.gate(id))
                    .role(R_COMMAND).at(FIGHT_COMMAND, id.equals("follow") ? 50 : id.equals("moveTo") ? 60 : 70));
        r.add(Entry.of("stand", k.skill("stand")).band(Band.COMMAND).habit(habit).rng(unit).role(R_STATION).at(FIGHT_COMMAND, 80));
        r.add(Entry.of("wander", k.skill("wander")).band(Band.COMMAND).habit(habit).rng(unit).role(R_STATION).at(FIGHT_COMMAND, 90));
        // R4 / S2c §2.3
        r.add(Entry.of("idle", k.skill("idle")).band(Band.COMMAND).habit(habit).rng(k.rng("idle")).role(R_IDLE)
                .at(READS_FIGHT, 10).after("wander"));
        r.add(Entry.of("jumpReset", jumpReset).band(Band.REFLEX).prof(k.prof("jumpReset")).habit(habit).rng(unit).freeze(k.gate("jumpReset")).role(MountRole.REFLEX).tierOptional()
                .at(READS_FIGHT, 20).after("fight"));
        r.add(Entry.of("shieldReact", shieldReact).band(Band.REFLEX).prof(shield).habit(habit).rng(unit).freeze(k.gate("shieldReact")).role(MountRole.REFLEX).tierOptional()
                .at(READS_FIGHT, 30).after("fight"));
        // 防连击排在 JumpReset 之后（同 band 同时要跳时按注册顺序归 JumpReset）、逃生之后（珍珠申请下一 tick 由逃生挂载接）
        r.add(Entry.of("comboBreak", comboBreak).band(Band.REFLEX).prof(combo).habit(habit).rng(unit).freeze(k.gate("comboBreak")).role(MountRole.REFLEX)
                .at(READS_FIGHT, 40).after("jumpReset", "escape"));
        // 近战打法的零件：出手、疾跑尾段、卡距离、侧移、瞄准各占原位（R4、R11），读在跑的打法写的阶段
        r.add(Entry.of("engage", k.skill("engage")).band(Band.MAIN).habit(habit).rng(unit).freeze(k.gate("engage")).role(R_FIGHT)
                .at(READS_FIGHT, 50).after("fight"));
        r.add(Entry.of("sprintTail", k.skill("sprintTail")).band(Band.MAIN).habit(habit).rng(unit).freeze(k.gate("sprintTail")).role(R_FIGHT)
                .at(READS_FIGHT, 60).after("fight"));
        // fix-designs R6-3
        r.add(Entry.of("crowd", k.skill("crowd")).band(Band.MAIN).habit(habit).rng(k.rng("crowd")).role(R_FIGHT)
                .at(READS_FIGHT, 65).after("fight"));
        r.add(Entry.of("keepRange", k.skill("keepRange")).band(Band.MAIN).habit(habit).rng(unit).freeze(k.gate("keepRange")).role(R_FIGHT)
                .at(READS_FIGHT, 70).after("fight"));
        r.add(Entry.of("strafe", k.skill("strafe")).band(Band.PARALLEL).prof(k.prof("strafe")).habit(habit).rng(unit).freeze(k.gate("strafe"))
                .role(R_FIGHT).tierOptional().at(READS_FIGHT, 80));
        // S3-2 D5：有锤时也挂盾的使用（kit 有盾才动：两个技能都先看副手是不是盾）
        r.add(Entry.of("shieldUse", k.skill("shieldUse")).band(Band.PARALLEL).prof(shield).habit(habit).rng(unit).freeze(k.gate("shieldUse"))
                .role(MountRole.POSTURE).tierOptional().at(READS_FIGHT, 120).after("fight"));
        r.add(Entry.of("crossbow", k.skill("crossbow")).band(Band.BASELINE).habit(habit).rng(unit).role(MountRole.POSTURE).at(READS_FIGHT, 130));
        r.add(Entry.of("aimTrack", aimTrack).band(Band.BASELINE).prof(aim).habit(habit).rng(unit).freeze(k.gate("aimTrack")).role(MountRole.BACKGROUND).at(READS_FIGHT, 140));
        // 注册顺序只在同 band 同 subPriority 时起作用，放后面不改已有技能之间的先后
        r.add(Entry.of("compose", k.skill("compose")).band(Band.BASELINE).habit(habit).rng(k.rng("compose")).role(MountRole.BACKGROUND)
                .at(READS_FIGHT, 150).after("fight"));
        // ---- 挂在最后，不改已有技能的注册顺序：捡东西（S3-2 D6）、被网困住时脱网的（自己那条流）、经验修补；回血薄挂载
        // 捡东西服务补给（M5-S；N3 §2.1 表）：作者裁定①「缺什么可以是情境」后，"地上有缺的东西"是情境 wantedItemNearby，补给需要下按主技能选择开始
        r.add(Entry.of("pickup", k.skill("pickup")).band(Band.COMMAND).habit(habit).rng(unit).role(R_SUPPLY).at(TAIL, 10));
        // 被网困住时脱网的：第 3 步起有挂载门（T2：回血 / 逃生 / 下高处 / 换图腾开始时挂起脱网）。M5-A 起是避险的做法（网 + 残血先脱网，v3.1 §6 (e)），
        // 被网困住时以维持类在别的需要下照跑（同改前姿态）
        r.add(Entry.of("webEscape", k.skill("webEscape")).band(Band.ESCAPE).habit(habit).rng(k.rng("web")).gated(k.gate("webEscape")).role(R_UNTRAP).at(TAIL, 20));
        // 经验修补服务回血（N3 §2.1 / §2.5：护甲 ≤ 15% = armorLow 让回血成立）；经验瓶与修补附魔只进可行性；修到一半由 MendRepair.maintains 修完
        r.add(Entry.of("mend", k.skill("mend")).band(Band.COMMAND).habit(habit).rng(unit).role(R_HEAL)
                .feasible(SkillClaims.Item.XP_MENDING.has).at(TAIL, 30));
        // 回血做法「喷治疗」（M5-A）：增益药拆成两份实例，姿态那一份（buff）管抗火 / 力量 / 迅捷，这一份只管治疗药、被选中才丢。
        // 挂在最后，不改已有挂载的注册顺序；不抽签
        r.add(Entry.of("buffHeal", k.skill("buffHeal")).band(Band.COMMAND).habit(habit).rng(unit).role(R_HEAL)
                .feasible(SkillClaims.Item.SPLASH_HEAL.has).at(TAIL, 50));
        // 仪式 v2 的姿态车道（ceremony_v2 实现 3）：挂在最后，不改已有注册顺序；仪式不生效时不交任何意图，生效时其余非命令 / 闲置挂载由大脑挂起
        r.add(Entry.of("ceremony", k.skill("ceremony")).band(Band.COMMAND).habit(habit).rng(unit).role(MountRole.POSTURE).at(TAIL, 60));
        // 防爆（design/blast_defence.md §6）：保命层的反射，同防锤；挂在最后，不改已有挂载的注册顺序；自己一条流（blast，只在有爆炸威胁时抽）
        r.add(Entry.of("blastDefence", k.skill("blastDefence")).band(Band.REFLEX).habit(habit).rng(k.rng("blast"))
                .role(MountRole.REFLEX).at(TAIL, 70));
        // 交战里的放网（design/web_play.md §5 W-A）：反射角色、ESCAPE band（压过打法的视角 / 快捷栏 / 右键，让给保命层的举盾与防爆）；挂在最后，不改已有挂载的注册顺序；
        // 自己一条流（webPlay，只在要判的那一刀抽）
        r.add(Entry.of("webPlay", k.skill("webPlay")).band(Band.ESCAPE).habit(habit).rng(k.rng("webPlay"))
                .role(MountRole.REFLEX).at(TAIL, 80));
        // 着火倒水（SITUATIONS S20）：同增益药的姿态；挂在最后，不改已有注册顺序，不抽签
        r.add(Entry.of("douse", k.skill("douse")).band(Band.COMMAND).habit(habit).rng(unit).role(MountRole.POSTURE).at(TAIL, 90));
        // v3.1 §2.4（M1-c）：需要类挂载的可行性还要门开始得了（SkillGates.start；换需要会放下的技能不算挡）。执行命令与闲置不接：命令的执行者仍是
        // 旧命令段（BACKGROUND，不进候选），起飞的门关着不等于命令做不了（M4 COMMAND 候选落地时再接）；闲置是兜底，不判不可行
        for (Entry e : r.entries())
            if (e.skill instanceof Skill.HandOffer || e.role != null && e.role.kind() == MountRole.Kind.NEED
                    && !e.role.serves(Need.COMMAND) && !e.role.serves(Need.IDLE))
                e.start(k.gates().start(e.id()));
        return r;
    }
}
