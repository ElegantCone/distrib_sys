package org.itmo.results;

public record RunResult(long start, long elapsed, boolean[] live, NodeReport[] byNode, long[] delays,
                        DeliveryStats delivery, TrafficStats traffic) {
    public static RunResult summarize(long start, boolean[] live, NodeReport[] byNode) {
        long elapsed = 0;
        long[] delays = new long[byNode.length];
        var traffic = new TrafficStats();
        for (int id = 0; id < byNode.length; id++) {
            NodeReport report = byNode[id];
            delays[id] = report.receivedAt() < 0 ? -1 : Math.max(0, report.receivedAt() - start);
            elapsed = Math.max(elapsed, report.finishedAt() - start);
            traffic.add(report.traffic());
        }
        var delivery = DeliveryStats.calculate(live, delays);
        return new RunResult(start, elapsed, live, byNode, delays, delivery, traffic);
    }
}
