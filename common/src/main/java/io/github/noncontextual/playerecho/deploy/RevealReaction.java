package io.github.noncontextual.playerecho.deploy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/** Called only after an explicit reveal request, never during deployment or arrival. */
public final class RevealReaction {
    public static final int MIN_TICKS = 2, MAX_TICKS = 16;
    private RevealReaction() {}

    public static List<Integer> roll(int count, Random random) {
        var delays = new ArrayList<Integer>(count);
        int offset = random.nextInt(MAX_TICKS - MIN_TICKS + 1);
        for (int i = 0; i < count; i++) delays.add(MIN_TICKS + (offset + i) % (MAX_TICKS - MIN_TICKS + 1));
        Collections.shuffle(delays, random);
        return List.copyOf(delays);
    }
}
