package org.itmo.node;

import lombok.RequiredArgsConstructor;
import org.itmo.experiment.Scenario;
import org.itmo.network.ControlChannel;
import org.itmo.network.UdpNetwork;
import org.itmo.results.NodeReport;

import java.io.IOException;
import java.net.InetAddress;
import java.util.SplittableRandom;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@RequiredArgsConstructor
public final class Worker {
    private final int id;
    private final InetAddress coordinator;
    private final String device;

    public void run() throws IOException, InterruptedException {
        try (var reader = Executors.newSingleThreadExecutor();
             var control = ControlChannel.connect(coordinator)) {
            control.register(id);
            ControlChannel.Config config;
            while ((config = control.nextConfig()) != null) {
                runExperiment(control, config, reader);
            }
        }
    }

    private void runExperiment(ControlChannel control, ControlChannel.Config config, ExecutorService reader)
            throws IOException, InterruptedException {
        long runId = config.runId();
        var scenario = config.scenario();
        boolean[] live = scenario.liveNodes();
        if (!live[id]) {
            control.ready();
            control.sendResult(runId, NodeReport.offline());
            return;
        }
        try (var network = new UdpNetwork(config, id, coordinator, device);
             var window = new RunWindow(config.timeoutMs())) {
            var random = new MessageRandom(scenario, id);
            var sender = new MessageSender(scenario, live, network, random.sampler, window);
            var node = new Node(id, scenario, network, control, sender, window, random.lossSeed);

            var start = reader.submit(() -> readCommands(control, runId, node));
            long finishedAt = node.listen(runId);
            control.sendResult(runId, window.report(start.get(), finishedAt));
        } catch (ExecutionException error) {
            throw new IOException("Could not read experiment commands", error.getCause());
        }
    }

    static final class MessageRandom {
        final long lossSeed;
        final PeerSampler sampler;

        MessageRandom(Scenario scenario, int id) {
            var random = new SplittableRandom(scenario.seed());
            lossSeed = random.split().nextLong();
            sampler = scenario.algorithm().gossip()
                    ? new PeerSampler(id, scenario.nodes(), new SplittableRandom(random.nextLong() + id).split())
                    : null;
        }
    }

    private long readCommands(ControlChannel control, long runId, Node node) throws IOException {
        try {
            if (id == Scenario.SOURCE) {
                control.awaitPublish(runId);
                node.requestPublication();
            }
            return control.awaitFinish(runId);
        } finally {
            node.stop();
        }
    }
}
