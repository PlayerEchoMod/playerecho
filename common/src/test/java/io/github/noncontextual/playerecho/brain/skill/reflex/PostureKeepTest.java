package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import org.junit.jupiter.api.Test;

import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

/** S2a 姿态车道（s2_design A7–A9）：预装弩的开始窗口按作者 Q2 / Q6 放宽；手被占着时不做 */
class PostureKeepTest {
    private static PostureKeep.Preload with(int blocking) throws ReflectiveOperationException {
        RecordComponent[] cs = PostureKeep.Preload.class.getRecordComponents();
        Object[] v = new Object[cs.length];
        Class<?>[] t = new Class<?>[cs.length];
        for (int i = 0; i < cs.length; i++) {
            v[i] = i == blocking;
            t[i] = cs[i].getType();
        }
        return PostureKeep.Preload.class.getDeclaredConstructor(t).newInstance(v);
    }

    /** Q6：走路中、有移动命令也装；Q2：不看军衔。窗口里根本没有这几项 */
    @Test
    void walkingAndRankNoLongerEnterTheWindow() throws ReflectiveOperationException {
        assertTrue(with(-1).open(), "quiet default idle, walking or not, any rank");
        for (RecordComponent c : PostureKeep.Preload.class.getRecordComponents()) {
            String n = c.getName().toLowerCase(Locale.ROOT);
            assertEquals(boolean.class, c.getType(), n);
            for (String gone : List.of("move", "walk", "velocity", "speed", "still", "rank", "general"))
                assertFalse(n.contains(gone), c.getName() + " reads " + gone);
        }
    }

    /** 其余开始条件照旧：每一项单独成立都不装 */
    @Test
    void everyRemainingConditionStillBlocks() throws ReflectiveOperationException {
        RecordComponent[] cs = PostureKeep.Preload.class.getRecordComponents();
        assertEquals(11, cs.length, "follow mode, command start / return / lift, enemy contact, steady ground, full hp and food, not hurt, no enemy near, "
                + "no other item in use, not in escrow, inventory free, default idle");
        List<String> open = new ArrayList<>();
        for (int i = 0; i < cs.length; i++) if (with(i).open()) open.add(cs[i].getName());
        assertEquals(List.of(), open);
    }

    @Test
    void handsHeldByAnotherSkillSkipTheTick() {
        boolean[] hands = {false};
        int[] calls = {0};
        PostureKeep k = new PostureKeep(() -> hands[0], o -> calls[0]++);
        SkillRun r = new SkillRun(k, null, Band.MAIN, 0, 0, null);
        SkillContext c = new SkillContext(new Snapshot(), null, null, null, null, null);
        k.tick(r, c, i -> {});
        assertEquals(0, calls[0], "hands held: nothing written");
        hands[0] = true;
        k.tick(r, c, i -> {});
        assertEquals(1, calls[0]);
    }
}
