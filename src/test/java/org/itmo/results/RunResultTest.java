package org.itmo.results;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RunResultTest {
    @Test
    void summarizesAllTrafficButOnlyLiveRecipientsCountTowardsCoverage() {
        boolean[] live = {true, false, true};
        var source = new TrafficStats();
        source.dataSent = 2;
        var recipient = new TrafficStats();
        recipient.pullSent = 1;
        recipient.received = 2;
        NodeReport[] reports = {
                new NodeReport(1000, source, 1050),
                NodeReport.offline(),
                new NodeReport(1030, recipient, 1040)
        };
        var result = RunResult.summarize(1000, live, reports);

        assertEquals(50, result.elapsed());
        assertArrayEquals(new long[]{0, -1, 30}, result.delays());
        assertEquals(new DeliveryStats(1, 1, 30, 30, 30), result.delivery());
        assertEquals(3, result.traffic().sent());
        assertEquals(2, result.traffic().received);
        assertEquals(2, source.sent());
    }

    @Test
    void deliveryTimeIsIndependentOfWhenTheNodeFinishes() {
        long start = 1_800_000_000_000_000_000L;
        long deadline = start + 5_000_000_000L;
        var reports = new NodeReport[]{
                new NodeReport(start, new TrafficStats(), deadline),
                new NodeReport(start + 106_623_583, new TrafficStats(), deadline),
                new NodeReport(-1, new TrafficStats(), deadline),
                new NodeReport(start - 1, new TrafficStats(), deadline)
        };
        var result = RunResult.summarize(start, new boolean[]{true, true, true, true}, reports);
        assertArrayEquals(new long[]{0, 106_623_583, -1, 0}, result.delays());
        assertEquals(5_000_000_000L, result.elapsed());
        assertEquals(new DeliveryStats(3, 2, -1, -1, -1), result.delivery());
    }
}
