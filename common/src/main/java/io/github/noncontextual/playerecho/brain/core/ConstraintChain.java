package io.github.noncontextual.playerecho.brain.core;

import java.util.List;
import java.util.UUID;

/**
 * 交战目标的约束过滤（brain_v3_target v3.1 §2.2，v3_contracts §1.1）的纯逻辑：无 MC 类。宿主 TargetLayer 把敌人换成 Seen 交给它，
 * 单测按脚本事实跑目标序列。scope 段 = 每处「这个敌人能不能当目标」都问（retained = 保留当前目标 / 追猎，否则 = 新获取），按表序 AND；
 * acquire 段只在自扫描获取（最近的敌人）时问（攻击指定的现行规则：攻击目标只经亲眼看见或喊话发现）。
 * 约束对需要的影响只经目标（无目标 → FIGHT 前提不成立），不另改需要
 */
public final class ConstraintChain {
    /**
     * 「近期打过我」的窗口（tick）：fix-designs R3-6，同原版 LivingEntity.getAttacker 的保留期（受击后 100 tick 清掉）。
     * 只自卫放行的第二半（DefendOnly）只读 Seen.attackedMe，宿主按这个窗口求（BotUnit.attackedRecently）
     */
    public static final int ATTACKED_WINDOW = 100;

    /**
     * 约束眼里的敌人：只含兵已经合法知道的。known = 看见 / 记得 / 听到 / 受击时的位置（不知道为 null），close = 看得见且够得着，
     * attackedMe = 最近 ATTACKED_WINDOW tick 内打中过我（受击是兵自己感到的，不读隐藏信息）；宿主可惰性求
     */
    public interface Seen {
        int id();

        UUID uuid();

        Vec3 known();

        boolean close();

        boolean attackedMe();
    }

    /** 单测与脚本用的现成事实 */
    public record Fact(int id, UUID uuid, Vec3 known, boolean close, boolean attackedMe) implements Seen {}

    /** 一条约束：生效时才问；allows 只读 Seen 与自己的状态，不改别的状态（FollowScope 只记下本 tick 挡掉过圈外的敌人，归队由需要层开） */
    public interface Rule {
        String id();

        boolean active();

        boolean allows(Seen e, boolean retained);
    }

    private final List<Rule> scope, acquire;

    public ConstraintChain(List<Rule> scope, List<Rule> acquire) {
        this.scope = List.copyOf(scope);
        this.acquire = List.copyOf(acquire);
    }

    public boolean allows(Seen e, boolean retained) {
        for (Rule r : scope) if (r.active() && !r.allows(e, retained)) return false;
        return true;
    }

    /** 挡下它的第一条约束的名字，没有为 null（诊断） */
    public String refusedBy(Seen e, boolean retained) {
        for (Rule r : scope) if (r.active() && !r.allows(e, retained)) return r.id();
        return null;
    }

    public boolean acquirable(Seen e) {
        for (Rule r : acquire) if (r.active() && !r.allows(e, false)) return false;
        return true;
    }

    /**
     * 目标来源（TargetFacts.source）：how = 选中它的那一 tick SimpleTargetPolicy 的来源，attacker = 那一 tick 它刚打中我，
     * ordered = 它是攻击指令的目标。追猎（EXPLICIT）只来自攻击指令 / 独立锤手的追猎，记为指定
     */
    public static TargetSource source(SimpleTargetPolicy.Source how, boolean attacker, boolean ordered) {
        if (how == SimpleTargetPolicy.Source.NONE) return TargetSource.NONE;
        if (ordered) return TargetSource.ORDERED;
        return switch (how) {
            case EXPLICIT -> TargetSource.ORDERED;
            case LEADER -> TargetSource.PROTECT_LEADER;
            case CALLOUT -> TargetSource.HEARD;
            case HIT_BY -> TargetSource.ATTACKER;
            case NEAREST, RETAINED, XHAIR, GROUND_FIRST -> attacker ? TargetSource.ATTACKER : TargetSource.SEEN;
            case NONE -> TargetSource.NONE;
        };
    }

    /**
     * 情境 outOfScope（打 → 执行命令时按它开出界归队、置只自卫承诺）。跟随：只认兵自己在视距圈外（11-07 作者裁定 B2：「归队、只还手」只在兵自己追目标追出
     * 跟随范围时触发，圈内深处挡掉过一个圈外的敌人不算——改前 0.8.9 -5 局战场 32 格内没目标的样本 48% 带只自卫）；驻扎 / 巡逻 / 自由活动的牵引区照旧：
     * 挡掉已知在外线外的敌人或自己在外线外
     */
    public static boolean outOfScope(FollowCombatScope follow, LeashZoneBand leash) {
        return follow.beyond() || leash != null && (leash.rejected() || leash.beyond());
    }

    /**
     * 跟随视距圈（FollowCombatScope）去掉只自卫那一条：唯一的追击上限（v3_contracts §7 第 1 条）。已知在圈外的敌人（保留的或新看见的）挡掉，
     * 并记下「本 tick 挡掉过」（诊断，[regroup] 行）；跟随时它不再是情境 outOfScope（见 outOfScope）。位置未知的不算出界
     */
    public static final class FollowScope implements Rule {
        private final FollowCombatScope s;
        private boolean rejected;

        public FollowScope(FollowCombatScope s) {
            this.s = s;
        }

        /** 每 tick 选目标前清（TargetLayer.select） */
        public void fresh() {
            rejected = false;
        }

        /** 本 tick 挡掉过已知在圈外的敌人 */
        public boolean rejected() {
            return rejected;
        }

        @Override
        public String id() {
            return "follow";
        }

        @Override
        public boolean active() {
            return s.bounded();
        }

        @Override
        public boolean allows(Seen e, boolean retained) {
            Vec3 k = e.known();
            boolean in = s.inside(e.uuid(), k);
            if (!in && k != null) rejected = true;
            return in && (retained || !s.tooFarToPick(e.uuid(), k));
        }
    }

    /**
     * 归队途中只自卫（v3.1 §2.2，v3_contracts §7 第 2 条）：处在只自卫（跟随：FollowCombatScope.defendOnly——只自卫承诺中、首领不在、自己在圈外；
     * 驻扎 / 巡逻 / 自由活动：LeashZoneBand.defendOnly——只自卫承诺中、自己在牵引区外；承诺都是 ReturnCommitment，需要层按出界开；指定攻击的目标除外）
     * 时只取看得见、够得着、且近期打过我的（fix-designs R3-6：作者裁定「边走边还手只对打自己的」；只看够得着时，被放掉的出界靶子走近了也会被当成还手对象）。
     * 放行的贴身攻击者不让需要切到打（hasTarget 不算只自卫的目标），由执行命令的指令技能组合攻击原子还手
     */
    public static final class DefendOnly implements Rule {
        private final FollowCombatScope s;
        private final LeashZoneBand z;

        public DefendOnly(FollowCombatScope s) {
            this(s, null);
        }

        /** z = 牵引区（没有为 null）；跟随时它不生效，驻扎 / 巡逻 / 自由活动时跟随视距圈不生效 */
        public DefendOnly(FollowCombatScope s, LeashZoneBand z) {
            this.s = s;
            this.z = z;
        }

        @Override
        public String id() {
            return "defendOnly";
        }

        @Override
        public boolean active() {
            return s.bounded() || z != null && z.active();
        }

        @Override
        public boolean allows(Seen e, boolean retained) {
            return !defendOnly(e.uuid()) || e.close() && e.attackedMe();
        }

        /** 对这个敌人只自卫（两处任一） */
        public boolean defendOnly(UUID id) {
            return s.defendOnly(id) || z != null && z.defendOnly(id);
        }
    }

    /** 攻击指定（leader_commands §4.2）：攻击目标还没亲眼看见时，不经自扫描获取（只经亲眼看见 attackTick 或喊话） */
    public static final class AttackOrder implements Rule {
        private int unseen = -1;

        /** unseenEntity = 攻击指令的目标、还没看见时的实体编号；没有攻击或已看见为 -1 */
        public void update(int unseenEntity) {
            unseen = unseenEntity;
        }

        @Override
        public String id() {
            return "attack";
        }

        @Override
        public boolean active() {
            return unseen >= 0;
        }

        @Override
        public boolean allows(Seen e, boolean retained) {
            return retained || e.id() != unseen;
        }
    }

    /** 装备托管（v3.1 §2.7 身体模式，LS:584）：托管中只留指令走路，目标层不出目标 */
    public static final class EscrowBody implements Rule {
        private boolean held;

        public void update(boolean held) {
            this.held = held;
        }

        @Override
        public String id() {
            return "escrow";
        }

        @Override
        public boolean active() {
            return held;
        }

        @Override
        public boolean allows(Seen e, boolean retained) {
            return false;
        }
    }
}
