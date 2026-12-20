package io.github.noncontextual.playerecho;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P4c #4：yieldToBuilder 在 now − anyBuildAt > 1 时直接返回 false。前提（源码里核）：buildAt 只有初值、relocated、搭路三处写，
 * 搭路那处同时更新 anyBuildAt。再用模型比：每名玩家的 buildAt 随机写（照这三种写法），改前的循环条件「有人 now − buildAt ≤ 1」为假的每个时刻，
 * 捷径都成立或不成立都不改结果；捷径成立时改前条件必为假
 */
class YieldIdleTest {
    @Test
    void buildAtHasOnlyTheThreeKnownWrites() throws Exception {
        String src = Files.readString(Path.of("common/src/main/java/io/github/noncontextual/playerecho/input/BotInput.java"))
                + Files.readString(Path.of("common/src/main/java/io/github/noncontextual/playerecho/input/InputTick.java"));
        Matcher m = Pattern.compile("buildAt\\s*=(?!=)").matcher(src);
        int writes = 0;
        while (m.find()) {
            writes++;
            int ls = src.lastIndexOf('\n', m.start()) + 1, le = src.indexOf('\n', m.start());
            String line = src.substring(ls, le).trim();
            assertTrue(line.matches("(?:public )?long buildAt = Long\\.MIN_VALUE / 2;.*")
                    || line.startsWith("yieldRestUntil = buildAt = Long.MIN_VALUE / 2;")
                    || line.contains("EdgeYield.anyBuildAt = Math.max(EdgeYield.anyBuildAt, in.buildAt = nowTick)"), line);
        }
        // 初值、relocated、搭路（anyBuildAt 大写 B，不在匹配里）
        assertEquals(3, writes);
    }

    @Test
    void shortcutOnlyWhenNobodyBuiltLastTick() {
        Random rnd = new Random(0x4c4bL);
        int shortcuts = 0;
        for (int world = 0; world < 200; world++) {
            int n = 1 + rnd.nextInt(30);
            long[] buildAt = new long[n];
            java.util.Arrays.fill(buildAt, Long.MIN_VALUE / 2);
            long any = Long.MIN_VALUE / 2, now = rnd.nextInt(1_000_000);
            for (int step = 0; step < 300; step++) {
                now += rnd.nextInt(6) == 0 ? 0 : 1;
                int i = rnd.nextInt(n), op = rnd.nextInt(10);
                if (op == 0) buildAt[i] = Long.MIN_VALUE / 2;
                else if (op < 3) any = Math.max(any, buildAt[i] = now);
                boolean someoneBuilding = false;
                for (long b : buildAt) someoneBuilding |= !(now - b > 1);
                if (now - any > 1) {
                    shortcuts++;
                    assertFalse(someoneBuilding);
                }
            }
        }
        assertTrue(shortcuts > 10_000, "shortcuts " + shortcuts);
    }
}
