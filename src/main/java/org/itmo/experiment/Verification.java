package org.itmo.experiment;

import org.itmo.node.PeerSampler;
import org.itmo.results.RunResult;
import org.itmo.results.TrafficStats;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;

import static org.itmo.experiment.Scenario.Algorithm.*;

public final class Verification {
    private Verification() { }

    public static void run(Benchmark benchmark, int nodes) throws IOException {
        for (Scenario.Algorithm algorithm : values()) {
            RunResult r = benchmark.run(Scenario.defaults(algorithm, 4, 0, 0));
            require(r.byNode().length == 4 && r.delivery().eligible() == 3,
                    "Only the four configured containers should report");
            require(r.delivery().reached() == 3 && r.delivery().t100() >= 0, algorithm.name + " failed on four containers");
            if (!algorithm.gossip()) {
                require(r.traffic().received == 3 && r.traffic().duplicates == 0,
                        algorithm.name + " copied packets outside the intended audience");
            }
        }
        System.out.println("UDP addressing on four Docker containers passed");

        Scenario repetitions = Scenario.defaults(BROADCAST, 4, 0, .25).toBuilder()
                .seed(7).passes(3).passIntervalMs(25).build();
        RunResult repeated = benchmark.run(repetitions);
        require(repeated.delivery().reached() == 2 && repeated.delivery().eligible() == 2 && repeated.traffic().duplicates == 4,
                "Failed recipients or duplicate deliveries were counted");
        require(repeated.traffic().dataSent == 3 && repeated.elapsed() >= 50_000_000L,
                "Direct repeat count or pacing was wrong");
        for (int id = 0; id < repeated.byNode().length; id++) {
            TrafficStats node = repeated.byNode()[id].traffic();
            boolean receiver = id != Scenario.SOURCE && repeated.live()[id];
            require(node.dataSent == (id == Scenario.SOURCE ? 3 : 0) && node.pullSent == 0
                            && node.received == (receiver ? 3 : 0),
                    "Incorrect broadcast traffic for node " + id);
        }

        RunResult noDelivery = benchmark.run(Scenario.defaults(BROADCAST, 4, 1, 0));
        require(noDelivery.delivery().reached() == 0 && noDelivery.traffic().injectedDrops == 3 && noDelivery.delivery().t90() < 0,
                "100% loss delivered a datagram or reported a reached threshold");
        long deadline = noDelivery.start() + TimeUnit.MILLISECONDS.toNanos(benchmark.timeoutMs);
        for (int id = 1; id < noDelivery.byNode().length; id++) {
            var report = noDelivery.byNode()[id];
            require(report.receivedAt() == -1 && report.finishedAt() == deadline,
                    "A receiver without data did not wait for the deadline");
        }

        Scenario probabilistic = Scenario.defaults(MULTICAST, 4, .5, 0);
        RunResult first = benchmark.run(probabilistic);
        RunResult second = benchmark.run(probabilistic);
        for (int node = 1; node < probabilistic.nodes(); node++) {
            require((first.delays()[node] < 0) == (second.delays()[node] < 0),
                    "The same seed changed the loss outcome for a UDP copy");
        }

        var sampler = new PeerSampler(1, 4, new SplittableRandom(7));
        Set<Integer> peers = new HashSet<>();
        for (int i = 0; i < 3; i++) {
            peers.add(sampler.pick(i));
        }
        require(peers.equals(Set.of(0, 2, 3)), "Gossip peers must be distinct and exclude self");
        Scenario push = Scenario.defaults(GOSSIP_PUSH, 4, 0, 0).withSeed(7);
        Scenario fastGossip = push.toBuilder().contacts(3).gossipIntervalMs(1_000).build();
        require(benchmark.run(fastGossip).traffic().dataSent == 3, "The gossip cycle did not use three contacts");

        Scenario paced = push.withGossipIntervalMs(50);
        RunResult pacedResult = benchmark.run(paced);
        require(pacedResult.delivery().reached() == 3 && pacedResult.delivery().t100() >= 50_000_000L,
                "A one-contact cycle finished without waiting for the configured interval");
        System.out.println("Loss, failed nodes, repetitions, reproducibility and gossip settings passed");

        if (nodes > 4) {
            for (Scenario.Algorithm algorithm : values()) {
                RunResult result = benchmark.run(Scenario.defaults(algorithm, nodes, 0, 0));
                require(result.byNode().length == nodes, "Missing reports after increasing the network size");
                require(result.delivery().reached() == nodes - 1 && result.delivery().t100() >= 0,
                        algorithm.name + " did not achieve full coverage: " + result.delivery().reached() + "/" + (nodes - 1));
                System.out.printf("%s on %d containers passed (T100 %.3f ms)%n",
                        algorithm.name, nodes, result.delivery().t100() / 1_000_000.0);
            }
        }
    }

    private static void require(boolean passed, String message) {
        if (!passed) {
            throw new IllegalStateException(message);
        }
    }
}
