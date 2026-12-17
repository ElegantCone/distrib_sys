package org.itmo.experiment;

import lombok.Builder;
import lombok.RequiredArgsConstructor;
import lombok.With;
import org.itmo.node.PeerSampler;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;

@Builder(toBuilder = true)
@With
public record Scenario(Algorithm algorithm, int nodes, double loss, double failed, long seed,
                       int groups, int passes, int passIntervalMs, int contacts, int gossipIntervalMs) {
    public static final int SOURCE = 0;
    private static final int PASS_INTERVAL_MS = 20;
    private static final int GOSSIP_INTERVAL_MS = 20;

    @RequiredArgsConstructor
    public enum Algorithm {
        UNICAST(0, "unicast"), MULTICAST(1, "multicast"), BROADCAST(2, "broadcast"),
        GOSSIP_PUSH(3, "gossip-push"), GOSSIP_PUSH_PULL(4, "gossip-push-pull");

        final int code;
        public final String name;

        public static Algorithm fromCode(int code) throws IOException {
            for (Algorithm algorithm : values()) {
                if (algorithm.code == code) return algorithm;
            }
            throw new IOException("Unknown algorithm code: " + code);
        }

        public boolean gossip() {
            return this == GOSSIP_PUSH || this == GOSSIP_PUSH_PULL;
        }

        public static Algorithm parse(String name) {
            for (Algorithm algorithm : values()) {
                if (algorithm.name.equals(name)) {
                    return algorithm;
                }
            }
            throw new IllegalArgumentException("Unknown algorithm: " + name);
        }
    }

    public Scenario {
        require(algorithm != null, "--algorithm is required");
        require(nodes >= 2 && nodes <= 500, "--nodes must be between 2 and 500");
        require(loss >= 0 && loss <= 1, "--loss must be between 0 and 1");
        require(failed >= 0 && failed < 1 && Math.round(nodes * failed) < nodes - 1,
                "--failed must be in [0, 1) and leave at least one recipient alive");
        require(groups >= 1 && groups <= nodes, "--groups must be between 1 and the number of nodes");
        require(passes >= 1, "--passes must be positive");
        require(contacts >= 1 && contacts < nodes, "--contacts must be between 1 and nodes - 1");
        require(passIntervalMs > 0 && gossipIntervalMs > 0, "Intervals must be positive");
    }

    private static void require(boolean valid, String message) {
        if (!valid) {
            throw new IllegalArgumentException(message);
        }
    }

    public static Scenario defaults(Algorithm algorithm, int nodes, double loss, double failed) {
        return builder().algorithm(algorithm).nodes(nodes).loss(loss).failed(failed).seed(1)
                .groups(Math.min(4, nodes))
                .passes(1).passIntervalMs(PASS_INTERVAL_MS)
                .contacts(1).gossipIntervalMs(GOSSIP_INTERVAL_MS)
                .build();
    }

    public long intervalNanos() {
        return TimeUnit.MILLISECONDS.toNanos(algorithm.gossip() ? gossipIntervalMs : passIntervalMs);
    }

    public void write(DataOutputStream out) throws IOException {
        out.writeByte(algorithm.code);
        out.writeInt(nodes);
        out.writeDouble(loss);
        out.writeDouble(failed);
        out.writeLong(seed);
        for (int setting : new int[]{groups, passes, passIntervalMs, contacts, gossipIntervalMs}) {
            out.writeInt(setting);
        }
    }

    public static Scenario read(DataInputStream in) throws IOException {
        return builder().algorithm(Algorithm.fromCode(in.readUnsignedByte()))
                .nodes(in.readInt()).loss(in.readDouble()).failed(in.readDouble()).seed(in.readLong())
                .groups(in.readInt())
                .passes(in.readInt()).passIntervalMs(in.readInt())
                .contacts(in.readInt()).gossipIntervalMs(in.readInt())
                .build();
    }

    public boolean[] liveNodes() {
        boolean[] live = new boolean[nodes];
        Arrays.fill(live, true);
        var recipients = new PeerSampler(SOURCE, nodes, new SplittableRandom(seed));
        long failures = Math.round(nodes * failed);
        for (int i = 0; i < failures; i++) {
            live[recipients.pick(i)] = false;
        }
        return live;
    }
}
