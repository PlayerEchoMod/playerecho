package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MiningChoiceTest {
    @Test
    void fetchHasToSaveMoreThanItsCost() {
        double[] progress = new double[36];
        progress[2] = 0.1;
        progress[9] = 0.11;
        assertEquals(2, MiningChoice.best(2, 36, 4, i -> progress[i]).slot());
        progress[9] = 0.2;
        assertEquals(new MiningChoice.Choice(9, 9), MiningChoice.best(2, 36, 4, i -> progress[i]));
    }

    @Test
    void chooseTheBestPackSlotNotTheFirstImprovement() {
        double[] progress = new double[36];
        progress[0] = 0.01; progress[9] = 0.1; progress[25] = 0.5;
        assertEquals(new MiningChoice.Choice(25, 6), MiningChoice.best(0, 36, 4, i -> progress[i]));
    }

    @Test
    void equalCompletionTimeKeepsCurrentToolAndInvalidSpeedsCannotWin() {
        assertEquals(7, MiningChoice.best(7, 36, 4, i -> i < 9 ? 0.25 : 0.5).slot());
        assertEquals(new MiningChoice.Choice(-1, Integer.MAX_VALUE),
                MiningChoice.best(0, 36, 4, i -> i == 4 ? Double.NaN : 0));
    }
}
