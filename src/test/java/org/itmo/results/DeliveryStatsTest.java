package org.itmo.results;

import org.itmo.experiment.Scenario;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DeliveryStatsTest {
    private DeliveryStats stats(int reached) {
        boolean[] live = new boolean[128];
        Arrays.fill(live, 0, 115, true);
        long[] delays = new long[live.length];
        for (int id = 0; id < live.length; id++) {
            delays[id] = id <= reached ? reached - id + 1 : -1;
        }
        delays[Scenario.SOURCE] = 0;
        return DeliveryStats.calculate(live, delays);
    }

    @Test
    void fullCoverageSortsArrivalsAndExcludesSourceAndFailures() {
        var result = stats(114);
        assertEquals(new DeliveryStats(114, 114, 103, 113, 114), result);
        assertEquals(1.0, result.coverage());
    }

    @Test
    void partialCoverageRoundsRequiredCountsUp() {
        assertEquals(-1, stats(102).t90());
        assertEquals(new DeliveryStats(114, 103, 103, -1, -1), stats(103));
        assertEquals(-1, stats(112).t99());
        assertEquals(new DeliveryStats(114, 113, 103, 113, -1), stats(113));
        assertEquals(108.0 / 114, stats(108).coverage());
    }

    @Test
    void noDeliveryLeavesEveryThresholdUnreached() {
        var result = stats(0);
        assertEquals(new DeliveryStats(114, 0, -1, -1, -1), result);
        assertEquals(0.0, result.coverage());
    }
}
