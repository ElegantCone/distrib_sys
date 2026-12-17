package org.itmo.node;

import org.itmo.network.UdpNetwork.Packet;
import org.itmo.network.UdpNetwork.PacketType;
import org.itmo.results.NodeReport;
import org.itmo.results.TrafficStats;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

import static org.itmo.network.UdpNetwork.PacketType.DATA;
import static org.itmo.node.PullLog.Event.*;

final class RunWindow implements AutoCloseable {
    private final long duration;
    private PullLog pending;
    final TrafficStats traffic = new TrafficStats();
    long start = -1;
    private long receivedAt = -1;
    long deadline = Long.MAX_VALUE;
    volatile boolean stopped;

    RunWindow(int timeoutMs) {
        duration = TimeUnit.MILLISECONDS.toNanos(timeoutMs);
    }

    void publishedAt(long timestamp) throws IOException {
        if (timestamp <= 0 || (start != -1 && start != timestamp)) {
            throw new IOException("Inconsistent publication timestamp: " + timestamp);
        }
        start = timestamp;
        deadline = timestamp + duration;
    }

    boolean contains(long timestamp) {
        return start >= 0 && start <= timestamp && timestamp < deadline;
    }

    boolean active(long now) {
        return !stopped && now < deadline;
    }

    boolean hasMessage() {
        return receivedAt >= 0;
    }

    void publish(long time) throws IOException {
        publishedAt(time);
        receivedAt = time;
    }

    void recordSend(PacketType type, long time, int copies, boolean sent) throws IOException {
        if (start < 0) {
            var event = copies == 0 ? SENT_TO_OFFLINE : SENT;
            pending().record(time, time, sent ? event : FAILED);
        } else if (!sent) {
            traffic.sendFailures++;
        } else {
            traffic.expected += copies;
            if (type == DATA) traffic.dataSent++;
            else traffic.pullSent++;
        }
    }

    boolean accept(Packet packet, boolean dropped) throws IOException {
        if (packet.type() == DATA) publishedAt(packet.timestamp());
        if (start < 0) {
            pending().record(packet.timestamp(), packet.at(), dropped ? DROPPED : RECEIVED);
            return false;
        }
        if (!contains(packet.timestamp()) || !contains(packet.at())) return false;
        traffic.received++;
        if (dropped) {
            traffic.injectedDrops++;
            return false;
        }
        if (packet.type() != DATA) return hasMessage();
        if (hasMessage()) {
            traffic.duplicates++;
            return false;
        }
        receivedAt = packet.at();
        return true;
    }

    private PullLog pending() {
        if (pending == null) pending = new PullLog();
        return pending;
    }

    NodeReport report(long publicationTime, long finishedAt) throws IOException {
        publishedAt(publicationTime);
        if (pending != null) pending.countInto(this, traffic);
        return new NodeReport(receivedAt, traffic, Math.min(finishedAt, deadline));
    }

    @Override
    public void close() throws IOException {
        if (pending != null) pending.close();
    }
}
