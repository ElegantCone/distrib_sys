package org.itmo.results;

public final class TrafficStats {
    public long dataSent;
    public long pullSent;
    public long expected;
    public long received;
    public long injectedDrops;
    public long sendFailures;
    public long duplicates;

    long sent() {
        return dataSent + pullSent;
    }

    long unobserved() {
        return Math.max(0, expected - received);
    }

    void add(TrafficStats other) {
        dataSent += other.dataSent;
        pullSent += other.pullSent;
        expected += other.expected;
        received += other.received;
        injectedDrops += other.injectedDrops;
        sendFailures += other.sendFailures;
        duplicates += other.duplicates;
    }
}
