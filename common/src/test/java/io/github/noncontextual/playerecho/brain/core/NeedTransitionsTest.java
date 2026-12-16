package io.github.noncontextual.playerecho.brain.core;

import io.github.noncontextual.playerecho.brain.core.NeedLayer.Cause;
import io.github.noncontextual.playerecho.brain.core.NeedTransitions.Fate;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/** N3 §2.3：brain_model §5 打断表 = need_transitions.json；表序第一条匹配、缺省挂起、非换需要的行不参与 */
class NeedTransitionsTest {
    private static final long VOID = 1L << SituationTags.index("voidOrLethalFall");

    @Test
    void shippedTableCoversEverySection5RowAndDefaultsToSuspend() {
        NeedTransitions t = NeedTransitions.get();
        assertEquals(Fate.SUSPEND, t.fallback());
        Set<String> refs = new TreeSet<>();
        for (NeedTransitions.Row r : t.rows()) refs.add(r.ref());
        for (int i = 1; i <= 14; i++) assertTrue(refs.contains("§5-" + i), "brain_model §5 row " + i + " missing");
    }

    @Test
    void shippedTableFates() {
        NeedTransitions t = NeedTransitions.get();
        // 回血：吃完按挂起（不打断在吃的那一口），此路不通放弃
        assertEquals(Fate.SUSPEND, t.fate(Need.HEAL, Need.FIGHT, Cause.SATISFIED, 0));
        assertEquals(Fate.ABANDON, t.fate(Need.HEAL, Need.FIGHT, Cause.INFEASIBLE, 0));
        assertEquals(Fate.ABANDON, t.fate(Need.HEAL, Need.AVOID, Cause.INFEASIBLE, 0));
        // 打 → 归队：目标没了放弃；被命令超过（未写的组合）缺省挂起
        assertEquals(Fate.ABANDON, t.fate(Need.FIGHT, Need.COMMAND, Cause.SATISFIED, 0));
        assertEquals(Fate.SUSPEND, t.fate(Need.FIGHT, Need.COMMAND, Cause.OUTRANKED, 0));
        assertEquals(Fate.SUSPEND, t.fate(Need.COMMAND, Need.FIGHT, Cause.OUTRANKED, 0));
        assertEquals("§5-5", t.row(Need.COMMAND, Need.FIGHT, Cause.OUTRANKED, 0).ref());
        // 致死预测：任意 → 避险挂起，先于"回血此路不通放弃"那一行
        assertEquals("§5-1", t.row(Need.HEAL, Need.AVOID, Cause.INFEASIBLE, VOID).ref());
        assertEquals(Fate.SUSPEND, t.fate(Need.HEAL, Need.AVOID, Cause.INFEASIBLE, VOID));
        // 补给 → 命令：放弃单个补给任务是技能层的事（applies = skill），换需要时缺省挂起
        assertEquals(Fate.SUSPEND, t.fate(Need.SUPPLY, Need.COMMAND, Cause.SATISFIED, 0));
        assertNull(t.row(Need.SUPPLY, Need.COMMAND, Cause.SATISFIED, 0));
    }

    /** v3_contracts §7：打 → 执行命令记归队原因；出界先于目标没了，首领离开维度最先（挂起不放弃）；别的切换不开归队 */
    @Test
    void fightToCommandRecordsTheReturnReason() {
        NeedTransitions t = NeedTransitions.get();
        long out = 1L << SituationTags.index("outOfScope"), left = 1L << SituationTags.index("leaderLeftWorld");
        assertEquals(ReturnCommitment.Reason.TARGET_LOST, t.reason(Need.FIGHT, Need.COMMAND, Cause.SATISFIED, 0));
        assertEquals(ReturnCommitment.Reason.OUT_OF_SCOPE, t.reason(Need.FIGHT, Need.COMMAND, Cause.SATISFIED, out));
        assertEquals(Fate.ABANDON, t.fate(Need.FIGHT, Need.COMMAND, Cause.SATISFIED, out));
        assertEquals(ReturnCommitment.Reason.LEADER_LEFT_WORLD, t.reason(Need.FIGHT, Need.COMMAND, Cause.SATISFIED, left | out));
        assertEquals(ReturnCommitment.Reason.LEADER_LEFT_WORLD, t.reason(Need.FIGHT, Need.COMMAND, Cause.OUTRANKED, left));
        assertEquals(Fate.SUSPEND, t.fate(Need.FIGHT, Need.COMMAND, Cause.OUTRANKED, left), "WS-A：首领回来按前提恢复");
        assertNull(t.reason(Need.FIGHT, Need.COMMAND, Cause.OUTRANKED, out), "被超过且首领在：不是归队");
        assertNull(t.reason(Need.FIGHT, Need.IDLE, Cause.SATISFIED, out), "打完就在阵位上（执行命令不成立）：不开归队");
        assertNull(t.reason(Need.HEAL, Need.COMMAND, Cause.SATISFIED, out));
        assertNull(t.reason(Need.COMMAND, Need.FIGHT, Cause.OUTRANKED, 0));
        assertThrows(IllegalArgumentException.class, () -> parse("{\"from\": \"fight\", \"to\": \"command\", \"fate\": \"abandon\", \"reason\": \"bored\"}"));
    }

    /** fix-designs B3：deny 行 = 不许切入（需要层在 when 成立时不让 to 参选）；去向 / 归队原因查询跳过它 */
    @Test
    void denyRowsForbidTheSwitchAndAreSkippedByFateLookups() {
        NeedTransitions t = NeedTransitions.get();
        long back = 1L << SituationTags.index("returnDefending");
        assertTrue(t.denies(Need.COMMAND, Need.SUPPLY, back));
        assertTrue(t.denies(Need.IDLE, Need.SUPPLY, back));
        assertFalse(t.denies(Need.COMMAND, Need.SUPPLY, 0), "not returning defend-only: supply may cut in");
        assertFalse(t.denies(Need.COMMAND, Need.FIGHT, back));
        assertFalse(t.denies(Need.COMMAND, Need.HEAL, back));
        assertEquals(Fate.SUSPEND, t.fate(Need.COMMAND, Need.SUPPLY, Cause.OUTRANKED, back));
        assertNull(t.row(Need.COMMAND, Need.SUPPLY, Cause.OUTRANKED, back));
        assertThrows(IllegalArgumentException.class, () -> parse("{\"from\": \"command\", \"to\": \"*\", \"fate\": \"deny\"}"), "deny needs a concrete to");
        assertThrows(IllegalArgumentException.class, () -> parse("{\"from\": \"command\", \"to\": \"supply\", \"cause\": \"outranked\", \"fate\": \"deny\"}"));
    }

    @Test
    void malformedRowsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> parse("{\"from\": \"sleep\", \"to\": \"*\", \"fate\": \"suspend\"}"));
        assertThrows(IllegalArgumentException.class, () -> parse("{\"from\": \"heal\", \"to\": \"*\", \"fate\": \"pause\"}"));
        assertThrows(IllegalArgumentException.class, () -> parse("{\"from\": \"heal\", \"to\": \"*\", \"when\": \"noSuchTag\", \"fate\": \"suspend\"}"));
        assertThrows(IllegalArgumentException.class, () -> parse("{\"from\": \"heal\", \"to\": \"*\", \"cause\": \"bored\", \"fate\": \"suspend\"}"));
        assertThrows(IllegalArgumentException.class, () -> parse("{\"from\": \"fight\", \"to\": \"fight\", \"fate\": \"replace\"}"), "same need without applies");
        assertEquals(Fate.REPLACE, parse("{\"from\": \"fight\", \"to\": \"fight\", \"fate\": \"replace\", \"applies\": \"target\"}").rows().get(0).fate());
        NeedTransitions t = NeedTransitions.parse(JsonParser.parseString("{\"rows\": []}").getAsJsonObject());
        assertEquals(Fate.SUSPEND, t.fate(Need.FIGHT, Need.HEAL, Cause.OUTRANKED, 0), "no default key: suspend");
    }

    private static NeedTransitions parse(String row) {
        return NeedTransitions.parse(JsonParser.parseString("{\"default\": \"suspend\", \"rows\": [" + row + "]}").getAsJsonObject());
    }
}
