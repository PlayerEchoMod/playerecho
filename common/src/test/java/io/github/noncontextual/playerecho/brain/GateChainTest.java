package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P4 G2（perf_p4.md §3.2）：Mount.gated 叠门压平成数组后，与改前一层套一层的 lambda（Old.gated，原样抄自 BrainHost 3ed8957f，int3 0690baa5 相同）结果与求值序列相同：
 * 按叠门顺序求值、遇到第一个假就停。随机链长 1–8、随机分叉（同一个底座挂载各自再叠门，SoldierHost.skills 的 replaceAll 就是这样），≥ 1 万组。
 * 不是缓存，没有 L-099 意义上原地会变的输入；门本身每次现求
 */
class GateChainTest {
    /** 改前：() -> old.getAsBoolean() && g.getAsBoolean() */
    static BooleanSupplier oldGated(BooleanSupplier old, BooleanSupplier g) {
        return old == null ? g : () -> old.getAsBoolean() && g.getAsBoolean();
    }

    @Test
    void flatChainEvaluatesLikeNestedLambdas() {
        Random rnd = new Random(0x9a7eL);
        List<Integer> log = new ArrayList<>();
        boolean[] value = new boolean[16];
        List<BooleanSupplier> leaf = new ArrayList<>();
        for (int i = 0; i < value.length; i++) {
            int k = i;
            leaf.add(() -> {
                log.add(k);
                return value[k];
            });
        }
        io.github.noncontextual.playerecho.brain.skill.Skill skill = null;
        int checked = 0;
        for (int trial = 0; trial < 20_000; trial++) {
            int n = 1 + rnd.nextInt(8);
            int[] seq = new int[n];
            for (int i = 0; i < n; i++) seq[i] = rnd.nextInt(value.length);
            int fork = rnd.nextInt(n);
            int[] tail = new int[1 + rnd.nextInt(3)];
            for (int i = 0; i < tail.length; i++) tail[i] = rnd.nextInt(value.length);

            BooleanSupplier ref = null, refFork = null;
            BrainHost.Mount m = new BrainHost.Mount(skill, Band.MAIN, null, null, GlobalRng.INSTANCE), mFork = null;
            for (int i = 0; i < n; i++) {
                ref = oldGated(ref, leaf.get(seq[i]));
                m = m.gated(leaf.get(seq[i]));
                if (i == fork) {
                    refFork = ref;
                    mFork = m;
                }
            }
            for (int t : tail) {
                refFork = oldGated(refFork, leaf.get(t));
                mFork = mFork.gated(leaf.get(t));
            }
            for (int round = 0; round < 4; round++) {
                for (int i = 0; i < value.length; i++) value[i] = rnd.nextInt(5) != 0;
                for (BooleanSupplier[] pair : new BooleanSupplier[][]{{ref, m.gate()}, {refFork, mFork.gate()}}) {
                    log.clear();
                    boolean want = pair[0].getAsBoolean();
                    List<Integer> wantLog = new ArrayList<>(log);
                    log.clear();
                    boolean got = pair[1].getAsBoolean();
                    assertEquals(want, got, "trial " + trial);
                    assertEquals(wantLog, log, "trial " + trial + " evaluation order");
                    checked++;
                }
            }
            assertSame(skill, m.skill());
            assertEquals(Band.MAIN, m.band());
        }
        assertTrue(checked >= 10_000);
    }
}
