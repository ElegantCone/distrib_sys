package org.itmo.results;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

public record NodeReport(long receivedAt, TrafficStats traffic, long finishedAt) {
    public static NodeReport offline() {
        return new NodeReport(-1, new TrafficStats(), 0);
    }

    public void write(DataOutputStream out) throws IOException {
        out.writeLong(receivedAt);
        out.writeLong(traffic.dataSent);
        out.writeLong(traffic.pullSent);
        out.writeLong(traffic.expected);
        out.writeLong(traffic.received);
        out.writeLong(traffic.injectedDrops);
        out.writeLong(traffic.sendFailures);
        out.writeLong(traffic.duplicates);
        out.writeLong(finishedAt);
    }

    public static NodeReport read(DataInputStream in) throws IOException {
        long receivedAt = in.readLong();
        var traffic = new TrafficStats();
        traffic.dataSent = in.readLong();
        traffic.pullSent = in.readLong();
        traffic.expected = in.readLong();
        traffic.received = in.readLong();
        traffic.injectedDrops = in.readLong();
        traffic.sendFailures = in.readLong();
        traffic.duplicates = in.readLong();
        return new NodeReport(receivedAt, traffic, in.readLong());
    }
}
