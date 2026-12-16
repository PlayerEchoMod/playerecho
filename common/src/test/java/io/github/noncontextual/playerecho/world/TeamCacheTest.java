package io.github.noncontextual.playerecho.world;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P3a #3：按代清空的队伍表。模拟服务端记分板（名字 → 队伍）上随机的入队 / 离队 / 删队 / 换 tick，每次改动都换代（同 ScoreboardTeamMixin），
 * 查表的队伍与队友判定和每次直接查记分板逐次相同
 */
class TeamCacheTest {
    @Test
    void memoMatchesDirectScoreboardUnderRandomChanges() {
        Random r = new Random(3);
        Object[] teams = {new Object(), new Object(), new Object()};
        Map<Integer, Object> board = new HashMap<>();
        TeamCache.Memo memo = new TeamCache.Memo();
        Object none = new Object();
        int epoch = 0, hits = 0;
        for (int step = 0; step < 200000; step++) {
            int op = r.nextInt(100);
            if (op < 3) {
                board.put(r.nextInt(40), teams[r.nextInt(teams.length)]);
                epoch++;
            } else if (op < 5) {
                board.remove(r.nextInt(40));
                epoch++;
            } else if (op < 6) {
                Object gone = teams[r.nextInt(teams.length)];
                board.values().removeIf(t -> t == gone);
                epoch++;
            } else if (op < 8) {
                epoch++;
            } else {
                int a = r.nextInt(40), b = r.nextInt(40);
                Object ta = lookup(memo, epoch, a, board, none), tb = lookup(memo, epoch, b, board, none);
                assertSame(board.get(a), ta);
                assertSame(board.get(b), tb);
                boolean direct = a == b || board.get(a) != null && board.get(a) == board.get(b);
                assertEquals(direct, a == b || ta != null && ta == tb);
                hits++;
            }
        }
        assertTrue(hits > 100000);
    }

    /** TeamCache.team 的同一套取表 / 回填 */
    private static Object lookup(TeamCache.Memo memo, int epoch, int id, Map<Integer, Object> board, Object none) {
        Object v = memo.get(id, epoch);
        if (v == null) memo.put(id, v = board.get(id) == null ? none : board.get(id));
        return v == none ? null : v;
    }
}
