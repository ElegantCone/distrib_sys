package org.itmo.node;

import org.apache.commons.io.output.DeferredFileOutputStream;
import org.itmo.results.TrafficStats;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;

final class PullLog implements AutoCloseable {
    enum Event { SENT, SENT_TO_OFFLINE, FAILED, RECEIVED, DROPPED }

    private final DeferredFileOutputStream buffer = DeferredFileOutputStream.builder()
            .setThreshold(256 * 1024).setPrefix("pull-").get();
    private final DataOutputStream out = new DataOutputStream(new BufferedOutputStream(buffer));
    private int count;

    void record(long sent, long at, Event event) throws IOException {
        out.writeLong(sent);
        out.writeLong(at);
        out.writeByte(event.ordinal());
        count++;
    }

    void countInto(RunWindow window, TrafficStats traffic) throws IOException {
        out.close();
        var events = Event.values();
        try (var in = new DataInputStream(new BufferedInputStream(buffer.toInputStream()))) {
            for (int i = 0; i < count; i++) {
                long sent = in.readLong();
                long at = in.readLong();
                var event = events[in.readUnsignedByte()];
                if (!window.contains(sent) || !window.contains(at)) continue;
                switch (event) {
                    case SENT -> {
                        traffic.pullSent++;
                        traffic.expected++;
                    }
                    case SENT_TO_OFFLINE -> traffic.pullSent++;
                    case FAILED -> traffic.sendFailures++;
                    case RECEIVED -> traffic.received++;
                    case DROPPED -> {
                        traffic.received++;
                        traffic.injectedDrops++;
                    }
                }
            }
        }
    }

    @Override
    public void close() throws IOException {
        try {
            out.close();
        } finally {
            if (!buffer.isInMemory()) Files.deleteIfExists(buffer.getPath());
        }
    }
}
