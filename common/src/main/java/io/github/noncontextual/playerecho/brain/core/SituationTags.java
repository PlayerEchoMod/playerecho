package io.github.noncontextual.playerecho.brain.core;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;

/**
 * 情境标签的位号表与求值入口（brain_model §1c、§9 N1）。v3 M2（v3.1 §2.3）起表是 situations.json tags.rows、执行器是 Situations
 * （具名谓词 + 滞回 + 每兵注意延迟）；本类留给需要层与 need_transitions 读位号（index / TABLE / eval 签名不变）。
 * 新增情境 = situations.json 加一行（谓词名在 Situations 的函数表里）+ needs.json 矩阵加一行
 */
public final class SituationTags {
    /**
     * 本兵本 tick 的线：healEnter = 开吃线（情境层用的、已按风格漂移平移的 healAt.enter），escapeHp = 逃逸线（retreatHp.enter，生命 + 吸收），
     * comboHits = 连续受击触发数（escapeExtraTrigger.hitsInRow），invisRefresh = invisibility.refreshBelow；宿主不分类时线为 NaN / MAX，相关标签恒假
     */
    public record Context(double healEnter, double escapeHp, int comboHits, double invisRefresh) {
        public static final Context NONE = new Context(Double.NaN, Double.NaN, Integer.MAX_VALUE, Double.NaN);
    }

    /** test = 不带滞回与注意延迟的原始谓词 */
    public record Tag(String id, BiPredicate<Snapshot, Context> test) {}

    /** 顺序即位号 = situations.json tags.rows；最多 64 行 */
    public static final List<Tag> TABLE;

    static {
        List<Tag> t = new ArrayList<>();
        for (int i = 0; i < Situations.rows().size(); i++) {
            int k = i;
            t.add(new Tag(Situations.rows().get(i).id(), (s, c) -> Situations.raw(k, s, c)));
        }
        TABLE = List.copyOf(t);
    }

    private static final long PRESSED;

    static {
        int i = Situations.id("pressed");
        if (i < 0) throw new IllegalStateException("situation tag pressed missing");
        PRESSED = 1L << i;
    }

    /**
     * 敌压逃生（fix-designs C3，一处定义）：当前需要是避险且情境 pressed 成立（需要层本 tick 抄的标签 needTags）。门表事实 ESCAPE_SIT
     * （锤列 Engage 逃生位、增益药不开始）与空中逃生 AirEscape.needed 同读这一条；致死下落撑起的避险不算（归载体车道 Descend）
     */
    public static boolean pressedAvoid(Snapshot s) {
        return pressedAvoid(s, s.need);
    }

    /** 同一条，需要按 n 算（需要层问「换到 n 可不可行」时 s.need 还是当前需要，fix-designs R6-5） */
    public static boolean pressedAvoid(Snapshot s, Need n) {
        return n == Need.AVOID && (s.needTags & PRESSED) != 0;
    }

    /** enemyNear 的水平距离（格） */
    public static final double ENEMY_NEAR = 6;

    /** armorLow 的耐久比例线（= skills/mendRepair.json startBelow；耐久比例是 float，留 1e-6 余量同 MendRepair） */
    public static final double ARMOR_LOW = 0.15;

    /** targetAttacking 的窗口（tick）：目标最近这么多 tick 内打中过我算「对手在进攻」（AI 助手 11-06 夜代定） */
    public static final int TARGET_ATTACKING = 20;

    /** 攻击者 id 在 lastHit（攻击者 id → 最近一次打中我的 tick）里离 now 几 tick；没有记录为 Integer.MAX_VALUE。宿主写 Snapshot.targetHitAgo 用 */
    public static int hitAgo(java.util.Map<Integer, Integer> lastHit, int id, int now) {
        Integer at = lastHit.get(id);
        return at == null ? Integer.MAX_VALUE : Math.max(0, now - at);
    }

    static boolean armorLow(Snapshot s) {
        for (int i = 0; i < 4; i++) if (s.mend.mending[i] && s.mend.armor[i] <= ARMOR_LOW + 1e-6) return true;
        return false;
    }

    static boolean enemyNear(Snapshot s) {
        for (Snapshot.EnemyView e : s.targets)
            if (e.located() && Math.hypot(e.pos.x() - s.self.pos.x(), e.pos.z() - s.self.pos.z()) <= ENEMY_NEAR) return true;
        return false;
    }

    private SituationTags() {}

    /** 表中下标；没有这一行为 -1 */
    public static int index(String id) {
        return Situations.id(id);
    }

    /**
     * 本兵本 tick 的标签：经快照上的每兵情境状态（Snapshot.situationState：滞回、注意延迟、宿主 bind 的习惯）求，结果也写进 s.tags。
     * 改前已有的标签无滞回无延迟，与改前逐位相同
     */
    public static long eval(Snapshot s, Context c) {
        Situations st = s.situationState;
        return st.eval(s, c, st.habits(), s.tick);
    }

    public static String describe(long bits) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < TABLE.size(); i++) if ((bits & 1L << i) != 0) b.append(b.isEmpty() ? "" : ",").append(TABLE.get(i).id());
        return b.toString();
    }
}
