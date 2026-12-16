package io.github.noncontextual.playerecho.input;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/** perf_1106 P3d：玩家对象上的缓存与「表里那份 + 2 tick 内 stamp」逐步一致（接管 / 交还 / 移出 / 重生） */
class InputTableTest {
    private static final class In extends InputTable.Entry {}

    private static final class Player implements InputTable.Slot {
        InputTable.Entry in;

        @Override
        public InputTable.Entry fakesoldiers$input() {
            return in;
        }

        @Override
        public void fakesoldiers$input(InputTable.Entry in) {
            this.in = in;
        }
    }

    private final InputTable<In> table = new InputTable<>();
    private final UUID id = new UUID(0x4E554C4C_0000_0001L, 1L);

    /** 原口径：查表 + stamp，逐次对照 */
    private In reference(UUID id, int now) {
        In in = table.get(id);
        return in == null || now - in.stamp > 2 ? null : in;
    }

    private In check(Player p, int now) {
        In got = table.active(p, id, now);
        assertSame(reference(id, now), got, "tick " + now);
        return got;
    }

    @Test
    void attachDetachAndRemoveFollowTheTable() {
        Player p = new Player();
        assertNull(check(p, 100), "没有条目");

        In in = table.of(id, In::new);
        // 原口径的既有行为：stamp 初值 MIN_VALUE，now − stamp 溢出成负数，从未 release 的条目也算接管；P3d 照搬不改
        assertSame(in, check(p, 100), "有条目但从未接管（溢出，同原口径）");
        in.stamp = 100;
        assertSame(in, check(p, 100), "接管当 tick");
        assertSame(in, p.in, "写进玩家对象");
        assertSame(in, check(p, 102), "2 tick 内");
        assertNull(check(p, 103), "超过 2 tick 交还");
        in.stamp = 103;
        assertSame(in, check(p, 103), "重新接管，缓存仍有效");

        table.remove(id);
        assertNull(check(p, 103), "移出表：即使 stamp 新也不接管");
        assertNull(p.in, "缓存随之清空");

        In again = table.of(id, In::new);
        again.stamp = 104;
        assertSame(again, check(p, 104), "同 UUID 新条目：换成新的那份，不用旧缓存");
        in.stamp = 104;
        assertSame(again, check(p, 104));
    }

    @Test
    void clearDetachesEveryEntry() {
        Player p = new Player();
        In in = table.of(id, In::new);
        in.stamp = 50;
        assertSame(in, check(p, 50));
        table.clear();
        assertNull(check(p, 50));
        assertNull(p.in);
    }

    @Test
    void freshPlayerObjectWithSameUuidFindsTheExistingEntry() {
        In in = table.of(id, In::new);
        in.stamp = 10;
        Player before = new Player(), respawned = new Player();
        assertSame(in, check(before, 10));
        assertSame(in, check(respawned, 11), "重生后的新对象缓存为空，查表命中同一份");
    }

    @Test
    void otherUuidsAreUnaffected() {
        UUID other = new UUID(0x4E554C4C_0000_0002L, 2L);
        Player p = new Player(), q = new Player();
        In a = table.of(id, In::new), b = table.of(other, In::new);
        a.stamp = b.stamp = 7;
        assertSame(a, check(p, 7));
        assertSame(b, table.active(q, other, 7));
        table.remove(other);
        assertSame(a, check(p, 8), "移出别人的条目不影响自己的缓存");
        assertNull(table.active(q, other, 8));
    }
}
